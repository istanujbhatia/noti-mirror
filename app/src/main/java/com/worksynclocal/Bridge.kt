package com.worksynclocal

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

class Bridge(private val address: Inet4Address, private val status: (String) -> Unit) {
    companion object {
        const val PORT = 45872
        @Volatile var active: Bridge? = null
    }
    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(address, PORT), 4)
    }
    @Volatile private var client: Socket? = null
    @Volatile private var queue: ArrayBlockingQueue<String>? = null
    @Volatile var pending: Approval? = null
        private set

    fun start() {
        Diagnostics.add("Sender listening on ${address.hostAddress}:$PORT")
        Thread({
            while (!server.isClosed) {
                var stage = "Accept connection"
                try {
                    status("Waiting for receiver at ${address.hostAddress}:$PORT")
                    val socket = server.accept()
                    client = socket
                    socket.use {
                        if (server.isClosed) return@use
                        socket.soTimeout = 8000
                        require(socket.inetAddress.isSiteLocalAddress)
                        socket.tcpNoDelay = true
                        Diagnostics.add("TCP connection accepted from ${socket.inetAddress.hostAddress}")
                        stage = "Pairing"
                        val input = DataInputStream(socket.getInputStream())
                        val out = DataOutputStream(socket.getOutputStream())
                        val session = Wire.server(input, out) { code ->
                            socket.soTimeout = 70000
                            val approval = Approval(code)
                            pending = approval
                            Diagnostics.add("Pairing requested. Compare six digits on both phones and approve.")
                            status("Pairing requested — open WorkSync to approve")
                            try { approval.await() } finally { pending = null }
                        }
                        stage = "Notification transfer"
                        val messages = ArrayBlockingQueue<String>(100)
                        queue = messages
                        Diagnostics.add("Pairing verified; encrypted connection established.")
                        status("Receiver connected")
                        while (!server.isClosed && !socket.isClosed) {
                            session.write(out, messages.poll(3, TimeUnit.SECONDS) ?: "")
                        }
                    }
                } catch (e: Exception) {
                    if (!server.isClosed) Diagnostics.add("Sender: " + Diagnostics.explain(e, stage))
                } finally {
                    pending?.decide(false)
                    pending = null
                    queue = null
                    client = null
                }
            }
        }, "worksync-server").start()
    }
    fun offer(payload: String): Boolean {
        val current = queue ?: return false
        val added = current.offer(payload)
        if (!added) Diagnostics.add("Notification skipped because transfer queue is full.")
        return added
    }
    fun stop() {
        pending?.decide(false)
        queue = null
        runCatching { server.close() }
        runCatching { client?.close() }
    }
}
