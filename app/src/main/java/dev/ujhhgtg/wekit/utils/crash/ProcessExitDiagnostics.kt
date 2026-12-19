package dev.ujhhgtg.wekit.utils.crash

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import dev.ujhhgtg.wekit.BuildConfig
import dev.ujhhgtg.wekit.utils.TargetProcesses
import dev.ujhhgtg.wekit.utils.WeLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ProcessExitDiagnostics {
    @Volatile var summary: String = "尚未读取系统退出记录"
        private set

    /** Called on the diagnostics IO executor, never on the host main thread. */
    fun collect(context: Context) {
        if (Build.VERSION.SDK_INT < 30) {
            summary = "系统版本未提供历史进程退出接口；可查看 Java/Native 崩溃报告"
            return
        }
        try {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val records = manager.getHistoricalProcessExitReasons(context.packageName, 0, 16)
                .filter { it.processName == TargetProcesses.currentName }
                .sortedByDescending { it.timestamp }.take(4)
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            summary = if (records.isEmpty()) "系统没有本进程的历史退出记录" else records.joinToString("\n\n") {
                val reason = when (it.reason) {
                    1 -> "进程主动退出"; 2 -> "信号终止"; 3 -> "系统低内存回收"
                    4 -> "Java 崩溃"; 5 -> "Native 崩溃"; 6 -> "ANR 无响应"
                    7 -> "初始化失败"; 8 -> "权限变更"; 9 -> "资源使用过高"; 10 -> "用户或系统请求停止"
                    11 -> "用户停止"; 12 -> "依赖进程退出"; 13 -> "其他原因"
                    14 -> "冻结器终止"; 15 -> "应用更新"; 16 -> "包状态改变"
                    else -> "系统原因 ${it.reason}"
                }
                "${format.format(Date(it.timestamp))} · $reason\n" +
                    "pid=${it.pid} status=${it.status} importance=${it.importance} PSS=${it.pss}KiB\n" +
                    it.description.orEmpty().take(600)
            }
            val prefs = context.getSharedPreferences("wuyu138_exit_diagnostics", Context.MODE_PRIVATE)
            check(prefs.edit().putString("latest", summary)
                .putString("observerVersion", BuildConfig.VERSION_NAME).commit()) { "退出记录保存失败" }
        } catch (error: Exception) {
            summary = "系统退出记录读取失败：${error.javaClass.simpleName}"
            WeLogger.e("ProcessExitDiagnostics", "exit record query failed", error)
        }
    }
}
