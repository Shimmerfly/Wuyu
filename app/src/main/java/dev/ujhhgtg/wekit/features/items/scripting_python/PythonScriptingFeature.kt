package dev.ujhhgtg.wekit.features.items.scripting_python

import android.content.Intent
import androidx.activity.ComponentActivity
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.scripting_python.PythonScriptsSettingsActivity
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.scripting_python.plugin.PythonPluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import dev.ujhhgtg.wekit.utils.WeLogger

object PythonScriptingFeature : ClickableFeature() {
    override val technicalId = "Python 插件引擎"
    override val nameRes = R.string.feature_python_scripting_name
    override val descriptionRes = R.string.feature_python_scripting_description
    override val categoryIds = listOf(FeatureCategoryIds.SCRIPTING_PYTHON)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycle = Mutex()
    private val generation = AtomicLong()

    override fun onEnable() {
        val requested = generation.incrementAndGet()
        scope.launch {
            lifecycle.withLock {
                if (requested != generation.get() || !isActive) return@withLock
                runCatching {
                    PythonPluginManager.discover()
                    PythonPluginManager.activateDesired()
                }.onFailure { WeLogger.e("PythonScriptingFeature", "script startup failed", it) }
            }
        }
    }

    override fun onDisable() {
        val requested = generation.incrementAndGet()
        scope.launch {
            lifecycle.withLock {
                if (requested == generation.get() && !isActive) PythonPluginManager.deactivateAll()
            }
        }
    }

    override fun onClick(context: ComponentActivity) {
        context.startActivity(Intent(context, PythonScriptsSettingsActivity::class.java))
    }
}
