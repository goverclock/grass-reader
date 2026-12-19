# MyRSS 0.1.2：阅读后返回保留列表状态

修复：在“未读”中打开一篇文章，再返回时重置成“全部”。根因是 ReaderScreen 显示期间 ReadingList 离开 composition，其内部 remember 状态被销毁。

将 SaveableStateHolder 放在阅读详情页分支之前，在列表分支用账户隔离的 SaveableStateProvider 恢复状态。查询词、栏目和阅读筛选改用 rememberSaveable，文章列表使用可保存的 LazyListState。因而详情页返回、切换底部标签页后都能恢复原筛选和滚动位置；文章读完仍正常从未读结果中移除。

参考 [Android 官方 SaveableStateHolder 文档](https://developer.android.com/reference/kotlin/androidx/compose/runtime/saveable/SaveableStateHolder)。单独将列表中的 remember 改成 rememberSaveable 不足以处理整个列表分支被移除的情况，状态容器必须在该分支外存活。

versionCode 为 3，包名与签名沿用旧版，可直接覆盖安装。原文 App 跳转功能保留。构建与验证沿用 assembleDebug/testDebugUnitTest/lintDebug；无已连接安卓设备，返回手势及实际滚动恢复待真机确认。
