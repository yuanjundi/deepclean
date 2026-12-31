package com.deepclean.app.ui

import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.deepclean.app.core.BootImageParser
import com.deepclean.app.core.BootProfileStore
import com.deepclean.app.core.PayloadStore
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.RootTools
import com.deepclean.app.core.ShizukuState
import com.deepclean.app.core.ShizukuShell
import com.deepclean.app.databinding.ActivityRootManagerBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton

/**
 * 内置 Root 管理器：自动检测 Root 方案 / Root 管理器 / 内核，提供
 *  - 授权 Root（触发 su 授权弹窗）
 *  - 全自动「内部 Root 获取（临时 Root）」：需先授权 Shizuku；检测 su → 内核漏洞匹配 → 自动逐个尝试 → 失败自动换下一个 → 校验
 *  - 查看深度清理 Root 模块安装状态
 */
class RootManagerActivity : AppCompatActivity() {

    private lateinit var b: ActivityRootManagerBinding
    private lateinit var pm: PrivilegeManager
    private var pendingTemp = false
    private var pendingAt = 0L
    private var running = false

    /** 选择提权 APK / 载荷 zip 并提取其中的 assets/payloads 到私有目录 */
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) doImport(uri)
    }

    /** 选择 boot.img 做解析前检查并自动选用匹配载荷 */
    private val bootLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) doParseBoot(uri)
    }

    private val listener: () -> Unit = {
        runOnUiThread {
            refreshUi()
            if (pendingTemp && pm.shizukuState == ShizukuState.AUTHORIZED && !running) {
                pendingTemp = false
                appendLog("✅ Shizuku 已授权，继续执行自动获取临时 Root…")
                startTempAttempt()
            } else if (pendingTemp && System.currentTimeMillis() - pendingAt > 60_000L) {
                pendingTemp = false
                appendLog("Shizuku 授权等待超时（未在弹窗中允许）。请确认 Shizuku 服务在运行后重试。")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityRootManagerBinding.inflate(layoutInflater)
        setContentView(b.root)
        pm = PrivilegeManager.get(this)

        edgeToEdge(lightStatusIcons = !isNight, lightNavIcons = !isNight)
        b.header.root.applyTopInset(8)
        b.scroll.applyBottomInset(12)
        b.header.tvHeaderTitle.text = "内置 Root 管理器"
        b.header.tvHeaderSub.text = "自动检测 · 授权 · 内部临时 Root · 内核漏洞匹配"
        b.header.btnBack.setOnClickListener { finish() }

        b.btnAuthRoot.setOnClickListener { requestRoot() }
        b.btnTempRoot.setOnClickListener { autoTempRoot() }
        b.btnRefresh.setOnClickListener { refreshAll() }
        b.btnOpenManager.setOnClickListener { openManager() }
        b.btnImportPayload.setOnClickListener {
            if (running) return@setOnClickListener
            try {
                importLauncher.launch(arrayOf("*/*"))
            } catch (t: Throwable) {
                Toast.makeText(this, "无法打开文件选择器：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            }
        }
        b.btnClearPayload.setOnClickListener { confirmClearPayloads() }
        b.btnXiaomiModels.setOnClickListener { showXiaomiModels() }
        b.btnKernelSource.setOnClickListener { openUrl(RootTools.KERNEL_SOURCE_HOME) }
        b.btnFirmware.setOnClickListener { openUrl(RootTools.FIRMWARE_DOWNLOAD_URL) }
        b.btnParseBoot.setOnClickListener {
            if (running) return@setOnClickListener
            try {
                bootLauncher.launch(arrayOf("*/*"))
            } catch (t: Throwable) {
                Toast.makeText(this, "无法打开文件选择器：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            }
        }
        b.btnRevertBoot.setOnClickListener { revertBootProfile() }

        pm.addListener(listener)
        refreshUi()
        val auto = intent.getBooleanExtra(EXTRA_AUTO_TEMP, false)
        val authOnly = intent.getBooleanExtra(EXTRA_AUTH_ONLY, false)
        if (auto) intent.removeExtra(EXTRA_AUTO_TEMP)
        if (authOnly) intent.removeExtra(EXTRA_AUTH_ONLY)
        pm.refreshAsync {
            runOnUiThread {
                refreshUi()
                if (auto) autoTempRoot() else if (authOnly) requestRoot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        pm.refreshAsync { runOnUiThread { refreshUi() } }
    }

    override fun onDestroy() {
        pm.removeListener(listener)
        super.onDestroy()
    }

    private fun refreshAll() {
        if (running) return
        appendLog("重新检测 Root / 管理器 / 内核 / Shizuku…")
        pm.recheckRootAsync { runOnUiThread { refreshUi() } }
    }

    private fun refreshUi() {
        val mode = pm.activeMode
        // hero
        when (mode) {
            PrivMode.ROOT -> {
                b.tvHeroState.text = "已获取 Root"
                b.tvHeroSub.text = pm.rootSolutionLabel() +
                        (if (pm.rootIdLine.isNotBlank()) "\n${pm.rootIdLine}" else "") +
                        (if (pm.rootSelinux.isNotBlank()) " · SELinux ${pm.rootSelinux}" else "")
            }
            PrivMode.TEMP -> {
                b.tvHeroState.text = "已获取临时 Root"
                b.tvHeroSub.text = pm.rootSolutionLabel() + "\n由内置 Root 管理器通过本机 ADB root 通道维持，重启或 adbd 关闭后失效"
            }
            PrivMode.SHIZUKU -> {
                b.tvHeroState.text = "未获取 Root"
                b.tvHeroSub.text = "当前使用 Shizuku（shell）模式；可点「授权 Root」或「自动获取临时 Root」"
            }
            else -> {
                b.tvHeroState.text = "未获取 Root"
                b.tvHeroSub.text = if (pm.rootManagers.isNotEmpty())
                    "检测到 ${pm.rootManagers.joinToString("、") { it.label }}，点「授权 Root」并在弹窗中允许"
                else "未检测到 Root 管理器与可用 su，可尝试「自动获取临时 Root」或 Shizuku 模式"
            }
        }

        // 检测项
        b.tvSuStatus.text = when {
            pm.rootAvailable -> "可用 · ${pm.rootIdLine.ifBlank { "uid=0" }}" + (if (pm.rootManagerHint.isNotBlank()) " · ${pm.rootManagerHint}" else "") +
                    (if (pm.suBinaries.isNotEmpty()) "\n${pm.suBinaries.first()}" else "")
            pm.suBinaries.isNotEmpty() -> "发现 su（${pm.suBinaries.first()}），但不可用或未授权"
            else -> "未检测到可用的 su"
        }
        b.tvManagerStatus.text = if (pm.rootManagers.isEmpty()) "未检测到 Magisk / KernelSU / SukiSU（杂鱼面具）/ APatch / SuperSU"
        else pm.rootManagers.joinToString("\n") { it.label + (if (it.version.isNotBlank()) " " + it.version else "") + "（${it.pkg}）" }

        val f = RootTools.readFingerprint(null)
        val k = RootTools.readKernel()
        b.tvKernelStatus.text = "${f.kernel.ifBlank { "未知内核" }} · ${f.model}\n${f.display.ifBlank { "?" }} · Android ${f.android}（SDK ${f.sdk}）· ${f.abi}"

        b.tvShizukuStatus.text = when (pm.shizukuState) {
            ShizukuState.AUTHORIZED -> "已授权，shell 权限可用"
            ShizukuState.UNAUTHORIZED -> "服务运行中，尚未授权（点「自动获取临时 Root」会自动申请）"
            ShizukuState.NOT_RUNNING -> "已安装，服务未运行"
            ShizukuState.NOT_INSTALLED -> "未安装"
        }
        b.tvAdbStatus.text = when {
            pm.tempOk -> "已连接 127.0.0.1:${pm.tempPort}（uid=0）"
            pm.tempPort > 0 -> "已记住端口 ${pm.tempPort}，当前不可用（adbd 可能已重启）"
            else -> "未启用（需 adb root 的调试构建 / 模拟器）"
        }

        // 漏洞与提权载荷匹配列表
        val matched = RootTools.matchExploits(k)
        val payloads = try { PayloadStore.load(this) } catch (_: Throwable) { emptyList() }
        val selected = BootProfileStore.effective(this, f.kernel, payloads.map { it.id }.toSet())
        val matchedPayloads = RootTools.matchPayloads(payloads, f, selected?.payloadId ?: "")
        val chain = RootTools.chainForKernel(f.kernel)
        b.tvVulnList.text = buildString {
            if (f.kernel.isBlank()) {
                append("无法读取内核版本")
            } else {
                append("设备指纹：").append(f.kernel).append(" · ").append(f.model)
                append("（").append(f.device).append("/").append(f.product).append("）\n")
                append("系统版本：").append(f.display.ifBlank { "?" }).append(" · Android ").append(f.android).append("\n")
                append("内核链：").append(chain?.let { "$it 链" } ?: "未命中参考链（6.1.145 / 6.1.172 / 6.6.118 / 6.6.127 / 6.12 / 6.18 / 6.6 / 6.1 / 5.10 / 5.15 / 5 / 4.19 / 4.14）").append("\n")
                if (RootTools.isXiaomi(f)) {
                    val refs = RootTools.matchXiaomiRefs(f)
                    append("小米/红米设备：已识别\n")
                    if (refs.isNotEmpty()) {
                        refs.forEach { r ->
                            append("· ").append(r.model).append("（").append(r.codename).append("）").append(r.kernel).append("\n")
                            append("  方案：").append(r.scheme).append("\n")
                        }
                    } else {
                        append("· 当前内核/机型未命中已知小米参考，按内核链自动匹配载荷\n")
                    }
                }
                if (matchedPayloads.isNotEmpty()) {
                    append("提权载荷命中 ").append(matchedPayloads.size).append(" 个（按精确度排序，失败自动换下一个）：\n")
                    matchedPayloads.forEachIndexed { i, p ->
                        append("${i + 1}. [${p.chain}] ${p.name}（${p.id}）\n")
                    }
                } else if (payloads.isNotEmpty()) {
                    append("已导入 ${payloads.size} 个提权载荷，但当前设备没有匹配项\n")
                } else {
                    append("提权载荷：尚未导入（见下方「导入提权载荷」）\n")
                }
                append("公开漏洞参考表命中 ").append(matched.size).append(" 个")
                if (matched.isEmpty()) append("：无")
                else append("：").append(matched.joinToString("、") { "${it.cve} ${it.name}" })
            }
        }
        b.tvPayloadStatus.text = try { PayloadStore.summary(this) } catch (_: Throwable) { "载荷状态读取失败" }

        val sel = BootProfileStore.get(this)
        b.tvBootParseStatus.text = if (sel == null) {
            "boot 解析：尚未导入。可导入自己设备的 boot.img，先做完整性检查，再自动选用匹配的内置载荷。"
        } else {
            buildString {
                append("boot 解析已选用：").append(sel.payloadId).append("（").append(sel.chain).append(" 链）\n")
                append("内核 release：").append(sel.release.ifBlank { "?" }).append("\n")
                append(if (sel.isCustom) "来源：自定义 boot 镜像解析" else "来源：内置载荷匹配")
                append("\n点「回退通用载荷」可取消并恢复自动匹配。")
            }
        }
        b.btnClearPayload.visibility = if (payloads.isNotEmpty() || java.io.File(filesDir, "payloads").exists()) View.VISIBLE else View.GONE

        // 红米 / 小米机型参考摘要
        val xiaomiRefs = RootTools.matchXiaomiRefs(f)
        b.tvXiaomiSummary.text = buildString {
            append("共 ").append(RootTools.XIAOMI_KERNELS.size).append(" 个内置机型；官方内核源码与固件入口见下方按钮。\n")
            if (RootTools.isXiaomi(f)) {
                if (xiaomiRefs.isNotEmpty()) {
                    append("当前设备命中 ").append(xiaomiRefs.size).append(" 个参考：")
                    append(xiaomiRefs.joinToString("、") { it.model }).append("\n")
                } else {
                    append("当前为小米/红米设备，但未命中内置机型参考（内核 ").append(f.kernel.ifBlank { "?" }).append("）\n")
                }
            } else {
                append("当前非小米/红米设备（").append(f.manufacturer.ifBlank { "?" }).append("）。\n")
            }
            append("内核链：").append(chain?.let { "$it 链" } ?: "未命中")
        }

        // 模块状态异步查（仅 uid 0 才能读 /data/adb/modules）
        if (!pm.isRoot) {
            b.tvModuleStatus.text = "需要 Root / 临时 Root 才能查看"
        } else {
            pm.io.execute {
                val ms = try { RootTools.moduleStatus(pm.executor) } catch (_: Throwable) { "查询失败" }
                runOnUiThread { b.tvModuleStatus.text = ms }
            }
        }
    }

    // ------------------------------------------------------------ 导入 / 清空提权载荷

    private fun doImport(uri: Uri) {
        if (running) return
        running = true
        setButtonsEnabled(false)
        showBusy("正在导入提权载荷…", "提取 assets/payloads 与公共组件")
        appendLog("正在导入载荷包（仅提取 assets/payloads、cve99490、cve99491、ic_timer）…")
        pm.io.execute {
            val res = try {
                PayloadStore.importFromUri(this, uri)
            } catch (t: Throwable) {
                PayloadStore.ImportResult(false, 0, 0, 0, 0, 0, "导入出错：${t.message ?: t.javaClass.simpleName}")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                running = false
                setButtonsEnabled(true)
                hideBusy()
                appendLog((if (res.ok) "✅ " else "✗ ") + res.message)
                refreshUi()
                Toast.makeText(this, if (res.ok) "已导入 ${res.payloads} 个提权载荷" else res.message.take(90), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmClearPayloads() {
        MaterialAlertDialogBuilder(this)
            .setTitle("清空已导入的提权载荷？")
            .setMessage("会删除应用私有目录里已导入的全部载荷文件（不影响系统与其它应用），之后可重新导入。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清空") { _, _ ->
                val ok = PayloadStore.clearImported(this)
                appendLog(if (ok) "已清空已导入的提权载荷" else "清空失败")
                refreshUi()
                Toast.makeText(this, if (ok) "已清空" else "清空失败", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    // ------------------------------------------------------------ 授权 Root

    private fun requestRoot() {
        if (running) return
        val mgrs = pm.rootManagers
        appendLog("正在请求 Root 授权（su -c id）…")
        if (mgrs.isNotEmpty()) appendLog("检测到 Root 管理器：${mgrs.joinToString("、") { it.label }}，请在系统弹窗中点「允许」")
        else appendLog("未检测到 Root 管理器；若设备有可用的 su（如裸 root），会直接返回；否则请看日志决定是否尝试「自动获取临时 Root」")
        pm.io.execute {
            pm.recheckRootAsync { m ->
                runOnUiThread {
                    refreshUi()
                    appendLog(
                        when {
                            m == PrivMode.ROOT -> "✅ 已获得 Root：${pm.rootIdLine}" + (if (pm.rootSelinux.isNotBlank()) "（SELinux ${pm.rootSelinux}）" else "")
                            mgrs.isEmpty() -> "未获得 Root：su 不存在或不可用。可点「自动获取临时 Root」或到「权限模式」使用 Shizuku。"
                            else -> "授权未完成：请确认已在 ${mgrs.first().label} 弹窗中允许本应用。"
                        }
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------ 内部 Root 获取（临时 Root）

    private fun autoTempRoot() {
        if (running) return
        if (pm.rootAvailable) {
            appendLog("已存在可用的 Root（su），无需临时 Root。")
            Toast.makeText(this, "已存在可用的 Root", Toast.LENGTH_SHORT).show()
            return
        }
        when (pm.shizukuState) {
            ShizukuState.AUTHORIZED -> startTempAttempt()
            ShizukuState.UNAUTHORIZED -> {
                pendingTemp = true
                pendingAt = System.currentTimeMillis()
                appendLog("内部 Root 获取需要 Shizuku（shell 权限）做自动编排，正在申请 Shizuku 授权…\n请在 Shizuku 弹窗中点击「始终允许」，授权后会自动继续。")
                pm.requestShizukuPermission()
            }
            ShizukuState.NOT_RUNNING -> {
                appendLog("Shizuku 服务未运行：内部 Root 获取需要 Shizuku 的 shell 权限。\n正在打开 Shizuku 应用，请在 Shizuku 里启动服务（无线调试 / adb），然后回到本页再点「自动获取临时 Root」。")
                pm.openShizukuApp()
            }
            ShizukuState.NOT_INSTALLED -> {
                appendLog("未安装 Shizuku：内部 Root 获取需要 Shizuku 授权的 shell 权限（用于自动读取内核、执行 payload 与校验）。\n请先安装 Shizuku 并在「权限模式」页授权后再试。")
                MaterialAlertDialogBuilder(this)
                    .setTitle("需要 Shizuku（shell 权限）")
                    .setMessage("自动获取临时 Root 全程自动执行需要先授权 Shizuku：用它的 shell 权限读取内核信息、按内核匹配漏洞、依次尝试 payload 并校验结果。\n\n请先安装 Shizuku 并启动服务，到「权限模式」页申请授权后再回来点「自动获取临时 Root」。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去权限模式") { _, _ -> startActivity(android.content.Intent(this, PrivilegeActivity::class.java)) }
                    .show()
            }
        }
    }

    private fun startTempAttempt() {
        if (running) return
        running = true
        setButtonsEnabled(false)
        showBusy("正在自动获取临时 Root…", "检测 su → 内核匹配 → 逐个尝试 → 校验")
        appendLog("开始全自动内部 Root 获取（Shizuku shell 已授权）…")
        pm.io.execute {
            val res = try {
                RootTools.attemptTempRoot(this, ShizukuShell) { line ->
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) appendLog(line)
                    }
                }
            } catch (t: Throwable) {
                RootTools.TempResult(false, false, 0, listOf("执行出错：${t.message ?: t.javaClass.simpleName}"), "执行出错")
            }
            if (res.ok) {
                if (res.isTemp) {
                    pm.activateTempRoot(res.port)
                } else {
                    pm.prefMode = "auto"
                    pm.recheckRoot()
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                running = false
                setButtonsEnabled(true)
                hideBusy()
                appendLog(if (res.ok) "== ${res.summary} ==" else "== 失败：${res.summary} ==")
                refreshUi()
                Toast.makeText(this, res.summary, Toast.LENGTH_LONG).show()
                if (res.ok && res.managerPkg.isNotBlank()) {
                    val mgrPkg = res.managerPkg
                    MaterialAlertDialogBuilder(this)
                        .setTitle("提权载荷已执行成功")
                        .setMessage(res.summary + "\n\n请在弹出的 Root 管理器里允许本应用，然后回到本页点「授权 Root」。")
                        .setNegativeButton("稍后", null)
                        .setPositiveButton("打开管理器") { _, _ -> pm.openApp(mgrPkg) }
                        .show()
                }
            }
        }
    }

    private fun setButtonsEnabled(on: Boolean) {
        b.btnTempRoot.isEnabled = on
        b.btnAuthRoot.isEnabled = on
        b.btnRefresh.isEnabled = on
        b.btnImportPayload.isEnabled = on
        b.btnClearPayload.isEnabled = on
        (b.btnTempRoot as MaterialButton).alpha = if (on) 1f else 0.6f
    }

    private fun openManager() {
        val m = pm.rootManagers.firstOrNull()
        if (m == null) {
            Toast.makeText(this, "未检测到 Root 管理器（Magisk / KernelSU / APatch）", Toast.LENGTH_LONG).show()
            return
        }
        if (!pm.openApp(m.pkg)) Toast.makeText(this, "无法打开 ${m.label}", Toast.LENGTH_SHORT).show()
    }

    /** 导入 boot.img：解析前检查 → 自动选用匹配载荷（异步，界面有 busy 遮罩，可等其结束或用回退取消） */
    private fun doParseBoot(uri: Uri) {
        if (running) return
        running = true
        setButtonsEnabled(false)
        showBusy("正在检查 boot 镜像…", "校验 magic / 架构 / 压缩格式，提取内核版本")
        pm.io.execute {
            val result = try {
                contentResolver.openInputStream(uri)?.use { BootImageParser.check(it) }
                    ?: BootImageParser.CheckResult(false, "无法打开所选文件")
            } catch (t: Throwable) {
                BootImageParser.CheckResult(false, "读取失败：${t.message ?: t.javaClass.simpleName}")
            }
            // 从解析出的内核 release 找匹配的内置载荷（精确 release 优先，其次内核链）
            val payloads = try { PayloadStore.load(this) } catch (_: Throwable) { emptyList() }
            val f = RootTools.readFingerprint(if (pm.shizukuState == ShizukuState.AUTHORIZED) ShizukuShell else null)
            var chosen: Pair<String, String>? = null // payloadId to chain
            val rel = result.kernelRelease.ifBlank { result.vermagic }
            if (rel.isNotBlank()) {
                // 1) payload.json 的 kernels 精确包含该 release
                chosen = payloads.firstOrNull { p -> p.kernels.any { rel.contains(it) || it.contains(rel) } }
                    ?.let { it.id to it.chain }
                // 2) 退而求其次：同内核链的载荷（仅当 release 与设备当前内核一致，避免跨机型误选）
                if (chosen == null && f.kernel.isNotBlank() && rel.contains(f.kernel.substringBefore('-'))) {
                    val chain = RootTools.chainForKernel(rel)
                    chosen = payloads.firstOrNull { p -> p.chain == chain }?.let { it.id to it.chain }
                }
            }
            val finalChosen = chosen
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    running = false
                    return@runOnUiThread
                }
                running = false
                setButtonsEnabled(true)
                hideBusy()
                val checkText = buildString {
                    append("boot 检查结果：").append(result.summary).append("\n")
                    result.details.forEach { append("· ").append(it).append("\n") }
                }
                b.tvBootParseStatus.text = checkText
                appendLog("== boot 镜像检查 ==\n$checkText")
                if (!result.ok) {
                    Toast.makeText(this, "boot 检查未通过，未选用载荷", Toast.LENGTH_LONG).show()
                } else if (finalChosen != null) {
                    BootProfileStore.save(this, rel, finalChosen.first, finalChosen.second, isCustom = true)
                    refreshUi()
                    Toast.makeText(this, "已选用载荷 ${finalChosen.first}（${finalChosen.second} 链）", Toast.LENGTH_LONG).show()
                } else {
                    BootProfileStore.clear(this)
                    refreshUi()
                    Toast.makeText(this, "检查通过，但没有匹配的内置载荷；已转回通用载荷自动匹配", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** 取消 boot 解析结果：清除选用，转回通用载荷自动匹配 */
    private fun revertBootProfile() {
        BootProfileStore.clear(this)
        refreshUi()
        Toast.makeText(this, "已回退通用载荷（按设备指纹自动匹配）", Toast.LENGTH_SHORT).show()
    }

    /** 列出内置的红米 / 小米机型内核参考（点单项打开对应官方内核源码分支） */
    private fun showXiaomiModels() {
        val refs = RootTools.XIAOMI_KERNELS
        val items = refs.map { r ->
            "${r.model}\n  代号 ${r.codename} · ${r.android} · 内核 ${r.kernel}\n  ${r.scheme}"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("红米 / 小米机型内核参考（${refs.size}）")
            .setItems(items) { _, which ->
                val r = refs[which]
                if (r.branch.isNotBlank()) openUrl(r.sourceUrl)
                else Toast.makeText(this, "${r.model} 无公开内核源码分支，固件请点「官方固件」", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("官方固件下载", { _, _ -> openUrl(RootTools.FIRMWARE_DOWNLOAD_URL) })
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 用系统浏览器打开公开链接（内核源码 / 官方固件页） */
    private fun openUrl(url: String) {
        try {
            startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            Toast.makeText(this, "无法打开浏览器：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun appendLog(text: String) {
        val cur = b.tvTempLog.text.toString()
        val base = if (cur.startsWith("尚未执行")) "" else cur
        var next = if (base.isBlank()) text else base + "\n" + text
        if (next.length > 8000) next = next.substring(next.length - 8000)
        b.tvTempLog.text = next
    }

    private fun showBusy(title: String, sub: String) {
        b.tvBusy.text = title
        b.tvBusySub.text = sub
        b.overlayBusy.visibility = View.VISIBLE
    }

    private fun hideBusy() {
        b.overlayBusy.visibility = View.GONE
    }

    companion object {
        const val EXTRA_AUTO_TEMP = "auto_temp"
        const val EXTRA_AUTH_ONLY = "auth_only"
    }
}
