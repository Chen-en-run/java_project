package com.oceanfish.ui;

import com.oceanfish.model.Comment;
import com.oceanfish.model.Fish;
import com.oceanfish.service.FishService;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.net.URI;
import java.util.List;

/**
 * 右侧详情：资料 / 照片 / 批注。批注是独立文件，不破坏标准八列。
 */
public final class FishDetailPanel extends JPanel {
    private final FishService service;
    private final Runnable onCommentAdded;
    private final CardLayout cards = new CardLayout();

    private final JLabel nameLabel = new JLabel("—");
    private final JLabel scientificLabel = new JLabel(" ");
    private final JLabel idTag = tag("编号 —");
    private final JLabel familyTag = tag("所属科 —");
    private final JLabel habitatTag = tag("生境 —");
    private final JLabel lengthValue = new JLabel("—");
    private final JLabel idValue = valueLabel();
    private final JLabel familyValue = valueLabel();
    private final JLabel habitatValue = valueLabel();
    private final JLabel lengthDetailValue = valueLabel();
    private final JTextArea notesArea = new JTextArea();
    private final JLabel sourceLabel = new JLabel("未填写");
    private final PhotoPanel photoPanel = new PhotoPanel();
    private final JTextArea commentList = new JTextArea();
    private final JTextField commentInput = Theme.textField(20);
    private final JButton commentButton = Theme.primaryButton("添加批注");
    private final JLabel commentCount = Theme.muted("0 条");
    private final JTabbedPane tabs = new JTabbedPane();

    private Fish fish;

    public FishDetailPanel(FishService service, Runnable onCommentAdded) {
        this.service = service;
        this.onCommentAdded = onCommentAdded;
        setLayout(cards);
        setBackground(Color.WHITE);
        add(buildEmptyState(), "empty");
        add(buildDetail(), "detail");
        cards.show(this, "empty");
    }

    private JPanel buildEmptyState() {
        JPanel panel = new JPanel(new GridLayout(1, 1));
        panel.setBackground(Color.WHITE);
        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        center.setBorder(BorderFactory.createEmptyBorder(100, 40, 40, 40));
        JLabel mark = new JLabel("◌");
        mark.setFont(new Font("Microsoft YaHei UI", Font.PLAIN, 54));
        mark.setForeground(new Color(0xC5D8DC));
        mark.setAlignmentX(CENTER_ALIGNMENT);
        JLabel title = new JLabel("选择一条鱼类查看详情");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.NAVY);
        title.setAlignmentX(CENTER_ALIGNMENT);
        JLabel hint = Theme.muted("点击左侧表格中的任意记录，这里会展示八列资料、照片和批注。");
        hint.setAlignmentX(CENTER_ALIGNMENT);
        center.add(mark);
        center.add(Box.createVerticalStrut(8));
        center.add(title);
        center.add(Box.createVerticalStrut(6));
        center.add(hint);
        panel.add(center);
        return panel;
    }

    private JPanel buildDetail() {
        JPanel detail = new JPanel(new BorderLayout());
        detail.setBackground(Color.WHITE);
        detail.add(buildHeader(), BorderLayout.NORTH);

        tabs.setFont(Theme.FONT_BOLD);
        tabs.setBackground(Color.WHITE);
        tabs.setBorder(BorderFactory.createEmptyBorder(8, 14, 10, 14));
        tabs.addTab("资料", buildProfileTab());
        tabs.addTab("照片", photoPanel);
        tabs.addTab("批注 0", buildCommentTab());
        detail.add(tabs, BorderLayout.CENTER);
        return detail;
    }

    private JPanel buildHeader() {
        JPanel header = new JPanel(new BorderLayout(16, 8));
        header.setBackground(Color.WHITE);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.LINE),
                BorderFactory.createEmptyBorder(18, 20, 14, 20)));

        JPanel names = new JPanel();
        names.setOpaque(false);
        names.setLayout(new BoxLayout(names, BoxLayout.Y_AXIS));
        nameLabel.setFont(new Font("Microsoft YaHei UI", Font.BOLD, 26));
        nameLabel.setForeground(Theme.NAVY);
        scientificLabel.setFont(new Font("Microsoft YaHei UI", Font.ITALIC, 14));
        scientificLabel.setForeground(Theme.MUTED);
        names.add(nameLabel);
        names.add(Box.createVerticalStrut(2));
        names.add(scientificLabel);
        names.add(Box.createVerticalStrut(10));

        JPanel tags = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        tags.setOpaque(false);
        tags.add(idTag);
        tags.add(familyTag);
        tags.add(habitatTag);
        names.add(tags);
        header.add(names, BorderLayout.CENTER);

        JPanel length = new JPanel();
        length.setOpaque(false);
        length.setLayout(new BoxLayout(length, BoxLayout.Y_AXIS));
        JLabel caption = Theme.muted("最大体长");
        caption.setAlignmentX(RIGHT_ALIGNMENT);
        lengthValue.setFont(new Font("Microsoft YaHei UI", Font.BOLD, 26));
        lengthValue.setForeground(Theme.TEAL);
        lengthValue.setAlignmentX(RIGHT_ALIGNMENT);
        length.add(caption);
        length.add(lengthValue);
        header.add(length, BorderLayout.EAST);
        return header;
    }

    private JPanel buildProfileTab() {
        JPanel profile = new JPanel();
        profile.setBackground(Color.WHITE);
        profile.setLayout(new BoxLayout(profile, BoxLayout.Y_AXIS));
        profile.setBorder(BorderFactory.createEmptyBorder(10, 2, 10, 2));

        JPanel grid = new JPanel(new GridLayout(0, 2, 8, 0));
        grid.setOpaque(false);
        grid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 132));
        grid.add(detailItem("档案编号", idValue));
        grid.add(detailItem("所属科", familyValue));
        grid.add(detailItem("主要生境", habitatValue));
        grid.add(detailItem("最大体长", lengthDetailValue));
        profile.add(grid);
        profile.add(Box.createVerticalStrut(8));

        JLabel notesTitle = new JLabel("物种笔记");
        notesTitle.setFont(Theme.FONT_BOLD);
        notesTitle.setForeground(Theme.TEXT);
        notesTitle.setAlignmentX(LEFT_ALIGNMENT);
        profile.add(notesTitle);
        profile.add(Box.createVerticalStrut(4));

        notesArea.setEditable(false);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        notesArea.setFont(Theme.FONT);
        notesArea.setForeground(Theme.TEXT);
        notesArea.setBackground(new Color(0xF8FBFC));
        notesArea.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        notesScroll.setPreferredSize(new Dimension(100, 108));
        notesScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 108));
        notesScroll.setAlignmentX(LEFT_ALIGNMENT);
        profile.add(notesScroll);
        profile.add(Box.createVerticalStrut(10));

        JLabel sourceTitle = new JLabel("来源");
        sourceTitle.setFont(Theme.FONT_BOLD);
        sourceTitle.setForeground(Theme.TEXT);
        sourceTitle.setAlignmentX(LEFT_ALIGNMENT);
        profile.add(sourceTitle);
        profile.add(Box.createVerticalStrut(2));
        sourceLabel.setFont(Theme.FONT_SMALL);
        sourceLabel.setForeground(Theme.TEAL);
        sourceLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        sourceLabel.setAlignmentX(LEFT_ALIGNMENT);
        sourceLabel.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                openSource();
            }
        });
        profile.add(sourceLabel);
        profile.add(Box.createVerticalGlue());
        return profile;
    }

    private JPanel detailItem(String key, JLabel value) {
        JPanel panel = new JPanel(new BorderLayout(8, 0));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xEEF3F5)),
                BorderFactory.createEmptyBorder(8, 4, 8, 4)));
        JLabel keyLabel = Theme.muted(key);
        keyLabel.setPreferredSize(new Dimension(72, 20));
        panel.add(keyLabel, BorderLayout.WEST);
        panel.add(value, BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildCommentTab() {
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.setBackground(Color.WHITE);
        panel.setBorder(BorderFactory.createEmptyBorder(10, 2, 8, 2));

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        JLabel title = new JLabel("逐条批注");
        title.setFont(Theme.FONT_BOLD);
        title.setForeground(Theme.NAVY);
        top.add(title, BorderLayout.WEST);
        top.add(commentCount, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        commentList.setEditable(false);
        commentList.setLineWrap(true);
        commentList.setWrapStyleWord(true);
        commentList.setFont(Theme.FONT);
        commentList.setForeground(Theme.TEXT);
        commentList.setBackground(new Color(0xF8FBFC));
        commentList.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        JScrollPane scroll = new JScrollPane(commentList);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        panel.add(scroll, BorderLayout.CENTER);

        JPanel input = new JPanel(new BorderLayout(8, 0));
        input.setOpaque(false);
        commentInput.setToolTipText("针对当前鱼类写一条批注，最多 1000 字");
        input.add(commentInput, BorderLayout.CENTER);
        commentButton.addActionListener(event -> addComment());
        commentInput.addActionListener(event -> addComment());
        input.add(commentButton, BorderLayout.EAST);
        panel.add(input, BorderLayout.SOUTH);
        return panel;
    }

    public void setFish(Fish fish) {
        this.fish = fish;
        if (fish == null) {
            cards.show(this, "empty");
            return;
        }
        cards.show(this, "detail");
        nameLabel.setText(fish.chineseName());
        scientificLabel.setText(fish.scientificName());
        idTag.setText("编号 " + fish.id());
        familyTag.setText(fish.family());
        habitatTag.setText(fish.habitat());
        lengthValue.setText(fish.lengthValue());
        idValue.setText(fish.id());
        familyValue.setText(fish.family());
        habitatValue.setText(fish.habitat());
        lengthDetailValue.setText(fish.lengthValue());
        notesArea.setText(fish.notes().isBlank() ? "（暂无笔记）" : fish.notes());
        notesArea.setCaretPosition(0);
        if (fish.source().isBlank()) {
            sourceLabel.setText("未填写");
            sourceLabel.setToolTipText(null);
            sourceLabel.setCursor(Cursor.getDefaultCursor());
        } else {
            sourceLabel.setText(Theme.html(fish.source()));
            sourceLabel.setToolTipText("点击打开来源");
            sourceLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }
        photoPanel.setFish(fish);
        refreshComments();
        tabs.setSelectedIndex(0);
    }

    public Fish selectedFish() {
        return fish;
    }

    private void refreshComments() {
        if (fish == null) {
            commentList.setText("");
            commentCount.setText("0 条");
            tabs.setTitleAt(2, "批注 0");
            return;
        }
        List<Comment> comments = service.commentsFor(fish.id());
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < comments.size(); i++) {
            Comment comment = comments.get(i);
            if (i > 0) {
                builder.append("\n");
                builder.append("────────────────────────────\n");
            }
            builder.append(comment.author()).append(" · ").append(comment.role())
                    .append(" · ").append(comment.createdAt()).append("\n");
            builder.append(comment.text()).append("\n");
        }
        if (comments.isEmpty()) {
            builder.append("还没有批注。\n\n可以在这里记录核对结果、数据来源或待办事项，"
                    + "批注会单独保存在 data/comments.csv。");
        }
        commentList.setText(builder.toString());
        commentList.setCaretPosition(0);
        commentCount.setText(comments.size() + " 条");
        tabs.setTitleAt(2, "批注 " + comments.size());
    }

    private void addComment() {
        if (fish == null) {
            return;
        }
        String text = commentInput.getText().trim();
        if (text.isEmpty()) {
            Theme.showInfo(this, "批注为空", "请先输入批注内容。");
            return;
        }
        try {
            service.addComment(fish.id(), text);
            commentInput.setText("");
            refreshComments();
            if (onCommentAdded != null) {
                onCommentAdded.run();
            }
        } catch (IOException ex) {
            Theme.showError(this, "批注保存失败", ex.getMessage());
        }
    }

    private void openSource() {
        if (fish == null || fish.source().isBlank()) {
            return;
        }
        try {
            if (!Desktop.isDesktopSupported()) {
                Theme.showInfo(this, "来源", fish.source());
                return;
            }
            Desktop.getDesktop().browse(URI.create(fish.source()));
        } catch (Exception ex) {
            Theme.showInfo(this, "来源", fish.source() + "\n\n浏览器打开失败：" + ex.getMessage());
        }
    }

    private static JLabel tag(String text) {
        JLabel label = new JLabel(text);
        label.setFont(Theme.FONT_SMALL);
        label.setForeground(Theme.TEAL);
        label.setOpaque(true);
        label.setBackground(Theme.TEAL_LIGHT);
        label.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
        return label;
    }

    private static JLabel valueLabel() {
        JLabel label = new JLabel("—");
        label.setFont(Theme.FONT);
        label.setForeground(Theme.TEXT);
        return label;
    }
}
