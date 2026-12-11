package com.fishscience.service;

import com.fishscience.auth.Role;

/** 第二阶段只构造已鉴权的消息；实际网络广播由后续 Socket 层完成。 */
public record ChatMessage(String id, String username, String displayName, Role role, String createdAt, String text) { }