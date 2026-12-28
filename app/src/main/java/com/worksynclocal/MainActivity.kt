package com.worksynclocal

import android.Manifest
import android.app.*
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import org.json.JSONObject

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("worksync", MODE_PRIVATE) }
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val handler = Handler(Looper.getMainLooper())
    private val ink = Color.rgb(21, 39, 53)
    private val muted = Color.rgb(86, 104, 116)
    private val accent = Color.rgb(0, 105, 111)
    private val canvas = Color.rgb(237, 244, 244)
    private val white = Color.WHITE
    private val border = Color.rgb(215, 227, 228)
    private lateinit var pages: FrameLayout
    private lateinit var tabs: List<Button>
    private lateinit var screens: List<ScrollView>
    private lateinit var senderStatus: TextView
    private lateinit var senderAddress: TextView
    private lateinit var senderCode: TextView
    private lateinit var accessStatus: TextView
    private lateinit var receiverList: LinearLayout
    private lateinit var receiverCount: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var testButton: Button
    private lateinit var host: EditText
    private lateinit var pin: EditText
    private lateinit var connectButton: Button
    private lateinit var disconnectButton: Button
    private lateinit var receiverStatus: TextView
    private lateinit var history: LinearLayout
    private lateinit var historyCount: TextView
    private lateinit var savedHistory: LinearLayout
    private lateinit var savedHistoryCount: TextView
    private lateinit var diagnostics: TextView
    private lateinit var diagNetwork: TextView
    private val savedHistoryStore by lazy { NotificationHistoryStore(this) }
    private val receivedHistoryStore by lazy {
        NotificationHistoryStore(this, 300, "receiver_notification_history", "worksynclocal_receiver_history")
    }
    private var lastReceivers: List<Bridge.Receiver>? = null
    private var lastSenderHistoryVersion = -1L
    private var lastReceiverHistoryVersion = -1L
    private var lastReceiverServiceState = ""
    private var currentTab = 0
    private data class Entry(val app: String, val title: String, val body: String, val time: Long)
    private val entries = ArrayDeque<Entry>()
    private val refresh = object : Runnable {
        override fun run() {
            val active = Bridge.active
            val link = Wifi.link(this@MainActivity)
            val ip = link?.address?.hostAddress ?: "Wi-Fi not connected"
            senderAddress.text = active?.address?.hostAddress ?: ip
            senderCode.text = active?.code?.chunked(3)?.joinToString(" ") ?: "— — —   — — —"
            senderStatus.text = SenderService.state
            if (ReceiverService.state != lastReceiverServiceState) {
                lastReceiverServiceState = ReceiverService.state
                receiverStatus.text = lastReceiverServiceState
            }
            accessStatus.text = if (hasListener()) "Notification access granted" else "Notification access required"
            accessStatus.setTextColor(if (hasListener()) accent else muted)
            enabled(startButton, active == null && !ReceiverService.active)
            enabled(stopButton, active != null)
            val list = active?.receivers() ?: emptyList()
            enabled(testButton, list.isNotEmpty())
            if (list != lastReceivers) { lastReceivers = list; renderReceivers(list) }
            enabled(connectButton, !ReceiverService.active && active == null)
            enabled(disconnectButton, ReceiverService.active)
            if (lastSenderHistoryVersion != WorkNotificationListener.savedHistoryVersion) {
                lastSenderHistoryVersion = WorkNotificationListener.savedHistoryVersion
                renderSavedHistory(savedHistoryStore.recent())
            }
            if (lastReceiverHistoryVersion != ReceiverService.historyVersion) {
                lastReceiverHistoryVersion = ReceiverService.historyVersion
                loadReceivedHistory()
            }
            diagNetwork.text = "Local Wi-Fi: $ip\nTCP port: ${Bridge.PORT}\nSender: ${SenderService.state}\nReceiver: ${receiverStatus.text}"
            diagnostics.text = Diagnostics.text()
            handler.postDelayed(this, 600)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs.edit().remove("token").apply()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.statusBarColor = canvas
        window.navigationBarColor = canvas
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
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
    private fun shape(fill: Int, radius: Int = 14, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun label(value: String, size: Float = 14f, color: Int = muted, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }
    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun gap(parent: LinearLayout, n: Int = 10) {
        parent.addView(View(this), LinearLayout.LayoutParams(1, dp(n)))
    }
    private fun section(parent: LinearLayout, title: String): LinearLayout {
        val card = vertical().apply {
            background = shape(white, 18, border)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        card.addView(label(title, 17f, ink, true))
        gap(card, 5)
        return card
    }
    private fun action(parent: LinearLayout, value: String, primary: Boolean = true, click: () -> Unit): Button {
        val b = Button(this).apply {
            text = value; isAllCaps = false; textSize = 14f; setTypeface(null, Typeface.BOLD)
            setTextColor(if (primary) white else accent)
            background = shape(if (primary) accent else Color.rgb(233, 246, 245), 12)
            minHeight = dp(46); minimumHeight = dp(46)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener { click() }
        }
        parent.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        return b
    }
    private fun enabled(button: Button, value: Boolean) { button.isEnabled = value; button.alpha = if (value) 1f else 0.45f }
    private fun field(parent: LinearLayout, value: String, hintText: String, numeric: Boolean = false): EditText {
        parent.addView(label(value, 13f, ink, true))
        val f = EditText(this).apply {
            hint = hintText; textSize = 17f; setTextColor(ink); setHintTextColor(muted)
            setSingleLine(true); setPadding(dp(13), dp(12), dp(13), dp(12))
            background = shape(canvas, 10, border)
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (numeric) { filters = arrayOf(InputFilter.LengthFilter(6)); isSaveEnabled = false }
        }
        parent.addView(f, LinearLayout.LayoutParams(-1, -2))
        gap(parent)
        return f
    }
    private fun page(content: LinearLayout) = ScrollView(this).apply {
        isFillViewport = true
        addView(content.apply { setPadding(dp(16), dp(12), dp(16), dp(24)) })
    }
    private fun render() {
        val root = vertical().apply { setBackgroundColor(canvas) }
        val header = vertical().apply { setPadding(dp(20), dp(12), dp(20), dp(8)) }
        header.addView(label("WorkSync", 30f, ink, true))
        header.addView(label("Local Wi-Fi notification sharing", 13f))
        root.addView(header)
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(white, 14, border)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        root.addView(tabBar, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(16); marginEnd = dp(16) })
        tabs = listOf("Sender", "Receiver", "Diagnostics").mapIndexed { index, name ->
            Button(this).apply {
                text = name; textSize = 13f; isAllCaps = false; setTypeface(null, Typeface.BOLD)
                minHeight = dp(42); minimumHeight = dp(42); setPadding(0, dp(7), 0, dp(7))
                setOnClickListener { selectTab(index) }
                tabBar.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        pages = FrameLayout(this)
        root.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        screens = listOf(senderScreen(), receiverScreen(), diagnosticsScreen())
        screens.forEach { pages.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        setContentView(root)
        selectTab(0)
    }
    private fun selectTab(index: Int) {
        currentTab = index
        screens.forEachIndexed { i, screen -> screen.visibility = if (i == index) View.VISIBLE else View.GONE }
        tabs.forEachIndexed { i, b ->
            b.isSelected = i == index
            b.background = shape(if (i == index) accent else white, 10)
            b.setTextColor(if (i == index) white else muted)
        }
    }

    private fun senderScreen(): ScrollView {
        val body = vertical()
        val pairing = section(body, "Pair with this phone")
        senderStatus = label("Sender stopped", 14f, accent, true); pairing.addView(senderStatus)
        pairing.addView(label("Wi-Fi address"))
        senderAddress = label("Checking Wi-Fi…", 28f, ink, true); pairing.addView(senderAddress)
        gap(pairing)
        pairing.addView(label("6-digit connection code"))
        senderCode = label("— — —   — — —", 31f, accent, true).apply {
            typeface = Typeface.MONOSPACE; letterSpacing = 0.04f
        }
        pairing.addView(senderCode)
        pairing.addView(label("Anyone with this address and code on your Wi-Fi can receive your shared alerts. Start again to generate a new code.", 12f))
        val controls = section(body, "Sharing controls")
        accessStatus = label("Checking permission…"); controls.addView(accessStatus)
        action(controls, "Enable notification access", false) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        controls.addView(CheckBox(this).apply {
            text = "Include notification titles and message text"
            setTextColor(ink); isChecked = prefs.getBoolean("includeText", true)
            setPadding(0, dp(7), 0, 0)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("includeText", checked).apply()
                if (!checked) {
                    savedHistoryStore.clear()
                    WorkNotificationListener.savedHistoryVersion++
                }
            }
        })
        val historyCheck = CheckBox(this).apply {
            text = "Save and send the last 200 notifications to new receivers"
            setTextColor(ink); isChecked = prefs.getBoolean("saveAndSendHistory", false)
            setPadding(0, dp(7), 0, 0)
            setOnCheckedChangeListener { button, checked ->
                if (checked) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Save notification history?")
                        .setMessage("WorkSync will keep up to 200 notifications encrypted on this phone. When a receiver pairs, it will send those saved notifications over the encrypted Wi-Fi connection. Live notifications continue to be shared while the sender is running.")
                        .setNegativeButton("Cancel") { _, _ -> button.isChecked = false }
                        .setPositiveButton("Allow") { _, _ ->
                            prefs.edit().putBoolean("saveAndSendHistory", true).apply()
                            Bridge.active?.setSendSavedHistory(true)
                        }
                        .setCancelable(false)
                        .show()
                } else {
                    prefs.edit().putBoolean("saveAndSendHistory", false).apply()
                    savedHistoryStore.clear()
                    WorkNotificationListener.savedHistoryVersion++
                    Bridge.active?.setSendSavedHistory(false)
                }
            }
        }
        controls.addView(historyCheck)
        controls.addView(label("Saved history is encrypted on this phone. Turn the option off to delete it. New notifications are shared live while the sender is running.", 12f))
        controls.addView(label("Only share notifications you are authorized to transfer.", 12f))
        startButton = action(controls, "Start sender") { requestStartSender() }
        testButton = action(controls, "Send test notification", false) {
            val item = JSONObject().put("app", "WorkSync").put("title", "Connection test")
                .put("text", "Your Wi-Fi notification bridge is working.").put("time", System.currentTimeMillis())
            val queued = Bridge.active?.offer(item.toString()) == true
            Diagnostics.add(if (queued) "Sender: test broadcast queued." else "Sender: no available receiver.")
            Toast.makeText(this, if (queued) "Test sent to receiver queues" else "No connected receiver", Toast.LENGTH_SHORT).show()
        }
        stopButton = action(controls, "Stop sender", false) { stopService(Intent(this, SenderService::class.java)) }
        val savedSection = section(body, "Saved notifications")
        savedHistoryCount = label("0 / 200 recent", 14f, muted, true); savedSection.addView(savedHistoryCount)
        action(savedSection, "Clear saved notifications", false) {
            savedHistoryStore.clear()
            WorkNotificationListener.savedHistoryVersion++
            renderSavedHistory(emptyList())
        }
        savedHistory = vertical(); savedSection.addView(savedHistory)
        renderSavedHistory(savedHistoryStore.recent())
        val devices = section(body, "Connected receivers")
        receiverCount = label("0 of ${Bridge.MAX_RECEIVERS}", 14f, muted, true); devices.addView(receiverCount)
        receiverList = vertical(); devices.addView(receiverList)
        renderReceivers(emptyList())
        enabled(testButton, false); enabled(stopButton, false)
        return page(body)
    }
    private fun renderReceivers(list: List<Bridge.Receiver>) {
        receiverCount.text = "${list.size} of ${Bridge.MAX_RECEIVERS} connected"
        receiverList.removeAllViews()
        if (list.isEmpty()) { receiverList.addView(label("Receivers will appear here after pairing.")); return }
        list.forEach { device ->
            val row = vertical().apply { setPadding(0, dp(8), 0, dp(8)) }
            row.addView(label(device.ip, 18f, ink, true))
            row.addView(label("Connected since " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(device.since)), 12f))
            action(row, "Disconnect this receiver", false) { Bridge.active?.disconnect(device.id) }
            receiverList.addView(row)
        }
    }
    private fun entry(payload: String): Entry? = runCatching {
        val obj = JSONObject(payload)
        Entry(obj.optString("app", "App"), obj.optString("title", "Notification"),
            obj.optString("text"), obj.optLong("time", System.currentTimeMillis()))
    }.getOrNull()
    private fun renderSavedHistory(payloads: List<String>) {
        savedHistoryCount.text = "${payloads.size} / 200 saved"
        savedHistory.removeAllViews()
        if (payloads.isEmpty()) {
            savedHistory.addView(label("New notifications are saved here when history sharing is enabled."))
            return
        }
        payloads.asReversed().forEach { payload ->
            val item = entry(payload) ?: return@forEach
            val row = vertical().apply {
                background = shape(canvas, 12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            row.addView(label(item.app + "  ·  " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(item.time)), 12f, accent, true))
            row.addView(label(item.title, 16f, ink, true))
            if (item.body.isNotBlank()) row.addView(label(item.body, 14f, ink))
            savedHistory.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }
    private fun loadReceivedHistory() {
        entries.clear()
        receivedHistoryStore.recent().asReversed().forEach { payload -> entry(payload)?.let(entries::addLast) }
        renderHistory()
    }
    private fun receiverScreen(): ScrollView {
        val body = vertical()
        val pair = section(body, "Connect to sender")
        pair.addView(label("Use the Wi-Fi address and six-digit code displayed on the sender."))
        gap(pair)
        host = field(pair, "Sender address", "192.168.1.20").apply { setText(prefs.getString("host", "")) }
        pin = field(pair, "Pairing code", "6 digits", true)
        receiverStatus = label("Not connected", 14f, accent, true); pair.addView(receiverStatus)
        connectButton = action(pair, "Connect") { connect() }
        disconnectButton = action(pair, "Disconnect", false) { disconnect("Disconnected") }
        enabled(disconnectButton, false)
        val inbox = section(body, "Received notifications")
        historyCount = label("0 / 300", 14f, muted, true); inbox.addView(historyCount)
        action(inbox, "Clear notifications", false) {
            receivedHistoryStore.clear()
            ReceiverService.historyVersion++
            entries.clear(); renderHistory()
            for (id in 1001..1300) manager.cancel(id)
        }
        history = vertical(); inbox.addView(history)
        lastReceiverHistoryVersion = ReceiverService.historyVersion
        loadReceivedHistory()
        return page(body)
    }
    private fun renderHistory() {
        historyCount.text = "${entries.size} / 300 recent"
        history.removeAllViews()
        if (entries.isEmpty()) { history.addView(label("New notifications appear here after connecting.")); return }
        entries.forEach { item ->
            val row = vertical().apply {
                background = shape(canvas, 12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            row.addView(label(item.app + "  ·  " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(item.time)), 12f, accent, true))
            row.addView(label(item.title, 16f, ink, true))
            if (item.body.isNotBlank()) row.addView(label(item.body, 14f, ink))
            history.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }
    private fun diagnosticsScreen(): ScrollView {
        val body = vertical()
        val network = section(body, "Network status")
        diagNetwork = label("Checking network…", 14f, ink); network.addView(diagNetwork)
        val log = section(body, "Connection log")
        action(log, "Copy diagnostics", false) {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("WorkSync diagnostics", Diagnostics.text()))
            Toast.makeText(this, "Diagnostics copied", Toast.LENGTH_SHORT).show()
        }
        action(log, "Clear log", false) { Diagnostics.clear(); diagnostics.text = Diagnostics.text() }
        diagnostics = label(Diagnostics.text(), 13f, ink).apply { typeface = Typeface.MONOSPACE }
        log.addView(diagnostics)
        log.addView(label("Logs include local IP addresses and connection events, not pairing codes or notification contents.", 12f))
        return page(body)
    }

    private fun permission(): Boolean =
        Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    private fun hasListener() =
        manager.isNotificationListenerAccessGranted(ComponentName(this, WorkNotificationListener::class.java))

    private fun requestStartSender() {
        if (ReceiverService.active || Bridge.active != null) return
        if (Wifi.link(this) == null) {
            Diagnostics.add("Sender: no private Wi-Fi IPv4 address.")
            Toast.makeText(this, "Connect to private Wi-Fi first", Toast.LENGTH_LONG).show(); return
        }
        if (!hasListener()) {
            Diagnostics.add("Sender: notification access not granted.")
            Toast.makeText(this, "Enable notification access first", Toast.LENGTH_LONG).show(); return
        }
        if (!permission()) {
            Diagnostics.add("Sender: notification permission required.")
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 31)
            Toast.makeText(this, "Allow notifications, then tap Start again", Toast.LENGTH_LONG).show(); return
        }
        AlertDialog.Builder(this).setTitle("Start sharing?")
            .setMessage("Anyone on this Wi-Fi with the displayed six-digit code and address can connect. Share the code only with authorized receivers.")
            .setNegativeButton("Cancel", null).setPositiveButton("Start") { _, _ ->
                try { startForegroundService(Intent(this, SenderService::class.java)) }
                catch (e: Exception) { Diagnostics.add(Diagnostics.explain(e, "Start sender")) }
            }.show()
    }
    private fun connect() {
        if (Bridge.active != null || ReceiverService.active) return
        val link = Wifi.link(this) ?: run {
            receiverStatus.text = "Connect to private Wi-Fi first."
            Diagnostics.add("Receiver: no private Wi-Fi IPv4 address."); return
        }
        val address = try { Wifi.parseHost(host.text.toString().trim()) } catch (_: Exception) {
            receiverStatus.text = "Enter a valid private IPv4 address."
            Diagnostics.add("Receiver: invalid private IPv4 address."); return
        }
        if (address == link.address) {
            receiverStatus.text = "Use the other phone's IP address."
            Diagnostics.add("Receiver: own address entered."); return
        }
        val code = pin.text.toString()
        if (!Wire.validCode(code)) { receiverStatus.text = "Enter all six digits."; return }
        if (!permission() && Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 32)
            receiverStatus.text = "Allow alerts, then tap Connect again."; return
        }
        prefs.edit().putString("host", address.hostAddress).apply()
        receiverStatus.text = "Connecting…"
        Diagnostics.add("Receiver: connecting from ${link.address.hostAddress} to ${address.hostAddress}:${Bridge.PORT}")
        val intent = Intent(this, ReceiverService::class.java)
            .setAction(ReceiverService.ACTION_CONNECT)
            .putExtra(ReceiverService.EXTRA_HOST, address.hostAddress)
            .putExtra(ReceiverService.EXTRA_CODE, code)
        pin.text.clear()
        try { startForegroundService(intent) }
        catch (e: Exception) {
            receiverStatus.text = Diagnostics.explain(e, "Start receiver")
            Diagnostics.add("Receiver: " + Diagnostics.explain(e, "Start receiver"))
        }
    }
    private fun disconnect(message: String) {
        stopService(Intent(this, ReceiverService::class.java))
        Diagnostics.add("Receiver disconnected locally.")
        receiverStatus.text = message
    }
    override fun onStart() { super.onStart(); handler.post(refresh) }
    override fun onStop() {
        handler.removeCallbacks(refresh)
        pin.text.clear()
        super.onStop()
    }
}
