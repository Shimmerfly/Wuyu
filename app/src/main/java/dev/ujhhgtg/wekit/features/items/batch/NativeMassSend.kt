package dev.ujhhgtg.wekit.features.items.batch

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.material3.Text
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.toClassOrNull
import dev.ujhhgtg.wekit.features.api.ui.WeShortVideosShareMenuApi
import dev.ujhhgtg.wekit.features.api.ui.WeStartActivityApi
import dev.ujhhgtg.wekit.features.core.BaseFeature
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.Button
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import dev.ujhhgtg.wekit.utils.android.showToast
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * Only pass an explicitly chosen Finder card between WeChat's own selector, composer and
 * preview. Never synthesize a successful result, save a recipient list, or call a send API.
 * The preview normally returns only a result code; the native picker carries SELECT_OBJECT.
 */
object NativeMassSend : WeShortVideosShareMenuApi.IMenuItemsProvider {
    private const val PREFIX = "com.tencent.mm.plugin.masssend.ui."
    private const val CONTACTS = PREFIX + "MassSendSelectContactUI"
    private const val EDITOR = PREFIX + "MassSendMsgUI"
    private const val PREVIEW = PREFIX + "MassSendSelectPreviewFinderActivity"
    private const val SESSION = "wuyu.native.masssend.selection"
    private const val OBJECT = "SELECT_OBJECT"
    // Keep our preview separate from the native picker. A late result after process death
    // must never enter WeChat's request 10 handler with a null Intent.
    private const val REQUEST_PREVIEW = 0x5722
    private const val REQUEST_FINDER = 10
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private class Selection(val bytes: ByteArray) {
        val id = UUID.randomUUID().toString()
        var editor: WeakReference<Activity>? = null
        var previewStarted = false
    }
    private var selection: Selection? = null
    @Volatile private var installed = false
    fun status(): String = when {
        !installed -> "未接入此版本的视频号预览"
        !WeStartActivityApi.isActive -> "微信页面服务未就绪"
        !WeShortVideosShareMenuApi.isActive -> "视频号分享菜单等待解析或启动"
        else -> "分享菜单和预览已接入；选择好友后由微信确认发送"
    }
    private val expire = Runnable { clear() }
    private fun clear() {
        selection = null
        handler.removeCallbacks(expire)
    }

    private val next = WeStartActivityApi.IStartActivityListener { param, intent ->
        if (intent.component?.className != EDITOR || intent.component?.packageName != HostInfo.packageName) {
            return@IStartActivityListener
        }
        val selector = param.thisObject as? Activity ?: return@IStartActivityListener
        if (selector.javaClass.name != CONTACTS) return@IStartActivityListener
        val token = selector.intent.getStringExtra(SESSION) ?: return@IStartActivityListener
        if (!intent.getStringExtra("mass_send_contact_list").isNullOrBlank()) intent.putExtra(SESSION, token)
    }

    private fun available(name: String): Boolean {
        val component = ComponentName(HostInfo.packageName, name)
        val info = HostInfo.application.packageManager.resolveActivity(Intent().setComponent(component), 0)
            ?.activityInfo ?: return false
        return info.enabled && info.applicationInfo.enabled && info.name == name && info.packageName == HostInfo.packageName
    }

    fun install(owner: BaseFeature) {
        if (!available(CONTACTS) || !available(EDITOR) || !available(PREVIEW)) return
        val editor = checkNotNull(EDITOR.toClassOrNull()) { "Registered mass-send editor is not loaded" }
        val create = editor.reflekt().firstMethodOrNull {
            name = "onCreate"
            parameters(Bundle::class)
        } ?: error("Missing mass-send editor creation callback")
        val receive = editor.reflekt().firstMethodOrNull {
            name = "onActivityResult"
            parameters(Int::class, Int::class, Intent::class)
        } ?: error("Missing mass-send editor result callback")
        with(owner) {
            create.hookAfter {
                val activity = thisObject as Activity
                val token = activity.intent.getStringExtra(SESSION) ?: return@hookAfter
                if (activity.isFinishing) return@hookAfter
                val card = selection
                if (card == null || token != card.id) {
                    activity.intent.removeExtra(SESSION)
                    showToast(activity, "视频号选择已过期，未发送。请从视频分享菜单重新选择")
                    return@hookAfter
                }
                card.editor = WeakReference(activity)
                // A recreation can happen before the first posted launch, or while the
                // preview is already on top. Only the former still needs to launch.
                if (card.previewStarted) return@hookAfter
                activity.window.decorView.post {
                    if (selection !== card || card.previewStarted || card.editor?.get() !== activity ||
                        activity.isFinishing || activity.isDestroyed) return@post
                    card.previewStarted = true
                    val intent = Intent().setClassName(activity, PREVIEW).putExtra(OBJECT, card.bytes)
                    try {
                        @Suppress("DEPRECATION")
                        activity.startActivityForResult(intent, REQUEST_PREVIEW)
                    } catch (error: RuntimeException) {
                        activity.intent.removeExtra(SESSION)
                        clear()
                        showToast(activity, "微信未能打开视频号预览，未发送")
                    }
                }
            }
            receive.hookBefore {
                if (args[0] != REQUEST_PREVIEW) return@hookBefore
                val activity = thisObject as Activity
                val token = activity.intent.getStringExtra(SESSION) ?: return@hookBefore
                activity.intent.removeExtra(SESSION)
                val card = selection
                if (card == null || !card.previewStarted || card.id != token || card.editor?.get() !== activity) {
                    if (args[1] == Activity.RESULT_OK) showToast(activity, "视频预览已过期，未发送")
                    return@hookBefore
                }
                clear()
                if (args[1] != Activity.RESULT_OK) return@hookBefore
                // Only the host preview's actual confirmation can reach the native send action.
                args[2] = Intent().putExtra(OBJECT, card.bytes)
                args[0] = REQUEST_FINDER
            }
        }
        WeStartActivityApi.addListener(next)
        WeShortVideosShareMenuApi.addProvider(this)
        installed = true
    }

    fun uninstall() {
        installed = false
        clear()
        WeStartActivityApi.removeListener(next)
        WeShortVideosShareMenuApi.removeProvider(this)
    }

    fun open(activity: Activity, bytes: ByteArray? = null) {
        if (bytes != null && (!installed || !available(PREVIEW))) {
            showToast(activity, "此版本没有可用的视频号预览，未发送")
            return
        }
        if (!available(CONTACTS) || !available(EDITOR)) {
            showToast(activity, "此版本未提供微信原生群发助手")
            return
        }
        if (selection?.editor?.get()?.let { !it.isFinishing && !it.isDestroyed } == true) {
            showToast(activity, "请先完成或取消当前视频号预览")
            return
        }
        clear()
        val intent = Intent().setClassName(activity, CONTACTS)
        if (bytes != null) {
            val card = Selection(bytes)
            selection = card
            intent.putExtra(SESSION, card.id)
            handler.postDelayed(expire, 5 * 60_000L)
        }
        try {
            activity.startActivity(intent)
        } catch (error: RuntimeException) {
            clear()
            showToast(activity, "微信无法打开好友选择页，未发送")
        }
    }

    override fun getMenuItems() = listOf(
        WeShortVideosShareMenuApi.MenuItem(
            777022, "原生群发", HostInfo.application.getDrawable(android.R.drawable.ic_menu_share)!!,
            onFinderItem = ::chooseCard,
        ),
    )

    private fun chooseCard(item: Any) {
        val activity = getTopMostActivity() ?: return
        if (!WeStartActivityApi.isActive) {
            showToast(activity, "微信页面服务未就绪，请在运行诊断中检查")
            return
        }
        val data = runCatching {
            val finder = item.reflekt()
            val share = finder.firstMethod {
                name = "checkIsEnableShare"
                parameters(Int::class)
            }
            // Keep host restrictions, including posts disallowing one of the share destinations.
            if (finder.firstMethod { name = "getMediaType"; parameters() }.invoke() != 4 ||
                finder.firstMethod { name = "isPrivate"; parameters() }.invoke() == true ||
                finder.firstMethodOrNull { name = "isOnlySelfSee"; parameters() }?.invoke() == true ||
                share.invoke(102) != true || share.invoke(103) != true
            ) {
                showToast(activity, "此视频不支持分享")
                return
            }
            val feed = finder.firstMethod { name = "getFeedObject"; parameters() }.invoke()!!
            feed.reflekt().firstMethod { name = "toByteArray"; parameters(); superclass(true) }.invoke() as ByteArray
        }.getOrNull()
        if (data == null || data.isEmpty() || data.size > 384 * 1024) {
            showToast(activity, "当前视频卡片无法交给微信预览，未发送")
            return
        }
        showComposeDialog(activity) {
            AlertDialogContent(
                title = { Text("微信原生群发助手") },
                text = { Text("选择好友后，微信会打开当前视频号卡片预览。请核对好友和视频，确认后由微信发送。") },
                confirmButton = { Button(onClick = { onDismiss(); open(activity, data) }) { Text("选择好友") } },
                dismissButton = { TextButton(onDismiss) { Text("取消") } },
            )
        }
    }
}
