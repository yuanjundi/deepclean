package com.deepclean.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.deepclean.app.R
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.Settings
import com.deepclean.app.databinding.ActivityBoostBinding
import com.deepclean.app.engine.BoostEngine
import com.deepclean.app.util.formatBytes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

class BoostActivity : AppCompatActivity() {

    private lateinit var b: ActivityBoostBinding
    private lateinit var pm: PrivilegeManager
    private val boost = BoostEngine()
    private var working = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBoostBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = !isNight, lightNavIcons = !isNight)
        b.header.root.applyTopInset(8)
        b.scroll.applyBottomInset(12)

        b.header.tvHeaderTitle.text = "一键加速"
        b.header.tvHeaderSub.text = "清理后台 · 释放内存 · 存储优化"
        b.header.btnBack.setOnClickListener { finish() }

        b.btnBoostAll.setOnClickListener { boostAll() }
        b.btnKill.setOnClickListener { killBackground() }
        b.btnLog.setOnClickListener { clearLogcat() }
        b.btnDrop.setOnClickListener { dropCaches() }
        b.btnTrim.setOnClickListener { fstrim() }
        b.btnForceStop.setOnClickListener { forceStop() }

        refreshMem()
        pm.refreshAsync { runOnUiThread { } }
    }

    override fun onResume() {
        super.onResume()
        refreshMem()
        pm.refreshAsync { runOnUiThread { } }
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

    private fun requireElevated(what: String): Boolean {
        if (pm.activeMode != PrivMode.NONE) return true
        MaterialAlertDialogBuilder(this)
            .setTitle("需要更高权限")
            .setMessage("「$what」需要 Root 或 Shizuku（shell）权限。")
            .setNegativeButton("取消", null)
            .setPositiveButton("去设置权限") { _, _ ->
                startActivity(Intent(this, PrivilegeActivity::class.java))
            }
            .show()
        return false
    }

    private fun requireRoot(what: String): Boolean {
        if (pm.isRoot) return true
        if (pm.activeMode == PrivMode.NONE) return requireElevated(what).let { false }
        MaterialAlertDialogBuilder(this)
            .setTitle("需要 Root 权限")
            .setMessage("「$what」需要写入内核参数，Shizuku 提供的 shell 权限无法做到，请切换到 Root 模式，或在「内置 Root 管理器」中启用内部临时 Root。")
            .setNegativeButton("取消", null)
            .setNeutralButton("内部 Root 获取") { _, _ ->
                startActivity(Intent(this, RootManagerActivity::class.java).putExtra(RootManagerActivity.EXTRA_AUTO_TEMP, true))
            }
            .setPositiveButton("去设置权限") { _, _ ->
                startActivity(Intent(this, PrivilegeActivity::class.java))
            }
            .show()
        return false
    }

    private fun runAction(busyTitle: String, target: TextView, work: () -> String) {
        if (working) return
        working = true
        showBusy(busyTitle, "")
        pm.io.execute {
            val res = try {
                work()
            } catch (t: Throwable) {
                "出错：${t.message ?: "未知"}"
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                working = false
                hideBusy()
                refreshMem()
                target.visibility = View.VISIBLE
                target.text = res
            }
        }
    }

    private fun killBackground() {
        if (!requireElevated("清理后台进程")) return
        runAction("正在清理后台进程…", b.tvKillResult) {
            val (ok, deltaKb) = boost.killBackground(pm)
            if (ok) "已结束可回收的后台进程，可用内存 +${formatBytes(deltaKb * 1024L)}"
            else "执行失败：权限不足"
        }
    }

    private fun clearLogcat() {
        if (!requireElevated("清理日志缓冲区")) return
        runAction("正在清空日志缓冲区…", b.tvLogResult) {
            if (boost.clearLogcat(pm)) "日志缓冲区已清空"
            else "执行失败：权限不足"
        }
    }

    private fun dropCaches() {
        if (!requireRoot("释放页面缓存")) return
        runAction("正在释放页面缓存…", b.tvDropResult) {
            val before = boost.readMem().availKb
            val ok = boost.dropCaches(pm)
            try { Thread.sleep(300) } catch (_: InterruptedException) { }
            val after = boost.readMem().availKb
            if (ok) "页缓存已释放，可用内存 +${formatBytes((after - before).coerceAtLeast(0L) * 1024L)}"
            else "执行失败"
        }
    }

    private fun fstrim() {
        if (!requireElevated("文件系统 TRIM")) return
        runAction("正在执行 FSTRIM…", b.tvTrimResult) {
            val r = boost.fstrim(pm)
            if (r == "完成") "TRIM 完成，闪存已回收无效数据块" else "未成功：$r"
        }
    }

    private fun forceStop() {
        if (!requireElevated("强力清理后台")) return
        if (!Settings.isDeep(this)) {
            MaterialAlertDialogBuilder(this)
                .setTitle("需要开启深度模式")
                .setMessage("强力清理后台属于「深度模式」功能。请先回到首页打开「深度模式」开关，再回来执行。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        runAction("正在强力停用后台应用…", b.tvForceResult) {
            val (n, deltaKb) = boost.forceStopThirdParty(this@BoostActivity, pm)
            "已强力停用 $n 个第三方应用，可用内存 +${formatBytes(deltaKb * 1024L)}"
        }
    }

    private fun boostAll() {
        if (working) return
        if (!requireElevated("一键加速")) return
        working = true
        val deep = Settings.isDeep(this)
        showBusy("正在一键加速…", if (deep) "日志缓冲 · 后台进程 · 强力停用 · 页缓存 · FSTRIM" else "日志缓冲 · 后台进程 · 页缓存 · FSTRIM")
        pm.io.execute {
            val logOk = try { boost.clearLogcat(pm) } catch (_: Throwable) { false }
            setBusyText("正在清理后台进程…", "")
            val (killOk, deltaKb) = try { boost.killBackground(pm) } catch (_: Throwable) { false to 0L }
            var forceCount = 0
            if (deep) {
                setBusyText("正在强力停用后台应用…", "保留微信/QQ/桌面/输入法")
                forceCount = try { boost.forceStopThirdParty(this@BoostActivity, pm).first } catch (_: Throwable) { 0 }
            }
            var dropOk = false
            var dropDelta = 0L
            if (pm.isRoot) {
                setBusyText("正在释放页缓存…", "")
                val before = boost.readMem().availKb
                dropOk = try { boost.dropCaches(pm) } catch (_: Throwable) { false }
                try { Thread.sleep(300) } catch (_: InterruptedException) { }
                dropDelta = (boost.readMem().availKb - before).coerceAtLeast(0L)
            }
            setBusyText("正在执行 FSTRIM…", "")
            val trim = try { boost.fstrim(pm) } catch (_: Throwable) { "失败" }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                working = false
                hideBusy()
                refreshMem()
                b.tvLogResult.visibility = View.VISIBLE
                b.tvLogResult.text = if (logOk) "日志缓冲区已清空" else "跳过（权限不足）"
                b.tvKillResult.visibility = View.VISIBLE
                b.tvKillResult.text = if (killOk) "后台进程已清理，可用内存 +${formatBytes(deltaKb * 1024L)}" else "跳过（权限不足）"
                b.tvDropResult.visibility = View.VISIBLE
                b.tvDropResult.text = when {
                    !pm.isRoot -> "需要 Root，已跳过"
                    dropOk -> "页缓存已释放，可用内存 +${formatBytes(dropDelta * 1024L)}"
                    else -> "执行失败"
                }
                b.tvTrimResult.visibility = View.VISIBLE
                b.tvTrimResult.text = if (trim == "完成") "TRIM 完成" else "未成功：$trim"
                b.tvForceResult.visibility = View.VISIBLE
                b.tvForceResult.text = if (deep) "已强力停用 $forceCount 个第三方应用（保留微信/QQ/桌面/输入法）" else "深度模式未开启，已跳过"
                Toast.makeText(this, "加速完成，当前可用内存 ${formatBytes(boost.readMem().availKb * 1024L)}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showBusy(title: String, sub: String) {
        b.tvBusy.text = title
        b.tvBusySub.text = sub
        b.overlayBusy.visibility = View.VISIBLE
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
        b.overlayBusy.visibility = View.GONE
    }
}
