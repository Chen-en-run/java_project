package com.oceanfish;

import com.oceanfish.model.User;
import com.oceanfish.service.FishService;
import com.oceanfish.ui.LoginDialog;
import com.oceanfish.ui.MainFrame;
import com.oceanfish.ui.Theme;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 应用入口：初始化主题 → 选择数据目录 → 角色登录 → 主窗口。
 * 退出登录后回到登录窗口，本地工作数据仍保留在当前进程中。
 */
public final class App {
    private App() {
    }

    public static void main(String[] args) {
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("当前环境为 headless，无法启动 Swing 图形界面。请运行 SelfTest 做无界面自检。");
            System.exit(1);
        }
        Theme.install();
        SwingUtilities.invokeLater(App::start);
    }

    private static void start() {
        FishService service;
        try {
            service = createService();
            service.loadInitial();
        } catch (IOException | RuntimeException exception) {
            Theme.showError(null, "启动失败", "无法初始化本地数据：\n" + exception.getMessage());
            System.exit(1);
            return;
        }
        showLogin(service);
    }

    private static FishService createService() throws IOException {
        String configured = System.getProperty("oceanfish.data", "data");
        Path dataDir = Paths.get(configured).toAbsolutePath().normalize();
        Files.createDirectories(dataDir);
        Files.createDirectories(dataDir.resolve("backups"));
        return new FishService(
                dataDir.resolve("fish.csv"),
                dataDir.resolve("comments.csv"),
                dataDir.resolve("audit.csv"));
    }

    private static void showLogin(FishService service) {
        LoginDialog login = new LoginDialog(null);
        User user = login.showDialog();
        if (user == null) {
            System.exit(0);
            return;
        }
        MainFrame frame = new MainFrame(service, user, () -> {
            // 主窗口 dispose 后回到登录页；取消登录则退出程序。
            SwingUtilities.invokeLater(() -> showLogin(service));
        });
        frame.setVisible(true);
        frame.toFront();
        if (frame.getRootPane() != null) {
            frame.getRootPane().requestFocusInWindow();
        }
    }
}
