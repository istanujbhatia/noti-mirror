package com.worksynclocal

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** One active authenticated receiver; no offline queue. */
class Bridge(private val address: Inet4Address, private val key: ByteArray,
             private val status: (String) -> Unit) {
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
    fun start() {
        Thread({
            while (!server.isClosed) {
                try {
                    status("Waiting for receiver at ${address.hostAddress}")
                    val socket = server.accept()
                    client = socket
                    socket.use {
                        if (server.isClosed) return@use
                        socket.soTimeout = 5000
                        require(socket.inetAddress.isSiteLocalAddress)
                        socket.tcpNoDelay = true
                        val input = DataInputStream(socket.getInputStream())
                        val out = DataOutputStream(socket.getOutputStream())
                        val session = Wire.server(input, out, key)
                        val messages = ArrayBlockingQueue<String>(100)
                        queue = messages
                        status("Receiver connected")
                        while (!server.isClosed && !socket.isClosed) {
                            session.write(out, messages.poll(5, TimeUnit.SECONDS) ?: "")
                        }
                    }
                } catch (_: Exception) {
                    // Never log payloads, keys or remote errors.
                } finally {
                    queue = null
                    client = null
                }
            }
        }, "worksync-server").start()
    }
    fun offer(payload: String) { queue?.offer(payload) }
    fun stop() {
        queue = null
        runCatching { server.close() }
        runCatching { client?.close() }
    }
}
