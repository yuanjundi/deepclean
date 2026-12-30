package com.deepclean.app.core

import android.content.Context

/** 轻量偏好设置 */
object Settings {
    private const val PREFS = "deepclean_prefs"
    private const val KEY_DEEP = "deep_mode"

    /** 深度模式（更狠）：额外选项，默认关闭 */
    fun isDeep(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DEEP, false)

    fun setDeep(ctx: Context, v: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DEEP, v).apply()
    }
}
