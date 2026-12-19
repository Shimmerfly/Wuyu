package dev.ujhhgtg.wekit.utils.reflection

import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.wuyudex.result.ClassData
import dev.ujhhgtg.wekit.wuyudex.result.MethodData
import kotlin.time.Duration.Companion.seconds

inline val MethodData.asMethod get() = getMethodInstance(ClassLoaders.HOST)

inline val ClassData.asClass get() = getInstance(ClassLoaders.HOST)

inline val MethodData.asConstructor get() = getConstructorInstance(ClassLoaders.HOST)

/** Last actual parser inputs, retained for a user-requested local diagnostic export. */
data class WuyuDexInputSnapshot(
    val paths: List<String> = emptyList(),
    val skipped: List<String> = emptyList(),
    val dexCount: Int? = null,
    val sources: List<String> = emptyList(),
    val policy: String? = null,
    val fingerprint: String? = null,
)

object WuyuDexInputDiagnostics {
    @Volatile var snapshot = WuyuDexInputSnapshot()
}

private object WuyuDexHolder {

    private const val TAG = "WuyuDexHolder"
    private val IDLE_TIMEOUT = 2.seconds

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private var bridge: WuyuDexBridge? = null
    private var activeLeaseCount = 0
    private var idleCloseJob: Job? = null
    private var idleCloseGeneration = 0L

    fun acquire(): WuyuDexBridge = synchronized(lock) {
        cancelIdleCloseLocked()

        val current = bridge
        val acquired = if (current?.isValid == true) {
            current
        } else {
            val inputs = HostDexInputs.current()
            WuyuDexBridge.create(inputs.paths, java.io.File(dev.ujhhgtg.wekit.utils.HostInfo.application.cacheDir, "wuyu-parser")).also {
                WuyuDexInputDiagnostics.snapshot = WuyuDexInputDiagnostics.snapshot.copy(dexCount = it.getDexNum())
                bridge = it
            }
        }

        activeLeaseCount++
        acquired
    }

    fun release() = synchronized(lock) {
        check(activeLeaseCount > 0) { "WuyuDex lease released without a matching acquire" }

        activeLeaseCount--
        if (activeLeaseCount == 0) {
            scheduleIdleCloseLocked()
        }
    }

    private fun cancelIdleCloseLocked() {
        idleCloseGeneration++
        idleCloseJob?.cancel()
        idleCloseJob = null
    }

    private fun scheduleIdleCloseLocked() {
        check(idleCloseJob == null)
        val generation = ++idleCloseGeneration

        idleCloseJob = scope.launch {
            delay(IDLE_TIMEOUT)
            synchronized(lock) {
                if (generation != idleCloseGeneration || activeLeaseCount != 0) {
                    return@synchronized
                }

                val idleBridge = bridge
                bridge = null
                idleCloseJob = null

                if (idleBridge != null) {
                    WeLogger.d(TAG, "idle timeout reached, closing WuyuDex")
                    idleBridge.close()
                }
            }
        }
    }
}

/**
 * Keeps the shared bridge valid for the entire [block]. WuyuDex result objects must be consumed
 * inside the block because some of them retain the bridge for follow-up queries.
 */
fun <T> withWuyuDex(block: (WuyuDexBridge) -> T): T {
    val dexKit = try { WuyuDexHolder.acquire() } catch (error: OutOfMemoryError) {
        throw IllegalStateException("Wuyu自研解析内存不足，请关闭其他功能后重启微信再试", error)
    } catch (error: LinkageError) {
        throw IllegalStateException("Wuyu自研解析运行环境不兼容：${error.javaClass.simpleName}", error)
    }
    return try {
        block(dexKit)
    } catch (error: OutOfMemoryError) {
        throw IllegalStateException("Wuyu自研解析查询内存不足，本次解析已终止", error)
    } catch (error: LinkageError) {
        throw IllegalStateException("Wuyu自研解析运行环境不兼容：${error.javaClass.simpleName}", error)
    } finally {
        WuyuDexHolder.release()
    }
}

/** Suspending counterpart of [withWuyuDex]. The lease remains active across suspension points. */
suspend fun <T> withWuyuDexSuspending(block: suspend (WuyuDexBridge) -> T): T {
    val dexKit = try { WuyuDexHolder.acquire() } catch (error: OutOfMemoryError) {
        throw IllegalStateException("Wuyu自研解析内存不足，请关闭其他功能后重启微信再试", error)
    } catch (error: LinkageError) {
        throw IllegalStateException("Wuyu自研解析运行环境不兼容：${error.javaClass.simpleName}", error)
    }
    return try {
        block(dexKit)
    } catch (error: OutOfMemoryError) {
        throw IllegalStateException("Wuyu自研解析查询内存不足，本次解析已终止", error)
    } catch (error: LinkageError) {
        throw IllegalStateException("Wuyu自研解析运行环境不兼容：${error.javaClass.simpleName}", error)
    } finally {
        WuyuDexHolder.release()
    }
}
