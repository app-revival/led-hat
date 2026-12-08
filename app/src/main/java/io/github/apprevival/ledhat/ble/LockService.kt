package io.github.apprevival.ledhat.ble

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
import io.github.apprevival.ledhat.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Keeps the hat connected while the lock is on. The hat accepts one connection at a time and
 * stops advertising while connected, so nobody else can find it or change what it shows.
 */
class LockService : Service() {

    companion object {
        private const val CHANNEL = "lock"
        private const val NOTIFICATION_ID = 1

        private val _locked = MutableStateFlow(false)
        val locked: StateFlow<Boolean> = _locked

        fun start(context: Context) {
            val i = Intent(context, LockService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LockService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        _locked.value = true
        if (watcher == null) watcher = scope.launch { keepConnected() }
        return START_STICKY
    }

    /** Reconnects right away when the link drops, so there is no window for someone else. */
    private suspend fun keepConnected() {
        val hat = HatHolder.get(this)
        while (true) {
            val device = hat.lastDevice
            if (device != null && hat.state.value == HatConnection.State.DISCONNECTED) {
                try {
                    hat.connect(device)
                } catch (e: Exception) {
                    delay(500)
                    continue
                }
            }
            delay(300)
        }
    }

    override fun onDestroy() {
        _locked.value = false
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Display lock", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Display locked")
            .setContentText("Connected and kept busy: nobody else can change it")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }
}
