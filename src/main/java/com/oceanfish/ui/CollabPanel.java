package com.oceanfish.ui;

import com.fishscience.adapter.FishAdapter;
import com.fishscience.auth.AuthenticatedUser;
import com.fishscience.auth.Permission;
import com.fishscience.auth.Role;
import com.fishscience.auth.SecurityEvent;
import com.fishscience.client.BackendClient;
import com.fishscience.integration.SwingCollaborationAdapter;
import com.fishscience.persistence.StoredAuditEntry;
import com.fishscience.protocol.CommentsChangedEvent;
import com.fishscience.protocol.DataChangedEvent;
import com.fishscience.service.ChatMessage;
import com.fishscience.service.FishQuery;
import com.fishscience.service.FishResult;
import com.oceanfish.model.Fish;
import com.oceanfish.model.User;
import com.oceanfish.service.FishQueries;
import com.oceanfish.service.FishService;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * 正式后端协作页：服务器登录、共享资料查询/编辑、详情批注、聊天、对比与管理员日志。
 * 所有网络请求都在后台执行，界面更新回到 EDT；每个连接使用独立的客户端与适配器。
 */
public final class CollabPanel extends JPanel implements SwingCollaborationAdapter.View {
    private static final long serialVersionUID = 1L;
    private static final String ALL_FAMILIES = "全部科";
    private static final String ALL_HABITATS = "全部生境";
    private static final String[] SORT_LABELS = {"编号", "中文名", "学名", "所属科", "主要生境", "最大体长"};

    private final FishService service;
    private final User localUser;
    private final FishTableModel tableModel = new FishTableModel();
    private final JTable table = new JTable(tableModel);

    private final JTextField hostField = Theme.textField(12);
    private final JTextField portField = Theme.textField(4);
    private final JTextField usernameField = Theme.textField(9);
    private final JPasswordField passwordField = new JPasswordField(8);
    private final JButton connectButton = Theme.primaryButton("连接");
    private final JButton disconnectButton = Theme.secondaryButton("断开");
    private final JLabel connectionLabel = Theme.muted("● 未连接");

    private final JTextField keywordField = Theme.textField(12);
    private final JComboBox<String> familyFilter = Theme.comboBox(new String[]{ALL_FAMILIES});
    private final JComboBox<String> habitatFilter = Theme.comboBox(new String[]{ALL_HABITATS});
    private final JComboBox<String> sortBox = Theme.comboBox(SORT_LABELS);
    private final JComboBox<String> directionBox = Theme.comboBox(new String[]{"升序", "降序"});
    private final JButton queryButton = compactButton(Theme.primaryButton("查询"));
    private final JButton sortButton = compactButton(Theme.secondaryButton("应用排序"));
    private final JButton resetButton = compactButton(Theme.secondaryButton("重置"));
    private final JLabel countLabel = Theme.muted("显示 0 / 0 条");
    private final JLabel noticeLabel = Theme.muted("连接服务器后查看共享资料");

    private final JButton addButton = compactButton(Theme.primaryButton("新增"));
    private final JButton editButton = compactButton(Theme.secondaryButton("修改"));
    private final JButton deleteButton = compactButton(Theme.dangerButton("删除"));
    private final JButton compareButton = compactButton(Theme.secondaryButton("两鱼对比"));
    private final JButton refreshButton = compactButton(Theme.secondaryButton("刷新"));
    private final JButton exportCurrentButton = compactButton(Theme.secondaryButton("导出当前结果"));
    private final JButton downloadAllButton = compactButton(Theme.secondaryButton("下载完整资料"));
    private final JButton importButton = compactButton(Theme.secondaryButton("导入 CSV"));
    private final JButton backupButton = compactButton(Theme.secondaryButton("备份"));
    private final JButton restoreButton = compactButton(Theme.secondaryButton("恢复"));

    private final RemoteInfoPanel infoPanel = new RemoteInfoPanel();
    private final PhotoPanel photoPanel = new PhotoPanel();
    private final RemoteCommentsPanel commentsPanel = new RemoteCommentsPanel();
    private final RemoteChatPanel chatPanel = new RemoteChatPanel();
    private final JTabbedPane rightTabs = new JTabbedPane();
    private final JTextArea logArea = new JTextArea();
    private final JButton logRefreshButton = compactButton(Theme.secondaryButton("刷新日志"));
    private JPanel logPanel;

    private BackendClient client;
    private SwingCollaborationAdapter adapter;
    private AuthenticatedUser remoteUser;
    private List<Fish> allFishes = List.of();
    private String selectedId;
    private long currentRevision = -1;
    private int generation;
    private boolean connecting;
    private boolean connected;
    private boolean listRefreshing;
    private boolean refreshPending;
    private boolean rowActionBusy;
    private boolean draftOpen;
    private boolean commentSubmitting;
    private boolean chatSubmitting;
    private boolean logRefreshing;
    private boolean detailRefreshing;
    private boolean detailRefreshPending;
    private boolean detailLoaded;
    private int detailToken;
    private boolean changingSelection;

    public CollabPanel(FishService service, User localUser) {
        super(new BorderLayout(0, 10));
        this.service = Objects.requireNonNull(service, "service");
        this.localUser = Objects.requireNonNull(localUser, "localUser");
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(10, 14, 12, 14));
        hostField.setText("127.0.0.1");
        portField.setText("63043");
        usernameField.setText(localUser.username());
        configurePasswordField();
        add(buildConnectionBar(), BorderLayout.NORTH);
        add(buildSplitPane(), BorderLayout.CENTER);
        wireEvents();
        updateControls();
    }

    private void configurePasswordField() {
        passwordField.setFont(Theme.FONT);
        passwordField.setForeground(Theme.TEXT);
        passwordField.setBackground(Color.WHITE);
        passwordField.setBorder(Theme.fieldBorder());
        passwordField.setToolTipText("正式服务器账号密码，与本地演示登录独立");
    }

    private static JButton compactButton(JButton button) {
        button.setBorder(BorderFactory.createEmptyBorder(7, 10, 7, 10));
        return button;
    }

    private JPanel buildConnectionBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 4));
        bar.setBackground(Color.WHITE);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.LINE, 1, true),
                BorderFactory.createEmptyBorder(8, 14, 8, 14)));

        JPanel fields = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        fields.setOpaque(false);
        fields.add(Theme.muted("服务器"));
        hostField.setToolTipText("正式后端地址，默认 127.0.0.1");
        fields.add(hostField);
        fields.add(Theme.muted("端口"));
        portField.setToolTipText("正式后端默认端口 63043");
        fields.add(portField);
        fields.add(Theme.muted("服务器账号"));
        usernameField.setToolTipText("由 backend.bat --init-accounts 创建，不是本地演示账号");
        fields.add(usernameField);
        fields.add(Theme.muted("密码"));
        fields.add(passwordField);
        fields.add(connectButton);
        fields.add(disconnectButton);
        bar.add(fields, BorderLayout.CENTER);
        bar.add(connectionLabel, BorderLayout.EAST);
        bar.add(Theme.muted("正式后端：先运行 backend.bat --init-accounts 创建账号，再运行 backend.bat（默认 63043）；服务器账号与本地登录独立。"),
                BorderLayout.SOUTH);
        return bar;
    }

    private JSplitPane buildSplitPane() {
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, buildListPanel(), buildRightTabs());
        split.setResizeWeight(0.56);
        split.setDividerSize(7);
        split.setContinuousLayout(true);
        split.setBorder(BorderFactory.createEmptyBorder());
        return split;
    }

    private JPanel buildListPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBackground(Color.WHITE);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.LINE, 1, true),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)));

        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setOpaque(false);
        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        JLabel title = new JLabel("共享鱼类资料");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.NAVY);
        titleRow.add(title, BorderLayout.WEST);
        countLabel.setFont(Theme.FONT_SMALL);
        titleRow.add(countLabel, BorderLayout.EAST);
        top.add(titleRow, BorderLayout.NORTH);

        JPanel filters = new JPanel(new GridLayout(2, 1, 0, 4));
        filters.setOpaque(false);
        JPanel filterRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        filterRow.setOpaque(false);
        filterRow.add(Theme.muted("搜索"));
        keywordField.setToolTipText("按编号、中文名、学名、科、生境、笔记或来源查找");
        filterRow.add(keywordField);
        filterRow.add(Theme.muted("所属科"));
        filterRow.add(familyFilter);
        filterRow.add(Theme.muted("生境"));
        filterRow.add(habitatFilter);
        filterRow.add(queryButton);
        filterRow.add(resetButton);
        filters.add(filterRow);

        JPanel sortRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        sortRow.setOpaque(false);
        sortRow.add(Theme.muted("排序"));
        sortRow.add(sortBox);
        sortRow.add(directionBox);
        sortRow.add(sortButton);
        sortRow.add(Theme.muted("体长按数值排序，未知值始终放在最后"));
        filters.add(sortRow);
        top.add(filters, BorderLayout.CENTER);
        noticeLabel.setBorder(BorderFactory.createEmptyBorder(4, 2, 0, 0));
        top.add(noticeLabel, BorderLayout.SOUTH);
        panel.add(top, BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.getColumnModel().getColumn(0).setPreferredWidth(64);
        table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(2).setPreferredWidth(170);
        table.getColumnModel().getColumn(3).setPreferredWidth(100);
        table.getColumnModel().getColumn(4).setPreferredWidth(70);
        table.getColumnModel().getColumn(5).setPreferredWidth(105);
        Theme.styleTable(table);
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        tableScroll.setPreferredSize(new Dimension(0, 320));
        panel.add(tableScroll, BorderLayout.CENTER);
        panel.add(buildActionRows(), BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildActionRows() {
        JPanel actions = new JPanel(new GridLayout(2, 1, 0, 6));
        actions.setOpaque(false);
        actions.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row1.setOpaque(false);
        addButton.setToolTipText("新增一条共享资料");
        editButton.setToolTipText("修改当前选中的一条资料");
        deleteButton.setToolTipText("删除当前选中的一条资料");
        compareButton.setToolTipText("按住 Ctrl 或 Shift 选择两条资料后对比");
        refreshButton.setToolTipText("重新从服务器读取共享资料");
        row1.add(addButton);
        row1.add(editButton);
        row1.add(deleteButton);
        row1.add(compareButton);
        row1.add(refreshButton);
        actions.add(row1);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row2.setOpaque(false);
        exportCurrentButton.setToolTipText("按当前查询和排序条件导出服务器资料");
        downloadAllButton.setToolTipText("下载服务器上的全部鱼类资料（标准八列 CSV）");
        importButton.setToolTipText("从标准八列 CSV 导入并替换服务器全部资料");
        backupButton.setToolTipText("为服务器当前资料创建备份");
        restoreButton.setToolTipText("管理员从服务器备份恢复资料");
        row2.add(exportCurrentButton);
        row2.add(downloadAllButton);
        row2.add(importButton);
        row2.add(backupButton);
        row2.add(restoreButton);
        actions.add(row2);
        return actions;
    }

    private JComponent buildRightTabs() {
        logPanel = buildLogPanel();
        rightTabs.setFont(Theme.FONT_BOLD);
        rightTabs.setForeground(Theme.NAVY);
        rightTabs.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        rightTabs.addTab("档案", infoPanel);
        rightTabs.addTab("照片", photoPanel);
        rightTabs.addTab("批注", commentsPanel);
        rightTabs.addTab("聊天", chatPanel);
        rightTabs.setSelectedIndex(0);
        rightTabs.addChangeListener(event -> {
            if (rightTabs.getSelectedComponent() == logPanel && canViewLogs() && connected && !logRefreshing) {
                refreshLogs();
            }
        });
        return rightTabs;
    }

    private JPanel buildLogPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBackground(Color.WHITE);
        panel.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        JLabel title = new JLabel("服务器审计与安全日志");
        title.setFont(Theme.FONT_BOLD);
        title.setForeground(Theme.NAVY);
        top.add(title, BorderLayout.WEST);
        top.add(logRefreshButton, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        logArea.setEditable(false);
        logArea.setFont(Theme.FONT_MONO);
        logArea.setForeground(Theme.TEXT);
        logArea.setBackground(Color.WHITE);
        logArea.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JScrollPane scroll = new JScrollPane(logArea);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        panel.add(scroll, BorderLayout.CENTER);
        return panel;
    }

    private void wireEvents() {
        connectButton.addActionListener(event -> connect());
        disconnectButton.addActionListener(event -> disconnectInternal("已断开服务器连接。", false));
        keywordField.addActionListener(event -> applyFilters());
        queryButton.addActionListener(event -> applyFilters());
        sortButton.addActionListener(event -> applyFilters());
        resetButton.addActionListener(event -> resetFilters());
        addButton.addActionListener(event -> addFish());
        editButton.addActionListener(event -> editSelected());
        deleteButton.addActionListener(event -> deleteSelected());
        compareButton.addActionListener(event -> compareSelected());
        refreshButton.addActionListener(event -> requestRefresh());
        exportCurrentButton.addActionListener(event -> exportCsv(false));
        downloadAllButton.addActionListener(event -> exportCsv(true));
        importButton.addActionListener(event -> importCsv());
        backupButton.addActionListener(event -> backup());
        restoreButton.addActionListener(event -> restore());
        logRefreshButton.addActionListener(event -> refreshLogs());
        commentsPanel.setOnSubmit(this::submitComment);
        chatPanel.setOnSend(this::sendChat);
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                onSelectionChanged();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)) {
                    editSelected();
                }
            }
        });
    }

    private static <T> T join(CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CompletionException(ex);
        } catch (ExecutionException ex) {
            throw new CompletionException(ex.getCause());
        }
    }

    private void connect() {
        if (connected || connecting) {
            return;
        }
        String host = hostField.getText().trim();
        String portText = portField.getText().trim();
        String username = usernameField.getText().trim();
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException ex) {
            Theme.showError(this, "无法连接", "端口必须是 1–65535 的整数。");
            portField.requestFocusInWindow();
            return;
        }
        if (host.isEmpty() || port < 1 || port > 65535 || username.isEmpty()) {
            Theme.showError(this, "无法连接", "请填写有效的服务器地址、端口和服务器账号。");
            return;
        }
        char[] password = passwordField.getPassword();
        passwordField.setText("");

        BackendClient oldClient = client;
        SwingCollaborationAdapter oldAdapter = adapter;
        if (oldAdapter != null) {
            oldAdapter.close();
        }
        if (oldClient != null) {
            oldClient.close();
        }
        client = null;
        adapter = null;

        generation++;
        int attempt = generation;
        SwingCollaborationAdapter newAdapter = new SwingCollaborationAdapter(this);
        BackendClient newClient = new BackendClient(newAdapter);
        adapter = newAdapter;
        client = newClient;
        connecting = true;
        connected = false;
        remoteUser = null;
        resetSessionData("正在连接服务器…");
        noticeLabel.setForeground(Theme.MUTED);
        noticeLabel.setText("正在连接服务器…");
        connectButton.setText("连接中…");
        updateControls();

        Thread.ofVirtual().name("collab-connect").start(() -> {
            try {
                newClient.connect(host, port);
                AuthenticatedUser authenticated = join(newClient.login(username, password));
                FishResult initial = join(newClient.list(FishQuery.all()));
                SwingUtilities.invokeLater(() -> finishConnected(attempt, newAdapter, newClient, authenticated, initial));
            } catch (Throwable error) {
                closeQuietly(newAdapter, newClient);
                SwingUtilities.invokeLater(() -> finishConnectFailure(attempt, error));
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    private void finishConnected(int attempt, SwingCollaborationAdapter newAdapter, BackendClient newClient,
                                 AuthenticatedUser authenticated, FishResult initial) {
        if (attempt != generation) {
            closeQuietly(newAdapter, newClient);
            return;
        }
        if (!newClient.isConnected()) {
            closeQuietly(newAdapter, newClient);
            finishConnectFailure(attempt, new IOException("连接已断开"));
            return;
        }
        connecting = false;
        connected = true;
        remoteUser = authenticated;
        currentRevision = -1;
        refreshPending = false;
        listRefreshing = true;
        configureLogTab();
        rightTabs.setSelectedIndex(0);
        chatPanel.clear("已连接 " + hostField.getText().trim() + ":" + portField.getText().trim()
                + "（" + authenticated.displayName() + "，" + roleLabel(authenticated.role()) + "）");
        infoPanel.clear("已登录服务器，正在同步共享资料…");
        photoPanel.setFish(null);
        noticeLabel.setForeground(Theme.MUTED);
        noticeLabel.setText("已登录，正在同步共享资料…");
        countLabel.setText("显示 0 / 0 条");
        updateControls();

        newAdapter.publishSnapshot(initial).whenComplete((applied, error) -> SwingUtilities.invokeLater(() -> {
            if (attempt != generation || newAdapter != adapter) {
                return;
            }
            if (error != null) {
                listRefreshing = false;
                refreshPending = false;
                noticeLabel.setForeground(Theme.DANGER);
                noticeLabel.setText("初始同步失败：" + BackendErrors.message(error));
                Theme.showError(this, "同步失败", BackendErrors.message(error));
                updateControls();
                return;
            }
            if (!Boolean.TRUE.equals(applied)) {
                listRefreshing = false;
                refreshPending = true;
                updateControls();
                requestRefresh();
            }
        }));
    }

    private void finishConnectFailure(int attempt, Throwable error) {
        if (attempt != generation) {
            return;
        }
        BackendClient oldClient = client;
        SwingCollaborationAdapter oldAdapter = adapter;
        client = null;
        adapter = null;
        if (oldAdapter != null) {
            oldAdapter.close();
        }
        if (oldClient != null) {
            oldClient.close();
        }
        connecting = false;
        connected = false;
        remoteUser = null;
        resetSessionData("连接失败，请检查服务器地址、端口和账号后重试。");
        noticeLabel.setForeground(Theme.DANGER);
        noticeLabel.setText("连接失败：" + BackendErrors.message(error));
        connectButton.setText("连接");
        updateControls();
        Theme.showError(this, "连接失败", BackendErrors.message(error));
    }

    private static void closeQuietly(SwingCollaborationAdapter adapter, BackendClient client) {
        if (adapter != null) {
            adapter.close();
        }
        if (client != null) {
            client.close();
        }
    }

    /**
     * 清理当前连接的所有数据和控件状态；不关闭 client/adapter，由调用方负责生命周期。
     */
    private void resetSessionData(String chatMessage) {
        allFishes = List.of();
        changingSelection = true;
        try {
            table.clearSelection();
            tableModel.setRows(List.of());
        } finally {
            changingSelection = false;
        }
        selectedId = null;
        currentRevision = -1;
        detailToken++;
        detailRefreshing = false;
        detailRefreshPending = false;
        detailLoaded = false;
        listRefreshing = false;
        refreshPending = false;
        rowActionBusy = false;
        draftOpen = false;
        commentSubmitting = false;
        chatSubmitting = false;
        logRefreshing = false;
        configureLogTab();
        keywordField.setText("");
        setFilterOptions(familyFilter, ALL_FAMILIES, List.of());
        setFilterOptions(habitatFilter, ALL_HABITATS, List.of());
        sortBox.setSelectedItem("编号");
        directionBox.setSelectedItem("升序");
        infoPanel.clear("连接服务器后，点击左侧一条资料查看完整档案");
        photoPanel.setFish(null);
        commentsPanel.clear("选择一条鱼类资料后查看批注");
        commentsPanel.setSubmitting(false);
        commentsPanel.setReady(false);
        chatPanel.clear(chatMessage);
        chatPanel.setSubmitting(false);
        chatPanel.setReady(false);
        logArea.setText("");
        countLabel.setText("显示 0 / 0 条");
        noticeLabel.setForeground(Theme.MUTED);
        noticeLabel.setText("连接服务器后查看共享资料");
        passwordField.setText("");
    }

    private void disconnectInternal(String message, boolean showPopup) {
        generation++;
        BackendClient oldClient = client;
        SwingCollaborationAdapter oldAdapter = adapter;
        client = null;
        adapter = null;
        if (oldAdapter != null) {
            oldAdapter.close();
        }
        if (oldClient != null) {
            oldClient.close();
        }
        boolean wasConnected = connected;
        connecting = false;
        connected = false;
        remoteUser = null;
        resetSessionData(message);
        connectButton.setText("连接");
        updateControls();
        if (showPopup && wasConnected && message != null) {
            Theme.showInfo(this, "服务器连接", message);
        }
    }

    /**
     * 主窗口退出时调用：静默关闭连接，不弹出提示。
     */
    public void shutdown() {
        if (client != null || adapter != null || connected || connecting) {
            disconnectInternal("已断开服务器连接。", false);
        }
    }

    @Override
    public void onDataChanged(DataChangedEvent event, boolean hasLocalDraft) {
        if (!connected || adapter == null) {
            return;
        }
        refreshPending = true;
        if (selectedId != null && (event.fishId().isEmpty() || sameId(event.fishId(), selectedId))) {
            switch (event.operation()) {
                case "UPDATE", "COMMENT", "IMPORT", "RESTORE" -> loadSelectedDetail();
                default -> {
                }
            }
        }
        if (hasLocalDraft || draftOpen) {
            noticeLabel.setForeground(Theme.GOLD);
            noticeLabel.setText("服务器资料已更新；当前编辑草稿不会被覆盖，完成或取消编辑后将刷新。");
            updateControls();
            return;
        }
        noticeLabel.setForeground(Theme.MUTED);
        noticeLabel.setText("共享资料有更新，正在刷新…");
        updateControls();
        requestRefresh();
    }

    @Override
    public void onCommentsChanged(CommentsChangedEvent event, boolean hasLocalDraft) {
        if (!connected) {
            return;
        }
        if (event.fishId().isEmpty() || (selectedId != null && sameId(event.fishId(), selectedId))) {
            loadSelectedDetail();
        }
    }

    @Override
    public void onChat(ChatMessage message) {
        if (connected) {
            chatPanel.appendMessage(message);
        }
    }

    @Override
    public void onSnapshot(FishResult snapshot) {
        if (!connected || adapter == null) {
            return;
        }
        listRefreshing = false;
        currentRevision = snapshot.revision();
        try {
            allFishes = snapshot.fishes().stream().map(FishAdapter::toClient).toList();
        } catch (RuntimeException ex) {
            refreshPending = false;
            noticeLabel.setForeground(Theme.DANGER);
            noticeLabel.setText("服务器资料无法显示：" + ex.getMessage());
            updateControls();
            return;
        }
        refreshFilterOptions();
        applyView();
        boolean pending = adapter.latestRevision() > snapshot.revision();
        refreshPending = pending;
        if (pending) {
            noticeLabel.setForeground(draftOpen ? Theme.GOLD : Theme.MUTED);
            noticeLabel.setText(draftOpen
                    ? "服务器有新版本；当前编辑草稿不会被覆盖，完成或取消编辑后将刷新。"
                    : "服务器有新版本，继续刷新…");
        } else {
            noticeLabel.setForeground(Theme.MUTED);
            noticeLabel.setText("已同步至版本 " + snapshot.revision() + "。");
        }
        updateControls();
        if (pending && !draftOpen) {
            requestRefresh();
        }
    }

    @Override
    public void onDisconnected(String reason) {
        if (!connected) {
            return;
        }
        disconnectInternal("连接已断开：" + disconnectReason(reason), true);
    }

    private void requestRefresh() {
        if (!connected || client == null || adapter == null || draftOpen || listRefreshing) {
            return;
        }
        BackendClient requestClient = client;
        SwingCollaborationAdapter requestAdapter = adapter;
        listRefreshing = true;
        refreshPending = false;
        updateControls();
        requestClient.list(FishQuery.all()).whenComplete((snapshot, error) -> SwingUtilities.invokeLater(() -> {
            if (requestClient != client) {
                return;
            }
            if (error != null) {
                listRefreshing = false;
                refreshPending = false;
                if (BackendErrors.isSessionExpired(error)) {
                    disconnectInternal("登录状态已失效，请重新连接。", true);
                    return;
                }
                noticeLabel.setForeground(Theme.DANGER);
                noticeLabel.setText("刷新失败：" + BackendErrors.message(error));
                updateControls();
                return;
            }
            if (requestAdapter != adapter) {
                return;
            }
            requestAdapter.publishSnapshot(snapshot).whenComplete((applied, publishError) ->
                    SwingUtilities.invokeLater(() -> {
                        if (requestClient != client || requestAdapter != adapter) {
                            return;
                        }
                        if (publishError != null) {
                            listRefreshing = false;
                            refreshPending = false;
                            noticeLabel.setForeground(Theme.DANGER);
                            noticeLabel.setText("应用共享资料失败：" + BackendErrors.message(publishError));
                            updateControls();
                            return;
                        }
                        if (!Boolean.TRUE.equals(applied)) {
                            listRefreshing = false;
                            refreshPending = true;
                            updateControls();
                            if (!draftOpen) {
                                requestRefresh();
                            }
                        }
                    }));
        }));
    }

    private void refreshFilterOptions() {
        List<String> families = allFishes.stream().map(Fish::family).filter(value -> !value.isBlank())
                .distinct().sorted().toList();
        List<String> habitats = allFishes.stream().map(Fish::habitat).filter(value -> !value.isBlank())
                .distinct().sorted().toList();
        setFilterOptions(familyFilter, ALL_FAMILIES, families);
        setFilterOptions(habitatFilter, ALL_HABITATS, habitats);
    }

    private static void setFilterOptions(JComboBox<String> box, String allLabel, List<String> values) {
        String previous = selectedValue(box);
        DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
        model.addElement(allLabel);
        for (String value : values) {
            model.addElement(value);
        }
        box.setModel(model);
        if (previous != null && !previous.isBlank() && (previous.equals(allLabel) || values.contains(previous))) {
            box.setSelectedItem(previous);
        } else {
            box.setSelectedIndex(0);
        }
    }

    private List<Fish> filteredRows() {
        List<Fish> filtered = FishQueries.filter(allFishes, keywordField.getText(),
                selectedValue(familyFilter), selectedValue(habitatFilter));
        return FishQueries.sorted(filtered, selectedValue(sortBox), "降序".equals(selectedValue(directionBox)));
    }

    private void applyFilters() {
        applyView();
    }

    private void resetFilters() {
        keywordField.setText("");
        familyFilter.setSelectedIndex(0);
        habitatFilter.setSelectedIndex(0);
        sortBox.setSelectedItem("编号");
        directionBox.setSelectedItem("升序");
        applyView();
    }

    private void applyView() {
        List<Fish> rows = filteredRows();
        String previousId = selectedId;
        int target;
        changingSelection = true;
        try {
            tableModel.setRows(rows);
            target = selectedId == null ? -1 : tableModel.indexOf(selectedId);
            if (target < 0 && !rows.isEmpty()) {
                target = 0;
            }
            if (target >= 0) {
                table.setRowSelectionInterval(target, target);
                table.scrollRectToVisible(table.getCellRect(target, 0, true));
            } else {
                table.clearSelection();
            }
        } finally {
            changingSelection = false;
        }
        String targetId = target >= 0 ? tableModel.get(target).id() : null;
        selectedId = targetId;
        if (!sameId(previousId, targetId)) {
            beginDetailLoad();
        } else if (targetId != null) {
            loadSelectedDetail();
        }
        countLabel.setText("显示 " + rows.size() + " / " + allFishes.size() + " 条");
        updateControls();
    }

    private void onSelectionChanged() {
        if (changingSelection || !connected) {
            return;
        }
        Fish fish = leadSelected();
        if (fish == null) {
            if (selectedId != null) {
                selectedId = null;
                beginDetailLoad();
            }
            updateControls();
            return;
        }
        if (!sameId(selectedId, fish.id())) {
            selectedId = fish.id();
            beginDetailLoad();
        }
        updateControls();
    }

    private void beginDetailLoad() {
        detailToken++;
        detailRefreshing = false;
        detailRefreshPending = false;
        detailLoaded = false;
        if (selectedId == null) {
            infoPanel.clear("点击左侧一条资料查看完整档案");
            photoPanel.setFish(null);
            commentsPanel.clear("选择一条鱼类资料后查看批注");
            commentsPanel.setMessage("选择一条鱼类资料后查看批注");
            commentsPanel.setReady(false);
        } else {
            infoPanel.clear("正在读取资料…");
            photoPanel.setFish(null);
            commentsPanel.clear("正在读取批注…");
            commentsPanel.setReady(false);
            loadSelectedDetail();
        }
        updateControls();
    }

    private void loadSelectedDetail() {
        if (!connected || client == null || selectedId == null) {
            return;
        }
        if (detailRefreshing) {
            detailRefreshPending = true;
            return;
        }
        BackendClient requestClient = client;
        int token = ++detailToken;
        String requestedId = selectedId;
        detailRefreshing = true;
        requestClient.get(requestedId).whenComplete((detail, error) -> SwingUtilities.invokeLater(() -> {
            if (requestClient != client || token != detailToken) {
                return;
            }
            detailRefreshing = false;
            if (error != null) {
                detailLoaded = false;
                detailRefreshPending = false;
                if (!connected) {
                    return;
                }
                if (BackendErrors.isSessionExpired(error)) {
                    disconnectInternal("登录状态已失效，请重新连接。", true);
                    return;
                }
                infoPanel.clear("读取资料失败");
                photoPanel.setFish(null);
                commentsPanel.clear("读取批注失败");
                commentsPanel.setMessage("无法读取该资料：" + BackendErrors.message(error));
                updateControls();
                return;
            }
            if (adapter != null && detail.revision() < adapter.latestRevision()) {
                detailRefreshPending = true;
                loadSelectedDetail();
                return;
            }
            Fish fish = FishAdapter.toClient(detail.fish());
            infoPanel.setFish(fish);
            photoPanel.setFish(fish);
            requestClient.photo(requestedId).whenComplete((photo, photoError) -> SwingUtilities.invokeLater(() -> {
                if (requestClient == client && token == detailToken && connected && photoError == null) {
                    photo.ifPresent(photoPanel::setServerPhoto);
                }
            }));
            commentsPanel.setTitle("批注 · " + fish.chineseName());
            commentsPanel.setComments(fish.chineseName(), detail.comments());
            detailLoaded = true;
            if (detailRefreshPending) {
                detailRefreshPending = false;
                loadSelectedDetail();
            } else {
                updateControls();
            }
        }));
    }

    private void addFish() {
        openFishForm(null);
    }

    private void editSelected() {
        if (!dataReady() || rowActionBusy) {
            return;
        }
        Fish fish = singleSelected();
        if (fish == null) {
            return;
        }
        openFishForm(fish);
    }

    private void openFishForm(Fish existing) {
        if (!connected || remoteUser == null || adapter == null || draftOpen || listRefreshing || refreshPending) {
            return;
        }
        if (!can(Permission.EDIT)) {
            return;
        }
        SwingCollaborationAdapter formAdapter = adapter;
        int attempt = generation;
        long baseRevision = currentRevision;
        boolean creating = existing == null;
        formAdapter.setHasLocalDraft(true);
        draftOpen = true;
        updateControls();
        Fish result = null;
        try {
            FishFormDialog dialog = new FishFormDialog(owner(), existing, allFishes,
                    draft -> submitForm(baseRevision, draft, creating));
            result = dialog.showDialog();
        } finally {
            formAdapter.setHasLocalDraft(false);
            if (attempt == generation) {
                draftOpen = false;
                updateControls();
                if (result != null) {
                    requestRefreshAfterMutation("已保存到服务器，正在刷新共享资料…");
                } else if (refreshPending) {
                    requestRefresh();
                }
            }
        }
    }

    private CompletableFuture<Void> submitForm(long baseRevision, Fish draft, boolean creating) {
        BackendClient requestClient = client;
        if (requestClient == null) {
            return CompletableFuture.failedFuture(new IOException("服务器未连接"));
        }
        if (creating) {
            return requestClient.create(baseRevision, FishAdapter.toBackend(draft)).thenApply(ignored -> null);
        }
        return requestClient.update(baseRevision, draft.id(), FishAdapter.toBackend(draft)).thenApply(ignored -> null);
    }

    private void deleteSelected() {
        if (!dataReady() || rowActionBusy) {
            return;
        }
        Fish fish = singleSelected();
        if (fish == null || !can(Permission.EDIT)) {
            return;
        }
        if (!Theme.confirm(this, "删除共享资料", "确定删除“" + fish.displayName() + "（" + fish.id() + "）”吗？\n删除不可撤销。")) {
            return;
        }
        long baseRevision = currentRevision;
        BackendClient requestClient = client;
        if (requestClient == null) {
            return;
        }
        rowActionBusy = true;
        updateControls();
        requestClient.delete(baseRevision, fish.id()).whenComplete((result, error) ->
                SwingUtilities.invokeLater(() -> {
                    if (requestClient != client) {
                        return;
                    }
                    rowActionBusy = false;
                    updateControls();
                    if (error != null) {
                        handleActionError(requestClient, "删除失败", error);
                        return;
                    }
                    requestRefreshAfterMutation("已删除“" + fish.displayName() + "”，正在刷新共享资料…");
                }));
    }

    private void compareSelected() {
        if (!dataReady() || rowActionBusy) {
            return;
        }
        List<Fish> selected = selectedFishList();
        if (selected.size() != 2) {
            Theme.showInfo(this, "两鱼对比", "请按住 Ctrl 或 Shift 选择两条资料后再对比。");
            return;
        }
        BackendClient requestClient = client;
        if (requestClient == null) {
            return;
        }
        rowActionBusy = true;
        updateControls();
        requestClient.compare(selected.get(0).id(), selected.get(1).id()).whenComplete((comparison, error) ->
                SwingUtilities.invokeLater(() -> {
                    if (requestClient != client) {
                        return;
                    }
                    rowActionBusy = false;
                    updateControls();
                    if (error != null) {
                        handleActionError(requestClient, "两鱼对比失败", error);
                        return;
                    }
                    CompareDialog.show(owner(),
                            FishAdapter.toClient(comparison.left()), FishAdapter.toClient(comparison.right()));
                }));
    }

    private void exportCsv(boolean complete) {
        if (!connected || client == null || rowActionBusy) {
            return;
        }
        String defaultName = complete ? "shared-fish.csv" : "shared-query-result.csv";
        Path target = chooseCsvFile(complete ? "下载完整资料" : "导出当前结果", defaultName);
        if (target == null) {
            return;
        }
        if (isCurrentLocalFile(target)) {
            Theme.showError(this, "无法导出", "导出结果不能覆盖本地正在编辑的文件，请换一个文件名。");
            return;
        }
        BackendClient requestClient = client;
        FishQuery query = complete ? FishQuery.all() : currentQuery();
        rowActionBusy = true;
        updateControls();
        requestClient.exportCsv(query).whenComplete((result, error) -> SwingUtilities.invokeLater(() -> {
            if (requestClient != client) {
                return;
            }
            rowActionBusy = false;
            updateControls();
            if (error != null) {
                handleActionError(requestClient, "导出失败", error);
                return;
            }
            try {
                Files.writeString(target, result.csv(), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                Theme.showError(this, "保存失败", "无法写入 " + target + "：" + ex.getMessage());
                return;
            }
            Theme.showInfo(this, "导出完成", "已保存到：\n" + target);
            noticeLabel.setForeground(Theme.MUTED);
            noticeLabel.setText("已导出服务器资料到 " + target.getFileName() + "。");
        }));
    }

    private FishQuery currentQuery() {
        return new FishQuery(
                keywordField.getText(),
                queryFilterValue(familyFilter),
                queryFilterValue(habitatFilter),
                querySortKey(selectedValue(sortBox)),
                "降序".equals(selectedValue(directionBox)));
    }

    private static String queryFilterValue(JComboBox<String> box) {
        String value = selectedValue(box);
        return value.startsWith("全部") ? "" : value;
    }

    private static FishQuery.SortKey querySortKey(String label) {
        return switch (label) {
            case "中文名" -> FishQuery.SortKey.NAME_CN;
            case "学名" -> FishQuery.SortKey.SCIENTIFIC_NAME;
            case "所属科" -> FishQuery.SortKey.FAMILY;
            case "主要生境" -> FishQuery.SortKey.HABITAT;
            case "最大体长" -> FishQuery.SortKey.MAX_LENGTH_CM;
            default -> FishQuery.SortKey.ID;
        };
    }

    private void importCsv() {
        if (!connected || client == null || rowActionBusy || !dataReady() || !can(Permission.IMPORT)) {
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("导入共享资料");
        chooser.setFileFilter(new FileNameExtensionFilter("CSV 文件 (*.csv)", "csv"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path source = chooser.getSelectedFile().toPath();
        if (source.equals(service.path())) {
            return;
        }
        String csv;
        try {
            csv = Files.readString(source, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Theme.showError(this, "读取失败", "无法读取 " + source + "：" + ex.getMessage());
            return;
        }
        if (!Theme.confirm(this, "导入共享资料",
                "导入会替换服务器上的全部鱼类资料，并可能影响其他成员的当前页面。\n确定继续吗？")) {
            return;
        }
        if (!dataReady() || !connected || client == null) {
            Theme.showInfo(this, "导入共享资料", "服务器资料正在刷新，请稍后重试。");
            return;
        }
        long baseRevision = currentRevision;
        BackendClient requestClient = client;
        rowActionBusy = true;
        updateControls();
        requestClient.importCsv(baseRevision, csv).whenComplete((result, error) ->
                SwingUtilities.invokeLater(() -> {
                    if (requestClient != client) {
                        return;
                    }
                    rowActionBusy = false;
                    updateControls();
                    if (error != null) {
                        handleActionError(requestClient, "导入失败", error);
                        return;
                    }
                    requestRefreshAfterMutation("导入成功，正在刷新共享资料…");
                }));
    }

    private void backup() {
        if (!connected || client == null || rowActionBusy || !dataReady() || !can(Permission.BACKUP)) {
            return;
        }
        long baseRevision = currentRevision;
        BackendClient requestClient = client;
        rowActionBusy = true;
        updateControls();
        requestClient.backup(baseRevision).whenComplete((result, error) -> SwingUtilities.invokeLater(() -> {
            if (requestClient != client) {
                return;
            }
            rowActionBusy = false;
            updateControls();
            if (error != null) {
                handleActionError(requestClient, "备份失败", error);
                return;
            }
            Theme.showInfo(this, "备份完成", "服务器备份编号：" + result.id());
            requestRefreshAfterMutation("服务器资料已备份，正在同步最新版本…");
        }));
    }

    private void restore() {
        if (!connected || client == null || rowActionBusy || !dataReady() || !can(Permission.RESTORE)) {
            return;
        }
        BackendClient requestClient = client;
        rowActionBusy = true;
        updateControls();
        requestClient.listBackups().whenComplete((ids, error) -> SwingUtilities.invokeLater(() -> {
            if (requestClient != client) {
                return;
            }
            if (error != null) {
                rowActionBusy = false;
                updateControls();
                handleActionError(requestClient, "读取备份失败", error);
                return;
            }
            if (ids == null || ids.isEmpty()) {
                rowActionBusy = false;
                updateControls();
                Theme.showInfo(this, "恢复备份", "服务器上还没有备份。请先创建备份。");
                return;
            }
            Object choice = JOptionPane.showInputDialog(this, "选择要恢复的服务器备份：", "恢复备份",
                    JOptionPane.QUESTION_MESSAGE, null, ids.toArray(), ids.get(0));
            if (choice == null) {
                rowActionBusy = false;
                updateControls();
                return;
            }
            if (!dataReady() || client != requestClient) {
                rowActionBusy = false;
                updateControls();
                Theme.showInfo(this, "恢复备份", "服务器资料正在刷新，请稍后重试。");
                return;
            }
            long baseRevision = currentRevision;
            if (!Theme.confirm(this, "恢复备份", "恢复会用备份替换服务器当前全部资料。\n确定恢复备份 " + choice + " 吗？")) {
                rowActionBusy = false;
                updateControls();
                return;
            }
            requestClient.restore(baseRevision, choice.toString()).whenComplete((result, restoreError) ->
                    SwingUtilities.invokeLater(() -> {
                        if (requestClient != client) {
                            return;
                        }
                        rowActionBusy = false;
                        updateControls();
                        if (restoreError != null) {
                            handleActionError(requestClient, "恢复失败", restoreError);
                            return;
                        }
                        Theme.showInfo(this, "恢复完成", "已恢复 " + result.fishCount() + " 条资料。\n安全备份：" + result.safetyBackupId());
                        requestRefreshAfterMutation("资料已恢复，正在刷新共享资料…");
                    }));
        }));
    }

    private void submitComment() {
        String text = commentsPanel.getInputText();
        if (text.isEmpty()) {
            commentsPanel.setMessage("请先输入批注内容");
            commentsPanel.focusInput();
            return;
        }
        if (!dataReady() || selectedId == null || !detailLoaded || commentSubmitting
                || !can(Permission.COMMENT) || client == null) {
            return;
        }
        long baseRevision = currentRevision;
        String id = selectedId;
        BackendClient requestClient = client;
        commentSubmitting = true;
        commentsPanel.setSubmitting(true);
        updateControls();
        requestClient.addComment(baseRevision, id, text).whenComplete((result, error) ->
                SwingUtilities.invokeLater(() -> {
                    if (requestClient != client) {
                        return;
                    }
                    commentSubmitting = false;
                    commentsPanel.setSubmitting(false);
                    updateControls();
                    if (error != null) {
                        handleActionError(requestClient, "批注提交失败", error);
                        return;
                    }
                    commentsPanel.clearInput();
                    requestRefreshAfterMutation("批注已提交，正在刷新共享资料…");
                    loadSelectedDetail();
                }));
    }

    private void sendChat() {
        String text = chatPanel.getInputText();
        if (text.isEmpty() || chatSubmitting || !connected || client == null || !can(Permission.CHAT)) {
            return;
        }
        BackendClient requestClient = client;
        chatSubmitting = true;
        chatPanel.setSubmitting(true);
        updateControls();
        requestClient.chat(text).whenComplete((result, error) -> SwingUtilities.invokeLater(() -> {
            if (requestClient != client) {
                return;
            }
            chatSubmitting = false;
            chatPanel.setSubmitting(false);
            if (error != null) {
                updateControls();
                handleActionError(requestClient, "发送聊天失败", error);
                return;
            }
            chatPanel.clearInput();
            updateControls();
        }));
    }

    private void refreshLogs() {
        if (!connected || client == null || !canViewLogs() || logRefreshing) {
            return;
        }
        BackendClient requestClient = client;
        logRefreshing = true;
        updateControls();
        requestClient.audit().thenCombine(requestClient.securityLog(), CollabPanel::formatLogs)
                .whenComplete((text, error) -> SwingUtilities.invokeLater(() -> {
                    if (requestClient != client) {
                        return;
                    }
                    logRefreshing = false;
                    if (error != null) {
                        if (BackendErrors.isSessionExpired(error)) {
                            disconnectInternal("登录状态已失效，请重新连接。", true);
                            return;
                        }
                        logArea.setText("读取服务器日志失败：" + BackendErrors.message(error));
                    } else {
                        logArea.setText(text);
                        logArea.setCaretPosition(0);
                    }
                    updateControls();
                }));
    }

    private static String formatLogs(List<StoredAuditEntry> audit, List<SecurityEvent> security) {
        StringBuilder builder = new StringBuilder();
        builder.append("==== 操作审计（共 ").append(audit.size()).append(" 条）====\n");
        if (audit.isEmpty()) {
            builder.append("（暂无记录）\n");
        }
        for (StoredAuditEntry entry : audit) {
            builder.append(entry.time()).append(" | ").append(entry.user()).append(" | ")
                    .append(entry.action()).append(" | ").append(entry.detail()).append('\n');
        }
        builder.append("\n==== 安全日志（共 ").append(security.size()).append(" 条）====\n");
        if (security.isEmpty()) {
            builder.append("（暂无记录）\n");
        }
        for (SecurityEvent entry : security) {
            builder.append(entry.time()).append(" | ").append(entry.username()).append(" | ")
                    .append(entry.action()).append(" | ").append(entry.outcome()).append('\n');
        }
        return builder.toString();
    }

    private void handleActionError(BackendClient requestClient, String title, Throwable error) {
        if (requestClient != client) {
            return;
        }
        if (BackendErrors.isSessionExpired(error)) {
            disconnectInternal("登录状态已失效，请重新连接。", true);
            return;
        }
        if (BackendErrors.isConflict(error)) {
            Theme.showError(this, title, BackendErrors.message(error) + "\n正在刷新服务器最新资料。");
            requestRefreshAfterMutation("服务器资料已更新，正在刷新…");
            return;
        }
        Theme.showError(this, title, BackendErrors.message(error));
        updateControls();
    }

    private void requestRefreshAfterMutation(String message) {
        refreshPending = true;
        noticeLabel.setForeground(Theme.MUTED);
        noticeLabel.setText(message);
        updateControls();
        if (!draftOpen) {
            requestRefresh();
        }
    }

    private void configureLogTab() {
        boolean admin = remoteUser != null && Permission.VIEW_LOGS.permits(remoteUser.role());
        int index = rightTabs.indexOfComponent(logPanel);
        if (admin && index < 0) {
            rightTabs.addTab("日志", logPanel);
            rightTabs.setToolTipTextAt(rightTabs.indexOfComponent(logPanel), "仅管理员可查看正式服务器审计与安全日志");
        } else if (!admin && index >= 0) {
            rightTabs.remove(logPanel);
        }
    }

    private void updateControls() {
        boolean online = connected && remoteUser != null;
        boolean ready = dataReady();
        boolean canEditNow = ready && !rowActionBusy && can(Permission.EDIT);
        boolean canCommentNow = ready && selectedId != null && detailLoaded && !commentSubmitting && can(Permission.COMMENT);
        boolean canChatNow = online && !chatSubmitting && can(Permission.CHAT);
        Fish single = singleSelected();
        boolean hasTwo = table.getSelectedRowCount() == 2;

        connectButton.setEnabled(!connected && !connecting);
        connectButton.setText(connecting ? "连接中…" : "连接");
        disconnectButton.setEnabled(connected || connecting);
        hostField.setEnabled(!connected && !connecting);
        portField.setEnabled(!connected && !connecting);
        usernameField.setEnabled(!connected && !connecting);
        passwordField.setEnabled(!connected && !connecting);

        connectionLabel.setForeground(online ? Theme.SUCCESS : connecting ? Theme.GOLD : Theme.MUTED);
        connectionLabel.setText(connecting ? "● 正在连接…"
                : online ? "● 已连接 · " + remoteUser.displayName() + "（" + roleLabel(remoteUser.role()) + "）"
                : "● 未连接");

        keywordField.setEnabled(online);
        familyFilter.setEnabled(online);
        habitatFilter.setEnabled(online);
        sortBox.setEnabled(online);
        directionBox.setEnabled(online);
        queryButton.setEnabled(online);
        sortButton.setEnabled(online);
        resetButton.setEnabled(online);

        addButton.setEnabled(canEditNow);
        editButton.setEnabled(canEditNow && single != null);
        deleteButton.setEnabled(canEditNow && single != null);
        compareButton.setEnabled(ready && hasTwo && !rowActionBusy);
        refreshButton.setEnabled(online && !listRefreshing && !rowActionBusy && !draftOpen);
        exportCurrentButton.setEnabled(online && !rowActionBusy);
        downloadAllButton.setEnabled(online && !rowActionBusy);
        importButton.setEnabled(ready && !rowActionBusy && can(Permission.IMPORT));
        backupButton.setEnabled(ready && !rowActionBusy && can(Permission.BACKUP));
        restoreButton.setEnabled(ready && !rowActionBusy && can(Permission.RESTORE));

        commentsPanel.setReady(canCommentNow);
        chatPanel.setReady(canChatNow);
        logRefreshButton.setEnabled(online && canViewLogs() && !logRefreshing && !rowActionBusy);

        for (int i = 0; i < rightTabs.getTabCount(); i++) {
            rightTabs.setEnabledAt(i, online);
        }
    }

    private boolean dataReady() {
        return connected && !connecting && remoteUser != null && !listRefreshing && !refreshPending
                && currentRevision >= 0 && !draftOpen;
    }

    private boolean can(Permission permission) {
        return remoteUser != null && permission.permits(remoteUser.role());
    }

    private boolean canViewLogs() {
        return remoteUser != null && Permission.VIEW_LOGS.permits(remoteUser.role());
    }

    private Fish singleSelected() {
        if (table.getSelectedRowCount() != 1) {
            return null;
        }
        int row = table.getSelectedRow();
        return row < 0 ? null : tableModel.get(row);
    }

    private Fish leadSelected() {
        int row = table.getSelectionModel().getLeadSelectionIndex();
        if (row < 0 || row >= tableModel.getRowCount()) {
            row = table.getSelectedRow();
        }
        return row < 0 ? null : tableModel.get(row);
    }

    private List<Fish> selectedFishList() {
        List<Fish> selected = new ArrayList<>();
        for (int row : table.getSelectedRows()) {
            Fish fish = tableModel.get(row);
            if (fish != null) {
                selected.add(fish);
            }
        }
        return selected;
    }

    private Window owner() {
        return SwingUtilities.getWindowAncestor(this);
    }

    private Path chooseCsvFile(String title, String defaultName) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(title);
        chooser.setFileFilter(new FileNameExtensionFilter("CSV 文件 (*.csv)", "csv"));
        chooser.setSelectedFile(new File(defaultName));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        Path target = chooser.getSelectedFile().toPath();
        if (!target.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            target = target.resolveSibling(target.getFileName() + ".csv");
        }
        return target;
    }

    private boolean isCurrentLocalFile(Path target) {
        Path current = service.path();
        if (current == null) {
            return false;
        }
        return current.toAbsolutePath().normalize().toString()
                .equalsIgnoreCase(target.toAbsolutePath().normalize().toString());
    }

    private static String selectedValue(JComboBox<String> box) {
        Object value = box.getSelectedItem();
        return value == null ? "" : value.toString();
    }

    private static boolean sameId(String first, String second) {
        if (first == null || second == null) {
            return first == null && second == null;
        }
        return first.equalsIgnoreCase(second);
    }

    private static String disconnectReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "服务器关闭了连接。";
        }
        if (reason.contains("Server closed")) {
            return "服务器关闭了连接。";
        }
        if (reason.contains("UI callback queue")) {
            return "界面回调积压，连接已断开，请重新连接。";
        }
        if (reason.contains("Client closed")) {
            return "连接已关闭。";
        }
        return reason;
    }

    private static String roleLabel(Role role) {
        if (role == null) {
            return "成员";
        }
        return switch (role) {
            case ADMIN -> "管理员";
            case EDITOR -> "编辑员";
            case VIEWER -> "访客";
        };
    }
}
