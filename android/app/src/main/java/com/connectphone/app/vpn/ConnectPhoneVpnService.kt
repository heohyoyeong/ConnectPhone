package com.connectphone.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import com.connectphone.app.MainActivity
import com.connectphone.app.data.PcProfile
import com.connectphone.app.data.ProfileStore
import com.connectphone.app.data.VpnMode
import com.connectphone.app.network.PcAgentClient
import hev.htproxy.TProxyService
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

class ConnectPhoneVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Job? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var singBoxProcess: Process? = null
    private var statsJob: Job? = null
    private var logJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (session?.isActive == true) return START_STICKY
                val profile = ProfileStore(this).profile.value
                if (profile == null || profile.activeHost.isBlank()) {
                    VpnStateHolder.reset("먼저 PC와 QR 페어링을 진행하세요.")
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundNotification("연결 중...", "${profile.name} (${profile.activeHost})")
                session = scope.launch { startVpn(profile) }
                return START_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onRevoke() {
        scope.launch { stopVpn() }
    }

    override fun onDestroy() {
        scope.cancel()
        cleanupProcesses()
        if (VpnStateHolder.state.value.status != VpnStatus.ERROR) VpnStateHolder.reset()
        super.onDestroy()
    }

    private suspend fun startVpn(profile: PcProfile) {
        cleanupProcesses()
        val endpoint = "${profile.activeHost}:${profile.activePort}"
        VpnStateHolder.update {
            it.copy(
                status = VpnStatus.CONNECTING,
                activeEndpoint = endpoint,
                errorMessage = null
            )
        }

        try {
            startProxy(profile)

            // 3. Build Android TUN interface
            val isFullGateway = profile.vpnMode == VpnMode.FULL_GATEWAY
            val compatibility = isFullGateway && profile.webCompatibility
            val mtu = if (compatibility) 1280 else 1500
            val builder = Builder()
                .setSession("ConnectPhone - ${profile.name}")
                .setMtu(mtu)
                .addAddress("10.254.0.2", 30)
                .addAddress("fd00:10:254::2", 126)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            // Exclude our own package (and child sing-box process) to avoid routing loops
            builder.addDisallowedApplication(packageName)

            if (isFullGateway) {
                // Supporting browsers can send hostnames directly instead of using synthetic DNS.
                if (compatibility) builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", LOCAL_PROXY_PORT))
                builder.addDnsServer(MAPDNS_ADDR)
                builder.addRoute("0.0.0.0", 0)
                builder.addRoute("::", 0)
            } else {
                // Split tunnel: route only PC agent virtual IP and private LAN ranges
                builder.addRoute("10.254.0.1", 32)
                builder.addRoute("192.168.0.0", 16)
                builder.addRoute("10.0.0.0", 8)
                builder.addRoute("172.16.0.0", 12)
            }

            val pfd = builder.establish()
                ?: throw IllegalStateException("Android VPN 인터페이스 생성이 거부되었습니다.")
            tunInterface = pfd

            // 4. Start hev-socks5-tunnel (native C tun2socks) bridging TUN FD -> 127.0.0.1:10808
            val hevYamlFile = File(filesDir, "hev-tunnel.yaml")
            withContext(Dispatchers.IO) {
                hevYamlFile.writeText(buildHevTunnelYaml(isFullGateway, mtu), Charsets.UTF_8)
            }

            val started = TProxyService.TProxyStartService(hevYamlFile.absolutePath, pfd.fd)
            if (!started) {
                throw IllegalStateException("hev-socks5-tunnel 시작에 실패했습니다.")
            }

            startStatsLoop()
            monitorGateway(profile, isFullGateway, compatibility)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start VPN", e)
            cleanupProcesses()
            VpnStateHolder.reset(e.message ?: "VPN 연결 실패")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun startProxy(profile: PcProfile) {
        // 1. Write sing-box client configuration (VLESS + XTLS-Reality -> local mixed SOCKS5/HTTP proxy)
        val sbConfigFile = File(filesDir, "sing-box-client.json")
        withContext(Dispatchers.IO) {
            sbConfigFile.writeText(buildSingBoxClientConfig(profile), Charsets.UTF_8)
        }

        // 2. Launch bundled libsingbox.so executable
        val sbBinary = File(applicationInfo.nativeLibraryDir, "libsingbox.so")
        if (!sbBinary.exists()) {
            throw IllegalStateException("libsingbox.so 바이너리를 찾을 수 없습니다.")
        }

        val pb = ProcessBuilder(sbBinary.absolutePath, "run", "-c", sbConfigFile.absolutePath)
        pb.directory(filesDir)
        pb.redirectErrorStream(true)
        // The service may be stopped while the child is still starting.
        var pending: Process? = null
        try {
            withContext(Dispatchers.IO) { pending = pb.start() }
            singBoxProcess = pending
            pending = null
        } finally {
            pending?.destroyForcibly()
        }
        val proc = checkNotNull(singBoxProcess)

        val sbLastLines = mutableListOf<String>()
        logJob = scope.launch(Dispatchers.IO) {
            runCatching {
                proc.inputStream.bufferedReader().forEachLine { line ->
                    synchronized(sbLastLines) {
                        sbLastLines.add(line)
                        if (sbLastLines.size > 12) sbLastLines.removeAt(0)
                    }
                }
            }
        }

        // Wait until local SOCKS5/HTTP port 10808 is accepting connections
        if (!withContext(Dispatchers.IO) { waitForLocalPort(proc, LOCAL_PROXY_PORT, timeoutMs = 4500) }) {
            val errHint = synchronized(sbLastLines) { sbLastLines.lastOrNull() } ?: "코어 시작 실패"
            throw IllegalStateException("sing-box 시작 실패: $errHint")
        }
    }

    // Replace only the local forwarding process. Android's VPN routes remain installed.
    private suspend fun switchProxy(profile: PcProfile) {
        statsJob?.cancel()
        logJob?.cancel()
        val old = singBoxProcess
        old?.destroyForcibly()
        withContext(Dispatchers.IO) {
            check(old == null || old.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                "이전 터널을 종료하지 못했습니다."
            }
        }
        singBoxProcess = null
        startProxy(profile)
        startStatsLoop()
    }

    private suspend fun monitorGateway(profile: PcProfile, full: Boolean, compatibility: Boolean) {
        val networks = getSystemService(ConnectivityManager::class.java)
        val mode = when {
            !full -> "PC·로컬망 전용"
            compatibility -> "웹 호환 모드"
            else -> "전체 인터넷 VPN"
        }
        val routes = profile.connectionRoutes()
        var index = 0
        var failures = 0
        while (currentCoroutineContext().isActive) {
            val network = networks.activeNetwork
            val route = routes[index]
            VpnStateHolder.update { it.copy(
                status = VpnStatus.CONNECTING,
                activeEndpoint = "${route.activeHost}:${route.activePort}",
                errorMessage = null
            ) }
            val client = PcAgentClient { profile.token }
            // Check independently: a slow management API must not interrupt working web traffic.
            val (pcError, webOk) = coroutineScope {
                val web = async { full && client.verifyWeb() }
                val error = try {
                    client.verifyPc()
                    null
                } catch (e: java.io.IOException) {
                    e.message ?: "PC 확인 실패"
                }
                error to web.await()
            }
            if (network != networks.activeNetwork) continue
            val connected = if (full) webOk else pcError == null
            val changeRoute = !connected && pcError != null && routes.size > 1
            failures = if (connected) 0 else failures + 1
            val waitSeconds = when {
                connected -> 0
                changeRoute && failures == 1 -> 1
                else -> 15
            }
            val reason = when {
                network == null && !connected -> "사용할 수 있는 네트워크가 없습니다."
                webOk && pcError != null -> "웹 연결 정상 · $pcError"
                pcError != null -> pcError
                !connected -> "PC 응답 정상 · 외부 HTTPS 확인 실패"
                else -> null
            }
            val next = if (changeRoute) (index + 1) % routes.size else index
            val message = when {
                changeRoute -> "${route.activePort}번 · $reason · ${routes[next].activePort}번으로 재시도"
                !connected -> "$reason · 자동 재확인 중"
                else -> reason
            }
            VpnStateHolder.update { it.copy(
                status = if (connected) VpnStatus.CONNECTED else VpnStatus.CONNECTING,
                errorMessage = message
            ) }
            startForegroundNotification(message ?: "VPN 연결됨 ($mode)", "${profile.name} · ${route.activePort}")
            val until = android.os.SystemClock.elapsedRealtime() + waitSeconds * 1000L
            var stalled = 0
            do {
                delay(1000)
                val stats = VpnStateHolder.state.value
                if (stats.rxSpeedBps > 0) stalled = 0
                else if (stats.txSpeedBps > 0 || stalled > 0) stalled++
            } while (network == networks.activeNetwork && stalled < 12 &&
                (connected || android.os.SystemClock.elapsedRealtime() < until))
            if (network != networks.activeNetwork) {
                failures = 0
            } else if (changeRoute) {
                index = next
                switchProxy(routes[index])
            }
        }
    }

    private fun startStatsLoop() {
        statsJob?.cancel()
        statsJob = scope.launch {
            var prevTx = 0L
            var prevRx = 0L
            while (isActive) {
                delay(1000)
                val proc = singBoxProcess
                if (proc == null || !proc.isAlive) {
                    stopVpn("VPN 코어 프로세스가 중단되었습니다.")
                    break
                }

                val stats = runCatching { TProxyService.TProxyGetStats() }.getOrNull()
                if (stats != null && stats.size >= 4) {
                    val txBytes = stats[1]
                    val rxBytes = stats[3]
                    val txSpeed = (txBytes - prevTx).coerceAtLeast(0L)
                    val rxSpeed = (rxBytes - prevRx).coerceAtLeast(0L)
                    prevTx = txBytes
                    prevRx = rxBytes
                    VpnStateHolder.update {
                        it.copy(
                            txBytes = txBytes,
                            rxBytes = rxBytes,
                            txSpeedBps = txSpeed,
                            rxSpeedBps = rxSpeed
                        )
                    }
                }
            }
        }
    }

    private fun stopVpn(error: String? = null) {
        session?.cancel()
        session = null
        cleanupProcesses()
        VpnStateHolder.reset(error)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun cleanupProcesses() {
        statsJob?.cancel()
        statsJob = null
        logJob?.cancel()
        logJob = null

        runCatching {
            if (TProxyService.TProxyIsRunning()) {
                TProxyService.TProxyStopService()
            }
        }
        runCatching { tunInterface?.close() }
        tunInterface = null

        runCatching { singBoxProcess?.destroy() }
        runCatching { singBoxProcess?.destroyForcibly() }
        singBoxProcess = null
    }

    private suspend fun waitForLocalPort(proc: Process, port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive) return false
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), 200)
                    return true
                }
            } catch (_: Exception) {
                delay(120)
            }
        }
        return false
    }

    private fun buildHevTunnelYaml(enableMapDns: Boolean, mtu: Int): String {
        val mapDnsBlock = if (enableMapDns) {
            """
            mapdns:
              address: $MAPDNS_ADDR
              port: 53
              network: 198.19.0.0
              netmask: 255.255.0.0
              cache-size: 10000
            """.trimIndent()
        } else {
            ""
        }

        return buildString {
            appendLine("tunnel:")
            appendLine("  mtu: $mtu")
            appendLine("  ipv4: 10.254.0.2")
            appendLine("  ipv6: 'fd00:10:254::2'")
            appendLine("socks5:")
            appendLine("  port: $LOCAL_PROXY_PORT")
            appendLine("  address: 127.0.0.1")
            appendLine("  udp: 'udp'")
            if (mapDnsBlock.isNotEmpty()) {
                appendLine(mapDnsBlock)
            }
            appendLine("misc:")
            appendLine("  task-stack-size: 81920")
            appendLine("  connect-timeout: 5000")
            appendLine("  read-write-timeout: 60000")
            appendLine("  log-level: warn")
        }
    }

    private fun startForegroundNotification(title: String, text: String) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ConnectPhone VPN",
                NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, ConnectPhoneVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.connectphone.app.R.drawable.ic_vpn_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "연결 해제", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    companion object {
        const val TAG = "ConnectPhoneVPN"
        const val LOCAL_PROXY_PORT = 10808
        const val MAPDNS_ADDR = "198.18.0.2"
        const val ACTION_START = "com.connectphone.app.VPN_START"
        const val ACTION_STOP = "com.connectphone.app.VPN_STOP"
        private const val CHANNEL_ID = "connectphone_vpn_channel"
        private const val NOTIF_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, ConnectPhoneVpnService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ConnectPhoneVpnService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}

internal fun buildSingBoxClientConfig(profile: PcProfile, desktopPort: Int? = null): String {
    val root = JSONObject()
    root.put("log", JSONObject().put("level", "info").put("timestamp", true))

    val inbound = JSONObject()
        .put("type", "mixed")
        .put("tag", "mixed-in")
        .put("listen", "127.0.0.1")
        .put("listen_port", ConnectPhoneVpnService.LOCAL_PROXY_PORT)
    if (desktopPort != null) {
        inbound.put("type", "direct").put("network", "tcp")
            .put("listen_port", desktopPort)
            .put("override_address", "10.254.0.1").put("override_port", 18443)
    }
    root.put("inbounds", JSONArray().put(inbound))

    val reality = JSONObject()
        .put("enabled", true)
        .put("public_key", profile.pbk)
        .put("short_id", profile.sid)

    val utls = JSONObject()
        .put("enabled", true)
        .put("fingerprint", "chrome")

    val tls = JSONObject()
        .put("enabled", true)
        .put("server_name", profile.sni)
        .put("utls", utls)
        .put("reality", reality)

    val vless = JSONObject()
        .put("type", "vless")
        .put("tag", "proxy")
        .put("server", profile.activeHost)
        .put("server_port", profile.activePort)
        .put("uuid", profile.uuid)
        .put("flow", "xtls-rprx-vision")
        .put("tls", tls)

    val direct = JSONObject()
        .put("type", "direct")
        .put("tag", "direct")

    root.put("outbounds", JSONArray().put(vless).put(direct))

    // Sniff traffic and reject QUIC (UDP 443) so browsers/apps fall back instantly to fast HTTP/2 TCP over XTLS-Vision
    val rules = JSONArray()
        .put(JSONObject().put("action", "sniff"))
        .put(
            JSONObject()
                .put("network", "udp")
                .put("port", JSONArray().put(443))
                .put("action", "reject")
        )
    if (desktopPort == null) root.put("route", JSONObject().put("rules", rules).put("final", "proxy"))

    return root.toString(2)
}
