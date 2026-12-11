package com.fishscience.protocol;

import com.fishscience.auth.AuthenticatedUser;
import com.fishscience.auth.Role;
import com.fishscience.auth.SecurityEvent;
import com.fishscience.model.Fish;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.StoredAuditEntry;
import com.fishscience.persistence.StoredComment;
import com.fishscience.service.BackupResult;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.CommentResult;
import com.fishscience.service.ExportResult;
import com.fishscience.service.FishComparison;
import com.fishscience.service.FishDetail;
import com.fishscience.service.FishQuery;
import com.fishscience.service.FishResult;
import com.fishscience.service.FishStatistics;
import com.fishscience.service.RestoreResult;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 明确的 DTO 字段合同，不使用 Java 原生序列化；BigDecimal 始终直接编码。 */
public final class PayloadCodec {
    private PayloadCodec() { }

    public static List<String> query(FishQuery query) throws IOException {
        return read(() -> List.of(query.keyword(), query.family(), query.habitat(),
                query.sortKey().name(), Boolean.toString(query.descending())));
    }

    public static FishQuery readQuery(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 5);
            if (!fields.get(4).equals("true") && !fields.get(4).equals("false")) {
                throw new IOException("Invalid boolean");
            }
            return new FishQuery(fields.get(0), fields.get(1), fields.get(2),
                    FishQuery.SortKey.valueOf(fields.get(3)), Boolean.parseBoolean(fields.get(4)));
        });
    }

    public static List<String> fish(Fish fish) throws IOException {
        return read(() -> List.of(fish.getId(), fish.getNameCn(), fish.getScientificName(), fish.getFamily(),
                fish.getHabitat(), fish.getMaxLengthCm() == null ? "" : fish.getMaxLengthCm().toString(),
                fish.getSourceRef(), fish.getDescription()));
    }

    public static Fish readFish(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 8);
            if (fields.get(5).length() > 1024) { throw new IOException("Length number exceeds 1024 characters"); }
            Fish fish = new Fish(fields.get(0), fields.get(1), fields.get(2), fields.get(3), fields.get(4),
                    fields.get(5).isEmpty() ? null : new BigDecimal(fields.get(5)), fields.get(6), fields.get(7));
            return new RepositoryState(0, List.of(fish), List.of(), List.of()).fishes().get(0);
        });
    }

    public static List<String> user(AuthenticatedUser user) throws IOException {
        return read(() -> List.of(user.username(), user.displayName(), user.role().name()));
    }

    public static AuthenticatedUser readUser(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 3);
            return new AuthenticatedUser(fields.get(0), fields.get(1), Role.valueOf(fields.get(2)));
        });
    }

    public static List<String> fishResult(FishResult value) throws IOException {
        List<String> fields = new ArrayList<>(List.of(Long.toString(value.revision()), Integer.toString(value.fishes().size())));
        for (Fish fish : value.fishes()) { fields.add(NetworkProtocol.pack(fish(fish))); }
        return List.copyOf(fields);
    }

    public static FishResult readFishResult(List<String> fields) throws IOException {
        return read(() -> {
            atLeast(fields, 2);
            int count = count(fields.get(1));
            counted(fields, 2, count);
            List<Fish> fishes = new ArrayList<>();
            for (int i = 2; i < fields.size(); i++) { fishes.add(readFish(NetworkProtocol.unpack(fields.get(i)))); }
            List<Fish> validated = new RepositoryState(0, fishes, List.of(), List.of()).fishes();
            return new FishResult(revision(fields.get(0)), validated);
        });
    }

    public static List<String> fishDetail(FishDetail value) throws IOException {
        List<String> fields = new ArrayList<>(List.of(Long.toString(value.revision()), NetworkProtocol.pack(fish(value.fish())),
                Integer.toString(value.comments().size())));
        for (StoredComment comment : value.comments()) { fields.add(NetworkProtocol.pack(comment(comment))); }
        return List.copyOf(fields);
    }

    public static FishDetail readFishDetail(List<String> fields) throws IOException {
        return read(() -> {
            atLeast(fields, 3);
            counted(fields, 3, count(fields.get(2)));
            Fish fish = readFish(NetworkProtocol.unpack(fields.get(1)));
            List<StoredComment> comments = new ArrayList<>();
            for (int i = 3; i < fields.size(); i++) { comments.add(readComment(NetworkProtocol.unpack(fields.get(i)))); }
            new RepositoryState(0, List.of(fish), comments, List.of());
            return new FishDetail(revision(fields.get(0)), fish, comments);
        });
    }

    public static List<String> fishComparison(FishComparison value) throws IOException {
        List<String> fields = new ArrayList<>(List.of(Long.toString(value.revision()), NetworkProtocol.pack(fish(value.left())),
                NetworkProtocol.pack(fish(value.right())), Integer.toString(value.differentFields().size())));
        fields.addAll(value.differentFields());
        return List.copyOf(fields);
    }

    public static FishComparison readFishComparison(List<String> fields) throws IOException {
        return read(() -> {
            atLeast(fields, 4);
            counted(fields, 4, count(fields.get(3)));
            return new FishComparison(revision(fields.get(0)), readFish(NetworkProtocol.unpack(fields.get(1))),
                    readFish(NetworkProtocol.unpack(fields.get(2))), fields.subList(4, fields.size()));
        });
    }

    public static List<String> fishStatistics(FishStatistics value) throws IOException {
        return List.of(Long.toString(value.revision()), Integer.toString(value.total()),
                NetworkProtocol.pack(map(value.byFamily())), NetworkProtocol.pack(map(value.byHabitat())));
    }

    public static FishStatistics readFishStatistics(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 4);
            int total = count(fields.get(1));
            Map<String, Integer> family = readMap(NetworkProtocol.unpack(fields.get(2)));
            Map<String, Integer> habitat = readMap(NetworkProtocol.unpack(fields.get(3)));
            if (family.values().stream().mapToLong(Integer::longValue).sum() != total
                    || habitat.values().stream().mapToLong(Integer::longValue).sum() != total) {
                throw new IOException("Statistics totals disagree");
            }
            return new FishStatistics(revision(fields.get(0)), total, family, habitat);
        });
    }

    public static List<String> commentResult(CommentResult value) throws IOException {
        return List.of(Long.toString(value.revision()), NetworkProtocol.pack(comment(value.comment())));
    }

    public static CommentResult readCommentResult(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 2);
            return new CommentResult(revision(fields.get(0)), readComment(NetworkProtocol.unpack(fields.get(1))));
        });
    }

    public static List<String> backupResult(BackupResult value) throws IOException {
        return List.of(Long.toString(value.revision()), value.id());
    }

    public static BackupResult readBackupResult(List<String> fields) throws IOException {
        return read(() -> { exact(fields, 2); return new BackupResult(revision(fields.get(0)), fields.get(1)); });
    }

    public static List<String> restoreResult(RestoreResult value) throws IOException {
        return List.of(Long.toString(value.revision()), value.safetyBackupId(), Integer.toString(value.fishCount()));
    }

    public static RestoreResult readRestoreResult(List<String> fields) throws IOException {
        return read(() -> { exact(fields, 3); return new RestoreResult(revision(fields.get(0)), fields.get(1), count(fields.get(2))); });
    }

    public static List<String> exportResult(ExportResult value) throws IOException {
        return List.of(Long.toString(value.revision()), value.csv());
    }

    public static ExportResult readExportResult(List<String> fields) throws IOException {
        return read(() -> { exact(fields, 2); return new ExportResult(revision(fields.get(0)), fields.get(1)); });
    }

    public static List<String> chatMessage(ChatMessage value) throws IOException {
        return List.of(value.id(), value.username(), value.displayName(), value.role().name(), value.createdAt(), value.text());
    }

    public static ChatMessage readChatMessage(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 6);
            return new ChatMessage(fields.get(0), fields.get(1), fields.get(2), Role.valueOf(fields.get(3)), fields.get(4), fields.get(5));
        });
    }

    public static List<String> audit(List<StoredAuditEntry> values) throws IOException {
        List<String> fields = new ArrayList<>(List.of(Integer.toString(values.size())));
        for (StoredAuditEntry entry : values) {
            fields.add(NetworkProtocol.pack(List.of(entry.time(), entry.user(), entry.action(), entry.detail())));
        }
        return List.copyOf(fields);
    }

    public static List<StoredAuditEntry> readAudit(List<String> fields) throws IOException {
        return read(() -> {
            atLeast(fields, 1);
            counted(fields, 1, count(fields.get(0)));
            List<StoredAuditEntry> result = new ArrayList<>();
            for (int i = 1; i < fields.size(); i++) {
                List<String> row = NetworkProtocol.unpack(fields.get(i));
                exact(row, 4);
                result.add(new StoredAuditEntry(row.get(0), row.get(1), row.get(2), row.get(3)));
            }
            return List.copyOf(result);
        });
    }

    public static List<String> security(List<SecurityEvent> values) throws IOException {
        List<String> fields = new ArrayList<>(List.of(Integer.toString(values.size())));
        for (SecurityEvent event : values) {
            fields.add(NetworkProtocol.pack(List.of(event.time(), event.username(), event.action(), event.outcome())));
        }
        return List.copyOf(fields);
    }

    public static List<SecurityEvent> readSecurity(List<String> fields) throws IOException {
        return read(() -> {
            atLeast(fields, 1);
            counted(fields, 1, count(fields.get(0)));
            List<SecurityEvent> result = new ArrayList<>();
            for (int i = 1; i < fields.size(); i++) {
                List<String> row = NetworkProtocol.unpack(fields.get(i));
                exact(row, 4);
                result.add(new SecurityEvent(row.get(0), row.get(1), row.get(2), row.get(3)));
            }
            return List.copyOf(result);
        });
    }

    public static List<String> strings(List<String> values) throws IOException {
        return read(() -> List.copyOf(values));
    }

    public static List<String> readStrings(List<String> fields) throws IOException {
        return read(() -> List.copyOf(fields));
    }

    private static List<String> comment(StoredComment value) {
        return List.of(value.id(), value.fishId(), value.author(), value.role(), value.createdAt(), value.text());
    }

    private static StoredComment readComment(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 6);
            return new StoredComment(fields.get(0), fields.get(1), fields.get(2), fields.get(3), fields.get(4), fields.get(5));
        });
    }

    private static List<String> map(Map<String, Integer> values) {
        List<String> fields = new ArrayList<>();
        values.forEach((key, count) -> { fields.add(key); fields.add(Integer.toString(count)); });
        return fields;
    }

    private static Map<String, Integer> readMap(List<String> fields) throws IOException {
        if (fields.size() % 2 != 0) { throw new IOException("Invalid grouped count fields"); }
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < fields.size(); i += 2) {
            int count = count(fields.get(i + 1));
            if (count == 0 || fields.get(i).isBlank() || result.putIfAbsent(fields.get(i), count) != null) {
                throw new IOException("Invalid grouped count");
            }
        }
        return result;
    }

    private static void exact(List<String> fields, int size) throws IOException {
        if (fields == null || fields.size() != size) { throw new IOException("Unexpected payload field count"); }
    }

    private static void atLeast(List<String> fields, int size) throws IOException {
        if (fields == null || fields.size() < size) { throw new IOException("Missing payload fields"); }
    }

    private static void counted(List<String> fields, int prefix, int count) throws IOException {
        if ((long) prefix + count != fields.size()) { throw new IOException("Payload count does not match fields"); }
    }

    private static long revision(String value) throws IOException {
        if (!value.matches("0|[1-9][0-9]*")) { throw new IOException("Invalid revision"); }
        return Long.parseLong(value);
    }

    private static int count(String value) throws IOException {
        if (!value.matches("0|[1-9][0-9]*")) { throw new IOException("Invalid count"); }
        return Integer.parseInt(value);
    }

    private static <T> T read(Decoder<T> decoder) throws IOException {
        try {
            return decoder.decode();
        } catch (RuntimeException ex) {
            throw new IOException("Invalid DTO payload", ex);
        }
    }

    @FunctionalInterface
    private interface Decoder<T> { T decode() throws IOException; }
}