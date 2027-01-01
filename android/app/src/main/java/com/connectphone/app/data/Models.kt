package com.connectphone.app.data

import android.net.Uri
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class VpnMode {
    FULL_GATEWAY,
    LOCAL_ONLY
}

@Serializable
data class PcProfile(
    val name: String = "My PC",
    val host: String = "",
    val port: Int = 8443,
    val lanHost: String = "",
    val lanPort: Int = 8443,
    val uuid: String = "",
    val pbk: String = "",
    val sid: String = "",
    val sni: String = "www.microsoft.com",
    val token: String = "",
    val mac: String = "",
    val wolPort: Int = 9,
    val useLanEndpoint: Boolean = false,
    val vpnMode: VpnMode = VpnMode.FULL_GATEWAY,
    val webCompatibility: Boolean = false
) {
    val activeHost: String
        get() = if (useLanEndpoint && lanHost.isNotBlank()) lanHost else host.ifBlank { lanHost }

    val activePort: Int
        get() = if (useLanEndpoint && lanHost.isNotBlank()) lanPort else port

    // Only try the optional second listener on the same paired host and default port.
    fun connectionRoutes(): List<PcProfile> {
        if (activePort != 8443 || activeHost != host || host.isBlank()) return listOf(this)
        return listOf(this, copy(port = 443, useLanEndpoint = false))
    }
}

@Serializable
data class RawPairingPayload(
    val v: Int = 1,
    val name: String = "My PC",
    val host: String = "",
    val port: Int = 8443,
    val lanHost: String = "",
    val lanPort: Int = 8443,
    val uuid: String = "",
    val pbk: String = "",
    val sid: String = "",
    val sni: String = "www.microsoft.com",
    val token: String = "",
    val mac: String = ""
)

object PairingParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseUri(raw: String): PcProfile {
        val trimmed = raw.trim()
        val dataPart = if (trimmed.startsWith("connectphone://", ignoreCase = true)) {
            Uri.parse(trimmed).getQueryParameter("data")
                ?: throw IllegalArgumentException("QR 데이터 파라미터가 없습니다.")
        } else {
            trimmed
        }

        val decodedBytes = Base64.decode(
            dataPart,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val jsonStr = String(decodedBytes, Charsets.UTF_8)
        val payload = json.decodeFromString<RawPairingPayload>(jsonStr)
        if (payload.uuid.isBlank() || payload.pbk.isBlank() || payload.token.isBlank()) {
            throw IllegalArgumentException("유효하지 않은 페어링 정보입니다.")
        }

        return PcProfile(
            name = payload.name.ifBlank { "My PC" },
            host = payload.host,
            port = payload.port,
            lanHost = payload.lanHost,
            lanPort = payload.lanPort,
            uuid = payload.uuid,
            pbk = payload.pbk,
            sid = payload.sid,
            sni = payload.sni.ifBlank { "www.microsoft.com" },
            token = payload.token,
            mac = payload.mac,
            useLanEndpoint = payload.host == payload.lanHost
        )
    }
}

@Serializable
data class PingResponse(
    val ok: Boolean = false,
    val pcName: String = "",
    val machineName: String = "",
    val osVersion: String = "",
    val lanIp: String = "",
    val macAddress: String = "",
    val vpnRunning: Boolean = false
)

@Serializable
data class DiskMetric(
    val name: String = "",
    val label: String = "",
    val totalBytes: Long = 0,
    val freeBytes: Long = 0,
    val usedPercent: Double = 0.0
)

@Serializable
data class SystemMetrics(
    val machineName: String = "",
    val osVersion: String = "",
    val cpuPercent: Double = 0.0,
    val memoryTotalBytes: Long = 0,
    val memoryUsedBytes: Long = 0,
    val memoryUsedPercent: Double = 0.0,
    val uptimeSeconds: Long = 0,
    val netRxBytesPerSec: Long = 0,
    val netTxBytesPerSec: Long = 0,
    val hasBattery: Boolean = false,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = true,
    val disks: List<DiskMetric> = emptyList()
)

@Serializable
data class DriveEntry(
    val path: String = "",
    val label: String = "",
    val totalBytes: Long = 0,
    val freeBytes: Long = 0
)

@Serializable
data class FileEntry(
    val name: String = "",
    val fullPath: String = "",
    val isDirectory: Boolean = false,
    val sizeBytes: Long = 0,
    val lastModifiedUtc: String = ""
)

@Serializable
data class DirectoryListing(
    val currentPath: String = "",
    val parentPath: String? = null,
    val entries: List<FileEntry> = emptyList()
)

@Serializable
data class CommandResult(
    val exitCode: Int = 0,
    val stdout: String = "",
    val stderr: String = "",
    val timedOut: Boolean = false
)

@Serializable
data class DisplayInfo(
    val index: Int = 0,
    val left: Int = 0,
    val top: Int = 0,
    val width: Int = 1920,
    val height: Int = 1080,
    val isPrimary: Boolean = true
)
