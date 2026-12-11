package com.fishscience.persistence;

import java.io.IOException;

/** 数据库扩展准备：业务通过此接口读取快照、提交完整事务，不依赖 XML 或文件路径。 */
public interface StateRepository extends AutoCloseable {
    RepositoryState snapshot() throws IOException;

    /**
     * 数据库扩展准备：版本校验和鱼类、批注、审计的保存必须处于同一事务。
     * candidate.revision 必须等于 expectedRevision；成功后仓库分配下一版本。
     */
    RepositoryState commit(long expectedRevision, RepositoryState candidate) throws IOException;

    @Override
    void close() throws IOException;
}
