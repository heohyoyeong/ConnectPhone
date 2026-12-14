package com.connectphone.app.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VpnStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

data class VpnStats(
    val status: VpnStatus = VpnStatus.DISCONNECTED,
    val txBytes: Long = 0,
    val rxBytes: Long = 0,
    val txSpeedBps: Long = 0,
    val rxSpeedBps: Long = 0,
    val activeEndpoint: String = "",
    val errorMessage: String? = null
)

object VpnStateHolder {
    private val _state = MutableStateFlow(VpnStats())
    val state: StateFlow<VpnStats> = _state.asStateFlow()

    fun update(transform: (VpnStats) -> VpnStats) {
        _state.value = transform(_state.value)
    }

    fun reset(error: String? = null) {
        _state.value = VpnStats(
            status = if (error != null) VpnStatus.ERROR else VpnStatus.DISCONNECTED,
            errorMessage = error
        )
    }
}
