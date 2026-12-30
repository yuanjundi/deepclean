package com.deepclean.app.core

import android.os.ParcelFileDescriptor
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.InputStream

data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String) {
    val ok: Boolean get() = exitCode == 0
    val out: String get() = stdout.trim()
}

interface ShellExecutor {
    val tag: String
    fun exec(cmd: String, timeoutMs: Long = 20_000L): ShellResult
}

/** 普通模式：以应用自身 uid 执行 */
object LocalShell : ShellExecutor {
    override val tag = "app"
    override fun exec(cmd: String, timeoutMs: Long): ShellResult =
        runProcess(arrayOf("sh", "-c", cmd), timeoutMs)
}

/** 常见 su 候选路径（Magisk / KernelSU / SukiSU / APatch / 系统自带），按顺序探测并缓存可用者 */
val SU_CANDIDATES = listOf(
    "su",
    "/data/adb/ksu/bin/su",
    "/system/bin/su",
    "/system/xbin/su",
    "/debug_ramdisk/su",
    "/data/adb/ap/bin/su",
    "/data/adb/magisk/su",
    "/sbin/su",
    "/su/bin/su"
)

private fun isSuMissing(r: ShellResult): Boolean {
    if (r.exitCode != -1) return false
    val e = r.stderr
    return e.contains("No such file", true) || e.contains("Cannot run", true) ||
            e.contains("error=2", true) || e.contains("ENOENT", true) ||
            e.contains("not found", true)
}

/** Root 模式：su -c，以 uid 0 执行（自动在多个 su 路径中寻找可用的一个，兼容 Magisk / KernelSU / SukiSU Ultra 等） */
object RootShell : ShellExecutor {
    override val tag = "root"

    @Volatile
    private var resolved: String? = null

    override fun exec(cmd: String, timeoutMs: Long): ShellResult {
        val hit = resolved
        if (hit != null) {
            val r = runProcess(arrayOf(hit, "-c", cmd), timeoutMs)
            if (!isSuMissing(r)) return r
            resolved = null
        }
        for (p in SU_CANDIDATES) {
            val r = runProcess(arrayOf(p, "-c", cmd), timeoutMs)
            if (isSuMissing(r)) continue
            if (r.ok || r.stdout.isNotBlank()) resolved = p
            return r
        }
        return ShellResult(-1, "", "未找到可用的 su")
    }
}

/**
 * Shizuku 模式：经 Shizuku 以 shell (uid 2000) 身份执行。
 *
 * Shizuku 13.1.5 把 Shizuku.newProcess 改成了私有方法，这里直接走它底层的公开 AIDL：
 *   ShizukuBinderWrapper(Shizuku.getBinder()) -> IShizukuService.newProcess(...) -> IRemoteProcess
 * 与 Shizuku.newProcess 内部做的事情完全一致（服务端会校验本应用是否已获 Shizuku 授权）。
 */
object ShizukuShell : ShellExecutor {
    override val tag = "shizuku"

    override fun exec(cmd: String, timeoutMs: Long): ShellResult {
        val binder = try {
            Shizuku.getBinder()
        } catch (_: Throwable) {
            null
        } ?: return ShellResult(-1, "", "Shizuku 服务未运行")
        val rp: IRemoteProcess = try {
            val svc = IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
            svc.newProcess(arrayOf("sh", "-c", cmd), null, null)
        } catch (t: Throwable) {
            return ShellResult(-1, "", t.message ?: "Shizuku newProcess 失败")
        }
        val out = StringBuilder()
        val err = StringBuilder()
        val tOut = try {
            drain(ParcelFileDescriptor.AutoCloseInputStream(rp.getInputStream()), out)
        } catch (_: Throwable) {
            null
        }
        val tErr = try {
            drain(ParcelFileDescriptor.AutoCloseInputStream(rp.getErrorStream()), err)
        } catch (_: Throwable) {
            null
        }
        // 关闭远端 stdin（这些命令不读标准输入）
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(rp.getOutputStream()).close()
        } catch (_: Throwable) {
        }
        var code = -1
        val waiter = Thread {
            try {
                code = rp.waitFor()
            } catch (_: Throwable) {
            }
        }
        waiter.isDaemon = true
        waiter.start()
        waiter.join(timeoutMs)
        var timedOut = false
        if (waiter.isAlive) {
            timedOut = true
            try {
                rp.destroy()
            } catch (_: Throwable) {
            }
            waiter.join(600)
        }
        try { tOut?.join(1200) } catch (_: Throwable) {}
        try { tErr?.join(1200) } catch (_: Throwable) {}
        val e = err.toString()
        return ShellResult(
            if (timedOut) -2 else code,
            out.toString(),
            if (timedOut) "$e\n[timeout after ${timeoutMs}ms]".trim() else e
        )
    }
}

fun runProcess(cmd: Array<String>, timeoutMs: Long): ShellResult {
    val p: Process = try {
        ProcessBuilder(*cmd).start()
    } catch (t: Throwable) {
        return ShellResult(-1, "", t.message ?: t.javaClass.simpleName)
    }
    try { p.outputStream.close() } catch (_: Throwable) {}
    return collect(p, timeoutMs)
}

private fun drain(stream: InputStream, sb: StringBuilder): Thread {
    val t = Thread {
        try {
            stream.bufferedReader(Charsets.UTF_8).use { r ->
                val buf = CharArray(4096)
                while (true) {
                    val n = r.read(buf)
                    if (n < 0) break
                    sb.append(buf, 0, n)
                }
            }
        } catch (_: Throwable) {
        }
    }
    t.isDaemon = true
    t.start()
    return t
}

fun collect(p: Process, timeoutMs: Long): ShellResult {
    val out = StringBuilder()
    val err = StringBuilder()
    val tOut = drain(p.inputStream, out)
    val tErr = drain(p.errorStream, err)
    val waiter = Thread {
        try { p.waitFor() } catch (_: Throwable) {}
    }
    waiter.isDaemon = true
    waiter.start()
    waiter.join(timeoutMs)
    var timedOut = false
    if (waiter.isAlive) {
        timedOut = true
        try { p.destroy() } catch (_: Throwable) {}
        try { if (p.isAlive) p.destroyForcibly() } catch (_: Throwable) {}
        waiter.join(500)
    }
    tOut.join(1200)
    tErr.join(1200)
    val code = when {
        timedOut -> -2
        else -> try { p.exitValue() } catch (_: Throwable) { if (waiter.isAlive) -2 else -1 }
    }
    val e = err.toString()
    return ShellResult(code, out.toString(), if (timedOut) (e + "\n[timeout after ${timeoutMs}ms]").trim() else e)
}

/** 把任意字符串包成 POSIX 单引号字面量（用于拼接 shell 命令） */
fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

private val PKG_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

/** 包名合法性校验：只允许字母数字下划线和点，杜绝命令注入 */
fun isSafePackage(pkg: String): Boolean = PKG_REGEX.matches(pkg)
