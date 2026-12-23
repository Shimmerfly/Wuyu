package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import dev.ujhhgtg.wekit.ui.content.m3.GlassScrollScaffold
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.ui.window.Dialog
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.utils.theme.WuyuGlassScene
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.animation.core.snap
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import com.composables.icons.materialsymbols.outlined.Chat
import com.composables.icons.materialsymbols.outlined.Chevron_right
import com.composables.icons.materialsymbols.outlined.Extension
import com.composables.icons.materialsymbols.outlined.Folder
import com.composables.icons.materialsymbols.outlined.Groups
import com.composables.icons.materialsymbols.outlined.History
import com.composables.icons.materialsymbols.outlined.Info
import com.composables.icons.materialsymbols.outlined.Manage_search
import com.composables.icons.materialsymbols.outlined.Notifications
import com.composables.icons.materialsymbols.outlined.Settings
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.lerp
import dev.ujhhgtg.wekit.ui.content.m3.liquidPressAmount
import dev.ujhhgtg.wekit.ui.utils.theme.touchGlass
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.SwitchWidget
import top.yukonga.miuix.kmp.blur.Backdrop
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Close
import com.composables.icons.materialsymbols.outlined.Account_circle
import com.composables.icons.materialsymbols.outlined.Camera
import com.composables.icons.materialsymbols.outlined.Check_circle
import com.composables.icons.materialsymbols.outlined.Home
import com.composables.icons.materialsymbols.outlined.Imagesearch_roller
import com.composables.icons.materialsymbols.outlined.Search
import com.composables.icons.materialsymbols.outlined.Tune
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
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass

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
    var rootTab by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var showAnnouncement by remember { mutableStateOf(!packsOnly && initialPackId == null && !KvStore.getBoolOrFalse(WuyuAnnouncement.SEEN_KEY)) }
    val route = stack.last()

    fun push(next: WuyuRoute) { stack.add(next) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onFinish() }

    fun closeSearch() {
        searchOpen = false
        query = ""
    }
    BackHandler(enabled = stack.size > 1 || searchOpen) {
        if (route == WuyuRoute.Root && searchOpen) closeSearch() else back()
    }

    pageStates.SaveableStateProvider(route.savedKey()) {
    when (route) {
        WuyuRoute.Root -> WuyuHomeScreen(
            activity = activity,
            featureById = featureById,
            query = query,
            searchOpen = searchOpen,
            onQueryChange = { query = it },
            onSearchToggle = { if (searchOpen) closeSearch() else searchOpen = true },
            onBack = { if (searchOpen) closeSearch() else onFinish() },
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
            rootTab = rootTab,
            onRootTabChange = { rootTab = it },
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
            LazyColumn {
                item { WuyuDescription("更新内容", WuyuReleaseStatus.SUMMARY) }
                item { WuyuDescription("公告", WuyuAnnouncement.CONTENT) }
            }
        }
    }
    }
    if (showAnnouncement) {
        val dismiss = {
            showAnnouncement = false
            KvStore.putBool(WuyuAnnouncement.SEEN_KEY, true)
            Unit
        }
        Dialog(onDismissRequest = dismiss) {
            WuyuGlassScene(Modifier.fillMaxWidth(), floating = true) {
                AlertDialogContent(
                    title = { Text("遥遥领先公告") },
                    text = { Text(WuyuAnnouncement.CONTENT, Modifier.verticalScroll(rememberScrollState())) },
                    confirmButton = { TextButton(onClick = dismiss) { Text("我知道了") } },
                )
            }
        }
    }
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
    rootTab: Int,
    onRootTabChange: (Int) -> Unit,
) {
    val colors = wuyuColors()
    var expandedCategories by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val dashboard = WuyuVisualPreferences.homeLayout == WuyuHomeLayout.DASHBOARD
    val featureRevision = FeatureCategoryState.revision
    val settings = remember(featureRevision) { WuyuCatalog.entries.filter { it.isSetting } }
    val services = remember { WuyuCatalog.entries.filterNot { it.isSetting } }
    val counts = remember(featureRevision) { WuyuMenu.categories.associate { it.id to wuyuCategoryEntries(it.id).size } }
    val keyword = query.trim()
    val searchResults = remember(keyword, featureRevision) {
        if (keyword.isEmpty()) emptyList()
        else WuyuCatalog.entries.filter {
            it.title.contains(keyword, ignoreCase = true) || it.description.contains(keyword, ignoreCase = true)
        }
    }
    val packResults = remember(keyword) {
        if (keyword.isEmpty()) emptyList()
        else WuyuMenu.packs.filter {
            it.title.contains(keyword, ignoreCase = true) || it.description.contains(keyword, ignoreCase = true)
        }
    }

    GlassScrollScaffold(
        title = if (searchOpen) "搜索" else when (rootTab) {
            1 -> "功能"
            2 -> "外观"
            3 -> "我的"
            else -> "遥遥领先"
        },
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
    ) { insets, list, barBackdrop ->
        // Keep the four tab positions independent; opening search must always reveal the field.
        val tabStates = listOf(
            rememberLazyListState(), rememberLazyListState(), rememberLazyListState(), rememberLazyListState(),
        )
        val searchState = rememberLazyListState()
        LaunchedEffect(searchOpen) { if (searchOpen) searchState.scrollToItem(0) }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = if (searchOpen) searchState else tabStates[rootTab],
                modifier = list,
                contentPadding = PaddingValues(
                    top = insets.calculateTopPadding() + 4.dp,
                    bottom = insets.calculateBottomPadding() + if (searchOpen) 24.dp else 104.dp,
                ),
            ) {
                if (searchOpen) {
                    item(key = "searchField") {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        OutlinedTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            placeholder = { Text("搜索功能、服务和扩展包") },
                            leadingIcon = { Icon(MaterialSymbols.Outlined.Search, null) },
                            trailingIcon = {
                                if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }) {
                                    Icon(MaterialSymbols.Outlined.Close, "清空")
                                }
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                                .touchGlass(RoundedCornerShape(28.dp)).focusRequester(focus),
                        )
                    }
                }
                if (keyword.isNotEmpty()) {
                    item { WuyuSectionHeader("搜索结果", "${searchResults.size + packResults.size} 项") }
                    items(searchResults.chunked(5), key = { "result:" + it.first().technicalId }) { group ->
                        SegmentedColumn {
                            group.forEach { entry ->
                                item(key = entry.technicalId) {
                                    if (entry.isSetting) {
                                        WuyuFeatureListRow(entry, featureById[entry.technicalId], activity) {
                                            onFeature(entry.technicalId)
                                        }
                                    } else NavigationItem(entry.title, MaterialSymbols.Outlined.Tune, entry.description) {
                                        onService(entry.technicalId)
                                    }
                                }
                            }
                        }
                    }
                    items(packResults, key = { "pack:${it.id}" }) { pack ->
                        WuyuRow(pack.title, pack.description, onClick = { onPack(pack.id) })
                    }
                    if (searchResults.isEmpty() && packResults.isEmpty()) {
                        item { WuyuEmpty("没有找到相关内容") }
                    }
                } else if (searchOpen) {
                    item { WuyuSectionHeader("快速查找") }
                    item {
                        SegmentedColumn {
                            item { NavigationItem("已启用功能", MaterialSymbols.Outlined.Check_circle) { onCategory("enabled") } }
                            item { NavigationItem("朋友圈", MaterialSymbols.Outlined.Camera) { onCategory("moments") } }
                            item { NavigationItem("外观与配色", MaterialSymbols.Outlined.Imagesearch_roller, onClick = onAppearance) }
                        }
                    }
                } else when (rootTab) {
                    0 -> {
                        item(key = "overview") {
                            val enabledCount = remember(featureRevision) { wuyuCategoryEntries("enabled").size }
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OverviewTile("已启用", enabledCount, MaterialSymbols.Outlined.Check_circle,
                                    Modifier.weight(1f)) { onCategory("enabled") }
                                OverviewTile("全部功能", settings.size, MaterialSymbols.Outlined.Tune,
                                    Modifier.weight(1f)) { onRootTabChange(1) }
                            }
                        }
                        item(key = "shortcuts") {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                                .touchGlass().padding(6.dp)) {
                                WuyuQuickAction("聊天", MaterialSymbols.Outlined.Chat, Modifier.weight(1f)) { onCategory("chat") }
                                WuyuQuickAction("朋友圈", MaterialSymbols.Outlined.Camera, Modifier.weight(1f)) { onCategory("moments") }
                                WuyuQuickAction("外观", MaterialSymbols.Outlined.Imagesearch_roller, Modifier.weight(1f), onAppearance)
                                WuyuQuickAction("解析", MaterialSymbols.Outlined.Manage_search, Modifier.weight(1f), onDexUpdate)
                            }
                        }
                        item {
                            SegmentedColumn(title = "常用开关") {
                                listOf("主页搜索框", "对话搜索聊天记录", "禁用朋友圈折叠").forEach { id ->
                                    val feature = featureById[id] as? SwitchFeature ?: return@forEach
                                    val entry = WuyuCatalog.byTechnicalId.getValue(id)
                                    item(key = id) {
                                        SwitchWidget(
                                            icon = when (id) {
                                                "主页搜索框" -> MaterialSymbols.Outlined.Search
                                                "禁用朋友圈折叠" -> MaterialSymbols.Outlined.Camera
                                                else -> MaterialSymbols.Outlined.Chat
                                            },
                                            title = entry.title, description = entry.description,
                                            checked = wuyuChecked(feature), trailingDivider = true,
                                            onClick = { onFeature(id) },
                                            onCheckedChange = { wuyuToggle(feature, it, activity) },
                                        )
                                    }
                                }
                            }
                        }
                        item {
                            SegmentedColumn(title = "聊天与群组") {
                                item { NavigationItem("聊天工具栏", MaterialSymbols.Outlined.Tune, "设置语音通话等快捷操作") { onFeature("聊天工具栏") } }
                                item { NavigationItem("隐藏 @ 与引用提醒", MaterialSymbols.Outlined.Chat) { onFeature("@所有人") } }
                                item { NavigationItem("关键词 @全体", MaterialSymbols.Outlined.Notifications) { onFeature("自动回复") } }
                                item { NavigationItem("成员与改名提醒", MaterialSymbols.Outlined.Groups) { onFeature("群成员行为监控") } }
                            }
                        }
                    }
                    1 -> {
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                                .touchGlass().padding(6.dp)) {
                                WuyuQuickAction("已启用功能", MaterialSymbols.Outlined.Check_circle, Modifier.weight(1f)) { onCategory("enabled") }
                                WuyuQuickAction("新功能", MaterialSymbols.Outlined.History, Modifier.weight(1f)) { onCategory("new") }
                            }
                        }
                        item { WuyuSectionHeader("功能分类", "${settings.size} 项") }
                        if (!dashboard) {
                            items(WuyuMenu.categories.chunked(5), key = { "group:" + it.first().id }) { group ->
                                SegmentedColumn {
                                    group.forEach { category ->
                                        item(key = category.id) {
                                            WuyuCategoryRow(category, counts[category.id] ?: 0, onCategory)
                                        }
                                    }
                                }
                            }
                        } else {
                            WuyuMenu.categories.forEach { category ->
                                item(key = "category:${category.id}") {
                                    val expanded = category.id in expandedCategories
                                    WuyuRow(category.title,
                                        "${counts[category.id] ?: 0} 项功能 · ${if (expanded) "点击收起" else "点击展开"}",
                                        onClick = { expandedCategories = if (expanded) expandedCategories - category.id else expandedCategories + category.id })
                                }
                                if (category.id in expandedCategories) {
                                    items(wuyuCategoryEntries(category.id), key = { "dashboard:${category.id}:${it.technicalId}" }) { entry ->
                                        WuyuFeatureListRow(entry, featureById[entry.technicalId], activity) { onFeature(entry.technicalId) }
                                    }
                                }
                            }
                        }
                    }
                    2 -> {
                        item { GlassPreview() }
                        item {
                            SegmentedColumn(title = "个性化") {
                                item { NavigationItem("外观与配色", MaterialSymbols.Outlined.Imagesearch_roller,
                                    "液态玻璃 · ${WuyuVisualPreferences.glassMaterial.title}", onAppearance) }
                                item { NavigationItem("首页布局", MaterialSymbols.Outlined.Home, WuyuVisualPreferences.homeLayout.title, onAppearance) }
                                item { NavigationItem("微信主题包", MaterialSymbols.Outlined.Folder, "导入、预览和切换", onThemes) }
                            }
                        }
                    }
                    else -> {
                        item {
                            SegmentedColumn(title = "遥遥领先  ·  ${dev.ujhhgtg.wekit.BuildConfig.VERSION_NAME}") {
                                item { NavigationItem("状态与关于", MaterialSymbols.Outlined.Info, "版本信息与运行状态", onStatus) }
                                item { NavigationItem("遥遥领先公告", MaterialSymbols.Outlined.Notifications, onClick = onAnnouncement) }
                            }
                        }
                        item {
                            SegmentedColumn(title = "管理") {
                                item { NavigationItem("配置与管理", MaterialSymbols.Outlined.Settings, "备份、恢复、语言与解析", onManagement) }
                                item { NavigationItem("运行日志", MaterialSymbols.Outlined.History, onClick = onLogs) }
                                item { NavigationItem("本机解析", MaterialSymbols.Outlined.Manage_search, "检查、更新与失败详情", onDexUpdate) }
                            }
                        }
                        item {
                            SegmentedColumn(title = "更多") {
                                item { NavigationItem("内部服务", MaterialSymbols.Outlined.Tune, "${services.size} 项服务", onServices) }
                                item { NavigationItem("扩展包", MaterialSymbols.Outlined.Extension, "${WuyuMenu.packs.size} 个扩展包", onPacks) }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(18.dp)) }
            }
            if (!searchOpen) WuyuRootBottomBar(
                selectedIndex = rootTab,
                backdrop = barBackdrop,
                onSelected = onRootTabChange,
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
            )
        }
    }
}

@Composable
private fun OverviewTile(
    title: String, count: Int, icon: ImageVector, modifier: Modifier, onClick: () -> Unit,
) {
    val colors = wuyuColors()
    Column(modifier.touchGlass().clickable(onClick = onClick).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(19.dp), tint = colors.accent)
            Text(title, color = colors.secondary, fontSize = 14.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(count.toString(), color = colors.text, fontSize = 32.sp, lineHeight = 38.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(MaterialSymbols.Outlined.Chevron_right, null, tint = colors.secondary)
        }
    }
}

@Composable
private fun WuyuQuickAction(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = wuyuColors()
    Column(
        modifier = modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
        Text(title, color = colors.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun WuyuRootBottomBar(
    backdrop: Backdrop?,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = wuyuColors()
    val items = listOf(
        "首页" to MaterialSymbols.Outlined.Home,
        "功能" to MaterialSymbols.Outlined.Tune,
        "外观" to MaterialSymbols.Outlined.Imagesearch_roller,
        "我的" to MaterialSymbols.Outlined.Account_circle,
    )
    val motion = if (WuyuVisualPreferences.economy) 0f else WuyuVisualPreferences[GlassControl.MOTION] / 100f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelected)
    var drag by remember { mutableStateOf<Float?>(null) }
    var velocity by remember { mutableStateOf(0f) }
    var finger by remember { mutableStateOf(Offset.Unspecified) }
    val anim by animateFloatAsState(
        targetValue = drag ?: selectedIndex.toFloat(),
        animationSpec = if (motion > 0f && drag == null) spring(stiffness = 420f, dampingRatio = 0.68f) else snap(),
        label = "glassTabPosition",
    )
    val position = drag ?: anim
    val press = liquidPressAmount(drag != null)
    val speed by animateFloatAsState(
        targetValue = velocity * motion, animationSpec = spring(stiffness = 700f), label = "glassTabVelocity",
    )
    val capsule = RoundedCornerShape(28.dp)
    BoxWithConstraints(
        modifier.fillMaxWidth().wuyuGlass(RoundedCornerShape(36.dp), backdrop, true).padding(6.dp)
            .pointerInput(rtl) {
                val last = items.lastIndex
                var previousTime = 0L
                fun follow(point: Offset) {
                    val x = if (rtl) size.width - point.x else point.x
                    drag = (x * items.size / size.width.coerceAtLeast(1) - 0.5f).coerceIn(0f, last.toFloat())
                    finger = point
                }
                try {
                    detectHorizontalDragGestures(
                        onDragStart = { previousTime = 0L; follow(it) },
                        onDragCancel = { drag = null; velocity = 0f },
                        onDragEnd = {
                            val target = drag?.roundToInt()
                            drag = null
                            velocity = 0f
                            if (target != null) select(target)
                        },
                    ) { change, dx ->
                        val dt = change.uptimeMillis - previousTime
                        if (dt in 1L..100L) velocity = (kotlin.math.abs(dx) / (dt * density * 1.5f)).coerceAtMost(1f)
                        previousTime = change.uptimeMillis
                        follow(change.position)
                    }
                } finally {
                    drag = null
                    velocity = 0f
                }
            }
    ) {
        val tabWidth = maxWidth / items.size.toFloat()
        val physical = if (rtl) items.lastIndex - position else position
        val light = if (press > 0f) Offset(finger.x - physical * constraints.maxWidth / items.size, finger.y)
            else Offset.Unspecified
        Box(
            Modifier.offset { IntOffset((position * tabWidth.toPx()).roundToInt(), 0) }
                .width(tabWidth).height(56.dp)
                .graphicsLayer {
                    val stretch = if (drag != null) speed else kotlin.math.abs(position - selectedIndex).coerceAtMost(1f) * motion
                    scaleX = 1f + stretch * 0.15f + press * 0.05f
                    scaleY = 1f - stretch * 0.10f + press * 0.07f
                }
                .wuyuGlass(capsule, backdrop, true, interaction = light, pressed = press)
                .background(colors.accent.copy(alpha = 0.14f))
        )
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            items.forEachIndexed { index, (label, icon) ->
                val selected = selectedIndex == index
                val proximity = 1f - kotlin.math.abs(position - index).coerceAtMost(1f)
                val tint = lerp(colors.secondary, colors.accent, proximity)
                val iconScale = 1f + proximity * (0.14f * motion + 0.06f * press)
                Column(
                    Modifier.weight(1f).height(56.dp).clip(capsule)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelected(index) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Icon(icon, contentDescription = null, tint = tint,
                        modifier = Modifier.size(21.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                    Text(label, color = tint, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun NavigationItem(title: String, icon: ImageVector, detail: String? = null, onClick: () -> Unit) {
    val colors = wuyuColors()
    BaseWidget(
        title = title, icon = icon, iconColor = colors.accent, description = detail,
        onClick = onClick, trailingContent = {
            Icon(MaterialSymbols.Outlined.Chevron_right, contentDescription = null,
                tint = colors.secondary.copy(alpha = 0.72f))
        },
    )
}

@Composable
private fun WuyuCategoryRow(category: WuyuCategory, count: Int, onCategory: (String) -> Unit) {
    val colors = wuyuColors()
    val icon = when (category.id) {
        "moments", "channels" -> MaterialSymbols.Outlined.Camera
        "chat", "autoreply", "voip" -> MaterialSymbols.Outlined.Chat
        "contacts", "groups" -> MaterialSymbols.Outlined.Groups
        "themes", "stickers" -> MaterialSymbols.Outlined.Imagesearch_roller
        "notifications", "blocked" -> MaterialSymbols.Outlined.Notifications
        "privacy", "custom" -> MaterialSymbols.Outlined.Account_circle
        "automation", "unrecall" -> MaterialSymbols.Outlined.History
        "miniapps", "experimental" -> MaterialSymbols.Outlined.Extension
        else -> MaterialSymbols.Outlined.Tune
    }
    BaseWidget(
        title = category.title, icon = icon, iconColor = colors.accent,
        onClick = { onCategory(category.id) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$count 项", color = colors.secondary, fontSize = 13.sp)
                Icon(MaterialSymbols.Outlined.Chevron_right, contentDescription = null, tint = colors.secondary)
            }
        },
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
    GlassScrollScaffold(title = category.title, onBack = onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
            item {
                val enabled = entries.count { (featureById[it.technicalId] as? SwitchFeature)?.isEnabled == true }
                WuyuSectionHeader("共 ${entries.size} 项", "已启用 $enabled 项")
            }
            if (entries.isEmpty()) item { WuyuEmpty("当前分类暂无功能") }
            items(entries.chunked(6), key = { it.first().technicalId }) { group ->
                SegmentedColumn {
                    group.forEach { entry ->
                        item(key = entry.technicalId) {
                            WuyuFeatureListRow(entry, featureById[entry.technicalId], activity) {
                                onFeature(entry.technicalId)
                            }
                        }
                    }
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
        SwitchWidget(
            title = entry.title, description = entry.description,
            onClick = onOpen, checked = wuyuChecked(switchFeature), trailingDivider = true,
            onCheckedChange = { wuyuToggle(switchFeature, it, activity) },
        )
    } else {
        BaseWidget(title = entry.title, description = entry.description, onClick = onOpen,
            enabled = feature != null, trailingContent = {
                Icon(MaterialSymbols.Outlined.Chevron_right, contentDescription = null)
            })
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
    GlassScrollScaffold(title = entry.title, onBack = onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
            item {
                val category = WuyuMenu.categories.firstOrNull { it.id == entry.categoryId }
                WuyuDescription(category?.title ?: "功能说明", entry.description)
            }
            if (feature == null) {
                item { WuyuEmpty("功能未加载") }
            } else {
                if (switchFeature != null && !(clickableFeature?.noSwitchWidget ?: false)) {
                    item {
                        val checked = wuyuChecked(switchFeature)
                        SegmentedColumn {
                            item {
                                SwitchWidget(
                                    title = "启用功能",
                                    description = when {
                                        !checked -> "已关闭"
                                        feature.isActive -> "当前进程运行中"
                                        else -> "已保存，当前未运行。请检查解析状态与日志。"
                                    },
                                    checked = checked,
                                    onCheckedChange = { wuyuToggle(switchFeature, it, activity) },
                                )
                            }
                        }
                    }
                }
                if (clickableFeature != null) {
                    item {
                        SegmentedColumn {
                            item {
                                NavigationItem(if (clickableFeature.noSwitchWidget) "打开功能" else "功能设置",
                                    MaterialSymbols.Outlined.Tune) { wuyuOpenFeature(clickableFeature, activity) }
                            }
                        }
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
    GlassScrollScaffold(title = "内部服务", onBack = onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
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
    GlassScrollScaffold(title = entry.title, onBack = onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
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
    GlassScrollScaffold(title = "扩展包", onBack = onBack) { insets, list, _ ->
        LazyColumn(list, contentPadding = insets) {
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
