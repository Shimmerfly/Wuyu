package dev.ujhhgtg.wekit.features.items.contacts

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class GroupWelcomeParserTest {
    @Test fun verbsInsideNicknamesAreNotDelimiters() {
        assertEquals("通过邀请", GroupWelcomeParser.names("“邀请者”邀请“通过邀请”加入群聊"))
        assertEquals("邀请", GroupWelcomeParser.names("“邀请”通过扫描“通过”分享的二维码加入群聊"))
    }
    @Test fun extractsAllInviteesWithoutInviter() {
        assertEquals("李四、王五", GroupWelcomeParser.names("\"张三\"邀请\"李四\"和\"王五\"加入了群聊"))
        assertEquals("李四、王五", GroupWelcomeParser.names("你邀请“李四”和“王五”加入了群聊"))
    }
    @Test fun scannerIsTheNewMemberRatherThanQrOwner() {
        assertEquals("张三", GroupWelcomeParser.names("“张三”通过扫描“李四”分享的二维码加入群聊"))
        assertEquals("张三", GroupWelcomeParser.names("“张三”通过群聊邀请确认加入群聊"))
    }
    @Test fun rejectsIncompleteAndNonJoinNotices() {
        listOf("你邀请朋友加入了群聊", "\"张三\"退出了群聊", "\"张三\"通过扫描二维码", "<xml>\"张三\"加入群聊",
            "\"张三\"加入群聊失败", "a".repeat(513)).forEach { assertNull(GroupWelcomeParser.names(it)) }
    }
}
