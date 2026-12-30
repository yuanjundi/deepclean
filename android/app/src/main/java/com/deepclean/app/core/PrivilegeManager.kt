package com.deepclean.app.core

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

enum class PrivMode { NONE, ROOT, SHIZUKU }

enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, UNAUTHORIZED, AUTHORIZED }

/**
 * 权限中枢：决定当前用哪个身份执行命令。
 *  - ROOT    : su (uid 0)
 *  - SHIZUKU : Shizuku 授权的 shell (uid 2000)
 *  - NONE    : 应用自身 uid
 */
class PrivilegeManager private constructor(private val app: Context) {

    companion object {
        const val PREFS = "deepclean_prefs"
        const val KEY_MODE = "priv_mode"
        const val SHIZUKU_REQUEST_CODE = 4201
        const val SHIZUKU_PKG = "moe.shizuku.privileged.api"

        @Volatile
        private var inst: PrivilegeManager? = null

        fun get(ctx: Context): PrivilegeManager =
            inst ?: synchronized(this) {
                inst ?: PrivilegeManager(ctx.applicationContext).also { inst = it }
            }
    }

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** 串行执行 shell 任务的单线程池（避免并发 su / Shizuku 调用互相干扰） */
    val io: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "deepclean-io").apply { isDaemon = true }
    }

    @Volatile var rootAvailable: Boolean = false; private set
    @Volatile var shizukuState: ShizukuState = ShizukuState.NOT_INSTALLED; private set
    @Volatile var activeMode: PrivMode = PrivMode.NONE; private set
    @Volatile var lastRefreshAt: Long = 0L; private set
    @Volatile var lastMode: String = "auto"; private set

    private var rootCheckedAt = 0L

    /** 用户偏好：auto / root / shizuku / none */
    var prefMode: String
        get() = prefs.getString(KEY_MODE, "auto") ?: "auto"
        set(v) {
            prefs.edit().putString(KEY_MODE, v).apply()
        }

    val executor: ShellExecutor
        get() = when (activeMode) {
            PrivMode.ROOT -> RootShell
            PrivMode.SHIZUKU -> ShizukuShell
            else -> LocalShell
        }

    val isElevated: Boolean get() = activeMode != PrivMode.NONE

    init {
        try {
            Shizuku.addBinderReceivedListener { refreshAsync() }
            Shizuku.addBinderDeadListener { refreshAsync() }
            Shizuku.addRequestPermissionResultListener { requestCode, _ ->
                if (requestCode == SHIZUKU_REQUEST_CODE) refreshAsync()
            }
        } catch (_: Throwable) {
        }
    }

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    private fun notifyListeners() {
        main.post { listeners.forEach { runCatching { it() } } }
    }

    fun lastModeLabel(): String = when (lastMode) {
        "auto" -> "自动"
        "root" -> "Root"
        "shizuku" -> "Shizuku"
        else -> "普通"
    }

    /** 后台线程同步刷新，返回最新模式 */
    fun refreshSync(): PrivMode {
        val now = System.currentTimeMillis()
        // root 探测每次都要真正跑一下 su（首次可能弹授权框），缓存 45 秒
        val rootOk = if (now - rootCheckedAt < 45_000L) rootAvailable else detectRoot()
        val sh = detectShizuku()
        rootAvailable = rootOk
        shizukuState = sh
        val pref = prefMode
        lastMode = pref
        val mode = when (pref) {
            "root" -> if (rootOk) PrivMode.ROOT else PrivMode.NONE
            "shizuku" -> if (sh == ShizukuState.AUTHORIZED) PrivMode.SHIZUKU else PrivMode.NONE
            "none" -> PrivMode.NONE
            else -> when {
                rootOk -> PrivMode.ROOT
                sh == ShizukuState.AUTHORIZED -> PrivMode.SHIZUKU
                else -> PrivMode.NONE
            }
        }
        activeMode = mode
        lastRefreshAt = now
        notifyListeners()
        return mode
    }

    fun refreshAsync(onDone: ((PrivMode) -> Unit)? = null) {
        io.execute {
            val m = try {
                refreshSync()
            } catch (_: Throwable) {
                PrivMode.NONE
            }
            if (onDone != null) main.post { onDone(m) }
        }
    }

    /** 强制重新探测 root（忽略缓存） */
    fun recheckRoot(): Boolean {
        rootCheckedAt = 0L
        refreshSync()
        return rootAvailable
    }

    /** 异步强制重新探测 root */
    fun recheckRootAsync(onDone: ((PrivMode) -> Unit)? = null) {
        rootCheckedAt = 0L
        refreshAsync(onDone)
    }

    private fun detectRoot(): Boolean {
        val r = try {
            RootShell.exec("id", 8000)
        } catch (_: Throwable) {
            ShellResult(-1, "", "")
        }
        rootCheckedAt = System.currentTimeMillis()
        return r.ok && r.out.contains("uid=0")
    }

    private fun isShizukuInstalled(): Boolean = try {
        app.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private fun detectShizuku(): ShizukuState {
        val running = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!running) {
            return if (isShizukuInstalled()) ShizukuState.NOT_RUNNING else ShizukuState.NOT_INSTALLED
        }
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        return if (granted) ShizukuState.AUTHORIZED else ShizukuState.UNAUTHORIZED
    }

    /** 调起 Shizuku 授权弹窗（主线程调用） */
    fun requestShizukuPermission() {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            }
        } catch (_: Throwable) {
        }
    }

    /** 打开 Shizuku 应用（未安装返回 false） */
    fun openShizukuApp(): Boolean {
        return try {
            val intent = app.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)
            if (intent == null) false else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(intent)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** 是否已拿到「使用情况访问」权限（读取各应用缓存大小需要） */
    fun hasUsageAccess(): Boolean {
        return try {
            val appOps = app.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName
                )
            } else {
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) {
            false
        }
    }

    /** 在有 Root/Shizuku 时自动授予自己「使用情况访问」；返回是否成功 */
    fun ensureUsageAccess(): Boolean {
        if (hasUsageAccess()) return true
        if (!isElevated) return false
        try {
            executor.exec("appops set ${app.packageName} GET_USAGE_STATS allow", 8000)
        } catch (_: Throwable) {
        }
        return hasUsageAccess()
    }

    val isShizukuInstalledPublic: Boolean get() = isShizukuInstalled()
}
