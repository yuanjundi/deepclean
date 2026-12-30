package com.deepclean.app.util

import java.util.Locale
import kotlin.math.abs

/** 人类可读的字节数，例如 1.24 GB / 980 MB / 512 KB */
fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "--"
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble() / 1024.0
    var idx = 0
    while (v >= 1024.0 && idx < units.size - 1) {
        v /= 1024.0
        idx++
    }
    if (v >= 999.95 && idx < units.size - 1) {
        v /= 1024.0
        idx++
    }
    return if (v >= 100.0) String.format(Locale.US, "%.0f %s", v, units[idx])
    else String.format(Locale.US, "%.1f %s", v, units[idx])
}

/** 带符号的差值，例如 +128 MB / -3.2 MB；不足 1 MB 显示 0 */
fun formatDelta(bytes: Long): String {
    if (abs(bytes) < 1024 * 1024) return "不足 1 MB"
    val sign = if (bytes > 0) "+" else "-"
    return sign + formatBytes(abs(bytes))
}

/** KB -> 人类可读 */
fun formatKb(kb: Long): String = formatBytes(kb * 1024L)
