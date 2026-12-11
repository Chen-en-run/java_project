package com.fishscience.persistence;

import com.fishscience.repository.FishFileRepository;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 文件实现：提交成功表示完整状态已原子替换，随后才发布内存快照。
 * 数据库扩展准备：此类的锁、XML 和文件替换属于存储实现；业务只依赖 StateRepository。
 */
public final class FileStateRepository implements StateRepository {
    private final Path directory;
    private final FileChannel lockChannel;
    private final FileLock processLock;
    private final StateFileWriter fileWriter;
    private final ReentrantReadWriteLock stateLock = new ReentrantReadWriteLock();
    private RepositoryState state;
    private boolean closed;

    @FunctionalInterface
    interface StateFileWriter {
        void write(Path target, RepositoryState next) throws IOException;
    }

    public static FileStateRepository open(Path directory) throws IOException {
        return open(directory, () -> FishFileRepository.loadDefault().findAll());
    }

    public static FileStateRepository open(Path directory, InitialDataLoader loader) throws IOException {
        return open(directory, loader, FileStateRepository::writeAtomic);
    }

    // 包内可注入失败写入器，验证持久化失败时事务不会发布；不暴露给业务层。
    static FileStateRepository open(Path directory, InitialDataLoader loader, StateFileWriter writer)
            throws IOException {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(writer, "writer");
        Path absolute = directory.toAbsolutePath().normalize();
        Files.createDirectories(absolute);
        FileChannel channel = FileChannel.open(absolute.resolve("state.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock processLock = null;
        try {
            try {
                processLock = channel.tryLock();
            } catch (OverlappingFileLockException ex) {
                throw new IOException("Storage directory is already in use: " + absolute, ex);
            }
            if (processLock == null) {
                throw new IOException("Storage directory is already in use: " + absolute);
            }
            Path statePath = absolute.resolve("state.xml");
            boolean present;
            try {
                BasicFileAttributes attributes = Files.readAttributes(statePath, BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);
                if (!attributes.isRegularFile()) {
                    throw new IOException("State path must be a regular file: " + statePath);
                }
                present = true;
            } catch (NoSuchFileException ex) {
                present = false;
            }
            RepositoryState loaded;
            if (present) {
                loaded = StateXml.read(statePath);
            } else {
                loaded = new RepositoryState(0, loader.load(), List.of(), List.of());
                writer.write(statePath, loaded);
            }
            return new FileStateRepository(absolute, channel, processLock, writer, loaded);
        } catch (IOException | RuntimeException ex) {
            try {
                if (processLock != null) {
                    processLock.release();
                }
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            try {
                channel.close();
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            if (ex instanceof IOException io) {
                throw io;
            }
            throw new IOException("Could not initialize state in " + absolute + ": " + ex.getMessage(), ex);
        }
    }

    private FileStateRepository(Path directory, FileChannel channel, FileLock processLock,
                                StateFileWriter writer, RepositoryState state) {
        this.directory = directory;
        this.lockChannel = channel;
        this.processLock = processLock;
        this.fileWriter = writer;
        this.state = state;
    }

    @Override
    public RepositoryState snapshot() throws IOException {
        stateLock.readLock().lock();
        try {
            ensureOpen();
            return state;
        } finally {
            stateLock.readLock().unlock();
        }
    }

    @Override
    public RepositoryState commit(long expectedRevision, RepositoryState candidate) throws IOException {
        stateLock.writeLock().lock();
        try {
            ensureOpen();
            if (expectedRevision != state.revision()) {
                throw new RevisionConflictException(expectedRevision, state.revision());
            }
            Objects.requireNonNull(candidate, "candidate");
            if (candidate.revision() != expectedRevision) {
                throw new IllegalArgumentException("candidate revision must equal expectedRevision");
            }
            if (expectedRevision == Long.MAX_VALUE) {
                throw new IOException("Revision limit reached");
            }
            RepositoryState next = new RepositoryState(expectedRevision + 1, candidate.fishes(),
                    candidate.comments(), candidate.auditEntries());
            fileWriter.write(directory.resolve("state.xml"), next);
            state = next;
            return next;
        } finally {
            stateLock.writeLock().unlock();
        }
    }

    static void writeAtomic(Path target, RepositoryState next) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), ".state-", ".tmp");
        try {
            StateXml.write(temporary, next);
            try (FileChannel file = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                file.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ex) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Repository is closed");
        }
    }

    @Override
    public void close() throws IOException {
        stateLock.writeLock().lock();
        try {
            if (!closed) {
                closed = true;
                try {
                    processLock.release();
                } finally {
                    lockChannel.close();
                }
            }
        } finally {
            stateLock.writeLock().unlock();
        }
    }
}
