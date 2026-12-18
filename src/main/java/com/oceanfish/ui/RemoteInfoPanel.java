package com.oceanfish.ui;

import com.oceanfish.model.Fish;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;

/**
 * 正式后端资料的只读档案页。操作入口都在列表侧，这里只展示服务器返回的数据。
 */
public final class RemoteInfoPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final String EMPTY_CARD = "empty";

    private final CardLayout cards = new CardLayout();
    private final JLabel emptyLabel = new JLabel("连接服务器后，点击左侧一条资料查看详情", JLabel.CENTER);
    private final JLabel nameLabel = new JLabel(" ");
    private final JLabel scientificLabel = new JLabel(" ");
    private final JLabel tagsLabel = new JLabel(" ");
    private final JLabel lengthLabel = new JLabel("—");
    private final JLabel idValue = new JLabel("—");
    private final JLabel familyValue = new JLabel("—");
    private final JLabel habitatValue = new JLabel("—");
    private final JLabel lengthValue = new JLabel("—");
    private final JTextArea notesArea = new JTextArea();
    private final JLabel sourceLabel = new JLabel("—");

    public RemoteInfoPanel() {
        setLayout(cards);
        setBackground(Theme.PANEL);

        emptyLabel.setFont(Theme.FONT);
        emptyLabel.setForeground(Theme.MUTED);
        add(emptyLabel, EMPTY_CARD);
        add(buildContent(), "content");
        cards.show(this, EMPTY_CARD);
    }

    private JPanel buildContent() {
        JPanel content = new JPanel(new BorderLayout(0, 12));
        content.setBackground(Theme.PANEL);
        content.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        JPanel names = new JPanel();
        names.setOpaque(false);
        names.setLayout(new javax.swing.BoxLayout(names, javax.swing.BoxLayout.Y_AXIS));
        nameLabel.setFont(Theme.FONT_DISPLAY);
        nameLabel.setForeground(Theme.NAVY);
        scientificLabel.setFont(Theme.FONT_ITALIC_SMALL);
        scientificLabel.setForeground(Theme.MUTED);
        names.add(nameLabel);
        names.add(scientificLabel);
        tagsLabel.setFont(Theme.FONT_SMALL_BOLD);
        tagsLabel.setForeground(Theme.TEAL);
        tagsLabel.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        names.add(tagsLabel);
        header.add(names, BorderLayout.CENTER);

        JPanel length = new JPanel();
        length.setOpaque(false);
        length.setLayout(new javax.swing.BoxLayout(length, javax.swing.BoxLayout.Y_AXIS));
        JLabel caption = Theme.muted("最大体长");
        caption.setAlignmentX(RIGHT_ALIGNMENT);
        lengthLabel.setFont(Theme.FONT_STAT);
        lengthLabel.setForeground(Theme.TEAL);
        lengthLabel.setAlignmentX(RIGHT_ALIGNMENT);
        length.add(caption);
        length.add(lengthLabel);
        header.add(length, BorderLayout.EAST);
        content.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new javax.swing.BoxLayout(body, javax.swing.BoxLayout.Y_AXIS));

        JPanel profile = new JPanel(new GridLayout(2, 4, 8, 8));
        profile.setOpaque(false);
        profile.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.LINE), BorderFactory.createEmptyBorder(12, 14, 12, 14)));
        addProfile(profile, "档案编号", idValue);
        addProfile(profile, "所属科", familyValue);
        addProfile(profile, "主要生境", habitatValue);
        addProfile(profile, "最大体长", lengthValue);
        body.add(profile);
        body.add(javax.swing.Box.createVerticalStrut(12));

        JLabel notesTitle = new JLabel("物种笔记");
        notesTitle.setFont(Theme.FONT_BOLD);
        notesTitle.setForeground(Theme.NAVY);
        notesTitle.setAlignmentX(LEFT_ALIGNMENT);
        body.add(notesTitle);
        notesArea.setEditable(false);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        notesArea.setFont(Theme.FONT);
        notesArea.setForeground(Theme.TEXT);
        notesArea.setBackground(Color.WHITE);
        notesArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        notesScroll.setAlignmentX(LEFT_ALIGNMENT);
        body.add(notesScroll);
        body.add(javax.swing.Box.createVerticalStrut(10));

        JLabel sourceTitle = new JLabel("资料来源");
        sourceTitle.setFont(Theme.FONT_BOLD);
        sourceTitle.setForeground(Theme.NAVY);
        sourceTitle.setAlignmentX(LEFT_ALIGNMENT);
        body.add(sourceTitle);
        sourceLabel.setFont(Theme.FONT_SMALL);
        sourceLabel.setForeground(Theme.TEAL_DARK);
        sourceLabel.setAlignmentX(LEFT_ALIGNMENT);
        sourceLabel.setBorder(BorderFactory.createEmptyBorder(5, 2, 0, 0));
        body.add(sourceLabel);

        content.add(body, BorderLayout.CENTER);
        return content;
    }

    private static void addProfile(JPanel panel, String caption, JLabel value) {
        JPanel cell = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        cell.setOpaque(false);
        JLabel label = Theme.muted(caption);
        label.setPreferredSize(new java.awt.Dimension(72, 20));
        value.setFont(Theme.FONT_BOLD);
        value.setForeground(Theme.TEXT);
        cell.add(label);
        cell.add(value);
        panel.add(cell);
    }

    public void setFish(Fish fish) {
        nameLabel.setText(fish.chineseName());
        scientificLabel.setText(Theme.html(fish.scientificName()));
        tagsLabel.setText("编号 " + fish.id() + "  ·  " + fish.family() + "  ·  " + fish.habitat());
        lengthLabel.setText(fish.maxLengthCm() == null ? "未知" : fish.lengthValue());
        idValue.setText(fish.id());
        familyValue.setText(fish.family());
        habitatValue.setText(fish.habitat());
        lengthValue.setText(fish.maxLengthCm() == null ? "未知" : fish.lengthValue());
        notesArea.setText(fish.notes().isBlank() ? "（暂无笔记）" : fish.notes());
        notesArea.setCaretPosition(0);
        String source = fish.source();
        sourceLabel.setText(Theme.html(source == null || source.isBlank() ? "（暂无来源）" : source));
        cards.show(this, "content");
    }

    public void clear(String message) {
        if (message != null) {
            emptyLabel.setText(message);
        }
        cards.show(this, EMPTY_CARD);
    }

    public void clear() {
        clear("连接服务器后，点击左侧一条资料查看详情");
    }
}
