package com.oceanfish.ui;

import com.oceanfish.model.Stats;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.List;

/**
 * 分类统计页。统计永远由完整工作数据生成，与当前查询结果无关。
 */
public final class StatsPanel extends JPanel {
    private static final long serialVersionUID = 1L;

    private final JLabel totalValue = bigValue();
    private final JLabel familyValue = bigValue();
    private final JLabel habitatValue = bigValue();
    private final DefaultTableModel familyModel = tableModel();
    private final DefaultTableModel habitatModel = tableModel();

    public StatsPanel() {
        setLayout(new BorderLayout(0, 14));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(18, 20, 18, 20));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JLabel title = new JLabel("分类统计");
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.NAVY);
        header.add(title, BorderLayout.WEST);
        header.add(Theme.muted("统计基于完整工作数据，不随查询结果变化"), BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        JPanel body = new JPanel(new BorderLayout(0, 14));
        body.setOpaque(false);
        body.add(buildCards(), BorderLayout.NORTH);
        body.add(buildTables(), BorderLayout.CENTER);
        add(body, BorderLayout.CENTER);
    }

    private JPanel buildCards() {
        JPanel cards = new JPanel(new GridLayout(1, 3, 14, 0));
        cards.setOpaque(false);
        cards.add(statCard("总条目数", totalValue, "条", new Color(0xE8F3F4)));
        cards.add(statCard("科的数量", familyValue, "个", new Color(0xFBF3E3)));
        cards.add(statCard("生境类型", habitatValue, "类", new Color(0xEDF1F7)));
        return cards;
    }

    private JPanel statCard(String caption, JLabel value, String unit, Color background) {
        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(background);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.LINE, 1, true),
                BorderFactory.createEmptyBorder(16, 18, 16, 18)));
        JLabel captionLabel = new JLabel(caption);
        captionLabel.setFont(Theme.FONT);
        captionLabel.setForeground(Theme.MUTED);
        JPanel valueRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        valueRow.setOpaque(false);
        valueRow.add(value);
        JLabel unitLabel = new JLabel(unit);
        unitLabel.setFont(Theme.FONT);
        unitLabel.setForeground(Theme.MUTED);
        unitLabel.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        valueRow.add(unitLabel);
        card.add(captionLabel, BorderLayout.NORTH);
        card.add(valueRow, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildTables() {
        JPanel left = tableCard("按所属科", familyModel);
        JPanel right = tableCard("按主要生境", habitatModel);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setDividerLocation(0.5);
        split.setResizeWeight(0.5);
        split.setBorder(null);
        split.setOpaque(false);
        split.setDividerSize(10);
        return wrap(split);
    }

    private JPanel wrap(JComponent component) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.add(component, BorderLayout.CENTER);
        return panel;
    }

    private JPanel tableCard(String title, DefaultTableModel model) {
        JPanel card = Theme.card();
        card.setLayout(new BorderLayout(0, 10));
        JLabel label = new JLabel(title);
        label.setFont(Theme.FONT_BOLD);
        label.setForeground(Theme.NAVY);
        card.add(label, BorderLayout.NORTH);
        JTable table = new JTable(model);
        Theme.styleTable(table);
        table.getColumnModel().getColumn(0).setPreferredWidth(220);
        table.getColumnModel().getColumn(1).setPreferredWidth(80);
        table.setFillsViewportHeight(true);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        card.add(scroll, BorderLayout.CENTER);
        return card;
    }

    public void setStats(Stats stats) {
        totalValue.setText(String.valueOf(stats.total()));
        familyValue.setText(String.valueOf(stats.byFamily().size()));
        habitatValue.setText(String.valueOf(stats.byHabitat().size()));
        fill(familyModel, stats.byFamily());
        fill(habitatModel, stats.byHabitat());
    }

    private void fill(DefaultTableModel model, List<Stats.Count> counts) {
        model.setRowCount(0);
        for (Stats.Count count : counts) {
            model.addRow(new Object[]{count.name(), count.count()});
        }
    }

    private static JLabel bigValue() {
        JLabel label = new JLabel("0");
        label.setFont(Theme.FONT_STAT);
        label.setForeground(Theme.NAVY);
        return label;
    }

    private static DefaultTableModel tableModel() {
        return new DefaultTableModel(new Object[]{"分类", "条目数"}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 1 ? Integer.class : String.class;
            }
        };
    }
}
