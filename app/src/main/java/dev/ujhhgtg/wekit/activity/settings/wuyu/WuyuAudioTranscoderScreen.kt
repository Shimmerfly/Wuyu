package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import dev.ujhhgtg.wekit.utils.AudioUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

private enum class AudioOutput(val title: String, val extension: String) {
    SILK("转为 SILK", "silk"), MP3("转为 MP3", "mp3"), WAV("转为 WAV", "wav"),
}

@Composable
fun WuyuAudioTranscoderScreen(activity: ComponentActivity, onBack: () -> Unit) {
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides activity) {
        AudioTranscoderContent(activity, onBack)
    }
}

@Composable
private fun AudioTranscoderContent(activity: ComponentActivity, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf(AudioOutput.SILK) }
    var busy by remember { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf("选择转换类型，再选择音频文件。完成后可导出到指定位置。") }
    var outputPath by rememberSaveable { mutableStateOf<String?>(null) }
    var conversion by remember { mutableStateOf<Job?>(null) }
    val output = outputPath?.let(::File)
    // Keep completed output across document-picker recreation; stale files expire on conversion.
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = output
        if (uri != null && (file == null || !file.isFile)) {
            status = "转换结果已失效，请重新选择文件转换"
        } else if (uri != null && file != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    val stream = activity.contentResolver.openOutputStream(uri, "wt") ?: error("目标文件打开失败")
                    stream.use { target -> file.inputStream().use { it.copyTo(target) } }
                }
                status = "已导出 ${file.length()} 字节"
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                status = "导出失败：${error.message}；可重新选择位置"
            } finally { busy = false }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) conversion = scope.launch {
            busy = true
            status = "正在转换…"
            output?.delete()
            outputPath = null
            val selectedMode = mode
            var completed: File? = null
            try {
                runInterruptible(Dispatchers.IO) {
                    completed = convertAudio(activity, uri, selectedMode)
                }
                outputPath = completed!!.absolutePath
                status = "转换完成：${completed!!.length()} 字节，点击导出保存"
            } catch (error: Exception) {
                if (error is CancellationException) {
                    status = "已停止转换"
                    throw error
                }
                status = "转换失败：${error.message}"
            } finally {
                if (!isActive) completed?.delete()
                busy = false
            }
        }
    }
    WuyuPage("转码器", onBack) {
        LazyColumn {
            item { WuyuDescription("音频转换", status) }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (busy && conversion?.isActive == true) item {
                WuyuRow("停止转换", onClick = { conversion?.cancel() })
            }
            AudioOutput.entries.forEach { option ->
                item {
                    WuyuRow(option.title, enabled = !busy, onClick = { mode = option }, trailing = {
                        RadioButton(selected = mode == option, enabled = !busy, onClick = { mode = option })
                    })
                }
            }
            item { WuyuRow("选择文件并转换", "单个文件最大 100 MB", enabled = !busy, onClick = {
                importer.launch(arrayOf("*/*"))
            }) }
            output?.let { file ->
                item { WuyuRow("导出转换结果", file.name, enabled = !busy, onClick = {
                    exporter.launch("Wuyu-audio.${file.extension}")
                }) }
            }
            item { WuyuDescription("支持的音频", "可选择 SILK、MP3、AAC、M4A、WAV、FLAC、OGG、AMR 等设备可解码格式。MP3 与 WAV 导出为 24 kHz 单声道；转换结果需点击导出后保存到你选择的位置。") }
        }
    }
}

private fun convertAudio(activity: ComponentActivity, uri: Uri, mode: AudioOutput): File {
    val directory = File(activity.cacheDir, "wuyu-transcode").apply { check(isDirectory || mkdirs()) }
    directory.listFiles().orEmpty().filter {
        it.isFile && System.currentTimeMillis() - it.lastModified() > 24L * 60 * 60 * 1000
    }.forEach { it.delete() }
    val source = File.createTempFile("input-", ".bin", directory)
    val target = File.createTempFile("converted-", ".${mode.extension}", directory)
    try {
        (activity.contentResolver.openInputStream(uri) ?: error("音频文件打开失败")).use { input ->
            source.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    check(!Thread.currentThread().isInterrupted) { "转换已停止" }
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    check(total <= 100L * 1024 * 1024) { "文件超过 100 MB" }
                    output.write(buffer, 0, count)
                }
                check(total > 0) { "音频文件为空" }
            }
        }
        when (mode) {
            AudioOutput.SILK -> check(AudioUtils.anyToSilk(source.absolutePath, target.absolutePath)) { "该音频解码或 SILK 编码失败" }
            AudioOutput.MP3 -> check(AudioUtils.anyToMp3(source.absolutePath, target.absolutePath)) { "该音频解码或 MP3 编码失败" }
            AudioOutput.WAV -> check(AudioUtils.anyToWav(source.absolutePath, target.absolutePath)) { "该音频解码或 WAV 编码失败" }
        }
        check(target.length() > 0) { "未生成音频文件" }
        return target
    } catch (error: Throwable) {
        target.delete()
        throw error
    } finally {
        source.delete()
    }
}
