# 采集端接入

定时任务的服务器规则、私有状态备份与换账号恢复流程见 [TASK-STORE.md](TASK-STORE.md)。通用工具可进入源码备份，个人规则和采集数据保存在独立私有目录。

按服务器 API.md 的格式写出 `collected.json`。每篇使用平台稳定 ID，正文是实际新增内容，时间未知时保持 published_at 为空。images 可填写浏览器保存的 `local_path`、`original_url` 和 `alt`，author 可填写 `avatar_local_path` 和 `id`。本地路径相对 source-root。图片必须来自已读取的实际来源。

```powershell
python prepare_batch.py collected.json prepared.json --source-root C:/path/to/outputs --media-dir C:/path/to/media
python publish_ssh.py prepared.json --media-dir C:/path/to/media --host goverclock@192.168.0.106 --known-hosts C:/Users/goverclock/Documents/Codex/2026-11-08/wo/work/opi_known_hosts
```

定时发布目标是香橙派 `goverclock@192.168.0.106`，MyRSS 用户为 `goverclock`。发布需要免密 SSH，并能非交互地以 `myrss` 系统用户运行 `/usr/bin/python3 /opt/myrss/app/import_ssh.py --username goverclock`。如需指定非默认 SSH 密钥，可用 `--identity` 或本机 SSH 配置。上传程序严格校验已登记的主机指纹，流式发送批次和散列命名的图片，由服务端校验、去重并原子发布。单次传输上限为 256 MiB。连接、认证或导入失败时保留本地批次，等待重试。

服务器 helper 已部署，复用 core.py 的 prepare/commit 与媒体格式验证。已用独立测试账号验证完整 SSH 客户端传输、重复重试、图片、成功回执、RSS 与 APP 同步可见性，测试数据已清理。

`publish.py` 保留 HTTPS API 发布选项，须明确传入 `--base`，并提供 upload_token 文件或 MYRSS_UPLOAD_TOKEN 环境变量。服务使用本机不信任的证书时，用 `--ca` 指定已核实的公开证书。日常定时任务使用上述 SSH 入口。

已准备的批次不可改写。重试使用相同文件、相同 batch_id。服务端确认 committed 后才写 receipt，失败保留原批次等待补传。单批至多 100 条，超过时分成多个固定批次。

媒体失败记录进 source_media_failures，不伪造图片散列。采集状态即使没有文章也可单独提交，实际覆盖范围和未登录状态必须如实保存。用户私信及未读提醒继续只在聊天里告知，不自动存入文章库。
