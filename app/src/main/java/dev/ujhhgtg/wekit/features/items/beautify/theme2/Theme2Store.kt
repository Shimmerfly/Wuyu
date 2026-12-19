package dev.ujhhgtg.wekit.features.items.beautify.theme2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.ujhhgtg.wekit.data.KvStore.prefOption
import dev.ujhhgtg.wekit.utils.fs.KnownPaths
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Separate private assets/preferences; the original theme repository is never written. */
object Theme2Store {
    private var encoded by prefOption("wuyu_theme2_config", "")
    private val json = Json { ignoreUnknownKeys = true }
    val root get() = File(KnownPaths.moduleRoot.toFile(), "theme2").apply { check(isDirectory || mkdirs()) }
    private fun readStored(): Theme2Config = if (encoded.isBlank()) Theme2Config() else json.decodeFromString<Theme2Config>(encoded).also { validate(it) }
    private val leases by lazy { Theme2AssetLeases(root) { readStored().tabs.map { it.asset }.filter(String::isNotBlank).toSet() } }
    fun read(): Theme2Config { leases.initialize(); return readStored() }
    fun beginPreview() = leases.open()
    fun retainPreview(lease: Theme2AssetLeases.Lease, config: Theme2Config) = leases.retain(lease, config.tabs.map { it.asset }.filter(String::isNotBlank).toSet())
    fun closePreview(lease: Theme2AssetLeases.Lease) = leases.close(lease)
    fun save(config: Theme2Config) { leases.initialize(); validate(config); encoded = json.encodeToString(config) }
    fun validate(config: Theme2Config) {
        require(config.tabs.size == 4)
        require(config.bubbleRadiusDp in 0..32)
        config.tabs.forEach { require(it.opacity in 0..100); if (it.asset.isNotBlank()) require(Regex("asset-[a-f0-9-]+\\.png").matches(it.asset)) }
    }
    fun asset(name: String): File {
        require(Regex("asset-[a-f0-9-]+\\.png").matches(name))
        return File(root, name)
    }
    fun decode(file: File, size: Int = 2048): Bitmap {
        require(file.isFile && file.length() in 1..16L * 1024 * 1024) { "图片缺失或超过 16 MiB" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth in 1..20_000 && bounds.outHeight in 1..20_000) { "图片尺寸无效或超过 20000 像素" }
        var sample = 1
        while (bounds.outWidth / sample > size || bounds.outHeight / sample > size || bounds.outWidth.toLong() * bounds.outHeight / sample / sample > 4_194_304) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("图片解码失败")
    }
    /** Copy SAF input now; no transient URI permission is retained in preferences. */
    fun copyImage(input: InputStream, lease: Theme2AssetLeases.Lease): File = input.use { source -> leases.create(lease) { output ->
        val temporary = File(root, ".pick-${UUID.randomUUID()}")
        try {
            var total = 0L
            temporary.outputStream().use { target ->
                val buffer = ByteArray(8192)
                while (true) { val count = source.read(buffer); if (count < 0) break; total += count; require(total <= 16L * 1024 * 1024) { "图片超过 16 MiB" }; target.write(buffer, 0, count) }
            }
            val bitmap = decode(temporary)
            try { output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
            require(output.length() <= 16L * 1024 * 1024) { "归一化图片超过 16 MiB" }
        } finally { temporary.delete() }
    }.first }
    fun cleanup() = leases.cleanup()
    fun exportZip(config: Theme2Config, output: OutputStream) {
        validate(config)
        Theme2Archive.exportZip(config, config.tabs.map { if (it.asset.isBlank()) null else asset(it.asset) }, output)
    }
    fun importZip(input: InputStream, lease: Theme2AssetLeases.Lease): Theme2Config {
        val staging = File(root, ".archive-${UUID.randomUUID()}")
        check(staging.mkdir())
        val created = mutableListOf<File>()
        try {
            val imported = Theme2Archive.importZip(input, staging)
            val tabs = imported.config.tabs.mapIndexed { index, tab ->
                val copied = imported.images[index]?.inputStream()?.let { copyImage(it, lease).also(created::add) }
                tab.copy(asset = copied?.name.orEmpty())
            }
            return imported.config.copy(tabs = tabs).also(::validate)
        } catch (error: Exception) { leases.discard(lease, created.map { it.name }.toSet()); throw error }
        finally { staging.deleteRecursively() }
    }
}
