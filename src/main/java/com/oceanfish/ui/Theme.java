package com.oceanfish.ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * 统一的轻量视觉规范：深海蓝 + 青绿色 + 沙金色，避免每个页面各写一套颜色。
 */
public final class Theme {
    public static final Color NAVY = new Color(0x15324B);
    public static final Color NAVY_LIGHT = new Color(0x214765);
    public static final Color TEAL = new Color(0x0E6B76);
    public static final Color TEAL_DARK = new Color(0x0A545C);
    public static final Color TEAL_LIGHT = new Color(0xE3F1F2);
    public static final Color GOLD = new Color(0xD9A441);
    public static final Color BG = new Color(0xF3F7F8);
    public static final Color PANEL = Color.WHITE;
    public static final Color LINE = new Color(0xD9E3E7);
    public static final Color TEXT = new Color(0x20303C);
    public static final Color MUTED = new Color(0x6B7C88);
    public static final Color DANGER = new Color(0xB23B48);
    public static final Color SUCCESS = new Color(0x2E7D5B);

    public static final Font FONT = new Font("Microsoft YaHei UI", Font.PLAIN, 14);
    public static final Font FONT_SMALL = new Font("Microsoft YaHei UI", Font.PLAIN, 12);
    public static final Font FONT_SMALL_BOLD = new Font("Microsoft YaHei UI", Font.BOLD, 12);
    public static final Font FONT_BOLD = new Font("Microsoft YaHei UI", Font.BOLD, 14);
    public static final Font FONT_ITALIC = new Font("Microsoft YaHei UI", Font.ITALIC, 13);
    public static final Font FONT_ITALIC_SMALL = new Font("Microsoft YaHei UI", Font.ITALIC, 12);
    public static final Font FONT_TITLE = new Font("Microsoft YaHei UI", Font.BOLD, 24);
    public static final Font FONT_SECTION = new Font("Microsoft YaHei UI", Font.BOLD, 17);
    public static final Font FONT_DISPLAY = new Font("Microsoft YaHei UI", Font.BOLD, 21);
    public static final Font FONT_HERO = new Font("Microsoft YaHei UI", Font.BOLD, 26);
    public static final Font FONT_STAT = new Font("Microsoft YaHei UI", Font.BOLD, 34);
    public static final Font FONT_BRAND = new Font("Microsoft YaHei UI", Font.BOLD, 23);
    public static final Font FONT_AVATAR = new Font("Microsoft YaHei UI", Font.BOLD, 15);
    public static final Font FONT_MONO = new Font("Consolas", Font.PLAIN, 12);

    private Theme() {
    }

    public static void install() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) {
            // 退回默认 LAF 也能运行
        }
        UIManager.put("Label.font", FONT);
        UIManager.put("Button.font", FONT);
        UIManager.put("TextField.font", FONT);
        UIManager.put("TextArea.font", FONT);
        UIManager.put("ComboBox.font", FONT);
        UIManager.put("Table.font", FONT);
        UIManager.put("TableHeader.font", FONT_BOLD);
        UIManager.put("TabbedPane.font", FONT_BOLD);
        UIManager.put("OptionPane.messageFont", FONT);
        UIManager.put("OptionPane.buttonFont", FONT);
        UIManager.put("Menu.font", FONT);
        UIManager.put("MenuItem.font", FONT);
        UIManager.put("ToolTip.font", FONT_SMALL);
        UIManager.put("Panel.background", BG);
        UIManager.put("Table.selectionBackground", new Color(0xD5EAEC));
        UIManager.put("Table.selectionForeground", TEXT);
        UIManager.put("TabbedPane.selected", Color.WHITE);
        UIManager.put("TabbedPane.contentAreaColor", Color.WHITE);
        UIManager.put("TabbedPane.focus", new Color(0, 0, 0, 0));
        UIManager.put("ScrollBar.width", 12);
    }

    public static JButton primaryButton(String text) {
        return button(text, TEAL, Color.WHITE, TEAL_DARK);
    }

    public static JButton secondaryButton(String text) {
        return button(text, new Color(0xE9EFF2), TEXT, new Color(0xDCE6EA));
    }

    public static JButton dangerButton(String text) {
        return button(text, new Color(0xFBECEE), DANGER, new Color(0xF5DDE0));
    }

    public static JButton ghostButton(String text) {
        return button(text, new Color(0, 0, 0, 0), MUTED, new Color(0xEDF2F4));
    }

    private static JButton button(String text, Color background, Color foreground, Color hover) {
        JButton button = new JButton(text);
        button.setFont(FONT_BOLD);
        button.setForeground(foreground);
        button.setBackground(background);
        button.setOpaque(true);
        button.setContentAreaFilled(true);
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setBorder(BorderFactory.createEmptyBorder(9, 16, 9, 16));
        button.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                if (button.isEnabled()) {
                    button.setBackground(hover);
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                button.setBackground(background);
            }
        });
        return button;
    }

    public static JTextField textField(int columns) {
        JTextField field = new JTextField(columns);
        field.setFont(FONT);
        field.setForeground(TEXT);
        field.setBackground(Color.WHITE);
        field.setBorder(fieldBorder());
        return field;
    }

    public static JComboBox<String> comboBox(String[] values) {
        JComboBox<String> combo = new JComboBox<>(values);
        combo.setFont(FONT);
        combo.setForeground(TEXT);
        combo.setBackground(Color.WHITE);
        combo.setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
        return combo;
    }

    public static Border fieldBorder() {
        return BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE, 1, true),
                BorderFactory.createEmptyBorder(7, 10, 7, 10));
    }

    public static JPanel card() {
        JPanel panel = new JPanel();
        panel.setBackground(PANEL);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE, 1, true),
                BorderFactory.createEmptyBorder(14, 16, 14, 16)));
        return panel;
    }

    public static JLabel muted(String text) {
        JLabel label = new JLabel(text);
        label.setFont(FONT_SMALL);
        label.setForeground(MUTED);
        return label;
    }

    public static void styleTable(JTable table) {
        table.setFont(FONT);
        table.setForeground(TEXT);
        table.setBackground(Color.WHITE);
        table.setRowHeight(34);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setFillsViewportHeight(true);
        table.setSelectionBackground(new Color(0xD5EAEC));
        table.setSelectionForeground(TEXT);
        table.setAutoCreateRowSorter(false);
        table.getTableHeader().setFont(FONT_BOLD);
        table.getTableHeader().setForeground(NAVY);
        table.getTableHeader().setBackground(new Color(0xEDF3F5));
        table.getTableHeader().setPreferredSize(new Dimension(0, 36));
        table.getTableHeader().setReorderingAllowed(false);
        table.setDefaultRenderer(Object.class, new StripedRenderer());
    }

    public static void showError(Component parent, String title, String message) {
        showMessage(parent, title, message, JOptionPane.ERROR_MESSAGE, new Color(0xFBECEE));
    }

    public static void showInfo(Component parent, String title, String message) {
        showMessage(parent, title, message, JOptionPane.INFORMATION_MESSAGE, Color.WHITE);
    }

    private static void showMessage(Component parent, String title, String message, int type, Color background) {
        String text = message == null ? "" : message;
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(FONT);
        area.setBackground(background);
        area.setForeground(TEXT);
        area.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        int explicitLines = Math.max(1, (int) text.lines().count());
        int wrappedLines = text.length() / 52;
        int rows = Math.max(2, Math.min(12, explicitLines + wrappedLines));
        area.setRows(rows);
        area.setColumns(44);

        JScrollPane scroll = new JScrollPane(area);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(background);
        scroll.setPreferredSize(new Dimension(500, Math.min(320, 46 + rows * 20)));
        JOptionPane.showMessageDialog(parent, scroll, title, type);
    }

    public static boolean confirm(Component parent, String title, String message) {
        return JOptionPane.showConfirmDialog(parent, message, title,
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }

    public static String html(String text) {
        return "<html>" + text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\n", "<br>") + "</html>";
    }

    public static final class StripedRenderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focused, int row, int column) {
            Component component = super.getTableCellRendererComponent(
                    table, value, selected, focused, row, column);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xEEF3F5)),
                    BorderFactory.createEmptyBorder(0, 10, 0, 10)));
            if (!selected) {
                component.setBackground(row % 2 == 0 ? Color.WHITE : new Color(0xF8FBFC));
                component.setForeground(TEXT);
            }
            return component;
        }
    }

    /**
     * 顶部深色渐变栏，单独绘制以避免依赖第三方 UI 库。
     */
    public static final class GradientPanel extends JPanel {
        private static final long serialVersionUID = 1L;

        public GradientPanel() {
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2.setPaint(new java.awt.GradientPaint(0, 0, NAVY, getWidth(), getHeight(), NAVY_LIGHT));
            g2.fillRect(0, 0, getWidth(), getHeight());
            g2.setColor(new Color(255, 255, 255, 18));
            g2.setStroke(new BasicStroke(1f));
            for (int i = 0; i < 5; i++) {
                int y = 18 + i * 16;
                g2.drawLine(getWidth() - 260, y, getWidth() - 20, y);
            }
            g2.dispose();
            super.paintComponent(graphics);
        }
    }
}
