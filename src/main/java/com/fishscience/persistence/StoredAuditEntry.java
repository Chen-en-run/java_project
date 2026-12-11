package com.fishscience.persistence;

public record StoredAuditEntry(String time, String user, String action, String detail) {
    public StoredAuditEntry {
        StateValidation.required(time, "audit.time");
        StateValidation.required(user, "audit.user");
        StateValidation.required(action, "audit.action");
        StateValidation.text(detail, "audit.detail");
    }
}
