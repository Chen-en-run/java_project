# 前端联调与后端交接

## 交付状态与职责

四个后端阶段已完成：正式服务器、认证权限、共享业务、Java 异步客户端、资料/批注通知和聊天广播均已提供。前端可直接使用 `BackendClient`，不需要读写服务端状态文件或手工实现协议。

本次交接包含 `SwingCollaborationAdapter`、真实双客户端到 EDT 的自动联调示例和下列接入清单。现有 `com.oceanfish.ui.CollabPanel` 仍使用旧 `FishClient` 演示接口；本次没有改动前端同学负责的页面布局或业务调用链。产品界面的最终按钮、表单和展示接入由前端同学完成，不能把无窗口 EDT 验收描述为真实窗口验收。

## 启动与连接

```powershell
.\backend.bat --init-accounts   # 首次在真实终端设置三角色密码，不覆盖已有配置
.\backend.bat                   # 默认 127.0.0.1:63043
.\test.bat                      # 重建后运行全部 16 个入口
```

正式服务器账号与原 Swing 本地演示登录独立；旧客户端即使自报管理员仍只读。地址、协议和资源限制见 [NETWORK_PROTOCOL.md](NETWORK_PROTOCOL.md)，业务与权限见 [BACKEND_API.md](BACKEND_API.md)。

每次连接使用新的 `BackendClient` 和新的 `SwingCollaborationAdapter`：后台 `connect` → `login` → `list` 初始同步 → 如有选中记录再 `get`。登录成功即订阅，不额外发 SUBSCRIBE，也不会自动收到初始 SYNC 或历史事件。

## 类型化协作回调

`BackendClient.Listener` 保留 `onEvent(type, fields)`，并新增以下默认方法。直接使用 Listener 时它们在后台回调线程执行；使用适配器的 View 时已转到 EDT。同一事件会同时调用类型化与 raw 回调，业务展示选择一套处理，避免重复呈现。

| 回调 | 内容与触发 | 前端处理 |
| --- | --- | --- |
| `onDataChanged(DataChangedEvent)` | `revision, operation, fishId`；CREATE、UPDATE、DELETE、IMPORT、COMMENT、BACKUP、RESTORE 成功后 | 标记共享资料过期，合并刷新请求；有本地草稿时只提示 |
| `onCommentsChanged(CommentsChangedEvent)` | `revision, fishId`；批注、新删除、整体导入和恢复后 | 匹配选中编号或空作用域时刷新详情/批注 |
| `onChat(ChatMessage)` | 服务器消息 ID、用户名、显示名、角色、时间、正文 | 按消息 ID 呈现，保留换行，不从输入框自报身份 |
| `onDisconnected(reason)` | 连接失效、回调队列超限等 | 失效旧页面连接，关闭客户端，用新实例重连并全量同步 |

仅现代已登录连接接收广播，包含发送者。未认证、旧客户端、登出和失败重登后的连接不收后续广播。登录/登出前已经发送的旧事件无法从网络撤回；退出时关闭旧适配器可以屏蔽尚未执行的 UI 回调。

空 `fishId` 表示全局作用域。IMPORT、RESTORE、BACKUP 的 DATA_CHANGED 使用空编号；COMMENT、DELETE 的批注通知携带具体编号；IMPORT、RESTORE 的批注通知使用空编号。编号匹配不区分大小写。

COMMENT 会先发送 DATA_CHANGED，再发送同版本的 COMMENTS_CHANGED。不要只按全局版本去重而丢掉第二条通知；列表与详情是两个刷新目标。BACKUP 虽不改变鱼类内容也会增加审计事务版本，下一次修改应重新取得版本。

## Swing 接入方式

`com.fishscience.integration.SwingCollaborationAdapter` 实现 Listener；其 View 回调全部在 EDT。它提供：

- `setHasLocalDraft(boolean)`：有编辑草稿时禁止远程快照覆盖页面。
- `publishSnapshot(FishResult)`：异步在 EDT 应用列表；返回 `false` 表示快照过期、有草稿或连接已失效。
- `latestRevision()`：已观察到的最高版本，用于判定响应过期；它不是草稿已合并后的版本。
- 最近 1024 个聊天 ID 去重，避免发送响应与广播造成重复呈现。
- 默认最多 256 个待处理 UI 任务，可通过第二个构造参数配置。溢出会失效适配器并投递一次终止提示；此时应关闭客户端、新建实例并重新同步，不能只清草稿继续复用。
- `close()`：屏蔽旧连接尚未执行的数据、聊天、快照及终止提示；不能撤销已经执行中的 UI 代码。

下面是 View 的页面接点，`requestListReload` 等方法由前端控制器实现，必须合并重复刷新需求：

```java
SwingCollaborationAdapter adapter = new SwingCollaborationAdapter(new SwingCollaborationAdapter.View() {
    public void onDataChanged(DataChangedEvent event, boolean hasLocalDraft) {
        showRemoteVersion(event.revision());
        if (hasLocalDraft) showRemoteChangeHint();
        else requestListReload();
    }
    public void onCommentsChanged(CommentsChangedEvent event, boolean hasLocalDraft) {
        if (event.fishId().isEmpty() || event.fishId().equalsIgnoreCase(selectedFishId())) {
            requestSelectedDetailReload();
        }
    }
    public void onSnapshot(FishResult snapshot) {
        updateTableAndRememberSnapshotRevision(snapshot);
    }
    public void onChat(ChatMessage message) {
        appendChat(message);
    }
    public void onDisconnected(String reason) {
        closeOldClientAndShowDisconnected(reason);
    }
});
BackendClient client = new BackendClient(adapter);
// connect 放后台线程；登录成功后初始加载：
client.login(username, password).thenCompose(user -> client.list(FishQuery.all()))
        .thenCompose(adapter::publishSnapshot);
// 页面离开或退出：先 adapter.close()，再 logout/close 客户端。
```

可执行的真实网络与 EDT 示例在 `src/test/java/com/fishscience/server/CollaborationTest.java` 的 `testFrontendEdtHandoff`；无需窗口即可验证回调线程、自动查询、草稿保护、批注和聊天。

列表刷新最多保留一个在途请求；事件到达时设置“仍需刷新”标志，请求结束后若版本仍落后再刷新。不要在 EDT 中调用 `connect`、`Future.get` 或 `join`。详情 GET 还应捕获当前选中编号及连接代次，应用响应前再次确认编号、代次与版本，防止旧详情覆盖新选中记录。

## 修改、冲突与聊天

开始编辑时保留该资料快照的 `baseRevision`，保存时用它调用 `update`。不能直接使用 `adapter.latestRevision()` 作为旧草稿的预期版本，否则会跳过用户尚未处理的并发变化。`CONFLICT` 时保留草稿、读取新资料，让用户决定重新编辑或放弃；库不会静默合并或覆盖。

请求超时、断线或 MESSAGE_TOO_LARGE 不代表修改没有提交。先重新查询核对版本与编号，不自动重放修改。通知只在成功提交后产生，即使发起方的响应过大或连接已断，其他在线订阅者仍可收到通知；失败、冲突和重复请求不产生修改通知。

同一连接的版本通知按提交顺序递增。发送方的响应先入网络队列，但 Future 完成与 Listener 是不同线程，因此业务 Future continuation 和事件回调的执行先后不能作保证。

`client.chat(text)` 的返回值和 `onChat` 使用同一个消息 ID。推荐返回值只做发送状态确认，消息仅在 `onChat` 呈现；如果本地乐观显示，则按 ID 合并，不能再插入一次。断线期间的聊天不保存历史、不回放；资料和批注则通过重连后的 LIST/GET 补齐。

## 页面接入清单

| 现有页面职责 | 新接口接点 |
| --- | --- |
| 连接与服务端登录 | 新增服务端用户名/密码输入，`connect`、`login`；角色取认证结果 |
| 共享列表、查询、排序 | `list(FishQuery)` 与 `FishResult.revision`；DATA_CHANGED 合并刷新 |
| 共享增删改 | `create/update/delete(baseRevision, ...)`；显示错误码与冲突提示 |
| 详情、批注 | `get`、`addComment`；处理具体编号及全局 COMMENTS_CHANGED |
| 聊天 | `chat` 发送状态 + `onChat` 呈现；服务器身份和时间 |
| 导入导出、备份恢复 | 现有客户端 typed 方法；按服务端权限启用控件 |
| 日志 | `audit`、`securityLog`；只有管理员可调用 |
| 退出、重连 | 关闭旧适配器与客户端，新实例重新登录、LIST/GET；不复用失效实例 |

客户端按钮权限仅改善体验，不能替代服务端鉴权。后端领域模型使用 BigDecimal；前端如转换为旧 Fish 模型，应使用 `FishAdapter`，不能把显示 Double 再写回覆盖原始精度。

## 验收交接

自动验收已覆盖两个真实客户端、慢订阅者隔离、未登录/旧连接/登出后的事件隔离、失败无通知、并发顺序、批注重启、响应超限、断线重连与真实 EDT。测试结果见 [BACKEND_PLAN.md](BACKEND_PLAN.md)。

前端页面接入后的人工联调步骤：编辑员 A 与访客 B 分别登录正式服务器；A 新增后 B 列表刷新；B 添加批注后 A 详情更新；双向聊天均只显示一次；两位编辑员修改同一旧版本时一方收到冲突；B 离线期间 A 修改，B 重连后 LIST/GET 取得最新数据。编辑草稿期间收到通知应提示而不覆盖；最终在真实窗口检查布局、按钮状态和错误提示。