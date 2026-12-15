package com.connectphone.app.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

data class WolSendReport(
    val sentTargets: List<String>,
    val errors: List<String>
)

object WolSender {

    fun parseMacBytes(macAddress: String): ByteArray {
        val clean = macAddress.replace(":", "").replace("-", "").replace(".", "").trim()
        require(clean.length == 12) { "MAC 주소 형식이 올바르지 않습니다. (예: AA:BB:CC:DD:EE:FF)" }
        return ByteArray(6) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun buildMagicPacket(macBytes: ByteArray): ByteArray {
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (i in 0 until 16) {
            System.arraycopy(macBytes, 0, packet, 6 + i * 6, 6)
        }
        return packet
    }

    /**
     * Sends Wake-on-LAN Magic Packets directly from the Android device over UDP (no VPN required).
     * Targets both local LAN broadcast addresses (for same Wi-Fi) and optionally an external host/DDNS
     * (when router UDP port forwarding for port 9/wolPort is configured).
     */
    suspend fun sendDirectWol(
        macAddress: String,
        externalHost: String? = null,
        wolPort: Int = 9,
        includeLanBroadcast: Boolean = true
    ): WolSendReport = withContext(Dispatchers.IO) {
        val macBytes = parseMacBytes(macAddress)
        val payload = buildMagicPacket(macBytes)
        val targets = LinkedHashSet<Pair<InetAddress, Int>>()
        val sent = mutableListOf<String>()
        val errors = mutableListOf<String>()

        if (includeLanBroadcast) {
            // Global broadcast
            runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let { addr ->
                targets.add(addr to 9)
                targets.add(addr to 7)
            }
            // All active Wi-Fi/LAN interface subnet broadcast addresses (e.g. 192.168.0.255)
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    for (ia in nif.interfaceAddresses) {
                        val bcast = ia.broadcast
                        if (bcast is Inet4Address) {
                            targets.add(bcast to 9)
                            targets.add(bcast to 7)
                        }
                    }
                }
            }
        }

        if (!externalHost.isNullOrBlank()) {
            runCatching {
                val addr = InetAddress.getByName(externalHost.trim())
                targets.add(addr to wolPort.coerceIn(1, 65535))
            }.onFailure { e ->
                errors.add("외부 주소 해석 실패($externalHost): ${e.message}")
            }
        }

        DatagramSocket().use { socket ->
            socket.broadcast = true
            // Send 3 bursts for UDP reliability
            repeat(3) { burst ->
                for ((addr, port) in targets) {
                    runCatching {
                        val dp = DatagramPacket(payload, payload.size, addr, port)
                        socket.send(dp)
                        if (burst == 0) {
                            sent.add("${addr.hostAddress}:$port")
                        }
                    }.onFailure { e ->
                        if (burst == 0) {
                            errors.add("${addr.hostAddress}:$port (${e.message})")
                        }
                    }
                }
                if (burst < 2) delay(120)
            }
        }

        WolSendReport(sentTargets = sent, errors = errors)
    }
}
