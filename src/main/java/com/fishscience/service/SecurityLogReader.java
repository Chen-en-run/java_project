package com.fishscience.service;

import com.fishscience.auth.SecurityEvent;
import java.io.IOException;
import java.util.List;

/** 数据库扩展准备：日志读取能力与具体文件路径隔离。 */
@FunctionalInterface
public interface SecurityLogReader {
    List<SecurityEvent> read() throws IOException;
}