package dev.ujhhgtg.wekit.loader.startup

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.activity.settings.SettingsActivity
import dev.ujhhgtg.wekit.utils.WeLogger
import java.util.concurrent.atomic.AtomicBoolean

/** A host Settings action installed independently of feature/Dex resolution. */
object WuyuHostSettingsEntry {
    private val installed = AtomicBoolean()
    private const val MENU_ID = 0x697779
    @Volatile var status = "尚未打开微信设置页"
        private set

    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity.javaClass.name !in setOf(
                        "com.tencent.mm.plugin.setting.ui.setting.SettingsUI",
                        "com.tencent.mm.plugin.setting.ui.setting_new.MainSettingsUI",
                    )) return
                activity.window.decorView.post {
                    if (activity.isFinishing || activity.isDestroyed) return@post
                    try {
                        activity.reflekt().firstMethod {
                            name = "addTextOptionMenu"
                            parameters(Int::class, String::class, MenuItem.OnMenuItemClickListener::class)
                            superclass(true)
                        }.invoke(MENU_ID, "遥遥领先", MenuItem.OnMenuItemClickListener {
                            try {
                                activity.startActivity(Intent(activity, SettingsActivity::class.java))
                            } catch (error: Exception) {
                                status = "打开模块设置失败：${error.javaClass.simpleName}"
                                WeLogger.e("WuyuHostSettingsEntry", status, error)
                                android.widget.Toast.makeText(activity, status, android.widget.Toast.LENGTH_LONG).show()
                            }
                            true
                        })
                        status = "已添加微信设置页右上角入口：${activity.javaClass.simpleName}"
                    } catch (error: Exception) {
                        status = "微信设置入口失败：${error.javaClass.simpleName}"
                        WeLogger.e("WuyuHostSettingsEntry", status, error)
                    }
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
