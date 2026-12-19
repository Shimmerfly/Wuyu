package dev.ujhhgtg.wekit.features.items.system

import androidx.annotation.Keep
import dev.ujhhgtg.wekit.loader.utils.NativeLoader
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Same JNI library and immutable profile in standard, legacy and Zygisk modes. */
@Keep
object EnvironmentNativeBridge {
    @Volatile private var loaded = false
    @Volatile private var requests: Channel<Unit>? = null
    @Volatile private var lastError: String? = null
    private var scope: CoroutineScope? = null

    @Synchronized
    fun start() {
        if (!loaded) {
            System.load(NativeLoader.environmentLibrary().absolutePath)
            loaded = true
        }
        val info = HostInfo.appInfo
        val prefixes = buildList {
            info.nativeLibraryDir?.let(::add)
            add(info.dataDir)
            add(info.sourceDir + "!")
            info.splitSourceDirs?.forEach { add(it + "!") }
        }.distinct().toTypedArray()
        nativeStart(prefixes, EnvironmentProfile.rootPaths.toTypedArray(),
            EnvironmentProfile.properties.keys.toTypedArray(), EnvironmentProfile.properties.values.toTypedArray())
        lastError = null
        requests?.close()
        scope?.cancel()
        val queue = Channel<Unit>(Channel.CONFLATED)
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        requests = queue
        scope = worker
        worker.launch {
            for (request in queue) {
                if (requests !== queue) break
                try {
                    nativeRefresh()
                } catch (error: Exception) {
                    lastError = "原生导入表刷新失败：${error.javaClass.simpleName}"
                    WeLogger.e("EnvironmentNative", "Native import refresh failed", error)
                }
            }
        }
    }

    fun libraryLoaded() { requests?.trySend(Unit) }

    @Synchronized
    fun stop() {
        requests?.close()
        requests = null
        scope?.cancel()
        scope = null
        if (loaded) nativeDisable()
    }

    fun diagnosticSummary(): String {
        if (!loaded) return "原生读取：未加载（默认关闭）"
        val state = nativeStats()
        return "原生读取：${if (state[0] != 0L) "已启用" else "已关闭"}，导入槽=${state[1]}，" +
            "已有其他拦截=${state[2]}，错误=${state[3]}\n属性命中=${state[4]}，文件命中=${state[5]}" +
            (lastError?.let { "\n$it" } ?: "")
    }

    @JvmStatic private external fun nativeStart(prefixes: Array<String>, roots: Array<String>,
                                              keys: Array<String>, values: Array<String>)
    @JvmStatic private external fun nativeRefresh()
    @JvmStatic private external fun nativeDisable()
    @JvmStatic private external fun nativeStats(): LongArray
}
