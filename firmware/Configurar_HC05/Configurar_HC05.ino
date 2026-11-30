// Puente temporal entre el monitor serie USB y el HC-05 en modo AT.
#include <Arduino.h>
#include <SoftwareSerial.h>

SoftwareSerial bluetooth(D5, D6);  // RX desde TXD del HC-05, TX hacia RXD.

void setup() {
  Serial.begin(115200);
  bluetooth.begin(38400);
  Serial.println(F("HC-05 en modo AT. Envia AT con CR y LF."));
}

void loop() {
  while (Serial.available()) bluetooth.write(static_cast<uint8_t>(Serial.read()));
  while (bluetooth.available()) Serial.write(static_cast<uint8_t>(bluetooth.read()));
  yield();
}
