# grass for Windows

双击输出目录里的 grass-windows.exe，点「连接」，用 Android grass 里同一个账号登录。程序预设香橙派的局域网和公网地址，也可手动填写 HTTPS grass 地址。

- 局域网 `https://192.168.0.106:9090/feeds/`
- 公网 `https://goverclock.cpolar.top/feeds/`

Windows 会拉取采集内容、收藏快照、订阅和分组。普通 RSS/Atom 由各端自行获取，按同一个文章 ID 同步已读、收藏和阅读位置。在 Windows 按 F5 或点「同步」可立即刷新。在 Android 下拉同步可立即发送或接收阅读状态。Windows 的未发送修改保存在本机，网络恢复后会重试。

收藏普通 RSS 时，局域网入口可保存来源配图。公网入口限制媒体上传，收藏标记与可归档正文仍可同步。普通订阅使用 HTTPS。Windows 登录令牌由当前 Windows 用户的 DPAPI 保护。

需要 64 位 Windows 和 .NET Framework 4.8。可执行文件内含 WebP 解码组件。在项目根目录运行 `./grass-windows/build.ps1` 可重新构建。

WebP 组件的许可证和专利声明随源码及可执行文件提供。 [Google 的 WebP Windows 发行包](https://developers.google.com/speed/webp/download)
