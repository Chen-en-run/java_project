package com.oceanfish.ui;

import com.fishscience.persistence.StoredComment;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 共享资料的批注页，只负责展示与收集输入；提交由父面板控制。
 */
public final class RemoteCommentsPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final String EMPTY = "选择一条鱼类资料后查看批注";

    private final JTextPane commentsPane = new JTextPane();
    private final JLabel titleLabel = new JLabel(EMPTY);
    private final JTextArea inputArea = new JTextArea(2, 20);
    private final JButton sendButton = Theme.primaryButton("发送批注");
    private boolean submitting;
    private boolean ready;

    public RemoteCommentsPanel() {
        setLayout(new BorderLayout(0, 10));
        setBackground(Theme.PANEL);
        setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        titleLabel.setFont(Theme.FONT_BOLD);
        titleLabel.setForeground(Theme.NAVY);
        add(titleLabel, BorderLayout.NORTH);

        commentsPane.setEditable(false);
        commentsPane.setContentType("text/html");
        commentsPane.setFont(Theme.FONT);
        commentsPane.setBackground(Color.WHITE);
        commentsPane.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        JScrollPane commentsScroll = new JScrollPane(commentsPane);
        commentsScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        add(commentsScroll, BorderLayout.CENTER);

        JPanel input = new JPanel(new BorderLayout(8, 6));
        input.setOpaque(false);
        inputArea.setFont(Theme.FONT);
        inputArea.setLineWrap(true);
        inputArea.setWrapStyleWord(true);
        inputArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        JScrollPane inputScroll = new JScrollPane(inputArea);
        inputScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        inputScroll.setPreferredSize(new Dimension(0, 62));
        input.add(inputScroll, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        sendButton.addActionListener(event -> {
            if (onSubmit != null) {
                onSubmit.run();
            }
        });
        actions.add(sendButton);
        input.add(actions, BorderLayout.SOUTH);
        add(input, BorderLayout.SOUTH);
        setReady(false);
    }

    private Runnable onSubmit;

    public void setOnSubmit(Runnable handler) {
        this.onSubmit = handler;
    }

    public void setTitle(String title) {
        titleLabel.setText(title);
    }

    public void setComments(String fishName, List<StoredComment> comments) {
        if (comments == null || comments.isEmpty()) {
            commentsPane.setText("<html><body style='font-family:Microsoft YaHei UI;font-size:11pt;color:#6B7C88'>"
                    + "“" + escape(fishName) + "”还没有批注。</body></html>");
            return;
        }
        StringBuilder html = new StringBuilder("<html><body style='font-family:Microsoft YaHei UI;font-size:11pt;"
                + "color:#20303C'>");
        for (StoredComment comment : comments) {
            html.append("<div style='margin-bottom:12px'>")
                    .append("<b style='color:#15324B'>").append(escape(comment.author())).append("</b>")
                    .append(" <span style='color:#6B7C88'>").append(escape(comment.role())).append(" · ")
                    .append(escape(displayTime(comment.createdAt()))).append("</span><br>")
                    .append(escape(comment.text()).replace("\n", "<br>"))
                    .append("</div>");
        }
        html.append("</body></html>");
        commentsPane.setText(html.toString());
        commentsPane.setCaretPosition(0);
    }

    public void clear(String message) {
        titleLabel.setText(message);
        commentsPane.setText("");
    }

    public void setMessage(String message) {
        commentsPane.setText("<html><body style='font-family:Microsoft YaHei UI;font-size:11pt;color:#6B7C88'>"
                + escape(message) + "</body></html>");
        commentsPane.setCaretPosition(0);
    }

    public void setReady(boolean ready) {
        this.ready = ready;
        syncControls();
    }

    public void setSubmitting(boolean submitting) {
        this.submitting = submitting;
        sendButton.setText(submitting ? "提交中…" : "发送批注");
        syncControls();
    }

    private void syncControls() {
        boolean enabled = ready && !submitting;
        inputArea.setEnabled(enabled);
        sendButton.setEnabled(enabled);
    }

    public String getInputText() {
        return inputArea.getText().trim();
    }

    public void clearInput() {
        inputArea.setText("");
    }

    public void focusInput() {
        inputArea.requestFocusInWindow();
    }

    private static String displayTime(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        try {
            return TIME.format(Instant.parse(value));
        } catch (RuntimeException ex) {
            return value;
        }
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
