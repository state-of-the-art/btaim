package io.stateoftheart.btaim.hid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import io.stateoftheart.btaim.App
import io.stateoftheart.btaim.MainActivity
import io.stateoftheart.btaim.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps the process in the foreground so Android does not unregister the HID app (and drop the
 * host) as soon as the user switches to another app. Stops itself when left idle in the background.
 */
class HidService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var idle: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Connection", NotificationManager.IMPORTANCE_LOW)
        )
        val n = notification(Hid.state.value)
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(1, n)
        } catch (e: Exception) {
            Log.w("btaim.Service", "cannot go foreground", e)
            stopSelf()
            return
        }
        running = true
        Hid.start()
        scope.launch {
            combine(Hid.state, App.visible) { s, visible -> s to visible }.collect { (s, visible) ->
                getSystemService(NotificationManager::class.java).notify(1, notification(s))
                // Nobody is looking and no host is connected: give it a grace period, then quit.
                val idleNow = !visible && s.conn != Conn.CONNECTED
                if (!idleNow) { idle?.cancel(); idle = null }
                else if (idle == null) idle = launch { delay(IDLE_MS); quit() }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) quit()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (Hid.state.value.conn != Conn.CONNECTED) quit()
    }

    private fun quit() {
        Hid.disconnect()
        Hid.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(s: HidState): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HidService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val text = when {
            s.conn == Conn.CONNECTED -> "${s.device?.name} connected"
            s.conn == Conn.CONNECTING -> "Connecting to ${s.device?.name}…"
            !s.registered -> "Bluetooth keyboard/mouse is not active"
            else -> "Ready, no host connected"
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "connection"
        private const val ACTION_STOP = "io.stateoftheart.btaim.STOP"
        private const val IDLE_MS = 120_000L

        @Volatile var running = false
            private set

        fun start(ctx: Context) {
            if (running) return
            runCatching { ctx.startForegroundService(Intent(ctx, HidService::class.java)) }
                .onFailure { Log.w("btaim.Service", "cannot start", it) }
        }
    }
}
