package com.oceanfish.ui;

import com.oceanfish.model.Fish;

import javax.swing.table.AbstractTableModel;
import java.util.ArrayList;
import java.util.List;

public final class FishTableModel extends AbstractTableModel {
    private static final long serialVersionUID = 1L;
    private static final String[] COLUMNS = {
            "编号", "中文名", "学名", "所属科", "主要生境", "最大体长(cm)"
    };

    private List<Fish> rows = new ArrayList<>();

    @Override
    public int getRowCount() {
        return rows.size();
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS[column];
    }

    @Override
    public Class<?> getColumnClass(int columnIndex) {
        return String.class;
    }

    @Override
    public boolean isCellEditable(int rowIndex, int columnIndex) {
        return false;
    }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
        Fish fish = rows.get(rowIndex);
        return switch (columnIndex) {
            case 0 -> fish.id();
            case 1 -> fish.chineseName();
            case 2 -> fish.scientificName();
            case 3 -> fish.family();
            case 4 -> fish.habitat();
            case 5 -> fish.lengthValue();
            default -> "";
        };
    }

    public void setRows(List<Fish> fish) {
        rows = new ArrayList<>(fish);
        fireTableDataChanged();
    }

    public Fish get(int row) {
        if (row < 0 || row >= rows.size()) {
            return null;
        }
        return rows.get(row);
    }

    public List<Fish> rows() {
        return List.copyOf(rows);
    }

    public int indexOf(String id) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).id().equalsIgnoreCase(id)) {
                return i;
            }
        }
        return -1;
    }
}
