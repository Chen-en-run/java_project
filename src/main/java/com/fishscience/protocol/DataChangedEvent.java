package com.fishscience.protocol;

import java.util.Set;

/** revision 是全局事务版本；空 fishId 表示整份资料或只有版本发生变化。 */
public record DataChangedEvent(long revision, String operation, String fishId) {
    private static final Set<String> OPERATIONS = Set.of("CREATE", "UPDATE", "DELETE", "IMPORT", "COMMENT", "BACKUP", "RESTORE");
    public DataChangedEvent {
        if (revision < 0 || !OPERATIONS.contains(operation) || fishId == null
                || (!fishId.isEmpty() && !fishId.matches("[A-Za-z0-9_-]{1,20}"))) {
            throw new IllegalArgumentException("Invalid data change event");
        }
        boolean wholeDataset = operation.equals("IMPORT") || operation.equals("RESTORE") || operation.equals("BACKUP");
        if (wholeDataset != fishId.isEmpty()) {
            throw new IllegalArgumentException("Invalid data change scope");
        }
    }
}