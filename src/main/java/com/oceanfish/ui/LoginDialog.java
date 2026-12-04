package com.oceanfish.ui;

import com.oceanfish.model.Role;
import com.oceanfish.model.User;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.util.Map;

/**
 * 角色登录。课程演示使用固定账号，正式系统可替换为服务端认证。
 */
public final class LoginDialog extends JDialog {
    private static final long serialVersionUID = 1L;
    private static final Map<String, Account> ACCOUNTS = Map.of(
            "admin", new Account("admin123", new User("admin", "管理员", Role.ADMIN)),
            "editor", new Account("editor123", new User("editor", "编辑员", Role.EDITOR)),
            "viewer", new Account("viewer123", new User("viewer", "访客", Role.VIEWER))
    );

    private final JTextField usernameField = Theme.textField(18);
    private final JPasswordField passwordField = new JPasswordField(18);
    private final JLabel errorLabel = new JLabel(" ");
    private User result;

    public LoginDialog(JFrame owner) {
        super(owner, "登录 · 海洋鱼类信息管理系统", true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);
        buildUi();
        pack();
        setSize(820, 520);
        setLocationRelativeTo(owner);
    }

    private void buildUi() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Color.WHITE);
        root.add(buildBrandPanel(), BorderLayout.WEST);
        root.add(buildFormPanel(), BorderLayout.CENTER);
        setContentPane(root);
    }

    private JPanel buildBrandPanel() {
        Theme.GradientPanel brand = new Theme.GradientPanel();
        brand.setLayout(new BoxLayout(brand, BoxLayout.Y_AXIS));
        brand.setBorder(BorderFactory.createEmptyBorder(58, 38, 40, 32));
        brand.setPreferredSize(new Dimension(330, 0));

        JLabel kicker = new JLabel("OCEAN  /  FISH  /  ARCHIVE");
        kicker.setForeground(new Color(0x9FC6CE));
        kicker.setFont(new Font("Consolas", Font.BOLD, 12));
        kicker.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel title = new JLabel("<html>海洋鱼类<br>信息管理系统</html>");
        title.setForeground(Color.WHITE);
        title.setFont(new Font("Microsoft YaHei UI", Font.BOLD, 30));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel line = new JLabel("————————————————");
        line.setForeground(Theme.GOLD);
        line.setFont(new Font("Microsoft YaHei UI", Font.PLAIN, 12));
        line.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel intro = new JLabel("<html>资料浏览与编辑<br>查询、排序与统计<br>双鱼对比与批注<br>小组协作与即时聊天</html>");
        intro.setForeground(new Color(0xD8E5EA));
        intro.setFont(new Font("Microsoft YaHei UI", Font.PLAIN, 14));
        intro.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel footer = new JLabel("面向对象程序设计实践 · Java Swing");
        footer.setForeground(new Color(0x8FB4BE));
        footer.setFont(Theme.FONT_SMALL);
        footer.setAlignmentX(Component.LEFT_ALIGNMENT);

        brand.add(kicker);
        brand.add(Box.createVerticalStrut(20));
        brand.add(title);
        brand.add(Box.createVerticalStrut(18));
        brand.add(line);
        brand.add(Box.createVerticalStrut(22));
        brand.add(intro);
        brand.add(Box.createVerticalGlue());
        brand.add(footer);
        return brand;
    }

    private JPanel buildFormPanel() {
        JPanel form = new JPanel();
        form.setBackground(Color.WHITE);
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setBorder(BorderFactory.createEmptyBorder(58, 52, 40, 52));

        JLabel greeting = new JLabel("欢迎回来");
        greeting.setFont(new Font("Microsoft YaHei UI", Font.BOLD, 26));
        greeting.setForeground(Theme.NAVY);
        greeting.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel subtitle = new JLabel("选择角色并登录，进入你的鱼类资料工作台。");
        subtitle.setFont(Theme.FONT);
        subtitle.setForeground(Theme.MUTED);
        subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel userLabel = fieldLabel("账号");
        usernameField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        usernameField.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel passLabel = fieldLabel("密码");
        passwordField.setFont(Theme.FONT);
        passwordField.setBorder(Theme.fieldBorder());
        passwordField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        passwordField.setAlignmentX(Component.LEFT_ALIGNMENT);

        JButton login = Theme.primaryButton("登录系统");
        login.setAlignmentX(Component.LEFT_ALIGNMENT);
        login.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        login.setHorizontalAlignment(SwingConstants.CENTER);
        login.addActionListener(this::attemptLogin);

        errorLabel.setForeground(Theme.DANGER);
        errorLabel.setFont(Theme.FONT_SMALL);
        errorLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel accounts = new JPanel(new GridLayout(1, 3, 8, 0));
        accounts.setOpaque(false);
        accounts.setAlignmentX(Component.LEFT_ALIGNMENT);
        accounts.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        accounts.add(accountButton("管理员", "admin", "admin123"));
        accounts.add(accountButton("编辑员", "editor", "editor123"));
        accounts.add(accountButton("访客", "viewer", "viewer123"));

        JLabel hint = new JLabel("<html>演示账号：admin / admin123、editor / editor123、viewer / viewer123"
                + "<br>不同角色拥有不同数据权限；所有数据保存在本机 data 目录。</html>");
        hint.setFont(Theme.FONT_SMALL);
        hint.setForeground(Theme.MUTED);
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);

        form.add(greeting);
        form.add(Box.createVerticalStrut(6));
        form.add(subtitle);
        form.add(Box.createVerticalStrut(28));
        form.add(userLabel);
        form.add(Box.createVerticalStrut(6));
        form.add(usernameField);
        form.add(Box.createVerticalStrut(16));
        form.add(passLabel);
        form.add(Box.createVerticalStrut(6));
        form.add(passwordField);
        form.add(Box.createVerticalStrut(10));
        form.add(errorLabel);
        form.add(Box.createVerticalStrut(6));
        form.add(login);
        form.add(Box.createVerticalStrut(20));
        form.add(accounts);
        form.add(Box.createVerticalStrut(16));
        form.add(hint);

        getRootPane().setDefaultButton(login);
        return form;
    }

    private JLabel fieldLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(Theme.FONT_BOLD);
        label.setForeground(Theme.TEXT);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private JButton accountButton(String label, String username, String password) {
        JButton button = Theme.secondaryButton(label);
        button.setFont(Theme.FONT_SMALL);
        button.setBorder(BorderFactory.createEmptyBorder(7, 4, 7, 4));
        button.addActionListener(event -> {
            usernameField.setText(username);
            passwordField.setText(password);
            errorLabel.setText(" ");
            passwordField.requestFocusInWindow();
        });
        return button;
    }

    private void attemptLogin(ActionEvent event) {
        String username = usernameField.getText().trim().toLowerCase();
        String password = new String(passwordField.getPassword());
        Account account = ACCOUNTS.get(username);
        if (account == null || !account.password().equals(password)) {
            errorLabel.setText("账号或密码不正确，可使用下方演示账号");
            passwordField.selectAll();
            passwordField.requestFocusInWindow();
            return;
        }
        result = account.user();
        dispose();
    }

    public User showDialog() {
        setVisible(true);
        return result;
    }

    private record Account(String password, User user) {
    }
}
