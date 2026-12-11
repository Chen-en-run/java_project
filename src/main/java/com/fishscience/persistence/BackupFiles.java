package com.fishscience.persistence;

import java.io.IOException;
import java.nio.file.Path;

/** 复用状态 XML 编码；文件路径只属于存储实现，不向客户端开放。 */
public final class BackupFiles {
    private BackupFiles() {
    }

    public static void write(Path path, RepositoryState backup) throws IOException {
        requireBackup(backup);
        StateXml.write(path, backup);
    }

    public static RepositoryState read(Path path) throws IOException {
        RepositoryState backup = StateXml.read(path);
        requireBackup(backup);
        return backup;
    }

    private static void requireBackup(RepositoryState backup) throws IOException {
        if (backup == null || backup.revision() != 0 || !backup.auditEntries().isEmpty()) {
            throw new IOException("Backup must contain business data only, with revision zero and no audit history");
        }
    }
}