/*
 * AndaTech · M5STACK CORE S3 = SENSOR DE CAÍDA + FOTO DE LA CAÍDA
 * -------------------------------------------------------------------------
 * Va bien sujeto al chasis del andador. Usa la IMU interna:
 *   - ACELERÓMETRO -> inclinación respecto a la vertical (¿está caído?) y FUERZA del impacto
 *   - GIROSCOPIO   -> velocidad de giro durante la caída
 *
 *  MODOS
 *   REPOSO   Pantalla y WiFi apagados. El procesador duerme (light sleep) y se despierta
 *            10 veces por segundo solo para mirar el acelerómetro (unos milisegundos).
 *            Cada 60 s se conecta un momento para avisar al Basic de que sigue vigilando.
 *   ACTIVO   Se activa si el andador se inclina más de 25 grados o recibe una sacudida fuerte.
 *            Enciende pantalla y WiFi y mide lo más rápido posible para no perderse el golpe.
 *            Si en 3 s vuelve a estar de pie y quieto -> vuelve a REPOSO (falsa alarma).
 *   CAIDA    Inclinado más de 55 grados durante 1 s. Calcula la fuerza del impacto y
 *            avisa cada segundo al Basic Y DIRECTAMENTE A LA RASPBERRY hasta que la atienden:
 *              - BOTÓN TÁCTIL "ESTOY BIEN" en la pantalla del CoreS3 (mantener pulsado 2 s)
 *              - botón B del M5Stack Basic
 *              - "Marcar como atendido" en la app (la Raspberry envía CAIDA_OK)
 *   LEVANTAR Atendida la caída, espera a que levanten el andador y vuelve a REPOSO.
 *
 *  FUERZA DEL IMPACTO
 *   Aceleración máxima (pico) medida desde que se despertó, en g (1 g = 9,81 m/s²).
 *   Fuerza aproximada = masa del andador x aceleración máxima   (F = m · a)
 *   Gravedad: LEVE < 2 g · MODERADA 2-4 g · FUERTE >= 4 g   (orientativo, ajustar con pruebas)
 *
 *  FOTO DE LA CAÍDA (cámara GC0308 integrada, en la cara frontal, encima de la pantalla)
 *   Cuando se confirma una caída, primero se avisa al Basic y justo después se hace UNA foto:
 *     1) se muestra 4 s en la pantalla (tocando la parte de arriba se vuelve a ver)
 *     2) se guarda en la tarjeta microSD del CoreS3 (si hay): /andatech/caida_0001.jpg ...
 *     3) se envía por HTTP POST a SERVIDOR_FOTOS (si se ha configurado), con los datos de la caída
 *   La cámara solo se enciende para esa foto: el resto del tiempo está apagada (privacidad y batería).
 *   Si la cámara falla, el aviso de caída funciona igual.
 *
 *  Envía (UDP, puerto 4210) al M5Stack Basic 192.168.4.1 (y lo marcado con * también a la
 *  Raspberry 192.168.4.200, para que el aviso llegue a la app aunque falle el Basic)
 *    "INC;<grados>;<giro>"                         4 veces/s mientras está ACTIVO
 *    "CAIDA;<pico g>;<fuerza N>;<grados>"   *      cada 1 s hasta que se atiende
 *    "ATENDIDA;CORES3"                      *      la persona pulsa "ESTOY BIEN" en la pantalla
 *    "GIRO;REPOSO;<bateria %>"                     al dormirse y cada 60 s
 *  Recibe (UDP, puerto 4211)
 *    "CAIDA_OK"                                    botón B del M5Stack Basic o la app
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
#define GUARDAR_EN_SD 1                       // 1 = guarda la foto en la microSD del CoreS3 si hay tarjeta
// Dirección a la que se envía la foto por HTTP POST: la pasarela de la Raspberry Pi, que se
// conecta a la red AndaTech-M5 siempre con la IP fija 192.168.4.200 (la pone instalar.sh).
// Déjalo vacío "" para no enviarla.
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
// La Raspberry Pi tiene siempre la IP 192.168.4.200 en esta red (la fija instalar.sh)
#define AVISAR_RASPI_DIRECTO 1                // 1 = caídas y "estoy bien" también directos a la Raspberry
const IPAddress IP_RASPI(192, 168, 4, 200);
const uint16_t PUERTO_RASPI = 4210;

// ---------- Botón táctil "ESTOY BIEN" ----------
const int BOTON_Y = 172;                      // el botón ocupa la pantalla desde aquí hasta abajo
const unsigned long MANTENER_CANCELAR_MS = 2000;  // hay que mantenerlo pulsado (evita toques sin querer)

// ---------- Estado ----------
enum Modo { REPOSO, LATIDO, ACTIVO, CAIDA, LEVANTAR };
Modo modo = ACTIVO;
unsigned long tModo = 0, minimoActivo = ACTIVO_MINIMO_MS;

WiFiUDP udp;
bool wifiEncendido = false, udpListo = false;
uint16_t C_FONDO, C_SUPERFICIE, C_TEXTO, C_SECUNDARIO, C_CIELO, C_OK, C_AVISO, C_SOS;

bool imuOk = false;
float refX = 0, refY = 0, refZ = 1;   // dirección de la gravedad con el andador de pie
float inclinacion = 0;                // grados respecto a la vertical
float aceleracion = 1;                // módulo de la aceleración, en g
float giro = 0;                       // velocidad de giro, grados/s
float picoG = 1, giroMax = 0;         // máximos desde que se despertó

float caidaPico = 0, caidaFuerza = 0, caidaInclinacion = 0;
unsigned long tInclinado = 0, tQuieto = 0, tLatido = 0, tEnvio = 0, tEnvioCaida = 0, tPantalla = 0;
unsigned long tPulsandoBoton = 0;     // desde cuándo se mantiene pulsado "ESTOY BIEN"
bool ignorarToque = false;            // el toque que cierra la foto no cuenta para el botón
int atendidaPorEnviar = 0;            // copias de "ATENDIDA" pendientes (UDP puede perder alguna)
unsigned long tAtendida = 0;

// foto
const int FOTO_ANCHO = 320, FOTO_ALTO = 240;
uint16_t* fotoRGB = nullptr;          // copia de la imagen para la pantalla (en PSRAM)
uint8_t* fotoJPG = nullptr;           // la misma imagen en JPEG para guardar y enviar
size_t fotoJPGBytes = 0;
bool fotoIntentada = false, fotoHecha = false, mostrandoFoto = false, redibujarCaida = false;
bool fotoGuardada = false, fotoEnviada = false, sdOk = false;
int intentosEnvio = 0;
unsigned long tFotoMostrada = 0, tIntentoEnvio = 0;
uint32_t numFoto = 0;
Preferences prefs;
String motivoFoto = "";               // por qué ha fallado la foto (se ve en pantalla)

// Prototipos (el IDE de Arduino los genera solo, pero así compila también con otros entornos)
void cancelarCaida();
void enviarAtendidaPendiente();
void pasarALevantar(const char* mensaje);
bool gestionarEnvioFoto();
bool fotoPendiente();
void mostrarFoto();
void dibujarCaida();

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

// ---------------------------------------------------------------------------
// IMU
// ---------------------------------------------------------------------------
bool leerSensores(float& ax, float& ay, float& az, float& gx, float& gy, float& gz) {
  if (!M5.Imu.update()) return false;
  auto d = M5.Imu.getImuData();
  ax = d.accel.x; ay = d.accel.y; az = d.accel.z;   // acelerómetro, en g
  gx = d.gyro.x;  gy = d.gyro.y;  gz = d.gyro.z;    // giroscopio, en grados por segundo
  return true;
}

// Lee la IMU y actualiza inclinación, aceleración, giro y sus máximos
bool medir() {
  if (!imuOk) return false;
  float ax, ay, az, gx, gy, gz;
  if (!leerSensores(ax, ay, az, gx, gy, gz)) return false;
  aceleracion = sqrtf(ax * ax + ay * ay + az * az);
  if (aceleracion > 0.3f) {
    float c = (ax * refX + ay * refY + az * refZ) / aceleracion;   // coseno del ángulo con la vertical
    c = constrain(c, -1.0f, 1.0f);
    inclinacion = acosf(c) * 180.0f / PI;
  }
  giro = sqrtf(gx * gx + gy * gy + gz * gz);
  if (aceleracion > picoG) picoG = aceleracion;
  if (giro > giroMax) giroMax = giro;
  return true;
}

// ---------------------------------------------------------------------------
// Pantalla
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
  M5.Display.fillCircle(304, 17, 6, WiFi.status() == WL_CONNECTED ? C_OK : C_SOS);
}

void dibujarDatos() {
  M5.Display.fillRect(0, 36, 320, 158, C_FONDO);
  M5.Display.setTextDatum(MC_DATUM);
  if (!imuOk) {
    texto("SIN IMU", 160, 95, &fonts::Font4, C_SOS, C_FONDO);
    texto("No se ha podido leer el acelerometro", 160, 130, &fonts::Font2, C_SECUNDARIO, C_FONDO);
    return;
  }
  texto(String(inclinacion, 0), 130, 80, &fonts::Font7, C_TEXTO, C_FONDO);
  texto("grados", 245, 92, &fonts::Font4, C_SECUNDARIO, C_FONDO);

  const char* estado = "ANDADOR DE PIE";
  uint16_t c = C_OK;
  if (modo == LEVANTAR)                    { estado = "LEVANTA EL ANDADOR"; c = C_AVISO; }
  else if (inclinacion > ANGULO_CAIDA)     { estado = "MUY INCLINADO";      c = C_SOS; }
  else if (inclinacion > ANGULO_DESPERTAR) { estado = "INCLINADO";          c = C_AVISO; }
  texto(estado, 160, 136, &fonts::Font4, c, C_FONDO);
  texto("Acel: " + String(aceleracion, 1) + " g  (max " + String(picoG, 1) + " g)", 160, 166, &fonts::Font2, C_SECUNDARIO, C_FONDO);
  texto("Giro: " + String(giro, 0) + " grados/s", 160, 184, &fonts::Font2, C_SECUNDARIO, C_FONDO);
}

// Redibuja los datos solo si ha cambiado algo visible (evita parpadeos)
void refrescarDatos() {
  if (millis() - tPantalla < 200) return;
  tPantalla = millis();
  static long antes = -1;
  long clave = lroundf(inclinacion) * 1000003L + lroundf(aceleracion * 10) * 10007L
             + lroundf(picoG * 10) * 101L + lroundf(giro / 5.0f) + (long)modo * 7L;
  if (clave != antes) { antes = clave; dibujarDatos(); }
}

String estadoFoto() {
  if (!fotoIntentada) return "Haciendo foto...";
  if (!fotoHecha) return "Sin foto: " + motivoFoto;
  String e = "Foto " + String(numFoto);
  if (fotoGuardada) e += " en SD";
  if (strlen(SERVIDOR_FOTOS) > 0) e += fotoEnviada ? ", enviada" : (intentosEnvio >= INTENTOS_ENVIO ? ", envio fallido" : ", enviando");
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

void dibujarCaida() {
  M5.Display.fillScreen(C_SOS);
  M5.Display.setTextDatum(MC_DATUM);
  texto("CAIDA " + String(gravedad(caidaPico)), 160, 24, &fonts::Font4, C_TEXTO, C_SOS);
  texto("Impacto: " + String(caidaPico, 1) + " g  |  " + String(caidaFuerza, 0) + " N", 160, 60, &fonts::Font4, C_TEXTO, C_SOS);
  texto("Avisando a tus cuidadores...", 160, 94, &fonts::Font2, C_TEXTO, C_SOS);
#if USAR_CAMARA
  texto(estadoFoto(), 160, 120, &fonts::Font2, C_TEXTO, C_SOS);
#endif
  texto("Tambien: boton B del M5Stack Basic o la app", 160, 146, &fonts::Font2, C_TEXTO, C_SOS);
  dibujarBotonEstoyBien(0);
}

// ---------------------------------------------------------------------------
// Cámara (GC0308 integrada en el CoreS3)
// ---------------------------------------------------------------------------
// La cámara comparte el bus I2C interno (G12/G11) con la IMU, la pantalla táctil y la
// gestión de energía. Por eso: se suelta el bus, se enciende la cámara, se hace la foto,
// se apaga la cámara y se vuelve a abrir el bus para seguir leyendo la IMU.
bool hacerFoto() {
  if (!fotoRGB) { motivoFoto = "sin PSRAM"; Serial.println("Foto: sin PSRAM, no hay memoria para la imagen"); return false; }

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

  i2c_port_t puerto = M5.In_I2C.getPort();
  int sda = M5.In_I2C.getSDA(), scl = M5.In_I2C.getSCL();
  M5.In_I2C.release();
  delay(20);

  bool ok = false;
  unsigned long t0 = millis();
  esp_err_t err = esp_camera_init(&cam);
  if (err != ESP_OK) {                                    // segundo intento
    Serial.printf("Foto: error al iniciar la camara (0x%x), reintento\n", err);
    esp_camera_deinit();
    delay(200);
    err = esp_camera_init(&cam);
  }
  if (err != ESP_OK) {
    motivoFoto = "error camara 0x" + String((int)err, HEX);
    Serial.printf("Foto: error al iniciar la camara (0x%x)\n", err);
  } else {
    sensor_t* sen = esp_camera_sensor_get();
    if (sen) sen->set_framesize(sen, FRAMESIZE_QVGA);     // la GC0308 lo necesita tras iniciar
    for (int i = 0; i < FOTOS_DESCARTE; i++) {             // deja que se ajuste la exposición
      camera_fb_t* f = esp_camera_fb_get();
      if (f) esp_camera_fb_return(f);
    }
    camera_fb_t* fb = esp_camera_fb_get();
    if (!fb) {
      motivoFoto = "la camara no da imagen";
      Serial.println("Foto: la camara no ha devuelto imagen");
    } else {
      Serial.printf("Foto: imagen de %u x %u, %u bytes\n", (unsigned)fb->width, (unsigned)fb->height, (unsigned)fb->len);
      // copia para la pantalla (si el tamaño no es 320x240 se escala)
      const uint16_t* org = (const uint16_t*)fb->buf;
      for (int y = 0; y < FOTO_ALTO; y++) {
        int yo = (int)((long)y * fb->height / FOTO_ALTO);
        for (int x = 0; x < FOTO_ANCHO; x++) {
          int xo = (int)((long)x * fb->width / FOTO_ANCHO);
          fotoRGB[y * FOTO_ANCHO + x] = org[yo * fb->width + xo];
        }
      }
      if (fotoJPG) { free(fotoJPG); fotoJPG = nullptr; fotoJPGBytes = 0; }
      bool jpgOk = frame2jpg(fb, CALIDAD_JPEG, &fotoJPG, &fotoJPGBytes);
      if (!jpgOk) { Serial.println("Foto: no se ha podido convertir a JPEG (se ve en pantalla, pero no se guarda)"); fotoJPG = nullptr; fotoJPGBytes = 0; }
      ok = true;                                          // la foto vale aunque falle el JPEG
      esp_camera_fb_return(fb);
    }
    esp_camera_deinit();                                  // cámara apagada otra vez
  }
  M5.In_I2C.begin(puerto, sda, scl);                      // vuelve el bus de la IMU
  Serial.printf("Foto: %s, JPEG %u bytes, %lu ms\n", ok ? "OK" : "ERROR", (unsigned)fotoJPGBytes, millis() - t0);
  return ok;
}

void mostrarFoto() {
  if (!fotoHecha) return;
  M5.Display.pushImage(0, 0, FOTO_ANCHO, FOTO_ALTO, fotoRGB);
  M5.Display.fillRect(0, 0, 320, 24, C_SOS);
  M5.Display.setTextDatum(MC_DATUM);
  texto("FOTO DE LA CAIDA " + String(numFoto), 160, 12, &fonts::Font2, C_TEXTO, C_SOS);
  mostrandoFoto = true;
  tFotoMostrada = millis();
}

bool guardarFotoSD() {
#if GUARDAR_EN_SD
  if (!sdOk || !fotoJPG) return false;
  char ruta[40];
  snprintf(ruta, sizeof(ruta), "/andatech/caida_%04lu.jpg", (unsigned long)numFoto);
  File f = SD.open(ruta, FILE_WRITE);
  if (!f) { Serial.println("Foto: no se puede escribir en la SD"); return false; }
  size_t n = f.write(fotoJPG, fotoJPGBytes);
  f.close();
  Serial.printf("Foto guardada en %s\n", ruta);
  return n == fotoJPGBytes;
#else
  return false;
#endif
}

// Envía la foto con los datos de la caída en las cabeceras HTTP
bool enviarFotoServidor() {
  if (strlen(SERVIDOR_FOTOS) == 0 || !fotoJPG || WiFi.status() != WL_CONNECTED) return false;
  HTTPClient http;
  http.setConnectTimeout(3000);
  http.setTimeout(5000);
  if (!http.begin(SERVIDOR_FOTOS)) return false;
  http.addHeader("Content-Type", "image/jpeg");
  http.addHeader("X-Foto", String(numFoto));
  http.addHeader("X-Gravedad", gravedad(caidaPico));
  http.addHeader("X-Pico-G", String(caidaPico, 2));
  http.addHeader("X-Fuerza-N", String(caidaFuerza, 0));
  http.addHeader("X-Inclinacion", String(caidaInclinacion, 0));
  int codigo = http.POST(fotoJPG, fotoJPGBytes);
  http.end();
  Serial.printf("Foto enviada a %s -> respuesta %d\n", SERVIDOR_FOTOS, codigo);
  return codigo >= 200 && codigo < 300;
}

// Hace la foto y la muestra y guarda. El envío se hace en cicloCaida() (puede no haber WiFi aún)
void procesarFoto() {
  fotoIntentada = true;
  fotoHecha = hacerFoto();
  if (!fotoHecha) { dibujarCaida(); return; }
  numFoto = prefs.getUInt("foto", 0) + 1;
  prefs.putUInt("foto", numFoto);
  fotoGuardada = guardarFotoSD();
  intentosEnvio = 0;
  tIntentoEnvio = 0;
  mostrarFoto();
}

// ---------------------------------------------------------------------------
// Red
// ---------------------------------------------------------------------------
void wifiEncender() {
  if (wifiEncendido) return;
  wifiEncendido = true;
  udpListo = false;
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
}

void wifiApagar() {
  if (!wifiEncendido) return;
  udp.stop();
  WiFi.disconnect(true);
  WiFi.mode(WIFI_OFF);
  wifiEncendido = false;
  udpListo = false;
}

// Abre el puerto UDP en cuanto conecta
void vigilarWifi() {
  if (!wifiEncendido) return;
  bool conectado = WiFi.status() == WL_CONNECTED;
  if (conectado && !udpListo) {
    udp.begin(PUERTO_NODO);
    udpListo = true;
    Serial.printf("WiFi conectado. IP: %s\n", WiFi.localIP().toString().c_str());
    if (modo == ACTIVO || modo == LEVANTAR) M5.Display.fillCircle(304, 17, 6, C_OK);
  } else if (!conectado && udpListo) {
    udpListo = false;
  }
}

void enviar(const char* msg) {                 // al M5Stack Basic
  if (!udpListo) return;
  udp.beginPacket(IP_M5, PUERTO_M5);
  udp.print(msg);
  udp.endPacket();
}

void enviarRaspi(const char* msg) {            // directo a la Raspberry Pi (no depende del Basic)
#if AVISAR_RASPI_DIRECTO
  if (!udpListo) return;
  udp.beginPacket(IP_RASPI, PUERTO_RASPI);
  udp.print(msg);
  udp.endPacket();
#endif
}

bool recibidoCaidaOk() {
  if (!udpListo) return false;
  int tam = udp.parsePacket();
  if (tam <= 0) return false;
  char buf[32];
  int n = udp.read(buf, sizeof(buf) - 1);
  if (n <= 0) return false;
  buf[n] = '\0';
  return strcmp(buf, "CAIDA_OK") == 0;
}

void enviarLatido() {
  char msg[32];
  snprintf(msg, sizeof(msg), "GIRO;REPOSO;%d", (int)M5.Power.getBatteryLevel());
  enviar(msg);
}

// ---------------------------------------------------------------------------
// Cambios de modo
// ---------------------------------------------------------------------------
void despertar(unsigned long minimoMs, const char* motivo) {
  modo = ACTIVO;
  tModo = millis();
  minimoActivo = minimoMs;
  picoG = aceleracion;            // los máximos empiezan a contar ahora
  giroMax = giro;
  tInclinado = 0;
  tQuieto = 0;
  pantallaEncender();
  wifiEncender();
  dibujarBase();
  dibujarDatos();
  Serial.printf("Despierto (%s): inclinacion %.0f, acel %.2f g\n", motivo, inclinacion, aceleracion);
}

void dormir() {
#if USAR_REPOSO
  if (udpListo) { enviarLatido(); delay(50); }
  wifiApagar();
  pantallaApagar();
  modo = REPOSO;
  tModo = millis();
  tLatido = millis();
  Serial.println("A reposo");
#else
  // reposo desactivado (pruebas): se queda despierto y solo reinicia los máximos
  modo = ACTIVO;
  tModo = millis();
  tQuieto = 0;
  tInclinado = 0;
  picoG = aceleracion;
  giroMax = giro;
#endif
}

void calibrar() {
  M5.Display.fillRect(0, 36, 320, 158, C_FONDO);
  M5.Display.setTextDatum(MC_DATUM);
  texto("Calibrando...", 160, 95, &fonts::Font4, C_TEXTO, C_FONDO);
  texto("Andador de pie y quieto", 160, 130, &fonts::Font2, C_SECUNDARIO, C_FONDO);

  float sx = 0, sy = 0, sz = 0, m = 0;
  int n = 0;
  unsigned long t0 = millis();
  while (n < 50 && millis() - t0 < 3000) {
    float ax, ay, az, gx, gy, gz;
    if (leerSensores(ax, ay, az, gx, gy, gz)) { sx += ax; sy += ay; sz += az; n++; }
    delay(10);
  }
  if (n > 0) { sx /= n; sy /= n; sz /= n; m = sqrtf(sx * sx + sy * sy + sz * sz); }
  imuOk = m > 0.6f && m < 1.4f;            // en reposo el acelerómetro mide 1 g
  if (imuOk) { refX = sx / m; refY = sy / m; refZ = sz / m; }
  inclinacion = 0; aceleracion = 1; picoG = 1; giroMax = 0;
  Serial.printf("Calibracion: %d muestras, gravedad %.2f g -> IMU %s\n", n, m, imuOk ? "OK" : "NO VALIDA");
  M5.Speaker.tone(imuOk ? 2000 : 400, 120);
  dibujarDatos();
}

// ---------------------------------------------------------------------------
// Un ciclo de cada modo
// ---------------------------------------------------------------------------
bool hayQueDespertar() {
  return inclinacion > ANGULO_DESPERTAR || fabsf(aceleracion - 1.0f) > SACUDIDA_DESPERTAR_G;
}

void cicloReposo() {
  esp_sleep_enable_timer_wakeup((uint64_t)SIESTA_MS * 1000ULL);
  esp_light_sleep_start();                    // duerme 100 ms
  if (!medir()) return;
  if (hayQueDespertar()) { despertar(ACTIVO_MINIMO_MS, "movimiento"); return; }
  if (millis() - tLatido >= LATIDO_MS) {      // toca avisar al Basic de que sigue vigilando
    modo = LATIDO;
    tModo = millis();
    wifiEncender();
  }
}

void cicloLatido() {
  delay(20);
  medir();
  if (hayQueDespertar()) { despertar(ACTIVO_MINIMO_MS, "movimiento"); return; }
  vigilarWifi();
  if (udpListo) {
    enviarLatido();
    delay(50);
    dormir();
  } else if (millis() - tModo > 10000) {      // no hay red: lo intentará en el siguiente latido
    dormir();
  }
}

void cicloActivo() {
  vigilarWifi();
  medir();                                     // lo más rápido posible: no perderse el golpe

  auto toque = M5.Touch.getDetail();
  if (toque.wasPressed() && toque.y > 190) calibrar();

  if (millis() - tEnvio >= 250) {
    tEnvio = millis();
    char msg[32];
    snprintf(msg, sizeof(msg), "INC;%.0f;%.0f", inclinacion, giro);
    enviar(msg);
  }

  // ¿caída?
  if (inclinacion > ANGULO_CAIDA) {
    if (tInclinado == 0) tInclinado = millis();
    else if (millis() - tInclinado >= TIEMPO_CAIDA_MS) {
      modo = CAIDA;
      tModo = millis();
      caidaPico = picoG;
      caidaFuerza = MASA_ANDADOR_KG * caidaPico * G;
      caidaInclinacion = inclinacion;
      tEnvioCaida = 0;
      tPulsandoBoton = 0;
      ignorarToque = true;                      // un toque que ya estaba no cuenta como "ESTOY BIEN"
      fotoIntentada = fotoHecha = mostrandoFoto = redibujarCaida = false;
      fotoGuardada = fotoEnviada = false;
      intentosEnvio = 0;
      dibujarCaida();
      Serial.printf("CAIDA %s: pico %.2f g, fuerza %.0f N, giro max %.0f grados/s\n",
                    gravedad(caidaPico), caidaPico, caidaFuerza, giroMax);
      return;
    }
  } else {
    tInclinado = 0;
  }

  // ¿falsa alarma? de pie y quieto un rato -> a dormir
  if (inclinacion < ANGULO_DESPERTAR && fabsf(aceleracion - 1.0f) < 0.5f) {
    if (tQuieto == 0) tQuieto = millis();
    else if (millis() - tQuieto >= VOLVER_REPOSO_MS && millis() - tModo >= minimoActivo) { dormir(); return; }
  } else {
    tQuieto = 0;
  }

  refrescarDatos();
}

void cicloCaida() {
  vigilarWifi();
  medir();
  // si justo después hay un golpe mayor (rebote), se actualiza el pico
  if (picoG > caidaPico + 0.05f) {
    caidaPico = picoG;
    caidaFuerza = MASA_ANDADOR_KG * caidaPico * G;
    if (mostrandoFoto) redibujarCaida = true; else dibujarCaida();
  }
  if (tEnvioCaida == 0 || millis() - tEnvioCaida >= 1000) {   // se repite por si se pierde algún paquete
    tEnvioCaida = millis();
    char msg[48];
    snprintf(msg, sizeof(msg), "CAIDA;%.1f;%.0f;%.0f", caidaPico, caidaFuerza, caidaInclinacion);
    enviar(msg);
    enviarRaspi(msg);
    M5.Speaker.tone(1800, 200);
  }

#if USAR_CAMARA
  // primero se ha avisado; ahora la foto (una sola vez por caída)
  if (!fotoIntentada && tEnvioCaida != 0) procesarFoto();
  if (gestionarEnvioFoto()) {
    if (!mostrandoFoto) dibujarCaida(); else redibujarCaida = true;
  }
  // la foto se ve unos segundos y vuelve la pantalla de caída
  if (mostrandoFoto && millis() - tFotoMostrada >= MOSTRAR_FOTO_MS) {
    mostrandoFoto = false;
    redibujarCaida = false;
    dibujarCaida();
  }
#endif

  // ---- Pantalla táctil ----
  auto toque = M5.Touch.getDetail();
  if (mostrandoFoto) {
    if (toque.wasPressed()) {                   // cualquier toque cierra la foto
      mostrandoFoto = false;
      redibujarCaida = false;
      ignorarToque = true;
      dibujarCaida();
    }
  } else {
    if (toque.wasReleased() || !toque.isPressed()) ignorarToque = false;
    bool enBoton = toque.isPressed() && toque.y >= BOTON_Y && !ignorarToque;
    if (enBoton) {
      if (tPulsandoBoton == 0) tPulsandoBoton = millis();
      float progreso = (millis() - tPulsandoBoton) / (float)MANTENER_CANCELAR_MS;
      static unsigned long tDibujo = 0;
      if (millis() - tDibujo >= 80) { tDibujo = millis(); dibujarBotonEstoyBien(min(progreso, 1.0f)); }
      if (progreso >= 1.0f) { cancelarCaida(); return; }
    } else {
      if (tPulsandoBoton != 0) { tPulsandoBoton = 0; dibujarBotonEstoyBien(0); }   // soltado antes de tiempo
#if USAR_CAMARA
      if (toque.wasPressed() && toque.y < BOTON_Y && fotoHecha) mostrarFoto();
#endif
    }
  }

  if (recibidoCaidaOk()) {
    Serial.println("Caida atendida (boton B del M5Stack Basic o la app)");
    pasarALevantar("ATENDIDA POR UN CUIDADOR");
  }
}

// "ESTOY BIEN" en la pantalla: se quita el aviso en el Basic, en la Raspberry y en la app
void cancelarCaida() {
  Serial.println("Caida cancelada con el boton tactil ESTOY BIEN");
  atendidaPorEnviar = 3;                       // se manda 3 veces (300 ms entre copias)
  tAtendida = 0;
  enviarAtendidaPendiente();
  M5.Speaker.tone(2600, 120);
  pasarALevantar("AVISO CANCELADO");
}

void enviarAtendidaPendiente() {
  if (atendidaPorEnviar <= 0 || !udpListo) return;
  if (tAtendida != 0 && millis() - tAtendida < 300) return;
  tAtendida = millis();
  enviar("ATENDIDA;CORES3");
  enviarRaspi("ATENDIDA;CORES3");
  atendidaPorEnviar--;
}

void pasarALevantar(const char* mensaje) {
  modo = LEVANTAR;
  tModo = millis();
  tQuieto = 0;
  tPulsandoBoton = 0;
  mostrandoFoto = false;
  dibujarBase();
  dibujarDatos();
  M5.Display.setTextDatum(MC_DATUM);
  M5.Display.fillRoundRect(40, 40, 240, 30, 15, C_OK);
  texto(mensaje, 160, 55, &fonts::Font2, C_TEXTO, C_OK);
}

// Envío de la foto a la Raspberry con reintentos, sin bloquear el aviso.
// Sigue intentándolo aunque se haya quitado el aviso (la foto queda en el historial de la app).
bool gestionarEnvioFoto() {
#if USAR_CAMARA
  if (fotoHecha && !fotoEnviada && strlen(SERVIDOR_FOTOS) > 0 && intentosEnvio < INTENTOS_ENVIO
      && WiFi.status() == WL_CONNECTED && (tIntentoEnvio == 0 || millis() - tIntentoEnvio >= 2000)) {
    tIntentoEnvio = millis();
    intentosEnvio++;
    fotoEnviada = enviarFotoServidor();
    return true;
  }
#endif
  return false;
}

bool fotoPendiente() {
#if USAR_CAMARA
  return fotoHecha && !fotoEnviada && strlen(SERVIDOR_FOTOS) > 0 && intentosEnvio < INTENTOS_ENVIO;
#else
  return false;
#endif
}

void cicloLevantar() {
  vigilarWifi();
  medir();
  recibidoCaidaOk();                            // descarta confirmaciones repetidas
  enviarAtendidaPendiente();
  gestionarEnvioFoto();
  if (millis() - tEnvio >= 250) {
    tEnvio = millis();
    char msg[32];
    snprintf(msg, sizeof(msg), "INC;%.0f;%.0f", inclinacion, giro);
    enviar(msg);
  }
  if (inclinacion < ANGULO_DESPERTAR) {
    if (tQuieto == 0) tQuieto = millis();
    else if (millis() - tQuieto >= 2000 && atendidaPorEnviar <= 0 && !fotoPendiente()) { dormir(); return; }
  } else {
    tQuieto = 0;
  }
  refrescarDatos();
}

// ---------------------------------------------------------------------------
void setup() {
  auto cfg = M5.config();
  M5.begin(cfg);
  M5.Speaker.setVolume(140);

  C_FONDO      = hex565(0x040E32);   // azul noche
  C_SUPERFICIE = hex565(0x0C1840);   // azul tinta
  C_TEXTO      = hex565(0xFAFAF8);   // blanco roto
  C_SECUNDARIO = hex565(0xA9A9A9);   // gris acero
  C_CIELO      = hex565(0x7AB0EE);   // azul cielo
  C_OK         = hex565(0x2E9E6B);   // todo bien
  C_AVISO      = hex565(0xE8A33D);   // aviso
  C_SOS        = hex565(0xD64535);   // caída / SOS

  Serial.begin(115200);
  Serial.println("\nAndaTech · M5Stack CoreS3 · sensor de caida + foto + boton ESTOY BIEN");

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
  dibujarBase();
  delay(500);
  calibrar();
  despertar(ARRANQUE_MS, "arranque");   // 10 s despierto para comprobar que todo va; luego reposo
}

void loop() {
  M5.update();
  switch (modo) {
    case REPOSO:   cicloReposo();   break;
    case LATIDO:   cicloLatido();   break;
    case ACTIVO:   cicloActivo();   break;
    case CAIDA:    cicloCaida();    break;
    case LEVANTAR: cicloLevantar(); break;
  }
}
