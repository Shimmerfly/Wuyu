package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import dev.ujhhgtg.wekit.ui.content.m3.GlassScrollScaffold
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.activity.openLsposedManager
import dev.ujhhgtg.wekit.activity.openRootManager
import dev.ujhhgtg.wekit.activity.settings.SettingsConfigActions
import dev.ujhhgtg.wekit.activity.settings.BackupCoordinator
import dev.ujhhgtg.wekit.constants.Preferences
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.items.debug.ResetDexCache
import dev.ujhhgtg.wekit.features.items.system.SafeMode
import dev.ujhhgtg.wekit.i18n.LanguageSelection
import dev.ujhhgtg.wekit.i18n.LocalWeKitLocalizedContext
import dev.ujhhgtg.wekit.i18n.WeKitLocaleController
import dev.ujhhgtg.wekit.loader.entry.zygisk.ZygiskLoaderService
import dev.ujhhgtg.wekit.loader.startup.StartupInfo
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun WuyuManagementScreen(activity: ComponentActivity, onBack: () -> Unit) {
    val localizedContext = LocalWeKitLocalizedContext.current
    val scope = rememberCoroutineScope()
    var confirmation by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var safeMode by remember { mutableStateOf(SafeMode.isEnabled) }
    var routineLogs by remember { mutableStateOf(Preferences.routineLogs) }
    var verboseLogs by remember { mutableStateOf(Preferences.verboseLog) }
    var languagesOpen by remember { mutableStateOf(false) }
    val backupStatus by SettingsConfigActions.status.collectAsState()
    val operationBusy = busy || backupStatus.busy

    GlassScrollScaffold("配置与管理", onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
            item { WuyuSectionHeader("界面") }
            item {
                WuyuRow("语言", stringResource(WeKitLocaleController.selection.labelRes),
                    onClick = { languagesOpen = true })
            }
            item { WuyuSectionHeader("调试与兼容") }
            item { WuyuRow("模块运行诊断中心", "查看微信渠道、开关及实际启动状态，检查解析并重试", onClick = { showWuyuDiagnostics(activity) }) }
            item {
                WuyuRow("安全模式", "下次启动仅加载内部服务；关闭后重启恢复功能", trailing = {
                    GlassSwitch(safeMode, onCheckedChange = { value ->
                        fun apply() {
                            SafeMode.setEnabled(value)
                            safeMode = SafeMode.isEnabled
                            message = if (safeMode == value) "重启微信后生效" else "保存失败，请检查日志"
                        }
                        if (value) SafeMode.showEnableConfirmDialog(activity, ::apply) else apply()
                    })
                })
            }
            item { WuyuRow("常规运行日志", "记录信息与调试日志；关闭后仍保留本地警告和错误。\n${WuyuReleaseStatus.IDENTIFICATION}", trailing = {
                GlassSwitch(routineLogs, onCheckedChange = {
                    routineLogs = it; Preferences.routineLogs = it
                    WeLogger.routineLogsEnabled = it || verboseLogs
                })
            }) }
            item { WuyuRow("详细诊断日志", "临时排查故障时启用，同时开启常规日志", trailing = {
                GlassSwitch(verboseLogs, onCheckedChange = {
                    verboseLogs = it; Preferences.verboseLog = it
                    WeLogger.routineLogsEnabled = it || routineLogs
                })
            }) }
            item { WuyuPreferenceSwitch("加载完成提示", "启动后显示模块加载提示", Preferences.SHOW_STARTUP_TOAST) }
            item { WuyuPreferenceSwitch("匹配非标准微信 ID", "兼容由字母、数字及下划线等组成的非标准微信 ID", Preferences.MATCH_GENERIC_WXID_EXP, true) }
            item { WuyuPreferenceSwitch("禁用自动 Wuyu自研解析", "Wuyu自研解析仍可主动执行", Preferences.NO_DEX_RESOLVE) }
            item { WuyuPreferenceSwitch("微信热更新后重新解析", "宿主代码变化后使用 Wuyu自研解析 在本机重新解析。\n${WuyuReleaseStatus.TABLET}", Preferences.RESET_DEX_ON_HOT_UPDATE) }
            item { WuyuRow("重置解析缓存", "清空适配缓存，下次启动重新解析", onClick = { ResetDexCache.onClick(activity) }) }
            item { WuyuSectionHeader("配置与脚本备份") }
            item { WuyuRow("导出配置", "备份模块配置与脚本", enabled = !operationBusy,
                onClick = { SettingsConfigActions.export(activity) { localizedContext } }) }
            item { WuyuRow("导入配置", "导入前保留恢复点；成功后重启微信", enabled = !operationBusy,
                onClick = { SettingsConfigActions.importFromDocument(activity) { localizedContext } }) }
            item { WuyuRow("清空配置", "清空前请先导出备份，完成后重启微信", enabled = !operationBusy,
                onClick = { confirmation = "清空配置" }) }
            item { WuyuRow("清理旧数据", "清理已经迁移的旧版数据", enabled = !operationBusy,
                onClick = { confirmation = "清理旧数据" }) }
            if (busy) item { WuyuDescription("正在处理", "请等待操作完成") }
            backupStatus.message.takeIf { it.isNotBlank() }?.let { value ->
                item { WuyuDescription("备份状态", value) }
            }
            if (backupStatus.cancellable) item {
                WuyuRow("停止当前备份操作", "完成当前安全步骤后停止", onClick = SettingsConfigActions::cancel)
            }
            message?.let { value -> item { WuyuDescription("操作结果", value) } }
        }
    }
    if (languagesOpen) AlertDialog(
        onDismissRequest = { languagesOpen = false }, title = { Text("语言") },
        text = {
            androidx.compose.foundation.layout.Column {
                LanguageSelection.entries.forEach { language ->
                    TextButton(onClick = {
                        WeKitLocaleController.updateSelection(language)
                        languagesOpen = false
                    }) { Text(stringResource(language.labelRes)) }
                }
            }
        }, confirmButton = { TextButton(onClick = { languagesOpen = false }) { Text("关闭") } },
    )
    confirmation?.let { action ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(action) },
            text = { Text("确定执行“$action”？请确认已保存需要的数据。") },
            confirmButton = { TextButton(onClick = {
                confirmation = null
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            if (action == "清空配置") {
                                SettingsConfigActions.clearAndRestart()
                                "配置已清空"
                            } else {
                                val cleaned = BackupCoordinator.clearLegacyData(HostInfo.application)
                                buildString {
                                    cleaned.blockedReason?.let { append("未执行清理：$it\n") }
                                    append("已清理 ${cleaned.removedCount} 项，保留 ${cleaned.retainedPaths.size} 项")
                                    if (cleaned.retainedPaths.isNotEmpty()) append("\n" + cleaned.retainedPaths.joinToString("\n"))
                                }
                            }
                        }
                    }
                    busy = false
                    message = result.fold({ it }, {
                        WeLogger.e("WuyuManagement", action, it)
                        "操作失败：${it.message}"
                    })
                }
            }) { Text("确认") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } })
    }
}

@Composable
private fun WuyuPreferenceSwitch(title: String, description: String, key: String, default: Boolean = false) {
    var checked by remember(key) { mutableStateOf(KvStore.getBoolOrDef(key, default)) }
    WuyuRow(title, description, onClick = {
        KvStore.putBool(key, !checked)
        checked = !checked
    }, trailing = {
        GlassSwitch(checked, onCheckedChange = { value -> KvStore.putBool(key, value); checked = value })
    })
}

@Composable
fun WuyuStatusScreen(activity: ComponentActivity, onBack: () -> Unit, onLicense: () -> Unit, onUpdates: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    GlassScrollScaffold("状态与关于", onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
            item { WuyuDescription("遥遥领先 ${BuildConfig.VERSION_NAME}", WuyuAnnouncement.CONTENT) }
            item { WuyuSectionHeader("遗留待验收项目") }
            item { WuyuDescription("发布状态", WuyuReleaseStatus.SUMMARY) }
            WuyuReleaseStatus.remaining.forEach { (title, description) ->
                item { WuyuRow(title, description, trailing = {}) }
            }
            item { WuyuSectionHeader("运行环境") }
            item { WuyuRow("微信设置入口", dev.ujhhgtg.wekit.loader.startup.WuyuHostSettingsEntry.status, trailing = {}) }
            item { WuyuRow("重新检查热补丁与功能适配", "读取当前微信实际加载的DEX；显示解析失败项", onClick = {
                dev.ujhhgtg.wekit.dexkit.DexUpdateCoordinator.requestManual(activity)
            }) }
            item {
                val failed = dev.ujhhgtg.wekit.features.core.FeaturesProvider.ALL_FEATURES.filter {
                    it.lastActivationFailure != null
                }
                WuyuDescription("功能启动失败：${failed.size} 项", failed.joinToString("\n") {
                    "${it.technicalId}：${it.lastActivationFailure?.javaClass?.simpleName}"
                }.ifEmpty { "未记录启动异常；不代表所有功能已在当前热补丁验证" })
            }
            item { WuyuRow("微信版本", "${HostInfo.versionName} (${HostInfo.versionCode})", trailing = {}) }
            item { WuyuRow("模块版本", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", trailing = {}) }
            item { WuyuRow("构建时间", DateFormat.getDateTimeInstance().format(Date(BuildConfig.BUILD_TIMESTAMP)), trailing = {}) }
            item { WuyuRow("设备", "${Build.MANUFACTURER} ${Build.MODEL}", trailing = {}) }
            item { WuyuRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", trailing = {}) }
            item { WuyuRow("加载环境", "${StartupInfo.loaderService.loaderName} / ${StartupInfo.hookBridge?.hookBridgeName ?: "未提供"}", trailing = {}) }
            item { WuyuRow("打开模块管理器", onClick = {
                runCatching {
                    if (StartupInfo.loaderService is ZygiskLoaderService) {
                        check(openRootManager(activity)) { "未找到可打开的 Root 管理器" }
                    } else openLsposedManager(activity)
                }.onFailure { message = it.message ?: "打开失败" }
            }) }
            item { WuyuSectionHeader("关于") }
            item { WuyuRow("检查更新", "遥遥领先更新源", onClick = onUpdates) }
            item { WuyuRow("开源许可", onClick = onLicense) }
            message?.let { item { WuyuDescription("提示", it) } }
        }
    }
}
