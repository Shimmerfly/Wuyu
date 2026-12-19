package dev.ujhhgtg.wekit.features.items.chat_input_bar_menu

import android.os.SystemClock
import android.util.Xml
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.net.abc.IWePacketInterceptor
import dev.ujhhgtg.wekit.features.api.net.models.protobuf.NewSendMsgReqProto
import dev.ujhhgtg.wekit.features.api.net.models.protobuf.SendAppMsgReqProto
import dev.ujhhgtg.wekit.features.api.net.models.protobuf.WeProto
import dev.ujhhgtg.wekit.features.items.message_tools.MentionWireAudit
import dev.ujhhgtg.wekit.features.items.message_tools.MentionWirePatch
import org.xmlpull.v1.XmlPullParser

/** Repairs only a uniquely correlated send; unrelated/unknown protobuf fields remain byte-identical. */
class MentionRequestObserver(private val audit: MentionWireAudit) : IWePacketInterceptor {
    override fun matches(uri: String, cgiId: Int) = MentionMembers.isActive && MentionMembers.isEnabled &&
        ((cgiId == 522 && uri == "/cgi-bin/micromsg-bin/newsendmsg") ||
            (cgiId == 222 && uri == "/cgi-bin/micromsg-bin/sendappmsg"))
    override fun onRequest(uri: String, cgiId: Int, reqBytes: ByteArray): ByteArray? {
        if (!matches(uri, cgiId) || reqBytes.size > 1_048_576) return null
        return try {
            val account = WeApi.selfWxId
            val now = SystemClock.elapsedRealtime()
            val replacements = linkedMapOf<Int, String>()
            if (cgiId == 522) {
                val items = WeProto.decode<NewSendMsgReqProto>(reqBytes).items
                require(items.size <= 100)
                items.forEachIndexed { index, item ->
                    if (item.type != 1) return@forEachIndexed
                    audit.repairSource(account, item.toUser.userName, item.content, false,
                        item.clientMsgId.toString(), item.msgSource, now)?.let { replacements[index] = it }
                }
            } else {
                val item = WeProto.decode<SendAppMsgReqProto>(reqBytes).msg
                if (item.type == 57) quoteTitle(item.content)?.let { title ->
                    audit.repairSource(account, item.toUserName, title, true, item.clientMsgId, item.msgSource, now)
                        ?.let { replacements[0] = it }
                }
            }
            val patched = MentionWirePatch.patch(reqBytes, if (cgiId == 522) 6 else 12, replacements)
            if (replacements.isEmpty()) {
                observeBytes(account, cgiId, patched, now)
                null
            } else patched // Wait for the dispatcher to confirm the body was installed.
        } catch (error: Exception) {
            audit.failed(error.javaClass.simpleName)
            null
        }
    }

    override fun onRequestApplied(uri: String, cgiId: Int, reqBytes: ByteArray, failure: Throwable?) {
        if (!matches(uri, cgiId)) return
        if (failure != null) { audit.failed(failure.javaClass.simpleName); return }
        try { observeBytes(WeApi.selfWxId, cgiId, reqBytes, SystemClock.elapsedRealtime()) }
        catch (error: Exception) { audit.failed(error.javaClass.simpleName) }
    }

    private fun observeBytes(account: String, cgiId: Int, patched: ByteArray, now: Long) {
            if (cgiId == 522) {
                WeProto.decode<NewSendMsgReqProto>(patched).items.filter { it.type == 1 }.forEach { item ->
                    audit.observe(account, item.toUser.userName, item.content, false, item.clientMsgId.toString(), item.msgSource, now)
                }
            } else {
                val item = WeProto.decode<SendAppMsgReqProto>(patched).msg
                if (item.type == 57) quoteTitle(item.content)?.let { title ->
                    audit.observe(account, item.toUserName, title, true, item.clientMsgId, item.msgSource, now)
                }
            }
    }
    private fun quoteTitle(xml: String): String? {
        val parser = Xml.newPullParser()
        parser.setInput(xml.reader())
        val path = mutableListOf<String>()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    path += parser.name
                    if (path.size > 32) return null
                    if (path == listOf("msg", "appmsg", "title") || path == listOf("appmsg", "title")) return parser.nextText()
                }
                XmlPullParser.END_TAG -> if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                XmlPullParser.DOCDECL -> return null
            }
            parser.next()
        }
        return null
    }
}
