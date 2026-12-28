package com.worksynclocal

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Ephemeral P-256 key agreement with commit/reveal short authentication string.
 * Both humans must compare the six digits and approve before any payload is sent.
 */
object Wire {
    private const val MAX = 65536
    private const val MAGIC = 0x57535933
    private val random = SecureRandom()
    private fun bytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
    private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
    private fun mac(key: ByteArray, label: String, transcript: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            update(("WorkSync-v3:" + label).toByteArray(Charsets.UTF_8))
            doFinal(transcript)
        }
    private fun read32(input: DataInputStream) = ByteArray(32).also { input.readFully(it) }
    private fun send(out: DataOutputStream, data: ByteArray) { out.write(data); out.flush() }
    private fun frame(out: DataOutputStream, data: ByteArray) { out.writeInt(data.size); send(out, data) }
    private fun readFrame(input: DataInputStream): ByteArray {
        val size = input.readInt()
        require(size in 64..512) { "Invalid pairing frame" }
        return ByteArray(size).also { input.readFully(it) }
    }
    private fun equal(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)
    private fun commitment(role: String, value: ByteArray) = hash(("WorkSync-v3:commit:" + role).toByteArray(Charsets.UTF_8) + value)
    class PairingRejected : Exception("Pairing rejected or expired")
    class VersionMismatch : Exception("Incompatible WorkSync protocol")

    fun server(input: DataInputStream, out: DataOutputStream, confirm: (String) -> Boolean): Session =
        pair(input, out, true, confirm)
    fun client(input: DataInputStream, out: DataOutputStream, confirm: (String) -> Boolean): Session =
        pair(input, out, false, confirm)

    private fun pair(input: DataInputStream, out: DataOutputStream, server: Boolean, confirm: (String) -> Boolean): Session {
        out.writeInt(MAGIC); out.flush()
        if (input.readInt() != MAGIC) throw VersionMismatch()
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val own = bytes(32) + pair.public.encoded
        val ownRole = if (server) "sender" else "receiver"
        val otherRole = if (server) "receiver" else "sender"
        // Each side commits before learning the peer's public key or random nonce.
        send(out, commitment(ownRole, own))
        val peerCommitment = read32(input)
        frame(out, own)
        val peer = readFrame(input)
        if (!equal(peerCommitment, commitment(otherRole, peer))) throw PairingRejected()
        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peer.copyOfRange(32, peer.size)))
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(pair.private); doPhase(publicKey, true); generateSecret()
        }
        val transcript = hash(if (server) own + peer else peer + own)
        val root = mac(transcript, "extract", shared)
        val code = (ByteBuffer.wrap(mac(root, "compare", transcript)).long and Long.MAX_VALUE) % 1_000_000
        val display = String.format(Locale.US, "%06d", code)
        if (!confirm(display)) throw PairingRejected()
        // Proofs are sent only after local human confirmation.
        send(out, mac(root, "approve-" + ownRole, transcript))
        if (!equal(read32(input), mac(root, "approve-" + otherRole, transcript))) throw PairingRejected()
        return Session(mac(root, "session", transcript))
    }

    class Session(private val key: ByteArray) {
        private var counter = 0L
        private fun cipher(mode: Int): Cipher {
            check(counter >= 0)
            val nonce = ByteBuffer.allocate(12).putInt(3).putLong(counter++).array()
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                updateAAD("WorkSync-v3:sender".toByteArray(Charsets.UTF_8))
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
