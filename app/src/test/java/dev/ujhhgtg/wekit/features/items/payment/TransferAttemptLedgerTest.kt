package dev.ujhhgtg.wekit.features.items.payment

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TransferAttemptLedgerTest {
    private val first = "a".repeat(64)
    private val second = "b".repeat(64)
    @Test fun persistedUnknownAttemptCannotReplayAfterRestart() {
        val saved = TransferAttemptLedger.reserve(emptySet(), first, 100)!!
        val restored = saved.toList().toSet()
        assertNull(TransferAttemptLedger.reserve(restored, first, 101))
        assertNotNull(TransferAttemptLedger.reserve(restored, second, 101))
    }
    @Test fun fullLedgerKeepsRecentAttemptsInsteadOfEvicting() {
        val saved = TransferAttemptLedger.reserve(emptySet(), first, 100, 1)!!
        assertNull(TransferAttemptLedger.reserve(saved, second, 101, 1))
        assertNotNull(TransferAttemptLedger.reserve(saved, second, 172_800_100, 1))
    }
    @Test fun clockRollbackCannotReplayAnAttempt() {
        val saved = TransferAttemptLedger.reserve(emptySet(), first, 100)!!
        assertNull(TransferAttemptLedger.reserve(saved, first, 0))
    }
    @Test fun corruptEntriesAreDiscardedWithoutInventingAnAttempt() {
        val saved = TransferAttemptLedger.reserve(setOf("invalid", "-1:$first", "0:short"), second, 100)!!
        assertEquals(setOf("100:$second"), saved)
        assertThrows(IllegalArgumentException::class.java) { TransferAttemptLedger.reserve(emptySet(), "short", 100) }
    }
}
