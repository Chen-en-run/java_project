package com.oceanfish.model;

import java.time.LocalDateTime;

/**
 * 操作记录。管理员可以在“操作记录”页查看，鱼类详情页只显示与该鱼相关的记录。
 */
public record AuditEntry(String time, String user, String action, String detail) {
    public AuditEntry {
        time = time == null ? "" : time.trim();
        user = user == null ? "" : user.trim();
        action = action == null ? "" : action.trim();
        detail = detail == null ? "" : detail.trim();
    }

    public static AuditEntry create(String user, String action, String detail) {
        return new AuditEntry(
                LocalDateTime.now().format(Comment.TIME_FORMAT),
                user,
                action,
                detail
        );
    }
}
