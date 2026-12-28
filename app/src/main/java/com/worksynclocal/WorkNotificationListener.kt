package com.worksynclocal

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject

class WorkNotificationListener : NotificationListenerService() {
    companion object {
        @Volatile var savedHistoryVersion = 0L
    }

    private val historyStore by lazy { NotificationHistoryStore(this) }

    override fun onListenerConnected() { super.onListenerConnected(); Diagnostics.add("Android notification listener connected.") }
    override fun onListenerDisconnected() { Diagnostics.add("Android notification listener disconnected."); super.onListenerDisconnected() }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val item = payload(sbn) ?: return
        val saveHistory = getSharedPreferences("worksync", MODE_PRIVATE).getBoolean("saveAndSendHistory", false)
        val bridge = Bridge.active
        if (bridge != null) {
            val delivered = bridge.offerNotification(item) { if (saveHistory) saveHistoryItem(item) }
            if (delivered) Diagnostics.add("Sender: notification queued.")
        } else if (saveHistory) {
            saveHistoryItem(item)
        }
    }

    private fun saveHistoryItem(item: String) {
        runCatching { historyStore.add(item) }
            .onSuccess { savedHistoryVersion++ }
            .onFailure { Diagnostics.add("Sender: could not save notification history.") }
    }

    private fun payload(sbn: StatusBarNotification): String? {
        if (sbn.packageName == packageName || sbn.notification.visibility == Notification.VISIBILITY_SECRET) return null
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().take(256)
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().take(1800)
        if (title.isBlank() && body.isBlank()) return null
        val app = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault(sbn.packageName).take(128)
        val includeText = getSharedPreferences("worksync", MODE_PRIVATE).getBoolean("includeText", true)
        return JSONObject().put("app", app)
            .put("title", if (includeText) title else "New notification")
            .put("text", if (includeText) body else "")
            .put("time", sbn.postTime).toString()
    }
}
