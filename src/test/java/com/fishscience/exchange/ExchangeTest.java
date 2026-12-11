package com.fishscience.exchange;

import com.fishscience.model.Fish;
import com.fishscience.persistence.BackupFiles;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.StoredAuditEntry;
import com.fishscience.persistence.StoredComment;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** CSV 交换与备份边界的可执行回归检查，不依赖 Socket、窗口或数据库。 */
public final class ExchangeTest {
    private ExchangeTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("fishscience-exchange-");
        try {
            testCsvRoundtrip();
            testCsvValidation();
            testBackupCopies();
            testBackupPersistence(root.resolve("backups"));
            testBackupPathBoundary(root.resolve("paths"));
            testBackupCorruption(root.resolve("corrupt"));
            testBackupFailure(root.resolve("failure"));
            testSymbolicLinks(root.resolve("links"));
            System.out.println("ExchangeTest: 8 groups passed.");
        } finally {
            deleteTree(root);
        }
    }

    private static Fish fish(String id, BigDecimal length, String description) {
        return new Fish(id, "测试鱼", "Testus, \"quoted\"", "测试科", "近岸", length,
                "https://example.org/?source=1&lang=zh", description);
    }

    private static void testCsvRoundtrip() throws Exception {
        BigDecimal precise = new BigDecimal("12.1234567890123456789000");
        String text = "说明,\"引用\"\n第二行\r第三行\r\n 🐟";
        List<Fish> original = List.of(fish("F1", precise, text), fish("F2", null, "未知体长"));
        String csv = FishCsvCodec.encode(original);
        List<Fish> restored = FishCsvCodec.decode("\uFEFF" + csv);
        check(restored.size() == 2, "record count");
        check(restored.get(0).getMaxLengthCm().equals(precise), "exact decimal and scale must survive");
        check(restored.get(0).getDescription().equals(text), "multiline description must survive");
        check(restored.get(0).getSourceRef().equals(original.get(0).getSourceRef()), "source column mapping");
        check(restored.get(1).getMaxLengthCm() == null, "missing length must remain null");
        check(FishCsvCodec.decode(FishCsvCodec.encode(List.of())).isEmpty(), "empty runtime dataset");
        String header = FishCsvCodec.encode(List.of());
        for (String unknown : List.of("未知", "-")) {
            check(FishCsvCodec.decode(header + "F1,测试鱼,Testus,测试科,近岸," + unknown
                    + ",说明,https://example.org\n").get(0).getMaxLengthCm() == null, "unknown notation");
        }
    }

    private static void testCsvValidation() throws Exception {
        String valid = FishCsvCodec.encode(List.of(fish("F1", BigDecimal.ONE, "说明")));
        expectIo(() -> FishCsvCodec.decode("wrong,header\n"), "invalid header");
        expectIo(() -> FishCsvCodec.decode(valid + valid.substring(valid.indexOf('\n') + 1)), "duplicate ID");
        expectIo(() -> FishCsvCodec.decode(valid + valid.substring(valid.indexOf('\n') + 1)
                .replace("F1", "f1")), "case insensitive duplicate ID");
        expectIo(() -> FishCsvCodec.decode(valid.replace("F1,", " F1,")), "noncanonical ID");
        expectIo(() -> FishCsvCodec.decode(valid.replace("https://example.org/?source=1&lang=zh", "file:///local")),
                "invalid source URL");
        expectIo(() -> FishCsvCodec.decode(FishCsvCodec.encode(List.of()) + "F1,too,few\n"), "missing columns");
        expectIo(() -> FishCsvCodec.decode(FishCsvCodec.encode(List.of()) + "\"unclosed"), "malformed quotes");
        for (String invalid : List.of("NaN", "Infinity", "0", "-1", "oops")) {
            expectIo(() -> FishCsvCodec.decode(FishCsvCodec.encode(List.of())
                    + "F1,测试鱼,Testus,测试科,近岸," + invalid + ",说明,https://example.org\n"), "invalid length");
        }
        expectIo(() -> FishCsvCodec.decode(null), "null CSV");
        expectIo(() -> FishCsvCodec.encode(null), "null dataset");
        expectIo(() -> FishCsvCodec.encode(List.of(fish("F1", null, ""))), "empty description");
    }

    private static void testBackupCopies() {
        List<Fish> input = new ArrayList<>(List.of(fish("F1", null, "说明")));
        BackupData copied = new BackupData(input, List.of());
        input.clear();
        check(copied.fishes().size() == 1, "backup lists are copied");
        try {
            copied.fishes().clear();
            throw new AssertionError("backup snapshot must be immutable");
        } catch (UnsupportedOperationException expected) {
            // Callers cannot modify a prepared backup through its returned lists.
        }
        class MutableFish extends Fish {
            String name = "原名";
            MutableFish() {
                super("F2", "unused", "Testus", "科", "海", null, "https://example.org", "说明");
            }
            @Override
            public String getNameCn() {
                return name;
            }
        }
        MutableFish mutable = new MutableFish();
        BackupData snapshot = new BackupData(List.of(mutable), List.of());
        mutable.name = "篡改";
        check(snapshot.fishes().get(0).getNameCn().equals("原名"), "subclass getters must not leak mutability");
    }

    private static void testBackupPersistence(Path directory) throws Exception {
        FileBackupStore store = new FileBackupStore(directory);
        BackupData first = new BackupData(List.of(fish("F1", new BigDecimal("1.2500"), "原始")),
                List.of(new StoredComment("C1", "F1", "用户", "访客", "2026-12-11T10:00:00", "批注\r\n<&>")));
        String firstId = store.create(first);
        byte[] firstBytes = Files.readAllBytes(directory.resolve(firstId));
        String secondId = store.create(new BackupData(List.of(), List.of()));
        check(!firstId.equals(secondId), "new backups must have independent identifiers");
        check(Arrays.equals(firstBytes, Files.readAllBytes(directory.resolve(firstId))), "new backup must not overwrite old");
        BackupData loaded = new FileBackupStore(directory).load(firstId);
        check(loaded.fishes().get(0).getMaxLengthCm().equals(new BigDecimal("1.2500")), "backup decimal scale");
        check(loaded.comments().equals(first.comments()), "backup comments survive reopen");
        check(new FileBackupStore(directory).load(secondId).fishes().isEmpty(), "empty backup is valid");
        check(store.list().size() == 2 && store.list().containsAll(List.of(firstId, secondId)), "list backup IDs");
        check(Files.readString(directory.resolve(firstId)).contains("revision=\"0\""), "backup has no runtime version");
        expectIo(() -> BackupFiles.write(directory.resolve("invalid.xml"), new RepositoryState(1,
                first.fishes(), first.comments(), List.of())), "do not archive runtime revision");
        expectIo(() -> BackupFiles.write(directory.resolve("invalid.xml"), new RepositoryState(0,
                first.fishes(), first.comments(), List.of(new StoredAuditEntry("time", "user", "action", "detail")))),
                "do not archive audit history");
    }

    private static void testBackupPathBoundary(Path directory) throws Exception {
        FileBackupStore store = new FileBackupStore(directory);
        for (String invalid : List.of("../state.xml", "..\\state.xml", "/tmp/state.xml", "C:\\state.xml",
                "backup-1.xml", " backup-00000000000000000000000000000000.xml", "", "state.xml")) {
            expectIo(() -> store.load(invalid), "invalid path-like backup id");
        }
        expectIo(() -> store.load(null), "null backup id");
        expectIo(() -> store.load("backup-00000000000000000000000000000000.xml"), "missing backup");
        check(store.list().isEmpty(), "invalid reads create no files");
    }

    private static void testBackupCorruption(Path directory) throws Exception {
        FileBackupStore store = new FileBackupStore(directory);
        String id = store.create(new BackupData(List.of(fish("F1", null, "说明")), List.of()));
        Path target = directory.resolve(id);
        String valid = Files.readString(target);
        for (String broken : List.of("not XML", valid.replace("revision=\"0\"", "revision=\"1\""),
                valid.replace("<state ", "<!DOCTYPE state [<!ENTITY x SYSTEM 'file:///forbidden'>]><state "))) {
            Files.writeString(target, broken, StandardCharsets.UTF_8);
            expectIo(() -> store.load(id), "corrupt backup");
            check(Files.readString(target).equals(broken), "reading corrupt archive does not change it");
        }
    }

    private static void testBackupFailure(Path directory) throws Exception {
        FileBackupStore store = new FileBackupStore(directory);
        String id = store.create(new BackupData(List.of(), List.of()));
        byte[] old = Files.readAllBytes(directory.resolve(id));
        Path occupied = directory.resolve("occupied");
        Files.createDirectory(occupied);
        Files.writeString(occupied.resolve("keep"), "keep");
        expectIo(() -> BackupFiles.write(occupied, new RepositoryState(0, List.of(), List.of(), List.of())),
                "write into directory fails");
        check(Arrays.equals(old, Files.readAllBytes(directory.resolve(id))), "failed operation preserves old archive");
        Path invalidDirectory = directory.resolve("not-a-directory");
        Files.writeString(invalidDirectory, "keep");
        expectIo(() -> new FileBackupStore(invalidDirectory), "directory is a file");
        check(Files.readString(invalidDirectory).equals("keep"), "invalid directory does not overwrite file");
    }

    private static void testSymbolicLinks(Path directory) throws Exception {
        Files.createDirectories(directory);
        Path real = Files.createDirectory(directory.resolve("real"));
        Path linkedDirectory = directory.resolve("redirected");
        try {
            Files.createSymbolicLink(linkedDirectory, real);
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            System.out.println("[SKIP] Symbolic link creation unavailable: " + unavailable.getClass().getSimpleName());
            return;
        }
        expectIo(() -> new FileBackupStore(linkedDirectory), "linked backup directory");
        FileBackupStore store = new FileBackupStore(real);
        Path outside = Files.writeString(directory.resolve("outside.xml"), "outside");
        String linkedId = "backup-00000000000000000000000000000000.xml";
        Files.createSymbolicLink(real.resolve(linkedId), outside);
        expectIo(() -> store.load(linkedId), "linked backup file");
        expectIo(store::list, "linked backup must not be listed as valid");
        check(Files.readString(outside).equals("outside"), "linked target remains untouched");
    }

    private static void expectIo(IoAction action, String message) throws Exception {
        try {
            action.run();
            throw new AssertionError("expected IOException: " + message);
        } catch (IOException expected) {
            // Rejections must be explicit to the business layer.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        Path absolute = directory.toAbsolutePath().normalize();
        Path temporaryRoot = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        if (!absolute.getParent().equals(temporaryRoot)
                || !absolute.getFileName().toString().startsWith("fishscience-exchange-")) {
            throw new IOException("Refusing to clean unexpected test directory: " + absolute);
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