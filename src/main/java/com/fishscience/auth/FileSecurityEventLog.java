package com.fishscience.auth;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/** 单实例安全日志文件；服务端通过授权的业务入口读取，不回滚至业务备份。 */
public final class FileSecurityEventLog implements SecurityEventSink {
    private static final String HEADER = "FISHSCIENCE-SECURITY/1";
    private final Path path;

    public FileSecurityEventLog(Path path) {
        this.path = Objects.requireNonNull(path, "path").toAbsolutePath().normalize();
    }

    public synchronized List<SecurityEvent> read() throws IOException {
        try {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) {
                throw new IOException("Security log must be a regular file");
            }
        } catch (NoSuchFileException ex) {
            return List.of();
        }
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !lines.get(0).equals(HEADER)) {
            throw new IOException("Invalid security log header");
        }
        List<SecurityEvent> events = new ArrayList<>();
        try {
            for (int index = 1; index < lines.size(); index++) {
                String[] fields = lines.get(index).split("\\t", -1);
                if (fields.length != 4) {
                    throw new IllegalArgumentException("Invalid security log record");
                }
                events.add(new SecurityEvent(decode(fields[0]), decode(fields[1]), decode(fields[2]), decode(fields[3])));
            }
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid security log content", ex);
        }
        return List.copyOf(events);
    }

    @Override
    public synchronized void append(SecurityEvent event) throws IOException {
        Objects.requireNonNull(event, "event");
        List<SecurityEvent> updated = new ArrayList<>(read());
        updated.add(event);
        StringBuilder text = new StringBuilder(HEADER).append('\n');
        for (SecurityEvent item : updated) {
            text.append(encode(item.time())).append('\t').append(encode(item.username())).append('\t')
                    .append(encode(item.action())).append('\t').append(encode(item.outcome())).append('\n');
        }
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), ".security-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(text.toString());
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ex) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
    }

    private static String encode(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Base64.getDecoder().decode(value))).toString();
        } catch (CharacterCodingException ex) {
            throw new IOException("Invalid UTF-8 in security log", ex);
        }
    }
}