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
import com.deepclean.app.databinding.ActivityJunkBinding
import com.deepclean.app.engine.JunkCatalog
import com.deepclean.app.engine.JunkCleanSummary
import com.deepclean.app.engine.JunkEntry
import com.deepclean.app.engine.JunkRisk
import com.deepclean.app.engine.SystemJunkEngine
import com.deepclean.app.util.formatBytes
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class JunkActivity : AppCompatActivity() {

    private lateinit var b: ActivityJunkBinding
    private lateinit var pm: PrivilegeManager
    private val engine by lazy { SystemJunkEngine(this) }

    private var entries: List<JunkEntry> = emptyList()
    private val selected = HashSet<String>()
    private var scanning = false
    private var cleaning = false
    private var appliedMode: PrivMode? = null
    private var adapter: JunkAdapter? = null
    private var idleNote = ""
    private var lastDeep: Boolean = false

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
        b = ActivityJunkBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = !isNight, lightNavIcons = !isNight)
        b.header.root.applyTopInset(8)
        b.bottomBar.applyBottomInset(10)

        b.header.tvHeaderTitle.text = "系统垃圾"
        b.header.tvHeaderSub.text = "白名单目录 · 只清日志、缓存、临时文件与无主残留"
        b.header.tvHeaderAction.visibility = View.VISIBLE
        b.header.tvHeaderAction.text = "刷新"
        b.header.btnBack.setOnClickListener { finish() }
        b.header.tvHeaderAction.setOnClickListener { startScan() }

        b.rvJunk.layoutManager = LinearLayoutManager(this)
        b.rvJunk.itemAnimator = null
        b.btnCleanJunk.setOnClickListener { doClean() }
        b.btnEmptyAction.setOnClickListener {
            startActivity(Intent(this, PrivilegeActivity::class.java))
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
            pm.isRoot -> {
                val tag = if (mode == PrivMode.TEMP) "临时 Root 模式" else "Root 模式"
                b.tvJunkMode.text = if (deep) "$tag · 深度" else tag
                idleNote = "$tag：下方全部白名单目录均可清理。每一项只删除目录「内容」，不会删除系统目录本身，也不会触碰任何应用数据目录。" +
                        if (deep) " 深度模式已开启：额外包含包解析缓存、进程统计、厂商日志、全盘空目录/日志/回收站，以及默认勾选的安装包与已卸载残留。" else ""
            }
            mode == PrivMode.SHIZUKU -> {
                b.tvJunkMode.text = if (deep) "Shizuku 模式 · 深度" else "Shizuku 模式"
                idleNote = "Shizuku 模式：可清理 ADB 临时文件（/data/local/tmp）与存储垃圾（缩略图、下载目录残留等）；标灰的「需 Root」项（ANR、tombstone、系统日志等）需要 Root 模式。" +
                        if (deep) " 深度模式已开启：额外包含全盘空目录、存储卡日志/临时文件、回收站与残留目录。" else ""
            }
            else -> {
                b.tvJunkMode.text = "普通模式"
                idleNote = "当前为普通模式，无法访问系统目录。请到「权限模式」开启 Root 或 Shizuku。"
            }
        }
        showNote(idleNote)
        if (mode == PrivMode.NONE) {
            showEmpty(
                "开启权限，清理系统深层垃圾",
                "Root 或 Shizuku 模式可清理日志、崩溃转储、临时文件、缩略图等 ${JunkCatalog.visibleCount(deep)} 类系统与存储垃圾" +
                        if (deep) "（含深度模式额外项）" else "（首页可开启「深度模式」解锁更狠的 ${JunkCatalog.visibleCount(true)} 类）",
                true
            )
        } else if (entries.isEmpty()) {
            b.boxEmpty.visibility = View.GONE
        }
        updateSummary()
    }

    private fun showEmpty(title: String, desc: String, showAction: Boolean) {
        b.boxEmpty.visibility = View.VISIBLE
        b.tvEmptyTitle.text = title
        b.tvEmptyDesc.text = desc
        b.btnEmptyAction.visibility = if (showAction) View.VISIBLE else View.GONE
    }

    private fun showNote(text: String) {
        b.boxNote.visibility = View.VISIBLE
        b.tvNote.text = text
    }

    private fun startScan() {
        if (scanning) return
        val mode = pm.activeMode
        if (mode == PrivMode.NONE) {
            entries = emptyList()
            selected.clear()
            buildRows()
            updateSummary()
            return
        }
        scanning = true
        val deep = Settings.isDeep(this)
        showBusy("正在扫描系统垃圾…", if (deep) "标准 + 深度白名单" else "")
        pm.io.execute {
            val list = try {
                engine.scan(pm, deep) { done, total ->
                    setBusyText("正在扫描系统垃圾…", "$done / $total 项")
                }
            } catch (_: Throwable) {
                emptyList()
            }
            runOnUiThread {
                scanning = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                entries = list
                selected.clear()
                list.filter { it.available && it.hasContent && (if (deep) it.def.deepOn else it.def.defaultOn) }.forEach { selected.add(it.def.id) }
                buildRows()
                updateSummary()
            }
        }
    }

    private fun buildRows() {
        val rows = ArrayList<JunkRow>()
        for (group in listOf(JunkCatalog.GROUP_SYSTEM, JunkCatalog.GROUP_STORAGE)) {
            val g = entries.filter { it.def.group == group }
            if (g.isNotEmpty()) {
                rows.add(JunkRow.Header(group))
                g.forEach { rows.add(JunkRow.Item(it)) }
            }
        }
        if (rows.isEmpty()) {
            b.rvJunk.adapter = null
            if (pm.activeMode != PrivMode.NONE) {
                showEmpty("非常干净", "没有发现可清理的系统或存储垃圾", false)
            }
        } else if (pm.activeMode != PrivMode.NONE) {
            b.boxEmpty.visibility = View.GONE
            adapter = JunkAdapter(this, rows, selected) { updateSummary() }
            b.rvJunk.adapter = adapter
        } else {
            b.rvJunk.adapter = null
        }
    }

    private fun updateSummary() {
        val mode = pm.activeMode
        val avail = entries.filter { it.available }
        val totalBytes = avail.sumOf { it.bytes }
        val selEntries = entries.filter { selected.contains(it.def.id) && it.available && it.hasContent }
        val selBytes = selEntries.sumOf { it.bytes }

        b.tvJunkTotal.text = if (mode == PrivMode.NONE) "—" else if (entries.isEmpty() && scanning) "…" else formatBytes(totalBytes)
        b.tvJunkCount.text = if (mode == PrivMode.NONE) "需要权限" else "${avail.count { it.hasContent }} 项有内容"

        val btn = b.btnCleanJunk as MaterialButton
        when {
            mode == PrivMode.NONE -> {
                btn.text = "需要 Root 或 Shizuku 权限"
                btn.isEnabled = true
                btn.alpha = 0.85f
            }
            selEntries.isEmpty() -> {
                btn.text = "未选择可清理项"
                btn.isEnabled = false
                btn.alpha = 0.5f
            }
            else -> {
                btn.text = "清理选中 ${selEntries.size} 项 · ${formatBytes(selBytes)}"
                btn.isEnabled = !cleaning
                btn.alpha = if (btn.isEnabled) 1f else 0.5f
            }
        }
    }

    private fun doClean() {
        if (cleaning) return
        if (pm.activeMode == PrivMode.NONE) {
            MaterialAlertDialogBuilder(this)
                .setTitle("需要更高权限")
                .setMessage("清理系统目录需要 Root 或 Shizuku（shell）权限。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去设置权限") { _, _ ->
                    startActivity(Intent(this, PrivilegeActivity::class.java))
                }
                .show()
            return
        }
        val sel = entries.filter { selected.contains(it.def.id) && it.available && it.hasContent }
        if (sel.isEmpty()) return
        val careful = sel.filter { it.def.risk == JunkRisk.CAREFUL }
        if (careful.isNotEmpty()) {
            val msg = careful.joinToString("\n\n") { "· ${it.def.title}\n  ${it.def.desc}" }
            MaterialAlertDialogBuilder(this)
                .setTitle("确认清理这些项目？")
                .setMessage(msg)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认清理") { _, _ -> performClean(sel) }
                .show()
        } else {
            performClean(sel)
        }
    }

    private fun performClean(sel: List<JunkEntry>) {
        cleaning = true
        updateSummary()
        showBusy("正在清理…", "${sel.size} 项")
        pm.io.execute {
            val sum: JunkCleanSummary = try {
                engine.clean(pm, sel)
            } catch (_: Throwable) {
                JunkCleanSummary(0L, emptyList(), sel.map { it.def.title })
            }
            setBusyText("正在重新扫描…", "")
            val deep = Settings.isDeep(this)
            val list = try {
                engine.scan(pm, deep)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                cleaning = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    "已清理 ${formatBytes(sum.freedBytes)}（${sum.cleanedTitles.size} 项）",
                    Toast.LENGTH_LONG
                ).show()
                if (list != null) {
                    entries = list
                    val validIds = list.filter {
                        it.available && it.hasContent && (if (deep) it.def.deepOn else it.def.defaultOn)
                    }.map { it.def.id }.toSet()
                    selected.retainAll(validIds)
                    buildRows()
                    updateSummary()
                    if (sum.errors.isNotEmpty()) {
                        showNote("以下项目未能清理：${sum.errors.joinToString("、")}。$idleNote")
                    } else {
                        showNote(idleNote)
                    }
                } else {
                    startScan()
                }
            }
        }
    }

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
