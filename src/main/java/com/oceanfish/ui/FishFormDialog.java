package com.oceanfish.ui;

import com.oceanfish.model.Fish;
import com.oceanfish.service.FishValidator;
import com.oceanfish.service.ValidationException;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * 新增/修改共用表单。保存前同时做格式校验和唯一性校验。
 */
public final class FishFormDialog extends JDialog {
    private static final long serialVersionUID = 1L;

    @FunctionalInterface
    public interface RemoteSubmitter {
        CompletableFuture<Void> submit(Fish draft);
    }

    private final Fish existing;
    private final List<Fish> allFish;
    private final RemoteSubmitter remoteSubmitter;
    private final JTextField idField = Theme.textField(18);
    private final JTextField chineseField = Theme.textField(18);
    private final JTextField scientificField = Theme.textField(18);
    private final JComboBox<String> familyBox;
    private final JComboBox<String> habitatBox;
    private final JTextField lengthField = Theme.textField(12);
    private final JTextArea notesArea = new JTextArea(4, 30);
    private final JTextField sourceField = Theme.textField(18);
    private final JLabel errorLabel = new JLabel(" ");
    private JButton saveButton;
    private JButton cancelButton;
    private boolean submitting;
    private Fish result;

    public FishFormDialog(Window owner, Fish existing, List<Fish> allFish) {
        this(owner, existing, allFish, null);
    }

    public FishFormDialog(Window owner, Fish existing, List<Fish> allFish, RemoteSubmitter remoteSubmitter) {
        super(owner, existing == null ? "新增鱼类资料" : "修改鱼类资料",
                ModalityType.APPLICATION_MODAL);
        this.existing = existing;
        this.allFish = List.copyOf(allFish);
        this.remoteSubmitter = remoteSubmitter;
        this.familyBox = Theme.comboBox(distinct(Fish::family, "石首鱼科"));
        this.habitatBox = Theme.comboBox(distinct(Fish::habitat, "近岸"));
        buildUi();
        fillValues();
        pack();
        setSize(700, 650);
        setMinimumSize(new Dimension(640, 600));
        setLocationRelativeTo(owner);
    }

    private String[] distinct(Function<Fish, String> getter, String fallback) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (Fish fish : allFish) {
            String value = getter.apply(fish);
            if (!value.isBlank()) {
                values.add(value);
            }
        }
        if (values.isEmpty()) {
            values.add(fallback);
        }
        return values.toArray(String[]::new);
    }

    private void buildUi() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Theme.BG);
        root.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JLabel title = new JLabel(existing == null ? "录入一条新的鱼类资料" : "编辑 " + existing.id() + " 的资料");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.NAVY);
        header.add(title, BorderLayout.WEST);
        header.add(Theme.muted("带 * 为必填项；修改时编号保持不变"), BorderLayout.SOUTH);
        root.add(header, BorderLayout.NORTH);

        JPanel form = Theme.card();
        form.setLayout(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(5, 4, 5, 8);
        gbc.anchor = GridBagConstraints.WEST;
        gbc.fill = GridBagConstraints.HORIZONTAL;

        familyBox.setEditable(true);
        habitatBox.setEditable(true);
        familyBox.setPreferredSize(new Dimension(260, 34));
        habitatBox.setPreferredSize(new Dimension(260, 34));

        notesArea.setFont(Theme.FONT);
        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        notesArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        JScrollPane notesScroll = new JScrollPane(notesArea);
        notesScroll.setPreferredSize(new Dimension(420, 92));
        notesScroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));

        int row = 0;
        addRow(form, gbc, row++, "编号 *", idField, null);
        addRow(form, gbc, row++, "中文名 *", chineseField, null);
        addRow(form, gbc, row++, "学名 *", scientificField, null);
        addRow(form, gbc, row++, "所属科 *", familyBox, null);
        addRow(form, gbc, row++, "主要生境 *", habitatBox, null);
        addRow(form, gbc, row++, "最大体长(cm)", lengthField, "留空或填写“未知”表示暂无数据");
        addRow(form, gbc, row++, "物种笔记", notesScroll, "建议填写分布、习性等 2–4 句话");
        addRow(form, gbc, row++, "来源", sourceField, "http/https 网址，可留空");

        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.gridwidth = 2;
        gbc.weighty = 1;
        gbc.fill = GridBagConstraints.BOTH;
        form.add(new JLabel(), gbc);

        root.add(form, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout());
        footer.setOpaque(false);
        errorLabel.setForeground(Theme.DANGER);
        errorLabel.setFont(Theme.FONT_SMALL);
        footer.add(errorLabel, BorderLayout.WEST);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        cancelButton = Theme.secondaryButton("取消");
        cancelButton.addActionListener(event -> {
            if (!submitting) {
                dispose();
            }
        });
        saveButton = Theme.primaryButton(existing == null ? "保存资料" : "保存修改");
        saveButton.addActionListener(this::save);
        buttons.add(cancelButton);
        buttons.add(saveButton);
        footer.add(buttons, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        setContentPane(root);
        getRootPane().setDefaultButton(saveButton);
        getRootPane().registerKeyboardAction(event -> {
                    if (!submitting) {
                        dispose();
                    }
                },
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                if (!submitting) {
                    dispose();
                }
            }
        });
    }

    private void addRow(JPanel form, GridBagConstraints gbc, int row, String label,
                        java.awt.Component field, String hint) {
        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.gridwidth = 1;
        gbc.weightx = 0;
        gbc.weighty = 0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        JLabel name = new JLabel(label);
        name.setFont(Theme.FONT_BOLD);
        name.setForeground(Theme.TEXT);
        form.add(name, gbc);

        JPanel wrapper = new JPanel();
        wrapper.setOpaque(false);
        wrapper.setLayout(new javax.swing.BoxLayout(wrapper, javax.swing.BoxLayout.Y_AXIS));
        wrapper.add(field);
        if (hint != null) {
            JLabel tip = Theme.muted(hint);
            tip.setBorder(BorderFactory.createEmptyBorder(3, 2, 0, 0));
            wrapper.add(tip);
        }
        gbc.gridx = 1;
        gbc.weightx = 1;
        form.add(wrapper, gbc);
    }

    private void fillValues() {
        if (existing == null) {
            idField.setText(FishValidator.nextId(allFish));
            lengthField.setToolTipText("可填写数字，例如 80；未知请留空");
            return;
        }
        idField.setText(existing.id());
        idField.setEditable(false);
        idField.setBackground(new Color(0xF0F4F5));
        idField.setToolTipText("修改记录时保持唯一编号");
        chineseField.setText(existing.chineseName());
        scientificField.setText(existing.scientificName());
        familyBox.setSelectedItem(existing.family());
        habitatBox.setSelectedItem(existing.habitat());
        lengthField.setText(existing.lengthValue());
        notesArea.setText(existing.notes());
        sourceField.setText(existing.source());
    }

    private void save(ActionEvent event) {
        errorLabel.setText(" ");
        Double length = null;
        String rawLength = lengthField.getText().trim();
        if (!rawLength.isEmpty() && !"未知".equals(rawLength) && !"—".equals(rawLength)) {
            String normalized = rawLength.replace("cm", "").replace("CM", "").replace("厘米", "").trim();
            try {
                length = Double.parseDouble(normalized);
            } catch (NumberFormatException ex) {
                showError("体长必须是数字，或留空表示未知");
                lengthField.requestFocusInWindow();
                return;
            }
        }

        Fish draft;
        try {
            draft = new Fish(
                    idField.getText(),
                    chineseField.getText(),
                    scientificField.getText(),
                    editableValue(familyBox),
                    editableValue(habitatBox),
                    length,
                    notesArea.getText(),
                    sourceField.getText()
            );
        } catch (IllegalArgumentException ex) {
            showError(ex.getMessage());
            return;
        }

        try {
            FishValidator.validate(allFish, draft, existing == null ? null : existing.id());
        } catch (ValidationException ex) {
            showError(ex.getMessage());
            return;
        }

        if (remoteSubmitter == null) {
            result = draft;
            dispose();
            return;
        }

        setSubmitting(true);
        errorLabel.setForeground(Theme.MUTED);
        errorLabel.setText("正在提交到服务器…");
        remoteSubmitter.submit(draft).whenComplete((ignored, error) ->
                SwingUtilities.invokeLater(() -> finishRemoteSave(draft, error)));
    }

    private void finishRemoteSave(Fish draft, Throwable error) {
        if (!isDisplayable()) {
            return;
        }
        if (error != null) {
            setSubmitting(false);
            errorLabel.setForeground(Theme.DANGER);
            showError(BackendErrors.message(error));
            return;
        }
        result = draft;
        dispose();
    }

    private void setSubmitting(boolean value) {
        submitting = value;
        idField.setEnabled(!value);
        chineseField.setEnabled(!value);
        scientificField.setEnabled(!value);
        familyBox.setEnabled(!value);
        habitatBox.setEnabled(!value);
        lengthField.setEnabled(!value);
        notesArea.setEnabled(!value);
        sourceField.setEnabled(!value);
        saveButton.setEnabled(!value);
        saveButton.setText(value ? "正在提交…" : (existing == null ? "保存资料" : "保存修改"));
        cancelButton.setEnabled(!value);
    }

    private static String editableValue(JComboBox<String> box) {
        Object value = box.isEditable() ? box.getEditor().getItem() : box.getSelectedItem();
        if (value == null) {
            return "";
        }
        String text = value.toString().trim();
        return "null".equals(text) ? "" : text;
    }

    private void showError(String message) {
        errorLabel.setText(Theme.html(message));
        errorLabel.setToolTipText(message);
        SwingUtilities.invokeLater(() -> {
            if (getWidth() > 0) {
                pack();
                setSize(Math.max(640, getWidth()), Math.max(600, getHeight()));
            }
        });
    }

    public Fish showDialog() {
        setVisible(true);
        return result;
    }
}
