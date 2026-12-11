package com.fishscience.auth;

/** 安全事件只包含服务端时间、用户名、动作与结果，不包含密码、连接标识或会话令牌。 */
public record SecurityEvent(String time, String username, String action, String outcome) {
    public SecurityEvent {
        for (String field : new String[]{time, username, action, outcome}) {
            if (field == null || field.isBlank() || field.length() > 256
                    || field.codePoints().anyMatch(code -> Character.isISOControl(code) || code >= 0xD800 && code <= 0xDFFF)) {
                throw new IllegalArgumentException("Security event fields must be printable, nonblank and at most 256 characters");
            }
        }
    }
}