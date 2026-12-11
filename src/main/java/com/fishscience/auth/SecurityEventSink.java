package com.fishscience.auth;

import java.io.IOException;

/** 安全事件与业务数据事务分开，记录认证拒绝时不改变鱼类数据的版本。 */
@FunctionalInterface
public interface SecurityEventSink {
    void append(SecurityEvent event) throws IOException;
}