# MyRSS 0.1.6：紧凑横排、顶部收起、自适应图标

参考用户提供的 B 站列表截图：左侧 16:9 缩略图，右侧两行标题、作者及一行元信息。缩略图宽度随容器调整到 96–124 dp；普通条目约 90–110 dp 高，大字体时自然增高。无图文章保留单行摘要。移除大封面、列表头像及卡片大间距，使用直角全宽条目与细分隔线，原图原色不做滤镜处理。

阅读列表观察真实的竖向用户拖动：上滑累计 24 dp 隐藏标题、搜索、分类和阅读筛选，下拉 16 dp 恢复。不消费滚动，不从程序滚动/布局变化猜方向，避免收起动画引起反复展开。底部导航与系统状态栏保留安全区域。空列表自动展开筛选，防止未读清空后无法切换。原筛选、搜索词和滚动位置继续保存。

左右快捷操作从宽度 55% 调整为 45%，最小距离由 112 dp 改为 96 dp；仍在松手回调严格检查实际距离，快速短甩不会绕过门槛。

图标问题：原来只有含整个背景的旧式单层 vector，没有自适应/圆形/主题图标配置，且圆点与内弧过近。现拆分背景与透明前景，修正 RSS 图形间距，配置 mipmap 基础资源、Android 8+ adaptive icon、Android 13+ monochrome，并设置 roundIcon。主要图形位于安全区域；按源码路径生成的预览验证圆形与圆角遮罩无前景裁切。

参考：[Android 自适应图标](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive)、[Compose 滚动](https://developer.android.com/develop/ui/compose/touch-input/scroll/scroll-modifiers)。

versionCode=7，包名和签名保持不变，可覆盖安装保留账号、本地记录和云端收藏。28 项 JVM 回归测试、Android lint 和 APK 签名验证；无可连接的安卓设备，最终行高、手势及桌面图标仍需真机确认。
