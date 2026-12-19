package dev.ujhhgtg.wekit.dexkit

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.os.Bundle
import androidx.compose.runtime.DisposableEffect
import com.tencent.mm.ui.LauncherUI
import dev.ujhhgtg.wekit.activity.settings.SettingsActivity
import dev.ujhhgtg.wekit.constants.Preferences
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.cache.DexCacheManager
import dev.ujhhgtg.wekit.features.core.BaseFeature
import dev.ujhhgtg.wekit.features.core.FeaturesLoader
import dev.ujhhgtg.wekit.features.core.FeaturesProvider
import dev.ujhhgtg.wekit.ui.content.DexResolver
import dev.ujhhgtg.wekit.ui.content.LocalDexFailure
import dev.ujhhgtg.wekit.ui.content.LocalDexProgress
import dev.ujhhgtg.wekit.ui.content.LocalDexResolver
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.TargetProcesses
import dev.ujhhgtg.wekit.utils.WeLogger
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DexUpdatePhase { Checking, ResolvingLocal, Done, Error }

data class DexUpdateState(
    val phase: DexUpdatePhase = DexUpdatePhase.Done,
    val total: Int = 0,
    val completed: Int = 0,
    val current: LocalDexProgress? = null,
    val failures: List<LocalDexFailure> = emptyList(),
    val error: String? = null,
    val updatedCount: Int = 0,
) {
    val isBusy: Boolean
        get() = phase == DexUpdatePhase.Checking ||
            phase == DexUpdatePhase.ResolvingLocal
}

/** One task per host process; windows observe it and never own its coroutine lifetime. */
object DexUpdateCoordinator {
    private const val TAG = "DexUpdateCoordinator"
    private val installed = AtomicBoolean()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(DexUpdateState())
    val state = mutableState.asStateFlow()

    private val pending = linkedSetOf<IResolveDex>()
    private val protectedItems = linkedSetOf<IResolveDex>()
    private val failedItems = linkedMapOf<IResolveDex, LocalDexFailure>()
    private val consumedRequests = linkedSetOf<String>()
    private val processingItems = ConcurrentHashMap.newKeySet<IResolveDex>()
    private var manualCheckPending = false
    private var running = false
    private var wantsDialog = false
    private var repairedSinceStartup = 0
    private var foreground = WeakReference<Activity>(null)
    private var presentedActivity = WeakReference<Activity>(null)
    private var presentedDialog = WeakReference<Dialog>(null)

    fun install(application: Application) {
        if (!TargetProcesses.isInMain || !installed.compareAndSet(false, true)) return
        // Remove 1.3.1's interruption latch. An interrupted run must be retryable next launch.
        KvStore.remove("wuyu_parser_inflight")
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity !is LauncherUI && activity !is SettingsActivity) return
                foreground = WeakReference(activity)
                continueWhenVisible()
            }

            override fun onActivityStopped(activity: Activity) = detach(activity)
            override fun onActivityDestroyed(activity: Activity) = detach(activity)
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    /** These descriptors may already be used by hooks or by another feature's dependencies. */
    fun protectLoadedItems(items: List<IResolveDex>) {
        if (!TargetProcesses.isInMain) return
        scope.launch { protectedItems += items }
    }

    fun scheduleAutomatic(items: List<IResolveDex>) {
        if (!TargetProcesses.isInMain || Preferences.noDexResolve || items.isEmpty()) return
        install(HostInfo.application)
        scope.launch {
            pending += items
            wantsDialog = true
            continueWhenVisible()
        }
    }

    fun isProcessing(item: IResolveDex): Boolean = item in processingItems

    /** The toggle has already persisted its desired state; join a running repair if needed. */
    fun requestFeature(item: IResolveDex) {
        if (!TargetProcesses.isInMain) return
        install(HostInfo.application)
        scope.launch {
            // Include unresolved dependencies even if automatic resolution was disabled.
            pending += FeaturesProvider.ALL_FEATURES.filterIsInstance<IResolveDex>()
                .filter { FeaturesLoader.needsResolution(it) && !isProcessing(it) }
            if (!isProcessing(item)) pending += item
            wantsDialog = true
            continueWhenVisible()
        }
    }

    /** Explicit requests override noDexResolve; repeating an in-flight request joins its task. */
    fun requestManual(activity: Activity, requestId: String? = null) {
        if (!TargetProcesses.isInMain) return
        install(HostInfo.application)
        scope.launch {
            if (requestId != null && !consumedRequests.add(requestId)) return@launch
            if (consumedRequests.size > 128) consumedRequests.remove(consumedRequests.first())
            if (!running) failedItems.clear()
            manualCheckPending = true
            wantsDialog = true
            // A settings-row click already has a window. Cold LauncherUI requests wait for resume.
            if (activity.window.decorView.isAttachedToWindow) foreground = WeakReference(activity)
            continueWhenVisible()
        }
    }

    fun retryFailed() {
        if (running) return
        if (failedItems.isEmpty()) manualCheckPending = true else pending += failedItems.keys
        failedItems.clear()
        wantsDialog = true
        continueWhenVisible()
    }

    private fun continueWhenVisible() {
        val activity = foreground.get() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        if (!running && (pending.isNotEmpty() || manualCheckPending)) {
            running = true
            mutableState.value = DexUpdateState(
                phase = DexUpdatePhase.Checking,
            )
            scope.launch { runTask() }
        }
        if (wantsDialog) present(activity)
    }

    private suspend fun runTask() {
        val taskRepairedBefore = repairedSinceStartup
        val inspected = linkedSetOf<IResolveDex>()
        try {
            do {
                val requested = pending.toList()
                pending.clear()
                val inspectAll = manualCheckPending
                manualCheckPending = false
                // Automatic and explicit repairs must both resolve against the current
                // process's installed generation; never repair from the original APK alone.
                withContext(Dispatchers.IO) {
                    dev.ujhhgtg.wekit.utils.reflection.HostDexInputs.refresh()
                }
                mutableState.value = mutableState.value.copy(
                    phase = DexUpdatePhase.Checking, total = 0, completed = 0, current = null,
                )
                val candidates = (if (inspectAll) FeaturesProvider.ALL_FEATURES.filterIsInstance<IResolveDex>()
                    else requested).filterNot { it in inspected }
                inspected += candidates
                val protection = protectedItems + candidates.filter { (it as BaseFeature).isActive }
                // Reserve inactive candidates on the main thread before checking files on IO.
                // A toggle must not install hooks while that root's delegates can be reset.
                val reserved = candidates.filterNot { it in protection }
                processingItems.addAll(reserved)
                reserved.forEach { item -> item.dexDelegates.forEach { it.runtimeReady = false } }
                try {
                    val selection = withContext(Dispatchers.IO) { selectRoots(candidates, protection) }
                    repairedSinceStartup += selection.restored
                    failedItems.putAll(selection.failures)
                    if (selection.roots.isNotEmpty()) resolve(selection.roots)
                } finally {
                    processingItems.removeAll(reserved.toSet())
                    reserved.forEach { item ->
                        val ready = !FeaturesLoader.needsResolution(item)
                        item.dexDelegates.forEach { it.runtimeReady = ready }
                    }
                    FeaturesLoader.resumeConfiguredFeatures()
                }
            } while (pending.isNotEmpty() || manualCheckPending)
            mutableState.value = mutableState.value.copy(
                phase = DexUpdatePhase.Done,
                failures = failedItems.values.toList(),
                updatedCount = repairedSinceStartup - taskRepairedBefore,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WeLogger.e(TAG, "Dex update failed", error)
            mutableState.value = mutableState.value.copy(
                phase = DexUpdatePhase.Error,
                error = error.message.orEmpty(),
                failures = failedItems.values.toList(),
            )
        } finally {
            running = false
        }
    }

    private data class Selection(
        val roots: List<IResolveDex>,
        val restored: Int,
        val failures: Map<IResolveDex, LocalDexFailure>,
    )

    private fun selectRoots(candidates: List<IResolveDex>, protection: Set<IResolveDex>): Selection {
        val roots = mutableListOf<IResolveDex>()
        val failures = linkedMapOf<IResolveDex, LocalDexFailure>()
        var restored = 0
        candidates.forEach { item ->
            if (!FeaturesLoader.needsResolution(item) && cacheUsable(item)) return@forEach
            val feature = item as BaseFeature
            if (item !in protection && !feature.isActive) {
                roots += item
                return@forEach
            }
            // Hooks and dependencies keep their live delegates. Repair persisted data from a
            // validated live snapshot; new resolution of a live root waits for a cold start.
            try {
                DexCacheManager.validateDescriptors(item, DexCacheManager.descriptorsForSave(item))
                DexCacheManager.saveItemCache(item)
                restored++
            } catch (error: Exception) {
                runCatching { DexCacheManager.deleteCache(feature.technicalId) }
                    .onFailure { WeLogger.e(TAG, "failed to invalidate ${feature.technicalPath}", it) }
                failures[item] = LocalDexFailure(feature.technicalPath, IllegalStateException(
                    "运行中功能的 Dex 状态异常，请重启微信后更新", error,
                ))
            }
        }
        return Selection(roots, restored, failures)
    }

    private suspend fun resolve(roots: List<IResolveDex>) {
        mutableState.value = mutableState.value.copy(
            phase = DexUpdatePhase.ResolvingLocal, total = roots.size, completed = 0, current = null,
        )
        val completed = linkedSetOf<String>()
        val ready = linkedSetOf<IResolveDex>()
        val byName = roots.associateBy { (it as BaseFeature).technicalPath }
        FeaturesLoader.markResolutionPending(roots)
        try {
            LocalDexResolver.resolve(roots) { progress ->
                withContext(Dispatchers.Main.immediate) {
                    if (progress is LocalDexProgress.Complete || progress is LocalDexProgress.Failed) {
                        val item = byName.getValue(progress.displayName)
                        if (completed.add(progress.displayName)) {
                            if (progress is LocalDexProgress.Complete) {
                                repairedSinceStartup++
                                ready += item
                                failedItems.remove(item)
                            } else if (progress is LocalDexProgress.Failed) {
                                failedItems[item] = LocalDexFailure(progress.displayName, progress.error)
                            }
                        }
                    }
                    mutableState.value = mutableState.value.copy(
                        current = progress, completed = completed.size, failures = failedItems.values.toList(),
                    )
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WeLogger.e(TAG, "local resolution failed", error)
            // Keep every unfinished root retryable, including bridge initialization failures.
            roots.forEach { item ->
                val path = (item as BaseFeature).technicalPath
                if (path !in completed) failedItems[item] = LocalDexFailure(path, error)
            }
            throw error
        } finally {
            // Publish only completed roots, after the resolver has stopped mutating delegates.
            FeaturesLoader.markResolutionReady(ready)
            protectedItems += ready
        }
    }

    /** Validate detached delegates so checking a cache never mutates a running feature. */
    private fun cacheUsable(item: IResolveDex): Boolean {
        return try {
            if (!DexCacheManager.isItemCacheValid(item)) return false
            val cache = DexCacheManager.loadItemCache(item) ?: return false
            DexCacheManager.validateDescriptors(item, cache)
            true
        } catch (error: Exception) {
            WeLogger.w(TAG, "invalid cache for ${(item as BaseFeature).technicalPath}: ${error.message}")
            false
        } catch (error: LinkageError) {
            WeLogger.w(TAG, "invalid cache linkage for ${(item as BaseFeature).technicalPath}: ${error.message}")
            false
        }
    }

    private fun present(activity: Activity) {
        if (presentedActivity.get() === activity) return
        presentedDialog.get()?.dismiss()
        presentedActivity = WeakReference(activity)
        showComposeDialog(activity, directlyDismissable = false) {
            DisposableEffect(dialog) {
                presentedDialog = WeakReference(dialog)
                onDispose {
                    if (presentedDialog.get() === dialog) presentedDialog.clear()
                }
            }
            DexResolver(context, dismiss = {
                wantsDialog = false
                presentedActivity.clear()
                onDismiss()
            })
        }
    }

    private fun detach(activity: Activity) {
        if (foreground.get() === activity) foreground.clear()
        if (presentedActivity.get() === activity) {
            presentedDialog.get()?.dismiss()
            presentedDialog.clear()
            presentedActivity.clear()
        }
    }
}
