package com.deepclean.app.engine

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager

/** 应用清单条目（来自 root/shell 的 pm 查询，或普通模式下的 PackageManager 兜底） */
data class AppEntry(
    val pkg: String,
    val uid: Int,
    val label: String,
    val isSystem: Boolean,
    val source: String
)

/**
 * 应用列表查询。
 *
 * Root / 临时 Root / Shizuku 模式下，应用清单一律通过提权 shell 执行
 *   `pm list packages -U --user 0`（含 uid）与 `pm list packages -s --user 0`（系统应用标记）
 * 获取，不再依赖系统 PackageManager.getInstalledApplications —— 后者受包可见性、被停用/隐藏
 * 等限制，容易漏掉应用。PackageManager 只在需要读取应用名称（label）时按需查询，查不到则回退包名。
 * 普通模式没有 shell 权限时才回退到 PackageManager。
 */
object AppList {

    private val PKG_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*$")

    fun load(ctx: Context, pm: PrivilegeManager): List<AppEntry> {
        val mode = pm.activeMode
        val elevated = mode == PrivMode.ROOT || mode == PrivMode.TEMP || mode == PrivMode.SHIZUKU
        if (elevated) {
            val viaShell = try { queryViaShell(ctx, pm) } catch (_: Throwable) { emptyList() }
            if (viaShell.isNotEmpty()) return viaShell
        }
        return fromPackageManager(ctx)
    }

    fun fromPackageManager(ctx: Context): List<AppEntry> {
        val pkgMgr = ctx.packageManager
        return try {
            pkgMgr.getInstalledApplications(0).map { ai ->
                val label = try { ai.loadLabel(pkgMgr).toString() } catch (_: Throwable) { ai.packageName }
                AppEntry(
                    pkg = ai.packageName,
                    uid = ai.uid,
                    label = label.ifBlank { ai.packageName },
                    isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    source = "pm"
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun queryViaShell(ctx: Context, pm: PrivilegeManager): List<AppEntry> {
        val exec = pm.executor
        var out = exec.exec(
            "echo @@ALL; pm list packages -U --user 0 2>/dev/null; echo @@SYS; pm list packages -s --user 0 2>/dev/null",
            30_000
        ).stdout
        var withUid = true
        if (!parseAll(out).isNotEmpty()) {
            // 个别老 ROM 不支持 -U：退回不带 uid 的清单，uid 再从 PackageManager 补
            withUid = false
            out = exec.exec(
                "echo @@ALL; pm list packages --user 0 2>/dev/null; echo @@SYS; pm list packages -s --user 0 2>/dev/null",
                30_000
            ).stdout
        }
        if (!out.contains("@@ALL")) return emptyList()
        val allPart = out.substringAfter("@@ALL").substringBefore("@@SYS")
        val sysPart = out.substringAfter("@@SYS", "")
        val sysSet = HashSet<String>()
        for (line in sysPart.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("package:")) sysSet.add(t.removePrefix("package:").trim())
        }
        val pkgMgr = ctx.packageManager
        val result = LinkedHashMap<String, AppEntry>()
        for (line in allPart.lineSequence()) {
            val t = line.trim()
            if (!t.startsWith("package:")) continue
            val body = t.removePrefix("package:").trim()
            val pkg = body.substringBefore(' ').trim()
            if (!PKG_NAME.matches(pkg)) continue
            val uid = if (withUid) {
                Regex("uid:(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            } else -1
            val finalUid = if (uid >= 0) uid else uidFromPm(pkgMgr, pkg)
            result[pkg] = AppEntry(
                pkg = pkg,
                uid = finalUid,
                label = labelOf(pkgMgr, pkg),
                isSystem = sysSet.contains(pkg),
                source = "root_pm"
            )
        }
        return result.values.toList()
    }

    private fun parseAll(out: String): List<String> {
        val allPart = out.substringAfter("@@ALL", "").substringBefore("@@SYS")
        return allPart.lines().filter { it.trim().startsWith("package:") }
    }

    private fun uidFromPm(pkgMgr: PackageManager, pkg: String): Int = try {
        pkgMgr.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).uid
    } catch (_: Throwable) {
        -1
    }

    private fun labelOf(pkgMgr: PackageManager, pkg: String): String = try {
        val ai = pkgMgr.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        pkgMgr.getApplicationLabel(ai).toString().ifBlank { pkg }
    } catch (_: Throwable) {
        pkg
    }
}
