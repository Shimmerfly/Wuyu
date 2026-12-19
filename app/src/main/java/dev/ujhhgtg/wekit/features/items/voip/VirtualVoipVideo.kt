@file:Suppress("DEPRECATION")

package dev.ujhhgtg.wekit.features.items.voip

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.graphics.SurfaceTexture
import android.graphics.ImageFormat
import android.hardware.Camera
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.reflekt.firstMethod
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.TransparentActivity
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.dexkit.dsl.dexField
import dev.ujhhgtg.wekit.dexkit.dsl.data
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.DropDownMenuWidget
import dev.ujhhgtg.wekit.ui.content.m3.DropdownOption
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.TextFieldDialogWidget
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.fs.LegacyPaths
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import dev.ujhhgtg.wekit.utils.reflection.int
import kotlin.io.path.div
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object VirtualVoipVideo : ClickableFeature(), IResolveDex {
    private val frameDecoders = java.util.WeakHashMap<Camera, VirtualVideoFrames>()
    var outgoingStatus by mutableStateOf("等待通话相机；通话中启用后请重新开启摄像头")
        private set

    @Synchronized
    private fun stopFrames(camera: Camera? = null) {
        if (camera != null) frameDecoders.remove(camera)?.close()
        else { frameDecoders.values.forEach { it.close() }; frameDecoders.clear() }
    }

    @Synchronized
    private fun fillOutgoing(camera: Camera, data: ByteArray) {
        val network = sourceType == "stream"
        val source = if (network) streamUrl.trim() else VIDEO_PATH.toFile().absolutePath
        frameDecoders[camera]?.let { existing ->
            if (existing.source == source && existing.network == network &&
                data.size >= existing.width * existing.height * 3 / 2) {
                existing.fill(data)
                outgoingStatus = existing.status
                return
            }
            stopFrames(camera)
        }
        val parameters = camera.parameters
        val size = parameters.previewSize
        if (parameters.previewFormat != ImageFormat.NV21 || size.width % 2 != 0 || size.height % 2 != 0 ||
            size.width !in 2..1920 || size.height !in 2..1920 || data.size < size.width * size.height * 3 / 2) {
            data.fill(0)
            outgoingStatus = "当前 Camera1 格式不支持；已阻止真实帧透传"
            return
        }
        if (source.isBlank()) {
            data.fill(16, 0, size.width * size.height)
            data.fill(128.toByte(), size.width * size.height)
            outgoingStatus = "未配置视频源；输出黑帧"
            return
        }
        var decoder = frameDecoders[camera]
        if (decoder == null || decoder.width != size.width || decoder.height != size.height) {
            decoder?.close()
            decoder = VirtualVideoFrames(source, size.width, size.height, network)
            frameDecoders[camera] = decoder
        }
        decoder.fill(data)
        outgoingStatus = decoder.status
    }

    override val technicalId = "虚拟视频通话"
    override val nameRes = R.string.feature_virtual_voip_video_name
    override val categoryIds = listOf(FeatureCategoryIds.CHAT, FeatureCategoryIds.VOIP)
    override val descriptionRes = R.string.feature_virtual_voip_video_description

    private const val TAG = "VirtualVoipVideo"

    private const val VIDEO_FILE = "virtual_voip_video.mp4"

    private val VIDEO_PATH by lazy {
        val target = KnownPaths.moduleAssets / VIDEO_FILE
        // Older releases stored imported videos at the root of the external module directory.
        val legacy = LegacyPaths.externalModuleRoot / VIDEO_FILE
        if (legacy.exists() && !target.exists()) {
            runCatching { legacy.moveTo(target) }
                .onFailure { WeLogger.w(TAG, "failed to migrate virtual voip video into moduleAssets", it) }
        }
        target
    }

    private var sourceType by prefOption("virtual_voip_source_type", "file")
    private var streamUrl by prefOption("virtual_voip_stream_url", "")
    private var streamOrientation by prefOption("virtual_voip_stream_orientation", "auto")


    @Volatile
    private var isVoipUiActive = false

    // Old MultiTalkMainUI is absent from newer hosts. Observe real activities instead of
    // loading every historical class during enable, which rolled back all installed hooks.
    private val callPages = setOf("com.tencent.mm.plugin.voip.ui.VideoActivity",
        "com.tencent.mm.plugin.multitalk.ui.MultiTalkMainUI")
    private val livePages = java.util.WeakHashMap<Activity, Boolean>()
    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, state: Bundle?) {
            if (activity.javaClass.name in callPages) {
                livePages[activity] = true
                isVoipUiActive = true
            }
        }
        override fun onActivityDestroyed(activity: Activity) {
            if (activity.javaClass.name !in callPages) return
            livePages.remove(activity)
            if (livePages.isNotEmpty()) return
            isVoipUiActive = false
            releasePlayer("call page destroyed")
            releaseCameraSink()
            stopFrames()
        }
        override fun onActivityResumed(activity: Activity) = onActivityCreated(activity, null)
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    }

    private var mediaPlayer: MediaPlayer? = null

    private var ownedPlaybackSurface: Surface? = null

    private var cachedDummyTexture: SurfaceTexture? = null
    private val dummySurfaceTexture: SurfaceTexture
        @Synchronized get() = cachedDummyTexture
            ?: SurfaceTexture(false).apply { setDefaultBufferSize(1, 1) }
                .also { cachedDummyTexture = it }

    private var cachedDummySurface: Surface? = null
    private val dummySurface: Surface
        @Synchronized get() = cachedDummySurface?.takeIf { it.isValid }
            ?: Surface(dummySurfaceTexture).also { cachedDummySurface = it }

    @Volatile
    private var lastCheckedKey: String? = null

    @Volatile
    private var isVideoPortraitCached: Boolean = false


    private val methodLaunchVoipPage by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.VoIPMP.Launcher", "launch page ")
        }
    }

    private val methodStartCamera by dexMethod {
        matcher {
            usingEqStrings("MicroMsg.ILinkVoIPCameraHelper", "old startCamera abandon")
        }
    }

    // Probe the native-backed Camera2 driver by its instrumentation identity, not its
    // generated ZIDL name. Hosts without this driver keep the Camera1 path.
    private val methodCamera2Open by dexMethod(allowFailure = true) {
        matcher {
            paramTypes("long"); returnType("boolean")
            usingEqStrings("com/tencent/mm/voipmp/v2/driver/VoIPMPCamera2Device", "openCamera")
        }
    }
    private val methodCamera2Configure by dexMethod()
    private val methodCamera2Start by dexMethod()
    private val methodCamera2Stop by dexMethod()
    private val methodCamera2Close by dexMethod()
    private val methodCamera2Destroy by dexMethod()
    private val methodCamera2Device by dexMethod()
    private val methodCamera2StopSession by dexMethod()
    private val methodCamera2Orientation by dexMethod()
    private val fieldCamera2Manager by dexField()
    private val fieldCamera2Output by dexField()
    private val fieldCamera2RotationValue by dexField()

    private class Camera2Configuration { var size: Pair<Int, Int>? = null }
    private class Camera2Binding(
        val bridge: java.lang.ref.WeakReference<Any>, val handle: Long,
        val manager: Any, val original: Surface, val width: Int, val height: Int,
        var renderer: VirtualCamera2Frames? = null, var started: Boolean = false,
    )
    private val camera2Lock = Any()
    private val camera2Bindings = java.util.IdentityHashMap<Any, Camera2Binding>()
    private val camera2Configurations = ThreadLocal<java.util.ArrayDeque<Camera2Configuration>>()
    private val camera2Restore = java.util.concurrent.ThreadPoolExecutor(1, 1, 10,
        java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.ArrayBlockingQueue(2),
        { task -> Thread(task, "Wuyu-CameraRestore").apply { isDaemon = true } }).apply {
        allowCoreThreadTimeOut(true)
    }

    override fun resolveDex(dexKit: WuyuDexBridge) {
        if (methodCamera2Open.isPlaceholder) {
            val reason = "Host has no native VoIPMP Camera2 driver"
            listOf(methodCamera2Configure, methodCamera2Start, methodCamera2Stop,
                methodCamera2Close, methodCamera2Destroy, methodCamera2Device, methodCamera2StopSession,
                methodCamera2Orientation)
                .forEach { it.setPlaceholderDescriptor(true, reason) }
            fieldCamera2Manager.setPlaceholderDescriptor(true, reason)
            fieldCamera2Output.setPlaceholderDescriptor(true, reason)
            fieldCamera2RotationValue.setPlaceholderDescriptor(true, reason)
            return
        }
        val bridge = methodCamera2Open.data.declaredClass
        val configure = bridge.methods.single { candidate ->
            candidate.paramTypeNames == listOf("long", "long", "byte[]") &&
                candidate.returnTypeName == "boolean" && candidate.invokes.any {
                    it.declaredClassName == "android.graphics.SurfaceTexture" && it.name == "setDefaultBufferSize"
                }
        }
        methodCamera2Configure.setDescriptor(configure)
        val output = configure.usingFields.filter {
            it.usingType == dev.ujhhgtg.wekit.wuyudex.result.FieldUsingType.Write &&
                it.field.typeName == "android.view.Surface"
        }.map { it.field }.distinct().single()
        fieldCamera2Output.setDescriptor(output)
        val getDevice = configure.invokes.filter {
            it.paramTypeNames == listOf("long") && it.returnTypeName == output.declaredClassName
        }.distinct().single()
        methodCamera2Device.setDescriptor(getDevice)
        fieldCamera2Manager.setDescriptor(bridge.fields.single { field ->
            field.typeName == getDevice.declaredClassName ||
                getDevice.declaredClass.interfaces.any { it.name == field.typeName }
        })
        val start = bridge.methods.single { candidate ->
            candidate.paramTypeNames == listOf("long") && candidate.returnTypeName == "boolean" &&
                candidate.invokes.any { it.name == "createCaptureSession" &&
                    it.declaredClassName == "android.hardware.camera2.CameraDevice" }
        }
        methodCamera2Start.setDescriptor(start)
        val stopSession = start.invokes.filter {
            it.declaredClassName == getDevice.declaredClassName &&
                it.paramTypeNames == listOf(output.declaredClassName) && it.returnTypeName == "void"
        }.distinct().single()
        check(stopSession.invokes.any { it.name == "stopRepeating" &&
            it.declaredClassName == "android.hardware.camera2.CameraCaptureSession" })
        methodCamera2StopSession.setDescriptor(stopSession)
        val closeCamera = bridge.methods.filter { candidate ->
            candidate.paramTypeNames == listOf("long") && stopSession in candidate.invokes &&
                candidate.invokes.any { it.name == "close" && it.declaredClassName == "android.hardware.camera2.CameraDevice" }
        }
        methodCamera2Close.setDescriptor(closeCamera.single { it.returnTypeName == "boolean" })
        methodCamera2Destroy.setDescriptor(closeCamera.single { it.returnTypeName == "void" })
        methodCamera2Stop.setDescriptor(bridge.methods.single { candidate ->
            candidate.paramTypeNames == listOf("long") && candidate.returnTypeName == "boolean" &&
                stopSession in candidate.invokes && candidate != start && candidate !in closeCamera
        })
        val orientation = bridge.methods.single { candidate ->
            candidate.paramTypeNames == listOf("long") && candidate.returnTypeName == "int" &&
                candidate.usingFields.any { it.field.declaredClassName == "android.hardware.camera2.CameraCharacteristics" &&
                    it.field.name == "SENSOR_ORIENTATION" }
        }
        methodCamera2Orientation.setDescriptor(orientation)
        fieldCamera2RotationValue.setDescriptor(orientation.usingFields.map { it.field }.distinct().single { field ->
            field.typeName == "int" && field.declaredClass.methods.any {
                it.name == "<clinit>" && "VoIPMPFrameRotation0" in it.usingStrings
            }
        })
    }

    private fun camera2Device(bridge: Any, handle: Long): Any? =
        methodCamera2Device.method.invoke(fieldCamera2Manager.field.get(bridge), handle)

    private fun installCamera2Hooks() {
        if (methodCamera2Open.isPlaceholder) return
        val rotationField = fieldCamera2RotationValue.field
        val rotation0 = checkNotNull(rotationField.declaringClass.enumConstants).single {
            (it as Enum<*>).name == "VoIPMPFrameRotation0"
        }
        val uprightRotation = rotationField.getInt(rotation0)
        methodCamera2Orientation.hookAfter {
            // Decoder applies file rotation to both Y and UV. Returning the physical sensor's
            // rotation here would rotate the selected video a second time in the native client.
            result = uprightRotation
        }
        SurfaceTexture::class.firstMethod { name = "setDefaultBufferSize"; parameters(int, int) }.hookAfter {
            camera2Configurations.get()?.peekLast()?.size = (args[0] as Int) to (args[1] as Int)
        }
        methodCamera2Configure.hookBefore {
            val stack = camera2Configurations.get() ?: java.util.ArrayDeque<Camera2Configuration>().also {
                camera2Configurations.set(it)
            }
            stack.addLast(Camera2Configuration())
            synchronized(camera2Lock) {
                camera2Device(thisObject!!, args[0] as Long)?.let { retireCamera2(it) }
            }
        }
        methodCamera2Configure.hookAfter {
            val stack = camera2Configurations.get()
            val configuration = stack?.pollLast()
            if (stack?.isEmpty() == true) camera2Configurations.remove()
            if (throwable != null || result != true || !isActive) return@hookAfter
            val size = configuration?.size ?: run {
                outgoingStatus = "Camera2 未取得输出尺寸；重新开启摄像头后重试"
                return@hookAfter
            }
            synchronized(camera2Lock) {
                val bridge = thisObject!!
                val handle = args[0] as Long
                val device = checkNotNull(camera2Device(bridge, handle))
                check(camera2Bindings.size < 2) { "Camera2 device limit reached" }
                camera2Bindings[device] = Camera2Binding(java.lang.ref.WeakReference(bridge), handle,
                    fieldCamera2Manager.field.get(bridge)!!, fieldCamera2Output.field.get(device) as Surface,
                    size.first, size.second)
            }
        }
        methodCamera2Start.hookBefore {
            try {
                synchronized(camera2Lock) {
                    val device = checkNotNull(camera2Device(thisObject!!, args[0] as Long))
                    val binding = checkNotNull(camera2Bindings[device]) { "Camera2 must configure after enabling" }
                    val current = fieldCamera2Output.field.get(device)
                    check(current === binding.original || current === binding.renderer?.cameraSurface) {
                        "Camera2 output changed outside configuration"
                    }
                    // The host reads this field into BOTH the request and the session outputs.
                    // Stop the prior session before attaching a producer to its former output.
                    methodCamera2StopSession.method.invoke(binding.manager, device)
                    binding.started = false
                    binding.renderer?.stop()
                    val renderer = binding.renderer ?: VirtualCamera2Frames.create(
                        binding.original, binding.width, binding.height,
                    ) { outgoingStatus = it }.also { binding.renderer = it }
                    fieldCamera2Output.field.set(device, renderer.cameraSurface)
                }
            } catch (error: Exception) {
                // A missing route must fail this start, never silently send real camera frames.
                result = false
                outgoingStatus = "Camera2 替换未启动：${error.javaClass.simpleName}；请重新开启摄像头"
                WeLogger.w(TAG, "Camera2 route setup failed: ${error.javaClass.simpleName}")
            }
        }
        methodCamera2Start.hookAfter {
            synchronized(camera2Lock) {
                val device = camera2Device(thisObject!!, args[0] as Long) ?: return@synchronized
                val binding = camera2Bindings[device] ?: return@synchronized
                binding.started = throwable == null && result == true
                if (binding.started) binding.renderer?.start(camera2Source(), sourceType == "stream")
                else {
                    binding.renderer?.stop()
                    outgoingStatus = "Camera2 会话未启动；摄像头仍隔离，请重新开启视频"
                }
            }
        }
        methodCamera2Stop.hookAfter {
            synchronized(camera2Lock) {
                val device = camera2Device(thisObject!!, args[0] as Long) ?: return@synchronized
                camera2Bindings[device]?.let { binding ->
                    binding.started = false
                    binding.renderer?.stop()
                }
            }
        }
        listOf(methodCamera2Close, methodCamera2Destroy).forEach { target ->
            target.hookBefore {
                synchronized(camera2Lock) {
                    camera2Device(thisObject!!, args[0] as Long)?.let { retireCamera2(it) }
                }
            }
        }
    }

    private fun camera2Source(): String =
        if (sourceType == "stream") streamUrl.trim() else VIDEO_PATH.toFile().absolutePath

    // Called under camera2Lock. The host retains ownership of its original Surface.
    private fun retireCamera2(device: Any): Camera2Binding? {
        val binding = camera2Bindings.remove(device) ?: return null
        try {
            if (binding.renderer != null && fieldCamera2Output.field.get(device) === binding.renderer!!.cameraSurface) {
                methodCamera2StopSession.method.invoke(binding.manager, device)
                fieldCamera2Output.field.set(device, binding.original)
            }
        } finally { binding.renderer?.close() }
        return binding
    }

    private fun releaseCamera2() {
        if (methodCamera2Open.isPlaceholder) return
        synchronized(camera2Lock) {
            camera2Bindings.keys.toList().forEach { device ->
                try {
                    val binding = retireCamera2(device) ?: return@forEach
                    if (binding.started) {
                        // Host start can wait for its callback for up to five seconds. Never run
                        // that wait on the settings/UI thread when the feature is switched off.
                        camera2Restore.execute {
                            try {
                                if (binding.renderer?.awaitReleased() == false) {
                                    outgoingStatus = "Camera2 输出队列尚未释放；请重新开启摄像头"
                                    return@execute
                                }
                                val bridge = synchronized(camera2Lock) {
                                    val bridge = binding.bridge.get()
                                    if (!isActive && bridge != null && binding.original.isValid &&
                                        camera2Device(bridge, binding.handle) === device &&
                                        fieldCamera2Output.field.get(device) === binding.original) bridge else null
                                }
                                if (bridge != null) {
                                    // Do not hold camera2Lock during the host's callback wait:
                                    // a concurrent settings change must not block the UI for 5s.
                                    check(methodCamera2Start.method.invoke(bridge, binding.handle) == true) {
                                        "Host did not restart camera"
                                    }
                                }
                            } catch (error: Exception) {
                                if (error is InterruptedException) Thread.currentThread().interrupt()
                                outgoingStatus = "Camera2 恢复未完成；请重新开启摄像头"
                                WeLogger.w(TAG, "Camera2 restore failed: ${error.javaClass.simpleName}")
                            }
                        }
                    }
                } catch (error: Exception) {
                    outgoingStatus = "Camera2 已停止替换；重新开启摄像头以恢复原始画面"
                    WeLogger.w(TAG, "Camera2 release failed: ${error.javaClass.simpleName}")
                }
            }
        }
    }

    private val isVideoPortrait: Boolean
        get() {
            val orientation = streamOrientation
            if (sourceType == "stream") {
                return orientation != "landscape"
            }

            if (orientation == "portrait") return true
            if (orientation == "landscape") return false

            val file = VIDEO_PATH.toFile()
            if (!file.exists()) return false

            val currentKey = "${file.absolutePath}_${file.lastModified()}_${file.length()}"
            if (lastCheckedKey == currentKey) {
                return isVideoPortraitCached
            }

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0

                val realWidth = if (rotation == 90 || rotation == 270) height else width
                val realHeight = if (rotation == 90 || rotation == 270) width else height

                isVideoPortraitCached = realWidth < realHeight
                WeLogger.d(TAG, "video check: width=$width, height=$height, rotation=$rotation -> isPortrait=$isVideoPortraitCached")
            } catch (e: Exception) {
                WeLogger.e(TAG, "failed to parse video orientation metadata", e)
                isVideoPortraitCached = false
            } finally {
                runCatching { retriever.release() }
            }
            lastCheckedKey = currentKey
            return isVideoPortraitCached
        }

    override fun onEnable() {
        methodStartCamera.hookBefore {
            isVoipUiActive = true
            WeLogger.d(TAG, "entered voip ui: MicroMsg.ILinkVoIPCameraHelper")
        }

        methodLaunchVoipPage.hookBefore {
            isVoipUiActive = true
            WeLogger.d(TAG, "entered voip ui: MicroMsg.VoIPMP.Launcher")
        }

        Camera::class.apply {
            java.declaredMethods.filter {
                it.name in setOf("setPreviewCallback", "setPreviewCallbackWithBuffer") &&
                    it.parameterTypes.contentEquals(arrayOf(Camera.PreviewCallback::class.java))
            }.forEach { method -> method.hookBefore {
                val camera = thisObject as Camera
                val original = args[0] as? Camera.PreviewCallback
                if (original == null) { stopFrames(camera); return@hookBefore }
                if (!isVoipUiActive) return@hookBefore
                args[0] = Camera.PreviewCallback { data, owner ->
                    if (data != null && isActive && isVoipUiActive) {
                        try { fillOutgoing(owner, data) } catch (error: Exception) {
                            data.fill(0)
                            outgoingStatus = "外发帧替换失败：${error.javaClass.simpleName}"
                            WeLogger.e(TAG, "Outgoing frame substitution failed", error)
                        }
                    }
                    original.onPreviewFrame(data, owner)
                }
            } }
            java.declaredMethods.filter { it.name in setOf("release", "stopPreview") && it.parameterCount == 0 }
                .forEach { method -> method.hookBefore { stopFrames(thisObject as Camera) } }
            java.declaredMethods.filter { it.name == "setParameters" && it.parameterCount == 1 }
                .forEach { method -> method.hookAfter { stopFrames(thisObject as Camera) } }
            firstMethod { name = "setPreviewTexture" }.hookBefore {
                WeLogger.i(TAG, "Camera::setPreviewTexture is called")

                if (!shouldInterceptCamera) return@hookBefore

                WeLogger.i(TAG, "should intercept Camera::setPreviewTexture, starting virtual video...")

                val targetTexture = args[0] as? SurfaceTexture? ?: return@hookBefore
                if (targetTexture === cachedDummyTexture) return@hookBefore

                args[0] = dummySurfaceTexture
                startVirtualVideo(
                    surface = Surface(targetTexture),
                    ownsSurface = true
                )
                WeLogger.d(TAG, "camera1 preview texture replaced")
            }

            firstMethod {
                name = "getCameraInfo"
                parameters(int, Camera.CameraInfo::class)
            }.hookAfter {
                if (!shouldInterceptCamera) return@hookAfter
                val info = args[1] as? Camera.CameraInfo ?: return@hookAfter

                if (isVideoPortrait) {
                    val isFront = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
                    info.orientation = if (isFront) 90 else 270
                    WeLogger.i(TAG, "portrait video detected: forcing camera orientation to ${info.orientation}")
                } else {
                    info.orientation = 0
                    WeLogger.i(TAG, "landscape video detected: forcing camera orientation to 0")
                }
                info.facing = Camera.CameraInfo.CAMERA_FACING_BACK
                WeLogger.i(TAG, "forcing camera facing to back")
            }
        }

        installCamera2Hooks()
        HostInfo.application.registerActivityLifecycleCallbacks(lifecycle)
    }

    override fun onDisable() {
        releaseCamera2()
        HostInfo.application.unregisterActivityLifecycleCallbacks(lifecycle)
        livePages.clear()
        isVoipUiActive = false
        releasePlayer("disabled")
        releaseCameraSink()
        stopFrames()
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            val scope = rememberCoroutineScope()
            var importing by remember { mutableStateOf(false) }
            var importStatus by remember { mutableStateOf("") }
            var currentType by remember { mutableStateOf(sourceType) }

            // 确保如果当前保存的配置是 auto 却切换到了 stream 模式时，降级显示为 portrait
            var orientationText by remember {
                mutableStateOf(if (currentType == "stream" && streamOrientation == "auto") "portrait" else streamOrientation)
            }
            var fileExists by remember { mutableStateOf(VIDEO_PATH.toFile().exists()) }
            var urlValue by remember { mutableStateOf(streamUrl) }

            AlertDialogContent(
                    title = { Text(stringResource(R.string.voip_virtual_video_title)) },
                    text = {
                        SegmentedColumn(modifier = Modifier.verticalScroll(rememberScrollState()), contentPadding = PaddingValues(0.dp)) {
                            item(key = "outgoing_status") {
                                BaseWidget(title = "外发视频状态", description = outgoingStatus +
                                    "\n本地文件、HTTP(S) 视频文件及 HLS 分片均接入 Camera1/NV21 和 VoIPMP Camera2。HLS 支持 TS/fMP4、直播刷新、AES-128；RTMP未接入。解码失败或视频帧超过10秒未更新时输出黑帧，对端画面待实测。")
                            }
                            item(key = "source") {
                                DropDownMenuWidget(
                                    title = stringResource(R.string.voip_virtual_video_source),
                                    description = null,
                                    value = currentType,
                                    options = listOf(
                                        DropdownOption("file", stringResource(R.string.voip_virtual_video_local_file)),
                                        DropdownOption("stream", stringResource(R.string.voip_virtual_video_stream)),
                                    ),
                                    onValueChange = {
                                        currentType = it
                                        sourceType = it
                                        stopFrames()
                                        restartPlayback()
                                        if (it == "file") {
                                            // 恢复为保存的全局文件方向配置
                                            orientationText = streamOrientation
                                        } else if (orientationText == "auto") {
                                            // 网络流不支持自动，若当前为 auto 则强制修正为 portrait
                                            orientationText = "portrait"
                                            streamOrientation = "portrait"
                                        }
                                    },
                                )
                            }
                            item(key = "select_video", animatedVisibility = currentType == "file") {
                                BaseWidget(
                                    enabled = !importing,
                                    title = stringResource(R.string.voip_virtual_video_select),
                                    description = stringResource(
                                        if (fileExists) {
                                            R.string.voip_virtual_video_ready
                                        } else {
                                            R.string.voip_virtual_video_missing
                                        }
                                    ) + "\n" + stringResource(R.string.voip_virtual_video_path, VIDEO_PATH) + "\n" + importStatus,
                                    onClick = {
                                        TransparentActivity.launch(context) {
                                            val selMediaLauncher = registerForActivityResult(
                                                ActivityResultContracts.PickVisualMedia()
                                            ) { uri ->
                                                finish()
                                                if (uri == null) return@registerForActivityResult

                                                importing = true
                                                importStatus = "正在导入视频…"
                                                scope.launch {
                                                    try {
                                                        withContext(Dispatchers.IO) {
                                                            val target = VIDEO_PATH.toFile()
                                                            check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                                                            val temporary = java.io.File.createTempFile(".video-import-", ".mp4", target.parentFile)
                                                            try {
                                                                context.contentResolver.openInputStream(uri)?.use { input ->
                                                                    temporary.outputStream().use { output ->
                                                                        val buffer = ByteArray(64 * 1024)
                                                                        var total = 0L
                                                                        while (true) {
                                                                            coroutineContext.ensureActive()
                                                                            val count = input.read(buffer)
                                                                            if (count < 0) break
                                                                            total += count
                                                                            require(total <= 512L * 1024 * 1024) { "视频超过 512 MiB" }
                                                                            output.write(buffer, 0, count)
                                                                        }
                                                                        require(total > 0) { "视频为空" }
                                                                    }
                                                                } ?: error("视频文件打开失败")
                                                                val metadata = MediaMetadataRetriever()
                                                                try {
                                                                    metadata.setDataSource(temporary.absolutePath)
                                                                    require((metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0) > 0) {
                                                                        "文件没有视频轨道"
                                                                    }
                                                                } finally { metadata.release() }
                                                                coroutineContext.ensureActive()
                                                                stopFrames()
                                                                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                                                            } finally { temporary.delete() }
                                                        }
                                                        lastCheckedKey = null
                                                        restartPlayback()
                                                        fileExists = true
                                                        importStatus = "视频已导入"
                                                    } catch (error: Exception) {
                                                        if (error is CancellationException) throw error
                                                        importStatus = "导入失败：${error.message}"
                                                    } finally { importing = false }
                                                }
                                            }

                                            selMediaLauncher.launch(
                                                PickVisualMediaRequest(
                                                    ActivityResultContracts.PickVisualMedia.VideoOnly
                                                )
                                            )
                                        }
                                    },
                                )
                            }
                            item(key = "stream_url", animatedVisibility = currentType == "stream") {
                                TextFieldDialogWidget(
                                    title = stringResource(R.string.voip_virtual_video_url),
                                    value = urlValue,
                                    onValueChange = {
                                        urlValue = it
                                        streamUrl = it.trim()
                                        stopFrames()
                                        if (sourceType == "stream") restartPlayback()
                                    },
                                    dialogTitle = stringResource(R.string.voip_virtual_video_url),
                                    confirmLabel = stringResource(R.string.dialog_confirm),
                                    dismissLabel = stringResource(R.string.dialog_cancel),
                                )
                            }
                            item(key = "orientation") {
                                DropDownMenuWidget(
                                    title = stringResource(R.string.voip_virtual_video_orientation),
                                    description = null,
                                    value = orientationText,
                                    options = buildList {
                                        // 网络流不支持自动方向，auto 选项仅在本地文件模式下提供
                                        if (currentType == "file") {
                                            add(DropdownOption("auto", stringResource(R.string.voip_virtual_video_orientation_auto)))
                                        }
                                        add(DropdownOption("portrait", stringResource(R.string.voip_virtual_video_orientation_portrait)))
                                        add(DropdownOption("landscape", stringResource(R.string.voip_virtual_video_orientation_landscape)))
                                    },
                                    onValueChange = {
                                        orientationText = it
                                        streamOrientation = it
                                    },
                                )
                            }
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_close)) }
                    },
            )
        }
    }

    private val shouldInterceptCamera: Boolean
        get() = isActive && isVoipUiActive && (sourceType == "file" && VIDEO_PATH.toFile().exists() || sourceType == "stream" && streamUrl.isNotEmpty())

    @Synchronized
    private fun restartPlayback() {
        synchronized(camera2Lock) {
            camera2Bindings.values.forEach { it.renderer?.changeSource(camera2Source(), sourceType == "stream") }
        }
        val surface = ownedPlaybackSurface ?: return
        releasePlayer("source changed", releaseSurface = false)
        if (!shouldInterceptCamera) return
        startVirtualVideo(surface, ownsSurface = true)
    }

    @Synchronized
    private fun startVirtualVideo(surface: Surface, ownsSurface: Boolean) {
        if (!surface.isValid || !shouldInterceptCamera) {
            if (ownsSurface) runCatching { surface.release() }
            WeLogger.w(TAG, "playback surface is invalid")
            return
        }

        val type = sourceType
        val url = streamUrl
        val file = VIDEO_PATH.toFile()

        if ((type == "file" && !file.exists()) || (type == "stream" && url.isEmpty())) {
            if (ownsSurface) runCatching { surface.release() }
            return
        }

        // Source edits can reuse the same target. Do not invalidate its buffer queue while
        // replacing the player; a failed URL must also remain editable without restarting a call.
        releasePlayer("restart", releaseSurface = ownedPlaybackSurface !== surface)

        val player = MediaPlayer()
        mediaPlayer = player
        ownedPlaybackSurface = if (ownsSurface) surface else null

        runCatching {
            if (type == "file") {
                player.setDataSource(file.absolutePath)
            } else {
                player.setDataSource(url)
            }
            player.setSurface(surface)
            player.isLooping = type == "file"
            player.setVolume(0f, 0f)
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            player.setOnPreparedListener { preparedPlayer ->
                synchronized(VirtualVoipVideo) {
                    if (mediaPlayer !== preparedPlayer) return@setOnPreparedListener
                    if (!shouldInterceptCamera) {
                        releasePlayer("prepared after call ended")
                        return@setOnPreparedListener
                    }
                    runCatching {
                        preparedPlayer.start()
                        WeLogger.d(TAG, "virtual video playback started")
                    }.onFailure {
                        WeLogger.e(TAG, "failed to start virtual video", it)
                        releasePlayer("start failed", releaseSurface = false)
                    }
                }
            }
            player.setOnErrorListener { erroredPlayer, what, extra ->
                WeLogger.w(TAG, "virtual video playback error: what=$what, extra=$extra")
                synchronized(VirtualVoipVideo) {
                    if (mediaPlayer === erroredPlayer) releasePlayer("player error", releaseSurface = false)
                }
                true
            }
            player.prepareAsync()
        }.onFailure {
            // Network URLs can contain signed query credentials; retain only the failure kind.
            WeLogger.w(TAG, "failed to prepare virtual video: ${it.javaClass.simpleName}")
            releasePlayer("prepare failed", releaseSurface = false)
        }
    }

    @Synchronized
    private fun releasePlayer(reason: String, releaseSurface: Boolean = true) {
        WeLogger.d(TAG, "releasing player due to $reason")

        val player = mediaPlayer
        mediaPlayer = null

        if (player != null) {
            runCatching {
                player.setOnPreparedListener(null)
                player.setOnErrorListener(null)
                player.release()
            }.onFailure { WeLogger.w(TAG, "failed to release player after $reason", it) }
        }

        if (releaseSurface) {
            ownedPlaybackSurface?.runCatching { release() }
            ownedPlaybackSurface = null
        }
    }

    @Synchronized
    private fun releaseCameraSink() {
        cachedDummySurface?.runCatching { release() }
        cachedDummySurface = null
        cachedDummyTexture?.runCatching { release() }
        cachedDummyTexture = null
    }

}
