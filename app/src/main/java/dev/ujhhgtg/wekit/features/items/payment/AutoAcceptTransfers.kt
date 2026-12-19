package dev.ujhhgtg.wekit.features.items.payment

import android.content.ContentValues
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.WePaymentApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.Button
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.runOnUiThread
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import dev.ujhhgtg.wekit.features.items.ai_reply.isReplyAccountReady
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest

object AutoAcceptTransfers : ClickableFeature(), WeDatabaseListenerApi.IInsertListener {

    override val technicalId = "自动接收转账"
    override val nameRes = R.string.feature_auto_accept_transfers_name
    override val categoryIds = listOf(FeatureCategoryIds.PAYMENT)
    override val descriptionRes = R.string.feature_auto_accept_transfers_description

    private const val TAG = "AutoAcceptTransfers"
    private data class Incoming(val values: ContentValues, val account: String, val database: Any)
    private class Session {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val queue = Channel<Incoming>(128)
        val seen = LinkedHashMap<String, Long>()
    }
    @Volatile private var session: Session? = null
    @Volatile private var lastResult = "尚未接收转账"
    fun diagnosticSummary(): String = lastResult

    override fun onEnable() {
        TransferSettings.requireReady()
        val active = Session()
        session = active
        active.scope.launch {
            for (incoming in active.queue) {
                try { handleTransfer(incoming, active) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    lastResult = "转账处理失败：${error.javaClass.simpleName}，未自动重试"
                    WeLogger.e(TAG, "transfer task failed", error)
                }
            }
        }
        WeDatabaseListenerApi.addListener(this)
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        val active = session
        session = null
        active?.queue?.close(); active?.scope?.cancel()
        lastResult = "已停止；已提交请求不自动重发"
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (!isActive || !isEnabled || table != "message") return

        val type = values.getAsInteger("type") ?: 0
        if (type != MessageType.TRANSFER.code) return

        val active = session ?: return
        val account = WeApi.selfWxId
        if (account.isBlank() || !WeDatabaseApi.isReady) return
        if (active.queue.trySend(Incoming(ContentValues(values), account, WeDatabaseApi.db)).isFailure)
            lastResult = "转账任务队列已满，本条已跳过"
    }

    private val PAY_SUBTYPE_REGEX = Regex("<paysubtype.*?(\\d+)</paysubtype>")

    private fun parsePaySubtypeFromXml(xml: String): String? {
        return runCatching {
            PAY_SUBTYPE_REGEX
                .find(xml)
                ?.groupValues
                ?.get(1)
                ?.trim()
        }.getOrDefault(null)
    }

    private suspend fun handleTransfer(incoming: Incoming, active: Session) {
        val values = incoming.values
        fun current() = session === active && isActive && isEnabled && WeApi.selfWxId == incoming.account && WeDatabaseApi.db === incoming.database
        if (!current()) return
        val talker = values.getAsString("talker") ?: ""
        val content = values.getAsString("content") ?: return

        val subtype = parsePaySubtypeFromXml(content)
        if (subtype != "1") {
            WeLogger.w(TAG, "status=$subtype is not 1, ignoring")
            return
        }

        val msgInfo = MessageInfo.fromContentValues(values)

        val transferMsg = msgInfo.toTransferMessage() ?: run {
            WeLogger.w(TAG, "failed to parse transfer message")
            return
        }

        val payerUsername = transferMsg.payerUsername.ifEmpty { msgInfo.sender }.ifEmpty { msgInfo.talker }

        if (payerUsername == WeApi.selfWxId) {
            WeLogger.w(TAG, "self is payer, ignoring")
            return
        }

        val receiverUsername = transferMsg.receiverUsername
        if (receiverUsername != WeApi.selfWxId) {
            WeLogger.w(TAG, "self is not receiver, ignoring")
            return
        }

        val rules = TransferSettings.resolve(talker, payerUsername)
        val totalFeeCents = transferMsg.totalFee.takeIf { it > 0L }
            ?: parseFeedescCents(transferMsg.feedesc)
        if (rules.amountRange.enabled && totalFeeCents == null) {
            WeLogger.w(TAG, "amount rule is enabled but transfer amount cannot be parsed")
            return
        }
        if (!rules.accepts(totalFeeCents ?: 0L, transferMsg.payMemo)) return
        val id = MessageDigest.getInstance("SHA-256").digest((transferMsg.transactionId + ":" + transferMsg.transferId).toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val now = System.currentTimeMillis()
        active.seen.entries.removeAll { now - it.value > 172_800_000L }
        if (id in active.seen || active.seen.size >= 4096) return
        active.seen[id] = now
        val delayTime = rules.delay.millis()
        if (delayTime > 0) delay(delayTime)
        if (!current() || !isReplyAccountReady(incoming.account) || TransferSettings.resolve(talker, payerUsername) != rules) return
        // Persist before dispatch. Restart, duplicate inserts and unknown outcomes must not replay money operations.
        val key = "wuyu135_transfer_attempts.${incoming.account}"
        val previous = TransferAttemptLedger.reserve(KvStore.getStringSetOrDef(key, emptySet()), id, System.currentTimeMillis()) ?: return
        KvStore.putStringSet(key, previous)
        if (!current()) return
        lastResult = "确认请求已提交，等待微信回包"
        val outcome = WePaymentApi.confirmTransferAwait(transferMsg.transactionId, transferMsg.transferId, payerUsername, transferMsg.invalidTime)
        if (!current() || !isReplyAccountReady(incoming.account)) return
        lastResult = when (outcome.state) {
            WePaymentApi.TransferState.CONFIRMED -> "微信回包确认收款成功"
            WePaymentApi.TransferState.REJECTED -> "微信拒绝确认请求（${outcome.code ?: "未入队"}），不自动重试"
            WePaymentApi.TransferState.REQUIRES_ACTION -> "微信要求进一步操作，请打开原生转账页面"
            WePaymentApi.TransferState.UNKNOWN -> "未取得确定回包，请在微信检查，不自动重试"
        }
        if (outcome.state == WePaymentApi.TransferState.CONFIRMED && rules.autoReply.enabled) {
            withContext(Dispatchers.Main.immediate) {
                if (current() && !WeMessageApi.sendText(msgInfo.talker, rules.autoReply.text.replace($$"$amount", transferMsg.feedesc)))
                    lastResult += "；收款回复未被微信接受"
            }
        }
        if (rules.notification.enabled) showToastSuspend(lastResult)
    }

    override fun onClick(context: ComponentActivity) {
        TransferSettings.showMainDialog(context)
    }

    private fun parseFeedescCents(feedesc: String): Long? {
        val amount = Regex("\\d+(?:\\.\\d{1,2})?").find(feedesc)?.value ?: return null
        return runCatching {
            BigDecimal(amount)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        }.getOrNull()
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
