package dev.ujhhgtg.wekit.activity

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.util.UUID

/** Runs in the installed module, whose real manifest declares PiP support. */
class CallPictureInPictureActivity : Activity() {
    companion object {
        const val EXTRA_HOST = "wuyu.call.host"
        const val EXTRA_RETURN = "wuyu.call.return"
        const val EXTRA_GROUP = "wuyu.call.group"
        const val EXTRA_ERROR = "wuyu.call.error"
        const val EXTRA_SURFACE = "wuyu.call.surface"
        const val EXTRA_VIDEO_STATUS = "wuyu.call.video.status"
        const val QUERY = 1
        const val STATE = 2
        const val SET_MUTED = 3
        const val HANG_UP = 4
        const val SET_VIDEO_SURFACE = 5
        const val CAN_MUTE = 1
        const val IS_MUTED = 2
        const val CAN_HANG_UP = 4
        const val ENDING = 8
        const val CAN_REMOTE_VIDEO = 16
        const val HAS_CONTROLS = CAN_MUTE or CAN_HANG_UP
    }

    private val handler = Handler(Looper.getMainLooper())
    private var host: Messenger? = null
    private var returnIntent: PendingIntent? = null
    private var hostUid = -1
    private var misses = 0
    private var entered = false
    private var receiverRegistered = false
    private var returnAction: PendingIntent? = null
    private var muteAction: PendingIntent? = null
    private var hangUpAction: PendingIntent? = null
    private var flags = 0
    private var pendingCommand = false
    private val actionName by lazy { "$packageName.call.return.${UUID.randomUUID()}" }
    private lateinit var status: TextView
    private lateinit var videoStatus: TextView
    private lateinit var video: SurfaceView
    private lateinit var body: LinearLayout
    private lateinit var controls: LinearLayout
    private lateinit var callControls: LinearLayout
    private lateinit var muteButton: Button
    private lateinit var hangUpButton: Button
    private val death = IBinder.DeathRecipient { handler.post { finishAndRemoveTask() } }
    private val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what == STATE && message.sendingUid == hostUid) {
            misses = 0
            if (message.arg1 == 0) finishAndRemoveTask()
            else {
                val changed = flags != message.arg2 || pendingCommand
                flags = message.arg2
                pendingCommand = false
                renderState(message.data.getString(EXTRA_ERROR))
                if (::videoStatus.isInitialized) videoStatus.text = message.data.getString(EXTRA_VIDEO_STATUS)
                if (changed && isInPictureInPictureMode) setPictureInPictureParams(windowParams())
            }
        }
        true
    })
    private val pulse = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (++misses > 5) {
                finishAndRemoveTask()
                return
            }
            if (sendHost(QUERY)) handler.postDelayed(this, 1500)
        }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                actionName -> returnToCall()
                "$actionName.mute" -> control(SET_MUTED)
                "$actionName.hangup" -> control(HANG_UP)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            host = IntentCompat.getParcelableExtra(intent, EXTRA_HOST, Messenger::class.java)
            returnIntent = IntentCompat.getParcelableExtra(intent, EXTRA_RETURN, PendingIntent::class.java)
        } catch (_: RuntimeException) {
            finishAndRemoveTask()
            return
        }
        val source = returnIntent
        if (host == null || source == null || source.creatorPackage != "com.tencent.mm" ||
            !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            finishAndRemoveTask()
            return
        }
        hostUid = source.creatorUid
        try {
            host!!.binder.linkToDeath(death, 0)
        } catch (_: android.os.RemoteException) {
            finishAndRemoveTask()
            return
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(padding, padding, padding, padding)
            setBackgroundColor(Color.rgb(24, 34, 49))
        }
        video = SurfaceView(this).apply {
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) = Unit
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    sendHost(SET_VIDEO_SURFACE, surface = holder.surface)
                }
                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    sendHost(SET_VIDEO_SURFACE)
                }
            })
        }
        body.addView(video, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        status = TextView(this).apply {
            text = if (intent.getBooleanExtra(EXTRA_GROUP, false)) "群组通话进行中" else "微信通话进行中"
            textSize = 15f
            maxLines = 3
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        body.addView(status)
        videoStatus = TextView(this).apply {
            text = "等待对端视频；可返回微信查看画面"
            textSize = 11f
            maxLines = 2
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            setPadding(0, padding / 2, 0, padding)
        }
        body.addView(videoStatus)
        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(Button(this@CallPictureInPictureActivity).apply {
                text = "返回通话"
                setOnClickListener { returnToCall() }
            })
            addView(Button(this@CallPictureInPictureActivity).apply {
                text = "进入画中画"
                setOnClickListener { enterWindow() }
            })
        }
        body.addView(controls)
        callControls = LinearLayout(this).apply { gravity = Gravity.CENTER }
        muteButton = Button(this).apply {
            text = "静音"
            setOnClickListener { control(SET_MUTED) }
        }
        hangUpButton = Button(this).apply {
            text = "挂断"
            setTextColor(Color.rgb(255, 130, 130))
            setOnClickListener { control(HANG_UP) }
        }
        callControls.addView(muteButton)
        callControls.addView(hangUpButton)
        callControls.visibility = View.GONE
        body.addView(callControls)
        setContentView(body)
        ContextCompat.registerReceiver(this, receiver, IntentFilter(actionName).apply {
            addAction("$actionName.mute")
            addAction("$actionName.hangup")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        returnAction = PendingIntent.getBroadcast(this, 0, Intent(actionName).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        muteAction = PendingIntent.getBroadcast(this, 1, Intent("$actionName.mute").setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        hangUpAction = PendingIntent.getBroadcast(this, 2, Intent("$actionName.hangup").setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        handler.post(pulse)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (!entered && host != null && ::status.isInitialized) {
            entered = true
            window.decorView.post { if (!isFinishing) enterWindow() }
        }
    }

    private fun windowParams(): PictureInPictureParams {
        val actions = mutableListOf(RemoteAction(Icon.createWithResource(this, android.R.drawable.ic_menu_revert),
            "返回通话", "返回微信通话页面", returnAction!!))
        if (flags and CAN_MUTE != 0) {
            val label = if (flags and IS_MUTED != 0) "取消静音" else "静音"
            actions.add(RemoteAction(Icon.createWithResource(this, android.R.drawable.ic_lock_silent_mode),
                label, label, muteAction!!).apply { isEnabled = !pendingCommand })
        }
        if (flags and CAN_HANG_UP != 0) {
            actions.add(RemoteAction(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "挂断", "挂断当前微信通话", hangUpAction!!).apply { isEnabled = !pendingCommand })
        }
        return PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setActions(actions).build()
    }

    private fun enterWindow() {
        if (returnAction == null) return
        try {
            if (!enterPictureInPictureMode(windowParams())) status.text = "系统未允许画中画，可返回通话"
        } catch (_: IllegalStateException) {
            status.text = "当前窗口不能进入画中画"
        }
    }

    private fun sendHost(command: Int, argument: Int = 0, surface: Surface? = null): Boolean {
        if (host == null || returnAction == null) return false
        return try {
            host!!.send(Message.obtain(null, command, argument, 0).apply {
                replyTo = reply
                obj = returnAction // OS-stamped creator identity; no package-visibility query.
                data = Bundle().apply {
                    putParcelable(EXTRA_RETURN, returnIntent)
                    if (surface != null) putParcelable(EXTRA_SURFACE, surface)
                }
            })
            true
        } catch (_: android.os.RemoteException) {
            finishAndRemoveTask()
            false
        }
    }

    private fun control(command: Int) {
        val capability = when (command) {
            SET_MUTED -> CAN_MUTE
            HANG_UP -> CAN_HANG_UP
            else -> return
        }
        if (flags and capability == 0 || pendingCommand) return
        pendingCommand = true
        renderState(null)
        if (isInPictureInPictureMode) setPictureInPictureParams(windowParams())
        sendHost(command, if (flags and IS_MUTED == 0) 1 else 0)
    }

    private fun renderState(error: String?) {
        if (!::status.isInitialized) return
        video.visibility = if (flags and CAN_REMOTE_VIDEO != 0) View.VISIBLE else View.GONE
        val title = if (intent.getBooleanExtra(EXTRA_GROUP, false)) "群组通话进行中" else "微信通话进行中"
        status.text = error ?: when {
            pendingCommand -> "$title\n正在提交操作"
            flags and ENDING != 0 -> "$title\n已提交挂断，等待微信确认"
            flags and IS_MUTED != 0 -> "$title\n麦克风已静音"
            else -> title
        }
        muteButton.text = if (flags and IS_MUTED != 0) "取消静音" else "静音"
        muteButton.isEnabled = !pendingCommand
        hangUpButton.isEnabled = !pendingCommand
        muteButton.visibility = if (flags and CAN_MUTE != 0) View.VISIBLE else View.GONE
        hangUpButton.visibility = if (flags and CAN_HANG_UP != 0) View.VISIBLE else View.GONE
        callControls.visibility = if (!isInPictureInPictureMode && flags and HAS_CONTROLS != 0) View.VISIBLE else View.GONE
    }

    private fun returnToCall() {
        try {
            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 34) {
                options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            returnIntent?.send(this, 0, null, null, null, null, options.toBundle())
        } catch (_: PendingIntent.CanceledException) {
            // The call ended; the host cancels its return capability instead of restarting it.
        } finally {
            finishAndRemoveTask()
        }
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, configuration: Configuration) {
        super.onPictureInPictureModeChanged(inPip, configuration)
        if (::body.isInitialized) {
            val padding = ((if (inPip) 6 else 20) * resources.displayMetrics.density).toInt()
            body.setPadding(padding, padding, padding, padding)
            status.textSize = if (inPip) 12f else 15f
        }
        if (::controls.isInitialized) controls.visibility = if (inPip) View.GONE else View.VISIBLE
        if (::callControls.isInitialized) renderState(null)
    }

    override fun onStop() {
        super.onStop()
        if (!isInPictureInPictureMode && !isChangingConfigurations) finishAndRemoveTask()
    }

    override fun onDestroy() {
        sendHost(SET_VIDEO_SURFACE)
        handler.removeCallbacksAndMessages(null)
        if (receiverRegistered) unregisterReceiver(receiver)
        returnAction?.cancel()
        muteAction?.cancel()
        hangUpAction?.cancel()
        host?.binder?.let { binder -> runCatching { binder.unlinkToDeath(death, 0) } }
        super.onDestroy()
    }
}
