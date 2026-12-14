package com.connectphone.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import java.util.Locale

val BgDark = Color(0xFF0F172A)
val CardDark = Color(0xFF1E293B)
val CardBorder = Color(0xFF334155)
val SkyAccent = Color(0xFF38BDF8)
val GreenOk = Color(0xFF22C55E)
val AmberWarn = Color(0xFFF59E0B)
val RedDanger = Color(0xFFEF4444)
val TextPrimary = Color(0xFFF1F5F9)
val TextMuted = Color(0xFF94A3B8)

private val DarkColors = darkColorScheme(
    primary = SkyAccent,
    onPrimary = Color(0xFF082F49),
    secondary = Color(0xFF818CF8),
    background = BgDark,
    surface = CardDark,
    surfaceVariant = Color(0xFF273549),
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextMuted,
    error = RedDanger
)

@Composable
fun ConnectPhoneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

fun formatSpeed(bps: Long): String = "${formatBytes(bps)}/s"

fun formatUptime(seconds: Long): String {
    val d = seconds / 86400
    val h = (seconds % 86400) / 3600
    val m = (seconds % 3600) / 60
    return when {
        d > 0 -> "${d}일 ${h}시간 ${m}분"
        h > 0 -> "${h}시간 ${m}분"
        else -> "${m}분"
    }
}
