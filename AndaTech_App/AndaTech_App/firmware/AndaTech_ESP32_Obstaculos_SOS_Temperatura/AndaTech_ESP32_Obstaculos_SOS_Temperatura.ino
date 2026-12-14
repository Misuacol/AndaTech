/*
 * AndaTech · ESP32 nº 2 · PROXIMIDAD (HC-SR04) + BOTÓN SOS + TEMPERATURA Y HUMEDAD (DHT)
 * --------------------------------------------------------------------------------------
 * Va en la parte delantera del andador. Junta en una sola placa los antiguos nodos de
 * obstáculos/SOS y de ambiente.
 *
 *  Sensores:   HC-SR04  -> distancia al obstáculo que hay delante del andador
 *              Pulsador -> botón de ayuda (SOS) en el manillar
 *              DHT11/22 -> temperatura y humedad
 *  Actuador:   LED      -> se enciende si hay un obstáculo cerca (parpadea si está muy cerca)
 *              (opcional: si no lo montáis, el programa funciona igual)
 *
 *  Envía (UDP a 192.168.4.1, puerto 4210 · el Basic lo reenvía a la Raspberry y a la app)
 *    "DIST;<cm>"                   cada 200 ms (-1 si no hay eco / fuera de rango)
 *    "SOS"                         al pulsar el botón (se repite 2 veces por si se pierde)
 *    "AMB;<temp>;<hum>"            cada 5 s   ·   "AMB;ERR" si el DHT no responde
 *  Recibe (UDP, puerto 4211)
 *    "UMBRAL;<cm>"                 el M5Stack Basic cambia la distancia de aviso (botón C)
 *
 *  Placa en Arduino IDE: "ESP32 Dev Module"
 *  Librerías: "DHT sensor library" de Adafruit (acepta instalar también "Adafruit Unified Sensor")
 *
 *  CONEXIONES
 *    HC-SR04 VCC  -> VIN (5 V) del ESP32
 *    HC-SR04 GND  -> GND
 *    HC-SR04 TRIG -> GPIO 5
 *    HC-SR04 ECHO -> 1 kΩ -> nudo -> GPIO 18 ; nudo -> 1 kΩ + 220 Ω (en serie) -> GND
 *                   (divisor de tensión: ¡el ECHO da 5 V y el ESP32 solo aguanta 3,3 V!)
 *    Pulsador SOS: una pata -> GPIO 23, la pata en diagonal -> GND (pull-up interno; pulsado = LOW)
 *    LED aviso (opcional): pata larga -> 220 Ω -> GPIO 4 ; pata corta -> GND
 *    DHT (módulo de 3 patas):  +/VCC -> 3V3 (¡no a 5 V!) · -/GND -> GND · S/DATA -> GPIO 27
 *      DHT suelto de 4 patas: además, resistencia de 10 kΩ entre DATA y 3V3.
 */

#include <WiFi.h>
#include <WiFiUdp.h>
#include <DHT.h>

// ---------- Red: la crea el M5Stack Basic ----------
const char* WIFI_SSID = "AndaTech-M5";
const char* WIFI_PASS = "andatech2026";
const IPAddress IP_M5(192, 168, 4, 1);
const uint16_t PUERTO_M5 = 4210;
const uint16_t PUERTO_NODO = 4211;

// ---------- Pines ----------
const int PIN_TRIG = 5;
const int PIN_ECHO = 18;
const int PIN_LED = 4;
const int PIN_BOTON = 23;
const int PIN_DHT = 27;

// ---------- Sensores ----------
#define TIPO_DHT DHT11          // DHT22 si vuestro sensor es el blanco (DHT22 / AM2302)
DHT dht(PIN_DHT, TIPO_DHT);
// Compara con un termómetro fiable y pon aquí la diferencia (referencia - sensor)
const float CORRECCION_TEMP = 0.0;
const float CORRECCION_HUM = 0.0;
#define PULSADOR_NC 0           // 1 si el microinterruptor es normalmente cerrado (NC)
const bool NIVEL_PULSADO = PULSADOR_NC ? HIGH : LOW;

// ---------- Tiempos ----------
const unsigned long PERIODO_DISTANCIA_MS = 200;
const unsigned long PERIODO_DHT_MS = 5000;     // el DHT11 no admite más de 1 lectura por segundo
const unsigned long TIMEOUT_ECO_US = 25000;    // ~4 m como máximo
const float DIST_MAX_CM = 400.0f;
float umbralCm = 50.0f;                        // lo cambia el M5Stack Basic

WiFiUDP udp;
float ultimaDistancia = -1;
unsigned long tDistancia = 0, tDht = 0, tSinWifi = 0;
bool estadoBotonAnterior = !NIVEL_PULSADO;
unsigned long tCambioBoton = 0;
unsigned long sosHasta = 0;                    // LED parpadeando rápido 3 s tras un SOS
unsigned long tRepetirSos = 0;

// ---------------------------------------------------------------------------
// HC-SR04
// ---------------------------------------------------------------------------
float medirUnaVez() {
  digitalWrite(PIN_TRIG, LOW);
  delayMicroseconds(2);
  digitalWrite(PIN_TRIG, HIGH);
  delayMicroseconds(10);
  digitalWrite(PIN_TRIG, LOW);
  unsigned long us = pulseIn(PIN_ECHO, HIGH, TIMEOUT_ECO_US);
  if (us == 0) return -1;
  float cm = us * 0.0343f / 2.0f;              // 343 m/s, ida y vuelta
  if (cm < 2 || cm > DIST_MAX_CM) return -1;
  return cm;
}

float medirDistancia() {                       // mediana de 3 medidas
  float v[3];
  int n = 0;
  for (int i = 0; i < 3; i++) {
    float d = medirUnaVez();
    if (d > 0) v[n++] = d;
    delay(15);
  }
  if (n == 0) return -1;
  for (int i = 0; i < n - 1; i++)
    for (int j = i + 1; j < n; j++)
      if (v[j] < v[i]) { float t = v[i]; v[i] = v[j]; v[j] = t; }
  return v[n / 2];
}

// ---------------------------------------------------------------------------
// Red
// ---------------------------------------------------------------------------
void vigilarWifi() {
  static bool conectadoAntes = false;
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
}

void enviar(const char* msg) {
  if (WiFi.status() != WL_CONNECTED) return;
  udp.beginPacket(IP_M5, PUERTO_M5);
  udp.print(msg);
  udp.endPacket();
}

void recibirOrdenes() {
  if (WiFi.status() != WL_CONNECTED) return;
  int tam = udp.parsePacket();
  if (tam <= 0) return;
  char buf[64];
  int n = udp.read(buf, sizeof(buf) - 1);
  if (n <= 0) return;
  buf[n] = '\0';
  if (strncmp(buf, "UMBRAL;", 7) == 0) {
    float u = atof(buf + 7);
    if (u >= 10 && u <= 300) {
      umbralCm = u;
      Serial.printf("Nuevo umbral del M5Stack: %.0f cm\n", umbralCm);
    }
  }
}

// ---------------------------------------------------------------------------
// SOS, LED y DHT
// ---------------------------------------------------------------------------
void revisarBoton() {
  bool lectura = digitalRead(PIN_BOTON);
  if (lectura != estadoBotonAnterior && millis() - tCambioBoton > 50) {   // antirrebote
    tCambioBoton = millis();
    estadoBotonAnterior = lectura;
    if (lectura == NIVEL_PULSADO) {
      Serial.println("¡Boton SOS pulsado!");
      enviar("SOS");
      tRepetirSos = millis();
      sosHasta = millis() + 3000;
    }
  }
  // segunda copia del SOS 300 ms después (UDP puede perder algún paquete; el Basic lo ignora repetido)
  if (tRepetirSos != 0 && millis() - tRepetirSos >= 300) {
    tRepetirSos = 0;
    enviar("SOS");
  }
}

void actualizarLed() {
  unsigned long ahora = millis();
  if (ahora < sosHasta) digitalWrite(PIN_LED, (ahora / 80) % 2);
  else if (ultimaDistancia > 0 && ultimaDistancia < umbralCm / 2) digitalWrite(PIN_LED, (ahora / 150) % 2);
  else if (ultimaDistancia > 0 && ultimaDistancia < umbralCm) digitalWrite(PIN_LED, HIGH);
  else digitalWrite(PIN_LED, LOW);
}

void leerDht() {
  float h = dht.readHumidity();
  float t = dht.readTemperature();
  char msg[40];
  if (isnan(h) || isnan(t)) {
    Serial.println("Error leyendo el DHT: revisa DATA (GPIO 27), 3V3, GND y el tipo DHT11/DHT22");
    snprintf(msg, sizeof(msg), "AMB;ERR");
  } else {
    t += CORRECCION_TEMP;
    h = constrain(h + CORRECCION_HUM, 0.0f, 100.0f);
    Serial.printf("Temperatura: %.1f C   Humedad: %.0f %%\n", t, h);
    snprintf(msg, sizeof(msg), "AMB;%.1f;%.0f", t, h);
  }
  enviar(msg);
}

// ---------------------------------------------------------------------------
void setup() {
  Serial.begin(115200);
  delay(200);
  pinMode(PIN_TRIG, OUTPUT);
  pinMode(PIN_ECHO, INPUT);
  pinMode(PIN_LED, OUTPUT);
  pinMode(PIN_BOTON, INPUT_PULLUP);
  digitalWrite(PIN_TRIG, LOW);
  dht.begin();
  Serial.println("\nAndaTech · ESP32 proximidad + SOS + temperatura");
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  tDht = millis() - PERIODO_DHT_MS + 2000;     // primera lectura del DHT a los 2 s
}

void loop() {
  vigilarWifi();
  revisarBoton();
  recibirOrdenes();

  if (millis() - tDistancia >= PERIODO_DISTANCIA_MS) {
    tDistancia = millis();
    ultimaDistancia = medirDistancia();
    char msg[32];
    snprintf(msg, sizeof(msg), "DIST;%.1f", ultimaDistancia);
    enviar(msg);
  }
  revisarBoton();                              // otra vez: la medida tarda hasta ~120 ms

  if (millis() - tDht >= PERIODO_DHT_MS) {
    tDht = millis();
    leerDht();
    Serial.printf("Distancia: %.1f cm (aviso a %.0f cm)\n", ultimaDistancia, umbralCm);
  }
  actualizarLed();
}
