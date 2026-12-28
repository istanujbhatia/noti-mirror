package com.worksynclocal

import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.net.ServerSocket
import java.net.Socket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.security.SecureRandom

class WireTest {
    @Test fun matchingPinAndEncryptedFrames() {
        val listener = ServerSocket(0)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val task = pool.submit {
                listener.accept().use { socket ->
                    socket.soTimeout = 15000
                    val input = DataInputStream(socket.getInputStream())
                    val out = DataOutputStream(socket.getOutputStream())
                    val session = Wire.server(input, out, "012345")
                    session.write(out, "hello")
                    assertEquals("ACK", session.read(input))
                    session.write(out, "")
                }
            }
            Socket("127.0.0.1", listener.localPort).use { socket ->
                socket.soTimeout = 15000
                val input = DataInputStream(socket.getInputStream())
                val out = DataOutputStream(socket.getOutputStream())
                val session = Wire.client(input, out, "012345")
                assertEquals("hello", session.read(input))
                session.write(out, "ACK")
                assertEquals("", session.read(input))
            }
            task.get(20, TimeUnit.SECONDS)
        } finally { listener.close(); pool.shutdownNow() }
    }
    @Test fun differentPinRejected() {
        val listener = ServerSocket(0)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val task = pool.submit<Boolean> {
                listener.accept().use { socket ->
                    socket.soTimeout = 15000
                    try { Wire.server(DataInputStream(socket.getInputStream()), DataOutputStream(socket.getOutputStream()), "123456"); false }
                    catch (_: Wire.PairingRejected) { true }
                }
            }
            Socket("127.0.0.1", listener.localPort).use { socket ->
                socket.soTimeout = 15000
                try {
                    Wire.client(DataInputStream(socket.getInputStream()), DataOutputStream(socket.getOutputStream()), "654321")
                    fail("Wrong PIN produced a session")
                } catch (_: Wire.PairingRejected) {}
            }
            assertTrue(task.get(20, TimeUnit.SECONDS))
        } finally { listener.close(); pool.shutdownNow() }
    }
    @Test fun multipleReceiversReceiveSameBroadcast() {
        val bridge = Bridge(InetAddress.getByName("127.0.0.1") as Inet4Address, 0, status = {})
        val pool = Executors.newFixedThreadPool(2)
        val ready = java.util.concurrent.CountDownLatch(2)
        bridge.start()
        try {
            val tasks = (1..2).map {
                pool.submit<String> {
                    Socket("127.0.0.1", bridge.listeningPort).use { socket ->
                        socket.soTimeout = 15000
                        val input = DataInputStream(socket.getInputStream())
                        val out = DataOutputStream(socket.getOutputStream())
                        val session = Wire.client(input, out, bridge.code)
                        ready.countDown()
                        var message: String
                        do { message = session.read(input); session.write(out, "ACK") } while (message.isEmpty())
                        message
                    }
                }
            }
            assertTrue(ready.await(20, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (bridge.receivers().size < 2 && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(2, bridge.receivers().size)
            assertTrue(bridge.offer("broadcast"))
            tasks.forEach { assertEquals("broadcast", it.get(15, TimeUnit.SECONDS)) }
        } finally { bridge.stop(); pool.shutdownNow() }
    }
    @Test fun modifiedCiphertextRejected() {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val reverse = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val bytes = ByteArrayOutputStream()
        Wire.Session(key, reverse).write(DataOutputStream(bytes), "test")
        val data = bytes.toByteArray()
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        try {
            Wire.Session(reverse, key).read(DataInputStream(ByteArrayInputStream(data)))
            fail("Modified ciphertext accepted")
        } catch (_: javax.crypto.AEADBadTagException) {}
    }
    @Test fun sixDigitCodes() {
        repeat(10) { assertTrue(Wire.validCode(Wire.newCode())) }
        assertTrue(Wire.validCode("000001"))
        assertFalse(Wire.validCode("12345"))
        assertFalse(Wire.validCode("abcdef"))
    }
}
