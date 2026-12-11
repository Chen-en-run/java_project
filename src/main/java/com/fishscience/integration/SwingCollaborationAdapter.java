package com.fishscience.integration;

import com.fishscience.client.BackendClient;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.FishResult;

import javax.swing.SwingUtilities;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 给现有 Swing 前端的交接边界：统一切到 EDT、保护本地草稿并拒绝过期快照。
 * 每条已认证工作连接新建一个实例；退出/断线后不可复用，防止旧连接回调更新新页面。
 * 此类不修改任何 Swing 页面，也不自动提交、重试或覆盖正在编辑的资料。
 */
public final class SwingCollaborationAdapter implements BackendClient.Listener, AutoCloseable {
    public interface View {
        default void onDataChanged(DataChangedEvent event, boolean hasLocalDraft) { }
        default void onCommentsChanged(CommentsChangedEvent event, boolean hasLocalDraft) { }
        default void onChat(ChatMessage message) { }
        default void onSnapshot(FishResult snapshot) { }
        default void onDisconnected(String reason) { }
    }

    private final View view;
    private final int maxPendingUiTasks;
    private final AtomicInteger pendingUiTasks = new AtomicInteger();
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final AtomicBoolean disposed = new AtomicBoolean();
    private final AtomicBoolean hasDraft = new AtomicBoolean();
    private final AtomicLong latestRevision = new AtomicLong(-1);
    private final LinkedHashSet<String> renderedChatIds = new LinkedHashSet<>(); // 仅 EDT 访问
    private long renderedRevision = -1; // 仅 EDT 访问

    public SwingCollaborationAdapter(View view) {
        this(view, 256);
    }

    public SwingCollaborationAdapter(View view, int maxPendingUiTasks) {
        this.view = Objects.requireNonNull(view, "view");
        if (maxPendingUiTasks < 1) { throw new IllegalArgumentException("UI queue limit must be positive"); }
        this.maxPendingUiTasks = maxPendingUiTasks;
    }

    public long latestRevision() {
        return latestRevision.get();
    }

    public void setHasLocalDraft(boolean value) {
        hasDraft.set(value);
    }

    public boolean hasLocalDraft() {
        return hasDraft.get();
    }

    @Override
    public void onDataChanged(DataChangedEvent event) {
        Objects.requireNonNull(event, "event");
        if (!active.get()) { return; }
        latestRevision.accumulateAndGet(event.revision(), Math::max);
        post(() -> view.onDataChanged(event, hasDraft.get()));
    }

    @Override
    public void onCommentsChanged(CommentsChangedEvent event) {
        Objects.requireNonNull(event, "event");
        if (!active.get()) { return; }
        latestRevision.accumulateAndGet(event.revision(), Math::max);
        // 同一版本的 DATA_CHANGED 不能抑制此回调，详情页需要单独刷新。
        post(() -> view.onCommentsChanged(event, hasDraft.get()));
    }

    @Override
    public void onChat(ChatMessage message) {
        Objects.requireNonNull(message, "message");
        post(() -> {
            if (!renderedChatIds.add(message.id())) { return; }
            if (renderedChatIds.size() > 1024) {
                renderedChatIds.remove(renderedChatIds.iterator().next());
            }
            view.onChat(message);
        });
    }

    /**
     * 在 EDT 应用列表；false 表示已关闭、有草稿或快照落后，调用方应保留页面而非覆盖。
     * 不自动重新查询：由前端合并刷新需求，避免事件风暴产生无限排队请求。
     */
    public CompletableFuture<Boolean> publishSnapshot(FishResult snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.revision() < 0) { throw new IllegalArgumentException("Snapshot revision must not be negative"); }
        if (!active.get()) { return CompletableFuture.completedFuture(false); }
        latestRevision.accumulateAndGet(snapshot.revision(), Math::max);
        CompletableFuture<Boolean> applied = new CompletableFuture<>();
        if (!enqueueUi(() -> {
            if (!active.get() || hasDraft.get() || snapshot.revision() < latestRevision.get()
                    || snapshot.revision() < renderedRevision) {
                applied.complete(false);
                return;
            }
            try {
                view.onSnapshot(snapshot);
                renderedRevision = snapshot.revision();
                applied.complete(true);
            } catch (RuntimeException ex) {
                applied.completeExceptionally(ex);
            }
        })) { applied.complete(false); }
        return applied;
    }

    @Override
    public void onDisconnected(String reason) {
        // 先失效，丢掉此前排队的旧消息/快照；仅投递一次终止提示。
        if (active.compareAndSet(true, false)) {
            SwingUtilities.invokeLater(() -> {
                if (!disposed.get()) { view.onDisconnected(reason); }
            });
        }
    }

    private void post(Runnable operation) {
        enqueueUi(() -> {
            if (active.get()) { operation.run(); }
        });
    }

    private boolean enqueueUi(Runnable operation) {
        if (!active.get()) { return false; }
        if (pendingUiTasks.incrementAndGet() > maxPendingUiTasks) {
            pendingUiTasks.decrementAndGet();
            onDisconnected("UI callback queue exceeded its limit; reconnect and reload");
            return false;
        }
        SwingUtilities.invokeLater(() -> {
            try { operation.run(); }
            finally { pendingUiTasks.decrementAndGet(); }
        });
        return true;
    }

    /** 页面离开或退出时先调用，再关闭 BackendClient；已执行中的 UI 回调不能撤销。 */
    @Override
    public void close() {
        disposed.set(true);
        active.set(false);
    }
}