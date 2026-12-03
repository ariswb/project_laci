package id.asad.relay8.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.asad.relay8.data.DeviceLiveStatus
import id.asad.relay8.data.DevicePrefsRepository
import id.asad.relay8.data.SavedDevice
import id.asad.relay8.network.MdnsDiscoveryManager
import id.asad.relay8.network.RelayApiClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceListScreen(
  onAddDeviceClick: () -> Unit,
  onOpenDevice: (String) -> Unit,
) {
  val context = LocalContext.current
  val repo = remember { DevicePrefsRepository.getInstance(context) }
  val mdns = remember { MdnsDiscoveryManager(context) }
  val scope = rememberCoroutineScope()

  val savedDevices by repo.devices.collectAsStateWithLifecycle()
  val lanDiscovered by mdns.discoveredDevices.collectAsStateWithLifecycle()
  val liveStatuses = remember { mutableStateMapOf<String, DeviceLiveStatus>() }

  var deleteTarget by remember { mutableStateOf<SavedDevice?>(null) }
  var showManualIpDialog by remember { mutableStateOf(false) }

  DisposableEffect(Unit) {
    mdns.startDiscovery()
    onDispose { mdns.stopDiscovery() }
  }

  // Perbarui IP otomatis bila ditemukan via mDNS
  LaunchedEffect(lanDiscovered, savedDevices) {
    lanDiscovered.forEach { (id, found) ->
      repo.updateLastIp(id, found.ip)
    }
  }

  // Polling ringan status tiap perangkat tersimpan
  LaunchedEffect(savedDevices, lanDiscovered) {
    while (isActive) {
      for (dev in savedDevices) {
        val targetIp = lanDiscovered[dev.id]?.ip?.ifBlank { dev.lastIp } ?: dev.lastIp
        if (targetIp.isNotBlank()) {
          val res = RelayApiClient.fetchStatus(targetIp)
          res.onSuccess { st ->
            liveStatuses[dev.id] = st
            repo.updateLastIp(dev.id, st.ip)
          }.onFailure {
            liveStatuses[dev.id] = DeviceLiveStatus(online = false, ip = targetIp)
          }
        }
      }
      delay(4000L)
    }
  }

  val unsavedLanDevices = remember(lanDiscovered, savedDevices) {
    val savedIds = savedDevices.map { it.id.lowercase() }.toSet()
    lanDiscovered.values.filter { it.id.lowercase() !in savedIds }
  }

  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Relay 8 Control", fontWeight = FontWeight.Bold)
            Text(
              "Kontrol Lokal Wi-Fi & BLE",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        actions = {
          TextButton(onClick = { showManualIpDialog = true }) {
            Text("+ IP")
          }
        },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
    },
    floatingActionButton = {
      ExtendedFloatingActionButton(
        onClick = onAddDeviceClick,
      ) {
        Text("+ Tambah Alat (BLE)", fontWeight = FontWeight.SemiBold)
      }
    },
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (savedDevices.isEmpty() && unsavedLanDevices.isEmpty()) {
        item {
          EmptyDeviceCard(onAddBle = onAddDeviceClick)
        }
      }

      if (savedDevices.isNotEmpty()) {
        item {
          Text(
            "Perangkat Saya",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
        }
        items(savedDevices, key = { it.id }) { dev ->
          val status = liveStatuses[dev.id]
          SavedDeviceCard(
            device = dev,
            status = status,
            onClick = { onOpenDevice(dev.id) },
            onDelete = { deleteTarget = dev },
          )
        }
      }

      if (unsavedLanDevices.isNotEmpty()) {
        item {
          Spacer(Modifier.height(8.dp))
          Text(
            "Terdeteksi di Wi-Fi Sama (mDNS)",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
          )
        }
        items(unsavedLanDevices, key = { it.id }) { found ->
          Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
              containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
            ),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(found.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                  "ID: ${found.id} • IP: ${found.ip}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              FilledTonalButton(
                onClick = {
                  repo.upsertDevice(id = found.id, name = found.name, ip = found.ip)
                  onOpenDevice(found.id)
                }
              ) {
                Text("Tambahkan")
              }
            }
          }
        }
      }
    }
  }

  deleteTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { deleteTarget = null },
      title = { Text("Hapus dari Daftar?") },
      text = {
        Text("Perangkat \"${target.name}\" hanya dihapus dari daftar aplikasi di HP ini (konfigurasi Wi-Fi di alat tidak terhapus).")
      },
      confirmButton = {
        Button(
          onClick = {
            repo.removeDevice(target.id)
            deleteTarget = null
          }
        ) {
          Text("Hapus")
        }
      },
      dismissButton = {
        TextButton(onClick = { deleteTarget = null }) {
          Text("Batal")
        }
      },
    )
  }

  if (showManualIpDialog) {
    var ipInput by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var errText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
      onDismissRequest = { if (!checking) showManualIpDialog = false },
      title = { Text("Tambah via Alamat IP") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            "Jika alat sudah terhubung ke Wi-Fi yang sama, masukkan IP lokalnya (contoh: 192.168.1.50):",
            style = MaterialTheme.typography.bodySmall,
          )
          OutlinedTextField(
            value = ipInput,
            onValueChange = {
              ipInput = it
              errText = null
            },
            singleLine = true,
            label = { Text("Alamat IP Alat") },
            placeholder = { Text("192.168.1.50") },
          )
          if (errText != null) {
            Text(errText!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
          }
        }
      },
      confirmButton = {
        Button(
          enabled = ipInput.isNotBlank() && !checking,
          onClick = {
            checking = true
            errText = null
            scope.launch {
              val cleanIp = ipInput.trim()
              RelayApiClient.fetchStatus(cleanIp).onSuccess { st ->
                val raw = runCatching {
                  java.net.URL("http://$cleanIp/api/info").readText()
                }.getOrDefault("")
                val obj = runCatching { org.json.JSONObject(raw) }.getOrNull()
                val devId = obj?.optString("id")?.takeIf { it.isNotBlank() } ?: "relay8-$cleanIp"
                val devName = obj?.optString("name")?.takeIf { it.isNotBlank() } ?: "Relay 8 ($cleanIp)"
                repo.upsertDevice(id = devId, name = devName, ip = st.ip)
                checking = false
                showManualIpDialog = false
                onOpenDevice(devId)
              }.onFailure {
                checking = false
                errText = "Tidak dapat menghubungi alat di $cleanIp. Pastikan 1 Wi-Fi yang sama."
              }
            }
          },
        ) {
          Text(if (checking) "Mengecek..." else "Hubungkan")
        }
      },
      dismissButton = {
        TextButton(
          enabled = !checking,
          onClick = { showManualIpDialog = false },
        ) {
          Text("Batal")
        }
      },
    )
  }
}

@Composable
private fun EmptyDeviceCard(onAddBle: () -> Unit) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        "Belum Ada Perangkat Relay",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
      Text(
        "Nyalakan board ESP32_Relay_X8 Anda (LED berkedip menandakan Mode Pairing BLE), lalu tekan tombol di bawah untuk mengatur Wi-Fi alat.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Button(onClick = onAddBle) {
        Text("+ Tambah Alat Baru via BLE")
      }
    }
  }
}

@Composable
private fun SavedDeviceCard(
  device: SavedDevice,
  status: DeviceLiveStatus?,
  onClick: () -> Unit,
  onDelete: () -> Unit,
) {
  val isOnline = status?.online == true
  val activeCount = status?.relays?.count { it } ?: 0

  Card(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    shape = RoundedCornerShape(16.dp),
    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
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
              .background(if (isOnline) Color(0xFF2E7D32) else Color(0xFF9E9E9E))
          )
          Spacer(Modifier.width(8.dp))
          Text(
            device.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
          )
        }
        Text(
          if (isOnline) "ONLINE • $activeCount/8 ON" else "OFFLINE",
          style = MaterialTheme.typography.labelMedium,
          color = if (isOnline) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant,
          fontWeight = FontWeight.SemiBold,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column {
          Text(
            "ID: ${device.id} • IP: ${status?.ip?.ifBlank { device.lastIp } ?: device.lastIp.ifBlank { "-" }}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (isOnline) {
            val sensorLabel = if (status.sensor19Connected) "TERHUBUNG (GND)" else "TERPUTUS"
            Text(
              "Sensor GPIO 19: $sensorLabel",
              style = MaterialTheme.typography.bodySmall,
              color = if (status.sensor19Connected) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant,
              fontWeight = FontWeight.Medium,
            )
            if (status.ssid.isNotBlank()) {
              Text(
                "Wi-Fi: ${status.ssid} (${status.rssi} dBm)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        OutlinedButton(
          onClick = onDelete,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
          Text("Hapus", style = MaterialTheme.typography.labelSmall)
        }
      }
    }
  }
}
