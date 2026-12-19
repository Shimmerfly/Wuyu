package dev.ujhhgtg.wekit.features.items.scripting_java

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.core.ApiFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.hookAfterDirectly
import dev.ujhhgtg.wekit.utils.hookBeforeDirectly
import me.hd.wauxv.hook.HookHandle
import java.lang.reflect.Executable
import java.lang.reflect.Member
import java.util.function.Consumer
import java.util.function.Function

object JavaHookApi : ApiFeature() {

    override val technicalId = "脚本 Hook 服务"
    override val nameRes = R.string.feature_java_hook_api_name
    override val categoryIds = listOf(FeatureCategoryIds.API)
    override val descriptionRes = R.string.feature_java_hook_api_description

    private const val TAG = "JavaHookApi"

    fun hookBefore(plugin: JavaPlugin, member: Member, consumer: Consumer<HookParam>): HookHandle {
        val unhook = (member as Executable).hookBeforeDirectly {
            synchronized(plugin) {
                if (!plugin.resources.isClosed) runCatching {
                    consumer.accept(this)
                }.onFailure { JavaScriptingHook.reportError(plugin.name, it); WeLogger.e(TAG, "${plugin.name}: hookBefore failed", it) }
            }
        }
        val handle = HookHandle(unhook)
        plugin.resources.track(handle) { unhook.unhook() }
        return handle
    }

    fun hookAfter(plugin: JavaPlugin, member: Member, consumer: Consumer<HookParam>): HookHandle {
        val unhook = (member as Executable).hookAfterDirectly {
            synchronized(plugin) {
                if (!plugin.resources.isClosed) runCatching {
                    consumer.accept(this)
                }.onFailure { JavaScriptingHook.reportError(plugin.name, it); WeLogger.e(TAG, "${plugin.name}: hookAfter failed", it) }
            }
        }
        val handle = HookHandle(unhook)
        plugin.resources.track(handle) { unhook.unhook() }
        return handle
    }

    fun hookReplace(plugin: JavaPlugin, member: Member, function: Function<HookParam, Any?>): HookHandle {
        val unhook = (member as Executable).hookBeforeDirectly {
            synchronized(plugin) {
                if (!plugin.resources.isClosed) runCatching {
                    result = function.apply(this)
                }.onFailure { JavaScriptingHook.reportError(plugin.name, it); WeLogger.e(TAG, "${plugin.name}: hookReplace failed", it) }
            }
        }
        val handle = HookHandle(unhook)
        plugin.resources.track(handle) { unhook.unhook() }
        return handle
    }

    fun unhook(plugin: JavaPlugin, handle: HookHandle) = plugin.resources.release(handle)
}
