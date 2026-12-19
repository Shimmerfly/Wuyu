package dev.ujhhgtg.wekit.features.items.batch

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.activity.TransparentActivity
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.items.message_tools.ChatExportCodec
import dev.ujhhgtg.wekit.features.items.message_tools.ChatExportRecord
import dev.ujhhgtg.wekit.features.items.message_tools.selectToolContacts
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.*
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import kotlinx.coroutines.*
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.*

object ExportChatHistory : ClickableFeature() {
    override val technicalId = "导出聊天记录"
    override val nameRes = R.string.feature_export_chat_history_name
    override val categoryIds = listOf(FeatureCategoryIds.BATCH)
    override val descriptionRes = R.string.feature_export_chat_history_description
    override val noSwitchWidget = true

    private suspend fun export(talker: String, format: ChatExportCodec.Format, progress: suspend (Long) -> Unit): Path = withContext(Dispatchers.IO) {
        check(WeDatabaseApi.isReady) { localizedBatchString(R.string.wmt_account_not_ready) }
        val account = WeApi.selfWxId
        val database = WeDatabaseApi.db
        check(account.isNotBlank() && database.rawQuery("SELECT value FROM userinfo WHERE id=2", emptyArray()).use { cursor ->
            cursor.moveToFirst() && cursor.getString(0) == account
        }) { localizedBatchString(R.string.wmt_account_not_ready) }
        val file = KnownPaths.moduleCache.resolve("chat-${System.currentTimeMillis()}-${UUID.randomUUID()}.${format.name.lowercase()}")
        try {
            file.outputStream().bufferedWriter(Charsets.UTF_8).use { writer ->
                val encoder = ChatExportCodec(writer, format)
                encoder.begin()
                database.rawQuery(
                    "SELECT msgId,msgSvrId,talker,content,type,createTime,isSend FROM message WHERE talker=? ORDER BY createTime ASC,msgId ASC", arrayOf(talker)
                ).use { cursor ->
                    var count = 0L
                    while (cursor.moveToNext()) {
                        currentCoroutineContext().ensureActive()
                        check(WeApi.selfWxId == account) { localizedBatchString(R.string.wmt_account_changed) }
                        encoder.append(ChatExportRecord(cursor.getLong(0), cursor.getLong(1), cursor.getString(2).orEmpty(), cursor.getString(3).orEmpty(), cursor.getInt(4), cursor.getLong(5), cursor.getInt(6)))
                        count++
                        if (count % 250 == 0L) progress(count)
                    }
                    check(WeApi.selfWxId == account && database.rawQuery("SELECT value FROM userinfo WHERE id=2", emptyArray()).use { accountCursor ->
                        accountCursor.moveToFirst() && accountCursor.getString(0) == account
                    }) { localizedBatchString(R.string.wmt_account_changed) }
                    encoder.end(); progress(count)
                }
            }
            file
        } catch (error: Throwable) { file.deleteIfExists(); throw error }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var talker by remember { mutableStateOf("") }
            var format by remember { mutableStateOf(ChatExportCodec.Format.TXT) }
            var result by remember { mutableStateOf<Path?>(null) }
            var count by remember { mutableLongStateOf(0) }
            var error by remember { mutableStateOf("") }
            var job by remember { mutableStateOf<Job?>(null) }
            var busy by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            AlertDialogContent(title = { Text(stringResource(nameRes)) }, text = {
                LazyColumn { item { SegmentedColumn {
                    item { BaseWidget(title = stringResource(R.string.wmt_select_conversation), description = talker.ifBlank { stringResource(R.string.wmt_not_selected) }, enabled = !busy, onClick = {
                        selectToolContacts(context, context.localizedBatchString(R.string.wmt_select_conversation), setOf(talker).filter(String::isNotBlank).toSet(), includeHistory = true) { ids ->
                            if (ids.size != 1) showToast(context.localizedBatchString(R.string.wmt_choose_one))
                            else { talker = ids.single(); result = null }
                        }
                    }) }
                    ChatExportCodec.Format.entries.forEach { option -> item { RadioButtonWidget(title = option.name, selected = format == option, enabled = !busy, onClick = { format = option; result = null }) } }
                    item { BaseWidget(title = stringResource(R.string.wmt_export), description = stringResource(R.string.wmt_export_hint), enabled = !busy && talker.isNotBlank(), onClick = {
                        result = null; count = 0; error = ""; busy = true
                        job = scope.launch {
                            try { result = export(talker, format) { rows -> withContext(Dispatchers.Main) { count = rows } } }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) { error = failure.message.orEmpty(); WeLogger.e("ExportChatHistory", "export failed", failure) }
                            finally { busy = false }
                        }
                    }) }
                    item { BaseWidget(title = stringResource(if (busy) R.string.wmt_export_progress else R.string.wmt_export_rows, count), description = error.ifBlank { result?.fileName?.toString() }, isError = error.isNotBlank()) }
                    result?.let { file ->
                        item { BaseWidget(title = stringResource(R.string.wmt_share), onClick = {
                            runCatching { share(context, file, format.mime) }.onFailure { error = it.message.orEmpty() }
                        }) }
                        item { BaseWidget(title = stringResource(R.string.wmt_save_file), onClick = { save(context, file, format.mime) }) }
                    }
                } } }
            }, dismissButton = { TextButton({ if (busy) job?.cancel() else onDismiss() }) { Text(stringResource(if (busy) R.string.dialog_cancel else R.string.dialog_close)) } })
        }
    }
    private fun share(context: ComponentActivity, file: Path, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${HostInfo.packageName}.external.fileprovider", file.toFile())
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, context.localizedBatchString(R.string.wmt_share)))
    }
    private fun save(context: ComponentActivity, file: Path, mime: String) {
        TransparentActivity.launch(context) {
            val launcher = registerForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
                if (uri == null) { finish(); return@registerForActivityResult }
                lifecycleScope.launch(Dispatchers.IO) {
                    runCatching { contentResolver.openOutputStream(uri, "w")!!.use { out -> file.inputStream().use { it.copyTo(out) } } }
                        .onSuccess { showToastSuspend(context.localizedBatchString(R.string.wmt_file_saved)) }
                        .onFailure { WeLogger.e("ExportChatHistory", "save failed", it); showToastSuspend(it.message.orEmpty()) }
                    withContext(Dispatchers.Main) { finish() }
                }
            }
            launcher.launch(file.name)
        }
    }
}
