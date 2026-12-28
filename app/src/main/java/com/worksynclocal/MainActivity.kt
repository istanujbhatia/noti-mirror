package com.worksynclocal

import android.Manifest
import android.app.*
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.WindowManager
import android.widget.*
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("worksync", MODE_PRIVATE) }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var wifi: TextView
    private lateinit var senderState: TextView
    private lateinit var tokenView: TextView
    private lateinit var host: EditText
    private lateinit var receiverKey: EditText
    private lateinit var receiverState: TextView
    private lateinit var history: TextView
    private var notificationId = 1000
    private class Connection(val socket: Socket) { val running = AtomicBoolean(true) }
    private var connection: Connection? = null
    private val refresh = object : Runnable {
        override fun run() {
            wifi.text = "Wi-Fi address: ${Wifi.link(this@MainActivity)?.address?.hostAddress ?: "Not connected to private Wi-Fi"}"
            senderState.text = SenderService.state
            handler.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 35) window.decorView.setOnApplyWindowInsetsListener { view, inset ->
            val bars = inset.getInsets(android.view.WindowInsets.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            inset
        }
        manager.createNotificationChannel(NotificationChannel("mirrors", "Work notifications", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
        render()
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun text(value: String, size: Float = 15f, color: Int = Color.rgb(39,54,67)): TextView =
        TextView(this).apply { text = value; textSize = size; setTextColor(color); setPadding(0, dp(5), 0, dp(5)) }
    private fun heading(value: String) {
        root.addView(text(value, 20f).apply { setTypeface(null, Typeface.BOLD); setPadding(0, dp(22), 0, dp(6)) })
    }
    private fun button(label: String, action: () -> Unit) {
        root.addView(Button(this).apply { text = label; isAllCaps = false; setOnClickListener { action() } })
    }
    private fun render() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(20), dp(22), dp(32)); setBackgroundColor(Color.rgb(245,248,251)) }
        root.addView(text("WorkSync Local", 30f, Color.rgb(12,79,128)).apply { setTypeface(null, Typeface.BOLD) })
        root.addView(text("Private Wi-Fi notification bridge. No cloud or account."))
        wifi = text(""); root.addView(wifi)
        heading("Work phone · Sender")
        root.addView(text("Only share notifications you're authorized to transfer. Sharing stays visible in Android while the sender is running."))
        senderState = text(SenderService.state); root.addView(senderState)
        tokenView = text("Pairing key is hidden."); root.addView(tokenView)
        button("Create / show pairing key") {
            if (Bridge.active != null) { senderState.text = "Stop sharing before displaying the key."; return@button }
            val key = prefs.getString("token", null) ?: Wire.newToken().also { prefs.edit().putString("token", it).apply() }
            tokenView.text = key
        }
        button("Hide pairing key") { tokenView.text = "Pairing key is hidden." }
        button("Reset pairing key") {
            if (Bridge.active != null) { Toast.makeText(this, "Stop sender first", Toast.LENGTH_SHORT).show(); return@button }
            AlertDialog.Builder(this).setTitle("Replace pairing key?")
                .setMessage("The old key will no longer connect.").setNegativeButton("Cancel", null)
                .setPositiveButton("Replace") { _, _ ->
                    val key = Wire.newToken()
                    prefs.edit().putString("token", key).apply()
                    tokenView.text = key
                }.show()
        }
        val includeText = CheckBox(this).apply {
            text = "Include notification titles and text (may contain private data)"
            isChecked = prefs.getBoolean("includeText", false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("includeText", checked).apply()
            }
        }
        root.addView(includeText)
        button("Enable notification access") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        button("Start Wi-Fi sender") { requestStartSender() }
        button("Stop sender") { stopService(Intent(this, SenderService::class.java)); tokenView.text = "Pairing key is hidden." }
        heading("Personal phone · Receiver")
        root.addView(text("Enter the work phone's Wi-Fi address and its full pairing key. Keep this screen open while receiving."))
        host = EditText(this).apply { hint = "192.168.1.20"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setSingleLine(true); setText(prefs.getString("host", "")) }
        root.addView(host)
        receiverKey = EditText(this).apply {
            isSaveEnabled = false; hint = "Pairing key"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        root.addView(receiverKey)
        receiverState = text("Not connected"); root.addView(receiverState)
        button("Connect receiver") { connect() }
        button("Disconnect receiver") { disconnect("Disconnected") }
        heading("Received notifications")
        root.addView(text("Up to 50 recent entries during this app session. Content is not saved to disk."))
        button("Clear history") { entries.clear(); history.text = "Nothing received yet."; for (id in 1001..notificationId) manager.cancel(id) }
        history = text("Nothing received yet."); root.addView(history)
        setContentView(ScrollView(this).apply { addView(root) })
    }
    private val entries = ArrayDeque<String>()
    private fun permission(): Boolean =
        Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestStartSender() {
        if (connection != null) { Toast.makeText(this, "Disconnect receiver first", Toast.LENGTH_SHORT).show(); return }
        if (Bridge.active != null) return
        if (Wifi.link(this) == null) { Toast.makeText(this, "Connect to private Wi-Fi first", Toast.LENGTH_LONG).show(); return }
        if (prefs.getString("token", null) == null) { Toast.makeText(this, "Create a pairing key first", Toast.LENGTH_SHORT).show(); return }
        if (!manager.isNotificationListenerAccessGranted(ComponentName(this, WorkNotificationListener::class.java))) {
            Toast.makeText(this, "Enable WorkSync notification access first", Toast.LENGTH_LONG).show(); return
        }
        if (!permission()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 31)
            Toast.makeText(this, "Allow notifications, then tap Start again", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Start local notification sharing?")
            .setMessage("Only a receiver with your pairing key can connect. WorkSync will remain visible while sharing. Only mirror data you have permission to share.")
            .setNegativeButton("Cancel", null).setPositiveButton("Start") { _, _ ->
                tokenView.text = "Pairing key is hidden."
                startForegroundService(Intent(this, SenderService::class.java))
            }.show()
    }
    private fun connect() {
        if (Bridge.active != null) { receiverState.text = "Stop sender before connecting as receiver."; return }
        if (connection != null) return
        val link = Wifi.link(this) ?: run { receiverState.text = "Connect to private Wi-Fi first."; return }
        val address = try { Wifi.parseHost(host.text.toString().trim()) } catch (_: Exception) {
            receiverState.text = "Enter a private IPv4 address."; return
        }
        val key = try { Wire.key(receiverKey.text.toString().trim()) } catch (_: Exception) {
            receiverState.text = "Enter the complete pairing key."; return
        }
        if (!permission() && Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 32)
            receiverState.text = "Allow notification alerts, then tap Connect again."
            return
        }
        prefs.edit().putString("host", address.hostAddress).apply()
        val socket = try { link.network.socketFactory.createSocket() } catch (_: Exception) {
            receiverState.text = "Wi-Fi socket unavailable."; return
        }
        val current = Connection(socket)
        connection = current
        receiverState.text = "Connecting…"
        Thread({
            try {
                socket.connect(InetSocketAddress(address, Bridge.PORT), 6000)
                socket.soTimeout = 15000
                val input = DataInputStream(socket.getInputStream())
                val out = DataOutputStream(socket.getOutputStream())
                val session = Wire.client(input, out, key)
                runOnUiThread { if (connection === current) receiverState.text = "Connected · encrypted session" }
                while (current.running.get()) {
                    val packet = session.read(input)
                    if (packet.isEmpty()) continue
                    val item = JSONObject(packet)
                    val app = item.optString("app", "App")
                    val title = item.optString("title", "Notification")
                    val body = item.optString("text")
                    val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.optLong("time", System.currentTimeMillis())))
                    runOnUiThread {
                        if (connection === current) {
                            entries.addFirst("$app · $date\n$title\n$body")
                            while (entries.size > 50) entries.removeLast()
                            history.text = entries.joinToString("\n\n")
                            if (permission()) manager.notify(++notificationId,
                                Notification.Builder(this, "mirrors")
                                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                                    .setContentTitle("$app · $title").setContentText(body)
                                    .setStyle(Notification.BigTextStyle().bigText(body))
                                    .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build())
                        }
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { if (connection === current) receiverState.text = "Disconnected. Check Wi-Fi, key and sender." }
            } finally {
                current.running.set(false)
                runCatching { socket.close() }
                runOnUiThread { if (connection === current) connection = null }
            }
        }, "worksync-receiver").start()
    }
    private fun disconnect(message: String) {
        val previous = connection
        connection = null
        previous?.running?.set(false)
        runCatching { previous?.socket?.close() }
        receiverState.text = message
    }
    override fun onStart() { super.onStart(); handler.post(refresh) }
    override fun onStop() {
        handler.removeCallbacks(refresh)
        disconnect("Receiver paused. Tap Connect to resume.")
        tokenView.text = "Pairing key is hidden."
        receiverKey.text.clear()
        super.onStop()
    }
}
