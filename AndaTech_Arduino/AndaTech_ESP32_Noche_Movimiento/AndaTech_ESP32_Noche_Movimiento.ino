/*
 * AndaTech · ESP32 nº 1 · LDR LM393 (noche/día) + HC-SR04 (movimiento de noche)
 * (programado por TAREAS de FreeRTOS)
 * ------------------------------------------------------------------------------
 * Luz automática del andador:
 *   - El módulo LDR (LM393) mide la luz ambiente y decide si es de NOCHE o de DÍA.
 *   - De DÍA el HC-SR04 está DORMIDO (su tarea está bloqueada y no mide).
 *   - De NOCHE se DESPIERTA: aprende la distancia normal que tiene delante y, si detecta un
 *     CAMBIO GRANDE de distancia (alguien se acerca o el andador se mueve), pide encender las
 *     luces durante TIEMPO_LUZ_MS desde el último movimiento.
 *   Este ESP32 NO tiene las luces: se lo pide al M5Stack Basic, que se lo manda al ESP32 nº 3.
 *
 *  TAREAS
 *    tareaLuzAmbiente  núcleo 1 · lee el LDR cada 200 ms y decide noche/día (con confirmación)
 *    tareaDistancia    núcleo 1 · HC-SR04: dormida de día (espera una notificación), mide de noche
 *    tareaControl      núcleo 1 · decide la "luz automática" y avisa al Basic al cambiar y cada 2 s
 *    tareaRed          núcleo 0 · WiFi + UDP: envía la colaEnvio
 *    tareaSerie        núcleo 1 · órdenes "noche" / "dia" / "auto" por el monitor serie
 *    mutexEstado       protege los datos compartidos
 *
 *  Envía (UDP a 192.168.4.1, puerto 4210 · el Basic lo reenvía a la Raspberry y a la app):
 *    "NOCHE;<noche 0/1>;<luz %>;<movimiento 0/1>;<luz automatica 0/1>"
 *
 *  Placa en Arduino IDE: "ESP32 Dev Module"   ·   No necesita librerías extra
 *
 *  CONEXIONES
 *   Módulo LDR con LM393 (4 patas: VCC · GND · DO · AO)
 *     VCC -> 3V3 (¡no a 5 V: la salida AO llegaría a 5 V!)
 *     GND -> GND
 *     DO  -> GPIO 19   (digital: el potenciómetro azul del módulo fija el umbral noche/día)
 *     AO  -> GPIO 34   (analógico: % de luz para la app y el Basic)
 *     En estos módulos, MÁS luz = MENOS tensión en AO, y DO = LOW con luz (se enciende su
 *     LED "DO") y DO = HIGH a oscuras. Si el vuestro va al revés, cambiad AO_MAS_LUZ_MAS_VALOR
 *     o DO_NIVEL_OSCURO (el monitor serie enseña los dos valores).
 *   HC-SR04 (4 patas: VCC · TRIG · ECHO · GND)
 *     VCC  -> VIN (5 V) · GND -> GND · TRIG -> GPIO 5
 *     ECHO -> resistencia 1 kΩ -> nudo -> GPIO 18 ; nudo -> 1 kΩ + 220 Ω (en serie) -> GND
 *             (divisor de tensión: ¡el ECHO da 5 V y el ESP32 solo aguanta 3,3 V!)
 *
 *   GPIO 34 es del ADC1 (lee con la WiFi encendida). Colocad el LDR mirando hacia ARRIBA y
 *   lejos de los LED del andador. El HC-SR04 de esta placa y el del ESP32 nº 2 deben apuntar
 *   a sitios distintos (si se miran entre sí, uno oye el eco del otro).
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
const int PIN_TRIG = 5;
const int PIN_ECHO = 18;
const int PIN_LDR_DO = 19;
const int PIN_LDR_AO = 34;

// ---------- LDR (LM393) ----------
// Quién decide si es de noche:
//   true  -> la salida digital DO (se ajusta girando el potenciómetro azul del módulo)
//   false -> la salida analógica AO con los umbrales en % de abajo
const bool NOCHE_POR_DO = true;
const int DO_NIVEL_OSCURO = HIGH;             // nivel de DO cuando está a oscuras
const bool AO_MAS_LUZ_MAS_VALOR = false;      // en el LM393, más luz = menos tensión en AO
const int UMBRAL_NOCHE_PCT = 20;              // (solo si NOCHE_POR_DO = false)
const int UMBRAL_DIA_PCT = 30;
const unsigned long CONFIRMAR_CAMBIO_MS = 3000;   // el cambio noche/día debe durar 3 s

// ---------- Detector de movimiento (HC-SR04) ----------
const float CAMBIO_MINIMO_CM = 30.0f;         // cambio "grande": al menos 30 cm...
const float CAMBIO_MINIMO_RELATIVO = 0.25f;   // ...y al menos el 25 % de la distancia normal
const int LECTURAS_PARA_CONFIRMAR = 2;        // 2 medidas seguidas (evita falsos avisos)
const unsigned long PERIODO_MEDIDA_MS = 100;  // 10 medidas por segundo mientras está despierto
const unsigned long CALIBRAR_MS = 1500;       // al despertarse aprende la distancia normal
const unsigned long NUEVA_REFERENCIA_MS = 10000;  // si la nueva distancia se mantiene 10 s, es la normal
const float DIST_MAX_CM = 400.0f;             // sin eco = "nada delante" (400 cm)
const unsigned long TIMEOUT_ECO_US = 25000;

// ---------- Luz ----------
const unsigned long TIEMPO_LUZ_MS = 60000;    // luz encendida 60 s desde el último movimiento
const unsigned long PERIODO_ENVIO_MS = 2000;

// ---------- Datos compartidos (protegidos por mutexEstado) ----------
struct Estado {
  int luzPct = 0;              // % de luz (0-100) suavizado
  bool doOscuro = false;       // lectura de DO
  bool noche = false;
  int forzado = -1;            // -1 automático · 0 día · 1 noche (órdenes del monitor serie)
  bool despierto = false;      // HC-SR04 midiendo
  float distancia = -1, referencia = -1;
  bool movimiento = false;
  unsigned long tMovimiento = 0;   // último movimiento detectado de noche
  bool luzAuto = false;
};
Estado est;
SemaphoreHandle_t mutexEstado;
#define BLOQUEAR() xSemaphoreTake(mutexEstado, portMAX_DELAY)
#define LIBERAR()  xSemaphoreGive(mutexEstado)

struct Envio { char texto[48]; };
QueueHandle_t colaEnvio;
TaskHandle_t hDistancia, hControl;

// Pide a tareaControl que revise la luz y avise al Basic ya mismo
void avisarCambio() { xTaskNotifyGive(hControl); }

// ---------------------------------------------------------------------------
// TAREA LUZ AMBIENTE (LDR)
// ---------------------------------------------------------------------------
int leerLuzPct() {
  long suma = 0;
  for (int i = 0; i < 8; i++) { suma += analogRead(PIN_LDR_AO); delayMicroseconds(200); }
  float pct = (suma / 8.0f) * 100.0f / 4095.0f;
  if (!AO_MAS_LUZ_MAS_VALOR) pct = 100.0f - pct;
  return (int)constrain(pct, 0.0f, 100.0f);
}

void tareaLuzAmbiente(void*) {
  float filtrada = leerLuzPct();
  unsigned long tCandidato = 0;
  for (;;) {
    filtrada = filtrada * 0.8f + leerLuzPct() * 0.2f;
    bool doOscuro = digitalRead(PIN_LDR_DO) == DO_NIVEL_OSCURO;

    BLOQUEAR();
    est.luzPct = (int)lroundf(filtrada);
    est.doOscuro = doOscuro;
    bool candidato = est.noche;
    if (est.forzado >= 0) candidato = est.forzado == 1;
    else if (NOCHE_POR_DO) candidato = doOscuro;
    else if (est.noche) candidato = !(filtrada > UMBRAL_DIA_PCT);      // histéresis
    else candidato = filtrada < UMBRAL_NOCHE_PCT;

    bool cambia = false;
    if (candidato == est.noche) {
      tCandidato = 0;
    } else if (est.forzado >= 0 || (tCandidato != 0 && millis() - tCandidato >= CONFIRMAR_CAMBIO_MS)) {
      est.noche = candidato;
      if (!est.noche) est.tMovimiento = 0;
      tCandidato = 0;
      cambia = true;
    } else if (tCandidato == 0) {
      tCandidato = millis();
    }
    bool noche = est.noche;
    LIBERAR();

    if (cambia) {
      Serial.printf(">>> Ahora es de %s (luz %.0f %%, DO %s)\n", noche ? "NOCHE" : "DIA", filtrada, doOscuro ? "oscuro" : "luz");
      if (noche) xTaskNotifyGive(hDistancia);    // despierta al HC-SR04
      avisarCambio();
    }
    vTaskDelay(pdMS_TO_TICKS(200));
  }
}

// ---------------------------------------------------------------------------
// TAREA DISTANCIA (HC-SR04): solo trabaja de noche
// ---------------------------------------------------------------------------
float medirDistancia() {
  digitalWrite(PIN_TRIG, LOW);
  delayMicroseconds(2);
  digitalWrite(PIN_TRIG, HIGH);
  delayMicroseconds(10);
  digitalWrite(PIN_TRIG, LOW);
  unsigned long us = pulseIn(PIN_ECHO, HIGH, TIMEOUT_ECO_US);
  float cm = us * 0.0343f / 2.0f;
  if (us == 0 || cm < 2 || cm > DIST_MAX_CM) return DIST_MAX_CM;   // sin eco = nada delante
  return cm;
}

void ponerMovimiento(bool hay, float d, float ref) {
  BLOQUEAR();
  bool cambia = hay != est.movimiento;
  est.movimiento = hay;
  if (hay) est.tMovimiento = millis();
  LIBERAR();
  if (cambia) {
    Serial.printf("Movimiento: %s (distancia %.0f cm, normal %.0f cm)\n", hay ? "SI" : "no", d, ref);
    avisarCambio();
  }
}

void tareaDistancia(void*) {
  for (;;) {
    BLOQUEAR();
    bool noche = est.noche;
    est.despierto = noche;
    LIBERAR();
    if (!noche) {
      // DORMIDO: la tarea se bloquea hasta que tareaLuzAmbiente avise de que es de noche
      ponerMovimiento(false, -1, -1);
      Serial.println("HC-SR04 dormido (es de dia)");
      ulTaskNotifyTake(pdTRUE, portMAX_DELAY);
      continue;
    }

    // DESPIERTO: primero aprende la distancia normal
    Serial.println("HC-SR04 despierto (es de noche): aprendiendo la distancia normal...");
    float suma = 0;
    int n = 0;
    unsigned long t0 = millis();
    while (millis() - t0 < CALIBRAR_MS) {
      suma += medirDistancia();
      n++;
      vTaskDelay(pdMS_TO_TICKS(PERIODO_MEDIDA_MS));
    }
    float referencia = n > 0 ? suma / n : DIST_MAX_CM;
    float distanciaEstable = referencia;
    unsigned long tEstable = millis(), tSinCambio = 0;
    int lecturasCambio = 0;
    Serial.printf("Distancia normal: %.0f cm. Vigilando cambios de mas de %.0f cm\n", referencia,
                  max(CAMBIO_MINIMO_CM, referencia * CAMBIO_MINIMO_RELATIVO));

    TickType_t ultimo = xTaskGetTickCount();
    for (;;) {
      BLOQUEAR();
      noche = est.noche;
      LIBERAR();
      if (!noche) break;                                    // amanece: a dormir

      float d = medirDistancia();
      float umbral = max(CAMBIO_MINIMO_CM, referencia * CAMBIO_MINIMO_RELATIVO);
      bool cambioGrande = fabsf(d - referencia) >= umbral;
      if (cambioGrande) {
        if (++lecturasCambio >= LECTURAS_PARA_CONFIRMAR) {
          tSinCambio = 0;
          ponerMovimiento(true, d, referencia);
        }
      } else {
        lecturasCambio = 0;
        referencia = referencia * 0.97f + d * 0.03f;       // se adapta despacio a pequeños cambios
        if (tSinCambio == 0) tSinCambio = millis();
        if (millis() - tSinCambio >= 1000) ponerMovimiento(false, d, referencia);
      }
      // Si la distancia nueva se queda fija 10 s (el andador se ha aparcado en otro sitio),
      // pasa a ser la normal y deja de contar como movimiento.
      if (fabsf(d - distanciaEstable) < 10.0f) {
        if (cambioGrande && millis() - tEstable >= NUEVA_REFERENCIA_MS) {
          referencia = d;
          lecturasCambio = 0;
          ponerMovimiento(false, d, referencia);
          Serial.printf("Nueva distancia normal: %.0f cm\n", referencia);
        }
      } else {
        distanciaEstable = d;
        tEstable = millis();
      }
      BLOQUEAR();
      est.distancia = d;
      est.referencia = referencia;
      LIBERAR();
      vTaskDelayUntil(&ultimo, pdMS_TO_TICKS(PERIODO_MEDIDA_MS));
    }
  }
}

// ---------------------------------------------------------------------------
// TAREA DE CONTROL: luz automática y mensajes al Basic
// ---------------------------------------------------------------------------
void tareaControl(void*) {
  unsigned long tSerie = 0;
  for (;;) {
    // espera un aviso de otra tarea, o 100 ms para comprobar si se acaba el tiempo de luz
    ulTaskNotifyTake(pdTRUE, pdMS_TO_TICKS(100));
    static unsigned long tEnvio = 0;
    BLOQUEAR();
    bool quiere = est.noche && est.tMovimiento != 0 && millis() - est.tMovimiento < TIEMPO_LUZ_MS;
    bool cambia = quiere != est.luzAuto;
    est.luzAuto = quiere;
    Estado s = est;
    LIBERAR();
    if (cambia) Serial.printf(">>> Luz automatica %s\n", quiere ? "ENCENDIDA" : "APAGADA");

    // envía en cuanto hay un aviso o un cambio, y cada 2 s como latido
    static bool estadoAntes[3] = {false, false, false};
    bool algoCambia = cambia || s.noche != estadoAntes[0] || s.movimiento != estadoAntes[1];
    estadoAntes[0] = s.noche; estadoAntes[1] = s.movimiento;
    if (algoCambia || millis() - tEnvio >= PERIODO_ENVIO_MS) {
      tEnvio = millis();
      Envio e;
      snprintf(e.texto, sizeof(e.texto), "NOCHE;%d;%d;%d;%d", s.noche ? 1 : 0, s.luzPct, s.movimiento ? 1 : 0, s.luzAuto ? 1 : 0);
      xQueueSend(colaEnvio, &e, 0);
    }
    if (millis() - tSerie >= 1000) {
      tSerie = millis();
      if (s.despierto && s.referencia > 0)
        Serial.printf("LDR %3d %% (DO %s) -> NOCHE%s | distancia %3.0f cm (normal %3.0f) | movimiento %s | luz auto %s\n",
                      s.luzPct, s.doOscuro ? "oscuro" : "luz", s.forzado >= 0 ? " (forzado)" : "", s.distancia,
                      s.referencia, s.movimiento ? "SI" : "no", s.luzAuto ? "ON" : "OFF");
      else
        Serial.printf("LDR %3d %% (DO %s) -> %s%s | HC-SR04 %s | luz auto %s\n", s.luzPct, s.doOscuro ? "oscuro" : "luz",
                      s.noche ? "NOCHE" : "DIA", s.forzado >= 0 ? " (forzado)" : "", s.noche ? "calibrando" : "dormido",
                      s.luzAuto ? "ON" : "OFF");
    }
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
      avisarCambio();                              // manda el estado nada más conectar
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
    Envio e;
    while (xQueueReceive(colaEnvio, &e, pdMS_TO_TICKS(50)) == pdTRUE) {
      if (!conectado) continue;
      udp.beginPacket(IP_M5, PUERTO_M5);
      udp.print(e.texto);
      udp.endPacket();
    }
  }
}

// ---------------------------------------------------------------------------
// TAREA DEL MONITOR SERIE: "noche" / "dia" / "auto" (pruebas en clase con luz)
// ---------------------------------------------------------------------------
void tareaSerie(void*) {
  String linea;
  for (;;) {
    while (Serial.available()) {
      char ch = Serial.read();
      if (ch == '\n' || ch == '\r') {
        linea.trim();
        linea.toLowerCase();
        int f = -2;
        if (linea == "noche") f = 1;
        else if (linea == "dia") f = 0;
        else if (linea == "auto") f = -1;
        if (f != -2) {
          BLOQUEAR();
          est.forzado = f;
          LIBERAR();
          Serial.println(f == 1 ? "Modo forzado: NOCHE" : (f == 0 ? "Modo forzado: DIA" : "Modo automatico (LDR)"));
        }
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
  pinMode(PIN_TRIG, OUTPUT);
  pinMode(PIN_ECHO, INPUT);
  pinMode(PIN_LDR_DO, INPUT);
  digitalWrite(PIN_TRIG, LOW);
  analogReadResolution(12);
  analogSetPinAttenuation(PIN_LDR_AO, ADC_11db);     // rango completo 0-3,3 V
  Serial.println("\nAndaTech · ESP32 LDR + HC-SR04 (luz automatica de noche, tareas FreeRTOS)");
  Serial.println("Escribe 'noche', 'dia' o 'auto' para probar sin esperar a que anochezca");

  mutexEstado = xSemaphoreCreateMutex();
  colaEnvio = xQueueCreate(8, sizeof(Envio));
  est.noche = NOCHE_POR_DO ? digitalRead(PIN_LDR_DO) == DO_NIVEL_OSCURO : leerLuzPct() < UMBRAL_NOCHE_PCT;

  //                       función            nombre       pila  parám prio  handle       núcleo
  xTaskCreatePinnedToCore(tareaControl,      "control",   4096, NULL, 2, &hControl,   1);
  xTaskCreatePinnedToCore(tareaDistancia,    "distancia", 4096, NULL, 3, &hDistancia, 1);
  xTaskCreatePinnedToCore(tareaLuzAmbiente,  "ldr",       3072, NULL, 2, NULL,        1);
  xTaskCreatePinnedToCore(tareaRed,          "red",       4096, NULL, 2, NULL,        0);
  xTaskCreatePinnedToCore(tareaSerie,        "serie",     3072, NULL, 1, NULL,        1);
}

void loop() {
  vTaskDelete(NULL);    // todo el trabajo lo hacen las tareas
}
