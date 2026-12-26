package tz.deadparrot.control

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the control session alive while the app is in the background or
 * the phone is locked: it holds CPU and Wi-Fi locks, keeps polling the service, plays remote audio
 * and raises an alert if the connection to the service is lost during monitoring.
 */
class MonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var audioJob: Job? = null
    private var lastNotificationText: String? = null
    private var registered = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Repository.init(this)
        createChannels()
        acquireLocks()
        startInForeground(buildNotification("Starting…"))
        Repository.serviceRunning(true)
        registered = true
        scope.launch { supervise() }
        scope.launch { superviseAudio() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Repository.setKeepAlive(false)
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground(buildNotification(lastNotificationText ?: "Starting…"))
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        releaseLocks()
        notificationManager().cancel(ALERT_ID)
        if (registered) Repository.serviceRunning(false)
        Repository.setRemoteAudioStatus(null)
        super.onDestroy()
    }

    private suspend fun supervise() {
        var idleSince = 0L
        var offlineSince = 0L
        var alerted = false
        while (true) {
            val state = Repository.state.value
            val now = System.currentTimeMillis()

            when (state.connection) {
                Connection.ONLINE -> {
                    offlineSince = 0
                    if (alerted) {
                        notificationManager().cancel(ALERT_ID)
                        alerted = false
                    }
                    if (state.status.monitoring) {
                        idleSince = 0
                    } else {
                        if (idleSince == 0L) idleSince = now
                        if (now - idleSince > IDLE_STOP_MS) {
                            stopSelf()
                            return
                        }
                    }
                }
                Connection.OFFLINE -> {
                    if (offlineSince == 0L) offlineSince = now
                    if (!alerted && now - offlineSince > ALERT_AFTER_MS) {
                        notificationManager().notify(ALERT_ID, buildAlert())
                        alerted = true
                    }
                }
                else -> Unit
            }

            val text = when {
                state.connection == Connection.OFFLINE -> "Connection lost — retrying"
                state.status.failed -> "Service failed: ${state.status.error ?: "unknown error"}"
                state.status.monitoring -> "Monitoring active (${state.status.state})"
                state.connection == Connection.ONLINE -> "Service connected (${state.status.state})"
                else -> "Connecting…"
            }
            if (text != lastNotificationText) {
                lastNotificationText = text
                notificationManager().notify(NOTIFICATION_ID, buildNotification(text))
            }
            delay(1000)
        }
    }

    private suspend fun superviseAudio() {
        combine(
            Repository.state.map { it.status.monitoring },
            Repository.remoteAudio,
        ) { monitoring, remote -> monitoring && remote }
            .distinctUntilChanged()
            .collect { shouldPlay ->
                audioJob?.cancel()
                audioJob = null
                if (shouldPlay) {
                    val player = RemoteAudioPlayer(
                        api = { Repository.api() },
                        volume = Repository.remoteVolume,
                        onStatus = { text, error -> Repository.setRemoteAudioStatus(text, error) },
                    )
                    audioJob = scope.launch { player.run() }
                } else {
                    Repository.setRemoteAudioStatus(null)
                }
            }
    }

    private fun startInForeground(notification: Notification) {
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } catch (e: Exception) {
            stopSelf()
        }
    }

    private fun acquireLocks() {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DeadParrot:monitor").apply {
            setReferenceCounted(false)
            acquire()
        }
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "DeadParrot:monitor").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
    }

    private fun notificationManager() = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

    private fun createChannels() {
        val manager = notificationManager()
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MONITOR, "Monitoring", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while DeadParrot monitoring is kept alive in the background"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT, "Connection alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Raised when the DeadParrot service cannot be reached during monitoring"
            },
        )
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun buildNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MonitorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("DeadParrot")
            .setContentText(text)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop keep-alive", stop)
            .build()
    }

    private fun buildAlert(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("DeadParrot connection lost")
            .setContentText("Cannot reach the service. Still retrying.")
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .build()

    companion object {
        private const val CHANNEL_MONITOR = "monitor"
        private const val CHANNEL_ALERT = "alert"
        private const val NOTIFICATION_ID = 1
        private const val ALERT_ID = 2
        private const val ACTION_STOP = "tz.deadparrot.control.STOP"
        private const val IDLE_STOP_MS = 10_000L
        private const val ALERT_AFTER_MS = 15_000L

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, MonitorService::class.java))
            } catch (_: Exception) {
                // Not allowed from the background; the UI retries the next time it is visible.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MonitorService::class.java))
        }
    }
}
