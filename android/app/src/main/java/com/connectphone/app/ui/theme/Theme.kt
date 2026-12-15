package com.connectphone.app.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// Cyber Slate & Aurora Glass Palette
val BgDark = Color(0xFF070B14)
val BgElevated = Color(0xFF0D1424)
val CardDark = Color(0xFF111A2E)
val CardDarkAlt = Color(0xFF16213A)
val CardBorder = Color(0xFF23324D)
val CardBorderBright = Color(0xFF32486E)

val SkyAccent = Color(0xFF38BDF8)
val TealAccent = Color(0xFF2DD4BF)
val IndigoAccent = Color(0xFF818CF8)
val PurpleAccent = Color(0xFFA78BFA)

val GreenOk = Color(0xFF10B981)
val AmberWarn = Color(0xFFF59E0B)
val RedDanger = Color(0xFFF43F5E)

val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFFCBD5E1)
val TextMuted = Color(0xFF7C8EA8)

val PrimaryGradient = Brush.linearGradient(listOf(SkyAccent, TealAccent))
val ConnectedGradient = Brush.linearGradient(listOf(GreenOk, TealAccent))
val IndigoGradient = Brush.linearGradient(listOf(SkyAccent, IndigoAccent))
val DangerGradient = Brush.linearGradient(listOf(RedDanger, Color(0xFFFB7185)))

private val DarkColors = darkColorScheme(
    primary = SkyAccent,
    onPrimary = Color(0xFF041C2C),
    secondary = TealAccent,
    onSecondary = Color(0xFF042F2E),
    tertiary = IndigoAccent,
    background = BgDark,
    surface = CardDark,
    surfaceVariant = CardDarkAlt,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    onSurfaceVariant = TextMuted,
    outline = CardBorder,
    error = RedDanger
)

@Composable
fun ConnectPhoneTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        content = content
    )
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    borderColor: Color = CardBorder,
    containerColor: Color = CardDark,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor,
        shape = RoundedCornerShape(cornerRadius),
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp
    ) {
        Column(content = content)
    }
}

@Composable
fun SegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(BgDark)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .then(
                        if (selected) Modifier.background(IndigoGradient)
                        else Modifier.background(Color.Transparent)
                    )
                    .clickable { onSelect(idx) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) Color(0xFF041220) else TextMuted
                )
            }
        }
    }
}

@Composable
fun StatusPill(
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = dotColor.copy(alpha = 0.14f),
        shape = CircleShape,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = dotColor
            )
        }
    }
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
