package com.deepclean.app.update

import com.deepclean.app.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * GitHub 自动更新：
 *   1) GET https://api.github.com/repos/<GITHUB_REPO>/releases/latest
 *   2) 比较 tag_name（如 v1.2.0）与当前 VERSION_NAME
 *   3) 找到 .apk 附件，下载后调起系统安装器
 * 全程只用系统 HttpURLConnection + org.json，不引入任何第三方库。
 */
object UpdateManager {

    data class ReleaseInfo(
        val version: String,
        val tag: String,
        val notes: String,
        val apkUrl: String,
        val sizeBytes: Long,
        val htmlUrl: String
    )

    private const val API_LATEST = "https://api.github.com/repos/%s/releases/latest"

    /** 返回 (新版本信息, 错误信息)；已是最新时两者都为 null */
    fun checkLatest(): Pair<ReleaseInfo?, String?> {
        val repo = BuildConfig.GITHUB_REPO
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(String.format(API_LATEST, repo)).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "DeepClean/" + BuildConfig.VERSION_NAME)
            }
            val code = conn.responseCode
            if (code != 200) {
                return null to when (code) {
                    404 -> "暂无 Release（仓库 $repo）"
                    403 -> "GitHub API 访问受限（403，可能触发限流）"
                    else -> "检查更新失败（HTTP $code）"
                }
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val jo = JSONObject(body)
            val tag = jo.optString("tag_name", "").trim()
            val ver = tag.removePrefix("v").removePrefix("V")
            if (ver.isBlank() || !isNewer(ver, BuildConfig.VERSION_NAME)) return null to null
            var apkUrl = ""
            var size = 0L
            val assets = jo.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name", "")
                    if (name.lowercase().endsWith(".apk")) {
                        apkUrl = a.optString("browser_download_url", "")
                        size = a.optLong("size", 0L)
                        break
                    }
                }
            }
            if (apkUrl.isBlank()) return null to "新版本 $tag 未找到 APK 附件"
            return ReleaseInfo(ver, tag, jo.optString("body", ""), apkUrl, size, jo.optString("html_url", "")) to null
        } catch (t: Throwable) {
            return null to ("无法连接 GitHub：${t.message ?: t.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = parseVer(candidate)
        val b = parseVer(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parseVer(v: String): List<Int> =
        v.substringBefore('-').split('.').mapNotNull { it.trim().toIntOrNull() }

    /** 下载到 dest，成功返回 null，失败返回原因 */
    fun download(apkUrl: String, dest: File, onProgress: (Int) -> Unit): String? {
        var last: HttpURLConnection? = null
        try {
            dest.parentFile?.mkdirs()
            if (dest.exists()) dest.delete()
            var conn: HttpURLConnection = open(apkUrl)
            last = conn
            var code = conn.responseCode
            var redirects = 0
            while (code in 301..308 && redirects < 6) {
                val loc = conn.getHeaderField("Location") ?: break
                conn.disconnect()
                conn = open(URL(loc).toString())
                last = conn
                code = conn.responseCode
                redirects++
            }
            if (code != 200) return "下载失败（HTTP $code）"
            val total = conn.contentLengthLong
            conn.inputStream.use { ins ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (p != lastPct) {
                                lastPct = p
                                onProgress(p)
                            }
                        }
                    }
                }
            }
            return if (dest.length() > 100_000L) null else "下载文件异常（${dest.length()} 字节）"
        } catch (t: Throwable) {
            return "下载失败：${t.message ?: t.javaClass.simpleName}"
        } finally {
            last?.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "DeepClean/" + BuildConfig.VERSION_NAME)
            setRequestProperty("Accept", "application/octet-stream")
        }
}
