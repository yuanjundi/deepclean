# 更新日志

## v1.2.1（2026-12-30）

### 优化
- 更新弹窗把 Release 说明里的 Markdown（`##`、`**`、`- `）转成易读的纯文本，不再满屏符号
- 发布脚本：Release 附件名统一用 ASCII 规范名（`DeepClean-v1.2.1.apk`、`DeepClean-RootModule-v1.1.0.zip`），避免中文文件名被 GitHub 剥离成 `-v1.2.0.apk`
- 已在 GitHub 发布：`https://github.com/yuanjundi/deepclean/releases`

## v1.2.0（2026-12-30）

### 新增
- **自动更新（GitHub）**：启动时静默检查、首页底部「点此检查 GitHub 更新」手动检查；发现新版本弹出更新说明，下载 Release 里的 APK 后调起系统安装器安装。仓库：`https://github.com/yuanjundi/deepclean`。
- **深度模式（额外选项，默认关闭）**：首页新增「深度模式（狠）」开关，开启后：
  - 应用缓存额外清理 `code_cache` 与 WebView / 浏览器缓存子目录（`Cache`、`Code Cache`、`GPUCache`、`CacheStorage` 等；不碰 `Cookies`、`Local Storage`、`IndexedDB`）；
  - 系统垃圾新增「系统包解析缓存 `/data/system/package_cache`」「进程统计 `/data/system/procstats`」「厂商日志 `/data/vendor/log`」；
  - 存储垃圾新增「存储卡全盘空文件夹」「存储卡日志/临时文件」「回收站目录（需确认）」，并默认勾选「下载目录安装包」与「已卸载应用外部残留（需确认）」；
  - 一键清理 / 一键加速新增「强力停用非白名单第三方后台应用（am force-stop）」，保留微信/QQ/TIM/企业微信/钉钉/飞书、默认桌面与输入法，不清除任何数据；Root 下同时释放页缓存。
- **Root 管理器模块版**（Magisk / KernelSU / APatch）：`dist/深度清理-Root模块-v1.1.0.zip`
  - 命令：`deepclean [all|cache|junk|boost|status|log|config|help]`
  - 开机自动清理一次（可关）、每日定时清理（可设时间）、`action.sh` 执行按钮（KernelSU/APatch）、`webroot` WebUI（开关深度模式 / 自动任务 / 查看日志）
  - 配置目录 `/data/adb/deepclean/config.conf`，`DEEP_MODE=0` 默认关闭

### 修复
- **应用缓存清理后重扫仍显示清理前数据**：
  - Root 模式改用 `du` 只统计「真正会清理的 cache 目录（可选 code_cache）里非空内容」，空目录的 4~8 KB 目录块开销不再计入，清理后重扫为 0；
  - Shizuku 模式过滤 < 128 KB 的微小残留（系统应用 24~48 KB 基本都是空目录块开销 / 已清空的 code_cache），并排除本应用自身；
  - 清理后如实提示：全部清完 / 本次未减少（ROM 限制或运行中应用立即重建）；
  - 修复刷新后旧的「太干净了」提示不更新的问题。
- 修复缩略图 / 回收站扫描把 `DCIM`、`Pictures` 误当受保护目录排除的问题（`/sdcard/DCIM/.thumbnails` 现在能正确发现与清理）。

### 其他
- 应用版本 1.1.0 → 1.2.0（versionCode 3）。
- 新增权限：`INTERNET`、`ACCESS_NETWORK_STATE`、`REQUEST_INSTALL_PACKAGES`（仅用于 GitHub 检查更新与下载安装 APK）。

## v1.1.0（2026-12-30）

- 新增「深度模式（狠）」选项（App 内开关 / 模块 `DEEP_MODE`）。
- 新增 Root 管理器模块版（Magisk / KernelSU / APatch）。

## v1.0.0（2026-12-30）

- 首个版本：Root / Shizuku（shell）/ 普通 三种模式；应用缓存清理；15 类白名单系统 / 存储垃圾；一键加速（am kill-all、logcat、drop_caches、FSTRIM）；Material 3 明暗双主题界面。
