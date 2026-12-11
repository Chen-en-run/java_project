package com.fishscience.client;

import com.fishscience.protocol.FrameReader;
import com.fishscience.protocol.NetworkProtocol;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Fake-server checks isolate client request matching and resource cleanup from server behavior. */
public final class BackendClientTest {
    private BackendClientTest() { }

    public static void main(String[] args) throws Exception {
        testOutOfOrderResponses();
        testRemoteError();
        testHandshakeRejection();
        testTimeoutWithoutRetry();
        testCloseAndDisconnect();
        testMalformedResponses();
        testSlowConsumers();
        testPendingLimit();
        testOutboundLimit();
        testLocalFrameLimit();
        System.out.println("BackendClientTest: 10 groups passed.");
    }

    private static ClientOptions options(int timeout, int frame, int pending, int queue, int budget) {
        return new ClientOptions(1500, timeout, frame, pending, queue, budget, 1500, 8);
    }

    private static void testOutOfOrderResponses() throws Exception {
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            NetworkProtocol.Request first = request(reader, socket);
            NetworkProtocol.Request second = request(reader, socket);
            write(output, NetworkProtocol.response(second.id(), true, "OK", List.of("second")));
            write(output, NetworkProtocol.response(first.id(), true, "OK", List.of("first")));
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient()) {
            client.connect("127.0.0.1", server.port());
            CompletableFuture<List<String>> first = client.request("FIRST", List.of());
            CompletableFuture<List<String>> second = client.request("SECOND", List.of());
            check(first.get(2, TimeUnit.SECONDS).equals(List.of("first")), "first response must match its id");
            check(second.get(2, TimeUnit.SECONDS).equals(List.of("second")), "out-of-order response must match id");
        }
    }

    private static void testRemoteError() throws Exception {
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            NetworkProtocol.Request denied = request(reader, socket);
            write(output, NetworkProtocol.response(denied.id(), false, "FORBIDDEN", List.of("Permission denied")));
            NetworkProtocol.Request ping = request(reader, socket);
            write(output, NetworkProtocol.response(ping.id(), true, "OK", List.of()));
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient()) {
            client.connect("127.0.0.1", server.port());
            Throwable error = failure(client.request("AUDIT", List.of()));
            check(error instanceof BackendRemoteException remote && remote.code().equals("FORBIDDEN"), "remote code retained");
            client.ping().get(2, TimeUnit.SECONDS);
            check(client.isConnected(), "business rejection must not disconnect");
        }
    }

    private static void testHandshakeRejection() throws Exception {
        try (FakeServer server = new FakeServer((socket, reader, output) ->
                write(output, NetworkProtocol.encodeLine("READY", "old demo", "10")));
                BackendClient client = new BackendClient()) {
            expectIo(() -> client.connect("127.0.0.1", server.port()));
            check(!client.isConnected(), "old demo is not a modern backend");
            check(failure(client.ping()) instanceof IOException, "failed handshake cannot accept requests");
        }
        CountDownLatch entered = new CountDownLatch(1);
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            entered.countDown();
            reader.readLine(socket, 2000, false);
        }); BackendClient client = new BackendClient()) {
            CompletableFuture<Void> connection = CompletableFuture.runAsync(() -> {
                try { client.connect("127.0.0.1", server.port()); }
                catch (IOException ex) { throw new java.util.concurrent.CompletionException(ex); }
            });
            check(entered.await(2, TimeUnit.SECONDS), "handshake accepted");
            long start = System.nanoTime();
            client.close();
            check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1000, "close must not wait for handshake lock");
            check(failure(connection) instanceof IOException, "closing cancels handshake");
        }
    }

    private static void testTimeoutWithoutRetry() throws Exception {
        AtomicInteger received = new AtomicInteger();
        CountDownLatch timedOut = new CountDownLatch(1);
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            NetworkProtocol.Request old = request(reader, socket);
            received.incrementAndGet();
            check(timedOut.await(2, TimeUnit.SECONDS), "client timeout observed");
            write(output, NetworkProtocol.response(old.id(), true, "OK", List.of("late")));
            NetworkProtocol.Request next = request(reader, socket);
            received.incrementAndGet();
            check(!next.id().equals(old.id()), "next request must use a fresh id");
            write(output, NetworkProtocol.response(next.id(), true, "OK", List.of("next")));
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(options(300, 4096, 8, 8, 8192), new BackendClient.Listener() { })) {
            client.connect("127.0.0.1", server.port());
            check(failure(client.request("MUTATE", List.of())) instanceof TimeoutException, "request times out");
            timedOut.countDown();
            check(client.request("NEXT", List.of()).get(2, TimeUnit.SECONDS).equals(List.of("next")), "late response ignored");
            check(received.get() == 2, "mutation must never be retried automatically");
        }
    }

    private static void testCloseAndDisconnect() throws Exception {
        CountDownLatch received = new CountDownLatch(2);
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            request(reader, socket); received.countDown();
            request(reader, socket); received.countDown();
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient()) {
            client.connect("127.0.0.1", server.port());
            var first = client.request("ONE", List.of());
            var second = client.request("TWO", List.of());
            check(received.await(2, TimeUnit.SECONDS), "both requests sent");
            client.close(); client.close();
            check(failure(first) instanceof IOException && failure(second) instanceof IOException, "close fails every pending request");
            expectIo(() -> client.connect("127.0.0.1", server.port()));
        }
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            request(reader, socket);
            request(reader, socket);
            socket.close();
        }); BackendClient client = new BackendClient()) {
            client.connect("127.0.0.1", server.port());
            var first = client.request("ONE", List.of());
            var second = client.request("TWO", List.of());
            check(failure(first) instanceof IOException && failure(second) instanceof IOException, "disconnect fails every pending request");
        }
    }

    private static void testMalformedResponses() throws Exception {
        for (byte[] broken : List.of(new byte[]{(byte) 0xC3, 0x28, '\n'},
                ("x".repeat(513) + "\n").getBytes(StandardCharsets.UTF_8),
                "OCEANFISH/1,RESPONSE,partial".getBytes(StandardCharsets.UTF_8))) {
            try (FakeServer server = new FakeServer((socket, reader, output) -> {
                ready(output);
                request(reader, socket);
                output.write(broken); output.flush();
                socket.close();
            }); BackendClient client = new BackendClient(options(1000, 512, 8, 8, 2048), new BackendClient.Listener() { })) {
                client.connect("127.0.0.1", server.port());
                check(failure(client.ping()) instanceof IOException, "bad frames must fail outstanding request");
                check(!client.isConnected(), "bad frame closes connection");
            }
        }
    }

    private static void testSlowConsumers() throws Exception {
        CountDownLatch eventEntered = new CountDownLatch(1);
        CountDownLatch continuationEntered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch respond = new CountDownLatch(1);
        AtomicReference<Thread> callbackThread = new AtomicReference<>();
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            NetworkProtocol.Request first = request(reader, socket);
            write(output, NetworkProtocol.encodeLine("EVENT", "CHANGED", NetworkProtocol.pack(List.of("1"))));
            check(respond.await(2, TimeUnit.SECONDS), "test continuation registered");
            write(output, NetworkProtocol.response(first.id(), true, "OK", List.of("first")));
            NetworkProtocol.Request second = request(reader, socket);
            write(output, NetworkProtocol.response(second.id(), true, "OK", List.of("second")));
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(new BackendClient.Listener() {
            public void onEvent(String type, List<String> fields) {
                callbackThread.set(Thread.currentThread());
                check(type.equals("CHANGED") && fields.equals(List.of("1")), "event payload");
                eventEntered.countDown();
                await(release);
                throw new IllegalStateException("Consumer error must not break client");
            }
        })) {
            client.connect("127.0.0.1", server.port());
            var first = client.request("ONE", List.of()).thenApply(value -> {
                continuationEntered.countDown(); await(release); return value;
            });
            check(eventEntered.await(2, TimeUnit.SECONDS), "event callback runs");
            respond.countDown();
            check(continuationEntered.await(2, TimeUnit.SECONDS), "future continuation runs separately");
            check(client.request("TWO", List.of()).get(2, TimeUnit.SECONDS).equals(List.of("second")),
                    "slow callback and continuation must not block receiver");
            check(callbackThread.get() != Thread.currentThread(), "callbacks must run in background");
            release.countDown();
            first.get(2, TimeUnit.SECONDS);
        } finally {
            respond.countDown(); release.countDown();
        }
    }

    private static void testPendingLimit() throws Exception {
        CountDownLatch received = new CountDownLatch(1);
        CountDownLatch respond = new CountDownLatch(1);
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            NetworkProtocol.Request first = request(reader, socket);
            received.countDown();
            check(respond.await(2, TimeUnit.SECONDS), "pending limit exercised");
            write(output, NetworkProtocol.response(first.id(), true, "OK", List.of()));
            reader.readLine(socket, 1500, false);
        }); BackendClient client = new BackendClient(options(2000, 4096, 1, 1, 8192), new BackendClient.Listener() { })) {
            client.connect("127.0.0.1", server.port());
            var first = client.ping();
            check(received.await(2, TimeUnit.SECONDS), "one request in flight");
            Throwable busy = failure(client.ping());
            check(busy instanceof IOException && busy.getMessage().contains("limit"), "pending cap returns local failure");
            respond.countDown(); first.get(2, TimeUnit.SECONDS);
        } finally {
            respond.countDown();
        }
    }

    private static void testOutboundLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            socket.setReceiveBufferSize(1024);
            ready(output);
            check(release.await(5, TimeUnit.SECONDS), "outbound pressure completed");
        }); BackendClient client = new BackendClient(options(3000, 256 * 1024, 32, 1, 256 * 1024 + 1),
                new BackendClient.Listener() { })) {
            client.connect("127.0.0.1", server.port());
            java.util.ArrayList<CompletableFuture<List<String>>> requests = new java.util.ArrayList<>();
            for (int index = 0; index < 20; index++) {
                requests.add(client.request("PRESSURE", List.of("x".repeat(120_000))));
            }
            Throwable rejected = failure(CompletableFuture.anyOf(requests.toArray(CompletableFuture[]::new)));
            check(rejected instanceof IOException && (rejected.getMessage().contains("budget")
                    || rejected.getMessage().contains("queue")), "bounded outbound bytes/queue must reject pressure without blocking caller");
            release.countDown();
        } finally {
            release.countDown();
        }
    }

    private static void testLocalFrameLimit() throws Exception {
        AtomicInteger received = new AtomicInteger();
        try (FakeServer server = new FakeServer((socket, reader, output) -> {
            ready(output);
            try {
                if (reader.readLine(socket, 500, false) != null) { received.incrementAndGet(); }
            } catch (SocketTimeoutException expected) { }
        }); BackendClient client = new BackendClient(options(1000, 512, 8, 8, 1024), new BackendClient.Listener() { })) {
            client.connect("127.0.0.1", server.port());
            check(failure(client.request("LARGE", List.of("x".repeat(1000)))) instanceof IOException, "oversized request rejected locally");
            check(client.isConnected(), "local size rejection does not disconnect");
            server.awaitDone();
            check(received.get() == 0, "oversized local frame must not reach network");
        }
        try {
            new ClientOptions(1, 1, Integer.MAX_VALUE, 1, 1, Integer.MAX_VALUE, 1, 1);
            throw new AssertionError("invalid frame limit accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static NetworkProtocol.Request request(FrameReader reader, Socket socket) throws IOException {
        String line = reader.readLine(socket, 2500, false);
        if (line == null) { throw new IOException("Client disconnected before expected request"); }
        return NetworkProtocol.decodeRequest(line);
    }

    private static void ready(OutputStream output) throws IOException {
        write(output, NetworkProtocol.encodeLine("READY", "test backend", "0", "BACKEND/1"));
    }

    private static void write(OutputStream output, String line) throws IOException {
        output.write((line + "\n").getBytes(StandardCharsets.UTF_8)); output.flush();
    }

    private static Throwable failure(CompletableFuture<?> future) throws Exception {
        try {
            future.get(4, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) { cause = cause.getCause(); }
            return cause;
        }
        throw new AssertionError("expected future to fail");
    }

    private static void expectIo(Checked action) throws Exception {
        try { action.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("expected IOException");
    }

    private static void await(CountDownLatch latch) {
        try { check(latch.await(5, TimeUnit.SECONDS), "consumer release timed out"); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
    }

    private static void check(boolean condition, String message) {
        if (!condition) { throw new AssertionError(message); }
    }

    @FunctionalInterface private interface Checked { void run() throws Exception; }
    @FunctionalInterface private interface Handler { void run(Socket socket, FrameReader reader, OutputStream output) throws Exception; }

    private static final class FakeServer implements AutoCloseable {
        private final ServerSocket server;
        private final Thread thread;
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile Socket accepted;
        private volatile boolean closing;

        FakeServer(Handler handler) throws IOException {
            server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            thread = Thread.ofVirtual().name("client-test-server").start(() -> {
                try (Socket socket = server.accept()) {
                    accepted = socket;
                    FrameReader reader = new FrameReader(socket.getInputStream(), NetworkProtocol.MAX_FRAME_BYTES);
                    List<String> hello = NetworkProtocol.parseLine(reader.readLine(socket, 2500, false));
                    check(hello.equals(List.of("HELLO", "BackendClient", "", "BACKEND/1")), "modern hello");
                    handler.run(socket, reader, socket.getOutputStream());
                } catch (Throwable ex) {
                    if (!closing) { failure.set(ex); }
                }
            });
        }

        int port() { return server.getLocalPort(); }

        void awaitDone() throws Exception {
            thread.join(3500);
            check(!thread.isAlive(), "fake server did not finish");
            if (failure.get() != null) { throw new AssertionError("Fake server failed", failure.get()); }
        }

        public void close() throws Exception {
            closing = true;
            server.close();
            if (accepted != null) { accepted.close(); }
            thread.interrupt();
            thread.join(3500);
            check(!thread.isAlive(), "fake server thread leaked");
            if (failure.get() != null) { throw new AssertionError("Fake server failed", failure.get()); }
        }
    }
}