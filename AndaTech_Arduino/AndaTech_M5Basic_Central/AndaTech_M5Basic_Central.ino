/*
 * AndaTech · M5STACK BASIC = CENTRAL DEL ANDADOR   (programado por TAREAS de FreeRTOS)
 * -------------------------------------------------------------------------------------
 * Crea la red WiFi "AndaTech-M5" (192.168.4.1), recibe por UDP los datos de las placas,
 * los muestra con pantalla, sonido y botones, y se los reenvía a la Raspberry Pi (nube + app).
 *
 *  TAREAS (cada una hace UNA cosa; se comunican con colas, notificaciones y un mutex)
 *    tareaRed       núcleo 0 · dueña del UDP: recibe y procesa los mensajes, envía lo que
 *                   las demás tareas dejan en la cola colaEnvio
 *    tareaBotones   núcleo 1 · lee los botones A, B y C cada 20 ms
 *    tareaPantalla  núcleo 1 · ÚNICA que dibuja; se despierta con notificaciones (bits)
 *    tareaSonido    núcleo 1 · ÚNICA que usa el altavoz: alarmas, obstáculos, "hacer sonar"
 *    mutexEstado    protege la estructura "est" con todos los datos compartidos
 *
 *  Recibe (UDP, puerto 4210)
 *    ESP32 nº 1 LDR + HC-SR04   -> "NOCHE;<noche>;<luz %>;<mov>;<luz auto>" cada 2 s y al cambiar
 *    ESP32 nº 2 proximidad      -> "DIST;<cm>" cada 200 ms · "SOS" · "AMB;<temp>;<hum>" · "AMB;ERR"
 *    ESP32 nº 3 luces           -> "LUZ;1" / "LUZ;0"  al cambiar y cada 2 s
 *    M5Stack CoreS3             -> "INC;<grados>;<giro>" · "GIRO;REPOSO;<bateria>"
 *                                  "CAIDA;<pico g>;<fuerza N>;<grados>" cada 1 s hasta atenderla
 *                                  "ATENDIDA;CORES3"  (botón táctil "ESTOY BIEN")
 *  Envía (UDP, puerto 4211)
 *    -> ESP32 nº 2   "UMBRAL;<cm>"
 *    -> ESP32 nº 3   "LUZ;1" / "LUZ;0"   (botón A, luz automática de noche y órdenes de la app)
 *    -> CoreS3       "CAIDA_OK"          (botón B o caída atendida desde la app)
 *                    "PULSERA_CAIDA;<g>" (caída de la persona detectada por la pulsera)
 *  Raspberry Pi (pasarela a Firebase y a la app, IP 192.168.4.200)
 *    <- "PASARELA;1/0" cada 3 s (así aprende su IP) · "APP_LUZ;1/0" · "APP_SONAR"
 *       "APP_RECORDATORIO;<texto>" · "APP_ATENDIDA"
 *       "PULSERA_CAIDA;<g>"  la pulsera Blautic (Bluetooth, la lee la Raspberry) ha detectado una
 *                            caída de la persona: alarma como la del andador y se atiende igual
 *    -> le reenvía TODO lo que llega de las placas · "ATENDIDA" al confirmar con el botón B
 *
 *  LUZ AUTOMÁTICA: cuando el ESP32 nº 1 cambia su "luz auto" (de noche + movimiento), el Basic
 *  enciende o apaga el ESP32 de luces. Una orden manual (botón A o app) manda hasta el
 *  siguiente cambio automático.
 *
 *  Botones:  A -> luz  ·  B -> silencio / confirmar alarma / cerrar recordatorio
 *            C -> distancia de aviso de obstáculos: 30 -> 50 -> 80 -> 120 cm
 *
 *  Placa en Arduino IDE: "M5Stack-Core-ESP32"   ·   Librería: "M5Stack" (de M5Stack)
 *  Las fuentes de la pantalla no tienen tildes: los textos van sin acento.
 */

#include <M5Stack.h>
#include <WiFi.h>
#include <WiFiUdp.h>

// ---------- Red ----------
const char* AP_SSID = "AndaTech-M5";
const char* AP_PASS = "andatech2026";       // mínimo 8 caracteres
const uint16_t PUERTO_M5 = 4210;
const uint16_t PUERTO_NODOS = 4211;
const uint16_t PUERTO_RASPI = 4210;
const float UMBRALES[] = {30, 50, 80, 120};

// ---------- Paleta AndaTech (tema azul de la app) ----------
uint16_t C_FONDO, C_SUPERFICIE, C_TEXTO, C_SECUNDARIO, C_CIELO, C_OK, C_AVISO, C_SOS;

// ---------- Datos compartidos entre tareas (protegidos por mutexEstado) ----------
struct Estado {
  uint32_t ipObstaculos = 0, ipLuz = 0, ipGiro = 0, ipRaspi = 0;   // 0 = aún no se conoce
  unsigned long tObstaculos = 0, tAmbiente = 0, tLuz = 0, tGiro = 0, tLatidoGiro = 0, tNoche = 0, tRaspi = 0;
  bool nubeOk = false;
  float distancia = -1;
  int iUmbral = 1;
  float umbralCm = 50;
  float temperatura = NAN, humedad = NAN;
  bool luzEncendida = false, esDeNoche = false;
  int luzAmbiente = -1;          // % de luz del LDR
  int luzAutoAnterior = -1;      // último "luz auto" del ESP32 nº 1 (-1 = aún no se sabe)
  int luzPendiente = -1;         // orden de luz a la espera de que aparezca el ESP32 de luces
  float inclinacion = -1, giro = 0;
  int bateriaGiro = -1;
  float caidaPico = 0, caidaFuerza = 0, caidaInclinacion = 0;
  bool sosActivo = false, caidaActiva = false, silencio = false;
  bool caidaPulsera = false;     // la caída la ha detectado la pulsera (no el andador)
  unsigned long tCaidaConfirmada = 0, tSosAtendido = 0;
  unsigned long sonarHasta = 0;  // "hacer sonar" desde la app
  String textoRecordatorio;
  unsigned long recordatorioHasta = 0;
};
Estado est;
SemaphoreHandle_t mutexEstado;
#define BLOQUEAR() xSemaphoreTake(mutexEstado, portMAX_DELAY)
#define LIBERAR()  xSemaphoreGive(mutexEstado)

// ---------- Colas y tareas ----------
struct Envio { uint32_t ip; uint16_t puerto; char texto[128]; };
struct Pitido { uint16_t frecuencia; uint16_t ms; };        // frecuencia 0 = silenciar
QueueHandle_t colaEnvio, colaSonido;
TaskHandle_t hRed, hBotones, hPantalla, hSonido;

// Bits de notificación para la tarea de pantalla
const uint32_t PANT_TODO = 1 << 0, PANT_CABECERA = 1 << 1, PANT_DISTANCIA = 1 << 2,
               PANT_CASILLAS = 1 << 3, PANT_PIE = 1 << 4, PANT_ALARMA = 1 << 5;

WiFiUDP udp;     // solo lo usa tareaRed

// ---------------------------------------------------------------------------
// Utilidades
// ---------------------------------------------------------------------------
uint16_t hex565(uint32_t rgb) {
  return M5.Lcd.color565((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
}

bool vivo(unsigned long t, unsigned long ms) { return t != 0 && millis() - t < ms; }

const char* gravedad(float g) {      // mismos umbrales que el CoreS3
  if (g >= 4.0f) return "FUERTE";
  if (g >= 2.0f) return "MODERADA";
  return "LEVE";
}

// Las fuentes del M5Stack no tienen tildes: "Tómate la medicación" -> "Tomate la medicacion"
String sinTildes(const char* s) {
  String r;
  for (size_t i = 0; s[i]; i++) {
    uint8_t c = (uint8_t)s[i];
    if (c < 0x80) { if (c >= 0x20) r += (char)c; continue; }
    if (c == 0xC3 && s[i + 1]) {
      uint8_t d = (uint8_t)s[++i];
      const char* de = "\xA1\xA9\xAD\xB3\xBA\xB1\xBC\x81\x89\x8D\x93\x9A\x91\x9C\xA0\xA8\xAC\xB2\xB9";
      const char* a  = "aeiounuAEIOUNUaeiou";
      const char* p = strchr(de, (char)d);
      if (p) r += a[p - de];
    } else if (c >= 0xC0) {
      while (((uint8_t)s[i + 1] & 0xC0) == 0x80) i++;   // otro carácter: se salta
    }
  }
  return r;
}

// Cualquier tarea deja aquí lo que hay que enviar; tareaRed lo manda
void encolar(uint32_t ip, uint16_t puerto, const char* texto) {
  if (ip == 0) return;
  Envio e;
  e.ip = ip;
  e.puerto = puerto;
  strlcpy(e.texto, texto, sizeof(e.texto));
  xQueueSend(colaEnvio, &e, 0);                // si la cola está llena se descarta (no bloquea)
}

void pitar(uint16_t frecuencia, uint16_t ms) {
  Pitido p = {frecuencia, ms};
  xQueueSend(colaSonido, &p, 0);
}

void pedirPantalla(uint32_t bits) { xTaskNotify(hPantalla, bits, eSetBits); }

// ---------------------------------------------------------------------------
// Acciones (se llaman CON el mutex cogido)
// ---------------------------------------------------------------------------
// Enciende o apaga el ESP32 de luces (si aún no se ha conectado, se queda pendiente)
void pedirLuzBloqueado(bool encender) {
  if (est.ipLuz != 0 && vivo(est.tLuz, 6000)) {
    encolar(est.ipLuz, PUERTO_NODOS, encender ? "LUZ;1" : "LUZ;0");
    est.luzPendiente = -1;
  } else {
    est.luzPendiente = encender ? 1 : 0;
  }
}

void quitarAlarmasBloqueado(bool avisarRaspi) {
  if (est.caidaActiva) {
    encolar(est.ipGiro, PUERTO_NODOS, "CAIDA_OK");
    est.tCaidaConfirmada = millis();
  }
  if (est.sosActivo) est.tSosAtendido = millis();
  est.sosActivo = false;
  est.caidaActiva = false;
  est.caidaPulsera = false;
  if (avisarRaspi && vivo(est.tRaspi, 10000)) encolar(est.ipRaspi, PUERTO_RASPI, "ATENDIDA");
  pitar(0, 0);                                  // silencio
  pedirPantalla(PANT_TODO);
}

// ---------------------------------------------------------------------------
// TAREA DE RED: recibe y procesa los mensajes UDP y envía la cola
// ---------------------------------------------------------------------------
void procesarMensaje(const char* buf, uint32_t ip) {
  BLOQUEAR();
  bool enAlarma = est.sosActivo || est.caidaActiva;
  uint32_t pantalla = 0;

  // ---- Mensajes de la Raspberry Pi (no se reenvían) ----
  if (strncmp(buf, "PASARELA;", 9) == 0) {
    bool antes = vivo(est.tRaspi, 10000) && est.nubeOk;
    est.ipRaspi = ip;
    est.tRaspi = millis();
    est.nubeOk = buf[9] == '1';
    if (antes != est.nubeOk) pantalla |= PANT_CABECERA;
  } else if (strncmp(buf, "APP_LUZ;", 8) == 0) {
    pedirLuzBloqueado(buf[8] == '1');
  } else if (strcmp(buf, "APP_SONAR") == 0) {
    est.sonarHasta = millis() + 5000;
    Serial.println("La app hace sonar el andador");
  } else if (strncmp(buf, "APP_RECORDATORIO", 16) == 0) {
    est.textoRecordatorio = sinTildes(buf[16] == ';' ? buf + 17 : "Mensaje de tu cuidador");
    if (est.textoRecordatorio.length() == 0) est.textoRecordatorio = "Mensaje de tu cuidador";
    est.recordatorioHasta = millis() + 60000;
    pitar(1600, 150);
    pantalla |= PANT_TODO;
  } else if (strcmp(buf, "APP_ATENDIDA") == 0) {
    if (enAlarma) quitarAlarmasBloqueado(false);
    else encolar(est.ipGiro, PUERTO_NODOS, "CAIDA_OK");
  } else if (strncmp(buf, "PULSERA_CAIDA", 13) == 0) {                      // caída de la persona (pulsera)
    float g = 0;
    sscanf(buf, "PULSERA_CAIDA;%f", &g);
    if (!est.caidaActiva && !vivo(est.tCaidaConfirmada, 10000)) {      // la Raspberry lo repite 5 veces
      est.caidaActiva = true;
      est.caidaPulsera = true;
      est.caidaPico = g; est.caidaFuerza = 0; est.caidaInclinacion = 0;
      pantalla |= PANT_TODO;
      Serial.printf("Caida de la persona detectada por la pulsera (%.1f g)\n", g);
    }
    if (est.caidaActiva && est.caidaPulsera) encolar(est.ipGiro, PUERTO_NODOS, buf);   // y al CoreS3
  } else {
    // ---- Mensajes de las placas: también a la Raspberry ----
    if (vivo(est.tRaspi, 10000)) encolar(est.ipRaspi, PUERTO_RASPI, buf);

    if (strncmp(buf, "DIST;", 5) == 0 || strcmp(buf, "SOS") == 0) {        // ESP32 nº 2
      if (est.ipObstaculos != ip) {
        est.ipObstaculos = ip;
        char msg[24];
        snprintf(msg, sizeof(msg), "UMBRAL;%.0f", est.umbralCm);
        encolar(ip, PUERTO_NODOS, msg);
      }
      est.tObstaculos = millis();
      if (buf[0] == 'D') {
        est.distancia = atof(buf + 5);
        pantalla |= PANT_DISTANCIA;
      } else if (!est.sosActivo && !vivo(est.tSosAtendido, 3000)) {
        est.sosActivo = true;
        pantalla |= PANT_TODO;
      }
    } else if (strncmp(buf, "AMB;", 4) == 0) {                              // ESP32 nº 2
      est.tAmbiente = millis();
      float t, h;
      if (sscanf(buf + 4, "%f;%f", &t, &h) == 2) { est.temperatura = t; est.humedad = h; }
      else { est.temperatura = NAN; est.humedad = NAN; }
      pantalla |= PANT_CASILLAS;
    } else if (strncmp(buf, "NOCHE;", 6) == 0) {                            // ESP32 nº 1
      int noche = 0, pct = 0, mov = 0, autoLuz = 0;
      if (sscanf(buf + 6, "%d;%d;%d;%d", &noche, &pct, &mov, &autoLuz) >= 4) {
        est.tNoche = millis();
        est.esDeNoche = noche == 1;
        est.luzAmbiente = pct;
        if (autoLuz != est.luzAutoAnterior) {      // solo actúa cuando cambia la decisión
          est.luzAutoAnterior = autoLuz;
          pedirLuzBloqueado(autoLuz == 1);
          Serial.printf("Luz automatica: %s (noche %d, luz %d %%, movimiento %d)\n",
                        autoLuz ? "ENCENDER" : "APAGAR", noche, pct, mov);
        }
        pantalla |= PANT_CASILLAS;
      }
    } else if (strncmp(buf, "LUZ;", 4) == 0) {                              // ESP32 nº 3
      est.ipLuz = ip;
      est.tLuz = millis();
      if (est.luzPendiente >= 0) pedirLuzBloqueado(est.luzPendiente == 1);
      bool antes = est.luzEncendida;
      est.luzEncendida = buf[4] == '1';
      if (antes != est.luzEncendida) pantalla |= PANT_PIE | PANT_CASILLAS;
    } else if (strncmp(buf, "GIRO;REPOSO", 11) == 0) {                      // CoreS3 dormido
      est.ipGiro = ip;
      est.tLatidoGiro = millis();
      est.tGiro = 0;
      sscanf(buf, "GIRO;REPOSO;%d", &est.bateriaGiro);
      pantalla |= PANT_CASILLAS;
    } else if (strncmp(buf, "INC;", 4) == 0) {                              // CoreS3 despierto
      est.ipGiro = ip;
      est.tGiro = millis();
      est.tLatidoGiro = millis();
      float a, g;
      if (sscanf(buf + 4, "%f;%f", &a, &g) == 2) { est.inclinacion = a; est.giro = g; }
    } else if (strncmp(buf, "CAIDA", 5) == 0) {                             // CoreS3: caída
      est.ipGiro = ip;
      est.tLatidoGiro = millis();
      float p, f, a;
      if (sscanf(buf, "CAIDA;%f;%f;%f", &p, &f, &a) == 3) {
        bool cambia = fabsf(p - est.caidaPico) > 0.05f;
        est.caidaPico = p; est.caidaFuerza = f; est.caidaInclinacion = a;
        if (est.caidaPulsera) { est.caidaPulsera = false; cambia = true; }   // el andador también ha caído
        if (cambia && est.caidaActiva) pantalla |= PANT_ALARMA;
      }
      if (vivo(est.tCaidaConfirmada, 3000)) {
        encolar(ip, PUERTO_NODOS, "CAIDA_OK");   // ya atendida: se lo recordamos al CoreS3
      } else if (!est.caidaActiva) {
        est.caidaActiva = true;
        pantalla |= PANT_TODO;
      }
    } else if (strncmp(buf, "ATENDIDA", 8) == 0) {                          // "ESTOY BIEN" en el CoreS3
      if (est.caidaActiva) {
        est.tCaidaConfirmada = millis();
        est.caidaActiva = false;
        est.caidaPulsera = false;
        Serial.println("Caida cancelada desde la pantalla del CoreS3");
        if (!est.sosActivo) pitar(0, 0);
        pantalla |= PANT_TODO;
      }
    }
  }
  LIBERAR();
  if (pantalla) pedirPantalla(pantalla);
}

void tareaRed(void*) {
  char buf[128];
  for (;;) {
    // 1) todo lo recibido
    int tam = udp.parsePacket();
    while (tam > 0) {
      int n = udp.read(buf, sizeof(buf) - 1);
      if (n > 0) {
        buf[n] = '\0';
        procesarMensaje(buf, (uint32_t)udp.remoteIP());
      }
      tam = udp.parsePacket();
    }
    // 2) lo que las tareas han dejado en la cola (espera como mucho 5 ms)
    Envio e;
    while (xQueueReceive(colaEnvio, &e, pdMS_TO_TICKS(5)) == pdTRUE) {
      udp.beginPacket(IPAddress(e.ip), e.puerto);
      udp.print(e.texto);
      udp.endPacket();
    }
  }
}

// ---------------------------------------------------------------------------
// TAREA DE BOTONES
// ---------------------------------------------------------------------------
void tareaBotones(void*) {
  for (;;) {
    M5.BtnA.read();
    M5.BtnB.read();
    M5.BtnC.read();
    BLOQUEAR();
    bool enAlarma = est.sosActivo || est.caidaActiva;
    bool enRecordatorio = !enAlarma && millis() < est.recordatorioHasta;
    if (M5.BtnA.wasPressed() && !enAlarma) {
      if (est.ipLuz != 0 && vivo(est.tLuz, 6000)) encolar(est.ipLuz, PUERTO_NODOS, est.luzEncendida ? "LUZ;0" : "LUZ;1");
      else pitar(400, 150);                      // el ESP32 de luces no está conectado
    }
    if (M5.BtnB.wasPressed()) {
      if (enAlarma) {
        quitarAlarmasBloqueado(true);
      } else if (enRecordatorio) {
        est.recordatorioHasta = 0;
        pedirPantalla(PANT_TODO);
      } else {
        est.silencio = !est.silencio;
        if (est.silencio) pitar(0, 0);
        pedirPantalla(PANT_PIE);
      }
    }
    if (M5.BtnC.wasPressed() && !enAlarma && !enRecordatorio) {
      est.iUmbral = (est.iUmbral + 1) % 4;
      est.umbralCm = UMBRALES[est.iUmbral];
      char msg[24];
      snprintf(msg, sizeof(msg), "UMBRAL;%.0f", est.umbralCm);
      encolar(est.ipObstaculos, PUERTO_NODOS, msg);
      pedirPantalla(PANT_DISTANCIA | PANT_PIE);
    }
    LIBERAR();
    vTaskDelay(pdMS_TO_TICKS(20));
  }
}

// ---------------------------------------------------------------------------
// TAREA DE PANTALLA (la única que dibuja)
// ---------------------------------------------------------------------------
uint16_t colorDistancia(const Estado& s) {
  if (s.distancia <= 0) return C_SECUNDARIO;
  if (s.distancia < s.umbralCm) return C_SOS;
  if (s.distancia < s.umbralCm * 2) return C_AVISO;
  return C_OK;
}

const char* textoDistancia(const Estado& s) {
  if (!vivo(s.tObstaculos, 3000)) return "SENSOR SIN CONEXION";
  if (s.distancia <= 0) return "SIN LECTURA";
  if (s.distancia < s.umbralCm) return "OBSTACULO";
  if (s.distancia < s.umbralCm * 2) return "PRECAUCION";
  return "CAMINO LIBRE";
}

void dibujarCabecera(const Estado& s) {
  M5.Lcd.fillRect(0, 0, 320, 30, C_SUPERFICIE);
  M5.Lcd.setTextDatum(ML_DATUM);
  M5.Lcd.setTextColor(C_TEXTO, C_SUPERFICIE);
  M5.Lcd.drawString("ANDATECH", 10, 15, 4);
  M5.Lcd.setTextColor(C_SECUNDARIO, C_SUPERFICIE);
  int placas = WiFi.softAPgetStationNum();
  String nube = !vivo(s.tRaspi, 10000) ? "SIN NUBE" : (s.nubeOk ? "NUBE OK" : "NUBE ERR");
  // Estado alineado a la derecha (antes del punto de color). Si no cabe entero sin pisar
  // "ANDATECH", se usa la versión corta.
  String estado = String(placas) + " conect. | " + nube;
  int limite = 10 + M5.Lcd.textWidth("ANDATECH", 4) + 10;
  if (292 - M5.Lcd.textWidth(estado, 2) < limite) estado = String(placas) + " | " + nube;
  M5.Lcd.setTextDatum(MR_DATUM);
  M5.Lcd.drawString(estado, 292, 16, 2);
  // el CoreS3 duerme casi siempre: con los 3 ESP32 conectados ya está todo bien
  M5.Lcd.fillCircle(304, 15, 6, placas >= 3 ? C_OK : (placas > 0 ? C_AVISO : C_SOS));
}

void dibujarDistancia(const Estado& s) {
  M5.Lcd.fillRect(0, 32, 320, 112, C_FONDO);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_TEXTO, C_FONDO);
  bool hay = s.distancia > 0 && vivo(s.tObstaculos, 3000);
  if (hay) {
    M5.Lcd.drawString(String(s.distancia, 0), 140, 70, 7);
    M5.Lcd.setTextColor(C_SECUNDARIO, C_FONDO);
    M5.Lcd.drawString("cm", 250, 82, 4);
  } else {
    M5.Lcd.drawString("---", 160, 70, 7);
  }
  M5.Lcd.setTextColor(colorDistancia(s), C_FONDO);
  M5.Lcd.drawString(textoDistancia(s), 160, 116, 4);
  M5.Lcd.fillRoundRect(20, 132, 280, 8, 4, C_SUPERFICIE);       // barra de proximidad
  if (hay) {
    float cerca = 1.0f - min(s.distancia, 200.0f) / 200.0f;
    M5.Lcd.fillRoundRect(20, 132, max(8, (int)(280 * cerca)), 8, 4, colorDistancia(s));
  }
}

void dibujarCasilla(int x, const char* titulo, const String& valor, uint16_t color) {
  const int y = 148, w = 74, h = 60;
  M5.Lcd.fillRoundRect(x, y, w, h, 8, C_SUPERFICIE);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_SECUNDARIO, C_SUPERFICIE);
  M5.Lcd.drawString(titulo, x + w / 2, y + 14, 2);
  M5.Lcd.setTextColor(color, C_SUPERFICIE);
  M5.Lcd.drawString(valor, x + w / 2, y + 40, 4);
}

void dibujarCasillas(const Estado& s) {
  bool amb = vivo(s.tAmbiente, 15000) && !isnan(s.temperatura);
  dibujarCasilla(4, "TEMP C", amb ? String(s.temperatura, 1) : String("--"), C_TEXTO);
  dibujarCasilla(83, "HUMEDAD", amb ? String(s.humedad, 0) + "%" : String("--"), C_TEXTO);
  // Luz: el título dice si es de noche o de día (LDR del ESP32 nº 1)
  const char* titulo = vivo(s.tNoche, 10000) ? (s.esDeNoche ? "NOCHE" : "DIA") : "LUZ";
  if (vivo(s.tLuz, 6000)) dibujarCasilla(162, titulo, s.luzEncendida ? "ON" : "OFF", s.luzEncendida ? C_CIELO : C_SECUNDARIO);
  else dibujarCasilla(162, titulo, "--", C_SECUNDARIO);
  if (vivo(s.tGiro, 2000) && s.inclinacion >= 0) {
    uint16_t c = s.inclinacion > 55 ? C_SOS : (s.inclinacion > 25 ? C_AVISO : C_OK);
    dibujarCasilla(241, "INCLIN.", String(s.inclinacion, 0), c);
  } else if (vivo(s.tLatidoGiro, 150000)) {
    dibujarCasilla(241, "CAIDA", "OK", C_OK);
  } else {
    dibujarCasilla(241, "CAIDA", "--", C_SECUNDARIO);
  }
}

void dibujarPie(const Estado& s) {
  M5.Lcd.fillRect(0, 214, 320, 26, C_FONDO);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_CIELO, C_FONDO);
  M5.Lcd.drawString(s.luzEncendida ? "APAGAR LUZ" : "ENCENDER LUZ", 68, 228, 2);
  M5.Lcd.setTextColor(s.silencio ? C_AVISO : C_SECUNDARIO, C_FONDO);
  M5.Lcd.drawString(s.silencio ? "SONIDO" : "SILENCIO", 160, 228, 2);
  M5.Lcd.setTextColor(C_SECUNDARIO, C_FONDO);
  M5.Lcd.drawString("AVISO " + String(s.umbralCm, 0), 252, 228, 2);
}

void dibujarAlarma(const Estado& s) {
  M5.Lcd.fillScreen(C_SOS);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_TEXTO, C_SOS);
  if (s.caidaActiva && s.caidaPulsera) {                 // caída de la persona (pulsera Blautic)
    M5.Lcd.drawString(s.sosActivo ? "CAIDA PULSERA + SOS" : "CAIDA (PULSERA)", 160, 40, 4);
    M5.Lcd.drawString("Gravedad: " + String(gravedad(s.caidaPico)), 160, 80, 4);
    M5.Lcd.drawString("Impacto: " + String(s.caidaPico, 1) + " g", 160, 115, 4);
    M5.Lcd.drawString("La pulsera ha detectado", 160, 150, 2);
    M5.Lcd.drawString("un golpe y la persona quieta", 160, 170, 2);
  } else if (s.caidaActiva) {
    M5.Lcd.drawString(s.sosActivo ? "CAIDA + SOS" : "CAIDA", 160, 40, 4);
    M5.Lcd.drawString("Gravedad: " + String(gravedad(s.caidaPico)), 160, 80, 4);
    M5.Lcd.drawString("Impacto: " + String(s.caidaPico, 1) + " g", 160, 115, 4);
    M5.Lcd.drawString("Fuerza aprox: " + String(s.caidaFuerza, 0) + " N", 160, 148, 4);
    M5.Lcd.drawString("Inclinacion: " + String(s.caidaInclinacion, 0) + " grados", 160, 176, 2);
  } else {
    M5.Lcd.drawString("SOS", 160, 70, 4);
    M5.Lcd.drawString("Boton de ayuda", 160, 110, 4);
    M5.Lcd.drawString("pulsado en el andador", 160, 140, 4);
  }
  M5.Lcd.fillRoundRect(100, 196, 120, 32, 16, C_TEXTO);
  M5.Lcd.setTextColor(C_SOS, C_TEXTO);
  M5.Lcd.drawString("OK (B)", 160, 212, 2);
}

void dibujarRecordatorio(const Estado& s) {
  M5.Lcd.fillScreen(C_SUPERFICIE);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_CIELO, C_SUPERFICIE);
  M5.Lcd.drawString("RECORDATORIO", 160, 30, 4);
  M5.Lcd.setTextColor(C_TEXTO, C_SUPERFICIE);
  String resto = s.textoRecordatorio;          // líneas de unos 20 caracteres cortando por espacios
  int y = 80;
  for (int linea = 0; linea < 4 && resto.length() > 0; linea++) {
    int corte = resto.length();
    if (corte > 20) {
      corte = resto.lastIndexOf(' ', 20);
      if (corte <= 0) corte = 20;
    }
    M5.Lcd.drawString(resto.substring(0, corte), 160, y, 4);
    resto = resto.substring(corte);
    resto.trim();
    y += 30;
  }
  M5.Lcd.fillRoundRect(100, 200, 120, 30, 15, C_CIELO);
  M5.Lcd.setTextColor(C_FONDO, C_CIELO);
  M5.Lcd.drawString("VALE (B)", 160, 215, 2);
}

enum Vista { VISTA_NINGUNA, VISTA_NORMAL, VISTA_ALARMA, VISTA_RECORDATORIO };

void tareaPantalla(void*) {
  Vista vistaAntes = VISTA_NINGUNA;
  int placasAntes = -1;
  bool obstaculosAntes = false;
  for (;;) {
    uint32_t bits = 0;
    // se despierta cuando otra tarea lo pide, o cada 500 ms para refrescar las casillas
    if (xTaskNotifyWait(0, 0xFFFFFFFF, &bits, pdMS_TO_TICKS(500)) == pdFALSE) bits = PANT_CASILLAS;

    BLOQUEAR();
    Estado s = est;                              // copia: se dibuja sin bloquear a las demás tareas
    LIBERAR();

    Vista vista = (s.sosActivo || s.caidaActiva) ? VISTA_ALARMA
                : (millis() < s.recordatorioHasta ? VISTA_RECORDATORIO : VISTA_NORMAL);
    if (vista != vistaAntes || (bits & PANT_TODO)) {
      vistaAntes = vista;
      if (vista == VISTA_ALARMA) dibujarAlarma(s);
      else if (vista == VISTA_RECORDATORIO) dibujarRecordatorio(s);
      else {
        M5.Lcd.fillScreen(C_FONDO);
        dibujarCabecera(s); dibujarDistancia(s); dibujarCasillas(s); dibujarPie(s);
      }
      continue;
    }
    if (vista == VISTA_ALARMA && (bits & PANT_ALARMA)) { dibujarAlarma(s); continue; }
    if (vista != VISTA_NORMAL) continue;

    int placas = WiFi.softAPgetStationNum();
    if (placas != placasAntes) { placasAntes = placas; bits |= PANT_CABECERA; }
    bool v = vivo(s.tObstaculos, 3000);
    if (v != obstaculosAntes) { obstaculosAntes = v; bits |= PANT_DISTANCIA; }
    if (bits & PANT_CABECERA) dibujarCabecera(s);
    if (bits & PANT_DISTANCIA) dibujarDistancia(s);
    if (bits & PANT_CASILLAS) dibujarCasillas(s);
    if (bits & PANT_PIE) dibujarPie(s);
  }
}

// ---------------------------------------------------------------------------
// TAREA DE SONIDO (la única que usa el altavoz)
// ---------------------------------------------------------------------------
void tareaSonido(void*) {
  unsigned long tPitido = 0;
  bool tonoAlto = false, volumenAlto = false;
  for (;;) {
    M5.Speaker.update();                         // corta el tono cuando acaba su duración
    Pitido p;
    while (xQueueReceive(colaSonido, &p, 0) == pdTRUE) {
      if (p.frecuencia == 0) M5.Speaker.mute();
      else M5.Speaker.tone(p.frecuencia, p.ms);
    }

    BLOQUEAR();
    bool alarma = est.sosActivo || est.caidaActiva;
    bool sonar = millis() < est.sonarHasta;
    bool silencio = est.silencio;
    bool obstaculo = vivo(est.tObstaculos, 3000) && est.distancia > 0 && est.distancia < est.umbralCm;
    float distancia = est.distancia, umbral = est.umbralCm;
    LIBERAR();

    unsigned long ahora = millis();
    if (sonar) {                                 // "hacer sonar" desde la app: fuerte, aunque haya silencio
      if (!volumenAlto) { M5.Speaker.setVolume(8); volumenAlto = true; }
      if (ahora - tPitido >= 220) { tPitido = ahora; tonoAlto = !tonoAlto; M5.Speaker.tone(tonoAlto ? 2600 : 2000, 180); }
    } else {
      if (volumenAlto) { volumenAlto = false; M5.Speaker.mute(); M5.Speaker.setVolume(3); }
      if (alarma) {
        if (ahora - tPitido >= 300) { tPitido = ahora; tonoAlto = !tonoAlto; M5.Speaker.tone(tonoAlto ? 1800 : 1200, 280); }
      } else if (obstaculo && !silencio) {
        unsigned long intervalo = 80 + (unsigned long)(520.0f * distancia / umbral);   // 600 ms -> 80 ms
        if (ahora - tPitido >= intervalo) { tPitido = ahora; M5.Speaker.tone(distancia < umbral / 2 ? 2000 : 1500, 60); }
      }
    }
    vTaskDelay(pdMS_TO_TICKS(20));
  }
}

// ---------------------------------------------------------------------------
void setup() {
  M5.begin();
  M5.Power.begin();
  M5.Speaker.setVolume(3);
  Serial.begin(115200);

  C_FONDO      = hex565(0x040E32);   // azul noche
  C_SUPERFICIE = hex565(0x0C1840);   // azul tinta
  C_TEXTO      = hex565(0xFAFAF8);   // blanco roto
  C_SECUNDARIO = hex565(0xA9A9A9);   // gris acero
  C_CIELO      = hex565(0x7AB0EE);   // azul cielo
  C_OK         = hex565(0x2E9E6B);   // todo bien
  C_AVISO      = hex565(0xE8A33D);   // aviso
  C_SOS        = hex565(0xD64535);   // caída / SOS

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS, 1, 0, 8);   // canal 1, red visible, hasta 8 dispositivos
  udp.begin(PUERTO_M5);
  Serial.printf("Red %s creada. IP del M5Stack Basic: %s\n", AP_SSID, WiFi.softAPIP().toString().c_str());

  mutexEstado = xSemaphoreCreateMutex();
  colaEnvio = xQueueCreate(32, sizeof(Envio));
  colaSonido = xQueueCreate(8, sizeof(Pitido));

  //                       función        nombre      pila   parám prio  handle      núcleo
  xTaskCreatePinnedToCore(tareaPantalla, "pantalla", 6144, NULL, 2, &hPantalla, 1);
  xTaskCreatePinnedToCore(tareaRed,      "red",      4096, NULL, 3, &hRed,      0);
  xTaskCreatePinnedToCore(tareaBotones,  "botones",  3072, NULL, 2, &hBotones,  1);
  xTaskCreatePinnedToCore(tareaSonido,   "sonido",   3072, NULL, 1, &hSonido,   1);
  pitar(1500, 80);
  Serial.println("Tareas en marcha: red, botones, pantalla y sonido");
}

void loop() {
  vTaskDelete(NULL);    // todo el trabajo lo hacen las tareas
}
