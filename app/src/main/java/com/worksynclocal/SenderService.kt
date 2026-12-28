package com.worksynclocal

import android.app.*
import android.content.Intent
import android.os.IBinder

class SenderService : Service() {
    companion object {
        @Volatile var state = "Sender stopped"
        const val CHANNEL = "worksync_service"
    }
    @Volatile private var bridge: Bridge? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private fun notice(message: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, SenderService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("WorkSync sharing is active")
            .setContentText(message).setContentIntent(open).setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        if (bridge != null) return START_NOT_STICKY
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Active sharing", NotificationManager.IMPORTANCE_LOW))
        try {
            startForeground(451, notice("Starting Wi-Fi sender"))
            val link = Wifi.link(this) ?: run { state = "Could not start sender: Wi-Fi has no private IPv4 address"; Diagnostics.add(state); stopSelf(); return START_NOT_STICKY }
            val instance = Bridge(link.address, status = { message ->
                if (bridge != null) { state = message; manager.notify(451, notice(message)) }
            }, savedNotificationSnapshot = NotificationHistoryStore(this)::recent)
            instance.setSendSavedHistory(
                getSharedPreferences("worksync", MODE_PRIVATE).getBoolean("saveAndSendHistory", false)
            )
            bridge = instance
            Bridge.active = instance
            state = "Waiting for receiver"
            instance.start()
        } catch (e: Exception) {
            state = "Could not start sender: " + Diagnostics.explain(e, "Start sender")
            Diagnostics.add(state)
            stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        Bridge.active = null
        Diagnostics.add("Sender stopped.")
        val instance = bridge
        bridge = null
        instance?.stop()
        if (!state.startsWith("Could not")) state = "Sender stopped"
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
