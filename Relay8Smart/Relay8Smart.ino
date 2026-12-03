#include <Arduino.h>
#include <WiFi.h>
#include <Preferences.h>
#include <ESPmDNS.h>
#include <WebServer.h>
#include <Update.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include "esp_mac.h"

// ==================== KONFIGURASI HARDWARE ESP32_Relay_X8 ====================
const uint8_t RELAY_COUNT = 8;
const uint8_t RELAY_PINS[RELAY_COUNT] = {32, 33, 25, 26, 27, 14, 12, 13};
const bool ACTIVE_LOW = false;
const uint8_t RELAY_ON  = ACTIVE_LOW ? LOW : HIGH;
const uint8_t RELAY_OFF = ACTIVE_LOW ? HIGH : LOW;

const uint8_t STATUS_LED_PIN = 23; // LED indikator bawaan ESP32_Relay_X8
const uint8_t BOOT_BTN_PIN   = 0;  // Tombol BOOT/IO0 untuk reset Wi-Fi (tahan 5 detik)
const uint8_t SENSOR_PIN     = 19; // Sensor kontak kering (GPIO 19 ke GND = Connected)

// ==================== UUID BLE PROVISIONING ====================
#define SERVICE_UUID        "4fafc201-1fb5-459e-8fcc-c5c9c331914b"
#define CHAR_WIFI_CFG_UUID  "beb5483e-36e1-4688-b7f5-ea07361b26a8"
#define CHAR_PROV_STAT_UUID "beb5483e-36e1-4688-b7f5-ea07361b26a9"

// ==================== STATE GLOBAL ====================
Preferences prefs;
WebServer server(80);

String deviceId;    // contoh: "relay8-c4b4"
String bleName;     // contoh: "Relay8-C4B4"
String savedSsid;
String savedPass;

bool relayStates[RELAY_COUNT] = {false};
unsigned long pulseEndMs[RELAY_COUNT] = {0};

bool sensorConnected = false;
bool lastRawSensor = false;
unsigned long lastSensorChangeMs = 0;

bool bleActive = false;
bool networkServicesStarted = false;
unsigned long bleShutdownAtMs = 0;
unsigned long lastWifiRetryMs = 0;
unsigned long lastLedToggleMs = 0;
bool ledState = false;
unsigned long bootBtnPressedAtMs = 0;

BLEServer* pBleServer = nullptr;
BLECharacteristic* pStatChar = nullptr;

String rxBleBuffer;
volatile bool blePayloadReady = false;
String pendingBleJson;

// ==================== UTILITAS JSON SEDERHANA ====================
String jsonEscape(const String& in) {
  String out;
  out.reserve(in.length() + 8);
  for (size_t i = 0; i < in.length(); i++) {
    char c = in[i];
    if (c == '"' || c == '\\') {
      out += '\\';
      out += c;
    } else if (c == '\n') {
      out += "\\n";
    } else if (c == '\r') {
      out += "\\r";
    } else {
      out += c;
    }
  }
  return out;
}

bool extractJsonString(const String& json, const char* key, String& outVal) {
  String pattern = String("\"") + key + "\"";
  int keyIdx = json.indexOf(pattern);
  if (keyIdx < 0) return false;
  int colonIdx = json.indexOf(':', keyIdx + pattern.length());
  if (colonIdx < 0) return false;
  int startQuote = json.indexOf('"', colonIdx + 1);
  if (startQuote < 0) return false;

  outVal = "";
  for (int i = startQuote + 1; i < (int)json.length(); i++) {
    char c = json[i];
    if (c == '\\' && i + 1 < (int)json.length()) {
      outVal += json[++i];
    } else if (c == '"') {
      return true;
    } else {
      outVal += c;
    }
  }
  return false;
}

bool extractJsonInt(const String& json, const char* key, long& outVal) {
  String pattern = String("\"") + key + "\"";
  int keyIdx = json.indexOf(pattern);
  if (keyIdx < 0) return false;
  int colonIdx = json.indexOf(':', keyIdx + pattern.length());
  if (colonIdx < 0) return false;

  int i = colonIdx + 1;
  while (i < (int)json.length() && (json[i] == ' ' || json[i] == '\t' || json[i] == '\n' || json[i] == '\r')) {
    i++;
  }
  if (i >= (int)json.length()) return false;

  bool neg = false;
  if (json[i] == '-') {
    neg = true;
    i++;
  }
  if (i >= (int)json.length() || !isDigit(json[i])) return false;

  long val = 0;
  while (i < (int)json.length() && isDigit(json[i])) {
    val = val * 10 + (json[i] - '0');
    i++;
  }
  outVal = neg ? -val : val;
  return true;
}

bool extractJsonBool(const String& json, const char* key, bool& outVal) {
  String pattern = String("\"") + key + "\"";
  int keyIdx = json.indexOf(pattern);
  if (keyIdx < 0) return false;
  int colonIdx = json.indexOf(':', keyIdx + pattern.length());
  if (colonIdx < 0) return false;

  int i = colonIdx + 1;
  while (i < (int)json.length() && (json[i] == ' ' || json[i] == '\t' || json[i] == '\n' || json[i] == '\r')) {
    i++;
  }
  if (json.startsWith("true", i) || json.startsWith("1", i)) {
    outVal = true;
    return true;
  }
  if (json.startsWith("false", i) || json.startsWith("0", i)) {
    outVal = false;
    return true;
  }
  return false;
}

// ==================== KONTROL RELAY ====================
void setRelayChannel(uint8_t index, bool on, unsigned long durationMs = 0) {
  if (index >= RELAY_COUNT) return;
  relayStates[index] = on;
  digitalWrite(RELAY_PINS[index], on ? RELAY_ON : RELAY_OFF);
  if (on && durationMs > 0) {
    pulseEndMs[index] = millis() + durationMs;
    if (pulseEndMs[index] == 0) pulseEndMs[index] = 1;
  } else {
    pulseEndMs[index] = 0;
  }
}

void setAllRelays(bool on) {
  for (uint8_t i = 0; i < RELAY_COUNT; i++) {
    setRelayChannel(i, on, 0);
  }
}

void updatePulseTimers() {
  unsigned long now = millis();
  for (uint8_t i = 0; i < RELAY_COUNT; i++) {
    if (relayStates[i] && pulseEndMs[i] != 0) {
      if ((long)(now - pulseEndMs[i]) >= 0) {
        setRelayChannel(i, false, 0);
        Serial.printf("[PULSE] Relay %u otomatis OFF\n", i + 1);
      }
    }
  }
}

void updateSensorState() {
  bool rawConnected = (digitalRead(SENSOR_PIN) == LOW);
  unsigned long now = millis();
  if (rawConnected != lastRawSensor) {
    lastRawSensor = rawConnected;
    lastSensorChangeMs = now;
  }
  if ((now - lastSensorChangeMs) >= 50 && sensorConnected != rawConnected) {
    sensorConnected = rawConnected;
    Serial.printf("[SENSOR] GPIO %u -> %s\n", SENSOR_PIN, sensorConnected ? "TERHUBUNG (GND)" : "TERPUTUS (OPEN)");
  }
}

String buildStatusJson() {
  unsigned long now = millis();
  String json = "{";
  json += "\"ok\":true,";
  json += "\"id\":\"" + deviceId + "\",";
  json += "\"name\":\"" + bleName + "\",";
  json += "\"ip\":\"" + WiFi.localIP().toString() + "\",";
  json += "\"ssid\":\"" + jsonEscape(WiFi.SSID()) + "\",";
  json += "\"rssi\":" + String(WiFi.RSSI()) + ",";
  json += "\"sensor19\":" + String(sensorConnected ? "true" : "false") + ",";
  json += "\"relays\":[";
  for (uint8_t i = 0; i < RELAY_COUNT; i++) {
    if (i > 0) json += ",";
    json += relayStates[i] ? "true" : "false";
  }
  json += "],\"remainingMs\":[";
  for (uint8_t i = 0; i < RELAY_COUNT; i++) {
    if (i > 0) json += ",";
    long rem = 0;
    if (relayStates[i] && pulseEndMs[i] != 0) {
      rem = (long)(pulseEndMs[i] - now);
      if (rem < 0) rem = 0;
    }
    json += String(rem);
  }
  json += "]}";
  return json;
}

// ==================== BLE PROVISIONING ====================
void notifyBleStatus(const String& payload) {
  if (!bleActive || pStatChar == nullptr) return;
  pStatChar->setValue(payload.c_str());
  pStatChar->notify();
  Serial.println("[BLE] Status -> " + payload);
}

class ServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer* pServer) override {
    Serial.println("[BLE] Perangkat Android terhubung");
  }
  void onDisconnect(BLEServer* pServer) override {
    Serial.println("[BLE] Perangkat Android terputus");
    rxBleBuffer = "";
    if (bleActive && bleShutdownAtMs == 0) {
      BLEDevice::startAdvertising();
      Serial.println("[BLE] Advertising dilanjutkan");
    }
  }
};

class WifiConfigCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* pCharacteristic) override {
    String chunk = pCharacteristic->getValue();
    if (chunk.length() == 0) return;

    if (chunk.startsWith("{")) {
      rxBleBuffer = chunk;
    } else {
      rxBleBuffer += chunk;
    }

    if (rxBleBuffer.indexOf('}') >= 0) {
      pendingBleJson = rxBleBuffer;
      rxBleBuffer = "";
      blePayloadReady = true;
    } else if (rxBleBuffer.length() > 512) {
      rxBleBuffer = "";
    }
  }
};

void startBleProvisioning() {
  if (bleActive) return;

  BLEDevice::init(bleName.c_str());
  BLEDevice::setMTU(256);

  pBleServer = BLEDevice::createServer();
  pBleServer->setCallbacks(new ServerCallbacks());

  BLEService* pService = pBleServer->createService(SERVICE_UUID);

  BLECharacteristic* pCfgChar = pService->createCharacteristic(
    CHAR_WIFI_CFG_UUID,
    BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR
  );
  pCfgChar->setCallbacks(new WifiConfigCallbacks());

  pStatChar = pService->createCharacteristic(
    CHAR_PROV_STAT_UUID,
    BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY
  );
  pStatChar->addDescriptor(new BLE2902());
  pStatChar->setValue("{\"state\":\"idle\"}");

  pService->start();

  BLEAdvertising* pAdvertising = BLEDevice::getAdvertising();
  pAdvertising->addServiceUUID(SERVICE_UUID);
  pAdvertising->setScanResponse(true);
  pAdvertising->setMinPreferred(0x06);
  BLEDevice::startAdvertising();

  bleActive = true;
  bleShutdownAtMs = 0;
  Serial.println("[BLE] Mode Pairing aktif sebagai: " + bleName);
}

void stopBleProvisioning() {
  if (!bleActive) return;
  Serial.println("[BLE] Mematikan BLE karena Wi-Fi sudah aktif...");
  BLEDevice::deinit(true);
  pBleServer = nullptr;
  pStatChar = nullptr;
  bleActive = false;
  bleShutdownAtMs = 0;
}

// ==================== HTTP SERVER & mDNS ====================
void sendCorsHeaders() {
  server.sendHeader("Access-Control-Allow-Origin", "*");
  server.sendHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  server.sendHeader("Access-Control-Allow-Headers", "Content-Type");
}

void setupHttpRoutes() {
  server.on("/api/info", HTTP_GET, []() {
    sendCorsHeaders();
    server.send(200, "application/json", buildStatusJson());
  });

  server.on("/api/status", HTTP_GET, []() {
    sendCorsHeaders();
    server.send(200, "application/json", buildStatusJson());
  });

  server.on("/api/relay", HTTP_OPTIONS, []() {
    sendCorsHeaders();
    server.send(204);
  });

  server.on("/api/relay", HTTP_POST, []() {
    sendCorsHeaders();
    String body = server.arg("plain");
    long ch = 0;
    bool on = false;
    long pulseMs = 0;

    if (!extractJsonInt(body, "ch", ch) || ch < 1 || ch > RELAY_COUNT || !extractJsonBool(body, "on", on)) {
      server.send(400, "application/json", "{\"ok\":false,\"error\":\"invalid_params\"}");
      return;
    }
    extractJsonInt(body, "pulseMs", pulseMs);
    if (pulseMs < 0) pulseMs = 0;
    if (pulseMs > 3600000L) pulseMs = 3600000L;

    setRelayChannel((uint8_t)(ch - 1), on, (unsigned long)pulseMs);
    Serial.printf("[HTTP] Relay %ld -> %s (pulseMs=%ld)\n", ch, on ? "ON" : "OFF", pulseMs);
    server.send(200, "application/json", buildStatusJson());
  });

  server.on("/api/pulse", HTTP_OPTIONS, []() {
    sendCorsHeaders();
    server.send(204);
  });

  server.on("/api/pulse", HTTP_POST, []() {
    sendCorsHeaders();
    String body = server.arg("plain");
    long ch = 0;
    long ms = 1000;

    if (!extractJsonInt(body, "ch", ch) || ch < 1 || ch > RELAY_COUNT) {
      server.send(400, "application/json", "{\"ok\":false,\"error\":\"invalid_channel\"}");
      return;
    }
    extractJsonInt(body, "ms", ms);
    if (ms < 100) ms = 100;
    if (ms > 3600000L) ms = 3600000L;

    setRelayChannel((uint8_t)(ch - 1), true, (unsigned long)ms);
    Serial.printf("[HTTP] Pulse Relay %ld selama %ld ms\n", ch, ms);
    server.send(200, "application/json", buildStatusJson());
  });

  server.on("/api/relay/all", HTTP_OPTIONS, []() {
    sendCorsHeaders();
    server.send(204);
  });

  server.on("/api/relay/all", HTTP_POST, []() {
    sendCorsHeaders();
    String body = server.arg("plain");
    bool on = false;
    if (!extractJsonBool(body, "on", on)) {
      server.send(400, "application/json", "{\"ok\":false,\"error\":\"invalid_params\"}");
      return;
    }
    setAllRelays(on);
    Serial.printf("[HTTP] Semua Relay -> %s\n", on ? "ON" : "OFF");
    server.send(200, "application/json", buildStatusJson());
  });

  server.on("/api/wifi/reset", HTTP_POST, []() {
    sendCorsHeaders();
    server.send(200, "application/json", "{\"ok\":true,\"message\":\"wifi_cleared_restarting\"}");
    Serial.println("[WIFI] Reset kredensial Wi-Fi dari aplikasi...");
    prefs.begin("wifi", false);
    prefs.clear();
    prefs.end();
    delay(400);
    ESP.restart();
  });

  server.on(
    "/api/ota",
    HTTP_POST,
    []() {
      sendCorsHeaders();
      bool ok = !Update.hasError();
      server.send(200, "application/json", ok ? "{\"ok\":true}" : "{\"ok\":false}");
      delay(400);
      if (ok) ESP.restart();
    },
    []() {
      HTTPUpload& upload = server.upload();
      if (upload.status == UPLOAD_FILE_START) {
        Serial.printf("[OTA] Mulai update: %s\n", upload.filename.c_str());
        Update.begin(UPDATE_SIZE_UNKNOWN);
      } else if (upload.status == UPLOAD_FILE_WRITE) {
        Update.write(upload.buf, upload.currentSize);
      } else if (upload.status == UPLOAD_FILE_END) {
        if (Update.end(true)) {
          Serial.printf("[OTA] Berhasil (%u bytes). Restarting...\n", upload.totalSize);
        } else {
          Update.printError(Serial);
        }
      }
    }
  );
}

void startNetworkServices() {
  if (networkServicesStarted) {
    MDNS.end();
  }
  if (MDNS.begin(deviceId.c_str())) {
    MDNS.addService("relay8", "tcp", 80);
    MDNS.addServiceTxt("relay8", "tcp", "id", deviceId);
    MDNS.addServiceTxt("relay8", "tcp", "name", bleName);
    Serial.println("[mDNS] Aktif di http://" + deviceId + ".local");
  } else {
    Serial.println("[mDNS] Gagal memulai mDNS");
  }

  if (!networkServicesStarted) {
    setupHttpRoutes();
    server.begin();
    networkServicesStarted = true;
    Serial.println("[HTTP] Server berjalan di port 80, IP: " + WiFi.localIP().toString());
  }
}

bool connectToWifiBlocking(const String& ssid, const String& pass, unsigned long timeoutMs) {
  Serial.println("[WIFI] Menghubungkan ke SSID: " + ssid);
  WiFi.mode(WIFI_STA);
  WiFi.setHostname(deviceId.c_str());
  WiFi.disconnect(false, true);
  delay(100);
  WiFi.begin(ssid.c_str(), pass.c_str());

  unsigned long start = millis();
  while (WiFi.status() != WL_CONNECTED && (millis() - start) < timeoutMs) {
    updatePulseTimers();
    digitalWrite(STATUS_LED_PIN, (millis() / 300) % 2 ? HIGH : LOW);
    delay(100);
  }
  return WiFi.status() == WL_CONNECTED;
}

void clearWifiAndRestart() {
  Serial.println("[RESET] Menghapus konfigurasi Wi-Fi di NVS & restart...");
  prefs.begin("wifi", false);
  prefs.clear();
  prefs.end();

  for (int i = 0; i < 10; i++) {
    digitalWrite(STATUS_LED_PIN, i % 2 ? HIGH : LOW);
    delay(80);
  }
  ESP.restart();
}

// ==================== SETUP & LOOP ====================
void setup() {
  for (uint8_t i = 0; i < RELAY_COUNT; i++) {
    pinMode(RELAY_PINS[i], OUTPUT);
    digitalWrite(RELAY_PINS[i], RELAY_OFF);
  }
  pinMode(STATUS_LED_PIN, OUTPUT);
  digitalWrite(STATUS_LED_PIN, LOW);
  pinMode(BOOT_BTN_PIN, INPUT_PULLUP);
  pinMode(SENSOR_PIN, INPUT_PULLUP);

  delay(20);
  sensorConnected = (digitalRead(SENSOR_PIN) == LOW);
  lastRawSensor = sensorConnected;
  lastSensorChangeMs = millis();

  Serial.begin(115200);
  delay(200);

  uint8_t mac[6];
  esp_efuse_mac_get_default(mac);
  char suffixUpper[6];
  char suffixLower[6];
  snprintf(suffixUpper, sizeof(suffixUpper), "%02X%02X", mac[4], mac[5]);
  snprintf(suffixLower, sizeof(suffixLower), "%02x%02x", mac[4], mac[5]);

  bleName  = String("Relay8-") + suffixUpper;
  deviceId = String("relay8-") + suffixLower;

  Serial.println("\n==========================================");
  Serial.println("ESP32 Relay 8 Channel Smart Firmware");
  Serial.println("Device ID : " + deviceId);
  Serial.println("BLE Name  : " + bleName);
  Serial.println("Perintah Serial: 't' = tes relay, 'r' = reset Wi-Fi");
  Serial.println("==========================================");

  prefs.begin("wifi", true);
  savedSsid = prefs.getString("ssid", "");
  savedPass = prefs.getString("pass", "");
  prefs.end();

  if (savedSsid.length() > 0) {
    if (connectToWifiBlocking(savedSsid, savedPass, 15000)) {
      digitalWrite(STATUS_LED_PIN, HIGH);
      startNetworkServices();
    } else {
      Serial.println("[WIFI] Belum terhubung saat boot. Mengaktifkan BLE Pairing sambil mencoba ulang di latar belakang...");
      lastWifiRetryMs = millis();
      startBleProvisioning();
    }
  } else {
    Serial.println("[WIFI] Belum ada konfigurasi Wi-Fi di NVS.");
    startBleProvisioning();
  }
}

void handleBleProvisioningPayload() {
  if (!blePayloadReady) return;
  String payload = pendingBleJson;
  blePayloadReady = false;

  Serial.println("[BLE] Payload diterima: " + payload);
  String ssid, pass;
  if (!extractJsonString(payload, "ssid", ssid) || ssid.length() == 0) {
    notifyBleStatus("{\"state\":\"failed\",\"reason\":\"invalid_ssid\"}");
    return;
  }
  extractJsonString(payload, "pass", pass);

  notifyBleStatus("{\"state\":\"connecting\"}");

  if (connectToWifiBlocking(ssid, pass, 18000)) {
    savedSsid = ssid;
    savedPass = pass;
    prefs.begin("wifi", false);
    prefs.putString("ssid", savedSsid);
    prefs.putString("pass", savedPass);
    prefs.end();

    digitalWrite(STATUS_LED_PIN, HIGH);
    startNetworkServices();

    String okMsg = "{\"state\":\"connected\",\"id\":\"" + deviceId +
                   "\",\"name\":\"" + bleName +
                   "\",\"ip\":\"" + WiFi.localIP().toString() +
                   "\",\"host\":\"" + deviceId + ".local\"}";
    notifyBleStatus(okMsg);
    bleShutdownAtMs = millis() + 4000;
  } else {
    notifyBleStatus("{\"state\":\"failed\",\"reason\":\"connect_failed\"}");
    if (savedSsid.length() > 0) {
      WiFi.begin(savedSsid.c_str(), savedPass.c_str());
    }
  }
}

void handleBootButtonReset() {
  if (digitalRead(BOOT_BTN_PIN) == LOW) {
    if (bootBtnPressedAtMs == 0) {
      bootBtnPressedAtMs = millis();
    } else if (millis() - bootBtnPressedAtMs >= 5000) {
      clearWifiAndRestart();
    }
  } else {
    bootBtnPressedAtMs = 0;
  }
}

void handleSerialCommands() {
  if (!Serial.available()) return;
  char c = Serial.read();
  if (c == 't') {
    Serial.println("[TEST] Menguji Relay 1 sampai 8 (masing-masing 1 detik)...");
    for (uint8_t i = 0; i < RELAY_COUNT; i++) {
      Serial.printf("Relay %u ON\n", i + 1);
      setRelayChannel(i, true, 0);
      delay(1000);
      setRelayChannel(i, false, 0);
      Serial.printf("Relay %u OFF\n", i + 1);
      delay(250);
    }
    Serial.println("[TEST] Selesai.");
  } else if (c == 'r') {
    clearWifiAndRestart();
  } else if (c == 's') {
    Serial.println(buildStatusJson());
  }
}

void loop() {
  updatePulseTimers();
  updateSensorState();
  handleBootButtonReset();
  handleSerialCommands();
  handleBleProvisioningPayload();

  unsigned long now = millis();

  if (bleActive && bleShutdownAtMs != 0 && (long)(now - bleShutdownAtMs) >= 0) {
    stopBleProvisioning();
  }

  if (WiFi.status() == WL_CONNECTED) {
    digitalWrite(STATUS_LED_PIN, HIGH);
    if (!networkServicesStarted) {
      startNetworkServices();
    }
    if (bleActive && bleShutdownAtMs == 0) {
      // Koneksi Wi-Fi tersimpan akhirnya terhubung (misal router baru menyala habis mati lampu)
      bleShutdownAtMs = now + 1000;
    }
    server.handleClient();
  } else {
    // LED berkedip cepat saat Mode Pairing BLE
    if (now - lastLedToggleMs >= 250) {
      lastLedToggleMs = now;
      ledState = !ledState;
      digitalWrite(STATUS_LED_PIN, ledState ? HIGH : LOW);
    }
    // Coba ulang Wi-Fi tersimpan tiap 20 detik jika belum ada interaksi BLE aktif
    if (savedSsid.length() > 0 && !blePayloadReady && (now - lastWifiRetryMs >= 20000)) {
      lastWifiRetryMs = now;
      Serial.println("[WIFI] Mencoba ulang koneksi ke: " + savedSsid);
      WiFi.begin(savedSsid.c_str(), savedPass.c_str());
    }
  }
}
