package com.connectphone.app.ui.remote

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.draw.clipToBounds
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
import com.connectphone.app.data.PcProfile
import com.connectphone.app.vpn.buildSingBoxClientConfig
import kotlinx.coroutines.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

private data class DesktopQuality(val width: Int, val jpegQuality: Int, val fps: Int)

private val desktopQuality = listOf(
    DesktopQuality(1280, 55, 10),
    DesktopQuality(1600, 75, 12),
    DesktopQuality(1920, 90, 8)
)

@Composable
fun RemoteDesktopScreen(
    profile: PcProfile?,
    agentClient: PcAgentClient
) {
    var connected by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("연결 대기") }
    var frameBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var trackpadMode by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences = remember { context.getSharedPreferences("desktop", 0) }
    var qualityPreset by remember {
        mutableIntStateOf(preferences.getInt("quality", 2).coerceIn(0, 2))
    }
    var displayIndex by remember { mutableIntStateOf(0) }
    var showTextDialog by remember { mutableStateOf(false) }
    var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
    var activeWs by remember { mutableStateOf<WebSocket?>(null) }

    fun sendJson(obj: JSONObject) {
        activeWs?.send(obj.toString())
    }


    var wanted by remember(profile) { mutableStateOf(profile != null) }

    LaunchedEffect(profile, wanted) {
        val pc = profile ?: return@LaunchedEffect
        if (!wanted) return@LaunchedEffect
        val endpoints = listOf(pc, pc.copy(useLanEndpoint = !pc.useLanEndpoint))
            .flatMap { it.connectionRoutes() }
            .distinctBy { it.activeHost to it.activePort }
        var attempt = 0
        while (isActive) {
            val endpoint = endpoints[attempt % endpoints.size]
            statusText = "PC 연결 중 · ${endpoint.activePort}"
            val finished = CompletableDeferred<String>()
            val lastFrame = java.util.concurrent.atomic.AtomicLong()
            try {
                withContext(Dispatchers.IO) {
                    val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
                    val config = java.io.File.createTempFile("desktop", ".json", context.cacheDir)
                    try {
                        config.writeText(buildSingBoxClientConfig(endpoint, port))
                        val binary = java.io.File(context.applicationInfo.nativeLibraryDir, "libsingbox.so")
                        val process = ProcessBuilder(binary.path, "run", "-c", config.path)
                            .redirectErrorStream(true).redirectOutput(java.io.File("/dev/null")).start()
                        try {
                            withTimeoutOrNull(4000) {
                                while (process.isAlive) {
                                    if (runCatching { java.net.Socket("127.0.0.1", port).close() }.isSuccess) break
                                    delay(75)
                                }
                                true
                            } ?: error("통신 시작 지연")
                            check(process.isAlive) { "통신 시작 실패" }
                            val (w, q, fps) = desktopQuality[qualityPreset]
                            val session = coroutineContext.job
                            activeWs = agentClient.openDesktopWebSocket(port, displayIndex, w, q, fps,
                                object : WebSocketListener() {
                                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                                        val data = bytes.toByteArray()
                                        val image = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return
                                        if (!session.isActive || finished.isCompleted) return
                                        lastFrame.set(android.os.SystemClock.elapsedRealtime())
                                        frameBitmap = image.asImageBitmap()
                                        connected = true
                                        statusText = "연결됨"
                                    }
                                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                        finished.complete(if (response?.code in listOf(401, 403)) "QR 재등록 필요" else "연결 실패")
                                    }
                                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                                        finished.complete("연결 종료")
                                    }
                                })
                            val start = android.os.SystemClock.elapsedRealtime()
                            while (!finished.isCompleted) {
                                delay(500)
                                if (!process.isAlive || android.os.SystemClock.elapsedRealtime() - maxOf(start, lastFrame.get()) > 12000)
                                    finished.complete("화면 응답 없음")
                            }
                        } finally {
                            process.destroyForcibly()
                        }
                    } finally {
                        config.delete()
                    }
                }
                statusText = finished.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusText = "통신 시작 실패"
            } finally {
                activeWs?.cancel()
                activeWs = null
                connected = false
                frameBitmap = null
            }
            attempt = if (lastFrame.get() != 0L) 0 else attempt + 1
            statusText += " · 재시도 중"
            delay(1000L shl attempt.coerceAtMost(3))
        }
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
                        Text(frameBitmap?.let { "${it.width} × ${it.height}" } ?: statusText, fontSize = 11.sp, color = if (connected) GreenOk else TextMuted)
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
                        preferences.edit().putInt("quality", qualityPreset).apply()
                        if (connected) {
                            val (w, q, fps) = desktopQuality[qualityPreset]
                            sendJson(JSONObject().put("type", "config").put("width", w).put("quality", q).put("fps", fps))
                        }
                    }

                    Button(
                        onClick = { wanted = !wanted },
                        enabled = profile != null,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (connected) RedDanger else SkyAccent,
                            contentColor = Color(0xFF041220)
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(if (wanted) "종료" else "연결", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        val bmp = frameBitmap
        val aspect = bmp?.let { it.width.toFloat() / it.height } ?: 1f
        val center = Offset(viewSize.width / 2f, viewSize.height / 2f)
        val fitWidth = minOf(viewSize.width.toFloat(), viewSize.height * aspect)
        val fitHeight = fitWidth / aspect
        var zoom by remember(viewSize, aspect, displayIndex) { mutableStateOf(1f) }
        var pan by remember(viewSize, aspect, displayIndex) { mutableStateOf(Offset.Zero) }

        fun transform(focus: Offset, movement: Offset, factor: Float) {
            val next = (zoom * factor).coerceIn(1f, 6f)
            val relative = focus - center
            val shift = relative + movement + (pan - relative) * (next / zoom)
            val limitX = maxOf(0f, fitWidth * next / 2 - center.x)
            val limitY = maxOf(0f, fitHeight * next / 2 - center.y)
            pan = Offset(shift.x.coerceIn(-limitX, limitX), shift.y.coerceIn(-limitY, limitY))
            zoom = next
        }

        fun desktopPoint(position: Offset): Offset? {
            val local = (position - center - pan) / zoom
            val x = local.x / fitWidth + 0.5f
            val y = local.y / fitHeight + 0.5f
            return if (x in 0f..1f && y in 0f..1f) Offset(x, y) else null
        }

        fun click(position: Offset, button: String, action: String) {
            if (!connected) return
            val msg = JSONObject().put("type", "mouse_btn").put("button", button).put("action", action)
            if (!trackpadMode) {
                val point = desktopPoint(position) ?: return
                msg.put("x", point.x.toDouble()).put("y", point.y.toDouble())
            }
            sendJson(msg)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(Color(0xFF04060B))
                .onSizeChanged { viewSize = it }
                .pointerInput(connected, viewSize, aspect, displayIndex) {
                    if (!connected) return@pointerInput
                    // Claim the whole pinch before tap/drag recognizers, including the last finger up.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var pinching = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) pinching = true
                            if (pinching) {
                                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                                    transform(event.calculateCentroid(useCurrent = false),
                                        event.calculatePan(), event.calculateZoom())
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(connected, trackpadMode, viewSize, aspect, displayIndex) {
                    detectTapGestures(
                        onTap = { click(it, "left", "click") },
                        onDoubleTap = { click(it, "left", "double") },
                        onLongPress = { click(it, "right", "click") }
                    )
                }
                .pointerInput(connected, trackpadMode, viewSize, aspect, displayIndex) {
                    detectDragGestures { change, dragAmount ->
                        if (!connected || change.isConsumed) return@detectDragGestures
                        change.consume()
                        if (trackpadMode) {
                            sendJson(JSONObject().put("type", "mouse_rel")
                                .put("dx", (dragAmount.x * 1.6f).toInt())
                                .put("dy", (dragAmount.y * 1.6f).toInt()))
                        } else {
                            val point = desktopPoint(change.position) ?: return@detectDragGestures
                            sendJson(JSONObject().put("type", "mouse_move")
                                .put("x", point.x.toDouble()).put("y", point.y.toDouble()))
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "Remote PC Screen",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    }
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
                            if (profile == null) "PC 등록 필요" else if (wanted) statusText else "연결 중지됨",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = TextPrimary
                        )
                        Text(
                            if (profile == null)
                                "페어링 탭에서 PC의 QR 코드를 스캔하세요."
                            else if (wanted) "PC가 켜져 있고 에이전트가 실행 중인지 확인하세요."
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
                KeyCap("−") { transform(center, Offset.Zero, 1f / 1.5f) }
                KeyCap("${(zoom * 100).toInt()}% ↺") { transform(center, Offset.Zero, 0f) }
                KeyCap("+") { transform(center, Offset.Zero, 1.5f) }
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
