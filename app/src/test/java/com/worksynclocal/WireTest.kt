package com.worksynclocal

import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.security.SecureRandom

class WireTest {
    @Test fun matchingCodesAndEncryptedFrames() {
        val senderCode = AtomicReference<String>()
        val listener = ServerSocket(0)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val task = pool.submit {
                listener.accept().use { socket ->
                    socket.soTimeout = 4000
                    val out = DataOutputStream(socket.getOutputStream())
                    val session = Wire.server(DataInputStream(socket.getInputStream()), out) {
                        senderCode.set(it); true
                    }
                    session.write(out, "hello")
                    session.write(out, "")
                }
            }
            var receiverCode = ""
            Socket("127.0.0.1", listener.localPort).use { socket ->
                socket.soTimeout = 4000
                val input = DataInputStream(socket.getInputStream())
                val session = Wire.client(input, DataOutputStream(socket.getOutputStream())) {
                    receiverCode = it; true
                }
                assertEquals("hello", session.read(input))
                assertEquals("", session.read(input))
            }
            task.get(5, TimeUnit.SECONDS)
            assertTrue(receiverCode.matches(Regex("[0-9]{6}")))
            assertEquals(senderCode.get(), receiverCode)
        } finally { listener.close(); pool.shutdownNow() }
    }
    @Test fun rejectionPreventsSession() {
        val listener = ServerSocket(0)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val task = pool.submit<Boolean> {
                listener.accept().use { socket ->
                    socket.soTimeout = 3000
                    try {
                        Wire.server(DataInputStream(socket.getInputStream()), DataOutputStream(socket.getOutputStream())) { true }
                        false
                    } catch (_: Exception) { true }
                }
            }
            Socket("127.0.0.1", listener.localPort).use { socket ->
                socket.soTimeout = 3000
                try {
                    Wire.client(DataInputStream(socket.getInputStream()), DataOutputStream(socket.getOutputStream())) { false }
                    fail("Rejected pairing produced a session")
                } catch (_: Wire.PairingRejected) {}
            }
            assertTrue(task.get(5, TimeUnit.SECONDS))
        } finally { listener.close(); pool.shutdownNow() }
    }
    @Test fun modifiedCiphertextRejected() {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val bytes = ByteArrayOutputStream()
        Wire.Session(key).write(DataOutputStream(bytes), "test")
        val data = bytes.toByteArray()
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        try {
            Wire.Session(key).read(DataInputStream(ByteArrayInputStream(data)))
            fail("Modified ciphertext accepted")
        } catch (_: javax.crypto.AEADBadTagException) {}
    }
}
