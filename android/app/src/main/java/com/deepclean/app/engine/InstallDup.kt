package com.deepclean.app.engine

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.shQuote
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 应用安装重复副本：
 *  1) 存储中（Download 之外的 文档 / 桌面 / 存储根目录）的 APK，若其包名、签名与「已安装应用」一致，
 *     且安装包版本 <= 已安装版本 → 这份 APK 只是当初安装时留下的副本，可删除（已安装应用不受影响）。
 *     检查方式：提权 shell 把候选 APK 复制到应用自己的外部暂存目录，再用 PackageManager.getPackageArchiveInfo
 *     读取包名 / 版本 / 签名（App 自身受分区存储限制，无法直接读其它目录的 APK）。
 *  2) /data/app/vmdl<数字>.tmp 安装会话暂存目录（安装中断 / 重启后遗留的副本），仅 Root / 临时 Root
 *     可访问；只清理 30 分钟前创建的，避免影响正在进行的安装。
 *
 * 绝不删除：已安装应用本体（/data/app 下的安装目录、各 user 的 /data/user 数据目录）、Download 中的安装包
 * （由「下载目录安装包」单独处理）、版本高于已安装版本（待更新安装包）或签名不同的 APK。
 */
object InstallDup {

    data class Item(
        val path: String,
        val size: Long,
        val pkg: String,
        val apkVersion: Long,
        val installedVersion: Long,
        val isSession: Boolean
    )

    data class Result(val items: List<Item>) {
        val bytes: Long get() = items.sumOf { it.size }
        val count: Int get() = items.size
    }

    private data class ArchiveMeta(val pkg: String, val versionCode: Long, val sig: String)
    private data class InstalledMeta(val versionCode: Long, val sig: String)

    /** 已解析过的安装包元数据缓存（path|size → meta），清理前二次扫描不用再复制一遍 */
    private val archiveCache = ConcurrentHashMap<String, ArchiveMeta>()

    private const val SESSION_MIN_AGE_SEC = 1800L
    private const val MIN_APK_BYTES = 8L * 1024L

    fun scan(ctx: Context, pm: PrivilegeManager): Result {
        val mode = pm.activeMode
        if (mode == PrivMode.NONE) return Result(emptyList())
        val exec = pm.executor
        val items = ArrayList<Item>()

        // ---------- 1) 存储中的安装包副本（Download 之外） ----------
        val stageParent = ctx.getExternalFilesDir(null) ?: ctx.cacheDir
        val stageDir = File(stageParent, "dup_inspect")
        val stagePath = stageDir.absolutePath
        try {
            val listCmd = "rm -rf ${shQuote(stagePath)}; mkdir -p ${shQuote(stagePath)} 2>/dev/null; " +
                    "for d in /sdcard/Documents /sdcard/Desktop; do " +
                    "[ -d \"\$d\" ] && find \"\$d\" -maxdepth 3 -type f -iname '*.apk' -exec stat -c '%s|%n' {} + 2>/dev/null; " +
                    "done; " +
                    "find /sdcard/ -maxdepth 1 -type f -iname '*.apk' -exec stat -c '%s|%n' {} + 2>/dev/null; true"
            val r = exec.exec(listCmd, 40_000)
            val candidates = ArrayList<Pair<String, Long>>()
            val seenPath = HashSet<String>()
            for (line in r.stdout.lineSequence()) {
                val i = line.indexOf('|')
                if (i <= 0) continue
                val size = line.substring(0, i).trim().toLongOrNull() ?: continue
                val path = line.substring(i + 1).trim()
                if (size < MIN_APK_BYTES || !isAllowedApkPath(path)) continue
                if (seenPath.add(path)) candidates.add(path to size)
            }
            var idx = 0
            for ((path, size) in candidates) {
                val meta = archiveMeta(ctx, exec, path, size, stageDir, idx++) ?: continue
                val inst = installedMeta(ctx, meta.pkg) ?: continue
                // 已安装同签名应用，且安装包版本不高于已安装版本 → 只是重复副本
                if (inst.sig.isNotEmpty() && inst.sig == meta.sig && inst.versionCode >= meta.versionCode) {
                    items.add(Item(path, size, meta.pkg, meta.versionCode, inst.versionCode, false))
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { exec.exec("rm -rf ${shQuote(stagePath)}", 8000) } catch (_: Throwable) { }
        }

        // ---------- 2) 安装会话暂存目录（仅 Root / 临时 Root 可访问） ----------
        if (mode == PrivMode.ROOT || mode == PrivMode.TEMP) {
            try {
                val now = System.currentTimeMillis() / 1000
                val cmd = "for d in /data/app/vmdl*.tmp; do [ -d \"\$d\" ] || continue; " +
                        "m=\$(stat -c %Y \"\$d\" 2>/dev/null || echo 0); " +
                        "[ \$(( $now - m )) -ge $SESSION_MIN_AGE_SEC ] || continue; " +
                        "k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1); echo \"\${k:-0}|\$d\"; done; true"
                val r = exec.exec(cmd, 20_000)
                for (line in r.stdout.lineSequence()) {
                    val i = line.indexOf('|')
                    if (i <= 0) continue
                    val kb = line.substring(0, i).trim().toLongOrNull() ?: 0L
                    val path = line.substring(i + 1).trim()
                    if (Regex("^/data/app/vmdl[0-9]+\\.tmp$").matches(path)) {
                        items.add(Item(path, kb * 1024L, "", 0L, 0L, true))
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return Result(items)
    }

    /** 重新检测并删除所有重复副本，成功返回 true */
    fun clean(ctx: Context, pm: PrivilegeManager): Boolean {
        val res = try { scan(ctx, pm) } catch (_: Throwable) { Result(emptyList()) }
        if (res.items.isEmpty()) return true
        val sb = StringBuilder()
        for (it in res.items) {
            if (it.isSession) {
                if (!Regex("^/data/app/vmdl[0-9]+\\.tmp$").matches(it.path)) continue
                sb.append("rm -rf ").append(shQuote(it.path)).append(" 2>/dev/null\n")
            } else {
                if (!isAllowedApkPath(it.path)) continue
                sb.append("rm -f ").append(shQuote(it.path)).append(" 2>/dev/null\n")
            }
        }
        sb.append("true\n")
        return try { pm.executor.exec(sb.toString(), 60_000).ok } catch (_: Throwable) { false }
    }

    /** 只允许清理这些位置：/sdcard/Documents 与 /sdcard/Desktop 子目录、/sdcard 顶层 .apk（不含 Download） */
    private fun isAllowedApkPath(path: String): Boolean {
        if (!path.endsWith(".apk", ignoreCase = true)) return false
        if (path.contains("/../") || path.endsWith("/..")) return false
        if (path.startsWith("/sdcard/Documents/") || path.startsWith("/sdcard/Desktop/")) return true
        return Regex("^/sdcard/[^/]+\\.apk$", RegexOption.IGNORE_CASE).matches(path)
    }

    private fun pkgFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun versionCodeOf(pi: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else pi.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signerDigest(pi: PackageInfo): String {
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = pi.signingInfo
            if (si == null) null else if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            pi.signatures
        }
        if (sigs.isNullOrEmpty()) return ""
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { s ->
            md.digest(s.toByteArray()).joinToString("") { b -> "%02x".format(b) }
        }.sorted().joinToString(",")
    }

    private fun installedMeta(ctx: Context, pkg: String): InstalledMeta? = try {
        val pi = ctx.packageManager.getPackageInfo(pkg, pkgFlags())
        InstalledMeta(versionCodeOf(pi), signerDigest(pi))
    } catch (_: Throwable) {
        null
    }

    private fun archiveMeta(
        ctx: Context,
        exec: com.deepclean.app.core.ShellExecutor,
        path: String,
        size: Long,
        stageDir: File,
        idx: Int
    ): ArchiveMeta? {
        val key = "$path|$size"
        archiveCache[key]?.let { return it }
        val probe = File(stageDir, "p$idx.apk")
        val qSrc = shQuote(path)
        val qDst = shQuote(probe.absolutePath)
        // 先试 cp，失败用 cat 重定向（部分 Root/Shell 环境 cp 受 SELinux 限制）
        val cp = "rm -f $qDst; (cp $qSrc $qDst 2>/dev/null || cat $qSrc > $qDst 2>/dev/null) && chmod 644 $qDst 2>/dev/null; [ -s $qDst ] && echo OK || echo FAIL"
        val r = exec.exec(cp, 60_000)
        if (!r.stdout.contains("OK")) return null
        return try {
            val pi = ctx.packageManager.getPackageArchiveInfo(probe.absolutePath, pkgFlags()) ?: return null
            val pkg = pi.packageName ?: return null
            val sig = signerDigest(pi)
            if (sig.isEmpty()) return null
            val meta = ArchiveMeta(pkg, versionCodeOf(pi), sig)
            if (archiveCache.size > 400) archiveCache.clear()
            archiveCache[key] = meta
            meta
        } catch (_: Throwable) {
            null
        }
    }
}
