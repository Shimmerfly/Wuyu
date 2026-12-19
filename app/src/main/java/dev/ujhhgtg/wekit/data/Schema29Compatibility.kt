package dev.ujhhgtg.wekit.data

import dev.ujhhgtg.wekit.data.structured.automationSchemaSql

/** Explicit compatibility with the published schema 29. Original generic tables stay intact.
 * Room runs these statements and its schema validation in the same transaction. */
object Schema29Compatibility {
    const val SOURCE_IDENTITY = "2ef8af41ad318d78c60088dd5c86a152"
    fun requireKnownIdentity(identity: String?) {
        check(identity == SOURCE_IDENTITY) {
            "数据库29结构尚未匹配，已保留原数据；identity=${identity ?: "missing"}"
        }
    }

    val sql: List<String> = buildList {
        add("CREATE TABLE wuyu_schema29_recovery AS SELECT * FROM room_master_table")
        add("ALTER TABLE linux_environments ADD COLUMN rootfsPath TEXT")
        add("ALTER TABLE linux_environments ADD COLUMN rootfsContentVersion TEXT")
        // Keep every cache row, including NULL sentinels, in an archive. Re-resolve for this build.
        add("ALTER TABLE dex_cache_descriptors RENAME TO wuyu_schema29_dex_descriptors")
        add("DROP INDEX IF EXISTS index_dex_cache_descriptors_hostVersion_technicalId")
        add("CREATE TABLE dex_cache_descriptors (hostVersion TEXT NOT NULL, technicalId TEXT NOT NULL, descriptorKey TEXT NOT NULL, descriptorValue TEXT NOT NULL, PRIMARY KEY(hostVersion, technicalId, descriptorKey))")
        add("CREATE INDEX index_dex_cache_descriptors_hostVersion_technicalId ON dex_cache_descriptors(hostVersion, technicalId)")
        addAll(automationSchemaSql)
        // New presets/seconds/multi-step rules cannot all execute identically in the old engine.
        // Preserve original enable preferences, and require reviewing these four imported rules.
        val automationKeys = "'自动抢红包','自动接收转账','自动点赞','自动转发'"
        add("CREATE TABLE wuyu_schema29_automation_preferences AS SELECT * FROM preference_entries WHERE namespace='wekit_prefs' AND `key` IN ($automationKeys)")
        add("UPDATE preference_entries SET valueLong=0, revision=revision+1 WHERE namespace='wekit_prefs' AND valueType='bool' AND `key` IN ($automationKeys)")

        for (key in listOf("自动抢红包", "自动接收转账", "自动点赞", "自动转发")) {
            add("INSERT OR IGNORE INTO preference_entries(namespace,`key`,valueType,valueLong,encodingVersion,revision,updatedAt,exportable) VALUES ('wekit_prefs','$key','bool',0,1,0,0,1)")
        }

        fun scalar(rule: String, field: String) = "(SELECT f.value FROM automation_scope_fields f WHERE f.feature=s.feature AND f.scopeType=s.scopeType AND f.scopeId=s.scopeId AND f.memberId=s.memberId AND f.ruleKey='$rule' AND f.field='$field')"
        fun bool(rule: String, field: String = "enabled"): String {
            val value = scalar(rule, field)
            return "CASE $value WHEN 'true' THEN 1 WHEN 'false' THEN 0 ELSE NULL END"
        }
        fun fields(): LinkedHashMap<String, String> = linkedMapOf()
        fun LinkedHashMap<String, String>.time() {
            put("timeEnabled", bool("timeRange"))
            for (bound in listOf("Start", "End")) {
                put("time${bound}Minute", "CAST(${scalar("timeRange", bound.lowercase() + "Second")} AS INTEGER) / 60")
            }
        }
        fun LinkedHashMap<String, String>.keyword(prefix: String) {
            put("${prefix}Enabled", bool(prefix))
            put("${prefix}Mode", scalar(prefix, "mode"))
            put("${prefix}Regex", scalar(prefix, "regex"))
            put("${prefix}IgnoreCase", bool(prefix, "ignoreCase"))
        }
        fun LinkedHashMap<String, String>.delayAndReply() {
            put("delayEnabled", bool("delay")); put("delayBaseMs", scalar("delay", "baseMs"))
            put("delayRandomRangeMs", scalar("delay", "randomRangeMs"))
            put("notificationEnabled", bool("notification"))
            // Multi-step/quoted/media replies have no exact old representation; retain raw rows,
            // and do not execute a truncated reply. Only a single immediate text step is imported.
            val matching = "v.feature=s.feature AND v.scopeType=s.scopeType AND v.scopeId=s.scopeId AND v.memberId=s.memberId AND v.ruleKey='reply'"
            val simple = "NOT EXISTS (SELECT 1 FROM automation_scope_list_values v WHERE $matching AND (v.position<>0 OR (v.field='step.kind' AND v.value<>'TEXT') OR (v.field='step.delayMs' AND v.value<>'0') OR (v.field='step.randomDelay' AND v.value<>'false'))) AND COALESCE(${scalar("reply", "asQuote")}, 'false')='false'"
            put("replyEnabled", "CASE WHEN $simple THEN ${bool("reply")} ELSE 0 END")
            put("replyText", "(SELECT v.value FROM automation_scope_list_values v WHERE $matching AND v.field='step.content' AND v.position=0)")
        }
        fun rows(feature: String, table: String, keys: Map<String, String>, values: Map<String, String>) {
            val columns = keys + values
            add("INSERT INTO $table (${columns.keys.joinToString(",") { "`$it`" }}) SELECT ${columns.values.joinToString(",")} FROM automation_scopes s WHERE s.feature='$feature' AND s.scopeType IN ('GLOBAL','CONTACT','GROUP_MEMBER')")
        }
        val contactKeys = linkedMapOf("scopeType" to "s.scopeType", "talkerId" to "s.scopeId", "memberId" to "s.memberId")
        rows("RED_PACKET", "red_packet_rules", contactKeys, fields().apply {
            put("grabEnabled", bool("grab")); put("grabSelfEnabled", bool("grabSelf")); put("receiveMode", scalar("receiveMode", "value"))
            time(); keyword("keyword"); keyword("skipKeyword"); delayAndReply()
        })
        rows("TRANSFER", "transfer_rules", contactKeys, fields().apply {
            put("acceptEnabled", bool("accept")); time(); put("amountEnabled", bool("amountRange"))
            put("amountMinimumYuan", scalar("amountRange", "minimumYuan")); put("amountMaximumYuan", scalar("amountRange", "maximumYuan"))
            keyword("memoKeyword"); delayAndReply()
        })
        for ((kind, feature) in listOf("LIKE" to "MOMENTS_LIKE", "REPOST" to "MOMENTS_REPOST")) {
            val keys = linkedMapOf("featureKind" to "'$kind'", "scopeType" to "s.scopeType", "ownerId" to "s.scopeId")
            rows(feature, "moment_automation_rules", keys, fields().apply {
                put("processEnabled", bool("process")); put("actionEnabled", bool("action")); put("actionValue", scalar("action", "action"))
                put("modeEnabled", bool("mode")); put("modeValue", scalar("mode", "mode"))
                put("intervalEnabled", bool("interval")); put("intervalMilliseconds", scalar("interval", "milliseconds"))
                time(); keyword("keyword"); put("contentTypeEnabled", bool("contentType"))
                put("maximumAgeEnabled", bool("maximumAge")); put("maximumAgeHours", scalar("maximumAge", "maximumHours"))
            })
            add("INSERT INTO moment_automation_keywords SELECT '$kind',scopeType,scopeId,position,value FROM automation_scope_list_values WHERE feature='$feature' AND ruleKey='keyword' AND field='strings' AND scopeType IN ('GLOBAL','CONTACT','GROUP_MEMBER')")
            add("INSERT INTO moment_automation_content_types SELECT DISTINCT '$kind',scopeType,scopeId,CAST(value AS INTEGER) FROM automation_scope_list_values WHERE feature='$feature' AND ruleKey='contentType' AND field='typeIds' AND scopeType IN ('GLOBAL','CONTACT','GROUP_MEMBER')")
            add("INSERT OR IGNORE INTO moment_automation_rules (featureKind,scopeType,ownerId) VALUES ('$kind','GLOBAL','')")
        }
        for ((rule, kind) in listOf("keyword" to "KEYWORD", "skipKeyword" to "SKIP_KEYWORD")) {
            add("INSERT INTO red_packet_keywords SELECT scopeType,scopeId,memberId,'$kind',position,value FROM automation_scope_list_values WHERE feature='RED_PACKET' AND ruleKey='$rule' AND field='strings' AND scopeType IN ('GLOBAL','CONTACT','GROUP_MEMBER')")
        }
        add("INSERT INTO transfer_keywords SELECT scopeType,scopeId,memberId,position,value FROM automation_scope_list_values WHERE feature='TRANSFER' AND ruleKey='memoKeyword' AND field='strings' AND scopeType IN ('GLOBAL','CONTACT','GROUP_MEMBER')")
        add("INSERT OR IGNORE INTO red_packet_rules (scopeType,talkerId,memberId) VALUES ('GLOBAL','','')")
        add("INSERT OR IGNORE INTO transfer_rules (scopeType,talkerId,memberId) VALUES ('GLOBAL','','')")
        // Old JSON snapshots must not overwrite the reconstructed current automation settings.
        for (key in listOf("RedPacketSettings", "TransferSettings", "AutoLikeMomentsSettings", "AutoRepostMomentsSettings")) {
            add("INSERT OR IGNORE INTO documents(namespace,`key`,content,formatVersion,updatedAt,exportable) VALUES ('migration','json-tables-v1/json/$key','completed',1,0,1)")
        }
    }
}
