package com.oceanfish.ui;

import com.fishscience.auth.Role;
import com.fishscience.service.ChatMessage;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 在线聊天页只展示服务器推送的新消息；连接后没有历史回放接口。
 */
public final class RemoteChatPanel extends JPanel {
    private static final long serialVersionUID = 1L;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final StringBuilder transcript = new StringBuilder(
            "<html><body style='font-family:Microsoft YaHei UI;font-size:11pt;color:#20303C'>");
    private final JTextPane messagesPane = new JTextPane();
    private final JTextArea inputArea = new JTextArea(2, 20);
    private final JButton sendButton = Theme.primaryButton("发送消息");
    private Runnable onSend;
    private boolean submitting;
    private boolean ready;

    public RemoteChatPanel() {
        setLayout(new BorderLayout(0, 10));
        setBackground(Theme.PANEL);
        setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        JLabel title = new JLabel("小组聊天");
        title.setFont(Theme.FONT_BOLD);
        title.setForeground(Theme.NAVY);
        add(title, BorderLayout.NORTH);

        messagesPane.setEditable(false);
        messagesPane.setContentType("text/html");
        messagesPane.setFont(Theme.FONT);
        messagesPane.setBackground(Color.WHITE);
        messagesPane.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        render();
        JScrollPane messagesScroll = new JScrollPane(messagesPane);
        messagesScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        add(messagesScroll, BorderLayout.CENTER);

        JPanel input = new JPanel(new BorderLayout(8, 6));
        input.setOpaque(false);
        inputArea.setFont(Theme.FONT);
        inputArea.setLineWrap(true);
        inputArea.setWrapStyleWord(true);
        inputArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        inputArea.setToolTipText("Ctrl+Enter 发送消息");
        inputArea.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent event) {
                if (event.isControlDown() && event.getKeyCode() == KeyEvent.VK_ENTER) {
                    event.consume();
                    triggerSend();
                }
            }
        });
        JScrollPane inputScroll = new JScrollPane(inputArea);
        inputScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        inputScroll.setPreferredSize(new Dimension(0, 62));
        input.add(inputScroll, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        sendButton.addActionListener(event -> triggerSend());
        actions.add(sendButton);
        input.add(actions, BorderLayout.SOUTH);
        add(input, BorderLayout.SOUTH);
        setReady(false);
    }

    private void triggerSend() {
        if (ready && !submitting && onSend != null) {
            onSend.run();
        }
    }

    public void setOnSend(Runnable handler) {
        this.onSend = handler;
    }

    public void setReady(boolean ready) {
        this.ready = ready;
        syncControls();
    }

    public void setSubmitting(boolean submitting) {
        this.submitting = submitting;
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

    public void clear(String systemMessage) {
        transcript.setLength(0);
        transcript.append("<html><body style='font-family:Microsoft YaHei UI;font-size:11pt;color:#20303C'>");
        if (systemMessage != null && !systemMessage.isBlank()) {
            appendSystem(systemMessage);
            return;
        }
        render();
    }

    public void appendSystem(String message) {
        transcript.append("<div style='margin-bottom:8px;color:#6B7C88'><i>")
                .append(escape(message)).append("</i></div>");
        render();
    }

    public void appendMessage(ChatMessage message) {
        transcript.append("<div style='margin-bottom:10px'>")
                .append("<b style='color:").append(roleColor(message.role())).append("'>")
                .append(escape(message.displayName())).append("</b>")
                .append(" <span style='color:#6B7C88'>").append(escape(roleLabel(message.role())))
                .append(" · ").append(escape(displayTime(message.createdAt()))).append("</span><br>")
                .append(escape(message.text()).replace("\n", "<br>"))
                .append("</div>");
        render();
    }

    private void render() {
        messagesPane.setText(transcript + "</body></html>");
        SwingUtilities.invokeLater(() -> messagesPane.setCaretPosition(messagesPane.getDocument().getLength()));
    }

    private static String roleLabel(Role role) {
        if (role == null) {
            return "成员";
        }
        return switch (role) {
            case ADMIN -> "管理员";
            case EDITOR -> "编辑员";
            case VIEWER -> "访客";
        };
    }

    private static String roleColor(Role role) {
        if (role == null) {
            return "#15324B";
        }
        return switch (role) {
            case ADMIN -> "#0A545C";
            case EDITOR -> "#15324B";
            case VIEWER -> "#6B7C88";
        };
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
