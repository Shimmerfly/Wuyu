package dev.ujhhgtg.wekit.features.items.chat

import java.net.URI

/** Bounded diagnostics for child-process output, including split lines and final partial lines. */
class ReceiptTunnelOutput {
    private val pending = StringBuilder()
    private val recent = ArrayDeque<String>()
    private var lastFailure = ""
    @Volatile var address: String? = null
        private set

    @Synchronized fun append(text: String) {
        text.forEach { char ->
            if (char == '\n' || char == '\r') flush()
            else {
                pending.append(char)
                if (pending.length >= 4096) flush()
            }
        }
        // Parse complete lines only: the next chunk may extend a domain suffix.
    }

    @Synchronized fun finish() = flush()

    private fun flush() {
        val line = pending.toString().trim()
        pending.setLength(0)
        if (line.isEmpty()) return
        findAddress(line)
        val safe = redact(line).takeLast(500)
        recent.addLast(safe)
        while (recent.size > 16) recent.removeFirst()
        if (Regex("(?i)\\b(ERR|error|failed|failure|timeout|refused|x509)\\b").containsMatchIn(line)) lastFailure = safe
    }

    private fun findAddress(text: String) {
        if (address != null) return
        // Accept single-label and hyphenated names, but never the API host or a suffix spoof.
        Regex("https://[A-Za-z0-9.-]+(?=[:/\\s|\"<>]|$)").findAll(text).forEach { match ->
            val uri = runCatching { URI(match.value) }.getOrNull() ?: return@forEach
            val host = uri.host?.lowercase() ?: return@forEach
            if (!host.endsWith(".trycloudflare.com")) return@forEach
            val label = host.removeSuffix(".trycloudflare.com")
            if (label in setOf("api", "update", "www") || !label.matches(Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))) return@forEach
            address = "https://$host"
        }
    }

    @Synchronized fun diagnostic(): String = buildString {
        if (lastFailure.isNotEmpty()) append("最近错误：").append(lastFailure).append('\n')
        append(recent.takeLast(8).joinToString("\n"))
    }.ifEmpty { "进程尚未输出连接日志" }

    companion object {
        fun redact(value: String): String = value
            .replace(Regex("(?i)(https?://[^\\s/]+/)[a-f0-9]{48}(?=[/?\\s]|$)"), "$1[已隐藏]")
            .replace(Regex("(?i)((?:token|authorization|api[-_]?key)[=:]\\s*)[^\\s,]+"), "$1[已隐藏]")
    }
}
