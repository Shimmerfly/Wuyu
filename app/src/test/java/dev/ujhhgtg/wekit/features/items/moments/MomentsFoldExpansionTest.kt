package dev.ujhhgtg.wekit.features.items.moments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MomentsFoldExpansionTest {
    private data class Row(val id: Long, val time: Int, val children: List<Long>? = null, val ad: Boolean = false)

    private val unfolded = mutableSetOf<Long>()

    private fun expand(page: List<Row>, cache: Map<Long, Row>) = expandCachedMomentsGroups(
        page, Row::id, { it.children != null }, Row::ad, Row::children, cache::get,
        compareByDescending<Row> { it.time }.thenByDescending { it.id }, { unfolded.add(it.id) },
    )

    @Test fun overlapsAndAlreadyVisibleChildrenAppearOnlyOnceInTimeOrder() {
        val page = listOf(Row(901, 13, listOf(901, 33, 32)), Row(32, 10), Row(902, 9, listOf(33, 31)), Row(30, 7))
        val cache = mapOf(33L to Row(33, 12), 31L to Row(31, 8))
        assertEquals(listOf(901L, 33L, 32L, 902L, 31L, 30L), expand(page, cache).map(Row::id))
    }

    @Test fun partialGroupsKeepTheirDetailsAndAdsStayUntouched() {
        val page = listOf(Row(901, 10, listOf(20, 21)), Row(902, 8, listOf(23), ad = true))
        val result = expand(page, mapOf(20L to Row(20, 9), 23L to Row(23, 6)))
        assertEquals(listOf(901L, 20L, 902L), result.map(Row::id))
        assertEquals(emptySet<Long>(), unfolded)
    }

    @Test fun cachedFoldedMembersAndVisibleHeadsAreNormalizedOnlyWhenComplete() {
        val head = Row(1, 9, listOf(2, 3, 2))
        val second = Row(2, 8, listOf(1, 2, 3))
        val third = Row(3, 7, listOf(3, 4))
        val result = expand(listOf(head, third), mapOf(2L to second))
        assertEquals(listOf(1L, 2L, 3L), result.map(Row::id))
        assertEquals(setOf(1L, 2L), unfolded)
    }

    @Test fun alreadyPresentMembersStillDisableTheFoldCard() {
        val page = listOf(Row(1, 12, listOf(1, 2)), Row(2, 10))
        assertSame(page, expand(page, emptyMap()))
        assertEquals(setOf(1L), unfolded)
    }

    @Test fun unrelatedModelOrEmptyMembershipNeverRemovesGroup() {
        val page = listOf(Row(901, 8, listOf(31)), Row(902, 7, listOf(0L)), Row(903, 5, listOf(903)))
        assertSame(page, expand(page, mapOf(31L to Row(80, 5))))
    }
}
