package com.oceanfish.ui;

import com.oceanfish.model.User;
import com.oceanfish.service.FishService;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JTabbedPane;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

/**
 * 主窗口：顶部品牌栏 + 文件工具栏 + 工作页 + 底部状态栏。
 */
public final class MainFrame extends JFrame {
    private static final long serialVersionUID = 1L;

    private final FishService service;
    private final User user;
    private final Runnable onLogout;
    private final boolean canViewLogs;

    private final LocalPanel localPanel;
    private final CollabPanel collabPanel;
    private final StatsPanel statsPanel;
    private final LogPanel logPanel;
    private final JTabbedPane tabs = new JTabbedPane();

    private final JLabel fileLabel = Theme.muted("未命名工作区");
    private final JLabel dirtyLabel = new JLabel("● 已保存");
    private final JLabel countLabel = Theme.muted("全部 0 条 · 当前显示 0 条");
    private final JLabel userLabel = Theme.muted("");

    public MainFrame(FishService service, User user, Runnable onLogout) {
        super("海洋鱼类信息管理系统");
        this.service = service;
        this.user = user;
        this.onLogout = onLogout;
        this.canViewLogs = user.role().canViewLogs();
        service.setCurrentUser(user);

        // 构造 LocalPanel 时会触发一次 onChanged；此时 localPanel 字段尚未赋值，需容错。
        this.localPanel = new LocalPanel(service, user, this::onLocalChanged);
        this.collabPanel = new CollabPanel(service, user);
        this.statsPanel = new StatsPanel();
        this.logPanel = canViewLogs ? new LogPanel(service) : null;

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(1120, 720));
        setSize(1380, 880);
        setLocationRelativeTo(null);
        setJMenuBar(buildMenuBar());
        setContentPane(buildRoot());
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                exitApplication();
            }
        });
        if (logPanel != null) {
            logPanel.refresh();
        }
        refreshStats();
        refreshStatusBar();
    }

    private JPanel buildRoot() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG);

        JPanel north = new JPanel(new BorderLayout());
        north.add(buildHeader(), BorderLayout.NORTH);
        north.add(buildToolbar(), BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);
        root.add(buildTabs(), BorderLayout.CENTER);
        root.add(buildStatusBar(), BorderLayout.SOUTH);
        return root;
    }

    private JPanel buildHeader() {
        Theme.GradientPanel header = new Theme.GradientPanel();
        header.setLayout(new BorderLayout());
        header.setBorder(BorderFactory.createEmptyBorder(14, 22, 14, 22));
        header.setPreferredSize(new Dimension(0, 82));

        JPanel brand = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        brand.setOpaque(false);
        brand.add(new BrandMark());
        JPanel words = new JPanel();
        words.setOpaque(false);
        words.setLayout(new BoxLayout(words, BoxLayout.Y_AXIS));
        JLabel title = new JLabel("海洋鱼类信息管理系统");
        title.setFont(Theme.FONT_BRAND);
        title.setForeground(Color.WHITE);
        JLabel subtitle = new JLabel("Ocean Fish Information System  ·  Java Swing 前端");
        subtitle.setFont(Theme.FONT_SMALL);
        subtitle.setForeground(new Color(0xC9DFE6));
        words.add(title);
        words.add(Box.createVerticalStrut(2));
        words.add(subtitle);
        brand.add(words);
        header.add(brand, BorderLayout.WEST);
        header.add(buildUserArea(), BorderLayout.EAST);
        return header;
    }

    private JPanel buildUserArea() {
        JPanel area = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        area.setOpaque(false);
        area.add(new Avatar(user.displayName()));

        JPanel names = new JPanel();
        names.setOpaque(false);
        names.setLayout(new BoxLayout(names, BoxLayout.Y_AXIS));
        JLabel name = new JLabel(user.displayName());
        name.setFont(Theme.FONT_BOLD);
        name.setForeground(Color.WHITE);
        name.setAlignmentX(RIGHT_ALIGNMENT);
        JLabel role = new JLabel(user.role().label() + " · " + user.username());
        role.setFont(Theme.FONT_SMALL);
        role.setForeground(new Color(0xC9DFE6));
        role.setAlignmentX(RIGHT_ALIGNMENT);
        names.add(name);
        names.add(role);
        area.add(names);

        JButton logoutButton = new JButton("退出登录");
        logoutButton.setFont(Theme.FONT_SMALL);
        logoutButton.setForeground(Color.WHITE);
        logoutButton.setContentAreaFilled(false);
        logoutButton.setFocusPainted(false);
        logoutButton.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(255, 255, 255, 80), 1, true),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        logoutButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        logoutButton.addActionListener(event -> logout());
        area.add(logoutButton);
        return area;
    }

    private JPanel buildToolbar() {
        JPanel toolbar = new JPanel(new BorderLayout());
        toolbar.setBackground(Color.WHITE);
        toolbar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(7, 20, 7, 20)));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        left.setOpaque(false);
        boolean canEdit = user.role().canEditData();
        left.add(toolbarButton("新建", localPanel::newFile, canEdit));
        left.add(toolbarButton("打开", localPanel::openFile, true));
        left.add(toolbarButton("保存", localPanel::save, canEdit));
        left.add(toolbarButton("另存为", localPanel::saveAs, canEdit));
        left.add(separator());
        left.add(toolbarButton("备份", localPanel::backup, user.role().canBackup()));
        left.add(toolbarButton("恢复", localPanel::restore, user.role().canRestore()));
        left.add(separator());
        left.add(toolbarButton("导出当前结果", localPanel::exportCurrent, true));
        toolbar.add(left, BorderLayout.WEST);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        JLabel hint = Theme.muted("标准八列 CSV · 本地保存");
        right.add(hint);
        JButton collab = Theme.primaryButton("小组协作");
        collab.addActionListener(event -> openTab("小组协作"));
        right.add(collab);
        toolbar.add(right, BorderLayout.EAST);
        return toolbar;
    }

    private JButton toolbarButton(String text, Runnable action, boolean enabled) {
        JButton button = Theme.secondaryButton(text);
        button.setBorder(BorderFactory.createEmptyBorder(7, 12, 7, 12));
        button.setEnabled(enabled);
        button.addActionListener(event -> action.run());
        return button;
    }

    private JSeparator separator() {
        JSeparator separator = new JSeparator(SwingConstants.VERTICAL);
        separator.setPreferredSize(new Dimension(1, 24));
        separator.setForeground(Theme.LINE);
        return separator;
    }

    private JTabbedPane buildTabs() {
        tabs.setFont(Theme.FONT_BOLD);
        tabs.setBackground(Theme.BG);
        tabs.setForeground(Theme.NAVY);
        tabs.setBorder(BorderFactory.createEmptyBorder(8, 14, 0, 14));
        tabs.addTab("本地资料", localPanel);
        tabs.addTab("小组协作", collabPanel);
        tabs.addTab("分类统计", statsPanel);
        if (canViewLogs) {
            tabs.addTab("操作日志", logPanel);
        }
        tabs.addChangeListener(event -> {
            if (tabs.getSelectedComponent() == statsPanel) {
                refreshStats();
            } else if (canViewLogs && tabs.getSelectedComponent() == logPanel) {
                logPanel.refresh();
            }
            refreshStatusBar();
        });
        return tabs;
    }

    private JPanel buildStatusBar() {
        JPanel bar = new JPanel(new BorderLayout(16, 0));
        bar.setBackground(Color.WHITE);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(6, 20, 6, 20)));

        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        left.setOpaque(false);
        left.add(fileLabel);
        dirtyLabel.setFont(Theme.FONT_SMALL);
        left.add(dirtyLabel);
        bar.add(left, BorderLayout.WEST);

        bar.add(countLabel, BorderLayout.CENTER);
        userLabel.setText("当前用户：" + user.displayName() + "（" + user.role().label() + "）");
        bar.add(userLabel, BorderLayout.EAST);
        return bar;
    }

    private JMenuBar buildMenuBar() {
        JMenuBar bar = new JMenuBar();
        bar.setBackground(Color.WHITE);
        bar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE));

        boolean canEdit = user.role().canEditData();
        JMenu file = new JMenu("文件");
        file.add(menuItem("新建空白工作区", KeyEvent.VK_N, InputEvent.CTRL_DOWN_MASK, localPanel::newFile, canEdit));
        file.add(menuItem("打开…", KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK, localPanel::openFile, true));
        file.add(menuItem("保存", KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK, localPanel::save, canEdit));
        file.add(menuItem("另存为…", KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK,
                localPanel::saveAs, canEdit));
        file.addSeparator();
        file.add(menuItem("备份当前资料", 0, 0, localPanel::backup, user.role().canBackup()));
        file.add(menuItem("从备份恢复…", 0, 0, localPanel::restore, user.role().canRestore()));
        file.addSeparator();
        file.add(menuItem("导出当前结果…", KeyEvent.VK_E, InputEvent.CTRL_DOWN_MASK,
                localPanel::exportCurrent, true));
        file.addSeparator();
        JMenuItem exit = new JMenuItem("退出系统");
        exit.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F4, InputEvent.ALT_DOWN_MASK));
        exit.addActionListener(event -> exitApplication());
        file.add(exit);

        JMenu data = new JMenu("资料");
        data.add(menuItem("搜索资料", KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK,
                localPanel::focusSearch, true));
        data.add(menuItem("新增资料…", KeyEvent.VK_A,
                InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK, localPanel::addFish, canEdit));
        data.add(menuItem("修改选中资料…", 0, 0, localPanel::editSelected, canEdit));
        data.add(menuItem("删除选中资料", 0, 0, localPanel::deleteSelected, user.role().canDeleteData()));
        data.addSeparator();
        data.add(menuItem("两鱼对比…", KeyEvent.VK_T, InputEvent.CTRL_DOWN_MASK,
                localPanel::compareSelected, true));

        JMenu view = new JMenu("视图");
        view.add(menuItem("本地资料", KeyEvent.VK_1, InputEvent.CTRL_DOWN_MASK,
                () -> openTab("本地资料"), true));
        view.add(menuItem("小组协作", KeyEvent.VK_2, InputEvent.CTRL_DOWN_MASK,
                () -> openTab("小组协作"), true));
        view.add(menuItem("分类统计", KeyEvent.VK_3, InputEvent.CTRL_DOWN_MASK,
                () -> openTab("分类统计"), true));
        if (canViewLogs) {
            view.add(menuItem("操作日志", KeyEvent.VK_4, InputEvent.CTRL_DOWN_MASK,
                    () -> openTab("操作日志"), true));
        }

        JMenu help = new JMenu("帮助");
        JMenuItem usage = new JMenuItem("使用说明");
        usage.addActionListener(event -> showUsage());
        help.add(usage);
        JMenuItem about = new JMenuItem("关于本系统");
        about.addActionListener(event -> showAbout());
        help.add(about);

        bar.add(file);
        bar.add(data);
        bar.add(view);
        bar.add(help);
        return bar;
    }

    private JMenuItem menuItem(String text, int keyCode, int modifiers, Runnable action, boolean enabled) {
        JMenuItem item = new JMenuItem(text);
        item.setEnabled(enabled);
        if (keyCode != 0) {
            item.setAccelerator(KeyStroke.getKeyStroke(keyCode, modifiers));
        }
        item.addActionListener(event -> action.run());
        return item;
    }

    private void openTab(String title) {
        for (int i = 0; i < tabs.getTabCount(); i++) {
            if (title.equals(tabs.getTitleAt(i))) {
                tabs.setSelectedIndex(i);
                return;
            }
        }
    }

    private void onLocalChanged() {
        // LocalPanel 构造期间字段还没赋值，忽略这一次回调。
        if (localPanel != null) {
            refreshStatusBar();
        }
        if (statsPanel != null) {
            refreshStats();
        }
    }

    private void refreshStats() {
        statsPanel.setStats(service.stats());
    }

    private void refreshStatusBar() {
        LocalPanel.ViewStatus status = localPanel.viewStatus();
        String pathText = status.path() == null ? "未命名工作区" : status.path().toString();
        fileLabel.setText("文件  " + shorten(pathText, 82));
        fileLabel.setToolTipText(pathText);
        dirtyLabel.setText(status.dirty() ? "● 未保存" : "● 已保存");
        dirtyLabel.setForeground(status.dirty() ? Theme.DANGER : Theme.SUCCESS);
        countLabel.setText("全部 " + status.total() + " 条  ·  当前显示 " + status.visible() + " 条");
        userLabel.setText("当前用户：" + user.displayName() + "（" + user.role().label() + "）");
    }

    private static String shorten(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return "…" + text.substring(text.length() - max + 1);
    }

    private boolean confirmLeave() {
        if (!service.isDirty()) {
            return true;
        }
        return Theme.confirm(this, "有未保存的修改",
                "当前资料还有未保存的修改，离开会丢失这些修改。\n确定继续吗？");
    }

    private void logout() {
        if (!confirmLeave()) {
            return;
        }
        collabPanel.shutdown();
        dispose();
        if (onLogout != null) {
            onLogout.run();
        }
    }

    private void exitApplication() {
        if (!confirmLeave()) {
            return;
        }
        collabPanel.shutdown();
        dispose();
        System.exit(0);
    }

    private void showUsage() {
        Theme.showInfo(this, "使用说明",
                "1. 本地资料：查询、排序、新增、修改、删除、导出当前结果；Ctrl+F 聚焦搜索。\n"
                        + "2. 单击表格行查看右侧八列详情、照片和批注；双击行进入修改。\n"
                        + "3. 按住 Ctrl/Shift 选择两条资料，点击“两鱼对比”逐字段对照。\n"
                        + "4. 分类统计按完整工作数据展示总条目、科和生境数量。\n"
                        + "5. 文件菜单支持打开、保存、另存为、备份、恢复；备份在 data/backups。\n"
                        + "6. 小组协作：先运行 backend.bat 启动正式服务器，再在协作页填写地址/端口和服务器账号密码连接。\n"
                        + "7. 共享资料支持新增、修改、删除、批注、群聊、导入导出和备份恢复；遇到版本冲突时会保留草稿并提示刷新。\n"
                        + "8. 服务器账号由 backend.bat --init-accounts 初始化，与本地演示账号独立；管理员可在协作页查看服务器日志。\n"
                        + "9. 本地操作日志仅管理员可见。\n\n"
                        + "本地演示账号：admin/admin123（管理员）、editor/editor123（编辑员）、viewer/viewer123（访客）。");
    }

    private void showAbout() {
        Theme.showInfo(this, "关于本系统",
                "海洋鱼类信息管理系统 · Java Swing 前端\n\n"
                        + "课程：面向对象程序设计实践\n"
                        + "技术：Java 21、Swing、Socket、CSV / XML 持久化\n"
                        + "功能：文件加载/保存/备份/恢复、增删改查、查询排序统计、"
                        + "详情展示、两鱼对比、角色登录、正式后端协作与聊天、操作/服务器日志。\n\n"
                        + "当前用户：" + user.displayName() + "（" + user.role().label() + "）\n"
                        + "数据目录：" + service.homeDirectory());
    }

    /**
     * 深色栏上的品牌标记，纯 Java2D 绘制，不依赖图片资源。
     */
    private static final class BrandMark extends JPanel {
        private static final long serialVersionUID = 1L;

        private BrandMark() {
            setOpaque(false);
            setPreferredSize(new Dimension(44, 44));
            setMinimumSize(new Dimension(44, 44));
            setMaximumSize(new Dimension(44, 44));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(new Color(255, 255, 255, 32));
            g2.fillRoundRect(0, 0, 44, 44, 14, 14);
            g2.setColor(Theme.GOLD);
            g2.setStroke(new java.awt.BasicStroke(2.2f, java.awt.BasicStroke.CAP_ROUND,
                    java.awt.BasicStroke.JOIN_ROUND));
            g2.drawArc(8, 12, 28, 20, 200, 140);
            g2.drawLine(31, 20, 37, 16);
            g2.drawLine(31, 24, 37, 28);
            g2.setFont(Theme.FONT_SMALL_BOLD);
            g2.setColor(Color.WHITE);
            g2.drawString("OCEAN", 7, 38);
            g2.dispose();
        }
    }

    private static final class Avatar extends JPanel {
        private static final long serialVersionUID = 1L;

        private final String initial;

        private Avatar(String displayName) {
            String value = displayName == null || displayName.isBlank() ? "?" : displayName.trim();
            this.initial = value.substring(0, 1);
            setOpaque(false);
            setPreferredSize(new Dimension(36, 36));
            setMinimumSize(new Dimension(36, 36));
            setMaximumSize(new Dimension(36, 36));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(Theme.GOLD);
            g2.fillOval(0, 0, 36, 36);
            g2.setColor(Theme.NAVY);
            g2.setFont(Theme.FONT_AVATAR);
            java.awt.FontMetrics metrics = g2.getFontMetrics();
            int x = (36 - metrics.stringWidth(initial)) / 2;
            int y = (36 - metrics.getHeight()) / 2 + metrics.getAscent();
            g2.drawString(initial, x, y);
            g2.dispose();
        }
    }
}
