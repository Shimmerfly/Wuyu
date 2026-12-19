package dev.ujhhgtg.wekit.features.items.chat

import android.content.ContentValues
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.*
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageViewApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import dev.ujhhgtg.wekit.utils.fs.moveReplacing
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Proactive local archive. Restoration uses a fresh host lookup, never a saved arbitrary path. */
object VoiceRecallRescue : ClickableFeature(), WeDatabaseListenerApi.IInsertListener,
    WeChatMessageViewApi.ICreateViewListener, WeXmlParserApi.IAfterParseListener {
    override val technicalId = "语音撤回救援"
    override val nameRes = R.string.wuyu138_voice_rescue_name
    override val descriptionRes = R.string.wuyu138_voice_rescue_desc
    override val categoryIds = listOf(FeatureCategoryIds.CHAT)
    private var worker: CoroutineScope? = null
    private var queue = Channel<Request>(64)
    private val pending = HashSet<String>()
    private val filesMutex = kotlinx.coroutines.sync.Mutex()
    private val deleted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var status = "归档本机已下载的语音，最多 100 条 / 100 MiB；配合防撤回保留消息行"
    private data class Request(val account: String, val db: Any, val id: Long, val restore: Boolean)
    private data class Row(val id: Long, val talker: String, val time: Long, val imagePath: String)
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun directory(account: String): File = KnownPaths.moduleRoot.resolve("voice-rescue").resolve(hash(account)).toFile().also { check(it.isDirectory || it.mkdirs()) }
    private fun valid(r: Request) = isActive && isEnabled && r.account == WeApi.selfWxId && r.db === WeDatabaseApi.db
    private fun row(id: Long): Row? = WeDatabaseApi.rawQuery("SELECT talker,createTime,imgPath FROM message WHERE msgSvrId=? AND type=34 LIMIT 1", arrayOf(id)).use {
        if (!it.moveToFirst()) null else Row(id, it.getString(0), it.getLong(1), it.getString(2).orEmpty())
    }
    private fun schedule(id: Long, restore: Boolean) {
        if (!isActive || !isEnabled || id <= 0) return
        val account = WeApi.selfWxId; if (account.isBlank()) return
        val key = "$account|$id|$restore"
        synchronized(pending) { if (!pending.add(key)) return }
        if (queue.trySend(Request(account, WeDatabaseApi.db, id, restore)).isFailure) {
            synchronized(pending) { pending.remove(key) }; status = "语音队列已满，本条跳过"
        }
    }
    override fun onEnable() {
        queue = Channel(64); synchronized(pending) { pending.clear() }
        worker = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope -> scope.launch {
            for (r in queue) {
                try {
                    if (!valid(r)) continue
                    filesMutex.withLock {
                        if ("${r.account}|${r.id}" !in deleted) {
                            if (r.restore) { delay(1200); if (valid(r)) restore(r) }
                            else archive(r)
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                  catch (error: Exception) { status = "语音处理失败：${error.javaClass.simpleName}"; WeLogger.e("VoiceRecallRescue", status, error) }
                finally { synchronized(pending) { pending.remove("${r.account}|${r.id}|${r.restore}") } }
            }
        } }
        WeDatabaseListenerApi.addListener(this); WeChatMessageViewApi.addListener(this); WeXmlParserApi.addListener(this)
    }
    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this); WeChatMessageViewApi.removeListener(this); WeXmlParserApi.removeListener(this)
        queue.close(); worker?.cancel(); worker = null; synchronized(pending) { pending.clear() }
    }
    override fun onInsert(table: String, values: ContentValues) {
        if (table == "message" && values.getAsInteger("type") == 34) schedule(values.getAsLong("msgSvrId") ?: 0, false)
    }
    override fun onCreateView(param: HookParam, view: View) {
        val msg = WeChatMessageViewApi.getMsgInfoFromParam(param)
        if (msg.typeCode == 34) schedule(msg.serverId, false)
    }
    override fun onParse(param: HookParam, result: MutableMap<String, Any?>) {
        val xml = param.args[0] as? String ?: return
        if (!xml.contains("revokemsg")) return
        // Other anti-recall listeners may already clear sysmsg.type, but retain this exact ID.
        val id = result[".sysmsg.revokemsg.newmsgid"]?.toString()?.toLongOrNull() ?: return
        schedule(id, true)
    }
    private suspend fun archive(r: Request) {
        val entry = row(r.id) ?: return
        if (entry.imagePath.isBlank()) return
        val folder = directory(r.account); val output = File(folder, "${entry.id}.voice")
        if (output.isFile) return
        for (attempt in 0 until 4) {
            if (!valid(r)) return
            val source = File(WeMessageApi.getVoiceFullPath(entry.imagePath))
            if (source.isFile && source.length() in 1..5_242_880) {
                val expectedLength = source.length(); val expectedTime = source.lastModified()
                delay(250) // Do not archive an in-progress download.
                if (source.length() == expectedLength && source.lastModified() == expectedTime && valid(r)) {
                    val stage = File(folder, "${entry.id}.tmp")
                    try {
                        source.copyTo(stage, true)
                        check(stage.length() == expectedLength && source.length() == expectedLength && source.lastModified() == expectedTime) { "语音仍在写入" }
                        if (!valid(r)) return
                        stage.toPath().moveReplacing(output.toPath())
                        File(folder, "${entry.id}.json").writeText(JSONObject().put("id", entry.id).put("talker", entry.talker)
                            .put("time", entry.time).put("imagePath", entry.imagePath).toString())
                        prune(folder); status = "语音已归档；${folder.listFiles { f -> f.extension == "voice" }?.size ?: 0}/100 条"
                    } finally { if (stage.exists()) check(stage.delete()) { "语音临时文件清理失败" } }
                    return
                }
            }
            delay(600)
        }
    }
    private fun restore(r: Request) {
        if (!valid(r)) return
        val current = row(r.id) ?: run { status = "消息行已被撤回改写，归档仍保留；需配合防撤回功能"; return }
        val folder = directory(r.account); val archived = File(folder, "${r.id}.voice"); val metadata = File(folder, "${r.id}.json")
        check(archived.isFile && metadata.isFile) { "这条语音尚未归档" }
        val saved = JSONObject(metadata.readText())
        check(saved.getString("talker") == current.talker && saved.getLong("time") == current.time && saved.getString("imagePath") == current.imagePath) { "消息身份已变化" }
        val target = File(WeMessageApi.getVoiceFullPath(current.imagePath)).canonicalFile
        if (target.isFile && target.length() > 0) { status = "原语音文件仍完整，无需恢复"; return }
        check(valid(r) && archived.length() in 1..5_242_880) { "账号或归档状态已变化" }
        check(target.parentFile!!.isDirectory) { "当前语音目录不存在" }
        // A completed sibling is linked atomically without replacing an active host download.
        // Existing empty files are left to the host; replacing them races its open file descriptor.
        check(!target.exists()) { "原路径已有空文件或下载占位，请等待下载结束后重试" }
        val stage = File.createTempFile("wuyu-voice-", ".tmp", target.parentFile)
        try {
            archived.inputStream().use { input -> stage.outputStream().use { input.copyTo(it) } }
            check(stage.length() == archived.length() && valid(r)) { "恢复期间账号或文件已变化" }
            android.system.Os.link(stage.absolutePath, target.absolutePath)
        } finally { check(stage.delete()) { "语音恢复临时文件清理失败" } }
        status = "原语音路径已恢复；重新点击语音播放"
    }
    private fun prune(folder: File) {
        val files = folder.listFiles { f -> f.extension == "voice" }!!.sortedByDescending(File::lastModified)
        var bytes = 0L
        files.forEachIndexed { index, file ->
            bytes += file.length()
            if (index >= 100 || bytes > 104_857_600) {
                check(file.delete()); val meta = File(folder, file.nameWithoutExtension + ".json"); if (meta.exists()) check(meta.delete())
            }
        }
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        val account = remember { WeApi.selfWxId }; val scope = rememberCoroutineScope()
        var records by remember { mutableStateOf(emptyList<Pair<Long, String>>()) }
        var result by remember { mutableStateOf(status) }; var revision by remember { mutableIntStateOf(0) }
        LaunchedEffect(revision) {
            try { records = withContext(Dispatchers.IO) {
                if (account.isBlank()) emptyList() else directory(account).listFiles { f -> f.extension == "json" }!!.sortedByDescending(File::lastModified).map {
                    val item = JSONObject(it.readText()); item.getLong("id") to "${SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(item.getLong("time")))} · ${item.getString("talker")}"
                }
            } } catch (cancelled: CancellationException) { throw cancelled }
              catch (error: Exception) { status = "归档读取失败：${error.javaClass.simpleName}" }
        }
        LaunchedEffect(Unit) { while (true) { result = status; delay(1000) } }
        AlertDialogContent(title = { Text("语音撤回救援") }, text = { LazyColumn {
            item { Text(result) }
            item { SegmentedColumn { item { BaseWidget(title = "刷新归档", onClick = { revision++ }) } } }
            items(records, key = { it.first }) { (id, title) -> SegmentedColumn {
                item { BaseWidget(title = title, description = "点击恢复到当前账号的原语音路径", onClick = { if (account == WeApi.selfWxId) schedule(id, true) }) }
                item { BaseWidget(title = "删除这条归档", onClick = { scope.launch {
                    try { withContext(Dispatchers.IO) { filesMutex.withLock { check(account == WeApi.selfWxId); val folder = directory(account)
                        deleted.add("$account|$id")
                        listOf("$id.voice", "$id.json").forEach { name -> val file = File(folder, name); if (file.exists()) check(file.delete()) }
                    } }; revision++ } catch (error: Exception) { status = "删除失败：${error.javaClass.simpleName}" }
                } }) }
            } }
        } }, dismissButton = { TextButton(onDismiss) { Text("关闭") } })
    }
}
