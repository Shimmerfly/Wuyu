package dev.ujhhgtg.wekit.features.core

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.constants.Preferences
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.DexUpdateCoordinator
import dev.ujhhgtg.wekit.dexkit.cache.DexCacheManager
import dev.ujhhgtg.wekit.features.items.beautify.BeautifyConversationList
import dev.ujhhgtg.wekit.features.items.chat.ConversationGrouping
import dev.ujhhgtg.wekit.features.items.system.SafeMode
import dev.ujhhgtg.wekit.i18n.LocaleResourceMode
import dev.ujhhgtg.wekit.i18n.LocalizedContextFactory
import dev.ujhhgtg.wekit.i18n.WeKitLocaleController
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.TargetProcesses
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.measureTime

object FeaturesLoader {

    private const val TAG = "FeaturesLoader"
    private val unavailableDexItems = ConcurrentHashMap.newKeySet<IResolveDex>()

    // Activation errors are recorded by BaseFeature. Preference reads and startup policy
    // run before enable(), so isolate those failures as well, without resetting a user's data.
    private val failedPreferences = ConcurrentHashMap.newKeySet<SwitchFeature>()
    private val startupFailures = ConcurrentHashMap<BaseFeature, Throwable>()
    fun startupFailure(feature: BaseFeature): Throwable? = startupFailures[feature]

    private fun prepare(feature: BaseFeature, action: () -> Unit): Boolean {
        try {
            action()
            startupFailures.remove(feature)
            return true
        } catch (error: Throwable) {
            if (error !is Exception && error !is LinkageError) throw error
            startupFailures[feature] = error
            WeLogger.e(TAG, "could not start ${feature.technicalPath}", error)
            return false
        }
    }

    private fun startReady(feature: BaseFeature) {
        if (feature.isActive || TargetProcesses.currentType !in feature.targetProcesses) return
        if (feature is IResolveDex &&
            (needsResolution(feature) || DexUpdateCoordinator.isProcessing(feature))) return
        prepare(feature) {
            if (feature is SwitchFeature && feature in failedPreferences) {
                feature.loadPersistedState()
                failedPreferences.remove(feature)
            }
            feature.startup()
        }
    }

    fun needsResolution(item: IResolveDex): Boolean = item in unavailableDexItems ||
        item.dexDelegates.any { it.getDescriptorString().isNullOrBlank() }

    fun markResolutionPending(items: Collection<IResolveDex>) {
        unavailableDexItems.addAll(items)
        items.forEach { item -> item.dexDelegates.forEach { it.runtimeReady = false } }
    }

    fun markResolutionReady(items: Collection<IResolveDex>) {
        unavailableDexItems.removeAll(items.toSet())
        items.forEach { item -> item.dexDelegates.forEach { it.runtimeReady = true } }
    }

    /** Reuse each feature's original startup policy, with APIs first in the generated registry. */
    fun resumeConfiguredFeatures() {
        val safeMode = SafeMode.isEnabled
        FeaturesProvider.ALL_FEATURES.forEach { feature ->
            if (!safeMode || feature is ApiFeature) startReady(feature)
        }
    }

    fun loadFeatures() {
        WeLogger.routineLogsEnabled = Preferences.routineLogs || Preferences.verboseLog
        val allFeatures = FeaturesProvider.ALL_FEATURES
        allFeatures.filterIsInstance<SwitchFeature>().forEach { feature ->
            if (!prepare(feature, feature::loadPersistedState)) failedPreferences += feature
        }
        if (TargetProcesses.isInMain) {
            // Migrate even when grouping is disabled or its Dex cache needs rebuilding. Reading
            // legacy style later could mistake a new beauty toggle for the user's pre-upgrade choice.
            if (ConversationGrouping !in failedPreferences && BeautifyConversationList !in failedPreferences) {
                prepare(ConversationGrouping) {
                    ConversationGrouping.migrateTabStyle(BeautifyConversationList.isLayoutBeautificationEnabled)
                }
            }
        }

        val safeMode = SafeMode.isEnabled
        val featuresToStart = if (safeMode) {
            allFeatures.filterIsInstance<ApiFeature>()
        } else {
            allFeatures
        }
        if (safeMode) {
            WeLogger.i(
                TAG,
                "safe mode active: loading only ${featuresToStart.size} ApiFeature(s), " +
                    "skipping ${allFeatures.size - featuresToStart.size} feature(s)",
            )
        }
        val allDexItems = featuresToStart.filterIsInstance<IResolveDex>()

        val outdatedItems = DexCacheManager.getOutdatedItems(allDexItems)
        val validItems = allDexItems - outdatedItems.toSet()

        if (outdatedItems.isNotEmpty())
            WeLogger.i(TAG, "found ${validItems.size} valid items, ${outdatedItems.size} outdated items")

        // Load what we can from cache. Items with *some* missing keys are still partially loaded —
        // their valid delegates work immediately; only the item itself is queued for re-resolution.
        val cacheFailedItems = loadDescriptorsFromCache(validItems)
        val allBrokenItems = (outdatedItems + cacheFailedItems).distinct()
        markResolutionPending(allBrokenItems)

        if (TargetProcesses.isInMain) {
            DexUpdateCoordinator.protectLoadedItems(allDexItems - allBrokenItems.toSet())
        }

        if (allBrokenItems.isNotEmpty())
            handleBrokenItems(allBrokenItems)

        val elapsed = measureTime {
            featuresToStart.forEach { feature ->
                val isBroken = feature is IResolveDex && allBrokenItems.contains(feature)

                if (isBroken) {
                    WeLogger.w(TAG, "skipping ${feature.technicalId} — incomplete cache, awaiting re-resolution")
                    return@forEach
                }

                startReady(feature)
            }
        }
        WeLogger.i(TAG, "loading all features took $elapsed")

        if (TargetProcesses.isInMain && Preferences.showStartupToast) {
            val context = LocalizedContextFactory.create(
                HostInfo.application,
                WeKitLocaleController.resolvedLocale,
                LocaleResourceMode.InjectedHost,
            )
            showToast(context, context.getString(R.string.noncompose_features_loaded))
        }
    }

    // ---------------------------------------------------------------------------

    /**
     * 逐委托从缓存恢复状态。
     *
     * - 某个委托的 key 缺失 → 其他委托不受影响，仍正常加载。
     * - 有任意 key 缺失的 item 加入返回列表，等待 DexKit 重新扫描。
     * - 缓存文件整体读取失败 → 删除损坏文件，整个 item 加入返回列表。
     */
    private fun loadDescriptorsFromCache(items: List<IResolveDex>): List<IResolveDex> {
        val failedItems = mutableListOf<IResolveDex>()

        for (item in items) {
            val path = (item as BaseFeature).technicalPath
            try {
                val cache = DexCacheManager.loadItemCache(item)
                if (cache == null) {
                    WeLogger.w(TAG, "cache missing for $path")
                    failedItems += item
                    continue
                }

                // Nonempty descriptors can still name removed members or unclassified sentinels.
                // Validate detached probes before mutating feature delegates or protecting a root.
                DexCacheManager.validateDescriptors(item, cache, rememberExpected = true)
                val missingKeys = item.loadFromCache(cache)
                if (missingKeys.isNotEmpty()) {
                    val total = item.dexDelegates.size
                    val loaded = total - missingKeys.size
                    WeLogger.w(TAG, "$path: loaded $loaded/$total delegates from cache, missing: $missingKeys")
                    failedItems += item
                    // 已命中的委托此时已经可用；hook 仍然跳过（见 loadFeatures），
                    // 解析批次完成后复用 startup()，按当前保存的开关状态启用。
                }
            } catch (e: Exception) {
                WeLogger.e(TAG, "cache load failed for $path", e)
                runCatching { DexCacheManager.deleteCache((item as BaseFeature).technicalId) }
                failedItems += item
            } catch (e: LinkageError) {
                WeLogger.e(TAG, "cache linkage failed for $path", e)
                runCatching { DexCacheManager.deleteCache((item as BaseFeature).technicalId) }
                failedItems += item
            }
        }

        return failedItems
    }

    private fun handleBrokenItems(brokenItems: List<IResolveDex>) {
        DexUpdateCoordinator.scheduleAutomatic(brokenItems)
    }
}
