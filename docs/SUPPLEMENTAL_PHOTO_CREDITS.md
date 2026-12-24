# 补充数据库图片来源

本次补齐 F0001 至 F0007 的七张图片，均为本次新下载的 iNaturalist 图片，并经 GBIF 公开记录关联到对应物种。原有 F0008 至 F0010 的三张 NOAA 来源图片继续保留。

每条记录都核对了 iNaturalist API 的研究级状态（quality_grade=research）、当前学名和图片授权。iNaturalist 的研究级记录代表公众观察的社区鉴定结果，来源及作者按原记录保存。GBIF 是收录平台，照片版权归表中的摄影者。

下载采用提供方的 large 版本，保存下载字节。图片的来源页、原图地址、摄影者、许可和 SHA-256 校验值已随图片一起存入 MySQL。

## 逐图记录

| 编号 | 学名 | 作者 | 许可 | GBIF 记录 | 原始观察 |
| --- | --- | --- | --- | --- | --- |
| F0001 | Larimichthys crocea | castle_pendragon | [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/) | [记录 6178720912](https://www.gbif.org/occurrence/6178720912) | [观察 342365190](https://www.inaturalist.org/observations/342365190) |
| F0002 | Pagrus major | Baixun Xun | [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/) | [记录 5938107575](https://www.gbif.org/occurrence/5938107575) | [观察 333110701](https://www.inaturalist.org/observations/333110701) |
| F0003 | Acanthopagrus schlegelii | Paulo Mascaretti | [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/) | [记录 6131261432](https://www.gbif.org/occurrence/6131261432) | [观察 334587564](https://www.inaturalist.org/observations/334587564) |
| F0004 | Epinephelus coioides | Dr Kelly-Anne Masterman | [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/) | [记录 5938275088](https://www.gbif.org/occurrence/5938275088) | [观察 333099728](https://www.inaturalist.org/observations/333099728) |
| F0005 | Amphiprion ocellaris | Rui | [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/) | [记录 5938173600](https://www.gbif.org/occurrence/5938173600) | [观察 333572810](https://www.inaturalist.org/observations/333572810) |
| F0006 | Chaetodon auriga | Matthew Morgan | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) | [记录 5938066657](https://www.gbif.org/occurrence/5938066657) | [观察 333642798](https://www.inaturalist.org/observations/333642798) |
| F0007 | Hippocampus kuda | afguemas | [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/) | [记录 5938046640](https://www.gbif.org/occurrence/5938046640) | [观察 333104355](https://www.inaturalist.org/observations/333104355) |

五张图片采用 CC BY-NC 4.0，黑棘鲷图片采用 CC0 1.0，丝蝴蝶鱼图片采用 CC BY 4.0。分发图片时应保留逐图署名和许可链接，课程演示使用范围与各图许可保持一致。

## 获取与导入

来源清单位于 `src/main/resources/data/supplemental_photo_sources.csv`。

```powershell
.\scripts\fetch-supplemental-photos.ps1
java -cp 'out;data/mysql-jdbc/*' com.fishscience.server.PhotoImportMain data/supplemental-photos/manifest.csv
```

导入使用 MYSQL_SETUP.md 中的 MySQL 环境变量。图片写入 `fish_photo.image_bytes`，现有导入工具会核对物种学名并以整批事务保存。

本次数据库核对结果为 10 个种子物种均有图片，10 条图片的字节校验值与存储值一致，物种学名一致。原三张 NOAA 图片的校验值保持一致。

## 排除记录

既有内置大黄鱼照片的 Commons 原页明确标注无法确定是大黄鱼或小黄鱼。本次给大黄鱼使用了经 GBIF 收录且 iNaturalist 当前鉴定为 Larimichthys crocea 的替代记录。[被排除的候选说明](https://commons.wikimedia.org/wiki/File:Yellow_croaker_(Larimichthys).jpg)

Commons 下载曾返回 429 限流，本次七张最终采用其他可访问的公开记录。
