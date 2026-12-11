package com.fishscience.auth;

import java.io.IOException;
import java.util.Optional;

/** 数据库扩展准备：认证只查询账号合同，不依赖 properties 文件或 JDBC。 */
public interface AccountRepository {
    Optional<Account> find(String username) throws IOException;
}