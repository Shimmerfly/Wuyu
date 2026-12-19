package dev.ujhhgtg.wekit.features.api.core

import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.dexkit.abc.IResolveDex
import dev.ujhhgtg.wekit.dexkit.dsl.dexConstructor
import dev.ujhhgtg.wekit.features.api.net.WeNetSceneApi
import dev.ujhhgtg.wekit.features.core.ApiFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.reflection.BString
import dev.ujhhgtg.wekit.utils.reflection.int

object WeGroupApi : ApiFeature(), IResolveDex {

    override val technicalId = "群聊管理服务"
    override val nameRes = R.string.feature_we_group_api_name
    override val categoryIds = listOf(FeatureCategoryIds.API)
    override val descriptionRes = R.string.feature_we_group_api_description

    private const val TAG = "WeGroupApi"

    // ul.m(String chatRoomName, List<String> members, String sceneNote, Object historyInfo)
    private val ctorAddMember by dexConstructor {
        matcher {
            usingEqStrings("MicroMsg.NetSceneAddChatRoomMember")
            paramCount(4)
            paramTypes(
                BString,
                List::class.java,
                BString,
                Any::class.java
            )
        }
    }

    // ul.p(String chatRoomName, List<String> members, int scene)
    private val ctorDelMember by dexConstructor {
        matcher {
            usingEqStrings("/cgi-bin/micromsg-bin/delchatroommember")
            paramCount(3)
            paramTypes(
                BString,
                List::class.java,
                int
            )
        }
    }

    // ul.x(String chatRoomName, List<String> members, int scene, Object historyInfo)
    private val ctorInviteMember by dexConstructor {
        matcher {
            usingEqStrings("MicroMsg.NetSceneInviteChatRoomMember")
            paramCount(4)
            paramTypes(
                BString,
                List::class.java,
                int,
                Any::class.java
            )
        }
    }

    fun addMember(groupId: String, memberWxId: String) {
        addMembers(groupId, listOf(memberWxId))
    }

    fun addMembers(groupId: String, memberWxIds: List<String>) {
        submitMembers(groupId, memberWxIds, invite = false)
    }

    fun delMember(groupId: String, memberWxId: String) {
        delMembers(groupId, listOf(memberWxId))
    }

    fun delMembers(groupId: String, memberWxIds: List<String>) {
        try {
            val netScene = ctorDelMember.newInstance(groupId, memberWxIds, 0)
            WeNetSceneApi.sendNetScene(netScene)
            WeLogger.i(TAG, "delMembers sent: group=$groupId count=${memberWxIds.size}")
        } catch (e: Exception) {
            WeLogger.e(TAG, "delMembers failed for $groupId", e)
        }
    }

    /** Native submission only; callers must distinguish it from a server membership result. */
    fun submitRemoval(groupId: String, memberWxIds: List<String>): Boolean {
        require(groupId.endsWith("@chatroom") && memberWxIds.size in 1..20 && memberWxIds.all { it.isNotBlank() })
        return WeNetSceneApi.sendNetSceneAccepted(ctorDelMember.newInstance(groupId, memberWxIds.distinct(), 0))
    }

    fun inviteMember(groupId: String, memberWxId: String) {
        inviteMembers(groupId, listOf(memberWxId))
    }

    fun inviteMembers(groupId: String, memberWxIds: List<String>) {
        submitMembers(groupId, memberWxIds, invite = true)
    }

    /** Submission only. Membership is confirmed separately against the synchronized roster. */
    fun submitMembers(groupId: String, memberWxIds: List<String>, invite: Boolean): Boolean {
        return try {
            require(groupId.endsWith("@chatroom") && memberWxIds.isNotEmpty())
            require(memberWxIds.size <= 100 && memberWxIds.all { it.isNotBlank() && !it.contains('@') })
            val members = memberWxIds.distinct()
            val netScene = if (invite) ctorInviteMember.newInstance(groupId, members, 0, null)
                else ctorAddMember.newInstance(groupId, members, null, null)
            WeNetSceneApi.sendNetSceneAccepted(netScene)
        } catch (e: Exception) {
            WeLogger.e(TAG, "group member submission failed", e)
            false
        }
    }
}
