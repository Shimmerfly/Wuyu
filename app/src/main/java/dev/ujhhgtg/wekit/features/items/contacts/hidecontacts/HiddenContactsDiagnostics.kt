package dev.ujhhgtg.wekit.features.items.contacts.hidecontacts

import dev.ujhhgtg.wekit.features.items.contacts.HideContacts
import dev.ujhhgtg.wekit.features.items.contacts.SecretFriends2

/** Counts and capability coverage only; never include contact names, IDs or passcode state. */
fun hiddenContactsDiagnostics(): List<Pair<String, String>> {
    if (!SecretFriends2.entryVisible) return emptyList()
    val feature = HideContacts
    val dependencies = feature.dexDelegates.groupBy { delegate ->
        when {
            delegate.key.contains("Sns", true) -> "朋友圈"
            delegate.key.contains("Voip", true) || delegate.key.contains("Talk", true) -> "通话"
            delegate.key.contains("Fts", true) || delegate.key.contains("Search", true) -> "搜索"
            else -> "列表与联系人"
        }
    }
    return buildList {
        add("隐藏联系人专项" to "已选 ${feature.hiddenContacts.size} 项；密友2 已选 ${SecretFriends2.contacts.size} 项；隐藏联系人${if (feature.isActive) "运行中" else "未运行"}；密友2${if (SecretFriends2.isActive) "运行中" else "未运行"}")
        dependencies.forEach { (surface, delegates) ->
            val missing = delegates.count { it.getDescriptorString().isNullOrBlank() }
            val optional = delegates.count { !it.getDescriptorString().isNullOrBlank() && it.isPlaceholder }
            add("隐藏范围 · $surface" to "${delegates.size - missing - optional}/${delegates.size} 个宿主目标可用；待解析 $missing；版本可选结构缺失 $optional。目标可用不代表界面已验收。")
        }
    }
}
