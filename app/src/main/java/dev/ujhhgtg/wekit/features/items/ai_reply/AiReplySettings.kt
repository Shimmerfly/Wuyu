package dev.ujhhgtg.wekit.features.items.ai_reply

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Serializable
data class AiConfiguration(val endpoint: String = "", val model: String = "", val key: String = "",
    val prompt: String = "请根据收到的消息，用自然、简短的中文回复。",
    val temperature: Double = 0.7, val maxTokens: Int = 600, val protocol: String = "openai") {
    val ready: Boolean get() {
        val url = endpoint.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null &&
            url.fragment == null && endpoint.length <= 2048 && model.isNotBlank() && model.length <= 128 &&
            key.isNotBlank() && key.length <= 4096 && key.all { it.code in 0x21..0x7e } &&
            prompt.isNotBlank() && prompt.length <= 4000 && temperature.isFinite() && temperature in 0.0..2.0 && maxTokens in 64..4096 &&
            protocol in setOf("openai", "responses", "anthropic", "gemini")
    }
}

object AiReplySettings {
    private var document by KvStore.prefOption("wuyu_ai_reply_configuration_v1", "{}")
    private var profilesDocument by KvStore.prefOption("wuyu138_ai_profiles", "[]")
    var selectedName by KvStore.prefOption("wuyu138_ai_selected_profile", "默认")
        private set
    var favoriteModels by KvStore.prefOption("wuyu138_ai_favorite_models", emptySet<String>())
        private set
    private val json = Json { ignoreUnknownKeys = true }
    fun load(): AiConfiguration = try { json.decodeFromString(document) }
        catch (_: Exception) { throw IllegalStateException("AI 本地配置格式错误，请重新填写") }
    @Serializable data class Profile(val name: String, val configuration: AiConfiguration)
    @Synchronized fun profiles(): List<Profile> {
        val stored = json.decodeFromString<List<Profile>>(profilesDocument)
        return if (stored.isEmpty()) listOf(Profile(selectedName, load())) else stored
    }
    @Synchronized fun save(value: AiConfiguration) {
        val all = profiles().filterNot { it.name == selectedName } + Profile(selectedName, value)
        profilesDocument = json.encodeToString(all)
        document = json.encodeToString(value)
    }
    @Synchronized fun saveAs(name: String, value: AiConfiguration) {
        val clean = name.trim()
        require(clean.length in 1..40) { "配置名为 1–40 个字符" }
        val all = profiles()
        require(all.none { it.name == clean }) { "已有同名配置" }
        require(all.size < 20) { "最多保存 20 份配置" }
        profilesDocument = json.encodeToString(all + Profile(clean, value))
        selectedName = clean
        document = json.encodeToString(value)
    }
    @Synchronized fun select(name: String): AiConfiguration {
        val value = profiles().single { it.name == name }.configuration
        selectedName = name
        document = json.encodeToString(value)
        return value
    }
    @Synchronized fun deleteSelected(): AiConfiguration {
        val all = profiles()
        require(all.size > 1) { "至少保留一份配置" }
        val remaining = all.filterNot { it.name == selectedName }
        profilesDocument = json.encodeToString(remaining)
        return select(remaining.first().name)
    }
    fun favorite(model: String) {
        require(model.isNotBlank() && model.length <= 128) { "请先填写模型" }
        require(favoriteModels.size < 30 || model in favoriteModels) { "最多收藏 30 个模型" }
        favoriteModels = favoriteModels + model
    }
    fun unfavorite(model: String) { favoriteModels = favoriteModels - model }
}

@Composable
fun AiTextSetting(title: String, value: String, password: Boolean = false, limit: Int = 4000,
    onChange: (String) -> Unit) {
    TextFieldDialogWidget(title = title, value = value, onValueChange = onChange, dialogTitle = title,
        confirmLabel = stringResource(R.string.dialog_confirm), dismissLabel = stringResource(R.string.dialog_cancel),
        valueHint = stringResource(R.string.wac_not_configured), password = password, singleLine = password,
        filter = { it.take(limit) })
}

fun showAiSettings(context: ComponentActivity, titleRes: Int, status: @Composable () -> String,
    extra: @Composable () -> Unit = {}) {
    showComposeDialog(context) {
        var configuration by remember { mutableStateOf(AiReplySettings.load()) }
        var profiles by remember { mutableStateOf(AiReplySettings.profiles()) }
        var selected by remember { mutableStateOf(AiReplySettings.selectedName) }
        var favorites by remember { mutableStateOf(AiReplySettings.favoriteModels) }
        var choose by remember { mutableStateOf(false) }
        var testResult by remember { mutableStateOf("") }
        var testing by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        fun profileAction(action: () -> Unit) {
            try { action(); profiles = AiReplySettings.profiles(); selected = AiReplySettings.selectedName; failure = "" }
            catch (error: Exception) { failure = error.message.orEmpty() }
        }
        fun persist(value: AiConfiguration) { AiReplySettings.save(value); configuration = value }
        AlertDialogContent(title = { Text(stringResource(titleRes)) }, text = {
            LazyColumn {
                item { SegmentedColumn(title = "聊天 AI 配置") {
                    item { BaseWidget(title = "当前：$selected", description = "${profiles.size}/20 份配置；协议 ${configuration.protocol}", onClick = { choose = !choose }) }
                    if (choose) profiles.forEach { profile -> item(key = profile.name) {
                        BaseWidget(title = profile.name, description = profile.configuration.model, enabled = !testing,
                            onClick = { profileAction { configuration = AiReplySettings.select(profile.name); choose = false; testResult = "" } })
                    } }
                    item { AiTextSetting("另存为新配置", "", limit = 40) { name -> profileAction { AiReplySettings.saveAs(name, configuration) } } }
                    item { BaseWidget(title = "删除当前配置", enabled = profiles.size > 1 && !testing,
                        onClick = { profileAction { configuration = AiReplySettings.deleteSelected(); testResult = "" } }) }
                    item { BaseWidget(title = "使用 OpenAI 预置", description = "api.openai.com / gpt-4.1-mini；清空旧密钥",
                        onClick = { persist(configuration.copy(endpoint = "https://api.openai.com/v1/chat/completions", model = "gpt-4.1-mini", key = "", protocol = "openai")); testResult = "" }) }
                    item { BaseWidget(title = "使用 DeepSeek 预置", description = "api.deepseek.com / deepseek-chat；清空旧密钥",
                        onClick = { persist(configuration.copy(endpoint = "https://api.deepseek.com/chat/completions", model = "deepseek-chat", key = "", protocol = "openai")); testResult = "" }) }
                    item { BaseWidget(title = "使用 Anthropic 预置", description = "Messages 协议；清空旧密钥", onClick = {
                        persist(configuration.copy(endpoint = "https://api.anthropic.com/v1/messages", model = "claude-sonnet-4-5", key = "", protocol = "anthropic")); testResult = ""
                    }) }
                    item { BaseWidget(title = "使用 Gemini 预置", description = "generateContent 协议；清空旧密钥", onClick = {
                        persist(configuration.copy(endpoint = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", model = "gemini-2.5-flash", key = "", protocol = "gemini")); testResult = ""
                    }) }
                } }
                item { SegmentedColumn(title = stringResource(R.string.wac_connection)) {
                    listOf("openai" to "Chat Completions", "responses" to "OpenAI Responses", "anthropic" to "Anthropic Messages", "gemini" to "Gemini generateContent").forEach { (id, label) -> item {
                        BaseWidget(title = "${if (configuration.protocol == id) "✓ " else ""}$label", description = "切换协议后填写对应完整接口地址", onClick = { persist(configuration.copy(protocol = id)); testResult = "" })
                    } }
                    item { BaseWidget(title = stringResource(R.string.wac_configuration_hint),
                        description = stringResource(if (configuration.ready) R.string.wac_configured else R.string.wac_not_configured)) }
                    item { AiTextSetting(stringResource(R.string.wac_endpoint), configuration.endpoint, limit = 2048) { persist(configuration.copy(endpoint = it.trim())) } }
                    item { AiTextSetting(stringResource(R.string.wac_model), configuration.model, limit = 128) { persist(configuration.copy(model = it.trim())) } }
                    item { AiTextSetting(stringResource(R.string.wac_key), configuration.key, password = true, limit = 4096) { persist(configuration.copy(key = it.trim())) } }
                    item { AiTextSetting(stringResource(R.string.wac_prompt), configuration.prompt) { persist(configuration.copy(prompt = it)) } }
                    item { AiTextSetting("温度（0–2）", configuration.temperature.toString(), limit = 5) {
                        val value = it.toDoubleOrNull()
                        if (value != null && value.isFinite() && value in 0.0..2.0) { persist(configuration.copy(temperature = value)); failure = "" }
                        else failure = "温度范围为 0–2"
                    } }
                    item { AiTextSetting("最大输出 token（64–4096）", configuration.maxTokens.toString(), limit = 4) {
                        val value = it.toIntOrNull()
                        if (value != null && value in 64..4096) { persist(configuration.copy(maxTokens = value)); failure = "" }
                        else failure = "输出 token 范围为 64–4096"
                    } }
                } }
                item { SegmentedColumn(title = "模型收藏与测试") {
                    item { BaseWidget(title = "收藏当前模型", onClick = { profileAction { AiReplySettings.favorite(configuration.model); favorites = AiReplySettings.favoriteModels } }) }
                    favorites.sorted().forEach { model -> item(key = model) {
                        BaseWidget(title = model, description = "点选应用；再次点选已应用的收藏可移除",
                            onClick = { if (configuration.model == model) { AiReplySettings.unfavorite(model); favorites = AiReplySettings.favoriteModels }
                                else persist(configuration.copy(model = model)) })
                    } }
                    item { BaseWidget(title = if (testing) "正在测试…" else "测试当前配置", enabled = configuration.ready && !testing,
                        description = "发送一条测试文本到当前接口，不发送聊天记录", onClick = {
                            val tested = configuration
                            val name = selected
                            testing = true
                            scope.launch {
                                try {
                                    val answer = AiReplyClient.reply(tested, "连接测试，请只回复 OK", false)
                                    testResult = "$name / ${tested.model}：请求成功，返回 ${answer.joinToString(" ").take(100)}"
                                } catch (cancelled: CancellationException) { throw cancelled }
                                  catch (error: Exception) { testResult = "$name：测试失败（${error.javaClass.simpleName}）" }
                                finally { testing = false }
                            }
                        }) }
                    item { BaseWidget(title = testResult.ifBlank { "尚未测试" }, description = failure.ifBlank { null }) }
                } }
                item { extra() }
                item { SegmentedColumn(title = stringResource(R.string.wac_status)) {
                    item { BaseWidget(title = status()) }
                } }
            }
        }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_close)) } })
    }
}
