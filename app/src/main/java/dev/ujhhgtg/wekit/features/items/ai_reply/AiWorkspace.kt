package dev.ujhhgtg.wekit.features.items.ai_reply

import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Extension
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageContextMenuApi
import dev.ujhhgtg.wekit.ui.utils.ExtensionIcon
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.models.IWeContact
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AiWorkspace : ClickableFeature(), dev.ujhhgtg.wekit.features.api.ui.WeChatMessageContextMenuApi.IMenuItemsProvider {
    override val technicalId = "AI整理工作台"
    override val nameRes = R.string.wuyu138_ai_workspace_name
    override val descriptionRes = R.string.wuyu138_ai_workspace_desc
    override val categoryIds = listOf(FeatureCategoryIds.CONTACTS_GROUPS, FeatureCategoryIds.CHAT)
    private var autoProfiles by KvStore.prefOption("wuyu138_auto_profiles", false)
    private var worker: CoroutineScope? = null
    @Volatile private var backgroundStatus = "自动档案尚未运行"
    private fun selected(account: String) = KvStore.getStringOrDef("wuyu138_ai_selected.$account", "").orEmpty().lines().filter(String::isNotBlank).toSet()
    override fun onEnable() {
        WeChatMessageContextMenuApi.addProvider(this)
        worker = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            backgroundStatus = "自动整理已停止：${error.javaClass.simpleName}；修正配置后重新开启"
        }).also { scope -> scope.launch {
            while (isActive) {
                delay(60_000)
                if (!autoProfiles || !isEnabled || !AiReplySettings.load().ready) continue
                val account = WeApi.selfWxId; if (account.isBlank()) continue
                val db = WeDatabaseApi.db
                for (peer in selected(account).filterNot { it.endsWith("@chatroom") }.take(20)) {
                    if (!autoProfiles || !isEnabled || WeApi.selfWxId != account || WeDatabaseApi.db !== db) break
                    try { backgroundStatus = AiWorkspaceEngine.profile(account, db, peer) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { backgroundStatus = "自动整理失败：${error.javaClass.simpleName}" }
                    delay(2000)
                }
                delay(540_000)
            }
        } }
    }
    override fun onDisable() { WeChatMessageContextMenuApi.removeProvider(this); worker?.cancel(); worker = null; backgroundStatus = "自动档案已停止" }

    override fun getMenuItems() = listOf(WeChatMessageContextMenuApi.MenuItem(
        id = 778139, text = "AI 整理 / 备注", drawable = ExtensionIcon, imageVector = MaterialSymbols.Outlined.Extension,
        isSupported = { it.talker.isNotBlank() && !it.isOfficialAccount },
        multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Unsupported,
        onClick = { _, chatting, message ->
            val account = WeApi.selfWxId
            val peer = message.talker
            val text = message.actualContent.take(50000)
            dev.ujhhgtg.wekit.activity.TransparentActivity.launch(chatting.activity) {
                if (account == WeApi.selfWxId) showWorkspace(this, peer, text, true) else finish()
            }
        },
    ))
    override fun onClick(context: ComponentActivity) = showWorkspace(context)
    private fun showWorkspace(context: ComponentActivity, initialPeer: String? = null, initialText: String = "", finishOnDismiss: Boolean = false) = showComposeDialog(context) {
        DisposableEffect(Unit) { onDispose { if (finishOnDismiss) context.finish() } }

        val account = remember { WeApi.selfWxId }; val db = remember { WeDatabaseApi.db }
        val scope = rememberCoroutineScope()
        var contacts by remember { mutableStateOf<List<IWeContact>>(emptyList()) }
        var selection by remember { mutableStateOf(initialPeer?.let { setOf(it) } ?: selected(account)) }
        var choose by remember { mutableStateOf(false) }
        var mode by remember { mutableStateOf("日报") }
        var automatic by remember { mutableStateOf(autoProfiles) }
        var busy by remember { mutableStateOf(false) }
        var job by remember { mutableStateOf<Job?>(null) }
        var status by remember { mutableStateOf("先选择会话；生成时读取该会话记录并提交到当前 AI 接口。档案、总结和任务只保存在本机。") }
        var reports by remember { mutableStateOf(emptyList<AiWorkspaceStore.Report>()) }
        var profiles by remember { mutableStateOf(emptyList<AiWorkspaceStore.Profile>()) }
        var tasks by remember { mutableStateOf(emptyList<AiWorkspaceStore.Task>()) }
        var opened by remember { mutableStateOf("") }
        var revision by remember { mutableIntStateOf(0) }
        var historyKind by remember { mutableStateOf("全部") }
        var tool by remember { mutableStateOf("长文整理") }
        var input by remember { mutableStateOf(initialText) }
        var image by remember { mutableStateOf<Uri?>(null) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { image = it }
        val date = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
        fun copy(text: String) { (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AI 整理结果", text)); status = "已复制" }
        fun run(action: suspend () -> Unit) {
            busy = true
            job = scope.launch {
                try { AiWorkspaceEngine.guard(account, db); action(); revision++ }
                catch (cancelled: CancellationException) { status = "任务已停止"; throw cancelled }
                catch (error: Exception) { status = "处理失败：${error.message ?: error.javaClass.simpleName}" }
                finally { busy = false; job = null }
            }
        }
        LaunchedEffect(revision) {
            try {
                val data = withContext(Dispatchers.IO) {
                    AiWorkspaceEngine.guard(account, db)
                    Triple(AiWorkspaceStore.profiles(account), AiWorkspaceStore.reports(account), AiWorkspaceStore.tasks(account))
                }
                AiWorkspaceEngine.guard(account, db); profiles = data.first; reports = data.second; tasks = data.third
                if (contacts.isEmpty()) contacts = withContext(Dispatchers.IO) { WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups() }
            } catch (cancelled: CancellationException) { throw cancelled }
              catch (error: Exception) { status = "本机资料读取失败：${error.javaClass.simpleName}" }
        }
        if (choose) ContactsSelector("AI 使用的会话（最多 20 个）", contacts, selection, { choose = false }) { value ->
            if (value.size > 20) status = "最多选择 20 个会话"
            else if (account != WeApi.selfWxId) status = "账号已切换，请重新打开"
            else { selection = value; KvStore.putString("wuyu138_ai_selected.$account", value.joinToString("\n")) }
            choose = false
        } else AlertDialogContent(title = { Text("AI 整理工作台") }, text = { LazyColumn {
            item { SegmentedColumn(title = "连接与范围") {
                item { BaseWidget(title = "AI 接口配置", description = "${AiReplySettings.selectedName} · ${AiReplySettings.load().protocol}", enabled = !busy,
                    onClick = { showAiSettings(context, R.string.wuyu138_ai_workspace_name, { backgroundStatus }) }) }
                item { BaseWidget(title = "选择会话 · ${selection.size}/20", enabled = !busy, onClick = { choose = true }) }
                item { SwitchWidget(title = "自动增量整理好友档案", description = "功能开启后每 10 分钟检查所选单聊，仅读取尚未整理的消息", checked = automatic,
                    onCheckedChange = { automatic = it; autoProfiles = it }) }
                item { BaseWidget(title = backgroundStatus, onClick = { revision++ }) }
            } }
            item { SegmentedColumn(title = "记录整理") {
                AiWorkspaceEngine.modes.forEach { kind -> item { BaseWidget(title = "${if (mode == kind) "✓ " else ""}$kind", enabled = !busy, onClick = { mode = kind }) } }
                item { BaseWidget(title = if (busy) "处理中…" else "生成 $mode", description = "日报按当天、周报按近 7 天；每会话最多 500 条 / 42000 字，达到上限会注明", enabled = !busy && selection.isNotEmpty(), onClick = {
                    val chosen = selection.toList(); val kind = mode
                    run {
                        for ((index, peer) in chosen.withIndex()) {
                            status = "正在整理 ${index + 1}/${chosen.size}"
                            if (kind == "好友档案") status = AiWorkspaceEngine.profile(account, db, peer)
                            else opened = AiWorkspaceEngine.report(account, db, peer, kind).text
                        }
                        status = "整理完成；结果已保存，可在下方查看与删除"
                    }
                }) }
                if (busy) item { BaseWidget(title = "停止当前生成", onClick = { job?.cancel() }) }
            } }
            item { SegmentedColumn(title = "场景工具") {
                listOf("读图翻译", "长文整理", "AI 备注", "朋友圈写作", "朋友圈评论").forEach { kind -> item {
                    BaseWidget(title = "${if (tool == kind) "✓ " else ""}$kind", enabled = !busy, onClick = { tool = kind })
                } }
                item { TextFieldDialogWidget(title = "素材 / 需求", value = input, dialogTitle = "输入素材或需求", confirmLabel = "保存", dismissLabel = "取消", singleLine = false,
                    onValueChange = { input = it.take(50000) }) }
                if (tool == "读图翻译") item { BaseWidget(title = if (image == null) "选择图片" else "图片已选择，点击更换", description = "JPEG / PNG / WebP，最大 6 MB；使用支持图片的模型", enabled = !busy, onClick = { picker.launch("image/*") }) }
                item { BaseWidget(title = "生成$tool", enabled = !busy && (input.isNotBlank() || tool == "读图翻译" && image != null), onClick = {
                    val kind = tool; val text = input; val uri = if (kind == "读图翻译") image else null
                    run {
                        val picture = if (uri == null) null else withContext(Dispatchers.IO) {
                            val mime = context.contentResolver.getType(uri) ?: error("读取图片格式失败")
                            require(mime in setOf("image/jpeg", "image/png", "image/webp")) { "请选择 JPEG / PNG / WebP 图片" }
                            val bytes = context.contentResolver.openInputStream(uri)!!.use { source ->
                                val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
                                while (output.size() <= 6_000_000) {
                                    val count = source.read(buffer, 0, minOf(buffer.size, 6_000_001 - output.size()))
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                }
                                output.toByteArray()
                            }
                            require(bytes.size <= 6_000_000) { "图片超过 6 MB" }
                            Base64.encodeToString(bytes, Base64.NO_WRAP) to mime
                        }
                        val instruction = when (kind) {
                            "读图翻译" -> "准确识别图片文字并翻译为中文，保留原有段落、表格和数字。模糊区域标未识别，不编造。"
                            "AI 备注" -> "根据提供的关系与特征给出 5 个简洁、易检索的联系人备注候选及含义，仅输出候选，不推断未提供的个人信息。"
                            "朋友圈写作" -> "根据素材写 3 版自然的朋友圈文案：简短、生活感、正式。不要虚构经历。"
                            "朋友圈评论" -> "根据朋友圈内容和关系背景给出 5 条自然简短的评论候选，不虚构双方经历。"
                            else -> "梳理长文的摘要、结构、关键事实、待办和待确认内容。引用原文依据，保留重要数字。"
                        }
                        val result = AiReplyClient.generate(AiReplySettings.load(), text.ifBlank { "请识别并翻译这张图片。" }, instruction, picture?.first, picture?.second ?: "image/jpeg")
                        AiWorkspaceEngine.guard(account, db)
                        withContext(Dispatchers.IO) { AiWorkspaceStore.addReport(account, AiWorkspaceStore.Report(kind = kind, peer = "手动素材", text = result, from = 0, through = 0)) }
                        opened = result; status = "已生成，可复制使用"
                    }
                }) }
            } }
            if (opened.isNotBlank()) item { SegmentedColumn(title = "当前结果") {
                item { BaseWidget(title = "复制结果", onClick = { copy(opened) }) }
                item { BaseWidget(title = "收起", onClick = { opened = "" }) }
                item { BaseItemContainer { Text(opened) } }
            } }
            item { SegmentedColumn(title = "好友档案 · ${profiles.size}") {
                profiles.forEach { profile -> item {
                    BaseWidget(title = contacts.find { it.wxId == profile.peer }?.displayName ?: profile.peer,
                        description = date.format(Date(profile.time)), onClick = { opened = profile.text })
                }; item { BaseWidget(title = "删除该好友档案", enabled = !busy, onClick = { run { withContext(Dispatchers.IO) { AiWorkspaceStore.removeProfile(account, profile.peer) }; opened = "" } }) } }
            } }
            item { SegmentedColumn(title = "工作群任务 · ${tasks.size}") {
                item { TextFieldDialogWidget(title = "新建任务（先选一个群）", value = "", dialogTitle = "任务名称", confirmLabel = "创建", dismissLabel = "取消", onValueChange = { title ->
                    val group = selection.singleOrNull()?.takeIf { it.endsWith("@chatroom") }
                    if (group == null) status = "新建任务时请选择一个群聊" else run { withContext(Dispatchers.IO) { AiWorkspaceStore.saveTask(account, AiWorkspaceStore.Task(group = group, title = title.trim().take(300))) } }
                }) }
                tasks.forEach { task ->
                    item { BaseWidget(title = "${task.progress}% · ${task.title}", description = "${task.group}\n负责人 ${task.owner.ifBlank { "待定" }} · 截止 ${task.due.ifBlank { "待定" }}\n${task.goal}", onClick = { opened = "${task.title}\n目标：${task.goal}\n依据：${task.source}" }) }
                    item { AiTextSetting("修改目标 / 负责人 / 截止时间（三行）", "${task.goal}\n${task.owner}\n${task.due}") { value ->
                        val lines = value.lines(); run { withContext(Dispatchers.IO) { AiWorkspaceStore.saveTask(account, task.copy(goal = lines.getOrElse(0) { "" }.take(1000), owner = lines.getOrElse(1) { "" }.take(100), due = lines.getOrElse(2) { "" }.take(100), updated = System.currentTimeMillis())) } }
                    } }
                    item { BaseWidget(title = if (task.progress == 100) "重新打开任务" else "更新进度 +25%", enabled = !busy, onClick = { run { withContext(Dispatchers.IO) {
                        AiWorkspaceStore.saveTask(account, task.copy(progress = if (task.progress == 100) 0 else (task.progress + 25).coerceAtMost(100), updated = System.currentTimeMillis()))
                    } } }) }
                    item { BaseWidget(title = "删除任务", enabled = !busy, onClick = { run { withContext(Dispatchers.IO) { AiWorkspaceStore.removeTask(account, task.id) } } }) }
                }
            } }
            item { SegmentedColumn(title = "总结与工具历史 · ${reports.size}/60") {
                item { BaseWidget(title = "筛选：$historyKind", onClick = { historyKind = if (historyKind == "全部") "日报" else "全部" }) }
                reports.filter { historyKind == "全部" || it.kind == historyKind }.forEach { report ->
                    item { BaseWidget(title = "${report.kind} · ${date.format(Date(report.time))}", description = contacts.find { it.wxId == report.peer }?.displayName ?: report.peer, onClick = { opened = report.text }) }
                    item { BaseWidget(title = "删除这份${report.kind}", enabled = !busy, onClick = { run { withContext(Dispatchers.IO) { AiWorkspaceStore.removeReport(account, report.id) }; opened = "" } }) }
                }
            } }
            item { Text(status) }
        } }, dismissButton = { TextButton(onDismiss) { Text(if (busy) "关闭并停止生成" else "关闭") } })
    }
}
