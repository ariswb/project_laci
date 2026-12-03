package id.asad.relay8.ui.provision

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.asad.relay8.ble.BleProvisioningManager
import id.asad.relay8.data.BleProvisionState
import id.asad.relay8.data.DevicePrefsRepository
import id.asad.relay8.data.DiscoveredBleDevice

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddDeviceScreen(
  onBack: () -> Unit,
  onDeviceAdded: (String) -> Unit,
) {
  val context = LocalContext.current
  val repo = remember { DevicePrefsRepository.getInstance(context) }
  val bleManager = remember { BleProvisioningManager(context) }

  val bleDevices by bleManager.scanResults.collectAsStateWithLifecycle()
  val provState by bleManager.state.collectAsStateWithLifecycle()

  var hasBlePermission by remember { mutableStateOf(checkBlePermissions(context)) }
  var ssidInput by remember { mutableStateOf(detectCurrentSsid(context)) }
  var passInput by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }

  val permissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestMultiplePermissions()
  ) { result ->
    val granted = result.values.all { it }
    hasBlePermission = granted || checkBlePermissions(context)
    if (hasBlePermission) {
      bleManager.startScan()
    }
  }

  DisposableEffect(Unit) {
    onDispose { bleManager.close() }
  }

  LaunchedEffect(hasBlePermission) {
    if (hasBlePermission) {
      bleManager.startScan()
    }
  }

  LaunchedEffect(provState) {
    val st = provState
    if (st is BleProvisionState.Success) {
      repo.upsertDevice(
        id = st.deviceId,
        name = st.deviceName,
        ip = st.ip,
      )
      onDeviceAdded(st.deviceId)
    }
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Tambah Alat via BLE", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          TextButton(onClick = onBack) {
            Text("< Kembali")
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
      )
    }
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      if (!hasBlePermission) {
        Card(
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(16.dp),
        ) {
          Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              "Izin Bluetooth Diperlukan",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
            )
            Text(
              "Aplikasi memerlukan izin Bluetooth (Perangkat Terdekat) untuk mencari board Relay8 dan mengirimkan konfigurasi Wi-Fi rumah Anda.",
              style = MaterialTheme.typography.bodyMedium,
            )
            Button(
              onClick = { permissionLauncher.launch(requiredBlePermissions()) }
            ) {
              Text("Berikan Izin Bluetooth")
            }
          }
        }
        return@Column
      }

      when (val st = provState) {
        is BleProvisionState.Idle,
        is BleProvisionState.Scanning,
        is BleProvisionState.Error -> {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                "1. Pilih Perangkat Relay8",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                if (st is BleProvisionState.Scanning)
                  "Memindai sinyal BLE di sekitar Anda..."
                else
                  "Pastikan LED di board ESP32 berkedip cepat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (st is BleProvisionState.Scanning) {
              CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
            } else {
              OutlinedButton(onClick = { bleManager.startScan() }) {
                Text("Scan Ulang")
              }
            }
          }

          if (st is BleProvisionState.Error) {
            Card(
              colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
              ),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text(
                st.message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
              )
            }
          }

          if (bleDevices.isEmpty()) {
            Card(
              modifier = Modifier.fillMaxWidth(),
              colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
              ),
            ) {
              Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  "Belum menemukan \"Relay8-XXXX\"",
                  fontWeight = FontWeight.SemiBold,
                )
                Text(
                  "• Pastikan Bluetooth HP menyala dan dekatkan HP ke alat.\n• Jika alat sebelumnya sudah pernah terhubung ke Wi-Fi lain, tahan tombol BOOT di board selama 5 detik untuk masuk kembali ke Mode Pairing BLE.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          } else {
            LazyColumn(
              verticalArrangement = Arrangement.spacedBy(10.dp),
              contentPadding = PaddingValues(bottom = 24.dp),
            ) {
              items(bleDevices, key = { it.address }) { dev ->
                BleDeviceItem(
                  device = dev,
                  onSelect = { bleManager.connectToDevice(dev) },
                )
              }
            }
          }
        }

        is BleProvisionState.ConnectingBle -> {
          Card(modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier.padding(20.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
              CircularProgressIndicator(modifier = Modifier.size(28.dp))
              Column {
                Text("Menghubungkan ke ${st.deviceName}...", fontWeight = FontWeight.SemiBold)
                Text(
                  "Membuka saluran BLE GATT",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }

        is BleProvisionState.ReadyForWifi -> {
          Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
          ) {
            Column(
              modifier = Modifier.padding(20.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Text(
                "2. Atur Wi-Fi untuk ${st.deviceName}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "Masukkan nama Wi-Fi (2.4 GHz) dan password yang sama dengan yang dipakai HP Anda:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )

              if (st.errorMessage != null) {
                Text(
                  st.errorMessage,
                  color = MaterialTheme.colorScheme.error,
                  style = MaterialTheme.typography.bodySmall,
                )
              }

              OutlinedTextField(
                value = ssidInput,
                onValueChange = { ssidInput = it },
                label = { Text("Nama Wi-Fi (SSID 2.4 GHz)") },
                placeholder = { Text("Contoh: WiFiRumah") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )

              OutlinedTextField(
                value = passInput,
                onValueChange = { passInput = it },
                label = { Text("Password Wi-Fi") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                  TextButton(onClick = { showPassword = !showPassword }) {
                    Text(if (showPassword) "Sembunyi" else "Lihat")
                  }
                },
                modifier = Modifier.fillMaxWidth(),
              )

              Spacer(Modifier.height(4.dp))

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                OutlinedButton(
                  onClick = { bleManager.startScan() },
                  modifier = Modifier.weight(1f),
                ) {
                  Text("Ganti Alat")
                }
                Button(
                  enabled = ssidInput.isNotBlank(),
                  onClick = { bleManager.sendWifiCredentials(ssidInput, passInput) },
                  modifier = Modifier.weight(1f),
                ) {
                  Text("Kirim ke Alat")
                }
              }
            }
          }
        }

        is BleProvisionState.SendingWifi -> {
          Card(modifier = Modifier.fillMaxWidth()) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              CircularProgressIndicator()
              Text(
                st.stageText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
              )
              Text(
                "Mohon tunggu hingga 15 detik sampai ESP32 mendapatkan alamat IP dari router...",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        is BleProvisionState.Success -> {
          Card(modifier = Modifier.fillMaxWidth()) {
            Column(
              modifier = Modifier.padding(24.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                "Berhasil Terhubung!",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text("Alat ${st.deviceName} aktif di IP ${st.ip}. Membuka panel kontrol...")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun BleDeviceItem(
  device: DiscoveredBleDevice,
  onSelect: () -> Unit,
) {
  Card(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onSelect),
    shape = RoundedCornerShape(14.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column {
        Text(device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
          "BLE: ${device.address} • Sinyal: ${device.rssi} dBm",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      FilledTonalButton(onClick = onSelect) {
        Text("Pilih")
      }
    }
  }
}

private fun requiredBlePermissions(): Array<String> {
  return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    arrayOf(
      Manifest.permission.BLUETOOTH_SCAN,
      Manifest.permission.BLUETOOTH_CONNECT,
      Manifest.permission.ACCESS_FINE_LOCATION,
    )
  } else {
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
  }
}

private fun checkBlePermissions(context: Context): Boolean {
  return requiredBlePermissions().all { perm ->
    ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
  }
}

@Suppress("DEPRECATION")
private fun detectCurrentSsid(context: Context): String {
  return try {
    val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    val raw = wm.connectionInfo?.ssid?.trim('"').orEmpty()
    if (raw.equals("<unknown ssid>", ignoreCase = true)) "" else raw
  } catch (_: Exception) {
    ""
  }
}
