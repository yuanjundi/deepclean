# 深度清理（DeepClean）v1.0.0

一个**本地运行、不联网**的 Android 深度清理 App：通过 **Root** 或 **Shizuku 授权的 shell 权限（uid 2000）**，
清理手机自带清理器清不到的系统目录垃圾与应用缓存目录，并提供后台进程清理、日志缓冲清理、页缓存释放（Root）与 FSTRIM 等提速手段。

> 设计红线：**只删「缓存 / 日志 / 临时文件 / 无主残留」**，绝不触碰应用登录信息、Token、聊天记录等关键数据。
> 所有清理目录均为硬编码白名单，每一项都只删除目录「内容」，不删除系统目录本身。

- 安装包：`dist/深度清理-v1.0.0.apk`（4.67 MB，v2+v3 签名，包名 `com.deepclean.app`，minSdk 26 / targetSdk 34）
- 源码工程：`android/`（Kotlin，AGP 8.5.2 / Gradle 8.7 / JDK 17）
- 界面截图：`docs/shots/`

---

## 1. 功能总览

### 1.1 应用缓存（「应用缓存」页）

| 模式 | 能力 |
|---|---|
| **Root** | 逐应用勾选清理：`/data/user/0/<pkg>/cache`、`/data/user_de/0/<pkg>/cache`、`/data/media/0/Android/data/<pkg>/cache` 三个缓存目录的**内容**；可选追加 `code_cache`（「含 code_cache」开关，默认关，避免应用下次启动变慢） |
| **Shizuku（shell）** | 调用系统接口 `pm trim-caches`（等价于系统设置里的「清除全部缓存」，只清缓存）统一清理**全部应用内部缓存**，并逐个删除 `/sdcard/Android/data/<pkg>/cache` 外部缓存。Android 9+ 起 shell 没有 `INTERNAL_DELETE_CACHE_FILES` 权限，系统不允许按单个应用清内部缓存，因此该模式下为「全部一起清」 |
| **普通** | 仅清理本应用自己的 cache / code_cache |

- 缓存大小来源：`StorageStatsManager.queryStatsForUid`（需要「使用情况访问」权限；Root/Shizuku 模式下自动用 `appops set ... GET_USAGE_STATS allow` 授予自己；普通模式引导用户去系统设置授权）；没有该权限时 Root 回退到 `du` 直接统计。
- **绝对不使用 `pm clear`**（Android 12 及以前会忽略 `--cache-only` 并清空全部应用数据，Android 9+ 的 `--cache-only` 又会因缺权限永不返回）。代码中不存在任何 `pm clear` 调用。

### 1.2 系统垃圾 / 存储垃圾（「系统垃圾」页，15 类白名单）

| 分组 | 项目 | 清理目标 | 权限 |
|---|---|---|---|
| 系统垃圾 | ANR 轨迹日志 | `/data/anr` | Root |
| 系统垃圾 | 原生崩溃转储 | `/data/tombstones` | Root |
| 系统垃圾 | 系统事件日志 | `/data/system/dropbox` | Root（Shizuku 无读权限时自动置灰） |
| 系统垃圾 | ADB 临时文件 | `/data/local/tmp`（**保留 `*shizuku*`**） | Root / Shizuku |
| 系统垃圾 | OTA 升级包残留 | `/data/ota_package`、`/data/ota` | Root |
| 系统垃圾 | 系统日志文件 | `/data/log` | Root |
| 系统垃圾 | 缓存分区残留 | `/cache`（只删内容） | Root |
| 系统垃圾 | 堆转储文件 | `/data/system/heapdump` | Root |
| 系统垃圾 | 最近任务快照 | `/data/system_ce/0/snapshots`、`/data/system_ce/0/recent_images` | Root |
| 系统垃圾 | bugreport 临时文件 | `/data/user_de/0/com.android.shell/files/bugreports` | Root |
| 存储垃圾 | 相册缩略图缓存 | `/sdcard/DCIM/.thumbnails`、`/sdcard/.thumbnails` | Root / Shizuku |
| 存储垃圾 | 下载目录安装包 | `/sdcard/Download` 下 `*.apk *.apks *.xapk *.apkm`（默认不勾选） | Root / Shizuku |
| 存储垃圾 | 下载目录日志/临时文件 | `/sdcard/Download` 下 `*.log *.tmp *.temp *.bak *.dmp` | Root / Shizuku |
| 存储垃圾 | 下载目录空文件夹 | `/sdcard/Download` 下的空目录 | Root / Shizuku |
| 存储垃圾 | 已卸载应用外部残留 | `/sdcard/Android/data`、`/sdcard/Android/obb` 中不属于任何已安装/曾安装（`pm list packages -u`）应用的目录 —— **标「需确认」、默认不勾选、不进一键清理，清理前必须弹窗确认** | Root / Shizuku |

> 系统目录不可用的项（例如 Shizuku 模式下系统所有的 `/data/anr`、`/data/tombstones`）会置灰显示「需 Root」，不会假装清理成功；
> 若清理时仍失败，结果里会列出「未能清理」的项目。

### 1.3 一键加速（「一键加速」页）

| 动作 | 说明 | 权限 |
|---|---|---|
| 清理后台进程 | `am kill-all`：只结束可安全回收的 cached 进程，系统关键进程不受影响；显示可用内存增量 | Root / Shizuku |
| 清理日志缓冲区 | `logcat -b all -c`：清空 main/system/crash/events/kernel 缓冲区 | Root / Shizuku |
| 释放页面缓存 | `sync; echo 3 > /proc/sys/vm/drop_caches`，先落盘再丢弃页缓存 | **仅 Root** |
| 文件系统 TRIM | `sm fstrim`（失败再试 `fstrim -av`），通知闪存回收无效块，维持长期写入速度 | Root / Shizuku |
| 一键加速 | 依次执行：日志缓冲 → 后台进程 → 页缓存（Root）→ FSTRIM，并刷新内存卡片 | Root / Shizuku |

### 1.4 首页一键深度清理

`应用缓存（安全项）+ 系统垃圾（安全且默认勾选项）+ 日志缓冲区`，完成后展示释放明细与当前可用空间。
普通模式下会提示需要权限，可只清本应用缓存或跳转「权限模式」。

---

## 2. 安全边界（硬性约束）

1. **不碰应用数据目录**：任何模式下都只删除 `cache`（可选 `code_cache`）目录内容；
   代码里不存在对 `shared_prefs`、`databases`、`files`、`no_backup`、`/data/data/<pkg>` 本体的任何删除操作。
   登录 Token、账号信息、聊天记录数据库（如微信 `MicroMsg`、`/sdcard/tencent`、`/sdcard/Android/media`）都不在清理范围内。
2. **不碰系统关键目录**：系统目录清理只针对上表 15 类白名单；`/data/system`、`/data/misc`、`/data/apex`、`/data/dalvik-cache`、`/data/app` 等一律不碰。
3. **只清内容、不删目录本身**，并保留 Shizuku 运行所需文件（`/data/local/tmp/*shizuku*` 被排除）。
4. **不使用 `pm clear`**（见 1.1）；Shizuku 模式只调用 `pm trim-caches`（系统「清除全部缓存」同一接口）。
5. **需确认项**（已卸载应用外部残留）默认不勾选、不进一键清理，必须二次弹窗确认。
6. **包名注入防护**：所有拼进 shell 的包名先过 `^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$` 校验；路径全部 `shQuote` 单引号转义；不使用任何来自外部的路径。
7. **不联网**：`AndroidManifest.xml` 未声明 `INTERNET` 权限，无任何第三方 SDK / 统计 / 广告。

---

## 3. 权限模式说明

| | Root 模式 | Shizuku 模式（shell，uid 2000） | 普通模式 |
|---|---|---|---|
| 应用内部缓存 | 逐应用精确清理 | `pm trim-caches` 全部统一清理 | 仅本应用 |
| 外部缓存 `/sdcard/Android/data/*/cache` | ✅ | ✅ | ❌ |
| 系统日志目录 | 全部 10 类 | 仅 `/data/local/tmp`（其余系统所有，需要 Root） | ❌ |
| 存储垃圾（缩略图/下载目录/残留） | ✅ | ✅ | ❌ |
| 后台进程 / 日志缓冲 / TRIM | ✅ | ✅ | ❌（按钮会提示需权限） |
| 释放页面缓存 `drop_caches` | ✅ | ❌（提示需 Root） | ❌ |

模式选择持久化在 `SharedPreferences`（`priv_mode`：`auto` / `root` / `shizuku` / `none`）。
`auto`（默认）优先级：Root > Shizuku 已授权 > 普通。

### Shizuku 使用步骤（App 内「权限模式」页也有同样指引）

1. 安装 Shizuku（应用商店或 GitHub `RikkaApps/Shizuku`，测试使用 v13.6.0）。
2. 启动 Shizuku 服务：Android 11+ 用 Shizuku 内「通过无线调试启动」，或连电脑执行 Shizuku 提示的 adb 命令。
3. 打开本应用 → 右上角「普通模式 / Shizuku 未授权」→ 点「Shizuku 模式」→ 点「申请 Shizuku 授权」→ 在 Shizuku 弹窗点「始终允许」。
4. 每次手机重启后需重新在 Shizuku 内启动服务（Shizuku 本身的机制）。

---

## 4. 界面

Material 3 风格，日间 / 夜间双主题；首页为渐变 Hero 卡片 + 自绘圆环存储仪表（`RingView`）+ 四宫格功能卡；
列表页为圆角卡片 + 底部悬浮药丸按钮；所有页面 edge-to-edge 并处理状态栏 / 导航栏 inset；清理过程有遮罩进度、结果有明细卡片与 Toast。

| 首页（深色） | 应用缓存（Shizuku，浅色） | 系统垃圾（Shizuku，浅色） |
|---|---|---|
| ![](docs/shots/01_main_shizuku_dark.png) | ![](docs/shots/22_cache_light.png) | ![](docs/shots/23_junk_light.png) |

| 权限模式（浅色） | 一键加速（深色） | 首页一键清理结果（浅色） |
|---|---|---|
| ![](docs/shots/21_priv_light.png) | ![](docs/shots/12_boost_results_dark.png) | ![](docs/shots/31_release_onetap_light.png) |

更多截图见 `docs/shots/`。

---

## 5. 工程结构与源码索引

```
deepclean/
├─ dist/深度清理-v1.0.0.apk          # 已签名 Release 安装包
├─ android/                           # Android 工程
│  ├─ keystore/deepclean.jks          # 发布签名（keystore.properties 在 android/ 下）
│  └─ app/src/main/
│     ├─ AndroidManifest.xml          # 权限 / ShizukuProvider / Activity
│     ├─ java/com/deepclean/app/
│     │  ├─ core/Shell.kt             # LocalShell / RootShell(su -c) / ShizukuShell(AIDL newProcess)
│     │  ├─ core/PrivilegeManager.kt  # 模式探测、Shizuku 监听与授权、appops 自动授权
│     │  ├─ engine/AppCacheScanner.kt # 缓存大小扫描（StorageStats / du 回退）
│     │  ├─ engine/CacheCleaner.kt    # 缓存清理（Root 精确 / Shizuku trim-caches / 本应用）
│     │  ├─ engine/SystemJunkEngine.kt# 15 类白名单扫描与清理
│     │  ├─ engine/BoostEngine.kt     # kill-all / logcat / drop_caches / fstrim / meminfo
│     │  ├─ ui/…                      # Main / Cache / Junk / Boost / Privilege Activity + 适配器 + RingView
│     │  └─ util/Fmt.kt
│     └─ res/                         # 布局、主题、矢量图标（tools/gen_shapes.py 生成）
├─ docs/shots/                        # 模拟器实测截图
└─ tools/
   ├─ gen_shapes.py                   # 生成 drawable 形状与矢量图标
   ├─ tap.py                          # 测试辅助：uiautomator 找控件并点击
   └─ test_root_scripts.py            # Root 清理/统计脚本的沙盒验证（模拟器实测 PASS）
```

### 关键技术点

- **Shizuku 13.1.5 的 `Shizuku.newProcess` 已变为 private**：`ShizukuShell` 走其底层公开 AIDL：
  `ShizukuBinderWrapper(Shizuku.getBinder()) → IShizukuService.newProcess("sh","-c",cmd) → IRemoteProcess`，
  用 `ParcelFileDescriptor.AutoCloseInputStream` 读 stdout/stderr，后台线程 `waitFor()`，超时 `destroy()`。
- **Shizuku 授权**：`ShizukuProvider`（authority `${applicationId}.shizuku`）+ `checkSelfPermission / requestPermission` + binder 收到/断开/授权结果监听，授权后自动切换模式并重扫页面。
- **使用情况访问自动授权**：`appops set com.deepclean.app GET_USAGE_STATS allow`（shell 拥有 `MANAGE_APP_OPS_MODES`）。
- **Root 脚本分块**：每批 40~60 个包，单条 `su -c` 参数远低于 `MAX_ARG_STRLEN`，避免参数过长失败。
- **超时保护**：所有 shell 调用带超时（默认 20s，清理 60~120s），超时 destroy 进程并返回 `exitCode=-2`。

---

## 6. 构建

本机复用已有工具链（不需要安装 Android Studio）：

```bash
cd deepclean/android
export JAVA_HOME="C:/Users/61613/WorkBuddy/2026-12-03-00-19-27/.tools/jdk/jdk-17.0.13+11"
export PATH="$JAVA_HOME/bin:$PATH"
GRADLE="/c/Users/61613/WorkBuddy/2026-12-03-00-19-27/.tools/gradle/gradle-8.7/bin/gradle.bat"

"$GRADLE" :app:assembleRelease --console=plain     # → app/build/outputs/apk/release/app-release.apk
"$GRADLE" :app:assembleDebug   --console=plain     # → app/build/outputs/apk/debug/app-debug.apk（包名加 .debug 后缀，可与正式版共存）
```

- `local.properties` 指向 `C:\Users\61613\WorkBuddy\2026-12-03-00-19-27\.tools\sdk`（platform android-34 / build-tools 34.0.0）。
- 依赖：`androidx.core:core-ktx:1.13.1`、`androidx.appcompat:appcompat:1.6.1`、`com.google.android.material:material:1.11.0`、`dev.rikka.shizuku:api:13.1.5`、`dev.rikka.shizuku:provider:13.1.5`（传递引入 `aidl`/`shared`）。
- Release 签名：`android/keystore.properties` → `android/keystore/deepclean.jks`（alias `deepclean`，v2+v3）。
  证书 SHA-256：`5b31d7a7e591b9d0ba233dfaacfa522bae41fe4b18ced0c0dbab4dc885eba071`。
- Release APK SHA-256：`16290499dcf0251cbe0a51874206a02087259017817ef73d34990bd8f67ae85d`。

---

## 7. 验证记录（2026-12-30，MuMu 模拟器 Android 15 / API 35，900×2000 @ 240dpi）

真实运行验证（Debug 与 Release 均实测）：

| 项目 | 结果 |
|---|---|
| 安装、启动、浅色/深色主题、小屏滚动（临时改 900×1200 验证状态栏遮罩） | ✅ 截图见 `docs/shots/` |
| Shizuku 13.6.0 服务启动 → 未授权态 → 申请授权 → 弹窗允许 → 「已授权，shell 权限可用」→ 自动进入 Shizuku 模式 | ✅ Debug、Release 各验证一次 |
| Shizuku 模式下自动 `appops set ... GET_USAGE_STATS allow` | ✅ `appops get` 返回 `allow` |
| 应用缓存扫描（`StorageStatsManager`） | ✅ 识别 64 个有缓存的应用，合计 2.9 MB |
| Shizuku 模式「清理全部应用缓存」 | ✅ `pm trim-caches` + 外部 cache 删除；Toast「已清理 1.7 MB」，列表从 2.9 MB 降到 1.2 MB |
| 系统垃圾扫描（Shizuku） | ✅ `/data/local/tmp` 44 KB 可清；ANR/tombstone/dropbox 等正确标记「需 Root」；下载目录 APK 329 MB 被正确识别但默认不勾选 |
| 系统垃圾清理（Shizuku） | ✅ 清掉 `/data/local/tmp`（adb 校验目录已空，含 `*shizuku*` 排除逻辑）；`tombstones` 无写权限时如实报「未能清理」→ 已改为 Root 专属 |
| 存储垃圾清理（Shizuku） | ✅ 下载目录 3 个 APK（329 MB）删除；伪造的残留目录 `com.fake.orphan.test`（data+obb）经「需确认」弹窗后删除，`ls` 校验不存在 |
| 清理前二次确认弹窗（需确认项） | ✅ 正常弹出，确认后才执行 |
| 一键加速（Shizuku） | ✅ 清后台（可用内存 +186 MB）、日志缓冲清空、TRIM 完成、页缓存提示「需要 Root 权限」并跳过 |
| 一键深度清理（Shizuku） | ✅ Debug：156 KB / Release：2.0 MB，明细与可用空间刷新正确 |
| 普通模式 | ✅ 首页 chip「普通模式」；一键清理弹「需要更高权限」对话框可只清本应用缓存；缓存页可清本应用缓存；系统垃圾页空状态 + 去设置权限；加速页各项提示需权限 |
| Root 模式清理/统计脚本逻辑 | ⚠️ 未在真实 Root 设备验证；已在模拟器用 uid 2000 沙盒执行**同文本脚本**（路径重定向到 `/sdcard/_rtest`）：`tools/test_root_scripts.py` → **PASS**（cache 含隐藏文件清空、目录本身保留、`shared_prefs/login.xml` 与 `databases/chat.db` 原样保留、未勾选 code_cache 不动、du 统计正确） |

**未验证 / 需真机确认的事项**：

- 未在真实 Root 设备（Magisk / KernelSU / APatch）上跑完整 Root 流程（模拟器无 `su`）。`su -c` 调用、`/data/*` 目录清理、`drop_caches` 均为静态审查 + 沙盒脚本验证。
- 未在 vivo / iQOO OriginOS 真机上验证 Shizuku 授权与 `pm trim-caches` 行为（部分厂商 ROM 可能收紧 `pm trim-caches`，届时 App 会提示「系统清理接口受限」并仍清理外部 cache 目录）。
- 未在 Android 8~10 老系统实测（minSdk 26，代码按 API 26+ 编写）。
- 未验证多用户 / 工作资料（仅处理当前用户 user 0 的 `/data/user/0`、`/data/user_de/0`）。

---

## 8. 已知限制

- Shizuku 模式无法按单个应用清理**内部**缓存（Android 9+ 系统限制，shell 无 `INTERNAL_DELETE_CACHE_FILES`），只能统一清理全部应用内部缓存 + 逐应用删除外部缓存；需要「逐应用勾选」请使用 Root 模式。
- `StorageStatsManager` 返回的缓存大小包含目录块开销，个别应用清理后仍会显示 24~48 KB 的极小残留，属系统统计口径，不是未清理。
- 「已卸载应用外部残留」按 `pm list packages -u` 判断，若某应用被 `pm uninstall -k --user 0` 隐藏但保留数据，不会被视为残留。
- 清理系统目录（如最近任务快照、OTA 残留）后个别系统界面可能需要重新生成缩略图/快照，属正常现象。
- 本项目为旁加载（sideload）应用，未上架任何应用商店，不涉及商店审核。
