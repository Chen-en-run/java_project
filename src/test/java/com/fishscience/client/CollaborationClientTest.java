package com.fishscience.client;

import com.fishscience.auth.Role;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.protocol.FrameReader;
import com.fishscience.protocol.NetworkProtocol;
import com.fishscience.protocol.PayloadCodec;
import com.fishscience.service.ChatMessage;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** 协作回调的独立 fake-server 验收；服务端协作行为由真实双客户端测试覆盖。 */
public final class CollaborationClientTest {
    private CollaborationClientTest() { }

    public static void main(String[] args) throws Exception {
        testTypedAndRawOrder();
        testMalformedKnownEvents();
        testUnknownEventCompatibility();
        testConsumerExceptionIsolation();
        testSlowTypedCallback();
        testCallbackQueueLimit();
        System.out.println("CollaborationClientTest: 6 groups passed.");
    }

    private static void testTypedAndRawOrder() throws Exception {
        ChatMessage chat = new ChatMessage("message-id", "viewer", "访客🐟", Role.VIEWER,
                "2026-12-11T08:00:00Z", "第一行,\"引用\"\r\n第二行 🐟");
        CountDownLatch delivered = new CountDownLatch(6);
        List<String> order = new ArrayList<>();
        AtomicReference<DataChangedEvent> data = new AtomicReference<>();
        AtomicReference<CommentsChangedEvent> comments = new AtomicReference<>();
        AtomicReference<ChatMessage> receivedChat = new AtomicReference<>();
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            String frames = NetworkProtocol.event("DATA_CHANGED", List.of("7", "COMMENT", "F1")) + "\n"
                    + NetworkProtocol.event("COMMENTS_CHANGED", List.of("7", "F1")) + "\n"
                    + NetworkProtocol.event("CHAT_MESSAGE", PayloadCodec.chatMessage(chat)) + "\n";
            output.write(NetworkProtocol.utf8(frames)); output.flush();
            replyPing(socket, reader, output);
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(new BackendClient.Listener() {
            public void onDataChanged(DataChangedEvent event) {
                data.set(event); order.add("typed-data"); delivered.countDown();
            }
            public void onCommentsChanged(CommentsChangedEvent event) {
                comments.set(event); order.add("typed-comments"); delivered.countDown();
            }
            public void onChat(ChatMessage message) {
                receivedChat.set(message); order.add("typed-chat"); delivered.countDown();
            }
            public void onEvent(String type, List<String> fields) {
                order.add("raw-" + type); delivered.countDown();
            }
        })) {
            client.connect("127.0.0.1", server.port());
            client.ping().get(3, TimeUnit.SECONDS);
            check(delivered.await(3, TimeUnit.SECONDS), "typed and raw callbacks delivered");
            check(data.get().revision() == 7 && data.get().operation().equals("COMMENT") && data.get().fishId().equals("F1"),
                    "data callback fields");
            check(comments.get().revision() == 7 && comments.get().fishId().equals("F1"),
                    "same-version comments event must not be deduplicated");
            check(receivedChat.get().equals(chat), "chat identity, role, time, Unicode and CRLF preserved");
            check(order.equals(List.of("typed-data", "raw-DATA_CHANGED", "typed-comments", "raw-COMMENTS_CHANGED",
                    "typed-chat", "raw-CHAT_MESSAGE")), "callbacks follow frame order, typed before raw");
        }
    }

    private static void testMalformedKnownEvents() throws Exception {
        List<String> malformed = List.of(
                NetworkProtocol.event("DATA_CHANGED", List.of("1", "UPDATE")),
                NetworkProtocol.event("DATA_CHANGED", List.of("-1", "UPDATE", "F1")),
                NetworkProtocol.event("DATA_CHANGED", List.of("1", "EXECUTE", "F1")),
                NetworkProtocol.event("COMMENTS_CHANGED", List.of("1", "../bad")),
                NetworkProtocol.event("CHAT_MESSAGE", List.of("id", "viewer", "访客", "ROOT", "time", "text")),
                NetworkProtocol.event("CHAT_MESSAGE", List.of("", "viewer", "访客", "VIEWER", "2026-12-11T08:00:00Z", "text")));
        for (String frame : malformed) {
            AtomicInteger callbacks = new AtomicInteger();
            try (FakeServer server = new FakeServer((socket, reader, output) -> {
                ready(output);
                request(reader, socket);
                request(reader, socket);
                write(output, frame);
                reader.readLine(socket, 1500, false);
            }); BackendClient client = new BackendClient(new BackendClient.Listener() {
                public void onEvent(String type, List<String> fields) { callbacks.incrementAndGet(); }
                public void onDataChanged(DataChangedEvent event) { callbacks.incrementAndGet(); }
                public void onCommentsChanged(CommentsChangedEvent event) { callbacks.incrementAndGet(); }
                public void onChat(ChatMessage message) { callbacks.incrementAndGet(); }
            })) {
                client.connect("127.0.0.1", server.port());
                var first = client.ping();
                var second = client.ping();
                check(failure(first) instanceof IOException && failure(second) instanceof IOException,
                        "malformed known event fails all pending requests");
                check(!client.isConnected(), "malformed known event closes connection");
                check(callbacks.get() == 0, "malformed event never reaches typed or raw consumer");
            }
        }
    }

    private static void testUnknownEventCompatibility() throws Exception {
        CountDownLatch delivered = new CountDownLatch(1);
        AtomicReference<List<String>> payload = new AtomicReference<>();
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            write(output, NetworkProtocol.event("FUTURE_EVENT", List.of("", "new\ncontent")));
            replyPing(socket, reader, output);
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(new BackendClient.Listener() {
            public void onEvent(String type, List<String> fields) {
                check(type.equals("FUTURE_EVENT"), "unknown type preserved");
                payload.set(fields); delivered.countDown();
            }
        })) {
            client.connect("127.0.0.1", server.port());
            client.ping().get(3, TimeUnit.SECONDS);
            check(delivered.await(3, TimeUnit.SECONDS), "unknown event reaches raw callback");
            check(payload.get().equals(List.of("", "new\ncontent")), "unknown event fields preserved");
            try { payload.get().clear(); throw new AssertionError("raw event must be immutable"); }
            catch (UnsupportedOperationException expected) { }
            check(client.isConnected(), "unknown event remains compatible");
        }
    }

    private static void testConsumerExceptionIsolation() throws Exception {
        CountDownLatch delivered = new CountDownLatch(4);
        AtomicInteger typed = new AtomicInteger();
        AtomicInteger raw = new AtomicInteger();
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            write(output, NetworkProtocol.event("DATA_CHANGED", List.of("1", "COMMENT", "F1")));
            write(output, NetworkProtocol.event("COMMENTS_CHANGED", List.of("1", "F1")));
            replyPing(socket, reader, output);
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(new BackendClient.Listener() {
            public void onDataChanged(DataChangedEvent event) {
                typed.incrementAndGet(); delivered.countDown();
                throw new IllegalStateException("typed consumer failure");
            }
            public void onCommentsChanged(CommentsChangedEvent event) {
                typed.incrementAndGet(); delivered.countDown();
            }
            public void onEvent(String type, List<String> fields) {
                raw.incrementAndGet(); delivered.countDown();
                throw new IllegalStateException("raw consumer failure");
            }
        })) {
            client.connect("127.0.0.1", server.port());
            client.ping().get(3, TimeUnit.SECONDS);
            check(delivered.await(3, TimeUnit.SECONDS) && typed.get() == 2 && raw.get() == 2,
                    "typed and raw consumer exceptions do not suppress each other or following frames");
            check(client.isConnected(), "consumer errors do not break connection");
        }
    }

    private static void testSlowTypedCallback() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch rawDelivered = new CountDownLatch(1);
        AtomicReference<Thread> thread = new AtomicReference<>();
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            write(output, NetworkProtocol.event("DATA_CHANGED", List.of("1", "UPDATE", "F1")));
            check(entered.await(3, TimeUnit.SECONDS), "typed callback entered");
            replyPing(socket, reader, output);
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(new BackendClient.Listener() {
            public void onDataChanged(DataChangedEvent event) {
                thread.set(Thread.currentThread()); entered.countDown(); await(release);
            }
            public void onEvent(String type, List<String> fields) { rawDelivered.countDown(); }
        })) {
            client.connect("127.0.0.1", server.port());
            check(entered.await(3, TimeUnit.SECONDS), "typed callback starts independently");
            client.ping().get(2, TimeUnit.SECONDS);
            check(thread.get() != Thread.currentThread() && rawDelivered.getCount() == 1,
                    "slow typed callback preserves event ordering without blocking network replies");
            release.countDown();
            check(rawDelivered.await(3, TimeUnit.SECONDS), "raw callback follows released typed callback");
        } finally { release.countDown(); }
    }

    private static void testCallbackQueueLimit() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch disconnected = new CountDownLatch(1);
        ClientOptions limits = new ClientOptions(1500, 2500, 4096, 8, 8, 8192, 1500, 1);
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            write(output, NetworkProtocol.event("DATA_CHANGED", List.of("1", "UPDATE", "F1")));
            check(entered.await(3, TimeUnit.SECONDS), "consumer is blocked");
            request(reader, socket);
            output.write(NetworkProtocol.utf8(NetworkProtocol.event("DATA_CHANGED", List.of("2", "UPDATE", "F1")) + "\n"
                    + NetworkProtocol.event("DATA_CHANGED", List.of("3", "UPDATE", "F1")) + "\n"));
            output.flush();
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(limits, new BackendClient.Listener() {
            public void onDataChanged(DataChangedEvent event) { entered.countDown(); await(release); }
            public void onDisconnected(String reason) { disconnected.countDown(); }
        })) {
            client.connect("127.0.0.1", server.port());
            check(entered.await(3, TimeUnit.SECONDS), "first callback blocks the single callback worker");
            check(failure(client.ping()) instanceof IOException, "queue overflow fails pending request");
            check(!client.isConnected(), "callback queue remains bounded by closing overloaded connection");
            release.countDown();
            check(disconnected.await(3, TimeUnit.SECONDS), "disconnect callback follows blocked consumer");
        } finally { release.countDown(); }
    }

    private static void replyPing(Socket socket, FrameReader reader, OutputStream output) throws Exception {
        NetworkProtocol.Request ping = request(reader, socket);
        check(ping.operation().equals("PING"), "expected ping");
        write(output, NetworkProtocol.response(ping.id(), true, "OK", List.of()));
    }

    private static NetworkProtocol.Request request(FrameReader reader, Socket socket) throws IOException {
        String line = reader.readLine(socket, 3000, false);
        if (line == null) { throw new IOException("Client disconnected before expected request"); }
        return NetworkProtocol.decodeRequest(line);
    }

    private static void ready(OutputStream output) throws IOException {
        write(output, NetworkProtocol.encodeLine("READY", "collaboration test", "0", "BACKEND/1"));
    }

    private static void write(OutputStream output, String line) throws IOException {
        output.write(NetworkProtocol.utf8(line + "\n")); output.flush();
    }

    private static Throwable failure(CompletableFuture<?> future) throws Exception {
        try { future.get(4, TimeUnit.SECONDS); }
        catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) { cause = cause.getCause(); }
            return cause;
        }
        throw new AssertionError("Expected future failure");
    }

    private static void await(CountDownLatch latch) {
        try { check(latch.await(5, TimeUnit.SECONDS), "consumer release timed out"); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }

    @FunctionalInterface private interface Handler { void run(Socket socket, FrameReader reader, OutputStream output) throws Exception; }

    private static final class FakeServer implements AutoCloseable {
        private final ServerSocket listener;
        private final Thread thread;
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile Socket accepted;
        private volatile boolean closing;

        FakeServer(Handler handler) throws IOException {
            listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            thread = Thread.ofVirtual().name("collaboration-client-test-server").start(() -> {
                try (Socket socket = listener.accept()) {
                    accepted = socket;
                    FrameReader reader = new FrameReader(socket.getInputStream(), NetworkProtocol.MAX_FRAME_BYTES);
                    List<String> hello = NetworkProtocol.parseLine(reader.readLine(socket, 3000, false));
                    check(hello.equals(List.of("HELLO", "BackendClient", "", "BACKEND/1")), "modern handshake");
                    handler.run(socket, reader, socket.getOutputStream());
                } catch (Throwable ex) {
                    if (!closing) { failure.set(ex); }
                }
            });
        }

        int port() { return listener.getLocalPort(); }

        public void close() throws Exception {
            closing = true;
            listener.close();
            if (accepted != null) { accepted.close(); }
            thread.interrupt();
            thread.join(3500);
            check(!thread.isAlive(), "fake server did not stop");
            if (failure.get() != null) { throw new AssertionError("Fake server failed", failure.get()); }
        }
    }
}