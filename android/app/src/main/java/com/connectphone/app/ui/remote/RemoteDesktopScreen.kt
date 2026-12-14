package com.connectphone.app.ui.remote

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    var statusText by remember { mutableStateOf("대기 중") }
    var frameBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var trackpadMode by remember { mutableStateOf(false) }
    var qualityPreset by remember { mutableIntStateOf(1) } // 0=저, 1=중, 2=고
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
        statusText = "연결 해제됨"
    }

    fun connect() {
        disconnect()
        val (w, q, fps) = when (qualityPreset) {
            0 -> Triple(960, 40, 10)
            2 -> Triple(1600, 70, 15)
            else -> Triple(1280, 55, 12)
        }
        statusText = "화면 스트림 연결 중..."
        activeWs = agentClient.openDesktopWebSocket(
            display = displayIndex,
            width = w,
            quality = q,
            fps = fps,
            listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    connected = true
                    statusText = "실시간 연결됨"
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
    ) {
        // Top Control Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardDark)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("PC 원격 화면", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = TextPrimary)
                Text(statusText, fontSize = 11.sp, color = if (connected) GreenOk else TextMuted)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = trackpadMode,
                    onClick = { trackpadMode = !trackpadMode },
                    label = { Text(if (trackpadMode) "트랙패드" else "직접터치", fontSize = 11.sp) }
                )
                FilledTonalButton(
                    onClick = {
                        qualityPreset = (qualityPreset + 1) % 3
                        if (connected) {
                            val (w, q, fps) = when (qualityPreset) {
                                0 -> Triple(960, 40, 10)
                                2 -> Triple(1600, 70, 15)
                                else -> Triple(1280, 55, 12)
                            }
                            sendJson(JSONObject().put("type", "config").put("width", w).put("quality", q).put("fps", fps))
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(when (qualityPreset) { 0 -> "저화질"; 2 -> "고화질"; else -> "표준" }, fontSize = 11.sp)
                }
                Button(
                    onClick = { if (connected) disconnect() else connect() },
                    enabled = vpnStatus == VpnStatus.CONNECTED || connected,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (connected) RedDanger else SkyAccent
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(if (connected) "중지" else "연결", fontSize = 12.sp)
                }
            }
        }

        // Screen Canvas
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black)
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
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = TextMuted, modifier = Modifier.size(48.dp))
                    Text(
                        if (vpnStatus != VpnStatus.CONNECTED) "먼저 VPN 탭에서 PC에 연결하세요."
                        else "상단 '연결' 버튼을 누르면 PC 화면이 표시됩니다.",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Bottom Special Keys & Mouse Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardDark)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeyChip("키보드") { showTextDialog = true }
            KeyChip("좌클릭") { sendJson(JSONObject().put("type", "mouse_btn").put("button", "left").put("action", "click")) }
            KeyChip("우클릭") { sendJson(JSONObject().put("type", "mouse_btn").put("button", "right").put("action", "click")) }
            KeyChip("스크롤↑") { sendJson(JSONObject().put("type", "mouse_scroll").put("delta", 240)) }
            KeyChip("스크롤↓") { sendJson(JSONObject().put("type", "mouse_scroll").put("delta", -240)) }
            KeyChip("Enter") { sendJson(JSONObject().put("type", "key").put("vk", 0x0D)) }
            KeyChip("Back") { sendJson(JSONObject().put("type", "key").put("vk", 0x08)) }
            KeyChip("Esc") { sendJson(JSONObject().put("type", "key").put("vk", 0x1B)) }
            KeyChip("Win") { sendJson(JSONObject().put("type", "key").put("vk", 0x5B)) }
            KeyChip("Alt+Tab") { sendJson(JSONObject().put("type", "combo").put("vks", JSONArray().put(0x12).put(0x09))) }
            KeyChip("Ctrl+C") { sendJson(JSONObject().put("type", "combo").put("vks", JSONArray().put(0x11).put(0x43))) }
            KeyChip("Ctrl+V") { sendJson(JSONObject().put("type", "combo").put("vks", JSONArray().put(0x11).put(0x56))) }
            KeyChip("모니터전환") {
                displayIndex = (displayIndex + 1) % 3
                sendJson(JSONObject().put("type", "config").put("display", displayIndex))
            }
        }
    }

    if (showTextDialog) {
        var textToSend by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("PC로 텍스트 입력 (한/영/러시아어 지원)") },
            text = {
                OutlinedTextField(
                    value = textToSend,
                    onValueChange = { textToSend = it },
                    placeholder = { Text("입력할 텍스트...") },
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
private fun KeyChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = BgDark,
        border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder)
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            fontSize = 12.sp,
            color = TextPrimary
        )
    }
}
