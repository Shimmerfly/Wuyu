package dev.ujhhgtg.wekit.features.items.message_tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PendingMentionTest {
    @Test fun selectionIsBoundToExactSubmissionAndClearedAfterReturn() {
        val pending = PendingMention()
        val result = pending.submit("self", "r@chatroom", "body", listOf("one", "one")) {
            assertNull(pending.selected("other", "r@chatroom", "body"))
            assertNull(pending.selected("self", "x@chatroom", "body"))
            assertNull(pending.selected("self", "r@chatroom", "unrelated"))
            val request = pending.selected("self", "r@chatroom", "body")!!
            assertEquals(listOf("one"), request.members)
            pending.attached(request)
            assertNull(pending.selected("self", "r@chatroom", "body"))
            assertTrue(pending.hasSelection)
            "accepted"
        }
        assertTrue(result.attached)
        assertEquals("accepted", result.result)
        assertNull(pending.selected("self", "r@chatroom", "body"))
        assertFalse(pending.hasSelection)
    }

    @Test fun asynchronousOrUnmatchedSubmissionReportsNoAttachment() {
        val pending = PendingMention()
        val result = pending.submit("self", "r@chatroom", "body", listOf("one")) {
            var observed: PendingMention.Request? = null
            Thread { observed = pending.selected("self", "r@chatroom", "body") }.apply { start(); join() }
            assertNull(observed)
        }
        assertFalse(result.attached)
    }

    @Test fun nativeInputMatchesTheBodyAfterFooterAndComposerNormalization() {
        val pending = PendingMention()
        pending.submit("self", "r@chatroom", "  hello\u200b\r\n", listOf("one"), nativeInput = true) {
            assertNotNull(pending.selected("self", "r@chatroom", "  hello"))
            assertNull(pending.selected("self", "r@chatroom", "hello"))
            assertNull(pending.selected("self", "other@chatroom", "  hello"))
        }
        pending.submit("self", "r@chatroom", "hello\r\n", listOf("one")) {
            assertNotNull(pending.selected("self", "r@chatroom", "hello\r\n"))
            assertNull(pending.selected("self", "r@chatroom", "hello"))
        }
    }

    @Test fun captureCarriesMetadataAcrossThreadsWithoutLeakingSelectionToLaterTasks() {
        val pending = PendingMention()
        lateinit var captured: HashMap<String, Any?>
        val result = pending.submit("self", "r@chatroom", "body\n", listOf("selected"), nativeInput = true) {
            val selected = pending.selected("self", "r@chatroom", "body")!!
            captured = MentionMetadata.arguments(null,
                hashMapOf("atuserlist" to "<![CDATA[ordinary]]>", "similar_paste_seq" to "1,2"), selected.members).values
            pending.attached(selected)
            assertNull(pending.selected("self", "r@chatroom", "body"))
        }
        assertTrue(result.attached)
        var copiedByNativeTask: Map<String, Any?>? = null
        var backgroundSelection: PendingMention.Request? = null
        Thread {
            copiedByNativeTask = HashMap(captured)
            backgroundSelection = pending.selected("self", "r@chatroom", "body")
        }.apply { start(); join() }
        assertNull(backgroundSelection)
        assertEquals("<![CDATA[ordinary,selected]]>", copiedByNativeTask!!["atuserlist"])
        assertEquals("1,2", copiedByNativeTask!!["similar_paste_seq"])
        assertFalse(pending.hasSelection)
    }

    @Test fun failedOrNestedSubmissionCannotLeakSelection() {
        val pending = PendingMention()
        assertThrows(IllegalStateException::class.java) {
            pending.submit("self", "r@chatroom", "body", listOf("one")) {
                pending.submit("self", "r@chatroom", "next", listOf("two")) { }
            }
        }
        assertFalse(pending.hasSelection)
        assertFalse(pending.submit("self", "r@chatroom", "next", listOf("two")) { }.attached)
        assertThrows(IllegalArgumentException::class.java) {
            pending.submit("self", "r@chatroom", "body", (1..1001).map { "id$it" }) { }
        }
    }
}
