package com.deepclean.app.engine

import android.os.Environment
import android.os.StatFs
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import java.io.File

/** 加速相关：内存信息、日志缓冲、页缓存、FSTRIM（后台进程清理见 KillEngine，独立成「杀后台」功能） */
class BoostEngine {

    data class Mem(val totalKb: Long, val availKb: Long, val swapTotalKb: Long, val swapFreeKb: Long)

    data class Storage(val totalBytes: Long, val freeBytes: Long)

    fun readMem(): Mem {
        var total = 0L
        var avail = 0L
        var swapTotal = 0L
        var swapFree = 0L
        try {
            File("/proc/meminfo").readLines().forEach { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val v = parts[1].toLongOrNull() ?: return@forEach
                    when (parts[0]) {
                        "MemTotal:" -> total = v
                        "MemAvailable:" -> avail = v
                        "SwapTotal:" -> swapTotal = v
                        "SwapFree:" -> swapFree = v
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return Mem(total, avail, swapTotal, swapFree)
    }

    fun readStorage(): Storage {
        return try {
            val sf = StatFs(Environment.getDataDirectory().absolutePath)
            Storage(sf.totalBytes, sf.availableBytes)
        } catch (_: Throwable) {
            Storage(0L, 0L)
        }
    }

    /** am kill-all：结束所有可回收的后台（cached）进程，系统关键进程不会被杀（「杀后台」轻度清理） */
    fun killBackground(pm: PrivilegeManager): Pair<Boolean, Long> {
        val before = readMem().availKb
        val r = pm.executor.exec("am kill-all", 15_000)
        try { Thread.sleep(600) } catch (_: InterruptedException) { }
        val after = readMem().availKb
        val ok = r.ok || r.stderr.isBlank()
        return ok to (after - before).coerceAtLeast(0L)
    }

    /** 清空 logcat 全部缓冲区（main/system/crash/events/kernel） */
    fun clearLogcat(pm: PrivilegeManager): Boolean {
        val r = pm.executor.exec("logcat -b all -c", 10_000)
        return r.ok || r.stderr.isBlank()
    }

    /** 丢弃内核页缓存（仅 Root；先 sync 保证不丢数据） */
    fun dropCaches(pm: PrivilegeManager): Boolean {
        if (pm.activeMode != PrivMode.ROOT && pm.activeMode != PrivMode.TEMP) return false
        val r = pm.executor.exec("sync; echo 3 > /proc/sys/vm/drop_caches", 20_000)
        return r.ok && r.stderr.isBlank()
    }

    /** 文件系统 TRIM：先试 sm fstrim（shell 可用的系统入口），失败再试 fstrim -av */
    fun fstrim(pm: PrivilegeManager): String {
        val r = pm.executor.exec("sm fstrim 2>&1", 90_000)
        val out = (r.stdout + "\n" + r.stderr).trim()
        val bad = listOf("Exception", "Error", "Unknown", "Permission", "denied", "not found")
        if (r.ok && out.isNotEmpty() && bad.none { out.contains(it, true) }) return "完成"
        val r2 = pm.executor.exec("fstrim -av 2>&1", 90_000)
        val out2 = (r2.stdout + "\n" + r2.stderr).trim()
        return if (r2.ok && out2.isNotEmpty() && bad.none { out2.contains(it, true) }) "完成"
        else out2.ifBlank { out }.take(120).ifBlank { "失败" }
    }
}
