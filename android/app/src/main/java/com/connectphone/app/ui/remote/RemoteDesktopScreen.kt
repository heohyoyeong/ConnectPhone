package com.connectphone.app.ui.remote

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connectphone.app.network.PcAgentClient
import com.connectphone.app.ui.theme.*
import com.connectphone.app.vpn.VpnStatus
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun RemoteDesktopScreen(
    vpnStatus: VpnStatus,
    agentClient: PcAgentClient
) {
    var connected by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("연결 대기") }
    var frameBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var trackpadMode by remember { mutableStateOf(false) }
    var qualityPreset by remember { mutableIntStateOf(1) }
    var displayIndex by remember { mutableIntStateOf(0) }
    var showTextDialog by remember { mutableStateOf(false) }
    var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
    var activeWs by remember { mutableStateOf<WebSocket?>(null) }

    fun sendJson(obj: JSONObject) {
        activeWs?.send(obj.toString())
    }

    fun disconnect() {
        activeWs?.close(1000, "User disconnect")
        activeWs = null
        connected = false
        statusText = "연결 종료됨"
    }

    fun connect() {
        disconnect()
        val (w, q, fps) = when (qualityPreset) {
            0 -> Triple(960, 40, 10)
            2 -> Triple(1600, 70, 15)
            else -> Triple(1280, 55, 12)
        }
        statusText = "스트림 연결 중..."
        activeWs = agentClient.openDesktopWebSocket(
            display = displayIndex,
            width = w,
            quality = q,
            fps = fps,
            listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    connected = true
                    statusText = "실시간 스트리밍 중"
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val arr = bytes.toByteArray()
                    val bmp = BitmapFactory.decodeByteArray(arr, 0, arr.size)
                    if (bmp != null) {
                        frameBitmap = bmp.asImageBitmap()
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    connected = false
                    statusText = "오류: ${t.message ?: "연결 실패"}"
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    connected = false
                    statusText = "연결 종료됨"
                }
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose { disconnect() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
    ) {
        // Modern Floating Control Bar
        Surface(
            color = CardDark,
            border = BorderStroke(1.dp, CardBorder),
            shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (connected) GreenOk else TextMuted)
                    )
                    Column {
                        Text("원격 데스크톱", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                        Text(statusText, fontSize = 11.sp, color = if (connected) GreenOk else TextMuted)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ControlPill(
                        label = if (trackpadMode) "트랙패드" else "직접터치",
                        highlighted = trackpadMode
                    ) { trackpadMode = !trackpadMode }

                    ControlPill(
                        label = when (qualityPreset) { 0 -> "절약"; 2 -> "고화질"; else -> "표준" },
                        highlighted = false
                    ) {
                        qualityPreset = (qualityPreset + 1) % 3
                        if (connected) {
                            val (w, q, fps) = when (qualityPreset) {
                                0 -> Triple(960, 40, 10)
                                2 -> Triple(1600, 70, 15)
                                else -> Triple(1280, 55, 12)
                            }
                            sendJson(JSONObject().put("type", "config").put("width", w).put("quality", q).put("fps", fps))
                        }
                    }

                    Button(
                        onClick = { if (connected) disconnect() else connect() },
                        enabled = vpnStatus == VpnStatus.CONNECTED || connected,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (connected) RedDanger else SkyAccent,
                            contentColor = Color(0xFF041220)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(if (connected) "종료" else "연결", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        // Viewport Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF04060B))
                .onSizeChanged { viewSize = it }
                .pointerInput(connected, trackpadMode) {
                    detectTapGestures(
                        onTap = { offset ->
                            if (!connected) return@detectTapGestures
                            if (trackpadMode) {
                                sendJson(JSONObject().put("type", "mouse_btn").put("button", "left").put("action", "click"))
                            } else {
                                val nx = (offset.x / viewSize.width.coerceAtLeast(1)).toDouble()
                                val ny = (offset.y / viewSize.height.coerceAtLeast(1)).toDouble()
                                sendJson(
                                    JSONObject().put("type", "mouse_btn")
                                        .put("button", "left").put("action", "click")
                                        .put("x", nx).put("y", ny)
                                )
                            }
                        },
                        onDoubleTap = { offset ->
                            if (!connected) return@detectTapGestures
                            val obj = JSONObject().put("type", "mouse_btn").put("button", "left").put("action", "double")
                            if (!trackpadMode) {
                                obj.put("x", (offset.x / viewSize.width.coerceAtLeast(1)).toDouble())
                                obj.put("y", (offset.y / viewSize.height.coerceAtLeast(1)).toDouble())
                            }
                            sendJson(obj)
                        },
                        onLongPress = { offset ->
                            if (!connected) return@detectTapGestures
                            val obj = JSONObject().put("type", "mouse_btn").put("button", "right").put("action", "click")
                            if (!trackpadMode) {
                                obj.put("x", (offset.x / viewSize.width.coerceAtLeast(1)).toDouble())
                                obj.put("y", (offset.y / viewSize.height.coerceAtLeast(1)).toDouble())
                            }
                            sendJson(obj)
                        }
                    )
                }
                .pointerInput(connected, trackpadMode) {
                    detectDragGestures { change, dragAmount ->
                        if (!connected) return@detectDragGestures
                        change.consume()
                        if (trackpadMode) {
                            sendJson(
                                JSONObject().put("type", "mouse_rel")
                                    .put("dx", (dragAmount.x * 1.6f).toInt())
                                    .put("dy", (dragAmount.y * 1.6f).toInt())
                            )
                        } else {
                            val pos = change.position
                            val nx = (pos.x / viewSize.width.coerceAtLeast(1)).toDouble().coerceIn(0.0, 1.0)
                            val ny = (pos.y / viewSize.height.coerceAtLeast(1)).toDouble().coerceIn(0.0, 1.0)
                            sendJson(JSONObject().put("type", "mouse_move").put("x", nx).put("y", ny))
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val bmp = frameBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "Remote PC Screen",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                GlassCard(
                    modifier = Modifier.padding(28.dp),
                    cornerRadius = 22.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(SkyAccent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.DesktopWindows,
                                contentDescription = null,
                                tint = SkyAccent,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Text(
                            if (vpnStatus != VpnStatus.CONNECTED) "VPN 연결이 필요합니다" else "원격 화면 준비 완료",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = TextPrimary
                        )
                        Text(
                            if (vpnStatus != VpnStatus.CONNECTED)
                                "VPN 탭에서 PC에 연결한 뒤 원격 화면을 시작할 수 있습니다."
                            else
                                "우측 상단 '연결' 버튼을 누르면 실시간 PC 화면과 마우스·키보드 제어가 시작됩니다.",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Tactile Keycap Shortcut Dock
        Surface(
            color = CardDark,
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                KeyCap("키보드", accent = true) { showTextDialog = true }
                KeyCap("좌클릭") { sendJson(JSONObject().put("type", "mouse_btn").put("button", "left").put("action", "click")) }
                KeyCap("우클릭") { sendJson(JSONObject().put("type", "mouse_btn").put("button", "right").put("action", "click")) }
                KeyCap("휠 ↑") { sendJson(JSONObject().put("type", "mouse_scroll").put("delta", 240)) }
                KeyCap("휠 ↓") { sendJson(JSONObject().put("type", "mouse_scroll").put("delta", -240)) }
                KeyCap("Enter") { sendJson(JSONObject().put("type", "key").put("vk", 0x0D)) }
                KeyCap("Back") { sendJson(JSONObject().put("type", "key").put("vk", 0x08)) }
                KeyCap("Esc") { sendJson(JSONObject().put("type", "key").put("vk", 0x1B)) }
                KeyCap("Win") { sendJson(JSONObject().put("type", "key").put("vk", 0x5B)) }
                KeyCap("Alt+Tab") { sendJson(JSONObject().put("type", "combo").put("vks", JSONArray().put(0x12).put(0x09))) }
                KeyCap("Ctrl+C") { sendJson(JSONObject().put("type", "combo").put("vks", JSONArray().put(0x11).put(0x43))) }
                KeyCap("Ctrl+V") { sendJson(JSONObject().put("type", "combo").put("vks", JSONArray().put(0x11).put(0x56))) }
                KeyCap("모니터전환") {
                    displayIndex = (displayIndex + 1) % 3
                    sendJson(JSONObject().put("type", "config").put("display", displayIndex))
                }
            }
        }
    }

    if (showTextDialog) {
        var textToSend by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            containerColor = CardDark,
            title = { Text("PC로 텍스트 입력", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = textToSend,
                    onValueChange = { textToSend = it },
                    placeholder = { Text("한글 / 영어 / 러시아어 입력 가능") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (textToSend.isNotEmpty()) {
                        sendJson(JSONObject().put("type", "text").put("text", textToSend))
                    }
                    showTextDialog = false
                }) { Text("전송") }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text("닫기") }
            }
        )
    }
}

@Composable
private fun ControlPill(label: String, highlighted: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) SkyAccent.copy(alpha = 0.2f) else BgDark,
        border = BorderStroke(1.dp, if (highlighted) SkyAccent else CardBorder)
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (highlighted) SkyAccent else TextSecondary
        )
    }
}

@Composable
private fun KeyCap(label: String, accent: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (accent) SkyAccent.copy(alpha = 0.18f) else BgDark,
        border = BorderStroke(1.dp, if (accent) SkyAccent.copy(alpha = 0.55f) else CardBorder)
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (accent) SkyAccent else TextPrimary
        )
    }
}
