package dev.ujhhgtg.wekit.features.items.system

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.dexkit.DexUpdateCoordinator
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.core.FeaturesLoader
import dev.ujhhgtg.wekit.features.items.moments.DisableMomentsFolding
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.DropDownMenuWidget
import dev.ujhhgtg.wekit.ui.content.m3.DropdownOption
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import java.util.concurrent.ConcurrentHashMap

object NativeExperimentSettings : ClickableFeature(), IResolveDex {
    override val technicalId = "微信原生实验预设"
    override val nameRes = R.string.wuyu145_native_experiments_name
    override val descriptionRes = R.string.wuyu145_native_experiments_desc
    override val categoryIds = listOf(FeatureCategoryIds.SYSTEM_PRIVACY)
    override val alwaysEnabled = true
    override val noSwitchWidget = true

    private val normalRead by dexMethod()
    private val multiRead by dexMethod()
    private val seen = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var values: Map<String, String> = emptyMap()
    private fun pref(key: String) = "wuyu145/native-experiments/$key"

    override fun resolveDex(dexKit: WuyuDexBridge) {
        normalRead.setDescriptor(NativeExperimentReads.normal(dexKit))
        multiRead.setDescriptor(NativeExperimentReads.multi(dexKit))
    }

    override fun onEnable() {
        val code = HostInfo.versionCode
        values = NativeExperimentPresets.entries.mapNotNull { entry ->
            NativeExperimentPresets.overrideFor(code, entry.key, KvStore.getString(pref(entry.key)))
                ?.let { entry.key to it }
        }.toMap()
        listOf(normalRead, multiRead).forEach { read ->
            read.hookBefore {
                val key = args[0] as? String ?: return@hookBefore
                // The timeline's integer getter reads this named string before parsing it.
                if (key == "clicfg_sns_ws_un_fold_total_switch" && DisableMomentsFolding.requestUnfoldedFeed) {
                    result = "1"
                    return@hookBefore
                }
                val value = values[key] ?: return@hookBefore
                seen.add(key)
                result = value
            }
        }
    }

    override fun onDisable() {
        values = emptyMap()
        seen.clear()
    }

    override fun onClick(context: ComponentActivity) {
        val code = HostInfo.versionCode
        if (NativeExperimentPresets.entries.any { it.supports(code) } && !isActive) {
            if (FeaturesLoader.needsResolution(this)) DexUpdateCoordinator.requestFeature(this)
            else enable()
        }
        val ready = isActive
        val readInProcess = seen.toSet()
        val initialValues = values
        showComposeDialog(context) {
            val selection = remember { mutableStateMapOf<String, String>().also { it.putAll(initialValues) } }
            AlertDialogContent(
                title = { Text("微信原生实验预设") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 475.dp)) {
                        item { Text("默认跟随微信。改动后重新打开对应页面；若入口没有刷新，彻底退出并重启微信。") }
                        NativeExperimentPresets.entries.groupBy { it.group }.forEach { (group, entries) ->
                            item { Text(group) }
                            items(entries, key = { it.key }) { entry ->
                                val supported = entry.supports(code)
                                val current = selection[entry.key].orEmpty()
                                val label = entry.choices[current] ?: "跟随微信"
                                DropDownMenuWidget(
                                    title = entry.title,
                                    description = when {
                                        !supported -> "当前宿主没有通过该项配置定位"
                                        !ready -> "读取入口未就绪；完成解析后重新打开"
                                        current.isEmpty() -> label
                                        entry.key in readInProcess && initialValues[entry.key] == current -> "$label · 当前进程已读取"
                                        else -> "$label · 已保存，等待宿主读取"
                                    },
                                    value = current,
                                    options = listOf(DropdownOption("", "跟随微信")) +
                                        entry.choices.map { (value, name) -> DropdownOption(value, name) },
                                    enabled = supported && ready,
                                    onValueChange = { next ->
                                        if (next.isEmpty()) {
                                            KvStore.remove(pref(entry.key))
                                            selection.remove(entry.key)
                                        } else {
                                            KvStore.putString(pref(entry.key), next)
                                            selection[entry.key] = next
                                        }
                                        seen.remove(entry.key)
                                        values = selection.toMap()
                                    },
                                )
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
            )
        }
    }
}
