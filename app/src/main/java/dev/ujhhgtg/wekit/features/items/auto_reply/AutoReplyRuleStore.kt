package dev.ujhhgtg.wekit.features.items.auto_reply

import dev.ujhhgtg.wekit.data.KvStore
import org.json.JSONArray
import org.json.JSONObject

object AutoReplyRuleStore {
    private var document by KvStore.prefOption("wuyu_auto_reply_rules_v1", "{\"version\":1,\"rules\":[]}")

    fun load(): List<AutoReplyRule> {
        val snapshot = document
        require(snapshot.length <= 1_000_000) { "自动回复规则文件过大" }
        val root = JSONObject(snapshot)
        require(root.getInt("version") == 1) { "自动回复规则版本不匹配" }
        val entries = root.getJSONArray("rules")
        require(entries.length() <= 100) { "最多支持 100 条规则" }
        val rules = (0 until entries.length()).map { index ->
            val entry = entries.getJSONObject(index)
            val conversations = entry.getJSONArray("conversations")
            val extraKeywords = entry.optJSONArray("additionalKeywords") ?: JSONArray()
            require(extraKeywords.length() <= 19) { "每条规则最多 20 个关键词" }
            require(conversations.length() <= 1000) { "单条规则最多限定 1000 个会话" }
            AutoReplyRule(
                id = entry.getString("id"),
                keyword = entry.getString("keyword"),
                reply = entry.getString("reply"),
                mode = ReplyMatchMode.valueOf(entry.getString("mode")),
                scope = ReplyScope.valueOf(entry.getString("scope")),
                conversations = (0 until conversations.length()).map { conversations.getString(it) }.toSet(),
                cooldownSeconds = entry.getInt("cooldownSeconds"),
                enabled = entry.getBoolean("enabled"),
                additionalKeywords = (0 until extraKeywords.length()).map { extraKeywords.getString(it) },
                mentionAll = entry.optBoolean("mentionAll", false),
                trigger = ReplyTrigger.valueOf(entry.optString("trigger", ReplyTrigger.INCOMING.name)),
                allowedSenders = entry.optJSONArray("allowedSenders")?.let { senders ->
                    require(senders.length() <= 1000)
                    (0 until senders.length()).map { senders.getString(it) }.toSet()
                }.orEmpty(),
            )
        }
        require(rules.map { it.id }.distinct().size == rules.size) { "规则 ID 重复" }
        return rules
    }

    fun save(rules: List<AutoReplyRule>) {
        require(rules.size <= 100) { "最多支持 100 条规则" }
        require(rules.map { it.id }.distinct().size == rules.size) { "规则 ID 重复" }
        val entries = JSONArray()
        rules.forEach { rule ->
            require(rule.conversations.size <= 1000) { "单条规则最多限定 1000 个会话" }
            entries.put(JSONObject().apply {
                put("id", rule.id)
                put("keyword", rule.keyword)
                put("additionalKeywords", JSONArray(rule.additionalKeywords))
                put("reply", rule.reply)
                put("mentionAll", rule.mentionAll)
                put("trigger", rule.trigger.name)
                put("allowedSenders", JSONArray(rule.allowedSenders.toList()))
                put("mode", rule.mode.name)
                put("scope", rule.scope.name)
                put("conversations", JSONArray(rule.conversations.toList()))
                put("cooldownSeconds", rule.cooldownSeconds)
                put("enabled", rule.enabled)
            })
        }
        val snapshot = JSONObject().put("version", 1).put("rules", entries).toString()
        require(snapshot.length <= 1_000_000) { "自动回复规则文件过大" }
        document = snapshot
    }
}
