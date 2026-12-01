package com.oceanfish.model;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 某条鱼类资料下的批注。
 */
public record Comment(
        String id,
        String fishId,
        String author,
        String role,
        String createdAt,
        String text
) {
    public static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public Comment {
        id = normalize(id);
        fishId = normalize(fishId);
        author = normalize(author);
        role = normalize(role);
        createdAt = normalize(createdAt);
        text = normalize(text);
        if (id.isBlank()) {
            id = "C" + System.currentTimeMillis() + "-" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x1000));
        }
        if (createdAt.isBlank()) {
            createdAt = LocalDateTime.now().format(TIME_FORMAT);
        }
    }

    public static Comment create(String fishId, String author, String role, String text) {
        return new Comment("", fishId, author, role, "", text);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }
}
