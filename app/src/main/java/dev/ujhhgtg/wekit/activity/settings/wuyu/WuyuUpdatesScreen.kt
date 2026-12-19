package dev.ujhhgtg.wekit.activity.settings.wuyu

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.ujhhgtg.wekit.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

private const val WUYU_REPOSITORY = "https://github.com/wuyu-baiyang/Wuyu"
private const val WUYU_RELEASE_API = "https://api.github.com/repos/wuyu-baiyang/Wuyu/releases?per_page=30"

@Composable
fun WuyuUpdatesScreen(activity: ComponentActivity, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("当前版本 ${BuildConfig.VERSION_NAME}；更新源 wuyu-baiyang/Wuyu") }
    var downloadUrl by remember { mutableStateOf<String?>(null) }
    WuyuPage("检查更新", onBack) {
        LazyColumn {
            item { WuyuDescription("遥遥领先更新", status) }
            item {
                WuyuRow(if (busy) "正在检查" else "检查更新", "只匹配遥遥领先界面和当前加载器版本的 APK",
                    enabled = !busy, onClick = {
                        busy = true
                        downloadUrl = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { findWuyuRelease() } }
                            result.fold(onSuccess = { release ->
                                status = release.first
                                downloadUrl = release.second
                            }, onFailure = { status = "检查失败：${it.message}" })
                            busy = false
                        }
                    })
            }
            downloadUrl?.let { url ->
                item { WuyuRow("打开更新下载", onClick = {
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { status = "打开失败：${it.message}" }
                }) }
            }
            item { WuyuRow("发布仓库", WUYU_REPOSITORY, onClick = {
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$WUYU_REPOSITORY/releases"))) }
                    .onFailure { status = "打开失败：${it.message}" }
            }) }
        }
    }
}

private fun findWuyuRelease(): Pair<String, String?> {
    val connection = URL(WUYU_RELEASE_API).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "Wuyu/${BuildConfig.VERSION_NAME}")
        check(connection.responseCode == 200) { "GitHub HTTP ${connection.responseCode}" }
        val releases = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
        if (releases.length() == 0) return "仓库暂无已发布版本" to null
        val current = BuildConfig.VERSION_NAME.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
            val assets = release.getJSONArray("assets")
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                val name = asset.getString("name")
                val flavor = if (BuildConfig.FLAVOR.contains("legacy", true)) "legacy" else "standard"
                val version = Regex("(?i)^Wuyu-(\\d+(?:\\.\\d+)*)-wxui-$flavor\\.apk$")
                    .matchEntire(name)?.groupValues?.get(1) ?: continue
                val numeric = version.split('.').map { it.toIntOrNull() }
                if (numeric.any { it == null }) continue
                val parts = numeric.filterNotNull()
                val comparison = (0 until maxOf(current.size, parts.size)).firstNotNullOfOrNull { index ->
                    parts.getOrElse(index) { 0 }.compareTo(current.getOrElse(index) { 0 }).takeIf { it != 0 }
                } ?: 0
                if (comparison <= 0) continue
                val url = asset.getString("browser_download_url")
                check(url.startsWith("$WUYU_REPOSITORY/releases/download/")) { "更新文件地址与仓库不符" }
                return "发现遥遥领先 $version\n${release.optString("body").take(12000)}" to url
            }
        }
        "暂无适用于当前遥遥领先界面与加载器的新版本" to null
    } finally {
        connection.disconnect()
    }
}
