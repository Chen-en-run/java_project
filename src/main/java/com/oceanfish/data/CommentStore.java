package com.oceanfish.data;

import com.oceanfish.model.Comment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 批注独立持久化；空数据文件保留表头。 */
public final class CommentStore {
    private static final List<String> HEADER = List.of("id", "fishId", "author", "role", "createdAt", "text");
    private final Path path;

    public CommentStore(Path path) {
        this.path = path;
    }

    public List<Comment> load() throws IOException {
        if (!Files.exists(path)) {
            return List.of();
        }
        try {
            String csv = Files.readString(path, StandardCharsets.UTF_8);
            List<List<String>> rows = CsvUtil.parse(csv.startsWith("\uFEFF") ? csv.substring(1) : csv);
            if (rows.isEmpty() || !rows.get(0).equals(HEADER)) {
                throw new IllegalArgumentException("批注表头不匹配");
            }
            List<Comment> result = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            for (int index = 1; index < rows.size(); index++) {
                List<String> row = rows.get(index);
                if (row.size() != HEADER.size() || row.stream().anyMatch(String::isBlank)) {
                    throw new IllegalArgumentException("无效的批注记录 " + (index + 1));
                }
                Comment comment = new Comment(row.get(0), row.get(1), row.get(2), row.get(3), row.get(4), row.get(5));
                if (!ids.add(comment.id())) {
                    throw new IllegalArgumentException("重复的批注记录 " + (index + 1));
                }
                result.add(comment);
            }
            return List.copyOf(result);
        } catch (IllegalArgumentException exception) {
            throw new IOException("批注 CSV 解析失败：" + exception.getMessage(), exception);
        }
    }

    public void save(List<Comment> comments) throws IOException {
        StringBuilder csv = new StringBuilder(CsvUtil.toLine(HEADER)).append('\n');
        Set<String> ids = new HashSet<>();
        for (Comment comment : comments) {
            List<String> fields = List.of(comment.id(), comment.fishId(), comment.author(), comment.role(),
                    comment.createdAt(), comment.text());
            if (fields.stream().anyMatch(String::isBlank) || !ids.add(comment.id())) {
                throw new IOException("批注字段不能为空，编号不能重复");
            }
            csv.append(CsvUtil.toLine(fields)).append('\n');
        }
        AtomicFiles.write(path, csv.toString());
    }
}
