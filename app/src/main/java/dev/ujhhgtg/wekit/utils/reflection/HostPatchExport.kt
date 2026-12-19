package dev.ujhhgtg.wekit.utils.reflection

import dev.ujhhgtg.wekit.utils.HostInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Explicit local diagnostic export of loaded code only; never includes host databases/config. */
object HostPatchExport {
    suspend fun write(output: OutputStream): Int {
        check(HostInfo.isHost) { "请从微信内导出实际加载的补丁" }
        val plan = HostDexInputs.current()
        val root = File(HostInfo.application.applicationInfo.dataDir, "tinker").canonicalFile
        val entries = JSONArray()
        var total = 0L
        var count = 0
        ZipOutputStream(output).use { zip ->
            plan.paths.forEachIndexed { order, path ->
                currentCoroutineContext().ensureActive()
                val file = File(path).canonicalFile
                val row = JSONObject().put("order", order).put("name", file.name)
                // Only files actually present in the host loader's plan are eligible.
                if (file.path.startsWith(root.path + File.separator) &&
                    (file.extension == "apk" || file.extension == "dex")) {
                    check(file.isFile && file.canRead()) { "已加载补丁不可读：${file.name}" }
                    val length = file.length()
                    val modified = file.lastModified()
                    require(length in 1..536_870_912L && total + length <= 536_870_912L) { "补丁导出超过 512 MiB" }
                    val name = "inputs/$order-${file.name}"
                    zip.putNextEntry(ZipEntry(name))
                    val digest = MessageDigest.getInstance("SHA-256")
                    var written = 0L
                    file.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            written += n
                            require(written <= length) { "补丁在导出过程中发生变化" }
                            digest.update(buffer, 0, n)
                            zip.write(buffer, 0, n)
                        }
                    }
                    check(written == length && file.length() == length && file.lastModified() == modified) {
                        "补丁在导出过程中发生变化，请重试"
                    }
                    zip.closeEntry()
                    row.put("archiveEntry", name).put("bytes", written)
                        .put("sha256", digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
                    total += written
                    count++
                } else row.put("included", false)
                entries.put(row)
            }
            val manifest = JSONObject().put("format", 1).put("version", HostInfo.versionName)
                .put("versionCode", HostInfo.versionCode).put("buildTag", com.tencent.mm.boot.BuildConfig.BUILD_TAG)
                .put("policy", plan.policy).put("fingerprint", plan.fingerprint).put("inputs", entries)
                .put("patchCount", count).put("baseApkIncluded", false)
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return count
    }
}
