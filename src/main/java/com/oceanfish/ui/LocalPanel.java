package com.oceanfish.ui;

import com.oceanfish.model.Fish;
import com.oceanfish.model.User;
import com.oceanfish.service.FishQueries;
import com.oceanfish.service.FishService;
import com.oceanfish.service.ValidationException;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Collator;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * 本地资料页：左侧表格定位、右侧详情、顶部组合查询与排序、底部文件操作。
 */
public final class LocalPanel extends JPanel {
    private static final String ALL_FAMILY = "全部科";
    private static final String ALL_HABITAT = "全部生境";
    private static final String[] SORT_KEYS = {
            "编号", "中文名", "学名", "所属科", "主要生境", "最大体长"
    };
    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final FishService service;
    private final User user;
    private final Runnable onChanged;
    private final FishTableModel tableModel = new FishTableModel();
    private final JTable table = new JTable(tableModel);
    private final FishDetailPanel detailPanel;
    private final JTextField searchField = Theme.textField(22);
    private final JComboBox<String> familyFilter = Theme.comboBox(new String[]{ALL_FAMILY});
    private final JComboBox<String> habitatFilter = Theme.comboBox(new String[]{ALL_HABITAT});
    private final JComboBox<String> sortBox = Theme.comboBox(SORT_KEYS);
    private final JComboBox<String> orderBox = Theme.comboBox(new String[]{"升序", "降序"});
    private final JLabel resultLabel = Theme.muted("共 0 条");
    private final JLabel tableCount = Theme.muted("0 条");
    private final JButton addButton = Theme.secondaryButton("新增资料");
    private final JButton editButton = Theme.secondaryButton("修改");
    private final JButton deleteButton = Theme.dangerButton("删除");
    private final JButton compareButton = Theme.secondaryButton("两鱼对比");
    private final JButton exportButton = Theme.ghostButton("导出当前结果");

    private boolean updatingFilters;
    private final Timer searchTimer;

    public LocalPanel(FishService service, User user, Runnable onChanged) {
        this.service = service;
        this.user = user;
        this.onChanged = onChanged;
        this.detailPanel = new FishDetailPanel(service, this::notifyChanged);
        this.searchTimer = new Timer(260, event -> applyFilters());
        searchTimer.setRepeats(false);
        setLayout(new BorderLayout(0, 12));
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(18, 20, 18, 20));
        buildUi();
        installListeners();
        refreshAll();
    }

    private void buildUi() {
        JPanel top = new JPanel(new BorderLayout(0, 12));
        top.setOpaque(false);
        top.add(buildFilterCard(), BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                buildTableCard(), buildDetailCard());
        split.setDividerLocation(0.59);
        split.setResizeWeight(0.59);
        split.setDividerSize(10);
        split.setBorder(null);
        split.setOpaque(false);
        split.setContinuousLayout(true);
        add(split, BorderLayout.CENTER);
    }

    private JPanel buildFilterCard() {
        JPanel card = Theme.card();
        card.setLayout(new BorderLayout(0, 10));

        JPanel titleRow = new JPanel(new BorderLayout());
        titleRow.setOpaque(false);
        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new javax.swing.BoxLayout(titles, javax.swing.BoxLayout.Y_AXIS));
        JLabel title = new JLabel("物种资料库");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.NAVY);
        titles.add(title);
        titles.add(Theme.muted("标准八列本地资料 · 点击表格行查看右侧完整详情"));
        titleRow.add(titles, BorderLayout.WEST);
        titleRow.add(resultLabel, BorderLayout.EAST);
        card.add(titleRow, BorderLayout.NORTH);

        JPanel filterRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        filterRow.setOpaque(false);
        filterRow.add(Theme.muted("搜索"));
        searchField.setPreferredSize(new Dimension(260, 34));
        searchField.setToolTipText("搜索编号、中文名、学名、科、生境、笔记或来源；按回车立即查询");
        filterRow.add(searchField);
        filterRow.add(Theme.muted("所属科"));
        familyFilter.setPreferredSize(new Dimension(116, 34));
        filterRow.add(familyFilter);
        filterRow.add(Theme.muted("生境"));
        habitatFilter.setPreferredSize(new Dimension(104, 34));
        filterRow.add(habitatFilter);
        JButton query = Theme.primaryButton("查询");
        query.addActionListener(event -> applyFilters());
        filterRow.add(query);
        JButton reset = Theme.secondaryButton("重置");
        reset.addActionListener(event -> resetFilters());
        filterRow.add(reset);

        JPanel sortRow = new JPanel(new BorderLayout());
        sortRow.setOpaque(false);
        JPanel sortLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        sortLeft.setOpaque(false);
        sortLeft.add(Theme.muted("排序"));
        sortBox.setPreferredSize(new Dimension(110, 34));
        sortLeft.add(sortBox);
        orderBox.setPreferredSize(new Dimension(80, 34));
        sortLeft.add(orderBox);
        JButton apply = Theme.secondaryButton("应用排序");
        apply.addActionListener(event -> applyFilters());
        sortLeft.add(apply);
        sortLeft.add(Theme.muted("体长按数值排序，未知值始终置后"));
        sortRow.add(sortLeft, BorderLayout.WEST);
        JLabel hint = Theme.muted("快捷键 Ctrl+F 搜索 · Ctrl+S 保存");
        sortRow.add(hint, BorderLayout.EAST);

        JPanel rows = new JPanel();
        rows.setOpaque(false);
        rows.setLayout(new javax.swing.BoxLayout(rows, javax.swing.BoxLayout.Y_AXIS));
        filterRow.setAlignmentX(LEFT_ALIGNMENT);
        sortRow.setAlignmentX(LEFT_ALIGNMENT);
        rows.add(filterRow);
        rows.add(javax.swing.Box.createVerticalStrut(8));
        rows.add(sortRow);
        card.add(rows, BorderLayout.CENTER);
        return card;
    }

    private JPanel buildTableCard() {
        JPanel card = Theme.card();
        card.setLayout(new BorderLayout(0, 10));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JLabel title = new JLabel("物种名录");
        title.setFont(Theme.FONT_BOLD);
        title.setForeground(Theme.NAVY);
        header.add(title, BorderLayout.WEST);
        header.add(tableCount, BorderLayout.EAST);
        card.add(header, BorderLayout.NORTH);

        Theme.styleTable(table);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.getColumnModel().getColumn(0).setPreferredWidth(68);
        table.getColumnModel().getColumn(1).setPreferredWidth(86);
        table.getColumnModel().getColumn(2).setPreferredWidth(165);
        table.getColumnModel().getColumn(3).setPreferredWidth(76);
        table.getColumnModel().getColumn(4).setPreferredWidth(68);
        table.getColumnModel().getColumn(5).setPreferredWidth(92);
        table.setToolTipText("单击查看详情；双击编辑；Ctrl/Shift 多选两条后点击“两鱼对比”");
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.LINE));
        card.add(scroll, BorderLayout.CENTER);

        JPanel footer = new JPanel(new BorderLayout(8, 0));
        footer.setOpaque(false);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        actions.setOpaque(false);
        addButton.addActionListener(event -> addFish());
        editButton.addActionListener(event -> editSelected());
        deleteButton.addActionListener(event -> deleteSelected());
        compareButton.addActionListener(event -> compareSelected());
        exportButton.addActionListener(event -> exportCurrent());
        actions.add(addButton);
        actions.add(editButton);
        actions.add(deleteButton);
        actions.add(exportButton);
        actions.add(compareButton);
        footer.add(actions, BorderLayout.WEST);
        JLabel hint = Theme.muted("双击行编辑");
        footer.add(hint, BorderLayout.EAST);
        card.add(footer, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildDetailCard() {
        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(Color.WHITE);
        card.setBorder(BorderFactory.createLineBorder(Theme.LINE, 1, true));
        card.add(detailPanel, BorderLayout.CENTER);
        return card;
    }

    private void installListeners() {
        searchField.addActionListener(event -> applyFilters());
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                if (!updatingFilters) {
                    searchTimer.restart();
                }
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                if (!updatingFilters) {
                    searchTimer.restart();
                }
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                // plain text field 不产生 changedUpdate
            }
        });
        familyFilter.addActionListener(event -> {
            if (!updatingFilters) {
                applyFilters();
            }
        });
        habitatFilter.addActionListener(event -> {
            if (!updatingFilters) {
                applyFilters();
            }
        });
        sortBox.addActionListener(event -> {
            if (!updatingFilters) {
                applyFilters();
            }
        });
        orderBox.addActionListener(event -> {
            if (!updatingFilters) {
                applyFilters();
            }
        });

        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                syncDetailFromSelection();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && table.rowAtPoint(event.getPoint()) >= 0) {
                    if (user.role().canEditData()) {
                        editSelected();
                    }
                }
            }
        });
        table.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "delete-fish");
        table.getActionMap().put("delete-fish", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                deleteSelected();
            }
        });
        table.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "edit-fish");
        table.getActionMap().put("edit-fish", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                if (user.role().canEditData()) {
                    editSelected();
                }
            }
        });
    }

    /**
     * 重新读取筛选选项并刷新表格，保留尽量合理的当前选中项。
     */
    public void refreshAll() {
        String selectedId = selectedFish() == null ? null : selectedFish().id();
        refreshFilterOptions();
        applyFilters(selectedId);
        if (service.isDirty()) {
            notifyChanged();
        }
    }

    private void refreshFilterOptions() {
        String family = String.valueOf(familyFilter.getSelectedItem());
        String habitat = String.valueOf(habitatFilter.getSelectedItem());
        TreeSet<String> families = new TreeSet<>(Collator.getInstance(Locale.CHINA)::compare);
        TreeSet<String> habitats = new TreeSet<>(Collator.getInstance(Locale.CHINA)::compare);
        for (Fish fish : service.fish()) {
            families.add(fish.family());
            habitats.add(fish.habitat());
        }
        updatingFilters = true;
        try {
            familyFilter.removeAllItems();
            familyFilter.addItem(ALL_FAMILY);
            families.forEach(familyFilter::addItem);
            familyFilter.setSelectedItem(families.contains(family) ? family : ALL_FAMILY);

            habitatFilter.removeAllItems();
            habitatFilter.addItem(ALL_HABITAT);
            habitats.forEach(habitatFilter::addItem);
            habitatFilter.setSelectedItem(habitats.contains(habitat) ? habitat : ALL_HABITAT);
        } finally {
            updatingFilters = false;
        }
    }

    private void applyFilters() {
        applyFilters(selectedFish() == null ? null : selectedFish().id());
    }

    private void applyFilters(String preferredId) {
        String family = filterValue(familyFilter.getSelectedItem());
        String habitat = filterValue(habitatFilter.getSelectedItem());
        List<Fish> filtered = FishQueries.filter(service.fish(), searchField.getText(), family, habitat);
        String sortKey = String.valueOf(sortBox.getSelectedItem());
        boolean descending = "降序".equals(String.valueOf(orderBox.getSelectedItem()));
        List<Fish> rows = FishQueries.sorted(filtered, sortKey, descending);
        tableModel.setRows(rows);
        resultLabel.setText("显示 " + rows.size() + " / " + service.fish().size() + " 条");
        tableCount.setText(rows.size() + " 条记录");
        updateActionStates();
        if (preferredId != null) {
            selectRow(preferredId);
        }
        if (table.getSelectedRow() < 0 && !rows.isEmpty()) {
            table.setRowSelectionInterval(0, 0);
        }
        syncDetailFromSelection();
        notifyChanged();
    }

    private static String filterValue(Object value) {
        String text = value == null ? "" : value.toString();
        if (text.startsWith("全部")) {
            return "";
        }
        return text;
    }

    private void selectRow(String id) {
        int index = tableModel.indexOf(id);
        if (index >= 0) {
            table.setRowSelectionInterval(index, index);
            table.scrollRectToVisible(table.getCellRect(index, 0, true));
        }
    }

    private void syncDetailFromSelection() {
        Fish fish = selectedFish();
        detailPanel.setFish(fish);
        updateActionStates();
    }

    private void updateActionStates() {
        boolean canEdit = user.role().canEditData();
        boolean canDelete = user.role().canDeleteData();
        addButton.setEnabled(canEdit);
        editButton.setEnabled(canEdit);
        deleteButton.setEnabled(canDelete);
        exportButton.setEnabled(tableModel.getRowCount() > 0);
        compareButton.setEnabled(tableModel.getRowCount() >= 2);
        addButton.setToolTipText(canEdit ? "新增一条资料" : "当前角色没有新增权限");
        editButton.setToolTipText(canEdit ? "修改选中资料" : "当前角色没有修改权限");
        deleteButton.setToolTipText(canDelete ? "删除选中资料（会二次确认）" : "当前角色没有删除权限");
    }

    private void resetFilters() {
        updatingFilters = true;
        try {
            searchField.setText("");
            familyFilter.setSelectedIndex(familyFilter.getItemCount() > 0 ? 0 : -1);
            habitatFilter.setSelectedIndex(habitatFilter.getItemCount() > 0 ? 0 : -1);
            sortBox.setSelectedItem("编号");
            orderBox.setSelectedItem("升序");
        } finally {
            updatingFilters = false;
        }
        applyFilters();
    }

    private void notifyChanged() {
        if (onChanged != null) {
            onChanged.run();
        }
    }

    private Window window() {
        return SwingUtilities.getWindowAncestor(this);
    }

    private boolean confirmDiscardIfDirty() {
        if (!service.isDirty()) {
            return true;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "当前资料有未保存的修改。\n是否先保存再继续？",
                "未保存的修改", JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice == JOptionPane.CANCEL_OPTION || choice == JOptionPane.CLOSED_OPTION) {
            return false;
        }
        if (choice == JOptionPane.YES_OPTION) {
            return saveInternal();
        }
        return true;
    }

    public void newFile() {
        if (!user.role().canEditData()) {
            Theme.showError(this, "权限不足", "当前角色只能查看资料，不能新建工作区。");
            return;
        }
        if (!confirmDiscardIfDirty()) {
            return;
        }
        service.newFile();
        refreshAll();
        detailPanel.setFish(null);
        notifyChanged();
    }

    public void openFile() {
        if (!confirmDiscardIfDirty()) {
            return;
        }
        JFileChooser chooser = csvChooser("打开鱼类资料（标准八列 CSV）", service.homeDirectory());
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path target = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
        try {
            service.open(target);
            refreshAll();
            detailPanel.setFish(null);
            Theme.showInfo(this, "打开成功", "已读取 " + service.fish().size() + " 条资料：\n" + target);
        } catch (IOException | IllegalArgumentException ex) {
            Theme.showError(this, "打开失败", ex.getMessage());
        }
    }

    public void save() {
        saveInternal();
    }

    private boolean saveInternal() {
        if (!user.role().canEditData()) {
            Theme.showError(this, "权限不足", "当前角色没有保存修改的权限。");
            return false;
        }
        Path current = service.path();
        if (current == null) {
            return saveAsInternal();
        }
        try {
            service.save(current);
            refreshAll();
            notifyChanged();
            return true;
        } catch (IOException ex) {
            Theme.showError(this, "保存失败", ex.getMessage());
            return false;
        }
    }

    public void saveAs() {
        if (!user.role().canEditData()) {
            Theme.showError(this, "权限不足", "当前角色没有保存修改的权限。");
            return;
        }
        saveAsInternal();
    }

    private boolean saveAsInternal() {
        JFileChooser chooser = csvChooser("另存为（完整工作数据）", service.homeDirectory());
        chooser.setSelectedFile(new java.io.File(defaultFileName()));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return false;
        }
        Path target = ensureCsv(chooser.getSelectedFile().toPath());
        if (Files.exists(target) && !Theme.confirm(this, "确认覆盖",
                "文件已存在，是否覆盖？\n" + target)) {
            return false;
        }
        try {
            service.save(target);
            refreshAll();
            notifyChanged();
            return true;
        } catch (IOException ex) {
            Theme.showError(this, "保存失败", ex.getMessage());
            return false;
        }
    }

    public void backup() {
        if (!user.role().canBackup()) {
            Theme.showError(this, "权限不足", "当前角色没有备份权限。");
            return;
        }
        try {
            Path target = service.backup();
            Theme.showInfo(this, "备份完成", "已备份 " + service.fish().size()
                    + " 条资料：\n" + target);
            notifyChanged();
        } catch (IOException ex) {
            Theme.showError(this, "备份失败", ex.getMessage());
        }
    }

    public void restore() {
        if (!user.role().canRestore()) {
            Theme.showError(this, "权限不足", "恢复备份需要管理员权限。");
            return;
        }
        Path start = Files.isDirectory(service.backupDirectory())
                ? service.backupDirectory() : service.homeDirectory();
        JFileChooser chooser = csvChooser("选择要恢复的备份", start);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path backup = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
        if (!Theme.confirm(this, "确认恢复",
                "恢复会用备份内容替换当前工作数据。\n恢复前会自动备份当前资料。\n\n" + backup)) {
            return;
        }
        try {
            Path safety = service.restore(backup);
            refreshAll();
            detailPanel.setFish(null);
            Theme.showInfo(this, "恢复完成", "已从备份恢复 " + service.fish().size()
                    + " 条资料。\n恢复前自动备份：\n" + safety);
        } catch (IOException | IllegalArgumentException ex) {
            Theme.showError(this, "恢复失败", ex.getMessage());
        }
    }

    public void exportCurrent() {
        List<Fish> rows = tableModel.rows();
        if (rows.isEmpty()) {
            Theme.showInfo(this, "没有可导出的记录", "当前筛选结果为空，请调整查询条件。");
            return;
        }
        JFileChooser chooser = csvChooser("导出当前显示结果", service.homeDirectory());
        chooser.setSelectedFile(new java.io.File("当前查询结果-" + LocalDateTime.now().format(FILE_TIME) + ".csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path target = ensureCsv(chooser.getSelectedFile().toPath());
        Path current = service.path();
        if (current != null && current.toAbsolutePath().normalize().equals(target)) {
            Theme.showError(this, "不能覆盖当前文件",
                    "导出结果不能覆盖当前正在编辑的文件，请换一个文件名。");
            return;
        }
        if (Files.exists(target) && !Theme.confirm(this, "确认覆盖",
                "文件已存在，是否覆盖？\n" + target)) {
            return;
        }
        try {
            service.export(target, rows);
            Theme.showInfo(this, "导出完成", "已导出当前显示的 " + rows.size()
                    + " 条资料：\n" + target);
        } catch (IOException ex) {
            Theme.showError(this, "导出失败", ex.getMessage());
        }
    }

    public void addFish() {
        if (!user.role().canEditData()) {
            Theme.showError(this, "权限不足", "当前角色没有新增资料的权限。");
            return;
        }
        FishFormDialog dialog = new FishFormDialog(window(), null, service.fish());
        Fish draft = dialog.showDialog();
        if (draft == null) {
            return;
        }
        try {
            service.add(draft);
            refreshAll();
            if (tableModel.indexOf(draft.id()) < 0) {
                Theme.showInfo(this, "新增成功", "资料已新增，但当前筛选条件没有显示它。\n"
                        + "可点击“重置”查看全部资料。");
            } else {
                selectRow(draft.id());
            }
        } catch (ValidationException ex) {
            Theme.showError(this, "新增失败", ex.getMessage());
        }
    }

    public void editSelected() {
        if (!user.role().canEditData()) {
            Theme.showError(this, "权限不足", "当前角色没有修改资料的权限。");
            return;
        }
        if (table.getSelectedRowCount() != 1) {
            Theme.showInfo(this, "请选择一条资料", "修改前请只选中一条记录。");
            return;
        }
        Fish selected = selectedFish();
        if (selected == null) {
            return;
        }
        FishFormDialog dialog = new FishFormDialog(window(), selected, service.fish());
        Fish draft = dialog.showDialog();
        if (draft == null) {
            return;
        }
        try {
            service.update(selected.id(), draft);
            refreshAll();
            selectRow(selected.id());
        } catch (ValidationException ex) {
            Theme.showError(this, "修改失败", ex.getMessage());
        }
    }

    public void deleteSelected() {
        if (!user.role().canDeleteData()) {
            Theme.showError(this, "权限不足", "当前角色没有删除资料的权限。");
            return;
        }
        if (table.getSelectedRowCount() != 1) {
            Theme.showInfo(this, "请选择一条资料", "删除前请只选中一条记录。");
            return;
        }
        Fish selected = selectedFish();
        if (selected == null) {
            return;
        }
        if (!Theme.confirm(this, "确认删除",
                "确定删除这条资料吗？\n\n" + selected.id() + " · " + selected.chineseName()
                        + "\n\n删除后可通过“备份/恢复”找回。")) {
            return;
        }
        service.delete(selected.id());
        refreshAll();
        detailPanel.setFish(null);
    }

    public void compareSelected() {
        int[] selectedRows = table.getSelectedRows();
        if (selectedRows.length != 2) {
            Theme.showInfo(this, "请选择两条资料",
                    "按住 Ctrl 或 Shift 在表格中选择两条鱼，再点击“两鱼对比”。");
            return;
        }
        Fish first = tableModel.get(selectedRows[0]);
        Fish second = tableModel.get(selectedRows[1]);
        if (first == null || second == null) {
            return;
        }
        CompareDialog.show(window(), first, second);
    }

    public void focusSearch() {
        searchField.requestFocusInWindow();
        searchField.selectAll();
    }

    public ViewStatus viewStatus() {
        return new ViewStatus(tableModel.getRowCount(), service.fish().size(),
                service.path(), service.isDirty());
    }

    private Fish selectedFish() {
        int row = table.getSelectedRow();
        if (row < 0) {
            // 多选时 getSelectedRow 可能返回 -1？取 lead 选择
            row = table.getSelectionModel().getLeadSelectionIndex();
        }
        return tableModel.get(row);
    }

    private JFileChooser csvChooser(String title, Path start) {
        JFileChooser chooser = new JFileChooser();
        if (start != null && Files.isDirectory(start)) {
            chooser.setCurrentDirectory(start.toFile());
        } else {
            chooser.setCurrentDirectory(service.homeDirectory().toFile());
        }
        chooser.setDialogTitle(title);
        chooser.setFileFilter(new FileNameExtensionFilter("CSV 文件 (*.csv)", "csv"));
        return chooser;
    }

    private static Path ensureCsv(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        if (absolute.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            return absolute;
        }
        return absolute.resolveSibling(absolute.getFileName() + ".csv");
    }

    private String defaultFileName() {
        if (service.path() != null) {
            return service.path().getFileName().toString();
        }
        return "fish.csv";
    }

    /**
     * 供主窗口状态栏读取。
     */
    public record ViewStatus(int visible, int total, Path path, boolean dirty) {
    }
}
