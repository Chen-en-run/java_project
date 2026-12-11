package com.fishscience.auth;

/** 调用者携带的不可信凭据，必须由 AuthService 查询实际会话，不包含自报角色。 */
public record SessionCredentials(String connectionId, String token) {
    @Override
    public String toString() {
        return "SessionCredentials[connectionId=<redacted>, token=<redacted>]";
    }
}