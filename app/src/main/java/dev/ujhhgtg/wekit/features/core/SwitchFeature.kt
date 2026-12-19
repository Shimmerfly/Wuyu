package dev.ujhhgtg.wekit.features.core

import android.content.Context
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.dexkit.DexUpdateCoordinator
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.utils.WeLogger

abstract class SwitchFeature : BaseFeature() {

    /** Optional order override within each concrete settings category. Lower values appear first. */
    open val displayOrder: Int? = null

    /**
     * Default state when the user has never toggled this feature.
     *
     * Public so the settings UI can seed its switches with the same default [startup] uses —
     * otherwise a feature defaulting to on would show as off until first toggled.
     */
    open val defaultEnabled: Boolean = false

    /** Whether the feature should be active at startup, given the cached preference. */
    protected open val shouldEnableOnStartup: Boolean
        get() = _isEnabled

    fun loadPersistedState() {
        _isEnabled = KvStore.getBoolOrDef(technicalId, defaultEnabled)
    }

    final override fun startup() {
        if (shouldEnableOnStartup) enable()
    }

    /** Cached user preference (desired state). Distinct from [isActive], the runtime truth. */
    @Suppress("PropertyName")
    protected var _isEnabled = false

    var isEnabled
        get() = _isEnabled
        set(value) {
            if (_isEnabled == value && (!value || isActive)) return
            _isEnabled = value
            if (value) {
                if (this is IResolveDex &&
                    (FeaturesLoader.needsResolution(this) || DexUpdateCoordinator.isProcessing(this))) {
                    WeLogger.i("SwitchFeature", "saved enable request for $technicalPath; awaiting resolution")
                    DexUpdateCoordinator.requestFeature(this)
                    return
                }
                WeLogger.i("SwitchFeature", "enabling $technicalPath...")
                enable()
                if (!isActive) {
                    // The original enable path reports failures. If an API is still unresolved,
                    // repair it and retry through startup after the batch, even with auto-scan off.
                    FeaturesProvider.ALL_FEATURES.filterIsInstance<IResolveDex>().firstOrNull {
                        it is ApiFeature && (FeaturesLoader.needsResolution(it) || DexUpdateCoordinator.isProcessing(it))
                    }?.let(DexUpdateCoordinator::requestFeature)
                }
            } else {
                WeLogger.i("SwitchFeature", "disabling $technicalPath...")
                disable()
            }
        }

    private var toggleCompletionCallback: Runnable? = null

    open fun onBeforeToggle(newState: Boolean, context: Context): Boolean = true

    fun setToggleCompletionCallback(callback: Runnable) {
        toggleCompletionCallback = callback
    }

    fun applyToggle(newState: Boolean) {
        KvStore.putBool(technicalId, newState)
        isEnabled = newState
        ProcessFeatureSync.notifyToggle(technicalId)
        toggleCompletionCallback?.run()
    }
}
