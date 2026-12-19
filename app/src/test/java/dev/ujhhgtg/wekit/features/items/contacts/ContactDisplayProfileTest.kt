package dev.ujhhgtg.wekit.features.items.contacts

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ContactDisplayProfileTest {
    @Test fun pendingApplicantRulesFollowConfirmedIdentityWithoutMergingLists() {
        val before = ContactDisplayProfile(
            signatures = setOf("v1_pending"), regions = setOf("another_person"),
            names = mapOf("v1_pending" to "小明"),
        )
        val after = before.withIdentity("wxid_real", setOf("v1_pending"))
        assertEquals(setOf("wxid_real"), after.signatures)
        assertEquals(setOf("another_person"), after.regions)
        assertEquals("小明", after.names[after.canonical("v1_pending")])
        assertEquals("小明", after.names["wxid_real"])
        assertFalse(after.names.containsKey("v1_pending"))
        assertEquals(after, after.withIdentity("wxid_real", setOf("v1_pending")))
        assertEquals(after, after.withIdentity("v1_pending", setOf("wxid_real")))
    }

    @Test fun identityPromotionRewritesEarlierAliasesAndKeepsExplicitRealName() {
        val before = ContactDisplayProfile(
            signatures = setOf("pending2"), regions = setOf("pending2"),
            names = mapOf("pending2" to "旧名", "wxid_real" to "新名"),
            aliases = mapOf("pending1" to "pending2"),
        )
        val after = before.withIdentity("wxid_real", setOf("pending2"))
        assertEquals("wxid_real", after.canonical("pending1"))
        assertEquals("wxid_real", after.canonical("pending2"))
        assertEquals("新名", after.names["wxid_real"])
        assertEquals(setOf("wxid_real"), after.signatures)
        assertEquals(setOf("wxid_real"), after.regions)
    }

    @Test fun sameDisplayNameDoesNotLinkTwoPeopleAndBlankIdentityIsIgnored() {
        val before = ContactDisplayProfile(names = mapOf("person_a" to "小明", "person_b" to "小明"))
        val after = before.withIdentity("person_a", setOf("encrypted_a", ""))
        assertEquals("person_b", after.canonical("person_b"))
        assertEquals(2, after.names.size)
        assertEquals(after, after.withIdentity("", setOf("person_b")))
        assertFalse(after.aliases.containsKey(""))
    }
}
