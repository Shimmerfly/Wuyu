package dev.ujhhgtg.wekit.features.items.scripting_java

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.scripting_python.plugin.PythonPluginManager
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.lazySegmentedItems
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Own read-only catalog client. Packages use the existing importers and start disabled. */
object WuyuScriptMarket : ClickableFeature() {
    override val technicalId = "脚本目录"
    override val nameRes = R.string.wuyu135_script_market_name
    override val descriptionRes = R.string.wuyu135_script_market_description
    override val categoryIds = listOf(FeatureCategoryIds.SCRIPTING_JAVA, FeatureCategoryIds.SCRIPTING_PYTHON)
    override val noSwitchWidget = true
    var serviceUrl by KvStore.prefOption("wuyu135_script_catalog", "https://hchat.103.97.179.142.sslip.io")

    data class Entry(val id: String, val title: String, val version: String, val description: String,
        val files: Map<String, ByteArray> = emptyMap(), val bundled: Boolean = false)

    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build()
    private val installLock = Any()

    fun bundledEntries(): List<Entry> = listOf(
        Entry("wuyu_java_lifecycle", "Java 生命周期自检", "1.0", "启停时记录日志，检查脚本加载和卸载。", mapOf(
            "info.prop" to "name=Wuyu Java 生命周期自检\nversion=1.0\nauthor=Wuyu\n".toByteArray(),
            "main.java" to "void onLoad() { log(\"Wuyu Java loaded\"); }\nvoid onUnload() { log(\"Wuyu Java unloaded\"); }\n".toByteArray(),
        ), true),
        Entry("wuyu_python_lifecycle", "Python 生命周期自检", "1.0", "检查 Python 扩展启动、日志与卸载回调。", mapOf(
            "plugin.json" to """{"schema":1,"id":"wuyu_python_lifecycle","name":"Wuyu Python 生命周期自检","version":"1.0","author":"Wuyu","entry":"main"}""".toByteArray(),
            "main.py" to "def setup(ctx):\n    ctx.log.info('Wuyu Python loaded')\n    ctx.defer(lambda: ctx.log.info('Wuyu Python unloaded'))\n".toByteArray(),
        ), true),
    )

    private suspend fun request(base: String, id: String? = null): JSONObject {
        val url = base.trim().toHttpUrl().newBuilder().apply {
            require(build().isHttps) { "目录地址需要 HTTPS" }
            addPathSegment("v1").addPathSegment("plugins")
            if (id == null) addQueryParameter("limit", "100").addQueryParameter("sort", "latest")
            else addPathSegment(id)
        }.build()
        val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
        val raw: String = suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val text = response.use {
                            check(it.isSuccessful) { "目录请求失败：HTTP ${it.code}" }
                            it.body.byteStream().use { input ->
                                val output = java.io.ByteArrayOutputStream()
                                val buffer = ByteArray(8192)
                                while (true) {
                                    if (!continuation.isActive) return
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    check(output.size() + n <= 16 * 1024 * 1024) { "目录响应超过 16 MiB" }
                                    output.write(buffer, 0, n)
                                }
                                output.toString(Charsets.UTF_8.name())
                            }
                        }
                        if (continuation.isActive) continuation.resume(text)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }
        return withContext(Dispatchers.Default) {
            JSONObject(raw).also { check(it.optBoolean("ok")) { "目录服务返回失败：${it.opt("error")}" } }
        }
    }

    private fun parse(source: JSONObject, withFiles: Boolean): Entry {
        val id = source.optString("remotePluginId").ifBlank { source.optString("pluginId").ifBlank { source.getString("id") } }
        val version = source.optJSONObject("latestVersion") ?: source.optJSONObject("snapshot")
        val files = linkedMapOf<String, ByteArray>()
        if (withFiles) {
            val array = source.getJSONArray("files")
            require(array.length() in 1..256) { "脚本文件数量异常" }
            var total = 0L
            for (i in 0 until array.length()) {
                val file = array.getJSONObject(i)
                val name = file.getString("name")
                require('\\' !in name && ':' !in name && name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "脚本路径异常" }
                val data = when (file.optString("encoding", "utf8")) {
                    "utf8" -> file.getString("content").toByteArray(Charsets.UTF_8)
                    "base64" -> android.util.Base64.decode(file.getString("content"), android.util.Base64.DEFAULT)
                    else -> error("脚本编码不受支持")
                }
                total += data.size
                require(data.size <= 8 * 1024 * 1024 && total <= 12 * 1024 * 1024) { "脚本文件过大" }
                require(data.size.toLong() == file.getLong("size")) { "脚本大小校验失败" }
                val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
                require(hash.equals(file.getString("sha256"), true)) { "脚本 SHA-256 校验失败" }
                require(files.put(name, data) == null) { "脚本文件重复" }
            }
            require(("main.java" in files && "info.prop" in files) || "plugin.json" in files) { "目录包缺少 Java/Python 元数据" }
        }
        return Entry(id, source.optString("displayName").ifBlank { source.optString("name", id) },
            version?.optString("versionName").orEmpty(), source.optString("description").ifBlank { source.optString("releaseNotes") }, files)
    }

    private fun install(activity: ComponentActivity, entry: Entry): String = synchronized(installLock) {
        val archive = File.createTempFile("wuyu-script-", ".zip", activity.cacheDir)
        try {
            ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                entry.files.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            }
            if ("plugin.json" in entry.files) PythonPluginManager.importPlugin(archive)
            else {
                val stableId = if (entry.bundled) entry.id else "catalog_" + MessageDigest.getInstance("SHA-256")
                    .digest(entry.id.toByteArray()).take(10).joinToString("") { "%02x".format(it) }
                JavaScriptFiles.import(KnownPaths.javaScripts.toFile(), archive, stableId).name.also { JavaScriptingHook.refresh() }
            }
        } finally { archive.delete() }
    }

    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        val scope = rememberCoroutineScope()
        var base by remember { mutableStateOf(serviceUrl) }
        var entries by remember { mutableStateOf(bundledEntries()) }
        var selected by remember { mutableStateOf<Entry?>(null) }
        var message by remember { mutableStateOf("内置自检可离线安装；公共目录需联网刷新。") }
        var task by remember { mutableStateOf<Job?>(null) }
        var busy by remember { mutableStateOf(false) }
        var installing by remember { mutableStateOf(false) }
        SideEffect { dialog.setCancelable(!installing) }
        fun action(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            task = scope.launch {
                try { block() }
                catch (error: CancellationException) { message = "已取消"; throw error }
                catch (error: Exception) { message = error.message ?: error.javaClass.simpleName }
                finally { busy = false }
            }
        }
        AlertDialogContent(title = { Text("Wuyu 脚本目录") }, text = {
            Column {
                OutlinedTextField(value = base, enabled = !busy, onValueChange = { base = it }, singleLine = true,
                    label = { Text("公共目录 HTTPS 地址") }, modifier = Modifier.fillMaxWidth())
                Row {
                    TextButton(enabled = !busy, onClick = { action {
                        val response = request(base)
                        val remote = withContext(Dispatchers.Default) {
                            val array = response.optJSONArray("data") ?: response.getJSONObject("data").getJSONArray("items")
                            (0 until array.length()).map { parse(array.getJSONObject(it), false) }.distinctBy { it.id }
                        }
                        entries = bundledEntries() + remote
                        serviceUrl = base.trim()
                        selected = null
                        message = "已加载 ${remote.size} 个公共目录条目"
                    } }) { Text("刷新目录") }
                    TextButton(enabled = busy && !installing, onClick = { task?.cancel() }) { Text("取消") }
                }
                Text(message)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    lazySegmentedItems(entries, key = { "${it.bundled}:${it.id}" }) { entry ->
                        BaseWidget(title = entry.title, description = "${entry.version} · ${if (entry.bundled) "内置" else "公共目录"}", enabled = !busy,
                            onClick = { action {
                                selected = if (entry.bundled) entry else {
                                    val response = request(serviceUrl, entry.id)
                                    withContext(Dispatchers.Default) { parse(response.getJSONObject("data"), true) }
                                }
                                message = selected!!.description.ifBlank { "已校验脚本文件，请检查预览后安装。" }
                            } })
                    }
                }
                selected?.let { entry ->
                    Text("${entry.title} · ${entry.files.size} 个文件")
                    val preview = remember(entry) {
                        val source = entry.files["main.java"] ?: entry.files["main.py"]
                        source?.let { String(it, 0, minOf(it.size, 2400), Charsets.UTF_8).take(800) }
                            ?: entry.files.keys.joinToString("\n")
                    }
                    Text(preview, maxLines = 9)
                    TextButton(enabled = !busy, onClick = { action {
                        installing = true
                        message = "正在安装…"
                        try {
                            withContext(NonCancellable) {
                                val id = withContext(Dispatchers.IO) { install(context, entry) }
                                message = "已安装 $id；请在对应脚本引擎中启用。"
                                selected = null
                            }
                        } finally { installing = false }
                    } }) { Text("安装此脚本") }
                }
            }
        }, confirmButton = { TextButton(enabled = !installing, onClick = onDismiss) { Text("完成") } })
    }
}
