package com.deepclean.app.engine

import android.content.Context
import com.deepclean.app.core.PrivMode
import com.deepclean.app.core.PrivilegeManager
import com.deepclean.app.core.shQuote

/** 常用软件的针对性清理计划（只包含缓存语义目录，绝不碰聊天记录 / 登录信息 / 数据库） */
data class CleanPlan(
    val pkg: String,
    val name: String,
    val category: String,
    val features: String,
    val safeNote: String,
    /** 聊天 / 通讯类：只清顶层 cache / code_cache 与 WebView 网页缓存，不做递归 cache 名称扫描 */
    val chatApp: Boolean = false,
    /** 相对 /data/user/0/<pkg>/ 的额外缓存目录（白名单确认） */
    val extraDataDirs: List<String> = emptyList(),
    /** 额外的外部存储缓存目录（绝对路径，白名单确认） */
    val extraSdcardDirs: List<String> = emptyList()
)

data class PlanUsage(
    val plan: CleanPlan,
    val bytes: Long,
    val dirs: Int
)

data class PlanScanResult(
    val usage: List<PlanUsage>,
    val available: Boolean,
    val totalBytes: Long
)

data class PlanCleanResult(val freedBytes: Long, val cleanedApps: Int)

/**
 * 针对常用软件（微信 / QQ / 抖音 / 淘宝 / 支付宝 / 浏览器 / 游戏等）的专属清理计划：
 *  - 通用基础项：应用 cache、code_cache、外部 Android/data/<pkg>/cache、app_webview/app_chrome 里的
 *    Cache / Code Cache / GPUCache 等网页缓存（不碰 Cookies / Local Storage / IndexedDB / Login Data）；
 *  - 非聊天类应用额外按「严格缓存目录名白名单」扫描 /data/user/0/<pkg>/ 下 3 层内名为 cache 语义的目录
 *    （image_cache / video_cache / http_cache / glide_cache / player_cache 等），不碰其他任意目录；
 *  - 聊天 / 通讯类（微信、QQ、TIM、企业微信、钉钉、飞书）只清基础项，不递归扫描，聊天记录与图片原文件不受影响；
 *  - 少数白名单确认的外部缓存（如网易云音乐播放缓存 /sdcard/netease/cloudmusic/Cache）按应用单独列出。
 */
object AppCleanPlans {

    private const val SAFE_CHAT = "不碰聊天记录、图片/视频原文件、登录信息、数据库"
    private const val SAFE_SOCIAL = "不碰聊天消息、草稿、账号与登录信息、数据库"
    private const val SAFE_MEDIA = "不碰离线下载的视频/音乐、账号与登录信息、数据库"
    private const val SAFE_SHOP = "不碰订单记录、账号与登录信息、数据库"
    private const val SAFE_BROWSER = "不碰书签、历史记录、密码、Cookie、登录状态"
    private const val SAFE_MAP = "不碰离线地图、收藏与账号数据"
    private const val SAFE_GAME = "不碰账号数据、存档、登录信息、资源原文件目录"

    private fun chat(pkg: String, name: String, category: String = "社交") = CleanPlan(
        pkg, name, category,
        "应用缓存 · code_cache · 网页/WebView 缓存", SAFE_CHAT, chatApp = true
    )

    private fun media(pkg: String, name: String, category: String = "视频",
                      features: String = "应用缓存 · code_cache · 图片/视频缓存 · 网页缓存",
                      extraSd: List<String> = emptyList()) = CleanPlan(
        pkg, name, category, features, SAFE_MEDIA, extraSdcardDirs = extraSd
    )

    private fun shop(pkg: String, name: String, category: String = "购物") = CleanPlan(
        pkg, name, category,
        "应用缓存 · code_cache · 图片/网络缓存 · 网页缓存", SAFE_SHOP
    )

    private fun social(pkg: String, name: String) = CleanPlan(
        pkg, name, "社区",
        "应用缓存 · code_cache · 图片/视频缓存 · 网页缓存", SAFE_SOCIAL
    )

    private fun browser(pkg: String, name: String) = CleanPlan(
        pkg, name, "浏览器",
        "应用缓存 · code_cache · 网页缓存（HTTP Cache / Code Cache / GPUCache）", SAFE_BROWSER
    )

    private fun map(pkg: String, name: String) = CleanPlan(
        pkg, name, "出行",
        "应用缓存 · code_cache · 图片/网络缓存 · 网页缓存", SAFE_MAP
    )

    private fun game(pkg: String, name: String) = CleanPlan(
        pkg, name, "游戏",
        "应用缓存 · code_cache · 资源热更新缓存（不删资源包原目录）", SAFE_GAME
    )

    val PLANS: List<CleanPlan> = listOf(
        // ---------- 社交 / 通讯（聊天类只清基础缓存，不递归扫描） ----------
        chat("com.tencent.mm", "微信"),
        chat("com.tencent.mobileqq", "QQ"),
        chat("com.tencent.tim", "TIM"),
        chat("com.tencent.wework", "企业微信"),
        chat("com.alibaba.android.rimet", "钉钉"),
        chat("com.ss.android.lark", "飞书"),
        social("com.sina.weibo", "微博"),
        social("com.xingin.xhs", "小红书"),
        social("com.zhihu.android", "知乎"),
        social("com.ss.android.article.news", "今日头条"),
        // ---------- 短视频 / 视频 ----------
        media("com.ss.android.ugc.aweme", "抖音"),
        media("com.ss.android.ugc.aweme.lite", "抖音极速版"),
        media("com.smile.gifmaker", "快手"),
        media("com.kuaishou.nebula", "快手极速版"),
        media("com.tencent.qqlive", "腾讯视频"),
        media("com.qiyi.video", "爱奇艺"),
        media("com.youku.phone", "优酷"),
        media("com.hunantv.imgo.activity", "芒果TV"),
        media("tv.danmaku.bili", "哔哩哔哩"),
        // ---------- 音乐 ----------
        media("com.netease.cloudmusic", "网易云音乐", "音乐",
            "应用缓存 · code_cache · 图片缓存 · 网页缓存 · 音乐播放缓存",
            extraSd = listOf("/sdcard/netease/cloudmusic/Cache")),
        media("com.tencent.qqmusic", "QQ音乐", "音乐",
            "应用缓存 · code_cache · 图片缓存 · 网页缓存 · 音乐播放缓存"),
        media("com.kugou.android", "酷狗音乐", "音乐",
            "应用缓存 · code_cache · 图片缓存 · 网页缓存 · 音乐播放缓存"),
        // ---------- 购物 / 生活 ----------
        shop("com.taobao.taobao", "淘宝"),
        shop("com.eg.android.AlipayGphone", "支付宝", "生活"),
        shop("com.xunmeng.pinduoduo", "拼多多"),
        shop("com.jingdong.app.mall", "京东"),
        shop("com.sankuai.meituan", "美团", "生活"),
        shop("me.ele", "饿了么", "生活"),
        shop("com.taobao.idlefish", "闲鱼"),
        shop("ctrip.android.view", "携程旅行", "出行"),
        // ---------- 浏览器 ----------
        browser("com.android.chrome", "Chrome"),
        browser("com.quark.browser", "夸克"),
        browser("com.UCMobile", "UC 浏览器"),
        browser("com.tencent.mtt", "QQ 浏览器"),
        browser("com.baidu.searchbox", "百度"),
        // ---------- 地图 / 工具 ----------
        map("com.autonavi.minimap", "高德地图"),
        map("com.baidu.BaiduMap", "百度地图"),
        map("com.lemon.lv", "剪映"),
        // ---------- 游戏 ----------
        game("com.tencent.tmgp.sgame", "王者荣耀"),
        game("com.tencent.tmgp.pubgmhd", "和平精英"),
        game("com.miHoYo.Yuanshen", "原神")
    )

    /** 严格缓存目录名白名单（仅非聊天类应用使用；只清这些名字的目录内容） */
    private val STRICT_CACHE_NAMES = listOf(
        "cache", "code_cache", "image_cache", "imagecache", "video_cache", "videocache",
        "audio_cache", "audiocache", "media_cache", "mediacache", "music_cache", "musiccache",
        "http_cache", "httpcache", "web_cache", "webcache", "net_cache", "netcache",
        "download_cache", "downloadcache", "file_cache", "filecache", "disk_cache", "diskcache",
        "glide_cache", "glidecache", "okhttp_cache", "okhttpcache", "player_cache", "playercache",
        "effect_cache", "effectcache", "sticker_cache", "stickercache", "thumb_cache", "thumbcache",
        "img_cache", "imgcache", "pic_cache", "piccache", "cover_cache", "covercache",
        "ad_cache", "adcache", "tmp_cache", "tmpcache"
    )

    /** WebView / Chrome 缓存子目录名（与 CacheCleaner 深度模式一致，不碰 Cookies / Local Storage 等） */
    private val WEB_CACHE_NAMES = listOf(
        "Cache", "Code Cache", "GPUCache", "DawnCache", "DawnGraphiteCache",
        "DawnWebGPUCache", "CacheStorage", "ScriptCache", "HTTP Cache"
    )

    private fun namesExpr(names: List<String>): String =
        names.joinToString(" -o ") { "-iname ${shQuote(it)}" }

    /**
     * 生成扫描 / 清理脚本。
     * - clean=false：只统计每个应用可清理大小与目录数，输出 `R|pkg|KB|DIRS`
     * - clean=true ：统计的同时删除这些目录的「内容」（保留目录本身）
     */
    private fun buildScript(plans: List<CleanPlan>, clean: Boolean): String {
        val sb = StringBuilder()
        sb.append("F=/data/local/tmp/.dc_plan_$$.list\n")
        val del = if (clean) " rm -rf \"\$d\"/* \"\$d\"/.[!.]* \"\$d\"/..?* 2>/dev/null;" else ""
        fun addDirList(vararg dirs: String) {
            val list = dirs.joinToString(" ") { "\"$it\"" }
            sb.append("for d in $list; do\n")
            sb.append("  if [ -d \"\$d\" ] && [ -n \"\$(ls -A \"\$d\" 2>/dev/null)\" ]; then k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1); T=\$((T + \${k:-0})); N=\$((N + 1));")
            sb.append(del)
            sb.append(" fi\n")
            sb.append("done\n")
        }
        fun addFindList(base: String, extraExpr: String = "", maxDepth: Int = 5, pruneExpr: String = "") {
            sb.append("if [ -d \"$base\" ]; then\n")
            sb.append("  find \"$base\" -maxdepth $maxDepth -type d \\( $extraExpr \\) $pruneExpr -prune > \"\$F\" 2>/dev/null\n")
            sb.append("  while IFS= read -r d; do [ -n \"\$(ls -A \"\$d\" 2>/dev/null)\" ] || continue; k=\$(du -sk \"\$d\" 2>/dev/null | cut -f1); T=\$((T + \${k:-0})); N=\$((N + 1));")
            sb.append(del)
            sb.append(" done < \"\$F\"\n")
            sb.append("fi\n")
        }
        for (plan in plans) {
            val p = plan.pkg
            sb.append("T=0; N=0\n")
            // 1) 基础缓存
            addDirList(
                "/data/user/0/$p/cache", "/data/user/0/$p/code_cache",
                "/data/user_de/0/$p/cache", "/data/user_de/0/$p/code_cache",
                "/sdcard/Android/data/$p/cache"
            )
            // 2) 白名单额外目录
            for (rel in plan.extraDataDirs) addDirList("/data/user/0/$p/$rel")
            if (plan.extraSdcardDirs.isNotEmpty()) addDirList(*plan.extraSdcardDirs.toTypedArray())
            // 3) WebView / Chrome 缓存子目录
            for (w in listOf(
                "/data/user/0/$p/app_webview", "/data/user_de/0/$p/app_webview",
                "/data/user/0/$p/app_chrome", "/data/user_de/0/$p/app_chrome"
            )) {
                addFindList(w, namesExpr(WEB_CACHE_NAMES), maxDepth = 5)
            }
            // 4) 非聊天类：严格缓存名白名单扫描 /data/user/0/<pkg> 下 3 层内
            if (!plan.chatApp) {
                val excl = "! -path \"/data/user/0/$p/cache\" ! -path \"/data/user/0/$p/code_cache\" " +
                        "! -path \"/data/user/0/$p/app_webview/*\" ! -path \"/data/user/0/$p/app_chrome/*\" " +
                        "! -path \"/data/user/0/$p/shared_prefs/*\" ! -path \"/data/user/0/$p/databases/*\" " +
                        "! -path \"/data/user/0/$p/no_backup/*\""
                addFindList("/data/user/0/$p", namesExpr(STRICT_CACHE_NAMES), maxDepth = 3, pruneExpr = excl)
            }
            sb.append("echo \"R|$p|\$T|\$N\"\n")
        }
        sb.append("rm -f \"\$F\"\n")
        return sb.toString()
    }

    private fun parse(out: String): Map<String, Pair<Long, Int>> {
        val map = HashMap<String, Pair<Long, Int>>()
        for (line in out.lineSequence()) {
            val t = line.trim()
            if (!t.startsWith("R|")) continue
            val p = t.split("|")
            if (p.size < 4) continue
            val kb = p[2].toLongOrNull() ?: 0L
            val n = p[3].toIntOrNull() ?: 0
            map[p[1]] = kb to n
        }
        return map
    }

    /** 扫描已安装的常用软件，返回每个软件的专属清理计划与可清理大小（按大小降序） */
    fun scan(ctx: Context, pm: PrivilegeManager): PlanScanResult {
        if (pm.activeMode == PrivMode.NONE) return PlanScanResult(emptyList(), false, 0L)
        val installed = try { AppList.load(ctx, pm).map { it.pkg }.toHashSet() } catch (_: Throwable) { HashSet() }
        val plans = PLANS.filter { it.pkg in installed }.distinctBy { it.pkg }
        if (plans.isEmpty()) return PlanScanResult(emptyList(), true, 0L)
        val sizes = try {
            parse(pm.executor.exec(buildScript(plans, clean = false), 120_000).stdout)
        } catch (_: Throwable) {
            emptyMap()
        }
        val usage = plans.map { plan ->
            val v = sizes[plan.pkg]
            PlanUsage(plan, (v?.first ?: 0L) * 1024L, v?.second ?: 0)
        }.sortedWith(compareByDescending<PlanUsage> { it.bytes }.thenBy { it.plan.name })
        return PlanScanResult(usage, true, usage.sumOf { it.bytes })
    }

    /** 执行指定应用的清理计划（只删各计划目标目录的「内容」） */
    fun clean(ctx: Context, pm: PrivilegeManager, packages: Collection<String>): PlanCleanResult {
        if (pm.activeMode == PrivMode.NONE) return PlanCleanResult(0L, 0)
        val plans = PLANS.filter { it.pkg in packages }.distinctBy { it.pkg }
        if (plans.isEmpty()) return PlanCleanResult(0L, 0)
        val out = try {
            pm.executor.exec(buildScript(plans, clean = true), 180_000).stdout
        } catch (_: Throwable) {
            ""
        }
        val sizes = parse(out)
        val kb = plans.sumOf { sizes[it.pkg]?.first ?: 0L }
        val apps = plans.count { (sizes[it.pkg]?.second ?: 0) > 0 }
        return PlanCleanResult(kb * 1024L, apps)
    }
}
