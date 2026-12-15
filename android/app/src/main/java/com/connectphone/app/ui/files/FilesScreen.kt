package com.connectphone.app.ui.files

import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.connectphone.app.data.DirectoryListing
import com.connectphone.app.data.DriveEntry
import com.connectphone.app.data.FileEntry
import com.connectphone.app.network.PcAgentClient
import com.connectphone.app.ui.theme.*
import com.connectphone.app.vpn.VpnStatus
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun FilesScreen(
    vpnStatus: VpnStatus,
    agentClient: PcAgentClient
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var drives by remember { mutableStateOf<List<DriveEntry>>(emptyList()) }
    var listing by remember { mutableStateOf<DirectoryListing?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showMkdirDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<FileEntry?>(null) }

    fun loadPath(path: String?) {
        scope.launch {
            loading = true
            message = null
            runCatching {
                if (drives.isEmpty()) drives = agentClient.getDrives()
                agentClient.listFiles(path)
            }.onSuccess {
                listing = it
            }.onFailure {
                message = "불러오기 실패: ${it.message}"
            }
            loading = false
        }
    }

    val uploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val dir = listing?.currentPath ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            runCatching {
                val name = queryFileName(context, uri) ?: "upload_${System.currentTimeMillis()}"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("파일을 읽을 수 없습니다.")
                agentClient.uploadFile(dir, name, bytes)
                name
            }.onSuccess { name ->
                message = "업로드 완료: $name"
                loadPath(dir)
            }.onFailure {
                message = "업로드 실패: ${it.message}"
            }
            loading = false
        }
    }

    LaunchedEffect(vpnStatus) {
        if (vpnStatus == VpnStatus.CONNECTED && listing == null) {
            loadPath(null)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("PC 파일 탐색기", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                Text("암호화 터널 양방향 파일 전송", fontSize = 11.sp, color = TextMuted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionIconBtn(Icons.Rounded.CreateNewFolder, "새 폴더", listing != null) { showMkdirDialog = true }
                ActionIconBtn(Icons.Rounded.UploadFile, "업로드", listing != null) { uploadLauncher.launch(arrayOf("*/*")) }
                ActionIconBtn(Icons.Rounded.Refresh, "새로고침", vpnStatus == VpnStatus.CONNECTED) { loadPath(listing?.currentPath) }
            }
        }

        if (vpnStatus != VpnStatus.CONNECTED) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                GlassCard(cornerRadius = 22.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.FolderOff, contentDescription = null, tint = TextMuted, modifier = Modifier.size(36.dp))
                        Text("VPN 연결이 필요합니다", fontWeight = FontWeight.Bold, color = TextPrimary)
                        Text("VPN 탭에서 연결하면 PC 드라이브를 바로 탐색할 수 있습니다.", fontSize = 12.sp, color = TextMuted)
                    }
                }
            }
            return
        }

        // Drive Cards with usage bar
        if (drives.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                drives.forEach { d ->
                    val usedRatio = if (d.totalBytes > 0) ((d.totalBytes - d.freeBytes).toFloat() / d.totalBytes).coerceIn(0f, 1f) else 0f
                    val selected = listing?.currentPath?.startsWith(d.path, ignoreCase = true) == true
                    Surface(
                        onClick = { loadPath(d.path) },
                        color = if (selected) CardDarkAlt else CardDark,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (selected) SkyAccent else CardBorder),
                        modifier = Modifier.width(156.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.Storage, contentDescription = null, tint = SkyAccent, modifier = Modifier.size(16.dp))
                                Text(d.path, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                                Text(d.label, fontSize = 11.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            LinearProgressIndicator(
                                progress = { usedRatio },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = if (usedRatio > 0.85f) RedDanger else TealAccent,
                                trackColor = BgDark
                            )
                            Text("${formatBytes(d.freeBytes)} 여유", fontSize = 10.sp, color = TextMuted)
                        }
                    }
                }
            }
        }

        // Breadcrumb Path Bar
        listing?.let { cur ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CardDark,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (cur.parentPath != null) {
                        Surface(
                            onClick = { loadPath(cur.parentPath) },
                            color = BgDark,
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.size(30.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.ArrowUpward, contentDescription = "상위 폴더", tint = SkyAccent, modifier = Modifier.size(17.dp))
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        cur.currentPath,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        message?.let {
            Surface(
                color = SkyAccent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, SkyAccent.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(it, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, color = SkyAccent)
            }
        }

        if (loading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp)),
                color = SkyAccent,
                trackColor = CardDark
            )
        }

        // Entries List
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            items(listing?.entries.orEmpty()) { entry ->
                val (icon, tint) = fileIconAndColor(entry)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (entry.isDirectory) {
                                loadPath(entry.fullPath)
                            } else {
                                scope.launch {
                                    loading = true
                                    runCatching {
                                        val dlDir = File(
                                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                                            "ConnectPhone"
                                        )
                                        val dest = File(dlDir, entry.name)
                                        agentClient.downloadFile(entry.fullPath, dest)
                                    }.onSuccess { f ->
                                        message = "다운로드 완료: Download/ConnectPhone/${f.name}"
                                    }.onFailure { e ->
                                        message = "다운로드 실패: ${e.message}"
                                    }
                                    loading = false
                                }
                            }
                        },
                    color = CardDark,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(tint.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                entry.name,
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (entry.isDirectory) "폴더" else "${formatBytes(entry.sizeBytes)} • 탭하여 다운로드",
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        IconButton(onClick = { deleteTarget = entry }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "삭제", tint = TextMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    if (showMkdirDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showMkdirDialog = false },
            containerColor = CardDark,
            title = { Text("새 폴더 만들기", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("폴더 이름") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    val dir = listing?.currentPath ?: return@Button
                    scope.launch {
                        runCatching { agentClient.createFolder(dir, folderName) }
                            .onSuccess { loadPath(dir) }
                            .onFailure { message = "폴더 생성 실패: ${it.message}" }
                    }
                    showMkdirDialog = false
                }) { Text("생성") }
            },
            dismissButton = {
                TextButton(onClick = { showMkdirDialog = false }) { Text("취소") }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = CardDark,
            title = { Text("삭제 확인", fontWeight = FontWeight.Bold) },
            text = { Text("PC에서 '${target.name}'을(를) 삭제할까요?") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = RedDanger),
                    onClick = {
                        val cur = listing?.currentPath
                        scope.launch {
                            runCatching { agentClient.deleteEntry(target.fullPath) }
                                .onSuccess {
                                    message = "삭제됨: ${target.name}"
                                    loadPath(cur)
                                }
                                .onFailure { message = "삭제 실패: ${it.message}" }
                        }
                        deleteTarget = null
                    }
                ) { Text("삭제") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("취소") }
            }
        )
    }
}

@Composable
private fun ActionIconBtn(icon: ImageVector, desc: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = CardDark,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier.size(38.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, tint = if (enabled) SkyAccent else TextMuted, modifier = Modifier.size(19.dp))
        }
    }
}

private fun fileIconAndColor(entry: FileEntry): Pair<ImageVector, Color> {
    if (entry.isDirectory) return Icons.Rounded.Folder to AmberWarn
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "png", "jpg", "jpeg", "gif", "webp", "bmp" -> Icons.Rounded.Image to PurpleAccent
        "mp4", "mkv", "avi", "mov", "webm" -> Icons.Rounded.Movie to RedDanger
        "mp3", "wav", "flac", "aac", "ogg" -> Icons.Rounded.AudioFile to TealAccent
        "zip", "7z", "rar", "tar", "gz" -> Icons.Rounded.FolderZip to GreenOk
        "apk", "exe", "msi" -> Icons.Rounded.Apps to IndigoAccent
        "pdf", "doc", "docx", "txt", "md" -> Icons.Rounded.Description to SkyAccent
        else -> Icons.AutoMirrored.Rounded.InsertDriveFile to TextSecondary
    }
}

private fun queryFileName(context: android.content.Context, uri: Uri): String? {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            return cursor.getString(idx)
        }
    }
    return uri.lastPathSegment
}
