package com.deepclean.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.deepclean.app.BuildConfig
import com.deepclean.app.R
import com.deepclean.app.update.UpdateManager
import java.io.File
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.Settings
import com.deepclean.app.databinding.ActivityMainBinding
import com.deepclean.app.engine.AppCacheScanner
import com.deepclean.app.engine.BoostEngine
import com.deepclean.app.engine.CacheCleaner
import com.deepclean.app.engine.JunkRisk
import com.deepclean.app.engine.SystemJunkEngine
import com.deepclean.app.model.CleanOutcome
import com.deepclean.app.util.formatBytes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var pm: PrivilegeManager
    private val boost = BoostEngine()
    private var busy = false
    private var rootPrompterShown = false
    private val privListener: () -> Unit = { runOnUiThread { updatePrivChip() } }

    companion object {
        /** 本次进程是否已弹过「未检测到 Root」引导（避免反复打扰） */
        @Volatile
        private var rootPrompted = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = false, lightNavIcons = !isNight)
        b.hero.applyTopInset(12)
        b.scroll.applyBottomInset(0)
        // 状态栏遮罩高度 = 状态栏高度，保证内容滚动到状态栏下方时仍与顶部渐变一致
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(b.statusMask) { v, insets ->
            val top = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).top
            val lp = v.layoutParams
            if (lp.height != top) {
                lp.height = top
                v.layoutParams = lp
            }
            insets
        }
        androidx.core.view.ViewCompat.requestApplyInsets(b.statusMask)

        b.tvFooter.text = "深度清理 v${BuildConfig.VERSION_NAME} · 点此检查 GitHub 更新"
        b.tvFooter.setOnClickListener { checkUpdate(silent = false) }
        b.chipPriv.setOnClickListener { startActivity(Intent(this, PrivilegeActivity::class.java)) }
        b.cardCache.setOnClickListener { startActivity(Intent(this, CacheActivity::class.java)) }
        b.cardJunk.setOnClickListener { startActivity(Intent(this, JunkActivity::class.java)) }
        b.cardBoost.setOnClickListener { startActivity(Intent(this, BoostActivity::class.java)) }
        b.cardKill.setOnClickListener { startActivity(Intent(this, KillActivity::class.java)) }
        b.cardPlan.setOnClickListener { startActivity(Intent(this, PlanActivity::class.java)) }
        b.cardPriv.setOnClickListener { startActivity(Intent(this, PrivilegeActivity::class.java)) }
        b.btnOneTap.setOnClickListener { oneTapClean() }

        b.swDeep.isChecked = Settings.isDeep(this)
        b.swDeep.setOnCheckedChangeListener { _, v ->
            if (Settings.isDeep(this) != v) {
                Settings.setDeep(this, v)
                Toast.makeText(this, if (v) "深度模式已开启：下次清理更彻底" else "深度模式已关闭：恢复标准清理", Toast.LENGTH_SHORT).show()
            }
            updateDeepUi()
        }
        b.cardDeep.setOnClickListener { b.swDeep.toggle() }

        updateDeepUi()
        updatePrivChip()
        updateStats()
        pm.addListener(privListener)
        checkUpdate(silent = true)
    }

    // ------------------------------------------------------------ GitHub 自动更新

    private var updating = false

    private fun checkUpdate(silent: Boolean) {
        if (updating) return
        if (!silent) Toast.makeText(this, "正在检查 GitHub 更新…", Toast.LENGTH_SHORT).show()
        Thread {
            val (info, err) = UpdateManager.checkLatest()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    info != null -> showUpdateDialog(info)
                    err != null -> if (!silent) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                    else -> if (!silent) Toast.makeText(this, "已是最新版本 v${BuildConfig.VERSION_NAME}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun showUpdateDialog(info: UpdateManager.ReleaseInfo) {
        val notes = cleanMarkdown(info.notes).take(1600).ifBlank { "修复与优化" }
        val msg = buildString {
            append(notes)
            if (info.sizeBytes > 0) append("\n\n安装包大小：${formatBytes(info.sizeBytes)}")
            append("\n来源：GitHub @${BuildConfig.GITHUB_REPO}")
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("发现新版本 v${info.version}")
            .setMessage(msg)
            .setNegativeButton("稍后", null)
            .setPositiveButton("立即更新") { _, _ -> startDownloadUpdate(info) }
            .show()
    }

    /** 把 Release 说明里的简单 Markdown 转成适合弹窗阅读的纯文本 */
    private fun cleanMarkdown(s: String): String {
        val sb = StringBuilder()
        for (raw in s.lines()) {
            var l = raw.trim()
            when {
                l.startsWith("### ") -> l = "【" + l.removePrefix("### ").trim() + "】"
                l.startsWith("## ") -> l = l.removePrefix("## ").trim()
                l.startsWith("# ") -> l = l.removePrefix("# ").trim()
            }
            l = l.replace("**", "").replace("`", "")
            if (l.startsWith("- ")) l = "· " + l.removePrefix("- ")
            sb.append(l.trimEnd()).append('\n')
        }
        return sb.toString().trim()
    }

    private fun startDownloadUpdate(info: UpdateManager.ReleaseInfo) {
        if (updating) return
        updating = true
        val dir = File(getExternalFilesDir("update") ?: filesDir, "")
        dir.mkdirs()
        val dest = File(dir, "deepclean-${info.version}.apk")
        showBusy("正在下载更新 v${info.version}…", "0%")
        Thread {
            val err = UpdateManager.download(info.apkUrl, dest) { p ->
                setBusyText("正在下载更新 v${info.version}…", "$p%")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                updating = false
                hideBusy()
                if (err == null) {
                    installApk(dest)
                } else {
                    MaterialAlertDialogBuilder(this)
                        .setTitle("下载失败")
                        .setMessage("$err\n\n可能是当前网络无法访问 GitHub 附件，可在浏览器打开 Release 页面手动下载。")
                        .setNegativeButton("关闭", null)
                        .setPositiveButton("打开 Release 页面") { _, _ -> openUrl(info.htmlUrl) }
                        .show()
                }
            }
        }.start()
    }

    private fun installApk(file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("需要「安装未知应用」权限")
                .setMessage("请在系统设置里允许「深度清理」安装应用，然后回到首页再次点检查更新即可安装。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去设置") { _, _ ->
                    try {
                        startActivity(
                            Intent(
                                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName")
                            )
                        )
                    } catch (_: Throwable) {
                    }
                }
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(i)
        } catch (t: Throwable) {
            Toast.makeText(this, "无法调起系统安装器：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
            Toast.makeText(this, "无法打开浏览器：$url", Toast.LENGTH_LONG).show()
        }
    }

    private fun updateDeepUi() {
        val deep = Settings.isDeep(this)
        b.swDeep.isChecked = deep
        b.tvDeepDesc.text = if (deep)
            "已开启：额外清理 code_cache、WebView 缓存、包解析缓存、全盘空目录/日志/残留与页缓存。不杀后台，不碰登录信息与聊天数据"
        else "默认关闭。开启后额外清理 code_cache、WebView 缓存、包解析缓存、全盘空目录/日志/残留（不杀后台）"
    }

    override fun onResume() {
        super.onResume()
        rootPrompterShown = false
        updateDeepUi()
        updatePrivChip()
        updateStats()
        pm.refreshAsync {
            runOnUiThread {
                updatePrivChip()
                maybePromptRoot()
            }
        }
    }

    /** 自动检测：无 Root 管理器 & 无可用 Root 时，提示「启用内部 Root 获取」或「授权 Root」 */
    private fun maybePromptRoot() {
        if (rootPrompterShown || rootPrompted) return
        if (pm.lastRefreshAt == 0L) return
        if (pm.hasAnyRoot) return
        val pref = pm.prefMode
        if (pref == "none" || pref == "shizuku") return
        if (isFinishing || isDestroyed) return
        rootPrompterShown = true
        rootPrompted = true
        val mgrText = if (pm.rootManagers.isNotEmpty())
            "检测到 Root 管理器：${pm.rootManagers.joinToString("、") { it.label }}，但尚未获得 Root 授权。"
        else "未检测到 Magisk / KernelSU / SukiSU（杂鱼面具）/ APatch 等 Root 管理器，也没有可用的 su。"
        MaterialAlertDialogBuilder(this)
            .setTitle("未检测到 Root 权限")
            .setMessage("$mgrText\n\n· 启用内部 Root 获取：由内置 Root 管理器全自动获取临时 Root（需先授权 Shizuku 提供 shell 权限；按当前内核自动匹配已知漏洞并逐个尝试，失败自动换下一个）\n· 授权 Root：已安装 Root 管理器时发起 su 授权弹窗\n· 暂不：继续用当前模式（Shizuku / 普通模式）")
            .setNegativeButton("暂不", null)
            .setNeutralButton("授权 Root") { _, _ ->
                startActivity(Intent(this, RootManagerActivity::class.java).putExtra(RootManagerActivity.EXTRA_AUTH_ONLY, true))
            }
            .setPositiveButton("启用内部 Root 获取") { _, _ ->
                startActivity(Intent(this, RootManagerActivity::class.java).putExtra(RootManagerActivity.EXTRA_AUTO_TEMP, true))
            }
            .show()
    }

    override fun onDestroy() {
        pm.removeListener(privListener)
        super.onDestroy()
    }

    private fun updatePrivChip() {
        val mode = pm.activeMode
        val detected = pm.lastRefreshAt > 0
        val (text, dot) = when {
            !detected -> "检测中…" to R.drawable.bg_dot_grey
            mode == PrivMode.ROOT -> "Root 模式" to R.drawable.bg_dot_white
            mode == PrivMode.TEMP -> "临时 Root 模式" to R.drawable.bg_dot_white
            mode == PrivMode.SHIZUKU -> "Shizuku 模式" to R.drawable.bg_dot_white
            pm.lastMode == "shizuku" -> "Shizuku 未授权" to R.drawable.bg_dot_amber
            pm.lastMode == "root" || pm.lastMode == "temp" -> "Root 不可用" to R.drawable.bg_dot_amber
            else -> "普通模式" to R.drawable.bg_dot_grey
        }
        b.tvPriv.text = text
        b.dotPriv.setBackgroundResource(dot)
        b.tvOneTapHint.text = if (mode == PrivMode.NONE)
            "当前为普通模式，仅能清理本应用缓存 · 点右上角切换权限"
        else "应用缓存 + 系统垃圾 + 日志缓冲 · 只清垃圾不碰数据"
    }

    private fun updateStats() {
        val st = boost.readStorage()
        if (st.totalBytes > 0) {
            val used = (st.totalBytes - st.freeBytes).coerceAtLeast(0L)
            val ratio = used.toFloat() / st.totalBytes.toFloat()
            b.ringStorage.setProgress(ratio, true)
            b.tvRingPct.text = "${(ratio * 100).roundToInt()}%"
            b.tvFreeBig.text = formatBytes(st.freeBytes)
            b.tvTotalSub.text = "可用 / 共 ${formatBytes(st.totalBytes)}"
        }
        val mem = boost.readMem()
        if (mem.totalKb > 0) {
            val usedRatio = 1f - mem.availKb.toFloat() / mem.totalKb.toFloat()
            b.barRam.setProgressCompat((usedRatio * 100).roundToInt().coerceIn(0, 100), true)
            b.tvRam.text = "${formatBytes(mem.availKb * 1024)} 可用"
        }
    }

    private fun showBusy(title: String, sub: String = "") {
        b.tvBusy.text = title
        b.tvBusySub.text = sub
        b.overlayBusy.animate().cancel()
        b.overlayBusy.alpha = 0f
        b.overlayBusy.visibility = View.VISIBLE
        b.overlayBusy.animate().alpha(1f).setDuration(160).start()
    }

    private fun setBusyText(title: String, sub: String = "") {
        runOnUiThread {
            if (b.overlayBusy.visibility == View.VISIBLE) {
                b.tvBusy.text = title
                b.tvBusySub.text = sub
            }
        }
    }

    private fun hideBusy() {
        b.overlayBusy.animate().cancel()
        b.overlayBusy.alpha = 1f
        b.overlayBusy.visibility = View.GONE
    }

    private fun oneTapClean() {
        if (busy) return
        val mode = pm.activeMode
        if (mode == PrivMode.NONE) {
            MaterialAlertDialogBuilder(this)
                .setTitle("需要更高权限")
                .setMessage("「一键深度清理」需要 Root 或 Shizuku（shell）权限，才能清理其他应用的缓存与系统垃圾。\n\n当前只能清理本应用自己的缓存。")
                .setNegativeButton("仅清本应用缓存") { _, _ -> cleanOwnOnly() }
                .setNeutralButton("内部 Root 获取") { _, _ ->
                    startActivity(Intent(this, RootManagerActivity::class.java).putExtra(RootManagerActivity.EXTRA_AUTO_TEMP, true))
                }
                .setPositiveButton("去设置权限") { _, _ ->
                    startActivity(Intent(this, PrivilegeActivity::class.java))
                }
                .show()
            return
        }
        val rootMode = mode == PrivMode.ROOT || mode == PrivMode.TEMP
        busy = true
        showBusy("正在扫描应用缓存…", "读取各应用 cache 目录大小")
        pm.io.execute {
            try {
                val scanner = AppCacheScanner(this)
                val deep = Settings.isDeep(this@MainActivity)
                val before = try {
                    scanner.scan(pm, deep)
                } catch (_: Throwable) {
                    AppCacheScanner.Result(emptyList(), 0L, AppCacheScanner.Source.UNAVAILABLE, false)
                }
                val pkgs = before.apps.map { it.pkg }

                setBusyText("正在清理应用缓存…", "${pkgs.size} 个应用" + if (deep) " · 深度" else "")
                val cacheOutcome: CleanOutcome = try {
                    when {
                        rootMode -> CacheCleaner(this@MainActivity).cleanSelectedRoot(pm, pkgs, includeCodeCache = deep, deep = deep)
                        mode == PrivMode.SHIZUKU -> CacheCleaner(this@MainActivity).cleanAllShizuku(pm, pkgs)
                        else -> CleanOutcome(0)
                    }
                } catch (_: Throwable) {
                    CleanOutcome(0, 0, 1, "缓存清理出错")
                }

                setBusyText("正在扫描系统垃圾…", if (deep) "标准 + 深度白名单" else "日志 · 崩溃转储 · 缩略图")
                val junkEngine = SystemJunkEngine(this@MainActivity)
                val entries = try {
                    junkEngine.scan(pm, deep)
                } catch (_: Throwable) {
                    emptyList()
                }
                val targets = entries.filter {
                    it.hasContent && it.def.risk == JunkRisk.SAFE && (if (deep) it.def.deepOn else it.def.defaultOn)
                }
                setBusyText("正在清理系统垃圾…", "${targets.size} 项")
                val junkSummary = try {
                    junkEngine.clean(pm, targets)
                } catch (_: Throwable) {
                    com.deepclean.app.engine.JunkCleanSummary(0L, emptyList(), listOf("系统垃圾清理出错"))
                }

                setBusyText("正在清理日志缓冲…", "")
                val logOk = try { boost.clearLogcat(pm) } catch (_: Throwable) { false }

                // 深度模式只做更彻底的「清理」，不再杀后台；杀后台是独立的「杀后台」功能
                var dropOk = false
                if (deep && rootMode) {
                    setBusyText("正在释放页缓存…", "")
                    dropOk = try { boost.dropCaches(pm) } catch (_: Throwable) { false }
                }

                setBusyText("正在统计释放空间…", "")
                val after = try { scanner.scan(pm, deep) } catch (_: Throwable) { before }
                var cacheFreed = (before.totalCache - after.totalCache).coerceAtLeast(0L)
                if (cacheFreed == 0L && cacheOutcome.freedBytes > 0) cacheFreed = cacheOutcome.freedBytes
                val totalFreed = cacheFreed + junkSummary.freedBytes
                val st = boost.readStorage()
                val cacheUnchanged = mode == PrivMode.SHIZUKU && before.totalCache > 0 && cacheFreed == 0L

                runOnUiThread {
                    busy = false
                    hideBusy()
                    b.cardResult.visibility = View.VISIBLE
                    b.tvResultTitle.text = "本次清理 ${formatBytes(totalFreed)}" + if (deep) " · 深度模式" else ""
                    val sb = StringBuilder()
                    sb.append("应用缓存  ${formatBytes(cacheFreed)}")
                    if (mode == PrivMode.SHIZUKU && deep) sb.append("（系统接口统一清理 + 外部 cache）")
                    else if (mode == PrivMode.SHIZUKU) sb.append("（系统接口统一清理）")
                    else if (deep) sb.append("（含 code_cache / WebView 缓存）")
                    sb.append("\n系统垃圾  ${formatBytes(junkSummary.freedBytes)}（${junkSummary.cleanedTitles.size} 项）")
                    sb.append("\n日志缓冲  ${if (logOk) "已清空" else "跳过"}")
                    if (deep && rootMode) {
                        sb.append(if (dropOk) "\n页缓存  已释放" else "\n页缓存  跳过")
                    }
                    sb.append("\n当前可用  ${formatBytes(st.freeBytes)}")
                    if (cacheUnchanged) sb.append("\n提示：系统接口未减少可清理缓存（可能被当前 ROM 限制，或缓存正被应用立即重建）")
                    if (cacheOutcome.message.isNotBlank()) sb.append("\n提示：${cacheOutcome.message}")
                    if (junkSummary.errors.isNotEmpty()) sb.append("\n部分项未清理：${junkSummary.errors.joinToString("、")}")
                    b.tvResultDetail.text = sb.toString()
                    updateStats()
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    busy = false
                    hideBusy()
                    Toast.makeText(this, "清理出错：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun cleanOwnOnly() {
        if (busy) return
        busy = true
        showBusy("正在清理本应用缓存…", "")
        pm.io.execute {
            val freed = try { CacheCleaner(this).cleanOwn(pm) } catch (_: Throwable) { 0L }
            runOnUiThread {
                busy = false
                hideBusy()
                updateStats()
                Toast.makeText(this, "已清理本应用缓存 ${formatBytes(freed)}", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
