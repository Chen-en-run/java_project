# 鱼类数据读取逻辑设计

## 1. 目标与范围

Java 服务器端从 `src/main/resources/data/fish_real.txt` 读取初始鱼类资料并校验，通过 Socket 向 Java GUI 客户端提供数据操作。现有 `FishFileRepository` 保持只读，负责初始文件加载、解析、校验和查询。第一阶段新增 `persistence` 包负责运行时状态与原子版本提交；第二阶段已通过独立业务服务实现正式共享 CRUD、导入导出、备份和恢复；第三阶段已通过正式 Socket 服务器和 Java 客户端接入，第四阶段已增加提交后的资料与批注通知及聊天广播。已有 Swing 本地功能与正式共享后端应分别验收。

## 2. 读取流程

```text
服务端启动/导入
  └── 读取初始文件或导入文件
       └── 以 UTF-8 打开并校验
            └── 转换为鱼类记录
                 └── 写入服务器端唯一数据仓库
                      └── Service 处理客户端请求
                           └── Socket 返回结果

客户端修改
  └── 发送带身份和操作类型的请求
       └── 服务端认证、授权和校验
            └── 执行并发安全的持久化写入
                 └── 记录日志并返回结果
```

文件读取及校验失败时应明确报错并阻止应用以不完整数据启动；不能静默丢弃错误记录。

## 3. 组件职责

- `AbstractFish`（`model`）：保存鱼类记录的共同字段。
- `Fish`（`model`）：可实例化的鱼类数据对象；`maxLengthCm` 使用可空的 `BigDecimal`，空值保持为 `null`，不转换为 `0`。
- `FishFileRepository`（`repository`）：当前负责打开文件、逐行解析和校验；目前数据只读并保存在不可变集合中。
- `FishDataLoadException`（`repository`）：报告文件读取或数据校验失败。
- `SharedFishService`（第二阶段已实现）：负责权限、查询、排序、比较和数据变更；不复用 Swing 本地 `FishService` 的内存修改流程。
- `StateRepository`：为未来数据库准备的快照与事务契约。
- `FileStateRepository`：第一阶段的 XML 运行时状态实现，写锁内检查版本，原子提交后更新内存；使用目录级进程锁。
- `FishAdapter`：按字段名称转换后端与 Swing 模型，保持来源、描述和未知体长。
- 文件业务：`SharedFishService` 通过状态仓库与 `BackupStore` 实现导入、导出、备份和安全恢复；`FishCsvCodec` 保留 BigDecimal 精度。
- `BackendServer`（第三阶段已实现）：接收客户端消息，将合法操作委托给 Service，再返回结果；不负责解析数据文件。

解析入口接受 `Reader`，便于使用内存文本进行测试；Repository 同时提供 classpath 和 `Path` 文件读取入口。

## 4. 文件位置与编码

初始样例位于 `src/main/resources/data/fish_real.txt`，可通过 classpath 读取。该目录适合打包只读的初始数据，不适合作为运行时的可写数据目录。

服务器运行时应使用唯一、可写且受服务器控制的数据存储。不能让多个客户端各自修改本地副本，也不应直接覆盖打包在应用中的 resources 文件。

多人并发编辑时，推荐用数据库事务或服务器端文件锁/版本校验防止覆盖彼此修改。数据量虽小，但每次写入也应保证原子性：先写临时文件并校验，再替换正式文件；备份和恢复同样由服务器执行。若使用数据库，文件加载/保存可以定义为导入/导出，而备份恢复应采用一致的数据库快照方案。

文件使用 UTF-8。若首行带 UTF-8 BOM，应在校验表头前去除 BOM。

## 5. 解析和校验规则

文件表头和字段顺序为：

```text
id|nameCn|scientificName|family|habitat|maxLengthCm|sourceRef|description
```

实现按以下规则处理：

1. 第一条非空行必须与预期表头及顺序一致；支持去除 UTF-8 BOM。
2. 空行跳过；其余每行必须恰好包含 8 列。
3. 使用 `split("\\|", -1)` 分列，保留末尾空字段；字段外侧空白可去除，描述中的内部空格和标点应保留。
4. 当前格式没有定义转义或引号规则，因此字段值不能包含字面量 `|`。若未来需要支持，应改用有明确引用规则的 CSV/TSV 格式及解析库。
5. `id`、`nameCn`、`scientificName`、`family`、`habitat`、`sourceRef` 和 `description` 必须非空。
6. `id` 在整个文件中必须唯一。
7. `maxLengthCm` 允许为空；非空时必须能解析为正数。不能从 `description` 推导或填补该字段。
8. `sourceRef` 必须是有效的 HTTP 或 HTTPS URL。
9. 发生行数据错误时，异常信息包含来源、行号和字段或错误类型；不输出整段科普描述。

当前数据中鲸鲨和黄鳍金枪鱼的体长字段为空，应原样读取为 `null`。黄鳍金枪鱼描述中的叉长数值不得自动填入通用体长字段。

## 6. 启动、查询和文件操作

- 初始文件导入时完整读取、解析和校验；错误必须指出文件及行号，不能静默跳过记录。
- 客户端的增删改查请求只能通过服务器执行；每次成功修改都应持久化后再返回成功。
- 导出当前修改或查询结果时，应明确导出范围和字段格式，并使用 UTF-8。
- 备份应包括恢复系统所需的完整数据；恢复前先备份当前状态，并校验待恢复数据。
- 恢复成功后，服务器应让后续查询看到一致的新数据；失败时不得留下部分恢复状态。
- 文件型存储应通过锁或版本号处理并发写入；数据库型存储使用事务和并发控制。

## 7. 错误处理约定

建议将错误区分为：

- **文件不可读或缺失**：报告配置路径和底层原因，应用启动失败。
- **表头不匹配**：报告预期字段顺序及实际表头。
- **行格式错误**：报告行号、预期列数和实际列数。
- **字段错误**：报告行号、字段名及错误类型，例如非法数值、空必填字段或重复 ID。

不要捕获异常后返回空列表，也不要跳过坏行后继续提供看似成功的结果。

## 8. 测试

`src/test/java/com/fishscience/repository/FishFileRepositoryTest.java` 是无第三方依赖的可执行测试，覆盖当前已实现的实际数据及 classpath 读取、空体长、BOM、空行、描述文本保留、表头和列数错误、空必填字段、非法或非正体长、重复 ID、非法来源 URL及空数据文件。新增 `DataStoreTest`、`FishAdapterTest` 和 `FileStateRepositoryTest` 覆盖本地数据层、字段映射、原子状态提交、版本并发和目录锁；第二阶段的 `AuthServiceTest`、`ExchangeTest` 与 `SharedFishServiceTest` 已覆盖正式权限、文件业务、安全恢复和失败不改变状态。

在项目根目录执行统一构建和无界面验收：

```powershell
.\test.bat
```

构建会复制 `src/main/resources` 到 `out`，保证 classpath 初始数据可用。也可以在构建后只执行读取测试：

```powershell
java -cp out com.fishscience.repository.FishFileRepositoryTest
```

运行状态不写入 resources。文件仓库的目录由调用者传入，后续正式服务器将默认使用 `data/server/`，与 Swing 本地 `data/fish.csv` 区分。`state.xml` 保存鱼类、批注、审计和版本，外部导入导出继续使用明确的 CSV 字段合同。数据库替换点详见 [后端实施计划](BACKEND_PLAN.md)。