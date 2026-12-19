package dev.ujhhgtg.wekit.features.items.scripting_java

import android.content.ContentValues
import androidx.activity.ComponentActivity
import bsh.Interpreter
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexMethod
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import dev.ujhhgtg.wekit.features.api.core.WeMessageApi
import dev.ujhhgtg.wekit.features.api.ui.WeChatInputBarMenuApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.extensions.ExtensionPackDialogs
import dev.ujhhgtg.wekit.extensions.ScriptDepsPack
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.getTopMostActivity
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import dev.ujhhgtg.wekit.utils.fs.ScriptStorageMigration
import dev.ujhhgtg.wekit.utils.serialization.XmlUtils.extractXmlAttr
import dev.ujhhgtg.wekit.utils.serialization.XmlUtils.extractXmlTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import me.hd.wauxv.data.bean.MsgInfoBean
import me.hd.wauxv.data.bean.PayMsgBean
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.deleteIfExists
import kotlin.io.path.div
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

object JavaScriptingHook : ClickableFeature(), IResolveDex, WeDatabaseListenerApi.IUpdateListener, WeDatabaseListenerApi.IInsertListener {

    override val technicalId = "脚本引擎 (Java)"
    override val nameRes = R.string.feature_java_scripting_hook_name
    override val categoryIds = listOf(FeatureCategoryIds.SCRIPTING_JAVA)
    override val descriptionRes = R.string.feature_java_scripting_hook_description

    private const val TAG = "JavaScriptingHook"
    val scriptsDirectory: Path get() = KnownPaths.javaScripts
    val scripts = ConcurrentHashMap<String, JavaPlugin>()
    private val lifecycleLock = Any()
    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private var engineEnabled = false
    private var lifecycleGeneration = 0L
    private val errors = ConcurrentHashMap<String, String>()
    private val mutableEntries = kotlinx.coroutines.flow.MutableStateFlow<List<ScriptEntry>>(emptyList())
    val entries: kotlinx.coroutines.flow.StateFlow<List<ScriptEntry>> = mutableEntries

    data class ScriptEntry(
        val dir: Path,
        val info: JavaPluginInfo,
        val enabled: Boolean,
        val loaded: Boolean,
        val error: String? = null,
        val valid: Boolean = true,
    )

    private val methodPayMsg by dexMethod {
        matcher {
            usingEqStrings("[onRecv PayerMsg]，newMsg.msgType：%s")
        }
    }

    override fun onEnable() {
        val generation = synchronized(lifecycleLock) { engineEnabled = true; ++lifecycleGeneration }
        WeDatabaseListenerApi.addListener(this)

        WeMessageApi.methodMsgInfoHandleApiInsertMessage.hookAfter {
            val msgObj = args[0] ?: return@hookAfter
            val msgBean = MsgInfoBean(msgObj)
            JavaEngine.executeAllOnHandleMsg(scripts, msgBean)
        }

        WeChatInputBarMenuApi.methodSendMessage.hookBefore {
            val chatFooter = thisObject!!.reflekt().firstField {
                type = ChatFooter::class
            }.get()!! as ChatFooter
            val text = chatFooter.lastText
            JavaEngine.executeAllOnClickSendBtn(scripts, this, text)
        }

        methodPayMsg.hookBefore {
            val g2Var = args[0] ?: return@hookBefore
            val payMsgBean = PayMsgBean(g2Var)
            JavaEngine.executeAllOnRecvPayMsg(scripts, payMsgBean)
        }

        scope.launch {
            synchronized(lifecycleLock) {
                if (generation == lifecycleGeneration && engineEnabled) {
                    runCatching { reloadAll() }.onFailure { WeLogger.e(TAG, "script startup failed", it) }
                }
            }
        }

        if (!ScriptDepsPack.isInstalled()) {
            getTopMostActivity(allowPaused = true)?.let { activity ->
                ExtensionPackDialogs.suggestInstall(activity, ScriptDepsPack)
            }
        }
    }

    override fun onClick(context: ComponentActivity) = showJavaScriptsDialog(context)

    fun refresh(): List<ScriptEntry> = synchronized(lifecycleLock) {
        val directories = scriptsDirectory.listDirectoryEntries()
            .filter { it.isDirectory() && !it.name.startsWith('.') }
            .sortedBy { it.name }
        val names = directories.map { it.name }.toSet()
        scripts.keys.filter { it !in names }.forEach(::unload)
        mutableEntries.value = directories.map { dir ->
            val metadata = runCatching {
                require((dir / "main.java").toFile().isFile) { "缺少 main.java" }
                JavaPlugin.parseInfoProp((dir / "info.prop").readText())
            }
            ScriptEntry(
                dir = dir,
                info = metadata.getOrElse { JavaPluginInfo(dir.name) },
                enabled = isScriptEnabled(dir),
                loaded = scripts.containsKey(dir.name),
                error = metadata.exceptionOrNull()?.message ?: errors[dir.name],
                valid = metadata.isSuccess,
            )
        }
        mutableEntries.value
    }

    fun isScriptEnabled(scriptDir: Path): Boolean =
        (scriptDir / ScriptStorageMigration.ENABLED).exists() &&
            !(scriptDir / ScriptStorageMigration.DISABLED).exists()

    fun setScriptEnabled(scriptDir: Path, enabled: Boolean) = synchronized(lifecycleLock) {
        require(scriptDir.parent == scriptsDirectory) { "脚本目录不在管理目录中" }
        if (enabled) {
            (scriptDir / ScriptStorageMigration.ENABLED).writeText("1\n")
            (scriptDir / ScriptStorageMigration.DISABLED).deleteIfExists()
            if (engineEnabled && isActive) load(scriptDir)
        } else {
            (scriptDir / ScriptStorageMigration.DISABLED).writeText("1\n")
            (scriptDir / ScriptStorageMigration.ENABLED).deleteIfExists()
            unload(scriptDir.name)
        }
        refresh()
    }

    fun reload(name: String) = synchronized(lifecycleLock) {
        require(name.isNotBlank() && '/' !in name && '\\' !in name && name != "." && name != "..")
        val cleaned = unload(name)
        val dir = scriptsDirectory / name
        if (cleaned && engineEnabled && isActive && isScriptEnabled(dir)) load(dir)
        refresh()
    }

    fun requestReload(name: String) { scope.launch { reload(name) } }

    fun reportError(name: String, error: Throwable) {
        errors[name] = error.stackTraceToString()
        mutableEntries.update { entries -> entries.map { if (it.dir.name == name) it.copy(error = errors[name]) else it } }
    }

    fun reloadAll() = synchronized(lifecycleLock) {
        val scanned = refresh()
        scanned.forEach { entry ->
            val cleaned = unload(entry.dir.name)
            if (cleaned && engineEnabled && isActive && entry.enabled) load(entry.dir)
        }
        refresh()
    }

    private fun load(dir: Path) {
        if (scripts.containsKey(dir.name)) return
        errors.remove(dir.name)
        var plugin: JavaPlugin? = null
        try {
            require(!java.nio.file.Files.isSymbolicLink(dir)) { "脚本目录包含符号链接" }
            plugin = JavaPlugin(
                name = dir.name,
                dir = dir,
                info = JavaPlugin.parseInfoProp((dir / "info.prop").readText()),
                content = (dir / "main.java").readText(),
                interpreter = Interpreter(null, ""),
            )
            JavaEngine.load(plugin)
            scripts[dir.name] = plugin
        } catch (error: Throwable) {
            plugin?.let { JavaEngine.unload(it) }
            errors[dir.name] = error.stackTraceToString()
            WeLogger.e(TAG, "加载脚本失败：" + dir.name, error)
        }
    }

    private fun unload(name: String): Boolean {
        val plugin = scripts.remove(name) ?: return true
        val cleanupErrors = JavaEngine.unload(plugin)
        if (cleanupErrors.isNotEmpty()) {
            errors[name] = cleanupErrors.joinToString("\n") { it.stackTraceToString() }
        } else {
            errors.remove(name)
        }
        return cleanupErrors.isEmpty()
    }

    override fun onDisable() {
        synchronized(lifecycleLock) {
            engineEnabled = false
            lifecycleGeneration++
            scripts.keys.toList().forEach(::unload)
            mutableEntries.value = mutableEntries.value.map { it.copy(loaded = false, error = errors[it.dir.name]) }
        }
        WeDatabaseListenerApi.removeListener(this)
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (table == "fmessage_msginfo") {
            val isSend = values.getAsInteger("isSend") ?: 0
            if (isSend == 0) {
                val msgContent = values.getAsString("msgContent") ?: ""
                val fromusername = extractXmlAttr(msgContent, "encryptusername").takeIf { it.isNotEmpty() }
                    ?: extractXmlAttr(msgContent, "fromusername").takeIf { it.isNotEmpty() }
                    ?: extractXmlTag(msgContent, "fromusername")
                val ticket = extractXmlAttr(msgContent, "ticket").takeIf { it.isNotEmpty() }
                    ?: extractXmlTag(msgContent, "ticket")
                val sceneStr = extractXmlAttr(msgContent, "scene").takeIf { it.isNotEmpty() }
                    ?: extractXmlTag(msgContent, "scene")
                val scene = sceneStr.toIntOrNull() ?: 0

                JavaEngine.executeAllOnNewFriend(scripts, fromusername, ticket, scene)
            }
        }
    }

    override fun onUpdate(
        table: String,
        values: ContentValues,
        whereClause: String?,
        whereArgs: Array<String>?,
        conflictAlgorithm: Int
    ) {
        if (table != "chatroom") return
        val chatroomName = values.getAsString("chatroomname") ?: return
        val memberCount = values.getAsInteger("memberCount") ?: return
        val memberlist = values.getAsString("memberlist") ?: return
        if (memberlist.isBlank()) return

        val cursor = WeDatabaseApi.rawQuery(
            "SELECT memberlist, memberCount FROM chatroom WHERE chatroomname = ?",
            arrayOf(chatroomName)
        )
        if (cursor.moveToFirst()) {
            val oldMemberCount = cursor.getInt(cursor.getColumnIndexOrThrow("memberCount"))
            val oldMemberListStr = cursor.getString(cursor.getColumnIndexOrThrow("memberlist"))
            cursor.close()

            if (oldMemberCount == 0 || oldMemberListStr.isNullOrBlank()) return

            val oldMembers = oldMemberListStr.split(";").filter { it.isNotBlank() }.toSet()
            val newMembers = memberlist.split(";").filter { it.isNotBlank() }.toSet()

            if (memberCount > oldMemberCount) {
                val joined = newMembers - oldMembers
                joined.forEach { userWxid ->
                    val nickname = WeDatabaseApi.getDisplayName(userWxid)
                    JavaEngine.executeAllOnMemberChange(scripts, "join", chatroomName, userWxid, nickname)
                }
            } else if (memberCount < oldMemberCount) {
                val left = oldMembers - newMembers
                left.forEach { userWxid ->
                    val nickname = WeDatabaseApi.getDisplayName(userWxid)
                    JavaEngine.executeAllOnMemberChange(scripts, "left", chatroomName, userWxid, nickname)
                }
            }
        }
    }
}
