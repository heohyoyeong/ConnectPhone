package com.connectphone.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.connectphone.app.data.PairingParser
import com.connectphone.app.data.ProfileStore
import com.connectphone.app.network.PcAgentClient
import com.connectphone.app.ui.files.FilesScreen
import com.connectphone.app.ui.home.HomeScreen
import com.connectphone.app.ui.home.QrScannerScreen
import com.connectphone.app.ui.monitor.MonitorScreen
import com.connectphone.app.ui.remote.RemoteDesktopScreen
import com.connectphone.app.ui.theme.*
import com.connectphone.app.vpn.ConnectPhoneVpnService
import com.connectphone.app.vpn.VpnStateHolder
import com.connectphone.app.vpn.VpnStatus

class MainActivity : ComponentActivity() {

    private lateinit var profileStore: ProfileStore
    private lateinit var agentClient: PcAgentClient
    private val showQrScanner = mutableStateOf(false)

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            ConnectPhoneVpnService.start(this)
        } else {
            Toast.makeText(this, "VPN 권한이 거부되었습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showQrScanner.value = true
        } else {
            Toast.makeText(this, "QR 스캔을 위해 카메라 권한이 필요합니다.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        profileStore = ProfileStore(this)
        agentClient = PcAgentClient { profileStore.profile.value?.token.orEmpty() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            ConnectPhoneTheme {
                val profile by profileStore.profile.collectAsState()
                val vpnStats by VpnStateHolder.state.collectAsState()
                var currentTab by remember { mutableIntStateOf(if (profile != null) 1 else 0) }
                val scannerOpen by showQrScanner

                if (scannerOpen) {
                    QrScannerScreen(
                        onScanned = { contents ->
                            showQrScanner.value = false
                            runCatching { PairingParser.parseUri(contents) }
                                .onSuccess { parsed ->
                                    profileStore.save(parsed)
                                    currentTab = 1
                                    Toast.makeText(this, "${parsed.name} 페어링 완료!", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { e ->
                                    Toast.makeText(this, "QR 인식 실패: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                        },
                        onClose = { showQrScanner.value = false }
                    )
                } else {
                    Scaffold(
                        containerColor = BgDark,
                        bottomBar = {
                            FloatingGlassNavBar(
                                currentTab = currentTab,
                                onSelect = { currentTab = it }
                            )
                        }
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding())) {
                            when (currentTab) {
                                0 -> HomeScreen(
                                    profile = profile,
                                    vpnStats = vpnStats,
                                    agentClient = agentClient,
                                    onToggleVpn = { toggleVpn() },
                                    onScanQr = { launchQrScanner() },
                                    onSaveProfile = { profileStore.save(it) }
                                )
                                1 -> RemoteDesktopScreen(
                                    profile = profile,
                                    agentClient = agentClient
                                )
                                2 -> FilesScreen(
                                    vpnStatus = vpnStats.status,
                                    agentClient = agentClient
                                )
                                3 -> MonitorScreen(
                                    profile = profile,
                                    vpnStatus = vpnStats.status,
                                    agentClient = agentClient
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun toggleVpn() {
        val status = VpnStateHolder.state.value.status
        if (status == VpnStatus.CONNECTED || status == VpnStatus.CONNECTING) {
            ConnectPhoneVpnService.stop(this)
            return
        }

        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            ConnectPhoneVpnService.start(this)
        }
    }

    private fun launchQrScanner() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            showQrScanner.value = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}

private data class NavTab(val label: String, val icon: ImageVector)

@Composable
private fun FloatingGlassNavBar(
    currentTab: Int,
    onSelect: (Int) -> Unit
) {
    val tabs = remember {
        listOf(
            NavTab("페어링", Icons.Rounded.Shield),
            NavTab("원격화면", Icons.Rounded.DesktopWindows),
            NavTab("파일", Icons.Rounded.Folder),
            NavTab("PC관리", Icons.Rounded.Memory)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(BgDark)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = CardDark,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, CardBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                tabs.forEachIndexed { idx, tab ->
                    val selected = idx == currentTab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) SkyAccent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { onSelect(idx) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) SkyAccent else TextMuted,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = tab.label,
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) SkyAccent else TextMuted
                            )
                        }
                    }
                }
            }
        }
    }
}
