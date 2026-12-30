package com.deepclean.app.engine

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.storage.StorageManager
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.ShellExecutor
import com.deepclean.app.model.AppCacheInfo

/**
 * 扫描各应用「可清理缓存」大小。
 *
 * 口径说明（修复「清理后重扫仍是旧数据」的问题）：
 *  - Root 模式：用 du 只统计我们真正会清理的 cache 目录（可选 code_cache）里「非空」内容大小，
 *    空目录的 4~8 KB 目录块开销不计入 —— 清理后重扫即为 0，不再出现清不掉的残留数字。
 *  - Shizuku 模式：只能走 StorageStatsManager（把目录块开销与 code_cache 都算进 cacheBytes），
 *    因此过滤掉 < 128 KB 的微小残留（系统应用每项 24~48 KB 基本都是空目录块开销）；
 *    清理后剩余的大额项（如正在运行的应用立即重建的缓存）会如实显示。
 *  - 本应用自身不列入「可清理」列表（运行中无法有效清自己，且清完也会立刻重建）。
 *  - 普通模式不扫描其他应用（列出来也清不了，避免误导）。
 */
class AppCacheScanner(private val ctx: Context) {

    enum class Source { STATS, ROOT_DU, EXTERNAL_DU, UNAVAILABLE }

    data class Result(
        val apps: List<AppCacheInfo>,
        val totalCache: Long,
        val source: Source,
        val usageAccess: Boolean
    )

    companion object {
        /** 小于该值的缓存视为目录块开销/可忽略残留，不列入可清理列表 */
        const val MIN_LIST_BYTES = 128L * 1024L
    }

    fun scan(
        pm: PrivilegeManager,
        includeCodeCache: Boolean = false,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Result {
        val mode = pm.activeMode
        val exec = pm.executor
        val pkgMgr = ctx.packageManager
        val installed: List<ApplicationInfo> = try {
            pkgMgr.getInstalledApplications(0)
        } catch (_: Throwable) {
            emptyList()
        }
        if (mode == PrivMode.NONE || installed.isEmpty()) {
            return Result(emptyList(), 0L, Source.UNAVAILABLE, pm.hasUsageAccess())
        }
        val own = ctx.packageName

        if (!pm.hasUsageAccess() && pm.isElevated) {
            try { pm.ensureUsageAccess() } catch (_: Throwable) { }
        }
        val hasUsage = pm.hasUsageAccess()

        // 1) Root / 临时 Root：直接 du 统计「真正会清理的目录」的非空内容
        if (mode == PrivMode.ROOT || mode == PrivMode.TEMP) {
            val map = duByPackage(exec, installed.map { it.packageName }, rootDirs = true, includeCodeCache = includeCodeCache)
            val list = ArrayList<AppCacheInfo>()
            for (ai in installed) {
                if (ai.packageName == own) continue
                val bytes = (map[ai.packageName] ?: 0L) * 1024L
                if (bytes >= MIN_LIST_BYTES) {
                    list.add(
                        AppCacheInfo(
                            ai.packageName, labelOf(pkgMgr, ai), ai.uid, bytes, 0L,
                            (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0, "root_du"
                        )
                    )
                }
            }
            list.sortByDescending { it.cacheBytes }
            return Result(list, list.sumOf { it.cacheBytes }, Source.ROOT_DU, hasUsage)
        }

        // 2) Shizuku + 使用情况访问：StorageStatsManager（只取 >= 128KB 的项）
        if (hasUsage) {
            val ssm = ctx.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
            if (ssm != null) {
                val list = ArrayList<AppCacheInfo>()
                var i = 0
                for (ai in installed) {
                    i++
                    if (i % 10 == 0) onProgress?.invoke(i, installed.size)
                    if (ai.packageName == own) continue
                    try {
                        val st = ssm.queryStatsForUid(StorageManager.UUID_DEFAULT, ai.uid)
                        val cache = st.cacheBytes
                        if (cache >= MIN_LIST_BYTES) {
                            list.add(
                                AppCacheInfo(
                                    ai.packageName, labelOf(pkgMgr, ai), ai.uid, cache, st.dataBytes,
                                    (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0, "stats"
                                )
                            )
                        }
                    } catch (_: Throwable) {
                    }
                }
                list.sortByDescending { it.cacheBytes }
                return Result(list, list.sumOf { it.cacheBytes }, Source.STATS, true)
            }
        }

        // 3) Shizuku 无使用情况权限：只能量到外部缓存
        if (mode == PrivMode.SHIZUKU) {
            val map = duByPackage(exec, installed.map { it.packageName }, rootDirs = false, includeCodeCache = false)
            val list = ArrayList<AppCacheInfo>()
            for (ai in installed) {
                if (ai.packageName == own) continue
                val bytes = (map[ai.packageName] ?: 0L) * 1024L
                if (bytes >= MIN_LIST_BYTES) {
                    list.add(
                        AppCacheInfo(
                            ai.packageName, labelOf(pkgMgr, ai), ai.uid, bytes, 0L,
                            (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0, "ext_du"
                        )
                    )
                }
            }
            list.sortByDescending { it.cacheBytes }
            return Result(list, list.sumOf { it.cacheBytes }, Source.EXTERNAL_DU, false)
        }

        return Result(emptyList(), 0L, Source.UNAVAILABLE, hasUsage)
    }

    private fun labelOf(pkgMgr: PackageManager, ai: ApplicationInfo): String = try {
        ai.loadLabel(pkgMgr).toString()
    } catch (_: Throwable) {
        ai.packageName
    }

    private fun duByPackage(
        exec: ShellExecutor,
        pkgs: List<String>,
        rootDirs: Boolean,
        includeCodeCache: Boolean
    ): Map<String, Long> {
        val out = HashMap<String, Long>()
        for (chunk in pkgs.chunked(40)) {
            val sb = StringBuilder()
            sb.append("for p in ").append(chunk.joinToString(" ")).append("; do\n")
            sb.append("  a=0\n")
            if (rootDirs) {
                sb.append("  for d in \"/data/user/0/\$p/cache\" \"/data/user_de/0/\$p/cache\" \"/data/media/0/Android/data/\$p/cache\"")
                if (includeCodeCache) sb.append(" \"/data/user/0/\$p/code_cache\" \"/data/user_de/0/\$p/code_cache\"")
                sb.append("; do\n")
            } else {
                sb.append("  for d in \"/sdcard/Android/data/\$p/cache\"; do\n")
            }
            sb.append("    if [ -d \"\$d\" ]; then\n")
            sb.append("      n=\$(ls -A \"\$d\" 2>/dev/null | wc -l | tr -d ' ')\n")
            sb.append("      if [ \"\$n\" != \"0\" ]; then\n")
            sb.append("        k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1)\n")
            sb.append("        if [ -n \"\$k\" ]; then a=\$((a + k)); fi\n")
            sb.append("      fi\n")
            sb.append("    fi\n")
            sb.append("  done\n")
            sb.append("  echo \"\$p \$a\"\n")
            sb.append("done\n")
            val r = exec.exec(sb.toString(), 60_000)
            for (line in r.stdout.lineSequence()) {
                val t = line.trim().split(Regex("\\s+"))
                if (t.size >= 2) {
                    val kb = t[1].toLongOrNull() ?: 0L
                    if (kb > 0) out[t[0]] = kb
                }
            }
        }
        return out
    }
}
