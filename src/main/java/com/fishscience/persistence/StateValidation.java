package com.fishscience.persistence;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

final class StateValidation {
    private StateValidation() { }

    static String key(String value) { return value.toLowerCase(Locale.ROOT); }

    static void identifier(String value, String field) {
        required(value, field);
        if (!value.equals(value.strip())) {
            throw new IllegalArgumentException(field + " must not have leading or trailing whitespace");
        }
    }

    static void required(String value, String field) {
        text(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    static void text(String value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " must not be null");
        }
        // XML 1.0 文本约束，防止提交成功后生成不能重新载入的状态。
        value.codePoints().forEach(code -> {
            if (!(code == 9 || code == 10 || code == 13 || code >= 0x20 && code <= 0xD7FF
                    || code >= 0xE000 && code <= 0xFFFD || code >= 0x10000 && code <= 0x10FFFF)) {
                throw new IllegalArgumentException(field + " contains invalid XML character");
            }
        });
    }

    static void length(BigDecimal length) {
        if (length != null && length.signum() <= 0) {
            throw new IllegalArgumentException("maxLengthCm must be positive");
        }
    }

    static void source(String source) {
        required(source, "sourceRef");
        try {
            URI uri = new URI(source);
            if (uri.getHost() == null || !("http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme()))) {
                throw new IllegalArgumentException("sourceRef must be an absolute HTTP or HTTPS URL");
            }
        } catch (URISyntaxException ex) {
            throw new IllegalArgumentException("sourceRef is not a valid URL", ex);
        }
    }
}
