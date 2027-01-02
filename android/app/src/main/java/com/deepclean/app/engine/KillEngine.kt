package com.deepclean.app.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.isSafePackage

/**
 * 「杀后台」独立引擎（与深度清理完全解耦）：
 *  - 应用清单来自提权 shell 的 pm 查询（[AppList]），不依赖系统自带的应用列表；
 *  - 运行中的进程通过 `ps -A -o PID,RSS,NAME` 读取（无权限时回退系统 ps 列格式解析）；
 *  - 只处理「非系统、非白名单、非本应用、且当前确实有进程在跑」的第三方应用；
 *  - 结束方式为 `am force-stop`：只结束进程，不清除任何数据（登录态、聊天记录、缓存均不受影响）；
 *  - 微信 / QQ / TIM / 企业微信 / 钉钉 / 飞书、桌面、默认输入法永远保留。
 */
class KillEngine(private val ctx: Context) {

    private val boost = BoostEngine()

    data class BgApp(
        val pkg: String,
        val label: String,
        val pid: Int,
        val memKb: Long,
        val procCount: Int
    )

    data class Snapshot(val apps: List<BgApp>, val totalMemKb: Long)

    companion object {
        /** 永不结束：通讯/办公应用（避免漏消息） */
        private val KEEP = setOf(
            "com.tencent.mm", "com.tencent.mobileqq", "com.tencent.tim", "com.tencent.qqlite",
            "com.tencent.wework", "com.alibaba.android.rimet", "com.ss.android.lark"
        )
    }

    /** 保护名单：微信/QQ/企业通讯 + 桌面 + 默认输入法 + 本应用 */
    fun protectedPackages(pm: PrivilegeManager): Set<String> {
        val keep = HashSet<String>(KEEP)
        keep.add(ctx.packageName)
        try {
            val r = pm.executor.exec(
                "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1; " +
                        "settings get secure default_input_method 2>/dev/null",
                8_000
            )
            for (raw in r.stdout.lines()) {
                val l = raw.trim()
                if (l.isEmpty()) continue
                val head = l.substringBefore('/').trim()
                if (head.contains('.') && isSafePackage(head)) keep.add(head)
            }
        } catch (_: Throwable) {
        }
        // 兜底：shell 没查到桌面时用系统接口补全（只用于保护名单，不用于应用列表）
        if (keep.size <= KEEP.size + 1) {
            try {
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                ctx.packageManager.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY).forEach {
                    keep.add(it.activityInfo.packageName)
                }
            } catch (_: Throwable) {
            }
            try {
                val ime = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                if (!ime.isNullOrBlank()) {
                    val p = ime.substringBefore('/')
                    if (isSafePackage(p)) keep.add(p)
                }
            } catch (_: Throwable) {
            }
        }
        return keep
    }

    /** 当前在后台运行的第三方应用（按占用内存从大到小） */
    fun backgroundThirdParty(pm: PrivilegeManager): Snapshot {
        val all = AppList.load(ctx, pm)
        val keep = protectedPackages(pm)
        val candidates = HashMap<String, AppEntry>()
        for (a in all) {
            if (a.isSystem) continue
            if (a.pkg == ctx.packageName) continue
            if (a.pkg in keep) continue
            if (!isSafePackage(a.pkg)) continue
            candidates[a.pkg] = a
        }
        if (candidates.isEmpty()) return Snapshot(emptyList(), 0L)
        val agg = HashMap<String, BgApp>()
        for (p in readProcesses(pm)) {
            val base = p.third.substringBefore(':')
            val entry = candidates[base] ?: continue
            val old = agg[base]
            if (old == null) {
                agg[base] = BgApp(entry.pkg, entry.label, p.first, p.second, 1)
            } else {
                agg[base] = old.copy(pid = minOf(old.pid, p.first), memKb = old.memKb + p.second, procCount = old.procCount + 1)
            }
        }
        val apps = agg.values.sortedByDescending { it.memKb }
        return Snapshot(apps, apps.sumOf { it.memKb })
    }

    /** 结束选中的应用：只 force-stop，不清数据；返回 (结束数量, 可用内存增量 KB) */
    fun kill(pm: PrivilegeManager, pkgs: List<String>): Pair<Int, Long> {
        val safe = pkgs.filter { isSafePackage(it) }.distinct()
        if (safe.isEmpty()) return 0 to 0L
        val before = boost.readMem().availKb
        for (chunk in safe.chunked(60)) {
            val sb = StringBuilder()
            for (p in chunk) sb.append("am force-stop ").append(p).append(" 2>/dev/null; ")
            sb.append("true\n")
            pm.executor.exec(sb.toString(), 40_000)
        }
        try { Thread.sleep(500) } catch (_: InterruptedException) { }
        val after = boost.readMem().availKb
        return safe.size to (after - before).coerceAtLeast(0L)
    }

    /** 系统级温和清理：am kill-all，仅结束系统标记为可回收的缓存进程 */
    fun killCached(pm: PrivilegeManager): Pair<Boolean, Long> = boost.killBackground(pm)

    /** 读取进程列表：(pid, rssKb, 进程名) */
    private fun readProcesses(pm: PrivilegeManager): List<Triple<Int, Long, String>> {
        val exec = pm.executor
        val out = ArrayList<Triple<Int, Long, String>>()
        try {
            val r = exec.exec("ps -A -o PID,RSS,NAME 2>/dev/null", 12_000)
            for (line in r.stdout.lineSequence()) {
                val t = line.trim().split(Regex("\\s+"))
                if (t.size >= 3) {
                    val pid = t[0].toIntOrNull() ?: continue
                    val rss = t[1].toLongOrNull() ?: 0L
                    val name = t.subList(2, t.size).joinToString(" ")
                    out.add(Triple(pid, rss, name))
                }
            }
        } catch (_: Throwable) {
        }
        if (out.isEmpty()) {
            // 兜底：ps -A 默认列 USER PID PPID VSZ RSS WCHAN ADDR S NAME
            try {
                val r2 = exec.exec("ps -A 2>/dev/null", 12_000)
                for (line in r2.stdout.lineSequence()) {
                    val t = line.trim().split(Regex("\\s+"))
                    if (t.size >= 9) {
                        val pid = t[1].toIntOrNull() ?: continue
                        val rss = t[4].toLongOrNull() ?: 0L
                        val name = t.last()
                        out.add(Triple(pid, rss, name))
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return out
    }
}
