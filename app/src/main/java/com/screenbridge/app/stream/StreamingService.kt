package com.screenbridge.app.stream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.screenbridge.app.MainActivity
import com.screenbridge.app.R
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.OrientationLock
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.core.StreamStatus
import com.screenbridge.app.input.RemoteControlService

/**
 * Foreground service of type "mediaProjection". Android 14+ requires that this service is
 * already in the foreground before MediaProjectionManager.getMediaProjection() is called,
 * and that each consent result is used exactly once – so every Start asks for consent.
 */
class StreamingService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var engine: StreamEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> shutdown(null)
            else -> if (engine == null) shutdown(null)
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        if (engine != null) return
        AppState.update { StreamStatus(status = ServerStatus.STARTING, port = Prefs.port) }

        // 1) Enter the foreground with the mediaProjection type BEFORE touching the token.
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } catch (e: Exception) {
            shutdown("Android did not allow the screen-sharing service to start (${e.message}). Open the app and tap Start again.")
            return
        }

        // 2) Turn the one-time consent into a MediaProjection.
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val projection = try {
            if (data == null) null else mpm.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            null
        }
        if (projection == null) {
            shutdown("Screen capture permission was not granted. Tap Start and choose “Share entire screen”.")
            return
        }

        // 3) Start server + capture + WebRTC.
        val e = StreamEngine(
            applicationContext, projection,
            onFatal = { message -> main.post { shutdown(message) } },
            onRemoteStop = { hotspotOff, lock ->
                main.post {
                    shutdown("Stopped from the iPad.")
                    if (hotspotOff || lock) RemoteControlService.instance?.powerDown(hotspotOff, lock)
                }
            },
        )
        try {
            e.start()
        } catch (ex: StartException) {
            shutdown(ex.message)
            return
        } catch (ex: Exception) {
            shutdown("The streaming server failed to start: ${ex.message ?: ex.javaClass.simpleName}")
            return
        }
        engine = e

        acquireWakeLock()
        // A fixed phone-side orientation is applied now; "ipad" waits for the iPad to ask.
        Prefs.orientation.takeIf { it == "portrait" || it == "landscape" }?.let { OrientationLock.apply(this, it) }
        if (Prefs.keepAwake) RemoteControlService.instance?.setKeepAwake(true)
    }

    private fun shutdown(error: String?) {
        engine?.stop()
        engine = null
        RemoteControlService.instance?.setKeepAwake(false)
        OrientationLock.restore(this)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        AppState.update { StreamStatus(status = ServerStatus.STOPPED, port = Prefs.port, error = error) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (engine != null) shutdown(null)
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        // Keeps the CPU (server + encoder) running if the screen dims. It cannot keep the
        // screen itself on – that is done by the remote-control service (see Settings).
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ScreenBridge:stream").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Screen streaming", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while your screen is being streamed"
                    setShowBadge(false)
                },
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, StreamingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_stream)
            .setContentTitle("ScreenBridge is streaming")
            .setContentText("Your screen is shared on your local hotspot.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val ACTION_START = "com.screenbridge.app.START"
        private const val ACTION_STOP = "com.screenbridge.app.STOP"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "streaming"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context, resultCode: Int, data: Intent) {
            val i = Intent(context, StreamingService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, StreamingService::class.java).setAction(ACTION_STOP))
        }
    }
}
