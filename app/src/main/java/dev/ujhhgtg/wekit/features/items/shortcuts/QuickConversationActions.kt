package dev.ujhhgtg.wekit.features.items.shortcuts

import android.app.Activity
import android.app.AlertDialog
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import dev.ujhhgtg.wekit.R
import dev.ujhhgtg.wekit.features.core.ClickableFeature
import dev.ujhhgtg.wekit.features.core.FeatureCategoryIds
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeGroupApi
import dev.ujhhgtg.wekit.features.api.ui.WeConversationContextMenuApi
import dev.ujhhgtg.wekit.ui.content.AlertDialogContent
import dev.ujhhgtg.wekit.ui.content.ContactsSelector
import dev.ujhhgtg.wekit.ui.content.TextButton
import dev.ujhhgtg.wekit.ui.utils.ExtensionIcon
import dev.ujhhgtg.wekit.ui.utils.showComposeDialog
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.showToast
import dev.ujhhgtg.wekit.utils.android.showToastSuspend
import kotlinx.coroutines.*

object QuickConversationActions : ClickableFeature(), WeConversationContextMenuApi.IMenuItemsProvider {
    override val technicalId = "会话快捷备注与拉群"
    override val nameRes = R.string.wuyu142_quick_name
    override val descriptionRes = R.string.wuyu142_quick_description
    override val categoryIds = listOf(FeatureCategoryIds.CHAT, FeatureCategoryIds.CONTACTS_GROUPS)
    override val defaultEnabled = true
    private var worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var generation = 0
    override fun onEnable() { generation++; worker=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate); WeConversationContextMenuApi.addProvider(this) }
    override fun onDisable() { generation++; WeConversationContextMenuApi.removeProvider(this); worker.cancel() }
    override fun getMenuItems() = listOf(
        WeConversationContextMenuApi.MenuItem(7771421,"快捷备注",ExtensionIcon,
            { c,_ -> isActive && HomeShortcutContract.isPerson(c.talker,WeApi.selfWxId) }, { open(it,false) }),
        WeConversationContextMenuApi.MenuItem(7771422,"快捷拉群",ExtensionIcon,
            { c,_ -> isActive && HomeShortcutContract.isPerson(c.talker,WeApi.selfWxId) }, { open(it,true) })
    )
    private fun open(context: WeConversationContextMenuApi.ConversationContext, invite: Boolean) {
        val activity=context.activity
        if (!WeDatabaseApi.isReady || WeApi.selfWxId.isBlank()) { showToast(activity,"账号数据库尚未就绪"); return }
        val account=WeApi.selfWxId; val database=WeDatabaseApi.db; val run=generation
        fun current() = isActive && run==generation && !activity.isFinishing && !activity.isDestroyed &&
            WeDatabaseApi.isReady && account==WeApi.selfWxId && database===WeDatabaseApi.db
        worker.launch {
            try {
                val friend=withContext(Dispatchers.IO) { WeDatabaseApi.getFriend(context.talker) }
                if(!current()) return@launch
                if(friend==null) { showToast(activity,"当前会话不是已添加好友"); return@launch }
                if(!invite) {
                    HomeShortcutLauncher.open(activity,HomeShortcutContract.REMARK,
                        HomeShortcutContract.remarkExtras(friend.wxId,friend.nickname,friend.remarkName))
                    return@launch
                }
                val groups=withContext(Dispatchers.IO) { WeDatabaseApi.getGroups() }
                if(!current()) return@launch
                val available=groups.associateBy { it.wxId }
                showComposeDialog(activity) {
                    ContactsSelector("将${friend.displayName}邀请到群", groups, emptySet(), onDismiss) { selected ->
                        if(!current()) { onDismiss(); return@ContactsSelector }
                        if(selected.size!=1 || selected.single() !in available) { showToast(activity,"请选择一个目标群"); return@ContactsSelector }
                        val group=available.getValue(selected.single()); onDismiss()
                        var submitted=false
                        AlertDialog.Builder(activity).setTitle("确认邀请")
                            .setMessage("好友：${friend.displayName}\n目标群：${group.displayName}")
                            .setNegativeButton("取消",null).setPositiveButton("邀请") { _,_ ->
                                if(submitted || !current()) return@setPositiveButton
                                submitted=true
                                worker.launch {
                                    try {
                                        val result=withContext(Dispatchers.IO) {
                                            check(current()) { "账号或功能状态已变化" }
                                            check(WeGroupApi.isActive) { "群聊管理服务尚未加载" }
                                            val synced=WeDatabaseApi.getChatroomSyncState(group.wxId)
                                            check(synced is dev.ujhhgtg.wekit.features.api.core.models.ChatroomSyncStateReadResult.Available) { "目标群成员尚未同步" }
                                            val members=synced.state.memberIds
                                            check(account in members) { "当前账号不在目标群，或成员列表未同步" }
                                            if(friend.wxId in members) "该好友已经在群里" else {
                                                check(current()) { "账号已变化" }
                                                check(WeGroupApi.submitMembers(group.wxId,listOf(friend.wxId),true)) { "微信未接受邀请请求" }
                                                "邀请请求已提交，请在微信中查看入群结果"
                                            }
                                        }
                                        if(current()) showToast(activity,result)
                                    } catch(cancelled:CancellationException) { throw cancelled }
                                    catch(error:Exception) { showToastSuspend("邀请未完成：${error.message.orEmpty().take(160)}") }
                                }
                            }.show()
                    }
                }
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(error:Exception) { WeLogger.e("QuickConversationActions","quick action failed",error); if(current()) showToast(activity,"操作失败：${error.message.orEmpty().take(160)}") }
        }
    }
    override fun onClick(context: ComponentActivity) = showComposeDialog(context) {
        AlertDialogContent(title={Text("会话快捷操作")},text={Text("开启后，长按首页的好友会话可选择快捷备注或快捷拉群。备注在微信原生页面保存；拉群先选择一个目标群并确认。")},
            dismissButton={TextButton(onDismiss){Text("关闭")}})
    }
}
