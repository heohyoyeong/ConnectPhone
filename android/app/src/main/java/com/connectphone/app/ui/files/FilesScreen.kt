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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header + Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("PC 파일 탐색기", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
                    onClick = { showMkdirDialog = true },
                    enabled = listing != null
                ) { Icon(Icons.Default.CreateNewFolder, contentDescription = "새 폴더", tint = SkyAccent) }
                IconButton(
                    onClick = { uploadLauncher.launch(arrayOf("*/*")) },
                    enabled = listing != null
                ) { Icon(Icons.Default.UploadFile, contentDescription = "업로드", tint = SkyAccent) }
                IconButton(
                    onClick = { loadPath(listing?.currentPath) },
                    enabled = vpnStatus == VpnStatus.CONNECTED
                ) { Icon(Icons.Default.Refresh, contentDescription = "새로고침", tint = TextPrimary) }
            }
        }

        if (vpnStatus != VpnStatus.CONNECTED) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("먼저 VPN 탭에서 PC에 연결하세요.", color = TextMuted)
            }
            return
        }

        // Drive Chips
        if (drives.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                drives.forEach { d ->
                    AssistChip(
                        onClick = { loadPath(d.path) },
                        label = { Text("${d.path} (${formatBytes(d.freeBytes)} 여유)", fontSize = 12.sp) }
                    )
                }
            }
        }

        // Path Bar
        listing?.let { cur ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = CardDark,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, CardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (cur.parentPath != null) {
                        IconButton(
                            onClick = { loadPath(cur.parentPath) },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "상위 폴더", tint = SkyAccent)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        cur.currentPath,
                        fontSize = 12.sp,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        message?.let {
            Text(it, fontSize = 12.sp, color = SkyAccent)
        }

        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // File List
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(listing?.entries.orEmpty()) { entry ->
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
                                        message = "다운로드 완료: ${f.absolutePath}"
                                    }.onFailure { e ->
                                        message = "다운로드 실패: ${e.message}"
                                    }
                                    loading = false
                                }
                            }
                        },
                    color = CardDark,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                            contentDescription = null,
                            tint = if (entry.isDirectory) AmberWarn else SkyAccent
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.name, color = TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!entry.isDirectory) {
                                Text(formatBytes(entry.sizeBytes), color = TextMuted, fontSize = 11.sp)
                            }
                        }
                        IconButton(onClick = { deleteTarget = entry }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "삭제", tint = TextMuted, modifier = Modifier.size(18.dp))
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
            title = { Text("새 폴더 만들기") },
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
            title = { Text("삭제 확인") },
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

private fun queryFileName(context: android.content.Context, uri: Uri): String? {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            return cursor.getString(idx)
        }
    }
    return uri.lastPathSegment
}
