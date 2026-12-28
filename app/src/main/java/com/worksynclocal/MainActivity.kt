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
    private lateinit var receiverCode: TextView
    private lateinit var diagnostics: TextView
    private lateinit var scroll: ScrollView
    private lateinit var senderApprove: Button
    private lateinit var senderReject: Button
    private lateinit var receiverApprove: Button
    private lateinit var receiverReject: Button
    private var displayedSender: Approval? = null
    private var displayedReceiver: Approval? = null
    private lateinit var receiverState: TextView
    private lateinit var history: TextView
    private var notificationId = 1000
    private class Connection(val socket: Socket) {
        val running = AtomicBoolean(true)
        @Volatile var pending: Approval? = null
    }
    private var connection: Connection? = null
    private val refresh = object : Runnable {
        override fun run() {
            wifi.text = "Wi-Fi address: ${Wifi.link(this@MainActivity)?.address?.hostAddress ?: "Not connected to private Wi-Fi"}"
            senderState.text = SenderService.state
            val sending = Bridge.active?.pending?.takeUnless { it.isDecided }
            displayedSender = sending
            tokenView.text = sending?.let { "Pairing code: ${it.code}" } ?: "No active pairing request."
            senderApprove.isEnabled = sending != null
            senderReject.isEnabled = sending != null
            val receiving = connection?.pending?.takeUnless { it.isDecided }
            displayedReceiver = receiving
            receiverCode.text = receiving?.let { "Pairing code: ${it.code}" } ?: "Connect to generate a six-digit code."
            receiverApprove.isEnabled = receiving != null
            receiverReject.isEnabled = receiving != null
            diagnostics.text = Diagnostics.text()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs.edit().remove("token").apply()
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
    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply { text = label; isAllCaps = false; setOnClickListener { action() }; root.addView(this) }
    private fun render() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(20), dp(22), dp(32)); setBackgroundColor(Color.rgb(245,248,251)) }
        root.addView(text("WorkSync Local", 30f, Color.rgb(12,79,128)).apply { setTypeface(null, Typeface.BOLD) })
        root.addView(text("Private Wi-Fi notification bridge. No cloud or account."))
        wifi = text(""); root.addView(wifi)
        button("View connection diagnostics") { scroll.post { scroll.smoothScrollTo(0, diagnostics.top) } }
        heading("Work phone · Sender")
        root.addView(text("Only share notifications you're authorized to transfer. Sharing stays visible in Android while the sender is running."))
        senderState = text(SenderService.state); root.addView(senderState)
        tokenView = text("No active pairing request.", 22f, Color.rgb(12,79,128)); root.addView(tokenView)
        senderApprove = button("Codes match — approve sender") {
            displayedSender?.decide(true)
            displayedSender = null
            senderApprove.isEnabled = false
            senderReject.isEnabled = false
        }.apply { isEnabled = false }
        senderReject = button("Reject pairing") { displayedSender?.decide(false) }.apply { isEnabled = false }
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
        button("Send test notification") {
            val payload = JSONObject().put("app", "WorkSync").put("title", "Connection test")
                .put("text", "The Wi-Fi bridge is working.").put("time", System.currentTimeMillis()).toString()
            if (Bridge.active?.offer(payload) == true) {
                Diagnostics.add("Sender: test notification queued.")
                Toast.makeText(this, "Test queued", Toast.LENGTH_SHORT).show()
            } else {
                Diagnostics.add("Sender: test not sent (no verified receiver or queue full).")
                Toast.makeText(this, "No verified receiver or queue full", Toast.LENGTH_SHORT).show()
            }
        }
        button("Stop sender") { stopService(Intent(this, SenderService::class.java)) }
        heading("Personal phone · Receiver")
        root.addView(text("Enter the work phone's Wi-Fi address, then Connect. Compare the six digits on both phones and approve on both. Keep this screen open."))
        host = EditText(this).apply { hint = "192.168.1.20"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setSingleLine(true); setText(prefs.getString("host", "")) }
        root.addView(host)
        receiverState = text("Not connected"); root.addView(receiverState)
        button("Connect receiver") { connect() }
        receiverCode = text("Connect to generate a six-digit code.", 22f, Color.rgb(12,79,128)); root.addView(receiverCode)
        receiverApprove = button("Codes match — approve receiver") {
            displayedReceiver?.decide(true)
            displayedReceiver = null
            receiverApprove.isEnabled = false
            receiverReject.isEnabled = false
        }.apply { isEnabled = false }
        receiverReject = button("Reject pairing") { displayedReceiver?.decide(false) }.apply { isEnabled = false }
        button("Disconnect receiver") { disconnect("Disconnected") }
        heading("Connection diagnostics")
        root.addView(text("Wi-Fi, socket and pairing events. No codes or notification content are recorded."))
        button("Copy diagnostics") {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("WorkSync diagnostics", Diagnostics.text()))
            Toast.makeText(this, "Diagnostics copied", Toast.LENGTH_SHORT).show()
        }
        button("Clear diagnostics") { Diagnostics.clear(); diagnostics.text = Diagnostics.text() }
        diagnostics = text(Diagnostics.text(), 13f).apply { typeface = Typeface.MONOSPACE }
        root.addView(diagnostics)
        heading("Received notifications")
        root.addView(text("Up to 50 recent entries during this app session. Content is not saved to disk."))
        button("Clear history") { entries.clear(); history.text = "Nothing received yet."; for (id in 1001..notificationId) manager.cancel(id) }
        history = text("Nothing received yet."); root.addView(history)
        scroll = ScrollView(this).apply { addView(root) }; setContentView(scroll)
    }
    private val entries = ArrayDeque<String>()
    private fun permission(): Boolean =
        Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestStartSender() {
        if (connection != null) { Toast.makeText(this, "Disconnect receiver first", Toast.LENGTH_SHORT).show(); return }
        if (Bridge.active != null) return
        if (Wifi.link(this) == null) { Diagnostics.add("Sender: no private Wi-Fi IPv4 address."); Toast.makeText(this, "Connect to private Wi-Fi first", Toast.LENGTH_LONG).show(); return }
        if (!manager.isNotificationListenerAccessGranted(ComponentName(this, WorkNotificationListener::class.java))) {
            Diagnostics.add("Sender: notification access not granted."); Toast.makeText(this, "Enable WorkSync notification access first", Toast.LENGTH_LONG).show(); return
        }
        if (!permission()) {
            Diagnostics.add("Sender: notification permission required.")
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 31)
            Toast.makeText(this, "Allow notifications, then tap Start again", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Start local notification sharing?")
            .setMessage("Approve only after comparing the matching six-digit codes in person. WorkSync remains visible while sharing. Only mirror data you have permission to share.")
            .setNegativeButton("Cancel", null).setPositiveButton("Start") { _, _ ->
                try { startForegroundService(Intent(this, SenderService::class.java)) } catch (e: Exception) { Diagnostics.add(Diagnostics.explain(e, "Start sender")) }
            }.show()
    }
    private fun connect() {
        if (Bridge.active != null) { receiverState.text = "Stop sender before connecting as receiver."; Diagnostics.add("Receiver: stop local sender first."); return }
        if (connection != null) return
        val link = Wifi.link(this) ?: run { receiverState.text = "Connect to private Wi-Fi first."; Diagnostics.add("Receiver: no private Wi-Fi IPv4 address."); return }
        val address = try { Wifi.parseHost(host.text.toString().trim()) } catch (_: Exception) {
            receiverState.text = "Enter a private IPv4 address."; Diagnostics.add("Receiver: invalid private IPv4 address."); return
        }
        if (address == link.address) {
            receiverState.text = "This is your own IP. Enter the other phone's address."
            Diagnostics.add("Receiver: local address entered instead of sender address.")
            return
        }
        if (!permission() && Build.VERSION.SDK_INT >= 33) {
            Diagnostics.add("Receiver: notification permission required.")
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 32)
            receiverState.text = "Allow notification alerts, then tap Connect again."
            return
        }
        prefs.edit().putString("host", address.hostAddress).apply()
        val socket = try { link.network.socketFactory.createSocket() } catch (_: Exception) {
            receiverState.text = "Wi-Fi socket unavailable."; Diagnostics.add("Receiver: Wi-Fi socket unavailable."); return
        }
        val current = Connection(socket)
        connection = current
        receiverState.text = "Connecting…"
        Diagnostics.add("Receiver: connecting from ${link.address.hostAddress} to ${address.hostAddress}:${Bridge.PORT}")
        Thread({
            var stage = "TCP connection"
            try {
                socket.connect(InetSocketAddress(address, Bridge.PORT), 6000)
                Diagnostics.add("Receiver: TCP connected.")
                stage = "Pairing"
                socket.soTimeout = 8000
                val input = DataInputStream(socket.getInputStream())
                val out = DataOutputStream(socket.getOutputStream())
                val session = Wire.client(input, out) { code ->
                    if (!current.running.get()) false else {
                        socket.soTimeout = 70000
                        val approval = Approval(code)
                        current.pending = approval
                        Diagnostics.add("Receiver: compare six digits on both phones, then approve on both.")
                        runOnUiThread { if (connection === current) receiverState.text = "Waiting for code confirmation" }
                        try { approval.await() } finally { current.pending = null }
                    }
                }
                stage = "Notification transfer"
                socket.soTimeout = 15000
                Diagnostics.add("Receiver: pairing verified; encrypted session established.")
                runOnUiThread { if (connection === current) receiverState.text = "Connected · encrypted session" }
                while (current.running.get()) {
                    val packet = session.read(input)
                    if (packet.isEmpty()) continue
                    val item = JSONObject(packet)
                    Diagnostics.add("Receiver: encrypted notification received.")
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
            } catch (e: Exception) {
                if (current.running.get()) {
                    val message = Diagnostics.explain(e, stage)
                    Diagnostics.add("Receiver: $message")
                    runOnUiThread { if (connection === current) receiverState.text = message }
                }
            } finally {
                current.pending?.decide(false)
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
        previous?.pending?.decide(false)
        if (previous != null) Diagnostics.add("Receiver disconnected locally.")
        runCatching { previous?.socket?.close() }
        receiverState.text = message
    }
    override fun onStart() { super.onStart(); handler.post(refresh) }
    override fun onStop() {
        handler.removeCallbacks(refresh)
        disconnect("Receiver paused. Tap Connect to resume.")
        super.onStop()
    }
}
