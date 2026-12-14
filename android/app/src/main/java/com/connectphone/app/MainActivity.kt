package com.connectphone.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.connectphone.app.data.PairingParser
import com.connectphone.app.data.ProfileStore
import com.connectphone.app.network.PcAgentClient
import com.connectphone.app.ui.files.FilesScreen
import com.connectphone.app.ui.home.HomeScreen
import com.connectphone.app.ui.home.QrScannerScreen
import com.connectphone.app.ui.monitor.MonitorScreen
import com.connectphone.app.ui.remote.RemoteDesktopScreen
import com.connectphone.app.ui.theme.CardDark
import com.connectphone.app.ui.theme.ConnectPhoneTheme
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
                var currentTab by remember { mutableIntStateOf(0) }
                val scannerOpen by showQrScanner

                if (scannerOpen) {
                    QrScannerScreen(
                        onScanned = { contents ->
                            showQrScanner.value = false
                            runCatching { PairingParser.parseUri(contents) }
                                .onSuccess { parsed ->
                                    profileStore.save(parsed)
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
                    bottomBar = {
                        NavigationBar(containerColor = CardDark) {
                            NavigationBarItem(
                                selected = currentTab == 0,
                                onClick = { currentTab = 0 },
                                icon = { Icon(Icons.Default.Shield, contentDescription = null) },
                                label = { Text("VPN") }
                            )
                            NavigationBarItem(
                                selected = currentTab == 1,
                                onClick = { currentTab = 1 },
                                icon = { Icon(Icons.Default.DesktopWindows, contentDescription = null) },
                                label = { Text("원격화면") }
                            )
                            NavigationBarItem(
                                selected = currentTab == 2,
                                onClick = { currentTab = 2 },
                                icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                                label = { Text("파일") }
                            )
                            NavigationBarItem(
                                selected = currentTab == 3,
                                onClick = { currentTab = 3 },
                                icon = { Icon(Icons.Default.Memory, contentDescription = null) },
                                label = { Text("PC관리") }
                            )
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding)) {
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
                                vpnStatus = vpnStats.status,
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
