package com.oceanfish.ui;

import com.oceanfish.model.Fish;
import com.fishscience.model.FishPhoto;
import javax.swing.SwingWorker;
import java.io.ByteArrayInputStream;

import javax.imageio.ImageIO;
import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 照片页：优先加载 photos/编号 下的本地照片，其次加载随应用打包的物种照片，
 * 都没有时绘制一张可辨识的示意图，避免空白面板。
 */
public final class PhotoPanel extends JPanel {
    private static final long serialVersionUID = 1L;

    private Fish fish;
    private BufferedImage image;
    private String serverCredit;

    public PhotoPanel() {
        setOpaque(true);
        setBackground(Color.WHITE);
        setPreferredSize(new Dimension(420, 320));
    }

    public void setFish(Fish fish) {
        this.fish = fish;
        this.image = null;
        this.serverCredit = null;
        setToolTipText(null);
        if (fish != null) {
            image = loadLocalPhoto(fish.id());
            if (image == null) {
                image = loadBundledPhoto(fish.id());
            }
        }
        repaint();
    }

    public void setServerPhoto(FishPhoto photo) {
        Fish selected = fish;
        if (selected == null || !selected.id().equalsIgnoreCase(photo.fishId())
                || !selected.scientificName().equals(photo.scientificName())) { return; }
        new SwingWorker<BufferedImage, Void>() {
            @Override
            protected BufferedImage doInBackground() throws IOException {
                return ImageIO.read(new ByteArrayInputStream(photo.content()));
            }

            @Override
            protected void done() {
                if (fish != selected) { return; }
                try {
                    BufferedImage decoded = get();
                    if (decoded != null) {
                        image = decoded;
                        serverCredit = photo.author() + " · " + photo.license();
                        setToolTipText(Theme.html(photo.caption() + " | " + serverCredit
                                + " | " + photo.sourcePage() + " | " + photo.licenseUrl()));
                        repaint();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException ex) {
                    System.err.println("读取服务器图片失败");
                }
            }
        }.execute();
    }

    private static BufferedImage loadLocalPhoto(String id) {
        for (String extension : new String[]{"png", "jpg", "jpeg"}) {
            Path path = Path.of("photos", id + "." + extension);
            if (!Files.exists(path)) {
                continue;
            }
            try {
                return ImageIO.read(path.toFile());
            } catch (IOException ex) {
                System.err.println("读取照片失败：" + path + "：" + ex.getMessage());
            }
        }
        return null;
    }

    private static BufferedImage loadBundledPhoto(String id) {
        for (String extension : new String[]{"png", "jpg", "jpeg"}) {
            URL resource = PhotoPanel.class.getResource("/photos/" + id + "." + extension);
            if (resource == null) {
                continue;
            }
            try {
                return ImageIO.read(resource);
            } catch (IOException ex) {
                System.err.println("读取内置照片失败：" + resource + "：" + ex.getMessage());
            }
        }
        return null;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g2 = (Graphics2D) graphics.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        int width = getWidth();
        int height = getHeight();
        g2.setPaint(new GradientPaint(0, 0, new Color(0xEAF5F6), 0, height, Color.WHITE));
        g2.fillRect(0, 0, width, height);

        g2.setColor(new Color(0xD7E7EA));
        g2.setStroke(new BasicStroke(1f));
        for (int x = 20; x < width; x += 34) {
            g2.drawLine(x, 0, x, height);
        }
        for (int y = 20; y < height; y += 34) {
            g2.drawLine(0, y, width, y);
        }

        if (fish == null) {
            g2.setColor(Theme.MUTED);
            g2.setFont(Theme.FONT);
            drawCentered(g2, "在左侧选择一条鱼类查看照片", width, height / 2);
            g2.dispose();
            return;
        }

        if (image != null) {
            drawImage(g2, width, height);
        } else {
            drawIllustration(g2, width, height);
        }

        g2.setColor(new Color(21, 50, 75, 210));
        g2.fillRoundRect(16, 16, 116, 26, 10, 10);
        g2.setColor(Color.WHITE);
        g2.setFont(Theme.FONT_SMALL);
        g2.drawString(image != null ? "PHOTO / 已收录" : "PHOTO / 示意图", 28, 34);

        g2.setColor(Theme.MUTED);
        g2.setFont(Theme.FONT_SMALL);
        if (serverCredit != null) {
            g2.drawString(serverCredit, 18, height - 18);
        } else if (image == null) {
            g2.drawString("将照片放入 photos/" + fish.id() + ".png 可替换示意图", 18, height - 18);
        }
        g2.dispose();
    }

    private void drawImage(Graphics2D g2, int width, int height) {
        double scale = Math.min((width - 60.0) / image.getWidth(), (height - 90.0) / image.getHeight());
        int drawWidth = Math.max(1, (int) (image.getWidth() * scale));
        int drawHeight = Math.max(1, (int) (image.getHeight() * scale));
        int x = (width - drawWidth) / 2;
        int y = (height - drawHeight) / 2 - 4;
        Shape clip = new RoundRectangle2D.Double(x - 6, y - 6, drawWidth + 12, drawHeight + 12, 18, 18);
        Shape oldClip = g2.getClip();
        g2.clip(clip);
        g2.drawImage(image, x, y, drawWidth, drawHeight, null);
        g2.setClip(oldClip);
        g2.setColor(new Color(0xD7E3E7));
        g2.draw(clip);
    }

    private void drawIllustration(Graphics2D g2, int width, int height) {
        int bodyWidth = Math.min((int) (width * 0.56), 320);
        int bodyHeight = (int) (bodyWidth * 0.46);
        int cx = width / 2 + 8;
        int cy = height / 2 - 4;
        Color body = switch (fish.habitat()) {
            case "礁区" -> new Color(0xD97A4A);
            case "大洋" -> new Color(0x3D7FA6);
            default -> new Color(0x3F8C8A);
        };
        Color belly = new Color(0xF3D8B0);
        Color fin = body.darker();

        g2.setPaint(new GradientPaint(cx, cy - bodyHeight, body.brighter(), cx, cy + bodyHeight, body.darker()));
        Ellipse2D bodyShape = new Ellipse2D.Double(cx - bodyWidth / 2.0, cy - bodyHeight / 2.0,
                bodyWidth, bodyHeight);
        g2.fill(bodyShape);

        Path2D tail = new Path2D.Double();
        tail.moveTo(cx - bodyWidth / 2.0 + 8, cy);
        tail.lineTo(cx - bodyWidth / 2.0 - bodyWidth * 0.20, cy - bodyHeight * 0.42);
        tail.lineTo(cx - bodyWidth / 2.0 - bodyWidth * 0.13, cy);
        tail.lineTo(cx - bodyWidth / 2.0 - bodyWidth * 0.20, cy + bodyHeight * 0.42);
        tail.closePath();
        g2.setColor(fin);
        g2.fill(tail);

        Path2D dorsal = new Path2D.Double();
        dorsal.moveTo(cx - bodyWidth * 0.20, cy - bodyHeight * 0.42);
        dorsal.lineTo(cx - bodyWidth * 0.02, cy - bodyHeight * 0.78);
        dorsal.lineTo(cx + bodyWidth * 0.10, cy - bodyHeight * 0.38);
        dorsal.closePath();
        g2.fill(dorsal);

        Path2D pectoral = new Path2D.Double();
        pectoral.moveTo(cx + bodyWidth * 0.06, cy + bodyHeight * 0.06);
        pectoral.lineTo(cx + bodyWidth * 0.15, cy + bodyHeight * 0.34);
        pectoral.lineTo(cx - bodyWidth * 0.02, cy + bodyHeight * 0.18);
        pectoral.closePath();
        g2.setColor(new Color(fin.getRed(), fin.getGreen(), fin.getBlue(), 190));
        g2.fill(pectoral);

        Path2D bellyShape = new Path2D.Double();
        bellyShape.moveTo(cx - bodyWidth * 0.38, cy + bodyHeight * 0.10);
        bellyShape.quadTo(cx, cy + bodyHeight * 0.55, cx + bodyWidth * 0.34, cy + bodyHeight * 0.06);
        bellyShape.quadTo(cx, cy + bodyHeight * 0.30, cx - bodyWidth * 0.38, cy + bodyHeight * 0.10);
        bellyShape.closePath();
        g2.setColor(new Color(belly.getRed(), belly.getGreen(), belly.getBlue(), 115));
        g2.fill(bellyShape);

        g2.setColor(new Color(255, 255, 255, 190));
        g2.setStroke(new BasicStroke(2f));
        for (int i = 0; i < 3; i++) {
            int x = cx - bodyWidth / 5 + i * bodyWidth / 8;
            g2.drawLine(x, cy - bodyHeight / 3, x - 8, cy + bodyHeight / 3);
        }

        int eyeX = cx + bodyWidth / 4;
        int eyeY = cy - bodyHeight / 8;
        g2.setColor(Color.WHITE);
        g2.fillOval(eyeX - 7, eyeY - 7, 14, 14);
        g2.setColor(new Color(0x102A3A));
        g2.fillOval(eyeX - 4, eyeY - 4, 8, 8);
        g2.setColor(new Color(255, 255, 255, 220));
        g2.fillOval(eyeX - 2, eyeY - 3, 2, 2);

        g2.setColor(Color.WHITE);
        g2.setFont(Theme.FONT_DISPLAY);
        drawCentered(g2, fish.chineseName(), width, height - 58);
        g2.setColor(Theme.MUTED);
        g2.setFont(Theme.FONT_ITALIC_SMALL);
        drawCentered(g2, fish.scientificName(), width, height - 36);

        g2.setColor(new Color(255, 255, 255, 120));
        for (int i = 0; i < 5; i++) {
            int bubbleX = cx + bodyWidth / 2 - 16 + i * 9;
            int bubbleY = cy - bodyHeight / 2 - 12 - i * 11;
            int size = 5 + i % 3;
            g2.drawOval(bubbleX, bubbleY, size, size);
        }
    }

    private void drawCentered(Graphics2D g2, String text, int width, int y) {
        int textWidth = g2.getFontMetrics().stringWidth(text);
        g2.drawString(text, (width - textWidth) / 2, y);
    }
}
