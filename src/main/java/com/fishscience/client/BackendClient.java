package com.fishscience.client;

import com.fishscience.auth.AuthenticatedUser;
import com.fishscience.auth.SecurityEvent;
import com.fishscience.model.Fish;
import com.fishscience.model.FishPhoto;
import com.fishscience.protocol.PhotoCodec;
import java.util.Optional;
import com.fishscience.persistence.StoredAuditEntry;
import com.fishscience.protocol.CollaborationCodec;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.protocol.FrameReader;
import com.fishscience.protocol.NetworkProtocol;
import com.fishscience.protocol.PayloadCodec;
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
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单连接异步客户端。网络、发送和用户回调互相隔离；关闭后重连请创建新实例。
 * 请求超时只结束客户端等待，不能证明服务端未提交，故不会自动重试。
 */
public final class BackendClient implements AutoCloseable {
    public interface Listener {
        default void onEvent(String type, List<String> fields) { }
        default void onDataChanged(DataChangedEvent event) { }
        default void onCommentsChanged(CommentsChangedEvent event) { }
        default void onChat(ChatMessage message) { }
        default void onDisconnected(String reason) { }
    }

    private final ClientOptions options;
    private final Listener listener;
    private final Object lifecycle = new Object();
    private final ConcurrentHashMap<String, Pending> pending = new ConcurrentHashMap<>();
    private final ArrayBlockingQueue<Outbound> outbound;
    private final AtomicLong outboundBytes = new AtomicLong();
    private final Semaphore pendingSlots;
    private final ScheduledThreadPoolExecutor deadlines;
    private final ThreadPoolExecutor callbacks;
    private volatile boolean connected;
    private boolean connecting;
    private volatile boolean closed;
    private Socket socket;
    private FutureTask<InetSocketAddress> resolving;
    private FrameReader reader;
    private OutputStream output;
    private Thread sender;
    private Thread receiver;

    public BackendClient() {
        this(ClientOptions.defaults(), new Listener() { });
    }

    public BackendClient(Listener listener) {
        this(ClientOptions.defaults(), listener);
    }

    public BackendClient(ClientOptions options, Listener listener) {
        this.options = Objects.requireNonNull(options, "options");
        this.listener = Objects.requireNonNull(listener, "listener");
        this.outbound = new ArrayBlockingQueue<>(options.outboundQueueCapacity());
        this.pendingSlots = new Semaphore(options.maxPendingRequests());
        this.deadlines = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon(true).name("backend-client-deadlines").factory());
        deadlines.setRemoveOnCancelPolicy(true);
        deadlines.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        this.callbacks = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(options.callbackQueueCapacity()),
                Thread.ofPlatform().daemon(true).name("backend-client-callback").factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }

    public void connect(String host, int port) throws IOException {
        Socket candidate = new Socket();
        FutureTask<InetSocketAddress> resolver = new FutureTask<>(() ->
                new InetSocketAddress(InetAddress.getByName(host.trim()), port));
        synchronized (lifecycle) {
            if (closed || connected || connecting) {
                candidate.close();
                throw new IOException(closed ? "Client is permanently closed; create a new client to reconnect"
                        : "Client is already connected or connecting");
            }
            if (host == null || host.isBlank() || port < 1 || port > 65535) {
                candidate.close();
                throw new IOException("A host and a port within 1-65535 are required");
            }
            connecting = true;
            socket = candidate;
            resolving = resolver;
        }
        ScheduledFuture<?> watchdog = null;
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(options.connectTimeoutMillis());
        try {
            // The watchdog closes the candidate directly: it never waits for the lifecycle lock.
            // One absolute timeout covers connect, hello write, and handshake response.
            watchdog = deadlines.schedule(() -> {
                try {
                    candidate.close();
                } catch (IOException ignored) {
                    // Closing is the cancellation mechanism, not a successful handshake.
                }
            }, options.connectTimeoutMillis(), TimeUnit.MILLISECONDS);
            Thread.ofVirtual().name("backend-client-resolver").start(resolver);
            InetSocketAddress address;
            try {
                address = resolver.get(Math.max(1, end - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException("Connection interrupted", ex);
            } catch (ExecutionException ex) {
                throw new IOException("Host resolution failed", ex.getCause());
            } catch (TimeoutException ex) {
                throw new SocketTimeoutException("Host resolution timed out");
            }
            long remaining = end - System.nanoTime();
            if (remaining <= 0) { throw new SocketTimeoutException("Connection timed out"); }
            int connectMillis = (int) Math.min(Integer.MAX_VALUE, Math.max(1,
                    TimeUnit.NANOSECONDS.toMillis(remaining) + 1));
            candidate.connect(address, connectMillis);
            candidate.setTcpNoDelay(true);
            FrameReader candidateReader = new FrameReader(candidate.getInputStream(), options.maxFrameBytes());
            OutputStream candidateOutput = candidate.getOutputStream();
            byte[] hello = (NetworkProtocol.encodeLine("HELLO", "BackendClient", "", "BACKEND/1") + "\n")
                    .getBytes(StandardCharsets.UTF_8);
            candidateOutput.write(hello);
            candidateOutput.flush();
            String line = candidateReader.readLine(candidate, options.connectTimeoutMillis(), false);
            if (line == null) {
                throw new IOException("Server closed the connection during handshake");
            }
            List<String> ready = NetworkProtocol.parseLine(line);
            if (ready.size() != 4 || !ready.get(0).equals("READY") || !ready.get(3).equals("BACKEND/1")) {
                throw new IOException("Server does not advertise BACKEND/1 capability");
            }
            synchronized (lifecycle) {
                if (closed || candidate.isClosed()) {
                    throw new IOException("Connection closed during handshake");
                }
                reader = candidateReader;
                output = candidateOutput;
                connecting = false;
                connected = true;
                sender = Thread.ofVirtual().name("backend-client-sender").start(this::sendLoop);
                receiver = Thread.ofVirtual().name("backend-client-receiver").start(this::receiveLoop);
            }
        } catch (IOException | RuntimeException ex) {
            try {
                candidate.close();
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            terminate("Handshake failed", new IOException("Backend connection failed", ex));
            if (ex instanceof IOException io) {
                throw io;
            }
            throw new IOException("Backend connection failed", ex);
        } finally {
            if (watchdog != null) {
                watchdog.cancel(false);
            }
            resolver.cancel(true);
        }
    }
    public boolean isConnected() {
        return connected;
    }

    public CompletableFuture<List<String>> request(String operation, List<String> arguments) {
        final byte[] bytes;
        final String id = UUID.randomUUID().toString();
        try {
            if (operation == null || !operation.matches("[A-Z][A-Z_]{0,39}")) {
                throw new IOException("Invalid operation name");
            }
            String line = NetworkProtocol.request(id, operation, List.copyOf(arguments));
            bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
            if (bytes.length - 1 > options.maxFrameBytes()) {
                throw new IOException("Request exceeds the configured frame size");
            }
        } catch (IOException | RuntimeException ex) {
            return CompletableFuture.failedFuture(ex instanceof IOException ? ex : new IOException("Invalid request", ex));
        }
        synchronized (lifecycle) {
            if (!connected || closed) {
                Arrays.fill(bytes, (byte) 0);
                return CompletableFuture.failedFuture(new IOException("Client is not connected"));
            }
            if (!pendingSlots.tryAcquire()) {
                Arrays.fill(bytes, (byte) 0);
                return CompletableFuture.failedFuture(new IOException("Pending request limit reached"));
            }
            Pending item = new Pending(id);
            pending.put(id, item);
            item.future.whenComplete((value, failure) -> {
                if (item.future.isCancelled() && pending.remove(id, item)) {
                    cancelDeadline(item);
                    pendingSlots.release();
                }
            });
            try {
                item.deadline = deadlines.schedule(() -> {
                    if (pending.remove(id, item)) {
                        finish(item, null, new TimeoutException("Request timed out; server outcome may be unknown"));
                    }
                }, options.requestTimeoutMillis(), TimeUnit.MILLISECONDS);
                if (outboundBytes.get() + bytes.length > options.maxOutboundBytes()) {
                    rejectQueued(item, bytes, "Outbound byte budget exceeded");
                } else {
                    outboundBytes.addAndGet(bytes.length);
                    if (!outbound.offer(new Outbound(id, bytes))) {
                        outboundBytes.addAndGet(-bytes.length);
                        rejectQueued(item, bytes, "Outbound queue is full");
                    }
                }
            } catch (RejectedExecutionException ex) {
                rejectQueued(item, bytes, "Client is closed");
            }
            return item.future;
        }
    }

    private void rejectQueued(Pending item, byte[] bytes, String reason) {
        Arrays.fill(bytes, (byte) 0);
        if (pending.remove(item.id, item)) {
            finish(item, null, new IOException(reason));
        }
    }

    private void sendLoop() {
        try {
            while (connected) {
                Outbound frame = outbound.take();
                try {
                    if (!pending.containsKey(frame.id())) {
                        continue;
                    }
                    ScheduledFuture<?> watchdog = deadlines.schedule(() -> terminate("Write timed out",
                            new IOException("Socket write timed out; server outcome may be unknown")),
                            options.writeTimeoutMillis(), TimeUnit.MILLISECONDS);
                    try {
                        output.write(frame.bytes());
                        output.flush();
                    } finally {
                        watchdog.cancel(false);
                    }
                } finally {
                    outboundBytes.addAndGet(-frame.bytes().length);
                    Arrays.fill(frame.bytes(), (byte) 0);
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (connected) {
                terminate("Sender interrupted", new IOException("Sender interrupted", ex));
            }
        } catch (IOException | RuntimeException ex) {
            terminate("Connection write failed", new IOException("Connection write failed", ex));
        }
    }

    private void receiveLoop() {
        try {
            String line;
            while (connected && (line = reader.readLine(socket, options.requestTimeoutMillis(), true)) != null) {
                List<String> envelope = NetworkProtocol.parseLine(line);
                if (!envelope.isEmpty() && envelope.get(0).equals("EVENT")) {
                    if (envelope.size() != 3 || !envelope.get(1).matches("[A-Z][A-Z_]{0,39}")) {
                        throw new IOException("Malformed event envelope");
                    }
                    dispatchEvent(envelope.get(1), NetworkProtocol.unpack(envelope.get(2)));
                    continue;
                }
                NetworkProtocol.Response response = NetworkProtocol.decodeResponse(line);
                Pending item = pending.remove(response.id());
                if (item == null) {
                    // A late response after a timeout must not complete another request.
                    continue;
                }
                if (response.success()) {
                    finish(item, response.fields(), null);
                } else {
                    String message = response.fields().isEmpty() ? response.code() : response.fields().get(0);
                    finish(item, null, new BackendRemoteException(response.code(), message));
                }
            }
            if (connected) {
                terminate("Server closed the connection", new IOException("Server closed the connection"));
            }
        } catch (IOException | RuntimeException ex) {
            terminate("Connection read failed", new IOException("Connection read failed", ex));
        }
    }

    private void dispatchEvent(String type, List<String> fields) throws IOException {
        List<String> immutable = List.copyOf(fields);
        // 在接收线程验证已知事件，不能将损坏的领域数据交给界面；未知类型保留 raw 兼容。
        Runnable typed = switch (type) {
            case "DATA_CHANGED" -> {
                DataChangedEvent event = CollaborationCodec.readDataChanged(immutable);
                yield () -> listener.onDataChanged(event);
            }
            case "COMMENTS_CHANGED" -> {
                CommentsChangedEvent event = CollaborationCodec.readCommentsChanged(immutable);
                yield () -> listener.onCommentsChanged(event);
            }
            case "CHAT_MESSAGE" -> {
                ChatMessage message = CollaborationCodec.readChatMessage(immutable);
                yield () -> listener.onChat(message);
            }
            default -> () -> { };
        };
        try {
            callbacks.execute(() -> {
                try {
                    typed.run();
                } catch (RuntimeException ignored) {
                    // typed 与 raw 分别隔离消费者异常，任何一个失败都不吞掉另一个回调。
                }
                try {
                    listener.onEvent(type, immutable);
                } catch (RuntimeException ignored) {
                    // A consumer exception cannot kill the receiver or strand requests.
                }
            });
        } catch (RejectedExecutionException ex) {
            terminate("Callback queue is full", new IOException("Callback queue is full"));
        }
    }

    private void finish(Pending item, List<String> fields, Throwable failure) {
        cancelDeadline(item);
        // A resource slot remains held until user synchronous continuations return.
        // Thus completion threads cannot grow beyond maxPendingRequests, even for slow consumers.
        Thread.ofVirtual().name("backend-client-completion").start(() -> {
            try {
                if (failure == null) {
                    item.future.complete(List.copyOf(fields));
                } else {
                    item.future.completeExceptionally(failure);
                }
            } finally {
                pendingSlots.release();
            }
        });
    }

    private static void cancelDeadline(Pending item) {
        ScheduledFuture<?> deadline = item.deadline;
        if (deadline != null) {
            deadline.cancel(false);
        }
    }

    private void terminate(String reason, IOException cause) {
        synchronized (lifecycle) {
            if (closed) {
                return;
            }
            closed = true;
            connected = false;
            if (resolving != null) {
                resolving.cancel(true);
            }
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException cleanup) {
                    cause.addSuppressed(cleanup);
                }
            }
            if (sender != null) {
                sender.interrupt();
            }
            List<Outbound> discarded = new ArrayList<>();
            outbound.drainTo(discarded);
            for (Outbound frame : discarded) {
                outboundBytes.addAndGet(-frame.bytes().length);
                Arrays.fill(frame.bytes(), (byte) 0);
            }
            for (Pending item : pending.values()) {
                if (pending.remove(item.id, item)) {
                    finish(item, null, cause);
                }
            }
            deadlines.shutdownNow();
            callbacks.getQueue().clear();
            try {
                callbacks.execute(() -> {
                    try {
                        listener.onDisconnected(reason);
                    } catch (RuntimeException ignored) {
                        // Callback failures do not escape client cleanup.
                    }
                });
            } catch (RejectedExecutionException ignored) {
                // A previous callback can keep the bounded queue occupied during close.
            }
            callbacks.shutdown();
        }
    }

    @Override
    public void close() {
        terminate("Client closed", new IOException("Client closed"));
    }

    public CompletableFuture<AuthenticatedUser> login(String username, char[] password) {
        return typed("LOGIN", () -> List.of(username, new String(Objects.requireNonNull(password, "password"))), PayloadCodec::readUser);
    }

    public CompletableFuture<Void> logout() {
        return typed("LOGOUT", List::of, fields -> {
            if (!fields.isEmpty()) { throw new IOException("Unexpected logout response"); }
            return null;
        });
    }

    public CompletableFuture<FishResult> list(FishQuery query) {
        return typed("LIST", () -> PayloadCodec.query(query), PayloadCodec::readFishResult);
    }

    public CompletableFuture<FishDetail> get(String id) {
        return typed("GET", () -> List.of(id), PayloadCodec::readFishDetail);
    }

    public CompletableFuture<Optional<FishPhoto>> photo(String id) {
        return typed("PHOTO", () -> List.of(id), PhotoCodec::decode);
    }

    public CompletableFuture<FishComparison> compare(String left, String right) {
        return typed("COMPARE", () -> List.of(left, right), PayloadCodec::readFishComparison);
    }

    public CompletableFuture<FishStatistics> stats() {
        return typed("STATS", List::of, PayloadCodec::readFishStatistics);
    }

    public CompletableFuture<FishResult> create(long revision, Fish fish) {
        return typed("CREATE", () -> withPrefix(List.of(Long.toString(revision)), PayloadCodec.fish(fish)), PayloadCodec::readFishResult);
    }

    public CompletableFuture<FishResult> update(long revision, String id, Fish fish) {
        return typed("UPDATE", () -> withPrefix(List.of(Long.toString(revision), id), PayloadCodec.fish(fish)), PayloadCodec::readFishResult);
    }

    public CompletableFuture<FishResult> delete(long revision, String id) {
        return typed("DELETE", () -> List.of(Long.toString(revision), id), PayloadCodec::readFishResult);
    }

    public CompletableFuture<FishResult> importCsv(long revision, String csv) {
        return typed("IMPORT", () -> List.of(Long.toString(revision), csv), PayloadCodec::readFishResult);
    }

    public CompletableFuture<ExportResult> exportCsv(FishQuery query) {
        return typed("EXPORT", () -> PayloadCodec.query(query), PayloadCodec::readExportResult);
    }

    public CompletableFuture<CommentResult> addComment(long revision, String id, String text) {
        return typed("COMMENT", () -> List.of(Long.toString(revision), id, text), PayloadCodec::readCommentResult);
    }

    public CompletableFuture<BackupResult> backup(long revision) {
        return typed("BACKUP", () -> List.of(Long.toString(revision)), PayloadCodec::readBackupResult);
    }

    public CompletableFuture<List<String>> listBackups() {
        return typed("LIST_BACKUPS", List::of, PayloadCodec::readStrings);
    }

    public CompletableFuture<RestoreResult> restore(long revision, String id) {
        return typed("RESTORE", () -> List.of(Long.toString(revision), id), PayloadCodec::readRestoreResult);
    }

    public CompletableFuture<List<StoredAuditEntry>> audit() {
        return typed("AUDIT", List::of, PayloadCodec::readAudit);
    }

    public CompletableFuture<List<SecurityEvent>> securityLog() {
        return typed("SECURITY_LOG", List::of, PayloadCodec::readSecurity);
    }

    public CompletableFuture<ChatMessage> chat(String text) {
        return typed("CHAT", () -> List.of(text), PayloadCodec::readChatMessage);
    }

    public CompletableFuture<Void> ping() {
        return typed("PING", List::of, fields -> {
            if (!fields.isEmpty()) { throw new IOException("Unexpected ping response"); }
            return null;
        });
    }

    private <T> CompletableFuture<T> typed(String operation, Arguments arguments, Decoder<T> decoder) {
        try {
            return request(operation, arguments.get()).thenApply(fields -> {
                try {
                    return decoder.read(fields);
                } catch (IOException | RuntimeException ex) {
                    throw new java.util.concurrent.CompletionException(new IOException("Invalid " + operation + " response", ex));
                }
            });
        } catch (IOException | RuntimeException ex) {
            return CompletableFuture.failedFuture(ex instanceof IOException ? ex : new IOException("Invalid " + operation + " arguments", ex));
        }
    }

    private static List<String> withPrefix(List<String> prefix, List<String> fields) {
        List<String> all = new ArrayList<>(prefix);
        all.addAll(fields);
        return List.copyOf(all);
    }

    @FunctionalInterface
    private interface Arguments { List<String> get() throws IOException; }
    @FunctionalInterface
    private interface Decoder<T> { T read(List<String> fields) throws IOException; }

    private static final class Pending {
        private final String id;
        private final CompletableFuture<List<String>> future = new CompletableFuture<>();
        private volatile ScheduledFuture<?> deadline;
        Pending(String id) { this.id = id; }
    }

    private record Outbound(String id, byte[] bytes) { }
}