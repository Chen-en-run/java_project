package com.fishscience.service;

import com.fishscience.adapter.FishAdapter;
import com.fishscience.auth.AuthService;
import com.fishscience.auth.AuthenticatedUser;
import com.fishscience.auth.Permission;
import com.fishscience.auth.SecurityEvent;
import com.fishscience.auth.SecurityEventSink;
import com.fishscience.auth.SessionCredentials;
import com.fishscience.exchange.BackupData;
import com.fishscience.exchange.BackupStore;
import com.fishscience.exchange.FishCsvCodec;
import com.fishscience.model.Fish;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.RevisionConflictException;
import com.fishscience.persistence.StateRepository;
import com.fishscience.persistence.StoredAuditEntry;
import com.fishscience.persistence.StoredComment;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.text.Collator;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 正式共享业务入口。每次调用验证连接会话和权限，不能接受客户端自报的角色。
 * 数据库扩展准备：业务只使用 StateRepository 的版本事务及 BackupStore，不操作 XML 或状态文件。
 * 调用者负责关闭仓库；服务不拥有注入资源的生命周期。
 */
public final class SharedFishService {
    private final StateRepository repository;
    private final AuthService authentication;
    private final BackupStore backups;
    private final SecurityEventSink events;
    private final SecurityLogReader securityLogs;
    private final Clock clock;

    public SharedFishService(StateRepository repository, AuthService authentication, BackupStore backups,
                             SecurityEventSink events, SecurityLogReader securityLogs) {
        this(repository, authentication, backups, events, securityLogs, Clock.systemUTC());
    }

    public SharedFishService(StateRepository repository, AuthService authentication, BackupStore backups,
                             SecurityEventSink events, SecurityLogReader securityLogs, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.authentication = Objects.requireNonNull(authentication, "authentication");
        this.backups = Objects.requireNonNull(backups, "backups");
        this.events = Objects.requireNonNull(events, "events");
        this.securityLogs = Objects.requireNonNull(securityLogs, "securityLogs");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public FishResult list(SessionCredentials credentials, FishQuery query) throws ServiceException {
        return execute(credentials, Permission.READ, "LIST", user -> {
            RepositoryState state = repository.snapshot();
            return result(state, query);
        });
    }

    public FishDetail get(SessionCredentials credentials, String id) throws ServiceException {
        return execute(credentials, Permission.READ, "DETAIL", user -> {
            RepositoryState state = repository.snapshot();
            Fish fish = find(state, id);
            return new FishDetail(state.revision(), fish, state.comments().stream()
                    .filter(comment -> sameId(comment.fishId(), fish.getId())).toList());
        });
    }

    public FishComparison compare(SessionCredentials credentials, String leftId, String rightId)
            throws ServiceException {
        return execute(credentials, Permission.READ, "COMPARE", user -> {
            RepositoryState state = repository.snapshot();
            Fish left = find(state, leftId);
            Fish right = find(state, rightId);
            if (sameId(left.getId(), right.getId())) {
                throw invalid("Select two different fish");
            }
            List<String> differences = new ArrayList<>();
            different(differences, "id", left.getId(), right.getId());
            different(differences, "nameCn", left.getNameCn(), right.getNameCn());
            different(differences, "scientificName", left.getScientificName(), right.getScientificName());
            different(differences, "family", left.getFamily(), right.getFamily());
            different(differences, "habitat", left.getHabitat(), right.getHabitat());
            boolean equalLength = left.getMaxLengthCm() == null ? right.getMaxLengthCm() == null
                    : right.getMaxLengthCm() != null && left.getMaxLengthCm().compareTo(right.getMaxLengthCm()) == 0;
            if (!equalLength) {
                differences.add("maxLengthCm");
            }
            different(differences, "sourceRef", left.getSourceRef(), right.getSourceRef());
            different(differences, "description", left.getDescription(), right.getDescription());
            return new FishComparison(state.revision(), left, right, differences);
        });
    }

    public FishStatistics stats(SessionCredentials credentials) throws ServiceException {
        return execute(credentials, Permission.READ, "STATS", user -> {
            RepositoryState state = repository.snapshot();
            Map<String, Integer> families = new LinkedHashMap<>();
            Map<String, Integer> habitats = new LinkedHashMap<>();
            for (Fish fish : state.fishes()) {
                families.merge(fish.getFamily(), 1, Integer::sum);
                habitats.merge(fish.getHabitat(), 1, Integer::sum);
            }
            return new FishStatistics(state.revision(), state.fishes().size(), families, habitats);
        });
    }

    public FishResult create(SessionCredentials credentials, long expectedRevision, Fish draft)
            throws ServiceException {
        return execute(credentials, Permission.EDIT, "CREATE", user -> {
            RepositoryState before = current(expectedRevision);
            Fish fish = validateFish(draft);
            if (before.fishes().stream().anyMatch(existing -> sameId(existing.getId(), fish.getId()))) {
                throw new ServiceException(ErrorCode.DUPLICATE_ID, "Fish id already exists: " + fish.getId());
            }
            List<Fish> changed = new ArrayList<>(before.fishes());
            changed.add(fish);
            return result(commit(before, changed, before.comments(), user, "CREATE", fish.getId()), FishQuery.all());
        });
    }

    public FishResult update(SessionCredentials credentials, long expectedRevision, String originalId, Fish draft)
            throws ServiceException {
        return execute(credentials, Permission.EDIT, "UPDATE", user -> {
            RepositoryState before = current(expectedRevision);
            Fish existing = find(before, originalId);
            Fish fish = validateFish(draft);
            if (!existing.getId().equals(fish.getId())) {
                throw invalid("Fish id cannot be changed");
            }
            List<Fish> changed = before.fishes().stream()
                    .map(item -> sameId(item.getId(), existing.getId()) ? fish : item).toList();
            return result(commit(before, changed, before.comments(), user, "UPDATE", fish.getId()), FishQuery.all());
        });
    }

    public FishResult delete(SessionCredentials credentials, long expectedRevision, String id)
            throws ServiceException {
        return execute(credentials, Permission.EDIT, "DELETE", user -> {
            RepositoryState before = current(expectedRevision);
            Fish fish = find(before, id);
            List<Fish> changed = before.fishes().stream().filter(item -> !sameId(item.getId(), fish.getId())).toList();
            List<StoredComment> comments = before.comments().stream()
                    .filter(comment -> !sameId(comment.fishId(), fish.getId())).toList();
            return result(commit(before, changed, comments, user, "DELETE", fish.getId()), FishQuery.all());
        });
    }

    /** 整体替换资料，仅保留仍存在编号的批注；来源和描述按标准八列转换。 */
    public FishResult importCsv(SessionCredentials credentials, long expectedRevision, String csv)
            throws ServiceException {
        return execute(credentials, Permission.IMPORT, "IMPORT", user -> {
            RepositoryState before = current(expectedRevision);
            if (csv == null || csv.length() > 4_000_000) {
                throw invalid("CSV must not be null or exceed 4000000 characters");
            }
            final List<Fish> decoded;
            try {
                decoded = FishCsvCodec.decode(csv);
            } catch (IOException ex) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "Invalid fish CSV: " + ex.getMessage(), ex);
            }
            List<Fish> changed = validateAll(decoded);
            Set<String> ids = new HashSet<>();
            changed.forEach(fish -> ids.add(key(fish.getId())));
            List<StoredComment> comments = before.comments().stream()
                    .filter(comment -> ids.contains(key(comment.fishId()))).toList();
            return result(commit(before, changed, comments, user, "IMPORT", "records=" + changed.size()), FishQuery.all());
        });
    }

    /** 导出单个一致快照，不改变共享数据版本；操作写入独立安全日志。 */
    public ExportResult exportCsv(SessionCredentials credentials, FishQuery query) throws ServiceException {
        return execute(credentials, Permission.READ, "EXPORT", user -> {
            RepositoryState before = repository.snapshot();
            FishResult selected = result(before, query);
            String csv = FishCsvCodec.encode(selected.fishes());
            log(user, "EXPORT", "SUCCESS records=" + selected.fishes().size());
            return new ExportResult(before.revision(), csv);
        });
    }

    public CommentResult addComment(SessionCredentials credentials, long expectedRevision, String fishId, String text)
            throws ServiceException {
        return execute(credentials, Permission.COMMENT, "COMMENT", user -> {
            RepositoryState before = current(expectedRevision);
            Fish fish = find(before, fishId);
            String body = message(text, 2000, "Comment");
            StoredComment comment = new StoredComment("C-" + UUID.randomUUID(), fish.getId(),
                    user.displayName(), user.role().name(), now(), body);
            List<StoredComment> comments = new ArrayList<>(before.comments());
            comments.add(comment);
            RepositoryState after = commit(before, before.fishes(), comments, user, "COMMENT", fish.getId());
            return new CommentResult(after.revision(), comment);
        });
    }

    public BackupResult backup(SessionCredentials credentials, long expectedRevision) throws ServiceException {
        return execute(credentials, Permission.BACKUP, "BACKUP", user -> {
            RepositoryState before = current(expectedRevision);
            String id = backups.create(new BackupData(before.fishes(), before.comments()));
            RepositoryState after = commit(before, before.fishes(), before.comments(), user, "BACKUP", id);
            return new BackupResult(after.revision(), id);
        });
    }

    public List<String> listBackups(SessionCredentials credentials) throws ServiceException {
        return execute(credentials, Permission.BACKUP, "LIST_BACKUPS", user -> List.copyOf(backups.list()));
    }

    public RestoreResult restore(SessionCredentials credentials, long expectedRevision, String id)
            throws ServiceException {
        return execute(credentials, Permission.RESTORE, "RESTORE", user -> {
            RepositoryState before = current(expectedRevision);
            if (id == null || !id.matches("backup-[a-f0-9]{32}\\.xml")) {
                throw invalid("Invalid backup id");
            }
            final BackupData loaded;
            try {
                loaded = backups.load(id);
            } catch (NoSuchFileException ex) {
                throw new ServiceException(ErrorCode.NOT_FOUND, "Backup not found", ex);
            }
            List<Fish> fishes = validateAll(loaded.fishes());
            // 完整校验恢复数据及批注引用，再创建安全备份；不引入旧审计、账号或版本。
            new RepositoryState(before.revision(), fishes, loaded.comments(), before.auditEntries());
            String safety = backups.create(new BackupData(before.fishes(), before.comments()));
            RepositoryState after = commit(before, fishes, loaded.comments(), user, "RESTORE",
                    "backup=" + id + "; safety=" + safety);
            return new RestoreResult(after.revision(), safety, after.fishes().size());
        });
    }

    public List<StoredAuditEntry> audit(SessionCredentials credentials) throws ServiceException {
        return execute(credentials, Permission.VIEW_LOGS, "AUDIT", user -> repository.snapshot().auditEntries());
    }

    public List<SecurityEvent> securityLog(SessionCredentials credentials) throws ServiceException {
        return execute(credentials, Permission.VIEW_LOGS, "SECURITY_LOG", user -> List.copyOf(securityLogs.read()));
    }

    public ChatMessage prepareChat(SessionCredentials credentials, String text) throws ServiceException {
        return execute(credentials, Permission.CHAT, "CHAT", user -> {
            String body = message(text, 500, "Chat");
            ChatMessage message = new ChatMessage(UUID.randomUUID().toString(), user.username(), user.displayName(),
                    user.role(), now(), body);
            log(user, "CHAT", "ACCEPTED characters=" + body.length());
            return message;
        });
    }

    private RepositoryState current(long expected) throws IOException {
        if (expected < 0) {
            throw invalid("Expected revision must not be negative");
        }
        RepositoryState before = repository.snapshot();
        if (before.revision() != expected) {
            throw new RevisionConflictException(expected, before.revision());
        }
        return before;
    }

    private RepositoryState commit(RepositoryState before, List<Fish> fishes, List<StoredComment> comments,
                                   AuthenticatedUser user, String action, String detail) throws IOException {
        List<StoredAuditEntry> audit = new ArrayList<>(before.auditEntries());
        audit.add(new StoredAuditEntry(now(), user.username(), action, detail));
        return repository.commit(before.revision(), new RepositoryState(before.revision(), fishes, comments, audit));
    }

    private static FishResult result(RepositoryState state, FishQuery query) throws ServiceException {
        if (query == null) {
            throw invalid("Query must not be null");
        }
        String needle = query.keyword().toLowerCase(Locale.ROOT);
        List<Fish> selected = new ArrayList<>(state.fishes().stream()
                .filter(fish -> query.family().isEmpty() || query.family().equals(fish.getFamily()))
                .filter(fish -> query.habitat().isEmpty() || query.habitat().equals(fish.getHabitat()))
                .filter(fish -> needle.isEmpty() || searchable(fish).contains(needle)).toList());
        Comparator<Fish> comparator;
        if (query.sortKey() == FishQuery.SortKey.MAX_LENGTH_CM) {
            Comparator<java.math.BigDecimal> lengths = Comparator.naturalOrder();
            if (query.descending()) {
                lengths = lengths.reversed();
            }
            comparator = Comparator.comparing(Fish::getMaxLengthCm, Comparator.nullsLast(lengths));
        } else {
            Collator collator = Collator.getInstance(Locale.CHINA);
            comparator = switch (query.sortKey()) {
                case NAME_CN -> Comparator.comparing(Fish::getNameCn, collator);
                case SCIENTIFIC_NAME -> Comparator.comparing(Fish::getScientificName, collator);
                case FAMILY -> Comparator.comparing(Fish::getFamily, collator);
                case HABITAT -> Comparator.comparing(Fish::getHabitat, collator);
                default -> Comparator.comparing(Fish::getId, String.CASE_INSENSITIVE_ORDER);
            };
            if (query.descending()) {
                comparator = comparator.reversed();
            }
        }
        selected.sort(comparator.thenComparing(Fish::getId, String.CASE_INSENSITIVE_ORDER));
        return new FishResult(state.revision(), selected);
    }

    private static Fish find(RepositoryState state, String id) throws ServiceException {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,20}")) {
            throw invalid("Invalid fish id");
        }
        return state.fishes().stream().filter(fish -> sameId(fish.getId(), id)).findFirst()
                .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Fish not found: " + id));
    }

    private static Fish validateFish(Fish draft) throws ServiceException {
        if (draft == null) {
            throw invalid("Fish must not be null");
        }
        try {
            // 固化子类 getter，然后进行同一套验证；不能校验一个值却提交另一个值。
            Fish fish = new RepositoryState(0, List.of(draft), List.of(), List.of()).fishes().get(0);
            if (!fish.getId().matches("[A-Za-z0-9_-]{1,20}")) {
                throw invalid("Fish id must match [A-Za-z0-9_-]{1,20}");
            }
            length(fish.getNameCn(), 60, "nameCn");
            length(fish.getScientificName(), 120, "scientificName");
            length(fish.getFamily(), 40, "family");
            length(fish.getHabitat(), 40, "habitat");
            length(fish.getDescription(), 2000, "description");
            length(fish.getSourceRef(), 500, "sourceRef");
            // 仅验证可表示范围；绝不将客户端 Double 转换结果写回后端 BigDecimal。
            FishAdapter.toClient(fish);
            return fish;
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "Invalid fish: " + ex.getMessage(), ex);
        }
    }

    private static List<Fish> validateAll(List<Fish> source) throws ServiceException {
        List<Fish> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Fish fish : source) {
            Fish validated = validateFish(fish);
            if (!ids.add(key(validated.getId()))) {
                throw new ServiceException(ErrorCode.DUPLICATE_ID, "Duplicate fish id: " + validated.getId());
            }
            result.add(validated);
        }
        return List.copyOf(result);
    }

    private static void length(String value, int maximum, String field) throws ServiceException {
        if (value.length() > maximum) {
            throw invalid(field + " exceeds " + maximum + " characters");
        }
    }

    private static String message(String value, int maximum, String field) throws ServiceException {
        if (value == null || value.isBlank() || value.length() > maximum || value.codePoints().anyMatch(code -> !(code == 9 || code == 10 || code == 13 || code >= 0x20 && code <= 0xD7FF || code >= 0xE000 && code <= 0xFFFD || code >= 0x10000 && code <= 0x10FFFF))) {
            throw invalid(field + " must contain 1-" + maximum + " characters");
        }
        return value.trim();
    }

    private static String searchable(Fish fish) {
        return String.join(" ", fish.getId(), fish.getNameCn(), fish.getScientificName(), fish.getFamily(),
                fish.getHabitat(), fish.getSourceRef(), fish.getDescription()).toLowerCase(Locale.ROOT);
    }

    private static void different(List<String> fields, String name, Object left, Object right) {
        if (!Objects.equals(left, right)) {
            fields.add(name);
        }
    }

    private static boolean sameId(String left, String right) {
        return key(left).equals(key(right));
    }

    private static String key(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    private String now() {
        return Instant.now(clock).toString();
    }

    private void log(AuthenticatedUser user, String action, String outcome) throws IOException {
        events.append(new SecurityEvent(now(), user.username(), action, outcome));
    }

    private <T> T execute(SessionCredentials credentials, Permission permission, String action, Operation<T> operation)
            throws ServiceException {
        AuthenticatedUser user = authentication.require(credentials, permission);
        try {
            return operation.run(user);
        } catch (ServiceException ex) {
            failure(user, action, ex);
            throw ex;
        } catch (RevisionConflictException ex) {
            ServiceException conflict = new ServiceException(ErrorCode.CONFLICT, ex.getMessage(), ex);
            failure(user, action, conflict);
            throw conflict;
        } catch (IOException ex) {
            ServiceException failure = new ServiceException(ErrorCode.STORAGE_FAILURE, "Storage operation failed", ex);
            failure(user, action, failure);
            throw failure;
        } catch (IllegalArgumentException | NullPointerException ex) {
            ServiceException invalid = new ServiceException(ErrorCode.INVALID_ARGUMENT, "Invalid request", ex);
            failure(user, action, invalid);
            throw invalid;
        }
    }

    private void failure(AuthenticatedUser user, String action, ServiceException original) {
        try {
            log(user, action, "FAILED " + original.code());
        } catch (IOException loggingFailure) {
            // 原始失败仍需报告；日志失败作为 suppressed 异常交给服务器诊断，不能伪报成功。
            original.addSuppressed(loggingFailure);
        }
    }

    @FunctionalInterface
    private interface Operation<T> {
        T run(AuthenticatedUser user) throws IOException;
    }

    private static ServiceException invalid(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }
}