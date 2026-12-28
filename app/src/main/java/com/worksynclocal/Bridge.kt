package com.worksynclocal

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Independent encrypted sessions, each with its own bounded outgoing queue. */
class Bridge(
    val address: Inet4Address,
    port: Int = PORT,
    private val status: (String) -> Unit,
    private val savedNotificationSnapshot: () -> List<String> = { emptyList() }
) {
    companion object {
        const val PORT = 45872
        const val MAX_RECEIVERS = 8
        @Volatile var active: Bridge? = null
    }
    val code: String = Wire.newCode()
    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(address, port), 12)
    }
    val listeningPort: Int get() = server.localPort
    data class Receiver(val id: String, val ip: String, val since: Long)
    private class Client(val info: Receiver, val socket: Socket) {
        val queue = ArrayBlockingQueue<String>(100)
    }
    private val clients = ConcurrentHashMap<String, Client>()
    private val pending = ConcurrentHashMap.newKeySet<Socket>()
    private var sendSavedHistory = false
    private val slots = Semaphore(MAX_RECEIVERS)
    private val attempts = ArrayDeque<Long>()
    private val pool = Executors.newFixedThreadPool(MAX_RECEIVERS)
    private val timer = Executors.newSingleThreadScheduledExecutor()
    fun receivers(): List<Receiver> = clients.values.map { it.info }.sortedBy { it.since }

    // Global budget protects the shared six-digit password against distributed online guessing.
    @Synchronized private fun allowAttempt(): Boolean {
        val now = System.nanoTime() / 1_000_000L
        while (attempts.isNotEmpty() && now - attempts.first() >= 60000) attempts.removeFirst()
        if (attempts.size >= 12) return false
        attempts.addLast(now)
        return true
    }
    @Synchronized private fun updateStatus() {
        if (!server.isClosed) status(if (clients.isEmpty()) "Ready to pair" else "${clients.size} connected")
    }
    fun start() {
        Diagnostics.add("Sender listening on ${address.hostAddress}:$listeningPort")
        updateStatus()
        Thread({
            while (!server.isClosed) {
                try {
                    val socket = server.accept()
                    if (!(socket.inetAddress.isSiteLocalAddress || (address.isLoopbackAddress && socket.inetAddress.isLoopbackAddress)) || !slots.tryAcquire()) {
                        runCatching { socket.close() }
                        Diagnostics.add("Sender: connection refused (limit or non-local address).")
                        continue
                    }
                    if (!allowAttempt()) {
                        slots.release()
                        runCatching { socket.close() }
                        Diagnostics.add("Sender: pairing temporarily limited; wait one minute.")
                        continue
                    }
                    pending.add(socket)
                    try { pool.execute { handle(socket) } }
                    catch (e: Exception) { pending.remove(socket); slots.release(); runCatching { socket.close() } }
                } catch (e: Exception) {
                    if (!server.isClosed) Diagnostics.add("Sender: " + Diagnostics.explain(e, "Accept connection"))
                }
            }
        }, "worksync-accept").start()
    }
    private fun handle(socket: Socket) {
        val id = UUID.randomUUID().toString()
        var stage = "Pairing"
        var timeout: java.util.concurrent.ScheduledFuture<*>? = null
        try {
            socket.use {
                if (server.isClosed) return
                socket.soTimeout = 15000
                socket.tcpNoDelay = true
                timeout = timer.schedule({ runCatching { socket.close() } }, 25, TimeUnit.SECONDS)
                val input = DataInputStream(socket.getInputStream())
                val out = DataOutputStream(socket.getOutputStream())
                val session = Wire.server(input, out, code)
                timeout?.cancel(false)
                socket.soTimeout = 10000
                val client = Client(Receiver(id, socket.inetAddress.hostAddress ?: "Unknown", System.currentTimeMillis()), socket)
                // Register only after proof of the six-digit code. Track pending until registration is done.
                synchronized(this) {
                    val initialNotifications = if (sendSavedHistory) {
                        runCatching { savedNotificationSnapshot() }.getOrDefault(emptyList())
                    } else emptyList()
                    clients[id] = client
                    initialNotifications.forEach { client.queue.offer(it) }
                }
                pending.remove(socket)
                if (server.isClosed) return
                stage = "Notification transfer"
                Diagnostics.add("Sender: authenticated receiver connected from ${client.info.ip}.")
                updateStatus()
                while (!server.isClosed && !socket.isClosed) {
                    session.write(out, client.queue.poll(3, TimeUnit.SECONDS) ?: "")
                    require(session.read(input) == "ACK") { "Unexpected acknowledgement" }
                }
            }
        } catch (e: Exception) {
            if (!server.isClosed) Diagnostics.add("Sender: " + Diagnostics.explain(e, stage))
        } finally {
            timeout?.cancel(false)
            pending.remove(socket)
            val removed = clients.remove(id)
            slots.release()
            if (removed != null) Diagnostics.add("Sender: receiver disconnected (${removed.info.ip}).")
            updateStatus()
        }
    }
    fun disconnect(id: String) { clients[id]?.let { runCatching { it.socket.close() } } }
    @Synchronized fun setSendSavedHistory(enabled: Boolean) { sendSavedHistory = enabled }
    @Synchronized fun offerNotification(payload: String, afterOffer: (() -> Unit)? = null): Boolean {
        val delivered = offerToClients(payload)
        afterOffer?.invoke()
        return delivered
    }
    @Synchronized fun offer(payload: String): Boolean = offerToClients(payload)
    private fun offerToClients(payload: String): Boolean {
        var delivered = false
        clients.values.forEach {
            if (it.queue.offer(payload)) delivered = true
            else Diagnostics.add("Sender: a slow receiver's notification queue is full.")
        }
        return delivered
    }
    fun stop() {
        runCatching { server.close() }
        pending.forEach { runCatching { it.close() } }
        clients.values.forEach { runCatching { it.socket.close() } }
        pool.shutdownNow()
        timer.shutdownNow()
    }
}
