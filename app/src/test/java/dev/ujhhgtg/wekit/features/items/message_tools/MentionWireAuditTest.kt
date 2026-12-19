package dev.ujhhgtg.wekit.features.items.message_tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MentionWireAuditTest {
    @Test fun repairIsScopedToOneClientAndPreservesExistingMembers() {
        val audit = MentionWireAudit()
        audit.expect("self", "r@chatroom", "正文", true, listOf("a", "b"), 0)
        val existing = "<msgsource><silence>0</silence><atuserlist>c</atuserlist></msgsource>"
        val repaired = audit.repairSource("self", "r@chatroom", "正文", true, "first", existing, 1)!!
        assertEquals(listOf("c", "a", "b"), MentionMetadata.members(repaired))
        assertTrue(repaired.contains("<silence>0</silence>"))
        assertEquals(repaired, audit.repairSource("self", "r@chatroom", "正文", true, "first", existing, 2))
        assertNull(audit.repairSource("self", "r@chatroom", "正文", true, "second", existing, 3))
        assertNull(audit.repairSource("self", "r@chatroom", "正文", true, "first", repaired, 4))
    }
    @Test fun repairNeverGuessesAnAmbiguousOrExpiredSubmission() {
        val audit = MentionWireAudit()
        audit.expect("self", "r@chatroom", "正文", false, listOf("a"), 0)
        audit.expect("self", "r@chatroom", "正文", false, emptyList(), 1)
        assertNull(audit.repairSource("self", "r@chatroom", "正文", false, "one", "", 2))
        audit.clear()
        audit.expect("self", "r@chatroom", "正文", false, listOf("a"), 0)
        assertNull(audit.repairSource("other", "r@chatroom", "正文", false, "one", "", 2))
        audit.expect("self", "r@chatroom", "正文", false, listOf("a"), 0)
        assertNull(audit.repairSource("self", "r@chatroom", "正文", false, "one", "", 120_000))
    }
    private val room = "r@chatroom"
    private val source = "<msgsource><atuserlist><![CDATA[a,b]]></atuserlist></msgsource>"
    @Test fun finalSourceMustContainEveryExpectedRecipientAndDeliveryIsNeverClaimed() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, listOf("a", "b"), 0)
        val result = audit.observe("self", room, "正文", false, "client1", source, 1)!!
        assertTrue(result.contains("携带 2"))
        assertTrue(result.contains("未验证"))
        assertNull(audit.observe("self", room, "正文", false, "client1", source, 2))
    }
    @Test fun missingMetadataIsReportedInsteadOfTreatingNativeEntryAsSuccess() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, listOf("a", "b"), 0)
        assertTrue(audit.observe("self", room, "正文", false, "c", "<msgsource/>", 1)!!.contains("缺少 2 / 2"))
    }
    @Test fun differentAccountsBodiesRoomsAndMessageKindsNeverCorrelate() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, listOf("a"), 0)
        assertNull(audit.observe("self", room, "其他", false, "1", source, 1))
        assertNull(audit.observe("self", "other@chatroom", "正文", false, "1", source, 1))
        assertNull(audit.observe("self", room, "正文", true, "1", source, 1))
        assertNull(audit.observe("other", room, "正文", false, "1", source, 1))
        assertNull(audit.observe("self", room, "正文", false, "1", source, 1))
    }
    @Test fun ordinarySameBodySubmissionMakesAssociationAmbiguous() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, listOf("a"), 0)
        audit.expect("self", room, "正文", false, emptyList(), 1)
        assertTrue(audit.observe("self", room, "正文", false, "1", source, 2)!!.contains("无法唯一关联"))
    }
    @Test fun staleAttemptAndMissingClientIdCannotReportSuccess() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, listOf("a"), 0)
        assertNull(audit.observe("self", room, "正文", false, "0", source, 1))
        assertNull(audit.observe("self", room, "正文", false, "1", source, 120_000))
        assertTrue(audit.summary("self", 120_001).contains("未知"))
    }
    @Test fun malformedFinalXmlIsUnknown() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", true, listOf("a"), 0)
        assertTrue(audit.observe("self", room, "正文", true, "1", "not xml", 2)!!.contains("无法解析"))
    }
    @Test fun sequentialSameBodySendsKeepTheirOwnRecipientsIncludingRetries() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", true, listOf("a"), 0)
        val first = audit.repairSource("self", room, "正文", true, "first", "", 1)!!
        audit.observe("self", room, "正文", true, "first", first, 2)
        audit.expect("self", room, "正文", true, listOf("b"), 3)
        assertEquals(listOf("a"), MentionMetadata.members(audit.repairSource("self", room, "正文", true, "first", "", 4)))
        val second = audit.repairSource("self", room, "正文", true, "second", "", 5)!!
        assertEquals(listOf("b"), MentionMetadata.members(second))
        assertTrue(audit.observe("self", room, "正文", true, "second", second, 6)!!.contains("携带 1"))
        assertNull(audit.repairSource("self", room, "正文", true, "unknown", "", 7))
    }
    @Test fun ordinarySendBindingDoesNotBlockOrInheritALaterMention() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, emptyList(), 0)
        assertNull(audit.repairSource("self", room, "正文", false, "ordinary", "", 1))
        audit.expect("self", room, "正文", false, listOf("b"), 2)
        assertNull(audit.repairSource("self", room, "正文", false, "ordinary", "", 3))
        assertNull(audit.observe("self", room, "正文", false, "ordinary", "", 4))
        assertEquals(listOf("b"), MentionMetadata.members(audit.repairSource("self", room, "正文", false, "mention", "", 5)))
    }
    @Test fun completedNativeMetadataAlsoBindsBeforeLaterSameBodySends() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, listOf("a", "b"), 0)
        assertNull(audit.repairSource("self", room, "正文", false, "native", source, 1))
        audit.expect("self", room, "正文", false, listOf("c"), 2)
        assertEquals(listOf("c"), MentionMetadata.members(audit.repairSource("self", room, "正文", false, "next", "", 3)))
    }
    @Test fun expiredCandidateIsRemovedEvenWhenTheSameBodyHasANewerSubmission() {
        val audit = MentionWireAudit(2)
        audit.expect("self", room, "正文", false, listOf("a"), 0)
        audit.expect("self", room, "正文", false, listOf("b"), 100_000)
        assertNull(audit.repairSource("self", room, "正文", false, "ambiguous", "", 100_001))
        assertEquals(listOf("b"), MentionMetadata.members(audit.repairSource("self", room, "正文", false, "new", "", 120_000)))
        audit.expect("self", room, "不同正文", false, listOf("c"), 120_001)
        assertEquals(listOf("c"), MentionMetadata.members(audit.repairSource("self", room, "不同正文", false, "other", "", 120_002)))
    }
    @Test fun queueOverflowCannotAttachAnOlderSelectionToAnUntrackedSend() {
        val audit = MentionWireAudit(1)
        audit.expect("self", room, "正文", true, listOf("a"), 0)
        audit.expect("self", room, "正文", true, emptyList(), 1)
        assertNull(audit.repairSource("self", room, "正文", true, "ordinary", "", 2))
        assertNull(audit.observe("self", room, "正文", true, "ordinary", source, 3))
        audit.expect("self", room, "正文", true, listOf("b"), 100_000)
        assertNull(audit.repairSource("self", room, "正文", true, "ignored", "", 120_002))
        audit.expect("self", room, "正文", true, listOf("c"), 220_000)
        assertEquals(listOf("c"), MentionMetadata.members(audit.repairSource("self", room, "正文", true, "resumed", "", 220_001)))
    }
    @Test fun observedRequestWithAnotherClientIdCannotClaimTheBoundRecipients() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", true, listOf("a"), 0)
        audit.repairSource("self", room, "正文", true, "bound", "", 1)
        val result = audit.observe("self", room, "正文", true, "unrelated", source, 2)!!
        assertFalse(result.contains("已携带"))
    }
    @Test fun observedRetryCannotCaptureNewSelectionAfterOriginalAttemptExpires() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, listOf("a"), 0)
        val first = audit.repairSource("self", room, "正文", false, "old-client", "", 119_000)!!
        audit.observe("self", room, "正文", false, "old-client", first, 119_001)
        // The submission expired, but the successfully observed old client ID is
        // still retained. A late retry must not consume the new unbound selection.
        audit.expect("self", room, "正文", false, listOf("b"), 120_000)
        assertNull(audit.repairSource("self", room, "正文", false, "old-client", "", 120_001))
        val next = audit.repairSource("self", room, "正文", false, "new-client", "", 120_002)
        assertEquals(listOf("b"), MentionMetadata.members(next))
    }
    @Test fun ordinaryRetryCannotBecomeAMentionAfterItsSubmissionExpires() {
        val audit = MentionWireAudit()
        audit.expect("self", room, "正文", false, emptyList(), 0)
        assertNull(audit.repairSource("self", room, "正文", false, "ordinary", "", 119_000))
        assertNull(audit.observe("self", room, "正文", false, "ordinary", "", 119_001))
        audit.expect("self", room, "正文", false, listOf("b"), 120_000)
        assertNull(audit.repairSource("self", room, "正文", false, "ordinary", "", 120_001))
        assertEquals(listOf("b"), MentionMetadata.members(
            audit.repairSource("self", room, "正文", false, "mention", "", 120_002)))
    }
    @Test fun fullClientHistorySuspendsRepairInsteadOfForgettingOrdinaryRetries() {
        val audit = MentionWireAudit(1)
        audit.expect("self", room, "正文", false, emptyList(), 0)
        assertNull(audit.observe("self", room, "正文", false, "ordinary", "", 119_000))
        audit.expect("self", room, "正文", false, emptyList(), 120_000)
        assertTrue(audit.observe("self", room, "正文", false, "second", "", 120_001)!!.contains("已满"))
        audit.expect("self", room, "正文", false, listOf("b"), 120_002)
        assertNull(audit.repairSource("self", room, "正文", false, "ordinary", "", 120_003))
        assertNull(audit.repairSource("self", room, "正文", false, "second", "", 120_004))
        audit.expect("self", room, "正文", false, listOf("c"), 240_002)
        assertEquals(listOf("c"), MentionMetadata.members(
            audit.repairSource("self", room, "正文", false, "fresh", "", 240_003)))
    }
}
