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
    val byId = page.mapNotNull { row -> idOf(row).takeIf { it != 0L }?.let { it to row } }.toMap()
    val added = LinkedHashMap<Long, T>()
    val missed = HashSet<Long>()
    var budget = 128
    for (row in page) {
        if (isAd(row) || !isGroup(row) || idOf(row) == 0L) continue
        val raw = memberIds(row) ?: continue
        if (raw.isEmpty() || raw.size > 128 || 0L in raw) continue
        for (id in raw) {
            if (id in byId || id in added || id in missed || budget == 0) continue
            budget--
            val child = loadCached(id)
            if (child == null || idOf(child) != id || isAd(child)) {
                missed.add(id)
            } else {
                // The cached member can itself carry a fold flag.
                added[id] = child
            }
        }
    }

    // Decide after collecting the entire page: two groups can share a member. A partial
    // group's native entry must still work, even if its head occurs in a complete group.
    for (row in page.asSequence() + added.values.asSequence()) {
        if (isAd(row) || !isGroup(row)) continue
        val ids = memberIds(row) ?: continue
        val head = idOf(row)
        if (head != 0L && ids.size in 1..128 && ids.any { it != head } &&
            ids.all { id -> id != 0L && (byId[id] ?: added[id])?.let { !isAd(it) } == true }) {
            showAsPost(row)
        }
    }
    if (added.isEmpty()) return page
    return (page + added.values).sortedWith(comparator)
}
