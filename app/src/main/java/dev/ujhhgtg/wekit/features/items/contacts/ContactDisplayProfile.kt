package dev.ujhhgtg.wekit.features.items.contacts

import kotlinx.serialization.Serializable

/** Only IDs obtained from the same host contact/request record may be linked. */
@Serializable
data class ContactDisplayProfile(
    val signatures: Set<String> = emptySet(),
    val regions: Set<String> = emptySet(),
    val names: Map<String, String> = emptyMap(),
    val aliases: Map<String, String> = emptyMap(),
) {
    fun canonical(id: String): String = aliases[id] ?: id

    fun withIdentity(username: String, relatedIds: Set<String>): ContactDisplayProfile {
        if (username.isBlank()) return this
        val target = canonical(username)
        val ids = (relatedIds + username).filter(String::isNotBlank).toSet()
        val previous = ids + ids.map(::canonical)
        val linked = previous + aliases.filterValues { it in previous }.keys
        val redirects = aliases.mapValues { (_, value) -> if (value in linked) target else value } +
            linked.filter { it != target }.associateWith { target }
        fun promote(values: Set<String>) = if (values.any { it in linked }) values - linked + target else values
        val name = names[target] ?: linked.sorted().firstNotNullOfOrNull { names[it] }
        return copy(
            signatures = promote(signatures), regions = promote(regions),
            names = (names - linked) + if (name == null) emptyMap() else mapOf(target to name),
            aliases = redirects - target,
        )
    }
}
