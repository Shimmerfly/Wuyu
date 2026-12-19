package dev.ujhhgtg.wekit.features.items.moments

/**
 * Expands complete groups against a local page, without replacing a group if any listed
 * member is unavailable. A member already present in the original page isn't inserted twice.
 */
internal fun <T : Any> expandCachedMomentsGroups(
    page: List<T>,
    idOf: (T) -> Long,
    isGroup: (T) -> Boolean,
    isAd: (T) -> Boolean,
    memberIds: (T) -> List<Long>?,
    loadCached: (Long) -> T?,
    comparator: Comparator<T>,
): List<T> {
    val byId = page.mapNotNull { row -> idOf(row).takeIf { it != 0L }?.let { it to row } }.toMap()
    val added = LinkedHashMap<Long, T>()
    val replacedPositions = HashSet<Int>()
    var budget = 128
    for ((position, row) in page.withIndex()) {
        if (budget <= 0 || isAd(row) || !isGroup(row)) continue
        val raw = memberIds(row) ?: continue
        if (raw.isEmpty() || raw.size > budget || 0L in raw) continue
        val groupId = idOf(row)
        val ids = raw.filter { it != groupId }.distinct()
        if (ids.isEmpty()) continue
        budget -= raw.size
        val replacements = LinkedHashMap<Long, T>()
        for (id in ids) {
            val child = byId[id] ?: added[id] ?: loadCached(id) ?: break
            if (idOf(child) != id || isAd(child) || isGroup(child)) break
            replacements[id] = child
        }
        if (replacements.size != ids.size) continue
        replacements.forEach { (id, child) -> if (id !in byId) added[id] = child }
        replacedPositions.add(position)
    }
    if (replacedPositions.isEmpty()) return page
    return (page.filterIndexed { index, _ -> index !in replacedPositions } + added.values).sortedWith(comparator)
}
