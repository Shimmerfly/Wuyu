package dev.ujhhgtg.wekit.features.api.core

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexClass
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.net.WeNetSceneApi
import dev.ujhhgtg.wekit.features.core.ApiFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.IdentityHashMap
import org.json.JSONObject

object WePaymentApi : ApiFeature(), IResolveDex {

    override val technicalId = "支付服务"
    override val nameRes = R.string.feature_we_payment_api_name
    override val categoryIds = listOf(FeatureCategoryIds.API)
    override val descriptionRes = R.string.feature_we_payment_api_description

    private const val TAG = "WePaymentApi"

    private val ctorNetSceneTransferOperation by dexConstructor {
        searchPackages("com.tencent.mm.plugin.remittance.model")
        matcher {
            declaredClass {
                usingEqStrings("Micromsg.NetSceneTenpayRemittanceConfirm", "/cgi-bin/mmpay-bin/transferoperation")
            }
            usingEqStrings("account click info , key is %s, value is %s")
        }
    }
    private val methodTransferResponse by dexMethod {
        matcher {
            declaredClass = ctorNetSceneTransferOperation.data.className
            name = "onGYNetEnd"
            paramTypes("int", "java.lang.String", "org.json.JSONObject")
            returnType = "void"
        }
    }
    enum class TransferState { CONFIRMED, REJECTED, REQUIRES_ACTION, UNKNOWN }
    data class TransferOutcome(val state: TransferState, val code: Int? = null)
    private val transferRequests = IdentityHashMap<Any, CompletableDeferred<TransferOutcome>>()

    override fun onEnable() {
        // Verified host 8.0.65 and 8.0.80: this callback receives the server error code
        // and body on the same concrete request instance created below.
        methodTransferResponse.hookAfter {
            val completion = synchronized(transferRequests) { transferRequests.remove(thisObject) } ?: return@hookAfter
            val code = args[0] as Int
            val body = args[2] as? JSONObject
            val outcome = when {
                code != 0 -> TransferOutcome(TransferState.REJECTED, code)
                body == null -> TransferOutcome(TransferState.UNKNOWN)
                listOf("intercept_win", "intercept_win_after", "half_page_info", "not_in_group_msg")
                    .any { body.has(it) && !body.isNull(it) && body.optString(it).isNotBlank() } -> TransferOutcome(TransferState.REQUIRES_ACTION)
                body.optJSONObject("real_name_info")?.optString("guide_flag", "0")?.let { it != "0" } == true ->
                    TransferOutcome(TransferState.REQUIRES_ACTION)
                else -> TransferOutcome(TransferState.CONFIRMED, 0)
            }
            completion.complete(outcome)
        }
    }

    override fun onDisable() {
        val requests = synchronized(transferRequests) { transferRequests.values.toList().also { transferRequests.clear() } }
        requests.forEach { it.complete(TransferOutcome(TransferState.UNKNOWN)) }
    }

    suspend fun confirmTransferAwait(transactionId: String, transferId: String, payerUsername: String, invalidTime: Int): TransferOutcome {
        check(isActive) { "支付服务未就绪" }
        val request = createTransferOperation("confirm", transactionId, transferId, payerUsername, invalidTime)
        val completion = CompletableDeferred<TransferOutcome>()
        synchronized(transferRequests) {
            check(transferRequests.size < 128) { "转账请求队列已满" }
            transferRequests[request] = completion
        }
        try {
            if (!WeNetSceneApi.sendNetSceneAccepted(request)) return TransferOutcome(TransferState.REJECTED)
            return withTimeoutOrNull(45_000L) { completion.await() } ?: TransferOutcome(TransferState.UNKNOWN)
        } finally {
            synchronized(transferRequests) { transferRequests.remove(request) }
        }
    }
    val classReceiveLuckyMoney by dexClass {
        matcher {
            methods {
                add {
                    name = "<init>"
                    usingEqStrings("MicroMsg.NetSceneReceiveLuckyMoney")
                }
            }
        }
    }
    val classOpenLuckyMoney by dexClass {
        matcher {
            methods {
                add {
                    name = "<init>"
                    usingEqStrings("MicroMsg.NetSceneOpenLuckyMoney")
                }
            }
        }
    }
    val methodReceiveLuckyMoneyOnGYNetEnd by dexMethod {
        matcher {
            declaredClass(classReceiveLuckyMoney.data.name)
            name = "onGYNetEnd"
            paramCount = 3
        }
    }
    val methodOpenLuckyMoneyOnGYNetEnd by dexMethod {
        matcher {
            declaredClass(classOpenLuckyMoney.data.name)
            name = "onGYNetEnd"
            paramCount = 3
        }
    }

    fun confirmTransfer(transactionId: String, transferId: String, payerUsername: String, invalidTime: Int): Boolean {
        return executeTransferOperation("confirm", transactionId, transferId, payerUsername, invalidTime)
    }

    fun refuseTransfer(transactionId: String, transferId: String, payerUsername: String, invalidTime: Int): Boolean {
        return executeTransferOperation("refuse", transactionId, transferId, payerUsername, invalidTime)
    }

    private fun executeTransferOperation(
        operation: String,
        transactionId: String,
        transferId: String,
        payerUsername: String,
        invalidTime: Int
    ): Boolean {
        return try {
            val netScene = createTransferOperation(operation, transactionId, transferId, payerUsername, invalidTime)
            WeNetSceneApi.sendNetSceneAccepted(netScene)
        } catch (e: Exception) {
            WeLogger.e(TAG, "${operation}Transfer failed", e)
            false
        }
    }

    private fun createTransferOperation(operation: String, transactionId: String, transferId: String,
                                        payerUsername: String, invalidTime: Int): Any {
        require(transactionId.isNotBlank() && transferId.isNotBlank() && payerUsername.isNotBlank())
        val ctor = ctorNetSceneTransferOperation.constructor
        return when (ctor.parameterCount) {
                10 -> ctor.newInstance(transactionId, transferId, 0, operation, payerUsername, invalidTime, "", null, 1, null)
                12 -> ctor.newInstance(transactionId, transferId, 0, operation, payerUsername, invalidTime, "", null, 1, null, 0L, "")
                13 -> ctor.newInstance(transactionId, transferId, 0, operation, payerUsername, invalidTime, "", null, 1, null, 0L, "", "")
                14 -> ctor.newInstance(transactionId, transferId, 0, operation, payerUsername, invalidTime, "", null, 1, "", null, 0L, "", "")
                else -> error("unknown NetSceneTransferOperation constructor variant")
        }
    }
}
