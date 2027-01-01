package com.connectphone.app.ui.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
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

    // Smooth breathing pulse for the VPN orb
    val infiniteTransition = rememberInfiniteTransition(label = "vpnPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (vpnStats.status == VpnStatus.CONNECTING) 850 else 2200,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    val isConnected = vpnStats.status == VpnStatus.CONNECTED
    val isConnecting = vpnStats.status == VpnStatus.CONNECTING
    val accentColor = when (vpnStats.status) {
        VpnStatus.CONNECTED -> GreenOk
        VpnStatus.CONNECTING -> AmberWarn
        VpnStatus.ERROR -> RedDanger
        VpnStatus.DISCONNECTED -> SkyAccent
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.14f),
                        BgDark,
                        BgDark
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Brand Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(IndigoGradient),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = Color(0xFF041220),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            "ConnectPhone",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimary,
                            letterSpacing = (-0.4).sp
                        )
                        Text(
                            "VLESS • XTLS-REALITY",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SkyAccent,
                            letterSpacing = 0.8.sp
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassIconButton(
                        icon = Icons.Rounded.ContentPaste,
                        contentDescription = "코드 붙여넣기",
                        onClick = { showPasteDialog = true }
                    )
                    GlassIconButton(
                        icon = Icons.Rounded.QrCodeScanner,
                        contentDescription = "QR 스캔",
                        onClick = onScanQr,
                        tint = SkyAccent
                    )
                }
            }

            // Hero VPN Power Orb Card
            GlassCard(
                borderColor = if (isConnected) GreenOk.copy(alpha = 0.45f) else CardBorder,
                cornerRadius = 26.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val statusLabel = when (vpnStats.status) {
                        VpnStatus.CONNECTED -> if (vpnStats.activeEndpoint.endsWith(":443")) "보조 경로 연결됨 · 443" else "PC 터널 연결됨"
                        VpnStatus.CONNECTING -> if (vpnStats.errorMessage == null) "터널 응답 확인 중…" else "연결 재확인 중"
                        VpnStatus.ERROR -> "연결 오류 발생"
                        VpnStatus.DISCONNECTED -> "연결 대기 중"
                    }
                    StatusPill(label = statusLabel, dotColor = accentColor)

                    // Multi-ring animated VPN Orb
                    Box(
                        modifier = Modifier.size(182.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        // Outer breathing aura
                        Box(
                            modifier = Modifier
                                .size(176.dp)
                                .scale(if (isConnected || isConnecting) pulseScale else 1f)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(
                                            accentColor.copy(alpha = 0.28f),
                                            accentColor.copy(alpha = 0.04f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )

                        // Middle crisp ring
                        Box(
                            modifier = Modifier
                                .size(142.dp)
                                .clip(CircleShape)
                                .background(BgElevated)
                                .border(
                                    width = 2.dp,
                                    brush = if (isConnected) ConnectedGradient else IndigoGradient,
                                    shape = CircleShape
                                )
                                .clickable(enabled = profile != null) { onToggleVpn() },
                            contentAlignment = Alignment.Center
                        ) {
                            // Inner glowing core button
                            Box(
                                modifier = Modifier
                                    .size(112.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isConnected) ConnectedGradient
                                        else if (profile != null) IndigoGradient
                                        else Brush.linearGradient(listOf(CardBorder, CardBorder))
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = Icons.Rounded.PowerSettingsNew,
                                        contentDescription = "VPN Toggle",
                                        tint = if (profile != null) Color(0xFF041220) else TextMuted,
                                        modifier = Modifier.size(44.dp)
                                    )
                                    Text(
                                        text = if (isConnected) "ON" else if (isConnecting) "..." else "CONNECT",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 1.sp,
                                        color = if (profile != null) Color(0xFF041220) else TextMuted
                                    )
                                }
                            }
                        }
                    }

                    if (profile == null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                "PC와 페어링하면 바로 VPN을 켤 수 있습니다",
                                fontSize = 13.sp,
                                color = TextMuted
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = onScanQr,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = SkyAccent)
                                ) {
                                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("QR 스캔하기", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { showPasteDialog = true },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, CardBorderBright)
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("코드 입력")
                                }
                            }
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                profile.name,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                            Text(
                                vpnStats.activeEndpoint.ifBlank { "${profile.activeHost}:${profile.activePort}" },
                                fontSize = 12.sp,
                                color = TextMuted
                            )
                        }
                    }

                    vpnStats.errorMessage?.let { err ->
                        Surface(
                            color = RedDanger.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, RedDanger.copy(alpha = 0.35f))
                        ) {
                            Text(
                                err,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                fontSize = 12.sp,
                                color = Color(0xFFFDA4AF)
                            )
                        }
                    }

                    // Live Traffic Stats when connected
                    if (isConnected) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(BgDark)
                                .padding(vertical = 14.dp, horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            TrafficColumn(
                                icon = Icons.Rounded.ArrowDownward,
                                iconColor = TealAccent,
                                label = "다운로드",
                                speed = formatSpeed(vpnStats.rxSpeedBps),
                                total = formatBytes(vpnStats.rxBytes)
                            )
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(44.dp)
                                    .background(CardBorder)
                            )
                            TrafficColumn(
                                icon = Icons.Rounded.ArrowUpward,
                                iconColor = IndigoAccent,
                                label = "업로드",
                                speed = formatSpeed(vpnStats.txSpeedBps),
                                total = formatBytes(vpnStats.txBytes)
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        pingLoading = true
                                        pingStatus = null
                                        runCatching {
                                            agentClient.verifyPc()
                                            agentClient.verifyWeb()
                                        }
                                            .onSuccess { web ->
                                                pingStatus = if (web) "PC 및 외부 HTTPS 정상 · 웹이 안 열리면 웹 호환 모드를 켜세요."
                                                else "PC 응답 정상 · 외부 HTTPS 확인 실패"
                                            }
                                            .onFailure { e ->
                                                pingStatus = "응답 실패: ${e.message}"
                                            }
                                        pingLoading = false
                                    }
                                },
                                enabled = !pingLoading,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, CardBorderBright)
                            ) {
                                Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (pingLoading) "확인 중…" else "PC 및 웹 연결 확인", fontSize = 12.sp)
                            }
                        }

                        pingStatus?.let {
                            Text(
                                it,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (it.startsWith("PC 및 외부 HTTPS 정상")) GreenOk else AmberWarn
                            )
                        }
                    }
                }
            }

            // Connection Mode & Route Card
            if (profile != null) {
                GlassCard {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Tune, contentDescription = null, tint = SkyAccent, modifier = Modifier.size(18.dp))
                                Text("터널 모드 & 경로", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                            }
                            TextButton(onClick = { showEditDialog = true }) {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("편집", fontSize = 12.sp)
                            }
                        }

                        Text("트래픽 라우팅", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = TextMuted)
                        SegmentedToggle(
                            options = listOf("전체 인터넷 VPN", "PC·로컬망 전용"),
                            selectedIndex = if (profile.vpnMode == VpnMode.FULL_GATEWAY) 0 else 1,
                            onSelect = { idx ->
                                onSaveProfile(
                                    profile.copy(vpnMode = if (idx == 0) VpnMode.FULL_GATEWAY else VpnMode.LOCAL_ONLY)
                                )
                            }
                        )

                        Text("접속 경로", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = TextMuted)
                        SegmentedToggle(
                            options = listOf("외부망 · 해외 Wi-Fi", "PC와 같은 공유기"),
                            selectedIndex = if (!profile.useLanEndpoint) 0 else 1,
                            onSelect = { idx ->
                                onSaveProfile(profile.copy(useLanEndpoint = idx == 1))
                            }
                        )
                        if (profile.vpnMode == VpnMode.FULL_GATEWAY) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("웹 호환 모드", color = TextPrimary, fontSize = 14.sp)
                                    Text("특정 Wi-Fi에서 웹이 열리지 않을 때 켜세요. 지원 앱은 PC를 통해 주소를 조회합니다.",
                                        color = TextMuted, fontSize = 12.sp)
                                }
                                Switch(
                                    checked = profile.webCompatibility,
                                    onCheckedChange = { onSaveProfile(profile.copy(webCompatibility = it)) }
                                )
                            }
                        }
                        if (isConnected || isConnecting) {
                            Text("설정을 변경한 뒤 VPN을 껐다가 다시 켜세요.", color = AmberWarn, fontSize = 12.sp)
                        }
                    }
                }

                // Direct Wake-on-LAN Quick Card (always works even when PC is OFF)
                if (profile.mac.isNotBlank()) {
                    GlassCard(borderColor = AmberWarn.copy(alpha = 0.35f)) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(AmberWarn.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.Bolt,
                                            contentDescription = null,
                                            tint = AmberWarn,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Column {
                                        Text("꺼진 PC 깨우기", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                                        Text("WoL • ${profile.mac}", fontSize = 11.sp, color = TextMuted)
                                    }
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
                                    enabled = !wolSending,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AmberWarn,
                                        contentColor = Color(0xFF1A1000)
                                    )
                                ) {
                                    Text(if (wolSending) "전송 중" else "PC 켜기", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }

                            wolStatus?.let {
                                Text(
                                    it,
                                    fontSize = 11.sp,
                                    color = if (it.startsWith("전송 완료")) GreenOk else AmberWarn
                                )
                            }
                        }
                    }
                }
            }

            feedbackMsg?.let {
                Text(it, color = TealAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }

            Spacer(Modifier.height(12.dp))
        }
    }

    if (showPasteDialog) {
        var uriText by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            containerColor = CardDark,
            title = { Text("페어링 코드 입력", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("PC 대시보드에서 복사한 connectphone://pair?... 코드를 붙여넣으세요.", fontSize = 13.sp, color = TextSecondary)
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
            containerColor = CardDark,
            title = { Text("서버 주소 및 WoL 편집", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
private fun GlassIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = TextPrimary
) {
    Surface(
        onClick = onClick,
        color = CardDark,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.size(42.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun TrafficColumn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconColor: Color,
    label: String,
    speed: String,
    total: String
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 11.sp, color = TextMuted)
        }
        Text(speed, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
        Text("누적 $total", fontSize = 11.sp, color = TextMuted)
    }
}
