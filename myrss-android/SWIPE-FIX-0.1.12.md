# grass 0.1.12：左滑标未读修复

使用项目实际的 Foundation 1.8.0 AnchoredDraggableState 复现：宽 360px 时，旧界面在 162px 显示“松手执行”，但滑动到 170px 后松手没有动作回调；滑动到 200px 时，拖动中和松手时又分别回调一次。此前将操作放在 confirmValueChange 中并立即返回 false，并不等于“松手只执行一次”。当第一回调把已读改成未读后，同一次滑动的第二回调还可能重新选择收藏动作。

改用实际横向拖动的开始、位移、松手、取消事件。开始时固定文章和筛选上下文，过程中仅更新画面；松手时按原实际距离要求执行一次，随后 180ms 回到原位。短甩、滑回门槛内、取消、未测量宽度不提交。打断回位动画后，新手势必须自己达到距离要求，不能复用旧位移。物理左右方向独立于文本方向；竖向滚动与下拉刷新保留。

“全部”列表已读条目左滑标未读，其他上下文继续左滑收藏、右滑标已读。显示“○ 标为未读 / 松手执行”后释放，即将条目恢复为未读样式；数据仍先写本机，下拉刷新再上传。

7 项新增完整拖动流程回归测试覆盖 170px 复现、长拖只提交一次、状态改变不改动作、短拖及返回、取消及无宽度、其他上下文与回位打断。连同既有测试共 62 项，另检查构建、lint、签名与公网下载。未连接安卓真机，最终触摸交互仍需手机确认。

参考：[AndroidX SwipeToDismissBox 源码](https://github.com/androidx/androidx/blob/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/SwipeToDismissBox.kt)。
