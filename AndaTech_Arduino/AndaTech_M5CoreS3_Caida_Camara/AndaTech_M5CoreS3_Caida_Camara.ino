/*
 * AndaTech · M5STACK CORE S3 = SENSOR DE CAÍDA + FOTO + BOTÓN "ESTOY BIEN"
 * (programado por TAREAS de FreeRTOS)
 * -------------------------------------------------------------------------
 * Va bien sujeto al chasis del andador. Usa la IMU interna:
 *   - ACELERÓMETRO -> inclinación respecto a la vertical (¿está caído?) y FUERZA del impacto
 *   - GIROSCOPIO   -> velocidad de giro durante la caída
 *
 *  TAREAS
 *    tareaSensor    núcleo 1 · prioridad alta · IMU + máquina de estados (REPOSO, LATIDO,
 *                   ACTIVO, CAIDA, LEVANTAR). Es la que duerme el procesador en REPOSO.
 *    tareaPantalla  núcleo 1 · ÚNICA que dibuja y lee la pantalla táctil ("ESTOY BIEN",
 *                   ver la foto, calibrar). Se despierta con notificaciones (bits).
 *    tareaRed       núcleo 0 · ÚNICA que usa la WiFi y el UDP: enciende/apaga la WiFi, envía
 *                   la colaEnvio y avisa de "CAIDA_OK" con un grupo de eventos.
 *    tareaFoto      núcleo 0 · se despierta con una notificación al confirmarse la caída:
 *                   hace la foto, la guarda en la SD y la envía por HTTP a la Raspberry.
 *    tareaSonido    núcleo 1 · ÚNICA que usa el altavoz (colaSonido).
 *    mutexI2C       bus interno compartido por IMU, pantalla táctil, energía y CÁMARA
 *    mutexSPI       bus compartido por la PANTALLA y la microSD
 *    mutexDatos     datos que se enseñan en pantalla
 *
 *  MODOS
 *   REPOSO   Pantalla y WiFi apagados. El procesador duerme (light sleep) y se despierta
 *            10 veces por segundo solo para mirar el acelerómetro (unos milisegundos).
 *            Cada 60 s se conecta un momento para avisar al Basic de que sigue vigilando.
 *   ACTIVO   Se activa si el andador se inclina más de 25 grados o recibe una sacudida fuerte.
 *            Si en 3 s vuelve a estar de pie y quieto -> vuelve a REPOSO (falsa alarma).
 *   CAIDA    Inclinado más de 55 grados durante 1 s. Calcula la fuerza del impacto y
 *            avisa cada segundo al Basic Y DIRECTAMENTE A LA RASPBERRY hasta que la atienden:
 *              - BOTÓN TÁCTIL "ESTOY BIEN" en la pantalla del CoreS3 (mantener pulsado 2 s)
 *              - botón B del M5Stack Basic
 *              - "Marcar como atendido" en la app (la Raspberry envía CAIDA_OK)
 *   LEVANTAR Atendida la caída, espera a que levanten el andador y vuelve a REPOSO.
 *
 *  CAÍDA DE LA PERSONA (pulsera Blautic): la Raspberry lee la pulsera por Bluetooth y, si la
 *  persona se cae, manda "PULSERA_CAIDA;<g>". El CoreS3 pasa a CAIDA igual que si se cayera el
 *  andador (pantalla roja, pitidos, foto y botón "ESTOY BIEN"), pero NO envía "CAIDA": el
 *  aviso ya lo ha creado la Raspberry. "ESTOY BIEN" lo marca como atendido en la app.
 *
 *  FUERZA DEL IMPACTO
 *   Aceleración máxima (pico) desde que se despertó, en g. Fuerza ≈ masa del andador x pico (F = m·a)
 *   Gravedad: LEVE < 2 g · MODERADA 2-4 g · FUERTE >= 4 g   (orientativo)
 *
 *  FOTO DE LA CAÍDA (cámara GC0308 integrada)
 *   1) se muestra 4 s en la pantalla (tocando la parte de arriba se vuelve a ver)
 *   2) se guarda en la microSD (si hay): /andatech/caida_0001.jpg ...
 *   3) se envía por HTTP POST a la Raspberry (SERVIDOR_FOTOS) con los datos de la caída
 *   La cámara solo se enciende para esa foto. Si falla, el aviso de caída funciona igual.
 *
 *  Envía (UDP, puerto 4210) al M5Stack Basic 192.168.4.1 (y lo marcado con * también a la
 *  Raspberry 192.168.4.200, para que el aviso llegue a la app aunque falle el Basic)
 *    "INC;<grados>;<giro>"                         4 veces/s mientras está ACTIVO
 *    "CAIDA;<pico g>;<fuerza N>;<grados>"   *      cada 1 s hasta que se atiende
 *    "ATENDIDA;CORES3"                      *      la persona pulsa "ESTOY BIEN" en la pantalla
 *    "GIRO;REPOSO;<bateria %>"                     al dormirse y cada 60 s
 *  Recibe (UDP, puerto 4211)
 *    "CAIDA_OK"                                    botón B del M5Stack Basic o la app
 *    "PULSERA_CAIDA;<g>"                           caída de la persona (pulsera, vía Raspberry)
 *
 *  Arduino IDE: paquete de placas "M5Stack" (>= 3.2.2) · placa "M5CoreS3"
 *  Librería: "M5Unified" >= 0.2.11 (instala también "M5GFX")
 *  La foto necesita la PSRAM: si en Herramientas aparece "PSRAM", ponla en "OPI PSRAM".
 *  MIENTRAS PRUEBAS O SUBES CÓDIGO pon USAR_REPOSO a 0: dormido, el USB se desconecta.
 *  Si no sube: mantén el botón de reset ~2 s hasta que se encienda el LED verde y vuelve a subir.
 *  Las fuentes de la pantalla no tienen tildes: los textos van sin acento.
 */

#include <M5Unified.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include <freertos/event_groups.h>
#include <esp_sleep.h>
#include <math.h>
#include <esp_camera.h>
#include <img_converters.h>    // frame2jpg(): la GC0308 no hace JPEG, se convierte por software
#include <HTTPClient.h>
#include <SPI.h>
#include <SD.h>
#include <Preferences.h>       // guarda el número de la última foto aunque se apague

// ---------- Ajustes ----------
#define USAR_REPOSO 0                         // 0 = nunca duerme (para pruebas y para subir código)
const float MASA_ANDADOR_KG = 2.5f;           // pesad vuestro andador y poned aquí su masa
const float ANGULO_DESPERTAR = 25.0f;         // grados: a partir de aquí se despierta
const float SACUDIDA_DESPERTAR_G = 0.8f;      // también se despierta si |a| se aleja de 1 g más que esto
const float ANGULO_CAIDA = 55.0f;             // grados: caída si se mantiene...
const unsigned long TIEMPO_CAIDA_MS = 1000;   // ...durante este tiempo
const unsigned long VOLVER_REPOSO_MS = 3000;  // tiempo de pie y quieto para volver a dormir
const unsigned long ACTIVO_MINIMO_MS = 5000;  // tiempo mínimo despierto
const unsigned long ARRANQUE_MS = 10000;      // al encenderlo se queda 10 s despierto para ver que va
const unsigned long LATIDO_MS = 60000;        // cada cuánto avisa al Basic estando en reposo
const unsigned long SIESTA_MS = 100;          // en reposo: mira el acelerómetro cada 100 ms
const float G = 9.81f;

// ---------- Foto de la caída ----------
#define USAR_CAMARA 1                         // 0 = sin foto (solo detección de caída)
#define FOTO_CAIDA_PULSERA 1                  // 1 = también hace foto cuando la caída la detecta la pulsera
#define GUARDAR_EN_SD 1                       // 1 = guarda la foto en la microSD del CoreS3 si hay tarjeta
// La pasarela de la Raspberry Pi está siempre en 192.168.4.200 (la fija instalar.sh). "" = no enviar.
const char* SERVIDOR_FOTOS = "http://192.168.4.200:5000/foto";
const int CALIDAD_JPEG = 80;                  // 1-100: más alto = más calidad y más tamaño
const int FOTOS_DESCARTE = 6;                 // las primeras imágenes salen oscuras (autoexposición)
const unsigned long MOSTRAR_FOTO_MS = 4000;   // tiempo que se ve la foto en pantalla
const int INTENTOS_ENVIO = 3;                 // reintentos si el servidor no responde

// ---------- Red: la crea el M5Stack Basic ----------
const char* WIFI_SSID = "AndaTech-M5";
const char* WIFI_PASS = "andatech2026";
const IPAddress IP_M5(192, 168, 4, 1);
const uint16_t PUERTO_M5 = 4210;
const uint16_t PUERTO_NODO = 4211;
#define AVISAR_RASPI_DIRECTO 1                // 1 = caídas y "estoy bien" también directos a la Raspberry
const IPAddress IP_RASPI(192, 168, 4, 200);
const uint16_t PUERTO_RASPI = 4210;

// ---------- Botón táctil "ESTOY BIEN" ----------
const int BOTON_Y = 172;                      // el botón ocupa la pantalla desde aquí hasta abajo
const unsigned long MANTENER_CANCELAR_MS = 2000;  // hay que mantenerlo pulsado (evita toques sin querer)

// ---------- Estado compartido ----------
enum Modo { REPOSO, LATIDO, ACTIVO, CAIDA, LEVANTAR };
volatile Modo modo = ACTIVO;                  // lo cambia SOLO tareaSensor
volatile bool wifiQuerido = false;            // tareaSensor -> tareaRed
volatile bool fotoOcupada = false;            // tareaFoto trabajando (no dormir aún)
volatile bool camaraUsandoBus = false;        // el bus I2C es de la cámara (sin pitidos)
volatile unsigned long tUltimoTono = 0;
volatile float pulseraG = 0;                  // tareaRed -> tareaSensor (golpe medido por la pulsera)

struct Datos {                                // protegido por mutexDatos
  bool imuOk = false;
  float inclinacion = 0, aceleracion = 1, giro = 0, picoG = 1, giroMax = 0;
  float caidaPico = 0, caidaFuerza = 0, caidaInclinacion = 0;
  bool caidaPulsera = false;                  // la caída la ha detectado la pulsera de la persona
  // foto
  bool fotoIntentada = false, fotoHecha = false, fotoGuardada = false, fotoEnviada = false;
  int intentosEnvio = 0;
  uint32_t numFoto = 0;
  char motivoFoto[40] = "";
  char mensaje[32] = "";                      // banner al pasar a LEVANTAR
};
Datos datos;

SemaphoreHandle_t mutexI2C, mutexSPI, mutexDatos;
EventGroupHandle_t eventos;
const EventBits_t EV_WIFI_OK = 1 << 0, EV_WIFI_APAGADA = 1 << 1, EV_CAIDA_OK = 1 << 2,
                  EV_CANCELAR = 1 << 3, EV_CALIBRAR = 1 << 4, EV_PULSERA = 1 << 5;

struct Envio { bool aRaspi; bool aM5; char texto[48]; };
struct Pitido { uint16_t frecuencia; uint16_t ms; };
QueueHandle_t colaEnvio, colaSonido;
TaskHandle_t hSensor, hPantalla, hRed, hFoto, hSonido;

// Bits de notificación para la tarea de pantalla
const uint32_t PANT_BASE = 1 << 0, PANT_DATOS = 1 << 1, PANT_CAIDA = 1 << 2, PANT_FOTO = 1 << 3, PANT_MENSAJE = 1 << 4;

uint16_t C_FONDO, C_SUPERFICIE, C_TEXTO, C_SECUNDARIO, C_CIELO, C_OK, C_AVISO, C_SOS;

// Foto (solo la escribe tareaFoto; la pantalla la lee cuando recibe PANT_FOTO)
const int FOTO_ANCHO = 320, FOTO_ALTO = 240;
uint16_t* fotoRGB = nullptr;          // copia de la imagen para la pantalla (en PSRAM)
uint8_t* fotoJPG = nullptr;           // la misma imagen en JPEG para guardar y enviar
size_t fotoJPGBytes = 0;
bool sdOk = false;
Preferences prefs;

// Datos de la IMU que solo usa tareaSensor
float refX = 0, refY = 0, refZ = 1;   // dirección de la gravedad con el andador de pie

// ---------------------------------------------------------------------------
// Utilidades
// ---------------------------------------------------------------------------
uint16_t hex565(uint32_t rgb) {
  return M5.Display.color565((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
}

void texto(const String& s, int x, int y, const lgfx::IFont* fuente, uint16_t color, uint16_t fondo) {
  M5.Display.setFont(fuente);
  M5.Display.setTextColor(color, fondo);
  M5.Display.drawString(s.c_str(), x, y);
}

const char* gravedad(float g) {
  if (g >= 4.0f) return "FUERTE";
  if (g >= 2.0f) return "MODERADA";
  return "LEVE";
}

Datos copiaDatos() {
  xSemaphoreTake(mutexDatos, portMAX_DELAY);
  Datos d = datos;
  xSemaphoreGive(mutexDatos);
  return d;
}

void pedirPantalla(uint32_t bits) { if (hPantalla) xTaskNotify(hPantalla, bits, eSetBits); }

void pitar(uint16_t frecuencia, uint16_t ms) {
  Pitido p = {frecuencia, ms};
  xQueueSend(colaSonido, &p, 0);
}

// aM5: al M5Stack Basic · aRaspi: directo a la Raspberry
void enviar(const char* msg, bool aM5, bool aRaspi) {
  Envio e;
  e.aM5 = aM5;
  e.aRaspi = aRaspi && AVISAR_RASPI_DIRECTO;
  strlcpy(e.texto, msg, sizeof(e.texto));
  xQueueSend(colaEnvio, &e, 0);
}

bool wifiOk() { return (xEventGroupGetBits(eventos) & EV_WIFI_OK) != 0; }

// ---------------------------------------------------------------------------
// IMU (la usa tareaSensor; el bus I2C se comparte con la táctil y la cámara)
// ---------------------------------------------------------------------------
bool leerSensores(float& ax, float& ay, float& az, float& gx, float& gy, float& gz, TickType_t espera) {
  if (xSemaphoreTake(mutexI2C, espera) != pdTRUE) return false;    // la cámara tiene el bus
  bool ok = M5.Imu.update();
  if (ok) {
    auto d = M5.Imu.getImuData();
    ax = d.accel.x; ay = d.accel.y; az = d.accel.z;   // acelerómetro, en g
    gx = d.gyro.x;  gy = d.gyro.y;  gz = d.gyro.z;    // giroscopio, en grados por segundo
  }
  xSemaphoreGive(mutexI2C);
  return ok;
}

// Lee la IMU y actualiza inclinación, aceleración, giro y sus máximos
bool medir() {
  if (!datos.imuOk) return false;
  float ax, ay, az, gx, gy, gz;
  if (!leerSensores(ax, ay, az, gx, gy, gz, pdMS_TO_TICKS(5))) return false;
  float a = sqrtf(ax * ax + ay * ay + az * az);
  xSemaphoreTake(mutexDatos, portMAX_DELAY);
  datos.aceleracion = a;
  if (a > 0.3f) {
    float c = constrain((ax * refX + ay * refY + az * refZ) / a, -1.0f, 1.0f);   // coseno con la vertical
    datos.inclinacion = acosf(c) * 180.0f / PI;
  }
  datos.giro = sqrtf(gx * gx + gy * gy + gz * gz);
  if (a > datos.picoG) datos.picoG = a;
  if (datos.giro > datos.giroMax) datos.giroMax = datos.giro;
  xSemaphoreGive(mutexDatos);
  return true;
}

void calibrar() {
  float sx = 0, sy = 0, sz = 0, m = 0;
  int n = 0;
  unsigned long t0 = millis();
  while (n < 50 && millis() - t0 < 3000) {
    float ax, ay, az, gx, gy, gz;
    if (leerSensores(ax, ay, az, gx, gy, gz, pdMS_TO_TICKS(50))) { sx += ax; sy += ay; sz += az; n++; }
    vTaskDelay(pdMS_TO_TICKS(10));
  }
  if (n > 0) { sx /= n; sy /= n; sz /= n; m = sqrtf(sx * sx + sy * sy + sz * sz); }
  bool ok = m > 0.6f && m < 1.4f;               // en reposo el acelerómetro mide 1 g
  if (ok) { refX = sx / m; refY = sy / m; refZ = sz / m; }
  xSemaphoreTake(mutexDatos, portMAX_DELAY);
  datos.imuOk = ok;
  datos.inclinacion = 0; datos.aceleracion = 1; datos.picoG = 1; datos.giroMax = 0;
  xSemaphoreGive(mutexDatos);
  Serial.printf("Calibracion: %d muestras, gravedad %.2f g -> IMU %s\n", n, m, ok ? "OK" : "NO VALIDA");
  pitar(ok ? 2000 : 400, 120);
  pedirPantalla(PANT_BASE);
}

int bateria() {
  int b = -1;
  if (xSemaphoreTake(mutexI2C, pdMS_TO_TICKS(100)) == pdTRUE) {
    b = (int)M5.Power.getBatteryLevel();
    xSemaphoreGive(mutexI2C);
  }
  return b;
}

// ---------------------------------------------------------------------------
// TAREA SENSOR: máquina de estados
// ---------------------------------------------------------------------------
unsigned long tModo = 0, minimoActivo = ACTIVO_MINIMO_MS;
unsigned long tInclinado = 0, tQuieto = 0, tLatido = 0, tEnvio = 0, tEnvioCaida = 0, tAtendida = 0, tRefresco = 0;
unsigned long tFinPulsera = 0;        // cuándo se atendió la última caída de la pulsera
int atendidaPorEnviar = 0;            // copias de "ATENDIDA" pendientes (UDP puede perder alguna)

void reiniciarMaximos() {
  xSemaphoreTake(mutexDatos, portMAX_DELAY);
  datos.picoG = datos.aceleracion;      // los máximos empiezan a contar ahora
  datos.giroMax = datos.giro;
  xSemaphoreGive(mutexDatos);
}

void enviarLatido() {
  char msg[32];
  snprintf(msg, sizeof(msg), "GIRO;REPOSO;%d", bateria());
  enviar(msg, true, false);
}

void despertar(unsigned long minimoMs, const char* motivo) {
  modo = ACTIVO;
  tModo = millis();
  minimoActivo = minimoMs;
  reiniciarMaximos();
  tInclinado = 0;
  tQuieto = 0;
  wifiQuerido = true;
  pedirPantalla(PANT_BASE);
  Datos d = copiaDatos();
  Serial.printf("Despierto (%s): inclinacion %.0f, acel %.2f g\n", motivo, d.inclinacion, d.aceleracion);
}

void dormir() {
#if USAR_REPOSO
  if (wifiOk()) {
    enviarLatido();
    for (int i = 0; i < 20 && uxQueueMessagesWaiting(colaEnvio) > 0; i++) vTaskDelay(pdMS_TO_TICKS(10));
    vTaskDelay(pdMS_TO_TICKS(50));
  }
  wifiQuerido = false;
  xEventGroupWaitBits(eventos, EV_WIFI_APAGADA, pdFALSE, pdTRUE, pdMS_TO_TICKS(2000));
  modo = REPOSO;
  tModo = millis();
  tLatido = millis();
  pedirPantalla(PANT_BASE);                     // la pantalla se apaga sola al ver el modo
  Serial.println("A reposo");
#else
  // reposo desactivado (pruebas): se queda despierto y solo reinicia los máximos
  modo = ACTIVO;
  tModo = millis();
  tQuieto = 0;
  tInclinado = 0;
  reiniciarMaximos();
  pedirPantalla(PANT_DATOS);
#endif
}

// La Raspberry avisa de que la PULSERA ha detectado una caída de la persona: misma pantalla roja,
// pitidos, foto y "ESTOY BIEN" que cuando cae el andador. Devuelve true si ha entrado en CAIDA.
bool revisarPulsera() {
  if (!(xEventGroupGetBits(eventos) & EV_PULSERA)) return false;
  xEventGroupClearBits(eventos, EV_PULSERA);
  if (tFinPulsera != 0 && millis() - tFinPulsera < 10000) return false;   // copias del aviso ya atendido
  xSemaphoreTake(mutexDatos, portMAX_DELAY);
  datos.caidaPulsera = true;
  datos.caidaPico = pulseraG;
  datos.caidaFuerza = 0;
  datos.caidaInclinacion = 0;
  datos.fotoIntentada = datos.fotoHecha = datos.fotoGuardada = datos.fotoEnviada = false;
  datos.intentosEnvio = 0;
  datos.motivoFoto[0] = '\0';
  xSemaphoreGive(mutexDatos);
  xEventGroupClearBits(eventos, EV_CANCELAR | EV_CAIDA_OK);
  wifiQuerido = true;
  modo = CAIDA;
  tModo = millis();
  tEnvioCaida = 0;
  pedirPantalla(PANT_BASE);
  Serial.printf("CAIDA DE LA PERSONA (pulsera): %.1f g\n", (float)pulseraG);
  return true;
}

bool hayQueDespertar(const Datos& d) {
  return d.inclinacion > ANGULO_DESPERTAR || fabsf(d.aceleracion - 1.0f) > SACUDIDA_DESPERTAR_G;
}

void pasarALevantar(const char* mensaje) {
  xSemaphoreTake(mutexDatos, portMAX_DELAY);
  strlcpy(datos.mensaje, mensaje, sizeof(datos.mensaje));
  xSemaphoreGive(mutexDatos);
  modo = LEVANTAR;
  tModo = millis();
  tQuieto = 0;
  pedirPantalla(PANT_BASE | PANT_MENSAJE);
}

void enviarAtendidaPendiente() {
  if (atendidaPorEnviar <= 0 || !wifiOk()) return;
  if (tAtendida != 0 && millis() - tAtendida < 300) return;   // 300 ms entre copias
  tAtendida = millis();
  enviar("ATENDIDA;CORES3", true, true);
  atendidaPorEnviar--;
}

void enviarInclinacion(const Datos& d) {
  if (millis() - tEnvio < 250) return;
  tEnvio = millis();
  char msg[32];
  snprintf(msg, sizeof(msg), "INC;%.0f;%.0f", d.inclinacion, d.giro);
  enviar(msg, true, false);
}

void cicloReposo() {
  esp_sleep_enable_timer_wakeup((uint64_t)SIESTA_MS * 1000ULL);
  esp_light_sleep_start();                    // duerme 100 ms (WiFi y pantalla ya apagadas)
  if (!medir()) return;
  Datos d = copiaDatos();
  if (hayQueDespertar(d)) { despertar(ACTIVO_MINIMO_MS, "movimiento"); return; }
  if (millis() - tLatido >= LATIDO_MS) {      // toca avisar al Basic de que sigue vigilando
    modo = LATIDO;
    tModo = millis();
    wifiQuerido = true;
  }
}

void cicloLatido() {
  vTaskDelay(pdMS_TO_TICKS(20));
  if (revisarPulsera()) return;
  medir();
  if (hayQueDespertar(copiaDatos())) { despertar(ACTIVO_MINIMO_MS, "movimiento"); return; }
  if (wifiOk() || millis() - tModo > 10000) dormir();   // dormir() envía el latido si hay red
}

void cicloActivo() {
  if (revisarPulsera()) return;
  if (xEventGroupGetBits(eventos) & EV_CALIBRAR) {
    xEventGroupClearBits(eventos, EV_CALIBRAR);
    calibrar();
  }
  medir();                                     // lo más rápido posible: no perderse el golpe
  Datos d = copiaDatos();
  enviarInclinacion(d);

  // ¿caída?
  if (d.inclinacion > ANGULO_CAIDA) {
    if (tInclinado == 0) tInclinado = millis();
    else if (millis() - tInclinado >= TIEMPO_CAIDA_MS) {
      xSemaphoreTake(mutexDatos, portMAX_DELAY);
      datos.caidaPico = datos.picoG;
      datos.caidaFuerza = MASA_ANDADOR_KG * datos.caidaPico * G;
      datos.caidaInclinacion = datos.inclinacion;
      datos.caidaPulsera = false;
      datos.fotoIntentada = datos.fotoHecha = datos.fotoGuardada = datos.fotoEnviada = false;
      datos.intentosEnvio = 0;
      datos.motivoFoto[0] = '\0';
      Datos c = datos;
      xSemaphoreGive(mutexDatos);
      xEventGroupClearBits(eventos, EV_CANCELAR | EV_CAIDA_OK);   // órdenes viejas no cuentan
      modo = CAIDA;
      tModo = millis();
      tEnvioCaida = 0;
      pedirPantalla(PANT_BASE);
      Serial.printf("CAIDA %s: pico %.2f g, fuerza %.0f N, giro max %.0f grados/s\n",
                    gravedad(c.caidaPico), c.caidaPico, c.caidaFuerza, c.giroMax);
      return;
    }
  } else {
    tInclinado = 0;
  }

  // ¿falsa alarma? de pie y quieto un rato -> a dormir
  if (d.inclinacion < ANGULO_DESPERTAR && fabsf(d.aceleracion - 1.0f) < 0.5f) {
    if (tQuieto == 0) tQuieto = millis();
    else if (millis() - tQuieto >= VOLVER_REPOSO_MS && millis() - tModo >= minimoActivo) { dormir(); return; }
  } else {
    tQuieto = 0;
  }
  if (millis() - tRefresco >= 200) { tRefresco = millis(); pedirPantalla(PANT_DATOS); }
}

void cicloCaida() {
  medir();
  xEventGroupClearBits(eventos, EV_PULSERA);   // ya estamos avisando
  // si justo después hay un golpe mayor (rebote), se actualiza el pico (solo si ha caído el andador)
  xSemaphoreTake(mutexDatos, portMAX_DELAY);
  bool rebote = !datos.caidaPulsera && datos.picoG > datos.caidaPico + 0.05f;
  if (rebote) {
    datos.caidaPico = datos.picoG;
    datos.caidaFuerza = MASA_ANDADOR_KG * datos.caidaPico * G;
  }
  Datos d = datos;
  xSemaphoreGive(mutexDatos);
  if (rebote) pedirPantalla(PANT_CAIDA);

  if (tEnvioCaida == 0 || millis() - tEnvioCaida >= 1000) {   // se repite por si se pierde algún paquete
    bool primera = tEnvioCaida == 0;
    tEnvioCaida = millis();
    if (!d.caidaPulsera) {                     // con la pulsera el aviso ya lo ha creado la Raspberry
      char msg[48];
      snprintf(msg, sizeof(msg), "CAIDA;%.1f;%.0f;%.0f", d.caidaPico, d.caidaFuerza, d.caidaInclinacion);
      enviar(msg, true, true);
    }
    pitar(1800, 200);
#if USAR_CAMARA
    if (primera && (!d.caidaPulsera || FOTO_CAIDA_PULSERA)) xTaskNotifyGive(hFoto);   // y justo después la foto
#endif
  }

  EventBits_t ev = xEventGroupGetBits(eventos);
  if (ev & EV_CANCELAR) {                       // "ESTOY BIEN" en la pantalla
    xEventGroupClearBits(eventos, EV_CANCELAR);
    Serial.println("Caida cancelada con el boton tactil ESTOY BIEN");
    atendidaPorEnviar = 3;
    tAtendida = 0;
    enviarAtendidaPendiente();
    pitar(2600, 120);
    if (d.caidaPulsera) tFinPulsera = millis();
    pasarALevantar("AVISO CANCELADO");
  } else if (ev & EV_CAIDA_OK) {                // botón B del Basic o la app
    xEventGroupClearBits(eventos, EV_CAIDA_OK);
    Serial.println("Caida atendida (boton B del M5Stack Basic o la app)");
    if (d.caidaPulsera) tFinPulsera = millis();
    pasarALevantar("ATENDIDA POR UN CUIDADOR");
  }
  vTaskDelay(pdMS_TO_TICKS(5));
}

void cicloLevantar() {
  if (revisarPulsera()) return;
  medir();
  xEventGroupClearBits(eventos, EV_CAIDA_OK);  // descarta confirmaciones repetidas
  enviarAtendidaPendiente();
  Datos d = copiaDatos();
  enviarInclinacion(d);
  if (d.inclinacion < ANGULO_DESPERTAR) {
    if (tQuieto == 0) tQuieto = millis();
    else if (millis() - tQuieto >= 2000 && atendidaPorEnviar <= 0 && !fotoOcupada) { dormir(); return; }
  } else {
    tQuieto = 0;
  }
  if (millis() - tRefresco >= 200) { tRefresco = millis(); pedirPantalla(PANT_DATOS); }
  vTaskDelay(pdMS_TO_TICKS(5));
}

void tareaSensor(void*) {
  despertar(ARRANQUE_MS, "arranque");          // 10 s despierto para comprobar que todo va; luego reposo
  for (;;) {
    switch (modo) {
      case REPOSO:   cicloReposo();   break;
      case LATIDO:   cicloLatido();   break;
      case ACTIVO:   cicloActivo();   vTaskDelay(1); break;
      case CAIDA:    cicloCaida();    break;
      case LEVANTAR: cicloLevantar(); break;
    }
  }
}

// ---------------------------------------------------------------------------
// TAREA DE RED (la única que toca la WiFi y el UDP)
// ---------------------------------------------------------------------------
void tareaRed(void*) {
  WiFiUDP udp;
  bool encendida = false, udpListo = false;
  for (;;) {
    bool quiero = wifiQuerido;
    if (quiero && !encendida) {
      encendida = true;
      xEventGroupClearBits(eventos, EV_WIFI_APAGADA);
      WiFi.mode(WIFI_STA);
      WiFi.begin(WIFI_SSID, WIFI_PASS);
    } else if (!quiero && encendida) {
      udp.stop();
      WiFi.disconnect(true);
      WiFi.mode(WIFI_OFF);
      encendida = udpListo = false;
      xEventGroupClearBits(eventos, EV_WIFI_OK);
      xEventGroupSetBits(eventos, EV_WIFI_APAGADA);
    }
    if (encendida) {
      bool conectado = WiFi.status() == WL_CONNECTED;
      if (conectado && !udpListo) {
        udp.begin(PUERTO_NODO);
        udpListo = true;
        xEventGroupSetBits(eventos, EV_WIFI_OK);
        Serial.printf("WiFi conectado. IP: %s\n", WiFi.localIP().toString().c_str());
        pedirPantalla(PANT_BASE);
      } else if (!conectado && udpListo) {
        udpListo = false;
        xEventGroupClearBits(eventos, EV_WIFI_OK);
      }
    }
    if (udpListo) {                              // "CAIDA_OK" del Basic o de la app
      int tam = udp.parsePacket();
      while (tam > 0) {
        char buf[32];
        int n = udp.read(buf, sizeof(buf) - 1);
        if (n > 0) {
          buf[n] = '\0';
          if (strcmp(buf, "CAIDA_OK") == 0) xEventGroupSetBits(eventos, EV_CAIDA_OK);
          else if (strncmp(buf, "PULSERA_CAIDA", 13) == 0) {          // caída de la persona (pulsera)
            float g = 0;
            sscanf(buf, "PULSERA_CAIDA;%f", &g);
            pulseraG = g;
            xEventGroupSetBits(eventos, EV_PULSERA);
          }
        }
        tam = udp.parsePacket();
      }
    }
    Envio e;
    while (xQueueReceive(colaEnvio, &e, pdMS_TO_TICKS(udpListo ? 10 : 50)) == pdTRUE) {
      if (!udpListo) continue;                   // sin red: CAIDA se repite y ATENDIDA espera a la red
      if (e.aM5) { udp.beginPacket(IP_M5, PUERTO_M5); udp.print(e.texto); udp.endPacket(); }
      if (e.aRaspi) { udp.beginPacket(IP_RASPI, PUERTO_RASPI); udp.print(e.texto); udp.endPacket(); }
    }
  }
}

// ---------------------------------------------------------------------------
// TAREA FOTO: cámara GC0308 + microSD + envío HTTP a la Raspberry
// ---------------------------------------------------------------------------
// La cámara comparte el bus I2C interno (G12/G11) con la IMU, la táctil y la gestión de
// energía: se coge el mutexI2C, se suelta el bus de M5Unified, se hace la foto, se apaga la
// cámara y se devuelve el bus. Mientras tanto las otras tareas se saltan sus lecturas.
bool hacerFoto(char* motivo, size_t tamMotivo) {
  if (!fotoRGB) { strlcpy(motivo, "sin PSRAM", tamMotivo); return false; }

  camera_config_t cam = {};
  cam.pin_pwdn = -1;  cam.pin_reset = -1;  cam.pin_xclk = -1;
  cam.pin_sscb_sda = 12;  cam.pin_sscb_scl = 11;
  cam.pin_d0 = 39; cam.pin_d1 = 40; cam.pin_d2 = 41; cam.pin_d3 = 42;
  cam.pin_d4 = 15; cam.pin_d5 = 16; cam.pin_d6 = 48; cam.pin_d7 = 47;
  cam.pin_vsync = 46;  cam.pin_href = 38;  cam.pin_pclk = 45;
  cam.xclk_freq_hz = 20000000;
  cam.ledc_timer = LEDC_TIMER_0;  cam.ledc_channel = LEDC_CHANNEL_0;
  cam.pixel_format = PIXFORMAT_RGB565;      // la GC0308 no da JPEG
  cam.frame_size = FRAMESIZE_QVGA;          // 320 x 240, igual que la pantalla
  cam.jpeg_quality = 0;
  cam.fb_count = 2;
  cam.fb_location = CAMERA_FB_IN_PSRAM;
  cam.grab_mode = CAMERA_GRAB_WHEN_EMPTY;
  cam.sccb_i2c_port = -1;

  while (millis() - tUltimoTono < 300) vTaskDelay(pdMS_TO_TICKS(20));   // que acabe el pitido
  xSemaphoreTake(mutexI2C, portMAX_DELAY);
  camaraUsandoBus = true;
  i2c_port_t puerto = M5.In_I2C.getPort();
  int sda = M5.In_I2C.getSDA(), scl = M5.In_I2C.getSCL();
  M5.In_I2C.release();
  vTaskDelay(pdMS_TO_TICKS(20));

  bool ok = false;
  unsigned long t0 = millis();
  esp_err_t err = esp_camera_init(&cam);
  if (err != ESP_OK) {                                    // segundo intento
    Serial.printf("Foto: error al iniciar la camara (0x%x), reintento\n", err);
    esp_camera_deinit();
    vTaskDelay(pdMS_TO_TICKS(200));
    err = esp_camera_init(&cam);
  }
  if (err != ESP_OK) {
    snprintf(motivo, tamMotivo, "error camara 0x%x", err);
  } else {
    sensor_t* sen = esp_camera_sensor_get();
    if (sen) sen->set_framesize(sen, FRAMESIZE_QVGA);     // la GC0308 lo necesita tras iniciar
    for (int i = 0; i < FOTOS_DESCARTE; i++) {             // deja que se ajuste la exposición
      camera_fb_t* f = esp_camera_fb_get();
      if (f) esp_camera_fb_return(f);
    }
    camera_fb_t* fb = esp_camera_fb_get();
    if (!fb) {
      strlcpy(motivo, "la camara no da imagen", tamMotivo);
    } else {
      Serial.printf("Foto: imagen de %u x %u, %u bytes\n", (unsigned)fb->width, (unsigned)fb->height, (unsigned)fb->len);
      const uint16_t* org = (const uint16_t*)fb->buf;      // copia para la pantalla (escalada a 320x240)
      for (int y = 0; y < FOTO_ALTO; y++) {
        int yo = (int)((long)y * fb->height / FOTO_ALTO);
        for (int x = 0; x < FOTO_ANCHO; x++) {
          int xo = (int)((long)x * fb->width / FOTO_ANCHO);
          fotoRGB[y * FOTO_ANCHO + x] = org[yo * fb->width + xo];
        }
      }
      if (fotoJPG) { free(fotoJPG); fotoJPG = nullptr; fotoJPGBytes = 0; }
      if (!frame2jpg(fb, CALIDAD_JPEG, &fotoJPG, &fotoJPGBytes)) {
        Serial.println("Foto: no se ha podido convertir a JPEG (se ve en pantalla, pero no se guarda)");
        fotoJPG = nullptr;
        fotoJPGBytes = 0;
      }
      ok = true;                                          // la foto vale aunque falle el JPEG
      esp_camera_fb_return(fb);
    }
    esp_camera_deinit();                                  // cámara apagada otra vez
  }
  M5.In_I2C.begin(puerto, sda, scl);                      // vuelve el bus de la IMU
  camaraUsandoBus = false;
  xSemaphoreGive(mutexI2C);
  Serial.printf("Foto: %s, JPEG %u bytes, %lu ms\n", ok ? "OK" : motivo, (unsigned)fotoJPGBytes, millis() - t0);
  return ok;
}

bool guardarFotoSD(uint32_t num) {
#if GUARDAR_EN_SD
  if (!sdOk || !fotoJPG) return false;
  char ruta[40];
  snprintf(ruta, sizeof(ruta), "/andatech/caida_%04lu.jpg", (unsigned long)num);
  xSemaphoreTake(mutexSPI, portMAX_DELAY);              // la SD comparte el bus SPI con la pantalla
  File f = SD.open(ruta, FILE_WRITE);
  size_t n = 0;
  if (f) { n = f.write(fotoJPG, fotoJPGBytes); f.close(); }
  xSemaphoreGive(mutexSPI);
  if (!f) { Serial.println("Foto: no se puede escribir en la SD"); return false; }
  Serial.printf("Foto guardada en %s\n", ruta);
  return n == fotoJPGBytes;
#else
  return false;
#endif
}

// Envía la foto con los datos de la caída en las cabeceras HTTP
bool enviarFotoServidor(const Datos& d) {
  if (strlen(SERVIDOR_FOTOS) == 0 || !fotoJPG || !wifiOk()) return false;
  HTTPClient http;
  http.setConnectTimeout(3000);
  http.setTimeout(5000);
  if (!http.begin(SERVIDOR_FOTOS)) return false;
  http.addHeader("Content-Type", "image/jpeg");
  http.addHeader("X-Foto", String(d.numFoto));
  http.addHeader("X-Gravedad", gravedad(d.caidaPico));
  http.addHeader("X-Pico-G", String(d.caidaPico, 2));
  http.addHeader("X-Fuerza-N", String(d.caidaFuerza, 0));
  http.addHeader("X-Inclinacion", String(d.caidaInclinacion, 0));
  int codigo = http.POST(fotoJPG, fotoJPGBytes);
  http.end();
  Serial.printf("Foto enviada a %s -> respuesta %d\n", SERVIDOR_FOTOS, codigo);
  return codigo >= 200 && codigo < 300;
}

void tareaFoto(void*) {
  for (;;) {
    ulTaskNotifyTake(pdTRUE, portMAX_DELAY);    // dormida hasta que se confirma una caída
    fotoOcupada = true;
    char motivo[40] = "";
    bool ok = hacerFoto(motivo, sizeof(motivo));
    uint32_t num = 0;
    bool guardada = false;
    if (ok) {
      num = prefs.getUInt("foto", 0) + 1;
      prefs.putUInt("foto", num);
      guardada = guardarFotoSD(num);
    }
    xSemaphoreTake(mutexDatos, portMAX_DELAY);
    datos.fotoIntentada = true;
    datos.fotoHecha = ok;
    datos.fotoGuardada = guardada;
    datos.numFoto = num;
    strlcpy(datos.motivoFoto, motivo, sizeof(datos.motivoFoto));
    xSemaphoreGive(mutexDatos);
    pedirPantalla(ok ? PANT_FOTO : PANT_CAIDA);

    // Envío con reintentos; sigue aunque se haya quitado el aviso (la foto queda en la app)
    if (ok && fotoJPG && strlen(SERVIDOR_FOTOS) > 0) {
      for (int i = 0; i < INTENTOS_ENVIO; i++) {
        xEventGroupWaitBits(eventos, EV_WIFI_OK, pdFALSE, pdTRUE, pdMS_TO_TICKS(10000));
        bool enviada = enviarFotoServidor(copiaDatos());
        xSemaphoreTake(mutexDatos, portMAX_DELAY);
        datos.intentosEnvio = i + 1;
        datos.fotoEnviada = enviada;
        xSemaphoreGive(mutexDatos);
        pedirPantalla(PANT_CAIDA);
        if (enviada) break;
        vTaskDelay(pdMS_TO_TICKS(2000));
      }
    }
    fotoOcupada = false;
  }
}

// ---------------------------------------------------------------------------
// TAREA DE SONIDO (la única que usa el altavoz)
// ---------------------------------------------------------------------------
void tareaSonido(void*) {
  for (;;) {
    Pitido p;
    if (xQueueReceive(colaSonido, &p, portMAX_DELAY) == pdTRUE) {
      if (camaraUsandoBus) continue;             // el amplificador va por el bus de la cámara
      M5.Speaker.tone(p.frecuencia, p.ms);
      tUltimoTono = millis() + p.ms;
    }
  }
}

// ---------------------------------------------------------------------------
// TAREA DE PANTALLA (la única que dibuja y lee la táctil)
// ---------------------------------------------------------------------------
void pantallaEncender() { M5.Display.wakeup(); M5.Display.setBrightness(128); }
void pantallaApagar()   { M5.Display.setBrightness(0); M5.Display.sleep(); }

void dibujarBase() {
  M5.Display.fillScreen(C_FONDO);
  M5.Display.fillRect(0, 0, 320, 34, C_SUPERFICIE);
  M5.Display.setTextDatum(ML_DATUM);
  texto("ANDATECH", 10, 17, &fonts::Font4, C_TEXTO, C_SUPERFICIE);
  texto("sensor de caida", 140, 18, &fonts::Font2, C_SECUNDARIO, C_SUPERFICIE);
  M5.Display.setTextDatum(MC_DATUM);
  M5.Display.fillRoundRect(60, 198, 200, 34, 17, C_SUPERFICIE);
  texto("TOCA PARA CALIBRAR", 160, 215, &fonts::Font2, C_CIELO, C_SUPERFICIE);
  M5.Display.fillCircle(304, 17, 6, wifiOk() ? C_OK : C_SOS);
}

void dibujarDatos(const Datos& d, Modo m) {
  M5.Display.fillRect(0, 36, 320, 158, C_FONDO);
  M5.Display.setTextDatum(MC_DATUM);
  if (!d.imuOk) {
    texto("SIN IMU", 160, 95, &fonts::Font4, C_SOS, C_FONDO);
    texto("No se ha podido leer el acelerometro", 160, 130, &fonts::Font2, C_SECUNDARIO, C_FONDO);
    return;
  }
  texto(String(d.inclinacion, 0), 130, 80, &fonts::Font7, C_TEXTO, C_FONDO);
  texto("grados", 245, 92, &fonts::Font4, C_SECUNDARIO, C_FONDO);
  const char* estado = "ANDADOR DE PIE";
  uint16_t c = C_OK;
  if (m == LEVANTAR && d.inclinacion > ANGULO_DESPERTAR) { estado = "LEVANTA EL ANDADOR"; c = C_AVISO; }
  else if (d.inclinacion > ANGULO_CAIDA)     { estado = "MUY INCLINADO";      c = C_SOS; }
  else if (d.inclinacion > ANGULO_DESPERTAR) { estado = "INCLINADO";          c = C_AVISO; }
  texto(estado, 160, 136, &fonts::Font4, c, C_FONDO);
  texto("Acel: " + String(d.aceleracion, 1) + " g  (max " + String(d.picoG, 1) + " g)", 160, 166, &fonts::Font2, C_SECUNDARIO, C_FONDO);
  texto("Giro: " + String(d.giro, 0) + " grados/s", 160, 184, &fonts::Font2, C_SECUNDARIO, C_FONDO);
}

void dibujarMensaje(const Datos& d) {
  if (!d.mensaje[0]) return;
  M5.Display.setTextDatum(MC_DATUM);
  M5.Display.fillRoundRect(40, 40, 240, 30, 15, C_OK);
  texto(d.mensaje, 160, 55, &fonts::Font2, C_TEXTO, C_OK);
}

String estadoFoto(const Datos& d) {
  if (!d.fotoIntentada) return "Haciendo foto...";
  if (!d.fotoHecha) return String("Sin foto: ") + d.motivoFoto;
  String e = "Foto " + String(d.numFoto);
  if (d.fotoGuardada) e += " en SD";
  if (strlen(SERVIDOR_FOTOS) > 0) e += d.fotoEnviada ? ", enviada" : (d.intentosEnvio >= INTENTOS_ENVIO ? ", envio fallido" : ", enviando");
  return e + ". Toca aqui para verla";
}

// Botón "ESTOY BIEN": se va rellenando mientras se mantiene pulsado (progreso 0..1)
void dibujarBotonEstoyBien(float progreso) {
  const int x = 10, y = BOTON_Y + 4, w = 300, h = 240 - BOTON_Y - 10;
  M5.Display.fillRoundRect(x, y, w, h, 14, C_TEXTO);
  if (progreso > 0) M5.Display.fillRoundRect(x, y, max(28, (int)(w * progreso)), h, 14, C_OK);
  M5.Display.setTextDatum(MC_DATUM);
  uint16_t tinta = progreso > 0.5f ? C_TEXTO : C_OK;
  uint16_t fondo = progreso > 0.5f ? C_OK : C_TEXTO;
  texto("ESTOY BIEN", 160, y + h / 2 - 9, &fonts::Font4, tinta, fondo);
  texto(progreso > 0 ? "sigue pulsando..." : "manten pulsado 2 s para quitar el aviso", 160, y + h / 2 + 15,
        &fonts::Font2, tinta, fondo);
}

void dibujarCaida(const Datos& d) {
  M5.Display.fillScreen(C_SOS);
  M5.Display.setTextDatum(MC_DATUM);
  if (d.caidaPulsera) {                         // caída de la persona detectada por la pulsera
    texto("CAIDA (PULSERA) " + String(gravedad(d.caidaPico)), 160, 24, &fonts::Font4, C_TEXTO, C_SOS);
    texto("Golpe de " + String(d.caidaPico, 1) + " g en la pulsera", 160, 60, &fonts::Font4, C_TEXTO, C_SOS);
  } else {
    texto("CAIDA " + String(gravedad(d.caidaPico)), 160, 24, &fonts::Font4, C_TEXTO, C_SOS);
    texto("Impacto: " + String(d.caidaPico, 1) + " g  |  " + String(d.caidaFuerza, 0) + " N", 160, 60, &fonts::Font4, C_TEXTO, C_SOS);
  }
  texto("Avisando a tus cuidadores...", 160, 94, &fonts::Font2, C_TEXTO, C_SOS);
#if USAR_CAMARA
  texto(estadoFoto(d), 160, 120, &fonts::Font2, C_TEXTO, C_SOS);
#endif
  texto("Tambien: boton B del M5Stack Basic o la app", 160, 146, &fonts::Font2, C_TEXTO, C_SOS);
  dibujarBotonEstoyBien(0);
}

void mostrarFoto(const Datos& d) {
  M5.Display.pushImage(0, 0, FOTO_ANCHO, FOTO_ALTO, fotoRGB);
  M5.Display.fillRect(0, 0, 320, 24, C_SOS);
  M5.Display.setTextDatum(MC_DATUM);
  texto("FOTO DE LA CAIDA " + String(d.numFoto), 160, 12, &fonts::Font2, C_TEXTO, C_SOS);
}

void tareaPantalla(void*) {
  bool encendida = true, mostrandoFoto = false, ignorarToque = false, wifiAntes = false;
  int modoDibujado = -1;
  long claveDatos = -1;
  unsigned long tFoto = 0, tPulsando = 0, tDibujoBoton = 0;
  for (;;) {
    Modo m = modo;
    bool dormida = m == REPOSO || m == LATIDO;
    uint32_t bits = 0;
    xTaskNotifyWait(0, 0xFFFFFFFF, &bits, pdMS_TO_TICKS(dormida ? 500 : 30));
    m = modo;
    if (m == REPOSO || m == LATIDO) {                     // REPOSO: pantalla apagada
      if (encendida) {
        xSemaphoreTake(mutexSPI, portMAX_DELAY); pantallaApagar(); xSemaphoreGive(mutexSPI);
        encendida = false;
      }
      modoDibujado = m;
      continue;
    }

    // táctil (comparte el bus I2C; si la cámara lo tiene, esta vuelta se salta)
    bool tocado = false;
    m5::touch_detail_t toque;
    if (xSemaphoreTake(mutexI2C, pdMS_TO_TICKS(20)) == pdTRUE) {
      M5.update();
      toque = M5.Touch.getDetail();
      xSemaphoreGive(mutexI2C);
      tocado = true;
    }

    Datos d = copiaDatos();
    xSemaphoreTake(mutexSPI, portMAX_DELAY);
    if (!encendida) { pantallaEncender(); encendida = true; bits |= PANT_BASE; }
    bool wifi = wifiOk();
    if (wifi != wifiAntes) { wifiAntes = wifi; if (m != CAIDA) M5.Display.fillCircle(304, 17, 6, wifi ? C_OK : C_SOS); }

    if (m != modoDibujado || (bits & PANT_BASE)) {        // pantalla completa del modo actual
      modoDibujado = m;
      mostrandoFoto = false;
      claveDatos = -1;
      tPulsando = 0;
      if (m == CAIDA) { ignorarToque = true; dibujarCaida(d); }
      else { dibujarBase(); dibujarDatos(d, m); if (m == LEVANTAR) dibujarMensaje(d); }
    } else if (m == CAIDA) {
      if ((bits & PANT_FOTO) && d.fotoHecha) { mostrarFoto(d); mostrandoFoto = true; tFoto = millis(); }
      else if ((bits & PANT_CAIDA) && !mostrandoFoto) dibujarCaida(d);   // con la foto a la vista, al cerrarla
      if (mostrandoFoto && millis() - tFoto >= MOSTRAR_FOTO_MS) { mostrandoFoto = false; dibujarCaida(d); }
    } else if (bits & (PANT_DATOS | PANT_MENSAJE)) {
      // solo si ha cambiado algo visible (evita parpadeos)
      long clave = lroundf(d.inclinacion) * 1000003L + lroundf(d.aceleracion * 10) * 10007L
                 + lroundf(d.picoG * 10) * 101L + lroundf(d.giro / 5.0f) + (long)m * 7L;
      if (clave != claveDatos || (bits & PANT_MENSAJE)) {
        claveDatos = clave;
        dibujarDatos(d, m);
        if (m == LEVANTAR) dibujarMensaje(d);
      }
    }

    // ---- Toques ----
    if (tocado) {
      if (m == ACTIVO && toque.wasPressed() && toque.y > 190) {
        M5.Display.fillRect(0, 36, 320, 158, C_FONDO);
        M5.Display.setTextDatum(MC_DATUM);
        texto("Calibrando...", 160, 95, &fonts::Font4, C_TEXTO, C_FONDO);
        texto("Andador de pie y quieto", 160, 130, &fonts::Font2, C_SECUNDARIO, C_FONDO);
        xEventGroupSetBits(eventos, EV_CALIBRAR);
      } else if (m == CAIDA) {
        if (mostrandoFoto) {
          if (toque.wasPressed()) {                     // cualquier toque cierra la foto
            mostrandoFoto = false;
            ignorarToque = true;
            dibujarCaida(d);
          }
        } else {
          if (toque.wasReleased() || !toque.isPressed()) ignorarToque = false;
          bool enBoton = toque.isPressed() && toque.y >= BOTON_Y && !ignorarToque;
          if (enBoton) {
            if (tPulsando == 0) tPulsando = millis();
            float progreso = (millis() - tPulsando) / (float)MANTENER_CANCELAR_MS;
            if (millis() - tDibujoBoton >= 80) { tDibujoBoton = millis(); dibujarBotonEstoyBien(min(progreso, 1.0f)); }
            if (progreso >= 1.0f) { tPulsando = 0; ignorarToque = true; xEventGroupSetBits(eventos, EV_CANCELAR); }
          } else {
            if (tPulsando != 0) { tPulsando = 0; dibujarBotonEstoyBien(0); }   // soltado antes de tiempo
#if USAR_CAMARA
            if (toque.wasPressed() && toque.y < BOTON_Y && d.fotoHecha) { mostrarFoto(d); mostrandoFoto = true; tFoto = millis(); }
#endif
          }
        }
      }
    }
    xSemaphoreGive(mutexSPI);
  }
}

// ---------------------------------------------------------------------------
void setup() {
  auto cfg = M5.config();
  M5.begin(cfg);
  M5.Speaker.setVolume(140);
  Serial.begin(115200);
  Serial.println("\nAndaTech · M5Stack CoreS3 · caida + foto + ESTOY BIEN (tareas FreeRTOS)");

  C_FONDO      = hex565(0x040E32);   // azul noche
  C_SUPERFICIE = hex565(0x0C1840);   // azul tinta
  C_TEXTO      = hex565(0xFAFAF8);   // blanco roto
  C_SECUNDARIO = hex565(0xA9A9A9);   // gris acero
  C_CIELO      = hex565(0x7AB0EE);   // azul cielo
  C_OK         = hex565(0x2E9E6B);   // todo bien
  C_AVISO      = hex565(0xE8A33D);   // aviso
  C_SOS        = hex565(0xD64535);   // caída / SOS

  mutexI2C = xSemaphoreCreateMutex();
  mutexSPI = xSemaphoreCreateMutex();
  mutexDatos = xSemaphoreCreateMutex();
  eventos = xEventGroupCreate();
  xEventGroupSetBits(eventos, EV_WIFI_APAGADA);
  colaEnvio = xQueueCreate(16, sizeof(Envio));
  colaSonido = xQueueCreate(8, sizeof(Pitido));

#if USAR_CAMARA
  prefs.begin("andatech", false);
  fotoRGB = (uint16_t*)ps_malloc((size_t)FOTO_ANCHO * FOTO_ALTO * 2);
  Serial.printf("PSRAM: %u bytes libres\n", (unsigned)ESP.getFreePsram());
  if (!fotoRGB) Serial.println("AVISO: no hay PSRAM -> la foto no funcionara (activa OPI PSRAM)");
#if GUARDAR_EN_SD
  SPI.begin(36, 35, 37, 4);                    // la microSD comparte el bus SPI con la pantalla
  sdOk = SD.begin(4, SPI, 25000000);
  if (sdOk && !SD.exists("/andatech")) SD.mkdir("/andatech");
  Serial.println(sdOk ? "Tarjeta microSD lista" : "Sin tarjeta microSD: las fotos no se guardaran");
#endif
#endif

  // Calibración inicial (antes de crear las tareas)
  dibujarBase();
  M5.Display.setTextDatum(MC_DATUM);
  texto("Calibrando...", 160, 95, &fonts::Font4, C_TEXTO, C_FONDO);
  texto("Andador de pie y quieto", 160, 130, &fonts::Font2, C_SECUNDARIO, C_FONDO);
  delay(500);
  xTaskCreatePinnedToCore(tareaSonido, "sonido", 3072, NULL, 1, &hSonido, 1);
  calibrar();

  //                       función         nombre      pila   parám prio handle      núcleo
  xTaskCreatePinnedToCore(tareaPantalla,  "pantalla", 8192,  NULL, 2, &hPantalla, 1);
  xTaskCreatePinnedToCore(tareaRed,       "red",      4096,  NULL, 2, &hRed,      0);
  xTaskCreatePinnedToCore(tareaFoto,      "foto",     12288, NULL, 1, &hFoto,     0);
  xTaskCreatePinnedToCore(tareaSensor,    "sensor",   6144,  NULL, 3, &hSensor,   1);
  Serial.println("Tareas en marcha: sensor, pantalla, red, foto y sonido");
}

void loop() {
  vTaskDelete(NULL);    // todo el trabajo lo hacen las tareas
}
