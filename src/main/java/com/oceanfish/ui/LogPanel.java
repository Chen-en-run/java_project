package com.oceanfish.ui;

import com.oceanfish.model.AuditEntry;
import com.oceanfish.service.FishService;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;

/**
 * 客户端操作记录。服务端日志位于 data/server.log，二者共同满足“可追溯”要求。
 */
public final class LogPanel extends JPanel {
    private static final long serialVersionUID = 1L;

    private final FishService service;
    private final DefaultTableModel model = new DefaultTableModel(
            new Object[]{"时间", "用户", "操作", "详情"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final JTable table = new JTable(model);
    private final JTextField searchField = Theme.textField(20);
    private final JLabel countLabel = Theme.muted("0 条记录");

    public LogPanel(FishService service) {
        this.service = service;
        setLayout(new BorderLayout(0, 12));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(18, 20, 18, 20));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new javax.swing.BoxLayout(titles, javax.swing.BoxLayout.Y_AXIS));
        JLabel title = new JLabel("操作记录");
        title.setFont(Theme.FONT_TITLE);
        title.setForeground(Theme.NAVY);
        titles.add(title);
        titles.add(Theme.muted("谁在什么时候改了什么 · 客户端 audit.csv"));
        header.add(titles, BorderLayout.WEST);

        JButton refresh = Theme.secondaryButton("刷新");
        refresh.addActionListener(event -> refresh());
        header.add(refresh, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        JPanel card = Theme.card();
        card.setLayout(new BorderLayout(0, 10));

        JPanel tools = new JPanel(new BorderLayout(10, 0));
        tools.setOpaque(false);
        JPanel searchRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        searchRow.setOpaque(false);
        searchRow.add(Theme.muted("搜索"));
        searchField.setPreferredSize(new Dimension(280, 34));
        searchField.setToolTipText("按用户、操作或详情筛选");
        searchField.addActionListener(event -> refresh());
        searchRow.add(searchField);
        JButton search = Theme.primaryButton("筛选");
        search.addActionListener(event -> refresh());
        searchRow.add(search);
        tools.add(searchRow, BorderLayout.WEST);
        tools.add(countLabel, BorderLayout.EAST);
        card.add(tools, BorderLayout.NORTH);

        Theme.styleTable(table);
        table.getColumnModel().getColumn(0).setPreferredWidth(150);
        table.getColumnModel().getColumn(1).setPreferredWidth(90);
        table.getColumnModel().getColumn(2).setPreferredWidth(90);
        table.getColumnModel().getColumn(3).setPreferredWidth(520);
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    showDetail();
                }
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        card.add(scroll, BorderLayout.CENTER);

        JLabel hint = Theme.muted("提示：双击一行查看完整详情；服务端连接与聊天日志另见 data/server.log。");
        card.add(hint, BorderLayout.SOUTH);
        add(card, BorderLayout.CENTER);
    }

    public void refresh() {
        String keyword = searchField.getText().trim().toLowerCase(Locale.ROOT);
        List<AuditEntry> entries = service.auditLog().entries();
        model.setRowCount(0);
        int shown = 0;
        for (AuditEntry entry : entries) {
            String haystack = (entry.user() + " " + entry.action() + " " + entry.detail())
                    .toLowerCase(Locale.ROOT);
            if (!keyword.isEmpty() && !haystack.contains(keyword)) {
                continue;
            }
            model.addRow(new Object[]{entry.time(), entry.user(), entry.action(), entry.detail()});
            shown++;
        }
        countLabel.setText(shown + " / " + entries.size() + " 条记录");
    }

    private void showDetail() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return;
        }
        String detail = String.valueOf(model.getValueAt(row, 3));
        Theme.showInfo(this, "操作详情", detail);
    }
}
