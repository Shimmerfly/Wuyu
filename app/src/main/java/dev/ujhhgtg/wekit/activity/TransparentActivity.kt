package dev.ujhhgtg.wekit.activity

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.utils.android.isDarkMode

class TransparentActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.apply {
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            requestFeature(Window.FEATURE_NO_TITLE)
            addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            WindowInsetsControllerCompat(this, this.decorView).isAppearanceLightStatusBars = !isDarkMode
        }
        setTheme(android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)

        val actionId = intent.getStringExtra(ACTION_ID) ?: run { finish(); return }
        val action = pendingActions.remove(actionId) ?: run { finish(); return }
        action(this)
    }

    companion object {
        private const val ACTION_ID = "wuyu.transparent.action"
        private val pendingActions = java.util.concurrent.ConcurrentHashMap<String, FragmentActivity.() -> Unit>()

        fun launch(context: Context, action: FragmentActivity.() -> Unit) {
            val id = java.util.UUID.randomUUID().toString()
            pendingActions[id] = action
            try { context.startActivity(
                Intent(context, TransparentActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(BuildConfig.TAG, true)
                    putExtra(ACTION_ID, id)
                }
            ) } catch (error: Exception) {
                pendingActions.remove(id)
                throw error
            }
        }
    }
}
