# MySQL 后端

使用 MySQL 8.4、JDK 21 和 Connector/J。Swing 仍通过正式服务器连接。鱼类资料、批注、操作审计、数据版本和服务器账号存入 MySQL。安全事件和业务备份继续写入 `--data` 指定的目录。

## 配置数据库

1. 创建一个专用空数据库，例如 `fishscience`，并在该库执行 [sql/mysql.sql](sql/mysql.sql)。为应用创建专用 MySQL 用户，授权该库的 `SELECT, INSERT, UPDATE, DELETE`。保留 MySQL 的 TLS 支持。
2. 将 Connector/J 的 JAR 放入 `data/mysql-jdbc/`。Windows 启动脚本会加载该目录下的驱动。
3. 在启动服务器的 PowerShell 中设置连接参数。按实际端口、库名和用户名调整。

```powershell
$env:FISHSCIENCE_MYSQL_URL = 'jdbc:mysql://127.0.0.1:3306/fishscience'
$env:FISHSCIENCE_MYSQL_USER = 'fishscience'
$env:FISHSCIENCE_MYSQL_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host 'MySQL application password' -AsSecureString)).Password
```

## 初始化与启动

已经体验过文件版时，停止正在运行的正式服务，然后执行迁移。原有账号密码、资料、批注、审计和版本会一起复制到空库。原来的运行文件继续保留。若文件版使用了自定义目录，两条命令都加上同一个 `--data=路径`。

```powershell
.\backend.bat --mysql --migrate-files
.\backend.bat --mysql
```

全新安装可使用 `.\backend.bat --mysql --init-accounts` 创建账号并导入样例，然后启动。初始化和迁移都要求应用表为空。看到 `BACKEND_READY 127.0.0.1:63043` 后，桌面端继续在「小组协作」页使用原来的服务器地址和账号。

数据库仍采用一个正式服务进程管理一个库。每次提交在同一个事务内检查版本并保存资料、批注和操作审计。体长以精确的十进制文本存储，保留原有任意精度和空值规则。当前实现按项目的快照方式批量提交，适用于课程规模。

## 集成验证

将环境变量指向单独的空测试库，在该库执行建表脚本。测试会写入合成账号和资料。重新运行时请使用另一个空测试库。

```powershell
.\build.bat
java -cp 'out;data/mysql-jdbc/*' com.fishscience.server.MySqlIntegrationTest
```

## 数据库图片

已有安装可以执行 sql/mysql-photos.sql 增加图片表。来源、下载、导入和客户端读取见 [数据库图片说明](docs/DATABASE_PHOTOS.md)。
