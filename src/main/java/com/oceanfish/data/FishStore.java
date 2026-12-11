package com.oceanfish.data;

import com.oceanfish.model.Fish;
import com.oceanfish.service.FishValidator;
import com.oceanfish.service.ValidationException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** 本地工作文件的 UTF-8 CSV 存储；与服务器初始竖线文件分开。 */
public final class FishStore {
    private static final List<String> HEADER = List.of(
            "编号", "中文名", "学名", "所属科", "主要生境", "最大体长(cm)", "物种笔记", "来源");

    private FishStore() {
    }

    public static List<Fish> load(Path path) throws IOException {
        return fromCsv(Files.readString(path, StandardCharsets.UTF_8));
    }

    public static void save(Path path, List<Fish> fish) throws IOException {
        final String csv;
        try {
            csv = toCsv(fish);
        } catch (IllegalArgumentException exception) {
            throw new IOException("鱼类数据无效：" + exception.getMessage(), exception);
        }
        AtomicFiles.write(path, csv);
    }

    public static String toCsv(List<Fish> fish) {
        Objects.requireNonNull(fish, "fish");
        StringBuilder csv = new StringBuilder(CsvUtil.toLine(HEADER)).append('\n');
        Set<String> ids = new HashSet<>();
        for (Fish item : fish) {
            validate(item, ids);
            csv.append(CsvUtil.toLine(List.of(item.id(), item.chineseName(), item.scientificName(),
                    item.family(), item.habitat(), item.maxLengthCm() == null ? "" : item.maxLengthCm().toString(),
                    item.notes(), item.source()))).append('\n');
        }
        return csv.toString();
    }

    public static List<Fish> fromCsv(String csv) throws IOException {
        try {
            String text = csv.startsWith("\uFEFF") ? csv.substring(1) : csv;
            List<List<String>> rows = CsvUtil.parse(text);
            if (rows.isEmpty() || !rows.get(0).equals(HEADER)) {
                throw new IllegalArgumentException("CSV 表头必须为标准八列");
            }
            List<Fish> result = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            for (int index = 1; index < rows.size(); index++) {
                List<String> row = rows.get(index);
                try {
                    if (row.size() != HEADER.size()) {
                        throw new IllegalArgumentException("预期 8 列，实际 " + row.size());
                    }
                    String length = row.get(5).trim();
                    Double maximum = length.isEmpty() || length.equals("未知") || length.equals("-")
                            ? null : Double.valueOf(length);
                    Fish item = new Fish(row.get(0), row.get(1), row.get(2), row.get(3), row.get(4),
                            maximum, row.get(6), row.get(7));
                    validate(item, ids);
                    result.add(item);
                } catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException("CSV 记录 " + (index + 1) + "："
                            + exception.getMessage(), exception);
                }
            }
            return List.copyOf(result);
        } catch (IllegalArgumentException exception) {
            throw new IOException("鱼类 CSV 解析失败：" + exception.getMessage(), exception);
        }
    }

    private static void validate(Fish item, Set<String> ids) {
        Objects.requireNonNull(item, "fish item");
        if (item.maxLengthCm() != null && !Double.isFinite(item.maxLengthCm())) {
            throw new IllegalArgumentException("最大体长必须为有限数值");
        }
        if (!ids.add(item.id().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("编号重复：" + item.id());
        }
        try {
            FishValidator.validate(List.of(), item, null);
        } catch (ValidationException exception) {
            throw new IllegalArgumentException(String.join("；", exception.errors()), exception);
        }
    }
}
