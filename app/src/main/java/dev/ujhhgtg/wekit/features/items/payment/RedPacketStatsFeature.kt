package dev.ujhhgtg.wekit.features.items.payment

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn
import dev.ujhhgtg.wekit.ui.content.m3.TextFieldDialogWidget
import dev.ujhhgtg.wekit.ui.content.m3.IntNumberPickerWidget
import dev.ujhhgtg.wekit.ui.content.m3.BaseItemContainer
import java.util.Calendar
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RedPacketStatsFeature : ClickableFeature() {
    override val technicalId = "抢红包金额统计"
    override val nameRes = R.string.wuyu_red_packet_stats_name
    override val categoryIds = listOf(FeatureCategoryIds.PAYMENT)
    override val descriptionRes = R.string.wuyu_red_packet_stats_description
    @Volatile private var recorder: CoroutineScope? = null
    private val revision = MutableStateFlow(0L)
    private val lastError = MutableStateFlow("")

    override fun onEnable() { recorder = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    override fun onDisable() { recorder?.cancel(); recorder = null }

    /** Called only after the host confirms a successful positive-amount receipt. */
    fun recordSuccess(account: String, packet: String, talker: String, sender: String, cents: Long) {
        if (!isEnabled || !isActive || cents <= 0 || packet.isBlank() || account.isBlank() || WeApi.selfWxId != account) return
        val active = recorder ?: return
        val receipt = RedPacketStatsStore.Receipt(packet, talker, sender, cents, System.currentTimeMillis())
        active.launch {
            try {
                ensureActive()
                if (recorder !== active) return@launch
                if (RedPacketStatsStore.record(account, receipt)) revision.update { it + 1 }
                lastError.value = ""
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                lastError.value = "统计写入失败：${error.message.orEmpty()}"
                WeLogger.e("RedPacketStats", "receipt persistence failed", error)
            }
        }
    }

    override fun onClick(context: ComponentActivity) = showSettings(context)

    fun showSettings(context: ComponentActivity, onClosed: () -> Unit = {}) {
        val account = WeApi.selfWxId
        if (account.isBlank()) { showToast("请先登录微信"); onClosed(); return }
        showComposeDialog(context) {
            androidx.compose.runtime.DisposableEffect(dialog) {
                dialog.setOnDismissListener { onClosed() }
                onDispose { }
            }
            val update by revision.collectAsState()
            val writeError by lastError.collectAsState()
            var data by remember { mutableStateOf(RedPacketStatsStore.Snapshot()) }
            var error by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var confirmClear by remember { mutableStateOf(false) }
            var selectedYear by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.YEAR)) }
            var selectedMonth by remember { mutableIntStateOf(Calendar.getInstance().get(Calendar.MONTH) + 1) }
            var loading by remember { mutableStateOf(true) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(update, selectedYear, selectedMonth) {
                loading = true
                error = ""
                try { data = withContext(Dispatchers.IO) { RedPacketStatsStore.snapshot(account, selectedYear, selectedMonth) } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message.orEmpty() }
                finally { loading = false }
            }
            if (confirmClear) AlertDialogContent(
                title = { Text("清空当前账号统计") }, text = { Text("仅清空本地统计，不更改红包和聊天记录。") },
                confirmButton = { TextButton({
                    confirmClear = false
                    scope.launch {
                        try { withContext(Dispatchers.IO) { RedPacketStatsStore.clear(account) }; revision.update { it + 1 } }
                        catch (failure: Exception) { error = failure.message.orEmpty() }
                    }
                }) { Text("清空") } },
                dismissButton = { TextButton({ confirmClear = false }) { Text("取消") } },
            ) else AlertDialogContent(
                title = { Text("抢红包金额统计") },
                text = {
                    LazyColumn(Modifier.heightIn(max = 520.dp)) {
                        item { Text("记录启用期间自动领取及捡漏的成功回执。按微信账号分别保存，同一红包的重复回调只计一次；手动领取不纳入统计。") }
                        item { BaseWidget(title = "累计 ${data.count} 笔 · ¥${RedPacketStatsStore.money(data.cents)}", description = "今日 ${data.todayCount} 笔 · ¥${RedPacketStatsStore.money(data.todayCents)}\n本周 ¥${RedPacketStatsStore.money(data.weekCents)}") }
                        item { SegmentedColumn {
                            item { TextFieldDialogWidget(title = "统计年份", value = selectedYear.toString(),
                                dialogTitle = "输入年份", confirmLabel = "查看", dismissLabel = "取消",
                                filter = { it.filter(Char::isDigit).take(4) }, onValueChange = {
                                    val year = it.toIntOrNull()
                                    if (year != null && year in 1970..9999) selectedYear = year
                                    else error = "年份范围为 1970–9999"
                                }) }
                            item { BaseItemContainer { IntNumberPickerWidget(title = "月份（0 为全年）",
                                value = selectedMonth, startInt = 0, endInt = 12, stepSize = 1,
                                onValueChange = { selectedMonth = it }) } }
                            item { BaseWidget(title = if (selectedMonth == 0) "${selectedYear}年" else "${selectedYear}年${selectedMonth}月",
                                description = if (loading) "正在读取…" else if (error.isNotBlank()) "读取失败" else "${data.periodCount} 笔 · ¥${RedPacketStatsStore.money(data.periodCents)}") }
                        } }
                        if (error.isNotBlank() || writeError.isNotBlank()) item { Text(listOf(error, writeError).filter(String::isNotBlank).joinToString("\n")) }
                        item { BaseWidget(title = "导出全部记录", description = "CSV，金额单位为分", enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val file = withContext(Dispatchers.IO) { RedPacketStatsStore.export(account) }
                                    val uri = FileProvider.getUriForFile(context, "${HostInfo.packageName}.external.fileprovider", file.toFile())
                                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                        type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }, "导出红包统计"))
                                } catch (failure: Exception) { error = failure.message.orEmpty() }
                                finally { busy = false }
                            }
                        }) }
                        item { BaseWidget(title = "清空当前账号记录", onClick = { confirmClear = true }) }
                        item { Text(if (loading) "正在读取所选时段…" else "所选时段最近 ${data.recent.size} 笔") }
                        items(if (loading || error.isNotBlank()) emptyList() else data.recent, key = { it.packet }) { receipt ->
                            BaseWidget(title = "¥${RedPacketStatsStore.money(receipt.cents)} · ${receipt.sender}",
                                description = "${receipt.talker}\n${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(receipt.time))}")
                        }
                    }
                }, dismissButton = { TextButton(onDismiss) { Text("关闭") } },
            )
        }
    }
}
