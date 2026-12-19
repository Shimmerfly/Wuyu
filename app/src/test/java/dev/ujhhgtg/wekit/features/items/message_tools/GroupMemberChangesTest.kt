package dev.ujhhgtg.wekit.features.items.message_tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GroupMemberChangesTest {
    @Test fun detectsReplacementAtSameCountAndIndependentRename() {
        val before = GroupMemberSnapshot(setOf("a", "b"), 2, mapOf("a" to "old", "b" to "B"))
        val after = GroupMemberSnapshot(setOf("a", "c"), 2, mapOf("a" to "new", "c" to "C"))
        assertEquals(setOf(GroupMemberChange("c", GroupMemberChange.Kind.JOINED),
            GroupMemberChange("b", GroupMemberChange.Kind.LEFT),
            GroupMemberChange("a", GroupMemberChange.Kind.RENAMED, "old", "new")), groupMemberChanges(before, after).toSet())
    }
    @Test fun initialMissingAndPartialSnapshotsDoNotCreateFalseExits() {
        val full = GroupMemberSnapshot(setOf("a", "b"), 2, mapOf("a" to "A"))
        for (partial in listOf(null, full.copy(members = emptySet()), full.copy(members = setOf("a")))) {
            assertTrue(groupMemberChanges(partial, full).isEmpty())
            assertTrue(groupMemberChanges(full, partial).isEmpty())
        }
        assertTrue(groupMemberChanges(full, full.copy(names = emptyMap())).isEmpty())
        assertEquals(listOf(GroupMemberChange("a", GroupMemberChange.Kind.RENAMED, "A", "")),
            groupMemberChanges(full, full.copy(names = mapOf("a" to ""))))
    }
}
