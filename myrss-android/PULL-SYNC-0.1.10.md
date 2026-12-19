# MyRSS 0.1.10：列表顶部下拉同步

阅读列表滚动到最顶部且顶部标题／筛选完全展开后，继续下拉达到 Material 默认距离并松手，触发完整同步。刷新圈显示实际同步状态；已有同步运行时不重复发起，手势与标题栏“同步”共用入口。空列表、未读清空及收藏列表同样支持下拉，原筛选与位置不重置。

使用现有 Repository.sync()：refresh → queueMissingFavorites → push → pull → refresh → 检查启用的普通 RSS 订阅 → refresh。push 上传本地已读／未读和收藏标记以及待归档的收藏正文／可获取图片；pull 根据服务器游标获取新文章、收藏及其他账号内设备的状态变化。离线或同步失败时本地待上传队列继续保留，不因下拉手势清空。

Material PullToRefreshBox 位于跟手顶部区域之下。父级先消费顶部展开距离，列表再消费回到列表顶端的距离，只将剩余下拉交给刷新控件。空状态也放入 LazyColumn，使其能分发滚动手势。

保留 0.1.9 的 40dp App 图标悬浮球，无 × 或文字。无服务端逻辑修改或新增依赖。versionCode=11，原签名可覆盖安装。

验证 assembleDebug、testDebugUnitTest（38 项既有回归测试）、lintDebug、APK 签名与公网下载。未连接 Android 真机，下拉与顶部收起的组合手感需手机确认。

参考：[Android 官方 PullToRefreshBox](https://developer.android.com/develop/ui/compose/components/pull-to-refresh)。
