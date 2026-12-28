package com.worksynclocal

import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WireTest {
    @Test fun authenticatedSessionAndFrames() {
        val key = Wire.key(Wire.newToken())
        val listener = ServerSocket(0)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val task = pool.submit {
                listener.accept().use { socket ->
                    socket.soTimeout = 3000
                    val out = DataOutputStream(socket.getOutputStream())
                    val session = Wire.server(DataInputStream(socket.getInputStream()), out, key)
                    session.write(out, "hello")
                    session.write(out, "")
                }
            }
            Socket("127.0.0.1", listener.localPort).use { socket ->
                socket.soTimeout = 3000
                val input = DataInputStream(socket.getInputStream())
                val session = Wire.client(input, DataOutputStream(socket.getOutputStream()), key)
                assertEquals("hello", session.read(input))
                assertEquals("", session.read(input))
            }
            task.get(4, TimeUnit.SECONDS)
        } finally { listener.close(); pool.shutdownNow() }
    }
    @Test fun modifiedCiphertextRejected() {
        val key = Wire.key(Wire.newToken())
        val bytes = ByteArrayOutputStream()
        Wire.Session(key).write(DataOutputStream(bytes), "test")
        val data = bytes.toByteArray()
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        try {
            Wire.Session(key).read(DataInputStream(ByteArrayInputStream(data)))
            fail("Modified ciphertext accepted")
        } catch (_: javax.crypto.AEADBadTagException) {}
    }
    @Test fun invalidPairingKeyRejected() {
        try { Wire.key("invalid"); fail("Accepted short key") } catch (_: IllegalArgumentException) {}
    }
}
