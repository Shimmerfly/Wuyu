package dev.ujhhgtg.wekit.features.items.contacts

import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.models.IWeContact
import dev.ujhhgtg.wekit.features.items.ai_reply.isReplyAccountReady
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

object ContactDisplayStore {
    private val json = Json { ignoreUnknownKeys = true }
    private var loadedAccount: String? = null
    private var loaded = ContactDisplayProfile()
    private fun key(account: String): String = "wuyu_contact_display_v1_" +
        MessageDigest.getInstance("SHA-256").digest(account.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun load(account: String): ContactDisplayProfile {
        if (account != loadedAccount) {
            loaded = if (account.isBlank()) ContactDisplayProfile()
                else json.decodeFromString(KvStore.getStringOrDef(key(account), "{}"))
            loadedAccount = account
        }
        return loaded
    }

    @Synchronized fun profile(): ContactDisplayProfile {
        val account = WeApi.selfWxId
        val value = load(account)
        return if (account == WeApi.selfWxId) value else ContactDisplayProfile()
    }

    @Synchronized fun update(account: String, change: (ContactDisplayProfile) -> ContactDisplayProfile) {
        check(account.isNotBlank() && account == WeApi.selfWxId) { "微信账号已切换，请重新打开设置" }
        val before = load(account)
        val after = change(before)
        if (before == after) return
        check(account == WeApi.selfWxId) { "微信账号已切换，请重新打开设置" }
        KvStore.putString(key(account), json.encodeToString(after))
        if (account == WeApi.selfWxId) loaded = after else loadedAccount = null
    }

    fun observeIdentity(username: String, related: Set<String>, account: String = WeApi.selfWxId) {
        if (account.isBlank() || username.isBlank() || related.none { it.isNotBlank() && it != username }) return
        update(account) { it.withIdentity(username, related) }
    }

    fun name(id: String): String? {
        if (!ModifyContactLocalName.isActive || id.isBlank() || id == WeApi.selfWxId) return null
        return profile().let { it.names[it.canonical(id)] }
    }
    /** Independent baseline for coexistence: presentation objects/getters may already be renamed. */
    fun originalNames(account: String, id: String): Set<String>? {
        if (!isReplyAccountReady(account)) return null
        val config = profile()
        val canonical = config.canonical(id)
        val ids = (setOf(id, canonical) + config.aliases.filterValues { it == canonical }.keys).filter(String::isNotBlank)
        if (ids.isEmpty()) return null
        val placeholders = ids.joinToString(",") { "?" }
        val result = mutableSetOf<String>()
        var found = false
        WeDatabaseApi.rawQuery(
            "SELECT nickname, conRemark, username FROM rcontact WHERE (username IN ($placeholders) OR encryptUsername IN ($placeholders)) " +
                "AND EXISTS (SELECT 1 FROM userinfo WHERE id=2 AND value=?)",
            (ids + ids + account).toTypedArray<Any>(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                found = true
                for (column in 0..2) cursor.getString(column)?.takeIf(String::isNotBlank)?.let(result::add)
            }
        }
        WeDatabaseApi.rawQuery(
            "SELECT displayName, contentNickname, talker, contentFromUsername, encryptTalker FROM fmessage_conversation " +
                "WHERE (talker IN ($placeholders) OR contentFromUsername IN ($placeholders) OR encryptTalker IN ($placeholders)) " +
                "AND EXISTS (SELECT 1 FROM userinfo WHERE id=2 AND value=?)",
            (ids + ids + ids + account).toTypedArray<Any>(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                found = true
                for (column in 0..4) cursor.getString(column)?.takeIf(String::isNotBlank)?.let(result::add)
            }
        }
        return if (found && isReplyAccountReady(account)) result else null
    }
    fun hideSignature(id: String) = HideContactSignature.isActive && id.isNotBlank() && id != WeApi.selfWxId &&
        profile().let { it.canonical(id) in it.signatures }
    fun hideRegion(id: String) = HideContactRegion.isActive && id.isNotBlank() && id != WeApi.selfWxId &&
        profile().let { it.canonical(id) in it.regions }

    data class Person(override val wxId: String, override val nickname: String) : IWeContact {
        override val displayName get() = nickname
        override val avatarUrl = ""
    }

    /** Read the active account's two existing tables; never change host contact/request rows. */
    fun selectablePeople(account: String): List<IWeContact> {
        check(isReplyAccountReady(account)) { "联系人数据库尚未就绪，请进入微信后重试" }
        val people = LinkedHashMap<String, IWeContact>()
        for (contact in WeDatabaseApi.getContacts()) {
            if (contact.wxId.isBlank() || contact.wxId.contains('@') || contact.wxId == account || contact.wxId.startsWith("gh_")) continue
            observeIdentity(contact.wxId, setOf(contact.encryptedUsername), account)
            people[contact.wxId] = contact
        }
        WeDatabaseApi.rawQuery("SELECT talker, encryptTalker, displayName, contentFromUsername, contentNickname FROM fmessage_conversation").use { cursor ->
            while (cursor.moveToNext()) {
                val talker = cursor.getString(0).orEmpty()
                val encrypted = cursor.getString(1).orEmpty()
                val from = cursor.getString(3).orEmpty()
                val id = from.ifBlank { talker }.ifBlank { encrypted }
                if (id.isBlank() || id == account) continue
                observeIdentity(id, setOf(talker, encrypted), account)
                people.putIfAbsent(id, Person(id, cursor.getString(2).orEmpty().ifBlank { cursor.getString(4).orEmpty() }.ifBlank { id }))
            }
        }
        check(isReplyAccountReady(account)) { "微信账号已切换，请重新打开设置" }
        val config = profile()
        for (id in config.signatures + config.regions + config.names.keys) {
            people.putIfAbsent(id, Person(id, config.names[id] ?: id))
        }
        return people.values.map { Person(config.canonical(it.wxId), it.displayName) }.distinctBy { it.wxId }
    }
}
