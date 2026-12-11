package com.oceanfish.data;

import com.oceanfish.model.AuditEntry;
import com.oceanfish.model.Comment;
import com.oceanfish.model.Fish;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/** 可执行的数据层回归检查，不依赖窗口或第三方测试框架。 */
public final class DataStoreTest {
    private DataStoreTest() {
    }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("oceanfish-data-");
        try {
            testCsvEscaping();
            testMalformedCsv();
            testFishRoundtrip(directory);
            testFishValidation();
            testFailedSavePreservesData(directory);
            testCommentPersistence(directory);
            testAuditPersistence(directory);
            testFailedAuditPreservesMemory(directory);
            check(SampleData.fish().size() == 10, "classpath sample data should load");
            System.out.println("DataStoreTest: 9 groups passed.");
        } finally {
            deleteTree(directory);
        }
    }

    private static void testCsvEscaping() {
        List<String> values = List.of("中文", "a,b", "a\"b", "line1\r\nline2", "", "  spaces  ");
        check(CsvUtil.parse(CsvUtil.toLine(values)).equals(List.of(values)), "quoted CSV should roundtrip");
        check(CsvUtil.parse("a,b,\r\n\r\nc,d,\n").equals(List.of(
                List.of("a", "b", ""), List.of("c", "d", ""))), "trailing empty fields should remain");
        check(CsvUtil.parse("\"\"").equals(List.of(List.of(""))), "quoted empty field is a record");
        check(CsvUtil.parse("").isEmpty(), "empty CSV is empty");
    }

    private static void testMalformedCsv() {
        for (String malformed : List.of("\"unclosed", "abc\"def", "\"closed\"tail", "\"x\"\"")) {
            try {
                CsvUtil.parse(malformed);
                throw new AssertionError("malformed CSV accepted: " + malformed);
            } catch (IllegalArgumentException expected) {
                // 明确拒绝，而不是将损坏的内容修补为合法数据。
            }
        }
    }

    private static void testFishRoundtrip(Path directory) throws Exception {
        Fish tricky = new Fish("T-01", "测试鱼", "Testus, \"quoted\"", "测试科", "近岸", null,
                "第一行\n第二行,\"说明\"", "https://example.org/fish/1");
        Path file = directory.resolve("fish.csv");
        FishStore.save(file, List.of(tricky));
        check(FishStore.load(file).equals(List.of(tricky)), "fish contents should roundtrip exactly");
        check(FishStore.fromCsv("\uFEFF" + FishStore.toCsv(List.of(tricky))).equals(List.of(tricky)),
                "UTF-8 BOM should be accepted");
        FishStore.save(file, List.of());
        check(FishStore.load(file).isEmpty(), "header-only fish file should represent an empty workspace");
        String header = FishStore.toCsv(List.of());
        for (String unknown : List.of("", "未知", "-")) {
            Fish fish = FishStore.fromCsv(header + "T-01,测试鱼,Testus,测试科,近岸," + unknown
                    + ",说明,https://example.org\n").get(0);
            check(fish.maxLengthCm() == null, "unknown length should remain null");
        }
    }

    private static void testFishValidation() throws Exception {
        String header = FishStore.toCsv(List.of());
        for (String invalid : List.of("NaN", "Infinity", "-Infinity", "0", "-1", "10001", "oops")) {
            expectIo(() -> FishStore.fromCsv(header + "T-01,测试鱼,Testus,测试科,近岸," + invalid
                    + ",说明,https://example.org\n"), "invalid length " + invalid);
        }
        String row = "T-01,测试鱼,Testus,测试科,近岸,10,说明,https://example.org\n";
        expectIo(() -> FishStore.fromCsv(header + row + row.replace("T-01", "t-01")), "duplicate IDs");
        expectIo(() -> FishStore.fromCsv(header + "T-01,缺失列\n"), "wrong column count");
        expectIo(() -> FishStore.fromCsv(header + row.replace("测试鱼", "")), "blank required field");
        expectIo(() -> FishStore.fromCsv(header + row.replace("https://example.org", "broken")), "bad URL");
        expectIo(() -> FishStore.fromCsv(header + "\"unclosed"), "malformed quoted fish data");
        expectIo(() -> FishStore.fromCsv("wrong,header\n"), "wrong header");
    }

    private static void testFailedSavePreservesData(Path directory) throws Exception {
        Path file = directory.resolve("preserved.csv");
        Fish original = SampleData.fish().get(0);
        FishStore.save(file, List.of(original));
        byte[] previous = Files.readAllBytes(file);
        expectIo(() -> FishStore.save(file, List.of(original, original)), "invalid replacement");
        check(java.util.Arrays.equals(previous, Files.readAllBytes(file)), "failed save must preserve original bytes");

        Path occupied = Files.createDirectory(directory.resolve("occupied.csv"));
        Path sentinel = Files.writeString(occupied.resolve("keep.txt"), "keep", StandardCharsets.UTF_8);
        expectIo(() -> FishStore.save(occupied, List.of(original)), "atomic replacement failure");
        check(Files.readString(sentinel).equals("keep"), "failed move must preserve target");
        try (var files = Files.list(directory)) {
            check(files.noneMatch(path -> path.getFileName().toString().startsWith(".oceanfish-")),
                    "failed save should remove temporary files");
        }
    }

    private static void testCommentPersistence(Path directory) throws Exception {
        Path file = directory.resolve("comments.csv");
        CommentStore store = new CommentStore(file);
        check(store.load().isEmpty(), "missing comment file should be empty");
        Comment comment = new Comment("C-1", "F0001", "用户", "访客", "2026-12-11 12:00:00", "第一行,\"批注\"\n第二行");
        store.save(List.of(comment));
        check(new CommentStore(file).load().equals(List.of(comment)), "comments must survive reopen");
        byte[] previous = Files.readAllBytes(file);
        expectIo(() -> store.save(List.of(comment, comment)), "duplicate comment IDs");
        check(java.util.Arrays.equals(previous, Files.readAllBytes(file)), "failed comment save must preserve file");
        store.save(List.of());
        check(store.load().isEmpty(), "empty comments should roundtrip");
        Files.writeString(file, "id,fishId,author,role,createdAt,text\nC1,F1,user,role,time\n");
        expectIo(store::load, "malformed comment row");
        Files.writeString(file, "id,fishId,author,role,createdAt,text\n"
                + "C1,F1,user,role,time,text\n C1 ,F1,user,role,time,text\n");
        expectIo(store::load, "comment IDs duplicated after trimming");
    }

    private static void testAuditPersistence(Path directory) throws Exception {
        Path file = directory.resolve("audit.csv");
        AuditLog log = new AuditLog(file);
        AuditEntry entry = new AuditEntry("2026-12-11 12:00:00", "用户", "测试", "逗号,引号\"\n换行");
        log.add(entry);
        check(new AuditLog(file).entries().equals(List.of(entry)), "audit must survive reopen");
        try {
            log.entries().clear();
            throw new AssertionError("audit snapshot should be immutable");
        } catch (UnsupportedOperationException expected) {
            // 不允许通过返回集合绕过持久化。
        }
        Files.writeString(file, "broken\n");
        try {
            new AuditLog(file);
            throw new AssertionError("corrupt audit must fail visibly");
        } catch (UncheckedIOException expected) {
            // 当前服务接口没有 checked IOException，以 unchecked 包装明确报告。
        }
    }

    private static void testFailedAuditPreservesMemory(Path directory) throws Exception {
        Path file = directory.resolve("blocked-audit.csv");
        AuditLog log = new AuditLog(file);
        Files.createDirectory(file);
        Files.writeString(file.resolve("keep.txt"), "keep");
        try {
            log.add(new AuditEntry("time", "user", "action", "detail"));
            throw new AssertionError("failed audit write must be visible");
        } catch (UncheckedIOException expected) {
            check(log.entries().isEmpty(), "failed audit write must not publish in-memory entry");
            check(Files.readString(file.resolve("keep.txt")).equals("keep"), "failed audit must preserve target");
        }
    }

    private static void expectIo(IoAction action, String label) throws Exception {
        try {
            action.run();
            throw new AssertionError("expected IOException: " + label);
        } catch (IOException expected) {
            // 失败必须被调用者识别。
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        Path absolute = directory.toAbsolutePath().normalize();
        if (!absolute.getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize())
                || !absolute.getFileName().toString().startsWith("oceanfish-data-")) {
            throw new IOException("Refusing to clean an unexpected test directory: " + absolute);
        }
        try (var paths = Files.walk(absolute)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    @FunctionalInterface
    private interface IoAction {
        void run() throws Exception;
    }
}
