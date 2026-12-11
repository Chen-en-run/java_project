package com.fishscience.protocol;

import com.oceanfish.data.CsvUtil;
import com.oceanfish.net.Protocol;
import com.oceanfish.net.ProtocolException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** 新旧客户端共享外层版本；结构化参数以严格 UTF-8 CSV 和 Base64 保留多行文本。 */
public final class NetworkProtocol {
    public static final int MAX_FRAME_BYTES = 8 * 1024 * 1024;
    public static final String CAPABILITY = "BACKEND/1";

    private NetworkProtocol() { }

    public record Request(String id, String operation, List<String> arguments) {
        public Request { arguments = List.copyOf(arguments); }
        @Override public String toString() { return "Request[id=" + id + ", operation=" + operation + ", arguments=<redacted>]"; }
    }

    public record Response(String id, boolean success, String code, List<String> fields) {
        public Response { fields = List.copyOf(fields); }
        @Override public String toString() { return "Response[id=" + id + ", success=" + success + ", code=" + code + ", fields=<redacted>]"; }
    }

    public static String encodeLine(String command, String... fields) {
        return Protocol.encode(command, fields);
    }

    public static List<String> parseLine(String line) throws IOException {
        if (line == null || line.indexOf('\r') >= 0 || line.indexOf('\n') >= 0) {
            throw new IOException("Expected a single protocol frame");
        }
        try {
            checkCsvShape(line, 6);
            return List.copyOf(Protocol.decode(line));
        } catch (ProtocolException | RuntimeException ex) {
            throw new IOException("Invalid protocol frame", ex);
        }
    }

    public static String request(String id, String operation, List<String> arguments) throws IOException {
        identifier(id);
        operation(operation);
        if (arguments == null || arguments.size() > 10) { throw new IOException("Too many request arguments"); }
        return encodeLine("REQUEST", id, operation, pack(arguments));
    }

    public static Request decodeRequest(String line) throws IOException {
        List<String> fields = parseLine(line);
        if (fields.size() != 4 || !fields.get(0).equals("REQUEST")) {
            throw new IOException("Expected REQUEST with id, operation and payload");
        }
        identifier(fields.get(1));
        operation(fields.get(2));
        return new Request(fields.get(1), fields.get(2), unpack(fields.get(3), 10));
    }

    public static String response(String id, boolean success, String code, List<String> fields) throws IOException {
        identifier(id);
        status(success, code);
        return encodeLine("RESPONSE", id, success ? "OK" : "ERROR", code, pack(fields));
    }

    public static Response decodeResponse(String line) throws IOException {
        List<String> fields = parseLine(line);
        if (fields.size() != 5 || !fields.get(0).equals("RESPONSE")
                || !(fields.get(2).equals("OK") || fields.get(2).equals("ERROR"))) {
            throw new IOException("Expected RESPONSE with id, status, code and payload");
        }
        identifier(fields.get(1));
        boolean success = fields.get(2).equals("OK");
        status(success, fields.get(3));
        return new Response(fields.get(1), success, fields.get(3), unpack(fields.get(4)));
    }

    public static String event(String type, List<String> fields) throws IOException {
        operation(type);
        return encodeLine("EVENT", type, pack(fields));
    }

    public static String pack(List<String> fields) throws IOException {
        if (fields == null || fields.size() > 100_000 || fields.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IOException("Payload fields must not be null");
        }
        // CSV 空记录与单个空字符串必须区分，否则空密码或聊天参数会改变 arity。
        String csv = fields.size() == 1 && fields.get(0).isEmpty() ? "\"\"" : CsvUtil.toLine(fields);
        return Base64.getEncoder().encodeToString(utf8(csv));
    }

    public static List<String> unpack(String encoded) throws IOException {
        return unpack(encoded, 100_000);
    }

    private static List<String> unpack(String encoded, int maximumFields) throws IOException {
        if (encoded == null || encoded.length() > MAX_FRAME_BYTES) {
            throw new IOException("Missing payload");
        }
        try {
            String csv = strictUtf8(Base64.getDecoder().decode(encoded));
            if (csv.isEmpty()) {
                return List.of();
            }
            checkCsvShape(csv, maximumFields);
            List<List<String>> rows = CsvUtil.parse(csv);
            if (rows.size() != 1) {
                throw new IOException("Payload must contain exactly one CSV record");
            }
            return List.copyOf(rows.get(0));
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid payload encoding", ex);
        }
    }

    public static byte[] utf8(String text) throws IOException {
        try {
            ByteBuffer bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
            byte[] result = new byte[bytes.remaining()];
            bytes.get(result);
            return result;
        } catch (CharacterCodingException | NullPointerException ex) {
            throw new IOException("Text is not valid Unicode", ex);
        }
    }

    public static String strictUtf8(byte[] bytes) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ex) {
            throw new IOException("Frame is not valid UTF-8", ex);
        }
    }

    /** 在通用 CSV 解析器分配字段/行之前限制形状，避免小帧中海量分隔符造成内存放大。 */
    private static void checkCsvShape(String csv, int maximumFields) throws IOException {
        int fields = 1;
        boolean quoted = false;
        for (int index = 0; index < csv.length(); index++) {
            char value = csv.charAt(index);
            if (value == '"') {
                if (quoted && index + 1 < csv.length() && csv.charAt(index + 1) == '"') {
                    index++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted) {
                if (value == ',' && ++fields > maximumFields) {
                    throw new IOException("Protocol field limit exceeded");
                }
                if (value == '\r' || value == '\n') {
                    throw new IOException("Unquoted record delimiter in payload");
                }
            }
        }
    }
    private static void identifier(String id) throws IOException {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IOException("Invalid request identifier");
        }
    }

    private static void operation(String value) throws IOException {
        if (value == null || !value.matches("[A-Z][A-Z0-9_]{0,39}")) {
            throw new IOException("Invalid operation");
        }
    }

    private static void status(boolean success, String code) throws IOException {
        operation(code);
        if (success && !"OK".equals(code) || !success && "OK".equals(code)) {
            throw new IOException("Response status and code disagree");
        }
    }
}