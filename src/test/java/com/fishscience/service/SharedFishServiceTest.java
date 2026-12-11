package com.fishscience.service;

import com.fishscience.auth.Account;
import com.fishscience.auth.AuthService;
import com.fishscience.auth.FileAccountRepository;
import com.fishscience.auth.FileSecurityEventLog;
import com.fishscience.auth.Permission;
import com.fishscience.auth.Role;
import com.fishscience.auth.SecurityEvent;
import com.fishscience.auth.SecurityEventSink;
import com.fishscience.auth.SessionCredentials;
import com.fishscience.exchange.BackupData;
import com.fishscience.exchange.BackupStore;
import com.fishscience.exchange.FileBackupStore;
import com.fishscience.exchange.FishCsvCodec;
import com.fishscience.model.Fish;
import com.fishscience.persistence.FileStateRepository;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.StateRepository;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 真实文件仓库上的共享业务验收；故障包装器只在提交边界注入失败。 */
public final class SharedFishServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-11T08:00:00Z"), ZoneOffset.UTC);
    private static List<Account> accounts;

    private SharedFishServiceTest() {
    }

    public static void main(String[] args) throws Exception {
        accounts = List.of(Account.create("admin", "管理员", Role.ADMIN, "admin-secret".toCharArray()),
                Account.create("editor", "编辑员", Role.EDITOR, "editor-secret".toCharArray()),
                Account.create("viewer", "访客", Role.VIEWER, "viewer-secret".toCharArray()));
        Path root = Files.createTempDirectory("fishscience-business-");
        try {
            testPermissions(root.resolve("permissions"));
            testCrudAndPersistence(root.resolve("crud"));
            testQueryCompareStats(root.resolve("queries"));
            testValidation(root.resolve("validation"));
            testImportExport(root.resolve("exchange"));
            testBackupRestore(root.resolve("restore"));
            testFailedStorage(root.resolve("storage-failure"));
            testFailedBackups(root.resolve("backup-failure"));
            testInvalidRestore(root.resolve("invalid-restore"));
            testConcurrentModification(root.resolve("concurrent"));
            testSessionAndChat(root.resolve("sessions"));
            testSecurityLogFailure(root.resolve("log-failure"));
            System.out.println("SharedFishServiceTest: 12 groups passed.");
        } finally {
            Path absolute = root.toAbsolutePath().normalize();
            if (!absolute.getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize())
                    || !absolute.getFileName().toString().startsWith("fishscience-business-")) {
                throw new IOException("Unexpected test cleanup path: " + absolute);
            }
            try (var paths = Files.walk(absolute)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static void testPermissions(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            check(f.service.list(f.viewer, FishQuery.all()).fishes().size() == 10, "viewer can read");
            List<Action> denied = List.of(
                    () -> f.service.create(f.viewer, f.revision(), fish("NEW", "10", "新增")),
                    () -> f.service.update(f.viewer, f.revision(), "F0001", fish("F0001", "10", "更新")),
                    () -> f.service.delete(f.viewer, f.revision(), "F0001"),
                    () -> f.service.importCsv(f.viewer, f.revision(), "invalid"),
                    () -> f.service.backup(f.viewer, f.revision()),
                    () -> f.service.listBackups(f.viewer),
                    () -> f.service.restore(f.viewer, f.revision(), "invalid"),
                    () -> f.service.audit(f.viewer),
                    () -> f.service.securityLog(f.viewer),
                    () -> f.service.restore(f.editor, f.revision(), "invalid"),
                    () -> f.service.audit(f.editor),
                    () -> f.service.securityLog(f.editor));
            for (Action action : denied) {
                unchanged(f, ErrorCode.FORBIDDEN, action);
            }
            SessionCredentials fake = new SessionCredentials("forged", "admin");
            for (Action action : List.<Action>of(
                    () -> f.service.list(fake, FishQuery.all()),
                    () -> f.service.get(fake, "F0001"),
                    () -> f.service.compare(fake, "F0001", "F0002"),
                    () -> f.service.stats(fake),
                    () -> f.service.exportCsv(fake, FishQuery.all()),
                    () -> f.service.create(fake, f.revision(), fish("X", "1", "新增")),
                    () -> f.service.update(fake, f.revision(), "F0001", fish("F0001", "1", "改")),
                    () -> f.service.delete(fake, f.revision(), "F0001"),
                    () -> f.service.importCsv(fake, f.revision(), "bad"),
                    () -> f.service.addComment(fake, f.revision(), "F0001", "批注"),
                    () -> f.service.prepareChat(fake, "聊天"),
                    () -> f.service.backup(fake, f.revision()),
                    () -> f.service.listBackups(fake),
                    () -> f.service.restore(fake, f.revision(), "bad"),
                    () -> f.service.audit(fake),
                    () -> f.service.securityLog(fake))) {
                unchanged(f, ErrorCode.UNAUTHENTICATED, action);
            }
            check(f.service.securityLog(f.admin).stream().anyMatch(event -> event.action().startsWith("PERMISSION_") && event.outcome().equals("REJECTED")), "permission denial should be logged");
        }
    }

    private static void testCrudAndPersistence(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            Fish original = fish("NEW", "12.1234567890123456789", "来源 <tag>\n完整说明");
            FishResult created = f.service.create(f.editor, 0, original);
            check(created.revision() == 1 && created.fishes().size() == 11, "create commits");
            check(f.service.get(f.viewer, "new").fish().getMaxLengthCm().equals(original.getMaxLengthCm()),
                    "business does not round exact decimals through Double");
            CommentResult comment = f.service.addComment(f.viewer, 1, "new", "共享批注\n第二行");
            check(comment.comment().author().equals("访客") && comment.comment().role().equals("VIEWER"),
                    "comment identity comes from session");
            check(comment.comment().createdAt().equals(CLOCK.instant().toString()), "server comment time");
            Fish changed = fish("NEW", null, "更新说明");
            f.service.update(f.editor, 2, "NEW", changed);
            check(f.service.get(f.viewer, "NEW").comments().size() == 1, "update keeps comments");
            f.service.delete(f.editor, 3, "NEW");
            check(f.repository.snapshot().comments().isEmpty(), "delete atomically removes comments");
            check(f.service.audit(f.admin).size() == 4, "one audit record for each mutation");
            check(f.service.audit(f.admin).get(0).user().equals("editor"), "audit uses server username");
            f.base.close();
            try (FileStateRepository reopened = FileStateRepository.open(f.statePath)) {
                check(reopened.snapshot().revision() == 4 && reopened.snapshot().fishes().size() == 10,
                        "changes survive reopening");
                check(reopened.snapshot().comments().isEmpty() && reopened.snapshot().auditEntries().size() == 4,
                        "comments and audit survive reopening");
            }
        }
    }

    private static void testQueryCompareStats(Path path) throws Exception {
        List<Fish> seed = List.of(fish("Z", "1.0000000000000000001", "匹配说明"),
                fish("A", "1.0000000000000000002", "另一说明"), fish("N", null, "未知"));
        try (Fixture f = new Fixture(path, seed)) {
            for (boolean descending : List.of(false, true)) {
                List<Fish> sorted = f.service.list(f.viewer,
                        new FishQuery("", "", "", FishQuery.SortKey.MAX_LENGTH_CM, descending)).fishes();
                check(sorted.get(2).getId().equals("N"), "unknown length always last");
                check(sorted.get(0).getId().equals(descending ? "A" : "Z"), "exact decimal sort");
            }
            check(f.service.list(f.viewer, new FishQuery("匹配", "测试科", "近岸", null, false))
                    .fishes().size() == 1, "combined filters");
            check(f.service.list(f.viewer, new FishQuery("", "missing", "", null, false)).fishes().isEmpty(),
                    "empty result");
            check(f.service.stats(f.viewer).total() == 3, "stats always use full dataset");
            check(f.service.stats(f.viewer).byFamily().get("测试科") == 3, "family totals");
            FishComparison comparison = f.service.compare(f.viewer, "Z", "A");
            check(comparison.differentFields().contains("maxLengthCm"), "comparison keeps decimal precision");
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.compare(f.viewer, "Z", "z"));
            unchanged(f, ErrorCode.NOT_FOUND, () -> f.service.get(f.viewer, "MISSING"));
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.list(f.viewer, null));
        }
    }

    private static void testValidation(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            for (Fish invalid : List.of(fish(" F1", "1", "说明"), fish("X", "0", "说明"),
                    fish("X", "-1", "说明"), fish("X", "10001", "说明"), fish("X", "1E-1000", "说明"),
                    fish("X", "1", "x".repeat(2001)), fish("X", "1", " "),
                    new Fish("X", "测试", "Testus", "科", "海", BigDecimal.ONE, "file:///private", "说明"))) {
                unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.create(f.editor, f.revision(), invalid));
            }
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.create(f.editor, f.revision(), null));
            unchanged(f, ErrorCode.DUPLICATE_ID,
                    () -> f.service.create(f.editor, f.revision(), fish("f0001", "1", "重复")));
            unchanged(f, ErrorCode.INVALID_ARGUMENT,
                    () -> f.service.update(f.editor, f.revision(), "F0001", fish("RENAMED", "1", "改名")));
            unchanged(f, ErrorCode.NOT_FOUND, () -> f.service.delete(f.editor, f.revision(), "MISSING"));
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.create(f.editor, -1, fish("X", "1", "新")));
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.addComment(f.viewer, f.revision(), "F0001", " "));
            unchanged(f, ErrorCode.INVALID_ARGUMENT,
                    () -> f.service.addComment(f.viewer, f.revision(), "F0001", "x".repeat(2001)));
        }
    }

    private static void testImportExport(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            f.service.addComment(f.viewer, 0, "F0001", "保留");
            f.service.addComment(f.viewer, 1, "F0002", "将被移除");
            List<Fish> replacement = List.of(fish("F0001", "12.1234567890123456789", "保留编号"),
                    fish("NEW", null, "新记录"));
            f.service.importCsv(f.editor, 2, FishCsvCodec.encode(replacement));
            check(f.repository.snapshot().fishes().size() == 2 && f.repository.snapshot().comments().size() == 1,
                    "whole import removes orphan comments");
            ExportResult exported = f.service.exportCsv(f.viewer, new FishQuery("保留编号", "", "", null, false));
            check(exported.revision() == 3 && f.revision() == 3, "export does not change version");
            List<Fish> parsed = FishCsvCodec.decode(exported.csv());
            check(parsed.size() == 1 && parsed.get(0).getMaxLengthCm().equals(replacement.get(0).getMaxLengthCm()),
                    "filtered export preserves decimal precision");
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.importCsv(f.editor, f.revision(), "broken"));
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.importCsv(f.editor, f.revision(),
                    FishCsvCodec.encode(List.of(fish("X", "10001", "非法范围")))));
            f.service.importCsv(f.editor, 3, FishCsvCodec.encode(List.of()));
            check(f.repository.snapshot().fishes().isEmpty() && f.repository.snapshot().comments().isEmpty(),
                    "empty import is valid and clears comments");
        }
    }

    private static void testBackupRestore(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            f.service.addComment(f.viewer, 0, "F0001", "备份批注");
            BackupResult backup = f.service.backup(f.editor, 1);
            check(backup.revision() == 2 && f.service.listBackups(f.editor).contains(backup.id()), "backup audited");
            f.service.delete(f.editor, 2, "F0001");
            List<com.fishscience.persistence.StoredAuditEntry> previousAudit = f.repository.snapshot().auditEntries();
            RestoreResult restored = f.service.restore(f.admin, 3, backup.id());
            check(restored.revision() == 4 && restored.fishCount() == 10, "restore increments current version");
            check(f.service.get(f.viewer, "F0001").comments().size() == 1, "restore includes comments");
            check(f.service.audit(f.admin).containsAll(previousAudit) && f.service.audit(f.admin).size() == 4,
                    "restore keeps current audit and appends one event");
            check(!restored.safetyBackupId().equals(backup.id()), "separate safety backup");
            BackupData safety = f.backups.delegate.load(restored.safetyBackupId());
            check(safety.fishes().size() == 9 && safety.comments().isEmpty(), "safety backup contains pre-restore data");
            check(f.auth.require(f.admin, Permission.RESTORE).username().equals("admin"), "restore does not change accounts");
            check(f.service.audit(f.admin).get(3).detail().contains(restored.safetyBackupId()), "safety id in audit");
        }
    }

    private static void testFailedStorage(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            BackupResult backup = f.service.backup(f.editor, 0);
            f.repository.fail = true;
            for (Action action : List.<Action>of(
                    () -> f.service.create(f.editor, f.revision(), fish("X", "1", "新")),
                    () -> f.service.update(f.editor, f.revision(), "F0001", fish("F0001", "1", "改")),
                    () -> f.service.delete(f.editor, f.revision(), "F0001"),
                    () -> f.service.addComment(f.viewer, f.revision(), "F0001", "新批注"),
                    () -> f.service.importCsv(f.editor, f.revision(), FishCsvCodec.encode(List.of())),
                    () -> f.service.backup(f.editor, f.revision()),
                    () -> f.service.restore(f.admin, f.revision(), backup.id()))) {
                unchanged(f, ErrorCode.STORAGE_FAILURE, action);
            }
            f.repository.fail = false;
            f.service.create(f.editor, f.revision(), fish("X", "1", "恢复写入"));
            check(f.revision() == 2, "failed writes do not consume versions");
        }
    }

    private static void testFailedBackups(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            BackupResult backup = f.service.backup(f.editor, 0);
            f.backups.fail = true;
            unchanged(f, ErrorCode.STORAGE_FAILURE, () -> f.service.backup(f.editor, f.revision()));
            unchanged(f, ErrorCode.STORAGE_FAILURE, () -> f.service.restore(f.admin, f.revision(), backup.id()));
        }
    }

    private static void testInvalidRestore(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.restore(f.admin, f.revision(), "../state.xml"));
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.restore(f.admin, f.revision(), "abc"));
            unchanged(f, ErrorCode.NOT_FOUND, () -> f.service.restore(f.admin, f.revision(),
                    "backup-00000000000000000000000000000000.xml"));
            String invalidRange = f.backups.delegate.create(new BackupData(List.of(fish("X", "10001", "范围")), List.of()));
            int count = f.backups.delegate.list().size();
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.restore(f.admin, f.revision(), invalidRange));
            check(f.backups.delegate.list().size() == count, "validate restored data before safety backup");
            BackupResult backup = f.service.backup(f.editor, 0);
            Files.writeString(f.backupPath.resolve(backup.id()), "broken XML", StandardCharsets.UTF_8);
            unchanged(f, ErrorCode.STORAGE_FAILURE, () -> f.service.restore(f.admin, f.revision(), backup.id()));
            check(f.backups.delegate.list().size() == count + 1, "corrupt backup creates no safety archive");
        }
    }

    private static void testConcurrentModification(Path path) throws Exception {
        try (Fixture f = new Fixture(path); var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger success = new AtomicInteger();
            AtomicInteger conflict = new AtomicInteger();
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final String id = "N" + i;
                futures.add(pool.submit(() -> {
                    try {
                        check(start.await(5, TimeUnit.SECONDS), "start barrier");
                        f.service.create(f.editor, 0, fish(id, "1", "并发"));
                        success.incrementAndGet();
                    } catch (ServiceException ex) {
                        if (ex.code() != ErrorCode.CONFLICT) { throw new RuntimeException(ex); }
                        conflict.incrementAndGet();
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }));
            }
            start.countDown();
            for (var future : futures) { future.get(10, TimeUnit.SECONDS); }
            check(success.get() == 1 && conflict.get() == 1, "one concurrent edit wins");
            check(f.revision() == 1 && f.service.audit(f.admin).size() == 1, "one audit and one version");
            unchanged(f, ErrorCode.CONFLICT, () -> f.service.delete(f.editor, 0, "F0001"));
        }
    }

    private static void testSessionAndChat(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            ChatMessage message = f.service.prepareChat(f.viewer, "你好\n第二行");
            check(message.username().equals("viewer") && message.role() == Role.VIEWER, "server chat identity");
            check(message.createdAt().equals(CLOCK.instant().toString()) && !message.id().isBlank(), "server chat metadata");
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.prepareChat(f.viewer, " "));
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.prepareChat(f.viewer, "\uD800"));
            unchanged(f, ErrorCode.INVALID_ARGUMENT, () -> f.service.prepareChat(f.viewer, "x".repeat(501)));
            SessionCredentials stolen = new SessionCredentials("other-connection", f.admin.token());
            unchanged(f, ErrorCode.UNAUTHENTICATED, () -> f.service.audit(stolen));
            f.auth.logout(f.editor);
            unchanged(f, ErrorCode.UNAUTHENTICATED, () -> f.service.create(f.editor, f.revision(), fish("X", "1", "新")));
            f.auth.disconnect(f.viewer.connectionId());
            unchanged(f, ErrorCode.UNAUTHENTICATED, () -> f.service.list(f.viewer, FishQuery.all()));
            SessionCredentials inFlight = f.auth.login("in-flight", "editor", "editor-secret".toCharArray());
            f.repository.entered = new CountDownLatch(1);
            f.repository.release = new CountDownLatch(1);
            try (var pool = Executors.newSingleThreadExecutor()) {
                var pending = pool.submit(() -> f.service.create(inFlight, 0, fish("FLIGHT", "1", "已授权请求")));
                try {
                    check(f.repository.entered.await(5, TimeUnit.SECONDS), "in-flight transaction reached commit");
                    f.auth.logout(inFlight);
                } finally {
                    f.repository.release.countDown();
                }
                check(pending.get(10, TimeUnit.SECONDS).revision() == 1, "already authorized request may finish after logout");
            }
            unchanged(f, ErrorCode.UNAUTHENTICATED, () -> f.service.list(inFlight, FishQuery.all()));
        }
    }

    private static void testSecurityLogFailure(Path path) throws Exception {
        try (Fixture f = new Fixture(path)) {
            f.events.fail = true;
            unchanged(f, ErrorCode.STORAGE_FAILURE, () -> f.service.exportCsv(f.viewer, FishQuery.all()));
            unchanged(f, ErrorCode.STORAGE_FAILURE, () -> f.service.prepareChat(f.viewer, "消息"));
            ServiceException invalid = expect(ErrorCode.INVALID_ARGUMENT,
                    () -> f.service.create(f.editor, f.revision(), fish("X", "10001", "非法")));
            check(invalid.getSuppressed().length == 1, "primary failure retained when security logging also fails");
            f.service.create(f.editor, 0, fish("AUDITED", "1", "业务审计与状态原子提交"));
            check(f.revision() == 1 && f.service.audit(f.admin).size() == 1,
                    "independent security log failure does not lose transactional business audit");
        }
    }

    private static Fish fish(String id, String length, String description) {
        return new Fish(id, "测试鱼", "Testus testus", "测试科", "近岸",
                length == null ? null : new BigDecimal(length), "https://example.org/?a=1&b=2", description);
    }

    private static void unchanged(Fixture f, ErrorCode expected, Action action) throws Exception {
        RepositoryState before = f.repository.snapshot();
        byte[] bytes = Files.readAllBytes(f.statePath.resolve("state.xml"));
        expect(expected, action);
        check(f.repository.snapshot() == before, "failed operation must preserve complete in-memory state");
        check(Arrays.equals(bytes, Files.readAllBytes(f.statePath.resolve("state.xml"))), "failed operation preserves bytes");
    }

    private static ServiceException expect(ErrorCode expected, Action action) throws Exception {
        try {
            action.run();
        } catch (ServiceException ex) {
            check(ex.code() == expected, "expected " + expected + ", got " + ex.code() + ": " + ex.getMessage());
            return ex;
        }
        throw new AssertionError("expected " + expected);
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }

    @FunctionalInterface
    private interface Action { void run() throws Exception; }

    private static final class FailingRepository implements StateRepository {
        private final StateRepository delegate;
        private volatile boolean fail;
        private CountDownLatch entered;
        private CountDownLatch release;
        FailingRepository(StateRepository delegate) { this.delegate = delegate; }
        public RepositoryState snapshot() throws IOException { return delegate.snapshot(); }
        public RepositoryState commit(long version, RepositoryState state) throws IOException {
            if (fail) { throw new IOException("Injected transaction/audit storage failure"); }
            if (entered != null) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) { throw new IOException("Commit barrier timed out"); }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Commit interrupted", ex);
                }
            }
            return delegate.commit(version, state);
        }
        public void close() throws IOException { delegate.close(); }
    }

    private static final class FailingBackups implements BackupStore {
        private final BackupStore delegate;
        private boolean fail;
        FailingBackups(BackupStore delegate) { this.delegate = delegate; }
        public String create(BackupData data) throws IOException {
            if (fail) { throw new IOException("Injected backup failure"); }
            return delegate.create(data);
        }
        public BackupData load(String id) throws IOException { return delegate.load(id); }
        public List<String> list() throws IOException { return delegate.list(); }
    }

    private static final class ToggleEvents implements SecurityEventSink {
        private final SecurityEventSink delegate;
        private boolean fail;
        ToggleEvents(SecurityEventSink delegate) { this.delegate = delegate; }
        public void append(SecurityEvent event) throws IOException {
            if (fail) { throw new IOException("Injected security log failure"); }
            delegate.append(event);
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final Path statePath;
        private final Path backupPath;
        private final FileStateRepository base;
        private final FailingRepository repository;
        private final FailingBackups backups;
        private final ToggleEvents events;
        private final AuthService auth;
        private final SharedFishService service;
        private final SessionCredentials admin;
        private final SessionCredentials editor;
        private final SessionCredentials viewer;

        Fixture(Path path) throws Exception { this(path, null); }
        Fixture(Path path, List<Fish> seed) throws Exception {
            Files.createDirectories(path);
            statePath = path.resolve("state");
            backupPath = path.resolve("backups");
            base = seed == null ? FileStateRepository.open(statePath) : FileStateRepository.open(statePath, () -> seed);
            repository = new FailingRepository(base);
            backups = new FailingBackups(new FileBackupStore(backupPath));
            FileSecurityEventLog log = new FileSecurityEventLog(path.resolve("security.csv"));
            events = new ToggleEvents(log);
            auth = new AuthService(FileAccountRepository.bootstrap(path.resolve("accounts.properties"), accounts), events, CLOCK);
            service = new SharedFishService(repository, auth, backups, events, log::read, CLOCK);
            admin = auth.login("admin-connection", "admin", "admin-secret".toCharArray());
            editor = auth.login("editor-connection", "editor", "editor-secret".toCharArray());
            viewer = auth.login("viewer-connection", "viewer", "viewer-secret".toCharArray());
        }
        long revision() throws IOException { return repository.snapshot().revision(); }
        public void close() throws IOException { base.close(); }
    }
}