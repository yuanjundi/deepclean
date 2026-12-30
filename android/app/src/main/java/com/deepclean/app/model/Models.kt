package com.deepclean.app.model

/** 单个应用的缓存信息 */
data class AppCacheInfo(
    val pkg: String,
    val label: String,
    val uid: Int,
    val cacheBytes: Long,
    val dataBytes: Long,
    val isSystem: Boolean,
    val source: String = "stats"
)

/** 清理结果 */
data class CleanOutcome(
    val freedBytes: Long,
    val okCount: Int = 0,
    val failCount: Int = 0,
    val message: String = ""
)
