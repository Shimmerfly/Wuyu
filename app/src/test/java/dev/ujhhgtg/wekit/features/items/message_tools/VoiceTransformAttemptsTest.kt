package dev.ujhhgtg.wekit.features.items.message_tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class VoiceTransformAttemptsTest {
    @Test fun failedSubmissionCanRetryWithDelayButIsBounded() {
        val attempts = VoiceTransformAttempts()
        assertTrue(attempts.acquire("a", 1, 0))
        assertFalse(attempts.acquire("a", 1, 29_999))
        assertTrue(attempts.acquire("a", 1, 30_000))
        assertTrue(attempts.acquire("a", 1, 60_000))
        assertFalse(attempts.acquire("a", 1, 90_000))
        assertTrue(attempts.acquire("a", 1, 600_000))
    }
    @Test fun ObservedCompletionBlocksRetriesAndAccountsAreIndependent() {
        val attempts = VoiceTransformAttempts()
        assertTrue(attempts.acquire("a", 1, 0))
        attempts.complete("a", 1, 1)
        assertFalse(attempts.acquire("a", 1, 30_000))
        assertTrue(attempts.acquire("b", 1, 30_000))
    }
    @Test fun capacityDoesNotEvictRecentAttemptToMakeDuplicatePossible() {
        val attempts = VoiceTransformAttempts(1)
        assertTrue(attempts.acquire("a", 1, 0))
        assertFalse(attempts.acquire("a", 2, 1))
        assertFalse(attempts.acquire("a", 1, 2))
        assertTrue(attempts.acquire("a", 2, 600_000))
    }
    @Test fun invalidIdentityCannotConsumeCapacityAndDisableResetsState() {
        val attempts = VoiceTransformAttempts(1)
        assertFalse(attempts.acquire("", 1, 0))
        attempts.complete("a", 0, 0)
        assertTrue(attempts.acquire("a", 1, 0))
        attempts.clear()
        assertTrue(attempts.acquire("a", 1, 1))
    }
}
