package com.oceanfish.ui;

import com.oceanfish.data.FishStore;
import com.oceanfish.model.Fish;
import com.oceanfish.model.User;
import com.oceanfish.net.FishClient;
import com.oceanfish.service.FishService;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 小组协作页：连接演示服务器、查看共享资料、刷新、下载、群聊和服务端日志。
 */
public final class CollabPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter CHAT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final FishService service;
    private final User user;
    private final FishTableModel remoteModel = new FishTableModel();
    private final JTable remoteTable = new JTable(remoteModel);
    private final JTextField hostField = Theme.textField(12);
    private final JTextField portField = Theme.textField(6);
    private final JTextField nickField = Theme.textField(10);
    private final JLabel statusLabel = new JLabel("● 未连接");
    private final JLabel sharedCount = Theme.muted("共享资料 0 条");
    private final JButton connectButton = Theme.primaryButton("连接");
    private final JButton disconnectButton = Theme.secondaryButton("断开");
    private final JButton refreshButton = Theme.secondaryButton("刷新资料");
    private final JButton downloadButton = Theme.secondaryButton("下载完整资料");
    private final JButton logButton = Theme.ghostButton("服务器日志");
    private final JTextArea chatArea = new JTextArea();
    private final JTextArea chatInput = new JTextArea(3, 18);
    private final JButton sendButton = Theme.primaryButton("发送");

    private final AtomicBoolean connecting = new AtomicBoolean(false);
    private FishClient client;
    private Path pendingDownload;

    public CollabPanel(FishService service, User user) {
        this.service = service;
        this.user = user;
        setLayout(new BorderLayout(0, 12));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(18, 20, 18, 20));
        buildUi();
        setConnectedState(false);
    }

    private void buildUi() {
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new javax.swing.BoxLayout(titles, javax.swing.BoxLayout.Y_AXIS));
        JLabel title = new JLabel("小组协作");
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.NAVY);
        titles.add(title);
        titles.add(Theme.muted("连接同一服务器，查看共享资料并即时聊天。共享资料为只读，"
                + "编辑请在“本地资料”页完成。"));
        header.add(titles, BorderLayout.WEST);
        statusLabel.setFont(Theme.FONT_BOLD);
        header.add(statusLabel, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        JPanel center = new JPanel(new BorderLayout(0, 12));
        center.setOpaque(false);
        center.add(buildConnectionCard(), BorderLayout.NORTH);
        center.add(buildWorkspace(), BorderLayout.CENTER);
        add(center, BorderLayout.CENTER);
    }

    private JPanel buildConnectionCard() {
        JPanel card = Theme.card();
        card.setLayout(new BorderLayout(12, 0));

        JPanel fields = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        fields.setOpaque(false);
        fields.add(Theme.muted("服务器"));
        hostField.setText("127.0.0.1");
        hostField.setPreferredSize(new Dimension(120, 34));
        fields.add(hostField);
        fields.add(Theme.muted("端口"));
        portField.setText("63042");
        portField.setPreferredSize(new Dimension(76, 34));
        fields.add(portField);
        fields.add(Theme.muted("昵称"));
        nickField.setText(user.displayName());
        nickField.setPreferredSize(new Dimension(120, 34));
        fields.add(nickField);
        fields.add(Theme.muted("角色"));
        JLabel role = new JLabel(user.role().label());
        role.setFont(Theme.FONT_BOLD);
        role.setForeground(Theme.TEAL);
        fields.add(role);
        card.add(fields, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.setOpaque(false);
        connectButton.addActionListener(event -> connect());
        disconnectButton.addActionListener(event -> disconnect());
        logButton.addActionListener(event -> showServerLog());
        buttons.add(logButton);
        buttons.add(disconnectButton);
        buttons.add(connectButton);
        card.add(buttons, BorderLayout.EAST);
        return card;
    }

    private JPanel buildWorkspace() {
        JPanel left = Theme.card();
        left.setLayout(new BorderLayout(0, 10));

        JPanel leftHeader = new JPanel(new BorderLayout());
        leftHeader.setOpaque(false);
        leftHeader.add(sharedCount, BorderLayout.WEST);
        JPanel leftTools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        leftTools.setOpaque(false);
        refreshButton.addActionListener(event -> requestRefresh());
        downloadButton.addActionListener(event -> downloadSnapshot());
        leftTools.add(refreshButton);
        leftTools.add(downloadButton);
        leftHeader.add(leftTools, BorderLayout.EAST);
        left.add(leftHeader, BorderLayout.NORTH);

        Theme.styleTable(remoteTable);
        remoteTable.getColumnModel().getColumn(0).setPreferredWidth(70);
        remoteTable.getColumnModel().getColumn(1).setPreferredWidth(90);
        remoteTable.getColumnModel().getColumn(2).setPreferredWidth(170);
        remoteTable.getColumnModel().getColumn(3).setPreferredWidth(80);
        remoteTable.getColumnModel().getColumn(4).setPreferredWidth(70);
        remoteTable.getColumnModel().getColumn(5).setPreferredWidth(90);
        remoteTable.setToolTipText("服务器共享资料为只读；点击“下载完整资料”可保存为本地八列 CSV");
        JScrollPane tableScroll = new JScrollPane(remoteTable);
        tableScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        left.add(tableScroll, BorderLayout.CENTER);
        left.add(Theme.muted("提示：连接后服务器会自动下发一次数据；其他人提交后点击“刷新资料”。"),
                BorderLayout.SOUTH);

        JPanel chat = Theme.card();
        chat.setLayout(new BorderLayout(0, 8));
        JLabel chatTitle = new JLabel("群聊");
        chatTitle.setFont(Theme.FONT_BOLD);
        chatTitle.setForeground(Theme.NAVY);
        chat.add(chatTitle, BorderLayout.NORTH);

        chatArea.setEditable(false);
        chatArea.setLineWrap(true);
        chatArea.setWrapStyleWord(true);
        chatArea.setFont(Theme.FONT);
        chatArea.setForeground(Theme.TEXT);
        chatArea.setBackground(new Color(0xF8FBFC));
        chatArea.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        chatArea.setText("连接服务器后，这里会显示群聊消息。\n");
        JScrollPane chatScroll = new JScrollPane(chatArea);
        chatScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        chat.add(chatScroll, BorderLayout.CENTER);

        JPanel chatBottom = new JPanel(new BorderLayout(6, 6));
        chatBottom.setOpaque(false);
        chatInput.setFont(Theme.FONT);
        chatInput.setLineWrap(true);
        chatInput.setWrapStyleWord(true);
        chatInput.setBorder(BorderFactory.createEmptyBorder(8, 9, 8, 9));
        JScrollPane inputScroll = new JScrollPane(chatInput);
        inputScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        chatBottom.add(inputScroll, BorderLayout.CENTER);
        sendButton.addActionListener(event -> sendChat());
        chatBottom.add(sendButton, BorderLayout.EAST);
        chat.add(chatBottom, BorderLayout.SOUTH);
        installChatKeys();

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, chat);
        split.setDividerLocation(0.63);
        split.setResizeWeight(0.63);
        split.setBorder(null);
        split.setOpaque(false);
        split.setDividerSize(10);
        JPanel host = new JPanel(new BorderLayout());
        host.setOpaque(false);
        host.add(split, BorderLayout.CENTER);
        return host;
    }

    private void installChatKeys() {
        chatInput.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "send-chat");
        chatInput.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK),
                "insert-break");
        chatInput.getActionMap().put("send-chat", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                sendChat();
            }
        });
        chatInput.getActionMap().put("insert-break", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                chatInput.append("\n");
            }
        });
    }

    private void connect() {
        if (client != null && client.isConnected()) {
            return;
        }
        if (!connecting.compareAndSet(false, true)) {
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
        } catch (NumberFormatException ex) {
            connecting.set(false);
            Theme.showError(this, "端口错误", "端口必须是 1–65535 之间的整数。");
            return;
        }
        if (port < 1 || port > 65535) {
            connecting.set(false);
            Theme.showError(this, "端口错误", "端口必须在 1–65535 之间。");
            return;
        }
        String host = hostField.getText().trim();
        String nick = nickField.getText().trim();
        if (host.isEmpty()) {
            connecting.set(false);
            Theme.showError(this, "服务器地址为空", "请输入服务器地址，例如 127.0.0.1。");
            return;
        }
        if (nick.isEmpty()) {
            connecting.set(false);
            Theme.showError(this, "昵称为空", "请输入聊天昵称。");
            return;
        }

        setConnectedState(false);
        connectButton.setEnabled(false);
        disconnectButton.setEnabled(false);
        statusLabel.setText("● 正在连接…");
        statusLabel.setForeground(Theme.GOLD);
        appendSystem("正在连接 " + host + ":" + port + " …");

        FishClient newClient = new FishClient(new ClientListener());
        client = newClient;
        Thread thread = new Thread(() -> {
            try {
                newClient.connect(host, port, nick, user.role().label());
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (client == newClient) {
                        client = null;
                    }
                    connecting.set(false);
                    statusLabel.setText("● 连接失败");
                    statusLabel.setForeground(Theme.DANGER);
                    appendSystem("连接失败：" + ex.getMessage());
                    setConnectedState(false);
                    Theme.showError(this, "连接失败", ex.getMessage()
                            + "\n\n请先启动演示服务器：\njava -cp out com.oceanfish.server.DemoFishServer");
                });
            }
        }, "fish-connect");
        thread.setDaemon(true);
        thread.start();
    }

    private void disconnect() {
        FishClient current = client;
        if (current != null) {
            current.disconnect();
        } else {
            setConnectedState(false);
        }
    }

    private void requestRefresh() {
        if (client == null || !client.isConnected()) {
            Theme.showInfo(this, "尚未连接", "请先连接演示服务器。");
            return;
        }
        try {
            client.requestRefresh();
            appendSystem("已请求刷新共享资料…");
        } catch (IOException ex) {
            Theme.showError(this, "刷新失败", ex.getMessage());
        }
    }

    private void downloadSnapshot() {
        if (client == null || !client.isConnected()) {
            Theme.showInfo(this, "尚未连接", "请先连接演示服务器，再下载完整资料。");
            return;
        }
        JFileChooser chooser = new JFileChooser(service.homeDirectory().toFile());
        chooser.setDialogTitle("下载完整共享资料（标准八列 CSV）");
        chooser.setFileFilter(new FileNameExtensionFilter("CSV 文件", "csv"));
        chooser.setSelectedFile(new java.io.File("服务器共享资料.csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path target = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
        if (!target.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            target = target.resolveSibling(target.getFileName() + ".csv");
        }
        Path current = service.path();
        if (current != null && current.toAbsolutePath().normalize().equals(target)) {
            Theme.showError(this, "不能覆盖当前文件",
                    "下载目标不能是当前正在编辑的文件，请换一个文件名。");
            return;
        }
        if (Files.exists(target) && !Theme.confirm(this, "文件已存在",
                "目标文件已存在，是否覆盖？\n" + target)) {
            return;
        }
        pendingDownload = target;
        appendSystem("正在下载服务器完整资料…");
        try {
            client.requestRefresh();
        } catch (IOException ex) {
            pendingDownload = null;
            Theme.showError(this, "下载失败", ex.getMessage());
        }
    }

    private void sendChat() {
        if (client == null || !client.isConnected()) {
            Theme.showInfo(this, "尚未连接", "连接服务器后才能发送消息。");
            return;
        }
        String text = chatInput.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        try {
            client.sendChat(text);
            chatInput.setText("");
            chatInput.requestFocusInWindow();
        } catch (IOException ex) {
            Theme.showError(this, "发送失败", ex.getMessage());
        }
    }

    private void applySnapshot(List<Fish> fish) {
        remoteModel.setRows(fish);
        sharedCount.setText("共享资料 " + fish.size() + " 条");
        appendSystem("已接收共享资料：" + fish.size() + " 条");
        Path target = pendingDownload;
        if (target != null) {
            pendingDownload = null;
            try {
                FishStore.save(target, fish);
                service.note("下载", "服务器完整资料 → " + target.getFileName());
                Theme.showInfo(this, "下载完成", "已保存 " + fish.size() + " 条资料：\n" + target);
            } catch (IOException ex) {
                Theme.showError(this, "保存失败", ex.getMessage());
            }
        }
    }

    private void setConnectedState(boolean connected) {
        hostField.setEnabled(!connected);
        portField.setEnabled(!connected);
        nickField.setEnabled(!connected);
        connectButton.setEnabled(!connected);
        disconnectButton.setEnabled(connected);
        refreshButton.setEnabled(connected);
        downloadButton.setEnabled(connected);
        sendButton.setEnabled(connected);
        chatInput.setEnabled(connected);
        if (connected) {
            statusLabel.setText("● 已连接");
            statusLabel.setForeground(Theme.SUCCESS);
            return;
        }
        String current = statusLabel.getText();
        if (!current.startsWith("● 正在连接") && !current.startsWith("● 连接失败")) {
            statusLabel.setText("● 未连接");
            statusLabel.setForeground(Theme.MUTED);
        }
    }

    private void appendChat(String user, String text, String time) {
        chatArea.append("[" + time + "] " + user + "\n" + text + "\n\n");
        chatArea.setCaretPosition(chatArea.getDocument().getLength());
    }

    private void appendSystem(String text) {
        chatArea.append("[" + LocalDateTime.now().format(CHAT_TIME) + "] 系统  " + text + "\n\n");
        chatArea.setCaretPosition(chatArea.getDocument().getLength());
    }

    private void onEdt(Runnable runnable) {
        if (SwingUtilities.isEventDispatchThread()) {
            runnable.run();
        } else {
            SwingUtilities.invokeLater(runnable);
        }
    }

    private void showServerLog() {
        Path log = Path.of(System.getProperty("oceanfish.data", "data"))
                .toAbsolutePath().resolve("server.log");
        if (!Files.exists(log)) {
            Theme.showInfo(this, "服务器日志", "还没有服务器日志。\n\n启动演示服务器后，"
                    + "连接、聊天和刷新记录会写入：\n" + log.toAbsolutePath());
            return;
        }
        try {
            String content = Files.readString(log, StandardCharsets.UTF_8);
            if (content.length() > 100_000) {
                content = content.substring(content.length() - 100_000);
            }
            JTextArea area = new JTextArea(content);
            area.setEditable(false);
            area.setFont(Theme.FONT_MONO);
            area.setLineWrap(false);
            JScrollPane scroll = new JScrollPane(area);
            scroll.setPreferredSize(new Dimension(760, 420));
            javax.swing.JOptionPane.showMessageDialog(this, scroll, "服务器日志 · " + log,
                    javax.swing.JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            Theme.showError(this, "读取日志失败", ex.getMessage());
        }
    }

    public void shutdown() {
        if (client != null) {
            client.disconnect();
        }
    }

    private final class ClientListener implements FishClient.Listener {
        @Override
        public void onConnected(String message) {
            onEdt(() -> {
                connecting.set(false);
                if (client == null || !client.isConnected()) {
                    return;
                }
                setConnectedState(true);
                statusLabel.setText("● 已连接");
                statusLabel.setForeground(Theme.SUCCESS);
                appendSystem(message);
                chatArea.append("连接成功，可以开始聊天。\n\n");
            });
        }

        @Override
        public void onDisconnected(String reason) {
            onEdt(() -> {
                connecting.set(false);
                client = null;
                pendingDownload = null;
                setConnectedState(false);
                statusLabel.setText("● 未连接");
                statusLabel.setForeground(Theme.MUTED);
                appendSystem(reason);
            });
        }

        @Override
        public void onSnapshot(List<Fish> fish) {
            onEdt(() -> applySnapshot(fish));
        }

        @Override
        public void onChat(String user, String text, String time) {
            onEdt(() -> appendChat(user, text, time));
        }

        @Override
        public void onNotice(String text) {
            onEdt(() -> appendSystem(text));
        }

        @Override
        public void onError(String message) {
            onEdt(() -> appendSystem("服务器提示：" + message));
        }
    }
}
