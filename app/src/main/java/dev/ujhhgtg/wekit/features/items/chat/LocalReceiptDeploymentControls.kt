package dev.ujhhgtg.wekit.features.items.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.ujhhgtg.wekit.ui.content.m3.BaseWidget
import dev.ujhhgtg.wekit.ui.content.m3.SegmentedColumn

@Composable
fun LocalReceiptDeploymentControls() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val state by LocalReceiptDeployment.state.collectAsState()
    LaunchedEffect(Unit) { LocalReceiptDeployment.inspect() }
    SegmentedColumn(title = "本地图片加载回执") {
        item { BaseWidget(title = state.message,
            description = "可选组件：read-receipt-tracker。记录带回执消息中的图片加载，与正在输入推测分开。预加载也可能产生回执，普通历史文字不会自动补出回执。") }
        item { BaseWidget(title = if (state.downloaded) "重新下载组件（约28 MB）" else "下载本地已读组件（约28 MB）",
            description = "下载后校验完整性，不自动部署", enabled = !state.busy && !state.running,
            onClick = LocalReceiptDeployment::download) }
        item { BaseWidget(title = "一键部署并应用到已读追踪", enabled = state.downloaded && !state.busy && !state.running,
            description = "启动本机服务和公网隧道，连通检查通过后填写地址；使用已读追踪发送带回执消息",
            onClick = LocalReceiptDeployment::deploy) }
        if (state.running) item { BaseWidget(title = "当前服务地址", description = state.endpoint) }
        if (state.busy || state.running) item { BaseWidget(title = "停止部署 / 停止服务", onClick = LocalReceiptDeployment::stop) }
        if (state.diagnostics.isNotEmpty()) item { BaseWidget(title = "复制部署诊断",
            description = "包含连接阶段和实际错误，访问令牌已隐藏",
            onClick = {
                context.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("部署诊断", state.message + "\n" + state.diagnostics))
                android.widget.Toast.makeText(context, "部署诊断已复制", android.widget.Toast.LENGTH_SHORT).show()
            }) }
        item { BaseWidget(title = "运行说明", description = "数据保存在本机；仅手动部署后运行。微信进程退出会中断服务，重启后需重新部署；临时隧道地址变化后旧消息的回执链接可能失效。") }
    }
}
