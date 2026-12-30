package com.deepclean.app.core

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * 一条提权载荷的描述（来自 payload.json，字段语义与参考实现一致）：
 *  - kernel / kernels：完整内核 release（支持数组）
 *  - model / models：机型别名（Build.MODEL / DEVICE / PRODUCT / 厂商+型号，contains 子串匹配，忽略大小写）
 *  - systemVersion / systemVersions：系统版本（Build.DISPLAY 原文 / 其中数字片段 / Android 版本，contains 子串匹配）
 *  - env / args：额外环境变量 / 传给入口的参数
 *  - entry：入口文件，默认 run.sh
 */
data class PayloadDesc(
    val id: String,
    val chain: String,
    val name: String,
    val entry: String,
    val kernels: List<String>,
    val models: List<String>,
    val systemVersions: List<String>,
    val env: Map<String, String>,
    val args: List<String>,
    val dir: File,
    val source: String = "已导入"
)

/**
 * 提权载荷仓库。
 *
 * 应用本身**不内置**任何内核漏洞利用代码；只提供与参考实现一致的编排框架。
 * 用户可通过「导入提权载荷」选择一个 APK 或 zip（例如 奶蛙提权 APK / 自备载荷包），
 * 应用仅提取其中的 assets/payloads 与 assets/cve99490、assets/cve99491、assets/ic_timer
 * 到自己的私有目录 filesDir/payloads，之后由「自动获取临时 Root」
 * 按当前设备内核 / 机型 / 系统版本自动匹配并逐个尝试。
 */
object PayloadStore {

    private const val MAX_TOTAL_BYTES = 160L * 1024 * 1024
    private const val MAX_FILES = 4000

    data class ImportResult(
        val ok: Boolean,
        val payloads: Int,
        val files: Int,
        val companions: Int,
        val skipped: Int,
        val bytes: Long,
        val message: String
    )

    fun rootDir(ctx: Context): File = File(ctx.filesDir, "payloads").apply { mkdirs() }

    private fun isSafeName(name: String): Boolean {
        if (name.isEmpty()) return false
        if (name.startsWith("/") || name.contains("\\")) return false
        val parts = name.split("/")
        if (parts.any { it == ".." || it == "." || it.isEmpty() }) return false
        return true
    }

    /** 从用户选择的 APK / zip 里提取载荷目录到私有存储 */
    fun importFromUri(ctx: Context, uri: Uri): ImportResult {
        val root = rootDir(ctx)
        val rootCanon = root.canonicalPath + File.separator
        var files = 0
        var companions = 0
        var skipped = 0
        var bytes = 0L
        var payloadJson = 0
        var aborted: String? = null
        try {
            val ins = ctx.contentResolver.openInputStream(uri)
                ?: return ImportResult(false, 0, 0, 0, 0, 0, "无法读取所选文件")
            ZipInputStream(BufferedInputStream(ins, 64 * 1024)).use { zis ->
                while (true) {
                    val e = zis.nextEntry ?: break
                    if (e.isDirectory) continue
                    var name = e.name.replace('\\', '/')
                    while (name.startsWith("./")) name = name.removePrefix("./")
                    if (name.startsWith("assets/")) name = name.removePrefix("assets/")
                    val kind: String
                    val rel: String
                    when {
                        name.startsWith("payloads/") -> {
                            kind = "payload"
                            rel = name.removePrefix("payloads/")
                        }
                        name.startsWith("cve99490/") || name.startsWith("cve99491/") || name.startsWith("ic_timer/") -> {
                            kind = "companion"
                            rel = name
                        }
                        else -> {
                            skipped++
                            continue
                        }
                    }
                    if (rel == "README.md" || rel == "payloads/README.md" || !isSafeName(rel)) {
                        skipped++
                        continue
                    }
                    if (files >= MAX_FILES || bytes > MAX_TOTAL_BYTES) {
                        aborted = "载荷包过大（已超过 160MB / 4000 文件限制），已停止导入"
                        break
                    }
                    val out = File(root, rel)
                    if (!out.canonicalPath.startsWith(rootCanon)) {
                        skipped++
                        continue
                    }
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { fos -> zis.copyTo(fos) }
                    bytes += out.length()
                    files++
                    if (kind == "companion") companions++
                    if (out.name == "payload.json") payloadJson++
                }
            }
        } catch (t: Throwable) {
            return ImportResult(false, 0, files, companions, skipped, bytes, "导入失败：${t.message ?: t.javaClass.simpleName}")
        }
        if (files == 0) {
            return ImportResult(
                false, 0, 0, 0, skipped, 0,
                aborted ?: "所选文件里没有找到 assets/payloads 载荷目录（请选择提权 APK 或导出的载荷 zip）"
            )
        }
        val msg = buildString {
            append(if (aborted != null) "$aborted\n" else "")
            append("已导入 $payloadJson 个载荷描述（$files 个文件，${"%.1f".format(bytes / 1024.0 / 1024.0)} MB）")
            if (companions > 0) append("，含 $companions 个公共组件文件（cve99490 / cve99491 / ic_timer）")
        }
        return ImportResult(aborted == null, payloadJson, files, companions, skipped, bytes, msg)
    }

    fun clearImported(ctx: Context): Boolean {
        val root = File(ctx.filesDir, "payloads")
        return try {
            if (root.exists()) root.deleteRecursively() else true
        } catch (_: Throwable) {
            false
        }
    }

    /** 扫描私有目录里的所有 payload.json */
    fun load(ctx: Context): List<PayloadDesc> {
        val root = File(ctx.filesDir, "payloads")
        if (!root.isDirectory) return emptyList()
        val out = ArrayList<PayloadDesc>()
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.add(root to 0)
        while (stack.isNotEmpty()) {
            val (dir, depth) = stack.removeLast()
            if (depth > 5) continue
            val children = dir.listFiles() ?: continue
            for (c in children) {
                if (c.isDirectory) {
                    stack.add(c to depth + 1)
                } else if (c.name == "payload.json") {
                    val d = parseDesc(ctx, root, c, dir) ?: continue
                    out.add(d)
                }
            }
        }
        out.sortWith(compareBy({ it.chain }, { it.id }))
        return out
    }

    private fun parseDesc(ctx: Context, root: File, jsonFile: File, dir: File): PayloadDesc? {
        return try {
            val o = JSONObject(jsonFile.readText(Charsets.UTF_8))
            val rel = dir.relativeTo(root).path.replace('\\', '/')
            val chainFromPath = rel.substringBefore("/", "")
            val chain = o.optString("chain", "").trim().ifBlank { chainFromPath }
            val kernels = readList(o, "kernel", "kernels")
            val models = readList(o, "model", "models")
            val versions = readList(o, "systemVersion", "systemVersions")
            val env = LinkedHashMap<String, String>()
            o.optJSONObject("env")?.let { eo ->
                val keys = eo.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(k)) env[k] = eo.optString(k, "")
                }
            }
            val args = ArrayList<String>()
            o.optJSONArray("args")?.let { a ->
                for (i in 0 until a.length()) args.add(a.optString(i, ""))
            }
            PayloadDesc(
                id = dir.name,
                chain = chain,
                name = o.optString("name", "").trim().ifBlank { dir.name },
                entry = o.optString("entry", "").trim().ifBlank { "run.sh" },
                kernels = kernels,
                models = models,
                systemVersions = versions,
                env = env,
                args = args.filter { it.isNotEmpty() },
                dir = dir
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun readList(o: JSONObject, single: String, plural: String): List<String> {
        val out = ArrayList<String>()
        for (key in listOf(single, plural)) {
            if (!o.has(key)) continue
            when (val v = o.opt(key)) {
                is JSONArray -> for (i in 0 until v.length()) {
                    val s = v.optString(i, "").trim()
                    if (s.isNotEmpty()) out.add(s)
                }
                is String -> if (v.trim().isNotEmpty()) out.add(v.trim())
            }
        }
        return out.distinct()
    }

    /** 已导入载荷的概况文本 */
    fun summary(ctx: Context): String {
        val list = load(ctx)
        if (list.isEmpty()) return "尚未导入提权载荷。点下方「导入提权载荷」，选择提权 APK 或载荷 zip。"
        val chains = list.groupingBy { it.chain }.eachCount().entries.sortedBy { it.key }
            .joinToString("、") { "${it.key}×${it.value}" }
        val comp = listOf("cve99490", "cve99491", "ic_timer").filter { File(File(ctx.filesDir, "payloads"), it).isDirectory }
        return "已导入 ${list.size} 个提权载荷（$chains）" +
                if (comp.isNotEmpty()) " · 公共组件：${comp.joinToString("/")}" else ""
    }

    /** 公共组件目录（例如 cve99490） */
    fun companionDir(ctx: Context, name: String): File? =
        File(File(ctx.filesDir, "payloads"), name).takeIf { it.isDirectory }

    /** 把载荷目录（含公共组件补充文件）复制到外部暂存目录，供 shell 读取并推送到 /data/local/tmp */
    fun copyToStaging(ctx: Context, desc: PayloadDesc, stageDir: File): Int {
        if (stageDir.exists()) stageDir.deleteRecursively()
        stageDir.mkdirs()
        var n = copyDir(desc.dir, stageDir, overwrite = true)
        // 链目录下的 engines（如 payloads/98260/engines/libk66118.so）：参考实现按内核动态选引擎，
        // 6.6.118 载荷的 run.sh 会直接 exec "$DIR/libk66118.so" run；只补缺，不覆盖载荷自带文件
        val chainDir = File(rootDir(ctx), desc.chain)
        if (chainDir.isDirectory && chainDir.canonicalPath != desc.dir.canonicalPath) {
            val engines = File(chainDir, "engines")
            if (engines.isDirectory) n += copyDir(engines, stageDir, overwrite = false)
        }
        // 6.12 / 6.6.127 等链会用到 cve99490 目录下的 harness / ko_patch / ko_extract；只补缺，不覆盖载荷自带文件
        // （6.6.118 走 98260 链，使用的是上面的 engines 覆盖，见 libk66118.so）
        for (comp in listOf("cve99490", "cve99491", "ic_timer")) {
            val cd = companionDir(ctx, comp) ?: continue
            n += copyDir(cd, stageDir, overwrite = false)
        }
        return n
    }

    private fun copyDir(src: File, dst: File, overwrite: Boolean): Int {
        var count = 0
        val children = src.listFiles() ?: return 0
        for (c in children) {
            if (c.name.startsWith(".")) continue
            val target = File(dst, c.name)
            if (c.isDirectory) {
                target.mkdirs()
                count += copyDir(c, target, overwrite)
            } else {
                if (!overwrite && target.exists()) continue
                try {
                    c.inputStream().use { ins -> FileOutputStream(target).use { outs -> ins.copyTo(outs) } }
                    count++
                } catch (_: Throwable) {
                }
            }
        }
        return count
    }
}
