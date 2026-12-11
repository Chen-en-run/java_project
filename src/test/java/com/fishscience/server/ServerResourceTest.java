package com.fishscience.server;

import com.fishscience.auth.AuthService;
import com.fishscience.exchange.FileBackupStore;
import com.fishscience.model.Fish;
import com.fishscience.persistence.FileStateRepository;
import com.fishscience.protocol.FrameReader;
import com.fishscience.protocol.NetworkProtocol;
import com.fishscience.service.SharedFishService;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/** 用真实 Socket 验证服务器资源边界，不依赖固定端口、窗口或测试框架。 */
public final class ServerResourceTest {
    private ServerResourceTest() {
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("fishscience-server-resource-");
        try {
            testOptionsAndLifecycle(root.resolve("lifecycle"));
            testConnectionLimit(root.resolve("capacity"));
            testHandshakeDeadline(root.resolve("handshake"));
            testFrameDeadlineAndIdle(root.resolve("frame-deadline"));
            testInvalidFrames(root.resolve("invalid-frames"));
            testMalformedRequestsAndDuplicates(root.resolve("bad-requests"));
            testSlowReaderIsolation(root.resolve("slow-reader"));
            testOutboundByteBudget(root.resolve("byte-budget"));
            testShutdownPreservesRepository(root.resolve("shutdown"));
            System.out.println("ServerResourceTest: 9 groups passed.");
        } finally {
            Path absolute = root.toAbsolutePath().normalize();
            if (!absolute.getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize())
                    || !absolute.getFileName().toString().startsWith("fishscience-server-resource-")) {
                throw new IOException("Unexpected test cleanup directory");
            }
            try (var paths = Files.walk(absolute)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    private static ServerOptions options(int connections, int frameBytes, int handshake, int frame, int write) {
        return new ServerOptions(connections, frameBytes, handshake, frame, write, 16, frameBytes * 2 + 2);
    }

    private static void testOptionsAndLifecycle(Path root) throws Exception {
        try {
            new ServerOptions(0, 512, 100, 100, 100, 1, 1024);
            throw new AssertionError("zero connection limit accepted");
        } catch (IllegalArgumentException expected) {
            // Limits must be usable before a socket is opened.
        }
        try {
            new ServerOptions(1, 512, 100, 100, 100, 1, 512);
            throw new AssertionError("budget must cover a complete frame including LF");
        } catch (IllegalArgumentException expected) {
            // In-flight frames count toward the byte budget.
        }
        try (Fixture fixture = new Fixture(root, options(4, 4096, 1000, 1000, 1000), List.of())) {
            check(fixture.server.port() > 0, "ephemeral port bound synchronously");
            try {
                fixture.server.start();
                throw new AssertionError("second start accepted");
            } catch (IOException expected) {
                // A server instance has a single lifecycle.
            }
            fixture.server.close();
            fixture.server.close();
            check(fixture.server.isShutdownComplete(), "closed server terminated all tasks");
            try {
                fixture.server.start();
                throw new AssertionError("closed server restarted");
            } catch (IOException expected) {
                // Use a new server instance after close.
            }
        }
    }

    private static void testConnectionLimit(Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, options(1, 4096, 2000, 1000, 1000), List.of());
                Socket first = connect(fixture.server.port())) {
            await(() -> fixture.server.connectionCount() == 1, 2000, "first connection slot");
            try (Socket rejected = connect(fixture.server.port())) {
                expectClosed(rejected);
            }
            first.close();
            await(() -> fixture.server.connectionCount() == 0, 2000, "closed connection releases slot");
            try (Peer accepted = new Peer(fixture.server.port())) {
                accepted.ping("capacity-recovered");
            }
        }
    }

    private static void testHandshakeDeadline(Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, options(4, 4096, 200, 1000, 1000), List.of());
                Socket idle = connect(fixture.server.port()); Socket trickle = connect(fixture.server.port())) {
            await(() -> fixture.server.connectionCount() == 2, 2000, "handshake slots");
            byte[] prefix = "OCEANFISH/1,HELLO".getBytes(StandardCharsets.UTF_8);
            long began = System.nanoTime();
            for (byte value : prefix) {
                try {
                    trickle.getOutputStream().write(value);
                    trickle.getOutputStream().flush();
                } catch (SocketException ex) {
                    break;
                }
                Thread.sleep(40);
            }
            await(() -> fixture.server.connectionCount() == 0, 2000, "absolute handshake deadline");
            check((System.nanoTime() - began) < 2_000_000_000L, "trickling must not renew handshake deadline");
            expectClosed(idle);
            expectClosed(trickle);
            try (Peer healthy = new Peer(fixture.server.port())) {
                healthy.ping("after-handshake-timeout");
            }
        }
    }

    private static void testFrameDeadlineAndIdle(Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, options(4, 4096, 1500, 200, 1000), List.of());
                Peer peer = new Peer(fixture.server.port())) {
            Thread.sleep(450);
            peer.ping("idle-is-allowed");
            byte[] prefix = "OCEANFISH/1,REQUEST".getBytes(StandardCharsets.UTF_8);
            for (byte value : prefix) {
                try {
                    peer.socket.getOutputStream().write(value);
                    peer.socket.getOutputStream().flush();
                } catch (SocketException ex) {
                    break;
                }
                Thread.sleep(40);
            }
            await(() -> fixture.server.connectionCount() == 0, 2000, "absolute frame deadline");
            expectClosed(peer.socket);
            try (Peer healthy = new Peer(fixture.server.port())) {
                healthy.ping("after-frame-timeout");
            }
        }
    }

    private static void testInvalidFrames(Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, options(4, 512, 1000, 1000, 1000), List.of())) {
            for (byte[] frame : List.of("x".repeat(600).getBytes(StandardCharsets.UTF_8),
                    new byte[]{(byte) 0xC3, 0x28, '\n'}, "BROKEN,PING\n".getBytes(StandardCharsets.UTF_8),
                    "OCEANFISH/1,REQUEST,bad id,PING,\n".getBytes(StandardCharsets.UTF_8))) {
                try (Peer peer = new Peer(fixture.server.port())) {
                    peer.socket.getOutputStream().write(frame);
                    peer.socket.getOutputStream().flush();
                    await(() -> fixture.server.connectionCount() == 0, 2000, "invalid frame closed");
                    expectClosed(peer.socket);
                }
            }
            try (Peer truncated = new Peer(fixture.server.port())) {
                truncated.socket.getOutputStream().write("OCEANFISH/1".getBytes(StandardCharsets.UTF_8));
                truncated.socket.shutdownOutput();
                await(() -> fixture.server.connectionCount() == 0, 2000, "truncated EOF closed");
                expectClosed(truncated.socket);
            }
            try (Peer healthy = new Peer(fixture.server.port())) {
                healthy.ping("after-malformed-frames");
            }
        }
    }

    private static void testMalformedRequestsAndDuplicates(Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, options(4, 4096, 1000, 1000, 1000), List.of());
                Peer peer = new Peer(fixture.server.port())) {
            peer.ping("same-id");
            peer.send(NetworkProtocol.request("same-id", "PING", List.of()));
            check(peer.response().code().equals("INVALID_ARGUMENT"), "duplicate request id rejected");
            peer.send(NetworkProtocol.request("bad-arity", "PING", List.of("unexpected")));
            check(peer.response().code().equals("INVALID_ARGUMENT"), "wrong argument count rejected");
            peer.send(NetworkProtocol.encodeLine("REQUEST", "bad-base64", "PING", "%%%"));
            check(peer.response().code().equals("INVALID_ARGUMENT"), "bad payload correlated to id");
            peer.send(NetworkProtocol.request("unknown", "UNKNOWN", List.of()));
            check(peer.response().code().equals("INVALID_ARGUMENT"), "unknown operation rejected");
            peer.ping("valid-after-errors");
        }
    }

    private static void testSlowReaderIsolation(Path root) throws Exception {
        List<Fish> fishes = new ArrayList<>();
        for (int index = 0; index < 1800; index++) {
            fishes.add(new Fish("F" + index, "测试", "Testus", "科", "海", null,
                    "https://example.org", "x".repeat(2000)));
        }
        try (Fixture fixture = new Fixture(root, options(3, NetworkProtocol.MAX_FRAME_BYTES, 2000, 1000, 400), fishes);
                Socket slow = new Socket()) {
            slow.setReceiveBufferSize(1024);
            slow.connect(new InetSocketAddress("127.0.0.1", fixture.server.port()), 2000);
            slow.getOutputStream().write((NetworkProtocol.encodeLine("HELLO", "slow", "管理员") + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            slow.getOutputStream().flush();
            await(() -> fixture.server.connectionCount() == 1, 2000, "slow client accepted");
            try (Peer healthy = new Peer(fixture.server.port())) {
                healthy.ping("not-blocked-by-slow-reader");
                await(() -> fixture.server.connectionCount() == 1, 5000, "write deadline closes slow reader only");
                healthy.ping("after-slow-reader-closed");
            }
        }
    }

    private static void testOutboundByteBudget(Path root) throws Exception {
        List<Fish> fishes = new ArrayList<>();
        for (int index = 0; index < 1800; index++) {
            fishes.add(new Fish("F" + index, "测试", "Testus", "科", "海", null,
                    "https://example.org", "x".repeat(2000)));
        }
        ServerOptions limits = new ServerOptions(3, NetworkProtocol.MAX_FRAME_BYTES, 2000, 1000, 5000,
                4, NetworkProtocol.MAX_FRAME_BYTES + 1);
        try (Fixture fixture = new Fixture(root, limits, fishes); Socket slow = new Socket()) {
            slow.setReceiveBufferSize(1024);
            slow.connect(new InetSocketAddress("127.0.0.1", fixture.server.port()), 2000);
            String frames = NetworkProtocol.encodeLine("HELLO", "slow", "访客") + "\n"
                    + NetworkProtocol.encodeLine("REFRESH") + "\n";
            slow.getOutputStream().write(frames.getBytes(StandardCharsets.UTF_8));
            slow.getOutputStream().flush();
            await(() -> fixture.server.connectionCount() == 1, 2000, "budget client accepted");
            // 两个约 5 MiB 的 DATA 必须合计计费，即使首个帧已被 writer 取走并阻塞。
            await(() -> fixture.server.connectionCount() == 0, 3000, "byte budget includes in-flight frame");
            try (Peer healthy = new Peer(fixture.server.port())) {
                healthy.ping("after-byte-budget-close");
            }
        }
    }
    private static void testShutdownPreservesRepository(Path root) throws Exception {
        try (Fixture fixture = new Fixture(root, options(4, 4096, 1000, 1000, 1000), List.of());
                Peer peer = new Peer(fixture.server.port())) {
            fixture.server.close();
            check(fixture.server.isShutdownComplete() && fixture.server.connectionCount() == 0, "shutdown cleans tasks and slots");
            expectClosed(peer.socket);
            check(fixture.repository.snapshot().revision() == 0, "server does not close injected repository");
            try (FileStateRepository unexpected = FileStateRepository.open(fixture.statePath, List::of)) {
                throw new AssertionError("server shutdown must not release repository process lock");
            } catch (IOException expected) {
                check(expected.getMessage().contains("already in use"), "repository lock remains owned by application");
            }
        }
    }

    private static Socket connect(int port) throws IOException {
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress("127.0.0.1", port), 2000);
        return socket;
    }

    private static void expectClosed(Socket socket) throws IOException {
        socket.setSoTimeout(1500);
        try {
            check(socket.getInputStream().read() == -1, "connection should close without more frames");
        } catch (SocketTimeoutException ex) {
            throw new AssertionError("connection remained open", ex);
        } catch (SocketException expected) {
            // Closing an invalid frame may reset rather than gracefully end the connection.
        }
    }

    private static void await(BooleanSupplier condition, long millis, String message) throws Exception {
        long deadline = System.nanoTime() + millis * 1_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) {
                throw new AssertionError(message);
            }
            Thread.sleep(10);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class Peer implements AutoCloseable {
        private final Socket socket;
        private final FrameReader reader;

        Peer(int port) throws IOException {
            socket = connect(port);
            reader = new FrameReader(socket.getInputStream(), NetworkProtocol.MAX_FRAME_BYTES);
            send(NetworkProtocol.encodeLine("HELLO", "BackendClient", "", "BACKEND/1"));
            List<String> ready = NetworkProtocol.parseLine(reader.readLine(socket, 2000, false));
            check(ready.get(0).equals("READY") && ready.get(3).equals("BACKEND/1"), "extended ready capability");
        }

        void send(String line) throws IOException {
            socket.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
        }

        NetworkProtocol.Response response() throws IOException {
            return NetworkProtocol.decodeResponse(reader.readLine(socket, 2000, false));
        }

        void ping(String id) throws IOException {
            send(NetworkProtocol.request(id, "PING", List.of()));
            NetworkProtocol.Response response = response();
            check(response.id().equals(id) && response.success(), "request correlation and healthy connection");
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final Path statePath;
        private final FileStateRepository repository;
        private final BackendServer server;

        Fixture(Path root, ServerOptions options, List<Fish> fishes) throws IOException {
            statePath = root.resolve("state");
            repository = FileStateRepository.open(statePath, () -> fishes);
            AuthService authentication = new AuthService(username -> Optional.empty(), event -> { });
            SharedFishService service = new SharedFishService(repository, authentication,
                    new FileBackupStore(root.resolve("backups")), event -> { }, List::of);
            server = new BackendServer(new InetSocketAddress("127.0.0.1", 0), service, authentication, repository, options);
            server.start();
        }

        @Override
        public void close() throws IOException {
            server.close();
            if (!server.isShutdownComplete()) {
                throw new IOException("Cannot close repository while server tasks remain active");
            }
            repository.close();
        }
    }
}