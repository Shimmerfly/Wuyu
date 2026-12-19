package dev.ujhhgtg.wekit.features.items.chat

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TypingReceiptLedgerTest {
    private val key = TypingReceiptLedger.Key("me", "alice", 100, 1_000_000)
    @Test fun eventIsScopedToAccountAndPeer() {
        val ledger = TypingReceiptLedger()
        ledger.bind(key, true, key.createdAt, 100)
        assertFalse(ledger.observe("other", "alice", key.createdAt + 1, 101))
        assertFalse(ledger.observe("me", "bob", key.createdAt + 1, 101))
        assertTrue(ledger.observe("me", "alice", key.createdAt + 1, 101))
        assertTrue(ledger.isInferredRead(key))
    }
    @Test fun delayedEventDoesNotBlessNewlyBoundMessage() {
        val ledger = TypingReceiptLedger()
        ledger.bind(key, true, key.createdAt, 200)
        assertFalse(ledger.observe("me", "alice", key.createdAt + 100, 199))
        assertFalse(ledger.observe("me", "alice", key.createdAt + 100, 200))
        assertFalse(ledger.observe("me", "alice", key.createdAt, 201))
        assertTrue(ledger.observe("me", "alice", key.createdAt + 100, 201))
    }
    @Test fun onlyAcknowledgedPersonalMessagesAreCandidates() {
        val ledger = TypingReceiptLedger()
        listOf(key to false, key.copy(peer="g@chatroom") to true,
            key.copy(peer="gh_service") to true, key.copy(peer="me") to true,
            key.copy(id=0) to true).forEach { (candidate, delivered) ->
            ledger.bind(candidate, delivered, key.createdAt, 100)
            assertFalse(ledger.observe(candidate.account, candidate.peer, key.createdAt + 10, 200))
        }
    }
    @Test fun staleOrFutureMessagesAreNotEnrolled() {
        val ledger = TypingReceiptLedger()
        ledger.bind(key, true, key.createdAt - 1, 100)
        assertFalse(ledger.observe("me", "alice", key.createdAt + 1, 200))
        ledger.bind(key, true, key.createdAt + TypingReceiptLedger.MAX_MESSAGE_AGE + 1, 100)
        assertFalse(ledger.observe("me", "alice", key.createdAt + 1, 200))
    }
    @Test fun lateEvidenceExpiresPendingMessage() {
        val ledger = TypingReceiptLedger()
        ledger.bind(key, true, key.createdAt, 100)
        assertFalse(ledger.observe("me", "alice", key.createdAt + TypingReceiptLedger.MAX_MESSAGE_AGE + 1, 200))
        assertFalse(ledger.observe("me", "alice", key.createdAt + 1, 300))
    }
    @Test fun persistenceRetainsIdentityAndRejectsCorruptEvidence() {
        val ledger = TypingReceiptLedger()
        val at = key.createdAt + 100
        ledger.restore(listOf(TypingReceiptLedger.Evidence(key, at),
            TypingReceiptLedger.Evidence(key.copy(id=101), key.createdAt - 1),
            TypingReceiptLedger.Evidence(key.copy(id=102), at + 1000)), at)
        assertTrue(ledger.isInferredRead(key))
        assertFalse(ledger.isInferredRead(key.copy(createdAt=key.createdAt+1)))
        assertEquals(1, ledger.snapshot(at).size)
        assertTrue(ledger.snapshot(at + TypingReceiptLedger.RETENTION + 1).isEmpty())
    }
    @Test fun accountSwitchDropsPendingButKeepsStoredEvidence() {
        val ledger = TypingReceiptLedger()
        ledger.bind(key, true, key.createdAt, 100)
        ledger.clearPending()
        assertFalse(ledger.observe("me", "alice", key.createdAt + 1, 200))
        ledger.bind(key, true, key.createdAt, 300)
        assertTrue(ledger.observe("me", "alice", key.createdAt + 1, 400))
        ledger.clearPending()
        assertTrue(ledger.isInferredRead(key))
        ledger.clear()
        assertFalse(ledger.isInferredRead(key))
    }
    @Test fun recordsAndCandidatesAreBounded() {
        val ledger = TypingReceiptLedger(2)
        for (id in 1L..3L) ledger.bind(key.copy(id=id), true, key.createdAt, 100)
        assertTrue(ledger.observe("me", "alice", key.createdAt + 1, 200))
        assertFalse(ledger.isInferredRead(key.copy(id=1)))
        assertEquals(listOf(2L, 3L), ledger.snapshot(key.createdAt + 1).map { it.key.id })
    }
    @Test fun nativeEventUpdatesSentMessageEvenBeforeFirstViewBind() {
        val ledger = TypingReceiptLedger()
        assertEquals(1, ledger.observeCandidates("me", "alice", key.createdAt + 100, listOf(key)))
        ledger.bind(key, true, key.createdAt + 200, 500)
        assertTrue(ledger.isInferredRead(key))
    }
    @Test fun nativeEventNeverCoversLaterEqualOrOtherConversationMessages() {
        val ledger = TypingReceiptLedger()
        val at = key.createdAt + 100
        val invalid = listOf(key.copy(peer="bob"), key.copy(account="other"), key.copy(id=101, createdAt=at),
            key.copy(id=102, createdAt=at+1), key.copy(id=103, createdAt=at-TypingReceiptLedger.MAX_MESSAGE_AGE-1))
        assertEquals(1, ledger.observeCandidates("me", "alice", at, invalid + key))
        invalid.forEach { assertFalse(ledger.isInferredRead(it)) }
        assertEquals(0, ledger.observeCandidates("me", "alice", at+1, listOf(key)))
    }
    @Test fun replyTimestampDoesNotMarkMessagesSentAfterTheReply() {
        val ledger = TypingReceiptLedger()
        val later = key.copy(id=101, createdAt=key.createdAt+100)
        assertEquals(1, ledger.observeCandidates("me", "alice", key.createdAt+50, listOf(key, later)))
        assertTrue(ledger.isInferredRead(key)); assertFalse(ledger.isInferredRead(later))
    }
}
