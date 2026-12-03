// GPIO untuk relay 1 sampai 8 pada ESP32_Relay_X8 (303E32DC810).
const uint8_t relayPins[] = {32, 33, 25, 26, 27, 14, 12, 13};
const bool activeLow = false;

const uint8_t relayOn = activeLow ? LOW : HIGH;
const uint8_t relayOff = activeLow ? HIGH : LOW;

void setup() {
  for (uint8_t pin : relayPins) {
    pinMode(pin, OUTPUT);
    digitalWrite(pin, relayOff);
  }

  Serial.begin(115200);
  Serial.println("Kirim t untuk menguji relay 1 sampai 8.");
}

void loop() {
  if (Serial.read() != 't') {
    return;
  }

  int channel = 1;
  for (uint8_t pin : relayPins) {
    Serial.printf("Relay %d ON\n", channel);
    digitalWrite(pin, relayOn);
    delay(4000);

    digitalWrite(pin, relayOff);
    Serial.printf("Relay %d OFF\n", channel);
    delay(1000);

    channel++;
  }

  Serial.println("Tes selesai. Kirim t untuk mengulang.");
}
