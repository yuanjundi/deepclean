package com.deepclean.app

import android.app.Application
import com.deepclean.app.core.PayloadStore
import com.deepclean.app.core.PrivilegeManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 提前初始化权限中枢并注册 Shizuku 监听
        PrivilegeManager.get(this)
        // 把 APK 内置的多种提权载荷（按机型/内核分类）展开到私有目录，首次启动时一次性完成；只补缺不覆盖用户导入的载荷
        try {
            PayloadStore.installBuiltin(this)
        } catch (_: Throwable) {
        }
    }
}
