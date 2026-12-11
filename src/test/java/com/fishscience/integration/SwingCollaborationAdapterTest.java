package com.fishscience.integration;

import com.fishscience.auth.Role;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.FishResult;

import javax.swing.SwingUtilities;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** 无窗口执行真实 Swing EDT，验证交接适配器不会从网络线程改页面或覆盖草稿。 */
public final class SwingCollaborationAdapterTest {
    private SwingCollaborationAdapterTest() { }

    public static void main(String[] args) throws Exception {
        testEdtAndSameVersionComments();
        testStaleSnapshotsAndDrafts();
        testChatDeduplication();
        testClosedQueuedCallbacks();
        testDisconnectInvalidation();
        testViewFailureCompletesFuture();
        testUiQueueLimit();
        System.out.println("SwingCollaborationAdapterTest: 7 groups passed.");
    }

    private static void testEdtAndSameVersionComments() throws Exception {
        AtomicInteger data = new AtomicInteger();
        AtomicInteger comments = new AtomicInteger();
        try (SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
            public void onDataChanged(DataChangedEvent event, boolean draft) {
                check(SwingUtilities.isEventDispatchThread(), "data callback must run on EDT"); data.incrementAndGet();
            }
            public void onCommentsChanged(CommentsChangedEvent event, boolean draft) {
                check(SwingUtilities.isEventDispatchThread(), "comment callback must run on EDT"); comments.incrementAndGet();
            }
        })) {
            adapter.onDataChanged(new DataChangedEvent(1, "COMMENT", "F1"));
            adapter.onCommentsChanged(new CommentsChangedEvent(1, "F1"));
            flush();
            check(data.get() == 1 && comments.get() == 1, "same-version comments cannot be dropped");
            check(adapter.latestRevision() == 1, "revision observed before asynchronous rendering");
        }
    }

    private static void testStaleSnapshotsAndDrafts() throws Exception {
        AtomicInteger shown = new AtomicInteger();
        AtomicBoolean dirtyNotice = new AtomicBoolean();
        try (SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
            public void onSnapshot(FishResult snapshot) {
                check(SwingUtilities.isEventDispatchThread(), "snapshot on EDT"); shown.incrementAndGet();
            }
            public void onDataChanged(DataChangedEvent event, boolean draft) { dirtyNotice.set(draft); }
        })) {
            adapter.onDataChanged(new DataChangedEvent(2, "UPDATE", "F1"));
            check(!adapter.publishSnapshot(new FishResult(1, List.of())).get(5, TimeUnit.SECONDS), "reject stale response");
            check(adapter.publishSnapshot(new FishResult(2, List.of())).get(5, TimeUnit.SECONDS), "apply current response");
            adapter.setHasLocalDraft(true);
            adapter.onDataChanged(new DataChangedEvent(3, "DELETE", "F1"));
            check(!adapter.publishSnapshot(new FishResult(3, List.of())).get(5, TimeUnit.SECONDS), "do not overwrite draft");
            flush();
            check(dirtyNotice.get() && shown.get() == 1, "draft preserved and remote change shown");
            adapter.setHasLocalDraft(false);
            check(adapter.publishSnapshot(new FishResult(3, List.of())).get(5, TimeUnit.SECONDS), "explicit reload after draft decision");
        }
    }

    private static void testChatDeduplication() throws Exception {
        AtomicInteger displayed = new AtomicInteger();
        try (SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
            public void onChat(ChatMessage message) {
                check(SwingUtilities.isEventDispatchThread(), "chat on EDT"); displayed.incrementAndGet();
            }
        })) {
            ChatMessage message = new ChatMessage("id", "viewer", "访客", Role.VIEWER,
                    "2026-12-11T08:00:00Z", "消息");
            adapter.onChat(message);
            adapter.onChat(message);
            flush();
            check(displayed.get() == 1, "one rendering per recent chat id");
        }
    }

    private static void testClosedQueuedCallbacks() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger callbacks = new AtomicInteger();
        SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
            public void onDataChanged(DataChangedEvent event, boolean draft) { callbacks.incrementAndGet(); }
            public void onSnapshot(FishResult snapshot) { callbacks.incrementAndGet(); }
            public void onDisconnected(String reason) { callbacks.incrementAndGet(); }
        });
        SwingUtilities.invokeLater(() -> {
            entered.countDown();
            try { check(release.await(5, TimeUnit.SECONDS), "EDT barrier timeout"); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
        });
        check(entered.await(5, TimeUnit.SECONDS), "EDT entered barrier");
        CompletableFuture<Boolean> pending;
        try {
            adapter.onDataChanged(new DataChangedEvent(1, "CREATE", "F1"));
            pending = adapter.publishSnapshot(new FishResult(1, List.of()));
            adapter.onDisconnected("old terminal callback");
            adapter.close();
        } finally {
            release.countDown();
        }
        check(!pending.get(5, TimeUnit.SECONDS), "closed snapshot cannot apply");
        flush();
        check(callbacks.get() == 0, "closed old workspace cannot update new page");
    }

    private static void testDisconnectInvalidation() throws Exception {
        AtomicInteger disconnected = new AtomicInteger();
        SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
            public void onDisconnected(String reason) {
                check(SwingUtilities.isEventDispatchThread(), "disconnect on EDT"); disconnected.incrementAndGet();
            }
        });
        adapter.onDisconnected("closed");
        adapter.onDisconnected("again");
        check(!adapter.publishSnapshot(new FishResult(0, List.of())).get(5, TimeUnit.SECONDS), "disconnect invalidates workspace");
        flush();
        check(disconnected.get() == 1, "one terminal notification");
        adapter.close();
    }

    private static void testViewFailureCompletesFuture() throws Exception {
        try (SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
            public void onSnapshot(FishResult snapshot) { throw new IllegalStateException("UI fixture failure"); }
        })) {
            try {
                adapter.publishSnapshot(new FishResult(0, List.of())).get(5, TimeUnit.SECONDS);
                throw new AssertionError("view failure must finish the returned future exceptionally");
            } catch (java.util.concurrent.ExecutionException expected) {
                check(expected.getCause() instanceof IllegalStateException, "preserve view failure");
            }
        }
    }

    private static void testUiQueueLimit() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger terminated = new AtomicInteger();
        SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
            public void onDisconnected(String reason) { terminated.incrementAndGet(); }
        }, 2);
        SwingUtilities.invokeLater(() -> {
            entered.countDown();
            try { check(release.await(5, TimeUnit.SECONDS), "UI limit barrier"); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new AssertionError(ex); }
        });
        check(entered.await(5, TimeUnit.SECONDS), "UI queue paused");
        try {
            adapter.onDataChanged(new DataChangedEvent(1, "CREATE", "F1"));
            adapter.onDataChanged(new DataChangedEvent(2, "CREATE", "F2"));
            adapter.onDataChanged(new DataChangedEvent(3, "CREATE", "F3"));
            check(!adapter.publishSnapshot(new FishResult(3, List.of())).get(5, TimeUnit.SECONDS), "overflow invalidates adapter");
        } finally { release.countDown(); }
        flush();
        check(terminated.get() == 1, "one bounded overload notification");
        adapter.close();
    }
    private static void flush() throws Exception { SwingUtilities.invokeAndWait(() -> { }); }
    private static void check(boolean condition, String message) { if (!condition) { throw new AssertionError(message); } }
}