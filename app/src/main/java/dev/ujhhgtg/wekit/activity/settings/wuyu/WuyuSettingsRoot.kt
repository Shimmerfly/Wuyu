package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Close
import com.composables.icons.materialsymbols.outlined.Search
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.extensions.ExtensionPacks
import dev.ujhhgtg.wekit.features.core.ApiFeature
import dev.ujhhgtg.wekit.features.core.BaseFeature
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeaturesProvider
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.activity.settings.FeatureCategoryState
import dev.ujhhgtg.wekit.activity.settings.LogsPager
import dev.ujhhgtg.wekit.activity.settings.LicenseScreen
import dev.ujhhgtg.wekit.dexkit.DexUpdateCoordinator
import dev.ujhhgtg.wekit.features.items.chat.VoicePanel
import dev.ujhhgtg.wekit.utils.WeLogger

private sealed interface WuyuRoute {
    data object Root : WuyuRoute
    data class Category(val id: String) : WuyuRoute
    data class Feature(val id: String) : WuyuRoute
    data object Services : WuyuRoute
    data class Service(val id: String) : WuyuRoute
    data object Packs : WuyuRoute
    data class Pack(val id: String) : WuyuRoute
    data object Appearance : WuyuRoute
    data object Themes : WuyuRoute
    data object Management : WuyuRoute
    data object Logs : WuyuRoute
    data object Status : WuyuRoute
    data object License : WuyuRoute
    data object Updates : WuyuRoute
    data object Announcement : WuyuRoute
    data object Transcode : WuyuRoute
}

private fun WuyuRoute.savedKey(): String = when (this) {
    is WuyuRoute.Category -> "category:$id"
    is WuyuRoute.Feature -> "feature:$id"
    is WuyuRoute.Service -> "service:$id"
    is WuyuRoute.Pack -> "pack:$id"
    WuyuRoute.Root -> "root"
    WuyuRoute.Services -> "services"
    WuyuRoute.Packs -> "packs"
    WuyuRoute.Appearance -> "appearance"
    WuyuRoute.Themes -> "themes"
    WuyuRoute.Management -> "management"
    WuyuRoute.Logs -> "logs"
    WuyuRoute.Status -> "status"
    WuyuRoute.License -> "license"
    WuyuRoute.Updates -> "updates"
    WuyuRoute.Announcement -> "announcement"
    WuyuRoute.Transcode -> "transcode"
}

private fun restoreWuyuRoute(key: String): WuyuRoute = when (key.substringBefore(':')) {
    "category" -> WuyuRoute.Category(key.substringAfter(':'))
    "feature" -> key.substringAfter(':').let { if (it in WuyuCatalog.byTechnicalId) WuyuRoute.Feature(it) else WuyuRoute.Root }
    "service" -> key.substringAfter(':').let { if (it in WuyuCatalog.byTechnicalId) WuyuRoute.Service(it) else WuyuRoute.Root }
    "pack" -> WuyuRoute.Pack(key.substringAfter(':'))
    "services" -> WuyuRoute.Services
    "packs" -> WuyuRoute.Packs
    "appearance" -> WuyuRoute.Appearance
    "themes" -> WuyuRoute.Themes
    "management" -> WuyuRoute.Management
    "logs" -> WuyuRoute.Logs
    "status" -> WuyuRoute.Status
    "license" -> WuyuRoute.License
    "updates" -> WuyuRoute.Updates
    "announcement" -> WuyuRoute.Announcement
    "transcode" -> WuyuRoute.Transcode
    else -> WuyuRoute.Root
}

@Composable
fun WuyuSettingsRoot(
    activity: ComponentActivity,
    onFinish: () -> Unit,
    initialPackId: String? = null,
    packsOnly: Boolean = false,
    autoDownload: Boolean = false,
) {
    val firstRoute: WuyuRoute = when {
        initialPackId != null -> WuyuRoute.Pack(initialPackId)
        packsOnly -> WuyuRoute.Packs
        else -> WuyuRoute.Root
    }
    val stack = rememberSaveable(initialPackId, packsOnly, saver = listSaver(
        save = { routes: androidx.compose.runtime.snapshots.SnapshotStateList<WuyuRoute> -> routes.map { it.savedKey() } },
        restore = { keys -> mutableStateListOf(*keys.map(::restoreWuyuRoute).toTypedArray()) },
    )) { mutableStateListOf(firstRoute) }
    val featureById = remember { FeaturesProvider.ALL_FEATURES.associateBy { it.technicalId } }
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val pageStates = rememberSaveableStateHolder()
    var showAnnouncement by remember { mutableStateOf(!packsOnly && initialPackId == null && !KvStore.getBoolOrFalse(WuyuAnnouncement.SEEN_KEY)) }
    val route = stack.last()

    fun push(next: WuyuRoute) { stack.add(next) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onFinish() }

    BackHandler(enabled = stack.size > 1 || (route == WuyuRoute.Root && query.isNotEmpty())) {
        if (route == WuyuRoute.Root && query.isNotEmpty()) query = "" else back()
    }

    pageStates.SaveableStateProvider(route.savedKey()) {
    when (route) {
        WuyuRoute.Root -> WuyuHomeScreen(
            activity = activity,
            featureById = featureById,
            query = query,
            searchOpen = searchOpen,
            onQueryChange = { query = it },
            onSearchToggle = {
                searchOpen = !searchOpen
                if (!searchOpen) query = ""
            },
            onBack = onFinish,
            onCategory = { push(WuyuRoute.Category(it)) },
            onFeature = { push(if (it == "音频转码器") WuyuRoute.Transcode else WuyuRoute.Feature(it)) },
            onService = { push(WuyuRoute.Service(it)) },
            onServices = { push(WuyuRoute.Services) },
            onPacks = { push(WuyuRoute.Packs) },
            onPack = { push(WuyuRoute.Pack(it)) },
            onAppearance = { push(WuyuRoute.Appearance) },
            onThemes = { push(WuyuRoute.Themes) },
            onManagement = { push(WuyuRoute.Management) },
            onLogs = { push(WuyuRoute.Logs) },
            onStatus = { push(WuyuRoute.Status) },
            onAnnouncement = { push(WuyuRoute.Announcement) },
            onDexUpdate = { DexUpdateCoordinator.requestManual(activity) },
        )
        is WuyuRoute.Category -> WuyuCategoryScreen(
            category = WuyuMenu.categories.firstOrNull { it.id == route.id }
                ?: WuyuCategory(route.id, if (route.id == "enabled") "已启用功能" else "新功能", false),
            featureById = featureById,
            activity = activity,
            onBack = ::back,
            onFeature = { push(if (it == "音频转码器") WuyuRoute.Transcode else WuyuRoute.Feature(it)) },
        )
        is WuyuRoute.Feature -> WuyuFeatureScreen(
            entry = WuyuCatalog.byTechnicalId.getValue(route.id),
            feature = featureById[route.id],
            activity = activity,
            onBack = ::back,
        )
        WuyuRoute.Services -> WuyuServicesScreen(onBack = ::back, onService = { push(WuyuRoute.Service(it)) })
        is WuyuRoute.Service -> WuyuServiceScreen(
            entry = WuyuCatalog.byTechnicalId.getValue(route.id),
            feature = featureById[route.id],
            onBack = ::back,
        )
        WuyuRoute.Packs -> WuyuPacksScreen(onBack = ::back, onPack = { push(WuyuRoute.Pack(it)) })
        is WuyuRoute.Pack -> WuyuPackScreen(
            entry = WuyuMenu.packs.first { it.id == route.id },
            activity = activity,
            autoDownload = autoDownload,
            onBack = ::back,
        )
        WuyuRoute.Appearance -> WuyuAppearanceScreen(onBack = ::back)
        WuyuRoute.Themes -> WuyuThemesScreen(activity = activity, onBack = ::back)
        WuyuRoute.Management -> WuyuManagementScreen(activity, ::back)
        WuyuRoute.Logs -> LogsPager(onBack = ::back)
        WuyuRoute.Status -> WuyuStatusScreen(activity, ::back,
            onLicense = { push(WuyuRoute.License) }, onUpdates = { push(WuyuRoute.Updates) })
        WuyuRoute.License -> LicenseScreen(onBack = ::back)
        WuyuRoute.Updates -> WuyuUpdatesScreen(activity, ::back)
        WuyuRoute.Transcode -> WuyuAudioTranscoderScreen(activity, ::back)
        WuyuRoute.Announcement -> WuyuPage("遥遥领先公告", ::back) {
            WuyuDescription("1.4.1 更新公告", WuyuAnnouncement.CONTENT)
        }
    }
    }
    if (showAnnouncement) AlertDialog(
        onDismissRequest = { showAnnouncement = false; KvStore.putBool(WuyuAnnouncement.SEEN_KEY, true) },
        title = { Text("遥遥领先公告") }, text = { Text(WuyuAnnouncement.CONTENT) },
        confirmButton = { TextButton(onClick = {
            showAnnouncement = false
            KvStore.putBool(WuyuAnnouncement.SEEN_KEY, true)
        }) { Text("我知道了") } },
    )
}

@Composable
private fun WuyuHomeScreen(
    activity: ComponentActivity,
    featureById: Map<String, BaseFeature>,
    query: String,
    searchOpen: Boolean,
    onQueryChange: (String) -> Unit,
    onSearchToggle: () -> Unit,
    onBack: () -> Unit,
    onCategory: (String) -> Unit,
    onFeature: (String) -> Unit,
    onService: (String) -> Unit,
    onServices: () -> Unit,
    onPacks: () -> Unit,
    onPack: (String) -> Unit,
    onAppearance: () -> Unit,
    onThemes: () -> Unit,
    onManagement: () -> Unit,
    onLogs: () -> Unit,
    onStatus: () -> Unit,
    onAnnouncement: () -> Unit,
    onDexUpdate: () -> Unit,
) {
    val colors = wuyuColors()
    var expandedCategories by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val dashboard = WuyuVisualPreferences.homeLayout == WuyuHomeLayout.DASHBOARD
    val featureRevision = FeatureCategoryState.revision
    val settings = remember(featureRevision) { WuyuCatalog.entries.filter { it.isSetting } }
    val services = remember { WuyuCatalog.entries.filterNot { it.isSetting } }
    val counts = remember(featureRevision) { WuyuMenu.categories.associate { it.id to wuyuCategoryEntries(it.id).size } }
    val searchResults = remember(query, featureRevision) {
        if (query.isBlank()) emptyList()
        else WuyuCatalog.entries.filter {
            it.title.contains(query, ignoreCase = true) || it.description.contains(query, ignoreCase = true)
        }
    }
    val packResults = remember(query) {
        if (query.isBlank()) emptyList()
        else WuyuMenu.packs.filter {
            it.title.contains(query, ignoreCase = true) || it.description.contains(query, ignoreCase = true)
        }
    }

    WuyuPage(
        title = "遥遥领先",
        onBack = onBack,
        toolbarActions = {
            IconButton(onClick = onSearchToggle) {
                Icon(
                    imageVector = if (searchOpen) MaterialSymbols.Outlined.Close else MaterialSymbols.Outlined.Search,
                    contentDescription = if (searchOpen) "关闭搜索" else "搜索",
                    tint = colors.text,
                )
            }
        },
    ) {
        LazyColumn {
            if (searchOpen) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        label = { Text("搜索功能") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
            }
            if (query.isNotBlank()) {
                item { WuyuSectionHeader("搜索结果", "${searchResults.size + packResults.size} 项") }
                items(searchResults, key = { it.technicalId }) { entry ->
                    WuyuRow(
                        title = entry.title,
                        description = entry.description,
                        onClick = {
                            if (entry.isSetting) onFeature(entry.technicalId) else onService(entry.technicalId)
                        },
                    )
                }
                items(packResults, key = { "pack:${it.id}" }) { pack ->
                    WuyuRow(pack.title, pack.description, onClick = { onPack(pack.id) })
                }
                if (searchResults.isEmpty() && packResults.isEmpty()) {
                    item { WuyuEmpty("没有找到相关内容") }
                }
            } else {
                item { WuyuSectionHeader("遥遥领先 ${dev.ujhhgtg.wekit.BuildConfig.VERSION_NAME}") }
                item { WuyuRow("遥遥领先公告", WuyuAnnouncement.CONTENT, onClick = onAnnouncement) }
                item { WuyuRow("Wuyu自研解析", "本机检查与更新，显示进度及失败详情", onClick = onDexUpdate) }
                item { WuyuRow("主题与外观", "配色、深浅模式与微信颜色", onClick = onAppearance) }
                item { WuyuRow("微信主题包", "导入、预览和切换主题", onClick = onThemes) }
                item { WuyuRow("已启用功能", onClick = { onCategory("enabled") }) }
                item { WuyuRow("1.3 功能中心", "隐藏引用提醒、全体提醒、关键词、改名与进退群、主题和脚本", onClick = { onCategory("new") }) }
                item { WuyuSectionHeader("本次重点功能") }
                item { WuyuRow("隐藏 @ · 引用提醒 · 全体提醒", "成员选择、隐藏名字与指定群自动提醒", onClick = { onFeature("@所有人") }) }
                item { WuyuRow("关键词 @全体", "打开自动回复规则，配置关键词、群范围和全体提醒", onClick = { onFeature("自动回复") }) }
                item { WuyuRow("改名 · 进群 · 退群提示", "各项独立开关，也可开启好友改名提醒", onClick = { onFeature("群成员行为监控") }) }
                item { WuyuSectionHeader("设置功能", "${settings.size} 项") }
                WuyuMenu.categories.forEach { category ->
                    item(key = "category:${category.id}") {
                        if (!dashboard) WuyuCategoryRow(category, counts[category.id] ?: 0, onCategory)
                        else WuyuRow(category.title,
                            "${counts[category.id] ?: 0} 项功能 · ${if (category.id in expandedCategories) "点击收起" else "点击展开"}",
                            onClick = { expandedCategories = if (category.id in expandedCategories) expandedCategories - category.id else expandedCategories + category.id })
                    }
                    if (dashboard && category.id in expandedCategories) {
                        items(wuyuCategoryEntries(category.id), key = { "dashboard:${category.id}:${it.technicalId}" }) { entry ->
                            WuyuFeatureListRow(entry, featureById[entry.technicalId], activity) { onFeature(entry.technicalId) }
                        }
                    }
                }
                item { WuyuSectionHeader("运行与扩展") }
                item { WuyuRow("配置与管理", "备份、恢复、语言与解析设置", onClick = onManagement) }
                item { WuyuRow("运行日志", "运行与崩溃日志、分享和保存", onClick = onLogs) }
                item { WuyuRow("状态与关于", "版本、加载环境和更新", onClick = onStatus) }
                item {
                    WuyuRow("内部服务", "${services.size} 项运行服务", onClick = onServices)
                }
                item {
                    WuyuRow("扩展包", "${WuyuMenu.packs.size} 个可管理扩展包", onClick = onPacks)
                }
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun WuyuCategoryRow(category: WuyuCategory, count: Int, onCategory: (String) -> Unit) {
    val colors = wuyuColors()
    WuyuRow(
        title = category.title,
        description = if (count == 0) "暂无新增功能" else "$count 项功能",
        onClick = { onCategory(category.id) },
        trailing = { Text(count.toString(), color = colors.secondary) },
    )
}

@Composable
private fun WuyuCategoryScreen(
    category: WuyuCategory,
    featureById: Map<String, BaseFeature>,
    activity: ComponentActivity,
    onBack: () -> Unit,
    onFeature: (String) -> Unit,
) {
    val revision = FeatureCategoryState.revision
    val entries = remember(category.id, revision) {
        wuyuCategoryEntries(category.id)
    }
    WuyuPage(title = category.title, onBack = onBack) {
        LazyColumn {
            item { WuyuSectionHeader("功能", "${entries.size} 项") }
            if (entries.isEmpty()) item { WuyuEmpty("当前分类暂无功能") }
            items(entries, key = { it.technicalId }) { entry ->
                WuyuFeatureListRow(entry, featureById[entry.technicalId], activity) {
                    onFeature(entry.technicalId)
                }
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun WuyuFeatureListRow(
    entry: WuyuCatalogEntry,
    feature: BaseFeature?,
    activity: ComponentActivity,
    onOpen: () -> Unit,
) {
    val switchFeature = feature as? SwitchFeature
    if (switchFeature != null && !(switchFeature is ClickableFeature && switchFeature.noSwitchWidget)) {
        val checked = wuyuChecked(switchFeature)
        WuyuRow(
            title = entry.title,
            description = entry.description,
            onClick = onOpen,
            trailing = {
                Switch(checked = checked, onCheckedChange = { wuyuToggle(switchFeature, it, activity) })
            },
        )
    } else {
        WuyuRow(entry.title, entry.description, onClick = onOpen, enabled = feature != null)
    }
}

@Composable
private fun WuyuFeatureScreen(
    entry: WuyuCatalogEntry,
    feature: BaseFeature?,
    activity: ComponentActivity,
    onBack: () -> Unit,
) {
    val entryRevision = FeatureCategoryState.revision
    if (entry.technicalId == "密友2" && !dev.ujhhgtg.wekit.features.items.contacts.SecretFriends2.entryVisible) {
        LaunchedEffect(entryRevision) { onBack() }
        return
    }
    DisposableEffect(entry.technicalId) {
        onDispose { if (entry.technicalId == "密友2") dev.ujhhgtg.wekit.features.items.contacts.SecretFriends2.hideEntry() }
    }
    val switchFeature = feature as? SwitchFeature
    val clickableFeature = feature as? ClickableFeature
    WuyuPage(title = entry.title, onBack = onBack) {
        LazyColumn {
            item { WuyuDescription(entry.title, entry.description) }
            item { WuyuSectionHeader("功能设置") }
            if (feature == null) {
                item { WuyuEmpty("功能未加载") }
            } else {
                if (switchFeature != null && !(clickableFeature?.noSwitchWidget ?: false)) {
                    item {
                        val checked = wuyuChecked(switchFeature)
                        WuyuRow(
                            title = "启用功能",
                            description = if (!checked) "已关闭" else if (feature.isActive) "当前进程运行中" else "已保存启用配置，当前未运行；请查看解析状态与日志",
                            onClick = { wuyuToggle(switchFeature, !checked, activity) },
                            trailing = {
                                Switch(
                                    checked = checked,
                                    onCheckedChange = { wuyuToggle(switchFeature, it, activity) },
                                )
                            },
                        )
                    }
                }
                if (clickableFeature != null) {
                    item {
                        WuyuRow(
                            title = if (clickableFeature.noSwitchWidget) "打开功能" else "打开功能设置",
                            description = "进入该功能的配置与操作页面",
                            onClick = { wuyuOpenFeature(clickableFeature, activity) },
                        )
                    }
                }
                if (feature === VoicePanel) {
                    item { WuyuRow("打开文本转语音", "文字转语音、试听与发送", onClick = {
                        VoicePanel.openPanel(activity.window.decorView, dev.ujhhgtg.wekit.features.items.chat.panel.VoiceDestination.TTS)
                    }) }
                }
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

private fun wuyuCategoryEntries(id: String): List<WuyuCatalogEntry> {
    val selectedIds = when (id) {
        "enabled" -> FeatureCategoryState.enabledItems().mapTo(mutableSetOf()) { it.technicalId }
        "new" -> FeatureCategoryState.newItems.mapTo(mutableSetOf()) { it.technicalId }
            .apply { add("自动回复"); add("音频转码器"); addAll(WuyuCatalog.addedIn13) }
        "tts" -> setOf("语音面板")
        else -> null
    }
    return WuyuCatalog.entries.filter {
        it.isSetting && if (selectedIds != null) it.technicalId in selectedIds else it.categoryId == id
    }
}

@Composable
private fun wuyuChecked(feature: SwitchFeature): Boolean {
    val revision = FeatureCategoryState.revision
    DisposableEffect(feature) {
        feature.setToggleCompletionCallback { FeatureCategoryState.notifyToggleChanged() }
        onDispose { }
    }
    return remember(feature.technicalId, revision) {
        KvStore.getBoolOrDef(feature.technicalId, feature.defaultEnabled)
    }
}

private fun wuyuToggle(feature: SwitchFeature, requested: Boolean, activity: ComponentActivity) {
    runCatching {
        if (feature.onBeforeToggle(requested, activity)) feature.applyToggle(requested)
    }.onFailure {
        WeLogger.e("WuyuSettings", "toggle failed for ${feature.technicalPath}", it)
        Toast.makeText(activity, "操作失败", Toast.LENGTH_SHORT).show()
    }
}

private fun wuyuOpenFeature(feature: ClickableFeature, activity: ComponentActivity) {
    runCatching { feature.onClick(activity) }.onFailure {
        WeLogger.e("WuyuSettings", "open failed for ${feature.technicalPath}", it)
        Toast.makeText(activity, "打开失败", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun WuyuServicesScreen(onBack: () -> Unit, onService: (String) -> Unit) {
    val entries = remember { WuyuCatalog.entries.filterNot { it.isSetting } }
    WuyuPage(title = "内部服务", onBack = onBack) {
        LazyColumn {
            item { WuyuSectionHeader("服务", "${entries.size} 项") }
            items(entries, key = { it.technicalId }) { entry ->
                WuyuRow(entry.title, entry.description, onClick = { onService(entry.technicalId) })
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun WuyuServiceScreen(entry: WuyuCatalogEntry, feature: BaseFeature?, onBack: () -> Unit) {
    val service = feature as? ApiFeature
    WuyuPage(title = entry.title, onBack = onBack) {
        LazyColumn {
            item { WuyuDescription(entry.title, entry.description) }
            item { WuyuSectionHeader("运行状态") }
            item {
                WuyuRow(
                    title = when {
                        service == null -> "服务未加载"
                        service.isActive -> "当前进程运行中"
                        else -> "当前进程未运行"
                    },
                    description = "内部服务由模块自动管理，无需手动开关",
                    trailing = {},
                )
            }
        }
    }
}

@Composable
private fun WuyuPacksScreen(onBack: () -> Unit, onPack: (String) -> Unit) {
    WuyuPage(title = "扩展包", onBack = onBack) {
        LazyColumn {
            item { WuyuSectionHeader("扩展包", "${WuyuMenu.packs.size} 个") }
            items(WuyuMenu.packs, key = { it.id }) { entry ->
                WuyuRow(entry.title, entry.description, onClick = { onPack(entry.id) })
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun WuyuEmpty(message: String) {
    val colors = wuyuColors()
    Text(
        text = message,
        color = colors.secondary,
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
