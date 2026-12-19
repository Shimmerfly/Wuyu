package dev.ujhhgtg.wekit.ui.content

import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.cache.DexCacheManager
import dev.ujhhgtg.wekit.dexkit.resolution.DexHostMetadata
import dev.ujhhgtg.wekit.dexkit.resolution.DexResolutionEvent
import dev.ujhhgtg.wekit.dexkit.resolution.resolveDexBatch
import dev.ujhhgtg.wekit.features.core.BaseFeature
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.reflection.withWuyuDexSuspending
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.measureTimedValue

sealed interface LocalDexProgress {
    val displayName: String

    data class Start(override val displayName: String) : LocalDexProgress
    data class Complete(override val displayName: String) : LocalDexProgress
    data class Failed(
        override val displayName: String,
        val error: Exception,
    ) : LocalDexProgress
}

data class LocalDexFailure(
    val displayName: String,
    val error: Exception,
)

data class LocalDexResolutionResult(
    val failures: List<LocalDexFailure>,
)

object LocalDexResolver {
    private const val TAG = "LocalDexResolver"
    // Keep only one query working set alive in the host process.
    private const val WORKER_COUNT = 1
    private val resolutionMutex = Mutex()

    suspend fun resolve(
        items: List<IResolveDex>,
        onProgress: suspend (LocalDexProgress) -> Unit,
    ): LocalDexResolutionResult = resolutionMutex.withLock {
        withContext(Dispatchers.IO) {
            val roots = items.distinct()
            val (result, elapsed) = measureTimedValue {
                val failures = mutableMapOf<IResolveDex, LocalDexFailure>()
                if (roots.isNotEmpty()) withWuyuDexSuspending { dexKit ->
                    resolveDexBatch(roots, dexKit, DexHostMetadata.currentAndroidHost(), WORKER_COUNT) { event ->
                        val item = event.item
                        val displayName = (item as BaseFeature).technicalPath
                        when (event) {
                            is DexResolutionEvent.Start -> onProgress(LocalDexProgress.Start(displayName))
                            is DexResolutionEvent.Finished -> {
                                currentCoroutineContext().ensureActive()
                                val error = event.error ?: try {
                                    // Metadata matches alone do not prove that the host loader can
                                    // link the selected members. Detached probes also preserve the
                                    // live delegates' pending state until the entire batch finishes.
                                    DexCacheManager.validateDescriptors(item, DexCacheManager.descriptorsForSave(item))
                                    DexCacheManager.saveItemCache(item)
                                    null
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    error
                                } catch (error: LinkageError) {
                                    IllegalStateException("Wuyu自研解析成员校验失败：$displayName (${error.javaClass.simpleName})", error)
                                }
                                if (error == null) {
                                    onProgress(LocalDexProgress.Complete(displayName))
                                } else {
                                    WeLogger.e(TAG, "failed to resolve, validate or save: $displayName", error)
                                    failures[item] = LocalDexFailure(displayName, error)
                                    onProgress(LocalDexProgress.Failed(displayName, error))
                                }
                            }
                        }
                    }
                }
                LocalDexResolutionResult(roots.mapNotNull(failures::get))
            }
            WeLogger.i(TAG, "resolving all local Dex items took $elapsed " +
                "(workers=${minOf(WORKER_COUNT, roots.size)}, items=${roots.size}, failures=${result.failures.size})")
            result
        }
    }
}
