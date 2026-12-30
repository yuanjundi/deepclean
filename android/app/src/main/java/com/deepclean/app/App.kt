package com.deepclean.app

import android.app.Application
import com.deepclean.app.core.PrivilegeManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 提前初始化权限中枢并注册 Shizuku 监听
        PrivilegeManager.get(this)
    }
}
