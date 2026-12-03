package id.asad.relay8

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object DeviceListRoute : NavKey

@Serializable data object AddDeviceRoute : NavKey

@Serializable data class RelayControlRoute(val deviceId: String) : NavKey
