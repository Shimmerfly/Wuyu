package dev.ujhhgtg.wekit.features.items.chat

import android.content.ContentValues
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseApi
import dev.ujhhgtg.wekit.features.api.core.WeDatabaseListenerApi
import java.util.concurrent.atomic.AtomicInteger
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.core.view.isVisible
import dev.ujhhgtg.wekit.ui.utils.findViewWhich
import dev.ujhhgtg.reflekt.reflekt
import dev.ujhhgtg.wekit.features.api.core.WeApi
import dev.ujhhgtg.wekit.features.api.core.models.MessageInfo
import dev.ujhhgtg.wekit.features.api.ui.WeChatMessageViewApi
import dev.ujhhgtg.wekit.utils.HookParam
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.WeLogger
import dev.ujhhgtg.wekit.utils.android.isDarkMode
import org.json.JSONArray
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.lang.ref.WeakReference

/** Own sibling labels only: no host text replacement, no bitmap capture or reparenting. */
object TypingReceiptBadges : WeChatMessageViewApi.ICreateViewListener,
    WeChatMessageViewApi.IMessageViewLifecycleListener, WeDatabaseListenerApi.IInsertListener {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "wuyu-typing-journal").apply { isDaemon = true } }
    private val ledger = TypingReceiptLedger()
    private val bindings = WeakHashMap<View, Binding>()
    @Volatile private var generation = 0
    private val queued = AtomicInteger()
    @Volatile private var startedAt = 0L
    @Volatile private var enabled = false
    private var ready = false
    private var account = ""
    @Volatile var lastResult = "标签未开启"
        private set
    private class Binding(val key: TypingReceiptLedger.Key, label: TextView,
        observer: ViewTreeObserver.OnPreDrawListener, tree: ViewTreeObserver) {
        // A strong label or listener would retain its row through parent/closure,
        // defeating the weak map and retaining recycled chat activities.
        val label = WeakReference(label)
        val observer = WeakReference(observer)
        val tree = WeakReference(tree)
    }
    private fun prefs() = HostInfo.application.getSharedPreferences("wuyu138_typing_receipts", Context.MODE_PRIVATE)

    fun start() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post {
                try { start() } catch (error: Exception) {
                    stop()
                    lastResult = "标签启动失败：${error.javaClass.simpleName}"
                    WeLogger.e("TypingReceiptBadges", "receipt start failed", error)
                }
            }
            return
        }
        if (enabled) return
        enabled = true
        startedAt = System.currentTimeMillis()
        WeDatabaseListenerApi.addListener(this)
        ready = false
        val ticket = ++generation
        account = WeApi.selfWxId
        ledger.clear()
        WeChatMessageViewApi.addListener(this)
        WeChatMessageViewApi.addLifecycleListener(this)
        lastResult = "正在读取本机推测记录"
        io.execute {
            try {
                val array = JSONArray(prefs().getString("evidence", "[]"))
                val saved = (maxOf(0, array.length() - 1200) until array.length()).map { i ->
                    val row = array.getJSONArray(i)
                    TypingReceiptLedger.Evidence(TypingReceiptLedger.Key(row.getString(0), row.getString(1),
                        row.getLong(2), row.getLong(3)), row.getLong(4))
                }
                main.post {
                    if (enabled && generation == ticket) {
                        ledger.restore(saved, System.currentTimeMillis())
                        ready = true
                        lastResult = "已开启；仅本人发送的单聊文字显示推测标签"
                        refresh()
                    }
                }
            } catch (error: Exception) {
                main.post {
                    if (enabled && generation == ticket) {
                        // A damaged journal must not disable new native typing/reply events.
                        // Keep its bytes for diagnosis until new evidence is saved or cleared.
                        ready = true
                        refresh()
                        lastResult = "历史推测记录读取失败：${error.javaClass.simpleName}；已恢复新输入及回复判断"
                    }
                }
                WeLogger.e("TypingReceiptBadges", "receipt journal load failed", error)
            }
        }
    }

    fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(::stop); return }
        enabled = false; ready = false; generation++
        WeDatabaseListenerApi.removeListener(this)
        WeChatMessageViewApi.removeListener(this)
        WeChatMessageViewApi.removeLifecycleListener(this)
        bindings.keys.toList().forEach(::detach)
        ledger.clearPending()
        lastResult = "标签已关闭"
    }

    fun accountChanged() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(::accountChanged); return }
        // Drop pending candidates immediately; old account evidence is keyed separately.
        ledger.clearPending()
        bindings.keys.toList().forEach(::detach)
        account = WeApi.selfWxId
    }

    fun observe(eventAccount: String, peer: String, wallAt: Long, elapsedAt: Long) {
        observeMessages(eventAccount, peer, wallAt, elapsedAt, "原生输入通知")
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (!enabled || table != "message" || values.getAsInteger("isSend") != 0 ||
            values.getAsInteger("type") !in setOf(1, 3, 34, 43, 49) || (values.getAsLong("msgSvrId") ?: 0) == 0L) return
        val peer = values.getAsString("talker") ?: return
        val timestamp = values.getAsLong("createTime") ?: return
        val now = System.currentTimeMillis()
        // Old sync/history inserts are not fresh replies and must not change a label.
        if (timestamp < startedAt || now - timestamp !in 0..30_000) return
        observeMessages(WeApi.selfWxId, peer, timestamp, SystemClock.elapsedRealtime(), "对方新回复")
    }

    private fun observeMessages(eventAccount: String, peer: String, wallAt: Long, elapsedAt: Long, source: String) {
        if (!enabled || eventAccount.isBlank() || peer.isBlank() || peer == eventAccount || '@' in peer || peer.startsWith("gh_")) return
        val ticket = generation
        if (!WeDatabaseApi.isReady) { lastResult = "消息数据库尚未就绪，等待下一次原生输入或回复"; return }
        val database = WeDatabaseApi.db
        if (queued.incrementAndGet() > 32) { queued.decrementAndGet(); lastResult = "输入事件队列已满，本次未处理"; return }
        io.execute {
            try {
                if (!enabled || generation != ticket || eventAccount != WeApi.selfWxId || database !== WeDatabaseApi.db) return@execute
                val candidates = ArrayList<TypingReceiptLedger.Key>()
                var scanned = 0
                var outgoing = 0
                var text = 0
                var acknowledged = 0
                var expired = 0
                var notEarlier = 0
                WeDatabaseApi.rawQuery(
                    "SELECT msgId,createTime,isSend,type,msgSvrId FROM message WHERE talker=? " +
                        "ORDER BY createTime DESC,msgId DESC LIMIT 1200",
                    arrayOf(peer),
                ).use { cursor -> while (cursor.moveToNext()) {
                    scanned++
                    if (cursor.getInt(2) != 1) continue
                    outgoing++
                    if (cursor.getInt(3) != 1) continue
                    text++
                    // msgSvrId is a 64-bit identifier, not a positive sequence counter.
                    if (cursor.getLong(4) == 0L) continue
                    acknowledged++
                    val created = cursor.getLong(1)
                    if (created >= wallAt) { notEarlier++; continue }
                    if (wallAt - created > TypingReceiptLedger.MAX_MESSAGE_AGE) { expired++; continue }
                    candidates += TypingReceiptLedger.Key(eventAccount, peer, cursor.getLong(0), created)
                } }
                main.post {
                    if (!enabled || !ready || generation != ticket || eventAccount != WeApi.selfWxId || database !== WeDatabaseApi.db) return@post
                    if (account != eventAccount) accountChanged()
                    val count = ledger.observeCandidates(eventAccount, peer, wallAt, candidates)
                    if (count > 0) persist()
                    // Rebind also covers rows that were rendered before loading or before their send acknowledgement.
                    refresh()
                    lastResult = "$source：匹配 ${candidates.size} 条已发送文字，更新 $count 条；事件距今 ${((SystemClock.elapsedRealtime() - elapsedAt) / 1000).coerceAtLeast(0)} 秒" +
                        "\n本会话扫描 $scanned / 发出 $outgoing / 文字 $text / 已确认发送 $acknowledged" +
                        "\n超出30分钟 $expired / 不早于事件 $notEarlier；仅查询最近1200条"
                }
            } catch (error: Exception) {
                lastResult = "${source}关联失败：${error.javaClass.simpleName}"
                WeLogger.e("TypingReceiptBadges", "native typing message lookup failed", error)
            } finally { queued.decrementAndGet() }
        }
    }

    fun clearHistory() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(::clearHistory); return }
        // An explicit clear also recovers a corrupt journal. Invalidate any in-flight
        // restore before accepting new events, so its old snapshot cannot return later.
        generation++
        ready = enabled
        ledger.clear()
        persist()
        refresh()
        lastResult = "本机推测记录已清空；等待新的输入事件"
    }

    private fun persist() {
        val snapshot = ledger.snapshot(System.currentTimeMillis())
        io.execute {
            try {
                val rows = JSONArray()
                snapshot.forEach { e -> rows.put(JSONArray(listOf(e.key.account, e.key.peer, e.key.id, e.key.createdAt, e.observedAt))) }
                check(prefs().edit().putString("evidence", rows.toString()).commit()) { "保存推测记录失败" }
            } catch (error: Exception) {
                lastResult = "推测记录保存失败：${error.javaClass.simpleName}"
                WeLogger.e("TypingReceiptBadges", "receipt journal save failed", error)
            }
        }
    }

    private fun refresh() = WeChatMessageViewApi.findBoundViews { true }.forEach { (view, message) ->
        try { bind(view, message) } catch (error: Exception) {
            detach(view)
            lastResult = "当前消息标签布局失败：${error.javaClass.simpleName}"
            WeLogger.e("TypingReceiptBadges", "receipt label binding failed", error)
        }
    }
    override fun onCreateView(param: HookParam, view: View) = bind(view, WeChatMessageViewApi.getMsgInfoFromParam(param))
    override fun onMessageViewAttached(view: View, message: MessageInfo) = bind(view, message)
    override fun onMessageViewDetached(view: View, message: MessageInfo) = detach(view)
    override fun onMessageViewRecycled(view: View, message: MessageInfo) = detach(view)

    private fun bind(view: View, message: MessageInfo) {
        detach(view)
        if (!enabled || !ready) return
        if (account != WeApi.selfWxId) accountChanged()
        if (account.isBlank() || message.typeCode != 1 || !message.isSelfSender ||
            message.isInGroupChat || message.isOfficialAccount || message.talker == account ||
            '@' in message.talker || message.serverId == 0L || message.id <= 0) return
        val parent = view as? RelativeLayout ?: run { lastResult = "当前消息布局不是已适配的 RelativeLayout"; return }
        val bubble = (view.tag?.reflekt()?.firstMethodOrNull {
            name = "getMainContainerView"; parameterCount = 0; superclass()
        }?.invoke() as? View) ?: view.findViewWhich {
            it !== view && it.isVisible && it.tag?.javaClass?.name?.startsWith("com.tencent.mm.ui.chatting.viewitems") == true
        } ?: run { lastResult = "当前文字气泡未找到布局锚点"; return }
        var anchor = bubble
        while (anchor.parent is ViewGroup && anchor.parent !== parent) anchor = anchor.parent as View
        if (anchor === parent || anchor.parent !== parent || anchor.id == View.NO_ID) return
        val key = TypingReceiptLedger.Key(account, message.talker, message.id, message.createTime)
        ledger.bind(key, true, System.currentTimeMillis(), SystemClock.elapsedRealtime())
        val density = view.resources.displayMetrics.density
        val label = TextView(view.context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setSingleLine(true)
            minHeight = (18 * density).toInt()
            setPadding((5 * density).toInt(), (2 * density).toInt(), 0, (2 * density).toInt())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isClickable = false
        }
        val params = RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            addRule(RelativeLayout.BELOW, anchor.id)
            addRule(RelativeLayout.ALIGN_END, anchor.id)
        }
        val bounds = Rect()
        val listener = ViewTreeObserver.OnPreDrawListener {
            try {
                val current = WeChatMessageViewApi.getBoundMessage(view)
                if (WeApi.selfWxId != key.account || current == null || current.id != key.id ||
                    current.talker != key.peer || current.createTime != key.createdAt) {
                    label.visibility = View.GONE
                } else if (bubble.isAttachedToWindow && label.parent === parent && isDescendant(bubble, parent)) {
                    bounds.set(0, 0, bubble.width, bubble.height)
                    parent.offsetDescendantRectToMyCoords(bubble, bounds)
                    label.translationX = (bounds.right - label.right).toFloat()
                    label.visibility = View.VISIBLE
                } else label.visibility = View.GONE
            } catch (error: Exception) {
                detach(view)
                lastResult = "当前消息布局变化，已移除标签：${error.javaClass.simpleName}"
                WeLogger.e("TypingReceiptBadges", "receipt pre-draw failed", error)
            }
            true
        }
        parent.addView(label, params)
        val tree = view.viewTreeObserver
        val binding = Binding(key, label, listener, tree)
        bindings[view] = binding
        paint(binding)
        tree.addOnPreDrawListener(listener)
    }

    private fun paint(binding: Binding) {
        val label = binding.label.get() ?: return
        val inferred = ledger.isInferredRead(binding.key)
        label.text = if (inferred) "✓ 已读 · 推测" else "○ 未读 · 未确认"
        label.contentDescription = if (inferred)
            "发送后观察到对方输入或新回复，推测已读；不是微信已读回执" else "尚无输入或回复证据，阅读状态未确认"
        label.setTextColor(if (inferred) {
            if (label.context.isDarkMode) Color.rgb(100, 204, 165) else Color.rgb(45, 135, 105)
        } else if (label.context.isDarkMode) Color.rgb(158, 164, 173) else Color.rgb(128, 136, 145))
    }

    private fun detach(view: View) {
        val binding = bindings.remove(view) ?: return
        binding.observer.get()?.let { listener ->
            binding.tree.get()?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnPreDrawListener(listener)
        }
        binding.label.get()?.let { label -> (label.parent as? ViewGroup)?.removeView(label) }
    }

    private fun isDescendant(view: View, parent: ViewGroup): Boolean {
        var ancestor = view.parent
        while (ancestor != null) {
            if (ancestor === parent) return true
            ancestor = ancestor.parent
        }
        return false
    }
}
