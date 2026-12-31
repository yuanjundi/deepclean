package com.deepclean.app.core

import android.content.Context
import android.content.SharedPreferences

/**
 * boot 镜像解析结果与「选用载荷」状态。
 *
 * 解析成功后记录内核 release 与匹配到的载荷 id；执行自动提权时该载荷被优先选用。
 * 取消解析 / 回退通用载荷时清除，恢复按设备指纹自动匹配。
 */
object BootProfileStore {
    private const val PREF = "deepclean_boot_profile"
    private const val KEY_RELEASE = "release"
    private const val KEY_PAYLOAD_ID = "payload_id"
    private const val KEY_CHAIN = "chain"
    private const val KEY_IS_CUSTOM = "is_custom"   // true = 用户导入 boot 解析得到的自定义 profile

    data class Selection(
        val release: String,
        val payloadId: String,
        val chain: String,
        val isCustom: Boolean
    )

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun save(ctx: Context, release: String, payloadId: String, chain: String, isCustom: Boolean) {
        prefs(ctx).edit()
            .putString(KEY_RELEASE, release)
            .putString(KEY_PAYLOAD_ID, payloadId)
            .putString(KEY_CHAIN, chain)
            .putBoolean(KEY_IS_CUSTOM, isCustom)
            .apply()
    }

    fun get(ctx: Context): Selection? {
        val p = prefs(ctx)
        val id = p.getString(KEY_PAYLOAD_ID, "") ?: ""
        if (id.isBlank()) return null
        return Selection(
            release = p.getString(KEY_RELEASE, "") ?: "",
            payloadId = id,
            chain = p.getString(KEY_CHAIN, "") ?: "",
            isCustom = p.getBoolean(KEY_IS_CUSTOM, false)
        )
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }

    /** 已选载荷仍存在且 release 与当前设备一致时才生效（避免选了别的机型的载荷） */
    fun effective(ctx: Context, currentRelease: String, availableIds: Set<String>): Selection? {
        val s = get(ctx) ?: return null
        if (s.payloadId !in availableIds) return null
        if (s.release.isNotBlank() && currentRelease.isNotBlank() && !currentRelease.startsWith(s.release)) return null
        return s
    }
}
