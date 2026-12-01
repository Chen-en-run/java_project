package com.oceanfish.model;

/**
 * 当前登录用户。前端用本地演示账号完成角色登录，后续可替换为服务端登录接口。
 */
public record User(String username, String displayName, Role role) {
    public User {
        username = username == null ? "" : username.trim();
        displayName = displayName == null || displayName.isBlank() ? username : displayName.trim();
        if (role == null) {
            role = Role.VIEWER;
        }
    }
}
