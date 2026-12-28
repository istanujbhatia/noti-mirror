package com.worksynclocal

import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.CryptoException
import org.bouncycastle.crypto.agreement.jpake.JPAKEParticipant
import org.bouncycastle.crypto.agreement.jpake.JPAKERound1Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound2Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound3Payload

/** Standard J-PAKE password-authenticated key agreement with mandatory key confirmation.
 * The six-digit code is never sent or used directly as an AES key.
 */
object Wire {
    private const val MAGIC = 0x57535934
    private const val MAX = 65536
    private val random = SecureRandom()
    class PairingRejected : Exception("Pairing authentication failed")
    class VersionMismatch : Exception("Incompatible WorkSync protocol")
    fun newCode(): String = String.format(Locale.US, "%06d", random.nextInt(1000000))
    fun validCode(code: String) = code.matches(Regex("[0-9]{6}"))

    private fun put(out: DataOutputStream, n: BigInteger) {
        val data = n.toByteArray()
        require(data.size in 1..512)
        out.writeInt(data.size); out.write(data)
    }
    private fun get(input: DataInputStream): BigInteger {
        val size = input.readInt()
        require(size in 1..512) { "Invalid pairing frame" }
        return BigInteger(ByteArray(size).also { input.readFully(it) })
    }
    private fun putProof(out: DataOutputStream, proof: Array<BigInteger>) {
        require(proof.size == 2)
        proof.forEach { put(out, it) }
    }
    private fun getProof(input: DataInputStream) = arrayOf(get(input), get(input))
    private fun mac(key: ByteArray, label: String): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(("WorkSync-v4:" + label).toByteArray(Charsets.UTF_8))
        }

    fun server(input: DataInputStream, out: DataOutputStream, code: String): Session =
        pair(input, out, code, true)
    fun client(input: DataInputStream, out: DataOutputStream, code: String): Session =
        pair(input, out, code, false)

    private fun pair(input: DataInputStream, out: DataOutputStream, code: String, sender: Boolean): Session {
        require(validCode(code))
        out.writeInt(MAGIC); out.flush()
        if (input.readInt() != MAGIC) throw VersionMismatch()
        val own = if (sender) "sender" else "receiver"
        val peer = if (sender) "receiver" else "sender"
        val chars = code.toCharArray()
        val participant = try { JPAKEParticipant(own, chars) } finally { chars.fill('\u0000') }
        try {
            val r1 = participant.createRound1PayloadToSend()
            put(out, r1.gx1); put(out, r1.gx2)
            putProof(out, r1.knowledgeProofForX1); putProof(out, r1.knowledgeProofForX2); out.flush()
            participant.validateRound1PayloadReceived(JPAKERound1Payload(peer, get(input), get(input), getProof(input), getProof(input)))
            val r2 = participant.createRound2PayloadToSend()
            put(out, r2.a); putProof(out, r2.knowledgeProofForX2s); out.flush()
            participant.validateRound2PayloadReceived(JPAKERound2Payload(peer, get(input), getProof(input)))
            val material = participant.calculateKeyingMaterial()
            val r3 = participant.createRound3PayloadToSend(material)
            put(out, r3.macTag); out.flush()
            participant.validateRound3PayloadReceived(JPAKERound3Payload(peer, get(input)), material)
            val root = MessageDigest.getInstance("SHA-256").digest(material.toByteArray())
            val forward = mac(root, "sender-to-receiver")
            val reverse = mac(root, "receiver-to-sender")
            return if (sender) Session(forward, reverse) else Session(reverse, forward)
        } catch (_: CryptoException) {
            throw PairingRejected()
        } catch (_: IllegalArgumentException) {
            throw PairingRejected()
        }
    }

    class Session(private val sendKey: ByteArray, private val receiveKey: ByteArray) {
        private var sent = 0L
        private var received = 0L
        private fun cipher(mode: Int, key: ByteArray, counter: Long): Cipher {
            check(counter >= 0)
            val nonce = ByteBuffer.allocate(12).putInt(4).putLong(counter).array()
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                updateAAD("WorkSync-v4:frame".toByteArray(Charsets.UTF_8))
            }
        }
        fun write(out: DataOutputStream, payload: String) {
            val plain = payload.toByteArray(Charsets.UTF_8)
            require(plain.size <= MAX - 16)
            val encrypted = cipher(Cipher.ENCRYPT_MODE, sendKey, sent++).doFinal(plain)
            out.writeInt(encrypted.size); out.write(encrypted); out.flush()
        }
        fun read(input: DataInputStream): String {
            val n = input.readInt()
            require(n in 16..MAX) { "Invalid frame" }
            val data = ByteArray(n).also { input.readFully(it) }
            return String(cipher(Cipher.DECRYPT_MODE, receiveKey, received++).doFinal(data), Charsets.UTF_8)
        }
    }
}
