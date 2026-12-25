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

    @Test fun nestedCyclesResolveOnlyOnceAndDoNotKeepDuplicateHeads() {
        val head = Row(1, 9, listOf(1, 2))
        val reads = mutableListOf<Long>()
        val cache = mapOf(2L to Row(2, 8, listOf(3, 1)), 3L to Row(3, 7, listOf(2)))
        val result = expandCachedMomentsGroups(
            listOf(head, head.copy(time = 4)), Row::id, { it.children != null }, Row::ad, Row::children,
            { id -> reads += id; cache[id] }, compareByDescending<Row> { it.time }, { unfolded.add(it.id) },
        )
        assertEquals(listOf(1L, 2L, 3L), result.map(Row::id))
        assertEquals(listOf(2L, 3L), reads)
        assertEquals(setOf(1L, 2L, 3L), unfolded)
    }

    @Test fun duplicatePlainRowDoesNotHideDetailsFromAPartialGroup() {
        val head = Row(3, 9, listOf(3, 2, 1))
        val result = expand(listOf(Row(3, 9), head), mapOf(2L to Row(2, 8)))
        assertSame(head, result.first())
        assertEquals(listOf(3L, 2L), result.map(Row::id))
        assertEquals(emptySet<Long>(), unfolded)
    }

    @Test fun ordinaryPageKeepsRepeatedRowsAndDoesNotReadCacheOrSortKeys() {
        val page = listOf(Row(0, 3), Row(50, 2), Row(50, 1), Row(50, 0, ad = true))
        val result = expandCachedMomentsGroups(
            page, { error("unnecessary ID read") }, { it.children != null }, { error("unnecessary ad read") },
            { error("no group") }, { error("unexpected lookup") }, Comparator { _, _ -> error("unexpected sort") },
            { error("unexpected change") },
        )
        assertSame(page, result)
    }

    @Test fun expansionPreservesAdsDraftsAndRepeatedRowsOutsideTheGroup() {
        val first = Row(103, 9, listOf(103, 102))
        val ad = Row(102, 100, ad = true)
        val draft = Row(0, -1)
        val page = listOf(first, ad, Row(101, 7), draft, Row(101, 6))
        val result = expand(page, mapOf(102L to Row(102, 8)))
        assertSame(ad, result[1])
        assertSame(draft, result[3])
        assertEquals(listOf(103L, 102L, 102L, 0L, 101L, 101L), result.map(Row::id))
        assertEquals(setOf(103L), unfolded)
    }

    @Test fun expansionKeepsConsecutiveFooterRowsAfterTheLastNewMember() {
        val head = Row(30, 30, listOf(29, 28))
        val slot = Row(10, 31, ad = true)
        val footer = listOf(Row(0, 100), Row(29, 101, ad = true))
        val page = listOf(slot, head) + footer
        val result = expand(page, mapOf(29L to Row(29, 29), 28L to Row(28, 28)))
        assertSame(slot, result.first())
        assertEquals(listOf(30L, 29L, 28L), result.subList(1, 4).map(Row::id))
        assertEquals(footer, result.takeLast(2))
        assertEquals(setOf(30L), unfolded)
    }

    @Test fun aDeepChainStopsAtBudgetAndPreservesThePartialGroup() {
        val cache = (2L..150L).associateWith { Row(it, 200 - it.toInt(), listOf(it + 1)) }
        val result = expand(listOf(Row(1, 199, listOf(2))), cache)
        assertEquals(129, result.size)
        assertEquals((1L..128L).toSet(), unfolded)
    }
}
