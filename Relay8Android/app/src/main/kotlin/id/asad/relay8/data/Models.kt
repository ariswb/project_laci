package id.asad.relay8.data

data class SavedDevice(
  val id: String,
  val name: String,
  val lastIp: String,
  val sensorName: String = "Sensor GPIO 19",
  val channelNames: List<String> = List(8) { idx -> "Relay ${idx + 1}" },
  val defaultPulseSec: List<Int> = List(8) { 3 },
)

data class DiscoveredBleDevice(
  val name: String,
  val address: String,
  val rssi: Int,
)

data class DiscoveredLanDevice(
  val id: String,
  val name: String,
  val ip: String,
)

data class DeviceLiveStatus(
  val online: Boolean,
  val ip: String,
  val ssid: String = "",
  val rssi: Int = 0,
  val sensor19Connected: Boolean = false,
  val relays: List<Boolean> = List(8) { false },
  val remainingMs: List<Long> = List(8) { 0L },
)

sealed interface BleProvisionState {
  data object Idle : BleProvisionState
  data object Scanning : BleProvisionState
  data class ConnectingBle(val deviceName: String) : BleProvisionState
  data class ReadyForWifi(val deviceName: String, val errorMessage: String? = null) : BleProvisionState
  data class SendingWifi(val deviceName: String, val ssid: String, val stageText: String) : BleProvisionState
  data class Success(val deviceId: String, val deviceName: String, val ip: String) : BleProvisionState
  data class Error(val message: String) : BleProvisionState
}
