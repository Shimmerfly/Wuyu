@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package dev.ujhhgtg.wekit.features.items.contacts

import android.app.Activity
import android.content.Context
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.net.WeNetSceneApi
import dev.ujhhgtg.wekit.features.api.net.models.protobuf.WeProto
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.IntNumberPickerWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.TextFieldDialogWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.reflection.BString
import dev.ujhhgtg.wekit.utils.reflection.int
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import java.util.LinkedList
import java.util.concurrent.ConcurrentHashMap

/** Nearby protobuf field 26 is the lbs_ticket forwarded by the host's profile entry. */
@Serializable
data class NearbyRequestCandidate(
    @ProtoNumber(1) val username: String = "",
    @ProtoNumber(2) val nickname: String = "",
    @ProtoNumber(7) val sex: Int = 0,
    @ProtoNumber(26) val ticket: String = "",
)

data class NearbyRequestOutcome(val errType: Int, val errCode: Int, val message: String?)

object AutoAddNearbyFriends : ClickableFeature(), IResolveDex {
    override val technicalId = "自动添加附近的人"
    override val nameRes = R.string.feature_auto_add_nearby_friends_name
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS)
    override val descriptionRes = R.string.feature_auto_add_nearby_friends_description

    private const val MENU_ID = 6
    private var greeting by prefOption("nearby_friend_greeting", "你好，很高兴认识你")
    private var intervalSeconds by prefOption("nearby_friend_interval_seconds", 5)
    private var owner: CoroutineScope? = null
    private var batch: Job? = null
    private val pending = ConcurrentHashMap<Any, CompletableDeferred<NearbyRequestOutcome>>()
    private val running = MutableStateFlow(false)
    private val feedback = MutableStateFlow("打开微信“附近的人”，在右上角菜单中选择本功能，再勾选联系人。")
    private val results = MutableStateFlow<Map<String, String>>(emptyMap())

    private val methodCreateMenu by dexMethod()
    private val methodMenuOnClick by dexMethod()
    private val classClassicMenuOwner by dexClass()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        val finderMenus = dexKit.findMethod {
            matcher { usingEqStrings("NearbyPersonUIC", "showLiveBottomSheet create menu.") }
        }
        if (finderMenus.isNotEmpty()) {
            check(finderMenus.size == 1) { "Ambiguous nearby menu: $finderMenus" }
            methodCreateMenu.setDescriptor(finderMenus.single())
            classClassicMenuOwner.setPlaceholderDescriptor(expectedFailure = true, reason = "Finder nearby controller provides the menu")
            methodMenuOnClick.find(dexKit) {
                matcher {
                    usingEqStrings("com.tencent.mm.plugin.nearby.ui.NearbySayHiListUI")
                    name = "onMMMenuItemSelected"
                }
            }
        } else {
            classClassicMenuOwner.find(dexKit) {
                searchPackages("com.tencent.mm.plugin.nearby.ui")
                matcher {
                    addFieldForType("com.tencent.mm.plugin.nearby.ui.NearbyFriendsUI")
                    addMethod {
                        name = "onMenuItemClick"
                        paramTypes("android.view.MenuItem")
                        returnType("boolean")
                        addInvoke { name = "<init>"; paramTypes("android.content.Context", "int", "boolean") }
                    }
                }
            }
            methodCreateMenu.find(dexKit) {
                searchPackages("com.tencent.mm.plugin.nearby.ui")
                matcher {
                    declaredClass { addMethod { name = "<init>"; paramTypes(classClassicMenuOwner.data.name) } }
                    name = "onCreateMMMenu"
                    paramCount(1)
                    returnType("void")
                }
            }
            methodMenuOnClick.find(dexKit) {
                searchPackages("com.tencent.mm.plugin.nearby.ui")
                matcher {
                    declaredClass { addFieldForType(classClassicMenuOwner.data.name) }
                    name = "onMMMenuItemSelected"
                    paramTypes("android.view.MenuItem", "int")
                    usingEqStrings("k_say_hi_type")
                }
            }
        }
    }
    // The host explicitly separates opcode 2 (request) from opcode 3 (accept).
    // Nine-argument overload retains nearby anti-spam tickets, scene 18 and the greeting.
    private val ctorSendVerification by dexConstructor {
        searchPackages("com.tencent.mm.pluginsdk.model")
        matcher {
            declaredClass {
                usingEqStrings("MicroMsg.NetSceneVerifyUser.dkverify",
                    "This NetSceneVerifyUser init NEVER use opcode == MM_VERIFYUSER_VERIFYOK")
            }
            paramTypes(int, List::class.java, List::class.java, List::class.java,
                BString, BString, Map::class.java, BString, BString)
        }
    }

    override fun onEnable() {
        owner?.cancel()
        owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        ctorSendVerification.constructor.declaringClass.reflekt().firstMethod {
            name = "onGYNetEnd"
        }.hookAfter {
            pending.remove(thisObject)?.complete(NearbyRequestOutcome(args[1] as Int, args[2] as Int, args[3] as String?))
        }
        // Adding before the host's empty-menu check suppresses all five original menu entries.
        methodCreateMenu.hookAfter {
            args[0]!!.reflekt().firstMethod { parameters(int, CharSequence::class) }
                .invoke(MENU_ID, localizedContactsString(R.string.contacts_auto_add_nearby_menu))
        }
        methodMenuOnClick.hookBefore {
            if ((args[0] as MenuItem).itemId != MENU_ID) return@hookBefore
            result = null
            val controller: Any
            val activity: Activity
            if (classClassicMenuOwner.isPlaceholder) {
                controller = thisObject!!.reflekt().firstField {
                    type { it.name == "com.tencent.mm.plugin.finder.nearby.person.NearbyPersonV1UIC" }
                }.get()!!
                activity = controller.reflekt().invokeMethod("getActivity", superclass = true) as Activity
            } else {
                val menuOwner = thisObject!!.reflekt().firstField { type = classClassicMenuOwner.clazz }.get()!!
                activity = menuOwner.reflekt().firstField {
                    type { it.name == "com.tencent.mm.plugin.nearby.ui.NearbyFriendsUI" }
                }.get() as Activity
                controller = activity
            }
            val friends = controller.reflekt().firstField { type = List::class }.get() as List<*>
            val candidates = friends.map { friend ->
                WeProto.decode<NearbyRequestCandidate>(friend!!.reflekt().invokeMethod("toByteArray", superclass = true) as ByteArray)
            }.filter { it.username.isNotBlank() && it.sex != 10000 }.distinctBy { it.username }
            showPanel(activity, candidates)
        }
    }

    override fun onDisable() {
        stop()
        owner?.cancel()
        owner = null
        pending.values.forEach { it.cancel() }
        pending.clear()
    }

    override fun onClick(context: ComponentActivity) = showPanel(context, emptyList())

    private fun showPanel(context: Context, candidates: List<NearbyRequestCandidate>) {
        showComposeDialog(context) {
            val busy by running.collectAsState()
            val message by feedback.collectAsState()
            val itemResults by results.collectAsState()
            var text by remember { mutableStateOf(greeting) }
            var interval by remember { mutableIntStateOf(intervalSeconds.coerceIn(3, 60)) }
            val selected = remember { mutableStateMapOf<String, Boolean>() }
            DisposableEffect(Unit) { onDispose { stop() } }
            AlertDialogContent(
                title = { Text("添加附近的人") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 540.dp)) {
                        item {
                            SegmentedColumn(title = "发送设置") {
                                item {
                                    TextFieldDialogWidget(title = "问候语", value = text,
                                        onValueChange = { text = it.take(120); greeting = text },
                                        dialogTitle = "问候语（最多 120 字）", confirmLabel = "确定", dismissLabel = "取消",
                                        enabled = !busy, filter = { it.take(120) })
                                }
                                item {
                                    IntNumberPickerWidget(title = "发送间隔", value = interval, startInt = 3, endInt = 60,
                                        stepSize = 1, valueSuffix = " 秒", enabled = !busy,
                                        onValueChange = { interval = it; intervalSeconds = it })
                                }
                                item { BaseWidget(title = "进度", description = message) }
                            }
                        }
                        if (candidates.isEmpty()) item {
                            Text("这里用于配置和查看进度。请进入微信附近的人页面，从右上角菜单打开本功能以读取当前列表。")
                        }
                        items(candidates, key = { it.username }) { candidate ->
                            SegmentedColumn {
                                item {
                                    BaseWidget(title = candidate.nickname.ifBlank { candidate.username },
                                        description = itemResults[candidate.username] ?: candidate.username,
                                        enabled = !busy, onClick = { selected[candidate.username] = selected[candidate.username] != true },
                                        trailingContent = {
                                            Checkbox(checked = selected[candidate.username] == true, enabled = !busy,
                                                onCheckedChange = { selected[candidate.username] = it })
                                        })
                                }
                            }
                        }
                        item { Text("请求结果只表示服务器是否接受申请，不表示对方已经通过好友验证。关闭此面板会停止后续发送。") }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { stop(); onDismiss() }) { Text("关闭") }
                },
                confirmButton = {
                    if (busy) TextButton(onClick = ::stop) { Text("停止") }
                    else TextButton(onClick = {
                        val targets = candidates.filter { selected[it.username] == true }
                        start(targets)
                    }, enabled = candidates.any { selected[it.username] == true } && text.isNotBlank() && isEnabled) {
                        Text("发送所选 (${candidates.count { selected[it.username] == true }})")
                    }
                },
            )
        }
    }

    private fun start(targets: List<NearbyRequestCandidate>) {
        if (targets.isEmpty() || batch?.isActive == true) return
        val scope = owner ?: return
        val requestText = greeting.trim()
        if (requestText.isBlank()) return
        val delayMillis = intervalSeconds.coerceIn(3, 60) * 1000L
        batch = scope.launch {
            running.value = true
            results.value = emptyMap()
            var current: NearbyRequestCandidate? = null
            try {
                for ((index, target) in targets.withIndex()) {
                    current = target
                    feedback.value = "正在发送 ${index + 1}/${targets.size}：${target.nickname.ifBlank { target.username }}"
                    results.value += target.username to "发送中…"
                    val outcome = send(target, requestText)
                    if (outcome == null) {
                        results.value += target.username to "等待结果超时，实际提交状态未知"
                        feedback.value = "已停止：本项结果超时，请先检查微信中的申请记录。"
                        return@launch
                    }
                    val successful = outcome.errType == 0 && outcome.errCode == 0
                    results.value += target.username to if (successful) "申请已提交，等待对方通过" else
                        "发送失败 (${outcome.errType}/${outcome.errCode})：${outcome.message.orEmpty()}"
                    if (!successful) {
                        feedback.value = "已停止：服务器返回失败，未继续发送剩余联系人。"
                        return@launch
                    }
                    current = null
                    if (index < targets.lastIndex) {
                        feedback.value = "已提交 ${index + 1}/${targets.size}，等待 ${delayMillis / 1000} 秒…"
                        delay(delayMillis)
                    }
                }
                feedback.value = "完成：已提交 ${targets.size} 项好友申请。"
            } catch (cancelled: CancellationException) {
                current?.let { results.value += it.username to "等待已停止；已提交请求的结果请在微信确认" }
                throw cancelled
            } catch (error: Exception) {
                current?.let { results.value += it.username to "发送异常：${error.message}" }
                feedback.value = "已停止：${error.message}"
                WeLogger.e("AutoAddNearbyFriends", "nearby request failed", error)
            } finally { running.value = false }
        }
    }

    private suspend fun send(target: NearbyRequestCandidate, text: String): NearbyRequestOutcome? {
        val tickets = LinkedList<String>().apply { if (target.ticket.isNotBlank()) add(target.ticket) }
        val scene = ctorSendVerification.newInstance(2, listOf(target.username), listOf(18), tickets,
            text, "", null, "", "")
        val completion = CompletableDeferred<NearbyRequestOutcome>()
        pending[scene] = completion
        return try {
            WeNetSceneApi.sendNetScene(scene)
            withTimeoutOrNull(30_000) { completion.await() }
        } finally { pending.remove(scene) }
    }

    private fun stop() {
        if (batch?.isActive == true) {
            batch?.cancel()
            feedback.value = "已停止后续发送；当前已提交的请求请在微信确认结果。"
        }
    }
}
