package dev.ujhhgtg.wekit.features.items.chat

import android.app.Activity
import android.app.Person
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.reflekt.utils.toClass
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.IntNumberPickerWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.getSystemService
import dev.ujhhgtg.wekit.utils.reflection.BString
import dev.ujhhgtg.wekit.utils.reflection.int
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object ExternalSharingEvolved : ClickableFeature(), IResolveDex {
    override val technicalId = "分享进化"
    override val nameRes = R.string.feature_external_sharing_evolved_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_external_sharing_evolved_description

    private const val TAG = "ExternalSharingEvolved"
    private const val PREFIX = "sharing_target_"
    private const val EXTRA_TARGET = "dev.ujhhgtg.wekit.SHARING_TARGET"
    private const val EXTRA_ROUTED = "dev.ujhhgtg.wekit.SHARING_ROUTED"
    private const val SHARE_ACTIVITY = "com.tencent.mm.ui.tools.ShareImgUI"
    private const val SELECT_ACTIVITY = "com.tencent.mm.ui.transmit.SelectConversationUI"
    private var targetCount by prefOption("external_sharing_target_count", 3)
    private var refreshAtStartup by prefOption("external_sharing_refresh_at_startup", true)
    private var publishedIds by prefOption("external_sharing_published_ids", emptySet<String>())
    private var scope: CoroutineScope? = null
    private var refreshJob: Job? = null
    private val status = MutableStateFlow("尚未刷新")
    private val refreshing = MutableStateFlow(false)
    private val methodChooseRecipient by dexMethod {
        matcher {
            declaredClass(SELECT_ACTIVITY)
            usingEqStrings("MicroMsg.SelectConversationUI", "doClickUser=%s")
            paramTypes(BString)
            returnType("void")
        }
    }

    override fun onEnable() {
        scope?.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        // ShareImgUI does not read Select_Conv_User itself. Carry our chosen target to the
        // host's actual selector, then use its own click handler and send-confirmation flow.
        Activity::class.reflekt().firstMethod {
            name = "startActivityForResult"
            parameters(Intent::class, int, Bundle::class)
        }.hookBefore {
            val activity = thisObject as Activity
            if (activity.javaClass.name != SHARE_ACTIVITY) return@hookBefore
            val outgoing = args[0] as Intent
            if (outgoing.component?.className != SELECT_ACTIVITY) return@hookBefore
            val source = activity.intent
            val target = source.getStringExtra(EXTRA_TARGET)
                ?: source.getStringExtra(Intent.EXTRA_SHORTCUT_ID)?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)
                ?: return@hookBefore
            if ("$PREFIX$target" !in publishedIds) return@hookBefore
            outgoing.putExtra(EXTRA_TARGET, target)
        }
        SELECT_ACTIVITY.toClass().reflekt().firstMethod {
            name = "onCreate"
            parameters(Bundle::class)
        }.hookAfter {
            val activity = thisObject as Activity
            val intent = activity.intent
            val target = intent.getStringExtra(EXTRA_TARGET) ?: return@hookAfter
            if (intent.getBooleanExtra(EXTRA_ROUTED, false) || "$PREFIX$target" !in publishedIds) return@hookAfter
            intent.putExtra(EXTRA_ROUTED, true)
            activity.window.decorView.post {
                if (!activity.isFinishing && !activity.isDestroyed && isEnabled) {
                    runCatching { methodChooseRecipient.method.invoke(activity, target) }
                        .onFailure {
                            WeLogger.e(TAG, "recipient selection failed; host selector retained", it)
                            Toast.makeText(activity, "目标定位失败，请在微信选人页选择联系人", Toast.LENGTH_LONG).show()
                        }
                }
            }
        }
        if (refreshAtStartup) requestRefresh()
    }

    override fun onDisable() {
        scope?.cancel()
        scope = null
        refreshJob = null
        refreshing.value = false
        runCatching { clearOwnedShortcuts() }
            .onFailure { status.value = "清理失败：${it.message}"; WeLogger.e(TAG, "shortcut cleanup failed", it) }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            val message by status.collectAsState()
            val busy by refreshing.collectAsState()
            var count by remember { mutableIntStateOf(targetCount.coerceIn(1, 8)) }
            var autoRefresh by remember { mutableStateOf(refreshAtStartup) }
            AlertDialogContent(
                title = { Text("分享进化") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        SegmentedColumn(title = "快捷分享目标") {
                            item {
                                IntNumberPickerWidget(title = "目标数量", value = count, startInt = 1, endInt = 8,
                                    stepSize = 1, enabled = !busy,
                                    description = "按消息互动量选择好友；数量受系统剩余名额限制",
                                    onValueChange = { count = it; targetCount = it })
                            }
                            item {
                                SwitchWidget(title = "微信启动后自动刷新", checked = autoRefresh,
                                    enabled = !busy, onCheckedChange = { autoRefresh = it; refreshAtStartup = it })
                            }
                            item { BaseWidget(title = "状态", description = message) }
                            item {
                                BaseWidget(title = "刷新目标", description = "先启用本功能；读取当前好友互动量并发布",
                                    enabled = !busy && isEnabled, onClick = ::requestRefresh)
                            }
                            item {
                                BaseWidget(title = "清理本功能目标", description = "只清理分享进化创建的目标，已固定的目标将停用",
                                    enabled = !busy, onClick = {
                                        runCatching { clearOwnedShortcuts() }.onFailure { status.value = "清理失败：${it.message}" }
                                    })
                            }
                        }
                        Text("系统决定快捷目标是否显示在分享面板；选择目标后仍由微信确认发送。微信已有的其他快捷方式会保留。")
                    }
                },
                confirmButton = { TextButton(onDismiss) { Text("关闭") } },
            )
        }
    }

    private fun requestRefresh() {
        val owner = scope ?: run { status.value = "请先启用分享进化"; return }
        if (refreshJob?.isActive == true) return
        refreshJob = owner.launch {
            refreshing.value = true
            try {
                status.value = "等待微信联系人数据库…"
                while (isActive && !WeDatabaseApi.isReady) delay(500)
                val friends = withContext(Dispatchers.IO) {
                    WeDatabaseApi.getFriendsOrderedByMessageCount(targetCount.coerceIn(1, 8)).keys.toList()
                }
                val context = HostInfo.application
                val manager = context.getSystemService<ShortcutManager>()
                check(!manager.isRateLimitingActive) { "系统暂时限制刷新，请稍后重试" }
                val launcher = ComponentName(context.packageName, "com.tencent.mm.ui.LauncherUI")
                val oldOwned = manager.dynamicShortcuts.filter { it.id.startsWith(PREFIX) }
                val foreignCount = manager.dynamicShortcuts.count { !it.id.startsWith(PREFIX) && it.activity == launcher }
                val manifestCount = manager.manifestShortcuts.count { it.activity == launcher }
                val available = (manager.maxShortcutCountPerActivity - foreignCount - manifestCount).coerceAtLeast(0)
                val shortcuts = friends.take(available).mapIndexed { index, friend ->
                    val label = friend.remarkName.ifBlank { friend.nickname }.ifBlank { friend.wxId }
                    val person = Person.Builder().setName(label).setKey(friend.wxId).setImportant(true).build()
                    val builder = ShortcutInfo.Builder(context, "$PREFIX${friend.wxId}")
                        .setShortLabel(label.take(40))
                        .setActivity(launcher)
                        .setRank(index)
                        .setIcon(Icon.createWithResource(context, context.applicationInfo.icon))
                        .setCategories(setOf(Intent.CATEGORY_DEFAULT))
                        .setIntent(Intent(Intent.ACTION_SEND).apply {
                            component = ComponentName(context.packageName, SHARE_ACTIVITY)
                            type = "*/*"
                            putExtra(EXTRA_TARGET, friend.wxId)
                        })
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setPerson(person).setLongLived(true)
                    builder.build()
                }
                if (shortcuts.isEmpty()) {
                    clearOwnedShortcuts()
                    status.value = if (friends.isEmpty()) "没有可发布的好友目标" else "系统快捷方式名额已满，现有微信目标已保留"
                    return@launch
                }
                // Remove only our old slots before adding; never replace the host's complete list.
                manager.removeDynamicShortcuts(oldOwned.map { it.id })
                if (!manager.addDynamicShortcuts(shortcuts)) {
                    val restored = oldOwned.isEmpty() || manager.addDynamicShortcuts(oldOwned)
                    error(if (restored) "系统拒绝刷新，已保留原有目标" else "系统拒绝刷新；本功能目标需稍后重试")
                }
                val newIds = shortcuts.map { it.id }.toSet()
                val staleIds = (publishedIds + oldOwned.map { it.id }).filter { it !in newIds && it.startsWith(PREFIX) }
                if (staleIds.isNotEmpty()) {
                    manager.disableShortcuts(staleIds)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) manager.removeLongLivedShortcuts(staleIds)
                }
                manager.enableShortcuts(newIds.toList())
                publishedIds = newIds
                status.value = "已发布 ${shortcuts.size} 个目标：${shortcuts.joinToString { it.shortLabel.toString() }}"
                WeLogger.i(TAG, "published ${shortcuts.size} owned sharing targets")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                status.value = "刷新失败：${error.message}"
                WeLogger.e(TAG, "shortcut refresh failed", error)
            } finally { refreshing.value = false }
        }
    }

    private fun clearOwnedShortcuts() {
        val manager = HostInfo.application.getSystemService<ShortcutManager>()
        val ids = (publishedIds + manager.dynamicShortcuts.map { it.id } + manager.pinnedShortcuts.map { it.id })
            .filter { it.startsWith(PREFIX) }.distinct()
        if (ids.isNotEmpty()) {
            manager.removeDynamicShortcuts(ids)
            manager.disableShortcuts(ids)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) manager.removeLongLivedShortcuts(ids)
        }
        publishedIds = emptySet()
        status.value = "已清理 ${ids.size} 个本功能目标"
    }
}
