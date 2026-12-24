package com.fishscience.server;

import com.fishscience.auth.AuthService;
import com.fishscience.auth.AuthenticatedUser;
import com.fishscience.auth.Permission;
import com.fishscience.auth.SessionCredentials;
import com.fishscience.exchange.FishCsvCodec;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.StateRepository;
import com.fishscience.persistence.PhotoRepository;
import com.fishscience.protocol.PhotoCodec;
import com.fishscience.protocol.FrameReader;
import com.fishscience.protocol.CollaborationCodec;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.NetworkProtocol;
import com.fishscience.protocol.PayloadCodec;
import com.fishscience.service.ServiceException;
import com.fishscience.service.FishResult;
import com.fishscience.service.CommentResult;
import com.fishscience.service.BackupResult;
import com.fishscience.service.RestoreResult;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.SharedFishService;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 正式共享 Socket 接入。连接标识由服务器生成，凭据只保存在该连接处理器中。
 * 单连接请求按接收顺序执行；出站队列与写超时隔离慢客户端。注入仓库仍由应用关闭。
 */
public final class BackendServer implements AutoCloseable {
    private final InetSocketAddress address;
    private final SharedFishService service;
    private final AuthService authentication;
    private final StateRepository repository;
    private final PhotoRepository photos;
    private final ServerOptions options;
    private final Semaphore slots;
    // 提交、事件入队与订阅切换共享顺序；读请求不持有此锁。
    private final Object collaborationLock = new Object();
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "backend-write-watchdog");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean running;
    private volatile boolean closed;
    private volatile boolean shutdownComplete;
    private ServerSocket listener;
    private int boundPort = -1;

    public BackendServer(InetSocketAddress address, SharedFishService service, AuthService authentication,
                         StateRepository repository, ServerOptions options) {
        this(address, service, authentication, repository, options, (id, scientificName) -> java.util.Optional.empty());
    }

    public BackendServer(InetSocketAddress address, SharedFishService service, AuthService authentication,
                         StateRepository repository, ServerOptions options, PhotoRepository photos) {
        this.photos = Objects.requireNonNull(photos, "photos");
        this.address = Objects.requireNonNull(address, "address");
        this.service = Objects.requireNonNull(service, "service");
        this.authentication = Objects.requireNonNull(authentication, "authentication");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.options = Objects.requireNonNull(options, "options");
        this.slots = new Semaphore(options.maxConnections());
    }

    /** 同步完成绑定，返回后即可连接；一个实例只能启动一次。 */
    public synchronized void start() throws IOException {
        if (closed || listener != null) {
            throw new IOException("Server has already been started or closed");
        }
        ServerSocket candidate = new ServerSocket();
        try {
            candidate.setReuseAddress(true);
            candidate.bind(address);
        } catch (IOException | RuntimeException ex) {
            try {
                candidate.close();
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
        listener = candidate;
        boundPort = candidate.getLocalPort();
        running = true;
        workers.submit(this::acceptLoop);
    }

    public synchronized int port() {
        if (boundPort < 0) {
            throw new IllegalStateException("Server is not bound");
        }
        return boundPort;
    }

    /** 当前占用连接名额的数量，包含等待握手和清理中的连接。 */
    public int connectionCount() {
        return connections.size();
    }

    /** 仅在所有工作任务停止后为 true；关闭失败时应用不能释放仓库的进程锁。 */
    public boolean isShutdownComplete() {
        return shutdownComplete;
    }

    private void acceptLoop() {
        while (running) {
            Socket socket = null;
            try {
                socket = listener.accept();
                if (!running || !slots.tryAcquire()) {
                    socket.close();
                    continue;
                }
                Connection connection;
                try {
                    socket.setTcpNoDelay(true);
                    connection = new Connection(socket);
                } catch (IOException | RuntimeException ex) {
                    slots.release();
                    socket.close();
                    continue;
                }
                connections.add(connection);
                try {
                    workers.submit(connection::run);
                } catch (RejectedExecutionException ex) {
                    connection.close();
                    connection.release();
                }
            } catch (IOException ex) {
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (IOException ignored) {
                        // The connection is already unusable.
                    }
                }
                if (running) {
                    System.err.println("Backend accept failed; stopping listener");
                    running = false;
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        synchronized (this) {
            if (shutdownComplete) {
                return;
            }
            closed = true;
            running = false;
            if (listener != null) {
                try {
                    listener.close();
                } catch (IOException ex) {
                    failure = ex;
                }
            }
        }
        for (Connection connection : connections) {
            connection.close();
        }
        watchdog.shutdownNow();
        workers.shutdown();
        try {
            if (!workers.awaitTermination(10, TimeUnit.SECONDS)) {
                workers.shutdownNow();
                if (!workers.awaitTermination(1, TimeUnit.SECONDS)) {
                    throw new IOException("Server requests did not stop within shutdown deadline");
                }
            }
            if (!watchdog.awaitTermination(1, TimeUnit.SECONDS)) {
                throw new IOException("Server watchdog did not stop within shutdown deadline");
            }
            shutdownComplete = true;
        } catch (InterruptedException ex) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while stopping server", ex);
        }
        if (failure != null) {
            throw failure;
        }
    }

    private final class Connection {
        private final Socket socket;
        private final String connectionId = UUID.randomUUID().toString();
        private final AtomicBoolean disconnected = new AtomicBoolean();
        private final ArrayBlockingQueue<byte[]> outbound = new ArrayBlockingQueue<>(options.outboundQueueCapacity());
        private final AtomicLong outstandingBytes = new AtomicLong();
        private final LinkedHashSet<String> recentRequestIds = new LinkedHashSet<>();
        private final FrameReader reader;
        private SessionCredentials session;
        private volatile boolean subscribed;
        private final Object outboundLock = new Object();
        private boolean extended;

        Connection(Socket socket) throws IOException {
            this.socket = socket;
            this.reader = new FrameReader(socket.getInputStream(), options.maxFrameBytes());
        }

        void run() {
            try {
                workers.submit(this::writeLoop);
                String helloLine = reader.readLine(socket, options.handshakeTimeoutMillis(), false);
                if (helloLine == null) {
                    return;
                }
                List<String> hello = NetworkProtocol.parseLine(helloLine);
                if (hello.isEmpty() || !hello.get(0).equals("HELLO") || hello.size() < 3 || hello.size() > 4) {
                    return;
                }
                extended = hello.size() == 4;
                if (extended && !hello.get(3).equals("BACKEND/1")) {
                    return;
                }
                RepositoryState snapshot = repository.snapshot();
                if (extended) {
                    enqueue(NetworkProtocol.encodeLine("READY", "FishScience backend", Integer.toString(snapshot.fishes().size()),
                            "BACKEND/1"));
                } else {
                    enqueue(NetworkProtocol.encodeLine("READY", "FishScience backend - read only", Integer.toString(snapshot.fishes().size())));
                    sendLegacySnapshot(snapshot);
                }
                while (!disconnected.get()) {
                    String line = reader.readLine(socket, options.frameTimeoutMillis(), true);
                    if (line == null) {
                        return;
                    }
                    if (extended) {
                        handleExtended(line);
                    } else {
                        handleLegacy(line);
                    }
                }
            } catch (IOException | RuntimeException ex) {
                // Do not log raw frames, passwords, tokens or user-supplied exception text.
            } finally {
                close();
                try {
                    synchronized (collaborationLock) {
                        subscribed = false;
                        session = null;
                        authentication.disconnect(connectionId);
                    }
                } catch (ServiceException ex) {
                    System.err.println("Backend session cleanup could not record a security event");
                } finally {
                    release();
                }
            }
        }

        private void handleLegacy(String line) throws IOException {
            List<String> fields = NetworkProtocol.parseLine(line);
            if (fields.size() == 1) {
                switch (fields.get(0)) {
                    case "REFRESH" -> sendLegacySnapshot(repository.snapshot());
                    case "PING" -> enqueue(NetworkProtocol.encodeLine("PONG"));
                    case "QUIT" -> close();
                    default -> enqueue(NetworkProtocol.encodeLine("ERROR", "Legacy connections are read only"));
                }
            } else {
                enqueue(NetworkProtocol.encodeLine("ERROR", "Legacy connections are read only"));
            }
        }

        private void sendLegacySnapshot(RepositoryState state) throws IOException {
            String csv = FishCsvCodec.encode(state.fishes());
            enqueue(NetworkProtocol.encodeLine("DATA", Integer.toString(state.fishes().size()),
                    Base64.getEncoder().encodeToString(csv.getBytes(StandardCharsets.UTF_8))));
        }

        private void handleExtended(String line) throws IOException {
            List<String> outer = NetworkProtocol.parseLine(line);
            if (outer.size() < 2 || !outer.get(0).equals("REQUEST") || !validId(outer.get(1))) {
                throw new IOException("Invalid request envelope");
            }
            String id = outer.get(1);
            final NetworkProtocol.Request request;
            try {
                request = NetworkProtocol.decodeRequest(line);
            } catch (IOException | IllegalArgumentException ex) {
                if (outer.size() >= 3 && outer.get(2).equals("LOGIN")) {
                    synchronized (collaborationLock) {
                        subscribed = false;
                        session = null;
                        try {
                            authentication.disconnect(connectionId);
                        } catch (ServiceException cleanup) {
                            respond(id, false, cleanup.code().name(), List.of("Security storage is unavailable"));
                            return;
                        }
                        respond(id, false, "INVALID_ARGUMENT", List.of("Invalid request envelope or payload"));
                    }
                } else {
                    respond(id, false, "INVALID_ARGUMENT", List.of("Invalid request envelope or payload"));
                }
                return;
            }
            if (!recentRequestIds.add(id)) {
                respond(id, false, "INVALID_ARGUMENT", List.of("Duplicate request identifier"));
                return;
            }
            if (recentRequestIds.size() > 1024) {
                recentRequestIds.remove(recentRequestIds.iterator().next());
            }
            if (orderedOperation(request.operation())) {
                synchronized (collaborationLock) {
                    execute(request);
                }
            } else {
                execute(request);
            }
        }

        private void execute(NetworkProtocol.Request request) throws IOException {
            List<PendingEvent> events = new ArrayList<>();
            try {
                List<String> result = dispatch(request.operation(), request.arguments(), events);
                respond(request.id(), true, "OK", result);
            } catch (ServiceException ex) {
                respond(request.id(), false, ex.code().name(), List.of(ex.getMessage()));
            } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException ex) {
                respond(request.id(), false, "INVALID_ARGUMENT", List.of("Invalid operation arguments"));
            } catch (RuntimeException ex) {
                respond(request.id(), false, "STORAGE_FAILURE", List.of("Server operation failed"));
            } finally {
                // 提交成功即发布；发送者响应过大或连接失败不撤销通知，也不回滚已提交数据。
                broadcast(events);
            }
        }

        private List<String> dispatch(String operation, List<String> arguments, List<PendingEvent> events) throws IOException {
            return switch (operation) {
                case "LOGIN" -> {
                    subscribed = false;
                    session = null;
                    authentication.disconnect(connectionId);
                    count(arguments, 2);
                    char[] password = arguments.get(1).toCharArray();
                    try {
                        session = authentication.login(connectionId, arguments.get(0), password);
                        AuthenticatedUser user = authentication.require(session, Permission.READ);
                        subscribed = true;
                        yield PayloadCodec.user(user);
                    } finally {
                        Arrays.fill(password, '\0');
                    }
                }
                case "LOGOUT" -> {
                    count(arguments, 0);
                    subscribed = false;
                    try {
                        authentication.logout(session);
                    } finally {
                        session = null;
                    }
                    yield List.of();
                }
                case "LIST" -> {
                    count(arguments, 5);
                    yield PayloadCodec.fishResult(service.list(session, PayloadCodec.readQuery(arguments)));
                }
                case "GET" -> {
                    count(arguments, 1);
                    yield PayloadCodec.fishDetail(service.get(session, arguments.get(0)));
                }
                case "PHOTO" -> {
                    count(arguments, 1);
                    var detail = service.get(session, arguments.get(0));
                    yield PhotoCodec.encode(photos.find(detail.fish().getId(), detail.fish().getScientificName()));
                }
                case "COMPARE" -> {
                    count(arguments, 2);
                    yield PayloadCodec.fishComparison(service.compare(session, arguments.get(0), arguments.get(1)));
                }
                case "STATS" -> {
                    count(arguments, 0);
                    yield PayloadCodec.fishStatistics(service.stats(session));
                }
                case "CREATE" -> {
                    count(arguments, 9);
                    FishResult result = service.create(session, revision(arguments.get(0)),
                            PayloadCodec.readFish(arguments.subList(1, 9)));
                    changed(events, result.revision(), "CREATE", arguments.get(1), false);
                    yield PayloadCodec.fishResult(result);
                }
                case "UPDATE" -> {
                    count(arguments, 10);
                    FishResult result = service.update(session, revision(arguments.get(0)), arguments.get(1),
                            PayloadCodec.readFish(arguments.subList(2, 10)));
                    changed(events, result.revision(), "UPDATE", arguments.get(1), false);
                    yield PayloadCodec.fishResult(result);
                }
                case "DELETE" -> {
                    count(arguments, 2);
                    FishResult result = service.delete(session, revision(arguments.get(0)), arguments.get(1));
                    changed(events, result.revision(), "DELETE", arguments.get(1), true);
                    yield PayloadCodec.fishResult(result);
                }
                case "IMPORT" -> {
                    count(arguments, 2);
                    FishResult result = service.importCsv(session, revision(arguments.get(0)), arguments.get(1));
                    changed(events, result.revision(), "IMPORT", "", true);
                    yield PayloadCodec.fishResult(result);
                }
                case "EXPORT" -> {
                    count(arguments, 5);
                    yield PayloadCodec.exportResult(service.exportCsv(session, PayloadCodec.readQuery(arguments)));
                }
                case "COMMENT" -> {
                    count(arguments, 3);
                    CommentResult result = service.addComment(session, revision(arguments.get(0)), arguments.get(1), arguments.get(2));
                    changed(events, result.revision(), "COMMENT", result.comment().fishId(), true);
                    yield PayloadCodec.commentResult(result);
                }
                case "BACKUP" -> {
                    count(arguments, 1);
                    BackupResult result = service.backup(session, revision(arguments.get(0)));
                    changed(events, result.revision(), "BACKUP", "", false);
                    yield PayloadCodec.backupResult(result);
                }
                case "LIST_BACKUPS" -> {
                    count(arguments, 0);
                    yield PayloadCodec.strings(service.listBackups(session));
                }
                case "RESTORE" -> {
                    count(arguments, 2);
                    RestoreResult result = service.restore(session, revision(arguments.get(0)), arguments.get(1));
                    changed(events, result.revision(), "RESTORE", "", true);
                    yield PayloadCodec.restoreResult(result);
                }
                case "AUDIT" -> {
                    count(arguments, 0);
                    yield PayloadCodec.audit(service.audit(session));
                }
                case "SECURITY_LOG" -> {
                    count(arguments, 0);
                    yield PayloadCodec.security(service.securityLog(session));
                }
                case "CHAT" -> {
                    count(arguments, 1);
                    ChatMessage message = service.prepareChat(session, arguments.get(0));
                    List<String> fields = CollaborationCodec.chatMessage(message);
                    events.add(new PendingEvent("CHAT_MESSAGE", fields));
                    yield fields;
                }
                case "PING" -> {
                    count(arguments, 0);
                    yield List.of();
                }
                default -> throw new IllegalArgumentException("Unknown operation");
            };
        }

        private void respond(String id, boolean success, String code, List<String> fields) throws IOException {
            String line = NetworkProtocol.response(id, success, code, fields);
            if (line.getBytes(StandardCharsets.UTF_8).length > options.maxFrameBytes()) {
                line = NetworkProtocol.response(id, false, "MESSAGE_TOO_LARGE", List.of("Response exceeds frame limit; operation may have completed; reload to verify"));
            }
            enqueue(line);
        }

        private void enqueue(String line) throws IOException {
            byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
            if (bytes.length - 1 > options.maxFrameBytes()) {
                throw new IOException("Outgoing frame exceeds limit");
            }
            synchronized (outboundLock) {
                if (disconnected.get()) {
                    return;
                }
                long budget = outstandingBytes.addAndGet(bytes.length);
                if (budget > options.maxOutboundBytes() || !outbound.offer(bytes)) {
                    outstandingBytes.addAndGet(-bytes.length);
                    close();
                }
            }
        }

        private void writeLoop() {
            try {
                OutputStream output = socket.getOutputStream();
                while (!disconnected.get()) {
                    byte[] bytes = outbound.poll(250, TimeUnit.MILLISECONDS);
                    if (bytes == null) {
                        continue;
                    }
                    ScheduledFuture<?> timeout = null;
                    try {
                        timeout = watchdog.schedule(this::close, options.writeTimeoutMillis(), TimeUnit.MILLISECONDS);
                        output.write(bytes);
                        output.flush();
                    } finally {
                        if (timeout != null) {
                            timeout.cancel(false);
                        }
                        outstandingBytes.addAndGet(-bytes.length);
                    }
                }
            } catch (IOException | InterruptedException | RejectedExecutionException ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            } finally {
                close();
            }
        }

        void close() {
            if (disconnected.compareAndSet(false, true)) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // Closing a failed socket must remain idempotent.
                }
                byte[] queued;
                while ((queued = outbound.poll()) != null) {
                    outstandingBytes.addAndGet(-queued.length);
                }
            }
        }

        void release() {
            if (connections.remove(this)) {
                slots.release();
            }
        }
    }

    private record PendingEvent(String type, List<String> fields) {
        private PendingEvent { fields = List.copyOf(fields); }
    }

    private static boolean orderedOperation(String operation) {
        return switch (operation) {
            case "LOGIN", "LOGOUT", "CREATE", "UPDATE", "DELETE", "IMPORT", "COMMENT", "BACKUP", "RESTORE", "CHAT" -> true;
            default -> false;
        };
    }

    private static void changed(List<PendingEvent> events, long revision, String operation, String fishId,
                                boolean commentsChanged) throws IOException {
        events.add(new PendingEvent("DATA_CHANGED", CollaborationCodec.dataChanged(new DataChangedEvent(revision, operation, fishId))));
        if (commentsChanged) {
            events.add(new PendingEvent("COMMENTS_CHANGED", CollaborationCodec.commentsChanged(new CommentsChangedEvent(revision, fishId))));
        }
    }

    /** 调用方持有 collaborationLock；入队不执行网络写入，慢订阅者只影响自己的连接。 */
    private void broadcast(List<PendingEvent> events) {
        if (events.isEmpty()) { return; }
        final List<String> frames = new ArrayList<>();
        try {
            for (PendingEvent event : events) { frames.add(NetworkProtocol.event(event.type(), event.fields())); }
        } catch (IOException | RuntimeException ex) {
            // 元数据由服务端生成；即便通知编码失败也不能把已经提交的修改伪报失败。
            System.err.println("Backend collaboration event could not be encoded");
            return;
        }
        for (Connection recipient : connections) {
            if (!recipient.subscribed || !recipient.extended || recipient.disconnected.get()) { continue; }
            try {
                // 一组通知之间不能插入该接收者其他请求的响应。
                synchronized (recipient.outboundLock) {
                    for (String frame : frames) { recipient.enqueue(frame); }
                }
            } catch (IOException | RuntimeException ex) {
                recipient.close();
            }
        }
    }
    private static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,64}");
    }

    private static void count(List<String> arguments, int count) {
        if (arguments.size() != count) {
            throw new IllegalArgumentException("Wrong number of operation arguments");
        }
    }

    private static long revision(String value) {
        if (!value.matches("0|[1-9][0-9]*")) {
            throw new IllegalArgumentException("Invalid revision");
        }
        return Long.parseLong(value);
    }
}