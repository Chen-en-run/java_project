package com.fishscience.server;

import com.fishscience.auth.Account;
import com.fishscience.auth.AuthService;
import com.fishscience.auth.FileAccountRepository;
import com.fishscience.auth.FileSecurityEventLog;
import com.fishscience.auth.Role;
import com.fishscience.client.BackendClient;
import com.fishscience.client.BackendRemoteException;
import com.fishscience.exchange.FileBackupStore;
import com.fishscience.exchange.FishCsvCodec;
import com.fishscience.model.Fish;
import com.fishscience.persistence.FileStateRepository;
import com.fishscience.protocol.FrameReader;
import com.fishscience.protocol.NetworkProtocol;
import com.fishscience.protocol.PayloadCodec;
import com.fishscience.service.FishQuery;
import com.fishscience.service.FishResult;
import com.fishscience.service.SharedFishService;
import com.oceanfish.net.FishClient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 全业务经过真实 TCP 与公开 BackendClient 验收，不直接调用业务服务替代网络操作。 */
public final class BackendNetworkTest {
    private static List<Account> accounts;

    private BackendNetworkTest() { }

    public static void main(String[] args) throws Exception {
        accounts = List.of(Account.create("admin", "管理员", Role.ADMIN, "admin-network".toCharArray()),
                Account.create("editor", "编辑员", Role.EDITOR, "editor-network".toCharArray()),
                Account.create("viewer", "访客", Role.VIEWER, "viewer-network".toCharArray()));
        Path root = Files.createTempDirectory("fishscience-network-");
        try {
            testAuthenticationAndPermissions(root.resolve("auth"));
            testAllBusinessRoutes(root.resolve("business"));
            testConcurrentConflict(root.resolve("conflict"));
            testSplitAndCoalescedFrames(root.resolve("framing"));
            testLegacyClient(root.resolve("legacy"));
            testSessionLifecycle(root.resolve("sessions"));
            testProductionEntry(root.resolve("production"));
            testOversizeMutationResponse(root.resolve("oversize-result"));
            System.out.println("BackendNetworkTest: 8 groups passed.");
        } finally {
            Path absolute = root.toAbsolutePath().normalize();
            if (!absolute.getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize())
                    || !absolute.getFileName().toString().startsWith("fishscience-network-")) {
                throw new IOException("Unexpected network test cleanup path");
            }
            try (var paths = Files.walk(absolute)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) { Files.delete(path); }
            }
        }
    }

    private static void testAuthenticationAndPermissions(Path root) throws Exception {
        try (Fixture f = new Fixture(root); BackendClient viewer = f.client()) {
            remote("UNAUTHENTICATED", viewer.list(FishQuery.all()));
            check(await(viewer.login("viewer", "viewer-network".toCharArray())).role() == Role.VIEWER, "server role");
            check(await(viewer.list(FishQuery.all())).fishes().size() == 10, "authenticated read");
            remote("FORBIDDEN", viewer.create(0, fish("NEW", "1", "拒绝")));
            remote("FORBIDDEN", viewer.audit());
            remote("FORBIDDEN", viewer.securityLog());
            remote("FORBIDDEN", viewer.backup(0));
            check(f.repository.snapshot().revision() == 0, "denial preserves revision");
            await(viewer.ping());
            remote("INVALID_ARGUMENT", viewer.request("STATS", List.of("extra-role", "ADMIN")));
            remote("INVALID_ARGUMENT", viewer.request("NOT_A_COMMAND", List.of()));
            check(await(viewer.stats()).total() == 10, "business errors do not disconnect");
        }
    }

    private static void testAllBusinessRoutes(Path root) throws Exception {
        try (Fixture f = new Fixture(root); BackendClient admin = f.client(); BackendClient editor = f.client();
                BackendClient viewer = f.client()) {
            await(admin.login("admin", "admin-network".toCharArray()));
            await(editor.login("editor", "editor-network".toCharArray()));
            await(viewer.login("viewer", "viewer-network".toCharArray()));
            Fish original = fish("NEW", "12.123456789012345678900", "说明,\"引用\"\n第二行 🐟");
            check(await(editor.create(0, original)).revision() == 1, "create response");
            var comment = await(viewer.addComment(1, "NEW", "跨网络批注\r\n第二行"));
            check(comment.revision() == 2 && comment.comment().role().equals("VIEWER"), "comment identity");
            check(await(viewer.get("new")).fish().getMaxLengthCm().equals(original.getMaxLengthCm()), "wire precision");
            check(await(viewer.get("NEW")).comments().get(0).text().contains("\r\n"), "comment multiline");
            Fish updated = fish("NEW", "13.123456789012345678900", "更新\n保持来源");
            check(await(editor.update(2, "NEW", updated)).revision() == 3, "update route");
            check(await(viewer.compare("F0001", "NEW")).differentFields().contains("description"), "compare route");
            check(await(viewer.stats()).total() == 11, "stats route");
            var selected = await(viewer.list(new FishQuery("更新", "测试科", "近岸", FishQuery.SortKey.MAX_LENGTH_CM, true)));
            check(selected.fishes().size() == 1 && selected.fishes().get(0).getId().equals("NEW"), "query route");
            var exported = await(viewer.exportCsv(new FishQuery("更新", "", "", null, false)));
            check(FishCsvCodec.decode(exported.csv()).get(0).getMaxLengthCm().equals(updated.getMaxLengthCm()), "export exact CSV");
            var backup = await(editor.backup(3));
            check(backup.revision() == 4 && await(editor.listBackups()).contains(backup.id()), "backup routes");
            check(await(editor.delete(4, "NEW")).revision() == 5, "delete route");
            remote("NOT_FOUND", viewer.get("NEW"));
            var restored = await(admin.restore(5, backup.id()));
            check(restored.revision() == 6 && restored.fishCount() == 11, "restore route");
            check(await(viewer.get("NEW")).comments().size() == 1, "restored comments through wire");
            check(await(editor.importCsv(6, FishCsvCodec.encode(List.of(updated)))).revision() == 7, "import route");
            check(await(viewer.get("NEW")).comments().size() == 1, "import keeps valid comments");
            var chat = await(viewer.chat("第一行\n第二行"));
            check(chat.username().equals("viewer") && chat.role() == Role.VIEWER && chat.text().contains("\n"), "chat acceptance route");
            check(await(admin.audit()).size() == 7, "admin audit route");
            check(await(admin.securityLog()).stream().anyMatch(event -> event.action().equals("LOGIN")), "security route");
            check(await(editor.importCsv(7, FishCsvCodec.encode(List.of()))).revision() == 8, "empty import route");
            check(await(viewer.stats()).total() == 0, "empty grouped result");
            await(viewer.logout());
            remote("UNAUTHENTICATED", viewer.stats());
        }
    }

    private static void testConcurrentConflict(Path root) throws Exception {
        try (Fixture f = new Fixture(root); BackendClient a = f.client(); BackendClient b = f.client()) {
            await(a.login("editor", "editor-network".toCharArray()));
            await(b.login("editor", "editor-network".toCharArray()));
            long version = await(a.list(FishQuery.all())).revision();
            CompletableFuture<FishResult> first = a.create(version, fish("A", "1", "并发甲"));
            CompletableFuture<FishResult> second = b.create(version, fish("B", "2", "并发乙"));
            int successes = 0;
            int conflicts = 0;
            for (var result : List.of(first, second)) {
                try { await(result); successes++; }
                catch (BackendRemoteException ex) {
                    check(ex.code().equals("CONFLICT"), "expected conflict"); conflicts++;
                }
            }
            check(successes == 1 && conflicts == 1, "one simultaneous network edit wins");
            check(await(a.list(FishQuery.all())).revision() == 1, "only one network commit");
        }
    }

    private static void testSplitAndCoalescedFrames(Path root) throws Exception {
        try (Fixture f = new Fixture(root); Raw raw = new Raw(f.server.port())) {
            byte[] greeting = NetworkProtocol.utf8(NetworkProtocol.encodeLine("HELLO", "鱼", "ADMIN", "BACKEND/1") + "\n");
            for (byte value : greeting) { raw.socket.getOutputStream().write(value); }
            raw.socket.getOutputStream().flush();
            check(NetworkProtocol.parseLine(raw.read()).get(3).equals("BACKEND/1"), "split UTF8 handshake");
            String one = NetworkProtocol.request("p1", "PING", List.of());
            String two = NetworkProtocol.request("p2", "PING", List.of());
            raw.write(one + "\n" + two + "\n");
            check(NetworkProtocol.decodeResponse(raw.read()).id().equals("p1"), "first coalesced frame");
            check(NetworkProtocol.decodeResponse(raw.read()).id().equals("p2"), "second coalesced frame");
            check(!raw.request("r1", "LIST", PayloadCodec.query(FishQuery.all())).success(), "HELLO role is not authentication");
            check(raw.request("login", "LOGIN", List.of("admin", "admin-network")).success(), "raw login");
            List<String> create = new ArrayList<>(List.of("0"));
            create.addAll(PayloadCodec.fish(fish("RAW", "1", "一次提交")));
            check(raw.request("unique", "CREATE", create).success(), "first id commits");
            check(raw.request("unique", "CREATE", create).code().equals("INVALID_ARGUMENT"), "duplicate id not replayed");
            check(f.repository.snapshot().revision() == 1, "duplicate request has one effect");
            check(raw.request("badlogin", "LOGIN", List.of("admin", "admin-network", "ADMIN")).code()
                    .equals("INVALID_ARGUMENT"), "cannot append a role to LOGIN");
            check(raw.request("afterbadlogin", "STATS", List.of()).code().equals("UNAUTHENTICATED"), "bad relogin revokes privilege");
            raw.write(NetworkProtocol.encodeLine("REQUEST", "badpayload", "PING", "not-base64!") + "\n");
            check(NetworkProtocol.decodeResponse(raw.read()).code().equals("INVALID_ARGUMENT"), "bad payload error correlation");
            check(raw.request("still-alive", "PING", List.of()).success(), "continue after argument error");
        }
    }

    private static void testLegacyClient(Path root) throws Exception {
        try (Fixture f = new Fixture(root); BackendClient editor = f.client()) {
            await(editor.login("editor", "editor-network".toCharArray()));
            LegacyListener listener = new LegacyListener();
            try (FishClient legacy = new FishClient(listener)) {
                legacy.connect("127.0.0.1", f.server.port(), "旧客户端", "管理员");
                check(listener.initial.await(5, TimeUnit.SECONDS), "old FishClient initial snapshot");
                check(listener.fishes.get().size() == 10, "legacy snapshot parsed");
                await(editor.create(0, fish("NEW", "1", "共享读取")));
                legacy.requestRefresh();
                check(listener.changed.await(5, TimeUnit.SECONDS), "legacy refresh sees committed changes");
                legacy.sendChat("不能以自报管理员权限发送");
                check(listener.denied.await(5, TimeUnit.SECONDS), "legacy chat rejected");
            }
            try (Raw raw = new Raw(f.server.port())) {
                raw.write(NetworkProtocol.encodeLine("HELLO", "伪造管理员", "ADMIN") + "\n");
                check(NetworkProtocol.parseLine(raw.read()).get(0).equals("READY"), "legacy READY");
                check(NetworkProtocol.parseLine(raw.read()).get(0).equals("DATA"), "legacy DATA");
                raw.write(NetworkProtocol.encodeLine("ADD", "ADMIN", "fake") + "\n");
                check(NetworkProtocol.parseLine(raw.read()).get(0).equals("ERROR"), "legacy mutation rejected");
                check(f.repository.snapshot().revision() == 1, "legacy cannot change state");
            }
        }
    }

    private static void testSessionLifecycle(Path root) throws Exception {
        try (Fixture f = new Fixture(root)) {
            try (BackendClient first = f.client()) {
                await(first.login("admin", "admin-network".toCharArray()));
                remote("AUTHENTICATION_FAILED", first.login("admin", "wrong-password".toCharArray()));
                remote("UNAUTHENTICATED", first.audit());
                await(first.login("admin", "admin-network".toCharArray()));
                await(first.logout());
                remote("UNAUTHENTICATED", first.list(FishQuery.all()));
            }
            try (BackendClient reconnected = f.client()) {
                remote("UNAUTHENTICATED", reconnected.list(FishQuery.all()));
                await(reconnected.login("viewer", "viewer-network".toCharArray()));
                check(await(reconnected.stats()).total() == 10, "new connection requires fresh login");
            }
        }
    }

    private static void testProductionEntry(Path root) throws Exception {
        check(process(root, "--help").exitValue() == 0, "production help");
        check(process(root, "--port=not-a-port").exitValue() != 0, "production bad args");
        Path missing = root.resolve("missing");
        check(process(root, "--port=0", "--data=" + missing).exitValue() != 0, "missing accounts fail startup");
        check(!Files.exists(missing.resolve("state.xml")), "missing accounts do not initialize business state");
        Path directory = root.resolve("runtime");
        FileAccountRepository.bootstrap(directory.resolve("accounts.properties"), accounts);
        Process child = startProcess("--port=0", "--data=" + directory);
        CompletableFuture<Integer> ready = new CompletableFuture<>();
        Thread readiness = Thread.ofVirtual().name("backend-production-ready").start(() -> {
            try {
                BufferedReader lines = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while ((line = lines.readLine()) != null) {
                    if (line.startsWith("BACKEND_READY ")) {
                        ready.complete(Integer.parseInt(line.substring(line.lastIndexOf(':') + 1)));
                        return;
                    }
                }
                ready.completeExceptionally(new IOException("Production process stopped before READY"));
            } catch (IOException | RuntimeException ex) {
                ready.completeExceptionally(ex);
            }
        });
        try {
            int port = ready.get(15, TimeUnit.SECONDS);
            try (BackendClient client = new BackendClient()) {
                client.connect("127.0.0.1", port);
                await(client.login("editor", "editor-network".toCharArray()));
                check(await(client.create(0, fish("CHILD", "1", "真实入口持久化"))).revision() == 1, "production process business route");
            }
        } finally {
            stopChild(child);
            child.getInputStream().close();
            readiness.join(1000);
        }
        // Windows 进程终止后内核可能稍后释放文件锁，使用明确有界等待而非固定 sleep。
        try (FileStateRepository repository = reopenAfterProcessExit(directory)) {
            check(repository.snapshot().revision() == 1 && repository.snapshot().fishes().size() == 11,
                    "production success response survives process restart");
        }
    }

    private static FileStateRepository reopenAfterProcessExit(Path directory) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            try {
                return FileStateRepository.open(directory);
            } catch (IOException ex) {
                if (!ex.getMessage().contains("already in use") || System.nanoTime() >= deadline) { throw ex; }
                Thread.sleep(25);
            }
        }
    }

    private static Process process(Path root, String... arguments) throws Exception {
        Files.createDirectories(root);
        Process child = startProcess(arguments);
        try {
            check(child.waitFor(15, TimeUnit.SECONDS), "CLI process timed out");
            child.getInputStream().readAllBytes();
            return child;
        } finally {
            stopChild(child);
            child.getInputStream().close();
        }
    }

    private static void stopChild(Process child) throws Exception {
        if (child.isAlive()) { child.destroy(); }
        if (!child.waitFor(5, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            check(child.waitFor(5, TimeUnit.SECONDS), "production child stopped");
        }
    }
    private static void testOversizeMutationResponse(Path root) throws Exception {
        ServerOptions limits = new ServerOptions(4, 1024, 5000, 10000, 5000, 8, 2048);
        try (Fixture f = new Fixture(root, limits); BackendClient client = f.client()) {
            await(client.login("editor", "editor-network".toCharArray()));
            try {
                await(client.create(0, fish("BIG_RESULT", "1", "写入已成功")));
                throw new AssertionError("Expected response size limit");
            } catch (BackendRemoteException ex) {
                check(ex.code().equals("MESSAGE_TOO_LARGE") && ex.getMessage().contains("may have completed"),
                        "response size error must describe uncertain operation result");
            }
            check(f.repository.snapshot().revision() == 1, "response limit does not roll back committed mutation");
            check(await(client.get("BIG_RESULT")).fish().getId().equals("BIG_RESULT"), "query to verify uncertain result");
        }
    }
    private static Process startProcess(String... arguments) throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        List<String> command = new ArrayList<>(List.of(java, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8", "-cp", System.getProperty("java.class.path"), BackendServerMain.class.getName()));
        command.addAll(List.of(arguments));
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    private static Fish fish(String id, String length, String description) {
        return new Fish(id, "测试鱼", "Testus", "测试科", "近岸", new BigDecimal(length),
                "https://example.org/?a=1&b=2", description);
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        try { return future.get(15, TimeUnit.SECONDS); }
        catch (ExecutionException ex) {
            if (ex.getCause() instanceof Exception failure) { throw failure; }
            throw ex;
        }
    }

    private static void remote(String code, CompletableFuture<?> future) throws Exception {
        try { await(future); }
        catch (BackendRemoteException ex) { check(ex.code().equals(code), "expected " + code + ", got " + ex.code()); return; }
        throw new AssertionError("Expected remote error " + code);
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }

    private static final class Raw implements AutoCloseable {
        final Socket socket;
        final FrameReader reader;
        Raw(int port) throws IOException {
            socket = new Socket("127.0.0.1", port);
            socket.setTcpNoDelay(true);
            reader = new FrameReader(socket.getInputStream(), NetworkProtocol.MAX_FRAME_BYTES);
        }
        void write(String content) throws IOException { socket.getOutputStream().write(NetworkProtocol.utf8(content)); socket.getOutputStream().flush(); }
        String read() throws IOException { return reader.readLine(socket, 5000, false); }
        NetworkProtocol.Response request(String id, String operation, List<String> fields) throws IOException {
            write(NetworkProtocol.request(id, operation, fields) + "\n");
            while (true) {
                String line = read();
                if (NetworkProtocol.parseLine(line).get(0).equals("EVENT")) { continue; }
                return NetworkProtocol.decodeResponse(line);
            }
        }
        public void close() throws IOException { socket.close(); }
    }

    private static final class LegacyListener implements FishClient.Listener {
        final CountDownLatch initial = new CountDownLatch(1);
        final CountDownLatch changed = new CountDownLatch(1);
        final CountDownLatch denied = new CountDownLatch(1);
        final AtomicReference<List<com.oceanfish.model.Fish>> fishes = new AtomicReference<>();
        public void onConnected(String message) { }
        public void onDisconnected(String reason) { }
        public void onSnapshot(List<com.oceanfish.model.Fish> snapshot) {
            fishes.set(snapshot); initial.countDown();
            if (snapshot.size() == 11) { changed.countDown(); }
        }
        public void onChat(String user, String text, String time) { }
        public void onNotice(String text) { }
        public void onError(String message) { denied.countDown(); }
    }

    private static final class Fixture implements AutoCloseable {
        final FileStateRepository repository;
        final BackendServer server;
        Fixture(Path directory) throws Exception { this(directory, ServerOptions.defaults()); }
        Fixture(Path directory, ServerOptions options) throws Exception {
            Files.createDirectories(directory);
            FileAccountRepository accountRepository = FileAccountRepository.bootstrap(directory.resolve("accounts.properties"), accounts);
            FileSecurityEventLog log = new FileSecurityEventLog(directory.resolve("security.log"));
            AuthService auth = new AuthService(accountRepository, log);
            repository = FileStateRepository.open(directory.resolve("state"));
            SharedFishService service = new SharedFishService(repository, auth,
                    new FileBackupStore(directory.resolve("backups")), log, log::read);
            server = new BackendServer(new InetSocketAddress("127.0.0.1", 0), service, auth, repository, options);
            server.start();
        }
        BackendClient client() throws IOException {
            BackendClient client = new BackendClient();
            client.connect("127.0.0.1", server.port());
            return client;
        }
        public void close() throws IOException { server.close(); repository.close(); }
    }
}