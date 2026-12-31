package com.deepclean.app.core

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * boot 镜像解析前检查（纯本地、只读流，不写任何分区）。
 *
 * 支持 Android boot header v0–v4：
 *  - v0–v2: kernel_size@8, ramdisk_size@16, page_size@36, header_version@40
 *  - v3–v4: kernel_size@8, ramdisk_size@12, page_size 固定 4096, header_version@40
 * 校验：ANDROID! magic、kernel_size > 0、ARM64 magic（内核 0x38 处 "ARM\x64"）、
 *       压缩格式（gzip / lz4 / lz4 frame / zstd / 原始未压缩）、内核 release（Linux version）。
 * 未压缩内核会流式扫描全部 kernel 数据以找 "Linux version"（真实内核该串常在十几 MB 后）。
 */
object BootImageParser {

    data class CheckResult(
        val ok: Boolean,
        val summary: String,
        val kernelRelease: String = "",
        val vermagic: String = "",
        val compression: String = "",
        val kernelSize: Long = 0,
        val kernelOffset: Long = 0,
        val pageSize: Long = 0,
        val headerVersion: Long = 0,
        val details: List<String> = emptyList()
    )

    private val ANDROID_MAGIC = "ANDROID!".toByteArray(Charsets.US_ASCII)

    fun check(ins: InputStream): CheckResult {
        val details = ArrayList<String>()
        try {
            val header = ByteArray(4096)
            var read = 0
            while (read < header.size) {
                val n = ins.read(header, read, header.size - read)
                if (n < 0) break
                read += n
            }
            if (read < 1024) return CheckResult(false, "文件过小或读取失败（<1KB）", details = details)
            if (!header.copyOfRange(0, 8).contentEquals(ANDROID_MAGIC)) {
                return CheckResult(false, "不是 Android boot 镜像（缺少 ANDROID! magic）", details = details)
            }
            details += "✓ Android boot magic: ANDROID!"

            val headerVersion = le32(header, 40)
            val v3plus = headerVersion >= 3
            val kernelSize = le32(header, 8)
            val ramdiskSize = if (v3plus) le32(header, 12) else le32(header, 16)
            val pageSize = if (v3plus) 4096L else le32(header, 36).takeIf { it in 2048L..65536L } ?: 4096L
            details += "header_version=$headerVersion, kernel_size=$kernelSize, ramdisk_size=$ramdiskSize, page_size=$pageSize"

            if (kernelSize <= 0L) {
                return CheckResult(
                    false,
                    "kernel_size=0，这看起来是 init_boot.img / 仅 ramdisk 镜像；请选择完整 boot.img",
                    kernelSize = 0L, pageSize = pageSize, headerVersion = headerVersion, details = details
                )
            }
            details += "✓ kernel_size > 0"

            val kernelOffset = pageSize
            // 跳过 header 剩余到 kernel 起点
            var skip = kernelOffset - read
            while (skip > 0) {
                val n = ins.skip(skip)
                if (n <= 0) {
                    if (ins.read() < 0) return CheckResult(false, "文件在内核数据前结束", kernelSize = kernelSize, pageSize = pageSize, details = details)
                    skip -= 1
                } else skip -= n
            }

            // 读内核开头 64KB 判断压缩/架构 magic
            val head = ByteArray(minOf(kernelSize, 65536L).toInt().coerceAtLeast(64))
            var hread = 0
            while (hread < head.size) {
                val n = ins.read(head, hread, head.size - hread)
                if (n < 0) break
                hread += n
            }
            val compression = detectCompression(head, hread)
            details += "内核压缩格式=$compression"

            val arm64 = isArm64(head, hread)
            details += if (arm64) "✓ ARM64 内核 magic（0x38: ARM\\x64）" else "⚠ 0x38 处未发现 ARM64 magic"

            var release = ""
            var vermagic = ""

            if (compression == "gzip") {
                try {
                    GZIPInputStream(ByteArrayInputStream(head, 0, hread)).use { gz ->
                        val (r, v) = scanKernelText(gz, 64L shl 20)
                        release = r; vermagic = v
                    }
                } catch (_: Throwable) {
                    // 64KB 截断的 gzip 流可能抛异常；退回用剩余流重试
                    try {
                        // 重新打开不可行，只能依赖 head 中已扫描到的内容
                    } catch (_: Throwable) {
                    }
                }
            } else if (compression == "raw") {
                // 流式扫描整个内核寻找 "Linux version"/vermagic
                val remaining = kernelSize - hread
                val (r, v) = scanKernelText(prepend(head, hread, ins), remaining + hread)
                release = r; vermagic = v
            } else {
                details += "⚠ $compression 压缩内核：请先用 magiskboot --unpack 解出内核再导入（本 App 不内置 lz4/zstd 解压器）"
            }

            if (release.isNotBlank()) details += "✓ 内核 release=$release"
            if (vermagic.isNotBlank()) details += "✓ vermagic=$vermagic"

            val ok = arm64 && (release.isNotBlank() || vermagic.isNotBlank())
            val summary = when {
                !ok && compression !in listOf("raw", "gzip") ->
                    "检查通过但需预处理：内核为 $compression 压缩，请先用 magiskboot --unpack 解开后重导入"
                !ok -> "检查未通过：无法确认 ARM64 内核或提取内核版本"
                else -> "检查通过：ARM64 $compression 内核，release=${release.ifBlank { vermagic }}"
            }
            return CheckResult(
                ok, summary, release, vermagic, compression, kernelSize, kernelOffset,
                pageSize, headerVersion, details
            )
        } catch (t: Throwable) {
            return CheckResult(false, "解析异常：${t.message ?: t.javaClass.simpleName}", details = details)
        }
    }

    /** 在内核流里扫描 "Linux version xxx" 和 vermagic（"xxx SMP ... aarch64"），最多读 maxBytes */
    private fun scanKernelText(stream: InputStream, maxBytes: Long): Pair<String, String> {
        var release = ""
        var vermagic = ""
        val chunkSize = 256 * 1024
        val overlap = 512
        val buf = ByteArray(chunkSize + overlap)
        var carried = 0
        var total = 0L
        while (total < maxBytes) {
            val n = stream.read(buf, carried, chunkSize)
            if (n < 0) break
            total += n
            val len = carried + n
            val text = String(buf, 0, len, Charsets.ISO_8859_1)
            if (release.isBlank()) {
                val m = Regex("Linux version ([^ \\x00\\n]{3,120})").find(text)
                if (m != null) release = m.groupValues[1].trim()
            }
            if (vermagic.isBlank()) {
                val m = Regex("([0-9]+\\.[0-9]+\\.[0-9]+[^ \\x00\\n]{2,120}) SMP [^\\x00\\n]{0,80}aarch64").find(text)
                if (m != null) vermagic = m.value.trim()
            }
            if (release.isNotBlank() && vermagic.isNotBlank()) break
            // 保留尾部 overlap 供跨块匹配
            if (len > overlap) {
                System.arraycopy(buf, len - overlap, buf, 0, overlap)
                carried = overlap
            } else carried = len
        }
        return release to vermagic
    }

    /** 把已读的 head 和剩余流拼成一个 InputStream */
    private fun prepend(head: ByteArray, headLen: Int, rest: InputStream): InputStream {
        val combined = SequenceInputStreamLite(ByteArrayInputStream(head, 0, headLen), rest)
        return combined
    }

    private class SequenceInputStreamLite(private val first: InputStream, private val second: InputStream) : InputStream() {
        private var current = first
        override fun read(): Int {
            while (true) {
                val b = current.read()
                if (b >= 0) return b
                if (current === first) { current = second; continue }
                return -1
            }
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (true) {
                val n = current.read(b, off, len)
                if (n > 0) return n
                if (n < 0 && current === first) { current = second; continue }
                return n
            }
        }
        override fun close() { try { first.close() } catch (_: Throwable) {}; try { second.close() } catch (_: Throwable) {} }
    }

    private fun isArm64(b: ByteArray, len: Int): Boolean {
        if (len < 0x3C) return false
        return b[0x38] == 0x41.toByte() && b[0x39] == 0x52.toByte() && b[0x3A] == 0x4D.toByte() && b[0x3B] == 0x64.toByte()
    }

    private fun le32(b: ByteArray, off: Int): Long {
        if (off + 4 > b.size) return 0
        return (b[off].toLong() and 0xFF) or
                ((b[off + 1].toLong() and 0xFF) shl 8) or
                ((b[off + 2].toLong() and 0xFF) shl 16) or
                ((b[off + 3].toLong() and 0xFF) shl 24)
    }

    private fun detectCompression(b: ByteArray, len: Int): String {
        fun at(vararg bytes: Int): Boolean {
            if (len < bytes.size) return false
            return bytes.indices.all { b[it].toInt() and 0xFF == bytes[it] }
        }
        return when {
            at(0x1f, 0x8b) -> "gzip"
            at(0x02, 0x21, 0x4c, 0x18) -> "lz4"
            at(0x04, 0x22, 0x4d, 0x18) -> "lz4 frame"
            at(0x28, 0xb5, 0x2f, 0xfd) -> "zstd"
            isArm64(b, len) -> "raw"
            else -> "raw"
        }
    }
}
