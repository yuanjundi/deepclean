package com.deepclean.app.engine

import android.content.Context
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.ShellExecutor
import com.deepclean.app.core.isSafePackage
import com.deepclean.app.core.shQuote

enum class JunkRisk { SAFE, CAREFUL }

enum class JunkKind {
    PATHS,            // 固定路径白名单（只删内容）
    DOWNLOAD_APK,     // /sdcard/Download 下安装包
    DOWNLOAD_TMP,     // /sdcard/Download 下日志/临时文件
    DOWNLOAD_EMPTY,   // /sdcard/Download 下空目录
    ORPHAN_EXT,       // 已卸载应用外部残留
    THUMBS_FIND,      // 全盘 .thumbnails 缩略图目录
    TRASH_FIND,       // 回收站/垃圾桶目录
    SDCARD_LOGS,      // 存储卡顶层/二级目录日志与临时文件
    EMPTY_DIRS_ALL,   // 存储卡全盘空目录（保护目录除外）
    INSTALL_DUP       // 应用安装重复副本（已安装应用的 APK 副本 + 安装会话暂存）
}

data class JunkDef(
    val id: String,
    val title: String,
    val desc: String,
    val group: String,
    val risk: JunkRisk,
    val rootOnly: Boolean,
    /** 标准模式默认勾选 */
    val defaultOn: Boolean,
    val kind: JunkKind,
    val paths: List<String> = emptyList(),
    val excludeNames: List<String> = emptyList(),
    /** 仅「深度模式（狠）」下出现 */
    val deepOnly: Boolean = false,
    /** 深度模式下的默认勾选（默认与 defaultOn 相同） */
    val deepOn: Boolean = defaultOn
)

data class JunkEntry(
    val def: JunkDef,
    val bytes: Long,
    val count: Int,
    val available: Boolean,
    val denied: Boolean
) {
    val hasContent: Boolean get() = available && (bytes > 0 || count > 0)
}

data class JunkCleanSummary(val freedBytes: Long, val cleanedTitles: List<String>, val errors: List<String>)

/**
 * 系统垃圾 / 存储垃圾「白名单目录」清单。
 * 原则：只列日志、崩溃转储、缓存、临时文件、未安装应用残留等「再生型/无主」数据；
 * 绝不包含 /data/data/<pkg> 下的任何数据目录（shared_prefs、databases、files 等），
 * 也不包含 /sdcard/tencent、/sdcard/Android/media 等聊天/媒体文件目录。
 *
 * 带 deepOnly=true 的条目只在「深度模式」下出现。
 */
object JunkCatalog {
    const val GROUP_SYSTEM = "系统垃圾"
    const val GROUP_STORAGE = "存储垃圾"

    private const val D = true  // deepOn 简写

    val ALL: List<JunkDef> = listOf(
        // ---------------- 系统垃圾（标准） ----------------
        JunkDef(
            id = "anr", title = "ANR 轨迹日志",
            desc = "应用无响应时系统生成的调试轨迹，只用于开发排查，可安全删除",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/anr")
        ),
        JunkDef(
            id = "tombstones", title = "原生崩溃转储",
            desc = "应用底层（native）崩溃时生成的 tombstone 文件，只用于调试",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/tombstones")
        ),
        JunkDef(
            id = "dropbox", title = "系统事件日志",
            desc = "系统 DropBox 收集的崩溃、异常事件记录，长期积累可占数百 MB",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/system/dropbox")
        ),
        JunkDef(
            id = "local_tmp", title = "ADB 临时文件",
            desc = "/data/local/tmp 里 adb、调试工具留下的临时文件（保留 Shizuku 运行所需文件）",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/local/tmp"), excludeNames = listOf("*shizuku*")
        ),
        JunkDef(
            id = "ota", title = "OTA 升级包残留",
            desc = "系统更新下载的安装包与临时文件，更新完成后没有保留价值",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/ota_package", "/data/ota")
        ),
        JunkDef(
            id = "sys_log", title = "系统日志文件",
            desc = "/data/log 下的系统与厂商日志文件",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/log")
        ),
        JunkDef(
            id = "cache_part", title = "缓存分区残留",
            desc = "/cache 分区里的恢复模式日志与临时文件（不会删除分区本身）",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/cache")
        ),
        JunkDef(
            id = "heapdump", title = "堆转储文件",
            desc = "/data/system/heapdump 下的调试用内存转储文件",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/system/heapdump")
        ),
        JunkDef(
            id = "recents", title = "最近任务快照",
            desc = "多任务界面的截图缓存，删除后自动重建，不影响任何应用数据",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/system_ce/0/snapshots", "/data/system_ce/0/recent_images")
        ),
        JunkDef(
            id = "bugreports", title = "bugreport 临时文件",
            desc = "系统诊断包（bugreport）生成的临时文件残留",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = true,
            kind = JunkKind.PATHS, paths = listOf("/data/user_de/0/com.android.shell/files/bugreports")
        ),
        // ---------------- 系统垃圾（深度模式） ----------------
        JunkDef(
            id = "package_cache", title = "系统包解析缓存",
            desc = "系统解析 APK/权限时生成的缓存，删除后按需自动重建（深度模式）",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = false,
            kind = JunkKind.PATHS, paths = listOf("/data/system/package_cache"), deepOnly = true
        ),
        JunkDef(
            id = "procstats", title = "进程统计历史",
            desc = "/data/system/procstats 里的历史进程统计，删除后系统重新累计（深度模式）",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = false,
            kind = JunkKind.PATHS, paths = listOf("/data/system/procstats"), deepOnly = true
        ),
        JunkDef(
            id = "vendor_log", title = "厂商日志目录",
            desc = "/data/vendor/log 下的厂商调试日志（部分机型才有）（深度模式）",
            group = GROUP_SYSTEM, risk = JunkRisk.SAFE, rootOnly = true, defaultOn = false,
            kind = JunkKind.PATHS, paths = listOf("/data/vendor/log"), deepOnly = true
        ),
        // ---------------- 存储垃圾 ----------------
        JunkDef(
            id = "thumbnails", title = "相册缩略图缓存",
            desc = "全盘扫描 .thumbnails 缩略图缓存目录（排除 Android 目录），删除后自动重建",
            group = GROUP_STORAGE, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = true,
            kind = JunkKind.THUMBS_FIND, deepOn = D
        ),
        JunkDef(
            id = "dl_apk", title = "下载目录安装包",
            desc = "Download 中的 .apk / .apks / .xapk / .apkm 安装包（深度模式下默认勾选）",
            group = GROUP_STORAGE, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = false,
            kind = JunkKind.DOWNLOAD_APK, deepOnly = false, deepOn = D
        ),
        JunkDef(
            id = "dl_tmp", title = "下载目录日志/临时文件",
            desc = "Download 中的 .log / .tmp / .temp / .bak / .dmp 文件",
            group = GROUP_STORAGE, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = true,
            kind = JunkKind.DOWNLOAD_TMP, deepOn = D
        ),
        JunkDef(
            id = "dl_empty", title = "下载目录空文件夹",
            desc = "Download 里已经没有任何文件的空目录",
            group = GROUP_STORAGE, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = true,
            kind = JunkKind.DOWNLOAD_EMPTY, deepOn = D
        ),
        // ---------------- 存储垃圾（深度模式） ----------------
        JunkDef(
            id = "empty_all", title = "存储卡全盘空文件夹",
            desc = "存储卡各级空目录（排除 Android、tencent、DCIM、图片/音乐/视频/文档/下载与隐藏目录）（深度模式）",
            group = GROUP_STORAGE, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = false,
            kind = JunkKind.EMPTY_DIRS_ALL, deepOnly = true
        ),
        JunkDef(
            id = "sdcard_logs", title = "存储卡日志/临时文件",
            desc = "存储卡顶层与二级目录里的 .log / .tmp / .temp / .bak / .dmp（排除受保护目录）（深度模式）",
            group = GROUP_STORAGE, risk = JunkRisk.SAFE, rootOnly = false, defaultOn = false,
            kind = JunkKind.SDCARD_LOGS, deepOnly = true
        ),
        JunkDef(
            id = "trash_find", title = "回收站 / 垃圾桶目录",
            desc = "存储卡里的 .trash / .Trash-* / .recycle 等回收站目录，删除后不可恢复，请确认（深度模式，需确认）",
            group = GROUP_STORAGE, risk = JunkRisk.CAREFUL, rootOnly = false, defaultOn = false,
            kind = JunkKind.TRASH_FIND, deepOnly = true, deepOn = false
        ),
        JunkDef(
            id = "install_dup", title = "应用安装重复副本",
            desc = "文档/桌面/存储根目录中与已安装应用重复的安装包副本，以及已中断的安装会话暂存（/data/app/vmdl*.tmp，仅 Root）；不删已安装应用本身，Download 里的安装包见「下载目录安装包」；删除前需确认",
            group = GROUP_STORAGE, risk = JunkRisk.CAREFUL, rootOnly = false, defaultOn = false,
            kind = JunkKind.INSTALL_DUP, deepOnly = false, deepOn = false
        ),
        JunkDef(
            id = "orphan_ext", title = "已卸载应用外部残留",
            desc = "Android/data、Android/obb 中不属于任何已安装（含保留数据）应用的目录；请确认没有想保留的离线资源（深度模式默认勾选）",
            group = GROUP_STORAGE, risk = JunkRisk.CAREFUL, rootOnly = false, defaultOn = false,
            kind = JunkKind.ORPHAN_EXT, deepOnly = false, deepOn = D
        )
    )

    val DOWNLOAD_APK = listOf("*.apk", "*.apks", "*.xapk", "*.apkm")
    val DOWNLOAD_TMP = listOf("*.log", "*.tmp", "*.temp", "*.bak", "*.dmp")

    /** 存储卡清理时受保护的目录（聊天/媒体/用户文档/应用外部数据/下载目录） */
    val PROTECTED = listOf(
        "/sdcard/Android", "/sdcard/tencent", "/sdcard/DCIM", "/sdcard/Pictures",
        "/sdcard/Movies", "/sdcard/Music", "/sdcard/Documents", "/sdcard/Download"
    )

    fun visibleCount(deep: Boolean): Int = ALL.count { !it.deepOnly || deep }
}

class SystemJunkEngine(private val ctx: Context) {

    /**
     * @param deep 深度模式：包含 deepOnly 条目
     */
    fun scan(pm: PrivilegeManager, deep: Boolean = false, onProgress: ((Int, Int) -> Unit)? = null): List<JunkEntry> {
        val mode = pm.activeMode
        val exec = pm.executor
        val defs = JunkCatalog.ALL.filter { !it.deepOnly || deep }
        val out = ArrayList<JunkEntry>(defs.size)
        var pkgSet: Set<String>? = null
        var idx = 0
        for (def in defs) {
            idx++
            onProgress?.invoke(idx, defs.size)
            when {
                def.rootOnly && mode != PrivMode.ROOT && mode != PrivMode.TEMP ->
                    out.add(JunkEntry(def, 0, 0, available = false, denied = false))
                def.kind == JunkKind.PATHS -> out.add(scanPaths(exec, def))
                def.kind == JunkKind.DOWNLOAD_APK -> out.add(scanDownload(exec, def, JunkCatalog.DOWNLOAD_APK))
                def.kind == JunkKind.DOWNLOAD_TMP -> out.add(scanDownload(exec, def, JunkCatalog.DOWNLOAD_TMP))
                def.kind == JunkKind.DOWNLOAD_EMPTY -> out.add(scanDownloadEmpty(exec, def))
                def.kind == JunkKind.THUMBS_FIND -> out.add(scanDirsFind(exec, def, thumbsExpr(), pruneThumbs = true))
                def.kind == JunkKind.TRASH_FIND -> out.add(scanDirsFind(exec, def, trashExpr(), pruneThumbs = true))
                def.kind == JunkKind.SDCARD_LOGS -> out.add(scanSdcardLogs(exec, def))
                def.kind == JunkKind.EMPTY_DIRS_ALL -> out.add(scanEmptyDirsAll(exec, def))
                def.kind == JunkKind.ORPHAN_EXT -> {
                    if (pkgSet == null) pkgSet = listPackagesIncludingUninstalled(exec)
                    out.add(scanOrphanExt(exec, def, pkgSet))
                }
                def.kind == JunkKind.INSTALL_DUP -> {
                    val r = try { InstallDup.scan(ctx, pm) } catch (_: Throwable) { InstallDup.Result(emptyList()) }
                    out.add(JunkEntry(def, r.bytes, r.count, available = true, denied = false))
                }
            }
        }
        return out
    }

    fun clean(pm: PrivilegeManager, entries: List<JunkEntry>): JunkCleanSummary {
        val exec = pm.executor
        var freed = 0L
        val cleaned = ArrayList<String>()
        val errors = ArrayList<String>()
        for (e in entries) {
            if (!e.available) continue
            val def = e.def
            try {
                val ok = when (def.kind) {
                    JunkKind.PATHS -> cleanPaths(exec, def)
                    JunkKind.DOWNLOAD_APK -> cleanDownload(exec, JunkCatalog.DOWNLOAD_APK)
                    JunkKind.DOWNLOAD_TMP -> cleanDownload(exec, JunkCatalog.DOWNLOAD_TMP)
                    JunkKind.DOWNLOAD_EMPTY -> exec.exec(
                        "find /sdcard/Download -mindepth 1 -depth -type d -empty -exec rmdir {} + 2>/dev/null",
                        30_000
                    ).ok
                    JunkKind.THUMBS_FIND -> cleanDirsFind(exec, thumbsExpr())
                    JunkKind.TRASH_FIND -> cleanDirsFind(exec, trashExpr())
                    JunkKind.SDCARD_LOGS -> cleanSdcardLogs(exec)
                    JunkKind.EMPTY_DIRS_ALL -> cleanEmptyDirsAll(exec)
                    JunkKind.ORPHAN_EXT -> cleanOrphanExt(exec)
                    JunkKind.INSTALL_DUP -> InstallDup.clean(ctx, pm)
                }
                if (ok) {
                    freed += e.bytes
                    cleaned.add(def.title)
                } else {
                    errors.add(def.title)
                }
            } catch (_: Throwable) {
                errors.add(def.title)
            }
        }
        return JunkCleanSummary(freed, cleaned, errors)
    }

    // ------------------------------------------------------------------ expressions

    private fun protectedExclude(extra: List<String> = emptyList()): String =
        (JunkCatalog.PROTECTED + extra).joinToString(" ") { "! -path ${shQuote("$it/*")}" }

    /** 缩略图 / 回收站只排除 Android 与 tencent（DCIM/Pictures 下的 .thumbnails、.trash 正是要清的目标） */
    private fun lightExclude(): String =
        listOf("/sdcard/Android", "/sdcard/tencent").joinToString(" ") { "! -path ${shQuote("$it/*")}" }

    private fun thumbsExpr(): String =
        "-maxdepth 4 -type d -name .thumbnails ${lightExclude()}"

    private fun trashExpr(): String =
        "-maxdepth 3 -type d \\( -name .trash -o -name .Trash -o -name '.Trash-*' -o -name .recycle -o -name .recycle_bin -o -name .trash-bin -o -name .trashbin -o -name .TrashBin \\) ${lightExclude()}"

    private fun sdcardLogsExpr(): String {
        val pats = JunkCatalog.DOWNLOAD_TMP.joinToString(" -o ") { "-iname ${shQuote(it)}" }
        return "-mindepth 1 -maxdepth 2 -type f \\( $pats \\) ${protectedExclude()}"
    }

    private fun emptyDirsAllExpr(): String =
        "-mindepth 1 -maxdepth 3 -depth -type d -empty ! -name '.*' ${protectedExclude()}"

    // ------------------------------------------------------------------ scan

    private fun scanPaths(exec: ShellExecutor, def: JunkDef): JunkEntry {
        val sb = StringBuilder()
        sb.append("for p in ").append(def.paths.joinToString(" ") { shQuote(it) }).append("; do\n")
        sb.append("  if [ ! -e \"\$p\" ]; then echo \"M|\$p\";\n")
        sb.append("  elif [ ! -d \"\$p\" ]; then echo \"N|\$p\";\n")
        sb.append("  elif ! ls -A \"\$p\" >/dev/null 2>&1; then echo \"D|\$p\";\n")
        sb.append("  else n=\$(ls -A \"\$p\" 2>/dev/null | wc -l | tr -d ' '); k=\$(du -sk \"\$p\" 2>/dev/null | cut -f1); echo \"OK|\$p|\$n|\${k:-0}\"; fi\n")
        sb.append("done\n")
        val r = exec.exec(sb.toString(), 30_000)
        var bytes = 0L
        var count = 0
        var okAny = false
        var deniedAny = false
        for (line in r.stdout.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split("|")
            when (parts[0]) {
                "OK" -> {
                    okAny = true
                    val n = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 0
                    count += n
                    // 空目录 du 仍会报 4~8 KB 的目录块占用，按 0 处理
                    if (n > 0) bytes += (parts.getOrNull(3)?.trim()?.toLongOrNull() ?: 0L) * 1024L
                }
                "D" -> deniedAny = true
            }
        }
        return JunkEntry(def, bytes, count, available = okAny || !deniedAny, denied = deniedAny && !okAny)
    }

    private fun findExpr(patterns: List<String>): String =
        patterns.joinToString(" -o ") { "-iname ${shQuote(it)}" }

    private fun scanDownload(exec: ShellExecutor, def: JunkDef, patterns: List<String>): JunkEntry {
        val cmd = "find /sdcard/Download -maxdepth 3 -type f \\( ${findExpr(patterns)} \\) -exec stat -c '%s|%n' {} + 2>/dev/null"
        val r = exec.exec(cmd, 30_000)
        var bytes = 0L
        var count = 0
        for (line in r.stdout.lineSequence()) {
            val i = line.indexOf('|')
            if (i <= 0) continue
            val sz = line.substring(0, i).trim().toLongOrNull() ?: continue
            bytes += sz
            count++
        }
        return JunkEntry(def, bytes, count, available = true, denied = false)
    }

    private fun scanDownloadEmpty(exec: ShellExecutor, def: JunkDef): JunkEntry {
        val cmd = "if [ -d /sdcard/Download ]; then find /sdcard/Download -mindepth 1 -depth -type d -empty 2>/dev/null | wc -l | tr -d ' '; else echo 0; fi"
        val r = exec.exec(cmd, 30_000)
        val c = r.out.toIntOrNull() ?: 0
        return JunkEntry(def, 0L, c, available = true, denied = false)
    }

    /** 通用：find 出若干目录（如 .thumbnails / 回收站），逐个 du -sk 统计 */
    private fun scanDirsFind(exec: ShellExecutor, def: JunkDef, expr: String, pruneThumbs: Boolean): JunkEntry {
        val cmd = "find /sdcard/ $expr 2>/dev/null | while IFS= read -r d; do k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1); echo \"\${k:-0}\"; done"
        val r = exec.exec(cmd, 40_000)
        var bytes = 0L
        var count = 0
        for (line in r.stdout.lineSequence()) {
            val kb = line.trim().toLongOrNull() ?: continue
            bytes += kb * 1024L
            count++
        }
        return JunkEntry(def, bytes, count, available = true, denied = false)
    }

    private fun scanSdcardLogs(exec: ShellExecutor, def: JunkDef): JunkEntry {
        val cmd = "find /sdcard/ ${sdcardLogsExpr()} -exec stat -c '%s' {} + 2>/dev/null"
        val r = exec.exec(cmd, 40_000)
        var bytes = 0L
        var count = 0
        for (line in r.stdout.lineSequence()) {
            val sz = line.trim().toLongOrNull() ?: continue
            bytes += sz
            count++
        }
        return JunkEntry(def, bytes, count, available = true, denied = false)
    }

    private fun scanEmptyDirsAll(exec: ShellExecutor, def: JunkDef): JunkEntry {
        val cmd = "find /sdcard/ ${emptyDirsAllExpr()} 2>/dev/null | wc -l | tr -d ' '"
        val r = exec.exec(cmd, 40_000)
        val c = r.out.toIntOrNull() ?: 0
        return JunkEntry(def, 0L, c, available = true, denied = false)
    }

    private fun listPackagesIncludingUninstalled(exec: ShellExecutor): Set<String> {
        val set = HashSet<String>()
        val r = exec.exec("pm list packages -u 2>/dev/null", 20_000)
        for (line in r.stdout.lineSequence()) {
            val l = line.trim()
            if (l.startsWith("package:")) set.add(l.substring(8))
        }
        return set
    }

    private fun listExternalDirs(exec: ShellExecutor): List<Pair<String, Long>> {
        val cmd = "for d in /sdcard/Android/data/* /sdcard/Android/obb/*; do if [ -d \"\$d\" ]; then n=\${d##*/}; k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1); echo \"\$n|\${k:-0}\"; fi; done"
        val r = exec.exec(cmd, 60_000)
        val out = ArrayList<Pair<String, Long>>()
        for (line in r.stdout.lineSequence()) {
            val i = line.lastIndexOf('|')
            if (i <= 0) continue
            val name = line.substring(0, i).trim()
            val kb = line.substring(i + 1).trim().toLongOrNull() ?: 0L
            if (name.isNotEmpty()) out.add(name to kb)
        }
        return out
    }

    private fun scanOrphanExt(exec: ShellExecutor, def: JunkDef, pkgSet: Set<String>): JunkEntry {
        val dirs = listExternalDirs(exec)
        var bytes = 0L
        var count = 0
        for ((name, kb) in dirs) {
            if (isSafePackage(name) && name !in pkgSet) {
                bytes += kb * 1024L
                count++
            }
        }
        return JunkEntry(def, bytes, count, available = true, denied = false)
    }

    // ----------------------------------------------------------------- clean

    private fun cleanPaths(exec: ShellExecutor, def: JunkDef): Boolean {
        val sb = StringBuilder()
        for (p in def.paths) {
            val q = shQuote(p)
            if (def.excludeNames.isNotEmpty()) {
                val excl = def.excludeNames.joinToString(" ") { "! -name ${shQuote(it)}" }
                sb.append("if [ -d $q ]; then find $q -mindepth 1 -maxdepth 1 $excl -exec rm -rf {} + 2>/dev/null; fi\n")
            } else {
                sb.append("if [ -d $q ]; then rm -rf \"$p\"/* \"$p\"/.[!.]* \"$p\"/..?* 2>/dev/null; fi\n")
            }
        }
        return exec.exec(sb.toString(), 60_000).ok
    }

    private fun cleanDownload(exec: ShellExecutor, patterns: List<String>): Boolean {
        val cmd = "find /sdcard/Download -maxdepth 3 -type f \\( ${findExpr(patterns)} \\) -exec rm -f {} + 2>/dev/null"
        return exec.exec(cmd, 60_000).ok
    }

    private fun cleanDirsFind(exec: ShellExecutor, expr: String): Boolean {
        val cmd = "find /sdcard/ $expr -prune -exec rm -rf {} + 2>/dev/null"
        return exec.exec(cmd, 60_000).ok
    }

    private fun cleanSdcardLogs(exec: ShellExecutor): Boolean {
        val cmd = "find /sdcard/ ${sdcardLogsExpr()} -exec rm -f {} + 2>/dev/null"
        return exec.exec(cmd, 60_000).ok
    }

    private fun cleanEmptyDirsAll(exec: ShellExecutor): Boolean {
        val cmd = "find /sdcard/ ${emptyDirsAllExpr()} -exec rmdir {} + 2>/dev/null"
        return exec.exec(cmd, 60_000).ok
    }

    private fun cleanOrphanExt(exec: ShellExecutor): Boolean {
        val pkgs = listPackagesIncludingUninstalled(exec)
        val dirs = listExternalDirs(exec)
        val targets = dirs.map { it.first }.filter { isSafePackage(it) && it !in pkgs }.distinct()
        if (targets.isEmpty()) return true
        val sb = StringBuilder()
        for (n in targets) {
            sb.append("rm -rf \"/sdcard/Android/data/$n\" \"/sdcard/Android/obb/$n\" 2>/dev/null\n")
        }
        return exec.exec(sb.toString(), 60_000).ok
    }
}
