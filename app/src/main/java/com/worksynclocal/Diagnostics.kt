package com.worksynclocal

import java.io.EOFException
import java.net.BindException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.AEADBadTagException

object Diagnostics {
    private val recent = ArrayDeque<String>()
    @Synchronized fun add(message: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        recent.addFirst("$stamp  $message")
        while (recent.size > 60) recent.removeLast()
    }
    @Synchronized fun text() = recent.joinToString("\n").ifEmpty { "No connection events yet." }
    @Synchronized fun clear() = recent.clear()
    fun explain(e: Exception, stage: String): String = when (e) {
        is Wire.VersionMismatch -> "App versions differ. Install v0.3 on both phones."
        is Wire.PairingRejected -> "Pairing rejected, expired, or verification failed."
        is SocketTimeoutException -> if (stage == "TCP connection") "Connection timed out. Check sender IP, same Wi-Fi, router client isolation, VPN." else "Timed out during $stage. Check peer is active."
        is ConnectException -> "Connection refused. Check sender is started and IP is correct (port 45872)."
        is NoRouteToHostException -> "No route to peer. Check both Wi-Fi connections and VPN."
        is BindException -> "Cannot bind local IP/port. Restart sender after Wi-Fi changes."
        is AEADBadTagException -> "Encrypted data failed authentication."
        is EOFException -> "Peer closed the connection during $stage."
        is SecurityException -> "Android permission or network policy blocked $stage."
        is SocketException -> "Socket closed or network unavailable during $stage."
        else -> "$stage failed (${e.javaClass.simpleName})."
    }
}
class Approval(val code: String) {
    private val latch = CountDownLatch(1)
    private val decided = AtomicBoolean(false)
    val isDecided: Boolean get() = decided.get()
    @Volatile private var accepted = false
    fun decide(value: Boolean) {
        if (decided.compareAndSet(false, true)) {
            accepted = value
            latch.countDown()
        }
    }
    fun await(): Boolean = latch.await(60, TimeUnit.SECONDS) && accepted
}
