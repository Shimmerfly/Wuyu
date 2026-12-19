package dev.ujhhgtg.wekit.features.items.chat

import android.os.SystemClock
import android.view.View
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.core.WeServiceApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.core.models.MessageType
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageViewApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.features.items.message_tools.VoiceTransformAttempts
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import java.io.File
import java.lang.reflect.InvocationTargetException

object AutoSpeechToText : SwitchFeature(), IResolveDex, WeChatMessageViewApi.ICreateViewListener {

    override val technicalId = "自动语音转文字"
    override val nameRes = R.string.feature_auto_speech_to_text_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    override val descriptionRes = R.string.feature_auto_speech_to_text_description

    private val methodTransformStatus by dexMethod()
    private val methodRequestTransform by dexMethod()
    private val attempts = VoiceTransformAttempts()
    @Volatile private var lastResult = "尚未处理语音"
    fun diagnosticSummary(): String = lastResult

    override fun resolveDex(dexKit: WuyuDexBridge) {
        val component = WeMessageApi.classTransformChattingComponent.data.name
        methodTransformStatus.setDescriptor(dexKit.findMethod {
            matcher {
                declaredClass(component)
                paramTypes("long")
            }
        }.single { it.returnTypeName.startsWith("com.tencent.mm.ui.chatting.viewitems.") })

        val legacy = listOf(WeMessageApi.classMsgInfo.data.name, "boolean", "int", "int")
        methodRequestTransform.setDescriptor(dexKit.findMethod {
            matcher {
                declaredClass(component)
                paramCount(4, 5)
                returnType = "void"
            }
        }.single { it.paramTypeNames == legacy || it.paramTypeNames == legacy + "int" })
    }

    override fun onEnable() {
        attempts.clear()
        WeChatMessageViewApi.addListener(this)
    }

    override fun onDisable() {
        WeChatMessageViewApi.removeListener(this)
        attempts.clear()
    }

    override fun onCreateView(param: HookParam, view: View) {
        if (!isActive || !isEnabled) return
        val message = WeChatMessageViewApi.getBoundMessage(view) ?: return
        if (message.typeCode != MessageType.VOICE.code || message.id <= 0) return
        val account = WeApi.selfWxId
        val context = WeChatMessageViewApi.getChattingContextFromParam(param)
        // Don't start work while the host is still binding its recycled message view.
        view.post {
            if (!isActive || !isEnabled || account.isBlank() || WeApi.selfWxId != account) return@post
            if (WeChatMessageViewApi.getBoundMessage(view)?.instance !== message.instance) return@post
            requestWhenReady(account, message, context)
        }
    }

    private fun requestWhenReady(account: String, message: MessageInfo, chattingContext: Any) {
        val id = message.id
        val now = SystemClock.elapsedRealtime()
        try {
            if (WeMessageApi.methodGetIsTransformed.method.invoke(message.instance) as Boolean) {
                attempts.complete(account, id, now)
                lastResult = "已观察到语音转写结果"
                return
            }

            val apiManager = chattingContext.reflekt().firstField {
                type = WeServiceApi.apiManagerClass
            }.get()!!
            val api = WeServiceApi.getApiByClass(apiManager, WeMessageApi.classTransformChattingComponent.clazz)
            val status = (methodTransformStatus.method.invoke(api, id) as Enum<*>).name
            if (status != "NoTransform") {
                lastResult = "微信转写状态：$status"
                return
            }
            val path = message.imagePath?.takeIf(String::isNotBlank)
                ?.let(WeMessageApi::getVoiceFullPath)?.takeIf(String::isNotBlank)
            val audio = path?.let(::File)
            if (audio == null || !audio.isFile || audio.length() <= 0) {
                lastResult = "语音文件尚未就绪，下次显示时再检查"
                return
            }
            if (!attempts.acquire(account, id, now)) return

            val request = methodRequestTransform.method
            // The five-argument form's native background caller appends zero.
            if (request.parameterCount == 5) request.invoke(api, message.instance, false, -1, 0, 0)
            else request.invoke(api, message.instance, false, -1, 0)
            lastResult = "已请求微信转写；等待结果，未改变语音未播放标记"
        } catch (error: Exception) {
            val cause = (error as? InvocationTargetException)?.targetException ?: error
            lastResult = "请求转写失败：${cause.javaClass.simpleName}"
            WeLogger.e("AutoSpeechToText", "native voice transformation failed", cause)
        }
    }
}
