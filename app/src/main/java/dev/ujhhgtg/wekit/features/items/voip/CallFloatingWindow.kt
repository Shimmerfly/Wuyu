package dev.ujhhgtg.wekit.features.items.voip

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.app.ActivityOptions
import android.content.Intent
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Build
import android.os.PowerManager
import android.os.Message
import android.os.Messenger
import android.util.SparseArray
import android.view.Surface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.os.BundleCompat
import dev.ujhhgtg.reflekt.reflekt
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.CallPictureInPictureActivity
import dev.ujhhgtg.wekit.constants.PackageNames
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.ui.content.m3.DropDownMenuWidget
import dev.ujhhgtg.wekit.ui.content.m3.DropdownOption
import androidx.compose.foundation.layout.Column
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.dexkit.dsl.dexField
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.hookBeforeDirectly
import dev.ujhhgtg.wekit.utils.reflection.ElfJniLookup
import dev.ujhhgtg.wekit.utils.reflection.LoadedVoipNativeImage
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import dev.ujhhgtg.wekit.utils.android.isDarkMode
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.wuyudex.result.ClassData
import dev.ujhhgtg.wekit.wuyudex.result.FieldData
import dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.util.WeakHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Uses the host's own call minimizer, including the Flutter controller on current WeChat. */
object CallFloatingWindow : ClickableFeature(), IResolveDex {
    override val technicalId = "通话小窗"
    override val nameRes = R.string.wuyu135_call_window_name
    override val descriptionRes = R.string.wuyu135_call_window_description
    override val categoryIds = listOf(FeatureCategoryIds.VOIP)
    private const val HOST_ACTIVITY = "com.tencent.mm.plugin.voip.ui.VideoActivity"
    private const val GROUP_ACTIVITY = "com.tencent.mm.plugin.multitalk.ui.MultiTalkMainUI"
    private var windowMode by prefOption("call_window_mode", "native")
    private var pipActivity = WeakReference<Activity>(null)
    private var pipMpCore = WeakReference<Any>(null)
    private var pipMpSession: Pair<Long, Long>? = null
    private var pipFlutterCall = WeakReference<Any>(null)
    private var pipFlutterBound = false
    private var pipGroupManager = WeakReference<Any>(null)
    private var pipGroupSession: Pair<String, String>? = null
    private data class GroupDecodeFeed(val manager: WeakReference<Any>, val session: Pair<String, String>,
                                       val context: WeakReference<Any>, val preview: I420CallPreview)
    @Volatile private var groupDecodeFeed: GroupDecodeFeed? = null
    private var groupPausing: Activity? = null
    private var groupPaused = false
    @Volatile private var groupDecodeHeld = false
    private var groupPreviewFaulted = false
    private var pipOpenedAt = 0L
    private val groupLeaseWatchdog = object : Runnable {
        override fun run() {
            if (groupDecodeFeed == null) return
            try {
                val page = pipActivity.get()
                val manager = pipGroupManager.get()
                val now = SystemClock.elapsedRealtime()
                if (!isActive || page == null || page.isDestroyed || page.isFinishing || manager == null ||
                    groupManagerFor(page) !== manager || groupSession(manager) != pipGroupSession ||
                    now - videoHeartbeat > 6000 || (remoteVideo == null && now - pipOpenedAt > 6000) ||
                    HostInfo.application.getSystemService(PowerManager::class.java)?.isInteractive != true) {
                    releaseGroupDecode()
                } else handler.postDelayed(this, 1000)
            } catch (error: Exception) {
                releaseGroupDecode()
                lastAction = "群通话后台预览已停止：${error.javaClass.simpleName}"
                WeLogger.e("CallFloatingWindow", "MultiTalk preview lease check failed", error)
            }
        }
    }
    private var pipHangupUntil = 0L
    private var remoteVideo: RemoteCallVideo? = null
    private var videoClient: PendingIntent? = null
    private var videoHeartbeat = 0L
    private var pendingVideoSurface: Surface? = null
    private var videoStart: Runnable? = null
    private val videoWatchdog = object : Runnable {
        override fun run() {
            if (remoteVideo == null) return
            if (SystemClock.elapsedRealtime() - videoHeartbeat > 6000) stopRemoteVideo()
            else handler.postDelayed(this, 2000)
        }
    }
    @Volatile private var videoEpoch = 0L
    @Volatile private var remoteFrame: Pair<Int, Long>? = null
    @Volatile private var videoController = WeakReference<Any>(null)
    private var returnCapability: PendingIntent? = null
    private var nextRequestCode = 20000
    private val callState = Messenger(Handler(Looper.getMainLooper()) { message ->
        handlePipMessage(message)
        true
    })
    private val handler = Handler(Looper.getMainLooper())
    private val buttons = WeakHashMap<Activity, WeakReference<View>>()
    private val callPlugins = WeakHashMap<Activity, WeakReference<Any>>()
    private var current = WeakReference<Activity>(null)
    private var registered = false
    private var lastRequest = 0L
    private val nativeLookup = ThreadPoolExecutor(0, 1, 20, TimeUnit.SECONDS, ArrayBlockingQueue(1)) {
        task -> Thread(task, "call-native-lookup").apply { isDaemon = true }
    }
    private var mpMutePreparing = false
    private var mpMuteMethod: Method? = null
    private val mpCompletionHooks = HashSet<Method>()
    private var mpMuteStatus = "新版麦克风控制尚未初始化"
    private class MpMuteRequest(val bridge: Any, val core: WeakReference<Any>, val activity: WeakReference<Activity>,
                                val session: Pair<Long, Long>, val desired: Boolean) {
        var completed = false // Main-thread only; callback receipt and host state are separate.
    }
    private var mpMutePending: MpMuteRequest? = null
    var lastAction by mutableStateOf("等待通话页面")
        private set

    private val methodHostBack by dexMethod {
        matcher { declaredClass(HOST_ACTIVITY); name = "onBackPressed"; paramTypes(); returnType("void") }
    }
    private val methodController by dexMethod()
    private val methodMinimize by dexMethod()
    private val methodPluginAttach by dexMethod {
        matcher {
            name = "onAttachedToActivity"
            paramTypes("io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding")
            returnType("void")
            usingStrings("MicroMsg.FlutterVoipPlugin")
        }
    }
    private val fieldPluginActivity by dexField()
    private val fieldPluginCall by dexField()
    private val methodPluginMinimize by dexMethod()
    private val methodPluginSetMuted by dexMethod()
    private val methodPluginIsMuted by dexMethod()
    private val methodPluginHangUp by dexMethod()
    private val ctorMinimizeParams by dexConstructor()
    private val fieldFlutterTextures by dexField()
    private val fieldFlutterRemote by dexField()
    private val fieldFlutterWrapper by dexField()
    private val fieldFlutterSurface by dexField()
    private val fieldFlutterWidth by dexField()
    private val fieldFlutterHeight by dexField()
    private val fieldFlutterPool by dexField()
    private val methodFlutterTextureAt by dexMethod()
    private val methodFlutterTextureCount by dexMethod()
    private val fieldFlutterLegacyWrapper by dexField()
    private val fieldFlutterLegacySurface by dexField()
    private val fieldFlutterLegacyWidth by dexField()
    private val fieldFlutterLegacyHeight by dexField()
    // This Activity and manager were removed from newer hosts. Its absence is expected;
    // ambiguous or incomplete members on hosts that still have it remain resolution errors.
    private val methodGroupExitUi by dexMethod(allowFailure = true) {
        matcher {
            declaredClass(GROUP_ACTIVITY); paramTypes(); returnType("void")
            usingEqStrings("MicroMsg.MT.MultiTalkMainUI", "onExitMultiTalk")
        }
    }
    private val methodGroupManager by dexMethod()
    private val methodGroupSetMuted by dexMethod()
    private val methodGroupHangUp by dexMethod()
    private val methodGroupMinimize by dexMethod()
    private val fieldGroupMuted by dexField()
    private val fieldGroupUi by dexField()
    private val fieldGroupCurrent by dexField()
    private val fieldGroupSessionFirst by dexField()
    private val fieldGroupSessionSecond by dexField()
    private val methodGroupPause by dexMethod()
    private val methodGroupStopDecode by dexMethod()
    private val methodGroupStartDecode by dexMethod()
    private val methodGroupDecodedFrame by dexMethod()
    private val fieldGroupRenderer by dexField()
    private val fieldGroupRenderContext by dexField()
    private val fieldGroupCallbackContext by dexField()
    private val fieldGroupFramePeer by dexField()
    private val fieldGroupFrameBuffer by dexField()
    private val fieldGroupFrameWidth by dexField()
    private val fieldGroupFrameHeight by dexField()
    private val fieldGroupFrameScreen by dexField()
    private val fieldGroupBufferBytes by dexField()
    private val fieldGroupBufferDirect by dexField()
    private val methodMpPluginAttach by dexMethod(allowFailure = true) {
        matcher {
            name = "onAttachedToActivity"
            paramTypes("io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding")
            returnType("void"); usingEqStrings("MicroMsg.VoIPMP.FlutterPlugin")
        }
    }
    private val fieldMpLauncher by dexField()
    private val methodMpCore by dexMethod()
    private val fieldMpActivity by dexField()
    private val fieldMpRoomType by dexField()
    private val methodMpMinimize by dexMethod()
    private val methodMpHangUp by dexMethod()
    private val fieldMpState by dexField()
    private val fieldMpSessionFirst by dexField()
    private val fieldMpSessionSecond by dexField()
    private val fieldMpAudio by dexField()
    private val fieldMpMicrophoneMuted by dexField()
    private val fieldMpSdk by dexField()
    private val fieldMpNativeBridge by dexField()
    private val fieldMpNativeHandle by dexField()
    // New render-ID generation exposes a distinct texture query; old renderers use member IDs.
    private val methodRemoteTextureLookup by dexMethod(allowFailure = true) {
        matcher { paramTypes("int"); usingStrings("getTexture renderId=") }
    }
    private val methodRemoteFrame by dexMethod()
    private val fieldRemoteCallbackCore by dexField()
    private val fieldRemoteController by dexField()
    private val fieldRemoteManager by dexField()
    private val fieldRemoteSelf by dexField()
    private val fieldRemoteTextures by dexField()
    private val fieldRemoteInfos by dexField()
    private val methodRemoteTarget by dexMethod()
    private val fieldRemoteWidth by dexField()
    private val fieldRemoteHeight by dexField()
    private val fieldRemoteRotation by dexField()

    override fun resolveDex(dexKit: WuyuDexBridge) {
        // The stable Activity delegates to an obfuscated interface. Follow this invocation rather
        // than hardcoding the interface/factory names, which differ between 8.0.65 and 8.0.80.
        val back = methodHostBack.data
        val minimize = back.invokes.filter {
            it.name == "onBackPressed" && it.paramCount == 0 && it.returnTypeName == "boolean"
        }.single()
        val controller = back.invokes.filter {
            it.declaredClassName == HOST_ACTIVITY && it.paramCount == 0 && it.returnTypeName == minimize.declaredClassName
        }.single()
        methodController.setDescriptor(controller)
        methodMinimize.setDescriptor(minimize)
        val plugin = methodPluginAttach.data.declaredClass
        check(plugin.interfaces.any { it.name == "com.tencent.pigeon.flutter_voip.VoIPPluginApi" })
        fieldPluginActivity.setDescriptor(plugin.fields.single { it.typeName == "android.app.Activity" })
        val pluginMinimize = plugin.methods.single {
            it.name == "minimize" && it.paramCount == 2 &&
                it.paramTypeNames[0] == "com.tencent.pigeon.flutter_voip.MinimizeParams" && it.returnTypeName == "void"
        }
        methodPluginMinimize.setDescriptor(pluginMinimize)
        check(pluginMinimize.paramTypes[1].methods.any { it.name == "invoke" && it.paramCount == 1 })
        val constructor = pluginMinimize.paramTypes[0].methods.single {
            it.isConstructor && it.paramTypeNames == listOf("boolean", "boolean", "boolean")
        }
        ctorMinimizeParams.setDescriptor(constructor.declaredClassName, constructor.methodSign)
        methodPluginSetMuted.setDescriptor(plugin.methods.single {
            it.name == "setMuted" && it.paramTypeNames == listOf("boolean") && it.returnTypeName == "void"
        })
        val isMuted = plugin.methods.single {
            it.name == "isMuted" && it.paramCount == 0 && it.returnTypeName == "boolean"
        }
        methodPluginIsMuted.setDescriptor(isMuted)
        fieldPluginCall.setDescriptor(isMuted.usingFields.map { it.field }.filter {
            it.declaredClassName == plugin.name
        }.distinct().single())
        methodPluginHangUp.setDescriptor(plugin.methods.single {
            it.name == "hangUp" && it.paramCount == 0 && it.returnTypeName == "void"
        })
        // The host warms local then remote textures. The alternate renderer creates a pair
        // directly in its manager constructor. Both paths stay tied to this plugin instance.
        val prepare = plugin.methods.single { it.name == "prepareTextures" && it.paramCount == 0 }
        val warm = prepare.invokes.single {
            it.usingStrings.containsAll(listOf("warm up local camera texture", "warm up remote camera texture"))
        }
        val textures = warm.declaredClass
        fieldFlutterTextures.setDescriptor(plugin.fields.single { it.typeName == textures.name })
        val lookup = plugin.methods.single { it.name == "getTextureId" && it.paramTypeNames == listOf("long") }
        val pool = lookup.usingFields.map { it.field }.distinct().single { it.declaredClassName == textures.name }
        fieldFlutterPool.setDescriptor(pool)
        methodFlutterTextureAt.setDescriptor(lookup.invokes.single {
            it.declaredClassName == pool.typeName && it.paramTypeNames == listOf("int") && it.returnTypeName == "java.lang.Object"
        })
        methodFlutterTextureCount.setDescriptor(lookup.invokes.single {
            it.declaredClassName == pool.typeName && it.paramCount == 0 && it.returnTypeName == "int"
        })
        val factory = warm.invokes.single {
            it.declaredClassName == textures.name && it.paramCount == 0 &&
                it.invokes.any { call -> call.name == "createSurfaceTexture" && call.paramCount == 0 }
        }
        val ctor = textures.methods.single { it.isConstructor && it.paramTypeNames == listOf("io.flutter.view.TextureRegistry") }
        val remoteHolder = ctor.invokes.filter { it.isConstructor }.map { it.declaredClass }.distinct().single {
            it != factory.returnType && it.fields.any { member -> member.typeName == "io.flutter.view.TextureRegistry\$SurfaceTextureEntry" }
        }
        val pair = ctor.usingFields.filter {
            it.usingType == FieldUsingType.Write && it.field.declaredClassName == textures.name && it.field.typeName == remoteHolder.name
        }.map { it.field }.distinct()
        check(pair.size == 2) { "Flutter local/remote texture pair is ambiguous" }
        fieldFlutterRemote.setDescriptor(pair[1])
        fun textureFields(holder: ClassData): List<FieldData> {
            val wrapper = holder.fields.single { member -> member.type.fields.any { it.typeName == "android.graphics.SurfaceTexture" } }
            val surface = wrapper.type.fields.single { it.typeName == "android.graphics.SurfaceTexture" }
            val update = dexKit.findMethod {
                matcher { paramTypes(holder.name, "int", "int", "int"); returnType("void"); usingEqStrings("surfaceHolder") }
            }.single { it.invokes.any { call -> call.declaredClassName == "android.graphics.SurfaceTexture" && call.name == "setDefaultBufferSize" } }
            // setDefaultBufferSize(width, height) is paired with the same ordered width/height/
            // rotation writes on both holder types; no class-name/version table is used.
            val dimensions = update.usingFields.filter {
                it.usingType == FieldUsingType.Write && it.field.declaredClassName == holder.name && it.field.typeName == "int"
            }.map { it.field }.distinct()
            check(dimensions.size == 3) { "Flutter texture dimensions are ambiguous" }
            return listOf(wrapper, surface, dimensions[0], dimensions[1])
        }
        listOf(fieldFlutterWrapper, fieldFlutterSurface, fieldFlutterWidth, fieldFlutterHeight)
            .zip(textureFields(remoteHolder)).forEach { (target, field) -> target.setDescriptor(field) }
        listOf(fieldFlutterLegacyWrapper, fieldFlutterLegacySurface, fieldFlutterLegacyWidth, fieldFlutterLegacyHeight)
            .zip(textureFields(factory.returnType)).forEach { (target, field) -> target.setDescriptor(field) }
        if (methodGroupExitUi.isPlaceholder) {
            val reason = "Host has no legacy MultiTalkMainUI control path"
            listOf(methodGroupManager, methodGroupSetMuted, methodGroupHangUp, methodGroupMinimize)
                .forEach { it.setPlaceholderDescriptor(true, reason) }
            fieldGroupMuted.setPlaceholderDescriptor(true, reason)
            fieldGroupUi.setPlaceholderDescriptor(true, reason)
            listOf(fieldGroupCurrent, fieldGroupSessionFirst, fieldGroupSessionSecond)
                .forEach { it.setPlaceholderDescriptor(true, reason) }
            listOf(methodGroupPause, methodGroupStopDecode,
                methodGroupStartDecode, methodGroupDecodedFrame)
                .forEach { it.setPlaceholderDescriptor(true, reason) }
            listOf(fieldGroupRenderer, fieldGroupRenderContext, fieldGroupCallbackContext,
                fieldGroupFramePeer, fieldGroupFrameBuffer, fieldGroupFrameWidth, fieldGroupFrameHeight,
                fieldGroupFrameScreen, fieldGroupBufferBytes, fieldGroupBufferDirect)
                .forEach { it.setPlaceholderDescriptor(true, reason) }
        } else {
            val exitUi = methodGroupExitUi.data
            val mute = dexKit.findMethod {
                matcher {
                    paramTypes("boolean"); returnType("void")
                    usingEqStrings("MicroMsg.Multitalk.ILinkService", "hy: set mute record: %b")
                }
            }.filter { candidate ->
                exitUi.invokes.any { it.paramCount == 0 && it.returnTypeName == candidate.declaredClassName }
            }.single()
            methodGroupSetMuted.setDescriptor(mute)
            val manager = mute.declaredClass
            methodGroupManager.setDescriptor(exitUi.invokes.filter {
                it.paramCount == 0 && it.returnTypeName == manager.name && it.modifiers and 8 != 0
            }.distinct().single())
            val fields = mute.usingFields.map { it.field }.filter { it.declaredClassName == manager.name }.distinct()
            fieldGroupMuted.setDescriptor(fields.single { it.typeName == "boolean" })
            fieldGroupUi.setDescriptor(fields.single { field ->
                exitUi.declaredClass.interfaces.any { it.name == field.typeName }
            })
            val exit = manager.methods.single {
                "exitCurrentMultiTalk: isReject %b isMissCall %b isPhoneCall %b isNetworkError %b" in it.usingStrings
            }
            // Follow the native hang-up wrapper, including its internal exit flags.
            methodGroupHangUp.setDescriptor(manager.methods.single {
                it.paramTypeNames == listOf("boolean", "boolean") && it.returnTypeName == "void" && exit in it.invokes
            })
            methodGroupMinimize.setDescriptor(manager.methods.single {
                it.paramTypeNames == listOf("boolean") && it.returnTypeName == "void" &&
                    "enterMainUIScreenProjectOnline" in it.usingStrings &&
                    "enterMainUIScreenProjectParams" in it.usingStrings
            })
            val updateGroup = manager.methods.single {
                "first time update multitalk group: %s" in it.usingStrings &&
                    it.paramCount == 1 && it.returnTypeName == "boolean"
            }
            val groupType = updateGroup.paramTypeNames.single()
            fieldGroupCurrent.setDescriptor(updateGroup.usingFields.map { it.field }.distinct().single {
                it.declaredClassName == manager.name && it.typeName == groupType
            })
            // The native update guard compares server/client call IDs, not the chatroom ID.
            val ids = updateGroup.usingFields.map { it.field }.distinct().filter {
                it.declaredClassName == groupType && it.typeName == "java.lang.String"
            }
            check(ids.size == 2) { "MultiTalk session IDs are ambiguous" }
            fieldGroupSessionFirst.setDescriptor(ids[0])
            fieldGroupSessionSecond.setDescriptor(ids[1])
            methodGroupPause.setDescriptor(exitUi.declaredClass.methods.single {
                it.name == "onPause" && it.paramCount == 0 && it.returnTypeName == "void"
            })
            methodGroupStopDecode.setDescriptor(manager.methods.single {
                it.paramCount == 0 && it.returnTypeName == "void" && "try to stopNetworkDataSource" in it.usingStrings
            })
            methodGroupStartDecode.setDescriptor(manager.methods.single {
                it.paramCount == 0 && it.returnTypeName == "void" && "try to startNetworkReceiver" in it.usingStrings
            })
            val decoded = dexKit.findMethod {
                matcher { name("toString"); paramCount(0); usingEqStrings("DecodeResult(username=") }
            }.single()
            check(decoded.usingStrings.containsAll(listOf(", dataBuffer=", ", w=", ", h=", ", screenFrame=", ", screenOri=")))
            val decodedFields = decoded.usingFields.map { it.field }
                .filter { it.declaredClassName == decoded.declaredClassName }.distinct()
            check(decodedFields.size == 6 && decodedFields.map { it.typeName }.let {
                it[0] == "java.lang.String" && it.drop(2) == listOf("int", "int", "boolean", "int")
            }) { "MultiTalk decoded frame layout changed" }
            listOf(fieldGroupFramePeer, fieldGroupFrameBuffer, fieldGroupFrameWidth,
                fieldGroupFrameHeight, fieldGroupFrameScreen).zip(decodedFields.take(5))
                .forEach { (target, field) -> target.setDescriptor(field) }
            val buffer = decodedFields[1].type
            fieldGroupBufferBytes.setDescriptor(buffer.fields.single { it.typeName == "byte[]" })
            fieldGroupBufferDirect.setDescriptor(buffer.fields.single { it.typeName == "java.nio.ByteBuffer" })
            val sink = dexKit.findMethod {
                matcher { paramTypes(decoded.declaredClassName); returnType("void"); usingEqStrings("frameInfo") }
            }.single()
            methodGroupDecodedFrame.setDescriptor(sink)
            val context = sink.declaredClass.fields.single { it.modifiers and Modifier.STATIC == 0 }
            fieldGroupCallbackContext.setDescriptor(context)
            val init = dexKit.findMethod {
                matcher { paramCount(0); returnType(context.typeName)
                    usingEqStrings("MicroMsg.MTR.MultiTalkRenderLogic", "real init") }
            }.single()
            fieldGroupRenderContext.setDescriptor(init.declaredClass.fields.single { it.typeName == context.typeName })
            fieldGroupRenderer.setDescriptor(manager.fields.single { it.typeName == init.declaredClassName })
        }
        if (methodMpPluginAttach.isPlaceholder) {
            val reason = "Host has no VoIPMP Flutter launcher"
            listOf(methodMpCore, methodMpMinimize, methodMpHangUp)
                .forEach { it.setPlaceholderDescriptor(true, reason) }
            fieldMpLauncher.setPlaceholderDescriptor(true, reason)
            fieldMpActivity.setPlaceholderDescriptor(true, reason)
            fieldMpRoomType.setPlaceholderDescriptor(true, reason)
            listOf(fieldMpState, fieldMpSessionFirst, fieldMpSessionSecond, fieldMpAudio,
                fieldMpMicrophoneMuted, fieldMpSdk, fieldMpNativeBridge, fieldMpNativeHandle)
                .forEach { it.setPlaceholderDescriptor(true, reason) }
        } else {
            val attach = methodMpPluginAttach.data
            val binding = attach.invokes.single {
                it.declaredClassName != attach.declaredClassName &&
                    it.paramTypeNames == listOf("io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding") &&
                    it.returnTypeName == "void"
            }
            val launcher = dexKit.findClass {
                matcher { addInterface(binding.declaredClassName); usingEqStrings("MicroMsg.VoIPMP.Launcher") }
            }.single()
            fieldMpLauncher.setDescriptor(launcher.fields.single { it.typeName == launcher.name && it.modifiers and 8 != 0 })
            val bindActivity = launcher.methods.single {
                it.name == binding.name && it.methodSign == binding.methodSign
            }
            // Both launcher generations bind the Activity weakly on the current core.
            // Follow that binding rather than relying on a newer launcher getter.
            val core = bindActivity.invokes.filter {
                it.declaredClassName == launcher.name && it.paramCount == 0 &&
                    it.returnTypeName != "void" && bindActivity.usingFields.any { use ->
                        use.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                            use.field.declaredClassName == it.returnTypeName &&
                            use.field.typeName == "java.lang.ref.WeakReference"
                    }
            }.distinct().single()
            methodMpCore.setDescriptor(core)
            fieldMpActivity.setDescriptor(bindActivity.usingFields.filter {
                it.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                    it.field.declaredClassName == core.returnTypeName &&
                    it.field.typeName == "java.lang.ref.WeakReference"
            }.map { it.field }.distinct().single())
            val minimizeMp = launcher.methods.single { candidate ->
                candidate.returnTypeName == "void" &&
                    (candidate.paramCount == 1 || candidate.paramCount == 3 &&
                        candidate.paramTypeNames.drop(1) == listOf("boolean", "boolean")) &&
                    candidate.paramTypes[0].methods.any {
                        it.name == "<clinit>" && "MP_ROOM_TYPE_MULTI_TALK" in it.usingStrings
                    } &&
                    candidate.invokes.filter { it.isConstructor }.any { constructor ->
                        constructor.declaredClass.methods.any { method ->
                            method.name == "invokeSuspend" && method.usingStrings.any { it.startsWith("launchFloatUI") }
                        }
                    }
            }
            methodMpMinimize.setDescriptor(minimizeMp)
            fieldMpRoomType.setDescriptor(core.returnType.fields.single { it.typeName == minimizeMp.paramTypeNames[0] })
            // This is the host's user-initiated shortcut operation. It dispatches the native
            // main-call hang-up coroutine and retains host ringing/lifecycle/report handling.
            methodMpHangUp.setDescriptor(launcher.methods.single {
                it.paramCount == 0 && it.returnTypeName == "void" &&
                    "rejectByShortCut" in it.usingStrings && core in it.invokes
            })
            fieldMpState.setDescriptor(core.returnType.fields.single { field ->
                field.type.methods.any {
                    it.name == "<clinit>" && "MAIN_UI_TALKING" in it.usingStrings &&
                        "MAIN_UI_CALL_END" in it.usingStrings
                }
            })
            val invited = dexKit.findMethod {
                matcher { usingEqStrings("MicroMsg.VoIPMP.CoreV2", "onInviteSuccessAsync: ") }
            }.single { method ->
                method.usingFields.any {
                    it.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                        it.field.declaredClassName == core.returnTypeName && it.field.typeName == "long"
                }
            }
            val sessionFields = invited.usingFields.filter {
                it.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                    it.field.declaredClassName == core.returnTypeName && it.field.typeName == "long"
            }.map { it.field }.distinct().sortedBy { it.descriptor }
            check(sessionFields.size == 2) { "VoIPMP invite must define exactly two session identifiers" }
            fieldMpSessionFirst.setDescriptor(sessionFields[0])
            fieldMpSessionSecond.setDescriptor(sessionFields[1])
            val audio = core.returnType.fields.single { field ->
                field.type.methods.any { method ->
                    "com/tencent/mm/voipmp/v2/audio/VoIPMPAudioController" in method.usingStrings &&
                        "clearCommunicationDevice" in method.usingStrings
                }
            }
            fieldMpAudio.setDescriptor(audio)
            // Old callbacks call an audio-controller method; new callbacks inline that same
            // operation. In both cases the mute/unmute pair writes one shared microphone flag.
            val muteWrites = (invited.declaredClass.methods + core.returnType.methods).distinct().filter {
                (it.paramTypeNames == listOf("long") && it.returnTypeName == "void" ||
                    it.paramCount == 0 && it.returnTypeName == "boolean") &&
                    it.usingFields.any { use -> use.field == audio } &&
                    it.invokes.any { call ->
                        val report = "com.tencent.mm.autogen.mmdata.rpt.VoipButtonStatusStruct"
                        (call.isConstructor && call.declaredClassName == report) ||
                            (call.paramTypeNames == listOf("long", "long", "long", "boolean", "long", "int", "java.lang.String") &&
                                call.returnTypeName == "void" &&
                                call.invokes.any { it.isConstructor && it.declaredClassName == report })
                    }
            }.map { callback ->
                (listOf(callback) + callback.invokes.filter { it.declaredClassName == audio.typeName })
                    .flatMap { it.usingFields }.filter {
                        it.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                            it.field.declaredClassName == audio.typeName && it.field.typeName == "boolean"
                    }.map { it.field }.distinct()
            }.filter { it.isNotEmpty() }
            check(muteWrites.size == 2 && muteWrites.all { it.size == 1 } && muteWrites[0] == muteWrites[1]) {
                "VoIPMP mute/unmute callbacks must agree on one microphone state field: $muteWrites"
            }
            fieldMpMicrophoneMuted.setDescriptor(muteWrites[0].single())
            val sdk = dexKit.findClass {
                matcher { usingEqStrings("voipmp.VoipmpCoreSdkService@Get") }
            }.single()
            fieldMpSdk.setDescriptor(sdk.fields.single { it.typeName == sdk.name && it.modifiers and 8 != 0 })
            val nativeBridge = sdk.fields.single { field ->
                field.modifiers and 8 == 0 && field.type.methods.any {
                    it.modifiers and 256 != 0 && it.paramTypeNames == listOf("long", "java.lang.Object") &&
                        it.returnTypeName == "void"
                }
            }
            fieldMpNativeBridge.setDescriptor(nativeBridge)
            fieldMpNativeHandle.setDescriptor(checkNotNull(sdk.superClass).fields.single {
                it.name == "nativeHandler" && it.typeName == "long" && it.modifiers and 8 == 0
            })
        }
        if (methodRemoteTextureLookup.isPlaceholder) {
            check(!methodMpPluginAttach.isPlaceholder)
            val core = methodMpCore.data.returnType
            val bindings = dexKit.findMethod {
                matcher { usingStrings("bindSelfMid: ") }
            }.flatMap { bind ->
                bind.usingFields.filter { it.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                    it.field.typeName == "int" }.map { it.field }.distinct().flatMap { self ->
                    val types = self.declaredClass.interfaces.map { it.name } + self.declaredClassName
                    core.fields.filter { it.typeName in types }.map { Triple(it, self, bind) }
                }
            }
            val (controllerField, self) = bindings.single()
            fieldRemoteController.setDescriptor(controllerField)
            val controller = self.declaredClass
            fieldRemoteSelf.setDescriptor(self)
            val frameParams = listOf("int", "java.nio.ByteBuffer", "int", "int", "int", "int")
            val frame = dexKit.findMethod {
                matcher { usingStrings("onOnVideoFrameEvent() params change to:") }
            }.single {
                (it.paramTypeNames == frameParams || it.paramTypeNames == listOf("long") + frameParams) &&
                    (it.declaredClassName in listOf(core.name, controller.name) ||
                        it.usingFields.any { use -> use.field == controllerField })
            }
            methodRemoteFrame.setDescriptor(frame)
            if (frame.paramCount == 7) {
                check(frame.usingFields.any { it.field == controllerField })
                val coreTypes = listOfNotNull(core.name, core.superClass?.name)
                fieldRemoteCallbackCore.setDescriptor(frame.usingFields.map { it.field }.distinct().single {
                    it.typeName in coreTypes && it.modifiers and 8 != 0
                })
            } else fieldRemoteCallbackCore.setPlaceholderDescriptor(true, "Frame callback uses the core/controller receiver, not JNI static core")
            val managerField = controller.fields.single { field -> field.type.methods.any {
                it.paramTypeNames == listOf("int") && "MicroMsg.ILinkVoIP.FlutterTextureManager" in it.usingStrings &&
                    "getTexture " in it.usingStrings &&
                    (listOf(it) + it.invokes.filter { call -> call.declaredClassName == field.typeName })
                        .any { method -> method.invokes.any { call -> call.name == "createSurfaceProducer" && call.paramCount == 0 } }
            } }
            fieldRemoteManager.setDescriptor(managerField)
            val manager = managerField.type
            val getTexture = manager.methods.single {
                it.paramTypeNames == listOf("int") && "getTexture " in it.usingStrings
            }
            val wrapper = (listOf(getTexture) + getTexture.invokes.filter { it.declaredClassName == manager.name })
                .flatMap { it.invokes }.distinct().single {
                it.isConstructor && it.paramTypeNames in listOf(
                    listOf("io.flutter.view.TextureRegistry\$SurfaceProducer"),
                    listOf("io.flutter.view.TextureRegistry\$SurfaceProducer", "boolean"),
                    listOf("io.flutter.view.TextureRegistry\$SurfaceProducer", "android.view.Surface", "long", "boolean"))
            }.declaredClass
            methodRemoteTarget.setDescriptor(wrapper.methods.single { it.name == "getRenderTarget" && it.paramCount == 0 })
            val info = getTexture.usingFields.map { it.field.declaredClass }.distinct().single {
                it.methods.any { method -> method.name == "toString" && "MemberInfo(memberId=" in method.usingStrings }
            }
            val update = manager.methods.single {
                it.paramTypeNames in listOf(listOf("int", "int", "int", "int"),
                    listOf("int", "int", "int", "int", "boolean"),
                    listOf("int", "int", "int", "int", "boolean", "boolean")) &&
                    it.usingStrings.any { text -> text.contains("onUpdate() initial called with: memberId = ") }
            }
            // The update writes member metadata before consulting existing textures.
            val arrays = update.usingFields.map { it.field }.filter {
                it.declaredClassName == manager.name && it.typeName == "android.util.SparseArray"
            }.distinct()
            check(arrays.size == 2)
            fieldRemoteInfos.setDescriptor(arrays[0])
            fieldRemoteTextures.setDescriptor(arrays[1])
            val text = info.methods.single { it.name == "toString" && it.paramCount == 0 }
            check(text.usingStrings.containsAll(listOf("MemberInfo(memberId=", ", width=", ", height=", ", rotate=")))
            val members = text.usingFields.map { it.field }.filter { it.declaredClassName == info.name }.distinct()
            check(members.map { it.typeName } in listOf(listOf("int", "int", "int", "int"),
                listOf("int", "int", "int", "int", "boolean")))
            fieldRemoteWidth.setDescriptor(members[1])
            fieldRemoteHeight.setDescriptor(members[2])
            fieldRemoteRotation.setDescriptor(members[3])
        } else {
            fieldRemoteCallbackCore.setPlaceholderDescriptor(true, "Render-ID frame callback belongs to the renderer, not JNI static core")
            check(!methodMpPluginAttach.isPlaceholder)
            val lookup = methodRemoteTextureLookup.data
            val manager = lookup.declaredClass
            val factory = lookup.invokes.single {
                it.declaredClassName == manager.name && it.paramTypeNames == listOf("int") &&
                    it.returnType.methods.any { method -> method.name == "getRenderTarget" && method.paramCount == 0 } &&
                    it.invokes.any { call -> call.name == "createSurfaceProducer" }
            }
            check(factory.returnType.methods.any { it.name == "getRenderTarget" && it.paramCount == 0 })
            methodRemoteTarget.setDescriptor(factory.returnType.methods.single { it.name == "getRenderTarget" && it.paramCount == 0 })
            val textures = factory.usingFields.map { it.field }.distinct().single {
                it.declaredClassName == manager.name && it.typeName == "android.util.SparseArray"
            }
            fieldRemoteTextures.setDescriptor(textures)
            val bindSelf = dexKit.findMethod {
                matcher { paramTypes("int"); returnType("void"); usingStrings("bindSelfMid: ") }
            }.single { it.usingFields.any { use -> use.field.typeName == manager.name } }
            val controller = bindSelf.declaredClass
            fieldRemoteManager.setDescriptor(controller.fields.single { it.typeName == manager.name })
            fieldRemoteSelf.setDescriptor(bindSelf.usingFields.filter {
                it.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                    it.field.declaredClassName == controller.name && it.field.typeName == "int"
            }.map { it.field }.distinct().single())
            val renderTypes = controller.interfaces.map { it.name } + controller.name
            fieldRemoteController.setDescriptor(methodMpCore.data.returnType.fields.single { it.typeName in renderTypes })
            methodRemoteFrame.setDescriptor(controller.methods.single {
                it.paramTypeNames == listOf("int", "java.nio.ByteBuffer", "int", "int", "int", "int") &&
                    it.usingStrings.any { text -> text.contains("onOnVideoFrameEvent() params change to:") }
            })
            fieldRemoteInfos.setDescriptor(manager.fields.single {
                it.typeName == "android.util.SparseArray" && it != textures
            })
            val update = manager.methods.single {
                it.paramTypeNames == listOf("int", "int", "int", "int", "boolean", "boolean") &&
                    it.usingStrings.any { text -> text.contains("onUpdate() initial called with: renderId = ") }
            }
            val info = update.invokes.filter { it.isConstructor }.map { it.declaredClass }.distinct().single {
                it.methods.any { method -> method.name == "toString" && "MemberInfo(renderId=" in method.usingStrings }
            }
            // Kotlin data-class toString reads the semantic fields in this exact order.
            // Require all labels/types; do not guess obfuscated field names or field-table order.
            val text = info.methods.single { it.name == "toString" && it.paramCount == 0 }
            check(text.usingStrings.containsAll(listOf("MemberInfo(renderId=", ", width=", ", height=", ", rotate=", ", isLandscapeMode=")))
            val members = text.usingFields.map { it.field }.filter { it.declaredClassName == info.name }.distinct()
            check(members.map { it.typeName } == listOf("int", "int", "int", "int", "boolean"))
            fieldRemoteWidth.setDescriptor(members[1])
            fieldRemoteHeight.setDescriptor(members[2])
            fieldRemoteRotation.setDescriptor(members[3])
        }
    }

    private val pendingAttach = WeakHashMap<Activity, Runnable>()
    private val layoutObservers = WeakHashMap<Activity, Pair<WeakReference<View>, android.view.ViewTreeObserver.OnGlobalLayoutListener>>()
    private fun scheduleAttach(activity: Activity) {
        if (!isActive || activity.isDestroyed || activity.isFinishing) return
        pendingAttach.remove(activity)?.let(handler::removeCallbacks)
        val reference = WeakReference(activity)
        var attempts = 0
        val retry = object : Runnable {
            override fun run() {
                val page = reference.get() ?: return
                if (!isActive || page.isDestroyed || page.isFinishing || pendingAttach[page] !== this) return
                safely { attach(page) }
                attempts++
                if (attempts < 6) handler.postDelayed(this, 300L * attempts)
                else pendingAttach.remove(page)
            }
        }
        pendingAttach[activity] = retry
        handler.post(retry)
    }

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (pipActivity.get() === activity && activity.javaClass.name == GROUP_ACTIVITY) {
                groupPaused = false
                groupDecodeHeld = false // The resumed host now owns its normal decoding lifecycle.
            }
            if (activity.javaClass.name in setOf(HOST_ACTIVITY, GROUP_ACTIVITY)) scheduleAttach(activity)
        }
        override fun onActivityStopped(activity: Activity) = detach(activity)
        override fun onActivityDestroyed(activity: Activity) {
            detach(activity)
            callPlugins.remove(activity)
            if (pipActivity.get() === activity) clearPip()
        }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) {
            if (activity.javaClass.name in setOf(HOST_ACTIVITY, GROUP_ACTIVITY)) scheduleAttach(activity)
        }
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    override fun onEnable() {
        methodRemoteFrame.hookBefore {
            val expected = videoController.get() ?: return@hookBefore
            val receiver = thisObject!!
            val nativeCallback = !fieldRemoteCallbackCore.isPlaceholder
            val controller = if (nativeCallback) {
                val core = fieldRemoteCallbackCore.field.get(null) ?: return@hookBefore
                fieldRemoteController.field.get(core)
            } else if (fieldRemoteController.field.declaringClass.isInstance(receiver))
                fieldRemoteController.field.get(receiver) else receiver
            if (expected === controller) {
                val first = if (nativeCallback) 1 else 0
                val member = args[first] as Int
                val flags = args[first + 5] as Int
                val self = fieldRemoteSelf.field.getInt(controller)
                if (self > 0 && member in 1..0x0fffffff && member != self && flags and 128 == 0) {
                    val now = SystemClock.elapsedRealtime()
                    val last = remoteFrame
                    // Keep one remote participant stable; switch only after its frames stop.
                    if (last == null || last.first == member || now - last.second > 3000) {
                        remoteFrame = member to now
                    }
                }
            }
        }
        methodPluginAttach.hookAfter {
            val plugin = checkNotNull(thisObject)
            (fieldPluginActivity.field.get(plugin) as? Activity)?.let { activity ->
                onMain { if (isActive) {
                    callPlugins[activity] = WeakReference(plugin)
                    if (activity.hasWindowFocus()) scheduleAttach(activity)
                } }
            }
        }
        if (!methodGroupExitUi.isPlaceholder) {
            methodGroupPause.hookBefore {
                val page = thisObject as? Activity
                groupPausing = page?.takeIf { it === pipActivity.get() }
                if (groupPausing != null) groupPaused = true
            }
            methodGroupPause.hookAfter { groupPausing = null }
            methodGroupStopDecode.hookBefore {
                val manager = thisObject ?: return@hookBefore
                if (manager !== pipGroupManager.get()) return@hookBefore
                val page = groupPausing
                val feed = groupDecodeFeed
                if (Looper.myLooper() == Looper.getMainLooper() &&
                    page != null && page === pipActivity.get() && feed != null && isActive &&
                    !page.isDestroyed && !page.isFinishing && groupManagerFor(page) === manager &&
                    groupSession(manager) == pipGroupSession && currentGroupContext(manager) === feed.context.get() &&
                    SystemClock.elapsedRealtime() - videoHeartbeat <= 6000 &&
                    HostInfo.application.getSystemService(PowerManager::class.java)?.isInteractive == true) {
                    // Only defer the page's pause-time stop. Hang-up, engine teardown and every
                    // other caller still execute the original stop; the module owns no camera.
                    groupDecodeHeld = true
                    result = null
                } else groupDecodeHeld = false
            }
            methodGroupDecodedFrame.hookBefore {
                val feed = groupDecodeFeed ?: return@hookBefore
                if (feed.context.get() !== fieldGroupCallbackContext.field.get(thisObject)) return@hookBefore
                try {
                    val manager = feed.manager.get() ?: return@hookBefore
                    if (groupSession(manager) != feed.session || currentGroupContext(manager) !== feed.context.get())
                        return@hookBefore
                    val frame = args[0] ?: return@hookBefore
                    val buffer = fieldGroupFrameBuffer.field.get(frame) ?: return@hookBefore
                    val bytes = fieldGroupBufferBytes.field.get(buffer) as? ByteArray
                    val input = if (bytes != null) ByteBuffer.wrap(bytes)
                        // ILink fills the pooled direct buffer with put(), leaving position at
                        // its end. Reset only our duplicate; the host buffer remains untouched.
                        else (fieldGroupBufferDirect.field.get(buffer) as? ByteBuffer)?.duplicate()?.apply { clear() }
                            ?: return@hookBefore
                    feed.preview.offer(fieldGroupFramePeer.field.get(frame) as String,
                        fieldGroupFrameScreen.field.getBoolean(frame), input,
                        fieldGroupFrameWidth.field.getInt(frame), fieldGroupFrameHeight.field.getInt(frame),
                        SystemClock.elapsedRealtime())
                } catch (error: Exception) {
                    feed.preview.close()
                    onMain {
                        if (groupDecodeFeed === feed) {
                            groupPreviewFaulted = true
                            releaseGroupDecode()
                            lastAction = "群通话帧读取失败：${error.javaClass.simpleName}"
                            WeLogger.e("CallFloatingWindow", "MultiTalk decoded frame capture failed", error)
                        }
                    }
                }
            }
            methodGroupExitUi.hookBefore {
                val activity = thisObject as? Activity
                onMain { if (activity != null && pipActivity.get() === activity) clearPip() }
            }
        }
        HostInfo.application.registerActivityLifecycleCallbacks(lifecycle)
        registered = true
        onMain {
            if (isActive) safely { getTopMostActivity()?.takeIf { it.javaClass.name in setOf(HOST_ACTIVITY, GROUP_ACTIVITY) }?.let(::scheduleAttach) }
        }
    }

    override fun onDisable() {
        if (registered) HostInfo.application.unregisterActivityLifecycleCallbacks(lifecycle)
        registered = false
        onMain {
            (buttons.keys.toList() + pendingAttach.keys.toList() + layoutObservers.keys.toList()).distinct().forEach(::detach)
            current = WeakReference(null)
            callPlugins.clear()
            clearPip()
            lastAction = "通话小窗入口已关闭"
        }
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else handler.post { action() }
    }

    private inline fun safely(action: () -> Unit) {
        try { action() } catch (error: Exception) {
            lastAction = "小窗操作失败：${error.javaClass.simpleName}"
            WeLogger.e("CallFloatingWindow", "native call-window operation failed", error)
        }
    }

    private fun attach(activity: Activity) {
        if (!isActive || activity.isFinishing || activity.isDestroyed) return
        current = WeakReference(activity)
        val root = activity.window.decorView as? FrameLayout
            ?: error("Call window has no supported decor container")
        if (!root.isAttachedToWindow || root.width == 0 || root.height == 0) {
            lastAction = "通话页面布局准备中，正在补挂小窗入口"
            return
        }
        val oldObserver = layoutObservers[activity]
        if (oldObserver?.first?.get() !== root) {
            oldObserver?.let { (view, listener) -> view.get()?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(listener) }
            val page = WeakReference(activity)
            val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                page.get()?.let { target ->
                    val button = buttons[target]?.get()
                    val decor = target.window.decorView as? ViewGroup
                    val covered = decor != null && button != null && button.parent === decor && decor.indexOfChild(button) != decor.childCount - 1
                    if (isActive && (button?.parent !== decor || button?.isShown != true || covered) && target !in pendingAttach)
                        scheduleAttach(target)
                }
            }
            root.viewTreeObserver.addOnGlobalLayoutListener(listener)
            layoutObservers[activity] = WeakReference<View>(root) to listener
        }
        buttons[activity]?.get()?.let { existing ->
            if (existing.parent === root) {
                existing.visibility = View.VISIBLE; existing.bringToFront()
                return
            }
            (existing.parent as? ViewGroup)?.removeView(existing)
        }
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val reference = WeakReference(activity)
        val button = TextView(activity).apply {
            text = "小窗"
            contentDescription = "缩小当前通话"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = dp(56)
            minHeight = dp(42)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setTextColor(if (activity.isDarkMode) Color.WHITE else Color.rgb(28, 47, 69))
            val surface = GradientDrawable().apply {
                cornerRadius = dp(21).toFloat()
                setColor(if (activity.isDarkMode) Color.argb(224, 35, 45, 60) else Color.argb(236, 234, 243, 255))
                setStroke(dp(1).coerceAtLeast(1), Color.argb(100, 255, 255, 255))
            }
            background = RippleDrawable(ColorStateList.valueOf(Color.argb(45, 70, 135, 220)), surface, null)
            elevation = dp(8).toFloat()
            setOnClickListener { reference.get()?.let { page ->
                minimize(page)
                if (lastAction.startsWith("小窗操作失败")) showToast(page, lastAction)
            } }
        }
        @Suppress("DEPRECATION")
        val inset = root.rootWindowInsets?.systemWindowInsetTop ?: 0
        root.addView(button, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = inset + dp(48)
            marginEnd = dp(12)
        })
        buttons[activity] = WeakReference(button)
        lastAction = "通话页小窗按钮已就绪"
    }

    private fun detach(activity: Activity) {
        pendingAttach.remove(activity)?.let(handler::removeCallbacks)
        layoutObservers.remove(activity)?.let { (root, listener) ->
            root.get()?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(listener)
        }
        buttons.remove(activity)?.get()?.let { view -> (view.parent as? ViewGroup)?.removeView(view) }
        if (current.get() === activity) {
            current = WeakReference(null)
            lastAction = "通话页面已离开"
        }
    }

    private fun minimize(activity: Activity) {
        if (!isActive || activity.isFinishing || activity.isDestroyed || !activity.window.decorView.isAttachedToWindow) return
        val now = SystemClock.uptimeMillis()
        if (now - lastRequest < 700) return
        lastRequest = now
        safely {
            if (windowMode == "pip") {
                openPip(activity)
                return@safely
            }
            if (activity.javaClass.name == GROUP_ACTIVITY) {
                val manager = checkNotNull(groupManagerFor(activity)) { "当前群组通话已结束或页面未绑定" }
                methodGroupMinimize.method.invoke(manager, true)
                lastAction = "已提交群组通话原生小窗请求"
                return@safely
            }
            if (!methodMpPluginAttach.isPlaceholder &&
                enginePluginFor(activity, methodMpPluginAttach.method.declaringClass) != null) {
                val launcher = checkNotNull(fieldMpLauncher.field.get(null)) { "新版通话入口尚未初始化" }
                val core = checkNotNull(methodMpCore.method.invoke(launcher)) { "新版通话核心不可用" }
                check((fieldMpActivity.field.get(core) as? WeakReference<*>)?.get() === activity) {
                    "新版通话未绑定当前页面"
                }
                check(mpActive(core)) { "当前新版通话已结束" }
                val room = checkNotNull(fieldMpRoomType.field.get(core)) { "新版通话房间类型不可用" }
                // The host coroutine owns permission checks, route switching and its video view.
                // Both flags mean ignored incoming calls, not animation/pop preferences.
                val minimize = methodMpMinimize.method
                if (minimize.parameterCount == 1) minimize.invoke(launcher, room)
                else minimize.invoke(launcher, room, false, false)
                lastAction = "已提交新版 VoIPMP 原生小窗请求"
                return@safely
            }
            val controller = checkNotNull(methodController.method.invoke(activity)) { "No active call controller" }
            val plugin = pluginFor(activity)
            if (plugin != null) {
                val method = methodPluginMinimize.method
                val callbackType = method.parameterTypes[1]
                val reference = WeakReference(activity)
                val callback = Proxy.newProxyInstance(callbackType.classLoader, arrayOf(callbackType)) { proxy, called, args ->
                    when (called.name) {
                        "invoke" -> {
                            // Both inspected host bridges box Result<Boolean> before invoking
                            // Function1. Unbox with the host's class loader, not the module's Kotlin.
                            val value = args?.singleOrNull()
                            onMain {
                                if (isActive) safely {
                                    val outcome = if (value?.javaClass?.name == "kotlin.Result")
                                        value.reflekt().methods { name = "unbox-impl"; parameters() }.single().invoke()
                                    else value
                                    val accepted = outcome == true
                                    lastAction = if (accepted) "宿主已接受通话小窗请求" else "宿主未接受通话小窗请求"
                                    if (!accepted) reference.get()?.let { showToast(it, lastAction) }
                                }
                            }
                            null // Erased Function1 return is ignored by the host callback bridge.
                        }
                        "toString" -> "CallWindowCallback"
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.singleOrNull()
                        else -> error("Unexpected call-window callback: ${called.name}")
                    }
                }
                lastAction = "正在请求宿主通话小窗"
                method.invoke(plugin, ctorMinimizeParams.newInstance(true, true, true), callback)
                return@safely
            }
            // A Flutter navigation pop is not a minimization request. Never use the old back
            // route when the active controller owns a Flutter engine but its plugin is absent.
            check(controller.reflekt().fields { type { it.name == "com.tencent.mm.flutter.ui.FlutterViewEngine" } }.isEmpty()) {
                "Flutter call plugin is not attached; return to the call page and retry"
            }
            // Do not invoke Activity's fallback super.onBackPressed(): unsupported states must not
            // accidentally finish the call screen. The host owns its minimization permission/state.
            val handled = methodMinimize.method.invoke(controller) == true
            lastAction = if (handled) "已提交宿主通话小窗请求" else "当前通话状态未接受小窗请求"
            if (!handled) showToast(activity, lastAction)
        }
    }

    /** Resolve only the plugin belonging to this Activity; never a process-wide last instance. */
    private fun pluginFor(activity: Activity): Any? {
        if (activity.javaClass.name != HOST_ACTIVITY) return null
        callPlugins[activity]?.get()?.let { plugin ->
            if (fieldPluginActivity.field.get(plugin) === activity && fieldPluginCall.field.get(plugin) != null) return plugin
            callPlugins.remove(activity)
        }
        // Also works when the feature is enabled during an existing call, after the attach hook.
        val plugin = enginePluginFor(activity, methodPluginAttach.method.declaringClass) ?: return null
        if (fieldPluginActivity.field.get(plugin) !== activity || fieldPluginCall.field.get(plugin) == null) return null
        callPlugins[activity] = WeakReference(plugin)
        return plugin
    }

    private fun enginePluginFor(activity: Activity, pluginClass: Class<*>): Any? {
        if (activity.javaClass.name != HOST_ACTIVITY) return null
        val controller = methodController.method.invoke(activity) ?: return null
        val wrappers = controller.reflekt().fields { type { it.name == "com.tencent.mm.flutter.ui.FlutterViewEngine" } }
        if (wrappers.isEmpty()) return null
        val wrapper = wrappers.single().get() ?: return null
        val engine = wrapper.reflekt().fields { type { it.name == "io.flutter.embedding.engine.FlutterEngine" } }.single().get()
            ?: return null
        val registry = engine.reflekt().methods { name = "getPlugins"; parameters() }.single().invoke() ?: return null
        return registry.reflekt().methods { name = "get"; parameters(Class::class.java) }.single().invoke(pluginClass)
    }

    /** The process singleton alone is insufficient: it must still own this exact call page. */
    private fun groupManagerFor(activity: Activity): Any? {
        if (activity.javaClass.name != GROUP_ACTIVITY || methodGroupManager.isPlaceholder) return null
        val manager = methodGroupManager.method.invoke(null) ?: return null
        return manager.takeIf { fieldGroupUi.field.get(it) === activity }
    }

    private fun groupSession(manager: Any): Pair<String, String>? {
        val group = fieldGroupCurrent.field.get(manager) ?: return null
        val first = fieldGroupSessionFirst.field.get(group) as? String ?: ""
        val second = fieldGroupSessionSecond.field.get(group) as? String ?: ""
        return (first to second).takeIf { first.isNotEmpty() || second.isNotEmpty() }
    }

    private fun currentGroupContext(manager: Any): Any? {
        val renderer = fieldGroupRenderer.field.get(manager) ?: return null
        return fieldGroupRenderContext.field.get(renderer)
    }

    /** Called only on main after checking the page, manager and both native call IDs. */
    private fun prepareGroupDecode(manager: Any) {
        if (groupPreviewFaulted || !isActive || groupSession(manager) != pipGroupSession ||
            (remoteVideo == null && SystemClock.elapsedRealtime() - pipOpenedAt > 6000) ||
            HostInfo.application.getSystemService(PowerManager::class.java)?.isInteractive != true) return
        val context = currentGroupContext(manager) ?: return
        if (groupDecodeFeed?.context?.get() === context) return
        releaseGroupDecode()
        val self = WeApi.selfWxId
        if (self.isEmpty()) return
        val session = checkNotNull(pipGroupSession)
        groupDecodeFeed = GroupDecodeFeed(WeakReference(manager), session, WeakReference(context), I420CallPreview(self))
        handler.postDelayed(groupLeaseWatchdog, 1000)
        if (groupPaused) {
            try {
                methodGroupStartDecode.method.invoke(manager)
                groupDecodeHeld = true
            } catch (error: Exception) {
                releaseGroupDecode()
                throw error
            }
        }
    }

    private fun releaseGroupDecode() {
        handler.removeCallbacks(groupLeaseWatchdog)
        val feed = groupDecodeFeed
        groupDecodeFeed = null
        feed?.preview?.close()
        val held = groupDecodeHeld
        groupDecodeHeld = false
        if (!held || !groupPaused || feed == null) return
        // Never stop a new call, a replacement renderer, or a resumed host's decoder.
        try {
            val page = pipActivity.get() ?: return
            val manager = pipGroupManager.get() ?: return
            if (groupManagerFor(page) === manager && groupSession(manager) == pipGroupSession &&
                currentGroupContext(manager) === feed.context.get()) methodGroupStopDecode.method.invoke(manager)
        } catch (error: Exception) {
            WeLogger.e("CallFloatingWindow", "MultiTalk preview decode release failed", error)
        }
    }

    private fun mpCoreFor(activity: Activity): Any? {
        if (methodMpPluginAttach.isPlaceholder ||
            enginePluginFor(activity, methodMpPluginAttach.method.declaringClass) == null) return null
        val launcher = fieldMpLauncher.field.get(null) ?: return null
        val core = methodMpCore.method.invoke(launcher) ?: return null
        return core.takeIf { (fieldMpActivity.field.get(it) as? WeakReference<*>)?.get() === activity }
    }

    private fun mpSession(core: Any) =
        fieldMpSessionFirst.field.getLong(core) to fieldMpSessionSecond.field.getLong(core)

    private fun mpActive(core: Any): Boolean {
        val state = fieldMpState.field.get(core) as? Enum<*> ?: return false
        return state.name != "MAIN_UI_CALL_END"
    }

    private fun mpMuted(core: Any): Boolean =
        fieldMpMicrophoneMuted.field.getBoolean(checkNotNull(fieldMpAudio.field.get(core)))

    /** Resolve from the loaded native image, not a version table or a base-APK guess. */
    private fun prepareMpMute() {
        if (mpMutePreparing) return
        // A real active core already owns this SDK. Never create a second native caller.
        val sdk = checkNotNull(fieldMpSdk.field.get(null))
        val bridgeClass = checkNotNull(fieldMpNativeBridge.field.get(sdk)).javaClass
        if (mpMuteMethod?.declaringClass == bridgeClass) return
        mpMuteMethod = null
        mpMutePreparing = true
        mpMuteStatus = "正在解析当前通话麦克风接口"
        nativeLookup.execute {
            val members = try {
                val entry = ElfJniLookup(LoadedVoipNativeImage.read()).find("JniToggleMuteMicroPhoneAsync")
                check(entry.signature == "(JLjava/lang/Object;)V" && entry.name.endsWith("V")) {
                    "Unexpected native microphone operation signature"
                }
                val method = bridgeClass.reflekt().methods {
                    name = entry.name; parameters(java.lang.Long.TYPE, Any::class.java); returnType = java.lang.Void.TYPE
                }.single().self
                check(Modifier.isNative(method.modifiers) && !Modifier.isStatic(method.modifiers))
                method.isAccessible = true
                val completion = bridgeClass.reflekt().methods {
                    name = entry.name.dropLast(1) + "X"; parameters(Any::class.java); returnType = java.lang.Void.TYPE
                }.single().self
                check(!Modifier.isNative(completion.modifiers) && !Modifier.isStatic(completion.modifiers))
                method to completion
            } catch (error: Exception) {
                WeLogger.e("CallFloatingWindow", "loaded native microphone lookup failed", error)
                onMain {
                    mpMutePreparing = false
                    mpMuteStatus = "当前原生麦克风接口解析失败，请返回微信操作"
                    if (isActive) lastAction = mpMuteStatus
                }
                return@execute
            }
            onMain {
                mpMutePreparing = false
                if (!isActive) return@onMain
                if (fieldMpNativeBridge.field.type != bridgeClass) {
                    mpMuteStatus = "宿主通话类已变化，请重新打开小窗"
                    return@onMain
                }
                // This hook intentionally outlives feature disable: native completion may be
                // late, and the host's optimized unused callback can throw on our own token.
                // Only our exact token/bridge is handled; all host callbacks pass unchanged.
                val completion = members.second
                if (completion !in mpCompletionHooks) {
                    completion.hookBeforeDirectly {
                        val request = args[0] as? MpMuteRequest ?: return@hookBeforeDirectly
                        if (thisObject !== request.bridge) return@hookBeforeDirectly
                        result = null
                        onMain { safely { completeMpMute(request) } }
                    }
                    mpCompletionHooks += completion
                }
                mpMuteMethod = members.first
                mpMuteStatus = "新版麦克风接口已就绪"
                lastAction = mpMuteStatus
            }
        }
    }

    private fun completeMpMute(request: MpMuteRequest) {
        if (mpMutePending !== request) return
        request.completed = true
        val core = request.core.get()
        val activity = request.activity.get()
        if (core == null || activity == null || !mpActive(core) || mpSession(core) != request.session) {
            mpMutePending = null
            return
        }
        // A completion can precede the Java audio-state callback. Reconcile on later QUERY;
        // leave toggling disabled until both facts agree, even after close/reopen or disable.
        if (mpMuted(core) != request.desired) {
            mpMuteStatus = "原生请求已返回，等待宿主麦克风状态同步"
            return
        }
        mpMutePending = null
        if (!isActive || pipActivity.get() !== activity || pipMpCore.get() !== core ||
            pipMpSession != request.session) return
        safely {
            if (mpCoreFor(activity) !== core || mpSession(core) != request.session || !mpActive(core)) return@safely
            mpMuteStatus = if (request.desired) "宿主麦克风已静音" else "宿主麦克风已恢复"
            lastAction = mpMuteStatus
        }
    }

    private fun setMpMuted(activity: Activity, core: Any, desired: Boolean) {
        val method = checkNotNull(mpMuteMethod) { mpMuteStatus }
        check(mpMutePending == null) { "上一条麦克风请求尚未确认，请返回微信操作" }
        // The SDK operation toggles. Never send it when the host already has the desired state.
        if (mpMuted(core) == desired) return
        check(mpCoreFor(activity) === core && pipMpCore.get() === core &&
            pipMpSession == mpSession(core) && mpActive(core)) { "通话已变化" }
        val sdk = checkNotNull(fieldMpSdk.field.get(null))
        val bridge = checkNotNull(fieldMpNativeBridge.field.get(sdk))
        check(method.declaringClass == bridge.javaClass)
        val nativeHandle = fieldMpNativeHandle.field.getLong(sdk)
        check(nativeHandle != 0L) { "宿主原生通话句柄不可用" }
        val request = MpMuteRequest(bridge, WeakReference(core), WeakReference(activity), mpSession(core), desired)
        mpMutePending = request
        mpMuteStatus = "等待宿主确认麦克风状态"
        try {
            method.invoke(bridge, nativeHandle, request)
        } catch (error: Exception) {
            // Invocation can throw after native submission. Do not blindly toggle a second time.
            mpMuteStatus = "麦克风请求异常，状态未确认，请返回微信操作"
            throw error
        }
        handler.postDelayed({
            if (mpMutePending === request) {
                mpMuteStatus = "麦克风状态尚未确认，已暂停重复切换，请返回微信操作"
                if (isActive) lastAction = mpMuteStatus
            }
        }, 5000)
    }

    private fun handlePipMessage(message: Message) {
        if (message.what != CallPictureInPictureActivity.QUERY &&
            message.what != CallPictureInPictureActivity.SET_MUTED &&
            message.what != CallPictureInPictureActivity.HANG_UP &&
            message.what != CallPictureInPictureActivity.SET_VIDEO_SURFACE) return
        val identity = message.obj as? PendingIntent ?: return
        if (identity.creatorPackage != PackageNames.MODULE || identity.creatorUid != message.sendingUid) return
        // Bind every command to the exact call window. Delayed commands from an older PiP task
        // must never control a subsequent call from the same host process.
        val capability = try {
            BundleCompat.getParcelable(message.data, CallPictureInPictureActivity.EXTRA_RETURN, PendingIntent::class.java)
        } catch (_: RuntimeException) { return }
        if (capability == null) return
        val sameCall = capability == returnCapability
        if (sameCall && message.what == CallPictureInPictureActivity.QUERY) videoHeartbeat = SystemClock.elapsedRealtime()
        if (!sameCall && message.what != CallPictureInPictureActivity.QUERY) return
        val activity = pipActivity.get()
        val alive = sameCall && isActive && activity != null && !activity.isFinishing && !activity.isDestroyed
        var flags = 0
        var failure: String? = null
        var groupEnded = false
        if (alive) {
            try {
                mpMutePending?.takeIf { it.completed }?.let(::completeMpMute)
                val plugin = pluginFor(activity)
                val group = groupManagerFor(activity)
                val mp = mpCoreFor(activity)
                val mpMatches = mp != null && pipMpCore.get() === mp &&
                    pipMpSession == mpSession(mp) && mpActive(mp)
                val flutterMatches = pipFlutterBound && mp == null && plugin != null &&
                    pipFlutterCall.get()?.let { fieldPluginCall.field.get(plugin) === it } == true
                val groupMatches = pipGroupSession != null && group != null &&
                    pipGroupManager.get() === group && pipGroupSession == groupSession(group)
                groupEnded = activity.javaClass.name == GROUP_ACTIVITY && group == null
                if ((pipMpSession != null && !mpMatches) || (pipFlutterBound && !flutterMatches) ||
                    (pipGroupSession != null && !groupMatches)) {
                    groupEnded = true
                    clearPip()
                }
                if (groupMatches && message.what == CallPictureInPictureActivity.QUERY) prepareGroupDecode(group!!)
                if (message.what == CallPictureInPictureActivity.SET_VIDEO_SURFACE) {
                    val output = BundleCompat.getParcelable(message.data, CallPictureInPictureActivity.EXTRA_SURFACE, Surface::class.java)
                    if (output == null) {
                        if (videoClient == identity) stopRemoteVideo()
                    } else if (mpMatches && hasRemoteVideo(mp!!)) {
                        startRemoteVideo(output, identity, mp!!)
                    } else if (flutterMatches) startFlutterVideo(output, identity, plugin!!)
                    else if (groupMatches) startGroupVideo(output, identity, activity)
                    else output.release()
                } else if (message.what != CallPictureInPictureActivity.QUERY) {
                    check(SystemClock.uptimeMillis() >= pipHangupUntil) { "已提交挂断，等待宿主处理" }
                    check(!groupEnded && (if (mp != null) mpMatches else plugin != null || group != null)) {
                        "当前通话已变化或没有可用的原生控制接口"
                    }
                    if (message.what == CallPictureInPictureActivity.SET_MUTED) {
                        require(message.arg1 == 0 || message.arg1 == 1)
                        if (mp != null) setMpMuted(activity, mp, message.arg1 == 1)
                        else if (group != null) methodGroupSetMuted.method.invoke(group, message.arg1 == 1)
                        else methodPluginSetMuted.method.invoke(plugin, message.arg1 == 1)
                    } else if (mpMatches) {
                        methodMpHangUp.method.invoke(fieldMpLauncher.field.get(null))
                        lastAction = "已提交新版 VoIPMP 原生挂断请求"
                    } else if (group != null) {
                        methodGroupHangUp.method.invoke(group, true, false)
                        groupEnded = fieldGroupUi.field.get(group) !== activity
                    } else methodPluginHangUp.method.invoke(plugin)
                    if (message.what == CallPictureInPictureActivity.HANG_UP) {
                        pipHangupUntil = SystemClock.uptimeMillis() + 5000
                    }
                }
                if (mpMatches) {
                    flags = CallPictureInPictureActivity.CAN_HANG_UP
                    if (hasRemoteVideo(mp!!)) flags = flags or CallPictureInPictureActivity.CAN_REMOTE_VIDEO
                    if (mpMuteMethod != null && mpMutePending == null) flags = flags or CallPictureInPictureActivity.CAN_MUTE
                    if (mpMuted(mp!!)) flags = flags or CallPictureInPictureActivity.IS_MUTED
                    if (mpMuteMethod == null || mpMutePending != null) failure = mpMuteStatus
                } else if (mp == null && groupMatches) {
                    flags = CallPictureInPictureActivity.HAS_CONTROLS or CallPictureInPictureActivity.CAN_REMOTE_VIDEO
                    if (fieldGroupMuted.field.getBoolean(group)) flags = flags or CallPictureInPictureActivity.IS_MUTED
                } else if (flutterMatches) {
                    flags = CallPictureInPictureActivity.HAS_CONTROLS or CallPictureInPictureActivity.CAN_REMOTE_VIDEO
                    if (methodPluginIsMuted.method.invoke(plugin) == true) flags = flags or CallPictureInPictureActivity.IS_MUTED
                }
                if (SystemClock.uptimeMillis() < pipHangupUntil) flags = CallPictureInPictureActivity.ENDING
            } catch (error: Exception) {
                failure = "通话控制暂不可用，请返回微信操作"
                WeLogger.e("CallFloatingWindow", "call control failed", error)
            }
        }
        val stillAlive = alive && !groupEnded && capability == returnCapability && !activity!!.isFinishing && !activity.isDestroyed
        try {
            message.replyTo?.send(Message.obtain(null, CallPictureInPictureActivity.STATE, if (stillAlive) 1 else 0, flags).apply {
                data = Bundle().apply {
                    putString(CallPictureInPictureActivity.EXTRA_ERROR, failure)
                    putString(CallPictureInPictureActivity.EXTRA_VIDEO_STATUS,
                        remoteVideo?.status ?: "当前通话使用原生画面；可返回微信查看")
                }
            })
        } catch (_: android.os.RemoteException) {
            if (sameCall && videoClient == identity) stopRemoteVideo()
        }
    }

    private fun hasRemoteVideo(core: Any): Boolean =
        fieldRemoteManager.field.declaringClass.isInstance(fieldRemoteController.field.get(core))

    private fun stopRemoteVideo() {
        releaseGroupDecode()
        handler.removeCallbacks(videoWatchdog)
        videoStart?.let { handler.removeCallbacks(it) }
        videoStart = null
        pendingVideoSurface?.release()
        pendingVideoSurface = null
        videoEpoch++
        videoController = WeakReference(null)
        remoteFrame = null
        videoClient = null
        remoteVideo?.close()
        remoteVideo = null
    }

    private fun startRemoteVideo(output: Surface, client: PendingIntent, core: Any) {
        stopRemoteVideo()
        val epoch = videoEpoch
        val session = mpSession(core)
        val reference = WeakReference(core)
        val controller = try {
            checkNotNull(fieldRemoteController.field.get(core)).also {
                check(fieldRemoteManager.field.declaringClass.isInstance(it)) { "Current render backend has no remote SurfaceProducer path" }
            }
        }
            catch (error: Exception) { output.release(); throw error }
        videoController = WeakReference(controller)
        val controllerRef = WeakReference(controller)
        // Reflection/readback stays on the single video worker. Never copy frames, wait for
        // PixelCopy or acquire a host renderer monitor on the UI/call callback threads.
        val source = source@{
            val current = reference.get() ?: return@source null
            val render = controllerRef.get() ?: return@source null
            if (videoEpoch != epoch || !mpActive(current) || mpSession(current) != session ||
                fieldRemoteController.field.get(current) !== render) return@source null
            val frame = remoteFrame ?: return@source null
            if (SystemClock.elapsedRealtime() - frame.second > 1500) return@source null
            val self = fieldRemoteSelf.field.getInt(render)
            if (self <= 0 || frame.first == self) return@source null
            val manager = fieldRemoteManager.field.get(render) ?: return@source null
            synchronized(manager) {
                // Verified render-ID generation: high marker plus member ID and camera stream 1.
                // Screen-sharing stream 2 and the local member are deliberately excluded.
                val id = if (methodRemoteTextureLookup.isPlaceholder) frame.first
                    else ((frame.first and 0x0fffffff) shl 2) or 0x40000001
                val textures = fieldRemoteTextures.field.get(manager) as SparseArray<*>
                val infos = fieldRemoteInfos.field.get(manager) as SparseArray<*>
                val texture = textures[id] ?: return@source null
                val info = infos[id] ?: return@source null
                val surface = methodRemoteTarget.method.invoke(texture) as Surface
                RemoteCallVideo.Source(surface, fieldRemoteWidth.field.getInt(info),
                    fieldRemoteHeight.field.getInt(info), fieldRemoteRotation.field.getInt(info))
            }
        }
        startVideoOutput(output, client, epoch, source)
    }

    private fun startGroupVideo(output: Surface, client: PendingIntent, activity: Activity) {
        stopRemoteVideo()
        val epoch = videoEpoch
        val pageRef = WeakReference(activity)
        val managerRef = pipGroupManager
        val session = pipGroupSession
        try {
            val manager = checkNotNull(groupManagerFor(activity)) { "当前群通话已变化" }
            prepareGroupDecode(manager)
        } catch (error: Exception) {
            output.release()
            throw error
        }
        // Keep this provider even for an initially audio-only call. A later verified context
        // may start remote video without replacing the PiP window or retaining an old View.
        startVideoOutput(output, client, epoch, { null }, pixels = pixels@{
            if (videoEpoch != epoch) return@pixels null
            val manager = managerRef.get() ?: return@pixels null
            val page = pageRef.get() ?: return@pixels null
            val feed = groupDecodeFeed ?: return@pixels null
            if (feed.manager.get() !== manager || feed.session != session || groupSession(manager) != session ||
                fieldGroupUi.field.get(manager) !== page || currentGroupContext(manager) !== feed.context.get())
                return@pixels null
            feed.preview.frame(SystemClock.elapsedRealtime())
        })
    }

    private fun startFlutterVideo(output: Surface, client: PendingIntent, plugin: Any) {
        stopRemoteVideo()
        val epoch = videoEpoch
        val pluginRef = WeakReference(plugin)
        val callRef = pipFlutterCall
        val source = TextureCallVideoSource source@{
            val current = pluginRef.get() ?: return@source null
            val call = callRef.get() ?: return@source null
            if (videoEpoch != epoch || fieldPluginCall.field.get(current) !== call) return@source null
            val manager = fieldFlutterTextures.field.get(current) ?: return@source null
            val modern = fieldFlutterRemote.field.get(manager)
            if (modern != null) {
                val wrapper = fieldFlutterWrapper.field.get(modern) ?: return@source null
                TextureCallVideoSource.Frame(fieldFlutterSurface.field.get(wrapper) as SurfaceTexture,
                    fieldFlutterWidth.field.getInt(modern), fieldFlutterHeight.field.getInt(modern))
            } else {
                val pool = fieldFlutterPool.field.get(manager) ?: return@source null
                if ((methodFlutterTextureCount.method.invoke(pool) as Int) != 2) return@source null
                // Same remote slot (1) used by the host's getTextureId(renderType) contract.
                val holder = methodFlutterTextureAt.method.invoke(pool, 1) ?: return@source null
                val wrapper = fieldFlutterLegacyWrapper.field.get(holder) ?: return@source null
                TextureCallVideoSource.Frame(fieldFlutterLegacySurface.field.get(wrapper) as SurfaceTexture,
                    fieldFlutterLegacyWidth.field.getInt(holder), fieldFlutterLegacyHeight.field.getInt(holder))
            }
        }
        startVideoOutput(output, client, epoch, source, source::close)
    }

    private fun startVideoOutput(output: Surface, client: PendingIntent, epoch: Long,
                                 source: () -> RemoteCallVideo.Source?, closeSource: () -> Unit = {},
                                 pixels: (() -> I420CallPreview.Frame?)? = null) {
        videoClient = client
        pendingVideoSurface = output
        val deadline = SystemClock.elapsedRealtime() + 3000
        val start = object : Runnable {
            override fun run() {
                if (videoEpoch != epoch || pendingVideoSurface !== output) return
                if (!output.isValid || SystemClock.elapsedRealtime() >= deadline) {
                    stopRemoteVideo()
                    lastAction = "画中画表面未就绪，请重新打开小窗"
                    return
                }
                try {
                    val opened = RemoteCallVideo.open(output, source, closeSource, pixels)
                    if (opened == null) {
                        handler.postDelayed(this, 100)
                        return
                    }
                    pendingVideoSurface = null // Ownership transferred to the video worker.
                    videoStart = null
                    remoteVideo = opened
                    videoHeartbeat = SystemClock.elapsedRealtime()
                    handler.postDelayed(videoWatchdog, 2000)
                } catch (error: Exception) {
                    stopRemoteVideo()
                    lastAction = "远端预览启动失败：${error.javaClass.simpleName}"
                }
            }
        }
        videoStart = start
        handler.post(start)
    }

    private fun clearPip() {
        stopRemoteVideo()
        returnCapability?.cancel()
        returnCapability = null
        pipActivity = WeakReference(null)
        pipMpCore = WeakReference(null)
        pipMpSession = null
        pipFlutterCall = WeakReference(null)
        pipFlutterBound = false
        pipGroupManager = WeakReference(null)
        pipGroupSession = null
        groupPaused = false
        groupPausing = null
        groupPreviewFaulted = false
        pipHangupUntil = 0L
    }

    private fun openPip(activity: Activity) {
        check(activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            "当前系统没有画中画支持"
        }
        clearPip()
        mpCoreFor(activity)?.let { core ->
            check(mpActive(core)) { "当前新版通话已结束" }
            pipMpCore = WeakReference(core)
            pipMpSession = mpSession(core)
            prepareMpMute()
        }
        if (pipMpSession == null) pluginFor(activity)?.let { plugin ->
            pipFlutterCall = WeakReference(checkNotNull(fieldPluginCall.field.get(plugin)))
            pipFlutterBound = true
        }
        if (pipMpSession == null && !pipFlutterBound) groupManagerFor(activity)?.let { manager ->
            pipGroupSession = checkNotNull(groupSession(manager)) { "当前群通话标识尚未就绪" }
            pipGroupManager = WeakReference(manager)
        }
        val returnIntent = Intent(activity.intent).setComponent(ComponentName(activity, activity.javaClass))
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 35) {
            options.setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        val capability = PendingIntent.getActivity(activity, ++nextRequestCode, returnIntent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE, options.toBundle())
        returnCapability = capability
        pipActivity = WeakReference(activity)
        videoHeartbeat = SystemClock.elapsedRealtime()
        pipOpenedAt = videoHeartbeat
        try {
            pipGroupManager.get()?.let(::prepareGroupDecode)
            activity.startActivity(Intent().setComponent(ComponentName(PackageNames.MODULE,
                CallPictureInPictureActivity::class.java.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(CallPictureInPictureActivity.EXTRA_HOST, callState)
                .putExtra(CallPictureInPictureActivity.EXTRA_RETURN, capability)
                .putExtra(CallPictureInPictureActivity.EXTRA_GROUP, activity.javaClass.name == GROUP_ACTIVITY))
            lastAction = "已打开系统通话状态画中画"
        } catch (error: Exception) {
            clearPip()
            throw error
        }
    }

    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        var selectedMode by remember { mutableStateOf(if (windowMode == "pip") "pip" else "native") }
        AlertDialogContent(title = { Text("通话小窗") }, text = {
            Column {
                DropDownMenuWidget(title = "小窗方式", description = "系统画中画提供通话控制及对端低功耗预览，不显示本人和屏幕共享；群通话使用独立渲染。",
                    options = listOf(DropdownOption("native", "微信原生小窗"), DropdownOption("pip", "系统画中画")),
                    value = selectedMode, onValueChange = { windowMode = it; selectedMode = it })
                Text("开启后，通话页右上方显示“小窗”。按当前通话能力提供静音、挂断；等待宿主确认期间暂停重复切换。远端预览最多每秒 5 帧，排除本人和屏幕共享；其他渲染方式、音频通话或画面不可读时显示状态，可返回微信查看。\n\n$lastAction")
            }
        }, confirmButton = {
            TextButton(enabled = isActive && current.get() != null, onClick = {
                current.get()?.let(::minimize)
            }) { Text("缩小当前通话") }
        }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
    }
}
