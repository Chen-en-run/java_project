# 海洋鱼类信息管理系统

面向对象程序设计实践小组项目，包含 **Swing 本地工作区、只读协作演示与正式后端基础**。使用 Java 21 + Swing 实现，不依赖第三方库，可直接用 `javac` 编译运行。程序以“本地资料工作区 + 小组协作工作台”为核心，覆盖文件读写、增删改查、查询排序统计、详情展示、两鱼对比、角色权限、聊天批注和日志。

![主界面](docs/screenshot-main.png)

![两鱼对比](docs/screenshot-compare.png)

## 1. 已有本地与演示功能

| 课程要求 | 实现 |
| --- | --- |
| 文件加载、保存、备份、恢复 | 打开/保存/另存为；备份到 `data/backups`；恢复前自动再备份；写入采用临时文件 + 原子替换，失败不破坏原文件 |
| 数据增、删、改、查、排序 | 表格选中记录后新增/修改/删除；关键词 + 所属科 + 生境组合查询；按编号/中文名/学名/科/生境/体长排序 |
| 点击每条数据展示详情 | 单击表格行，右侧展示标准八列、照片和批注；双击进入修改 |
| 选择两个鱼类对比 | 表格中按 Ctrl/Shift 选择两条，点击“两鱼对比”，逐字段对照并高亮差异 |
| 导出当前修改或查询结果 | “导出当前结果”只导出当前表格显示的记录，不改变正在编辑的文件，也不能覆盖该文件 |
| 连接服务器多人协作 | 填写服务器地址、端口、昵称连接；后台线程自动接收共享资料、通知和聊天；支持刷新和下载完整资料 |
| 鱼类批注与及时聊天 | 每条鱼独立批注；协作页群聊，Enter 发送、Shift+Enter 换行 |
| 角色登录、不同权限 | 管理员/编辑员/访客三种角色，界面按钮和菜单按权限启用/禁用 |
| 服务器日志 | 演示服务器把连接、刷新、聊天、停止等写入 `data/server.log`；客户端可查看 |
| 分类统计 | 总条数、科数量、生境数量，以及按科/生境分组的数量；统计始终基于完整工作数据，不受查询过滤影响 |


## 正式后端进度

第一阶段已补齐 `com.oceanfish.data`、修复源码数据包被 `.gitignore` 忽略的问题，新增模型适配与 `com.fishscience.persistence` 状态仓库。第二阶段已实现正式后端的账号认证、权限、共享业务、批注、导入导出、备份恢复与审计；第三阶段已提供正式 Socket 服务器与异步 `BackendClient`。正式入口 `backend.bat` 默认使用 `127.0.0.1:63043`，先运行 `backend.bat --init-accounts` 设置服务端账号；现有 `server.bat` 仍启动只读演示服务器。

后端职责、四阶段计划、验收条件和数据库扩展准备见 [BACKEND_PLAN.md](BACKEND_PLAN.md)。文件仓库使用调用者指定目录中的 `state.xml` 和 `state.lock`，与前端本地 CSV 分开；初次加载真实样例，已有状态不重新导入。原子替换、版本检查、进程锁和业务权限已有独立测试；业务 API 见 [BACKEND_API.md](BACKEND_API.md)，网络启动、接口与资源限制见 [NETWORK_PROTOCOL.md](NETWORK_PROTOCOL.md)。第四阶段已实现资料版本通知、批注通知和聊天广播，并提供 Swing EDT 交接适配器。当前原页面尚未接入新客户端；接点与联调清单见 [FRONTEND_HANDOFF.md](FRONTEND_HANDOFF.md)。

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

首次启动时会在当前目录创建 `data/`，写入 10 条演示鱼类数据。演示账号：

| 账号 | 密码 | 角色 | 权限 |
| --- | --- | --- | --- |
| `admin` | `admin123` | 管理员 | 全部功能，含恢复备份、查看日志 |
| `editor` | `editor123` | 编辑员 | 新增/修改/删除/保存/备份/导出/对比/批注/聊天，不含恢复和日志 |
| `viewer` | `viewer123` | 访客 | 浏览、查询、详情、导出、对比、批注、聊天；不能修改资料 |

### 小组协作演示

先启动演示服务器：

```bat
server.bat
```

默认监听 `127.0.0.1:63042`，共享 `sample-data/server-fish.csv`（不存在时自动生成 10 条演示资料），日志写入 `data/server.log`。

然后启动两个客户端（可两次执行 `run.bat`），分别用不同账号登录，进入“小组协作”页：

1. 服务器填 `127.0.0.1`，端口 `63042`，昵称随意；
2. 点击“连接”；
3. 在聊天框发送消息，另一个客户端会自动收到；
4. 点击“刷新资料”获取服务器快照；点击“下载完整资料”把共享资料保存为本地 CSV（标准八列，可回到“本地资料”页打开）。

> 当前 `DemoFishServer` 是课程演示用的**只读共享**服务器，资料修改仅发生在本地工作区。正式后端将在保留旧客户端只读兼容的基础上扩展认证、请求编号、共享写入和版本冲突接口；共享编辑需要前端接入新的 Java 客户端接口。

### 自检

```bat
test.bat
```

统一脚本重建后执行 16 个测试入口，任一失败立即返回非零退出码。其中 `SelfTest` 覆盖 10 组场景：角色权限、CSV 往返、重复编号拒绝、表单校验、查询/排序（未知体长始终最后）、统计、表格模型、服务层增删改查/导出/备份恢复、Socket 协议、客户端与演示服务器双人往返。第四阶段统一验收结果（2026-12-11）：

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
- 服务器共享数据使用同样的八列 CSV，通过 Base64 放入 DATA 消息传输。
- 照片可选：把图片命名为 `<编号>.png`（也支持 `.jpg/.jpeg`）放到工作目录下的 `photos/`；没有照片时界面绘制占位图。

## 4. 代码结构

```text
src/main/java/com/oceanfish/
├── App.java                    程序入口：主题 → 数据目录 → 登录 → 主窗口
├── model/                      Fish / User / Role / Comment / AuditEntry / Stats
├── data/                       CSV 解析、鱼类/批注/日志存储、演示数据
├── service/                    校验、查询排序、业务服务（脏标记/备份/导出）
├── net/                        Socket 客户端与一行式 CSV 协议
├── server/                     课程演示用只读协作服务器
└── ui/
    ├── Theme.java              配色、字体、按钮、表格样式、Java2D 渐变/品牌标记
    ├── LoginDialog.java        角色登录
    ├── MainFrame.java          主窗口：JMenuBar + 品牌栏 + 工具栏 + JTabbedPane + 状态栏
    ├── LocalPanel.java         本地资料：查询/排序/表格/详情/CRUD/导出/对比入口
    ├── FishTableModel.java     表格模型（六列展示，八列数据在详情中完整呈现）
    ├── FishDetailPanel.java    右侧详情：资料/照片/批注
    ├── FishFormDialog.java     新增/修改表单与校验
    ├── CompareDialog.java      两鱼逐字段对比
    ├── StatsPanel.java         分类统计
    ├── PhotoPanel.java         照片或 Java2D 占位图
    ├── CollabPanel.java        服务器连接、共享表格、下载、聊天、服务器日志
    └── LogPanel.java           本地操作日志
src/test/java/com/oceanfish/
├── SelfTest.java               无界面自检
└── UiSmoke.java                可选真实窗口截图检查
```

## 5. 设计说明

- **Swing 组件与布局**：`JFrame` + `JMenuBar` + `JSplitPane` + `JTabbedPane` + `JPanel`，配合 `BorderLayout`、`FlowLayout`、`GridBagLayout`、`BoxLayout` 和 `CardLayout`；表格使用 `JTable` + 自定义 `AbstractTableModel`。
- **事件**：按钮 `ActionListener`、表格选择/双击、输入框 260ms 防抖、快捷键（Ctrl+F/S/O/N/E、Ctrl+Shift+A、Ctrl+T、Ctrl+1/2/3；管理员另有 Ctrl+4 操作日志，Delete、Enter）。
- **自绘**：`Theme.GradientPanel`、`BrandMark`、`Avatar`、`PhotoPanel` 使用 Java2D 绘制，避免依赖图片资源。
- **角色权限**：`Role` 枚举集中定义 `canEditData/canDeleteData/canBackup/canRestore/canViewLogs`；主窗口、菜单、工具栏、资料页三处共同约束，避免只藏按钮不校验。
- **数据一致性**：服务层是唯一修改入口；所有增删改、打开、保存、备份、恢复、批注、导出都会写审计日志。CSV 写入使用同目录临时文件再 `ATOMIC_MOVE`，避免半写文件。
- **查询与统计分离**：查询只改变表格显示；统计调用 `service.stats()`，始终基于完整 `fish` 列表，符合“统计基于完整工作数据”的要求。
- **网络线程**：`FishClient` 在后台线程收消息，Swing 页面统一用 `SwingUtilities.invokeLater` 切回 EDT；断线、错误、通知均有回调。
- **未知体长**：排序比较器先按 `maxLengthCm == null` 分组，未知组永远在后，再在已知组内按数值升/降序，避免 `null` 被当成 0 排到最前。

## 6. 已知限制

- 演示服务器为只读共享，正式的多用户并发写、冲突合并需要后端小组实现；前端已把网络层与 UI 解耦，替换 `DemoFishServer` 即可。
- 登录为课程演示用的本地固定账号，没有连接用户数据库；正式系统应改为后端认证。
- 照片为可选本地资源，仓库不包含版权图片；无照片时显示自绘占位图。
- 数据目录默认是启动时的当前目录下 `data/`；如从其他目录启动，可用 `-Doceanfish.data=绝对路径` 指定。

## 7. 分支说明

本前端实现已合并到 `main`；`develop_cer` 保留为前端开发分支。两个分支均包含完整的 Swing 工程、自检和截图。
