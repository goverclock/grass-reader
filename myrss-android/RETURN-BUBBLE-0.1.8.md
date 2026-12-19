# MyRSS 0.1.8：原文返回悬浮球

阅读页点击原 App、网页原文或正文中的外链时，可显示一个可拖动的“返回”悬浮球。首次使用先说明用途，再跳转 Android 悬浮窗授权设置；返回后检查真实授权状态，继续打开原文。选择直接打开或未授权时仍可阅读原文，并关闭本功能，避免反复弹窗；设置页“原文返回悬浮球”可重新开启。

点击悬浮球返回指定账号的那篇文章，当前 WebView 保留位置；如果 Activity 被系统回收，返回目标携带文章编号、账号指纹及跳转时的阅读比例，待本地文章加载后恢复。无密码、会话 token 或原文 URL 存在返回 Intent 中。账号不同或文章已不存在时不会误打开其他账号内容。跳转时也通过既有队列保存阅读进度并同步。

悬浮球带 × 关闭按钮，拖动不会误触返回，横竖屏与边缘位置限制避免移出屏幕；回到 MyRSS 自动关闭。使用系统 TYPE_APPLICATION_OVERLAY 和仅在跳转期间运行的前台服务（specialUse）。返回、关闭、原文打开失败、权限拒绝或用户从最近任务移除应用时停止；不在开机启动、不自动重启。无服务端新增进程或常驻资源。

遵从用户补充要求，已有“未读”按钮及操作不变。设置页版本号改为实际构建版本。

验证：原有 32 项测试及新增 6 项返回目标／账号隔离／进度／拖动／边界测试；assembleDebug、testDebugUnitTest、lintDebug 和签名一致性检查。未连接安卓真机，系统授权页、原 App、悬浮窗与后台策略的组合需手机验证。

官方参考：[悬浮窗类型](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#TYPE_APPLICATION_OVERLAY)、[权限设置入口](https://developer.android.com/reference/android/provider/Settings#ACTION_MANAGE_OVERLAY_PERMISSION)、[特殊用途前台服务](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use)、[窗口 Context](https://developer.android.com/reference/android/content/Context#createWindowContext(int,%20android.os.Bundle))。
