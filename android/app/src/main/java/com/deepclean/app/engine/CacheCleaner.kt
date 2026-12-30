package com.deepclean.app.engine

import android.content.Context
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.isSafePackage
import com.deepclean.app.model.CleanOutcome
import java.io.File

/**
 * 应用缓存清理。
 *
 * 安全边界（硬性）：
 *  - Root：只删除 /data/user/0/<pkg>/cache、/data/user_de/0/<pkg>/cache、
 *          /data/media/0/Android/data/<pkg>/cache 三个 cache 目录的「内容」，
 *          可选追加 code_cache；绝不碰 shared_prefs / databases / files / no_backup 等任何数据目录。
 *  - Shizuku（shell）：Android 9+ 起 shell 没有 INTERNAL_DELETE_CACHE_FILES，
 *          无法按应用删内部缓存；改用系统接口 `pm trim-caches`（CLEAR_APP_CACHE）
 *          统一清理全部应用缓存，再逐个删除 /sdcard/Android/data/<pkg>/cache。
 *          全程不使用 `pm clear`（老系统上 --cache-only 会被忽略，可能清空应用数据）。
 *  - 普通模式：只清理本应用自己的缓存目录。
 */
class CacheCleaner(private val ctx: Context) {

    /**
     * Root 模式：按勾选逐应用清理 cache 目录内容
     * @param deep 深度模式：额外清理 WebView / 浏览器缓存子目录（Cache、Code Cache、GPUCache 等，不碰 Cookies / Local Storage / IndexedDB）
     */
    fun cleanSelectedRoot(
        pm: PrivilegeManager,
        packages: List<String>,
        includeCodeCache: Boolean,
        deep: Boolean = false
    ): CleanOutcome {
        val safe = packages.filter { isSafePackage(it) }
        if (safe.isEmpty()) return CleanOutcome(0, 0, 0, "没有选中任何应用")
        var freedKb = 0L
        var failed = 0
        val errs = ArrayList<String>()
        for (chunk in safe.chunked(40)) {
            val sb = StringBuilder()
            sb.append("TOTAL=0\n")
            for (p in chunk) {
                sb.append("for d in \"/data/user/0/$p/cache\" \"/data/user_de/0/$p/cache\" \"/data/media/0/Android/data/$p/cache\"")
                if (includeCodeCache) sb.append(" \"/data/user/0/$p/code_cache\" \"/data/user_de/0/$p/code_cache\"")
                sb.append("; do\n")
                sb.append("  if [ -d \"\$d\" ]; then\n")
                sb.append("    k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1)\n")
                sb.append("    if [ -n \"\$k\" ]; then TOTAL=\$((TOTAL + k)); fi\n")
                sb.append("    rm -rf \"\$d\"/* \"\$d\"/.[!.]* \"\$d\"/..?* 2>/dev/null\n")
                sb.append("  fi\n")
                sb.append("done\n")
                if (deep) {
                    // 只删浏览器/WebView 的缓存类子目录；Cookies、Login Data、Local Storage、IndexedDB、Network 等一律不碰
                    sb.append("for w in \"/data/user/0/$p/app_webview\" \"/data/user_de/0/$p/app_webview\" \"/data/user/0/$p/app_chrome\" \"/data/user_de/0/$p/app_chrome\"; do\n")
                    sb.append("  if [ -d \"\$w\" ]; then find \"\$w\" -maxdepth 5 -type d \\( -name Cache -o -name 'Code Cache' -o -name GPUCache -o -name DawnCache -o -name DawnGraphiteCache -o -name DawnWebGPUCache -o -name CacheStorage -o -name ScriptCache -o -name 'HTTP Cache' \\) -prune -exec rm -rf {} + 2>/dev/null; fi\n")
                    sb.append("done\n")
                }
            }
            sb.append("echo \"TOTAL_KB=\$TOTAL\"\n")
            val r = pm.executor.exec(sb.toString(), 120_000)
            val kb = Regex("TOTAL_KB=(\\d+)").find(r.stdout)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            freedKb += kb
            if (!r.ok) {
                failed++
                if (r.stderr.isNotBlank()) errs.add(r.stderr.trim().take(160))
            }
        }
        return CleanOutcome(freedKb * 1024L, safe.size, failed, errs.joinToString("；"))
    }

    /**
     * Shizuku 模式：系统接口统一清理全部应用缓存 + 逐个清理外部 cache 目录。
     * @return 释放量（外部缓存精确统计 + 内部缓存由调用方重新扫描取差值）
     */
    fun cleanAllShizuku(pm: PrivilegeManager, packages: List<String>): CleanOutcome {
        val exec = pm.executor
        // 1) 系统接口：等价于系统设置里「清除全部缓存」，需要 CLEAR_APP_CACHE（shell 拥有）
        val trim = exec.exec("pm trim-caches 9999999999999", 90_000)
        val trimErr = trim.stderr.trim()
        val trimOk = trim.ok && !trimErr.contains("Exception", true) && !trimErr.contains("Error", true) &&
                !trimErr.contains("Permission Denial", true)

        // 2) 外部缓存目录（/sdcard/Android/data/<pkg>/cache），shell 可直接删除
        var freedKb = 0L
        val safe = packages.filter { isSafePackage(it) }
        for (chunk in safe.chunked(60)) {
            val sb = StringBuilder()
            sb.append("T=0\n")
            for (p in chunk) {
                sb.append("d=\"/sdcard/Android/data/$p/cache\"; if [ -d \"\$d\" ]; then k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1); if [ -n \"\$k\" ]; then T=\$((T + k)); fi; rm -rf \"\$d\"/* \"\$d\"/.[!.]* \"\$d\"/..?* 2>/dev/null; fi\n")
            }
            sb.append("echo \"T_KB=\$T\"\n")
            val r = exec.exec(sb.toString(), 90_000)
            freedKb += (Regex("T_KB=(\\d+)").find(r.stdout)?.groupValues?.get(1)?.toLongOrNull() ?: 0L)
        }
        val msg = when {
            trimOk -> ""
            trimErr.isNotBlank() -> "系统清理接口受限：${trimErr.take(120)}"
            else -> "系统清理接口受限"
        }
        return CleanOutcome(freedKb * 1024L, if (trimOk) 1 else 0, if (trimOk) 0 else 1, msg)
    }

    /** 普通模式：仅清理本应用缓存 */
    fun cleanOwn(pm: PrivilegeManager): Long {
        var freed = 0L
        val dirs = listOfNotNull(ctx.cacheDir, ctx.externalCacheDir, ctx.codeCacheDir)
        for (dir in dirs) {
            val children = dir.listFiles() ?: continue
            for (f in children) {
                freed += sizeOf(f)
                try { f.deleteRecursively() } catch (_: Throwable) { }
            }
        }
        return freed
    }

    private fun sizeOf(f: File): Long {
        if (f.isFile) return f.length()
        var s = 0L
        f.listFiles()?.forEach { s += sizeOf(it) }
        return s
    }
}
