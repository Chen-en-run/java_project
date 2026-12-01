package com.oceanfish.model;

/**
 * 角色与权限。前端演示使用三种角色，权限判断集中在枚举里，避免界面到处写 if。
 */
public enum Role {
    ADMIN("管理员", true, true, true, true, true),
    EDITOR("编辑员", true, true, true, false, false),
    VIEWER("访客", false, false, false, false, false);

    private final String label;
    private final boolean editData;
    private final boolean deleteData;
    private final boolean backup;
    private final boolean restore;
    private final boolean viewLogs;

    Role(String label, boolean editData, boolean deleteData, boolean backup, boolean restore, boolean viewLogs) {
        this.label = label;
        this.editData = editData;
        this.deleteData = deleteData;
        this.backup = backup;
        this.restore = restore;
        this.viewLogs = viewLogs;
    }

    public String label() {
        return label;
    }

    public boolean canEditData() {
        return editData;
    }

    public boolean canDeleteData() {
        return deleteData;
    }

    public boolean canBackup() {
        return backup;
    }

    public boolean canRestore() {
        return restore;
    }

    public boolean canViewLogs() {
        return viewLogs;
    }

    @Override
    public String toString() {
        return label;
    }
}
