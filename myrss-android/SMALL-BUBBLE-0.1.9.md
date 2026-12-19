# MyRSS 0.1.9：小图标悬浮球

按用户要求移除悬浮球的 × 按钮与“返回”文字，直接使用 App 自适应启动图标资源 `R.mipmap.ic_launcher`。整个悬浮窗口从 80×72dp 缩小到 40×40dp，没有额外容器或空白区域。点击返回原文章、拖动与屏幕边界限制继续保留，返回 MyRSS 后自动收起。系统通知与设置页仍可关闭本功能，授权说明与通知文案同步更新。

仅调整 Android 展示，不新增服务器进程或资源依赖。versionCode=10，沿用既有包名和签名，可覆盖安装。

验证使用 assembleDebug、testDebugUnitTest（既有 38 项测试）、lintDebug 及 APK 签名一致性检查。未连接 Android 真机，最终尺寸和系统图标遮罩需手机体验。
