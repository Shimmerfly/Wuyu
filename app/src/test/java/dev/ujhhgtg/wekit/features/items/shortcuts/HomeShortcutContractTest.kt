package dev.ujhhgtg.wekit.features.items.shortcuts

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HomeShortcutContractTest {
    @Test fun personalCodeRequiresCurrentAccountAndNeverAnotherContact() {
        assertEquals(mapOf("from_userName" to "me"),HomeShortcutContract.pageExtras(HomeShortcutContract.SELF_QR,"me"))
        assertThrows(IllegalArgumentException::class.java) { HomeShortcutContract.pageExtras(HomeShortcutContract.SELF_QR,"") }
    }
    @Test fun paymentShortcutsOnlyOpenPagesWithoutAmountOrRecipient() {
        assertEquals(emptyMap<String,Any>(),HomeShortcutContract.pageExtras(HomeShortcutContract.PAY,""))
        assertEquals(mapOf("key_from_scene" to 1),HomeShortcutContract.pageExtras(HomeShortcutContract.RECEIVE,""))
    }
    @Test fun searchNeedsNoAccountOrQuery() {
        assertTrue(HomeShortcutContract.pageExtras(HomeShortcutContract.SEARCH,"").isEmpty())
    }
    @Test fun remarksPreserveExistingNameAndNativeConfirmation() {
        val extras=HomeShortcutContract.remarkExtras("friend","nick","remark")
        assertEquals("friend",extras["Contact_User"]);assertEquals("remark",extras["Contact_RemarkName"])
        assertEquals("nick",extras["Contact_Nick"]);assertEquals(false,extras["Contact_ModStrangerRemark"])
        assertThrows(IllegalArgumentException::class.java) { HomeShortcutContract.remarkExtras("x@chatroom","","") }
    }
    @Test fun conversationActionsExcludeSelfGroupsOfficialsAndSystemTalkers() {
        for(t in listOf("","self","group@chatroom","gh_account","filehelper","weixin","newsapp","x@openim"))
            assertFalse(HomeShortcutContract.isPerson(t,"self"),t)
        assertTrue(HomeShortcutContract.isPerson("wxid_friend","self"))
    }
}
