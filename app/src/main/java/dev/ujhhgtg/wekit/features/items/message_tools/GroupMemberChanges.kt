package dev.ujhhgtg.wekit.features.items.message_tools

data class GroupMemberSnapshot(val members: Set<String>, val count: Int, val names: Map<String, String>)
data class GroupMemberChange(val member: String, val kind: Kind, val before: String = "", val after: String = "") {
    enum class Kind { JOINED, LEFT, RENAMED }
}

/** Only compare complete member snapshots; initial/partial synchronizations are not exits. */
fun groupMemberChanges(before: GroupMemberSnapshot?, after: GroupMemberSnapshot?): List<GroupMemberChange> {
    if (before == null || after == null || before.members.isEmpty() || after.members.isEmpty() ||
        before.members.size != before.count || after.members.size != after.count) return emptyList()
    return buildList {
        (after.members - before.members).forEach { add(GroupMemberChange(it, GroupMemberChange.Kind.JOINED)) }
        (before.members - after.members).forEach { add(GroupMemberChange(it, GroupMemberChange.Kind.LEFT)) }
        (before.members intersect after.members).forEach { member ->
            val oldName = before.names[member] ?: return@forEach
            val newName = after.names[member] ?: return@forEach
            if (oldName != newName) add(GroupMemberChange(member, GroupMemberChange.Kind.RENAMED, oldName, newName))
        }
    }
}
