# 海洋鱼类信息管理系统

面向对象程序设计实践小组项目，包含 **Swing 本地工作区与正式后端多人协作**。使用 Java 21 + Swing 实现，可直接用 `javac` 编译运行。默认文件模式无需第三方库，MySQL 模式运行时需要 Connector/J。程序以“本地资料工作区 + 小组协作工作台”为核心，覆盖文件读写、增删改查、查询排序统计、详情展示、两鱼对比、角色权限、多人协作、聊天批注和日志。

![主界面](docs/screenshot-main.png)

![两鱼对比](docs/screenshot-compare.png)

![正式协作工作台](docs/screenshot-collab.png)

## 1. 功能

| 课程要求 | 实现 |
| --- | --- |
| 文件加载、保存、备份、恢复 | 打开/保存/另存为；备份到 `data/backups`；恢复前自动再备份；写入采用临时文件 + 原子替换，失败不破坏原文件 |
| 数据增、删、改、查、排序 | 表格选中记录后新增/修改/删除；关键词 + 所属科 + 生境组合查询；按编号/中文名/学名/科/生境/体长排序 |
| 点击每条数据展示详情 | 单击表格行，右侧展示标准八列、照片和批注；双击进入修改 |
| 选择两个鱼类对比 | 表格中按 Ctrl/Shift 选择两条，点击“两鱼对比”，逐字段对照并高亮差异 |
| 导出当前修改或查询结果 | “导出当前结果”只导出当前表格显示的记录，不改变正在编辑的文件，也不能覆盖该文件 |
| 连接服务器多人协作 | 正式协作页使用服务器账号登录；共享资料支持增删改查、实时刷新、版本冲突提示、导入导出和备份恢复，详情页展示档案与照片 |
| 鱼类批注与及时聊天 | 每条鱼独立批注；协作页群聊，Enter 发送、Shift+Enter 换行；服务器广播给其他在线客户端 |
| 角色登录、不同权限 | 本地演示账号控制本地窗口；服务器账号的 管理员/编辑员/访客 权限控制共享资料编辑、备份恢复和日志入口 |
| 服务器日志 | 管理员在协作页查看服务器操作审计与安全事件；旧只读演示服务器仍将日志写入 `data/server.log` |
| 分类统计 | 总条数、科数量、生境数量，以及按科/生境分组的数量；统计始终基于完整工作数据，不受查询过滤影响 |


## 正式后端进度

正式后端已实现账号认证、权限、共享业务、批注、导入导出、备份恢复与审计，并提供 Socket 服务器与异步 `BackendClient`。桌面“小组协作”页已接入正式客户端与 Swing 交接适配器，可完成登录、共享资料增删改查、批注、聊天、日志查看和冲突提示。正式入口 `backend.bat` 默认使用 `127.0.0.1:63043`，先运行 `backend.bat --init-accounts` 设置服务端账号；现有 `server.bat` 仍可启动旧只读演示服务器。

后端职责、四阶段计划、验收条件和数据库扩展准备见 [BACKEND_PLAN.md](BACKEND_PLAN.md)。文件仓库使用调用者指定目录中的 `state.xml` 和 `state.lock`，与前端本地 CSV 分开；初次加载真实样例，已有状态不重新导入。原子替换、版本检查、进程锁和业务权限已有独立测试；业务 API 见 [BACKEND_API.md](BACKEND_API.md)，网络启动、接口与资源限制见 [NETWORK_PROTOCOL.md](NETWORK_PROTOCOL.md)。资料版本通知、批注通知、聊天广播和 Swing EDT 交接适配器已经接入，联调约定见 [FRONTEND_HANDOFF.md](FRONTEND_HANDOFF.md)。

## 2. 运行

### 环境

- JDK 21（项目按 Java 21 编译，使用虚拟线程运行演示服务器）
- Windows 提供构建与运行脚本；其他平台可使用下方手动命令。第一阶段在 Windows + Oracle JDK 21.0.8 上验收。
- 无需 Maven/Gradle，无需下载依赖

### 编译并启动客户端

Windows 下双击或在命令行执行：

```bat
build.bat
run.bat
```

等价的手动命令：

```bash
mkdir -p out
javac --release 21 -encoding UTF-8 -d out $(find src -name "*.java")   # Git Bash / Linux
cp -R src/main/resources/. out/
java -cp out com.oceanfish.App
```

首次启动时会在当前目录创建 `data/`，写入 10 条演示鱼类数据。登录页手动输入以下演示账号密码（仅用于启动本地窗口，与正式服务器账号独立）：

| 账号 | 密码 | 角色 | 权限 |
| --- | --- | --- | --- |
| `admin` | `admin123` | 管理员 | 全部功能，含恢复备份、查看日志 |
| `editor` | `editor123` | 编辑员 | 新增/修改/删除/保存/备份/导出/对比/批注/聊天，不含恢复和日志 |
| `viewer` | `viewer123` | 访客 | 浏览、查询、详情、导出、对比、批注、聊天；不能修改资料 |

### 正式多人协作

正式服务支持 MySQL 存储。建表、驱动配置、迁移和启动见 [MYSQL_SETUP.md](MYSQL_SETUP.md)。下面是默认文件模式的启动方式。

首次使用先初始化服务器账号（会在终端中分别输入三个账号的密码）：

```bat
backend.bat --init-accounts
```

然后启动正式服务器：

```bat
backend.bat
```

默认监听 `127.0.0.1:63043`，数据写入 `data/server/`。看到 `BACKEND_READY` 后，启动两个客户端（可两次执行 `run.bat`），用本地演示账号进入主窗口，再分别打开“小组协作”页：

1. 服务器填 `127.0.0.1`，端口 `63043`，输入服务器账号 `admin`、`editor` 或 `viewer` 及初始化时设置的密码；
2. 管理员、编辑员可以新增/修改/删除共享资料，访客只读；每次提交后服务器更新版本并通知其他在线客户端；
3. 打开另一客户端的资料列表或点击“刷新”，确认修改、批注和聊天已同步；
4. 两人同时修改同一条资料时，后提交者会收到版本冲突提示，草稿保留；取消并刷新后可基于新版本重新编辑；
5. 管理员可查看服务器操作审计和安全事件；共享资料支持导入 CSV、导出当前结果、备份和恢复。

> 旧 `server.bat`（`127.0.0.1:63042`）为只读演示服务器，保留用于兼容旧测试与协议演示；桌面协作页连接的是 `backend.bat` 启动的正式服务器。共享数据使用 `state.xml`，不再使用网络 CSV 快照。

### 自检

```bat
test.bat
```

统一脚本重建后执行 17 个测试入口，任一失败立即返回非零退出码。其中 `SelfTest` 覆盖 10 组场景：角色权限、CSV 往返、重复编号拒绝、表单校验、查询/排序（未知体长始终最后）、统计、表格模型、服务层增删改查/导出/备份恢复、Socket 协议、客户端与演示服务器双人往返。统一验收结果（2026-12-18）：

```text
SelfTest: 10 passed, 0 failed
DataStoreTest: 9 groups passed
FishFileRepositoryTest: passed
FishAdapterTest: passed
FileStateRepositoryTest: 8 groups passed
AuthServiceTest: 8 groups passed
ExchangeTest: 8 groups passed (symbolic-link fixture skipped: Windows permission)
SharedFishServiceTest: 12 groups passed
NetworkProtocolTest: 6 groups passed
BackendClientTest: 10 groups passed
ServerResourceTest: 9 groups passed
BackendNetworkTest: 8 groups passed
CollaborationClientTest: 6 groups passed
BroadcastResourceTest: 2 groups passed
CollaborationTest: 8 groups passed
SwingCollaborationAdapterTest: 7 groups passed
All test suites passed.
```

可选的真实窗口截图检查（会启动窗口并写入 `docs/`）：

```bat
java -cp out com.oceanfish.UiSmoke
```

## 3. 数据文件与标准八列

本地工作文件是 UTF-8 CSV，固定八列：

```text
编号,中文名,学名,所属科,主要生境,最大体长(cm),物种笔记,来源
F0001,大黄鱼,Larimichthys crocea,石首鱼科,近岸,80.0,分布于西北太平洋……,https://fishdb.sinica.edu.tw/taxon/382473-fishdb
```

- **最大体长**允许为空/“未知”/“-”，界面显示“未知”，排序时始终放在最后；有值时按数值排序。
- 打开文件时先完整解析并校验，全部成功后才替换当前资料；失败不会破坏当前工作区。
- 保存/另存为写入成功后才清除“未保存”标记。
- 导出当前结果使用独立的 2 参数导出方法，若目标路径等于当前编辑文件会被拒绝。
- 备份目录 `data/backups`，文件名 `fish-backup-yyyyMMdd-HHmmss-SSS.csv`；恢复会先把当前资料自动备份，再载入所选备份。
- 批注存放在 `data/comments.csv`，操作日志存放在 `data/audit.csv`；两者独立于标准八列，避免破坏文件格式。
- 正式服务器状态保存在 `data/server/state.xml`，账号在 `data/server/accounts.properties`，备份在 `data/server/backups/`，安全日志在 `data/server/security.log`；这些运行文件已被 `.gitignore` 忽略。
- 旧只读演示服务器共享数据使用同样的八列 CSV，通过 Base64 放入 DATA 消息传输。
- 照片：应用内置 10 条种子资料的照片，本地资料页和正式共享详情页都会展示，并优先加载工作目录 `photos/` 下的 `<编号>.png`、`<编号>.jpg` 或 `<编号>.jpeg` 作为替换；没有照片时界面绘制占位图。内置照片来自 Wikimedia Commons，作者、许可与来源见 [docs/PHOTO_CREDITS.md](docs/PHOTO_CREDITS.md)。正式 MySQL 协作页可读取数据库图片与来源署名，入库步骤见 [数据库图片说明](docs/DATABASE_PHOTOS.md)。

## 4. 代码结构

```text
src/main/java/com/oceanfish/      Swing 前端
├── App.java                    程序入口：主题 → 数据目录 → 登录 → 主窗口
├── model/                      Fish / User / Role / Comment / AuditEntry / Stats
├── data/                       CSV 解析、鱼类/批注/日志存储、演示数据
├── service/                    校验、查询排序、业务服务（脏标记/备份/导出）
├── net/server/                 旧只读协作演示与协议
└── ui/
    ├── MainFrame.java          主窗口：菜单、工具栏、JTabbedPane、状态栏
    ├── LocalPanel.java         本地资料：查询/排序/表格/详情/CRUD/导出/对比入口
    ├── FishDetailPanel.java    右侧详情：资料/照片/批注
    ├── FishFormDialog.java     新增/修改表单与校验（含远端提交）
    ├── CompareDialog.java      本地与服务器两鱼逐字段对比
    ├── StatsPanel.java         分类统计
    ├── PhotoPanel.java         照片或 Java2D 占位图
    ├── CollabPanel.java        正式服务器连接、共享资料、批注、聊天、日志
    ├── RemoteInfoPanel.java    远端资料详情
    ├── RemoteCommentsPanel.java 远端批注
    ├── RemoteChatPanel.java    远端群聊
    ├── BackendErrors.java      后端错误码到界面提示的映射
    └── LogPanel.java           本地操作日志
src/main/java/com/fishscience/   正式后端
├── auth/                       账号认证与角色权限
├── model/service/              共享资料、批注、备份恢复、审计
├── persistence/repository/     state.xml 状态仓库与样例解析
├── protocol/client/server/     Socket 协议、异步客户端、正式服务器
├── adapter/                    SwingCollaborationAdapter
├── exchange/                   CSV 导入导出
└── integration/                前后端交接集成
src/test/java/
├── com/oceanfish/              本地前端自检与 UiSmoke
└── com/fishscience/            正式后端测试
```

## 5. 设计说明

- **Swing 组件与布局**：`JFrame` + `JMenuBar` + `JSplitPane` + `JTabbedPane` + `JPanel`，配合 `BorderLayout`、`FlowLayout`、`GridBagLayout`、`BoxLayout` 和 `CardLayout`；表格使用 `JTable` + 自定义 `AbstractTableModel`。
- **事件**：按钮 `ActionListener`、表格选择/双击、输入框 260ms 防抖、快捷键（Ctrl+F/S/O/N/E、Ctrl+Shift+A、Ctrl+T、Ctrl+1/2/3；管理员另有 Ctrl+4 操作日志，Delete、Enter）。
- **自绘与图片资源**：`Theme.GradientPanel`、`BrandMark`、`Avatar` 和占位图使用 Java2D 绘制；物种照片以 JPEG 资源随应用打包，本地 `photos/` 文件可覆盖内置照片。
- **角色权限**：本地窗口使用 `Role` 枚举的 `canEditData/canDeleteData/canBackup/canRestore/canViewLogs`；正式服务器使用 `Permission` 校验共享操作。菜单、工具栏、资料页和协作页都按当前身份启用控件，服务端仍会再次校验。
- **数据一致性**：服务层是唯一修改入口；所有增删改、打开、保存、备份、恢复、批注、导出都会写审计日志。CSV 写入使用同目录临时文件再 `ATOMIC_MOVE`，避免半写文件。
- **多人编辑**：正式服务器是共享资料的唯一写入方，按资料版本号提交；过期版本返回冲突，客户端保留草稿并提示刷新后再提交。资料变更、批注和聊天通过服务器事件广播。
- **查询与统计分离**：查询只改变表格显示；统计调用 `service.stats()`，始终基于完整 `fish` 列表，符合“统计基于完整工作数据”的要求。
- **网络线程**：正式页面通过 `BackendClient` 异步请求和 `SwingCollaborationAdapter` 回调，统一用 `SwingUtilities.invokeLater` 切回 EDT；连接、刷新、批量请求和断线均有状态保护。旧 `FishClient` 仅保留用于只读协议演示和旧测试。
- **未知体长**：排序比较器先按 `maxLengthCm == null` 分组，未知组永远在后，再在已知组内按数值升/降序，避免 `null` 被当成 0 排到最前。

## 6. 已知限制

- 正式服务器以本地文件保存状态，适合课程验收；默认不启用 TLS，不应直接暴露到不可信网络。
- 桌面本地登录仍是课程演示用的固定账号，只控制本地工作区；共享资料由正式服务器账号认证与授权。
- 内置照片仅用于本地展示，不参与正式服务器同步；新增物种没有照片时显示自绘占位图，可通过工作目录 `photos/` 补充；照片来源与许可见 [docs/PHOTO_CREDITS.md](docs/PHOTO_CREDITS.md)。
- 旧 `server.bat` / `DemoFishServer` 保留作只读兼容和旧测试，不是当前桌面协作页使用的服务器。
- 数据目录默认是启动时的当前目录下 `data/`；如从其他目录启动，可用 `-Doceanfish.data=绝对路径` 指定。

## 7. 分支说明

本前端实现已合并到 `main`；`develop_cer` 保留为前端开发分支，包含手动登录与内置物种照片改动。两个分支均包含完整的 Swing 工程、自检和截图。

`src/main/resources/photos/` 存放内置物种照片，`docs/PHOTO_CREDITS.md` 记录作者、许可和原始来源。
