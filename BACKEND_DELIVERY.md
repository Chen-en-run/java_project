# 后端交付说明（前端联调版）

交付日期：2026-12-11

后端四阶段功能已完成，可以开始正式页面接入与联调。请使用 `BackendClient` 调用共享业务；服务器负责认证、权限、数据校验和持久化，前端负责页面、交互、错误提示与刷新。

## 一、已完成的功能

- **账号与权限**：服务端登录、管理员/编辑员/访客三种角色、连接绑定会话、注销和断线失效。
- **鱼类资料**：增删改查、组合检索、排序、详情、两鱼比较和全集统计。
- **文件操作**：CSV 整体导入、按查询导出、备份、安全恢复；失败保留原状态。
- **多人协作**：资料版本通知、批注通知、聊天广播，包含发送者。
- **一致性与日志**：版本冲突检测、原子保存、操作审计、管理员查看日志。
- **接入支持**：异步 Java 客户端、类型化事件、Swing EDT 适配器，以及双客户端自动联调测试。

最近一次统一验收：107 个 Java 文件编译成功，16 个测试入口通过。真实符号链接分支因 Windows 权限限制跳过；真实网络到无窗口 EDT 已验证，原页面接入后的真实窗口验收仍需前端完成。

## 二、环境与启动

要求 **JDK 21**，无 Maven/Gradle 和第三方依赖。在仓库根目录的真实终端执行：

```powershell
# 首次初始化，分别设置 admin、editor、viewer 的密码
.\backend.bat --init-accounts

# 启动正式后端
.\backend.bat

# 运行全部自动验收
.\test.bat
```

默认地址是 `127.0.0.1:63043`；看到 `BACKEND_READY` 表示已启动。初始化不覆盖已有账号，也没有默认密码。服务端账号与原 Swing 本地演示账号独立。

跨电脑局域网联调时，服务器可执行：

```powershell
.\backend.bat --host=0.0.0.0 --port=63043
```

客户端填写服务器实际局域网 IP，不能填 `0.0.0.0`；确认两端网络可达且该端口可连接。首版用于本机或可信局域网，TCP 传输未加密。

`server.bat` 是旧演示服务器（63042），正式联调使用 `backend.bat`。运行数据默认在 `data/server/`，由后端管理；前端不直接修改这些文件。

## 三、前端接口使用

主要入口：

- `com.fishscience.client.BackendClient`
- `com.fishscience.integration.SwingCollaborationAdapter`
- `com.fishscience.service` 下的查询与返回 DTO
- `com.fishscience.model.Fish`：体长使用可空 `BigDecimal`

`connect(host, port)` 是同步方法，应在后台线程执行；业务方法都返回 `CompletableFuture`。基本流程为 **连接 → 登录 → 查询列表 → 按需查询详情**。

```java
// 以下连接代码在后台执行；username、password 来自服务端登录表单。
BackendClient client = new BackendClient(listener);
client.connect("127.0.0.1", 63043);
var login = client.login(username, password); // password 为 char[]
java.util.Arrays.fill(password, '\0');
login.thenCompose(user -> client.list(FishQuery.all()))
        .thenAccept(result -> SwingUtilities.invokeLater(() -> {
            // 更新列表，并保存 result.revision() 作为该快照版本。
        }))
        .exceptionally(error -> {
            // 处理登录、业务或网络错误；更新错误提示也应切回 EDT。
            return null;
        });
```

| 页面功能 | Java 客户端方法 |
| --- | --- |
| 登录与退出 | `login(username, password)`、`logout()`、`close()` |
| 列表与详情 | `list(query)`、`get(id)`、`compare(leftId, rightId)`、`stats()` |
| 增删改 | `create(baseRevision, fish)`、`update(baseRevision, id, fish)`、`delete(baseRevision, id)` |
| 批注与聊天 | `addComment(baseRevision, id, text)`、`chat(text)` |
| 导入导出 | `importCsv(baseRevision, csv)`、`exportCsv(query)` |
| 备份恢复 | `backup(baseRevision)`、`listBackups()`、`restore(baseRevision, backupId)` |
| 管理员日志 | `audit()`、`securityLog()` |

查询条件使用 `FishQuery`；科、生境为空表示不限。修改鱼类不能变更编号。角色以登录结果为准，权限如下：

| 操作 | 访客 | 编辑员 | 管理员 |
| --- | --- | --- | --- |
| 浏览、查询、比较、统计、导出、批注、聊天 | ✓ | ✓ | ✓ |
| 新增、修改、删除、导入、备份 | — | ✓ | ✓ |
| 恢复、查看日志 | — | — | ✓ |

## 四、协作通知与界面刷新

登录成功即订阅，不需单独发送订阅请求：

| 回调 | 前端处理 |
| --- | --- |
| `onDataChanged(event)` | 标记共享列表过期，合并刷新请求；有草稿时只提示 |
| `onCommentsChanged(event)` | 刷新受影响记录的详情和批注；空编号表示全局失效 |
| `onChat(message)` | 按服务器消息 ID 展示聊天 |
| `onDisconnected(reason)` | 失效旧连接，提示重连 |

直接 Listener 回调在后台线程运行。推荐使用 `SwingCollaborationAdapter`，其 View 回调已切回 EDT，并提供草稿保护、过期快照拒绝和聊天去重。

收到 DATA_CHANGED 后按当前查询重新 `list`；批注通知按选中编号重新 `get`。同一次批注操作会产生同版本的资料和批注两条通知，不能只按版本去重而漏掉详情刷新。备份也会增加全局事务版本。

## 五、双客户端联调步骤

1. 启动一个正式服务器，打开两份前端；A 用编辑员登录，B 用访客登录，分别完成初始 LIST/GET。
2. A 新增、修改资料，确认 B 收到版本通知并刷新列表；B 的增删改操作应被拒绝。
3. B 添加批注，确认 A 收到批注通知，详情查询可看到相同批注。
4. A、B 双向聊天，确认正文、身份和时间正确，发送者与接收者均只显示一次。
5. 两个编辑员从同一版本修改同一记录，确认一方成功、另一方收到 `CONFLICT`，原草稿保留。
6. B 离线后 A 修改资料、添加批注；B 使用新实例重连并登录，LIST/GET 应取得最新状态，离线聊天不回放。
7. 在有本地草稿时触发远程变更，确认只提示、不覆盖；退出后旧连接排队回调不能更新新页面。
8. 管理员验证备份恢复与日志，最后检查真实窗口的按钮权限、错误提示和布局。

## 六、必须注意的事项

- **版本**：保存使用开始编辑时保留的 `baseRevision`，不能拿“最新观察版本”冒充已合并的草稿版本。遇到 `CONFLICT`，重新读取后由用户决定如何处理。
- **不确定结果**：超时、断线或 `MESSAGE_TOO_LARGE` 时修改可能已经提交；先查询核对，不能自动重试写操作。
- **线程**：不要在 EDT 调用 `connect`、`get()` 或 `join()`；合并重复刷新，避免事件风暴。详情响应应用前核对选中编号和连接代次。
- **去重**：聊天成功响应和广播共用消息 ID；建议只在 `onChat` 呈现。类型化和 raw 回调都会触发，展示逻辑只处理一套。
- **重连**：关闭后新建客户端和适配器，重新登录并 LIST/GET；事件不持久回放。页面退出先关闭适配器，再关闭客户端。
- **数据**：未知体长为 `null`，不能填 0。保留来源和说明；使用旧显示模型时可通过 `FishAdapter` 转换，不能用显示 Double 覆盖后端精确小数。
- **校验**：编号格式 `[A-Za-z0-9_-]{1,20}`，大小写无关判重；来源为必填 HTTP/HTTPS 链接，说明必填。批注最多 2000 字符，聊天最多 500 字符；其他字段限制见业务文档。
- **权限**：按钮禁用只是界面体验，所有操作仍由服务器鉴权。现有 `CollabPanel` 使用旧 `FishClient`，需要接入新的客户端才能正式共享编辑。

常用远端错误通过 `BackendRemoteException.code()` 判断：`AUTHENTICATION_FAILED`、`UNAUTHENTICATED`、`FORBIDDEN`、`INVALID_ARGUMENT`、`NOT_FOUND`、`DUPLICATE_ID`、`CONFLICT`、`STORAGE_FAILURE`、`MESSAGE_TOO_LARGE`。异步链中需解开 `CompletionException` 等包装后读取具体异常。

## 七、交接资料

- [FRONTEND_HANDOFF.md](FRONTEND_HANDOFF.md)：Swing 适配器、刷新、草稿与页面接点。
- [BACKEND_API.md](BACKEND_API.md)：业务接口、字段校验与权限。
- [NETWORK_PROTOCOL.md](NETWORK_PROTOCOL.md)：启动参数、协议和网络限制。
- [BACKEND_PLAN.md](BACKEND_PLAN.md)：四阶段实现及实际验收记录。
- `src/test/java/com/fishscience/server/CollaborationTest.java`：可执行的双客户端与真实 EDT 联调示例。