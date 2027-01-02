# 深度清理（DeepClean）v1.3.7

一个**本地运行**的 Android 深度清理工具，三种形态：

| 形态 | 说明 |
|---|---|
| **App**（`dist/深度清理-v1.3.7.apk`） | 通过 **Root** 或 **Shizuku 授权的 shell 权限（uid 2000）** 清理自带清理器清不到的系统目录垃圾与应用缓存，支持**深度模式（狠）**选项、**GitHub 自动更新**，以及**内置 Root 管理器 / 全自动临时 Root**（内置 21 个提权载荷（含 Redmi Turbo 4 / POCO X7 Pro `rodin` 的 CVE-2026-43499 专用载荷）+ 可导入自备载荷 + 导入 boot 镜像解析选配载荷；支持 6.6.118 与小米/红米 6.6/6.1/5.10/4.19 内核，内置 21 个机型内核参考 + 官方内核源码/固件入口；独立「杀后台」页 + 提权 shell 应用清单 + 自绘清理动画；重复副本清理 + 41 个常用软件针对性清理计划） |
| **Root 管理器模块**（`dist/深度清理-Root模块-v1.1.0.zip`） | Magisk / KernelSU / APatch 通用刷入包：`deepclean` 命令、开机/每日定时清理、`action.sh` 执行按钮、KernelSU/APatch WebUI |
| **源码**（`android/`、`module/`、`tools/`） | Kotlin Android 工程 + 纯 shell 模块 + 测试/打包/发布脚本 |

> 设计红线：**只删「缓存 / 日志 / 临时文件 / 无主残留」**，绝不触碰应用登录信息、Token、聊天记录等关键数据。
> 所有清理目录均为硬编码白名单，每一项都只删除目录「内容」，不删除系统目录本身。

- 源码仓库（GitHub）：`https://github.com/yuanjundi/deepclean`（已上线，Public）
- Releases：`https://github.com/yuanjundi/deepclean/releases`（最新 `v1.3.7`）
- 应用包名 `com.deepclean.app`，v1.3.7（versionCode 13），minSdk 26 / targetSdk 34，v2+v3 签名
- APK SHA-256：`dd272756ef90500087509a635e6a28031c1931550cc716fc9a31273f76cc74e1`
- 模块 ZIP SHA-256：`6077db0b119f63cfdda1ffbbe4de19002858ca20833b0739483a340b6baf3beb`

---

## 1. 功能总览（App）

### 1.1 应用缓存（「应用缓存」页）

| 模式 | 能力 |
|---|---|
| **Root** | 逐应用勾选清理：`/data/user/0/<pkg>/cache`、`/data/user_de/0/<pkg>/cache`、`/data/media/0/Android/data/<pkg>/cache` 三个缓存目录的**内容**；可选追加 `code_cache`（「含 code_cache」开关，默认跟深度模式走）；深度模式额外清理 WebView / 浏览器缓存子目录 |
| **Shizuku（shell）** | 调用系统接口 `pm trim-caches`（等价系统设置「清除全部缓存」，只清缓存与 code_cache）统一清理**全部应用内部缓存**，并逐个删除 `/sdcard/Android/data/<pkg>/cache` 外部缓存。Android 9+ 起 shell 没有 `INTERNAL_DELETE_CACHE_FILES`，系统不允许按单个应用清内部缓存，因此该模式为「全部一起清」 |
| **普通** | 仅清理本应用自己的 cache / code_cache |

**统计口径（v1.2.0 修复）**：
- Root 模式用 `du` 只统计「我们真正会清理的目录」里**非空内容**，空目录的 4~8 KB 目录块开销不计入 → 清理后重扫即为 0；
- Shizuku 模式用 `StorageStatsManager`（含目录块开销与 code_cache），过滤掉 **< 128 KB** 的微小残留，并排除本应用自身 → 清完不再出现一堆 24~48 KB 的「清不掉的数字」；
- 清理后如实提示：已全部清理 / 本次未减少（ROM 限制 `pm trim-caches` 或运行中应用立即重建缓存）；
- **绝对不使用 `pm clear`**（Android 12- 会忽略 `--cache-only` 清空全部数据；Android 9+ 的 `--cache-only` 会永久挂起）。

### 1.2 系统垃圾 / 存储垃圾（21 类白名单，标准 15 类 + 深度 6 类）

| 分组 | 项目 | 清理目标 | 权限 | 模式 |
|---|---|---|---|---|
| 系统 | ANR 轨迹日志 | `/data/anr` | Root | 标准 |
| 系统 | 原生崩溃转储 | `/data/tombstones` | Root | 标准 |
| 系统 | 系统事件日志 | `/data/system/dropbox` | Root | 标准 |
| 系统 | ADB 临时文件 | `/data/local/tmp`（**保留 `*shizuku*`**） | Root / Shizuku | 标准 |
| 系统 | OTA 升级包残留 | `/data/ota_package`、`/data/ota` | Root | 标准 |
| 系统 | 系统日志文件 | `/data/log` | Root | 标准 |
| 系统 | 缓存分区残留 | `/cache`（只删内容） | Root | 标准 |
| 系统 | 堆转储文件 | `/data/system/heapdump` | Root | 标准 |
| 系统 | 最近任务快照 | `/data/system_ce/0/snapshots`、`recent_images` | Root | 标准 |
| 系统 | bugreport 临时文件 | `/data/user_de/0/com.android.shell/files/bugreports` | Root | 标准 |
| 系统 | **系统包解析缓存** | `/data/system/package_cache` | Root | **深度** |
| 系统 | **进程统计历史** | `/data/system/procstats` | Root | **深度** |
| 系统 | **厂商日志目录** | `/data/vendor/log`（部分机型才有） | Root | **深度** |
| 存储 | 相册缩略图缓存 | 全盘 `.thumbnails` 目录（排除 Android / tencent） | Root / Shizuku | 标准 |
| 存储 | 下载目录安装包 | `/sdcard/Download` 下 `*.apk *.apks *.xapk *.apkm`（标准默认不勾，**深度默认勾选**） | Root / Shizuku | 标准/深 |
| 存储 | 下载目录日志/临时文件 | `/sdcard/Download` 下 `*.log *.tmp *.temp *.bak *.dmp` | Root / Shizuku | 标准 |
| 存储 | 下载目录空文件夹 | `/sdcard/Download` 下空目录 | Root / Shizuku | 标准 |
| 存储 | **存储卡全盘空文件夹** | `/sdcard` 1~3 层空目录（排除 Android/tencent/DCIM/Pictures/Movies/Music/Documents/Download 与隐藏目录） | Root / Shizuku | **深度** |
| 存储 | **存储卡日志/临时文件** | `/sdcard` 顶层与二级目录 `*.log *.tmp *.temp *.bak *.dmp`（同上排除受保护目录） | Root / Shizuku | **深度** |
| 存储 | **回收站 / 垃圾桶目录** | `.trash` `.Trash` `.Trash-*` `.recycle` `.recycle_bin` `.trash-bin` 等（**需确认、默认不勾、不可恢复**） | Root / Shizuku | **深度** |
| 存储 | 已卸载应用外部残留 | `/sdcard/Android/data`、`obb` 中不属于 `pm list packages -u` 的目录（**需确认**，深度默认勾选但必须弹窗确认） | Root / Shizuku | 标准/深 |

> 不可用项（Shizuku 下系统所有的目录）置灰显示「需 Root」，不假装成功；清理仍失败会在结果里列出「未能清理」。

### 1.3 一键加速（「一键加速」页）与独立「杀后台」（v1.3.6 重构）

**一键加速页**只做日志 / 页缓存 / TRIM，不再杀后台：

| 动作 | 说明 | 权限 |
|---|---|---|
| 清理日志缓冲区 | `logcat -b all -c` | Root / Shizuku |
| 释放页面缓存 | `sync; echo 3 > /proc/sys/vm/drop_caches` | **仅 Root** |
| 文件系统 TRIM | `sm fstrim`（失败再试 `fstrim -av`） | Root / Shizuku |
| 一键加速 | 依次执行：日志缓冲 → 页缓存（Root）→ FSTRIM | — |

**杀后台**是首页工具箱里的独立入口（`KillActivity`，与深度模式 / 一键清理完全解耦）：

| 能力 | 说明 |
|---|---|
| 应用清单与运行进程 | 应用清单走提权 shell 的 `pm list packages -U --user 0` + `pm list packages -s --user 0`（`AppList`），运行进程走 `ps -A -o PID,RSS,NAME`；不使用系统自带 `getInstalledApplications` |
| 后台第三方应用列表 | 只列出「非系统、非白名单、非本应用、当前确实有进程在跑」的应用：应用名、占用内存、进程数、勾选框，默认全选 |
| 结束选中应用 | 逐项 `am force-stop`（分块 60 个），只结束进程，不清除数据；返回结束数量与可用内存增量 |
| 保护名单 | 微信 / QQ / TIM / QQ Lite / 企业微信 / 钉钉 / 飞书、默认桌面（`cmd package resolve-activity … HOME`）、默认输入法（`settings get secure default_input_method`）、本应用 |
| 温和清理 | `am kill-all`：仅结束系统标记为可回收的缓存进程 |
| 确认与结果 | 选中 >12 个时二次确认；结果卡显示「已结束 N 个后台应用 / 可用内存 +X / 只结束进程，未清除任何应用数据」 |

### 1.4 深度模式（狠）—— 额外选项，默认关闭（不杀后台）

首页「深度模式（狠）」开关（`SharedPreferences: deep_mode`，默认 **false**）。开启后：
- 应用缓存：纳入 `code_cache` + WebView/浏览器缓存子目录（只删 `Cache` / `Code Cache` / `GPUCache` / `DawnCache` / `DawnGraphiteCache` / `DawnWebGPUCache` / `CacheStorage` / `ScriptCache` / `HTTP Cache`，不碰 `Cookies` / `Local Storage` / `IndexedDB` / `Network`）；
- 系统 / 存储垃圾：出现并默认勾选上表所有「深度」项（回收站与残留仍需二次确认，不进一键清理）；
- 一键深度清理：额外清理上述深度项，Root / 临时 Root 下同时释放页缓存；**不再停用任何后台应用**（杀后台请用独立的「杀后台」页）。

### 1.4.1 清理过程动画（v1.3.6）

新增自绘控件 `ui/widget/CleanAnimView`（替换 5 个清理遮罩里的圆形进度条）：
- 呼吸柔光 + 由内向外扩散的清扫波纹；
- 双层反向旋转的渐变彗星光环（主环 3 圈/周期、副环 -2 圈/周期，带白色高光头部）；
- 外圈 48 格刻度缓慢旋转；
- 中央品牌渐变球 + 旋转四角星（清理闪光）+ 6 颗环绕轨道粒子；
- 3 秒无缝循环（所有运动在周期内走整数圈/整数脉冲），仅在可见且附着窗口时运行，离开页面 / 销毁立即停止；遮罩本身 160ms 淡入。

### 1.4.2 应用安装重复副本（v1.3.7）

「系统垃圾」→ 存储垃圾新增「应用安装重复副本」（风险：需确认，默认不勾选；勾选后清理前弹窗确认）：

| 类型 | 位置 | 判定 / 安全边界 | 权限 |
|---|---|---|---|
| 存储中的安装包副本 | `/sdcard/Documents/**`、`/sdcard/Desktop/**`、`/sdcard` 顶层 `.apk` | 提权 shell 复制到应用外部暂存目录 → `getPackageArchiveInfo` 解析；仅「同包名 + 同签名 + 已安装版本 ≥ 安装包版本」才删除；待更新新版本 APK、签名不同的改包、非 APK 一律保留 | Root / Shizuku |
| 安装会话暂存 | `/data/app/vmdl<数字>.tmp` | 仅清理 30 分钟前创建的残留目录（安装中断 / 重启遗留），新建的会话保留 | 仅 Root / 临时 Root |
| 不处理 | 已安装应用本体、Download 中的安装包（由「下载目录安装包」负责，避免重复统计） | — | — |

### 1.4.3 针对性清理：常用软件专属清理计划（v1.3.7）

首页工具箱「针对性清理」→ `PlanActivity`（`engine/AppCleanPlans.kt`）内置 **41 个常用软件**计划：微信 / QQ / TIM / 企业微信 / 钉钉 / 飞书 / 微博 / 小红书 / 知乎 / 今日头条 / 抖音 / 抖音极速版 / 快手 / 快手极速版 / 腾讯视频 / 爱奇艺 / 优酷 / 芒果TV / 哔哩哔哩 / 网易云音乐 / QQ音乐 / 酷狗音乐 / 淘宝 / 支付宝 / 拼多多 / 京东 / 美团 / 饿了么 / 闲鱼 / 携程旅行 / Chrome / 夸克 / UC / QQ浏览器 / 百度 / 高德地图 / 百度地图 / 剪映 / 王者荣耀 / 和平精英 / 原神。

每个计划清理的目标（只删目录「内容」，保留目录本身）：

| 层级 | 清理内容 | 说明 |
|---|---|---|
| 基础缓存 | `/data/user/0/<pkg>/cache`、`/data/user/0/<pkg>/code_cache`、`/data/user_de/0/<pkg>/cache`、`/data/user_de/0/<pkg>/code_cache`、`/sdcard/Android/data/<pkg>/cache` | 所有计划通用 |
| 网页缓存 | `app_webview` / `app_chrome` 下 `Cache / Code Cache / GPUCache / DawnCache / DawnGraphiteCache / DawnWebGPUCache / CacheStorage / ScriptCache / HTTP Cache` | 不碰 Cookies / Local Storage / IndexedDB / Login Data |
| 严格缓存名扫描 | `/data/user/0/<pkg>/` 下 3 层内目录名属于 44 个白名单（`cache / code_cache / image_cache / video_cache / audio_cache / media_cache / music_cache / http_cache / web_cache / net_cache / download_cache / file_cache / disk_cache / glide_cache / okhttp_cache / player_cache / effect_cache / sticker_cache / thumb_cache / img_cache / pic_cache / cover_cache / ad_cache / tmp_cache` 及无下划线写法） | **仅非聊天类**；排除 `app_webview/*`、`app_chrome/*`、`shared_prefs/*`、`databases/*`、`no_backup/*` |
| 白名单外部缓存 | 网易云音乐 `/sdcard/netease/cloudmusic/Cache`（音乐播放缓存） | 离线下载 `Music/` 不动 |
| 聊天 / 通讯类 | 微信、QQ、TIM、企业微信、钉钉、飞书 **只清基础缓存 + 网页缓存** | 不递归扫描，聊天记录、图片/视频原文件、数据库、`shared_prefs` 一律不碰 |

页面：顶部概览卡（可清理总量 / 命中已安装常用软件数）、每个软件一行（图标、名称、分类、预计可清理大小、清理项、不碰说明、勾选框，默认全选）、执行前确认弹窗逐项列出清理范围、执行后重扫并显示结果卡；无权限时提示去设置权限；未检测到或已干净时给出空态。

### 1.5 GitHub 自动更新

- 启动时静默检查 `https://api.github.com/repos/yuanjundi/deepclean/releases/latest`；首页底部「深度清理 v1.2.1 · 点此检查 GitHub 更新」可手动检查；
- 比较 `tag_name`（如 `v1.2.1`）与当前 `VERSION_NAME`；有新版本弹窗展示 Release 说明与安装包大小；
- 下载 Release 中第一个 `.apk` 附件到应用私有目录 `getExternalFilesDir("update")`，经 `FileProvider` 调起系统安装器（首次需在系统设置里允许「安装未知应用」）；
- 下载失败会给出原因并提供「打开 Release 页面」用浏览器手动下载；
- 发布新版本：改 `versionName/versionCode` → 构建 Release → 更新 `CHANGELOG.md` → `python tools/publish_github.py --tag v1.2.2`（token 见第 6 节）；Release 附件统一用 ASCII 名 `DeepClean-<tag>.apk` / `DeepClean-RootModule-v<模块版本>.zip`。
- 已发布：`v1.2.0`（首个 Release）、`v1.2.1`（更新弹窗 Markdown 排版优化 + 附件 ASCII 命名）、`v1.3.0`（内置 Root 管理器 / 自动临时 Root / 导入提权载荷）；v1.2.0 客户端实测能自动检测到 v1.2.1。

### 1.6 内置 Root 管理器与自动获取临时 Root（v1.3.0 新增）

入口：「权限模式」页 →「内置 Root 管理器」卡片；首页启动/返回时若未检测到 Root 管理器与可用 Root，也会弹窗提示「启用内部 Root 获取 / 授权 Root / 暂不」（已选「普通模式 / Shizuku 模式」偏好时不再打扰）。

- **自动检测**：Root 权限（`su` / `uid=0` / SELinux）、Root 管理器（Magisk、Magisk Alpha/Delta、KernelSU、KernelSU Next、**SukiSU Ultra / 杂鱼面具 `com.sukisu.ultra`**、SukiSU、APatch、SuperSU、KingRoot 等；并对全部已安装应用按包名 / 应用名特征兜底扫描，未知分支也能显示「应用名 版本（包名）」）、内核与设备指纹、Shizuku 状态、ADB 根通道、深度清理模块安装状态。
- **授权 Root**：发起 `su -c id` 触发管理器弹窗（等待 20 秒）；`RootShell` 会依次尝试 `su`、`/data/adb/ksu/bin/su`、`/system/bin/su`、`/system/xbin/su`、`/debug_ramdisk/su`、`/data/adb/ap/bin/su`、`/data/adb/magisk/su` 等路径并缓存可用者；成功后 `PrivMode.ROOT`。
- **自动获取临时 Root（全自动，需先授权 Shizuku 作为 shell 通道）**：
  1. 检测已有 `su` / Root 管理器，已可用直接返回；
  2. 读取设备指纹：内核 release（`uname -r`）、机型（`Build.MODEL / DEVICE / PRODUCT / 厂商+型号`）、系统版本（`Build.DISPLAY` 原文 + 其中的数字版本片段）、Android 版本、ABI、SELinux；
  3. 先试本机 ADB root 通道（`127.0.0.1` 的 adb tcp 端口 / 5555；`ro.debuggable=1` 时用 Shizuku 重启 adbd 为 root），成功即进入 **临时 Root 模式（`PrivMode.TEMP`）**，通过内置 `AdbRootShell` 以 uid 0 执行全部清理能力；
  4. **提权载荷自动匹配（参考「奶蛙提权」规则）**：内核链 `6.1.145 / 6.1.172 / 6.6.118 / 6.6.127 / 6.12 / 6.18`（精确链优先）+ 小米/红米常见内核通用链 `6.6`（小米 14/15）、`6.1`（小米 13 系）、`5.10`（红米 Note 13 Pro 4G garnet `5.10.236`）、`5.15`、`4.19`（小米 10 Ultra cas）、`4.14`；`6.1.145 / 6.1.172` 链按「机型 + 系统版本」contains 子串匹配（忽略大小写，已支持 `hyperos / miui` 字样），其余链按完整内核 release 匹配；`98260` 动态引擎链（如 6.6.118 的 `oppo-reno17pro-66118`）按精确内核 release 匹配并自动把链目录 `engines/`（`libk66118.so` 等）补入载荷目录；同时写了 `kernel` 与 `models/systemVersions` 时都需命中；命中多个按精确度排序**逐个执行，失败自动换下一个**；小米 / 红米设备在 Root 管理器页额外显示机型代号 / 内核 / 方案参考（`XIAOMI_KERNELS` 内置 21 个机型，含红米 Turbo 4 / POCO X7 Pro `rodin`，数据来自 MiCode 官方内核源码仓库，代号精确命中优先），并提供「查看机型表 / 内核源码 / 官方固件」三个可点击入口（官方 OTA 完整包下载页 `https://www.miui.com/download.html`）——这些入口只用于获取你自己设备的公开固件与内核资料；App 内置的提权载荷仅用于自有设备的授权测试，不自动下载 OTA 或从 OTA 生成载荷；公开漏洞参考表已收录 **CVE-2026-98260（POSIX CPU timer UAF，6.6.118）**；
  5. 每个载荷经 Shizuku shell 推送到 `/data/local/tmp/deepclean-payloads/<链>/<载荷>-<时间>-<随机>`，统一 `chmod 755`，注入 `NAIWA_*` 环境变量（`CHAIN / PAYLOAD_ID / PAYLOAD_NAME / PAYLOAD_DIR / ENTRY / KERNEL / MODEL / BUILD_MODEL / DEVICE / PRODUCT / SYSTEM_VERSION / ANDROID_VERSION / SDK / SELINUX / ROOT_MANAGER_ID / NAME / PACKAGE`，`payload.json` 的 `env` 可覆盖）后后台执行入口（默认 `run.sh`），`payload.log` 实时回传到「执行日志」；
  6. 退出码 `0` 或完成标记（`fake chain complete` / `KSU_STATE READY`）视为载荷成功：`su` 可用则直接获得 Root；若已拉起 KernelSU / SukiSU Nova 则弹窗提示并一键打开管理器授权；超时 300 秒不强杀进程（避免 parked 进程异常，需重启清理）；
  7. 兜底：仍支持 `/data/adb/deepclean/exploits/<CVE>/payload` 通用漏洞目录（按公开漏洞参考表逐个校验 `su`）。
- **内置载荷 + 导入提权载荷（APK / zip）**：App **已内置 21 个提权载荷**（`assets/payloads`：6.1.145×15、6.6.127、6.12、6.18、98260×2、**6.6 链 `naiwa-rodin-43499`（Redmi Turbo 4 / POCO X7 Pro `rodin` · CVE-2026-43499，`preload.so` + `run.sh`）** + `cve99490 / cve99491 / ic_timer` 公共组件），首次启动由 `PayloadStore.installBuiltin` 展开到 `filesDir/payloads/<链>/<载荷>/`（保留链层级、只补缺不覆盖导入）。也支持在 Root 管理器页点「导入提权载荷」导入自备 APK（如 奶蛙提权 APK）或载荷 zip。
- **导入 boot 镜像解析**：Root 管理器页点「导入 boot 镜像解析」选择 boot.img → `BootImageParser` 只读流式检查（ANDROID! magic、header v0–v4、kernel_size、ARM64 magic、gzip/lz4/lz4 frame/zstd/raw 压缩、流式提取内核 release `Linux version`）→ 按 release 匹配内置载荷并 `BootProfileStore` 记录，`matchPayloads` 对其加权优先选用 → 「回退通用载荷」清除选用恢复自动匹配。
- **临时 Root 模式**：`PrivMode.TEMP` 与 `ROOT` 在全部清理逻辑中一视同仁（`PrivilegeManager.isRoot`），首页状态 chip 显示「临时 Root 模式」；端口记在 `SharedPreferences: temp_root_port`，重启或 adbd 关闭后探测失败自动回退。

---

## 2. Root 管理器模块（Magisk / KernelSU / APatch）

`dist/深度清理-Root模块-v1.1.0.zip`（17 KB，通用格式）：

```
module/
├─ META-INF/com/google/android/update-binary   # Magisk 安装入口（KernelSU/APatch 忽略，用自带安装器）
├─ META-INF/com/google/android/updater-script  # #MAGISK
├─ module.prop                                  # id=deepclean v1.1.0 (versionCode 2)
├─ customize.sh                                 # 安装脚本（被安装器 source）：设权限、初始化配置
├─ service.sh                                   # 开机清理（延迟 BOOT_DELAY）+ 每日定时循环（配置热生效）
├─ action.sh                                    # KernelSU/APatch 模块页「执行」按钮 → 一键深度清理
├─ uninstall.sh                                 # 卸载时清理 /data/adb/deepclean
├─ scripts/deepclean.sh                         # 核心脚本（纯 POSIX sh，约 500 行）
├─ system/bin/deepclean                         # 挂载后任意 root 终端可直接运行 deepclean
└─ webroot/index.html                           # KernelSU/APatch WebUI（卡片式界面，调 ksu.exec）
```

### 2.1 安装
- **Magisk**：模块 → 从本地安装 → 选 zip → 重启。
- **KernelSU / APatch**：模块 → 安装 → 选 zip → 重启（无需 Recovery）。
- 安装后：`/data/adb/modules/deepclean`，运行数据 `/data/adb/deepclean/`（`config.conf` / `last_run.log` / `history.log`）。

### 2.2 命令
```
deepclean all            一键深度清理：应用缓存 + 系统/存储垃圾 + 加速（默认）
deepclean cache          仅应用缓存（深度模式含 code_cache 与 WebView 缓存）
deepclean junk           仅系统垃圾 + 存储垃圾
deepclean boost          仅加速：日志缓冲 / 后台 / (深度)强停第三方 / 页缓存 / TRIM
deepclean status         存储、内存、配置与上次清理结果
deepclean log            上次清理明细 + 最近 12 条历史
deepclean config         查看配置
deepclean config set KEY VALUE   修改配置（如 deepclean config set DEEP_MODE 1）
deepclean help
```
（Magisk 无执行按钮：`su -c deepclean all` 或 `su -c "sh /data/adb/modules/deepclean/action.sh"`）

### 2.3 配置（`/data/adb/deepclean/config.conf`，WebUI / 命令均可改，实时生效）

| 键 | 默认 | 说明 |
|---|---|---|
| `DEEP_MODE` | `0` | 深度模式（狠）：code_cache、WebView 缓存、包解析缓存、进程统计、厂商日志、全盘空目录/日志/残留，并强停第三方后台（**默认关**） |
| `RUN_ON_BOOT` | `1` | 开机完成并延迟后执行一次 boot 清理（缓存 + 垃圾，不含加速） |
| `DAILY_CLEAN` | `0` | 每日定时执行 all（到 `CLEAN_HOUR` 后当天首次检查时执行，关机错过会补跑） |
| `CLEAN_HOUR` | `4` | 每日清理小时 0–23 |
| `BOOT_DELAY` | `45` | 开机后延迟秒数（0–600） |
| `CLEAN_CODE_CACHE` | `0` | 非深度模式也清 code_cache |
| `CLEAN_DOWNLOAD_APK` | `0` | 非深度模式也删下载目录安装包 |
| `CLEAN_ORPHAN_EXT` | `0` | 非深度模式也清已卸载应用外部残留 |
| `CLEAN_TRASH` | `0` | 深度模式下同时删回收站目录（不可恢复） |
| `FORCE_STOP` | `1` | 深度模式下强停非白名单第三方应用 |
| `DROP_CACHES` | `1` | 加速时释放页缓存 |
| `WHITELIST_EXTRA` | 空 | 强停额外保留的包名（空格分隔） |

### 2.4 WebUI（KernelSU / APatch 模块页可打开）
卡片式界面（深/浅色自适应）：存储/内存概览、**深度模式开关**、一键深度清理 / 系统垃圾 / 应用缓存 / 一键加速 / 查看日志、自动任务（开机清理、每日清理、时间）、更多选项（回收站、强停后台）、输出面板。
JS 通过 `ksu.exec(cmd, "{}", callbackName)` 调用 `deepclean.sh`；检测不到 `window.ksu`（如 Magisk 环境）时显示终端命令指引。

### 2.5 安全边界（模块与 App 一致）
- 只清 `cache` / `code_cache` 内容、浏览器缓存子目录、白名单系统目录、受保护目录以外的存储垃圾；
- 不碰 `shared_prefs` / `databases` / `files`、`/sdcard/tencent`、`/sdcard/Android/media`、`/sdcard/DCIM`（缩略图/回收站除外）、`Documents` 等；
- `/data/local/tmp` 保留 `*shizuku*`；`/sdcard/Android/obb` 不删已安装应用的 obb；
- 测试钩子 `DC_TEST_PREFIX` / `DC_TEST_PACKAGES` / `DC_DATA` 仅用于沙盒验证，正常使用不设置。

---

## 3. 安全边界（硬性约束）

1. **不碰应用数据目录**：只删 `cache`（可选 `code_cache`）目录内容 + 深度模式的浏览器缓存子目录；不存在对 `shared_prefs`、`databases`、`files`、`no_backup`、`/data/data/<pkg>` 本体的删除操作；不碰微信 `MicroMsg`、`/sdcard/tencent`、`/sdcard/Android/media`。
2. **不碰系统关键目录**：只处理 21 类白名单；`/data/system`（除列出的缓存）、`/data/misc`、`/data/apex`、`/data/dalvik-cache`、`/data/app` 等一律不碰。
3. **只清内容不删目录本身**；保留 `/data/local/tmp/*shizuku*`。
4. **不使用 `pm clear`**；Shizuku 只调 `pm trim-caches`。
5. **需确认项**（回收站、已卸载应用外部残留）默认不进一键清理，必须弹窗确认。
6. **注入防护**：包名正则校验 + `shQuote` 转义；脚本内路径全部基于白名单常量与校验后的包名。
7. **联网仅用于 GitHub 自动更新**（`api.github.com` 与 Release 附件下载），无任何统计 / 广告 / 第三方 SDK。

---

## 4. 权限模式对比

| | Root 模式 | Shizuku 模式（shell，uid 2000） | 普通模式 |
|---|---|---|---|
| 应用内部缓存 | 逐应用精确清理（含深度项） | `pm trim-caches` 统一清理全部 | 仅本应用 |
| 外部缓存 `/sdcard/Android/data/*/cache` | ✅ | ✅ | ❌ |
| 系统日志目录 | 全部 13 类（含深度 3 类） | 仅 `/data/local/tmp` | ❌ |
| 存储垃圾 | ✅ | ✅ | ❌ |
| 后台进程 / 日志缓冲 / TRIM / 强停第三方 | ✅ | ✅ | ❌（提示需权限） |
| 释放页面缓存 `drop_caches` | ✅ | ❌（提示需 Root） | ❌ |

模式偏好持久化（`priv_mode`：`auto`/`root`/`shizuku`/`none`，默认 `auto`：Root > Shizuku 已授权 > 普通）。

---

## 5. 界面截图（`docs/shots/`）

| 首页（深度模式开关，关闭） | 首页（深度模式开启） |
|---|---|
| ![](docs/shots/40_main_v11_deepoff_light.png) | ![](docs/shots/44_main_v11_deepon_light.png) |

| 应用缓存（修复后：628 KB → 清理后 0 B） | 清理后 |
|---|---|
| ![](docs/shots/42_cache_v11_real_before.png) | ![](docs/shots/43_cache_v11_after_clean.png) |

| 系统垃圾（深度模式，含深度项） | 一键加速（强力停用后台） | 一键深度清理结果 |
|---|---|---|
| ![](docs/shots/46_junk_v11_deep_bottom.png) | ![](docs/shots/48_boost_v11_deep_force.png) | ![](docs/shots/47_onetap_v11_deep_light.png) |

| 发现新版本（GitHub 自动更新弹窗） | 下载更新中 | 系统安装器确认 |
|---|---|---|
| ![](docs/shots/50_update_dialog.png) | ![](docs/shots/51_update_downloading.png) | ![](docs/shots/52_update_installer.png) |

| 未检测到 Root 引导弹窗 | 内置 Root 管理器（未导入载荷） | 导入参考 APK（20 个载荷） |
|---|---|---|
| ![](docs/shots/60_home_root_prompt.png) | ![](docs/shots/63_root_mgr_payloads_empty.png) | ![](docs/shots/69_root_mgr_naiwa_20.png) |

| 自动获取临时 Root 执行日志（载荷 A 失败 → 自动换 B） | 6.6.118 测试包匹配（98260 命中 / 6.6.118 链负例排除） | 98260 引擎 libk66118.so 自动覆盖并执行 |
|---|---|---|
| ![](docs/shots/66_root_mgr_payload_log.png) | ![](docs/shots/72_root_mgr_66118_match.png) | ![](docs/shots/73_root_mgr_66118_log.png) |

| 小米 6.1 通用链识别（内核链由"未命中"→"6.1 链"） | 小米链载荷匹配（命中 2 个 / 6.6.118 负例排除） | 小米载荷执行日志（A 失败 → 自动换 B → 完成标记） |
|---|---|---|
| ![](docs/shots/74_xiaomi_chain_match.png) | ![](docs/shots/76_xiaomi_matched.png) | ![](docs/shots/77_xiaomi_run_log.png) |

| 红米/小米机型参考卡（20 机型 + 三个官方入口） | 机型表弹窗（型号/代号/Android/内核/方案） |
|---|---|
| ![](docs/shots/78_xiaomi_models_card.png) | ![](docs/shots/79_xiaomi_models_dialog.png) |

| 真机内置载荷命中 6.6.127（1 个） | 真机自动获取临时 Root 成功（已获取 Root） | 真机 boot 镜像解析并选用载荷 |
|---|---|---|
| ![](docs/shots/99_install_state.png) | ![](docs/shots/100_real_root_success.png) | ![](docs/shots/106_boot_parse_ok.png) |

（v1.0 的暗色主题、权限页、Shizuku 授权弹窗等截图同样保留在 `docs/shots/`）

---

## 6. 构建与发布

复用已有工具链（不需 Android Studio）：

```bash
cd deepclean/android
export JAVA_HOME="C:/Users/61613/WorkBuddy/2026-12-03-00-19-27/.tools/jdk/jdk-17.0.13+11"
export PATH="$JAVA_HOME/bin:$PATH"
GRADLE="/c/Users/61613/WorkBuddy/2026-12-03-00-19-27/.tools/gradle/gradle-8.7/bin/gradle.bat"
"$GRADLE" :app:assembleRelease --console=plain   # → app/build/outputs/apk/release/app-release.apk
"$GRADLE" :app:assembleDebug   --console=plain   # → 包名带 .debug 后缀，可与正式版共存

cd ..                                             # deepclean/
python tools/build_module.py                      # → dist/深度清理-Root模块-v<version>.zip（自动设 zip 权限、LF）
python tools/publish_github.py --tag v1.2.0       # 建仓库(需 token) → git push(SSH) → 建 Release 并上传 APK/ZIP
```

- 依赖：`androidx.core:core-ktx:1.13.1`、`appcompat:1.6.1`、`material:1.11.0`、`dev.rikka.shizuku:api/provider:13.1.5`；更新用系统 `HttpURLConnection` + `org.json`，无额外库。
- 签名：`android/keystore.properties` → `android/keystore/deepclean.jks`（已 `.gitignore`，不入库），证书 SHA-256 `5b31d7a7…eba071`。
- `tools/publish_github.py` 的 token 来自环境变量 `GITHUB_TOKEN` 或 `deepclean/.github_token`（已忽略）；push 走本机 SSH key（`~/.ssh/id_ed25519_github`，账号 `yuanjundi`）。
- 辅助脚本：`tools/gen_shapes.py`（生成 drawable）、`tools/tap.py`（uiautomator 点击）、`tools/test_root_scripts.py`、`tools/test_module_sandbox.py`。

---

## 7. 验证记录（2026-12-30，MuMu 模拟器 Android 15 / API 35，900×2000 @ 240dpi；Shizuku 13.6.0）

### 7.1 v1.2.0 修复与新增（Debug 实测）
| 项目 | 结果 |
|---|---|
| **复现缓存 Bug**（v1.0 逻辑）：清完后重扫 1.6 MB / 64 个应用（含本应用 404 KB code_cache、系统应用 24~48 KB 目录块开销） | ✅ 复现 |
| 修复后扫描：过滤 <128 KB + 排除本应用；Root 走 du 非空内容 | ✅ 造 600 KB 外部缓存 → 列表显示 1 个应用 628 KB |
| 修复后清理（Shizuku）：`pm trim-caches` + 外部 cache 删除 → 重扫 | ✅ 0 B / 0 个应用 /「已全部清理」；adb 确认文件已删 |
| 实验验证 `pm trim-caches`（Android 15）：`run-as` 写入 300 KB `cache` + 120 KB `code_cache` → 执行后两者均被清空 | ✅ |
| 深度模式开关：切换后描述与开关态更新、Toast 提示、持久化 | ✅ 截图 40/44 |
| 深度模式系统垃圾页：21 项（深度项显示「深度」徽标；包解析缓存/进程统计/厂商日志 Shizuku 下为「需 Root」） | ✅ 截图 45/46 |
| 深度模式一键清理（Shizuku）：强力停用 10 个第三方应用，保留白名单，结果卡显示「本次清理 48 KB · 深度模式」 | ✅ 截图 47 |
| 强力清理后台单项按钮 | ✅「已强力停用 10 个第三方应用，可用内存 +8.8 MB」截图 48 |
| **自动更新端到端（GitHub 实测）**：临时构建 1.1.9-debug 旧版 → 启动 6 秒内自动弹出「发现新版本 v1.2.0」（含 Release 说明、4.5 MB、来源） | ✅ 截图 50 |
| 点「立即更新」→ 遮罩进度 15%…100% → 完整下载 4,679,149 字节 → FileProvider 调起系统安装器「深度清理 要更新此应用吗？」 | ✅ 截图 51/52（模拟器因装有应用宝多一次「打开方式」选择，真机直接进系统安装器） |
| **真实升级路径**：安装 Release v1.2.0 → 静默检查 / 手动点底部 → 自动弹出「发现新版本 v1.2.1」（GitHub Release v1.2.1 已发布） | ✅ 截图 53 |
| 无 Release 时的错误路径（404 提示「暂无 Release」） | ✅ 已实测（发布前） |

### 7.2 Root 模块沙盒验证（`tools/test_module_sandbox.py`，uid 2000，路径重定向 `/sdcard/_mt`，**58 项断言全过**）
- 7 个脚本 `sh -n` 语法检查通过；WebUI JS `node --check` 通过；zip 结构/权限校验通过（`update-binary`/`*.sh`/`system/bin/deepclean` 0755）。
- **标准模式（DEEP_MODE=0）**：清掉 ANR、tombstone、dropbox、`/data/local/tmp`（保留 `shizuku_starter`）、OTA、`/data/log`、`/cache`、heapdump、最近任务快照、bugreports、内部/DE/外部 cache（含隐藏文件）、`.thumbnails`（含 `DCIM/.thumbnails`）、Download 日志/空目录；**保留** `shared_prefs/login.xml`、`databases/chat.db`、`code_cache`、WebView 缓存、包解析缓存/进程统计/厂商日志、Download 安装包、`foo.log`、空目录、残留目录、回收站、`tencent`/`DCIM`/`Documents` 内文件、已安装应用 obb。
- **深度模式（DEEP_MODE=1）**：额外清掉 code_cache、`app_webview/Default/Cache`、包解析缓存、进程统计、厂商日志、Download 安装包、`foo.log`/`bar.tmp`、空目录、已卸载残留；**保留** WebView `Cookies`、登录 token、聊天库、`tencent`/`Documents`/`DCIM` 受保护文件、回收站（需 `CLEAN_TRASH=1`）、已安装应用 obb。
- `CLEAN_TRASH=1`：仅删除回收站目录；`config` 非法值被拒；`webui status` 返回合法 JSON；`status` / `log` / `help` / `action.sh` 入口均正常；配置持久化正常。
- 期间修复：`fmt_kb` 32 位整数溢出（>20 GB 显示 `-5.-77 GB`）；缩略图/回收站 find 误排除 `DCIM`、`Pictures`（App 同步修复）。

### 7.3 v1.3.0 内置 Root 管理器 / 临时 Root 实测（Debug）
| 项目 | 结果 |
|---|---|
| 未检测到 Root 时首页自动弹窗「未检测到 Root 权限」→ 启用内部 Root 获取 / 授权 Root / 暂不 | ✅ 截图 60 |
| 点「启用内部 Root 获取」→ 自动申请 Shizuku 授权 → 点「始终允许」后自动继续，无需再点按钮 | ✅ 截图 61/62 |
| 检测结果：su 不可用、无 Root 管理器、内核 6.1.90-perf+ · ABR-AL80 · V417IR release-keys · Android 15 (SDK 35) · x86_64 · SELinux Permissive、Shizuku 已授权、ADB 根通道 adbd 为 uid=2000 非 root、清理模块仅 Root/临时 Root 可查 | ✅ 截图 62 |
| 公开漏洞参考表匹配：CVE-2023-3269 StackRot、CVE-2024-1086 nf_tables | ✅ |
| 导入自备测试载荷包（SAF 选择 zip）：01 失败载荷（kernel 精确）、02 成功载荷（kernel 精确）、03 机型+系统版本匹配（ABR-AL80 + V417IR）、6.1.145 链同机型负例 → 命中 3 个、负例被链规则排除 | ✅ 截图 68 |
| 一键自动获取：载荷 A 推送 → 执行 → 日志逐行回传 → 退出码 1 → 「自动换下一个候选」→ 载荷 B 执行 → `fake chain complete` → 判定成功；公共组件 cve99490/ko_patch 自动补入暂存目录；失败载荷远端目录自动清理 | ✅ 截图 66 |
| 导入参考 APK「奶蛙提权 3.0.8」：仅提取 `assets/payloads` + `cve99490` + `cve99491` + `ic_timer` → 20 个载荷描述 / 133 个文件 / 28.5 MB；链统计 `6.1.145×15、6.12×1、6.18×1、6.6.127×1、98260×2`；当前模拟器内核 6.1.90 无匹配项时如实提示 | ✅ 截图 67/69 |
| 「清空」已导入载荷 → 目录删除、状态恢复「尚未导入」 | ✅ |

### 7.4 v1.3.1 「杂鱼面具」识别实测（Debug）
| 项目 | 结果 |
|---|---|
| 在模拟器安装包名 `com.sukisu.ultra`、应用名「杂鱼面具」、版本 4.1.3 的测试桩（v1.3.0 及之前确实不在包名表里，因此显示未检测到） | ✅ 截图 70/71 |
| 首页引导弹窗：「检测到 Root 管理器：杂鱼面具，但尚未获得 Root 授权。」 | ✅ 截图 70 |
| 内置 Root 管理器「Root 管理器」行：「杂鱼面具 4.1.3（com.sukisu.ultra）」；其余检测项不变 | ✅ 截图 71 |
| `su` 多路径探测 / Shizuku 身份扫描 su / SukiSU→`sukisu_nova` 载荷管理器映射 | ✅ 代码已合入，需真机 SukiSU Ultra 环境验证 `su` 授权弹窗与清理 |

### 7.5 v1.3.2 6.6.118 内核支持实测（Debug，模拟器内核 6.1.90-perf+）
| 项目 | 结果 |
|---|---|
| 导入测试包：`98260/demo-66118`（kernels 放宽为 6.1.90 以便在模拟器命中）+ `98260/engines/libk66118.so` / `libk66127.so` + 负例 `6.6.118/demo-66118-chain`（同机型同系统版本但不在 6.6.118 内核上） | ✅ 命中 1 个 98260 载荷；6.6.118 链负例被链约束排除（截图 72） |
| 执行自动获取临时 Root：暂存 4 个文件 → 推送 `libk66118.so libk66127.so payload.json run.sh` → `run.sh` 读到 `libk66118.so` → 完成标记 → 日志回传 | ✅ 截图 73 |
| 漏洞参考表：`CVE-2026-98260`（6.6.118–6.6.118）；区间上界未写 patch（如 `6.6`）按 6.6.x 处理；`verCode` 编码防撞码 | ✅ 代码校验；模拟器内核 6.1.90 下命中 3 个（CVE-2023-0386 / CVE-2023-3269 / CVE-2024-1086） |
| 参考载荷 `98260/oppo-reno17pro-66118/payload.json` 的精确内核 `6.6.118-android15-8-gec30016c2cfd-abogki573470180-4k` 匹配；`NAIWA_ROOT_MANAGER_ID=sukisu_nova`（杂鱼面具）映射 | ✅ 逻辑核对；真机 6.6.118（OPPO Reno17 Pro / ColorOS 17）待实测 |

### 7.5.1 v1.3.3 小米内核链支持实测（Debug）
| 项目 | 结果 |
|---|---|
| 逻辑验证 `tools/test_xiaomi_kernel.py`：garnet 5.10.236→5.10、小米 14/15 6.6.x→6.6、小米 13 6.1.x→6.1、小米 10 Ultra 4.19→4.19；精确链 6.6.118/6.1.145 仍优先；MuMu（非小米）不误报 | ✅ 8/8 通过 |
| 内核链识别：模拟器内核 6.1.90-perf+ 由 v1.3.2 的"未命中"变为识别为 `6.1 链` | ✅ 截图 74 |
| 导入测试包 `6.1/xiaomi-a`、`6.1/xiaomi-b`（kernel=6.1.90）+ 负例 `6.6.118/oppo-66118` | ✅ 命中 2 个 6.1 载荷；6.6.118 负例被排除（截图 75/76） |
| 自动获取临时 Root：载荷 A 退出码 1 →「自动换下一个候选」→ 载荷 B `fake chain complete` → 判成功；无 su/KernelSU 时如实提示先安装后授权 | ✅ 截图 77 |
| 小米设备识别（`isXiaomi` + `XIAOMI_KERNELS` + hyperos/miui 版本来源） | ✅ 代码与逻辑验证；真机小米设备显示待验证 |

### 7.5.2 v1.3.4 红米机型内置 + 官方 OTA 入口实测（Debug）
| 项目 | 结果 |
|---|---|
| 机型表扩充到 20 个（MiCode 官方内核源码仓库 275 分支中提取代号 + Android 版本 + 内核基线）；`tools/test_xiaomi_kernel.py` 增加 K70 Pro / K40 / Note 10 Pro / 小米 12 Pro 断言 | ✅ 12/12 通过，代号精确命中优先、内核链映射、精确链优先、非小米不误报 |
| Root 管理器页机型参考卡：显示「共 20 个内置机型」，模拟器（伪装 HUAWEI）如实显示「当前非小米/红米设备」，内核链 6.1 链 | ✅ 截图 78 |
| 「查看机型表」弹窗：20 个机型的型号/代号/Android/内核/方案，底部「官方固件下载」 | ✅ 截图 79 |
| 「官方固件」按钮调起系统浏览器（ChromeTabbedActivity），指向 MIUI 官方固件下载页 | ✅ 实机验证 |
| 合规边界：官方 OTA/内核源码入口仅作导航，App 不内置也不自动生成漏洞利用载荷，载荷仍由用户自备导入 | ✅ 代码核对 |

### 7.5.3 v1.3.5 内置载荷 + boot 镜像解析实测（真机 vivo V2520A / Android 17，内核 6.6.127）
| 项目 | 结果 |
|---|---|
| 内置 20 个载荷展开 | ✅ `files/payloads/6.6.127/naiwa-99490-66127` 等链目录齐全，Root 管理器页显示「内置 + 已导入共 20 个提权载荷（6.1.145×15、6.6.127×1、6.12×1、6.18×1、98260×2）· 公共组件：cve99490/cve99491/ic_timer」 |
| 内核 6.6.127 命中 | ✅ `1. [6.6.127] 6.6.127 · CVE-2026-99490（6 内核通用）（naiwa-99490-66127）` |
| 真机「自动获取临时 Root」 | ✅ race A/B `reclaim=true` → `FINIT kernelsu_live=true` → `[ksu] handoff OK package=com.sukisu.nova` → `[+] fake chain complete` → `su -c id` = `uid=0(root) u:r:ksu:s0`，App 显示「已获取 Root / Root（SukiSU Nova）」（截图 100） |
| boot 镜像检查（真实 boot_a.img 96MB，header v4、raw 内核） | ✅ 提取 release `6.6.127-android15-8-g74f250df7ca1-abogki587457014-4k`，自动选用 `naiwa-99490-66127`（截图 106） |
| 「回退通用载荷」 | ✅ 清除选用，恢复「尚未导入」状态与自动匹配 |
| 说明：真机临时 Root 为本次一次授权实测，载荷已拉起 KernelSU 模块，重启后失效 | — |

### 7.5.4 v1.3.6 清理动画 / 独立杀后台 / 提权应用清单 / rodin 载荷实测（MuMu Android 15 Debug）
| 项目 | 结果 |
|---|---|
| 清理遮罩动画 | ✅ 「仅清本应用缓存」过程中实拍成功：柔和光晕 + 双彗星光环 + 刻度圈 + 四角星 + 轨道粒子，160ms 淡入、结束后自动隐藏（`docs/shots/121_clean_anim_crop.png`） |
| 首页「杀后台」独立入口 | ✅ 工具箱新增卡片，点击进入 `KillActivity`（布局见 `docs/shots/122_kill_gate.png`） |
| 杀后台页面（无权限态） | ✅ 内存卡片 / 权限提示「去设置权限」/ 温和清理卡 / 说明布局正常（`docs/shots/122_kill_gate.png`）；有权限后的列表与 force-stop 流程待真机验证 |
| 内置载荷 21 个 | ✅ `files/payloads/6.6/naiwa-rodin-43499/{payload.json,run.sh,preload.so}` 首次启动展开成功（preload.so 4,684,176 字节，MD5 `f6fbed0690b3d466d6d975ddd2d0e147` 与源一致），Root 管理器页显示「内置 + 已导入共 21 个提权载荷（6.1.145×15、6.12×1、6.18×1、6.6×1、6.6.127×1、98260×2）」与「内置 21 个机型」（`docs/shots/123_root_mgr_v136.png`） |
| 提权 shell 命令格式 | ✅ 模拟器 adb root 验证 `pm list packages -U --user 0`、`pm list packages -s --user 0`、`ps -A -o PID,RSS,NAME`、HOME/输入法查询输出均可被 `AppList` / `KillEngine` 正确解析；按输出模拟筛选得到后台第三方应用 |
| `tools/test_xiaomi_kernel.py` | ✅ 13/13（新增 rodin 6.6.77 机型命中 rodin 断言） |
| 未验证 | ⚠ 模拟器无 su / Shizuku 服务且为 x86_64：rodin `preload.so` 真机提权、杀后台实际 `force-stop`、Root 应用清单扫描端到端待 Redmi Turbo 4 真机确认 |

### 7.5.5 v1.3.7 重复副本 + 针对性清理实测（MuMu Android 15 + Shizuku 已授权，Debug）
| 项目 | 结果 |
|---|---|
| 针对性清理（网易云音乐测试包） | ✅ 19.5 MB（cache 5 + code_cache 1 + image_cache 4 + video_cache 1.5 + webview Cache 1 + 外部 cache 2 + 网易云 Cache 5）；清理后 7 个缓存目录清空，databases / shared_prefs / important.dat / Cookies / `Music/download.mp3` 完整保留（`docs/shots/124_plan_list.png`、`125_plan_done.png`） |
| 聊天类边界（微信测试包） | ✅ 仅计 4.0 MB（base 3 MB + 外部 cache 1 MB）；`files/image_cache` 2 MB、`files/imagecache` 2 MB、`EnMicroMsg.db`、Cookies 未计入也未删除 |
| 应用安装重复副本 | ✅ 显示「56.8 MB · 3 个文件」（2 份已安装 debug 包副本 + 1 份已安装测试包副本）；同包名不同签名的 `fake_debug.apk`（29.9 MB）/`fake_cloudmusic.apk` 与 `not_an_apk.apk` 均被排除；确认清理后仅 3 个真副本被删除（`docs/shots/126_dup_junk.png`） |
| 安装会话暂存筛选 | ✅ adb root 下验证筛选脚本：仅旧 `vmdl999001.tmp`（3 MB，mtime 2026-01-01）命中，新建 `vmdl999002.tmp` 不命中（App 内仅 Root / 临时 Root 路径生效） |
| `find /sdcard/` 符号链接修复 | ✅ 修复后「相册缩略图缓存」由漏扫 0 B 变为正确统计 983 KB（3 个目录） |
| 首页入口与布局 | ✅ 工具箱新增「针对性清理」「杀后台」两个独立入口（`docs/shots/127_home_v137.png`） |
| 未验证 | ⚠ 真实微信 / QQ / 抖音等商业应用的目录布局与清理效果；`vmdl` 清理 UI 端到端；Android 8~10 与 vivo / 小米 ROM 上 `/sdcard/Documents` 的 Shizuku 复制权限 |

### 7.6 仍待真机 / 真实环境验证
- 真机 Root 全流程（`su -c`、真实 `/data/*` 清理、`drop_caches`）：模拟器无 `su`，仅沙盒脚本级验证。
- 6.6.118 真机（如 OPPO Reno17 Pro，内核 `6.6.118-android15-8-gec30016c2cfd-abogki573470180-4k`）上 `libk66118.so` 的实际提权成功率与 LKO 加载需在真机验证；非该精确 release 的 6.6.118 机型需要对应的动态 profile / 载荷。
- 真机「杂鱼面具（SukiSU Ultra）」授权弹窗与 `su` 实际路径（`/data/adb/ksu/bin/su`）需在你的手机上验证：更新到 v1.3.1 后点「授权 Root」并在杂鱼面具弹窗里允许本应用。
- 真实设备上的「内部 Root 获取」：MuMu 模拟器为 user build、内核 6.1.90（v1.3.3 起落在新加入的 `6.1` 通用链）且没有 KernelSU/可加载 LKO 环境，因此仅验证了编排、匹配、推送、执行、日志、失败自动换下一个的完整链路；真机 vivo / iQOO（6.1.145 / 6.6.127 / 6.12 / 6.18）与小米 / 红米（6.6 / 6.1 / 5.10 garnet / 4.19 cas）上载荷本身能否成功取决于内核补丁、SELinux 与是否安装 KernelSU / SukiSU（杂鱼面具）。
- 小米 / 红米真机识别与提权：21 个机型的内核参考来自 MiCode 官方内核源码仓库分支与公开项目资料（garnet 的 `5.10.236-android12-9` ADB preload.so / DOSTVER1.5、小米 15 的 KSU+LSP、小米 10 Ultra cas 的 4.19 等），机型代号 / 内核 / 方案参考表（`XIAOMI_KERNELS`）与官方 OTA 入口仅作提示与导航；实际命中与成功率需在你的真机上导入对应载荷后验证。App 不会自动下载 OTA 或从中生成载荷。
- 参考 App 的「解析偏移」：6.12 / 6.6.127 部分内核需要从 boot.img / OTA 解析生成 `profile.txt`、`gates.env`、`syms`；本 App 暂未内置解析器，可先用参考 App 解析后把对应文件放进导入的载荷目录（或等待后续版本接入）。
- 模块在 Magisk / KernelSU / APatch 管理器中的**实际刷入、重启生效、`action.sh` 按钮、WebUI 渲染**：无 Root 环境，未实机验证（脚本与安装器逻辑按三者规范编写，`update-binary` 走 Magisk 模板，`customize.sh` 同时被三种安装器 source）。
- GitHub 自动更新已完成端到端实测（见 7.1）；vivo/OriginOS 真机上 Shizuku 的 `pm trim-caches` 行为待确认。
- `service.sh` 的开机清理与每日定时循环未在真实开机流程中跑过（沙盒只验证了 `load_cfg` 与脚本本身）。

---

## 8. GitHub 发布状态（已上线）

- 仓库：`https://github.com/yuanjundi/deepclean`（Public，默认分支 `main`，已推送最新提交）
- Releases：
  - `v1.3.7`（latest）：`DeepClean-v1.3.7.apk`（26.7 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.3.6`：`DeepClean-v1.3.6.apk`（26.6 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.3.5`：`DeepClean-v1.3.5.apk`（22.1 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.3.4`：`DeepClean-v1.3.4.apk`（4.5 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.3.3`：`DeepClean-v1.3.3.apk`（4.5 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.3.2`：`DeepClean-v1.3.2.apk`（4.5 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.3.1`：`DeepClean-v1.3.1.apk`（4.5 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.3.0`：`DeepClean-v1.3.0.apk`（4.5 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.2.1`：`DeepClean-v1.2.1.apk`（4.5 MB）、`DeepClean-RootModule-v1.1.0.zip`（17 KB）
  - `v1.2.0`：`DeepClean-v1.2.0.apk`、`DeepClean-RootModule-v1.1.0.zip`
- 发布方式：`python tools/publish_github.py --tag v1.2.x`（脚本读取 `deepclean/.github_token` 或环境变量 `GITHUB_TOKEN`；该文件已在 `.gitignore` 中，不会入库）。GitHub 附件名只接受 ASCII，脚本会把中文文件名规范成 `DeepClean-<tag>.apk` / `DeepClean-RootModule-v<版本>.zip`。
- 安全提示：本次使用的 token 曾出现在聊天记录里，建议用完后到 GitHub → Settings → Developer settings → Personal access tokens 撤销或更换；撤销后删除 `deepclean/.github_token` 即可（不影响已安装的 App 与已发布 Release）。
- 源码仓库不含：`android/keystore/`、`android/keystore.properties`、`android/local.properties`、`dist/`、`.github_token`、构建产物。

---

## 9. 已知限制

- Shizuku 模式无法按单个应用清内部缓存（Android 9+ 限制）；如厂商 ROM 把 `pm trim-caches` 也限制了，App 会如实提示「系统接口未减少可清理缓存」。
- `StorageStatsManager.cacheBytes` 含目录块开销，个别应用清完仍可能 >128 KB（如正在运行的 App 的 code_cache 立即重建），此时会如实显示。
- GitHub Release 附件在部分网络环境可能下载缓慢/失败（`objects.githubusercontent.com`），失败时可点「打开 Release 页面」手动下载。
- 模块未在真实 Root 管理器里刷入验证；「回收站」「已卸载残留」删除后不可恢复，需手动勾选确认。
- 临时 Root 载荷已内置 21 个（来自参考实现 + rodin CVE-2026-43499），也支持导入自备载荷与 boot 镜像解析；针对性清理只清内置白名单缓存目录，实际商业应用的私有缓存目录可能未全部覆盖；真机成功率取决于内核补丁与是否安装 KernelSU / SukiSU Nova（vivo V2520A 6.6.127 已验证成功）。ADB 根通道仅在 adbd 以 root 运行时可用（userdebug/eng 或开启 adb root 的设备 / 模拟器）。
