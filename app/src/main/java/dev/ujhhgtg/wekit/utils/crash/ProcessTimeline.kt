package dev.ujhhgtg.wekit.utils.crash

import android.app.Application
import android.content.Context
import android.os.Process
import android.os.SystemClock
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.utils.WeLogger
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Bounded, serialized local lifecycle journal. Never records intent extras or user content. */
object ProcessTimeline {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "wuyu-process-timeline").apply { isDaemon = true } }
    private val entries = ArrayDeque<String>()
    private var application: Application? = null
    @Volatile var summary = "进程时间线尚未初始化"
        private set

    @Synchronized fun install(app: Application) {
        if (application != null) return
        application = app
        writer.execute {
            try {
                val prefs = app.getSharedPreferences("wuyu138_process_timeline", Context.MODE_PRIVATE)
                val saved = JSONArray(prefs.getString("events", "[]"))
                for (i in maxOf(0, saved.length() - 63) until saved.length()) entries.addLast(saved.getString(i).take(400))
                append("${SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date())} 启动 ${BuildConfig.VERSION_NAME}/${BuildConfig.VERSION_CODE} pid=${Process.myPid()}")
            } catch (error: Exception) { failed(error) }
        }
    }

    fun record(event: String) {
        if (application == null) return
        val captured = "${SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date())} +${SystemClock.elapsedRealtime()} $event"
        writer.execute { try { append(captured.take(400)) } catch (error: Exception) { failed(error) } }
    }

    fun clear() { writer.execute { try { entries.clear(); append("时间线已清空") } catch (error: Exception) { failed(error) } } }

    private fun append(event: String) {
        entries.addLast(event)
        while (entries.size > 64) entries.removeFirst()
        summary = entries.joinToString("\n")
        check(application!!.getSharedPreferences("wuyu138_process_timeline", Context.MODE_PRIVATE)
            .edit().putString("events", JSONArray(entries.toList()).toString()).commit()) { "时间线写入失败" }
    }
    private fun failed(error: Exception) {
        summary = "时间线记录失败：${error.javaClass.simpleName}\n" + entries.joinToString("\n")
        WeLogger.e("ProcessTimeline", "journal failure", error)
    }
}
