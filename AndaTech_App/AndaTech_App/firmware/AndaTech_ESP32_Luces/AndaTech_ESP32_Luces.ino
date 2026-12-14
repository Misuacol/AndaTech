/*
 * AndaTech · ESP32 nº 3 · LUCES DEL ANDADOR
 * -----------------------------------------
 * Luz delantera del andador (2 LED de alta luminosidad). Solo luces: obedece.
 *   - Luz automática: el ESP32 nº 1 (fotodiodo + HC-SR04) se la pide al M5Stack Basic.
 *   - Botón A del M5Stack Basic: encender / apagar a mano.
 *   - App (botón "Luz"): la Raspberry se la pide al M5Stack Basic.
 *
 *  Recibe (UDP, puerto 4211):  "LUZ;1"  "LUZ;0"  "LUZ;T" (cambiar)   del M5Stack Basic
 *                              "LUZ_ON" "LUZ_OFF"                     de la Raspberry (app)
 *  Envía  (UDP a 192.168.4.1, puerto 4210):  "LUZ;1" / "LUZ;0"  al cambiar y cada 2 s
 *  Monitor serie (115200): escribe  on  /  off  para probar el montaje sin el M5Stack
 *
 *  Placa en Arduino IDE: "ESP32 Dev Module"   ·   No necesita librerías extra
 *
 *  MONTAJE A · con transistor PN2222 (a 5 V, toda la luz) — recomendado
 *    GPIO 26 -> resistencia 220 Ω -> B (base, pata central del PN2222)
 *    E (emisor) -> GND
 *    5V (VIN) -> 18 Ω -> LED1 pata larga ; LED1 pata corta -> C (colector)
 *    5V (VIN) -> 18 Ω -> LED2 pata larga ; LED2 pata corta -> C (colector)
 *    PN2222 con la cara plana hacia ti y las patas abajo:  E · B · C  (de izquierda a derecha)
 *
 *  MONTAJE B · sin transistor (a 3,3 V, alumbra menos)
 *    GPIO 26 -> 18 Ω -> LED1 pata larga ; LED1 pata corta -> GND
 *    GPIO 25 -> 18 Ω -> LED2 pata larga ; LED2 pata corta -> GND
 *  (18 Ω solo con LED blancos o azules; con LED rojos, amarillos o verdes usad 100 Ω)
 *  NUNCA: 5V -> LED -> pin del ESP32 (entrarían ~100 mA en el pin y se quema).
 */

#include <WiFi.h>
#include <WiFiUdp.h>

// ---------- Red: la crea el M5Stack Basic ----------
const char* WIFI_SSID = "AndaTech-M5";
const char* WIFI_PASS = "andatech2026";
const IPAddress IP_M5(192, 168, 4, 1);
const uint16_t PUERTO_M5 = 4210;
const uint16_t PUERTO_NODO = 4211;

// ---------- Pines ----------
const int PIN_LUZ_1 = 26;
const int PIN_LUZ_2 = 25;

WiFiUDP udp;
bool luzEncendida = false;
unsigned long tUltimoEstado = 0, tSinWifi = 0;
String lineaSerie;

// ---------------------------------------------------------------------------
void avisarEstado() {
  tUltimoEstado = millis();
  if (WiFi.status() != WL_CONNECTED) return;
  udp.beginPacket(IP_M5, PUERTO_M5);
  udp.print(luzEncendida ? "LUZ;1" : "LUZ;0");
  udp.endPacket();
}

void ponerLuz(bool encender, const char* origen) {
  bool cambia = encender != luzEncendida;
  luzEncendida = encender;
  digitalWrite(PIN_LUZ_1, encender ? HIGH : LOW);
  digitalWrite(PIN_LUZ_2, encender ? HIGH : LOW);
  if (cambia) Serial.printf("Luz %s (orden desde %s)\n", encender ? "ENCENDIDA" : "APAGADA", origen);
  avisarEstado();
}

void recibirUdp() {
  if (WiFi.status() != WL_CONNECTED) return;
  int tam = udp.parsePacket();
  while (tam > 0) {
    char buf[32];
    int n = udp.read(buf, sizeof(buf) - 1);
    if (n > 0) {
      buf[n] = '\0';
      if (strcmp(buf, "LUZ;1") == 0) ponerLuz(true, "el M5Stack");
      else if (strcmp(buf, "LUZ;0") == 0) ponerLuz(false, "el M5Stack");
      else if (strcmp(buf, "LUZ;T") == 0) ponerLuz(!luzEncendida, "el M5Stack");
      else if (strcmp(buf, "LUZ_ON") == 0) ponerLuz(true, "la app");
      else if (strcmp(buf, "LUZ_OFF") == 0) ponerLuz(false, "la app");
    }
    tam = udp.parsePacket();
  }
}

void leerSerie() {
  while (Serial.available()) {
    char ch = Serial.read();
    if (ch == '\n' || ch == '\r') {
      lineaSerie.trim();
      lineaSerie.toLowerCase();
      if (lineaSerie == "on") ponerLuz(true, "el monitor serie");
      else if (lineaSerie == "off") ponerLuz(false, "el monitor serie");
      lineaSerie = "";
    } else if (lineaSerie.length() < 16) {
      lineaSerie += ch;
    }
  }
}

void vigilarWifi() {
  static bool conectadoAntes = false;
  bool conectado = WiFi.status() == WL_CONNECTED;
  if (conectado && !conectadoAntes) {
    Serial.printf("WiFi conectado. IP: %s\n", WiFi.localIP().toString().c_str());
    udp.begin(PUERTO_NODO);
    avisarEstado();
  } else if (!conectado && conectadoAntes) {
    Serial.println("WiFi perdido, reconectando...");
    tSinWifi = millis();
  }
  if (!conectado && millis() - tSinWifi > 15000) {
    tSinWifi = millis();
    WiFi.disconnect();
    WiFi.begin(WIFI_SSID, WIFI_PASS);
  }
  conectadoAntes = conectado;
}

// ---------------------------------------------------------------------------
void setup() {
  Serial.begin(115200);
  delay(200);
  pinMode(PIN_LUZ_1, OUTPUT);
  pinMode(PIN_LUZ_2, OUTPUT);
  digitalWrite(PIN_LUZ_1, LOW);
  digitalWrite(PIN_LUZ_2, LOW);
  Serial.println("\nAndaTech · ESP32 luces (escribe 'on' u 'off' para probar)");
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
}

void loop() {
  leerSerie();
  vigilarWifi();
  recibirUdp();
  if (millis() - tUltimoEstado >= 2000) avisarEstado();   // el M5Stack sabe que sigue vivo
}
