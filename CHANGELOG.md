# 更新日志

## v1.3.7（2027-01-03）

### 新增
- **应用安装重复副本清理（系统垃圾 → 存储垃圾 → 「应用安装重复副本」）**：
  - 扫描 `/sdcard/Documents`、`/sdcard/Desktop` 子目录与 `/sdcard` 顶层的 `.apk`，通过提权 shell 复制到应用自己的外部暂存目录后用 `PackageManager.getPackageArchiveInfo` 读取包名 / 版本 / 签名；仅当「已安装应用同包名 + 同签名 + 已安装版本 ≥ 安装包版本」时判定为安装时留下的重复副本（真正待更新的新版本 APK 或签名不同的改包会保留）；
  - Root / 临时 Root 额外清理 `/data/app/vmdl<数字>.tmp` 安装会话暂存目录（仅清理 30 分钟前创建、非正在安装的残留）；
  - 不删已安装应用本体；Download 里的安装包仍由「下载目录安装包」负责（避免重复统计）；风险标记「需确认」、默认不勾选，勾选后清理前弹窗确认；
  - 修复：`find /sdcard` 因 `/sdcard` 为符号链接不下降的问题（改用 `find /sdcard/`），顺带修复相册缩略图 `.thumbnails`、回收站、存储卡日志、全盘空目录等基于 `find /sdcard` 的扫描（实测缩略图 983 KB 此前漏扫）。
- **针对性清理：常用软件专属清理计划**（首页工具箱新增「针对性清理」卡片 → `PlanActivity`，内核 `engine/AppCleanPlans.kt`）：
  - 内置 **41 个常用软件**的清理计划：微信 / QQ / TIM / 企业微信 / 钉钉 / 飞书 / 微博 / 小红书 / 知乎 / 今日头条 / 抖音 / 抖音极速版 / 快手 / 快手极速版 / 腾讯视频 / 爱奇艺 / 优酷 / 芒果TV / 哔哩哔哩 / 网易云音乐 / QQ音乐 / 酷狗音乐 / 淘宝 / 支付宝 / 拼多多 / 京东 / 美团 / 饿了么 / 闲鱼 / 携程旅行 / Chrome / 夸克 / UC / QQ浏览器 / 百度 / 高德地图 / 百度地图 / 剪映 / 王者荣耀 / 和平精英 / 原神；
  - 每个计划包含：应用 `cache` / `code_cache`、外部 `Android/data/<pkg>/cache`、`app_webview` / `app_chrome` 下的 `Cache / Code Cache / GPUCache / DawnCache / CacheStorage / ScriptCache / HTTP Cache`；**非聊天类**再按严格缓存目录名白名单（`image_cache / video_cache / http_cache / glide_cache / player_cache / okhttp_cache / sticker_cache` 等 44 个名字）扫描 `/data/user/0/<pkg>/` 下 3 层内目录；网易云音乐额外清理 `/sdcard/netease/cloudmusic/Cache`（音乐播放缓存）；
  - **聊天 / 通讯类（微信、QQ、TIM、企业微信、钉钉、飞书）只清基础项，不递归扫描**；所有计划明确排除 `shared_prefs / databases / no_backup`，不碰聊天记录、图片/视频原文件、离线下载、账号登录信息、Cookie、数据库；
  - 页面展示命中已安装常用软件数、每个软件的预计可清理大小 / 清理项 / 「不碰什么」，默认全选，执行前弹窗逐项列出清理范围，清理后重扫并显示结果卡（本次释放 / 涉及软件 / 剩余可清理）；空态与无权限态分别提示。
- 版本号 `1.3.7` / `versionCode 13`。

### 实测（MuMu Android 15 / API 35 + Shizuku 已授权，Debug）
- **针对性清理（网易云音乐测试包）**：构造 cache 5 MB、code_cache 1 MB、`files/image_cache` 4 MB、`files/video_cache` 1.5 MB、`app_webview/.../Cache` 1 MB、外部 cache 2 MB、`/sdcard/netease/cloudmusic/Cache` 5 MB（合计 19.5 MB），同时放置 databases 100 KB、shared_prefs、`files/important.dat` 200 KB、Cookies、`Music/download.mp3` 2 MB → 页面显示「19.5 MB · 1 个可清理」，执行后结果卡「本次按计划清理 19.5 MB」；核对：7 个缓存目录全部清空，databases / shared_prefs / important.dat / Cookies / 离线音乐文件全部保留（`docs/shots/124_plan_list.png`、`125_plan_done.png`）。
- **聊天类边界（微信测试包）**：构造 cache 1 MB、code_cache 1 MB、app_webview Cache 1 MB、外部 cache 1 MB 与 `files/image_cache` 2 MB、`files/imagecache` 2 MB、`databases/EnMicroMsg.db`、Cookies → 页面仅计 4.0 MB（图片缓存未计入），执行后 4 个缓存目录清空，`files/image_cache`、`files/imagecache`、数据库、Cookies 原样保留。
- **应用安装重复副本**：布置 `/sdcard/dup_debug.apk`（29,766,181 B，已安装 debug 包同签名）、`/sdcard/Documents/dup/debug_copy2.apk`（同文件副本）、`/sdcard/Documents/dup/cloudmusic_test.apk`（已安装测试包同签名 12,634 B）、`/sdcard/Documents/dup/fake_debug.apk`（同包名不同签名 29.9 MB）、`/sdcard/Documents/fake_cloudmusic.apk`（同包名不同签名）、`not_an_apk.apk`（非 APK）→ 页面精确显示「56.8 MB · 3 个文件」（仅 3 个真副本），勾选清理并确认后 3 个副本删除，同包名不同签名的假副本保留，已安装应用及其数据完好（`docs/shots/126_dup_junk.png`）。
- **安装会话暂存**：创建 `/data/app/vmdl999001.tmp`（3 MB，mtime 置为 2026-01-01）与 `/data/app/vmdl999002.tmp`（新建）→ 在 adb root 下执行同款筛选脚本，只输出旧的 `vmdl999001.tmp`，新建的未命中（Shizuku 模式下 App 不扫描 `/data/app`，这一项仅 Root / 临时 Root 生效）。
- 首页「针对性清理」入口与「杀后台」入口布局正常（`docs/shots/127_home_v137.png`）。

### 未验证 / 待真机确认
- 针对性清理在真实微信 / QQ / 抖音等商业应用上的目录布局与清理效果（本次用同包名测试包验证了计划逻辑与安全边界；真实应用可能还有未列入白名单的缓存目录，计划只清白名单项，不会误删）。
- `/data/app/vmdl*.tmp` 清理的 UI 端到端（仅在 adb root 下验证了筛选脚本；App 内需 Root / 临时 Root 模式）。
- 重复副本清理在 Android 8~10 分区存储差异、vivo/小米等 ROM 上的 `/sdcard/Documents` 可写性与 Shizuku 复制权限需真机复测。


## v1.3.6（2027-01-02）

### 新增
- **清理过程动画升级**：新增自绘控件 `CleanAnimView`（`ui/widget/CleanAnimView.kt`），替换一键深度清理 / 应用缓存 / 系统垃圾 / 一键加速 / 杀后台 5 个页面的清理中遮罩：呼吸柔光 + 扩散清扫波纹 + 双反向渐变彗星光环（带高光头部）+ 48 格旋转刻度圈 + 中央渐变核心与旋转四角星 + 6 颗环绕轨道粒子；3 秒无缝循环，仅可见且附着窗口时运行（离开页面即停，不耗电）。遮罩同时加入 160ms 淡入。
- **「杀后台」独立功能（与深度模式解耦）**：
  - 深度模式（狠）不再杀后台：`MainActivity` 一键深度清理移除 `force-stop` 步骤（只保留更彻底的清理 + Root 下释放页缓存），首页深度模式说明更新为「不杀后台」；`BoostActivity` 一键加速不再清理后台进程，仅保留日志缓冲 / 页缓存 / FSTRIM。
  - 新增独立页面 `KillActivity`（首页工具箱新增「杀后台」卡片进入）：顶部内存卡片 + 「一键杀后台」按钮；列出当前真正在后台运行的第三方应用（名称、占用内存、进程数、勾选框），默认全选；「结束选中 N 个应用」逐项 `am force-stop`（只结束进程，不清数据）；保留微信 / QQ / TIM / 企业微信 / 钉钉 / 飞书、默认桌面、默认输入法与自身；另有「温和清理可回收进程（am kill-all）」与结果卡（结束数量 / 可用内存增量）。
- **应用列表改用提权 shell 查询**：新增 `engine/AppList.kt`，Root / 临时 Root / Shizuku 模式下应用清单一律走 `pm list packages -U --user 0` + `pm list packages -s --user 0`（经 RootShell / Shizuku shell 执行），不再依赖系统 `PackageManager.getInstalledApplications`（避免系统列表漏应用）；`AppCacheScanner` 与「杀后台」的 `KillEngine` 都改用该清单（`KillEngine` 运行进程用 `ps -A -o PID,RSS,NAME` 读取）；只有普通模式 / shell 失败时才回退 PackageManager。
- **Redmi Turbo 4 / POCO X7 Pro（rodin）专用提权载荷**：内置 `assets/payloads/6.6/naiwa-rodin-43499/`（`preload.so` 4,684,176 字节，SHA-256 `dc06b51d0b9e402afc9f661642645159cfc20fb2e60203c55ce375f652cf924b`，来自开源项目 woshimaniubi8/CVE-2026-43499-root-KernelSU 的 rodin 预编译产物，GPL-3.0；CVE-2026-43499 rtmutex UAF，影响 6.2 ≤ 内核 < 6.6.140）。
  - `payload.json`：`models = rodin / 2412DRT0AC / 2412DPC0AG / 2412DPC0AI`，落入 `6.6` 链，可按机型自动命中（覆盖 HyperOS 2/3/4 的 6.6.30 / 6.6.56 / 6.6.77 / 6.6.118 等 rodin 内核，内核 ≥ 6.6.140 已在脚本内跳过）；
  - `run.sh`：`LD_PRELOAD=preload.so /system/bin/toybox id` 触发提权并由内嵌 ksud 执行 `late-load --allow-shell --package-name <已安装管理器包名>`，校验 `uid=0` / `su -c id` 后输出 `KSU_STATE READY`，失败返回非 0 交给「失败自动换下一个候选」；
  - 内置载荷总数 20 → 21（`6.6×1` 新增）；`XIAOMI_KERNELS` 新增 rodin 参考项（共 21 个机型），`tools/test_xiaomi_kernel.py` 加 rodin 断言。
- 版本号 `1.3.6` / `versionCode 12`。

### 实测（MuMu 模拟器 Android 15 / API 35，Debug）
- 清理遮罩动画在「仅清本应用缓存」过程中实拍成功（`docs/shots/122_kill_gate.png` 为杀后台页、`docs/shots/123_root_mgr_v136.png` 为内置 21 个载荷、`docs/shots/121_clean_anim_crop.png` 为动画卡片裁切）；动画卡片渲染正常、160ms 淡入正常、清理结束正常隐藏。
- 「杀后台」页无权限态验证：内存卡片、权限提示卡（去设置权限）、温和清理卡与底部说明布局正常。
- 提权 shell 命令格式在模拟器 adb root 下验证：`pm list packages -U --user 0`（`package:<pkg> uid:<n>`）、`pm list packages -s`、`ps -A -o PID,RSS,NAME`（含表头跳过、进程名完整）、`cmd package resolve-activity --brief …HOME` 与 `settings get secure default_input_method` 均可正确解析；按该输出模拟筛选逻辑可正确得到后台第三方应用。
- 内置 21 个载荷在首次启动后展开到 `files/payloads/`：`6.6/naiwa-rodin-43499/{payload.json,run.sh,preload.so}`，设备内 `preload.so` 大小与 MD5 与源文件一致；Root 管理器页显示「内置 + 已导入共 21 个提权载荷（6.1.145×15、6.12×1、6.18×1、6.6×1、6.6.127×1、98260×2）」。
- `tools/test_xiaomi_kernel.py` 13/13 通过。

### 未验证 / 待真机确认
- rodin `preload.so` 仅做 ELF（aarch64）与文件完整性校验，**未在 Redmi Turbo 4 真机实测提权**（上游项目称 rodin 实机已验证，但不同 HyperOS 版本 / 内核 build 偏移可能不同，失败时请重启后再试，勿重复触发）。
- 模拟器为 x86_64 且无可用 su / Shizuku 服务，杀后台的实际 `force-stop` 执行、提权 shell 应用清单扫描的端到端流程待在真机验证。

## v1.3.5（2026-12-31）

### 新增
- **内置 20 个提权载荷**（来自参考实现 / 奶蛙提权 3.0.8 的 `assets/payloads`）：`6.1.145×15`、`6.6.127`、`6.12`、`6.18`、`98260×2`，外加公共组件 `cve99490 / cve99491 / ic_timer`。APK 首次启动时由 `PayloadStore.installBuiltin` 展开到私有目录 `filesDir/payloads/<链>/<载荷>/`（只补缺不覆盖用户导入的载荷），APK 体积由 4.7 MB 增至约 23 MB。Root 管理器页不再要求先「导入提权载荷」。
- **导入 boot 镜像解析**（新按钮「导入 boot 镜像解析」+「回退通用载荷」）：
  - 解析前检查（`BootImageParser`，纯流式只读，支持 boot header v0–v4）：`ANDROID!` magic、`kernel_size`、`ARM64` magic（内核 0x38 处 `ARM\x64`）、压缩格式（gzip / lz4 / lz4 frame / zstd / raw）、提取内核 release（`Linux version …`，raw 内核会流式扫描整个 kernel 直到查到为止）。
  - 检查通过 → 按提取出的内核 release 匹配内置载荷（`payload.json` 的 `kernels` 精确匹配，其次同内核链）→ 写入 `BootProfileStore`，`matchPayloads` 对该载荷加权 100 优先选用；
  - 「回退通用载荷」清除选用记录，恢复按设备指纹自动匹配；检查未通过或没有匹配载荷时自动回退并给出原因。
- 真机实测（vivo V2520A / PD2520，Android 17，内核 `6.6.127-android15-8-g74f250df7ca1-abogki587457014-4k`）：
  - 内置载荷自动命中 1 个：`[6.6.127] 6.6.127 · CVE-2026-99490（6 内核通用）（naiwa-99490-66127）`；
  - 点「自动获取临时 Root」→ Shizuku shell 推送 38 个文件到 `/data/local/tmp/deepclean-payloads/6.6.127/naiwa-99490-66127-*` → race A / race B 均 `reclaim=true` → `FINIT kernelsu_live=true` → `[ksu] handoff OK package=com.sukisu.nova` → `[+] fake chain complete` → App 校验 `su -c id` 为 `uid=0(root) context=u:r:ksu:s0`，界面显示「已获取 Root / Root（SukiSU Nova）」；
  - 真实 `boot_a.img`（96 MB）导入检查通过（header v4、raw 内核、release 提取正确）→ 自动选用 `naiwa-99490-66127`；「回退通用载荷」恢复未选用状态。
- 修复：`installBuiltin` 首次展开时把 `<链>/` 目录层级压平（导致 6.6.127/6.12/6.18/98260 的链名为空，`[ ]`），现保留层级并在启动时清理旧的压平目录。
- 安装 / 调试辅助：`tools/install_vivo.py`（adb install 自动点 vivo「继续安装」）、`tools/keep_awake.py`（插电保持唤醒，可 `--restore`）。

## v1.3.4（2026-12-30）

### 新增
- **红米 / 小米机型内核参考表扩充到 20 个机型**：数据来源为小米官方内核源码仓库（MiCode/Xiaomi_Kernel_OpenSource，275 个分支），机型代号 / 机型 / 内核主分支 / Android 版本均来自官方分支命名（o=8…u=14）：
  - 红米：Note 13 Pro（garnet）、K70 Pro（manet）、K40（alioth）、K20（davinci）、K20 Pro（cepheus）、Note 10 Pro（sweet）、Note 7 Pro（violet）、10X 4G/9/POCO M2（lancelot）、6/6A（cactus）；
  - POCO：C40（frost）；小米：15（houji）、14（eagle）、13/13 Pro（fuxi）、13 Ultra（ishtar）、10 Ultra（cas）、11（venus）、11 青春版（lisa）、12 Pro（daumier）、MIX 3（perseus）、MAX3/Note 3（nitrogen）。
- **官方资源入口（可点击打开）**：Root 管理器页新增「红米/小米机型内核参考」卡片，含三按钮：
  - 「查看机型表」：弹窗列出 20 个机型，点单项打开该机型在 MiCode 官方仓库的内核源码分支；
  - 「内核源码」：打开 MiCode 官方内核源码仓库主页；
  - 「官方固件」：打开 MIUI 官方固件（OTA 完整包）下载页 `https://www.miui.com/download.html`。
- 机型识别改为**代号精确命中优先**（device/product 里的 garnet/manet/alioth…），未命中才按内核主分支兜底（最多 4 个参考），避免同内核机型全部刷屏。
- 合规边界不变：App 仍**不内置任何漏洞利用代码**，也不自动从 OTA 生成载荷；官方 OTA/内核源码入口只用于让用户获取自己设备的公开固件与内核资料，载荷继续由用户自备导入。

### 实测（MuMu Android 15，Debug）
- `tools/test_xiaomi_kernel.py` 扩充到 20 机型 + 新增红米 K70 Pro/K40/Note 10 Pro/小米 12 Pro 断言：**12/12 通过**（代号精确命中、内核链映射、精确链优先、非小米不误报）。
- Root 管理器页新卡正确显示「共 20 个内置机型」，模拟器（伪装为 HUAWEI）如实显示「当前非小米/红米设备」，内核链 6.1 链（截图 78）。
- 「查看机型表」弹窗完整显示 20 个机型的型号/代号/Android/内核/方案，底部有「官方固件下载」（截图 79）。
- 「官方固件」按钮成功调起系统浏览器（ChromeTabbedActivity）。

## v1.3.3（2026-12-30）

### 新增
- **小米 / 红米内核链支持**：内核链识别新增小米常见内核的通用链，避免这些内核"未命中链"而无法匹配载荷：
  - `6.6` 链（小米 14 / 15 等骁龙 8 Gen3 / Elite 机型，内核 6.6.x）；
  - `6.1` 链（小米 13 系 / 部分红米，内核 6.1.x）；
  - `5.10`（红米 Note 13 Pro 4G「garnet」内核 `5.10.236-android12-9`）、`5.15`、`4.19`（小米 10 Ultra「cas」等老机型）、`4.14`；
  - 精确链（`6.1.145 / 6.1.172 / 6.6.118 / 6.6.127 / 6.12 / 6.18`）继续优先，不被通用链抢占。
- **小米设备识别与参考表**：新增 `XIAOMI_KERNELS` 参考清单（garnet / cas / houji / eagle / fuxi 的型号、内核与常见方案），Root 管理器页在小米 / 红米 / POCO 设备上自动显示识别结果与内核参考；系统版本来源纳入 `hyperos / miui / xiaomi` 字样，便于载荷的 `systemVersions` 字段匹配。
- 公开漏洞参考表补充：Dirty Pipe（CVE-2022-0847）说明加入小米 / 红米 HyperOS 5.10/5.15 内核（如 garnet 5.10.236）。

### 调研依据（公开来源，仅作元数据参考，App 不内置任何利用代码）
- 红米 Note 13 Pro 4G（garnet）内核 `5.10.236-android12-9`：公开临时 root 工具通过 ADB + `preload.so`（su 标识 `DOSTVER1.5`，重启失效）。
- 小米 15（Android 16）：公开项目 mi_nobl_root 使用 KSU + LSP 方案。
- 小米 10 Ultra（cas，sm8250）：需自编译 KernelSU 内核。
- 小米 14/15（骁龙 8 Gen3/Elite）常见 6.6.x、小米 13 系 6.1.x/5.15.x 内核分支；实际以支持设备 `uname -r` 为准。

### 实测（MuMu Android 15，Debug）
- 逻辑验证脚本 `tools/test_xiaomi_kernel.py`：8/8 通过——小米各机型内核正确映射到新链，精确链优先，非小米厂商不误报。
- 端到端：内核链由原来的"未命中"变为识别为 `6.1 链`；导入 `6.1` 链测试载荷 2 个 + `6.6.118` 负例 1 个，命中 2 个、负例被正确排除（截图 74/75/76）。
- 自动获取临时 Root：载荷 A 退出码 1 → 日志 `自动换下一个候选` → 载荷 B 输出完成标记 `fake chain complete` → 判成功；模拟器无 su/KernelSU 时如实提示需先安装后授权（截图 77）。

## v1.3.2（2026-12-30）

### 新增
- **支持 6.6.118 内核（CVE-2026-98260）**：
  - 内核链识别新增 `6.6.118`（`chainForKernel`）：`assets/payloads/6.6.118/...` 的载荷只会在 6.6.118 内核上生效（链约束），其它内核会被排除；
  - 公开漏洞参考表新增 **CVE-2026-98260 · POSIX CPU timer UAF**（6.6.118，如 ColorOS 17 · OPPO Reno17 Pro；动态 profile 载荷 `libk66118.so` 加载 KernelSU / SukiSU LKO）；
  - **98260 动态引擎链支持**：暂存载荷时自动把链目录下的 `engines/`（如 `libk66118.so`、`libk66127.so`）补入载荷目录（不覆盖载荷自带文件），参考载荷 `98260/oppo-reno17pro-66118/run.sh` 里的 `exec "$DIR/libk66118.so" run` 可直接运行；该载荷按精确内核 release `6.6.118-android15-8-gec30016c2cfd-abogki573470180-4k` 匹配；
  - 修复漏洞参考表区间上界：未写 patch 的版本（如 `6.6`）现在包含该分支全部 patch（6.6.x，此前 `6.6.118` 会漏掉 CVE-2024-1086）；版本编码改为 `major*1_000_000 + minor*10_000 + patch`，避免 `6.6.118` 与 `6.7.18` 撞码。
- 相关文案（Root 管理器页说明、内核链未命中提示）补上 6.6.118 与 98260 engines 规则。

### 实测（MuMu Android 15，Debug）
- 导入测试包（含 `98260/demo-66118` + `98260/engines/libk66118.so` + 负例 `6.6.118/demo-66118-chain`）：命中 1 个 98260 载荷，6.6.118 链 + 同机型的负例被链规则排除（截图 72）。
- 执行自动获取临时 Root：暂存 4 个文件并推送 `libk66118.so libk66127.so payload.json run.sh`，`run.sh` 读到引擎内容（`engine=libk66118.so present: fake CVE-2026-98260 engine for kernel 6.6.118`）并完成，日志回传正常（截图 73）。

## v1.3.1（2026-12-30）

### 修复
- **检测不到「杂鱼面具」/ SukiSU Ultra**：它基于 KernelSU，包名 `com.sukisu.ultra`，之前的管理器包名表里没有它。
  - Root 管理器包名表新增 `com.sukisu.ultra`（SukiSU Ultra）、`com.sukisu.legacy`（SukiSU）；
  - 新增兜底扫描：遍历全部已安装应用（`QUERY_ALL_PACKAGES`），按包名 / 应用名特征（`magisk / kernelsu / suki su / apatch / supersu / mksu / kernelpatch / 面具 / 杂鱼 / 超级用户 …`）识别未知分支的 Root 管理器，显示应用自己的名字、版本与包名（如「杂鱼面具 4.1.3（com.sukisu.ultra）」）；
  - 引导弹窗/状态文案同步补上 SukiSU（杂鱼面具）。
- **su 探测更稳**：`RootShell` 与 `findSuBinaries` 不再只依赖 PATH 里的 `su`，依次尝试 `su`、`/data/adb/ksu/bin/su`、`/system/bin/su`、`/system/xbin/su`、`/debug_ramdisk/su`、`/data/adb/ap/bin/su`、`/data/adb/magisk/su` 等并缓存可用路径（兼容 KernelSU / SukiSU / Magisk / APatch 与隐藏/改名 su）；第一次 `su -c id` 等待授权弹窗的时间从 9 秒提高到 20 秒。
- 有 Shizuku 授权时用 shell 身份扫描 su 二进制（可访问 `/data/adb/ksu/bin/su` 等应用 uid 看不到的路径）。
- Root 方案名与载荷授权小修：`probeRoot` 识别 SukiSU/杂鱼，方案显示「Root（SukiSU Ultra / 杂鱼面具）」；KernelSU 系管理器映射到参考载荷 id（SukiSU → `sukisu_nova`，KernelSU → `kernelsu`），`NAIWA_ROOT_MANAGER_PACKAGE` 使用实际检测到的包名（如 `com.sukisu.ultra`）。

### 实测
- 在模拟器安装包名 `com.sukisu.ultra`、应用名「杂鱼面具」、版本 4.1.3 的测试桩：首页弹窗显示「检测到 Root 管理器：杂鱼面具，但尚未获得 Root 授权」；内置 Root 管理器页「Root 管理器」一行显示「杂鱼面具 4.1.3（com.sukisu.ultra）」（截图 70/71）。

## v1.3.0（2026-12-30）

### 新增
- **内置 Root 管理器**（「权限模式」页 → 内置 Root 管理器）：参考「奶蛙提权」架构，自动检测 Root 方案 / Root 管理器（Magisk、Magisk Alpha/Delta、KernelSU、KernelSU Next、APatch、SuperSU、KingRoot 等）/ su 二进制 / 内核与设备指纹 / Shizuku / ADB 根通道 / 深度清理模块安装状态，并提供「授权 Root」「自动获取临时 Root」「打开 Root 管理器」。
- **全自动「内部 Root 获取（临时 Root）」**（需先授权 Shizuku 作为 shell 通道）：
  1. 检测 su / Root 管理器；已有可用 Root 直接返回；
  2. 读取设备指纹：内核 release（`uname -r`）、机型（`Build.MODEL / DEVICE / PRODUCT / 厂商+型号`）、系统版本（`Build.DISPLAY` 原文 + 其中的数字版本片段）、Android 版本、ABI、SELinux；
  3. 先尝试本机 ADB root 通道（`127.0.0.1` 的 adb tcp 端口 / 5555；`ro.debuggable=1` 时用 Shizuku 重启 adbd 为 root）；
  4. **按参考实现规则自动匹配提权载荷**：内核链（6.1.145 / 6.1.172 / 6.6.127 / 6.12 / 6.18 / 5.10 / 5.15 / 5），6.1.145 / 6.1.172 链按「机型 + 系统版本」contains 子串匹配，其余按完整内核 release 匹配；命中多个按精确度排序逐个执行，**失败自动换下一个候选**；
  5. 每个载荷经 Shizuku shell 推送到 `/data/local/tmp/deepclean-payloads/<链>/<载荷>-<时间>-<随机>`，统一 `chmod 755`，注入 `NAIWA_*` 系列环境变量（与参考实现一致）后后台执行入口（默认 `run.sh`），`payload.log` 实时回传到「执行日志」；
  6. 退出码 0 / 完成标记（`fake chain complete`、`KSU_STATE READY`）视为载荷成功：若 `su` 已可用则直接获得 Root；若已拉起 KernelSU / SukiSU Nova 则提示并一键打开管理器授权；超时（300 秒）不强杀进程（避免 parked 进程异常）；
  7. 兜底仍支持 `/data/adb/deepclean/exploits/<CVE>/payload` 通用漏洞目录（按公开漏洞参考表逐个校验 su）。
- **导入提权载荷（APK / zip）**：App 本身**不内置任何漏洞利用代码**；在内置 Root 管理器页点「导入提权载荷」选择自备的提权 APK（例如 奶蛙提权 APK）或载荷 zip，仅提取其中的 `assets/payloads/**` 与 `assets/cve99490/**`、`assets/cve99491/**`、`assets/ic_timer/**` 到应用私有目录（实测导入参考 APK：20 个载荷 / 133 个文件 / 28.5 MB，覆盖 6.1.145×15、6.12×1、6.18×1、6.6.127×1、98260×2）；支持「清空」已导入载荷。
- **无 Root 引导弹窗**：启动 / 回到首页时自动检测，未检测到 Root 管理器与可用 Root 时弹出提示，可选「启用内部 Root 获取」（直达并自动开始流程）、「授权 Root」或「暂不」（已选择「普通模式 / Shizuku 模式」偏好时不再打扰）。
- **临时 Root 模式（`PrivMode.TEMP`）**：内部 Root 获取成功（ADB root 通道）后，本机 adb root 通道作为 `uid 0` 执行器接入全部清理能力（逐应用缓存 / code_cache / WebView 缓存、系统垃圾、页缓存、TRIM 等），首页与权限模式页显示「临时 Root 模式」，重启或 adbd 关闭后自动失效并可重新获取。

### 优化
- 全部 `activeMode == ROOT` 判断改为 `pm.isRoot`（含临时 Root），应用缓存、系统垃圾、加速、一键深度清理对临时 Root 一视同仁。
- Root 管理器页底部「打开 Root 管理器」、清理模块状态仅在 uid 0（Root / 临时 Root）时查询，避免 Shizuku 下误报「未安装」。

### 实测（MuMu 模拟器 Android 15，调试包）
- 未检测到 Root 时首页弹窗 → 点「启用内部 Root 获取」→ 自动申请 Shizuku 授权 → 授权后自动继续 → 输出检测、匹配、ADB 通道（adbd 为 uid 2000 非 root）、载荷尝试与结论的完整日志；
- 导入自备测试载荷包：命中 3 个（内核精确匹配 2 个 + 机型/系统版本匹配 1 个），6.1.145 链同机型负例未命中；依次执行载荷 A（退出码 1）→ 自动换载荷 B（完成标记）并实时回传每行日志；
- 导入参考 APK：20 个载荷描述全部识别，私有目录 `files/payloads/` 下为 6.1.145、6.12、6.18、6.6.127、98260 与 cve99490 / cve99491 / ic_timer。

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
