# MyRSS Android 0.1.1 — 原 App 查看原文

基于 MyRSS 0.1.0，包名仍为 `app.myrss`，versionCode 为 2。使用原 debug 签名，可覆盖安装并保留账号、本地文章和阅读状态；不要先卸载旧版。

阅读页底部新增“在哔哩哔哩打开”“在贴吧打开”“在小红书打开”按钮。它们使用受限包名的 Android VIEW Intent，不受默认浏览器选择影响；保留“网页原文”入口。未安装对应 App、链接无法处理或系统拒绝启动时，显示提示，用户可选择网页原文。普通 RSS 文章仍提供“查看原文”。

路由依据原文 URL 的真实域名和受支持的内容编号，不能由 feed 的 platform 字段、任意 intent:// URI 或伪装域名指定可执行动作。小红书链接保留来源访问参数；B 站保留 BV 号、分 P、时间及短链接。B 站标准版优先，也尝试已安装的 Play/HD/概念版；不会通过不受限的隐式 Intent 将 App 按钮交给浏览器。

实现参考：

- [Android 官方：跨 App 打开 URL 与包可见性](https://developer.android.com/training/package-visibility/use-cases)；直接 startActivity，捕获无处理器异常，不枚举所有已安装应用。
- [小红书官方深链接](https://pages.xiaohongshu.com/activity/deeplink)。
- [B 站官方移动页链接构造脚本](https://s1.hdslb.com/bfs/static/jinkela/mstation-video-h5-new/1.mstation-video.46025752bcb740f39598330ffbf3fe4dacab1068.js)。

构建使用既有 Android SDK 35、Gradle 8.11.1 和缓存；任务 `assembleDebug testDebugUnitTest lintDebug`。本目录是本次修改的可构建工作副本，源代码改动也会同步回原 MyRSS 项目，供后续迭代使用。

验证包含原有 8 项协议测试及新增 6 项原 App 路由测试：B 站 BV/动态/专栏/短链、贴吧回帖、小红书访问参数、伪装域名拒绝、失败回退和成功后停止尝试。当前未连接安卓设备，平台 App 的最终接收行为仍需在安装了对应 App 的手机上验证。
