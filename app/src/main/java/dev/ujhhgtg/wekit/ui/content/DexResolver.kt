package dev.ujhhgtg.wekit.ui.content

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button as ActionButton
import androidx.compose.material3.TextButton as PlainButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Close
import dev.ujhhgtg.wekit.dexkit.DexUpdateCoordinator
import dev.ujhhgtg.wekit.dexkit.DexUpdatePhase
import dev.ujhhgtg.wekit.dexkit.DexUpdateState
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.features.core.BaseFeature
import dev.ujhhgtg.wekit.features.core.FeaturesProvider
import dev.ujhhgtg.wekit.features.core.SwitchFeature
import dev.ujhhgtg.wekit.features.items.chat_input_bar_menu.MentionMembers
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.TargetProcesses
import dev.ujhhgtg.wekit.utils.reflection.ClassLoaders
import dev.ujhhgtg.wekit.utils.reflection.WuyuDexInputDiagnostics
import dev.ujhhgtg.wekit.wuyudex.WuyuDexBridge
import dev.ujhhgtg.wekit.ui.utils.theme.wuyuGlass
import dev.ujhhgtg.wekit.utils.android.copyToClipboard
import dev.ujhhgtg.wekit.utils.android.showToast

/** A dismissible dashboard observes the process-owned task; closing it never stops resolution. */
@Composable
fun DexResolver(context: Context, dismiss: () -> Unit) {
    val state by DexUpdateCoordinator.state.collectAsState()
    val colors = MaterialTheme.colorScheme
    val configuration = LocalConfiguration.current
    val maxHeight = (configuration.screenHeightDp * 0.86f).dp.coerceAtMost(680.dp)
    val activationFailures = activationFailures()
    val hasResolutionErrors = state.failures.isNotEmpty() || state.phase == DexUpdatePhase.Error
    val hasErrors = hasResolutionErrors || activationFailures.isNotEmpty()
    val statusColor = if (hasErrors && !state.isBusy) colors.error else colors.primary
    val progress = if (state.total > 0) (state.completed.toFloat() / state.total).coerceIn(0f, 1f)
        else if (state.phase == DexUpdatePhase.Done && !hasErrors) 1f else 0f
    val heading = when (state.phase) {
        DexUpdatePhase.Checking -> "检查本机适配"
        DexUpdatePhase.ResolvingLocal -> "正在定位功能"
        DexUpdatePhase.Done -> when {
            hasResolutionErrors -> "部分项目需要处理"
            activationFailures.isNotEmpty() -> "解析完成，部分功能启用失败"
            else -> "适配检查完成"
        }
        DexUpdatePhase.Error -> "本次任务未完成"
    }
    val subtitle = when (state.phase) {
        DexUpdatePhase.Checking -> "读取当前微信信息，检查已有结果。"
        DexUpdatePhase.ResolvingLocal -> "逐项处理需要更新的功能，可收起此面板。"
        DexUpdatePhase.Done -> when {
            hasResolutionErrors -> "展开下方详情，处理后重试失败项目。"
            activationFailures.isNotEmpty() -> "${activationFailures.size} 项功能未能启用，请复制报告查看实际原因。"
            state.updatedCount == 0 -> "已有适配信息可用。"
            else -> "本次更新 ${state.updatedCount} 项适配信息。"
        }
        DexUpdatePhase.Error -> state.error?.takeIf { it.isNotBlank() } ?: "请查看详情后重试。"
    }

    Surface(
        color = Color.Transparent,
        contentColor = colors.onSurface,
        modifier = Modifier.padding(8.dp).widthIn(max = 440.dp).fillMaxWidth()
            .heightIn(max = maxHeight).wuyuGlass(RoundedCornerShape(30.dp)),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Wuyu自研解析", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("本机适配面板", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
                IconButton(onClick = dismiss) {
                    Icon(MaterialSymbols.Outlined.Close,
                        contentDescription = if (state.isBusy) "收起面板，继续在后台处理" else "关闭面板")
                }
            }
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                val ring: @Composable () -> Unit = {
                    ResolutionDial(progress, state.phase == DexUpdatePhase.Checking, statusColor,
                        center = when {
                            state.phase == DexUpdatePhase.Checking -> "检查中"
                            state.phase == DexUpdatePhase.Error -> "已停止"
                            state.total == 0 && hasErrors -> "待处理"
                            state.total == 0 -> "就绪"
                            else -> "${(progress * 100).toInt()}%"
                        })
                }
                val summary: @Composable () -> Unit = {
                    Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        color = statusColor)
                    Spacer(Modifier.height(6.dp))
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (configuration.fontScale > 1.2f || configuration.screenWidthDp < 360) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        ring()
                        Column(Modifier.fillMaxWidth()) { summary() }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        ring()
                        Column(Modifier.weight(1f)) { summary() }
                    }
                }
                ResolutionStages(state.phase)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResolutionCount("已处理", state.completed, Modifier.weight(1f))
                    ResolutionCount("待处理", (state.total - state.completed).coerceAtLeast(0), Modifier.weight(1f))
                    val problemCount = state.failures.size + activationFailures.size
                    ResolutionCount("需处理", problemCount, Modifier.weight(1f), problemCount > 0)
                }
                state.current?.let { current ->
                    Column(
                        Modifier.fillMaxWidth().background(colors.surface.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                            .padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(when (current) {
                            is LocalDexProgress.Start -> "当前项目"
                            is LocalDexProgress.Complete -> "最近完成"
                            is LocalDexProgress.Failed -> "最近失败"
                        }, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        Text(current.displayName, style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium)
                    }
                }
                if (hasErrors) ResolutionProblems(state, activationFailures) {
                    copyToClipboard(context, buildErrorReport(state))
                    showToast(context, "解析报告已复制")
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                PlainButton(onClick = dismiss, modifier = Modifier.weight(1f)) {
                    Text(if (state.isBusy) "后台继续" else "关闭")
                }
                if (!state.isBusy && hasErrors) {
                    ActionButton(onClick = DexUpdateCoordinator::retryFailed, modifier = Modifier.weight(1f)) {
                        Text(if (state.failures.isEmpty()) "重新检查" else "重试失败项")
                    }
                } else if (!state.isBusy) {
                    PlainButton(onClick = {
                        copyToClipboard(context, buildErrorReport(state))
                        showToast(context, "本机诊断已复制")
                    }, modifier = Modifier.weight(1f)) { Text("复制诊断") }
                }
            }
        }
    }
}

@Composable
private fun ResolutionDial(progress: Float, checking: Boolean, color: Color, center: String) {
    val displayProgress by animateFloatAsState(progress, tween(350), label = "resolutionProgress")
    val startAngle = if (checking) {
        val transition = rememberInfiniteTransition(label = "resolutionCheck")
        val rotation by transition.animateFloat(0f, 360f,
            infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "resolutionRotation")
        rotation
    } else 135f
    val track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    Box(Modifier.size(108.dp).semantics {
        contentDescription = "解析进度"
        progressBarRangeInfo = if (checking) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress, 0f..1f)
    }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(96.dp)) {
            val stroke = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
            drawArc(track, 135f, 270f, false, style = stroke)
            drawArc(color, startAngle, if (checking) 80f else 270f * displayProgress, false, style = stroke)
        }
        Text(center, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun ResolutionStages(phase: DexUpdatePhase) {
    val current = when (phase) {
        DexUpdatePhase.Checking -> 0
        DexUpdatePhase.ResolvingLocal -> 1
        DexUpdatePhase.Done -> 2
        DexUpdatePhase.Error -> -1
    }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("检查", "解析", "完成").forEachIndexed { index, label ->
            val selected = current == index
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(
                    if (index <= current) colors.primary else colors.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(2.dp)))
                Text(label, style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ResolutionCount(label: String, count: Int, modifier: Modifier, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.background(if (error) colors.errorContainer.copy(alpha = 0.6f)
        else colors.surface.copy(alpha = 0.4f), RoundedCornerShape(16.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            color = if (error) colors.error else colors.onSurface)
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun ResolutionProblems(state: DexUpdateState, activationFailures: List<Pair<BaseFeature, Throwable>>, onCopy: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.errorContainer.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
        .padding(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PlainButton(onClick = { expanded = !expanded }, modifier = Modifier.weight(1f)) {
                Text(if (expanded) "收起问题详情" else "展开问题详情", color = colors.error)
            }
            PlainButton(onClick = onCopy) { Text("复制报告", color = colors.error) }
        }
        if (expanded) SelectionContainer {
            Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.error?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer)
                }
                state.failures.forEachIndexed { index, failure ->
                    Text("${index + 1}. ${failure.displayName}\n${failure.error.message ?: failure.error.javaClass.simpleName}",
                        style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer)
                }
                activationFailures.forEach { (feature, error) ->
                    Text("启用失败：${feature.technicalPath}\n${error.message ?: error.javaClass.simpleName}",
                        style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer)
                }
            }
        }
    }
}

private fun activationFailures(): List<Pair<BaseFeature, Throwable>> =
    FeaturesProvider.ALL_FEATURES.mapNotNull { feature ->
        feature.lastActivationFailure?.takeIf {
            !feature.isActive && (feature !is SwitchFeature || feature.isEnabled)
        }?.let { feature to it }
    }

private fun diagnosticValue(read: () -> Any?): String = runCatching { read()?.toString() ?: "不可用" }
    .getOrElse { "读取失败：${it.javaClass.simpleName}: ${it.message}" }

private fun buildErrorReport(state: DexUpdateState) = buildString {
    append("Wuyu自研解析 · 本机适配报告\n")
    append("模块：").append(BuildConfig.VERSION_NAME).append(" / ").append(BuildConfig.FLAVOR_SLUG).append('\n')
    append("微信：").append(diagnosticValue { "${HostInfo.versionName} (${HostInfo.versionCode})" }).append('\n')
    append("渠道：").append(diagnosticValue { if (HostInfo.isHostGooglePlay) "Google Play" else "普通版" }).append('\n')
    append("构建标识：").append(diagnosticValue { com.tencent.mm.boot.BuildConfig.BUILD_TAG }).append('\n')
    append("引擎：").append(WuyuDexBridge.ENGINE_VERSION).append('\n')
    append("Android：").append(android.os.Build.VERSION.SDK_INT).append(" / ")
        .append(android.os.Build.SUPPORTED_ABIS.joinToString()).append('\n')
    append("进程：").append(diagnosticValue { TargetProcesses.currentName }).append('\n')
    append("宿主加载器：").append(diagnosticValue { ClassLoaders.HOST.javaClass.name }).append('\n')
    val inputs = WuyuDexInputDiagnostics.snapshot
    append("输入策略：").append(inputs.policy ?: "尚未完成收集").append('\n')
    append("输入指纹：").append(inputs.fingerprint ?: "不可用").append('\n')
    inputs.sources.forEachIndexed { index, source -> append("来源层 ").append(index + 1).append(": ").append(source).append('\n') }
    append("本进程最近读取 DEX 数：").append(inputs.dexCount ?: "尚未完成读取").append('\n')
    inputs.paths.forEachIndexed { index, path -> append("输入 ").append(index + 1).append(": ").append(path).append('\n') }
    inputs.skipped.forEach { append("跳过输入：").append(it).append('\n') }
    append("阶段：").append(state.phase).append("\n")
    append("处理：").append(state.completed).append('/').append(state.total).append("\n")
    append("隐藏提醒：").append(diagnosticValue { MentionMembers.diagnosticSummary() }).append('\n')
    state.error?.let { append("任务错误：").append(it).append("\n") }
    state.failures.forEachIndexed { index, result ->
        append("\n").append(index + 1).append(". ").append(result.displayName).append("\n")
        append(result.error.stackTraceToString()).append("\n")
    }
    activationFailures().forEach { (feature, error) ->
        append("\n启用失败（与解析结果分别记录）：").append(feature.technicalPath).append('\n')
        append(error.stackTraceToString()).append('\n')
    }
    append("\n功能状态（解析完成与 Hook 启用分别记录）\n")
    FeaturesProvider.ALL_FEATURES.forEach { feature ->
        val unresolved = feature.dexDelegates.filter { it.getDescriptorString().isNullOrBlank() }.map { it.key }
        val optional = feature.dexDelegates.filter { it.isPlaceholder }.map { it.key }
        val requested = (feature as? SwitchFeature)?.isEnabled
        if (unresolved.isNotEmpty() || optional.isNotEmpty() || requested == true && !feature.isActive) {
            append(feature.technicalPath).append(": enabled=").append(requested ?: "auto")
                .append(", active=").append(feature.isActive)
                .append(", unresolved=").append(unresolved)
                .append(", expectedAbsent=").append(optional).append('\n')
        }
    }
}
