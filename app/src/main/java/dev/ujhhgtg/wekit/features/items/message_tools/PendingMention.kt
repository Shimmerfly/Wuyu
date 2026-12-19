package dev.ujhhgtg.wekit.features.items.message_tools

/** A selection belongs to one synchronous native submission, never to a later database write. */
class PendingMention {
    data class Request(val account: String, val talker: String, val text: String, val members: List<String>)
    data class Submission<T>(val result: T, val attached: Boolean)
    private class Scope(val request: Request, var attached: Boolean = false)
    private val current = ThreadLocal<Scope?>()

    fun <T> submit(account: String, talker: String, text: String, members: List<String>,
                   nativeInput: Boolean = false, block: () -> T): Submission<T> {
        require(account.isNotBlank() && talker.endsWith("@chatroom") && text.isNotBlank())
        // ChatFooter removes zero-width separators, then the text/quote composer removes
        // trailing CR/LF. Scope the selection to the body that those native paths submit.
        val submittedText = if (nativeInput) text.replace("\u200b", "").trimEnd('\r', '\n') else text
        require(submittedText.isNotBlank()) { "发送正文为空" }
        val ids = members.distinct()
        validateMembers(ids)
        check(current.get() == null) { "不能嵌套发送提醒" }
        val scope = Scope(Request(account, talker, submittedText, ids))
        current.set(scope)
        try {
            return Submission(block(), scope.attached)
        } finally {
            current.remove()
        }
    }

    fun selected(account: String, talker: String, text: String): Request? = current.get()?.takeUnless { it.attached }?.request?.takeIf {
        it.account == account && it.talker == talker && it.text == text
    }

    fun attached(request: Request) {
        current.get()?.takeIf { it.request === request }?.attached = true
    }

    /** A different message inside the same submission must not fall through to a broad rule. */
    val hasSelection: Boolean get() = current.get() != null

    companion object {
        fun validateMembers(ids: List<String>) {
            require(ids.size in 1..1000 && ids.sumOf { it.length + 1 } <= 64 * 1024) {
                "提醒名单为空或超过本机处理上限，不会截断名单发送"
            }
            require(ids.all { it.isNotBlank() && it.none { ch -> ch in ",<>[]&\r\n" } }) { "提醒名单格式无效" }
        }
    }
}
