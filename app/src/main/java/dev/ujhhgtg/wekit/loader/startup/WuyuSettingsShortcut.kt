package dev.ujhhgtg.wekit.loader.startup

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.activity.settings.SettingsActivity
import dev.ujhhgtg.wekit.activity.wuyu.WuyuLaunchRequest
import dev.ujhhgtg.wekit.dexkit.DexUpdateCoordinator
import dev.ujhhgtg.wekit.utils.hookBeforeDirectly
import java.util.concurrent.atomic.AtomicBoolean

object WuyuSettingsShortcut {
    private val installed = AtomicBoolean()

    fun install() {
        if (!installed.compareAndSet(false, true)) return
        LauncherUI::class.reflekt().apply {
            firstMethod { name = "onCreate" }.hookBeforeDirectly {
                val activity = thisObject as Activity
                val intent = activity.intent ?: return@hookBeforeDirectly
                if (consumeDexRequest(activity, intent)) return@hookBeforeDirectly
                intent.getStringExtra(BuildConfig.TAG) ?: return@hookBeforeDirectly
                intent.removeExtra(BuildConfig.TAG)
                Handler(Looper.getMainLooper()).postDelayed({
                    activity.startActivity(Intent(activity, SettingsActivity::class.java))
                }, 500)
            }

            firstMethod { name = "onNewIntent" }.hookBeforeDirectly {
                val activity = thisObject as Activity
                val intent = args[0] as Intent
                if (consumeDexRequest(activity, intent)) return@hookBeforeDirectly
                intent.getStringExtra(BuildConfig.TAG) ?: return@hookBeforeDirectly
                intent.removeExtra(BuildConfig.TAG)
                activity.startActivity(Intent(activity, SettingsActivity::class.java))
            }
        }
    }

    private fun consumeDexRequest(activity: Activity, intent: Intent): Boolean {
        if (intent.getStringExtra(WuyuLaunchRequest.EXTRA_ACTION) != WuyuLaunchRequest.UPDATE_DEX) {
            return false
        }
        val requestId = intent.getStringExtra(WuyuLaunchRequest.EXTRA_REQUEST_ID)
        intent.removeExtra(WuyuLaunchRequest.EXTRA_ACTION)
        intent.removeExtra(WuyuLaunchRequest.EXTRA_REQUEST_ID)
        if (!requestId.isNullOrBlank()) DexUpdateCoordinator.requestManual(activity, requestId)
        return true
    }
}
