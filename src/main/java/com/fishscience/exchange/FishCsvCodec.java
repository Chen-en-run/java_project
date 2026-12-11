package com.fishscience.exchange;

import com.fishscience.model.Fish;
import com.fishscience.persistence.RepositoryState;
import com.oceanfish.data.CsvUtil;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 标准八列交换格式；精确小数直接编解码，不能经过 Swing 的 Double 模型。 */
public final class FishCsvCodec {
    private static final List<String> HEADER = List.of(
            "编号", "中文名", "学名", "所属科", "主要生境", "最大体长(cm)", "物种笔记", "来源");

    private FishCsvCodec() {
    }

    public static String encode(List<Fish> fishes) throws IOException {
        try {
            List<Fish> validated = new RepositoryState(0, fishes, List.of(), List.of()).fishes();
            StringBuilder csv = new StringBuilder(CsvUtil.toLine(HEADER)).append('\n');
            for (Fish fish : validated) {
                csv.append(CsvUtil.toLine(List.of(fish.getId(), fish.getNameCn(), fish.getScientificName(),
                        fish.getFamily(), fish.getHabitat(), fish.getMaxLengthCm() == null ? ""
                                : fish.getMaxLengthCm().toString(), fish.getDescription(), fish.getSourceRef())))
                        .append('\n');
            }
            return csv.toString();
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new IOException("Invalid fish data for CSV: " + exception.getMessage(), exception);
        }
    }

    /** 在通用解析前限制每条逻辑记录，引用中的换行和逗号不计入行列上限。 */
    private static void checkShape(String text) {
        int columns = 1;
        int records = 0;
        boolean quoted = false;
        boolean touched = false;
        for (int index = 0; index < text.length(); index++) {
            char value = text.charAt(index);
            if (value == '"') {
                touched = true;
                if (quoted && index + 1 < text.length() && text.charAt(index + 1) == '"') { index++; }
                else { quoted = !quoted; }
            } else if (!quoted && (value == '\r' || value == '\n')) {
                if (touched && (++records > 100_000 || columns != HEADER.size())) {
                    throw new IllegalArgumentException("CSV record count or column limit exceeded");
                }
                columns = 1;
                touched = false;
                if (value == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') { index++; }
            } else {
                touched = true;
                if (!quoted && value == ',' && ++columns > HEADER.size()) {
                    throw new IllegalArgumentException("CSV row has more than eight columns");
                }
            }
        }
        if (touched && (++records > 100_000 || columns != HEADER.size())) {
            throw new IllegalArgumentException("CSV record count or column limit exceeded");
        }
    }
    public static List<Fish> decode(String csv) throws IOException {
        try {
            if (csv == null) {
                throw new IllegalArgumentException("CSV must not be null");
            }
            String text = csv.startsWith("\uFEFF") ? csv.substring(1) : csv;
            checkShape(text);
            List<List<String>> rows = CsvUtil.parse(text);
            if (rows.isEmpty() || !rows.get(0).equals(HEADER)) {
                throw new IllegalArgumentException("CSV header must contain the standard eight columns");
            }
            List<Fish> fishes = new ArrayList<>();
            for (int index = 1; index < rows.size(); index++) {
                List<String> row = rows.get(index);
                try {
                    if (row.size() != HEADER.size()) {
                        throw new IllegalArgumentException("expected eight columns, found " + row.size());
                    }
                    String length = row.get(5).trim();
                    if (length.length() > 1024) {
                        throw new IllegalArgumentException("length number exceeds 1024 characters");
                    }
                    BigDecimal value = length.isEmpty() || length.equals("未知") || length.equals("-")
                            ? null : new BigDecimal(length);
                    fishes.add(new Fish(row.get(0), row.get(1), row.get(2), row.get(3), row.get(4),
                            value, row.get(7), row.get(6)));
                } catch (IllegalArgumentException | NullPointerException exception) {
                    throw new IllegalArgumentException("CSV record " + (index + 1) + ": "
                            + exception.getMessage(), exception);
                }
            }
            return new RepositoryState(0, fishes, List.of(), List.of()).fishes();
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new IOException("Invalid fish CSV: " + exception.getMessage(), exception);
        }
    }
}