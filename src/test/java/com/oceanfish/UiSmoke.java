package com.oceanfish;

import com.oceanfish.model.Fish;
import com.oceanfish.model.Role;
import com.oceanfish.model.User;
import com.oceanfish.service.FishService;
import com.oceanfish.ui.CompareDialog;
import com.oceanfish.ui.MainFrame;
import com.oceanfish.ui.Theme;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.RootPaneContainer;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 可选的人工界面冒烟检查：启动真实窗口，截取主界面和对比对话框到 docs。
 * 使用组件离屏绘制而不是屏幕截图，避免桌面悬浮窗/通知混入截图。
 * 不是自动化测试；没有桌面环境时会自动跳过。
 */
public final class UiSmoke {
    private UiSmoke() {
    }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            System.out.println("[SKIP] headless 环境，无法启动 Swing 窗口");
            return;
        }
        Theme.install();
        Path dir = Files.createTempDirectory("oceanfish-ui-");
        Path docs = Path.of("docs").toAbsolutePath();
        Files.createDirectories(docs);

        FishService service = new FishService(
                dir.resolve("fish.csv"), dir.resolve("comments.csv"), dir.resolve("audit.csv"));
        service.loadInitial();
        service.setCurrentUser(new User("admin", "管理员", Role.ADMIN));

        AtomicReference<MainFrame> frameRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            MainFrame frame = new MainFrame(service, service.currentUser(), () -> {
            });
            frame.setVisible(true);
            frame.toFront();
            frameRef.set(frame);
        });
        Thread.sleep(1200);

        MainFrame frame = frameRef.get();
        capture(frame, docs.resolve("screenshot-main.png"));

        List<Fish> fish = service.fish();
        AtomicReference<CompareDialog> compareRef = new AtomicReference<>();
        SwingUtilities.invokeLater(() -> {
            CompareDialog dialog = new CompareDialog(frame, fish.get(0), fish.get(1));
            compareRef.set(dialog);
            dialog.setVisible(true);
        });
        Thread.sleep(900);
        if (compareRef.get() != null) {
            capture(compareRef.get(), docs.resolve("screenshot-compare.png"));
            SwingUtilities.invokeAndWait(() -> compareRef.get().dispose());
        }

        SwingUtilities.invokeAndWait(frame::dispose);
        System.out.println("截图已写入 " + docs);
        System.exit(0);
    }

    private static void capture(java.awt.Window window, Path target) throws Exception {
        AtomicReference<BufferedImage> imageRef = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            JComponent root = (JComponent) ((RootPaneContainer) window).getRootPane();
            BufferedImage image = new BufferedImage(root.getWidth(), root.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = image.createGraphics();
            root.printAll(graphics);
            graphics.dispose();
            imageRef.set(image);
        });
        BufferedImage image = imageRef.get();
        ImageIO.write(image, "png", target.toFile());
        System.out.println("[OK] " + target + " (" + image.getWidth() + "x" + image.getHeight() + ")");
    }
}
