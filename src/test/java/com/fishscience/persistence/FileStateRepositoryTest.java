package com.fishscience.persistence;

import com.fishscience.model.Fish;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class FileStateRepositoryTest {
    private FileStateRepositoryTest() { }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("lock-probe")) {
            try (FileStateRepository ignored = FileStateRepository.open(Path.of(args[1]), List::of)) {
                throw new AssertionError("other process must not acquire an active repository");
            } catch (IOException expected) {
                if (!expected.getMessage().contains("already in use")) {
                    throw expected;
                }
                System.out.println("LOCK_REJECTED");
                return;
            }
        }
        Path root = Files.createTempDirectory("fishscience-state-");
        try {
            testDefaultInitialization(root.resolve("default"));
            testRoundTrip(root.resolve("roundtrip"));
            testValidationAndCopies();
            testCorruptState(root.resolve("corrupt"));
            testFailedCommit(root.resolve("failure"));
            testConcurrentCommit(root.resolve("concurrent"));
            testLockAndClose(root.resolve("lock"));
            testInitializationFailureReleasesLock(root.resolve("init-failure"));
            System.out.println("FileStateRepository tests passed (8 groups).");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static Fish fish(String id, BigDecimal length, String description) {
        return new Fish(id, "测试鱼", "Testus testus", "测试科", "近岸", length,
                "https://example.org/fish?id=1&lang=zh", description);
    }

    private static void testDefaultInitialization(Path directory) throws Exception {
        try (FileStateRepository repository = FileStateRepository.open(directory)) {
            check(repository.snapshot().revision() == 0, "initial revision");
            check(repository.snapshot().fishes().size() == 10, "initial sample records");
            check(repository.snapshot().fishes().stream().filter(f -> f.getId().equals("F0009"))
                    .findFirst().orElseThrow().getMaxLengthCm() == null, "unknown length");
        }
        try (FileStateRepository repository = FileStateRepository.open(directory, () -> {
            throw new AssertionError("existing repository must not read initial data");
        })) {
            check(repository.snapshot().fishes().size() == 10, "reload sample records");
        }
    }

    private static void testRoundTrip(Path directory) throws Exception {
        String special = "说明 <tag> & \"引号\"\n第二行\r第三行\r\n末行 🐟";
        RepositoryState old;
        try (FileStateRepository repository = FileStateRepository.open(directory,
                () -> List.of(fish("F1", null, special)))) {
            old = repository.snapshot();
            RepositoryState candidate = new RepositoryState(0,
                    List.of(fish("F1", null, special), fish("F2", new BigDecimal("1.2500"), "另一条")),
                    List.of(new StoredComment("C1", "F1", "用户", "访客", "2026-12-11T10:00:00", special)),
                    List.of(new StoredAuditEntry("2026-12-11T10:00:00", "用户", "新增", special)));
            check(repository.commit(0, candidate).revision() == 1, "commit assigns version");
            check(old.fishes().size() == 1 && old.revision() == 0, "historical snapshot stays unchanged");
            expect(RevisionConflictException.class, () -> repository.commit(0, candidate));
            expect(IllegalArgumentException.class, () -> repository.commit(1, candidate));
        }
        try (FileStateRepository repository = FileStateRepository.open(directory)) {
            RepositoryState state = repository.snapshot();
            check(state.revision() == 1 && state.fishes().size() == 2, "reload committed state");
            check(state.fishes().get(0).getDescription().equals(special), "fish text exact round trip");
            check(state.fishes().get(0).getMaxLengthCm() == null, "null length persists");
            check(state.fishes().get(1).getMaxLengthCm().equals(new BigDecimal("1.2500")), "decimal scale persists");
            check(state.comments().get(0).text().equals(special), "comment exact round trip");
            check(state.auditEntries().get(0).detail().equals(special), "audit exact round trip");
            RepositoryState empty = new RepositoryState(1, List.of(), List.of(), state.auditEntries());
            repository.commit(1, empty);
        }
        try (FileStateRepository repository = FileStateRepository.open(directory)) {
            check(repository.snapshot().fishes().isEmpty(), "empty runtime dataset is valid");
        }
    }

    private static void testValidationAndCopies() throws Exception {
        List<Fish> source = new ArrayList<>(List.of(fish("F1", BigDecimal.ONE, "说明")));
        RepositoryState copied = new RepositoryState(0, source, List.of(), List.of());
        source.clear();
        check(copied.fishes().size() == 1, "list copied");
        expect(UnsupportedOperationException.class, () -> copied.fishes().clear());
        class MutableFish extends Fish {
            String name = "原名";
            MutableFish() { super("F2", "unused", "Testus", "科", "海", null, "https://example.org", "说明"); }
            @Override public String getNameCn() { return name; }
        }
        MutableFish mutable = new MutableFish();
        RepositoryState immutable = new RepositoryState(0, List.of(mutable), List.of(), List.of());
        mutable.name = "修改";
        check(immutable.fishes().get(0).getNameCn().equals("原名"), "subclass does not leak mutability");
        expect(IllegalArgumentException.class, () -> new RepositoryState(-1, List.of(), List.of(), List.of()));
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(fish(" F1", null, "说明")), List.of(), List.of()));
        expect(IllegalArgumentException.class,
                () -> new StoredComment(" C1", "F1", "作者", "访客", "时间", "文本"));
        expect(IllegalArgumentException.class,
                () -> new StoredComment("C1", "F1 ", "作者", "访客", "时间", "文本"));
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(fish("F1", null, "说明"), fish("f1", null, "说明")), List.of(), List.of()));
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(fish("F1", BigDecimal.ZERO, "说明")), List.of(), List.of()));
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(fish("F1", null, "说明\u0000")), List.of(), List.of()));
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(fish("F1", null, "说明")),
                List.of(new StoredComment("C1", "missing", "作者", "访客", "时间", "文本")), List.of()));
        StoredComment comment = new StoredComment("C1", "F1", "作者", "访客", "时间", "文本");
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(fish("F1", null, "说明")), List.of(comment, comment), List.of()));
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(new Fish("F1", "中文名", "Testus", "科", "海", null, "file:///local", "说明")),
                List.of(), List.of()));
        expect(IllegalArgumentException.class, () -> new RepositoryState(0,
                List.of(new Fish("F1", " ", "Testus", "科", "海", null, "https://example.org", "说明")),
                List.of(), List.of()));
    }

    private static void testCorruptState(Path directory) throws Exception {
        try (FileStateRepository ignored = FileStateRepository.open(directory,
                () -> List.of(fish("F1", null, "说明")))) { }
        Path file = directory.resolve("state.xml");
        String valid = Files.readString(file, StandardCharsets.UTF_8);
        List<String> invalid = List.of("not XML", valid.replace("revision=\"0\"", "revision=\"-1\""),
                valid.replace("revision=\"0\"", "revision=\"1.5\""),
                valid.replace("revision=\"0\"", "revision=\"9223372036854775808\""),
                valid.replace("<nameCn>测试鱼</nameCn>", ""),
                valid.replace("<comments></comments>", "<comments></comments><comments></comments>"),
                valid.replace("<id>F1</id>", "<id><nested>F1</nested></id>"),
                valid.replace("<fishes>", "<fishes unexpected=\"yes\">"),
                valid.replace("<state ", "<!DOCTYPE state [<!ENTITY secret SYSTEM 'file:///not-readable'>]><state "));
        for (String broken : invalid) {
            check(!broken.equals(valid), "corruption fixture must alter XML");
            Files.writeString(file, broken, StandardCharsets.UTF_8);
            expect(IOException.class, () -> FileStateRepository.open(directory, () -> {
                throw new AssertionError("corrupt existing state must not fall back to initial data");
            }));
            check(Files.readString(file).equals(broken), "corrupt file is not overwritten");
        }
        Files.writeString(file, valid, StandardCharsets.UTF_8);
        try (FileStateRepository repository = FileStateRepository.open(directory)) {
            check(repository.snapshot().fishes().size() == 1, "failed open released file lock");
        }
    }

    private static void testFailedCommit(Path directory) throws Exception {
        AtomicBoolean fail = new AtomicBoolean();
        try (FileStateRepository repository = FileStateRepository.open(directory,
                () -> List.of(fish("F1", null, "旧数据")), (target, next) -> {
                    if (fail.get()) {
                        throw new IOException("simulated storage failure");
                    }
                    FileStateRepository.writeAtomic(target, next);
                })) {
            byte[] previous = Files.readAllBytes(directory.resolve("state.xml"));
            RepositoryState old = repository.snapshot();
            fail.set(true);
            expect(IOException.class, () -> repository.commit(0,
                    new RepositoryState(0, List.of(fish("F2", null, "新数据")), List.of(), List.of())));
            check(repository.snapshot() == old, "failed commit preserves in-memory snapshot");
            check(java.util.Arrays.equals(previous, Files.readAllBytes(directory.resolve("state.xml"))),
                    "failed commit preserves persisted state");
            fail.set(false);
            repository.commit(0, new RepositoryState(0, List.of(), List.of(), List.of()));
            check(repository.snapshot().revision() == 1, "failure does not consume revision");
        }
        Path blockedTarget = directory.resolve("not-a-file");
        Files.createDirectory(blockedTarget);
        Files.writeString(blockedTarget.resolve("keep"), "keep");
        expect(IOException.class, () -> FileStateRepository.writeAtomic(blockedTarget,
                new RepositoryState(0, List.of(), List.of(), List.of())));
        try (var files = Files.list(directory)) {
            check(files.noneMatch(p -> p.getFileName().toString().startsWith(".state-")),
                    "failed atomic replace cleans temporary file");
        }
    }

    private static void testConcurrentCommit(Path directory) throws Exception {
        try (FileStateRepository repository = FileStateRepository.open(directory, List::of);
                var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger success = new AtomicInteger();
            AtomicInteger conflicts = new AtomicInteger();
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                final String id = "F" + i;
                futures.add(pool.submit(() -> {
                    try {
                        check(start.await(5, TimeUnit.SECONDS), "concurrency barrier");
                        repository.commit(0, new RepositoryState(0, List.of(fish(id, null, "说明")), List.of(), List.of()));
                        success.incrementAndGet();
                    } catch (RevisionConflictException expected) {
                        conflicts.incrementAndGet();
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }));
            }
            start.countDown();
            for (var future : futures) { future.get(10, TimeUnit.SECONDS); }
            check(success.get() == 1 && conflicts.get() == 1, "only one same-version writer succeeds");
            check(repository.snapshot().revision() == 1, "single committed version");
        }
    }

    private static void testLockAndClose(Path directory) throws Exception {
        FileStateRepository repository = FileStateRepository.open(directory, List::of);
        try {
            expect(IOException.class, () -> FileStateRepository.open(directory, List::of));
            String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
            Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                    "-cp", System.getProperty("java.class.path"), FileStateRepositoryTest.class.getName(),
                    "lock-probe", directory.toAbsolutePath().toString()).redirectErrorStream(true).start();
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError("child lock probe timed out");
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(process.exitValue() == 0 && output.contains("LOCK_REJECTED"), "cross-process lock: " + output);
        } finally {
            repository.close();
        }
        repository.close();
        expect(IOException.class, repository::snapshot);
        expect(IOException.class, () -> repository.commit(0, new RepositoryState(0, List.of(), List.of(), List.of())));
        try (FileStateRepository reopened = FileStateRepository.open(directory)) {
            check(reopened.snapshot().fishes().isEmpty(), "closed repository releases directory");
        }
    }

    private static void testInitializationFailureReleasesLock(Path directory) throws Exception {
        expect(IOException.class, () -> FileStateRepository.open(directory, () -> {
            throw new IOException("seed unavailable");
        }));
        check(!Files.exists(directory.resolve("state.xml")), "failed initialization publishes no state");
        try (FileStateRepository repository = FileStateRepository.open(directory, List::of)) {
            check(repository.snapshot().revision() == 0, "retry initialization after loader failure");
        }
    }

    @FunctionalInterface
    private interface CheckedAction { void run() throws Exception; }

    private static void expect(Class<? extends Throwable> type, CheckedAction action) throws Exception {
        try {
            action.run();
        } catch (Throwable ex) {
            if (type.isInstance(ex)) { return; }
            throw new AssertionError("expected " + type.getName() + ", got " + ex, ex);
        }
        throw new AssertionError("expected " + type.getName());
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }
}
