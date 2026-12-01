package com.oceanfish.ui;

import com.oceanfish.model.Fish;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * 两鱼对比：逐字段对照并高亮差异，满足“选择两个鱼类进行对比”的要求。
 */
public final class CompareDialog extends JDialog {
    private static final Color DIFF_BG = new Color(0xFFF8E7);
    private static final Color HEADER_BG = new Color(0xEAF3F5);
    private static final List<Field> FIELDS = List.of(
            new Field("编号", Fish::id, false),
            new Field("中文名", Fish::chineseName, false),
            new Field("学名", Fish::scientificName, false),
            new Field("所属科", Fish::family, false),
            new Field("主要生境", Fish::habitat, false),
            new Field("最大体长(cm)", Fish::lengthValue, false),
            new Field("物种笔记", fish -> blankAsDash(fish.notes()), true),
            new Field("来源", fish -> blankAsDash(fish.source()), true)
    );

    private final Fish first;
    private final Fish second;
    private final JLabel differenceLabel = new JLabel();

    public CompareDialog(Window owner, Fish first, Fish second) {
        super(owner, "两鱼对比", ModalityType.APPLICATION_MODAL);
        this.first = first;
        this.second = second;
        buildUi();
        setSize(1040, 720);
        setMinimumSize(new Dimension(860, 580));
        setLocationRelativeTo(owner);
        getRootPane().registerKeyboardAction(event -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    public static void show(Window owner, Fish first, Fish second) {
        new CompareDialog(owner, first, second).setVisible(true);
    }

    private void buildUi() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Theme.BG);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new javax.swing.BoxLayout(titles, javax.swing.BoxLayout.Y_AXIS));
        JLabel title = new JLabel("两鱼对比");
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.NAVY);
        titles.add(title);
        titles.add(Theme.muted("逐字段对照两条资料；有差异的字段以浅金色标出。"));
        header.add(titles, BorderLayout.WEST);

        differenceLabel.setFont(Theme.FONT_BOLD);
        differenceLabel.setForeground(Theme.GOLD);
        differenceLabel.setHorizontalAlignment(SwingConstants.RIGHT);
        header.add(differenceLabel, BorderLayout.EAST);
        root.add(header, BorderLayout.NORTH);

        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setOpaque(false);
        content.add(buildSummary(), BorderLayout.NORTH);
        content.add(buildFields(), BorderLayout.CENTER);
        root.add(content, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        JLabel hint = Theme.muted("提示：对比只读取资料，不会修改任何数据。");
        footer.add(hint, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton close = Theme.primaryButton("关闭");
        close.addActionListener(event -> dispose());
        buttons.add(close);
        footer.add(buttons, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        setContentPane(root);
        getRootPane().setDefaultButton(close);
        close.requestFocusInWindow();
    }

    private JPanel buildSummary() {
        JPanel row = new JPanel(new java.awt.GridLayout(1, 2, 12, 0));
        row.setOpaque(false);
        row.add(summaryCard("资料 A", first, Theme.TEAL));
        row.add(summaryCard("资料 B", second, Theme.GOLD));
        return row;
    }

    private JPanel summaryCard(String tag, Fish fish, Color accent) {
        JPanel card = Theme.card();
        card.setLayout(new BorderLayout(8, 6));
        JLabel tagLabel = new JLabel(tag);
        tagLabel.setFont(Theme.FONT_SMALL);
        tagLabel.setForeground(accent);
        card.add(tagLabel, BorderLayout.NORTH);

        JPanel names = new JPanel();
        names.setOpaque(false);
        names.setLayout(new javax.swing.BoxLayout(names, javax.swing.BoxLayout.Y_AXIS));
        JLabel name = new JLabel(fish.chineseName());
        name.setFont(new Font("Microsoft YaHei UI", Font.BOLD, 21));
        name.setForeground(Theme.NAVY);
        JLabel scientific = new JLabel(fish.scientificName());
        scientific.setFont(new Font("Microsoft YaHei UI", Font.ITALIC, 13));
        scientific.setForeground(Theme.MUTED);
        JLabel meta = Theme.muted(fish.id() + " · " + fish.family() + " · " + fish.habitat()
                + " · 最大体长 " + fish.lengthValue());
        names.add(name);
        names.add(scientific);
        names.add(javax.swing.Box.createVerticalStrut(4));
        names.add(meta);
        card.add(names, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildFields() {
        JPanel table = new JPanel(new GridBagLayout());
        table.setBackground(Color.WHITE);
        table.setBorder(BorderFactory.createLineBorder(Theme.LINE));

        GridBagConstraints rowGbc = new GridBagConstraints();
        rowGbc.gridx = 0;
        rowGbc.gridy = 0;
        rowGbc.weightx = 1;
        rowGbc.fill = GridBagConstraints.HORIZONTAL;
        rowGbc.insets = new Insets(0, 0, 0, 0);
        table.add(headerRow(), rowGbc);

        int differences = 0;
        for (int i = 0; i < FIELDS.size(); i++) {
            Field field = FIELDS.get(i);
            String left = field.value().apply(first);
            String right = field.value().apply(second);
            boolean different = !Objects.equals(left, right);
            if (different) {
                differences++;
            }
            rowGbc.gridy = i + 1;
            table.add(fieldRow(field, left, right, different), rowGbc);
        }

        differenceLabel.setText(differences == 0
                ? "两条资料完全一致"
                : "共 " + differences + " 处不同");
        differenceLabel.setForeground(differences == 0 ? Theme.SUCCESS : Theme.GOLD);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(18);
        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.add(scroll, BorderLayout.CENTER);
        return wrapper;
    }

    private JPanel headerRow() {
        JPanel row = new JPanel(new GridBagLayout());
        row.setBackground(HEADER_BG);
        row.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE));
        addCell(row, 0, 0.18, label("字段", true, Theme.NAVY), false);
        addCell(row, 1, 0.41, label(first.chineseName() + "（A）", true, Theme.NAVY), false);
        addCell(row, 2, 0.41, label(second.chineseName() + "（B）", true, Theme.NAVY), false);
        return row;
    }

    private JPanel fieldRow(Field field, String left, String right, boolean different) {
        JPanel row = new JPanel(new GridBagLayout());
        row.setBackground(different ? DIFF_BG : Color.WHITE);
        row.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xEEF3F5)));
        addCell(row, 0, 0.18, label(field.label(), true,
                different ? new Color(0x9A6A12) : Theme.TEXT), different);
        addCell(row, 1, 0.41, valueArea(left, field.longText()), different);
        addCell(row, 2, 0.41, valueArea(right, field.longText()), different);
        return row;
    }

    private void addCell(JPanel row, int column, double weight, java.awt.Component component,
                         boolean different) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = column;
        gbc.gridy = 0;
        gbc.weightx = weight;
        gbc.weighty = 0;
        gbc.fill = GridBagConstraints.BOTH;
        gbc.insets = new Insets(8, 10, 8, 10);
        row.add(component, gbc);
    }

    private JLabel label(String text, boolean bold, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(bold ? Theme.FONT_BOLD : Theme.FONT);
        label.setForeground(color);
        return label;
    }

    private JTextArea valueArea(String text, boolean longText) {
        JTextArea area = new JTextArea(text == null ? "" : text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(Theme.FONT);
        area.setForeground(Theme.TEXT);
        area.setOpaque(false);
        area.setBorder(null);
        area.setRows(longText ? 3 : 1);
        area.setCaretPosition(0);
        area.setMinimumSize(new Dimension(80, longText ? 58 : 22));
        return area;
    }

    private static String blankAsDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    private record Field(String label, Function<Fish, String> value, boolean longText) {
    }
}
