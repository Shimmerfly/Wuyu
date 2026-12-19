package dev.ujhhgtg.wekit.features.items.chat

import android.os.SystemClock
import android.content.SharedPreferences
import androidx.compose.foundation.lazy.LazyColumn
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.dexkit.dsl.dexField
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.ui.WeCurrentConversationApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.utils.RuntimeConfig
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.runOnUiThread
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType
import java.lang.reflect.Modifier

object PeerTypingStatus : ClickableFeature(), IResolveDex {
    override val technicalId = "对方输入状态"
    override val nameRes = R.string.wuyu135_typing_name
    override val descriptionRes = R.string.wuyu135_typing_description
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    private val notification by dexMethod()
    private val decodeStatus by dexMethod()
    private val modernReceive by dexConstructor()
    private val legacyReceive by dexConstructor()
    @Volatile private var receivedEvents = 0L
    private val constructorEntries = java.util.concurrent.atomic.AtomicLong()
    private val dispatchEntries = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var rejectedEvent = "无"
    private val receivedScenes = java.util.WeakHashMap<Any, Boolean>()
    @Volatile private var lastSource = "尚无原生输入通知"
    private val modernTarget by dexField()
    private val modernStatus by dexField()
    private val legacyTarget by dexField()
    private val legacyStatus by dexField()
    @Volatile private var lastAccount = ""
    @Volatile private var lastConversation = ""
    @Volatile private var observedAt = 0L
    @Volatile private var typing = false
    private var showBadges by KvStore.prefOption("wuyu138_typing_badges", true)
    private var showTypingToast by KvStore.prefOption("wuyu138_typing_toast", false)
    private val accountListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "login_weixin_username") runOnUiThread {
            lastAccount = ""; lastConversation = ""; observedAt = 0; typing = false
            TypingReceiptBadges.accountChanged()
        }
    }
    fun diagnosticSummary(): String {
        if (lastAccount != WeApi.selfWxId || lastConversation != WeCurrentConversationApi.value || observedAt == 0L) return "当前会话尚未收到输入状态"
        val age = SystemClock.elapsedRealtime() - observedAt
        return if (typing && age < 15_000) "对方正在输入（微信状态通知，不是消息已读）"
            else "上次输入状态已停止或过期（${age / 1000}秒前）"
    }
    override fun resolveDex(dexKit: WuyuDexBridge) {
        val method = dexKit.findMethod { matcher {
            usingEqStrings("MicroMsg.SignallingComponent", "unknown typingSend status")
            name = "onSceneEnd"; returnType = "void"
            paramTypes("int", "int", "java.lang.String", null)
        } }.single()
        notification.setDescriptor(method)
        val reads = method.usingFields.filter { it.usingType == FieldUsingType.Read }.map { it.field }.distinctBy { it.descriptor }
        val modern = reads.single { it.typeName == "int" && it.className.startsWith("com.tencent.mm.modelsimple.") }
        val legacy = reads.single { it.typeName == "byte[]" && it.className.startsWith("com.tencent.mm.modelsimple.") }
        modernStatus.setDescriptor(modern); legacyStatus.setDescriptor(legacy)
        modernTarget.setDescriptor(reads.single { it.className == modern.className && it.typeName == "java.lang.String" })
        legacyTarget.setDescriptor(reads.single { it.className == legacy.className && it.typeName == "java.lang.String" })
        // Only response constructors write both decoded sender and status. Outgoing constructors
        // encode request payloads and must never count as peer activity.
        fun receiver(field: dev.ujhhgtg.wekit.wuyudex.result.FieldData) = field.declaredClass.methods.single { candidate ->
            candidate.isConstructor && candidate.paramCount == 1 && candidate.usingFields.any {
                it.usingType == FieldUsingType.Write && it.field.descriptor == field.descriptor
            }
        }
        modernReceive.loadDescriptor(receiver(modern).descriptor)
        legacyReceive.loadDescriptor(receiver(legacy).descriptor)
        decodeStatus.setDescriptor(method.invokes.distinctBy { it.descriptor }.single {
            it.paramTypeNames == listOf("byte[]", "int") && it.returnTypeName == "int" && Modifier.isStatic(it.modifiers)
        })
    }
    override fun onEnable() {
        modernReceive.hookAfter {
            constructorEntries.incrementAndGet()
            receiveNative(thisObject!!, true, "TypingSend 接收构造器")
        }
        legacyReceive.hookAfter {
            constructorEntries.incrementAndGet()
            receiveNative(thisObject!!, false, "DirectSend 接收构造器")
        }
        // The host's actual notification consumer remains observable when a patched
        // receive path constructs its scene differently from the base APK.
        notification.hookBefore {
            dispatchEntries.incrementAndGet()
            if (args[0] != 0 || args[1] != 0) {
                rejectedEvent = "原生通知返回错误 ${args[0]}/${args[1]}"
                return@hookBefore
            }
            val scene = args[3] ?: return@hookBefore
            when {
                modernTarget.field.declaringClass.isInstance(scene) -> receiveNative(scene, true, "SignallingComponent 通知分发")
                legacyTarget.field.declaringClass.isInstance(scene) -> receiveNative(scene, false, "SignallingComponent 通知分发")
                else -> rejectedEvent = "非输入通知：${scene.javaClass.name}"
            }
        }
        RuntimeConfig.mmPrefs.registerOnSharedPreferenceChangeListener(accountListener)
        if (showBadges) TypingReceiptBadges.start()
    }
    private fun receiveNative(request: Any, modern: Boolean, source: String) {
        if (!isActive || !isEnabled) return
        val target = (if (modern) modernTarget.field else legacyTarget.field).get(request) as? String ?: return
        val status = if (modern) modernStatus.field.getInt(request) else {
            val bytes = legacyStatus.field.get(request) as? ByteArray ?: return
            if (bytes.size != 4) return
            decodeStatus.method.invoke(null, bytes, 0) as Int
        }
        val account = WeApi.selfWxId
        if (account.isBlank() || target.isBlank() || '@' in target || target.startsWith("gh_") || target == account || status !in 1..4) {
            rejectedEvent = "账号就绪=${account.isNotBlank()}，联系人有效=${target.isNotBlank()}，状态=$status，单聊=${'@' !in target}"
            return
        }
        synchronized(receivedScenes) {
            if (receivedScenes.put(request, true) != null) return
        }
        receivedEvents++
        lastSource = source
        val active = status == 1 || status == 3
        val now = SystemClock.elapsedRealtime()
        val wallAt = System.currentTimeMillis()
        val notify = active && (!typing || lastConversation != target || lastAccount != account || now - observedAt >= 15_000)
        lastAccount = account; lastConversation = target; observedAt = now; typing = active
        if (active && showBadges) TypingReceiptBadges.observe(account, target, wallAt, now)
        if (notify && showTypingToast) runOnUiThread {
            if (isActive && isEnabled && WeApi.selfWxId == account && WeCurrentConversationApi.value == target)
                showToast("对方正在输入（微信原生通知）")
        }
    }
    override fun onDisable() {
        RuntimeConfig.mmPrefs.unregisterOnSharedPreferenceChangeListener(accountListener)
        TypingReceiptBadges.stop()
        synchronized(receivedScenes) { receivedScenes.clear() }
        lastAccount = ""; lastConversation = ""; observedAt = 0; typing = false
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        var summary by remember { mutableStateOf(diagnosticSummary()) }
        var badgeStatus by remember { mutableStateOf(TypingReceiptBadges.lastResult) }
        LaunchedEffect(Unit) { while (true) {
            summary = diagnosticSummary() + "\n$lastSource · 接收 $receivedEvents 次" +
                "\n接收构造 ${constructorEntries.get()} 次 / 原生分发 ${dispatchEntries.get()} 次" +
                "\n最近过滤：$rejectedEvent"; badgeStatus = TypingReceiptBadges.lastResult; kotlinx.coroutines.delay(1_000)
        } }
        var badges by remember { mutableStateOf(showBadges) }
        var toast by remember { mutableStateOf(showTypingToast) }
        AlertDialogContent(title = { Text("输入推测已读") }, text = { LazyColumn {
            item { SegmentedColumn {
                item { SwitchWidget(title = "文字气泡下方显示状态", checked = badges, onCheckedChange = {
                    badges = it; showBadges = it
                    if (isActive) { if (it) TypingReceiptBadges.start() else TypingReceiptBadges.stop() }
                }) }
                item { SwitchWidget(title = "同时提示对方正在输入", checked = toast, onCheckedChange = {
                    toast = it; showTypingToast = it
                }) }
            } }
            item { Text("$summary\n\n$badgeStatus") }
            item { Text("未读 · 未确认：尚未收到输入证据。\n已读 · 推测：文字发送成功后，观察到同一联系人新的输入事件。\n\n仅处理单聊文字；原生接收事件按发送时间关联消息；本机会话新回复也作为推测依据。推测窗口30分钟，记录在本机保存7天。输入行为不证明对方逐条阅读，未输入也不证明未读。") }
            item { BaseWidget(title = "清空本机推测记录", onClick = { TypingReceiptBadges.clearHistory() }) }
            item { LocalReceiptDeploymentControls() }
            item { BaseWidget(title = "打开图片加载回执设置", description = "配置发送模式及查看服务状态", onClick = {
                context.startActivity(android.content.Intent(context, ReadReceiptsSettingsActivity::class.java))
            }) }
        } },
            dismissButton = { TextButton(onDismiss) { Text("关闭") } })
    }
}
