package dev.ujhhgtg.wekit.features.items.message_tools

import java.security.MessageDigest

/** Bounded send correlation. Recipient IDs live only until expiry/disable, never in diagnostics. */
class MentionWireAudit(private val capacity: Int = 128) {
    init { require(capacity > 0) }
    private data class Attempt(val at: Long, val members: List<String>, var observed: Boolean = false,
                               var boundClient: String? = null)
    private val pending = LinkedHashMap<String, MutableList<Attempt>>()
    private val observed = LinkedHashMap<String, Long>()
    private var account = ""
    private var blockedUntil = 0L
    private var lastResult = "尚未观察最终发送请求"
    private fun hash(value: String) = fingerprint(value)
    private fun key(talker: String, text: String, quote: Boolean) = hash("$quote\n$talker\n$text")
    private fun current(account: String, now: Long) {
        if (this.account != account) { clear(); this.account = account }
        val expired = pending.values.any { list -> list.any { now - it.at >= 120_000 && !it.observed && it.members.isNotEmpty() } }
        pending.values.forEach { attempts -> attempts.removeAll { now - it.at >= 120_000 } }
        pending.entries.removeAll { it.value.isEmpty() }
        observed.entries.removeAll { now - it.value >= 120_000 }
        if (expired) lastResult = "两分钟内未关联到最终请求；提醒送达未知"
    }
    @Synchronized fun expect(account: String, talker: String, text: String, quote: Boolean, recipients: List<String>, now: Long) {
        current(account, now)
        if (account.isBlank() || !talker.endsWith("@chatroom") || text.isBlank()) return
        if (now < blockedUntil) { blockedUntil = now + 120_000; return }
        val key = key(talker, text, quote)
        if (pending.values.sumOf { it.size } >= capacity) {
            // An unrecorded send may have the same body as a tracked send. Do not attach
            // the tracked recipients to its client ID while either send could still arrive.
            suspendRepair(now, "提醒关联队列已满")
            return
        }
        if (recipients.isNotEmpty()) PendingMention.validateMembers(recipients)
        pending.getOrPut(key) { mutableListOf() }.add(Attempt(now, recipients.distinct()))
        if (recipients.isNotEmpty()) lastResult = "提醒参数已交给原生流程，等待最终请求"
    }
    /** Only repair a unique explicit submission, bound to one host client ID including retries. */
    @Synchronized fun repairSource(account: String, talker: String, text: String, quote: Boolean,
                                    clientId: String, source: String, now: Long): String? {
        current(account, now)
        if (account.isBlank() || clientId.isBlank() || clientId == "0" || now < blockedUntil) return null
        val attempts = pending[key(talker, text, quote)] ?: return null
        val wireKey = hash("$quote\n$talker\n$clientId")
        val attempt = match(attempts, wireKey) ?: return null
        if (now - attempt.at !in 0 until 120_000) return null
        attempt.boundClient = wireKey
        // Bind ordinary sends too: their known client IDs must not make a later explicit
        // mention ambiguous, and their retries must never inherit that later selection.
        if (attempt.members.isEmpty()) return null
        val actual = MentionMetadata.members(source)
        if (actual.containsAll(attempt.members)) return null
        return MentionMetadata.merge(source, attempt.members)
    }

    @Synchronized fun failed(error: String) { lastResult = "最终请求处理失败：$error；保留原请求，接收端未验证" }
    @Synchronized fun observe(account: String, talker: String, text: String, quote: Boolean,
                              clientId: String, source: String, now: Long): String? {
        current(account, now)
        if (account.isBlank() || clientId.isBlank() || clientId == "0" || now < blockedUntil) return null
        val key = key(talker, text, quote)
        val wireKey = hash("$quote\n$talker\n$clientId")
        if (wireKey in observed) return null
        val attempts = pending[key] ?: return null
        val attempt = match(attempts, wireKey)
        if (attempt != null && now - attempt.at in 0 until 120_000) {
            attempt.boundClient = wireKey
        }
        // Ordinary sends need the same client history as mentions: their submission
        // can expire before a late retry, which must never claim a newer selection.
        // If history fills, suspend repair instead of dropping an exclusion record.
        if (observed.size >= capacity) {
            suspendRepair(now, "提醒请求关联记录已满")
            return lastResult
        }
        observed[wireKey] = now
        if (attempt != null && now - attempt.at in 0 until 120_000 && attempt.members.isEmpty()) {
            attempt.observed = true
            return null
        }
        if (attempts.none { it.members.isNotEmpty() }) return null
        if (attempt == null || now - attempt.at !in 0 until 120_000) {
            lastResult = "短时间内有同正文提交，无法唯一关联；提醒结果未知"
            return lastResult
        }
        val expected = attempt.members.toSet()
        attempt.observed = true
        // Both lists already live in this bounded in-memory correlation record. Compare directly;
        // do not hash/format every group member under the dispatcher lock. Diagnostics expose counts only.
        val actual = runCatching { MentionMetadata.members(source).toSet() }.getOrNull()
        lastResult = when {
            actual == null -> "关联请求的提醒来源无法解析；接收端未验证"
            !actual.containsAll(expected) -> "关联最终请求缺少 ${expected.count { it !in actual }} / ${expected.size} 个提醒对象；接收端未验证"
            else -> "关联最终请求已携带 ${expected.size} 个提醒对象；接收端通知仍未验证"
        }
        // Keep the binding until expiry so retries reuse their own recipients. Only unresolved
        // same-body submissions remain ambiguous; a known client no longer blocks the next send.
        return lastResult
    }
    private fun suspendRepair(now: Long, reason: String) {
        pending.clear()
        observed.clear()
        blockedUntil = now + 120_000
        lastResult = "$reason，等待两分钟无新提交后恢复发包补齐；原生提醒参数保留，结果未知"
    }
    private fun match(attempts: List<Attempt>, wireKey: String): Attempt? =
        attempts.singleOrNull { it.boundClient == wireKey }
            // Submission and observation expire on different clocks. An observed
            // retry whose submission expired must not take a newer unbound selection.
            ?: if (wireKey in observed) null else attempts.singleOrNull { it.boundClient == null }

    @Synchronized fun summary(account: String, now: Long): String { current(account, now); return lastResult }
    @Synchronized fun clear() { pending.clear(); observed.clear(); account = ""; blockedUntil = 0; lastResult = "尚未观察最终发送请求" }

    companion object {
        private fun fingerprint(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
