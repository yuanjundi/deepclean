package com.deepclean.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.deepclean.app.databinding.ActivityKillBinding
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.engine.BoostEngine
import com.deepclean.app.engine.KillEngine
import com.deepclean.app.util.formatBytes
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

/**
 * 「杀后台」独立页面：
 *  与「深度模式 / 一键清理」完全解耦，只做杀后台这一件事。
 *  - 应用清单与进程列表均通过提权 shell 获取（pm list packages + ps），不用系统自带应用列表；
 *  - 默认勾选当前所有可结束的第三方后台应用，一键 force-stop；
 *  - 保留微信/QQ/企业通讯/桌面/输入法；只结束进程，不清除任何数据。
 */
class KillActivity : AppCompatActivity() {

    private lateinit var b: ActivityKillBinding
    private lateinit var pm: PrivilegeManager
    private val boost = BoostEngine()
    private val engine by lazy { KillEngine(this) }

    private var apps: List<KillEngine.BgApp> = emptyList()
    private val selected = HashSet<String>()
    private var adapter: KillAdapter? = null
    private var loading = false
    private var working = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityKillBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = !isNight, lightNavIcons = !isNight)
        b.header.root.applyTopInset(8)
        b.scroll.applyBottomInset(12)

        b.header.tvHeaderTitle.text = "杀后台"
        b.header.tvHeaderSub.text = "独立功能 · 只结束进程，不清除任何数据"
        b.header.btnBack.setOnClickListener { finish() }

        b.rvBg.layoutManager = LinearLayoutManager(this)
        b.rvBg.itemAnimator = null

        b.btnKill.setOnClickListener { killSelected() }
        b.btnKillCached.setOnClickListener { killCached() }
        b.btnEmptyAction.setOnClickListener {
            if (pm.activeMode == PrivMode.NONE) {
                startActivity(Intent(this, PrivilegeActivity::class.java))
            } else {
                refreshApps()
            }
        }

        refreshMem()
        updateUi()
    }

    override fun onResume() {
        super.onResume()
        refreshMem()
        pm.refreshAsync {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshMem()
                refreshApps()
            }
        }
    }

    private fun refreshMem() {
        val m = boost.readMem()
        if (m.totalKb > 0) {
            val usedPct = ((1f - m.availKb.toFloat() / m.totalKb.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            b.tvMemAvail.text = formatBytes(m.availKb * 1024L)
            b.tvMemSub.text = "共 ${formatBytes(m.totalKb * 1024L)} · 已用 $usedPct%"
            b.barMem.setProgressCompat(usedPct, true)
        }
    }

    private fun refreshApps() {
        val mode = pm.activeMode
        if (mode == PrivMode.NONE) {
            apps = emptyList()
            selected.clear()
            adapter = null
            b.rvBg.adapter = null
            showEmpty(
                "需要 Root 或 Shizuku 权限",
                "杀后台需要提权 shell 读取进程并结束后台应用。请先开启 Root / 临时 Root / Shizuku。",
                "去设置权限"
            )
            updateUi()
            return
        }
        if (loading || working) return
        loading = true
        b.tvBgCount.text = "读取中…"
        updateUi()
        pm.io.execute {
            val snap = try { engine.backgroundThirdParty(pm) } catch (_: Throwable) {
                KillEngine.Snapshot(emptyList(), 0L)
            }
            runOnUiThread {
                loading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                apps = snap.apps
                selected.clear()
                selected.addAll(apps.map { it.pkg })
                adapter = KillAdapter(this, apps, selected) { updateUi() }
                b.rvBg.adapter = adapter
                if (apps.isEmpty()) {
                    showEmpty("没有可结束的后台应用", "当前没有正在运行的第三方后台应用（微信/QQ/桌面/输入法等已自动保留）。", "刷新")
                } else {
                    b.boxEmpty.visibility = View.GONE
                }
                updateUi()
            }
        }
    }

    private fun showEmpty(title: String, desc: String, action: String) {
        b.boxEmpty.visibility = View.VISIBLE
        b.tvEmptyTitle.text = title
        b.tvEmptyDesc.text = desc
        b.btnEmptyAction.visibility = View.VISIBLE
        b.btnEmptyAction.text = action
    }

    private fun updateUi() {
        val selApps = apps.filter { selected.contains(it.pkg) }
        val selMemKb = selApps.sumOf { it.memKb }
        val btn = b.btnKill as MaterialButton
        val elevated = pm.activeMode != PrivMode.NONE
        when {
            !elevated -> {
                btn.text = "需要 Root 或 Shizuku 权限"
                btn.isEnabled = false
                btn.alpha = 0.6f
            }
            working || loading -> {
                btn.text = if (loading) "正在读取后台应用…" else "正在处理…"
                btn.isEnabled = false
                btn.alpha = 0.6f
            }
            selApps.isEmpty() -> {
                btn.text = if (apps.isEmpty()) "一键杀后台" else "请选择要结束的应用"
                btn.isEnabled = false
                btn.alpha = 0.55f
            }
            else -> {
                btn.text = "结束选中 ${selApps.size} 个应用" + if (selMemKb > 0) " · 约占 ${formatBytes(selMemKb * 1024L)}" else ""
                btn.isEnabled = true
                btn.alpha = 1f
            }
        }
        b.btnKillCached.isEnabled = elevated && !working && !loading
        b.btnKillCached.alpha = if (b.btnKillCached.isEnabled) 1f else 0.5f
        b.tvBgCount.text = when {
            !elevated -> "需要权限"
            loading -> "读取中…"
            else -> "${apps.size} 个在后台 · 已选 ${selApps.size}"
        }
        b.tvKillHint.text = if (elevated && apps.isNotEmpty())
            "已勾选 ${selApps.size}/${apps.size} 个后台应用 · 保留微信/QQ/桌面/输入法"
        else
            "只结束后台进程，不清除任何数据；保留微信/QQ/桌面/输入法"
    }

    private fun killSelected() {
        if (working) return
        if (pm.activeMode == PrivMode.NONE) {
            requireElevatedDialog("杀后台")
            return
        }
        val pkgs = apps.filter { selected.contains(it.pkg) }.map { it.pkg }
        if (pkgs.isEmpty()) {
            Toast.makeText(this, "请先勾选要结束的应用", Toast.LENGTH_SHORT).show()
            return
        }
        if (pkgs.size > 12) {
            MaterialAlertDialogBuilder(this)
                .setTitle("确认结束 ${pkgs.size} 个后台应用？")
                .setMessage("将对这些应用执行 am force-stop：只结束进程，不清除登录信息、聊天记录或缓存。\n\n保留：微信、QQ、TIM、企业微信、钉钉、飞书、桌面、默认输入法和本应用。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认结束") { _, _ -> doKill(pkgs) }
                .show()
        } else {
            doKill(pkgs)
        }
    }

    private fun doKill(pkgs: List<String>) {
        working = true
        updateUi()
        showBusy("正在结束后台应用…", "${pkgs.size} 个应用")
        pm.io.execute {
            val (count, deltaKb) = try { engine.kill(pm, pkgs) } catch (_: Throwable) { 0 to 0L }
            val snap = try { engine.backgroundThirdParty(pm) } catch (_: Throwable) { KillEngine.Snapshot(emptyList(), 0L) }
            runOnUiThread {
                working = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshMem()
                apps = snap.apps
                selected.clear()
                selected.addAll(apps.map { it.pkg })
                adapter = KillAdapter(this, apps, selected) { updateUi() }
                b.rvBg.adapter = adapter
                if (apps.isEmpty()) {
                    b.tvBgCount.text = "0 个在后台 · 已选 0"
                    showEmpty("后台已清空", "已没有正在运行的第三方后台应用。已保留微信/QQ/桌面/输入法等。", "刷新")
                } else {
                    b.boxEmpty.visibility = View.GONE
                }
                b.cardResult.visibility = View.VISIBLE
                b.tvResultTitle.text = "已结束 $count 个后台应用"
                val memNow = boost.readMem().availKb
                b.tvResultDetail.text = buildString {
                    append("可用内存 +${formatBytes(deltaKb * 1024L)}")
                    append(" · 当前可用 ${formatBytes(memNow * 1024L)}")
                    append("\n只结束进程，未清除任何应用数据")
                }
                updateUi()
            }
        }
    }

    private fun killCached() {
        if (working) return
        if (pm.activeMode == PrivMode.NONE) {
            requireElevatedDialog("温和清理后台")
            return
        }
        working = true
        updateUi()
        showBusy("正在清理可回收进程…", "am kill-all")
        pm.io.execute {
            val (ok, deltaKb) = try { engine.killCached(pm) } catch (_: Throwable) { false to 0L }
            runOnUiThread {
                working = false
                hideBusy()
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshMem()
                b.cardResult.visibility = View.VISIBLE
                b.tvResultTitle.text = if (ok) "温和清理完成" else "执行失败：权限不足"
                b.tvResultDetail.text = if (ok)
                    "已结束系统标记为可回收的缓存进程 · 可用内存 +${formatBytes(deltaKb * 1024L)}"
                else "am kill-all 未能执行，请检查 Root / Shizuku 权限"
                updateUi()
            }
        }
    }

    private fun requireElevatedDialog(what: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("需要更高权限")
            .setMessage("「$what」需要 Root 或 Shizuku（shell）权限。")
            .setNegativeButton("取消", null)
            .setNeutralButton("内部 Root 获取") { _, _ ->
                startActivity(Intent(this, RootManagerActivity::class.java).putExtra(RootManagerActivity.EXTRA_AUTO_TEMP, true))
            }
            .setPositiveButton("去设置权限") { _, _ ->
                startActivity(Intent(this, PrivilegeActivity::class.java))
            }
            .show()
    }

    private fun showBusy(title: String, sub: String) {
        b.tvBusy.text = title
        b.tvBusySub.text = sub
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
