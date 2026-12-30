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

/**
 * 执行身份：
 *  - ROOT    : su (uid 0)，来自 Magisk / KernelSU / APatch / 裸 su
 *  - TEMP    : 内置「内部 Root 获取」得到的临时 Root（本机 adbd 以 root 监听的 ADB 通道）
 *  - SHIZUKU : Shizuku 授权的 shell (uid 2000)
 *  - NONE    : 应用自身 uid
 */
enum class PrivMode { NONE, ROOT, TEMP, SHIZUKU }

enum class ShizukuState { NOT_INSTALLED, NOT_RUNNING, UNAUTHORIZED, AUTHORIZED }

class PrivilegeManager private constructor(private val app: Context) {

    companion object {
        const val PREFS = "deepclean_prefs"
        const val KEY_MODE = "priv_mode"
        const val KEY_TEMP_PORT = "temp_root_port"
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

    // ---- 内置 Root 管理器 / 临时 Root 状态 ----
    @Volatile var tempPort: Int = 0; private set
    @Volatile var tempOk: Boolean = false; private set
    @Volatile var rootManagers: List<RootManagerApp> = emptyList(); private set
    @Volatile var suBinaries: List<String> = emptyList(); private set
    @Volatile var rootIdLine: String = ""; private set
    @Volatile var rootSelinux: String = ""; private set
    @Volatile var rootManagerHint: String = ""; private set

    private var rootCheckedAt = 0L
    private var tempCheckedAt = 0L
    private val adbRootShell = AdbRootShell { tempPort }

    /** 用户偏好：auto / root / temp / shizuku / none */
    var prefMode: String
        get() = prefs.getString(KEY_MODE, "auto") ?: "auto"
        set(v) {
            prefs.edit().putString(KEY_MODE, v).apply()
        }

    val executor: ShellExecutor
        get() = when (activeMode) {
            PrivMode.ROOT -> RootShell
            PrivMode.TEMP -> adbRootShell
            PrivMode.SHIZUKU -> ShizukuShell
            else -> LocalShell
        }

    val isElevated: Boolean get() = activeMode != PrivMode.NONE

    /** 是否具备 uid 0 级能力（常规 Root 或内置临时 Root） */
    val isRoot: Boolean get() = activeMode == PrivMode.ROOT || activeMode == PrivMode.TEMP

    /** 当前模式名称（用于状态展示） */
    fun modeLabel(m: PrivMode = activeMode): String = when (m) {
        PrivMode.ROOT -> "Root 模式"
        PrivMode.TEMP -> "临时 Root 模式"
        PrivMode.SHIZUKU -> "Shizuku 模式"
        PrivMode.NONE -> "普通模式"
    }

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
        "temp" -> "临时 Root"
        "shizuku" -> "Shizuku"
        else -> "普通"
    }

    /** 当前是否检测到任意可用的 Root 能力（常规 su 或临时 Root 通道） */
    val hasAnyRoot: Boolean get() = rootAvailable || tempOk

    /** 后台线程同步刷新，返回最新模式 */
    fun refreshSync(): PrivMode {
        val now = System.currentTimeMillis()
        // Root 管理器 / Shizuku 先检测（轻量），root 探测时可据此给出更准确的方案名称
        try { rootManagers = RootTools.detectManagers(app) } catch (_: Throwable) { rootManagers = emptyList() }
        val sh = detectShizuku()
        shizukuState = sh
        // root 探测每次都要真正跑一下 su（首次可能弹授权框），缓存 45 秒
        val rootOk = if (now - rootCheckedAt < 45_000L) rootAvailable else detectRoot()
        rootAvailable = rootOk
        // su 二进制检测：有 Shizuku 授权时用 shell 身份扫描，能看到 /data/adb/ksu/bin/su 等路径
        try {
            suBinaries = RootTools.findSuBinaries(if (sh == ShizukuState.AUTHORIZED) ShizukuShell else null)
        } catch (_: Throwable) {
            suBinaries = emptyList()
        }
        // 内置临时 Root：只有之前启用过才探测本机 ADB 通道
        tempPort = prefs.getInt(KEY_TEMP_PORT, 0)
        val temp = if (tempPort > 0 && !rootOk) {
            if (now - tempCheckedAt < 20_000L && tempOk) true else detectTempRoot(tempPort)
        } else false
        tempOk = temp
        val pref = prefMode
        lastMode = pref
        val mode = when (pref) {
            "root" -> when {
                rootOk -> PrivMode.ROOT
                temp -> PrivMode.TEMP
                else -> PrivMode.NONE
            }
            "temp" -> if (temp) PrivMode.TEMP else PrivMode.NONE
            "shizuku" -> if (sh == ShizukuState.AUTHORIZED) PrivMode.SHIZUKU else PrivMode.NONE
            "none" -> PrivMode.NONE
            else -> when {
                rootOk -> PrivMode.ROOT
                temp -> PrivMode.TEMP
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

    /** 异步强制重新探测 root（会触发 Root 管理器的授权弹窗） */
    fun recheckRootAsync(onDone: ((PrivMode) -> Unit)? = null) {
        rootCheckedAt = 0L
        refreshAsync(onDone)
    }

    private fun detectRoot(): Boolean {
        val id = try {
            RootTools.probeRoot()
        } catch (_: Throwable) {
            RootTools.RootIdentity(false)
        }
        rootCheckedAt = System.currentTimeMillis()
        rootAvailable = id.ok
        rootIdLine = id.idLine
        rootSelinux = id.selinux
        val mgrKind = rootManagers.firstOrNull()?.kind ?: ""
        rootManagerHint = mgrKind.ifBlank { id.managerHint }
        return id.ok
    }

    private fun detectTempRoot(port: Int): Boolean {
        tempCheckedAt = System.currentTimeMillis()
        val c = AdbClient("127.0.0.1", port, 1800)
        return try {
            if (c.handshake() != AdbClient.Handshake.CONNECTED) return false
            c.shell("id").contains("uid=0")
        } catch (_: Throwable) {
            false
        } finally {
            c.close()
        }
    }

    /** 内部 Root 获取成功后调用：记住端口并切到「临时 Root」模式 */
    fun activateTempRoot(port: Int) {
        prefs.edit().putInt(KEY_TEMP_PORT, port).apply()
        tempPort = port
        tempCheckedAt = 0L
        prefMode = "temp"
        refreshSync()
    }

    fun clearTempRoot() {
        prefs.edit().remove(KEY_TEMP_PORT).apply()
        tempPort = 0
        tempOk = false
        if (prefMode == "temp") prefMode = "auto"
        refreshSync()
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

    /** 打开指定包名的应用（未安装返回 false） */
    fun openApp(pkg: String): Boolean {
        return try {
            val intent = app.packageManager.getLaunchIntentForPackage(pkg)
            if (intent == null) false else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(intent)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** 打开 Shizuku 应用（未安装返回 false） */
    fun openShizukuApp(): Boolean = openApp(SHIZUKU_PKG)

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

    /** 在有 Root/临时Root/Shizuku 时自动授予自己「使用情况访问」；返回是否成功 */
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

    /** 当前 Root 方案的人类可读名称（用于内置 Root 管理器页面与横幅） */
    fun rootSolutionLabel(): String {
        return when (activeMode) {
            PrivMode.ROOT -> {
                val hint = rootManagerHint.ifBlank {
                    rootManagers.firstOrNull()?.kind ?: ""
                }
                if (hint.isNotBlank()) "Root（$hint）" else if (suBinaries.isNotEmpty()) "Root（su）" else "Root"
            }
            PrivMode.TEMP -> "临时 Root（内部 ADB 通道 :$tempPort）"
            else -> "未获取 Root"
        }
    }
}
