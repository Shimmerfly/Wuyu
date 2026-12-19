package dev.ujhhgtg.wekit.utils

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object AudioUtils {

    /** Export any locally decodable recording using the native encoder's 24 kHz mono contract. */
    fun anyToMp3(sourcePath: String, targetPath: String): Boolean = exportAudio(sourcePath, targetPath, false)

    fun anyToWav(sourcePath: String, targetPath: String): Boolean = exportAudio(sourcePath, targetPath, true)

    private fun exportAudio(sourcePath: String, targetPath: String, wav: Boolean): Boolean {
        val target = File(targetPath).absoluteFile
        require(File(sourcePath).canonicalFile != target.canonicalFile) { "输入与输出不能是同一文件" }
        val temporaries = mutableListOf<File>()
        return try {
            val decoded = File.createTempFile("wuyu-decoded-", ".pcm", target.parentFile).also(temporaries::add)
            val normalized = File.createTempFile("wuyu-mono-", ".pcm", target.parentFile).also(temporaries::add)
            val encoded = File.createTempFile("wuyu-export-", if (wav) ".wav" else ".mp3", target.parentFile).also(temporaries::add)
            val format = if (MediaFileTypeDetector.detectAudio(File(sourcePath).toPath()) == MediaFileTypeDetector.AudioFormat.SILK) {
                check(silkToPcm(sourcePath, decoded.absolutePath)) { "SILK 解码失败" }
                AndroidAudioDecoder.DecodedPcm(24_000, 1)
            } else AndroidAudioDecoder.decodeToPcm16(sourcePath, decoded)
            PcmAudio.normalize24kMono(decoded, normalized, format.sampleRate, format.channelCount)
            if (wav) {
                val length = normalized.length()
                check(length <= Int.MAX_VALUE - 44L) { "音频数据过大" }
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(length.toInt() + 36)
                header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
                header.putShort(1).putShort(1).putInt(24_000).putInt(48_000).putShort(2).putShort(16)
                header.put("data".toByteArray(Charsets.US_ASCII)).putInt(length.toInt())
                encoded.outputStream().use { output ->
                    output.write(header.array())
                    normalized.inputStream().use { it.copyTo(output) }
                }
            } else {
                check(pcmToMp3(normalized.absolutePath, encoded.absolutePath)) { "MP3 编码失败" }
                check(MediaFileTypeDetector.detectAudio(encoded.toPath()) == MediaFileTypeDetector.AudioFormat.MP3) {
                    "编码结果不是有效 MP3"
                }
            }
            check(encoded.isFile && encoded.length() > if (wav) 44L else 0L) { "音频结果为空" }
            check(!Thread.currentThread().isInterrupted) { "音频转换已中止" }
            Files.move(encoded.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (error: Exception) {
            WeLogger.e("AudioUtils", "audio export failed", error)
            false
        } finally {
            temporaries.forEach { it.delete() }
        }
    }

    fun anyToSilk(sourcePath: String, silkPath: String): Boolean {
        if (nativeAnyToSilk(sourcePath, silkPath)) return true

        val silkFile = File(silkPath).absoluteFile
        var pcmFile: File? = null
        return try {
            val temporaryPcm = File.createTempFile("wekit-audio-", ".pcm", silkFile.parentFile)
            pcmFile = temporaryPcm
            val decoded = AndroidAudioDecoder.decodeToPcm16(sourcePath, temporaryPcm)
            val converted = pcmToSilk(
                temporaryPcm.absolutePath,
                silkPath,
                decoded.sampleRate,
                decoded.channelCount,
            )
            if (!converted) silkFile.delete()
            converted
        } catch (error: Exception) {
            WeLogger.e("AudioUtils", "Android audio decoder fallback failed", error)
            silkFile.delete()
            false
        } finally {
            pcmFile?.delete()
        }
    }

    private external fun nativeAnyToSilk(sourcePath: String, silkPath: String): Boolean
    private external fun pcmToSilk(
        pcmPath: String,
        silkPath: String,
        sampleRate: Int,
        channelCount: Int,
    ): Boolean

    external fun silkToPcm(silkPath: String, pcmPath: String): Boolean
    external fun pcmToMp3(pcmPath: String, mp3Path: String): Boolean
    external fun getDurationMs(path: String): Long
}
