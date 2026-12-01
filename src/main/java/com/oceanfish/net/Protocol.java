package com.oceanfish.net;

import com.oceanfish.data.CsvUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 一行一条消息的轻量协议，使用 CSV 转义，避免再引入 JSON 依赖。
 * 格式：OCEANFISH/1,命令,字段...
 */
public final class Protocol {
    public static final String VERSION = "OCEANFISH/1";

    private Protocol() {
    }

    public static String encode(String command, String... fields) {
        List<String> values = new ArrayList<>();
        values.add(VERSION);
        values.add(clean(command));
        for (String field : fields) {
            values.add(clean(field));
        }
        return CsvUtil.toLine(values);
    }

    public static List<String> decode(String line) throws ProtocolException {
        List<List<String>> rows;
        try {
            rows = CsvUtil.parse(line);
        } catch (IllegalArgumentException ex) {
            throw new ProtocolException("消息格式错误：" + ex.getMessage(), ex);
        }
        if (rows.size() != 1 || rows.get(0).isEmpty()) {
            throw new ProtocolException("消息必须是单行");
        }
        List<String> fields = new ArrayList<>(rows.get(0));
        if (!VERSION.equals(fields.get(0))) {
            throw new ProtocolException("协议版本不匹配");
        }
        fields.remove(0);
        if (fields.isEmpty()) {
            throw new ProtocolException("缺少命令");
        }
        return fields;
    }

    private static String clean(String value) {
        return value == null ? "" : value.replace('\r', ' ').replace('\n', ' ');
    }
}
