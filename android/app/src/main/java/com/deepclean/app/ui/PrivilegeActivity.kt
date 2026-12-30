package com.deepclean.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.deepclean.app.R
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.RootTools
import com.deepclean.app.core.ShizukuState
import com.deepclean.app.databinding.ActivityPrivilegeBinding
import com.google.android.material.card.MaterialCardView

class PrivilegeActivity : AppCompatActivity() {

    private lateinit var b: ActivityPrivilegeBinding
    private lateinit var pm: PrivilegeManager

    private val listener: () -> Unit = { runOnUiThread { updateUi() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPrivilegeBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = !isNight, lightNavIcons = !isNight)
        b.header.root.applyTopInset(8)
        b.scroll.applyBottomInset(16)

        b.header.tvHeaderTitle.text = "权限与模式"
        b.header.tvHeaderSub.text = "清理能力取决于授予的权限"
        b.header.btnBack.setOnClickListener { finish() }

        b.tvCapability.text = buildString {
            append("● Root 模式 / 临时 Root 模式：全部功能（uid 0）\n")
            append("  逐应用清理内部 / 外部 cache、code_cache、系统日志目录、存储垃圾，以及页缓存、TRIM、后台清理\n")
            append("● Shizuku 模式：shell 权限（uid 2000）\n")
            append("  可访问的系统日志目录、外部 cache + 系统接口统一清理全部应用内部缓存、存储垃圾、后台清理 / 日志缓冲 / TRIM\n")
            append("● 普通模式：最小权限\n")
            append("  仅本应用缓存、存储与内存信息查看\n")
            append("● 内置 Root 管理器\n")
            append("  自动检测 Magisk / KernelSU / APatch / su 与内核版本；无 Root 时提供「内部 Root 获取（临时 Root）」：需先授权 Shizuku，按内核自动匹配已知漏洞并逐个尝试、失败自动换下一个")
        }

        b.cardRoot.setOnClickListener { choose("root") }
        b.cardRootMgr.setOnClickListener { startActivity(Intent(this, RootManagerActivity::class.java)) }
        b.cardShizuku.setOnClickListener { choose("shizuku") }
        b.cardNone.setOnClickListener { choose("none") }
        b.btnShizukuAuth.setOnClickListener { onAuthClick() }
        b.btnShizukuOpen.setOnClickListener { onOpenShizuku() }

        pm.addListener(listener)
        updateUi()
        pm.refreshAsync { runOnUiThread { updateUi() } }
    }

    override fun onResume() {
        super.onResume()
        updateUi()
        pm.refreshAsync { runOnUiThread { updateUi() } }
    }

    override fun onDestroy() {
        pm.removeListener(listener)
        super.onDestroy()
    }

    private fun choose(mode: String) {
        if (pm.prefMode == mode && pm.lastMode == mode) {
            if (mode == "root") pm.recheckRootAsync { runOnUiThread { updateUi() } }
            return
        }
        pm.prefMode = mode
        when (mode) {
            "root" -> {
                Toast.makeText(this, "正在检测 Root…", Toast.LENGTH_SHORT).show()
                pm.recheckRootAsync { runOnUiThread { updateUi(); toastResult() } }
            }
            else -> pm.refreshAsync { runOnUiThread { updateUi(); toastResult() } }
        }
    }

    private fun toastResult() {
        if (pm.prefMode == "root" && !pm.isRoot) {
            Toast.makeText(this, "未检测到可用的 Root（su），已保持当前可用模式", Toast.LENGTH_LONG).show()
        } else if (pm.prefMode == "shizuku" && pm.activeMode != PrivMode.SHIZUKU) {
            Toast.makeText(this, "Shizuku 未授权或服务未运行", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "已切换：${modeName(pm.activeMode)}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun modeName(m: PrivMode): String = when (m) {
        PrivMode.ROOT -> "Root 模式"
        PrivMode.TEMP -> "临时 Root 模式"
        PrivMode.SHIZUKU -> "Shizuku 模式"
        else -> "普通模式"
    }

    private fun updateUi() {
        val pref = pm.prefMode
        val active = pm.activeMode

        // Root 状态
        if (pm.rootAvailable) {
            b.tvRootStatus.text = "已检测到 Root（su 可用，uid 0）" +
                    (if (pm.rootManagerHint.isNotBlank()) " · ${pm.rootManagerHint}" else "")
            b.tvRootStatus.setTextColor(ContextCompat.getColor(this, R.color.brand))
        } else if (pm.tempOk) {
            b.tvRootStatus.text = "已启用内部临时 Root（本机 ADB 通道 :${pm.tempPort}，uid 0）"
            b.tvRootStatus.setTextColor(ContextCompat.getColor(this, R.color.brand))
        } else {
            b.tvRootStatus.text = "未检测到 Root（su 不可用）· 可在下方「内置 Root 管理器」启用内部临时 Root"
            b.tvRootStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        }

        // 内置 Root 管理器入口摘要
        b.tvRootMgrSub.text = buildString {
            val mgrs = pm.rootManagers
            if (mgrs.isNotEmpty()) append("检测到 ").append(mgrs.joinToString("、") { it.label })
            else append("未检测到 Root 管理器")
            val k = RootTools.readKernel()
            if (k.release.isNotBlank()) {
                append(" · 内核 ").append(k.release.substringBefore("-"))
                val hit = RootTools.matchExploits(k)
                if (hit.isNotEmpty()) append("（命中 ").append(hit.size).append(" 个漏洞候选）")
            }
            append(if (pm.rootAvailable) " · 已有 Root" else if (pm.tempOk) " · 临时 Root 已启用" else " · 可尝试内部 Root 获取")
        }

        // Shizuku 状态
        val shText: String
        val shColor: Int
        when (pm.shizukuState) {
            ShizukuState.NOT_INSTALLED -> {
                shText = "未安装 Shizuku"
                shColor = R.color.text_secondary
            }
            ShizukuState.NOT_RUNNING -> {
                shText = "已安装，服务未运行（请先在 Shizuku 中启动服务）"
                shColor = R.color.warning
            }
            ShizukuState.UNAUTHORIZED -> {
                shText = "服务运行中，尚未授权"
                shColor = R.color.warning
            }
            ShizukuState.AUTHORIZED -> {
                shText = "已授权，shell 权限可用"
                shColor = R.color.brand
            }
        }
        b.tvShizukuStatus.text = shText
        b.tvShizukuStatus.setTextColor(ContextCompat.getColor(this, shColor))

        // 选中态
        val sel = when (pref) {
            "root" -> 0
            "temp" -> 0
            "shizuku" -> 1
            "none" -> 2
            else -> when (active) {
                PrivMode.ROOT -> 0
                PrivMode.TEMP -> 0
                PrivMode.SHIZUKU -> 1
                else -> 2
            }
        }
        b.rbRoot.isChecked = sel == 0
        b.rbShizuku.isChecked = sel == 1
        b.rbNone.isChecked = sel == 2
        highlight(b.cardRoot, sel == 0)
        highlight(b.cardShizuku, sel == 1)
        highlight(b.cardNone, sel == 2)

        // Shizuku 操作按钮
        when (pm.shizukuState) {
            ShizukuState.NOT_INSTALLED -> b.rowShizukuActions.visibility = View.GONE
            ShizukuState.NOT_RUNNING -> {
                b.rowShizukuActions.visibility = View.VISIBLE
                b.btnShizukuAuth.visibility = View.GONE
            }
            ShizukuState.UNAUTHORIZED -> {
                b.rowShizukuActions.visibility = View.VISIBLE
                b.btnShizukuAuth.visibility = View.VISIBLE
            }
            ShizukuState.AUTHORIZED -> {
                b.rowShizukuActions.visibility = View.VISIBLE
                b.btnShizukuAuth.visibility = View.GONE
            }
        }
    }

    private fun highlight(card: MaterialCardView, on: Boolean) {
        card.strokeColor = ContextCompat.getColor(this, if (on) R.color.brand else R.color.card_stroke)
        card.strokeWidth = (if (on) 2f else 1f).let { (it * resources.displayMetrics.density + 0.5f).toInt() }
    }

    private fun onAuthClick() {
        when (pm.shizukuState) {
            ShizukuState.NOT_INSTALLED -> {
                Toast.makeText(this, "未安装 Shizuku，请先安装", Toast.LENGTH_LONG).show()
            }
            ShizukuState.NOT_RUNNING -> {
                Toast.makeText(this, "请先打开 Shizuku 并启动服务", Toast.LENGTH_LONG).show()
                pm.openShizukuApp()
            }
            ShizukuState.UNAUTHORIZED -> {
                pm.prefMode = "shizuku"
                pm.requestShizukuPermission()
                Toast.makeText(this, "已发起授权申请，请在 Shizuku 弹窗中点击「允许」", Toast.LENGTH_LONG).show()
            }
            ShizukuState.AUTHORIZED -> {
                pm.prefMode = "shizuku"
                pm.refreshAsync { runOnUiThread { updateUi() } }
            }
        }
    }

    private fun onOpenShizuku() {
        if (!pm.openShizukuApp()) {
            Toast.makeText(this, "未安装 Shizuku，请先安装（应用商店或 GitHub 搜索 Shizuku）", Toast.LENGTH_LONG).show()
        }
    }
}
