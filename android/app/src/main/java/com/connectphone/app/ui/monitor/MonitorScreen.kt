package com.connectphone.app.ui.monitor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connectphone.app.data.PcProfile
import com.connectphone.app.data.SystemMetrics
import com.connectphone.app.network.PcAgentClient
import com.connectphone.app.network.WolSender
import com.connectphone.app.ui.theme.*
import com.connectphone.app.vpn.VpnStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun MonitorScreen(
    profile: PcProfile?,
    vpnStatus: VpnStatus,
    agentClient: PcAgentClient
) {
    val scope = rememberCoroutineScope()
    var metrics by remember { mutableStateOf<SystemMetrics?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var cmdInput by remember { mutableStateOf("hostname; ipconfig | Select-String IPv4") }
    var cmdOutput by remember { mutableStateOf("") }
    var cmdRunning by remember { mutableStateOf(false) }
    var wolMac by remember(profile?.mac) { mutableStateOf(profile?.mac.orEmpty()) }
    var confirmPowerAction by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(vpnStatus) {
        if (vpnStatus != VpnStatus.CONNECTED) {
            metrics = null
            return@LaunchedEffect
        }
        while (isActive) {
            runCatching { agentClient.getMetrics() }
                .onSuccess { metrics = it }
            delay(2500)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column {
            Text("PC 상태 & 원격 관리", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
            Text("리소스 모니터링 • 전원 제어 • Wake-on-LAN • 콘솔", fontSize = 11.sp, color = TextMuted)
        }

        // Direct Wake-on-LAN Card (always accessible even when PC is OFF)
        GlassCard(borderColor = AmberWarn.copy(alpha = 0.35f)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = AmberWarn, modifier = Modifier.size(20.dp))
                    Text("Wake-on-LAN (꺼진 PC 깨우기)", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                }
                Text(
                    "PC가 꺼져 있을 때도 VPN 없이 스마트폰에서 직접 UDP 매직 패킷을 전송합니다.",
                    fontSize = 12.sp,
                    color = TextMuted
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wolMac,
                        onValueChange = { wolMac = it },
                        label = { Text("MAC 주소") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                statusMsg = "WoL 매직 패킷 전송 중..."
                                val extHost = profile?.host?.takeIf { it.isNotBlank() }
                                val wolPort = profile?.wolPort ?: 9
                                runCatching {
                                    val report = WolSender.sendDirectWol(
                                        macAddress = wolMac,
                                        externalHost = extHost,
                                        wolPort = wolPort,
                                        includeLanBroadcast = true
                                    )
                                    if (vpnStatus == VpnStatus.CONNECTED) {
                                        runCatching { agentClient.sendWol(wolMac) }
                                    }
                                    report
                                }.onSuccess { report ->
                                    statusMsg = "WoL 전송 완료: ${report.sentTargets.joinToString(", ")}"
                                }.onFailure { statusMsg = "WoL 실패: ${it.message}" }
                            }
                        },
                        enabled = wolMac.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberWarn,
                            contentColor = Color(0xFF1A1000)
                        )
                    ) { Text("깨우기", fontWeight = FontWeight.Bold) }
                }
                statusMsg?.let { Text(it, fontSize = 12.sp, color = GreenOk) }
            }
        }

        if (vpnStatus != VpnStatus.CONNECTED) {
            GlassCard {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = SkyAccent)
                    Text(
                        "VPN이 연결되면 실시간 CPU/메모리 게이지, 전원 제어, 원격 PowerShell 콘솔이 활성화됩니다.",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
            return
        }

        // System Metrics Card with Circular Gauges
        GlassCard {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val m = metrics
                if (m == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = SkyAccent)
                        Text("PC 시스템 정보 불러오는 중...", color = TextMuted, fontSize = 13.sp)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(m.machineName, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)
                        StatusPill(label = "가동 ${formatUptime(m.uptimeSeconds)}", dotColor = GreenOk)
                    }

                    // Dual Donut Rings for CPU & RAM
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        CircularGauge(
                            label = "CPU",
                            percent = m.cpuPercent.toFloat(),
                            subtitle = "프로세서",
                            color = if (m.cpuPercent > 85) RedDanger else SkyAccent
                        )
                        CircularGauge(
                            label = "RAM",
                            percent = m.memoryUsedPercent.toFloat(),
                            subtitle = "${formatBytes(m.memoryUsedBytes)} / ${formatBytes(m.memoryTotalBytes)}",
                            color = if (m.memoryUsedPercent > 85) RedDanger else TealAccent
                        )
                    }

                    // Network & Battery Strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(BgDark)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("↓ ${formatSpeed(m.netRxBytesPerSec)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TealAccent)
                        Text("↑ ${formatSpeed(m.netTxBytesPerSec)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = IndigoAccent)
                        if (m.hasBattery) {
                            Text(
                                "배터리 ${m.batteryPercent}%",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GreenOk
                            )
                        }
                    }

                    // Disks
                    m.disks.forEach { d ->
                        MetricBar(
                            "디스크 ${d.name} (${d.label})",
                            "${formatBytes(d.freeBytes)} 여유 / ${formatBytes(d.totalBytes)}",
                            (d.usedPercent / 100.0).toFloat()
                        )
                    }
                }
            }
        }

        // Power Control 2x2 Action Tiles
        GlassCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("전원 제어", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PowerTile("화면 잠금", Icons.Rounded.Lock, SkyAccent, Modifier.weight(1f)) {
                        scope.launch {
                            runCatching { agentClient.powerAction("lock") }
                                .onSuccess { statusMsg = "PC 화면을 잠갔습니다." }
                                .onFailure { statusMsg = "실패: ${it.message}" }
                        }
                    }
                    PowerTile("절전 모드", Icons.Rounded.Bedtime, IndigoAccent, Modifier.weight(1f)) {
                        confirmPowerAction = "sleep" to "절전 모드로 전환"
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PowerTile("재부팅", Icons.Rounded.RestartAlt, AmberWarn, Modifier.weight(1f)) {
                        confirmPowerAction = "restart" to "재부팅"
                    }
                    PowerTile("PC 종료", Icons.Rounded.PowerSettingsNew, RedDanger, Modifier.weight(1f)) {
                        confirmPowerAction = "shutdown" to "종료"
                    }
                }
            }
        }

        // Local Services Info Card
        if (profile != null && profile.lanHost.isNotBlank()) {
            GlassCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Lan, contentDescription = null, tint = TealAccent, modifier = Modifier.size(18.dp))
                        Text("로컬 서비스 접속 주소", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                    }
                    Text("• RDP 원격 데스크톱:  ${profile.lanHost}:3389", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = TextSecondary)
                    Text("• SSH 터미널:  ssh user@${profile.lanHost}", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = TextSecondary)
                    Text("• 로컬 웹서비스:  http://${profile.lanHost}:<포트>", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = TextSecondary)
                }
            }
        }

        // Remote PowerShell Terminal Card
        GlassCard {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, tint = GreenOk, modifier = Modifier.size(18.dp))
                    Text("원격 PowerShell 콘솔", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                }
                OutlinedTextField(
                    value = cmdInput,
                    onValueChange = { cmdInput = it },
                    prefix = { Text("PS > ", color = GreenOk, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        scope.launch {
                            cmdRunning = true
                            cmdOutput = "실행 중..."
                            runCatching { agentClient.runCommand(cmdInput) }
                                .onSuccess { r ->
                                    cmdOutput = buildString {
                                        append("[Exit ${r.exitCode}${if (r.timedOut) " TIMEOUT" else ""}]\n")
                                        if (r.stdout.isNotBlank()) append(r.stdout)
                                        if (r.stderr.isNotBlank()) append("\n[STDERR]\n").append(r.stderr)
                                    }
                                }
                                .onFailure { cmdOutput = "오류: ${it.message}" }
                            cmdRunning = false
                        }
                    },
                    enabled = !cmdRunning && cmdInput.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SkyAccent, contentColor = Color(0xFF041220))
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (cmdRunning) "실행 중..." else "명령 실행", fontWeight = FontWeight.Bold)
                }

                if (cmdOutput.isNotBlank()) {
                    Surface(
                        color = Color(0xFF050810),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            cmdOutput,
                            modifier = Modifier.padding(12.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFFA7F3D0)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    confirmPowerAction?.let { (action, label) ->
        AlertDialog(
            onDismissRequest = { confirmPowerAction = null },
            containerColor = CardDark,
            title = { Text("전원 작업 확인", fontWeight = FontWeight.Bold) },
            text = { Text("정말로 PC를 $label 하시겠습니까?") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = RedDanger),
                    onClick = {
                        scope.launch {
                            runCatching { agentClient.powerAction(action) }
                                .onSuccess { statusMsg = "PC $label 요청을 보냈습니다." }
                                .onFailure { statusMsg = "실패: ${it.message}" }
                        }
                        confirmPowerAction = null
                    }
                ) { Text("확인") }
            },
            dismissButton = {
                TextButton(onClick = { confirmPowerAction = null }) { Text("취소") }
            }
        )
    }
}

@Composable
private fun CircularGauge(
    label: String,
    percent: Float,
    subtitle: String,
    color: Color
) {
    val clamped = percent.coerceIn(0f, 100f)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(modifier = Modifier.size(104.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = BgDark,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    style = stroke
                )
                drawArc(
                    color = color,
                    startAngle = 135f,
                    sweepAngle = 270f * (clamped / 100f),
                    useCenter = false,
                    style = stroke
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${clamped.toInt()}%", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color)
            }
        }
        Text(subtitle, fontSize = 10.sp, color = TextMuted)
    }
}

@Composable
private fun PowerTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        color = tint.copy(alpha = 0.11f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        }
    }
}

@Composable
private fun MetricBar(label: String, detail: String, progress: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextSecondary)
            Text(detail, fontSize = 11.sp, color = TextMuted)
        }
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = if (progress > 0.85f) RedDanger else SkyAccent,
            trackColor = BgDark
        )
    }
}
