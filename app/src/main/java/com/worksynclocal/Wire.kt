package com.worksynclocal

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Versioned, pre-shared-key authenticated session; secret is never sent on the wire. */
object Wire {
    private const val MAX = 65536
    private val random = SecureRandom()
    private fun bytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
    fun newToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(32))
    fun key(token: String): ByteArray = Base64.getUrlDecoder().decode(token).also {
        require(it.size == 32) { "Invalid pairing key" }
    }
    private fun mac(key: ByteArray, label: String, transcript: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            update(("WorkSync-v2:" + label).toByteArray(Charsets.UTF_8))
            doFinal(transcript)
        }
    private fun read32(input: DataInputStream) = ByteArray(32).also { input.readFully(it) }
    private fun send(out: DataOutputStream, data: ByteArray) { out.write(data); out.flush() }

    fun server(input: DataInputStream, out: DataOutputStream, key: ByteArray): Session {
        val s = bytes(32)
        send(out, s)
        val c = read32(input)
        val transcript = s + c
        require(MessageDigest.isEqual(read32(input), mac(key, "client", transcript))) { "Pairing rejected" }
        send(out, mac(key, "server", transcript))
        return Session(mac(key, "session", transcript))
    }
    fun client(input: DataInputStream, out: DataOutputStream, key: ByteArray): Session {
        val s = read32(input)
        val c = bytes(32)
        val transcript = s + c
        send(out, c + mac(key, "client", transcript))
        require(MessageDigest.isEqual(read32(input), mac(key, "server", transcript))) { "Pairing rejected" }
        return Session(mac(key, "session", transcript))
    }

    class Session(private val key: ByteArray) {
        private var counter = 0L
        private fun cipher(mode: Int): Cipher {
            check(counter >= 0) { "Session exhausted" }
            val nonce = ByteBuffer.allocate(12).putInt(2).putLong(counter++).array()
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                updateAAD("WorkSync-v2:sender".toByteArray(Charsets.UTF_8))
            }
        }
        fun write(out: DataOutputStream, payload: String) {
            val plain = payload.toByteArray(Charsets.UTF_8)
            require(plain.size <= MAX - 16)
            val encrypted = cipher(Cipher.ENCRYPT_MODE).doFinal(plain)
            out.writeInt(encrypted.size)
            out.write(encrypted)
            out.flush()
        }
        fun read(input: DataInputStream): String {
            val n = input.readInt()
            require(n in 16..MAX) { "Invalid frame" }
            val data = ByteArray(n).also { input.readFully(it) }
            return String(cipher(Cipher.DECRYPT_MODE).doFinal(data), Charsets.UTF_8)
        }
    }
}
