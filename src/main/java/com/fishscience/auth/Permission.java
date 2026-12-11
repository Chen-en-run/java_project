package com.fishscience.auth;

public enum Permission {
    READ, COMMENT, CHAT, EDIT, IMPORT, BACKUP, RESTORE, VIEW_LOGS;

    public boolean permits(Role role) {
        java.util.Objects.requireNonNull(role, "role");
        return switch (this) {
            case READ, COMMENT, CHAT -> true;
            case EDIT, IMPORT, BACKUP -> role == Role.EDITOR || role == Role.ADMIN;
            case RESTORE, VIEW_LOGS -> role == Role.ADMIN;
        };
    }
}