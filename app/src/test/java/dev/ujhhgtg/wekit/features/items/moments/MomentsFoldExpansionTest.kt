package dev.ujhhgtg.wekit.features.items.moments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MomentsFoldExpansionTest {
    private data class Row(val id: Long, val time: Int, val children: List<Long>? = null, val ad: Boolean = false)

    private fun expand(page: List<Row>, cache: Map<Long, Row>) = expandCachedMomentsGroups(
        page, Row::id, { it.children != null }, Row::ad, Row::children, cache::get,
        compareByDescending<Row> { it.time }.thenByDescending { it.id },
    )

    @Test fun overlapsAndAlreadyVisibleChildrenAppearOnlyOnceInTimeOrder() {
        val page = listOf(Row(901, 13, listOf(901, 33, 32)), Row(32, 10), Row(902, 9, listOf(33, 31)), Row(30, 7))
        val cache = mapOf(33L to Row(33, 12), 31L to Row(31, 8))
        assertEquals(listOf(33L, 32L, 31L, 30L), expand(page, cache).map(Row::id))
    }

    @Test fun incompleteGroupsAndAdvertisementCardsAreLeftInPlace() {
        val page = listOf(Row(901, 10, listOf(20, 21)), Row(902, 8, listOf(23), ad = true))
        assertSame(page, expand(page, mapOf(20L to Row(20, 9), 23L to Row(23, 6))))
    }

    @Test fun unrelatedModelOrEmptyMembershipNeverRemovesGroup() {
        val page = listOf(Row(901, 8, listOf(31)), Row(902, 7, listOf(0L)), Row(903, 5, listOf(903)))
        assertSame(page, expand(page, mapOf(31L to Row(80, 5))))
    }
}
