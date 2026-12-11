package com.fishscience.exchange;

import java.io.IOException;
import java.util.List;

/**
 * 数据库扩展准备：业务只操作备份标识和数据，不接触文件路径或 XML。
 * 将来数据库快照或其他存储实现可替换此接口，恢复审计与版本仍由业务事务负责。
 */
public interface BackupStore {
    String create(BackupData data) throws IOException;

    BackupData load(String id) throws IOException;

    List<String> list() throws IOException;
}