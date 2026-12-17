/*
 * AndaTech · ESP32 nº 3 · LUCES DEL ANDADOR   (programado por TAREAS de FreeRTOS)
 * -------------------------------------------------------------------------------
 * Luz delantera del andador (2 LED de alta luminosidad). Solo luces: obedece.
 *   - Luz automática: el ESP32 nº 1 (LDR + HC-SR04) se la pide al M5Stack Basic.
 *   - Botón A del M5Stack Basic: encender / apagar a mano.
 *   - App (botón "Luz"): la Raspberry se la pide al M5Stack Basic.
 *
 *  TAREAS
 *    tareaRed    núcleo 0 · WiFi + UDP: recibe órdenes (-> colaOrdenes) y envía colaEnvio
 *    tareaLuces  núcleo 1 · ÚNICA que toca los pines de los LED; avisa del estado cada 2 s
 *    tareaSerie  núcleo 1 · órdenes "on" / "off" por el monitor serie (pruebas)
 *
 *  Recibe (UDP, puerto 4211):  "LUZ;1"  "LUZ;0"  "LUZ;T" (cambiar)   del M5Stack Basic
 *                              "LUZ_ON" "LUZ_OFF"                     de la Raspberry (app)
 *  Envía  (UDP a 192.168.4.1, puerto 4210):  "LUZ;1" / "LUZ;0"  al cambiar y cada 2 s
 *
 *  Placa en Arduino IDE: "ESP32 Dev Module"   ·   No necesita librerías extra
 *
 *  MONTAJE A · con transistor PN2222 (a 5 V, toda la luz) — recomendado
 *    GPIO 26 -> resistencia 220 Ω -> B (base, pata central del PN2222)
 *    E (emisor) -> GND
 *    5V (VIN) -> 18 Ω -> LED1 pata larga ; LED1 pata corta -> C (colector)
 *    5V (VIN) -> 18 Ω -> LED2 pata larga ; LED2 pata corta -> C (colector)
 *    PN2222A con la cara plana hacia ti y las patas abajo:  E · B · C  (P2N2222A: C · B · E)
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
const unsigned long PERIODO_ESTADO_MS = 2000;

// ---------- Comunicación entre tareas ----------
enum Orden : uint8_t { ENCENDER, APAGAR, CAMBIAR };
struct OrdenLuz { Orden orden; char origen[20]; };
struct Envio { char texto[16]; };
QueueHandle_t colaOrdenes;     // red / serie -> tareaLuces
QueueHandle_t colaEnvio;       // tareaLuces -> red
volatile bool luzEncendida = false;

void ordenar(Orden o, const char* origen) {
  OrdenLuz m;
  m.orden = o;
  strlcpy(m.origen, origen, sizeof(m.origen));
  xQueueSend(colaOrdenes, &m, 0);
}

// ---------------------------------------------------------------------------
// TAREA DE LUCES: la única que cambia los pines
// ---------------------------------------------------------------------------
void tareaLuces(void*) {
  for (;;) {
    OrdenLuz m;
    // espera una orden; si en 2 s no llega ninguna, avisa igualmente del estado (latido)
    if (xQueueReceive(colaOrdenes, &m, pdMS_TO_TICKS(PERIODO_ESTADO_MS)) == pdTRUE) {
      bool encender = m.orden == ENCENDER || (m.orden == CAMBIAR && !luzEncendida);
      if (encender != luzEncendida) Serial.printf("Luz %s (orden desde %s)\n", encender ? "ENCENDIDA" : "APAGADA", m.origen);
      luzEncendida = encender;
      digitalWrite(PIN_LUZ_1, encender ? HIGH : LOW);
      digitalWrite(PIN_LUZ_2, encender ? HIGH : LOW);
    }
    Envio e;
    strlcpy(e.texto, luzEncendida ? "LUZ;1" : "LUZ;0", sizeof(e.texto));
    xQueueSend(colaEnvio, &e, 0);
  }
}

// ---------------------------------------------------------------------------
// TAREA DE RED: WiFi, órdenes recibidas y envío del estado
// ---------------------------------------------------------------------------
void tareaRed(void*) {
  WiFiUDP udp;
  bool conectadoAntes = false;
  unsigned long tSinWifi = 0;
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  for (;;) {
    bool conectado = WiFi.status() == WL_CONNECTED;
    if (conectado && !conectadoAntes) {
      Serial.printf("WiFi conectado. IP: %s\n", WiFi.localIP().toString().c_str());
      udp.begin(PUERTO_NODO);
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

    if (conectado) {
      int tam = udp.parsePacket();
      while (tam > 0) {
        char buf[32];
        int n = udp.read(buf, sizeof(buf) - 1);
        if (n > 0) {
          buf[n] = '\0';
          if (strcmp(buf, "LUZ;1") == 0) ordenar(ENCENDER, "el M5Stack");
          else if (strcmp(buf, "LUZ;0") == 0) ordenar(APAGAR, "el M5Stack");
          else if (strcmp(buf, "LUZ;T") == 0) ordenar(CAMBIAR, "el M5Stack");
          else if (strcmp(buf, "LUZ_ON") == 0) ordenar(ENCENDER, "la app");
          else if (strcmp(buf, "LUZ_OFF") == 0) ordenar(APAGAR, "la app");
        }
        tam = udp.parsePacket();
      }
    }
    Envio e;
    while (xQueueReceive(colaEnvio, &e, pdMS_TO_TICKS(10)) == pdTRUE) {
      if (!conectado) continue;                   // sin red el estado se descarta (se repite en 2 s)
      udp.beginPacket(IP_M5, PUERTO_M5);
      udp.print(e.texto);
      udp.endPacket();
    }
  }
}

// ---------------------------------------------------------------------------
// TAREA DEL MONITOR SERIE: "on" / "off" para probar el montaje sin el M5Stack
// ---------------------------------------------------------------------------
void tareaSerie(void*) {
  String linea;
  for (;;) {
    while (Serial.available()) {
      char ch = Serial.read();
      if (ch == '\n' || ch == '\r') {
        linea.trim();
        linea.toLowerCase();
        if (linea == "on") ordenar(ENCENDER, "el monitor serie");
        else if (linea == "off") ordenar(APAGAR, "el monitor serie");
        linea = "";
      } else if (linea.length() < 16) {
        linea += ch;
      }
    }
    vTaskDelay(pdMS_TO_TICKS(50));
  }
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

  colaOrdenes = xQueueCreate(8, sizeof(OrdenLuz));
  colaEnvio = xQueueCreate(8, sizeof(Envio));
  //                       función      nombre    pila  parám prio handle núcleo
  xTaskCreatePinnedToCore(tareaRed,    "red",    4096, NULL, 2, NULL, 0);
  xTaskCreatePinnedToCore(tareaLuces,  "luces",  3072, NULL, 3, NULL, 1);
  xTaskCreatePinnedToCore(tareaSerie,  "serie",  3072, NULL, 1, NULL, 1);
}

void loop() {
  vTaskDelete(NULL);    // todo el trabajo lo hacen las tareas
}
