package dev.ujhhgtg.wekit.features.core

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import dev.ujhhgtg.wekit.data.KvStore
import dev.ujhhgtg.wekit.utils.HostInfo
import dev.ujhhgtg.wekit.utils.TargetProcess
import dev.ujhhgtg.wekit.utils.TargetProcesses
import dev.ujhhgtg.wekit.utils.WeLogger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID

/** Broadcasts are hints only. Every receiver reads the committed same-app Room value. */
object ProcessFeatureSync {
    private const val TAG = "ProcessFeatureSync"
    private const val EXTRA_PID = "source_pid"
    private const val EXTRA_FEATURE = "feature_key"
    private const val REVISION_KEY = "wuyu_process_feature_revision"
    private val installed = AtomicBoolean()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val action get() = "${HostInfo.packageName}.wuyu.SETTINGS_CHANGED"
    private var appliedRevision: String? = null

    @Volatile var receivedUpdates: Long = 0
        private set
    @Volatile var lastFailure: String? = null
        private set

    fun install(application: Application) {
        if (TargetProcesses.currentType == TargetProcess.ISOLATED || !installed.compareAndSet(false, true)) return
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != action || intent.getIntExtra(EXTRA_PID, -1) == Process.myPid()) return
                    // The intent never carries a state or account identifier: it cannot overwrite settings.
                    reconcile()
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                application.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            } else {
                // Pre-33 has no non-exported dynamic receiver flag. Package-directed hints still only
                // re-read our own store; no untrusted intent data is executed or written.
                @Suppress("DEPRECATION")
                application.registerReceiver(receiver, IntentFilter(action))
            }
            application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) = reconcile()
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            })
            // Close the startup race between persisted-state loading and receiver registration.
            reconcile()
        } catch (error: Exception) {
            installed.set(false)
            lastFailure = error.javaClass.simpleName
            WeLogger.e(TAG, "could not install settings synchronization", error)
        }
    }

    fun notifyToggle(technicalId: String) {
        if (!HostInfo.isHost || TargetProcesses.currentType == TargetProcess.ISOLATED) return
        runCatching {
            KvStore.putString(REVISION_KEY, UUID.randomUUID().toString())
            HostInfo.application.sendBroadcast(Intent(action).setPackage(HostInfo.packageName)
                .putExtra(EXTRA_PID, Process.myPid()).putExtra(EXTRA_FEATURE, technicalId))
        }.onFailure {
            lastFailure = it.javaClass.simpleName
            WeLogger.e(TAG, "could not notify other processes", it)
        }
    }

    private fun reconcile() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { reconcile() }
            return
        }
        val revision = runCatching { KvStore.getStringOrDef(REVISION_KEY, "") }.getOrElse {
            lastFailure = it.javaClass.simpleName
            WeLogger.e(TAG, "could not read settings revision", it)
            return
        }
        if (revision == appliedRevision) return
        var success = true
        FeaturesProvider.ALL_FEATURES.filterIsInstance<SwitchFeature>().forEach { feature ->
            if (TargetProcesses.currentType !in feature.targetProcesses) return@forEach
            runCatching {
                val desired = KvStore.getBoolOrDef(feature.technicalId, feature.defaultEnabled)
                if (desired != feature.isEnabled) {
                    // This setter only applies locally; applyToggle() would broadcast again.
                    feature.isEnabled = desired
                    receivedUpdates++
                }
            }.onFailure {
                success = false
                lastFailure = it.javaClass.simpleName
                WeLogger.e(TAG, "could not synchronize ${feature.technicalId}", it)
            }
        }
        if (success) appliedRevision = revision
    }
}
