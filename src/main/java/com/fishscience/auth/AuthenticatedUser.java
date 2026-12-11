package com.fishscience.auth;

import java.util.Objects;

/** 仅作为认证结果输出；业务入口不接受调用者传入此对象来证明身份。 */
public record AuthenticatedUser(String username, String displayName, Role role) {
    public AuthenticatedUser {
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(role, "role");
    }
}