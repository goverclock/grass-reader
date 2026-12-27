# grass

支持 Android 和 Windows 的个人 RSS / Atom 阅读器。两端连接同一个 grass 账号，同步订阅、分组、阅读状态和收藏。

| 目录 | 用途 |
| --- | --- |
| [myrss-android](myrss-android/README.md) | Android 客户端，保留原工程目录名。运行 `./myrss-android/build.ps1` 构建、测试和检查。 |
| [grass-windows](grass-windows/README.md) | Windows 客户端。运行 `./grass-windows/build.ps1` 构建。 |
| [collector](myrss-android/collector/README.md) | 批次准备、归档发布和采集状态同步工具。 |

服务端独立部署。仓库不包含个人订阅数据、采集存档、登录凭据或签名私钥。

## 许可

本项目原创代码和文档采用 [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE)，版权归 goverclock 所有。该许可包含针对 Anthropic 等所列主体的排除条款，详见[许可原文](https://github.com/the-shop/mitnc/blob/main/versions/MITNC-1.0/LICENSE)。

第三方组件遵循各自的许可。Windows 客户端附带的 dwebp 请参阅 [libwebp 许可](grass-windows/vendor/libwebp-COPYING)及[专利声明](grass-windows/vendor/libwebp-PATENTS)。
