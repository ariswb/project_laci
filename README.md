# Project Laci — ESP32 Relay 8 Channel + Android App (Kotlin)

Sistem kontrol pintar **ESP32 Relay 8 Channel (`ESP32_Relay_X8`)** beserta aplikasi **Android Native (Kotlin + Jetpack Compose)** untuk *Add Device* via **Bluetooth Low Energy (BLE)**, pencarian otomatis **mDNS (`_relay8._tcp`)**, kontrol 8 relay + **Pulse/Timer**, pembacaan **Sensor Kontak Kering (`GPIO 19`)**, dan update firmware nirkabel (**OTA**).

## Struktur Direktori

- **`Relay8Smart/`** — Firmware utama ESP32 (`Relay8Smart.ino`):
  - BLE Wi-Fi Provisioning (`Relay8-XXXX`) & penyimpanan kredensial permanen di NVS (`Preferences`)
  - mDNS (`relay8-xxxx.local` / `_relay8._tcp`) + HTTP REST Server (Port `80`)
  - Kontrol 8 channel relay (`ON`/`OFF`, Semua `ON`/`OFF`, serta `Pulse/Timer` otomatis per channel)
  - Pembacaan sensor kontak kering di **`GPIO 19` ke `GND`** (`INPUT_PULLUP` + *debounce* `50 ms`)
  - Reset Wi-Fi via aplikasi atau tahan tombol fisik **`BOOT` (`IO0`) selama 5 detik**
  - Endpoint update nirkabel OTA (`POST /api/ota`)
- **`TesRelay8Channel/`** — Sketch pengujian dasar berurutan Relay 1–8 via Serial (`115200` baud, kirim karakter `'t'`).
- **`Relay8Android/`** — Aplikasi Android Native (**Kotlin + Jetpack Compose**):
  - `DeviceListScreen`: Daftar perangkat, status *Online/Offline*, status sensor `GPIO 19`, dan deteksi otomatis mDNS.
  - `AddDeviceScreen`: Pemindaian BLE & pengiriman SSID + Password Wi-Fi 2.4 GHz ke ESP32.
  - `RelayControlScreen`: Panel saklar 8 relay, tombol *Pulse/Timer* dengan hitung mundur *real-time*, kustomisasi nama tiap relay & sensor, serta tombol *Reset Wi-Fi*.

## Konfigurasi Pin `ESP32_Relay_X8`

| Fungsi | GPIO ESP32 | Keterangan |
| :--- | :--- | :--- |
| **Relay 1 – 8** | `32, 33, 25, 26, 27, 14, 12, 13` | Aktif `HIGH` (`LOW` = OFF) |
| **Sensor Kontak** | `19` (+ `GND`) | `INPUT_PULLUP` (`LOW` = Terhubung ke `GND`, `HIGH` = Terputus) |
| **LED Indikator** | `23` | Kedip cepat = Mode Pairing BLE, Stabil = Terhubung Wi-Fi |
| **Tombol Reset Wi-Fi** | `0` (`BOOT`) | Tahan 5 detik untuk hapus Wi-Fi di NVS |

## Kompilasi & Upload

### Firmware ESP32 (`arduino-cli`)
```bash
arduino-cli compile --fqbn esp32:esp32:esp32:PartitionScheme=min_spiffs,UploadSpeed=115200 ./Relay8Smart
arduino-cli upload -p /dev/cu.usbmodem1401 --fqbn esp32:esp32:esp32:PartitionScheme=min_spiffs,UploadSpeed=115200 ./Relay8Smart
```

### Aplikasi Android (`Gradle`)
```bash
cd Relay8Android
./gradlew assembleDebug
```
