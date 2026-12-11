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
import com.fishscience.integration.SwingCollaborationAdapter;
import com.fishscience.model.Fish;
import com.fishscience.persistence.FileStateRepository;
import com.fishscience.persistence.RepositoryState;
import com.fishscience.persistence.StateRepository;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.FishQuery;
import com.fishscience.service.SharedFishService;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** 真实双客户端、持久化与 Swing EDT 交接验收，不以服务层调用代替网络操作。 */
public final class CollaborationTest {
    private static List<Account> accounts;

    private CollaborationTest() { }

    public static void main(String[] args) throws Exception {
        accounts = List.of(Account.create("admin", "管理员", Role.ADMIN, "admin-collab".toCharArray()),
                Account.create("editor", "编辑员", Role.EDITOR, "editor-collab".toCharArray()),
                Account.create("viewer", "访客", Role.VIEWER, "viewer-collab".toCharArray()));
        Path root = Files.createTempDirectory("fishscience-collaboration-");
        try {
            testAllVersionNotifications(root.resolve("versions"));
            testCommentsSurviveServerRestart(root.resolve("comments"));
            testChatBroadcast(root.resolve("chat"));
            testFailedOperationsDoNotBroadcast(root.resolve("failures"));
            testConcurrentVersionOrdering(root.resolve("order"));
            testCommittedOversizeResponseStillNotifies(root.resolve("oversize"));
            testReconnectResynchronizes(root.resolve("reconnect"));
            testFrontendEdtHandoff(root.resolve("frontend"));
            System.out.println("CollaborationTest: 8 groups passed.");
        } finally {
            Path absolute = root.toAbsolutePath().normalize();
            if (!absolute.getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize())
                    || !absolute.getFileName().toString().startsWith("fishscience-collaboration-")) {
                throw new IOException("Unexpected collaboration cleanup path");
            }
            try (var paths = Files.walk(absolute)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) { Files.delete(path); }
            }
        }
    }

    private static void testAllVersionNotifications(Path root) throws Exception {
        Events ea = new Events();
        Events eb = new Events();
        try (Fixture f = new Fixture(root); BackendClient a = f.client(ea, "admin"); BackendClient b = f.client(eb, "viewer")) {
            check(await(b.list(FishQuery.all())).revision() == 0, "initial authenticated synchronization");
            await(a.create(0, fish("NEW", "新资料")));
            data(ea, eb, 1, "CREATE", "NEW");
            await(a.update(1, "NEW", fish("NEW", "修改说明")));
            data(ea, eb, 2, "UPDATE", "NEW");
            var archive = await(a.backup(2));
            data(ea, eb, 3, "BACKUP", "");
            await(a.delete(3, "NEW"));
            data(ea, eb, 4, "DELETE", "NEW");
            comments(ea, eb, 4, "NEW");
            await(a.importCsv(4, FishCsvCodec.encode(List.of(fish("IMPORTED", "导入资料")))));
            data(ea, eb, 5, "IMPORT", "");
            comments(ea, eb, 5, "");
            await(a.restore(5, archive.id()));
            data(ea, eb, 6, "RESTORE", "");
            comments(ea, eb, 6, "");
            await(b.addComment(6, "NEW", "访客共享批注"));
            data(ea, eb, 7, "COMMENT", "NEW");
            comments(ea, eb, 7, "NEW");
            check(await(b.get("NEW")).comments().size() == 1, "notification can be followed by authoritative detail query");
            check(await(b.list(FishQuery.all())).revision() == 7, "reader sees newest version");
            check(ea.order.indexOf("D7") < ea.order.indexOf("C7"), "DATA before same-version COMMENTS for origin peer");
            check(eb.order.indexOf("D7") < eb.order.indexOf("C7"), "DATA before same-version COMMENTS for comment sender");
        }
    }

    private static void testCommentsSurviveServerRestart(Path root) throws Exception {
        Events ea = new Events();
        Events eb = new Events();
        try (Fixture f = new Fixture(root); BackendClient a = f.client(ea, "editor"); BackendClient b = f.client(eb, "viewer")) {
            var result = await(b.addComment(0, "F0001", "第一行\r\n第二行"));
            data(ea, eb, 1, "COMMENT", "F0001");
            comments(ea, eb, 1, "F0001");
            var detail = await(a.get("F0001"));
            check(detail.comments().get(0).id().equals(result.comment().id()), "same server-generated comment id");
            check(detail.comments().get(0).author().equals("访客") && detail.comments().get(0).role().equals("VIEWER"),
                    "comment identity comes from server");
        }
        try (Fixture restarted = new Fixture(root); BackendClient reader = restarted.client(new Events(), "viewer")) {
            var detail = await(reader.get("F0001"));
            check(detail.revision() == 1 && detail.comments().get(0).text().equals("第一行\r\n第二行"),
                    "comments and version survive server restart");
        }
    }

    private static void testChatBroadcast(Path root) throws Exception {
        Events ea = new Events();
        Events eb = new Events();
        try (Fixture f = new Fixture(root); BackendClient a = f.client(ea, "editor"); BackendClient b = f.client(eb, "viewer")) {
            ChatMessage ack = await(b.chat("你好,\"引用\"\r\n第二行 🐟"));
            ChatMessage origin = ea.chat();
            ChatMessage sender = eb.chat();
            check(origin.equals(ack) && sender.equals(ack), "response and both broadcasts share one message id and content");
            check(ack.username().equals("viewer") && ack.displayName().equals("访客") && ack.role() == Role.VIEWER,
                    "chat identity cannot be claimed by sender");
            java.time.Instant.parse(ack.createdAt());
            remote("INVALID_ARGUMENT", b.chat(" "));
            ChatMessage marker = await(a.chat("marker-after-invalid-chat"));
            check(ea.chat().id().equals(marker.id()) && eb.chat().id().equals(marker.id()), "invalid chat produces no extra broadcast");
            check(ea.data.isEmpty() && eb.data.isEmpty(), "chat does not change data revision");
            check(await(a.list(FishQuery.all())).revision() == 0, "chat does not consume transaction version");
        }
    }

    private static void testFailedOperationsDoNotBroadcast(Path root) throws Exception {
        Events ea = new Events();
        Events eb = new Events();
        try (Fixture f = new Fixture(root); BackendClient a = f.client(ea, "editor"); BackendClient b = f.client(eb, "viewer")) {
            await(a.create(0, fish("NEW", "已提交")));
            data(ea, eb, 1, "CREATE", "NEW");
            RepositoryState before = f.repository.snapshot();
            remote("CONFLICT", a.update(0, "NEW", fish("NEW", "过期修改")));
            remote("FORBIDDEN", b.delete(1, "NEW"));
            remote("INVALID_ARGUMENT", a.importCsv(1, "broken CSV"));
            f.repository.failCommit = true;
            remote("STORAGE_FAILURE", a.create(1, fish("FAILED", "故障写入")));
            remote("STORAGE_FAILURE", b.addComment(1, "NEW", "故障批注"));
            f.repository.failCommit = false;
            check(f.repository.snapshot() == before, "failed operation preserves complete state");
            ChatMessage marker = await(a.chat("failure-barrier"));
            check(ea.chat().id().equals(marker.id()) && eb.chat().id().equals(marker.id()), "barrier received after failures");
            check(ea.data.isEmpty() && eb.data.isEmpty() && ea.comments.isEmpty() && eb.comments.isEmpty(),
                    "failed or conflicting operations must not emit change events");
        }
    }

    private static void testConcurrentVersionOrdering(Path root) throws Exception {
        Events ea = new Events();
        Events eb = new Events();
        try (Fixture f = new Fixture(root); BackendClient a = f.client(ea, "editor"); BackendClient b = f.client(eb, "editor");
                var pool = Executors.newFixedThreadPool(2)) {
            CountDownLatch start = new CountDownLatch(1);
            List<java.util.concurrent.Future<?>> edits = new ArrayList<>();
            for (int worker = 0; worker < 2; worker++) {
                BackendClient client = worker == 0 ? a : b;
                final int actor = worker;
                edits.add(pool.submit(() -> {
                    try {
                        check(start.await(5, TimeUnit.SECONDS), "parallel start");
                        for (int item = 0; item < 4; item++) {
                            boolean committed = false;
                            for (int attempt = 0; attempt < 20 && !committed; attempt++) {
                                long revision = await(client.list(FishQuery.all())).revision();
                                try {
                                    await(client.create(revision, fish("P" + actor + "_" + item, "并发资料")));
                                    committed = true;
                                } catch (BackendRemoteException ex) {
                                    if (!ex.code().equals("CONFLICT")) { throw ex; }
                                    // 测试显式重新读取后重试，不是客户端自动重放未知结果。
                                }
                            }
                            check(committed, "bounded conflict resolution in test");
                        }
                    } catch (Exception ex) { throw new RuntimeException(ex); }
                }));
            }
            start.countDown();
            for (var edit : edits) { edit.get(20, TimeUnit.SECONDS); }
            for (long version = 1; version <= 8; version++) {
                check(ea.data().revision() == version && eb.data().revision() == version,
                        "each peer receives strictly increasing committed revisions");
            }
            check(await(a.list(FishQuery.all())).revision() == 8, "eight ordered commits");
        }
    }

    private static void testCommittedOversizeResponseStillNotifies(Path root) throws Exception {
        Events ea = new Events();
        Events eb = new Events();
        ServerOptions limits = new ServerOptions(4, 1024, 5000, 10000, 5000, 16, 4096);
        try (Fixture f = new Fixture(root, limits); BackendClient a = f.client(ea, "editor"); BackendClient b = f.client(eb, "viewer")) {
            remote("MESSAGE_TOO_LARGE", a.create(0, fish("SMALL", "已提交但全量响应过大")));
            data(ea, eb, 1, "CREATE", "SMALL");
            check(await(b.get("SMALL")).revision() == 1, "peer verifies successful commit despite origin response limit");
        }
    }

    private static void testReconnectResynchronizes(Path root) throws Exception {
        Events ea = new Events();
        Events eb = new Events();
        try (Fixture f = new Fixture(root); BackendClient a = f.client(ea, "editor")) {
            BackendClient b = f.client(eb, "viewer");
            await(b.list(FishQuery.all()));
            b.close();
            await(a.create(0, fish("OFFLINE", "离线期间新增")));
            ea.data();
            await(a.addComment(1, "OFFLINE", "离线期间批注"));
            ea.data(); ea.comment();
            ChatMessage missed = await(a.chat("离线聊天不回放"));
            check(ea.chat().id().equals(missed.id()), "sender sees offline-period chat");
            Events fresh = new Events();
            try (BackendClient reconnected = new BackendClient(fresh)) {
                reconnected.connect("127.0.0.1", f.server.port());
                remote("UNAUTHENTICATED", reconnected.list(FishQuery.all()));
                await(reconnected.login("viewer", "viewer-collab".toCharArray()));
                check(await(reconnected.list(FishQuery.all())).revision() == 2, "fresh login synchronizes latest list");
                check(await(reconnected.get("OFFLINE")).comments().size() == 1, "fresh detail includes missed comments");
                ChatMessage current = await(a.chat("重连后的新消息"));
                check(fresh.chat().id().equals(current.id()), "no replay of offline chat history");
                check(fresh.data.isEmpty() && fresh.comments.isEmpty(), "no replay of offline invalidation events");
            }
        }
    }

    private static void testFrontendEdtHandoff(Path root) throws Exception {
        AtomicReference<BackendClient> reader = new AtomicReference<>();
        AtomicReference<SwingCollaborationAdapter> adapterRef = new AtomicReference<>();
        AtomicLong rendered = new AtomicLong(-1);
        CountDownLatch newSnapshot = new CountDownLatch(1);
        CountDownLatch draftNotice = new CountDownLatch(1);
        CountDownLatch commentsNotice = new CountDownLatch(1);
        CountDownLatch chatNotice = new CountDownLatch(1);
        SwingCollaborationAdapter.View view = new SwingCollaborationAdapter.View() {
            public void onDataChanged(DataChangedEvent event, boolean draft) {
                check(SwingUtilities.isEventDispatchThread(), "real network invalidation on EDT");
                if (draft) { draftNotice.countDown(); }
                else { reader.get().list(FishQuery.all()).thenCompose(adapterRef.get()::publishSnapshot); }
            }
            public void onCommentsChanged(CommentsChangedEvent event, boolean draft) {
                check(SwingUtilities.isEventDispatchThread(), "real comments on EDT"); commentsNotice.countDown();
            }
            public void onSnapshot(com.fishscience.service.FishResult snapshot) {
                check(SwingUtilities.isEventDispatchThread(), "real snapshot on EDT");
                rendered.set(snapshot.revision());
                if (snapshot.revision() >= 1) { newSnapshot.countDown(); }
            }
            public void onChat(ChatMessage message) {
                check(SwingUtilities.isEventDispatchThread(), "real chat on EDT"); chatNotice.countDown();
            }
        };
        Events writerEvents = new Events();
        try (Fixture f = new Fixture(root); BackendClient a = f.client(writerEvents, "editor");
                SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(view)) {
            adapterRef.set(adapter);
            try (BackendClient b = f.client(adapter, "viewer")) {
                reader.set(b);
                check(await(adapter.publishSnapshot(await(b.list(FishQuery.all())))), "initial UI sync");
                await(a.create(0, fish("FRONT", "前端联调")));
                check(newSnapshot.await(5, TimeUnit.SECONDS) && rendered.get() == 1, "notification triggers asynchronous UI reload");
                adapter.setHasLocalDraft(true);
                await(a.update(1, "FRONT", fish("FRONT", "其他人已修改")));
                check(draftNotice.await(5, TimeUnit.SECONDS), "UI receives conflict hint while editing");
                check(!await(adapter.publishSnapshot(await(b.list(FishQuery.all())))) && rendered.get() == 1,
                        "remote change cannot overwrite local draft");
                adapter.setHasLocalDraft(false);
                check(await(adapter.publishSnapshot(await(b.list(FishQuery.all())))) && rendered.get() == 2,
                        "explicit reload after draft decision");
                await(a.addComment(2, "FRONT", "详情批注通知"));
                check(commentsNotice.await(5, TimeUnit.SECONDS), "comments callback not suppressed by data version");
                await(a.chat("EDT联调聊天"));
                check(chatNotice.await(5, TimeUnit.SECONDS), "chat delivered to frontend view");
                adapter.close(); // 先停页面回调，再关闭连接。
            }
        }
    }

    private static void data(Events a, Events b, long revision, String operation, String fishId) throws Exception {
        DataChangedEvent expected = new DataChangedEvent(revision, operation, fishId);
        check(a.data().equals(expected) && b.data().equals(expected), "both peers data event " + expected);
    }

    private static void comments(Events a, Events b, long revision, String fishId) throws Exception {
        CommentsChangedEvent expected = new CommentsChangedEvent(revision, fishId);
        check(a.comment().equals(expected) && b.comment().equals(expected), "both peers comments event " + expected);
    }

    private static Fish fish(String id, String description) {
        return new Fish(id, "协作测试鱼", "Testus", "测试科", "近岸", new BigDecimal("12.1234567890123456789"),
                "https://example.org/fish", description);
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

    private static void check(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }

    private static final class Events implements BackendClient.Listener {
        final BlockingQueue<DataChangedEvent> data = new LinkedBlockingQueue<>();
        final BlockingQueue<CommentsChangedEvent> comments = new LinkedBlockingQueue<>();
        final BlockingQueue<ChatMessage> chats = new LinkedBlockingQueue<>();
        final List<String> order = java.util.Collections.synchronizedList(new ArrayList<>());
        public void onDataChanged(DataChangedEvent event) { order.add("D" + event.revision()); data.add(event); }
        public void onCommentsChanged(CommentsChangedEvent event) { order.add("C" + event.revision()); comments.add(event); }
        public void onChat(ChatMessage message) { chats.add(message); }
        DataChangedEvent data() throws Exception { return next(data); }
        CommentsChangedEvent comment() throws Exception { return next(comments); }
        ChatMessage chat() throws Exception { return next(chats); }
        private static <T> T next(BlockingQueue<T> queue) throws Exception {
            T event = queue.poll(5, TimeUnit.SECONDS);
            check(event != null, "collaboration event deadline");
            return event;
        }
    }

    private static final class FaultRepository implements StateRepository {
        final StateRepository delegate;
        volatile boolean failCommit;
        FaultRepository(StateRepository delegate) { this.delegate = delegate; }
        public RepositoryState snapshot() throws IOException { return delegate.snapshot(); }
        public RepositoryState commit(long version, RepositoryState next) throws IOException {
            if (failCommit) { throw new IOException("Injected collaboration commit failure"); }
            return delegate.commit(version, next);
        }
        public void close() throws IOException { delegate.close(); }
    }

    private static final class Fixture implements AutoCloseable {
        final FileStateRepository disk;
        final FaultRepository repository;
        final BackendServer server;
        Fixture(Path directory) throws Exception { this(directory, ServerOptions.defaults()); }
        Fixture(Path directory, ServerOptions options) throws Exception {
            Files.createDirectories(directory);
            Path accountFile = directory.resolve("accounts.properties");
            FileAccountRepository accountRepository = Files.exists(accountFile)
                    ? FileAccountRepository.open(accountFile) : FileAccountRepository.bootstrap(accountFile, accounts);
            FileSecurityEventLog log = new FileSecurityEventLog(directory.resolve("security.log"));
            AuthService auth = new AuthService(accountRepository, log);
            disk = FileStateRepository.open(directory.resolve("state"));
            repository = new FaultRepository(disk);
            SharedFishService service = new SharedFishService(repository, auth,
                    new FileBackupStore(directory.resolve("backups")), log, log::read);
            server = new BackendServer(new InetSocketAddress("127.0.0.1", 0), service, auth, repository, options);
            server.start();
        }
        BackendClient client(BackendClient.Listener listener, String username) throws Exception {
            BackendClient client = new BackendClient(listener);
            try {
                client.connect("127.0.0.1", server.port());
                await(client.login(username, (username + "-collab").toCharArray()));
                return client;
            } catch (Exception ex) { client.close(); throw ex; }
        }
        public void close() throws IOException { server.close(); disk.close(); }
    }
}