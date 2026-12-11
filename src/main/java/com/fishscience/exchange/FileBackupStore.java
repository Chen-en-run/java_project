package com.fishscience.exchange;

import com.fishscience.persistence.BackupFiles;
import com.fishscience.persistence.RepositoryState;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** 服务端受控目录中的不可变业务备份，调用者只使用标识，不能指定文件路径。 */
public final class FileBackupStore implements BackupStore {
    private static final Pattern ID = Pattern.compile("backup-[a-f0-9]{32}\\.xml");
    private final Path directory;

    public FileBackupStore(Path directory) throws IOException {
        this.directory = Objects.requireNonNull(directory, "directory").toAbsolutePath().normalize();
        rejectLinkedAncestors(this.directory);
        Files.createDirectories(this.directory);
        checkDirectory();
    }

    @Override
    public synchronized String create(BackupData data) throws IOException {
        Objects.requireNonNull(data, "data");
        checkDirectory();
        String id;
        Path target;
        do {
            id = "backup-" + UUID.randomUUID().toString().replace("-", "") + ".xml";
            target = directory.resolve(id);
        } while (Files.exists(target, LinkOption.NOFOLLOW_LINKS));
        Path temporary = Files.createTempFile(directory, ".backup-", ".tmp");
        try {
            BackupFiles.write(temporary, new RepositoryState(0, data.fishes(), data.comments(), List.of()));
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            checkDirectory();
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Backup identifier already exists: " + id);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            return id;
        } catch (IOException | RuntimeException exception) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                exception.addSuppressed(cleanup);
            }
            throw exception;
        }
    }

    @Override
    public synchronized BackupData load(String id) throws IOException {
        checkDirectory();
        Path path = resolve(id);
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile()) {
            throw new IOException("Backup must be a regular file: " + id);
        }
        RepositoryState backup = BackupFiles.read(path);
        return new BackupData(backup.fishes(), backup.comments());
    }

    @Override
    public synchronized List<String> list() throws IOException {
        checkDirectory();
        List<String> ids = new ArrayList<>();
        try (var paths = Files.list(directory)) {
            for (Path path : paths.toList()) {
                String id = path.getFileName().toString();
                if (ID.matcher(id).matches()) {
                    BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                    if (!attributes.isRegularFile()) {
                        throw new IOException("Backup must be a regular file: " + id);
                    }
                    ids.add(id);
                }
            }
        }
        ids.sort(String::compareTo);
        return List.copyOf(ids);
    }

    private Path resolve(String id) throws IOException {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IOException("Invalid backup id");
        }
        Path resolved = directory.resolve(id).normalize();
        if (!resolved.getParent().equals(directory)) {
            throw new IOException("Backup id escapes storage directory");
        }
        return resolved;
    }

    private void checkDirectory() throws IOException {
        rejectLinkedAncestors(directory);
        BasicFileAttributes attributes = Files.readAttributes(directory, BasicFileAttributes.class,
                LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isDirectory() || !directory.toRealPath().equals(directory)) {
            throw new IOException("Backup directory must be a real directory without redirected ancestors");
        }
    }

    private static void rejectLinkedAncestors(Path path) throws IOException {
        for (Path part = path; part != null; part = part.getParent()) {
            if (Files.isSymbolicLink(part)) {
                throw new IOException("Backup paths must not contain symbolic links: " + part);
            }
        }
    }
}