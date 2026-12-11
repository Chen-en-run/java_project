package com.oceanfish.data;

import com.oceanfish.model.AuditEntry;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 本地审计；现有调用接口无 checked 异常，IO 失败使用 UncheckedIOException 明确报告。 */
public final class AuditLog {
    private static final List<String> HEADER = List.of("time", "user", "action", "detail");
    private final Path path;
    private List<AuditEntry> entries;

    public AuditLog(Path path) {
        this.path = path;
        try {
            this.entries = load();
        } catch (IOException exception) {
            throw new UncheckedIOException("读取审计日志失败：" + path, exception);
        }
    }

    public synchronized List<AuditEntry> entries() {
        return List.copyOf(entries);
    }

    public synchronized void add(AuditEntry entry) {
        Objects.requireNonNull(entry, "entry");
        List<AuditEntry> updated = new ArrayList<>(entries);
        updated.add(entry);
        StringBuilder csv = new StringBuilder(CsvUtil.toLine(HEADER)).append('\n');
        for (AuditEntry item : updated) {
            csv.append(CsvUtil.toLine(List.of(item.time(), item.user(), item.action(), item.detail()))).append('\n');
        }
        try {
            AtomicFiles.write(path, csv.toString());
            entries = List.copyOf(updated);
        } catch (IOException exception) {
            throw new UncheckedIOException("保存审计日志失败：" + path, exception);
        }
    }

    private List<AuditEntry> load() throws IOException {
        if (!Files.exists(path)) {
            return List.of();
        }
        try {
            String csv = Files.readString(path, StandardCharsets.UTF_8);
            List<List<String>> rows = CsvUtil.parse(csv.startsWith("\uFEFF") ? csv.substring(1) : csv);
            if (rows.isEmpty() || !rows.get(0).equals(HEADER)) {
                throw new IllegalArgumentException("审计表头不匹配");
            }
            List<AuditEntry> result = new ArrayList<>();
            for (int index = 1; index < rows.size(); index++) {
                List<String> row = rows.get(index);
                if (row.size() != HEADER.size()) {
                    throw new IllegalArgumentException("审计记录 " + (index + 1) + " 列数错误");
                }
                result.add(new AuditEntry(row.get(0), row.get(1), row.get(2), row.get(3)));
            }
            return List.copyOf(result);
        } catch (IllegalArgumentException exception) {
            throw new IOException("审计 CSV 解析失败：" + exception.getMessage(), exception);
        }
    }
}
