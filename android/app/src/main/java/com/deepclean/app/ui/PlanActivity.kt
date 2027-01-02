package com.deepclean.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.databinding.ActivityPlanBinding
import com.deepclean.app.engine.AppCleanPlans
import com.deepclean.app.engine.PlanScanResult
import com.deepclean.app.engine.PlanUsage
import com.deepclean.app.util.formatBytes
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 「针对性清理」页：常用软件专属清理计划。
 * 每个软件一个计划（微信 / QQ / 抖音 / 淘宝 / 浏览器 / 游戏等），只清理缓存语义目录，
 * 不碰聊天记录、图片/视频原文件、账号登录信息、数据库。
 */
class PlanActivity : AppCompatActivity() {

    private lateinit var b: ActivityPlanBinding
    private lateinit var pm: PrivilegeManager

    private var allUsage: List<PlanUsage> = emptyList()
    private var items: List<PlanUsage> = emptyList()
    private val selected = HashSet<String>()
    private var adapter: PlanAdapter? = null
    private var scanning = false
    private var working = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPlanBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = !isNight, lightNavIcons = !isNight)
        b.header.root.applyTopInset(8)
        b.scroll.applyBottomInset(12)

        b.header.tvHeaderTitle.text = "针对性清理"
        b.header.tvHeaderSub.text = "常用软件专属清理计划 · 不碰聊天记录与登录信息"
        b.header.btnBack.setOnClickListener { finish() }

        b.rvPlans.layoutManager = LinearLayoutManager(this)
        b.rvPlans.itemAnimator = null

        b.btnCleanPlans.setOnClickListener { confirmClean() }
        b.btnEmptyAction.setOnClickListener {
            if (pm.activeMode == PrivMode.NONE) {
                startActivity(Intent(this, PrivilegeActivity::class.java))
            } else {
                refresh()
            }
        }

        updateUi()
    }

    override fun onResume() {
        super.onResume()
        pm.refreshAsync {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refresh()
            }
        }
    }

    private fun refresh() {
        if (scanning || working) return
        val mode = pm.activeMode
        if (mode == PrivMode.NONE) {
            allUsage = emptyList()
            items = emptyList()
            selected.clear()
            adapter = null
            b.rvPlans.adapter = null
            showEmpty(
                "需要 Root 或 Shizuku 权限",
                "针对常用软件的清理计划需要提权 shell 读取缓存目录并清理。请先开启 Root / 临时 Root / Shizuku。",
                "去设置权限"
            )
            updateUi()
            return
        }
        scanning = true
        b.tvPlanCount.text = "扫描中…"
        b.tvPlanSub.text = "正在按应用统计可清理缓存…"
        updateUi()
        pm.io.execute {
            val res = try { AppCleanPlans.scan(this, pm) } catch (_: Throwable) {
                PlanScanResult(emptyList(), true, 0L)
            }
            runOnUiThread {
                scanning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                applyScan(res)
            }
        }
    }

    private fun applyScan(res: PlanScanResult) {
        allUsage = res.usage
        items = res.usage.filter { it.bytes > 0 }
        selected.clear()
        selected.addAll(items.map { it.plan.pkg })
        adapter = PlanAdapter(this, items, selected) { updateUi() }
        b.rvPlans.adapter = adapter
        if (items.isEmpty()) {
            val installedCount = allUsage.size
            if (res.available && installedCount > 0) {
                showEmpty(
                    "常用软件都很干净",
                    "已检查 $installedCount 个已安装的常用软件，没有发现可清理的缓存。",
                    "刷新"
                )
            } else if (res.available) {
                showEmpty(
                    "未检测到常用软件",
                    "当前设备上没有安装内置清理计划覆盖的常用软件（微信 / QQ / 抖音 / 淘宝 / 支付宝 / 浏览器 / 游戏等）。",
                    "刷新"
                )
            } else {
                showEmpty("读取失败", "无法读取应用列表，请确认提权 shell 可用后点刷新重试。", "刷新")
            }
        } else {
            b.boxEmpty.visibility = View.GONE
        }
        updateUi()
    }

    private fun showEmpty(title: String, desc: String, action: String) {
        b.boxEmpty.visibility = View.VISIBLE
        b.tvEmptyTitle.text = title
        b.tvEmptyDesc.text = desc
        b.btnEmptyAction.visibility = View.VISIBLE
        b.btnEmptyAction.text = action
    }

    private fun updateUi() {
        val elevated = pm.activeMode != PrivMode.NONE
        val sel = items.filter { selected.contains(it.plan.pkg) }
        val selBytes = sel.sumOf { it.bytes }
        val totalBytes = items.sumOf { it.bytes }
        val installedCount = allUsage.size
        val btn = b.btnCleanPlans as MaterialButton

        b.tvPlanTotal.text = when {
            !elevated -> "—"
            scanning -> "…"
            items.isNotEmpty() -> formatBytes(totalBytes)
            else -> "0 B"
        }
        b.tvPlanSub.text = when {
            !elevated -> "开启 Root / Shizuku 后可用"
            scanning -> "正在读取已安装的常用软件…"
            installedCount == 0 -> "未检测到已安装的常用软件"
            else -> "命中 $installedCount 个已安装常用软件 · ${items.size} 个有可清理缓存"
        }
        b.tvPlanCount.text = when {
            !elevated -> "需要权限"
            scanning -> "扫描中…"
            else -> "${items.size} 个可清理 · 已选 ${sel.size}"
        }
        when {
            !elevated -> {
                btn.text = "需要 Root 或 Shizuku 权限"
                btn.isEnabled = false
                btn.alpha = 0.6f
            }
            scanning || working -> {
                btn.text = if (scanning) "正在扫描常用软件…" else "正在执行清理计划…"
                btn.isEnabled = false
                btn.alpha = 0.6f
            }
            sel.isEmpty() -> {
                btn.text = if (items.isEmpty()) "没有可清理的常用软件缓存" else "请选择要清理的软件"
                btn.isEnabled = false
                btn.alpha = 0.55f
            }
            else -> {
                btn.text = "清理选中 ${sel.size} 个软件 · ${formatBytes(selBytes)}"
                btn.isEnabled = true
                btn.alpha = 1f
            }
        }
        b.tvPlanHint.text = if (elevated && sel.isNotEmpty())
            "将清理 ${sel.size} 个软件的缓存计划 · 不碰聊天记录 / 登录信息 / 数据库"
        else
            "逐应用按白名单清理缓存 · 不碰聊天记录、登录信息与数据库"
    }

    private fun confirmClean() {
        if (working || scanning) return
        if (pm.activeMode == PrivMode.NONE) {
            startActivity(Intent(this, PrivilegeActivity::class.java))
            return
        }
        val sel = items.filter { selected.contains(it.plan.pkg) }
        if (sel.isEmpty()) return
        val list = sel.joinToString("\n") { "· ${it.plan.name}（${it.plan.category}）  ${formatBytes(it.bytes)}\n  只清：${it.plan.features}" }
        MaterialAlertDialogBuilder(this)
            .setTitle("执行清理计划（${sel.size} 个软件）")
            .setMessage("$list\n\n${sel.joinToString("、") { it.plan.name }} 的聊天记录、图片/视频原文件、离线下载、账号登录信息、数据库、Cookie 一律不动；只清理上述缓存类目录内容，清理后由应用按需重建。")
            .setNegativeButton("取消", null)
            .setPositiveButton("开始清理") { _, _ -> doClean(sel) }
            .show()
    }

    private fun doClean(sel: List<PlanUsage>) {
        working = true
        updateUi()
        val pkgs = sel.map { it.plan.pkg }
        val names = sel.joinToString("、") { it.plan.name }
        showBusy("正在执行清理计划…", "${sel.size} 个常用软件")
        pm.io.execute {
            val res = try { AppCleanPlans.clean(this, pm, pkgs) } catch (_: Throwable) {
                com.deepclean.app.engine.PlanCleanResult(0L, 0)
            }
            val after = try { AppCleanPlans.scan(this, pm) } catch (_: Throwable) {
                PlanScanResult(emptyList(), true, 0L)
            }
            runOnUiThread {
                working = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                applyScan(after)
                b.cardResult.visibility = View.VISIBLE
                b.tvResultTitle.text = if (res.freedBytes > 0) "本次按计划清理 ${formatBytes(res.freedBytes)}" else "本次未减少可清理缓存"
                b.tvResultDetail.text = buildString {
                    append("涉及 ${res.cleanedApps} 个常用软件：$names")
                    append("\n已清理的均为缓存类目录，聊天记录 / 图片原文件 / 登录信息 / 数据库未触碰")
                    if (after.totalBytes > 0) append("\n剩余可清理 ${formatBytes(after.totalBytes)}（缓存可能被运行中的应用立即重建，可稍后刷新）")
                }
                Toast.makeText(
                    this,
                    if (res.freedBytes > 0) "已按计划清理 ${res.cleanedApps} 个常用软件 ${formatBytes(res.freedBytes)}" else "已执行清理计划",
                    Toast.LENGTH_LONG
                ).show()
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

    private fun hideBusy() {
        b.overlayBusy.animate().cancel()
        b.overlayBusy.alpha = 1f
        b.overlayBusy.visibility = View.GONE
    }
}
