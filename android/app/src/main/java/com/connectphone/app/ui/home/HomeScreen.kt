package com.connectphone.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connectphone.app.data.PairingParser
import com.connectphone.app.data.PcProfile
import com.connectphone.app.data.VpnMode
import com.connectphone.app.network.PcAgentClient
import com.connectphone.app.network.WolSender
import com.connectphone.app.ui.theme.*
import com.connectphone.app.vpn.VpnStats
import com.connectphone.app.vpn.VpnStatus
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    profile: PcProfile?,
    vpnStats: VpnStats,
    agentClient: PcAgentClient,
    onToggleVpn: () -> Unit,
    onScanQr: () -> Unit,
    onSaveProfile: (PcProfile) -> Unit
) {
    val scope = rememberCoroutineScope()
    var showPasteDialog by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }
    var pingStatus by remember { mutableStateOf<String?>(null) }
    var pingLoading by remember { mutableStateOf(false) }
    var wolStatus by remember { mutableStateOf<String?>(null) }
    var wolSending by remember { mutableStateOf(false) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("ConnectPhone", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Text("VLESS + XTLS-Reality (TLS 1.3)", fontSize = 12.sp, color = SkyAccent)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton(onClick = { showPasteDialog = true }) {
                    Icon(Icons.Default.ContentPaste, contentDescription = "코드 붙여넣기")
                }
                FilledTonalIconButton(onClick = onScanQr) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = "QR 스캔")
                }
            }
        }

        // Big VPN Power Button Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            border = BorderStroke(1.dp, CardBorder),
            shape = RoundedCornerShape(18.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val (ringColor, statusText) = when (vpnStats.status) {
                    VpnStatus.CONNECTED -> GreenOk to "VPN 연결됨"
                    VpnStatus.CONNECTING -> AmberWarn to "연결 중..."
                    VpnStatus.ERROR -> RedDanger to "연결 오류"
                    VpnStatus.DISCONNECTED -> CardBorder to "연결 안 됨"
                }

                Box(
                    modifier = Modifier
                        .size(136.dp)
                        .clip(CircleShape)
                        .background(ringColor.copy(alpha = 0.16f))
                        .clickable(enabled = profile != null) { onToggleVpn() },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .clip(CircleShape)
                            .background(if (vpnStats.status == VpnStatus.CONNECTED) GreenOk else SkyAccent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PowerSettingsNew,
                            contentDescription = "VPN Toggle",
                            tint = BgDark,
                            modifier = Modifier.size(48.dp)
                        )
                    }
                }

                Text(statusText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

                if (profile == null) {
                    Text(
                        "먼저 PC 대시보드(http://127.0.0.1:18443)의 QR 코드를 스캔하세요.",
                        fontSize = 13.sp,
                        color = TextMuted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onScanQr) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("QR 스캔하기")
                        }
                        OutlinedButton(onClick = { showPasteDialog = true }) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("코드 붙여넣기")
                        }
                    }
                } else {
                    Text(
                        "${profile.name} • ${profile.activeHost}:${profile.activePort}",
                        fontSize = 13.sp,
                        color = TextMuted
                    )
                }

                vpnStats.errorMessage?.let { err ->
                    Text(err, fontSize = 12.sp, color = RedDanger)
                }

                if (vpnStats.status == VpnStatus.CONNECTED) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        StatBadge("다운로드", formatSpeed(vpnStats.rxSpeedBps), formatBytes(vpnStats.rxBytes))
                        StatBadge("업로드", formatSpeed(vpnStats.txSpeedBps), formatBytes(vpnStats.txBytes))
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                pingLoading = true
                                pingStatus = null
                                runCatching { agentClient.ping() }
                                    .onSuccess { p ->
                                        pingStatus = "PC 응답 정상 (${p.machineName}, LAN: ${p.lanIp})"
                                    }
                                    .onFailure { e ->
                                        pingStatus = "PC 응답 실패: ${e.message}"
                                    }
                                pingLoading = false
                            }
                        },
                        enabled = !pingLoading
                    ) {
                        Icon(Icons.Default.NetworkPing, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (pingLoading) "확인 중..." else "PC 연결 테스트 (Ping)")
                    }

                    pingStatus?.let {
                        Text(it, fontSize = 12.sp, color = if (it.contains("정상")) GreenOk else AmberWarn)
                    }
                }
            }
        }

        // Profile Options Card
        if (profile != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardDark),
                border = BorderStroke(1.dp, CardBorder),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("연결 모드 & 경로", fontWeight = FontWeight.SemiBold, color = SkyAccent)
                        TextButton(onClick = { showEditDialog = true }) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("서버 편집")
                        }
                    }

                    Text("VPN 트래픽 모드", fontSize = 12.sp, color = TextMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = profile.vpnMode == VpnMode.FULL_GATEWAY,
                            onClick = { onSaveProfile(profile.copy(vpnMode = VpnMode.FULL_GATEWAY)) },
                            label = { Text("전체 인터넷 VPN") }
                        )
                        FilterChip(
                            selected = profile.vpnMode == VpnMode.LOCAL_ONLY,
                            onClick = { onSaveProfile(profile.copy(vpnMode = VpnMode.LOCAL_ONLY)) },
                            label = { Text("PC·로컬망 전용") }
                        )
                    }

                    Text("접속 경로", fontSize = 12.sp, color = TextMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !profile.useLanEndpoint,
                            onClick = { onSaveProfile(profile.copy(useLanEndpoint = false)) },
                            label = { Text("외부망 (해외/5G)") }
                        )
                        FilterChip(
                            selected = profile.useLanEndpoint,
                            onClick = { onSaveProfile(profile.copy(useLanEndpoint = true)) },
                            label = { Text("같은 Wi-Fi (LAN)") }
                        )
                    }

                    Text(
                        "SNI 위장: ${profile.sni}  •  변경 시 VPN 재연결 후 적용됩니다.",
                        fontSize = 11.sp,
                        color = TextMuted
                    )
                }
            }

            // Direct Wake-on-LAN Card (works even when PC is powered OFF and VPN is disconnected!)
            if (profile.mac.isNotBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = CardDark),
                    border = BorderStroke(1.dp, CardBorder),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("꺼진 PC 깨우기 (Wake-on-LAN)", fontWeight = FontWeight.SemiBold, color = SkyAccent)
                                Text("MAC: ${profile.mac} • VPN 없이 직접 전송", fontSize = 11.sp, color = TextMuted)
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        wolSending = true
                                        wolStatus = "매직 패킷 전송 중..."
                                        runCatching {
                                            val extHost = if (!profile.useLanEndpoint && profile.host.isNotBlank()) profile.host else null
                                            WolSender.sendDirectWol(
                                                macAddress = profile.mac,
                                                externalHost = extHost,
                                                wolPort = profile.wolPort,
                                                includeLanBroadcast = true
                                            )
                                        }.onSuccess { report ->
                                            wolStatus = if (report.sentTargets.isNotEmpty()) {
                                                "전송 완료 (${report.sentTargets.joinToString(", ")})"
                                            } else {
                                                "전송 실패: ${report.errors.joinToString("; ")}"
                                            }
                                        }.onFailure { e ->
                                            wolStatus = "오류: ${e.message}"
                                        }
                                        wolSending = false
                                    }
                                },
                                enabled = !wolSending
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (wolSending) "전송 중..." else "PC 켜기")
                            }
                        }
                        wolStatus?.let {
                            Text(it, fontSize = 11.sp, color = if (it.startsWith("전송 완료")) GreenOk else AmberWarn)
                        }
                    }
                }
            }
        }

        feedbackMsg?.let {
            Text(it, color = SkyAccent, fontSize = 13.sp)
        }
    }

    if (showPasteDialog) {
        var uriText by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text("페어링 코드 붙여넣기") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PC 대시보드에서 복사한 connectphone://pair?... 코드를 붙여넣으세요.", fontSize = 13.sp)
                    OutlinedTextField(
                        value = uriText,
                        onValueChange = { uriText = it },
                        placeholder = { Text("connectphone://pair?data=...") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    err?.let { Text(it, color = RedDanger, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    runCatching { PairingParser.parseUri(uriText) }
                        .onSuccess {
                            onSaveProfile(it)
                            feedbackMsg = "${it.name} 페어링 완료!"
                            showPasteDialog = false
                        }
                        .onFailure { err = it.message ?: "파싱 오류" }
                }) { Text("등록") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("취소") }
            }
        )
    }

    if (showEditDialog && profile != null) {
        var host by remember { mutableStateOf(profile.host) }
        var port by remember { mutableStateOf(profile.port.toString()) }
        var lanHost by remember { mutableStateOf(profile.lanHost) }
        var lanPort by remember { mutableStateOf(profile.lanPort.toString()) }
        var sni by remember { mutableStateOf(profile.sni) }
        var mac by remember { mutableStateOf(profile.mac) }
        var wolPort by remember { mutableStateOf(profile.wolPort.toString()) }

        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("서버 주소 및 WoL 편집") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("외부 호스트 (공인 IP / DDNS)") })
                    OutlinedTextField(value = port, onValueChange = { port = it }, label = { Text("외부 VPN 포트 (예: 443 / 8443)") })
                    OutlinedTextField(value = lanHost, onValueChange = { lanHost = it }, label = { Text("내부 LAN IP") })
                    OutlinedTextField(value = lanPort, onValueChange = { lanPort = it }, label = { Text("내부 LAN 포트") })
                    OutlinedTextField(value = sni, onValueChange = { sni = it }, label = { Text("Reality SNI") })
                    OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("PC MAC 주소 (WoL)") })
                    OutlinedTextField(value = wolPort, onValueChange = { wolPort = it }, label = { Text("외부 WoL UDP 포트 (기본 9)") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    onSaveProfile(
                        profile.copy(
                            host = host.trim(),
                            port = port.toIntOrNull() ?: profile.port,
                            lanHost = lanHost.trim(),
                            lanPort = lanPort.toIntOrNull() ?: profile.lanPort,
                            sni = sni.trim().ifBlank { profile.sni },
                            mac = mac.trim(),
                            wolPort = wolPort.toIntOrNull() ?: profile.wolPort
                        )
                    )
                    showEditDialog = false
                }) { Text("저장") }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) { Text("취소") }
            }
        )
    }
}

@Composable
private fun StatBadge(label: String, speed: String, total: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 11.sp, color = TextMuted)
        Text(speed, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = SkyAccent)
        Text(total, fontSize = 11.sp, color = TextMuted)
    }
}
