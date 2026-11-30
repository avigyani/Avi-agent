package com.avigyani.projectorremote

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service (type connectedDevice) that owns the Bluetooth HID app registration and
 * connection. Android's HID-device service drops an app's registration once the app is no longer
 * foreground; a foreground service keeps it registered while the user is outside the app.
 */
@SuppressLint("MissingPermission")
class HidService : Service(), HidManager.Listener {

    companion object {
        const val ACTION_START = "com.avigyani.projectorremote.START"
        const val ACTION_CONNECT = "com.avigyani.projectorremote.CONNECT"
        const val ACTION_STOP = "com.avigyani.projectorremote.STOP"
        const val EXTRA_ADDRESS = "address"
        private const val CHANNEL_ID = "bt_remote"
        private const val NOTIF_ID = 42
        private const val PREFS = "bt"
        private const val KEY_LAST = "last_address"
        /** Backoff for reconnect attempts after an unexpected drop (~62 s total). */
        private val BACKOFF_MS = longArrayOf(2_000, 5_000, 10_000, 15_000, 15_000, 15_000)

        fun lastAddress(ctx: Context): String? =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST, null)

        /** Start (or keep) the service; it registers HID and auto-connects to the last device. */
        fun start(ctx: Context) {
            if (!hasBtPermissions(ctx)) return
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, HidService::class.java).setAction(ACTION_START))
            } catch (_: Exception) {}
        }

        fun connect(ctx: Context, device: BluetoothDevice) {
            if (!hasBtPermissions(ctx)) return
            try {
                ContextCompat.startForegroundService(
                    ctx,
                    Intent(ctx, HidService::class.java).setAction(ACTION_CONNECT).putExtra(EXTRA_ADDRESS, device.address)
                )
            } catch (_: Exception) {}
        }
    }

    inner class LocalBinder : Binder() {
        val service: HidService get() = this@HidService
    }

    private val binder = LocalBinder()
    private val main = Handler(Looper.getMainLooper())
    private var retryIndex = 0
    private var retryTarget: String? = null
    private var foreground = false
    private var retryPending = false

    private val retryRunnable = Runnable { attemptReconnect() }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> {
                    HidManager.init(this@HidService)
                    lastAddress(this@HidService)?.let { scheduleReconnect(it, reset = true) }
                }
                BluetoothAdapter.STATE_OFF -> main.removeCallbacks(retryRunnable)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        HidManager.listener = this
        createChannel()
        ContextCompat.registerReceiver(
            this, btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAll()
            return START_NOT_STICKY
        }
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        HidManager.init(this)
        when (intent?.action) {
            ACTION_CONNECT -> {
                val addr = intent.getStringExtra(EXTRA_ADDRESS)
                if (addr != null) {
                    main.removeCallbacks(retryRunnable)
                    retryTarget = null
                    connectAddress(addr)
                }
            }
            else -> {
                // App opened, or system restarted the service: auto-connect to the last projector.
                if (!HidManager.isConnected()) lastAddress(this)?.let { connectAddress(it) }
            }
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        if (foreground) return true
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
            foreground = true
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun connectAddress(addr: String) {
        val a = HidManager.adapter(this) ?: return
        if (!a.isEnabled) return
        if (!BluetoothAdapter.checkBluetoothAddress(addr)) return
        HidManager.connect(a.getRemoteDevice(addr))
    }

    // ---- HidManager.Listener (called on main thread) ----

    override fun onStatusChanged() {
        if (foreground) {
            try {
                getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification())
            } catch (_: Exception) {}
        }
    }

    override fun onConnected(device: BluetoothDevice) {
        main.removeCallbacks(retryRunnable)
        retryPending = false
        retryTarget = null
        retryIndex = 0
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_LAST, device.address).apply()
        onStatusChanged()
    }

    override fun onDisconnected(device: BluetoothDevice, userInitiated: Boolean) {
        if (userInitiated) {
            main.removeCallbacks(retryRunnable)
            retryTarget = null
            return
        }
        // Only chase the projector we were last connected to.
        if (device.address == lastAddress(this) && !HidManager.isConnected()) {
            scheduleReconnect(device.address, reset = retryTarget != device.address)
        }
    }

    private fun scheduleReconnect(addr: String, reset: Boolean) {
        if (reset) retryIndex = 0
        if (retryIndex >= BACKOFF_MS.size) {
            retryTarget = null
            return
        }
        if (retryPending && retryTarget == addr) return
        retryTarget = addr
        retryPending = true
        main.removeCallbacks(retryRunnable)
        main.postDelayed(retryRunnable, BACKOFF_MS[retryIndex])
        retryIndex++
    }

    private fun attemptReconnect() {
        retryPending = false
        val addr = retryTarget ?: return
        if (HidManager.isConnected()) return
        HidManager.init(this)
        connectAddress(addr)
        // If this attempt doesn't produce a CONNECTED callback, try again later.
        main.postDelayed({
            if (!HidManager.isConnected() && retryTarget == addr) scheduleReconnect(addr, reset = false)
        }, 1_500)
    }

    private fun stopAll() {
        main.removeCallbacksAndMessages(null)
        retryTarget = null
        HidManager.shutdown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foreground = false
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        try { unregisterReceiver(btReceiver) } catch (_: Exception) {}
        if (HidManager.listener === this) HidManager.listener = null
        HidManager.shutdown()
        super.onDestroy()
    }

    // ---- Notification ----

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Bluetooth remote", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, HidService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val connected = HidManager.connectedName.value
        val title = if (connected != null) "ಪ್ರೊಜೆಕ್ಟರ್ ರಿಮೋಟ್ ಸಂಪರ್ಕದಲ್ಲಿದೆ" else "ಪ್ರೊಜೆಕ್ಟರ್ ರಿಮೋಟ್ · Bluetooth"
        val text = if (connected != null) "Connected: $connected" else HidManager.status.value
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp)
            .addAction(0, "ಸಂಪರ್ಕ ಕಡಿತ / Disconnect", stop)
            .build()
    }
}
