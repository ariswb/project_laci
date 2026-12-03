package id.asad.relay8.ui.control

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.asad.relay8.data.DeviceLiveStatus
import id.asad.relay8.data.DevicePrefsRepository
import id.asad.relay8.network.MdnsDiscoveryManager
import id.asad.relay8.network.RelayApiClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelayControlScreen(
  deviceId: String,
  onBack: () -> Unit,
) {
  val context = LocalContext.current
  val repo = remember { DevicePrefsRepository.getInstance(context) }
  val mdns = remember { MdnsDiscoveryManager(context) }
  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  val devices by repo.devices.collectAsStateWithLifecycle()
  val lanDevices by mdns.discoveredDevices.collectAsStateWithLifecycle()

  val device = devices.firstOrNull { it.id.equals(deviceId, ignoreCase = true) }
  val activeIp = lanDevices[deviceId.lowercase()]?.ip?.takeIf { it.isNotBlank() }
    ?: device?.lastIp.orEmpty()

  var status by remember { mutableStateOf(DeviceLiveStatus(online = false, ip = activeIp)) }
  var editingChannel by remember { mutableStateOf<Int?>(null) }
  var showEditSensorDialog by remember { mutableStateOf(false) }
  var showResetWifiDialog by remember { mutableStateOf(false) }

  DisposableEffect(Unit) {
    mdns.startDiscovery()
    onDispose { mdns.stopDiscovery() }
  }

  LaunchedEffect(activeIp) {
    if (activeIp.isBlank()) return@LaunchedEffect
    repo.updateLastIp(deviceId, activeIp)
    while (isActive) {
      RelayApiClient.fetchStatus(activeIp).onSuccess { st ->
        status = st
        repo.updateLastIp(deviceId, st.ip)
      }.onFailure {
        status = status.copy(online = false, ip = activeIp)
      }
      val hasActivePulse = status.remainingMs.any { it > 0L }
      delay(if (hasActivePulse) 500L else 800L)
    }
  }

  fun sendRelayToggle(channelIdx: Int, turnOn: Boolean) {
    if (activeIp.isBlank()) return
    // Optimistic UI update
    val optimistic = status.relays.toMutableList().also { it[channelIdx] = turnOn }
    status = status.copy(relays = optimistic)

    scope.launch {
      RelayApiClient.setRelay(ip = activeIp, channel = channelIdx + 1, on = turnOn)
        .onSuccess { status = it }
        .onFailure {
          snackbarHostState.showSnackbar("Gagal mengubah Relay ${channelIdx + 1}. Periksa koneksi Wi-Fi.")
        }
    }
  }

  fun sendRelayPulse(channelIdx: Int, seconds: Int) {
    if (activeIp.isBlank()) return
    val durationMs = seconds.coerceIn(1, 3600) * 1000L
    scope.launch {
      RelayApiClient.pulseRelay(ip = activeIp, channel = channelIdx + 1, durationMs = durationMs)
        .onSuccess { status = it }
        .onFailure {
          snackbarHostState.showSnackbar("Gagal mengirim perintah Pulse ke Relay ${channelIdx + 1}.")
        }
    }
  }

  fun sendAll(turnOn: Boolean) {
    if (activeIp.isBlank()) return
    scope.launch {
      RelayApiClient.setAllRelays(ip = activeIp, on = turnOn)
        .onSuccess { status = it }
        .onFailure {
          snackbarHostState.showSnackbar("Gagal mengirim perintah Semua Relay.")
        }
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(device?.name ?: deviceId, fontWeight = FontWeight.Bold)
            Text(
              if (status.online) "Online • ${status.ip}" else "Mencari alat di jaringan... (${activeIp.ifBlank { "mDNS" }})",
              style = MaterialTheme.typography.labelSmall,
              color = if (status.online) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        navigationIcon = {
          TextButton(onClick = onBack) {
            Text("< Kembali")
          }
        },
        actions = {
          TextButton(onClick = { showResetWifiDialog = true }) {
            Text("Reset Wi-Fi", color = MaterialTheme.colorScheme.error)
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
    },
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // Kartu Info & Kontrol Cepat Semua Relay
      item {
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          ),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                  modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (status.online) Color(0xFF2E7D32) else Color(0xFFB71C1C))
                )
                Spacer(Modifier.width(8.dp))
                Text(
                  if (status.online) {
                    "Wi-Fi: ${status.ssid.ifBlank { "Terhubung" }} (${status.rssi} dBm)"
                  } else {
                    "Tidak Terhubung (Pastikan HP di Wi-Fi yang sama)"
                  },
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.Medium,
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Button(
                enabled = status.online,
                onClick = { sendAll(true) },
                modifier = Modifier.weight(1f),
              ) {
                Text("Semua ON")
              }
              OutlinedButton(
                enabled = status.online,
                onClick = { sendAll(false) },
                modifier = Modifier.weight(1f),
              ) {
                Text("Semua OFF")
              }
            }
          }
        }
      }

      // Kartu Indikator Sensor GPIO 19
      item {
        val sensorLabel = device?.sensorName ?: "Sensor GPIO 19"
        val isSensorConnected = status.online && status.sensor19Connected
        val cardBg = when {
          !status.online -> MaterialTheme.colorScheme.surfaceContainerLow
          isSensorConnected -> Color(0xFFE8F5E9)
          else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }

        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = cardBg),
          elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
              modifier = Modifier.weight(1f),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Box(
                modifier = Modifier
                  .size(14.dp)
                  .clip(CircleShape)
                  .background(
                    when {
                      !status.online -> Color(0xFF9E9E9E)
                      isSensorConnected -> Color(0xFF2E7D32)
                      else -> Color(0xFFEF6C00)
                    }
                  )
              )
              Spacer(Modifier.width(12.dp))
              Column {
                Text(
                  "$sensorLabel (GPIO 19)",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = if (isSensorConnected) Color(0xFF1B5E20) else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  when {
                    !status.online -> "Menunggu koneksi alat..."
                    isSensorConnected -> "Status: TERHUBUNG KE GND (CONNECTED)"
                    else -> "Status: TERPUTUS / TERBUKA (OPEN)"
                  },
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.SemiBold,
                  color = when {
                    !status.online -> MaterialTheme.colorScheme.onSurfaceVariant
                    isSensorConnected -> Color(0xFF2E7D32)
                    else -> Color(0xFFEF6C00)
                  },
                )
              }
            }
            TextButton(onClick = { showEditSensorDialog = true }) {
              Text("Ubah Nama", style = MaterialTheme.typography.labelMedium)
            }
          }
        }
      }

      // Daftar 8 Channel Relay
      items(8) { idx ->
        val label = device?.channelNames?.getOrNull(idx) ?: "Relay ${idx + 1}"
        val pulseSec = device?.defaultPulseSec?.getOrNull(idx) ?: 3
        val isOn = status.relays.getOrNull(idx) == true
        val remMs = status.remainingMs.getOrNull(idx) ?: 0L

        RelayChannelCard(
          channelNumber = idx + 1,
          label = label,
          isOn = isOn,
          remainingMs = remMs,
          defaultPulseSec = pulseSec,
          enabled = status.online,
          onToggle = { turnOn -> sendRelayToggle(idx, turnOn) },
          onPulse = { sendRelayPulse(idx, pulseSec) },
          onEditConfig = { editingChannel = idx },
        )
      }
    }
  }

  // Dialog Edit Nama & Durasi Pulse per Relay
  editingChannel?.let { chIdx ->
    val currentLabel = device?.channelNames?.getOrNull(chIdx) ?: "Relay ${chIdx + 1}"
    val currentPulse = device?.defaultPulseSec?.getOrNull(chIdx) ?: 3

    ChannelConfigDialog(
      channelNumber = chIdx + 1,
      initialLabel = currentLabel,
      initialPulseSec = currentPulse,
      onDismiss = { editingChannel = null },
      onSave = { newLabel, newPulseSec ->
        repo.updateChannelSetting(
          deviceId = deviceId,
          channelIndex = chIdx,
          newLabel = newLabel,
          pulseSec = newPulseSec,
        )
        editingChannel = null
      },
    )
  }

  // Dialog Ubah Nama Sensor GPIO 19
  if (showEditSensorDialog) {
    var sensorNameInput by remember { mutableStateOf(device?.sensorName ?: "Sensor GPIO 19") }
    AlertDialog(
      onDismissRequest = { showEditSensorDialog = false },
      title = { Text("Nama Sensor (GPIO 19)") },
      text = {
        OutlinedTextField(
          value = sensorNameInput,
          onValueChange = { sensorNameInput = it },
          singleLine = true,
          label = { Text("Nama Sensor") },
          placeholder = { Text("Contoh: Sensor Pintu / Pelampung Air") },
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        Button(
          onClick = {
            repo.updateSensorName(deviceId, sensorNameInput.trim())
            showEditSensorDialog = false
          }
        ) {
          Text("Simpan")
        }
      },
      dismissButton = {
        TextButton(onClick = { showEditSensorDialog = false }) {
          Text("Batal")
        }
      },
    )
  }

  // Dialog Konfirmasi Reset Wi-Fi Alat
  if (showResetWifiDialog) {
    AlertDialog(
      onDismissRequest = { showResetWifiDialog = false },
      title = { Text("Reset Wi-Fi Alat?") },
      text = {
        Text("Konfigurasi Wi-Fi di dalam ESP32 akan dihapus dan alat akan kembali ke Mode Pairing BLE (LED berkedip cepat). Anda perlu melakukan Tambah Alat ulang untuk mengganti Wi-Fi.")
      },
      confirmButton = {
        Button(
          colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
          onClick = {
            showResetWifiDialog = false
            scope.launch {
              if (activeIp.isNotBlank()) {
                RelayApiClient.resetDeviceWifi(activeIp)
              }
              repo.removeDevice(deviceId)
              onBack()
            }
          },
        ) {
          Text("Reset & Hapus")
        }
      },
      dismissButton = {
        TextButton(onClick = { showResetWifiDialog = false }) {
          Text("Batal")
        }
      },
    )
  }
}

@Composable
private fun RelayChannelCard(
  channelNumber: Int,
  label: String,
  isOn: Boolean,
  remainingMs: Long,
  defaultPulseSec: Int,
  enabled: Boolean,
  onToggle: (Boolean) -> Unit,
  onPulse: () -> Unit,
  onEditConfig: () -> Unit,
) {
  val containerColor = if (isOn) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
  } else {
    MaterialTheme.colorScheme.surfaceContainerLow
  }

  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    colors = CardDefaults.cardColors(containerColor = containerColor),
    elevation = CardDefaults.cardElevation(defaultElevation = if (isOn) 3.dp else 1.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            "CH $channelNumber • $label",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
          if (isOn && remainingMs > 0L) {
            val secFormatted = "%.1f".format(remainingMs / 1000.0)
            Text(
              "Timer Pulse aktif: mati dalam $secFormatted dtk",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.SemiBold,
            )
          } else {
            Text(
              if (isOn) "Status: MENYALA (ON)" else "Status: MATI (OFF)",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Switch(
          checked = isOn,
          enabled = enabled,
          onCheckedChange = onToggle,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilledTonalButton(
          enabled = enabled,
          onClick = onPulse,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        ) {
          Text("Pulse ${defaultPulseSec}d", style = MaterialTheme.typography.labelMedium)
        }
        TextButton(
          onClick = onEditConfig,
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        ) {
          Text("Atur Nama & Timer", style = MaterialTheme.typography.labelMedium)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChannelConfigDialog(
  channelNumber: Int,
  initialLabel: String,
  initialPulseSec: Int,
  onDismiss: () -> Unit,
  onSave: (String, Int) -> Unit,
) {
  var nameText by remember { mutableStateOf(initialLabel) }
  var pulseText by remember { mutableStateOf(initialPulseSec.toString()) }
  val presets = listOf(1, 3, 5, 10, 30, 60)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Pengaturan Channel $channelNumber") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
          value = nameText,
          onValueChange = { nameText = it },
          singleLine = true,
          label = { Text("Nama Saklar") },
          placeholder = { Text("Contoh: Lampu Teras / Pagar") },
          modifier = Modifier.fillMaxWidth(),
        )

        Text(
          "Durasi Tombol Pulse / Timer (detik):",
          style = MaterialTheme.typography.labelLarge,
        )

        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          presets.forEach { sec ->
            FilterChip(
              selected = pulseText == sec.toString(),
              onClick = { pulseText = sec.toString() },
              label = { Text("${sec}d") },
            )
          }
        }

        OutlinedTextField(
          value = pulseText,
          onValueChange = { input -> pulseText = input.filter { it.isDigit() } },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          label = { Text("Durasi Kustom (1 - 3600 detik)") },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val parsedPulse = pulseText.toIntOrNull()?.coerceIn(1, 3600) ?: initialPulseSec
          onSave(nameText.trim(), parsedPulse)
        }
      ) {
        Text("Simpan")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Batal")
      }
    },
  )
}
