package dev.ujhhgtg.wekit.features.items.payment

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import dev.ujhhgtg.reflekt.utils.createInstance
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.WePaymentApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.net.WeNetSceneApi
import dev.ujhhgtg.wekit.features.items.payment.RedPacketSettings.ReceiveMode
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.Button
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.strings.isGroupChatWxId
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.Collections
import java.util.WeakHashMap
import java.util.IdentityHashMap
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal

@SuppressLint("DiscouragedApi")
object AutoOpenRedPackets : ClickableFeature(), WeDatabaseListenerApi.IInsertListener,
    IResolveDex {

    override val technicalId = "自动抢红包"
    override val nameRes = R.string.feature_auto_open_red_packets_name
    override val categoryIds = listOf(FeatureCategoryIds.PAYMENT)
    override val descriptionRes = R.string.feature_auto_open_red_packets_description

    private const val TAG = "AutoOpenRedPackets"

    /** 企业微信/OpenIM 群红包使用 union 领取链路, 对应源码中的 sceneid == 1005 */
    private const val UNION_SCENE_ID = 1005
    private const val EXTRA_CLICK_RECEIVE = "Wuyu.AutoReceiveRedPacket.ClickReceive"
    private const val EXTRA_CLICK_RECEIVE_SCHEDULED = "Wuyu.AutoReceiveRedPacket.ClickReceiveScheduled"
    private const val EXTRA_CLICK_TOKEN = "Wuyu.AutoReceiveRedPacket.Token"

    private val classReceiveLuckyMoneyUnion by dexClass {
        matcher {
            methods {
                add {
                    name = "<init>"
                    usingEqStrings("MicroMsg.NetSceneReceiveLuckyMoneyUnion")
                }
            }
        }
    }
    private val classOpenLuckyMoneyUnion by dexClass {
        matcher {
            methods {
                add {
                    name = "<init>"
                    usingEqStrings("MicroMsg.NetSceneOpenLuckyMoneyUnion")
                }
            }
        }
    }
    private val classLuckyMoneyNotHookReceiveUI by dexClass {
        matcher {
            className = "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyNotHookReceiveUI"
        }
    }
    private val methodReceiveUnionOnGYNetEnd by dexMethod {
        matcher {
            declaredClass(classReceiveLuckyMoneyUnion.data.name)
            name = "onGYNetEnd"
            paramCount = 3
        }
    }
    private val methodOpenUnionOnGYNetEnd by dexMethod {
        matcher {
            declaredClass(classOpenLuckyMoneyUnion.data.name)
            name = "onGYNetEnd"
            paramCount = 3
        }
    }

    private data class PacketKey(val account: String, val sendId: String)
    private val currentRedPacketMap = ConcurrentHashMap<PacketKey, RedPacketInfo>()
    private val receiveRequests = Collections.synchronizedMap(IdentityHashMap<Any, RedPacketInfo>())
    private val openRequests = Collections.synchronizedMap(IdentityHashMap<Any, RedPacketInfo>())
    private var taskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    @Volatile private var generation = 0L
    private val clickRequestOwner = ThreadLocal<RedPacketInfo>()
    private val attemptLock = Any()
    @Volatile private var lastResult = "尚未处理红包"
    fun diagnosticSummary(): String = lastResult

    private data class RedPacketInfo(
        val generation: Long,
        val account: String,
        val sender: String,
        val database: Any,
        val policy: RedPacketSettings.RuleSet,
        val sendId: String,
        val nativeUrl: String,
        val talker: String,
        val msgType: Int,
        val channelId: Int,
        val sceneId: Int = 0,
        val receiveMode: ReceiveMode = ReceiveMode.NETWORK,
        val headImg: String = "",
        val nickName: String = "",
        val notificationEnabled: Boolean = false,
        val autoReply: String = "",
        val expiresAt: Long,
        val clickToken: String = java.util.UUID.randomUUID().toString(),
    ) { val key get() = PacketKey(account, sendId) }

    /** 8.0.74+ 的 union 打开请求多了 left_button_continue 参数 */
    private val unionOpenHasLeftButtonContinue: Boolean by lazy {
        classOpenLuckyMoneyUnion.clazz.declaredConstructors.any { it.parameterCount == 10 }
    }

    override fun onEnable() {
        generation++
        taskScope.cancel()
        taskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
        RedPacketSettings.requireReady()
        WeDatabaseListenerApi.addListener(this)
        trackClickOpenRequests(WePaymentApi.classOpenLuckyMoney.clazz)
        trackClickOpenRequests(classOpenLuckyMoneyUnion.clazz)

        WePaymentApi.methodReceiveLuckyMoneyOnGYNetEnd.hookAfter {
            if (args[0] as Int == 0) handleReceiveResponse(thisObject!!, args[2] as? JSONObject)
            else receiveRequests.remove(thisObject)?.let { finish(it, "微信拒绝红包接收请求，不自动重试") }
        }
        methodReceiveUnionOnGYNetEnd.hookAfter {
            if (args[0] as Int == 0) handleReceiveResponse(thisObject!!, args[2] as? JSONObject)
            else receiveRequests.remove(thisObject)?.let { finish(it, "微信拒绝红包接收请求，不自动重试") }
        }

        WePaymentApi.methodOpenLuckyMoneyOnGYNetEnd.hookAfter {
            if (args[0] as Int == 0) handleOpenResponse(thisObject!!, args[2] as? JSONObject)
            else openRequests.remove(thisObject)?.let { finish(it, "微信拒绝拆包请求，不自动重试") }
        }
        methodOpenUnionOnGYNetEnd.hookAfter {
            if (args[0] as Int == 0) handleOpenResponse(thisObject!!, args[2] as? JSONObject)
            else openRequests.remove(thisObject)?.let { finish(it, "微信拒绝拆包请求，不自动重试") }
        }

        classLuckyMoneyNotHookReceiveUI.clazz.declaredMethods
            .filter { it.name == "onSceneEnd" }
            .forEach { method ->
                method.hookAfter(50) {
                    val activity = thisObject as Activity
                    val intent = activity.intent
                    if (intent.getBooleanExtra(EXTRA_CLICK_RECEIVE, false) &&
                        !intent.getBooleanExtra(EXTRA_CLICK_RECEIVE_SCHEDULED, false)
                    ) {
                        val token = intent.getStringExtra(EXTRA_CLICK_TOKEN) ?: return@hookAfter
                        val info = currentRedPacketMap.values.firstOrNull { it.clickToken == token }
                            ?: return@hookAfter
                        if (info.receiveMode != ReceiveMode.CLICK || !isCurrent(info)) return@hookAfter
                        val button = findFirstButton(activity.window.decorView)
                        if (button != null && button.isShown && button.isEnabled) {
                            intent.putExtra(EXTRA_CLICK_RECEIVE_SCHEDULED, true)
                            WeLogger.i(TAG, "auto-clicking receive button in host UI")
                            clickRequestOwner.set(info)
                            try {
                                button.performClick()
                            } finally {
                                clickRequestOwner.remove()
                            }
                        }
                    }
                }
            }
    }

    // Request association is checked by the callback; mutable action policy is not receipt ownership.
    private fun ownsReceipt(info: RedPacketInfo): Boolean = isActive && isEnabled &&
        generation == info.generation && WeApi.selfWxId == info.account && WeDatabaseApi.db === info.database

    private fun actionAllowed(info: RedPacketInfo): Boolean = ownsReceipt(info) &&
        SystemClock.elapsedRealtime() <= info.expiresAt &&
        RedPacketMemberFilter.allows(info.account, info.talker, info.sender) &&
        RedPacketSettings.resolve(info.talker, info.sender.takeIf { info.talker.isGroupChatWxId }) == info.policy && info.policy.isInActiveTime()

    private fun isCurrent(info: RedPacketInfo): Boolean = actionAllowed(info) && currentRedPacketMap[info.key] === info

    private fun finish(info: RedPacketInfo, result: String) {
        currentRedPacketMap.remove(info.key, info)
        synchronized(receiveRequests) { receiveRequests.entries.removeAll { it.value === info } }
        synchronized(openRequests) { openRequests.entries.removeAll { it.value === info } }
        if (ownsReceipt(info)) lastResult = result
    }

    private fun reserveAttempt(info: RedPacketInfo): Boolean = synchronized(attemptLock) {
        val digest = MessageDigest.getInstance("SHA-256").digest(info.sendId.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val key = "wuyu135_packet_attempts.${info.account}"
        val entries = TransferAttemptLedger.reserve(KvStore.getStringSetOrDef(key, emptySet()), digest, System.currentTimeMillis())
            ?: return@synchronized false
        KvStore.putStringSet(key, entries)
        true
    }

    /** Only the synchronous host click initiated above owns a CLICK request. Manual taps do not. */
    private fun trackClickOpenRequests(type: Class<*>) {
        val constructors = type.declaredConstructors.filter { it.parameterCount in setOf(9, 10) }
        check(constructors.isNotEmpty()) { "Unsupported red packet constructor: ${type.name}" }
        constructors.forEach { constructor -> constructor.hookAfter {
            val info = clickRequestOwner.get() ?: return@hookAfter
            if (args[2] == info.sendId && args[3] == info.nativeUrl && isCurrent(info)) {
                openRequests[thisObject!!] = info
            }
        } }
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (!isActive || !isEnabled || table != "message") return

        val type = values.getAsInteger("type") ?: 0
        if (MessageType.fromCode(type)?.isRedPacket ?: false) {
            WeLogger.i(TAG, "detected red packet message; type=$type")
            handleRedPacket(values)
        }
    }

    private fun handleRedPacket(values: ContentValues) {
        try {
            val msgInfo = MessageInfo.fromContentValues(values)
            val talker = msgInfo.talker
            val content = msgInfo.content
            val isGroupChat = msgInfo.isInGroupChat
            val sender = msgInfo.sender
            val account = WeApi.selfWxId
            if (account.isBlank() || !WeDatabaseApi.isReady || !RedPacketMemberFilter.allows(account, talker, sender)) return
            if (System.currentTimeMillis() - msgInfo.createTime !in 0..120_000L) return
            val settings = RedPacketSettings.resolve(talker, sender.takeIf { isGroupChat })

            if (!settings.grab.enabled) {
                WeLogger.i(TAG, "skipping packet from $sender in $talker: grabbing disabled")
                return
            }
            if (msgInfo.isSelfSender && !settings.grabSelf.enabled) {
                WeLogger.i(TAG, "skipping self-sent packet in $talker")
                return
            }
            if (!settings.isInActiveTime()) {
                WeLogger.i(TAG, "skipping packet from $sender in $talker: outside active time range")
                return
            }

            var xmlContent = content
            if (!content.startsWith("<") && content.contains(":")) {
                xmlContent = content.substring(content.indexOf(":") + 1).trim()
            }

            val nativeUrl = extractXmlParam(xmlContent, "nativeurl")
            if (nativeUrl.isEmpty()) return

            val uri = nativeUrl.toUri()
            val msgType = uri.getQueryParameter("msgtype")?.toIntOrNull() ?: 1
            val channelId = uri.getQueryParameter("channelid")?.toIntOrNull() ?: 1
            val sceneId = extractXmlParam(xmlContent, "sceneid").toIntOrNull() ?: 0
            val sendId = uri.getQueryParameter("sendid") ?: ""
            val headImg = extractXmlParam(xmlContent, "headimgurl")
            val nickName = extractXmlParam(xmlContent, "sendertitle")

            if (sendId.isEmpty()) return
            if (settings.skipKeyword.enabled && settings.skipKeyword.matches(nickName)) {
                WeLogger.i(TAG, "skipping packet from $sender in $talker: skip keyword matched")
                return
            }
            if (!settings.matchesKeyword(nickName)) {
                WeLogger.i(TAG, "skipping packet from $sender in $talker: keyword did not match")
                return
            }

            WeLogger.i(TAG, "detected red packet (sendId=$sendId)")

            val delayTime = settings.delayMillis()
            val now = SystemClock.elapsedRealtime()
            val lifetime = delayTime.coerceAtMost(Long.MAX_VALUE - now - 180_000L) + 180_000L
            val info = RedPacketInfo(
                generation = generation,
                account = account,
                sender = sender,
                database = WeDatabaseApi.db,
                policy = settings,
                sendId = sendId,
                nativeUrl = nativeUrl,
                talker = talker,
                msgType = msgType,
                channelId = channelId,
                sceneId = sceneId,
                receiveMode = settings.receiveMode,
                headImg = headImg,
                nickName = nickName,
                expiresAt = now + lifetime,
                notificationEnabled = settings.notification.enabled,
                autoReply = settings.autoReply.text.takeIf { settings.autoReply.enabled }.orEmpty()
            )
            currentRedPacketMap.values.filter { now > it.expiresAt }.forEach { finish(it, "红包任务已过期，未自动重试") }
            if (currentRedPacketMap.size >= 256 || currentRedPacketMap.putIfAbsent(info.key, info) != null) return

            WeLogger.i(TAG, "resolved delay: ${delayTime}ms (sendId=$sendId)")

            taskScope.launch {
                try {
                    if (delayTime > 0) {
                        WeLogger.i(TAG, "started delaying for ${delayTime}ms (sendId=$sendId)")
                        delay(delayTime)
                    }
                    if (!isCurrent(info)) return@launch
                    if (!reserveAttempt(info)) { finish(info, "该红包已有提交记录或记录已满，未重复提交"); return@launch }
                    if (!isCurrent(info)) return@launch
                    taskScope.launch {
                        delay(60_000)
                        if (currentRedPacketMap[info.key] === info) finish(info, "60秒内未取得确定红包回包，请在微信查看；不自动重试")
                    }

                    WeLogger.i(
                        TAG,
                        "delay ended, preparing to send receive request (sendId=$sendId, sceneId=$sceneId)"
                    )

                    if (info.receiveMode == ReceiveMode.CLICK) {
                        WeLogger.i(TAG, "click receive mode: launching host receive UI (sendId=$sendId)")
                        launchClickReceiveUi(info)
                        return@launch
                    }

                    val req = if (sceneId == UNION_SCENE_ID) {
                        WeLogger.i(TAG, "using union receive request (sendId=$sendId)")
                        // 与宿主 LuckyMoneyNewReceiveUI 一致: union 领取请求固定 msgType=1 且不携带群名
                        classReceiveLuckyMoneyUnion.clazz.createInstance(
                            1, channelId, sendId, nativeUrl, 1 /* inWay */, "v1.0" /* ver */
                        )
                    } else {
                        WePaymentApi.classReceiveLuckyMoney.clazz.createInstance(
                            msgType, channelId, sendId, nativeUrl, 1 /* inWay */, "v1.0" /* ver */, talker
                        )
                    }

                    if (!isCurrent(info)) return@launch
                    receiveRequests[req] = info
                    WeNetSceneApi.sendNetScene(req)
                    lastResult = "接收请求已入队，等待微信回包"
                    WeLogger.i(TAG, "sent receive request (sendId=$sendId)")
                } catch (cancelled: CancellationException) {
                    finish(info, "红包任务已取消")
                    throw cancelled
                } catch (e: Throwable) {
                    finish(info, "红包请求提交失败，不自动重试")
                    WeLogger.e(TAG, "failed to send receive request (sendId=$sendId)", e)
                }
            }
        } catch (e: Throwable) {
            WeLogger.e(TAG, "failed to parse red packet data", e)
        }
    }

    private fun launchClickReceiveUi(info: RedPacketInfo) {
        val activity = getTopMostActivity()
        if (activity == null) {
            WeLogger.w(TAG, "no foreground activity for click receive (sendId=${info.sendId})")
            currentRedPacketMap.remove(info.key, info)
            return
        }
        val intent = Intent(activity, classLuckyMoneyNotHookReceiveUI.clazz).apply {
            putExtra(EXTRA_CLICK_RECEIVE, true)
            putExtra(EXTRA_CLICK_TOKEN, info.clickToken)
            putExtra("KEY_HOME_PAGE_CLS", "com.tencent.mm.ui.LauncherUI")
            putExtra("key_username", info.talker)
            putExtra("key_way", 1)
            putExtra("key_native_url", info.nativeUrl)
            putExtra("key_cropname", "")
        }
        activity.runOnUiThread {
            if (!isCurrent(info)) return@runOnUiThread
            try {
                activity.startActivity(intent)
                WeLogger.i(TAG, "opened red packet receive UI (sendId=${info.sendId})")
            } catch (e: Throwable) {
                WeLogger.e(TAG, "open red packet receive UI failed (sendId=${info.sendId})", e)
                currentRedPacketMap.remove(info.key, info)
            }
        }
    }

    private fun findFirstButton(container: View): android.widget.Button? {
        if (container is android.widget.Button) return container
        if (container !is ViewGroup) return null
        for (i in 0 until container.childCount) {
            findFirstButton(container.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun handleReceiveResponse(request: Any, json: JSONObject?) {
        val info = receiveRequests.remove(request) ?: return
        if (!isCurrent(info)) return
        if (json == null || json.optInt("retcode", -1) != 0) { finish(info, "红包接收回包未成功，不自动重试"); return }

        val sendId = json.optString("sendId")
        val timingIdentifier = json.optString("timingIdentifier")

        if (timingIdentifier.isNullOrEmpty() || sendId.isNullOrEmpty()) { finish(info, "红包回包缺少拆包参数"); return }

        if (sendId != info.sendId) { finish(info, "红包回包身份不符，未继续"); return }
        WeLogger.i(
            TAG,
            "unpack request finished, sending open request (sendId=$sendId, sceneId=${info.sceneId})"
        )

        if (info.receiveMode == ReceiveMode.CLICK) {
            WeLogger.i(TAG, "click receive mode: host UI handles the open request (sendId=$sendId)")
            return
        }

        taskScope.launch {
            try {
                if (!isCurrent(info)) return@launch
                val openReq = if (info.sceneId == UNION_SCENE_ID) {
                    WeLogger.i(TAG, "using union open request (sendId=$sendId)")
                    createUnionOpenRequest(info, timingIdentifier)
                } else {
                    WePaymentApi.classOpenLuckyMoney.clazz.createInstance(
                        info.msgType, info.channelId, info.sendId, info.nativeUrl,
                        info.headImg, info.nickName, info.talker,
                        "v1.0", timingIdentifier, ""
                    )
                }
                if (isCurrent(info)) {
                    openRequests[openReq] = info
                    WeNetSceneApi.sendNetScene(openReq)
                    lastResult = "拆包请求已入队，等待微信回包"
                }
            } catch (cancelled: CancellationException) {
                finish(info, "红包任务已取消")
                throw cancelled
            } catch (e: Throwable) {
                WeLogger.e(TAG, "failed to send open request", e)
                finish(info, "拆包请求提交失败，不自动重试")
            }
        }
    }

    private fun handleOpenResponse(request: Any, json: JSONObject?) {
        val info = openRequests.remove(request) ?: return
        if (!ownsReceipt(info)) return
        if (json == null) { finish(info, "拆包回包为空，结果未知"); return }

        val sendId = json.optString("sendId")
        if (sendId.isNullOrEmpty()) { finish(info, "拆包回包缺少红包身份，结果未知"); return }

        if (sendId != info.sendId) { finish(info, "拆包回包身份不符，结果未知"); return }
        // Expiry pruning may have removed/replaced the action entry while this tracked request ran.
        currentRedPacketMap.remove(info.key, info)

        val retCode = json.optInt("retcode", -1)
        if (retCode != 0) {
            lastResult = "微信拆包回包失败（$retCode），不自动重试"
            WeLogger.w(TAG, "failed to grab packet (retcode=$retCode, sendId=$sendId)")
            return
        }

        val receiveStatus = json.optInt("receiveStatus", -1)
        if (receiveStatus != 2) {
            lastResult = "微信未确认领到红包（状态$receiveStatus）"
            WeLogger.w(TAG, "missed the packet (recvStatus=$receiveStatus, sendId=$sendId)")
            return
        }

        val amount = json.optLong("amount", 0)
        if (amount <= 0) { lastResult = "微信回包未给出有效领取金额"; return }
        lastResult = "微信确认领到红包：¥${BigDecimal.valueOf(amount, 2).toPlainString()}"
        RedPacketStatsFeature.recordSuccess(info.account, sendId, info.talker, info.sender, amount)

        val displayAmount = amount / 100.0

        val reply = info.autoReply
        if (reply.isNotBlank() && actionAllowed(info)) {
            taskScope.launch {
                withContext(Dispatchers.Main.immediate) {
                    if (actionAllowed(info)) {
                        val accepted = WeMessageApi.sendText(info.talker,
                            reply.replace($$"$amount", "¥${BigDecimal.valueOf(amount, 2).toPlainString()}"))
                        if (!accepted) WeLogger.w(TAG, "red packet reply was not accepted; no retry")
                    }
                }
            }
        }

        if (!info.notificationEnabled || !actionAllowed(info)) return

        val displayName = WeDatabaseApi.getDisplayName(info.talker)
        val isGroup = info.talker.isGroupChatWxId
        val sourceLabel = localizedPaymentString(
            if (isGroup) R.string.payment_source_group else R.string.payment_source_private_chat
        )
        showToast(
            localizedPaymentString(
                R.string.payment_red_packet_received,
                sourceLabel,
                displayName,
                displayAmount,
            )
        )
    }

    private fun createUnionOpenRequest(info: RedPacketInfo, timingIdentifier: String): Any {
        val args = mutableListOf<Any?>(
            1, info.channelId, info.sendId, info.nativeUrl,
            info.headImg, info.nickName, info.talker,
            "v1.0", timingIdentifier
        )
        // 8.0.74+ 的 NetSceneOpenLuckyMoneyUnion 构造函数带 left_button_continue
        if (unionOpenHasLeftButtonContinue) args += ""
        return classOpenLuckyMoneyUnion.clazz.createInstance(*args.toTypedArray())
    }

    private fun extractXmlParam(xml: String, tag: String): String {
        val pattern = "<$tag><!\\[CDATA\\[(.*?)]]></$tag>".toRegex()
        val match = pattern.find(xml)
        if (match != null) return match.groupValues[1]
        val patternSimple = "<$tag>(.*?)</$tag>".toRegex()
        val matchSimple = patternSimple.find(xml)
        return matchSimple?.groupValues?.get(1) ?: ""
    }

    override fun onDisable() {
        generation++
        taskScope.cancel()
        WeDatabaseListenerApi.removeListener(this)
        currentRedPacketMap.clear()
        receiveRequests.clear()
        openRequests.clear()
        lastResult = "已停止，未提交任务已取消；已提交请求不自动重发"
    }

    override fun onClick(context: ComponentActivity) {
        RedPacketSettings.showMainDialog(context)
    }

    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState) {
            showComposeDialog(context) {
                AlertDialogContent(
                    title = { Text(text = stringResource(R.string.warning)) },
                    text = { Text(text = stringResource(R.string.payment_risk_warning)) },
                    confirmButton = {
                        Button(onClick = {
                            applyToggle(true)
                            onDismiss()
                        }) { Text(stringResource(R.string.dialog_confirm)) }
                    },
                    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } }
                )
            }
            return false
        }

        return true
    }
}
