# 正式 Socket 服务器与 Java 客户端

## 启动与配置

首次在真实终端运行：

```powershell
.\backend.bat --init-accounts
.\backend.bat
```

初始化分别提示 `admin`、`editor`、`viewer` 的密码及确认，不提供默认密码，不覆盖已有账号文件。账号对应 ADMIN、EDITOR、VIEWER 三种服务端角色。启动脚本先重建工程；`server.bat` 继续保留原演示服务器。

```powershell
.\backend.bat --host=127.0.0.1 --port=63043 --data=data/server
.\backend.bat --help
```

默认仅监听 `127.0.0.1:63043`，演示服务器仍使用 `63042`。`--port=0` 可由系统分配端口；成功启动输出 `BACKEND_READY <host>:<port>`。目录内使用 `accounts.properties`、`state.xml`、`state.lock`、`security.log` 和 `backups/`。缺失或损坏账号配置会拒绝启动，不自动初始化业务资料。

首版使用本机或可信局域网 TCP；Base64 仅为字段编码，不提供传输加密。服务器先停止连接和在途请求，再释放仓库。关闭无法完成时保留仓库锁到进程退出，避免另一实例同时写入。

## Java 客户端接口

`com.fishscience.client.BackendClient` 提供同步有界的 `connect(host, port)`，业务方法均返回 `CompletableFuture<T>`。连接应在后台线程执行；Future continuation 和 Listener 也在后台线程运行，Swing 调用方负责 `SwingUtilities.invokeLater`。

```java
BackendClient client = new BackendClient(new BackendClient.Listener() {
    @Override
    public void onDisconnected(String reason) {
        // 在 Swing 事件线程更新连接状态。
    }

    @Override
    public void onEvent(String type, List<String> fields) {
        // 已实现协作广播；也可覆写类型化 onDataChanged/onCommentsChanged/onChat。
    }
});
client.connect("127.0.0.1", 63043); // 后台线程
char[] password = System.console().readPassword("Viewer password: ");
CompletableFuture<AuthenticatedUser> login = client.login("viewer", password);
java.util.Arrays.fill(password, '\0');
login.thenCompose(user -> client.list(FishQuery.all()))
        .thenAccept(data -> System.out.println("revision=" + data.revision() + ", total=" + data.fishes().size()))
        .exceptionally(failure -> {
            // BackendRemoteException.code() 保留远端稳定错误码；网络/超时另行处理。
            return null;
        });
// 窗口或应用结束时 client.close()；连接关闭后重连请创建新实例。
```

示例类型来自 `com.fishscience.client`、`com.fishscience.auth`、`com.fishscience.service`、`java.util` 和 `java.util.concurrent`。没有真实控制台的界面应从密码框取得 `char[]`。

业务方法与 [BACKEND_API.md](BACKEND_API.md) 对应：`login`、`logout`、`list`、`get`、`compare`、`stats`、`create`、`update`、`delete`、`importCsv`、`exportCsv`、`addComment`、`backup`、`listBackups`、`restore`、`audit`、`securityLog`、`chat`、`ping`。扩展操作可使用 `request(operation, fields)`。

客户端按请求编号匹配响应，支持多个请求等待及乱序回复；单服务器连接按接收顺序执行业务。`close()` 永久关闭实例并结束 pending 请求，不能复用旧会话。慢 Listener 与慢 Future continuation 不会阻塞接收线程，但消费者仍应避免无限等待。

## 协议合同

外层为 UTF-8、LF 或 CRLF 分行的 CSV，版本沿用 `OCEANFISH/1`。参数和结果统一为 `Base64(UTF-8 CSV 单记录)`；零参数编码为空 payload，单个空字符串编码为引用空字段，两者不同。嵌套 DTO 使用相同编码，不使用 Java 原生序列化。

```text
客户端：OCEANFISH/1,HELLO,BackendClient,,BACKEND/1
服务端：OCEANFISH/1,READY,FishScience backend,<count>,BACKEND/1
客户端：OCEANFISH/1,REQUEST,<id>,<operation>,<payload>
服务端：OCEANFISH/1,RESPONSE,<id>,OK,OK,<payload>
服务端：OCEANFISH/1,RESPONSE,<id>,ERROR,<code>,<payload>
协作事件：OCEANFISH/1,EVENT,<type>,<payload>
```

登录 payload 是 `[username,password]`。连接标识和令牌仅保存在服务器内部，不接受客户端传来的角色、用户对象、token 或连接标识。任意 LOGIN 尝试先撤销旧身份，包含参数不合法或密码错误的重登。

请求 ID 为 1–64 位字母、数字、下划线或短横线；客户端生成 UUID。同连接最近 1024 个 ID 不允许重复执行；这是有限去重，不是断线后的 exactly-once 保证。

| 操作 | 解码后的参数 |
| --- | --- |
| LOGIN / LOGOUT | `[username,password]` / `[]` |
| LIST / EXPORT | `[keyword,family,habitat,sortKey,descending]` |
| GET / COMPARE / STATS | `[id]` / `[leftId,rightId]` / `[]` |
| CREATE / UPDATE | `[revision,<fish8>]` / `[revision,originalId,<fish8>]` |
| DELETE / IMPORT | `[revision,id]` / `[revision,csv]` |
| COMMENT / CHAT | `[revision,fishId,text]` / `[text]` |
| BACKUP / LIST_BACKUPS / RESTORE | `[revision]` / `[]` / `[revision,backupId]` |
| AUDIT / SECURITY_LOG / PING | `[]` |

`fish8` 的顺序为 `id,nameCn,scientificName,family,habitat,maxLengthCm,sourceRef,description`；不同于外部 CSV 最后两列的顺序。空体长为空字符串，小数直接使用 BigDecimal 文本。`sortKey` 为 `FishQuery.SortKey` 枚举名，`descending` 严格使用 `true` 或 `false`。

结果字段由 `PayloadCodec` 定义：列表含版本与条数，详情含批注，统计含完整分组，业务变更返回新版本；日志仅管理员可读取。客户端使用 typed 方法即可，不需手动处理嵌套编码。

## 资源和错误边界

| 默认限制 | 服务器 | 客户端 |
| --- | --- | --- |
| 最大帧 | 8 MiB（不含 LF，CRLF 中的 CR 计入） | 8 MiB |
| 连接或等待数量 | 64 条连接 | 64 个 pending 请求 |
| 握手 / 连接 | 5 秒绝对期限 | DNS、连接与握手合计 3.5 秒 |
| 普通帧 | 首字节起 10 秒，空闲连接无帧期限 | 首字节起请求超时长度 |
| 请求等待 | 连接内串行处理 | 默认 5 秒，不自动重试 |
| 发送 | 队列 32，含在途帧总计 16 MiB，写入 5 秒 | 同左 |
| 事件回调 | 已认证连接实时广播 | 队列 64，独立后台执行 |

可通过 `ServerOptions` 和 `ClientOptions` 调整限额。超载新连接直接关闭；坏版本、坏 UTF-8、截断或超大帧关闭当前连接。合法 ID 的操作参数错误会返回关联错误，连接仍可继续使用。

外层最多 6 字段，请求最多 10 参数，通用结果及嵌套 payload 最多 100000 字段；均在 CSV 分配前检查。导入 CSV 每条逻辑记录严格八列、最多 100000 条记录（含表头），体长数值文本最多 1024 字符。引用中的逗号、CR/LF 和双引号仍支持；业务导入另有 4000000 字符限制，网络帧限制可能更早触发。

业务错误码与第二阶段保持一致，另有 `MESSAGE_TOO_LARGE`。超时、断线或 `MESSAGE_TOO_LARGE` 可能发生在修改提交之后；先刷新核对版本与资料，不自动重试修改。服务端响应明确说明操作可能已完成。请求超时后迟到响应不会匹配到其他请求。

## 兼容和阶段边界

旧 `FishClient` 发送 HELLO 后仍收到 READY 和 DATA，可 REFRESH、PING、QUIT。自报管理员不产生服务端权限，旧连接拒绝聊天和写操作。原 Swing 本地登录账号与正式服务器账号独立；现有界面尚未改用 `BackendClient`。

新客户端验证 BACKEND/1 capability，连接旧 DemoFishServer 会明确失败。CHAT 成功后向已登录现代连接（含发送者）广播同一服务器消息。DATA_CHANGED、COMMENTS_CHANGED 和 CHAT_MESSAGE 已实现，客户端有类型化回调。前端接入与刷新/草稿/重连规则见 [FRONTEND_HANDOFF.md](FRONTEND_HANDOFF.md)。

统一运行 `.\test.bat`。网络验收包括 `NetworkProtocolTest`、`BackendClientTest`、`ServerResourceTest`、`BackendNetworkTest`，以及第四阶段的 `CollaborationClientTest`、`BroadcastResourceTest`、`CollaborationTest` 和 `SwingCollaborationAdapterTest`；真实 TCP 测试覆盖业务路由、旧客户端、拆包粘包、并发冲突、资源隔离、生产入口及重启持久化。账号交互初始化由真实终端执行，自动测试显式创建同格式账号配置。
## 第四阶段事件明细

| type | 解码后字段 | 触发 |
| --- | --- | --- |
| DATA_CHANGED | `[revision,operation,fishId]` | CREATE、UPDATE、DELETE、IMPORT、COMMENT、BACKUP、RESTORE 成功提交 |
| COMMENTS_CHANGED | `[revision,fishId]` | COMMENT、DELETE、IMPORT、RESTORE 成功提交 |
| CHAT_MESSAGE | `[id,username,displayName,role,createdAt,text]` | CHAT 受理成功，身份和时间来自服务器 |

IMPORT、RESTORE、BACKUP 的资料事件使用空 fishId；IMPORT、RESTORE 的批注事件为空，表示全部失效。COMMENT 的 DATA_CHANGED 和 COMMENTS_CHANGED 连续入队且共享版本，不能相互去重。编号比较不区分大小写。

同一连接的版本事件按提交顺序发布，发送者响应先入队，但 Future 与 Listener 执行时序独立。失败/冲突不发事件，提交后响应超限仍通知其他连接。通知不持久回放；新登录和重连必须主动 LIST/GET。旧连接、匿名连接及退出后连接不收后续事件，已发出的旧消息无法从网络撤回。

广播使用现有有界发送队列，慢接收者只关闭自身。登录/登出及有序写入共享协作顺序锁；业务读取不持有该锁。直接调用业务服务库不触发网络广播，正式共享变更通过服务器入口执行。事务与通知之间不具备跨进程持久消息队列保证，崩溃后的最终状态以重新查询为准。