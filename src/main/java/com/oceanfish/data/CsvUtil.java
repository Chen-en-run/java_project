package com.oceanfish.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** CSV 编解码；支持引号、逗号和字段内换行，拒绝不完整的引号。 */
public final class CsvUtil {
    private CsvUtil() {
    }

    public static String toLine(List<String> values) {
        Objects.requireNonNull(values, "values");
        List<String> escaped = new ArrayList<>();
        for (String value : values) {
            String text = value == null ? "" : value;
            if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0
                    || text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) {
                text = "\"" + text.replace("\"", "\"\"") + "\"";
            }
            escaped.add(text);
        }
        return String.join(",", escaped);
    }

    public static List<List<String>> parse(String csv) {
        Objects.requireNonNull(csv, "csv");
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false;
        boolean closed = false;
        boolean touched = false;
        for (int index = 0; index < csv.length(); index++) {
            char current = csv.charAt(index);
            if (quoted) {
                if (current == '"') {
                    if (index + 1 < csv.length() && csv.charAt(index + 1) == '"') {
                        value.append('"');
                        index++;
                    } else {
                        quoted = false;
                        closed = true;
                    }
                } else {
                    value.append(current);
                }
                continue;
            }
            if (current == ',') {
                row.add(value.toString());
                value.setLength(0);
                closed = false;
                touched = true;
            } else if (current == '\r' || current == '\n') {
                if (touched) {
                    row.add(value.toString());
                    rows.add(List.copyOf(row));
                }
                row.clear();
                value.setLength(0);
                closed = false;
                touched = false;
                if (current == '\r' && index + 1 < csv.length() && csv.charAt(index + 1) == '\n') {
                    index++;
                }
            } else if (current == '"') {
                if (closed || value.length() != 0) {
                    throw new IllegalArgumentException("字段中的引号必须转义（位置 " + index + "）");
                }
                quoted = true;
                touched = true;
            } else {
                if (closed) {
                    throw new IllegalArgumentException("闭合引号后存在额外字符（位置 " + index + "）");
                }
                value.append(current);
                touched = true;
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("CSV 引号未闭合");
        }
        if (touched) {
            row.add(value.toString());
            rows.add(List.copyOf(row));
        }
        return List.copyOf(rows);
    }
}
