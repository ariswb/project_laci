package id.asad.relay8.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import id.asad.relay8.data.BleProvisionState
import id.asad.relay8.data.DiscoveredBleDevice
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

@SuppressLint("MissingPermission")
class BleProvisioningManager(context: Context) {
  private val appContext = context.applicationContext
  private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
  private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager.adapter
  private val mainHandler = Handler(Looper.getMainLooper())

  private val _scanResults = MutableStateFlow<List<DiscoveredBleDevice>>(emptyList())
  val scanResults: StateFlow<List<DiscoveredBleDevice>> = _scanResults.asStateFlow()

  private val _state = MutableStateFlow<BleProvisionState>(BleProvisionState.Idle)
  val state: StateFlow<BleProvisionState> = _state.asStateFlow()

  private var activeScanCallback: ScanCallback? = null
  private var activeGatt: BluetoothGatt? = null
  private var connectedDeviceName: String = ""

  companion object {
    val SERVICE_UUID: UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b")
    val CHAR_WIFI_CFG_UUID: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8")
    val CHAR_PROV_STAT_UUID: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a9")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
  }

  private val pollStatusRunnable = object : Runnable {
    override fun run() {
      if (_state.value is BleProvisionState.SendingWifi) {
        val gatt = activeGatt
        val statChar = gatt?.getService(SERVICE_UUID)?.getCharacteristic(CHAR_PROV_STAT_UUID)
        if (gatt != null && statChar != null) {
          runCatching { gatt.readCharacteristic(statChar) }
        }
        mainHandler.postDelayed(this, 2500L)
      }
    }
  }

  private val stopScanRunnable = Runnable {
    stopScanOnly()
    if (_state.value is BleProvisionState.Scanning) {
      _state.value = BleProvisionState.Idle
    }
  }

  fun startScan() {
    val adapter = bluetoothAdapter
    if (adapter == null || !adapter.isEnabled) {
      _state.value = BleProvisionState.Error("Bluetooth belum aktif. Nyalakan Bluetooth di HP Anda terlebih dahulu.")
      return
    }
    val scanner = adapter.bluetoothLeScanner
    if (scanner == null) {
      _state.value = BleProvisionState.Error("Scanner Bluetooth LE tidak tersedia.")
      return
    }

    stopScanOnly()
    disconnectGatt()

    val preConnected = mutableMapOf<String, DiscoveredBleDevice>()
    runCatching {
      bluetoothManager.getConnectedDevices(BluetoothProfile.GATT).forEach { dev ->
        val devName = dev.name.orEmpty()
        if (devName.contains("relay8", ignoreCase = true) && !dev.address.isNullOrBlank()) {
          preConnected[dev.address] = DiscoveredBleDevice(name = devName, address = dev.address, rssi = -35)
        }
      }
    }
    runCatching {
      adapter.bondedDevices?.forEach { dev ->
        val devName = dev.name.orEmpty()
        if (devName.contains("relay8", ignoreCase = true) && !dev.address.isNullOrBlank()) {
          if (dev.address !in preConnected) {
            preConnected[dev.address] = DiscoveredBleDevice(name = devName, address = dev.address, rssi = -40)
          }
        }
      }
    }

    _scanResults.value = preConnected.values.toList()
    _state.value = BleProvisionState.Scanning

    val callback = object : ScanCallback() {
      override fun onScanResult(callbackType: Int, result: ScanResult) {
        handleScanResult(result)
      }

      override fun onBatchScanResults(results: MutableList<ScanResult>) {
        results.forEach { handleScanResult(it) }
      }

      override fun onScanFailed(errorCode: Int) {
        _state.value = BleProvisionState.Error("Gagal memindai BLE (kode: $errorCode)")
      }
    }

    val settings = ScanSettings.Builder()
      .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
      .build()

    activeScanCallback = callback
    scanner.startScan(null, settings, callback)
    mainHandler.postDelayed(stopScanRunnable, 12000L)
  }

  private fun handleScanResult(result: ScanResult) {
    val address = result.device?.address ?: return
    val rawName = result.device?.name ?: result.scanRecord?.deviceName
    val matchesName = rawName?.contains("relay8", ignoreCase = true) == true
    val matchesService = result.scanRecord?.serviceUuids?.any { it.uuid == SERVICE_UUID } == true
    if (!matchesName && !matchesService) return

    val displayName = rawName?.takeIf { it.isNotBlank() } ?: "Relay8 (${address.takeLast(5)})"
    android.util.Log.d("Relay8BLE", "Ditemukan alat BLE: name=$displayName addr=$address rssi=${result.rssi}")

    _scanResults.update { list ->
      val idx = list.indexOfFirst { it.address == address }
      if (idx >= 0) {
        val prev = list[idx]
        val bestName = if (rawName.isNullOrBlank() && prev.name.startsWith("Relay8-", ignoreCase = true)) {
          prev.name
        } else {
          displayName
        }
        list.toMutableList().also {
          it[idx] = DiscoveredBleDevice(name = bestName, address = address, rssi = result.rssi)
        }
      } else {
        val item = DiscoveredBleDevice(name = displayName, address = address, rssi = result.rssi)
        (list + item).sortedByDescending { it.rssi }
      }
    }
  }

  fun connectToDevice(device: DiscoveredBleDevice) {
    val adapter = bluetoothAdapter ?: return
    stopScanOnly()
    disconnectGatt()

    connectedDeviceName = device.name
    _state.value = BleProvisionState.ConnectingBle(device.name)

    val btDevice = adapter.getRemoteDevice(device.address)
    activeGatt = btDevice.connectGatt(
      appContext,
      false,
      gattCallback,
      BluetoothDevice.TRANSPORT_LE,
    )
  }

  fun sendWifiCredentials(ssid: String, password: String) {
    val gatt = activeGatt
    if (gatt == null) {
      _state.value = BleProvisionState.Error("Koneksi BLE terputus. Silakan pilih ulang alat.")
      return
    }
    val service = gatt.getService(SERVICE_UUID)
    val cfgChar = service?.getCharacteristic(CHAR_WIFI_CFG_UUID)
    if (cfgChar == null) {
      _state.value = BleProvisionState.Error("Karakteristik konfigurasi Wi-Fi tidak ditemukan di alat.")
      return
    }

    val payload = JSONObject().apply {
      put("ssid", ssid.trim())
      put("pass", password)
    }.toString()

    _state.value = BleProvisionState.SendingWifi(
      deviceName = connectedDeviceName,
      ssid = ssid.trim(),
      stageText = "Mengirim konfigurasi Wi-Fi ke $connectedDeviceName...",
    )

    val bytes = payload.toByteArray(Charsets.UTF_8)
    val written = writeCharacteristicCompat(gatt, cfgChar, bytes)
    if (!written) {
      _state.value = BleProvisionState.ReadyForWifi(
        deviceName = connectedDeviceName,
        errorMessage = "Gagal mengirim paket BLE. Coba tekan Kirim sekali lagi.",
      )
    } else {
      mainHandler.removeCallbacks(pollStatusRunnable)
      mainHandler.postDelayed(pollStatusRunnable, 2500L)
    }
  }

  fun close() {
    stopScanOnly()
    disconnectGatt()
    _state.value = BleProvisionState.Idle
  }

  private fun stopScanOnly() {
    mainHandler.removeCallbacks(stopScanRunnable)
    val cb = activeScanCallback ?: return
    activeScanCallback = null
    try {
      bluetoothAdapter?.bluetoothLeScanner?.stopScan(cb)
    } catch (_: Exception) {
    }
  }

  private fun disconnectGatt() {
    mainHandler.removeCallbacks(pollStatusRunnable)
    activeGatt?.let { gatt ->
      try {
        gatt.disconnect()
        gatt.close()
      } catch (_: Exception) {
      }
    }
    activeGatt = null
  }

  private val gattCallback = object : BluetoothGattCallback() {
    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
      if (newState == BluetoothProfile.STATE_CONNECTED) {
        val requested = gatt.requestMtu(256)
        if (!requested) {
          gatt.discoverServices()
        }
      } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
        val current = _state.value
        if (current !is BleProvisionState.Success) {
          _state.value = BleProvisionState.Error("Koneksi BLE ke $connectedDeviceName terputus.")
        }
        disconnectGatt()
      }
    }

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
      gatt.discoverServices()
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
      if (status != BluetoothGatt.GATT_SUCCESS) {
        _state.value = BleProvisionState.Error("Gagal membaca service BLE dari alat.")
        return
      }
      val service = gatt.getService(SERVICE_UUID)
      val statChar = service?.getCharacteristic(CHAR_PROV_STAT_UUID)
      if (service == null || statChar == null) {
        _state.value = BleProvisionState.Error("Alat ini tidak memiliki service provisioning Relay8.")
        return
      }

      gatt.setCharacteristicNotification(statChar, true)
      val cccd = statChar.getDescriptor(CCCD_UUID)
      if (cccd != null) {
        writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
      }
      _state.value = BleProvisionState.ReadyForWifi(deviceName = connectedDeviceName)
    }

    override fun onCharacteristicChanged(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      value: ByteArray,
    ) {
      if (characteristic.uuid == CHAR_PROV_STAT_UUID) {
        handleStatusNotification(value)
      }
    }

    @Suppress("DEPRECATION")
    override fun onCharacteristicChanged(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
    ) {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && characteristic.uuid == CHAR_PROV_STAT_UUID) {
        characteristic.value?.let { handleStatusNotification(it) }
      }
    }

    override fun onCharacteristicRead(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      value: ByteArray,
      status: Int,
    ) {
      if (status == BluetoothGatt.GATT_SUCCESS && characteristic.uuid == CHAR_PROV_STAT_UUID) {
        handleStatusNotification(value)
      }
    }

    @Suppress("DEPRECATION")
    override fun onCharacteristicRead(
      gatt: BluetoothGatt,
      characteristic: BluetoothGattCharacteristic,
      status: Int,
    ) {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
        status == BluetoothGatt.GATT_SUCCESS &&
        characteristic.uuid == CHAR_PROV_STAT_UUID
      ) {
        characteristic.value?.let { handleStatusNotification(it) }
      }
    }
  }

  private fun handleStatusNotification(bytes: ByteArray) {
    val text = bytes.toString(Charsets.UTF_8).trim()
    val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
    when (obj.optString("state")) {
      "connecting" -> {
        val curSsid = (_state.value as? BleProvisionState.SendingWifi)?.ssid.orEmpty()
        _state.value = BleProvisionState.SendingWifi(
          deviceName = connectedDeviceName,
          ssid = curSsid,
          stageText = "ESP32 sedang mencoba terhubung ke Wi-Fi \"$curSsid\"...",
        )
      }
      "connected" -> {
        val id = obj.optString("id", connectedDeviceName.lowercase())
        val name = obj.optString("name", connectedDeviceName)
        val ip = obj.optString("ip", "")
        _state.value = BleProvisionState.Success(
          deviceId = id,
          deviceName = name,
          ip = ip,
        )
        mainHandler.postDelayed({ disconnectGatt() }, 500L)
      }
      "failed" -> {
        _state.value = BleProvisionState.ReadyForWifi(
          deviceName = connectedDeviceName,
          errorMessage = "ESP32 gagal konek ke Wi-Fi. Pastikan nama SSID (2.4 GHz) dan password benar.",
        )
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun writeDescriptorCompat(
    gatt: BluetoothGatt,
    descriptor: BluetoothGattDescriptor,
    value: ByteArray,
  ): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      gatt.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
    } else {
      descriptor.value = value
      gatt.writeDescriptor(descriptor)
    }
  }

  @Suppress("DEPRECATION")
  private fun writeCharacteristicCompat(
    gatt: BluetoothGatt,
    characteristic: BluetoothGattCharacteristic,
    value: ByteArray,
  ): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      gatt.writeCharacteristic(
        characteristic,
        value,
        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
      ) == BluetoothGatt.GATT_SUCCESS
    } else {
      characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
      characteristic.value = value
      gatt.writeCharacteristic(characteristic)
    }
  }
}
