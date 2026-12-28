package com.worksynclocal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException

/** Owns the receiver socket independently of the Activity and reconnects after network loss. */
class ReceiverService : Service() {
    companion object {
        const val ACTION_CONNECT = "com.worksynclocal.receiver.CONNECT"
        const val ACTION_DISCONNECT = "com.worksynclocal.receiver.DISCONNECT"
        const val EXTRA_HOST = "sender_host"
        const val EXTRA_CODE = "pairing_code"
        private const val CHANNEL = "worksync_receiver_service"
        private const val FOREGROUND_ID = 452

        @Volatile var active = false
        @Volatile var state = "Not connected"
        @Volatile var historyVersion = 0L
    }

    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val history by lazy {
        NotificationHistoryStore(this, 300, "receiver_notification_history", "worksynclocal_receiver_history")
    }
    @Volatile private var stopRequested = false
    @Volatile private var socket: Socket? = null
    @Volatile private var worker: Thread? = null
    private var notificationId = 1000

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            stopRequested = true
            runCatching { socket?.close() }
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_CONNECT || worker?.isAlive == true) return START_NOT_STICKY

        val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
        val code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        if (!Wire.validCode(code)) {
            state = "Enter the current six-digit sender code."
            return START_NOT_STICKY
        }
        stopRequested = false
        active = true
        state = "Connecting…"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Receiver connection", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(FOREGROUND_ID, notice(state))
        Diagnostics.add("Receiver: starting persistent connection to $host:${Bridge.PORT}.")
        worker = Thread({ connectLoop(host, code) }, "worksync-receiver-service").also { it.start() }
        return START_NOT_STICKY
    }

    private fun connectLoop(host: String, code: String) {
        var backoffMs = 1000L
        while (!stopRequested) {
            var stage = "Wi-Fi"
            try {
                val link = Wifi.link(this) ?: throw SocketException("Wi-Fi unavailable")
                val address = Wifi.parseHost(host)
                val current = link.network.socketFactory.createSocket()
                socket = current
                stage = "TCP connection"
                current.connect(InetSocketAddress(address, Bridge.PORT), 6000)
                current.tcpNoDelay = true
                current.soTimeout = 18000
                val input = DataInputStream(current.getInputStream())
                val output = DataOutputStream(current.getOutputStream())
                stage = "Pairing"
                val session = Wire.client(input, output, code)
                stage = "Notification transfer"
                current.soTimeout = 15000
                updateState("Connected · encrypted")
                Diagnostics.add("Receiver: authenticated encrypted session established.")
                backoffMs = 1000L

                while (!stopRequested && !current.isClosed) {
                    val packet = session.read(input)
                    session.write(output, "ACK")
                    if (packet.isEmpty() || !history.add(packet, deduplicate = true)) continue
                    historyVersion++
                    deliverNotification(packet)
                }
            } catch (e: Exception) {
                if (stopRequested) break
                if (e is Wire.PairingRejected || e is Wire.VersionMismatch) {
                    state = if (e is Wire.PairingRejected) "Pairing failed. Check the sender's current code." else "Sender app version is incompatible."
                    Diagnostics.add("Receiver: $state")
                    updateNotice(state)
                    return
                }
                val message = Diagnostics.explain(e, stage)
                state = "Reconnecting · $message"
                Diagnostics.add("Receiver: $message; retrying.")
                updateNotice(state)
                SystemClock.sleep(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(30000L)
            } finally {
                runCatching { socket?.close() }
                socket = null
            }
        }
    }

    private fun deliverNotification(payload: String) {
        Diagnostics.add("Receiver: notification received.")
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val item = JSONObject(payload)
        notificationId = if (notificationId >= 1300) 1001 else notificationId + 1
        val body = item.optString("text")
        manager.notify(notificationId, Notification.Builder(this, "mirrors")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("${item.optString("app", "App")} · ${item.optString("title", "Notification")}")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build())
    }

    private fun updateState(value: String) {
        state = value
        updateNotice(value)
    }

    private fun updateNotice(value: String) {
        if (active) manager.notify(FOREGROUND_ID, notice(value))
    }

    private fun notice(message: String): Notification {
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val disconnect = PendingIntent.getService(this, 3,
            Intent(this, ReceiverService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("WorkSync receiver is active")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "Disconnect", disconnect).build())
            .build()
    }

    override fun onDestroy() {
        stopRequested = true
        runCatching { socket?.close() }
        worker?.interrupt()
        worker = null
        active = false
        state = "Disconnected"
        Diagnostics.add("Receiver disconnected locally.")
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
