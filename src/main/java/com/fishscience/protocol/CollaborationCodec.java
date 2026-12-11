package com.fishscience.protocol;

import com.fishscience.service.ChatMessage;
import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** 协作事件合同；仅传递失效信息，客户端查询权威资料，不在通知里传完整工作区。 */
public final class CollaborationCodec {
    private CollaborationCodec() { }

    public static List<String> dataChanged(DataChangedEvent event) throws IOException {
        return read(() -> List.of(Long.toString(event.revision()), event.operation(), event.fishId()));
    }

    public static DataChangedEvent readDataChanged(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 3);
            return new DataChangedEvent(revision(fields.get(0)), fields.get(1), fields.get(2));
        });
    }

    public static List<String> commentsChanged(CommentsChangedEvent event) throws IOException {
        return read(() -> List.of(Long.toString(event.revision()), event.fishId()));
    }

    public static CommentsChangedEvent readCommentsChanged(List<String> fields) throws IOException {
        return read(() -> {
            exact(fields, 2);
            return new CommentsChangedEvent(revision(fields.get(0)), fields.get(1));
        });
    }

    public static List<String> chatMessage(ChatMessage event) throws IOException {
        return read(() -> { validateChat(event); return PayloadCodec.chatMessage(event); });
    }

    public static ChatMessage readChatMessage(List<String> fields) throws IOException {
        return read(() -> {
            ChatMessage event = PayloadCodec.readChatMessage(fields);
            validateChat(event);
            return event;
        });
    }

    private static void validateChat(ChatMessage event) {
        if (event.id() == null || event.id().isBlank() || event.id().length() > 128
                || event.username() == null || !event.username().matches("[A-Za-z0-9_.-]{1,40}")
                || event.displayName() == null || event.displayName().isBlank() || event.displayName().length() > 80
                || event.role() == null || event.text() == null || event.text().isBlank() || event.text().length() > 500) {
            throw new IllegalArgumentException("Invalid chat event metadata");
        }
        Instant.parse(event.createdAt());
        for (String value : List.of(event.id(), event.username(), event.displayName(), event.text())) {
            if (value.codePoints().anyMatch(code -> !(code == 9 || code == 10 || code == 13
                    || code >= 0x20 && code <= 0xD7FF || code >= 0xE000 && code <= 0xFFFD
                    || code >= 0x10000 && code <= 0x10FFFF))) {
                throw new IllegalArgumentException("Invalid Unicode in chat event");
            }
        }
    }

    private static long revision(String text) throws IOException {
        if (text == null || !text.matches("0|[1-9][0-9]*")) { throw new IOException("Invalid event revision"); }
        return Long.parseLong(text);
    }

    private static void exact(List<String> fields, int expected) throws IOException {
        if (fields == null || fields.size() != expected) { throw new IOException("Invalid event field count"); }
    }

    private static <T> T read(Decoder<T> decoder) throws IOException {
        try { return decoder.decode(); }
        catch (RuntimeException ex) { throw new IOException("Invalid collaboration event", ex); }
    }

    @FunctionalInterface
    private interface Decoder<T> { T decode() throws IOException; }
}