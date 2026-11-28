package com.quotapulse.app.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

data class DiscoveredBridge(
    val url: String,
    val label: String
)

/**
 * Scans the current Wi-Fi / LAN /24 subnet in parallel (~1-2s) for running
 * QuotaPulse bridges (port 8765) or CodexBar serve instances (port 8080).
 */
object LanBridgeScanner {

    private val fastClient = OkHttpClient.Builder()
        .connectTimeout(350, TimeUnit.MILLISECONDS)
        .readTimeout(450, TimeUnit.MILLISECONDS)
        .build()

    suspend fun scan(): List<DiscoveredBridge> = withContext(Dispatchers.IO) {
        val prefixes = detectLocalSubnets()
        if (prefixes.isEmpty()) return@withContext emptyList()

        val ports = listOf(8765, 8080)
        val semaphore = Semaphore(48)
        val results = mutableListOf<DiscoveredBridge>()

        coroutineScope {
            val jobs = prefixes.flatMap { prefix ->
                (1..254).flatMap { host ->
                    ports.map { port ->
                        async {
                            semaphore.withPermit {
                                probe("http://$prefix.$host:$port")
                            }
                        }
                    }
                }
            }
            jobs.awaitAll().filterNotNull().let { results.addAll(it) }
        }
        results.distinctBy { it.url }
    }

    private fun probe(baseUrl: String): DiscoveredBridge? {
        return try {
            val req = Request.Builder()
                .url("$baseUrl/health")
                .header("Accept", "application/json")
                .get()
                .build()
            fastClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val body = res.body?.string().orEmpty()
                if (!body.contains("\"ok\"", ignoreCase = true)) return null
                val label = when {
                    body.contains("quotapulse", ignoreCase = true) -> "QuotaPulse PC 브릿지"
                    else -> "CodexBar / 호환 브릿지"
                }
                DiscoveredBridge(url = baseUrl, label = label)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun detectLocalSubnets(): List<String> {
        val subnets = mutableSetOf<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            val parts = ip.split(".")
                            if (parts.size == 4) {
                                subnets.add("${parts[0]}.${parts[1]}.${parts[2]}")
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return subnets.take(2).toList()
    }
}
