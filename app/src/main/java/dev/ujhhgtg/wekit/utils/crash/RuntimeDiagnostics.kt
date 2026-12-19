package dev.ujhhgtg.wekit.utils.crash

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.utils.TargetProcesses
import dev.ujhhgtg.wekit.utils.WeLogger
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Opt-in, bounded foreground stall sampling. No messages, identifiers, paths or uploads. */
object RuntimeDiagnostics {
    private const val KEY = "wuyu_runtime_stall_sampling"
    private const val THRESHOLD_MS = 1500L
    private val handler = Handler(Looper.getMainLooper())
    private val records = ArrayDeque<String>()
    private val journalWriter = Executors.newSingleThreadExecutor { action ->
        Thread(action, "wuyu-diagnostic-journal").apply { isDaemon = true }
    }
    @Volatile private var journal: SharedPreferences? = null
    private var journalRevision = 0L
    private val visible = Collections.newSetFromMap(IdentityHashMap<Activity, Boolean>())
    private var installed = false
    private var worker: ScheduledExecutorService? = null
    @Volatile private var foreground = false
    @Volatile private var session: SamplingSession? = null
    @Volatile var sampling = false
        private set
    @Volatile var lastFailure: String? = null
        private set

    private class SamplingSession {
        var pending: Heartbeat? = null
        var closed = false
    }

    private class Heartbeat(val owner: SamplingSession, val startedAt: Long) : Runnable {
        var recorded = false

        override fun run() {
            var recovered = false
            synchronized(owner) {
                // A late callback belongs only to this session, never to a restarted sampler.
                if (owner.pending === this) {
                    owner.pending = null
                    recovered = recorded && !owner.closed
                }
            }
            if (recovered) {
                val duration = SystemClock.uptimeMillis() - startedAt
                journalWriter.execute { appendRecord("主线程已恢复；本次阻塞约 $duration ms") }
            }
        }
    }

    fun install(application: Application) {
        if (!TargetProcesses.isInMain || installed) return
        installed = true
        ProcessTimeline.install(application)
        journalWriter.execute {
            try {
                val prefs = application.getSharedPreferences("wuyu138_stall_journal", Context.MODE_PRIVATE)
                journal = prefs
                synchronized(records) {
                    if (journalRevision == 0L) {
                        val saved = JSONArray(prefs.getString("samples", "[]"))
                        for (i in maxOf(0, saved.length() - 8) until saved.length())
                            records.addLast(saved.getString(i).take(12000))
                    }
                }
            } catch (error: Exception) {
                lastFailure = "JournalRead:${error.javaClass.simpleName}"
                WeLogger.e("RuntimeDiagnostics", "stall journal load failed", error)
            }
            ProcessExitDiagnostics.collect(application)
        }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (visible.isEmpty()) ProcessTimeline.record("进入前台")
                visible.add(activity); foreground = true
            }
            override fun onActivityStopped(activity: Activity) {
                visible.remove(activity); foreground = visible.isNotEmpty()
                if (!foreground) ProcessTimeline.record("进入后台")
            }
            override fun onActivityDestroyed(activity: Activity) {
                visible.remove(activity); foreground = visible.isNotEmpty()
                ProcessTimeline.record("销毁 ${activity.javaClass.name}")
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                ProcessTimeline.record("创建 ${activity.javaClass.name} restore=${savedInstanceState != null}")
            }
            override fun onActivityResumed(activity: Activity) { ProcessTimeline.record("恢复 ${activity.javaClass.name}") }
            override fun onActivityPaused(activity: Activity) { ProcessTimeline.record("暂停 ${activity.javaClass.name}") }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
        application.registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onConfigurationChanged(configuration: android.content.res.Configuration) = Unit
            override fun onLowMemory() { ProcessTimeline.record("系统低内存通知") }
            override fun onTrimMemory(level: Int) { ProcessTimeline.record("系统内存裁剪 level=$level") }
        })
        setSampling(KvStore.getBoolOrFalse(KEY), persist = false)
    }

    @Synchronized
    fun setSampling(enabled: Boolean, persist: Boolean = true) {
        if (persist) KvStore.putBool(KEY, enabled)
        if (sampling == enabled) return
        sampling = enabled
        ProcessTimeline.record("卡顿采样 ${if (enabled) "开启" else "关闭"}")
        session?.let { previous ->
            synchronized(previous) {
                previous.closed = true
                previous.pending?.let(handler::removeCallbacks)
                previous.pending = null
            }
        }
        session = null
        worker?.shutdownNow()
        worker = null
        if (!enabled) {
            return
        }
        val current = SamplingSession()
        session = current
        lastFailure = null
        worker = Executors.newSingleThreadScheduledExecutor { action ->
            Thread(action, "wuyu-diagnostics").apply { isDaemon = true }
        }.also { executor ->
            executor.scheduleWithFixedDelay({
                try { sample(current) } catch (error: Exception) {
                    if (session === current) {
                        lastFailure = error.javaClass.simpleName
                        WeLogger.e("RuntimeDiagnostics", "stall sampler failed", error)
                    }
                }
            }, 1, 1, TimeUnit.SECONDS)
        }
    }

    private fun sample(current: SamplingSession) {
        val pending = synchronized(current) {
            if (current.closed || session !== current) return
            if (!foreground || Debug.isDebuggerConnected()) {
                current.pending?.let(handler::removeCallbacks)
                current.pending = null
                return
            }
            val now = SystemClock.uptimeMillis()
            val heartbeat = current.pending
            if (heartbeat == null) {
                val next = Heartbeat(current, now)
                current.pending = next
                if (!handler.post(next)) {
                    current.pending = null
                    lastFailure = "MainHandlerRejected"
                }
                return
            }
            if (heartbeat.recorded || now - heartbeat.startedAt < THRESHOLD_MS) return
            heartbeat.recorded = true
            heartbeat
        }
        // Stack collection must not hold the lock needed by the main-thread acknowledgement.
        val main = Looper.getMainLooper().thread
        val report = buildString {
            append("主线程响应超过 ").append(SystemClock.uptimeMillis() - pending.startedAt)
                .append(" ms；状态 ").append(main.state)
            main.stackTrace.take(32).forEach { frame ->
                append('\n').append(frame.className).append('.').append(frame.methodName)
                    .append(':').append(frame.lineNumber)
            }
        }
        synchronized(current) {
            if (current.closed || session !== current || current.pending !== pending || !foreground) return
            synchronized(records) {
                if (records.size == 8) records.removeFirst()
                records.addLast(timestamp() + "\n" + report)
                journalRevision++
            }
        }
        journalWriter.execute(::persistJournal)
    }

    fun snapshot(): List<String> = synchronized(records) { records.toList() }

    fun clear() {
        synchronized(records) { records.clear(); journalRevision++ }
        journalWriter.execute(::persistJournal)
    }

    private fun timestamp() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

    private fun appendRecord(text: String) {
        synchronized(records) {
            if (records.size == 8) records.removeFirst()
            records.addLast(timestamp() + "\n" + text)
            journalRevision++
        }
        persistJournal()
    }

    private fun persistJournal() {
        try {
            val prefs = journal ?: error("诊断日志尚未初始化")
            // Take a fresh snapshot when this serialized IO task runs: clear cannot be
            // overwritten later by an older queued snapshot.
            val text = synchronized(records) { JSONArray(records.toList()).toString() }
            check(prefs.edit().putString("samples", text).commit()) { "卡顿采样写入失败" }
        } catch (error: Exception) {
            lastFailure = "JournalWrite:${error.javaClass.simpleName}"
            WeLogger.e("RuntimeDiagnostics", "stall journal save failed", error)
        }
    }

    fun resourceSummary(): String {
        val runtime = Runtime.getRuntime()
        val used = (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024
        return "Java 堆 ${used}/${runtime.maxMemory() / 1024 / 1024} MiB；当前线程组约 ${Thread.activeCount()} 线程"
    }
}
