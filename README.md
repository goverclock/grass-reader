# grass

支持 Android 和 Windows 的个人 RSS / Atom 阅读器。两端连接同一个 grass 账号，同步订阅、分组、阅读状态和收藏。

| 目录 | 用途 |
| --- | --- |
| [myrss-android](myrss-android/README.md) | Android 客户端，保留原工程目录名。运行 `./myrss-android/build.ps1` 构建、测试和检查。 |
| [grass-windows](grass-windows/README.md) | Windows 客户端。运行 `./grass-windows/build.ps1` 构建。 |
| [collector](myrss-android/collector/README.md) | 批次准备、归档发布和采集状态同步工具。 |

服务端独立部署。仓库不包含个人订阅数据、采集存档、登录凭据或签名私钥。
