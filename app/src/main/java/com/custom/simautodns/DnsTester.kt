package com.custom.simautodns

import android.content.Context
import android.net.ConnectivityManager
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Manual connectivity test for the currently selected DoT server.
 * Opens a TLS connection to port 853, verifies the certificate is for the
 * configured hostname, sends one real DNS query and waits for the answer.
 * Only ever runs when the user taps the test button.
 */
object DnsTester {

    data class Result(
        val host: String,
        val ok: Boolean,
        val latencyMs: Long,
        val detail: String,
        val systemActive: Boolean,
        val systemServer: String?
    )

    /** Well-known anycast addresses, used if resolving the hostname itself fails. */
    private val FALLBACK_IPS = mapOf(
        "1dot1dot1dot1.cloudflare-dns.com" to listOf("1.1.1.1", "1.0.0.1"),
        "one.one.one.one" to listOf("1.1.1.1", "1.0.0.1"),
        "dns.google" to listOf("8.8.8.8", "8.8.4.4"),
        "dns.quad9.net" to listOf("9.9.9.9", "149.112.112.112"),
        "dns10.quad9.net" to listOf("9.9.9.10", "149.112.112.10"),
        "dns.adguard-dns.com" to listOf("94.140.14.14", "94.140.15.15")
    )

    private const val TIMEOUT_MS = 5000

    fun test(context: Context, host: String): Result {
        val (systemActive, systemServer) = systemPrivateDns(context)
        val started = System.currentTimeMillis()
        var lastError = "无响应"
        for (address in candidateAddresses(host)) {
            try {
                val answers = queryOverTls(host, address)
                val latency = System.currentTimeMillis() - started
                return Result(
                    host, true, latency,
                    "连通，查询 example.com 返回 $answers 条记录",
                    systemActive, systemServer
                )
            } catch (e: Exception) {
                lastError = e.javaClass.simpleName + (e.message?.let { "：$it" } ?: "")
            }
        }
        return Result(
            host, false, System.currentTimeMillis() - started, lastError,
            systemActive, systemServer
        )
    }

    private fun candidateAddresses(host: String): List<InetAddress> {
        val resolved = try {
            InetAddress.getAllByName(host).toList()
        } catch (e: Exception) {
            emptyList()
        }
        if (resolved.isNotEmpty()) return resolved
        return FALLBACK_IPS[host.lowercase()].orEmpty().map { InetAddress.getByName(it) }
    }

    /** Returns the answer count of an A query for example.com. Throws on any failure. */
    private fun queryOverTls(host: String, address: InetAddress): Int {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val socket = factory.createSocket() as SSLSocket
        socket.use { ssl ->
            ssl.soTimeout = TIMEOUT_MS
            ssl.sslParameters = ssl.sslParameters.apply {
                serverNames = listOf(SNIHostName(host))
                endpointIdentificationAlgorithm = "HTTPS"
            }
            ssl.connect(InetSocketAddress(address, 853), TIMEOUT_MS)
            ssl.startHandshake()

            val query = buildQuery("example.com")
            val out = ssl.outputStream
            out.write(byteArrayOf((query.size shr 8).toByte(), query.size.toByte()))
            out.write(query)
            out.flush()

            val input = DataInputStream(ssl.inputStream)
            val length = input.readUnsignedShort()
            val response = ByteArray(length)
            input.readFully(response)
            require(response.size >= 12) { "响应太短" }
            val rcode = response[3].toInt() and 0x0F
            require(rcode == 0) { "DNS 返回错误码 $rcode" }
            return ((response[6].toInt() and 0xFF) shl 8) or (response[7].toInt() and 0xFF)
        }
    }

    private fun buildQuery(name: String): ByteArray {
        val out = mutableListOf<Byte>()
        // Header: id, flags (recursion desired), qd=1, an/ns/ar=0
        out += listOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
            .map { it.toByte() }
        for (label in name.split(".")) {
            out += label.length.toByte()
            out += label.toByteArray(Charsets.US_ASCII).toList()
        }
        out += 0.toByte() // root label
        out += listOf(0x00, 0x01, 0x00, 0x01).map { it.toByte() } // QTYPE=A, QCLASS=IN
        return out.toByteArray()
    }

    /** Whether Android currently reports Private DNS active, and for which server. */
    private fun systemPrivateDns(context: Context): Pair<Boolean, String?> {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val network = cm?.activeNetwork
            val props = network?.let { cm.getLinkProperties(it) }
            (props?.isPrivateDnsActive ?: false) to props?.privateDnsServerName
        } catch (e: Exception) {
            false to null
        }
    }
}
