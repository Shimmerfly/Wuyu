package dev.ujhhgtg.wekit.features.items.system

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import dev.ujhhgtg.wekit.utils.android.showToast
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** A shortcut on the native login page; WeChat still owns SIM consent, verification and login. */
object NativePhoneLogin : ClickableFeature(), IResolveDex {
    override val technicalId = "原生本机号码登录"
    override val nameRes = R.string.wuyu135_native_phone_login_name
    override val descriptionRes = R.string.wuyu135_native_phone_login_description
    override val categoryIds = listOf(FeatureCategoryIds.SYSTEM_PRIVACY)
    override val defaultEnabled = false
    private const val LOGIN_ACTIVITY = "com.tencent.mm.plugin.account.ui.LoginPasswordUI"
    private val handler = Handler(Looper.getMainLooper())
    private val buttons = WeakHashMap<Activity, WeakReference<View>>()
    @Volatile var lastAction = "等待原生登录页"
        private set

    // Absent in 8.0.65: that LoginPasswordUI only offers password login.
    private val methodSelectNativeLogin by dexMethod(allowFailure = true) {
        matcher {
            declaredClass(LOGIN_ACTIVITY)
            usingEqStrings("current_number_login", "MicroMsg.LoginPasswordUI")
            paramTypes("int")
            returnType("void")
        }
    }

    // The URL-main-device login flow inserted a login mode before the gateway mode.
    // 8.0.67 has gateway=5; 8.0.71/78/80 have gateway=6. Select by this actual flow,
    // not versionName/versionCode or the obfuscated method name.
    private val methodLoginWithUrlFlow by dexMethod(allowFailure = true) {
        matcher {
            declaredClass(LOGIN_ACTIVITY)
            name = "onCreate"
            paramTypes("android.os.Bundle")
            returnType("void")
            usingEqStrings("TAGcheckLoginURLMainDevice begin ")
        }
    }

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (activity.javaClass.name == LOGIN_ACTIVITY) attach(activity)
        }
        override fun onActivityDestroyed(activity: Activity) = detach(activity)
        override fun onActivityStopped(activity: Activity) = detach(activity)
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    }

    override fun onEnable() {
        if (methodSelectNativeLogin.isPlaceholder) {
            lastAction = "当前微信构建没有原生本机号码登录入口"
            error(lastAction)
        }
        HostInfo.application.registerActivityLifecycleCallbacks(lifecycle)
        handler.post {
            if (isActive) getTopMostActivity()?.takeIf { it.javaClass.name == LOGIN_ACTIVITY }?.let(::attach)
        }
    }

    override fun onDisable() {
        HostInfo.application.unregisterActivityLifecycleCallbacks(lifecycle)
        handler.post { buttons.keys.toList().forEach(::detach) }
    }

    private fun attach(activity: Activity) {
        if (!isActive || methodSelectNativeLogin.isPlaceholder || activity.isFinishing || activity.isDestroyed) return
        if (buttons[activity]?.get()?.parent != null) return
        val root = activity.window.decorView as? FrameLayout ?: run {
            lastAction = "原生登录窗口不支持快捷入口布局"
            return
        }
        val density = activity.resources.displayMetrics.density
        val reference = WeakReference(activity)
        val button = Button(activity).apply {
            text = "本机号码登录"
            contentDescription = "打开微信原生本机号码登录"
            setOnClickListener {
                val owner = reference.get() ?: return@setOnClickListener
                if (!isActive || owner.isFinishing || owner.isDestroyed) return@setOnClickListener
                try {
                    // This changes the native page only. It does not click its submit button,
                    // manufacture tickets, set eligibility flags, or log the current account out.
                    methodSelectNativeLogin.method.invoke(owner, if (methodLoginWithUrlFlow.isPlaceholder) 5 else 6)
                    lastAction = "已打开原生本机号码登录，请在微信页面继续验证"
                    detach(owner)
                } catch (error: Exception) {
                    lastAction = "原生登录入口调用失败：${error.javaClass.simpleName}"
                    WeLogger.e("NativePhoneLogin", "Native login page selection failed", error)
                    showToast(owner, lastAction)
                }
            }
        }
        @Suppress("DEPRECATION")
        val inset = root.rootWindowInsets?.systemWindowInsetTop ?: 0
        root.addView(button, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = inset + (48 * density).toInt()
            marginEnd = (12 * density).toInt()
        })
        buttons[activity] = WeakReference(button)
        lastAction = "原生登录页快捷入口已就绪"
    }

    private fun detach(activity: Activity) {
        buttons.remove(activity)?.get()?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            AlertDialogContent(title = { Text("原生本机号码登录") }, text = {
                Text("开启后，支持此原生流程的微信登录页显示“本机号码登录”入口。点击只切换到原生页面，由微信处理 SIM、运营商授权和登录验证。\n\n$lastAction")
            }, confirmButton = { TextButton(onDismiss) { Text("关闭") } })
        }
    }
}
