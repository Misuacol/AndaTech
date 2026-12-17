/*
 * AndaTech · ESP32 nº 2 · PROXIMIDAD (HC-SR04) + BOTÓN SOS + TEMPERATURA Y HUMEDAD (DHT)
 * (programado por TAREAS de FreeRTOS · el botón SOS funciona por INTERRUPCIÓN)
 * --------------------------------------------------------------------------------------
 * Va en la parte delantera del andador.
 *   Sensores:   HC-SR04  -> distancia al obstáculo que hay delante del andador
 *               Pulsador -> botón de ayuda (SOS) en el manillar
 *               DHT11/22 -> temperatura y humedad
 *   Actuador:   LED      -> encendido si hay un obstáculo cerca, parpadea si está muy cerca
 *               (opcional: si no lo montáis, el programa funciona igual)
 *
 *  TAREAS
 *    tareaDistancia  núcleo 1 · prioridad alta · mide cada 200 ms (mediana de 3)
 *    tareaSOS        núcleo 1 · prioridad máxima · despierta con la INTERRUPCIÓN del botón
 *                    (semáforo desde la ISR) y hace el antirrebote
 *    tareaAmbiente   núcleo 1 · lee el DHT cada 5 s
 *    tareaLed        núcleo 1 · LED de aviso de obstáculo / SOS
 *    tareaRed        núcleo 0 · WiFi + UDP: envía la colaEnvio y recibe "UMBRAL"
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
const float CORRECCION_TEMP = 0.0;   // (termómetro de referencia - sensor)
const float CORRECCION_HUM = 0.0;
#define PULSADOR_NC 0                // 1 si el microinterruptor es normalmente cerrado (NC)
const int NIVEL_PULSADO = PULSADOR_NC ? HIGH : LOW;

// ---------- Tiempos ----------
const unsigned long PERIODO_DISTANCIA_MS = 200;
const unsigned long PERIODO_DHT_MS = 5000;     // el DHT11 no admite más de 1 lectura por segundo
const unsigned long TIMEOUT_ECO_US = 25000;    // ~4 m como máximo
const float DIST_MAX_CM = 400.0f;

// ---------- Comunicación entre tareas ----------
struct Envio { char texto[32]; };
QueueHandle_t colaEnvio;                      // cualquier tarea -> tareaRed
SemaphoreHandle_t semaforoBoton;              // ISR del botón -> tareaSOS
volatile float ultimaDistancia = -1;          // tareaDistancia -> tareaLed
volatile float umbralCm = 50.0f;              // tareaRed (Basic) -> tareaLed
volatile unsigned long sosHasta = 0;          // tareaSOS -> tareaLed

void enviar(const char* texto) {
  Envio e;
  strlcpy(e.texto, texto, sizeof(e.texto));
  xQueueSend(colaEnvio, &e, 0);               // si la cola está llena se descarta (no bloquea)
}

// ---------------------------------------------------------------------------
// INTERRUPCIÓN del botón SOS: solo despierta a tareaSOS (lo mínimo dentro de una ISR)
// ---------------------------------------------------------------------------
void IRAM_ATTR isrBoton() {
  BaseType_t despertar = pdFALSE;
  xSemaphoreGiveFromISR(semaforoBoton, &despertar);
  if (despertar) portYIELD_FROM_ISR();
}

void tareaSOS(void*) {
  unsigned long tUltimo = 0;
  for (;;) {
    xSemaphoreTake(semaforoBoton, portMAX_DELAY);           // dormida hasta que se pulsa
    vTaskDelay(pdMS_TO_TICKS(30));                          // antirrebote: ¿sigue pulsado?
    if (digitalRead(PIN_BOTON) != NIVEL_PULSADO) continue;
    if (tUltimo != 0 && millis() - tUltimo < 1000) continue; // rebotes / pulsación mantenida
    tUltimo = millis();
    Serial.println("¡Boton SOS pulsado!");
    sosHasta = millis() + 3000;
    enviar("SOS");
    vTaskDelay(pdMS_TO_TICKS(300));
    enviar("SOS");                                          // segunda copia (el Basic y la Raspberry la ignoran)
    xSemaphoreTake(semaforoBoton, 0);                       // descarta los rebotes acumulados
  }
}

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
    vTaskDelay(pdMS_TO_TICKS(15));
  }
  if (n == 0) return -1;
  for (int i = 0; i < n - 1; i++)
    for (int j = i + 1; j < n; j++)
      if (v[j] < v[i]) { float t = v[i]; v[i] = v[j]; v[j] = t; }
  return v[n / 2];
}

void tareaDistancia(void*) {
  TickType_t ultimo = xTaskGetTickCount();
  int cuenta = 0;
  for (;;) {
    float d = medirDistancia();
    ultimaDistancia = d;
    char msg[24];
    snprintf(msg, sizeof(msg), "DIST;%.1f", d);
    enviar(msg);
    if (++cuenta % 25 == 0) Serial.printf("Distancia: %.1f cm (aviso a %.0f cm)\n", d, (float)umbralCm);
    vTaskDelayUntil(&ultimo, pdMS_TO_TICKS(PERIODO_DISTANCIA_MS));   // periodo exacto
  }
}

// ---------------------------------------------------------------------------
// DHT y LED
// ---------------------------------------------------------------------------
void tareaAmbiente(void*) {
  vTaskDelay(pdMS_TO_TICKS(2000));             // el DHT necesita ~1 s tras encenderse
  for (;;) {
    float h = dht.readHumidity();
    float t = dht.readTemperature();
    char msg[32];
    if (isnan(h) || isnan(t)) {
      Serial.println("Error leyendo el DHT: revisa DATA (GPIO 27), 3V3, GND y el tipo DHT11/DHT22");
      strlcpy(msg, "AMB;ERR", sizeof(msg));
    } else {
      t += CORRECCION_TEMP;
      h = constrain(h + CORRECCION_HUM, 0.0f, 100.0f);
      Serial.printf("Temperatura: %.1f C   Humedad: %.0f %%\n", t, h);
      snprintf(msg, sizeof(msg), "AMB;%.1f;%.0f", t, h);
    }
    enviar(msg);
    vTaskDelay(pdMS_TO_TICKS(PERIODO_DHT_MS));
  }
}

void tareaLed(void*) {
  for (;;) {
    unsigned long ahora = millis();
    float d = ultimaDistancia, u = umbralCm;
    if (ahora < sosHasta) digitalWrite(PIN_LED, (ahora / 80) % 2);
    else if (d > 0 && d < u / 2) digitalWrite(PIN_LED, (ahora / 150) % 2);
    else if (d > 0 && d < u) digitalWrite(PIN_LED, HIGH);
    else digitalWrite(PIN_LED, LOW);
    vTaskDelay(pdMS_TO_TICKS(40));
  }
}

// ---------------------------------------------------------------------------
// TAREA DE RED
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

    if (conectado) {                             // órdenes del M5Stack Basic
      int tam = udp.parsePacket();
      while (tam > 0) {
        char buf[64];
        int n = udp.read(buf, sizeof(buf) - 1);
        if (n > 0) {
          buf[n] = '\0';
          if (strncmp(buf, "UMBRAL;", 7) == 0) {
            float u = atof(buf + 7);
            if (u >= 10 && u <= 300) {
              umbralCm = u;
              Serial.printf("Nuevo umbral del M5Stack: %.0f cm\n", u);
            }
          }
        }
        tam = udp.parsePacket();
      }
    }
    Envio e;
    while (xQueueReceive(colaEnvio, &e, pdMS_TO_TICKS(10)) == pdTRUE) {
      if (!conectado) continue;                  // sin red se descarta (DIST/AMB se repiten solos)
      udp.beginPacket(IP_M5, PUERTO_M5);
      udp.print(e.texto);
      udp.endPacket();
    }
  }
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
  Serial.println("\nAndaTech · ESP32 proximidad + SOS + temperatura (tareas FreeRTOS)");

  colaEnvio = xQueueCreate(16, sizeof(Envio));
  semaforoBoton = xSemaphoreCreateBinary();
  attachInterrupt(digitalPinToInterrupt(PIN_BOTON), isrBoton, PULSADOR_NC ? RISING : FALLING);

  //                       función          nombre       pila  parám prio handle núcleo
  xTaskCreatePinnedToCore(tareaRed,        "red",       4096, NULL, 2, NULL, 0);
  xTaskCreatePinnedToCore(tareaSOS,        "sos",       3072, NULL, 4, NULL, 1);
  xTaskCreatePinnedToCore(tareaDistancia,  "distancia", 3072, NULL, 3, NULL, 1);
  xTaskCreatePinnedToCore(tareaAmbiente,   "ambiente",  3072, NULL, 1, NULL, 1);
  xTaskCreatePinnedToCore(tareaLed,        "led",       2048, NULL, 1, NULL, 1);
}

void loop() {
  vTaskDelete(NULL);    // todo el trabajo lo hacen las tareas
}
