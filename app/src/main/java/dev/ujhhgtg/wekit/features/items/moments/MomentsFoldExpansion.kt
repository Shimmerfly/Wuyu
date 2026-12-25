package dev.ujhhgtg.wekit.features.items.moments

/**
 * A fold is attached to a real post. Keep that post even if the host has already removed
 * its ID from the detail list. Only hide the detail affordance when all IDs are available.
 */
fun <T : Any> expandCachedMomentsGroups(
    page: List<T>,
    idOf: (T) -> Long,
    isGroup: (T) -> Boolean,
    isAd: (T) -> Boolean,
    memberIds: (T) -> List<Long>?,
    loadCached: (Long) -> T?,
    comparator: Comparator<T>,
    showAsPost: (T) -> Unit,
): List<T> {
    // Most refreshes contain no group. Preserve the host's list, including repeated
    // local rows, and avoid ID, ad, sorting and cache lookups altogether in that case.
    if (page.none(isGroup)) return page

    // Head rows can be recycled and one member can itself be the head of another group.
    // Preserve the first copy unless another copy holds the native details for this group.
    // Ads and local drafts have independent IDs.
    val byId = LinkedHashMap<Long, T>()
    val fixed = mutableListOf<Pair<Int, T>>()
    page.forEachIndexed { index, row ->
        val id = idOf(row)
        if (id == 0L || isAd(row)) {
            fixed += index to row
        } else {
            val first = byId.putIfAbsent(id, row)
            if (first != null && !isGroup(first) && isGroup(row)) byId[id] = row
        }
    }
    val queue = ArrayDeque(byId.values)
    val groups = mutableListOf<Pair<T, List<Long>>>()
    val added = LinkedHashMap<Long, T>()
    val missed = HashSet<Long>()
    var budget = 128
    while (queue.isNotEmpty()) {
        val row = queue.removeFirst()
        if (!isGroup(row)) continue
        val raw = memberIds(row) ?: continue
        if (raw.isEmpty() || raw.size > 128 || 0L in raw) continue
        groups += row to raw
        for (id in raw) {
            if (id in byId || id in added || id in missed || budget == 0) continue
            budget--
            val child = loadCached(id)
            if (child == null || idOf(child) != id || isAd(child)) {
                missed.add(id)
            } else {
                // The cached member can itself carry a fold flag.
                added[id] = child
                queue.addLast(child)
            }
        }
    }

    // Decide after collecting the entire page: two groups can share a member. A partial
    // group's native entry must still work, even if its head occurs in a complete group.
    if (groups.isEmpty()) return page
    for ((row, ids) in groups) {
        val head = idOf(row)
        if (ids.any { it != head } && ids.all { it in byId || it in added }) showAsPost(row)
    }
    // Deduplicate only rows actually involved in a group. Other presentation rows
    // may share an ID but have their own host meaning. Never sort ads or local drafts.
    val participating = mutableSetOf<Long>()
    for ((head, ids) in groups) {
        participating += idOf(head)
        participating.addAll(ids)
    }
    val seen = mutableSetOf<Long>()
    val posts = ArrayList<T>(page.size + added.size)
    var fixedIndex = 0
    page.forEachIndexed { index, row ->
        if (fixed.getOrNull(fixedIndex)?.first == index) {
            fixedIndex++
        } else {
            val id = idOf(row)
            if (id !in participating) posts += row
            else if (seen.add(id)) posts += byId.getValue(id)
        }
    }
    if (added.isEmpty() && posts.size + fixed.size == page.size) return page
    if (added.isNotEmpty()) {
        posts.addAll(added.values)
        posts.sortWith(comparator)
    }
    // Keep in-feed slots at their positions. A trailing run is a footer, anchored
    // after the final post rather than between an expanded head and its members.
    var footerStart = page.size
    for (i in fixed.indices.reversed()) {
        if (fixed[i].first != footerStart - 1) break
        footerStart--
    }
    for ((index, row) in fixed) {
        if (index >= footerStart) posts.add(row) else posts.add(index.coerceAtMost(posts.size), row)
    }
    return posts
}
