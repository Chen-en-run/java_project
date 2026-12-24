# 数据库图片存储与来源

正式 MySQL 后端可保存图片原始字节。图片位于 `fish_photo.image_bytes`（MEDIUMBLOB），每张同时保存物种编号、学名、媒体类型、作者、来源页、原图地址、授权说明、下载记录时间及 SHA-256 校验值。当前原图上限为 2 MiB，仅接收 JPEG 或 PNG。

## 首批三张来源

| 资料编号 | 学名 | 图片及署名 | 获取位置 |
| --- | --- | --- | --- |
| F0008 | Mola mola | 翻车鲀实拍，NOAA Fisheries/Andy Ostrowski | [NOAA 沿岸科考日志](https://www.fisheries.noaa.gov/science-blog/southeast-scientist-invited-west-coast-pelagic-species-survey) |
| F0009 | Rhincodon typus | 鲸鲨实拍，NOAA Fisheries/Bernardo Alps | [NOAA HICEAS 2017 科考日志](https://www.fisheries.noaa.gov/science-blog/photo-journal-whales-and-dolphins-across-hawaiian-archipelago) |
| F0010 | Thunnus albacares | NOAA NURP 黄鳍金枪鱼实拍，Commons 修订版署名 Grolltech | [Wikimedia Commons 的 NOAA 原图存档及授权记录](https://commons.wikimedia.org/wiki/File:Yellowfin_tuna_nurp.jpg) |

前两张直接下载自 NOAA 官方媒体地址，第三张使用明确标为美国政府公共领域作品的 NOAA 原图公开存档。原始来源、署名和修改说明均随图片入库。[NOAA 图片使用政策](https://www.fisheries.noaa.gov/national/about-us/website-policies-and-disclaimers)

本次核对过中央研究院台湾鱼类数据库的逐图授权，但本机下载请求被网站 IP 封锁页面拒绝，首批三张采用上表中可访问的来源。数据库现已补齐十个种子物种的图片。新增七张来自 GBIF 收录的 iNaturalist 研究级公众观察，逐图作者、来源和许可见 [补充图片来源](SUPPLEMENTAL_PHOTO_CREDITS.md)，其中五张为 CC BY-NC 4.0，课程展示需遵守非商业使用及署名条件。应用内置图片的来源记录见 [PHOTO_CREDITS.md](PHOTO_CREDITS.md)。

## 升级与导入

新安装执行完整的 `sql/mysql.sql`。已有 MySQL 安装使用管理员在应用库执行 `sql/mysql-photos.sql`，增加图片表。

下载和导入步骤在项目根目录运行。MySQL 环境变量与 [MYSQL_SETUP.md](../MYSQL_SETUP.md) 相同。

```powershell
.\scripts\fetch-source-photos.ps1
.\build.bat
java -cp 'out;data/mysql-jdbc/*' com.fishscience.server.PhotoImportMain data/source-photos/manifest.csv
```

图片地址与许可记录位于 `src/main/resources/data/photo_sources.csv`。下载脚本将图片及清单写入 `data/source-photos/`。导入前会检查图像格式、尺寸和大小，检查编号及学名是否对应现有资料，并用一个事务保存整批图片。同一编号再次导入会更新图片，失败时整批撤销。

## 客户端读取

已登录客户端调用 `BackendClient.photo(id)`，返回图片及来源信息，缺图时返回空结果。协议命令为 `PHOTO`，参数为鱼类编号。服务器先检查读取权限与资料存在性，再读取图片。校验值不匹配的图片会报告错误。

「小组协作」的照片页会异步取得数据库图片，加载完成后显示来源署名。鼠标停在图片上可查看来源页和许可信息。图片尚未加载或数据库缺图时，页面使用既有本地及内置图片。数据库中的学名需要与当前鱼类学名一致，防止复用编号后展示错误物种。

当前图片由本地导入工具维护，导入后重新选中资料或刷新即可读取。图片存储独立于鱼类快照，常规资料修改会保留图片；已删除物种的图片留在图片表，读取入口依当前鱼类存在性和学名进行限制。已有 XML 业务备份覆盖资料和批注，MySQL 图片另随数据库备份。

## 验证命令

```powershell
.\test.bat
java -cp 'out;data/mysql-jdbc/*' com.fishscience.server.PhotoStorageTest mysql
```

第一个命令包含图片格式、不可变字节、校验值和协议往返检查。第二个命令需要独立空测试库，以及故障注入约束 `CHECK(caption <> 'reject-transaction')`，覆盖 MySQL 整批回滚、两客户端取图、登录权限和重开持久化。