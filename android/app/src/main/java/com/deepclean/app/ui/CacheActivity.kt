package com.deepclean.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.deepclean.app.R
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.Settings
import com.deepclean.app.databinding.ActivityCacheBinding
import com.deepclean.app.engine.AppCacheScanner
import com.deepclean.app.engine.CacheCleaner
import com.deepclean.app.model.AppCacheInfo
import com.deepclean.app.util.formatBytes
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class CacheActivity : AppCompatActivity() {

    private lateinit var b: ActivityCacheBinding
    private lateinit var pm: PrivilegeManager
    private val scanner by lazy { AppCacheScanner(this) }
    private val cleaner by lazy { CacheCleaner(this) }

    private var items: List<AppCacheInfo> = emptyList()
    private val selected = HashSet<String>()
    private var scanning = false
    private var cleaning = false
    private var adapter: CacheAdapter? = null
    private var appliedMode: PrivMode? = null
    private var lastDeep: Boolean = false
    private var suppressCb = false
    private val isRoot: Boolean get() = pm.isRoot

    private val privListener: () -> Unit = {
        runOnUiThread {
            if (pm.activeMode != appliedMode && !scanning) {
                appliedMode = pm.activeMode
                applyMode()
                startScan()
            } else {
                applyMode()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCacheBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = !isNight, lightNavIcons = !isNight)
        b.header.root.applyTopInset(8)
        b.bottomBar.applyBottomInset(10)

        b.header.tvHeaderTitle.text = "应用缓存"
        b.header.tvHeaderSub.text = "只清理 cache 目录，不碰登录信息与聊天数据"
        b.header.tvHeaderAction.visibility = View.VISIBLE
        b.header.tvHeaderAction.text = "刷新"
        b.header.btnBack.setOnClickListener { finish() }
        b.header.tvHeaderAction.setOnClickListener { startScan() }

        b.rvCache.layoutManager = LinearLayoutManager(this)
        b.rvCache.itemAnimator = null

        b.tvSelectAll.setOnClickListener { selectAll(true) }
        b.tvSelectNone.setOnClickListener { selectAll(false) }
        b.btnCleanCache.setOnClickListener { doClean() }
        b.cbCodeCache.setOnCheckedChangeListener { _, _ ->
            // Root 模式下切换「含 code_cache」时重新统计，保证列表数字与即将清理的范围一致
            if (!suppressCb && isRoot && !scanning) startScan()
        }

        pm.addListener(privListener)
        lastDeep = Settings.isDeep(this)
        appliedMode = pm.activeMode
        applyMode()
        pm.refreshAsync {
            runOnUiThread {
                if (pm.activeMode != appliedMode) {
                    appliedMode = pm.activeMode
                    applyMode()
                }
                startScan()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val deep = Settings.isDeep(this)
        if (deep != lastDeep) {
            lastDeep = deep
            applyMode()
            startScan()
        }
    }

    override fun onDestroy() {
        pm.removeListener(privListener)
        super.onDestroy()
    }

    private fun applyMode() {
        val mode = pm.activeMode
        val deep = Settings.isDeep(this)
        when {
            isRoot -> {
                val tag = if (mode == PrivMode.TEMP) "临时 Root 模式" else "Root 模式"
                b.tvCacheMode.text = if (deep) "$tag · 深度清理" else "$tag · 可逐应用清理"
                b.cbCodeCache.visibility = View.VISIBLE
                suppressCb = true
                b.cbCodeCache.isChecked = deep
                suppressCb = false
                if (deep) {
                    showNote("深度模式已开启：除 cache / code_cache 外，还会清理 WebView 与浏览器缓存子目录（Cache、Code Cache、GPUCache 等），不触碰 Cookies、Local Storage、IndexedDB 等登录数据。")
                } else {
                    b.boxNote.visibility = View.GONE
                }
            }
            mode == PrivMode.SHIZUKU -> {
                b.tvCacheMode.text = if (deep) "Shizuku 模式 · 系统接口统一清理（深度）" else "Shizuku 模式 · 系统接口统一清理"
                b.cbCodeCache.visibility = View.GONE
                showNote("Shizuku（shell）权限无法按单个应用清理内部缓存（Android 9+ 系统限制）。将由系统接口统一清理全部应用的内部缓存，并逐个删除外部 cache 目录；全程不触碰应用数据。")
            }
            else -> {
                b.tvCacheMode.text = "普通模式"
                b.cbCodeCache.visibility = View.GONE
                showNote("当前只能清理本应用缓存。请到「权限模式」开启 Root 或 Shizuku，即可清理其他应用的缓存。")
            }
        }
        updateSummary()
    }

    private fun showNote(text: String) {
        b.boxNote.visibility = View.VISIBLE
        b.tvNote.text = text
    }

    private fun refreshIdleNote() {
        val deep = Settings.isDeep(this)
        when {
            isRoot -> if (deep) {
                showNote("深度模式已开启：除 cache / code_cache 外，还会清理 WebView 与浏览器缓存子目录（Cache、Code Cache、GPUCache 等），不触碰 Cookies、Local Storage、IndexedDB 等登录数据。")
            } else {
                b.boxNote.visibility = View.GONE
            }
            pm.activeMode == PrivMode.SHIZUKU -> showNote("Shizuku（shell）权限无法按单个应用清理内部缓存（Android 9+ 系统限制）。将由系统接口统一清理全部应用的内部缓存，并逐个删除外部 cache 目录；全程不触碰应用数据。")
            else -> showNote("当前只能清理本应用缓存。请到「权限模式」开启 Root 或 Shizuku，即可清理其他应用的缓存。")
        }
    }

    private fun startScan() {
        if (scanning) return
        scanning = true
        val includeCode = isRoot && b.cbCodeCache.isChecked
        showBusy("正在扫描应用缓存…", if (isRoot) "统计 cache 目录实际占用" else "")
        pm.io.execute {
            val res = try {
                scanner.scan(pm, includeCode) { done, total ->
                    setBusyText("正在扫描应用缓存…", "$done / $total 个应用")
                }
            } catch (_: Throwable) {
                AppCacheScanner.Result(emptyList(), 0L, AppCacheScanner.Source.UNAVAILABLE, false)
            }
            runOnUiThread {
                scanning = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                items = res.apps
                selected.clear()
                if (isRoot) selected.addAll(items.map { it.pkg })
                val selectable = isRoot
                adapter = CacheAdapter(this, items, selectable, selected) { updateSummary() }
                b.rvCache.adapter = adapter
                b.tvCacheTotal.text = if (items.isEmpty() && res.source == AppCacheScanner.Source.UNAVAILABLE) "—" else formatBytes(res.totalCache)
                b.tvCacheCount.text = "${items.size} 个应用"
                if (pm.activeMode == PrivMode.SHIZUKU && res.source == AppCacheScanner.Source.EXTERNAL_DU) {
                    showNote("未获得「使用情况访问」权限，当前仅统计到外部缓存大小（/sdcard/Android/data/*/cache）。")
                } else if (items.isNotEmpty()) {
                    refreshIdleNote()
                }
                if (items.isEmpty()) {
                    b.tvCacheTotal.text = "0 B"
                    showNote(
                        when (pm.activeMode) {
                            PrivMode.NONE -> "当前只能清理本应用缓存。请到「权限模式」开启 Root 或 Shizuku。"
                            else -> "太干净了，没有发现可清理的缓存。"
                        }
                    )
                }
                updateSummary()
            }
        }
    }

    private fun selectAll(all: Boolean) {
        if (!isRoot) return
        selected.clear()
        if (all) selected.addAll(items.map { it.pkg })
        adapter?.notifyDataSetChanged()
        updateSummary()
    }

    private fun updateSummary() {
        val mode = pm.activeMode
        val total = items.sumOf { it.cacheBytes }
        val selBytes = items.filter { selected.contains(it.pkg) }.sumOf { it.cacheBytes }
        val btn = b.btnCleanCache as MaterialButton
        when {
            isRoot -> {
                val selList = items.filter { selected.contains(it.pkg) }
                val selCount = selList.size
                btn.isEnabled = selCount > 0 && !cleaning && items.isNotEmpty()
                val prefix = if (Settings.isDeep(this)) "深度清理" else "清理"
                btn.text = if (selCount == 0) "请选择要清理的应用" else "$prefix 选中 $selCount 个应用 · ${formatBytes(selBytes)}"
                btn.alpha = if (btn.isEnabled) 1f else 0.5f
            }
            mode == PrivMode.SHIZUKU -> {
                btn.isEnabled = items.isNotEmpty() && !cleaning
                btn.text = if (items.isEmpty()) "没有可清理的缓存" else "清理全部应用缓存 · ${formatBytes(total)}"
                btn.alpha = if (btn.isEnabled) 1f else 0.5f
            }
            else -> {
                btn.isEnabled = !cleaning
                btn.text = "清理本应用缓存"
                btn.alpha = 1f
            }
        }
        b.tvCacheTotal.text = when {
            items.isEmpty() && mode != PrivMode.NONE -> "0 B"
            else -> formatBytes(total)
        }
        b.tvSelectAll.visibility = if (isRoot) View.VISIBLE else View.GONE
        b.tvSelectNone.visibility = if (isRoot) View.VISIBLE else View.GONE
    }

    private fun doClean() {
        if (cleaning) return
        when {
            isRoot -> cleanRoot()
            pm.activeMode == PrivMode.SHIZUKU -> cleanShizuku()
            else -> cleanOwn()
        }
    }

    private fun cleanRoot() {
        val pkgs = items.filter { selected.contains(it.pkg) }.map { it.pkg }
        if (pkgs.isEmpty()) {
            Toast.makeText(this, "请先勾选要清理的应用", Toast.LENGTH_SHORT).show()
            return
        }
        cleaning = true
        updateSummary()
        val includeCode = b.cbCodeCache.isChecked
        val deep = Settings.isDeep(this)
        val beforeTotal = items.sumOf { it.cacheBytes }
        showBusy("正在清理缓存…", "${pkgs.size} 个应用" + if (deep) " · 深度" else "")
        pm.io.execute {
            val out = try { cleaner.cleanSelectedRoot(pm, pkgs, includeCode, deep) } catch (t: Throwable) {
                com.deepclean.app.model.CleanOutcome(0, 0, 1, t.message ?: "清理出错")
            }
            setBusyText("正在重新统计…", "")
            // 重新扫描时沿用同样的口径（是否含 code_cache），保证前后数字可比
            val after = try { scanner.scan(pm, includeCode) } catch (_: Throwable) { null }
            val freed = after?.let { (beforeTotal - it.totalCache).coerceAtLeast(0L) } ?: out.freedBytes
            runOnUiThread {
                cleaning = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                val realFreed = if (freed > 0) freed else out.freedBytes
                val msg = buildString {
                    append("已清理 ${formatBytes(realFreed)}")
                    append("（${out.okCount} 个应用）")
                    if (out.message.isNotBlank()) append("\n${out.message}")
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                if (after != null) {
                    applyScanResult(after, deep)
                    if (after.totalCache == 0L) {
                        showNote("已全部清理：没有发现可清理的缓存。")
                    } else if (freed == 0L && beforeTotal > 0) {
                        showNote("本次未减少可清理缓存：可能缓存正被运行中的应用立即重建，可稍后刷新重试。")
                    }
                } else {
                    startScan()
                }
                updateSummary()
            }
        }
    }

    private fun cleanShizuku() {
        if (items.isEmpty()) return
        val beforeTotal = items.sumOf { it.cacheBytes }
        val pkgs = items.map { it.pkg }
        cleaning = true
        updateSummary()
        showBusy("正在调用系统接口清理全部缓存…", "pm trim-caches + 外部 cache 目录")
        pm.io.execute {
            val out = try { cleaner.cleanAllShizuku(pm, pkgs) } catch (t: Throwable) {
                com.deepclean.app.model.CleanOutcome(0, 0, 1, t.message ?: "清理出错")
            }
            setBusyText("正在重新统计…", "")
            val after = try { scanner.scan(pm) } catch (_: Throwable) { null }
            val freed = after?.let { (beforeTotal - it.totalCache).coerceAtLeast(0L) } ?: out.freedBytes
            runOnUiThread {
                cleaning = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                val realFreed = if (freed > 0) freed else out.freedBytes
                val msg = buildString {
                    if (realFreed > 0) append("已清理 ${formatBytes(realFreed)}") else append("未能减少可清理缓存")
                    if (out.message.isNotBlank()) append("\n${out.message}")
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                if (after != null) {
                    applyScanResult(after, Settings.isDeep(this))
                    when {
                        out.message.isNotBlank() ->
                            showNote(out.message + "。仍已清理外部 cache 目录（${formatBytes(out.freedBytes)}）。")
                        after.totalCache == 0L ->
                            showNote("已全部清理：没有发现可清理的缓存。")
                        freed == 0L && beforeTotal > 0 ->
                            showNote("系统接口本次未减少可清理缓存：可能是当前 ROM 限制了 pm trim-caches（返回成功但未生效），或缓存正被运行中的应用立即重建。可改用 Root 模式逐应用清理。")
                    }
                } else {
                    startScan()
                }
                updateSummary()
            }
        }
    }

    private fun cleanOwn() {
        cleaning = true
        updateSummary()
        showBusy("正在清理本应用缓存…", "")
        pm.io.execute {
            val freed = try { cleaner.cleanOwn(pm) } catch (_: Throwable) { 0L }
            runOnUiThread {
                cleaning = false
                hideBusy()
                Toast.makeText(this, "已清理本应用缓存 ${formatBytes(freed)}", Toast.LENGTH_SHORT).show()
                startScan()
            }
        }
    }

    private fun applyScanResult(res: AppCacheScanner.Result, deep: Boolean) {
        items = res.apps
        selected.clear()
        if (isRoot) selected.addAll(items.map { it.pkg })
        adapter = CacheAdapter(this, items, isRoot, selected) { updateSummary() }
        b.rvCache.adapter = adapter
        b.tvCacheTotal.text = formatBytes(res.totalCache)
        b.tvCacheCount.text = "${items.size} 个应用"
        when {
            items.isEmpty() -> {
                b.tvCacheTotal.text = "0 B"
                showNote("太干净了，没有发现可清理的缓存。")
            }
            pm.activeMode == PrivMode.SHIZUKU -> showNote("Shizuku（shell）权限无法按单个应用清理内部缓存（Android 9+ 系统限制）。将由系统接口统一清理全部应用的内部缓存，并逐个删除外部 cache 目录；全程不触碰应用数据。")
            isRoot && deep -> showNote("深度模式已开启：除 cache / code_cache 外，还会清理 WebView 与浏览器缓存子目录（Cache、Code Cache、GPUCache 等），不触碰 Cookies、Local Storage、IndexedDB 等登录数据。")
            else -> b.boxNote.visibility = View.GONE
        }
        updateSummary()
    }

    // ------------------------------------------------------------ busy overlay

    private fun showBusy(title: String, sub: String) {
        b.tvBusy.text = title
        b.tvBusySub.text = sub
        b.overlayBusy.animate().cancel()
        b.overlayBusy.alpha = 0f
        b.overlayBusy.visibility = View.VISIBLE
        b.overlayBusy.animate().alpha(1f).setDuration(160).start()
    }

    private fun setBusyText(title: String, sub: String) {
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
}
