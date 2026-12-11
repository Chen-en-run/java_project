# 后端业务接口使用说明

## 当前交付范围

第二阶段提供认证与共享业务库；第三阶段已增加正式 Socket 服务器及异步 Java 客户端。启动方式、网络参数和兼容合同见 [NETWORK_PROTOCOL.md](NETWORK_PROTOCOL.md)。`server.bat` 保留原演示服务器，正式入口使用 `backend.bat`。权限以 [BACKEND_PLAN.md](BACKEND_PLAN.md) 的矩阵为准。

## 账号初始化与服务组装

类型分别来自 `com.fishscience.auth`、`com.fishscience.service`、`com.fishscience.exchange` 和 `com.fishscience.persistence`；文件路径使用 `java.nio.file.Path`。以下为现有正式服务器入口的组装方式；通常可直接运行 `backend.bat`。

首次初始化必须显式提供账号，不会创建默认管理员。密码至少 8 个字符，使用带随机盐的 PBKDF2-HMAC-SHA256 保存；调用者用完密码数组后应清空。

```java
Path root = Path.of("data", "server");
char[] password = System.console().readPassword("Initial admin password: ");
try {
    Account admin = Account.create("admin", "管理员", Role.ADMIN, password);
    FileAccountRepository.bootstrap(root.resolve("accounts.properties"), List.of(admin));
} finally {
    java.util.Arrays.fill(password, '\0');
}
```

此初始化片段需要真实控制台；不要将密码写入源码或命令行。`bootstrap` 仅创建新配置，已有文件（包括损坏配置）均不覆盖。首次发布使用同目录硬链接保证文件完整可见且不覆盖已有文件；不支持硬链接的文件系统明确报错。后续启动只调用 `open`。账号配置是启动时的不可变快照，手工改动需要重启后加载。

```java
FileAccountRepository accounts = FileAccountRepository.open(root.resolve("accounts.properties"));
FileSecurityEventLog security = new FileSecurityEventLog(root.resolve("security.log"));
AuthService auth = new AuthService(accounts, security);
try (StateRepository repository = FileStateRepository.open(root)) {
    BackupStore backups = new FileBackupStore(root.resolve("backups"));
    SharedFishService service = new SharedFishService(repository, auth, backups, security, security::read);
    // Socket 层为每条连接生成标识，不能从客户端消息取此值。
    String connectionId = java.util.UUID.randomUUID().toString();
    char[] loginPassword = System.console().readPassword("Password: ");
    SessionCredentials session;
    try {
        session = auth.login(connectionId, "admin", loginPassword);
    } finally {
        java.util.Arrays.fill(loginPassword, '\0');
    }
    try {
        FishResult data = service.list(session, FishQuery.all());
        FishStatistics totals = service.stats(session);
        ExportResult exported = service.exportCsv(session, FishQuery.all());
        // 不打印或持久化 session.token()；data.revision() 用于后续修改。
    } finally {
        auth.disconnect(connectionId);
    }
}
```

上例的 `root` 沿用初始化片段，`List` 来自 `java.util`。应用负责关闭仓库。禁止客户端构造 `AuthenticatedUser` 或角色来证明身份；业务入口只接收不可信的 `SessionCredentials` 并查询服务端会话。

## 共享业务合同

| 方法 | 行为 | 权限 / 版本 |
| --- | --- | --- |
| `list`、`get`、`compare`、`stats` | 检索排序、详情和批注、两鱼比较、全集统计 | READ；结果含一致快照版本 |
| `create`、`update`、`delete` | 新增、修改、删除；删除同步清理批注 | EDIT；携带预期版本 |
| `importCsv` | 标准八列整体替换，保留仍存在编号的批注 | IMPORT；携带预期版本 |
| `exportCsv` | 按查询条件导出单一快照，保留精确小数 | READ；不改变版本 |
| `addComment` | 生成编号、会话作者、角色和服务端时间 | COMMENT；携带预期版本 |
| `backup`、`listBackups` | 创建和列出业务备份标识 | BACKUP；创建携带预期版本 |
| `restore` | 校验目标、备份当前状态、提交恢复数据 | RESTORE；携带预期版本 |
| `audit`、`securityLog` | 查看业务审计和独立安全日志 | VIEW_LOGS；仅管理员 |
| `prepareChat` | 校验聊天并生成服务端身份与时间；Socket 层广播同一消息 | CHAT；业务库只构造消息，正式 Socket 入口已广播 |

所有修改、批注、备份和恢复都会将业务审计与状态一起提交，并将全局版本增加 1。调用方使用最新查询版本；`CONFLICT` 时重新加载，再由用户决定是否重试，不静默覆盖。业务结果不向普通用户泄漏管理员审计列表。

查询的 `family`、`habitat` 为空表示不限，非空精确匹配；关键词不区分大小写。排序使用 `FishQuery.SortKey`，未知体长无论升降序都最后，比较和排序不经过 `Double`。统计始终使用完整资料。

鱼类编号按大小写无关方式查找和判重，格式为 `[A-Za-z0-9_-]{1,20}`；普通修改不能改变编号。字段上限为中文名 60、学名 120、科与生境各 40、说明 2000、来源 500 字符。来源为必填 HTTP/HTTPS 链接，说明必填。体长可空，否则须为正数且不超过 10000 cm，并能转换为非零有限 `Double`；原始存储仍保留 `BigDecimal` 精度。

CSV 表头为 `编号,中文名,学名,所属科,主要生境,最大体长(cm),物种笔记,来源`；只有表头代表空数据集。导入上限 4000000 字符；CSV 最多 100000 条逻辑记录（含表头），体长数值文本最多 1024 字符，网络另受帧大小限制。批注上限 2000 字符，聊天上限 500 字符，作者、时间、角色不由客户端传入。

备份标识固定为 `backup-<32位小写十六进制>.xml`，不接受路径。备份只含鱼类和批注，恢复不覆盖账号、旧审计或旧版本。归档成功后若业务提交失败，归档可能保留；业务数据、审计和版本保持原状。

## 会话、错误与日志

- 令牌绑定由服务端生成的连接标识。重登先撤销旧会话；错误重登、注销和断开均使旧凭据失效。
- 每次业务入口鉴权。已通过鉴权的在途请求可以完成；注销或断开阻止后续请求，不撤销已经开始的事务。
- `ServiceException.code()` 返回稳定错误码：`AUTHENTICATION_FAILED`、`UNAUTHENTICATED`、`FORBIDDEN`、`INVALID_ARGUMENT`、`NOT_FOUND`、`DUPLICATE_ID`、`CONFLICT`、`STORAGE_FAILURE`。
- 单条创建重复编号为 `DUPLICATE_ID`；批量 CSV 的格式及数据校验错误（包含重复编号）统一为 `INVALID_ARGUMENT`。损坏备份或持久化故障为 `STORAGE_FAILURE`，不存在的合法备份标识为 `NOT_FOUND`。
- 业务审计与成功写入在同一事务；认证、权限拒绝、导出及聊天受理写入独立安全日志。独立日志故障不破坏已有会话的正常 CRUD 审计；登录、导出和聊天受理无法记录时失败。原业务失败遇到附加日志失败时，保留原错误并在 suppressed 异常中报告日志故障。
- 安全日志不记录密码、令牌或连接标识。`security.log` 为带头部的 Base64 字段格式，只通过授权入口读取。

## 数据库扩展与验收

`AccountRepository`、`StateRepository`、`BackupStore`、`SecurityEventSink` 和 `SecurityLogReader` 隔离具体文件实现。未来在应用组装处替换实现，保持授权、版本和事务合同；本次没有数据库驱动或空壳实现。

运行 `.\test.bat` 重建并执行 16 个测试入口；第三阶段增加协议、异步客户端、服务器资源及真实 TCP 集成验收。新增 `AuthServiceTest`（8 组）、`ExchangeTest`（8 组）、`SharedFishServiceTest`（12 组），覆盖权限、会话、重载、并发、失败保旧和恢复。Windows 环境无法创建符号链接时该真实测试分支输出 SKIP，其余路径边界仍测试；不能把该分支视为已执行通过。

第四阶段已交付版本、批注及聊天事件、类型化客户端回调和 Swing 交接适配器。页面接入清单与双客户端步骤见 [FRONTEND_HANDOFF.md](FRONTEND_HANDOFF.md)。
