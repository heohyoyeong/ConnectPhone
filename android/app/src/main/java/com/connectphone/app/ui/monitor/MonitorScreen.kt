package com.connectphone.app.ui.monitor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("PC 상태 & 원격 관리", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)

        // Direct Wake-on-LAN Card (always available even when VPN is disconnected / PC is OFF)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            border = BorderStroke(1.dp, CardBorder),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Wake-on-LAN (꺼진 PC 깨우기)", fontWeight = FontWeight.SemiBold, color = SkyAccent)
                Text(
                    "PC가 꺼져 있을 때는 VPN 없이 스마트폰에서 직접 UDP 매직 패킷을 전송합니다.",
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
                                    // If VPN is connected, also trigger LAN broadcast from PC agent for other LAN PCs
                                    if (vpnStatus == VpnStatus.CONNECTED) {
                                        runCatching { agentClient.sendWol(wolMac) }
                                    }
                                    report
                                }.onSuccess { report ->
                                    statusMsg = "WoL 전송 완료: ${report.sentTargets.joinToString(", ")}"
                                }.onFailure { statusMsg = "WoL 실패: ${it.message}" }
                            }
                        },
                        enabled = wolMac.isNotBlank()
                    ) { Text("깨우기") }
                }
                statusMsg?.let { Text(it, fontSize = 12.sp, color = GreenOk) }
            }
        }

        if (vpnStatus != VpnStatus.CONNECTED) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardDark),
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Text(
                    "VPN이 연결되면 실시간 CPU/메모리/디스크 모니터링, 전원 종료/잠금, 원격 명령을 사용할 수 있습니다.",
                    modifier = Modifier.padding(16.dp),
                    color = TextMuted,
                    fontSize = 13.sp
                )
            }
            return
        }

        // System Metrics Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            border = BorderStroke(1.dp, CardBorder),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val m = metrics
                if (m == null) {
                    Text("시스템 정보 불러오는 중...", color = TextMuted)
                } else {
                    Text("${m.machineName}  •  가동 ${formatUptime(m.uptimeSeconds)}", fontWeight = FontWeight.SemiBold, color = SkyAccent)
                    MetricBar("CPU 사용률", "${m.cpuPercent}%", (m.cpuPercent / 100.0).toFloat())
                    MetricBar(
                        "메모리",
                        "${formatBytes(m.memoryUsedBytes)} / ${formatBytes(m.memoryTotalBytes)} (${m.memoryUsedPercent}%)",
                        (m.memoryUsedPercent / 100.0).toFloat()
                    )
                    Text(
                        "PC 네트워크: ↓ ${formatSpeed(m.netRxBytesPerSec)}  |  ↑ ${formatSpeed(m.netTxBytesPerSec)}",
                        fontSize = 12.sp,
                        color = TextMuted
                    )
                    if (m.hasBattery) {
                        Text(
                            "배터리: ${m.batteryPercent}% (${if (m.isCharging) "충전 중" else "배터리 사용"})",
                            fontSize = 12.sp,
                            color = GreenOk
                        )
                    }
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

        // Power Control Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            border = BorderStroke(1.dp, CardBorder),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("전원 제어", fontWeight = FontWeight.SemiBold, color = SkyAccent)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                runCatching { agentClient.powerAction("lock") }
                                    .onSuccess { statusMsg = "PC 화면을 잠갔습니다." }
                                    .onFailure { statusMsg = "실패: ${it.message}" }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("잠금", fontSize = 12.sp) }

                    FilledTonalButton(
                        onClick = { confirmPowerAction = "sleep" to "절전 모드로 전환" },
                        modifier = Modifier.weight(1f)
                    ) { Text("절전", fontSize = 12.sp) }

                    FilledTonalButton(
                        onClick = { confirmPowerAction = "restart" to "재부팅" },
                        modifier = Modifier.weight(1f)
                    ) { Text("재부팅", fontSize = 12.sp) }

                    Button(
                        onClick = { confirmPowerAction = "shutdown" to "종료" },
                        colors = ButtonDefaults.buttonColors(containerColor = RedDanger),
                        modifier = Modifier.weight(1f)
                    ) { Text("종료", fontSize = 12.sp) }
                }
            }
        }

        // Local Services Info Card (SSH, RDP, Web)
        if (profile != null && profile.lanHost.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = CardDark),
                border = BorderStroke(1.dp, CardBorder),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("로컬 서비스 접속 주소 (VPN 연결 중)", fontWeight = FontWeight.SemiBold, color = SkyAccent)
                    Text("• 원격 데스크톱 (RDP): ${profile.lanHost}:3389", fontSize = 13.sp, color = TextPrimary)
                    Text("• SSH 터미널: ssh user@${profile.lanHost}", fontSize = 13.sp, color = TextPrimary)
                    Text("• 로컬 웹서비스: http://${profile.lanHost}:<포트>", fontSize = 13.sp, color = TextPrimary)
                    Text("VPN이 켜져 있으면 폰의 RDP/SSH/브라우저 앱에서 위 주소로 직접 접속됩니다.", fontSize = 11.sp, color = TextMuted)
                }
            }
        }

        // Remote PowerShell Command Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardDark),
            border = BorderStroke(1.dp, CardBorder),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("원격 명령 실행 (PowerShell)", fontWeight = FontWeight.SemiBold, color = SkyAccent)
                OutlinedTextField(
                    value = cmdInput,
                    onValueChange = { cmdInput = it },
                    label = { Text("명령어 입력") },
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
                                        append("[ExitCode: ${r.exitCode}${if (r.timedOut) " TIMEOUT" else ""}]\n")
                                        if (r.stdout.isNotBlank()) append(r.stdout)
                                        if (r.stderr.isNotBlank()) append("\n[STDERR]\n").append(r.stderr)
                                    }
                                }
                                .onFailure { cmdOutput = "오류: ${it.message}" }
                            cmdRunning = false
                        }
                    },
                    enabled = !cmdRunning && cmdInput.isNotBlank()
                ) {
                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (cmdRunning) "실행 중..." else "명령 실행")
                }

                if (cmdOutput.isNotBlank()) {
                    Surface(
                        color = BgDark,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            cmdOutput,
                            modifier = Modifier.padding(10.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = TextPrimary
                        )
                    }
                }
            }
        }
    }

    confirmPowerAction?.let { (action, label) ->
        AlertDialog(
            onDismissRequest = { confirmPowerAction = null },
            title = { Text("전원 작업 확인") },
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
private fun MetricBar(label: String, detail: String, progress: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 12.sp, color = TextMuted)
            Text(detail, fontSize = 12.sp, color = TextPrimary)
        }
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
            color = if (progress > 0.85f) RedDanger else SkyAccent,
            trackColor = BgDark
        )
    }
}
