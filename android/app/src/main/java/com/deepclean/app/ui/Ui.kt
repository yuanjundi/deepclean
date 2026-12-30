package com.deepclean.app.ui

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding

val Activity.isNight: Boolean
    get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/** 全面屏（内容延伸到状态栏/导航栏后面），并设置系统栏图标深浅 */
fun Activity.edgeToEdge(lightStatusIcons: Boolean, lightNavIcons: Boolean) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val c = WindowInsetsControllerCompat(window, window.decorView)
    c.isAppearanceLightStatusBars = lightStatusIcons
    c.isAppearanceLightNavigationBars = lightNavIcons
}

fun View.applyTopInset(extraDp: Int) {
    val extra = (extraDp * resources.displayMetrics.density).toInt()
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val top = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top
        v.updatePadding(top = extra + top)
        insets
    }
    ViewCompat.requestApplyInsets(this)
}

fun View.applyBottomInset(extraDp: Int) {
    val extra = (extraDp * resources.displayMetrics.density).toInt()
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
        v.updatePadding(bottom = extra + bottom)
        insets
    }
    ViewCompat.requestApplyInsets(this)
}

fun View.applyHorizontalInsets(extraDp: Int) {
    val extra = (extraDp * resources.displayMetrics.density).toInt()
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        v.updatePadding(left = extra + sb.left, right = extra + sb.right)
        insets
    }
    ViewCompat.requestApplyInsets(this)
}

fun View.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
