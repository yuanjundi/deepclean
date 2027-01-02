package com.deepclean.app.core

import android.content.Context
import android.os.Build
import java.io.File

/** 检测到的 Root 管理器应用 */
data class RootManagerApp(val pkg: String, val kind: String, val label: String, val version: String = "")

/** 已知公开内核提权漏洞条目（只含元数据：编号 / 名称 / 影响内核范围 / 说明） */
data class ExploitEntry(
    val cve: String,
    val name: String,
    val desc: String,
    val minKernel: String,
    val maxKernel: String
)

/** 内核信息 */
data class KernelInfo(
    val release: String,   // uname -r
    val major: Int,
    val minor: Int,
    val patch: Int,
    val model: String,
    val sdk: Int,
    val abi: String
)

/** 设备指纹（用于提权载荷匹配：内核 release、机型别名、系统显示版本） */
data class Fingerprint(
    val kernel: String,
    val model: String,
    val device: String,
    val product: String,
    val manufacturer: String,
    val brand: String,
    val display: String,
    val android: String,
    val sdk: Int,
    val abi: String,
    val selinux: String
)

/**
 * 内置 Root 管理器 / 内部 Root 获取（临时 Root）核心。
 *
 * 参考「奶蛙提权」的架构实现一条**全自动流水线**（需要用户先授权 Shizuku，shell 权限用来执行探测与编排）：
 *   ① 检测已有 su / Root 管理器（Magisk / KernelSU / APatch / SuperSU…）
 *   ② 读取设备指纹：内核 release（uname -r）、机型（Build.MODEL / DEVICE / PRODUCT / 厂商+型号）、
 *      系统显示版本（Build.DISPLAY 原文及数字版本片段）、Android 版本、ABI、SELinux
 *   ③ 先试本机 ADB root 通道（userdebug/eng、开启 adb root 的模拟器/设备；调试构建下会用 Shizuku 重启 adbd 为 root）
 *   ④ **载荷链匹配**（与参考实现一致）：
 *        - 链由内核前缀决定：6.1.145 / 6.1.172 / 6.6.118 / 6.6.127 / 6.12 / 6.18 / 5.10 / 5.15 / 5
 *        - 6.1.145 / 6.1.172 等链按「机型 + 系统版本」contains 子串匹配（models 任一命中 + systemVersions 任一命中）
 *        - 5 / 6.6.118 / 6.6.127 / 6.12 等链按完整内核 release 匹配（kernels 任一相等）；98260 链按内核选 engines 引擎（6.6.118 → libk66118.so）
 *        - 若同时写了 kernel 与 models/systemVersions，则都需命中
 *      命中多个时按「精确度」排序，逐个执行，失败自动换下一个
 *   ⑤ 每个载荷：通过 Shizuku shell 把载荷目录 + 公共组件复制到 /data/local/tmp/deepclean-payloads/<链>/<载荷>-<时间>-<随机>，
 *      统一 chmod 755，注入 NAIWA_* 环境变量后后台执行入口（默认 run.sh），日志写入 payload.log 并逐行回传
 *   ⑥ 每个载荷尝试后校验 `su -c id` 是否为 uid=0；退出码 0 / 完成标记(fake chain complete / KSU_STATE READY) 视为载荷成功，
 *      若已拉起 KernelSU 管理器则提示前往授权；失败自动换下一个候选，直到成功或全部失败
 *   ⑦ 兜底：老的 `/data/adb/deepclean/exploits/<CVE>/payload` 约定目录仍会按公开漏洞参考表依次尝试
 *
 * ⚠️ 载荷来源：App 已内置 21 个提权载荷（来自公开参考实现 / 奶蛙提权 APK 资产：6.1.145×15、
 *    6.6.127、6.12、6.18、98260×2）与 cve99490 / cve99491 / ic_timer 公共组件，启动时展开到私有目录；
 *    同时支持「导入提权载荷」自备 APK/zip 与「导入 boot 镜像解析」自动选配（BootImageParser / BootProfileStore）。
 *    是否可用取决于具体内核补丁与厂商配置。
 */
object RootTools {

    private val MANAGER_PKGS = linkedMapOf(
        "com.topjohnwu.magisk" to "Magisk",
        "io.github.vvb2060.magisk" to "Magisk Alpha",
        "io.github.huskydg.magisk" to "Magisk Delta",
        "com.topjohnwu.magisk.debug" to "Magisk (debug)",
        "me.weishu.kernelsu" to "KernelSU",
        "com.rifsxd.ksunext" to "KernelSU Next",
        "com.sukisu.ultra" to "SukiSU Ultra",
        "com.sukisu.legacy" to "SukiSU",
        "me.bmax.apatch" to "APatch",
        "eu.chainfire.supersu" to "SuperSU",
        "com.noshufou.android.su" to "Superuser",
        "com.koushikdutta.superuser" to "Superuser",
        "com.kingroot.kinguser" to "KingRoot",
        "com.kingo.root" to "KingoRoot"
    )

    /** 未知包名时的兜底特征：按包名或应用名识别 Root 管理器（如 杂鱼面具 / SukiSU Ultra 各分支 / MKSU 等） */
    private val MANAGER_PKG_REGEX = Regex(
        "magisk|kernelsu|ksu(ext|next|ultra)?($|\\.)|sukisu|apatch|supersu|superuser|kernelpatch|mksu|rootmanager|root_manager",
        RegexOption.IGNORE_CASE
    )
    private val MANAGER_LABEL_REGEX = Regex(
        "magisk|kernelsu|sukisu|apatch|supersu|superuser|kernelpatch|面具|杂鱼|超级用户|root\\s*管理",
        RegexOption.IGNORE_CASE
    )

    private val SU_PATHS = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su",
        "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su", "/data/adb/magisk/su",
        "/debug_ramdisk/su"
    )

    /** payload 约定目录（用户自备 exploit 可执行文件或脚本） */
    const val EXPLOIT_DIR = "/data/adb/deepclean/exploits"

    /**
     * 与参考实现一致的链（内核前缀），并扩展小米 / 红米常见内核：
     * - 精确链：6.1.145 / 6.1.172 / 6.6.118 / 6.6.127 / 6.12 / 6.18（优先级最高）
     * - 小米通用链：6.6（小米 14/15 骁龙 8 Gen3/Elite）、6.1（小米 13 系 / 部分红米）、
     *              5.10（红米 Note 13 Pro 4G garnet = 5.10.236）、5.15、4.19（小米 10 Ultra cas 等老机型）
     */
    val CHAINS = listOf(
        "6.1.145", "6.1.172", "6.6.118", "6.6.127", "6.12", "6.18",
        "6.6", "6.1", "5.10", "5.15", "5", "4.19", "4.14"
    )

    /** 载荷暂存根目录（设备侧） */
    const val REMOTE_ROOT = "/data/local/tmp/deepclean-payloads"

    /** 单个载荷最长等待时间（毫秒）。超时不会强杀后台进程（参考实现：失败可能留 parked 进程，需重启清理） */
    const val PAYLOAD_TIMEOUT_MS = 300_000L

    private val SUCCESS_MARKERS = listOf("fake chain complete", "KSU_STATE READY", "KSU_STATE READY".lowercase())

    /** 已知公开 Android 内核提权漏洞参考表（影响范围是通用内核版本区间，未考虑厂商补丁/配置差异，仅供参考） */
    val CATALOG: List<ExploitEntry> = listOf(
        ExploitEntry("CVE-2026-98260", "POSIX CPU timer UAF", "POSIX CPU timer 释放后重用：6.6.118（如 ColorOS 17 · OPPO Reno17 Pro）/ 6.12.69 等内核的 LKO 提权链，动态 profile 载荷（libk66118.so / libk61269.so）加载 KernelSU / SukiSU", "6.6.118", "6.6.118"),
        ExploitEntry("CVE-2024-1086", "nf_tables UAF", "netfilter nf_tables 释放后重用（需开启非特权 user namespace）", "5.14", "6.6"),
        ExploitEntry("CVE-2023-3269", "StackRot", "mmap 栈扩展导致的 maple tree UAF", "6.1", "6.4"),
        ExploitEntry("CVE-2023-0386", "OverlayFS 提权", "overlayfs copy_up 未校验 setuid，可写入/执行提权文件", "5.11", "6.1"),
        ExploitEntry("CVE-2022-0847", "Dirty Pipe", "管道标志未初始化，可覆盖只读文件页缓存（小米/红米 HyperOS 的 5.10/5.15 内核常见，如红米 Note 13 Pro 4G garnet 的 5.10.236）", "5.8", "5.16"),
        ExploitEntry("CVE-2022-2588", "cls_route UAF", "net/sched cls_route 过滤器释放后重用", "4.14", "5.19"),
        ExploitEntry("CVE-2021-4154", "cgroup release_agent", "cgroup v1 释放后重用导致任意文件写", "4.14", "5.15"),
        ExploitEntry("CVE-2021-0920", "unix socket GC UAF", "unix_scm_to_skb 垃圾回收竞争，可提权", "3.4", "5.10"),
        ExploitEntry("CVE-2020-0423", "Binder UAF", "binder 事务释放后重用", "4.14", "5.8"),
        ExploitEntry("CVE-2020-0041", "Binder 越界写", "binder 事务越界写", "4.9", "5.4"),
        ExploitEntry("CVE-2019-2215", "Binder UAF（Qu1ckR00t）", "binder 等待队列释放后重用（2018-2019 年设备）", "4.4", "4.14"),
        ExploitEntry("CVE-2020-0069", "MediaTek 提权", "联发科 cmdq / setuid 相关漏洞（仅部分 MTK 芯片）", "3.18", "5.4")
    )

    fun detectManagers(ctx: Context): List<RootManagerApp> {
        val out = ArrayList<RootManagerApp>()
        val seen = HashSet<String>()
        val pm = ctx.packageManager
        for ((pkg, kind) in MANAGER_PKGS) {
            try {
                val pi = pm.getPackageInfo(pkg, 0)
                val label = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                } catch (_: Throwable) {
                    kind
                }
                out.add(RootManagerApp(pkg, kind, label, pi.versionName ?: ""))
                seen.add(pkg)
            } catch (_: Throwable) {
            }
        }
        // 兜底：扫描全部已安装应用（QUERY_ALL_PACKAGES），按包名 / 应用名特征识别未知分支的 Root 管理器
        try {
            for (pi in pm.getInstalledPackages(0)) {
                val pkg = pi.packageName
                if (pkg == ctx.packageName || pkg in seen) continue
                val app = pi.applicationInfo ?: continue
                val label = try { pm.getApplicationLabel(app).toString() } catch (_: Throwable) { "" }
                val hitPkg = MANAGER_PKG_REGEX.containsMatchIn(pkg)
                val hitLabel = label.isNotBlank() && MANAGER_LABEL_REGEX.containsMatchIn(label)
                if (hitPkg || hitLabel) {
                    out.add(RootManagerApp(pkg, label.ifBlank { pkg }, label.ifBlank { pkg }, pi.versionName ?: ""))
                    seen.add(pkg)
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun getprop(key: String): String = try {
        LocalShell.exec("getprop $key", 4000).out.trim()
    } catch (_: Throwable) {
        ""
    }

    /**
     * 扫描 su 二进制（不执行，只做 which 与路径存在性检查）。
     * 传入已授权的 Shizuku shell 时可访问 /data/adb/ksu/bin/su 等应用 uid 看不到的路径。
     */
    fun findSuBinaries(shizuku: ShellExecutor? = null): List<String> {
        val cmd = "which su 2>/dev/null; for p in ${SU_PATHS.joinToString(" ")}; do [ -e \"\$p\" ] && echo \"\$p\"; done"
        val r = try {
            if (shizuku != null) {
                val sr = shizuku.exec(cmd, 5000)
                if (sr.exitCode != -1 || sr.stdout.isNotBlank()) sr else LocalShell.exec(cmd, 4000)
            } else {
                LocalShell.exec(cmd, 4000)
            }
        } catch (_: Throwable) {
            return emptyList()
        }
        return r.stdout.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
    }

    // ------------------------------------------------------------ 内核信息与漏洞参考表

    fun readKernel(): KernelInfo {
        val rel = try { LocalShell.exec("uname -r", 4000).out.trim() } catch (_: Throwable) { "" }
        val nums = Regex("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?").find(rel)
        val major = nums?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val minor = nums?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
        val patch = nums?.groupValues?.getOrNull(3)?.toIntOrNull() ?: 0
        val model = Build.MODEL ?: ""
        val sdk = Build.VERSION.SDK_INT
        val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: ""
        return KernelInfo(rel, major, minor, patch, model, sdk, abi)
    }

    /**
     * 版本号编码：major * 1_000_000 + minor * 10_000 + patch（patch 可到 9999，避免 6.6.118 与 6.7.18 撞码）。
     * @param upper 作为区间上界时，未写 patch 的版本（如 "6.6"）视为包含该分支所有 patch（6.6.x）
     */
    private fun verCode(v: String, upper: Boolean = false): Int {
        val p = v.split(".")
        val a = p.getOrNull(0)?.toIntOrNull() ?: 0
        val b = p.getOrNull(1)?.toIntOrNull() ?: 0
        val c = p.getOrNull(2)?.toIntOrNull() ?: (if (upper) 9999 else 0)
        return a * 1_000_000 + b * 10_000 + c
    }

    /** 按内核主版本自动匹配候选漏洞（参考表区间，按「更贴近当前内核」排序） */
    fun matchExploits(k: KernelInfo): List<ExploitEntry> {
        if (k.major == 0) return emptyList()
        val cur = verCode("${k.major}.${k.minor}.${k.patch}")
        val hit = ArrayList<Pair<ExploitEntry, Int>>()
        for (e in CATALOG) {
            val lo = verCode(e.minKernel, upper = false)
            val hi = verCode(e.maxKernel, upper = true)
            if (cur in lo..hi) {
                // 离区间上界越近（越新的内核）排越前面
                val hp = e.maxKernel.split(".").map { it.toIntOrNull() ?: 0 }
                val hiMajor = hp.getOrElse(0) { 0 }
                val hiMinor = hp.getOrElse(1) { 0 }
                val distance = (hiMajor - k.major) * 100 + (hiMinor - k.minor)
                hit.add(e to distance)
            }
        }
        return hit.sortedBy { it.second }.map { it.first }
    }

    /** 检查某漏洞是否放了 payload（通过本地/Shizuku 可读路径判断） */
    fun payloadPath(cve: String): String = "$EXPLOIT_DIR/$cve/payload"

    // ------------------------------------------------------------ 设备指纹与载荷匹配

    fun readFingerprint(shizuku: ShellExecutor? = null): Fingerprint {
        var kernel = try { LocalShell.exec("uname -r", 4000).out.trim() } catch (_: Throwable) { "" }
        if (kernel.isBlank() && shizuku != null) {
            kernel = try { shizuku.exec("uname -r", 4000).out.trim() } catch (_: Throwable) { "" }
        }
        var se = ""
        if (shizuku != null) {
            se = try { shizuku.exec("getenforce 2>/dev/null", 4000).out.lineSequence().firstOrNull()?.trim() ?: "" } catch (_: Throwable) { "" }
        }
        if (se.isBlank()) {
            se = try { LocalShell.exec("getenforce 2>/dev/null", 4000).out.lineSequence().firstOrNull()?.trim() ?: "" } catch (_: Throwable) { "" }
        }
        return Fingerprint(
            kernel = kernel,
            model = Build.MODEL ?: "",
            device = Build.DEVICE ?: "",
            product = Build.PRODUCT ?: "",
            manufacturer = Build.MANUFACTURER ?: "",
            brand = Build.BRAND ?: "",
            display = Build.DISPLAY ?: "",
            android = Build.VERSION.RELEASE ?: "",
            sdk = Build.VERSION.SDK_INT,
            abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "",
            selinux = se
        )
    }

    /** 内核前缀 → 载荷链目录名（精确链优先，再落到小米 / 通用链） */
    fun chainForKernel(release: String): String? {
        val r = release.trim()
        return when {
            r.startsWith("6.1.145") -> "6.1.145"
            r.startsWith("6.1.172") -> "6.1.172"
            r.startsWith("6.6.118") -> "6.6.118"
            r.startsWith("6.6.127") -> "6.6.127"
            r.startsWith("6.12.") -> "6.12"
            r.startsWith("6.18") -> "6.18"
            r.startsWith("6.6.") -> "6.6"    // 小米 14/15 等 6.6.x 通用链
            r.startsWith("6.1.") -> "6.1"    // 小米 13 系 / 部分红米 6.1.x 通用链
            r.startsWith("5.10") -> "5.10"   // 红米 Note 13 Pro 4G garnet（5.10.236）
            r.startsWith("5.15") -> "5.15"
            r.startsWith("5.") -> "5"
            r.startsWith("4.19") -> "4.19"   // 小米 10 Ultra cas 等老机型
            r.startsWith("4.14") -> "4.14"
            else -> null
        }
    }

    /**
     * 小米 / 红米已知内核参考（型号代号 + 内核 release + 常见方案）。仅作识别与提示，不含任何利用代码。
     * 数据来源：公开 root 工具项目（如 garnet 5.10.236 的 ADB preload.so 临时 root、小米 15 的 KSU+LSP、
     * 小米 10 Ultra cas 的自编译 KernelSU）以及高通平台常见内核分支；实际以支持设备 uname -r 为准。
     */
    data class XiaomiKernelRef(
        val codename: String,
        val model: String,
        val kernel: String,          // 内核主分支（用于链匹配，实际 release 以设备 uname -r 为准）
        val scheme: String,
        val android: String = "",    // 官方内核源码分支对应的 Android 版本
        val branch: String = ""      // MiCode 官方内核源码分支名（sourceUrl = 仓库主页 + /tree/<branch>）
    ) {
        val sourceUrl: String get() = if (branch.isBlank()) KERNEL_SOURCE_HOME else "$KERNEL_SOURCE_HOME/tree/$branch"
    }

    /** 小米 / 红米官方内核源码仓库主页（公开） */
    const val KERNEL_SOURCE_HOME = "https://github.com/MiCode/Xiaomi_Kernel_OpenSource"
    /** 小米 / 红米官方固件（OTA 完整包）下载入口（公开） */
    const val FIRMWARE_DOWNLOAD_URL = "https://www.miui.com/download.html"

    /**
     * 小米 / 红米机型内核参考表（机型代号 + 机型 + 内核主分支 + Android 版本 + 官方内核源码分支）。
     * 数据来源：MiCode 官方内核源码仓库 275 个分支 + 公开 root 工具资料；仅作识别与官方资源导航，
     * 不含任何利用代码。机型代号与 Android 版本来自官方分支命名（o=8/p=9/q=10/r=11/s=12/t=13/u=14）。
     */
    val XIAOMI_KERNELS: List<XiaomiKernelRef> = listOf(
        // —— 用户已确认 / 近期机型 ——
        XiaomiKernelRef("garnet", "红米 Note 13 Pro 4G", "5.10.236-android12-9", "ADB + preload.so 临时 Root（su: DOSTVER1.5，重启失效）", "Android 13", "garnet-t-oss"),
        XiaomiKernelRef("rodin", "红米 Turbo 4 / POCO X7 Pro", "6.6.x (天玑 8400-Ultra · android15-6.6)", "内置 CVE-2026-43499 专用载荷（6.6 链，rodin 预编译 preload.so）", "Android 15/16/17", "bsp-rodin-v-oss"),
        XiaomiKernelRef("houji", "小米 15 / 15 Pro", "6.6.x (骁龙 8 Elite)", "KSU + LSP / 6.6 链载荷", "Android 15", ""),
        XiaomiKernelRef("eagle", "小米 14 / 14 Pro", "6.6.x (骁龙 8 Gen 3)", "6.6 链载荷", "Android 14/15", ""),
        XiaomiKernelRef("fuxi", "小米 13 / 13 Pro", "6.1.x / 5.15.x", "6.1 / 5.15 链载荷", "Android 13", "fuxi-t-oss"),
        XiaomiKernelRef("ishtar", "小米 13 Ultra", "6.1.x / 5.15.x", "6.1 / 5.15 链载荷", "Android 13", "ishtar-t-oss"),
        XiaomiKernelRef("cas", "小米 10 Ultra", "4.19 / 4.14 (sm8250)", "自编译 KernelSU 内核", "Android 11", ""),
        // —— 红米 K 系列（MiCode 官方分支）——
        XiaomiKernelRef("manet", "红米 K70 Pro", "6.6.x (骁龙 8 Gen 3)", "6.6 链载荷", "Android 14", "bsp-manet-u-oss"),
        XiaomiKernelRef("alioth", "红米 K40 / 小米 10S", "4.19 / 5.10 (骁龙 870)", "4.19 / 5.10 链载荷", "Android 11", "alioth-r-oss"),
        XiaomiKernelRef("davinci", "红米 K20", "4.14 / 4.19 (骁龙 730)", "4.14 / 4.19 链载荷", "Android 9", "davinci-p-oss"),
        XiaomiKernelRef("cepheus", "红米 K20 Pro / 小米 9", "4.9 / 4.14 (骁龙 855)", "4.9 / 4.14 链载荷", "Android 9/10", "cepheus-q-oss"),
        // —— 红米 Note / POCO（MiCode 官方分支）——
        XiaomiKernelRef("sweet", "红米 Note 10 Pro", "4.19 (骁龙 732G)", "4.19 链载荷", "Android 11", "sweet-r-oss"),
        XiaomiKernelRef("violet", "红米 Note 7 Pro", "4.4 / 4.19 (骁龙 675)", "4.4 / 4.19 链载荷", "Android 9/10", "violet-q-oss"),
        XiaomiKernelRef("lancelot", "红米 10X 4G / 红米 9 / POCO M2", "4.9 / 4.14 (MTK)", "MTK 老内核，多为 4.x 链", "Android 10", "lancelot-q-oss"),
        XiaomiKernelRef("cactus", "红米 6 / 6A", "4.4 / 4.9 (MTK)", "老机型，多为 4.x 链", "Android 8/9", "cactus-o-oss"),
        XiaomiKernelRef("frost", "POCO C40", "4.19 (紫光展锐 JR510)", "老机型，多为 4.x 链", "Android 11", "frost-r-oss"),
        // —— 小米数字 / MIX（MiCode 官方分支）——
        XiaomiKernelRef("venus", "小米 11", "4.19 / 5.4 (骁龙 888)", "4.19 / 5.4 链载荷", "Android 11", "venus-r-oss"),
        XiaomiKernelRef("lisa", "小米 11 青春版", "4.19 / 5.4 (骁龙 780G)", "4.19 / 5.4 链载荷", "Android 11", "lisa-r-oss"),
        XiaomiKernelRef("daumier", "小米 12 Pro", "5.10 (天玑 9000)", "5.10 链载荷", "Android 12", "daumier-s-oss"),
        XiaomiKernelRef("perseus", "小米 MIX 3", "4.9 (骁龙 845)", "4.9 链载荷", "Android 9", "perseus-p-oss"),
        XiaomiKernelRef("nitrogen", "小米 MAX3 / Note 3", "4.4 / 4.9 (骁龙 660)", "老机型，多为 4.x 链", "Android 8/9/10", "nitrogen-q-oss")
    )

    /** 是否为小米 / 红米 / POCO 设备（按厂商、品牌、型号、产品名判断） */
    fun isXiaomi(f: Fingerprint): Boolean {
        val tokens = listOf(f.manufacturer, f.brand, f.model, f.product, f.device).joinToString(" ").lowercase()
        return tokens.contains("xiaomi") || tokens.contains("redmi") || tokens.contains("poco") || tokens.contains("miui") || tokens.contains("hyperos")
    }

    /** 当前设备命中的小米内核参考（机型代号优先，其次内核数字前缀） */
    fun matchXiaomiRefs(f: Fingerprint): List<XiaomiKernelRef> {
        if (!isXiaomi(f)) return emptyList()
        val k = f.kernel.lowercase()
        val dev = listOf(f.model, f.device, f.product).joinToString(" ").lowercase()
        // 1) 机型代号精确命中优先（代号通常是 device/product，如 garnet / manet / alioth）
        val byCode = XIAOMI_KERNELS.filter { ref ->
            dev.contains(ref.codename.lowercase()) || ref.model.split("/").any { part ->
                val p = part.trim().lowercase()
                p.length >= 4 && dev.contains(p)
            }
        }
        if (byCode.isNotEmpty()) return byCode
        // 2) 代号未命中时按内核主分支匹配；同分支机型较多时最多给出 4 个参考
        return XIAOMI_KERNELS.filter { ref ->
            Regex("\\d+\\.\\d+(?:\\.\\d+)?").findAll(ref.kernel).any { m ->
                val p = m.value
                k == p || k.startsWith("$p.") || k.startsWith("$p-")
            }
        }.take(4)
    }

    /** 机型别名（全部小写） */
    private fun deviceAliases(f: Fingerprint): List<String> {
        val raw = listOf(
            f.model,
            f.device,
            f.product,
            f.manufacturer + f.model,
            f.manufacturer + " " + f.model,
            f.brand + f.model,
            f.brand + " " + f.model
        )
        return raw.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
    }

    /** 系统版本来源（全部小写）：Build.DISPLAY 原文 + 其中的数字版本片段 + Android 版本 */
    private fun systemVersionSources(f: Fingerprint): List<String> {
        val out = ArrayList<String>()
        val d = f.display.trim()
        if (d.isNotEmpty()) {
            out.add(d)
            Regex("\\d+(?:\\.\\d+){1,4}").findAll(d).forEach { out.add(it.value) }
        }
        if (f.android.isNotBlank()) {
            out.add(f.android)
            out.add("Android ${f.android}")
        }
        // 小米 / 红米：把厂商与系统名纳入版本来源，便于载荷的 systemVersions 字段（如 hyperos / miui / xiaomi）匹配
        val vendorTag = listOf(f.manufacturer, f.brand).joinToString(" ")
        if (vendorTag.contains("xiaomi", true) || vendorTag.contains("redmi", true) || vendorTag.contains("poco", true)) {
            out.add("xiaomi")
            out.add(if (d.contains("OS", true)) "hyperos" else "miui")
        }
        return out.map { it.lowercase() }.filter { it.isNotBlank() }.distinct()
    }

    private fun kernelMatches(tokens: List<String>, release: String): Boolean {
        val rel = release.trim()
        if (rel.isEmpty()) return false
        for (raw in tokens) {
            val k = raw.trim()
            if (k.isEmpty()) continue
            if (k == rel) return true
            // 短内核号（如 "6.12.38"，不含 "-"）允许按前缀匹配带 "-" 的完整 release
            if (!k.contains("-") && (rel.startsWith("$k-") || rel.startsWith("$k."))) return true
        }
        return false
    }

    private fun modelMatches(tokens: List<String>, f: Fingerprint): Boolean {
        val aliases = deviceAliases(f)
        return tokens.any { t ->
            val tk = t.trim().lowercase()
            tk.isNotEmpty() && aliases.any { it.contains(tk) }
        }
    }

    private fun versionMatches(tokens: List<String>, f: Fingerprint): Boolean {
        val sources = systemVersionSources(f)
        return tokens.any { t ->
            val tk = t.trim().lowercase()
            tk.isNotEmpty() && sources.any { it.contains(tk) }
        }
    }

    /** 单个载荷是否匹配当前设备指纹（空字段视为无约束；至少有一个约束；同时存在则全部需满足） */
    fun payloadMatches(d: PayloadDesc, f: Fingerprint): Boolean {
        // 载荷所在目录若是内核链（6.1.145 / 6.1.172 / 6.6.118 / 6.6.127 / 6.12 / 6.18 / 5.x），先要求设备内核落在该链内
        if (d.chain in CHAINS) {
            val kc = chainForKernel(f.kernel)
            val inChain = kc == d.chain ||
                    (d.chain == "6.12" && f.kernel.startsWith("6.12.")) ||
                    (d.chain == "5" && f.kernel.startsWith("5.")) ||
                    f.kernel.startsWith(d.chain)
            if (!inChain) return false
        }
        val hasKernel = d.kernels.isNotEmpty()
        val hasModel = d.models.isNotEmpty()
        val hasVer = d.systemVersions.isNotEmpty()
        if (!hasKernel && !hasModel && !hasVer) return false
        if (hasKernel && !kernelMatches(d.kernels, f.kernel)) return false
        if (hasModel && !modelMatches(d.models, f)) return false
        if (hasVer && !versionMatches(d.systemVersions, f)) return false
        return true
    }

    /** 按精确度排序的匹配载荷列表（链匹配优先，其次 kernel 精确，其次机型+系统版本约束多的） */
    fun matchPayloads(descs: List<PayloadDesc>, f: Fingerprint, selectedId: String = ""): List<PayloadDesc> {
        val chain = chainForKernel(f.kernel)
        val scored = ArrayList<Pair<PayloadDesc, Int>>()
        for (d in descs) {
            if (!payloadMatches(d, f)) continue
            var score = 0
            if (selectedId.isNotBlank() && d.id == selectedId) score += 100   // boot 解析选用的载荷优先
            if (chain != null && d.chain == chain) score += 8
            if (d.kernels.isNotEmpty()) score += 6
            if (d.models.isNotEmpty()) score += 2
            if (d.systemVersions.isNotEmpty()) score += 2
            score += (d.models.size + d.systemVersions.size).coerceAtMost(3)
            scored.add(d to score)
        }
        return scored.sortedByDescending { it.second }.map { it.first }
    }

    // ------------------------------------------------------------ Root 身份

    data class RootIdentity(
        val ok: Boolean,
        val idLine: String = "",
        val selinux: String = "",
        val suUsed: String = "",
        val managerHint: String = ""
    )

    /** 通过 su 探测 root 身份（首次会触发 Root 管理器的授权弹窗；给出足够时间让用户点「允许」） */
    fun probeRoot(): RootIdentity {
        val r = RootShell.exec("id; echo __SE=\$(getenforce 2>/dev/null); echo __SU=\$(which su 2>/dev/null)", 20_000)
        val id = r.stdout.lineSequence().firstOrNull { it.contains("uid=") }?.trim() ?: ""
        if (!r.ok || !id.contains("uid=0")) return RootIdentity(false)
        val se = r.stdout.lineSequence().firstOrNull { it.startsWith("__SE=") }?.removePrefix("__SE=")?.trim() ?: ""
        val su = r.stdout.lineSequence().firstOrNull { it.startsWith("__SU=") }?.removePrefix("__SU=")?.trim() ?: ""
        val m = RootShell.exec(
            "(magisk -v 2>/dev/null || true); (ksud -V 2>/dev/null || true); (ksud --version 2>/dev/null || true); (apd -V 2>/dev/null || true); (su -v 2>/dev/null || true)",
            8000
        ).stdout
        val hint = when {
            m.contains("SukiSU", true) || m.contains("sukisu", true) || m.contains("杂鱼", true) -> "SukiSU Ultra（杂鱼面具）"
            m.contains("KernelSU", true) || m.contains("ksud", true) -> "KernelSU"
            m.contains("APatch", true) -> "APatch"
            m.contains("magisk", true) -> "Magisk"
            else -> ""
        }
        return RootIdentity(true, id, se, su, hint)
    }

    data class TempResult(
        val ok: Boolean,
        val isTemp: Boolean,       // true = 通过 ADB 通道的临时 Root；false 且 ok = 常规 su Root 或载荷执行成功
        val port: Int,
        val log: List<String>,
        val summary: String,
        val managerPkg: String = ""  // 非空：需要打开该 Root 管理器完成授权/接管
    )

    /** KernelSU 系管理器的包名与 id（参考实现约定：id 为 kernelsu / sukisu_nova） */
    private fun ksuManager(ctx: Context): Pair<String, String> {
        val ms = try { detectManagers(ctx) } catch (_: Throwable) { emptyList() }
        val m = ms.firstOrNull {
            it.pkg == "me.weishu.kernelsu" || it.pkg == "com.rifsxd.ksunext" ||
                    it.pkg.startsWith("com.sukisu") ||
                    it.kind.contains("KernelSU") || it.kind.contains("SukiSU") ||
                    it.label.contains("KernelSU") || it.label.contains("SukiSU") || it.label.contains("杂鱼")
        }
        if (m != null) {
            val suki = m.kind.contains("Suki", true) || m.pkg.contains("sukisu", true) ||
                    m.label.contains("SukiSU", true) || m.label.contains("杂鱼")
            val id = if (suki) "sukisu_nova" else "kernelsu"
            return m.pkg to id
        }
        return "me.weishu.kernelsu" to "kernelsu"
    }

    /**
     * 全自动「内部 Root 获取」。阻塞调用（放后台线程）。
     * @param shizuku 已授权的 Shizuku shell 执行器（用于读取内核/推送并执行载荷/重启 adbd）
     * @param onLine 实时日志回调（在后台线程调用）
     */
    fun attemptTempRoot(ctx: Context, shizuku: ShellExecutor?, onLine: ((String) -> Unit)? = null): TempResult {
        val log = ArrayList<String>()
        fun emit(s: String) {
            for (line in s.split("\n")) {
                val l = line.trimEnd()
                if (l.isEmpty() && log.isNotEmpty() && log.last().isBlank()) continue
                log.add(l)
            }
            onLine?.invoke(s)
        }

        // ① 已有 su / Root 管理器
        emit("① 检测已有 su 与 Root 管理器…")
        val mgrs = detectManagers(ctx)
        if (mgrs.isNotEmpty()) {
            emit("   检测到 Root 管理器：" + mgrs.joinToString("、") { it.label + if (it.version.isNotBlank()) " " + it.version else "" })
        } else {
            emit("   未检测到 Magisk / KernelSU / APatch / SuperSU 等 Root 管理器")
        }
        val suBins = findSuBinaries()
        if (suBins.isNotEmpty()) emit("   发现 su 二进制：" + suBins.joinToString(" "))
        val rid = probeRoot()
        if (rid.ok) {
            emit("   su 可用：${rid.idLine}" + if (rid.selinux.isNotBlank()) "（SELinux ${rid.selinux}）" else "")
            return TempResult(true, false, 0, log, "已存在可用的 Root（su），无需临时 Root")
        }
        emit("   su 不可用（不存在或未授权）")

        // ② 设备指纹 + 漏洞参考表 + 载荷链匹配
        val f = readFingerprint(shizuku)
        val k = KernelInfo(
            release = f.kernel,
            major = Regex("^(\\d+)").find(f.kernel)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            minor = Regex("^\\d+\\.(\\d+)").find(f.kernel)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            patch = Regex("^\\d+\\.\\d+\\.(\\d+)").find(f.kernel)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            model = f.model, sdk = f.sdk, abi = f.abi
        )
        val chain = chainForKernel(f.kernel)
        emit("② 设备指纹：${f.kernel.ifBlank { "未知内核" }} · ${f.model}（${f.device}/${f.product}）· ${f.manufacturer}")
        emit("   系统版本：${f.display.ifBlank { "?" }} · Android ${f.android}（SDK ${f.sdk}）· ${f.abi} · SELinux ${f.selinux.ifBlank { "?" }}")
        emit("   内核链：" + (chain?.let { "识别为 $it 链" } ?: "未命中参考实现的链（6.1.145 / 6.1.172 / 6.6.118 / 6.6.127 / 6.12 / 6.18 / 6.6 / 6.1 / 5.10 / 5.15 / 5 / 4.19 / 4.14）"))
        if (isXiaomi(f)) {
            emit("   ⓘ 检测到小米 / 红米 / POCO 设备")
            val refs = matchXiaomiRefs(f)
            if (refs.isNotEmpty()) refs.forEach { emit("     · ${it.model}（${it.codename}）内核 ${it.kernel}：${it.scheme}") }
        }
        if (shizuku == null) {
            emit("   ⚠ 尚未授权 Shizuku（shell 权限）：载荷推送、执行与 ADB 通道需要 Shizuku 才能全自动执行")
        }
        val catalog = matchExploits(k)
        if (catalog.isNotEmpty()) {
            emit("   公开漏洞参考表命中 ${catalog.size} 个（按内核区间）：" + catalog.joinToString("、") { it.cve })
        }

        val allPayloads = try { PayloadStore.load(ctx) } catch (_: Throwable) { emptyList() }
        val matched = matchPayloads(allPayloads, f)
        if (allPayloads.isEmpty()) {
            emit("   提权载荷：尚未导入（内置 Root 管理器页点「导入提权载荷」，可选提权 APK 或载荷 zip）")
        } else if (matched.isEmpty()) {
            emit("   提权载荷：已导入 ${allPayloads.size} 个，但当前设备没有匹配项")
            val sameChain = allPayloads.filter { chain != null && it.chain == chain }
            if (sameChain.isNotEmpty()) {
                emit("   当前链 $chain 已有载荷：" + sameChain.joinToString("、") { it.name })
            }
        } else {
            emit("   提权载荷：共 ${allPayloads.size} 个（内置+导入），按设备指纹命中 ${matched.size} 个（按精确度排序，失败自动换下一个）")
            matched.forEachIndexed { i, p -> emit("     ${i + 1}. [${p.chain}] ${p.name}（${p.id}）") }
        }

        // ③ 本机 ADB root 通道
        val ports = LinkedHashSet<Int>()
        for (key in listOf("service.adb.tcp.port", "persist.adb.tcp.port")) {
            val p = getprop(key).toIntOrNull()
            if (p != null && p in 1..65535) ports.add(p)
        }
        ports.add(5555)
        emit("③ 尝试本机 ADB root 通道（127.0.0.1）…")
        for (port in ports) {
            emit("   · 连接 127.0.0.1:$port …")
            val c = AdbClient("127.0.0.1", port, 2500)
            when (c.handshake()) {
                AdbClient.Handshake.FAILED -> emit("     连接失败或端口未开放")
                AdbClient.Handshake.AUTH_REQUIRED ->
                    emit("     adbd 要求 ADB 密钥授权（本应用无 ADB 私钥，自动通道跳过）")
                AdbClient.Handshake.UNSUPPORTED ->
                    emit("     adbd 要求 TLS 加密（较新 adbd），当前通道不支持")
                AdbClient.Handshake.CONNECTED -> {
                    val out = c.shell("id")
                    val first = out.lineSequence().firstOrNull { it.contains("uid=") }?.trim() ?: out.trim().take(80)
                    emit("     已连接，adbd shell 身份：$first")
                    if (out.contains("uid=0")) {
                        c.close()
                        emit("     ✅ adbd 以 root 运行 → 通过本机 ADB 通道获得临时 Root")
                        return TempResult(true, true, port, log, "已通过本机 ADB root 通道（127.0.0.1:$port）获得临时 Root")
                    }
                    c.close()
                    emit("     adbd 运行在 shell 身份（uid=2000），不是 root")
                }
            }
            c.close()
        }
        val dbg = getprop("ro.debuggable").ifBlank { "0" }
        if (dbg == "1" && shizuku != null) {
            emit("   调试构建（ro.debuggable=1）：用 Shizuku 让 adbd 以 root 重启并监听 5555…")
            try { shizuku.exec("setprop service.adb.tcp.port 5555; setprop ctl.restart adbd", 8000) } catch (_: Throwable) { }
            try { Thread.sleep(2500) } catch (_: InterruptedException) { }
            val c2 = AdbClient("127.0.0.1", 5555, 3000)
            if (c2.handshake() == AdbClient.Handshake.CONNECTED) {
                val out2 = c2.shell("id")
                emit("   重启后 5555 身份：${out2.lineSequence().firstOrNull { it.contains("uid=") }?.trim() ?: out2.take(60)}")
                if (out2.contains("uid=0")) {
                    c2.close()
                    return TempResult(true, true, 5555, log, "已通过调试构建 adbd root 通道（127.0.0.1:5555）获得临时 Root")
                }
            } else {
                emit("   重启后仍无法连接 5555（可能被 SELinux 拒绝）")
            }
            c2.close()
        }

        // ④ 按设备指纹匹配 → 依次执行提权载荷（失败自动换下一个）
        if (matched.isNotEmpty()) {
            if (shizuku == null) {
                emit("④ 提权载荷：已命中 ${matched.size} 个，但未授权 Shizuku，无法推送执行")
            } else {
                emit("④ 提权载荷自动尝试（Shizuku shell · 逐条执行 · 失败自动换下一个）…")
                val (ksuPkg, ksuId) = ksuManager(ctx)
                for ((idx, p) in matched.withIndex()) {
                    emit("── [${idx + 1}/${matched.size}] ${p.name}（${p.chain}/${p.id}）")
                    val outcome = try {
                        runPayload(ctx, shizuku, p, f, chain ?: p.chain, ksuPkg, ksuId, ::emit)
                    } catch (t: Throwable) {
                        emit("   执行异常：${t.message ?: t.javaClass.simpleName}")
                        RunOutcome(null, false, false, "")
                    }
                    if (outcome.success) {
                        // 先看 su 是否已经可用
                        val check = try { probeRoot() } catch (_: Throwable) { RootIdentity(false) }
                        if (check.ok) {
                            emit("   ✅ su 已可用：${check.idLine}")
                            return TempResult(true, false, 0, log, "提权载荷 ${p.name} 执行成功，已获得 Root（${check.idLine}）")
                        }
                        val mNow = try { detectManagers(ctx) } catch (_: Throwable) { emptyList() }
                        val ksu = mNow.firstOrNull { it.pkg == ksuPkg || it.pkg == "me.weishu.kernelsu" || it.kind.contains("KernelSU") }
                        if (ksu != null) {
                            emit("   ✅ 载荷执行成功并已拉起 ${ksu.label}；请在 ${ksu.label} 中允许本应用，然后点「授权 Root」")
                            return TempResult(
                                true, false, 0, log,
                                "提权载荷 ${p.name} 执行成功，已拉起 ${ksu.label}；请在 ${ksu.label} 中授权本应用",
                                managerPkg = ksu.pkg
                            )
                        }
                        emit("   ⚠ 载荷报告成功（退出码 0 / 完成标记），但未检测到 su 与 KernelSU 管理器")
                        emit("     如设备未安装 KernelSU，请先安装 KernelSU（或 SukiSU Nova）后重试，以便载荷完成接管")
                        return TempResult(true, false, 0, log, "提权载荷 ${p.name} 执行成功，但未检测到 su / KernelSU（请安装 KernelSU 后点「授权 Root」）")
                    }
                    val why = when {
                        outcome.timedOut -> "超过 ${PAYLOAD_TIMEOUT_MS / 1000} 秒仍未结束（后台进程保留，可能处于 parked 状态，建议重启设备后再试）"
                        outcome.exit != null -> "退出码 ${outcome.exit}"
                        else -> "执行失败"
                    }
                    emit("   ✗ 载荷未成功（$why）→ 自动换下一个候选")
                }
                emit("   载荷尝试结束：${matched.size} 个候选均未成功")
            }
        }

        // ⑤ 兜底：老的 /data/adb/deepclean/exploits/<CVE>/payload 约定
        emit("⑤ 通用漏洞目录（$EXPLOIT_DIR/<CVE>/payload）…")
        var tried = 0
        var missing = 0
        if (catalog.isNotEmpty() && shizuku != null) {
            for (e in catalog) {
                val payload = payloadPath(e.cve)
                val exists = shizuku.exec("[ -f $payload ] && echo YES || echo NO", 6000).stdout.contains("YES")
                if (!exists) {
                    missing++
                    emit("   · ${e.cve}（${e.name}）：未放置 payload → 跳过")
                    continue
                }
                tried++
                emit("   · ${e.cve}（${e.name}）：尝试执行 payload…")
                val run = shizuku.exec("chmod 755 $payload 2>/dev/null; timeout 25 $payload 2>&1 | tail -n 3", 35_000)
                val tail = run.stdout.trim().lineSequence().lastOrNull()?.take(90) ?: ""
                emit("     输出：${tail.ifBlank { "（无输出）" }}")
                val check = try { probeRoot() } catch (_: Throwable) { RootIdentity(false) }
                if (check.ok) {
                    emit("     ✅ payload 生效：su 已可用（${check.idLine}）")
                    return TempResult(true, false, 0, log, "漏洞 ${e.cve}（${e.name}）利用成功，已获得 Root")
                }
                emit("     校验未通过（su 仍不可用）→ 自动换下一个候选")
            }
        }
        if (catalog.isNotEmpty()) {
            emit("   通用漏洞尝试小结：已尝试 $tried 个，缺 payload 跳过 $missing 个")
        }
        emit("结论：未获得 Root。可选：① 在「导入提权载荷」导入与当前设备匹配的载荷包（如提权 APK）后重试；② 安装 Magisk / KernelSU / APatch 后点「授权 Root」；③ 使用 Shizuku（shell 权限）模式完成大部分清理；④ 调试设备/模拟器开启 adb root 后重试")
        return TempResult(false, false, 0, log, "未找到可用的 Root 通道")
    }

    // ------------------------------------------------------------ 载荷执行

    private data class RunOutcome(
        val exit: Int?,
        val timedOut: Boolean,
        val success: Boolean,
        val tail: String
    )

    private fun runPayload(
        ctx: Context,
        shizuku: ShellExecutor,
        d: PayloadDesc,
        f: Fingerprint,
        chain: String,
        ksuPkg: String,
        ksuId: String,
        emit: (String) -> Unit
    ): RunOutcome {
        // 1) 复制载荷到外部暂存目录（shell 可读），随后由 Shizuku 推送到 /data/local/tmp
        val ext = ctx.getExternalFilesDir("payload_stage") ?: File(ctx.cacheDir, "payload_stage")
        val stageLocal = File(ext, "stage-${System.currentTimeMillis()}")
        val nCopied = try { PayloadStore.copyToStaging(ctx, d, stageLocal) } catch (t: Throwable) {
            emit("   暂存失败：${t.message ?: t.javaClass.simpleName}")
            return RunOutcome(null, false, false, "")
        }
        val rand = (1000 + (Math.random() * 9000).toInt())
        val ts = System.currentTimeMillis() / 1000
        val remote = "$REMOTE_ROOT/$chain/${d.id}-$ts-$rand"
        val src = stageLocal.absolutePath
        emit("   暂存 $nCopied 个文件 → $remote")
        val push = "rm -rf ${shQuote(remote)}; mkdir -p ${shQuote(remote)}; " +
                "if ! cp -r ${shQuote(src)}/. ${shQuote(remote)}/ 2>/dev/null; then (cd ${shQuote(src)} && tar cf - .) | (cd ${shQuote(remote)} && tar xf -); fi; " +
                "chmod -R 755 ${shQuote(remote)} 2>/dev/null; ls ${shQuote(remote)} | tr '\\n' ' '"
        val pr = shizuku.exec(push, 60_000)
        if (!pr.ok && pr.stdout.isBlank()) {
            emit("   推送失败：${pr.stderr.trim().take(120).ifBlank { "退出码 ${pr.exitCode}" }}")
            try { stageLocal.deleteRecursively() } catch (_: Throwable) { }
            return RunOutcome(null, false, false, "")
        }
        emit("   已推送：" + pr.stdout.trim().take(160))
        try { stageLocal.deleteRecursively() } catch (_: Throwable) { }

        // 2) 注入环境变量并后台执行入口
        val envs = LinkedHashMap<String, String>()
        envs["PATH"] = "/system/bin:/system/xbin:/sbin"
        envs["HOME"] = remote
        envs["TMPDIR"] = remote
        envs["NAIWA_CHAIN"] = chain
        envs["NAIWA_PAYLOAD_ID"] = d.id
        envs["NAIWA_PAYLOAD_NAME"] = d.name
        envs["NAIWA_PAYLOAD_DIR"] = remote
        envs["NAIWA_ENTRY"] = d.entry
        envs["NAIWA_KERNEL"] = f.kernel
        envs["NAIWA_MODEL"] = f.model
        envs["NAIWA_BUILD_MODEL"] = f.model
        envs["NAIWA_DEVICE"] = f.device
        envs["NAIWA_PRODUCT"] = f.product
        envs["NAIWA_SYSTEM_VERSION"] = f.display
        envs["NAIWA_ANDROID_VERSION"] = f.android
        envs["NAIWA_SDK"] = f.sdk.toString()
        envs["NAIWA_SELINUX"] = f.selinux
        envs["NAIWA_ROOT_MANAGER_ID"] = ksuId
        envs["NAIWA_ROOT_MANAGER_NAME"] = if (ksuId == "sukisu_nova") "SukiSU Nova" else "KernelSU"
        envs["NAIWA_ROOT_MANAGER_PACKAGE"] = ksuPkg
        envs.putAll(d.env) // payload.json 的 env 可覆盖默认值

        val entry = d.entry.ifBlank { "run.sh" }
        val entryCmd = if (entry.endsWith(".sh")) "/system/bin/sh ${shQuote(entry)}" else "./${shQuote(entry)}"
        val argStr = d.args.joinToString(" ") { shQuote(it) }
        val launch = buildString {
            append("cd ${shQuote(remote)} || exit 1\n")
            for ((k, v) in envs) append("export $k=${shQuote(v)}\n")
            append("rm -f payload.log payload.exit payload.pid\n")
            append("( $entryCmd $argStr ; echo \$? > payload.exit ) > payload.log 2>&1 < /dev/null &\n")
            append("echo \$! > payload.pid\n")
            append("sleep 1; echo __PID=\$(cat payload.pid 2>/dev/null)\n")
        }
        val lr = shizuku.exec(launch, 20_000)
        if (!lr.ok) {
            emit("   启动失败：${lr.stderr.trim().take(140).ifBlank { "退出码 ${lr.exitCode}" }}")
            return RunOutcome(null, false, false, "")
        }

        // 3) 轮询 payload.log 并实时回传；payload.exit 出现即结束等待
        var offset = 0L
        var exitCode: Int? = null
        var timedOut = false
        val deadline = System.currentTimeMillis() + PAYLOAD_TIMEOUT_MS
        var lastBeat = System.currentTimeMillis()
        while (true) {
            try { Thread.sleep(1500) } catch (_: InterruptedException) { }
            val cmd = "cd ${shQuote(remote)} 2>/dev/null || exit 0; " +
                    "printf '__DC_EXIT='; (cat payload.exit 2>/dev/null | tr -d '\\r\\n'); echo; " +
                    "printf '__DC_SIZE='; (wc -c < payload.log 2>/dev/null | tr -d ' \\r\\n'); echo; " +
                    "printf '__DC_SEP__\\n'; tail -c +${offset + 1} payload.log 2>/dev/null | tail -c 96000"
            val poll = shizuku.exec(cmd, 15_000)
            val lines = poll.stdout.lines()
            val exitStr = lines.firstOrNull { it.startsWith("__DC_EXIT=") }?.removePrefix("__DC_EXIT=")?.trim() ?: ""
            val sizeStr = lines.firstOrNull { it.startsWith("__DC_SIZE=") }?.removePrefix("__DC_SIZE=")?.trim() ?: ""
            val sepIdx = lines.indexOfFirst { it.trim() == "__DC_SEP__" }
            if (sepIdx >= 0 && sepIdx + 1 < lines.size) {
                val chunk = lines.subList(sepIdx + 1, lines.size).joinToString("\n").trimEnd('\n', '\r')
                if (chunk.isNotBlank()) {
                    emit("   │ " + chunk.replace("\n", "\n   │ "))
                }
            }
            sizeStr.toLongOrNull()?.let { if (it >= 0) offset = it }
            if (exitStr.isNotEmpty()) {
                exitCode = exitStr.toIntOrNull()
                break
            }
            if (System.currentTimeMillis() > deadline) {
                timedOut = true
                break
            }
            if (System.currentTimeMillis() - lastBeat > 20_000) {
                lastBeat = System.currentTimeMillis()
                emit("   … 载荷仍在运行（已等待 ${(System.currentTimeMillis() - (deadline - PAYLOAD_TIMEOUT_MS)) / 1000} 秒）")
            }
        }

        // 4) 拉一次剩余日志，判断成功
        val tailPoll = shizuku.exec(
            "cd ${shQuote(remote)} 2>/dev/null || exit 0; printf '__DC_SEP__\\n'; tail -c 12000 payload.log 2>/dev/null",
            12_000
        )
        val tl = tailPoll.stdout.lines()
        val tsep = tl.indexOfFirst { it.trim() == "__DC_SEP__" }
        val tail = if (tsep >= 0) tl.subList(tsep + 1, tl.size).joinToString("\n") else tailPoll.stdout
        if (exitCode == null && !timedOut) {
            exitCode = try {
                shizuku.exec("cat ${shQuote("$remote/payload.exit")} 2>/dev/null", 5000).out.trim().toIntOrNull()
            } catch (_: Throwable) { null }
        }
        val markerHit = SUCCESS_MARKERS.any { tail.contains(it, ignoreCase = true) }
        val success = !timedOut && (exitCode == 0 || markerHit)

        // 5) 失败且进程已结束：清理远端目录；成功/超时保留现场便于排查
        if (!success && !timedOut) {
            try { shizuku.exec("rm -rf ${shQuote(remote)}", 8000) } catch (_: Throwable) { }
        } else if (success) {
            emit("   ℹ 载荷目录保留在 $remote（含 payload.log）")
        }
        return RunOutcome(exitCode, timedOut, success, tail)
    }

    /** 通过 root 执行器查看深度清理 Root 模块是否安装 */
    fun moduleStatus(exec: ShellExecutor): String {
        if (exec === LocalShell) return "需要 Root / 临时 Root 才能查看"
        val r = try {
            exec.exec(
                "if [ -f /data/adb/modules/deepclean/module.prop ]; then grep -E '^(version|id)=' /data/adb/modules/deepclean/module.prop; if [ -f /data/adb/modules/deepclean/disable ]; then echo disabled; else echo enabled; fi; else echo NONE; fi",
                8000
            )
        } catch (_: Throwable) {
            return "查询失败"
        }
        val out = r.stdout
        if (out.isBlank() || out.contains("NONE")) return "未安装（可在 Magisk / KernelSU / APatch 刷入模块 zip）"
        val ver = Regex("version=(.+)").find(out)?.groupValues?.get(1)?.trim() ?: ""
        val state = if (out.contains("disabled")) "已禁用" else "已启用"
        return "已安装 $ver · $state"
    }
}

/** 以「内部临时 Root」（本机 adbd root 通道）身份执行命令的 ShellExecutor */
class AdbRootShell(private val portProvider: () -> Int) : ShellExecutor {
    override val tag = "temp-root"

    override fun exec(cmd: String, timeoutMs: Long): ShellResult {
        val port = portProvider()
        if (port <= 0) return ShellResult(-1, "", "临时 Root 未启用")
        val c = AdbClient("127.0.0.1", port, 3000)
        return try {
            if (c.handshake() != AdbClient.Handshake.CONNECTED) {
                ShellResult(-1, "", "无法连接本机 ADB 通道 127.0.0.1:$port")
            } else {
                val out = c.shell("$cmd; echo __DC_RC=\$?")
                var rc = 0
                val lines = out.lines().toMutableList()
                val idx = lines.indexOfLast { it.trim().startsWith("__DC_RC=") }
                if (idx >= 0) {
                    rc = lines[idx].trim().removePrefix("__DC_RC=").toIntOrNull() ?: 0
                    lines.removeAt(idx)
                }
                ShellResult(rc, lines.joinToString("\n"), "")
            }
        } catch (t: Throwable) {
            ShellResult(-1, "", t.message ?: "ADB 通道异常")
        } finally {
            c.close()
        }
    }
}
