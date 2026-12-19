package dev.ujhhgtg.wekit.features.items.auto_reply

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AutoReplyEngineTest {
    private fun outgoing() = AutoReplyRule("out", "集合", "", scope = ReplyScope.GROUP,
        conversations = setOf("chosen@chatroom"), mentionAll = true, trigger = ReplyTrigger.OUTGOING_MENTION)

    @Test fun outgoingKeywordsOnlyAttachToChosenGroupAndEnabledRule() {
        val rule = outgoing().copy(additionalKeywords = listOf("出发"))
        assertTrue(rule.matchesOutgoing("chosen@chatroom", "出发"))
        assertFalse(rule.matchesOutgoing("other@chatroom", "集合"))
        assertFalse(rule.matchesOutgoing("friend", "集合"))
        assertFalse(rule.matchesOutgoing("chosen@chatroom", "现在集合"))
        assertTrue(rule.copy(mode = ReplyMatchMode.CONTAINS).matchesOutgoing("chosen@chatroom", "现在集合"))
        assertFalse(rule.copy(enabled = false).matchesOutgoing("chosen@chatroom", "集合"))
    }

    @Test fun outgoingRulesNeverCreateIncomingReplyAndDoNotBlockLaterReplyRule() {
        val rule = outgoing()
        val incoming = rule.copy(id = "incoming", trigger = ReplyTrigger.INCOMING, reply = "收到")
        val message = AutoReplyMessage("chosen@chatroom", 5, 100, "集合", isGroup = true)
        assertNull(AutoReplyEngine(0).select(message, listOf(rule), 100, 0))
        assertEquals("收到", AutoReplyEngine(0).select(message, listOf(rule, incoming), 100, 0)?.text)
        assertFalse(incoming.matchesOutgoing("chosen@chatroom", "集合"))
    }

    @Test fun outgoingBlankReplyCannotBecomeAnIncomingRuleOrLoseMentionScope() {
        val rule = outgoing()
        assertThrows(IllegalArgumentException::class.java) { rule.copy(trigger = ReplyTrigger.INCOMING) }
        assertThrows(IllegalArgumentException::class.java) { rule.copy(mentionAll = false) }
        assertThrows(IllegalArgumentException::class.java) { rule.copy(conversations = emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { rule.copy(scope = ReplyScope.PRIVATE) }
    }

    private val started = 1_000_000L
    private fun rule(id: String = "rule", keyword: String = "hello") =
        AutoReplyRule(id, keyword, "reply-$id", cooldownSeconds = 1)
    private fun message(id: Long = 1, talker: String = "friend", text: String = "hello") =
        AutoReplyMessage(talker, id, started + 100, text)

    @Test fun mentionRulesRequireExplicitGroupsAndRespectSenderAndDeduplication() {
        assertThrows(IllegalArgumentException::class.java) { rule().copy(mentionAll = true) }
        val group = rule().copy(scope = ReplyScope.GROUP, conversations = setOf("room@chatroom"),
            mentionAll = true, allowedSenders = setOf("member"))
        val engine = AutoReplyEngine(started)
        assertNull(engine.select(message(1, "room@chatroom").copy(isGroup = true, senderId = "other"),
            listOf(group), started + 100, 0))
        val msg = message(2, "room@chatroom").copy(isGroup = true, senderId = "member")
        assertTrue(engine.select(msg, listOf(group), started + 100, 1)!!.mentionAll)
        assertNull(engine.select(msg, listOf(group), started + 1100, 1001))
    }

    @Test
    fun alternativeKeywordsShareRulePriorityDeduplicationAndCooldown() {
        val engine = AutoReplyEngine(started)
        val multi = rule().copy(additionalKeywords = listOf("你好", "hi"))
        val later = rule("later", "你好")
        val rules = listOf(multi, later)
        assertEquals("rule", engine.select(message(text = "你好"), rules, started + 100, 0)?.ruleId)
        assertNull(engine.select(message(2, text = "hi"), rules, started + 200, 100))
        assertNull(engine.select(message(text = "你好"), rules, started + 1100, 1000))
        assertEquals("rule", engine.select(message(3, text = "hi"), rules, started + 1100, 1000)?.ruleId)
        assertEquals("rule", engine.select(message(4, text = "say hi"), listOf(multi.copy(mode = ReplyMatchMode.CONTAINS)), started + 2100, 2000)?.ruleId)
        assertNull(engine.select(message(5, text = "HI"), rules, started + 3100, 3000))
    }

    @Test
    fun exactAndContainsMatchingRespectPriorityAndCase() {
        val engine = AutoReplyEngine(started)
        val rules = listOf(rule(), rule("contains").copy(mode = ReplyMatchMode.CONTAINS))
        assertEquals("rule", engine.select(message(), rules, started + 100, 0)?.ruleId)
        assertEquals("contains", engine.select(message(2, text = "say hello"), rules, started + 100, 0)?.ruleId)
        assertNull(engine.select(message(3, text = "HELLO"), rules, started + 100, 0))
    }

    @Test
    fun scopesDisabledRulesAndConversationRestrictionsCompose() {
        val engine = AutoReplyEngine(started)
        val group = rule("group").copy(scope = ReplyScope.GROUP, conversations = setOf("room@chatroom"))
        val rules = listOf(rule().copy(enabled = false), group)
        assertNull(engine.select(message(), rules, started + 100, 0))
        assertNull(engine.select(message(2, "other@chatroom").copy(isGroup = true), rules, started + 100, 0))
        assertEquals("group", engine.select(message(3, "room@chatroom").copy(isGroup = true), rules, started + 100, 0)?.ruleId)
    }

    @Test
    fun selfOfficialSystemHistoryFutureAndUnidentifiedMessagesAreIgnored() {
        val engine = AutoReplyEngine(started)
        val denied = listOf(
            message().copy(isSelf = true), message(2).copy(isOfficial = true),
            message(3).copy(isSystem = true), message(4).copy(createdAtMillis = started - 1),
            message(5).copy(createdAtMillis = started + 40_000), message(0),
        )
        denied.forEach { assertNull(engine.select(it, listOf(rule()), started + 100, 0)) }
        assertNull(engine.select(message(6), listOf(rule()), started + 121_000, 0))
        assertNotNull(engine.select(message(7), listOf(rule()), started + 100, 0))
    }

    @Test
    fun duplicateIsNotRetriedAfterCooldownAndIdsAreScopedByConversation() {
        val engine = AutoReplyEngine(started)
        val rules = listOf(rule())
        assertNotNull(engine.select(message(), rules, started + 100, 0))
        assertNull(engine.select(message(), rules, started + 1100, 1000))
        assertNotNull(engine.select(message(talker = "friend2"), rules, started + 1100, 1000))
    }

    @Test
    fun cooldownReservesAttemptsAndDoesNotFallThroughToLaterMatchingRule() {
        val engine = AutoReplyEngine(started)
        val rules = listOf(rule(), rule("later"))
        assertEquals("rule", engine.select(message(), rules, started + 100, 0)?.ruleId)
        // No success acknowledgement is needed: even a failed submission must not cause a storm.
        assertNull(engine.select(message(2), rules, started + 200, 999))
        assertEquals("rule", engine.select(message(3), rules, started + 1100, 1000)?.ruleId)
    }

    @Test
    fun alreadyObservedUnmatchedMessageCannotReplyAfterEditingRules() {
        val engine = AutoReplyEngine(started)
        assertNull(engine.select(message(), emptyList(), started + 100, 0))
        assertNull(engine.select(message(), listOf(rule()), started + 100, 1))
        assertNotNull(engine.select(message(2), listOf(rule()), started + 100, 1))
    }

    @Test
    fun concurrentCallbacksReserveOnlyOneReply() {
        val engine = AutoReplyEngine(started)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results = pool.invokeAll((1..64).map {
                Callable { engine.select(message(), listOf(rule()), started + 100, 0) }
            })
            assertEquals(1, results.count { it.get() != null })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun capacityDoesNotEvictRecentIdsAndExpiresWithoutReplayingOldMessages() {
        val engine = AutoReplyEngine(started, capacity = 2)
        val rules = listOf(rule())
        assertNotNull(engine.select(message(), rules, started + 100, 0))
        assertNotNull(engine.select(message(2), rules, started + 1100, 1000))
        assertNull(engine.select(message(3), rules, started + 2100, 2000))
        assertNull(engine.select(message(), rules, started + 2100, 2000))
        val later = message(4).copy(createdAtMillis = started + 200_000)
        assertNotNull(engine.select(later, rules, started + 200_000, 200_000))
        assertNull(engine.select(message(), rules, started + 200_000, 201_000))
    }

    @Test
    fun cooldownUsesMonotonicTimeWhenWallClockMovesBackwards() {
        val engine = AutoReplyEngine(started)
        assertNotNull(engine.select(message(), listOf(rule()), started + 1000, 1000))
        assertNull(engine.select(message(2), listOf(rule()), started + 100, 1500))
        assertNotNull(engine.select(message(3), listOf(rule()), started + 100, 2000))
    }

    @Test
    fun invalidRuleCannotCreateEmptyMatchesOrUnboundedReplies() {
        assertThrows(IllegalArgumentException::class.java) { rule(keyword = " ") }
        assertThrows(IllegalArgumentException::class.java) { rule().copy(reply = " ") }
        assertThrows(IllegalArgumentException::class.java) { rule().copy(cooldownSeconds = 0) }
        assertThrows(IllegalArgumentException::class.java) { rule().copy(reply = "x".repeat(4001)) }
    }
}
