/*
 * AndaTech · M5STACK BASIC = CENTRAL DEL ANDADOR
 * ----------------------------------------------
 * Crea la red WiFi "AndaTech-M5" (192.168.4.1), recibe por UDP los datos de las placas,
 * los muestra con pantalla, sonido y botones, y se los reenvía a la Raspberry Pi (nube + app).
 *
 *  Recibe (UDP, puerto 4210)
 *    ESP32 nº 1 luz+movimiento -> "NOCHE;<noche>;<luz %>;<mov>;<luz auto>" cada 2 s y al cambiar
 *    ESP32 nº 2 proximidad     -> "DIST;<cm>" cada 200 ms · "SOS" · "AMB;<temp>;<hum>" · "AMB;ERR"
 *    ESP32 nº 3 luces          -> "LUZ;1" / "LUZ;0"  al cambiar y cada 2 s
 *    M5Stack CoreS3            -> "INC;<grados>;<giro>" · "GIRO;REPOSO;<bateria>"
 *                                 "CAIDA;<pico g>;<fuerza N>;<grados>" cada 1 s hasta atenderla
 *                                 "ATENDIDA;CORES3"  la persona ha pulsado "ESTOY BIEN" en el CoreS3
 *  Envía (UDP, puerto 4211)
 *    -> ESP32 nº 2   "UMBRAL;<cm>"
 *    -> ESP32 nº 3   "LUZ;1" / "LUZ;0"   (botón A, luz automática de noche y órdenes de la app)
 *    -> CoreS3       "CAIDA_OK"          (botón B o caída atendida desde la app)
 *
 *  Raspberry Pi (pasarela a Firebase y a la app)
 *    <- "PASARELA;1" / "PASARELA;0"   cada 3 s: así aprende su IP (1 = llega a Firebase)
 *    <- "APP_LUZ;1" / "APP_LUZ;0"     la app enciende o apaga la luz
 *    <- "APP_SONAR"                   la app hace sonar el andador (para encontrarlo)
 *    <- "APP_RECORDATORIO;<texto>"    recordatorio escrito en la app (se ve en la pantalla)
 *    <- "APP_ATENDIDA"                un cuidador ha atendido la alarma desde la app
 *    -> le reenvía TODO lo que llega de las placas · "ATENDIDA" al confirmar con el botón B
 *
 *  LUZ AUTOMÁTICA: cuando el ESP32 nº 1 cambia su "luz auto" (de noche + movimiento), el
 *  Basic enciende o apaga el ESP32 de luces. Una orden manual (botón A o app) manda hasta el
 *  siguiente cambio automático.
 *
 *  Botones
 *    A -> encender / apagar la luz
 *    B -> silenciar los pitidos · confirmar una alarma (SOS o caída) · cerrar un recordatorio
 *    C -> distancia de aviso de obstáculos: 30 -> 50 -> 80 -> 120 cm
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

// ---------- Paleta AndaTech (tema azul de la app) ----------
uint16_t C_FONDO, C_SUPERFICIE, C_TEXTO, C_SECUNDARIO, C_CIELO, C_OK, C_AVISO, C_SOS;

// ---------- Placas ----------
WiFiUDP udp;
IPAddress ipObstaculos, ipLuz, ipGiro, ipRaspi;
bool hayObstaculos = false, hayLuz = false, hayGiro = false;
unsigned long tObstaculos = 0, tAmbiente = 0, tLuz = 0, tGiro = 0, tLatidoGiro = 0, tNoche = 0, tRaspi = 0;
bool nubeOk = false;

// ---------- Datos ----------
float distancia = -1;
const float UMBRALES[] = {30, 50, 80, 120};
int iUmbral = 1;
float umbralCm = 50;
float temperatura = NAN, humedad = NAN;
bool luzEncendida = false;
bool esDeNoche = false;
int luzAmbiente = -1;                 // % de luz del fotodiodo
int luzAutoAnterior = -1;             // último "luz auto" del ESP32 nº 1 (-1 = aún no se sabe)
int luzPendiente = -1;                // orden de luz a la espera de que aparezca el ESP32 de luces
float inclinacion = -1, giro = 0;
int bateriaGiro = -1;
float caidaPico = 0, caidaFuerza = 0, caidaInclinacion = 0;

// ---------- Alarmas, avisos y sonido ----------
bool sosActivo = false, caidaActiva = false;
bool alarmaDibujada = false;
bool silencio = false;
unsigned long tUltimoPitido = 0, tUltimaAlarma = 0, tRefresco = 0;
unsigned long tCaidaConfirmada = 0;   // tras atenderla se ignoran los "CAIDA" que aún vengan de camino
unsigned long tSosAtendido = 0;       // y los "SOS" repetidos
bool tonoAlto = false;
unsigned long sonarHasta = 0, tSonar = 0;
String textoRecordatorio = "";
unsigned long recordatorioHasta = 0;
bool recordatorioDibujado = false;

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

uint16_t colorDistancia() {
  if (distancia <= 0) return C_SECUNDARIO;
  if (distancia < umbralCm) return C_SOS;
  if (distancia < umbralCm * 2) return C_AVISO;
  return C_OK;
}

const char* textoDistancia() {
  if (!vivo(tObstaculos, 3000)) return "SENSOR SIN CONEXION";
  if (distancia <= 0) return "SIN LECTURA";
  if (distancia < umbralCm) return "OBSTACULO";
  if (distancia < umbralCm * 2) return "PRECAUCION";
  return "CAMINO LIBRE";
}

// ---------------------------------------------------------------------------
// Pantalla normal
// ---------------------------------------------------------------------------
void dibujarCabecera() {
  M5.Lcd.fillRect(0, 0, 320, 30, C_SUPERFICIE);
  M5.Lcd.setTextDatum(ML_DATUM);
  M5.Lcd.setTextColor(C_TEXTO, C_SUPERFICIE);
  M5.Lcd.drawString("ANDATECH", 10, 15, 4);
  M5.Lcd.setTextColor(C_SECUNDARIO, C_SUPERFICIE);
  int placas = WiFi.softAPgetStationNum();
  String nube = !vivo(tRaspi, 10000) ? "  |  SIN NUBE" : (nubeOk ? "  |  NUBE OK" : "  |  NUBE ERR");
  M5.Lcd.drawString(String(placas) + " conect." + nube, 132, 16, 2);
  // el CoreS3 duerme casi siempre: con los 3 ESP32 conectados ya está todo bien
  M5.Lcd.fillCircle(304, 15, 6, placas >= 3 ? C_OK : (placas > 0 ? C_AVISO : C_SOS));
}

void dibujarDistancia() {
  M5.Lcd.fillRect(0, 32, 320, 112, C_FONDO);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_TEXTO, C_FONDO);
  bool hay = distancia > 0 && vivo(tObstaculos, 3000);
  if (hay) {
    M5.Lcd.drawString(String(distancia, 0), 140, 70, 7);
    M5.Lcd.setTextColor(C_SECUNDARIO, C_FONDO);
    M5.Lcd.drawString("cm", 250, 82, 4);
  } else {
    M5.Lcd.drawString("---", 160, 70, 7);
  }
  M5.Lcd.setTextColor(colorDistancia(), C_FONDO);
  M5.Lcd.drawString(textoDistancia(), 160, 116, 4);
  M5.Lcd.fillRoundRect(20, 132, 280, 8, 4, C_SUPERFICIE);       // barra de proximidad
  if (hay) {
    float cerca = 1.0f - min(distancia, 200.0f) / 200.0f;
    M5.Lcd.fillRoundRect(20, 132, max(8, (int)(280 * cerca)), 8, 4, colorDistancia());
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

void dibujarCasillas() {
  bool amb = vivo(tAmbiente, 15000) && !isnan(temperatura);
  dibujarCasilla(4, "TEMP C", amb ? String(temperatura, 1) : String("--"), C_TEXTO);
  dibujarCasilla(83, "HUMEDAD", amb ? String(humedad, 0) + "%" : String("--"), C_TEXTO);

  // Luz: el título dice si es de noche o de día (fotodiodo del ESP32 nº 1)
  const char* titulo = vivo(tNoche, 10000) ? (esDeNoche ? "NOCHE" : "DIA") : "LUZ";
  if (vivo(tLuz, 6000)) dibujarCasilla(162, titulo, luzEncendida ? "ON" : "OFF", luzEncendida ? C_CIELO : C_SECUNDARIO);
  else dibujarCasilla(162, titulo, "--", C_SECUNDARIO);

  if (vivo(tGiro, 2000) && inclinacion >= 0) {
    uint16_t c = inclinacion > 55 ? C_SOS : (inclinacion > 25 ? C_AVISO : C_OK);
    dibujarCasilla(241, "INCLIN.", String(inclinacion, 0), c);
  } else if (vivo(tLatidoGiro, 150000)) {
    dibujarCasilla(241, "CAIDA", "OK", C_OK);
  } else {
    dibujarCasilla(241, "CAIDA", "--", C_SECUNDARIO);
  }
}

void dibujarPie() {
  M5.Lcd.fillRect(0, 214, 320, 26, C_FONDO);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_CIELO, C_FONDO);
  M5.Lcd.drawString(luzEncendida ? "APAGAR LUZ" : "ENCENDER LUZ", 68, 228, 2);
  M5.Lcd.setTextColor(silencio ? C_AVISO : C_SECUNDARIO, C_FONDO);
  M5.Lcd.drawString(silencio ? "SONIDO" : "SILENCIO", 160, 228, 2);
  M5.Lcd.setTextColor(C_SECUNDARIO, C_FONDO);
  M5.Lcd.drawString("AVISO " + String(umbralCm, 0), 252, 228, 2);
}

void dibujarPantallaNormal() {
  M5.Lcd.fillScreen(C_FONDO);
  dibujarCabecera();
  dibujarDistancia();
  dibujarCasillas();
  dibujarPie();
}

// ---------------------------------------------------------------------------
// Pantalla de alarma (SOS y/o caída) y de recordatorio
// ---------------------------------------------------------------------------
void dibujarAlarma() {
  M5.Lcd.fillScreen(C_SOS);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_TEXTO, C_SOS);
  if (caidaActiva) {
    M5.Lcd.drawString(sosActivo ? "CAIDA + SOS" : "CAIDA", 160, 40, 4);
    M5.Lcd.drawString("Gravedad: " + String(gravedad(caidaPico)), 160, 80, 4);
    M5.Lcd.drawString("Impacto: " + String(caidaPico, 1) + " g", 160, 115, 4);
    M5.Lcd.drawString("Fuerza aprox: " + String(caidaFuerza, 0) + " N", 160, 148, 4);
    M5.Lcd.drawString("Inclinacion: " + String(caidaInclinacion, 0) + " grados", 160, 176, 2);
  } else {
    M5.Lcd.drawString("SOS", 160, 70, 4);
    M5.Lcd.drawString("Boton de ayuda", 160, 110, 4);
    M5.Lcd.drawString("pulsado en el andador", 160, 140, 4);
  }
  M5.Lcd.fillRoundRect(100, 196, 120, 32, 16, C_TEXTO);
  M5.Lcd.setTextColor(C_SOS, C_TEXTO);
  M5.Lcd.drawString("OK (B)", 160, 212, 2);
}

void dibujarRecordatorio() {
  M5.Lcd.fillScreen(C_SUPERFICIE);
  M5.Lcd.setTextDatum(MC_DATUM);
  M5.Lcd.setTextColor(C_CIELO, C_SUPERFICIE);
  M5.Lcd.drawString("RECORDATORIO", 160, 30, 4);
  M5.Lcd.setTextColor(C_TEXTO, C_SUPERFICIE);
  // reparte el texto en líneas de unos 20 caracteres cortando por espacios
  String resto = textoRecordatorio;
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

// ---------------------------------------------------------------------------
// UDP
// ---------------------------------------------------------------------------
void enviarA(const IPAddress& ip, const char* msg) {
  udp.beginPacket(ip, PUERTO_NODOS);
  udp.print(msg);
  udp.endPacket();
}

void reenviarRaspi(const char* msg) {
  if (!vivo(tRaspi, 10000)) return;
  udp.beginPacket(ipRaspi, PUERTO_RASPI);
  udp.print(msg);
  udp.endPacket();
}

void enviarUmbral() {
  if (!hayObstaculos) return;
  char msg[24];
  snprintf(msg, sizeof(msg), "UMBRAL;%.0f", umbralCm);
  enviarA(ipObstaculos, msg);
}

// Enciende o apaga el ESP32 de luces (si aún no se ha conectado, se queda pendiente)
void pedirLuz(bool encender) {
  if (hayLuz && vivo(tLuz, 6000)) {
    enviarA(ipLuz, encender ? "LUZ;1" : "LUZ;0");
    luzPendiente = -1;
  } else {
    luzPendiente = encender ? 1 : 0;
  }
}

void quitarAlarmas(bool avisarRaspi) {
  if (caidaActiva && hayGiro) enviarA(ipGiro, "CAIDA_OK");
  if (caidaActiva) tCaidaConfirmada = millis();
  if (sosActivo) tSosAtendido = millis();
  sosActivo = false;
  caidaActiva = false;
  if (avisarRaspi) reenviarRaspi("ATENDIDA");     // la app marca la alerta como atendida
  M5.Speaker.mute();
  dibujarPantallaNormal();
}

void recibirUdp() {
  int tam = udp.parsePacket();
  while (tam > 0) {
    char buf[128];
    int n = udp.read(buf, sizeof(buf) - 1);
    if (n > 0) {
      buf[n] = '\0';
      IPAddress ip = udp.remoteIP();
      bool enAlarma = sosActivo || caidaActiva;

      // ---- Mensajes de la Raspberry Pi (no se reenvían) ----
      if (strncmp(buf, "PASARELA;", 9) == 0) {
        ipRaspi = ip;
        tRaspi = millis();
        nubeOk = buf[9] == '1';
      } else if (strncmp(buf, "APP_LUZ;", 8) == 0) {
        pedirLuz(buf[8] == '1');
      } else if (strcmp(buf, "APP_SONAR") == 0) {
        sonarHasta = millis() + 5000;
        Serial.println("La app hace sonar el andador");
      } else if (strncmp(buf, "APP_RECORDATORIO", 16) == 0) {
        textoRecordatorio = sinTildes(buf[16] == ';' ? buf + 17 : "Mensaje de tu cuidador");
        if (textoRecordatorio.length() == 0) textoRecordatorio = "Mensaje de tu cuidador";
        recordatorioHasta = millis() + 60000;
        recordatorioDibujado = false;
        M5.Speaker.tone(1600, 150);
      } else if (strcmp(buf, "APP_ATENDIDA") == 0) {
        if (enAlarma) quitarAlarmas(false);
        else if (hayGiro) enviarA(ipGiro, "CAIDA_OK");
      } else {
        // ---- Mensajes de las placas: también a la Raspberry ----
        reenviarRaspi(buf);

        if (strncmp(buf, "DIST;", 5) == 0 || strcmp(buf, "SOS") == 0) {      // ESP32 nº 2
          if (!hayObstaculos || !(ip == ipObstaculos)) {
            ipObstaculos = ip;
            hayObstaculos = true;
            enviarUmbral();
          }
          tObstaculos = millis();
          if (buf[0] == 'D') {
            distancia = atof(buf + 5);
            if (!enAlarma && millis() > recordatorioHasta) dibujarDistancia();
          } else if (!sosActivo && !vivo(tSosAtendido, 3000)) {
            sosActivo = true;
            alarmaDibujada = false;
          }
        } else if (strncmp(buf, "AMB;", 4) == 0) {                          // ESP32 nº 2
          tAmbiente = millis();
          float t, h;
          if (sscanf(buf + 4, "%f;%f", &t, &h) == 2) { temperatura = t; humedad = h; }
          else { temperatura = NAN; humedad = NAN; }
        } else if (strncmp(buf, "NOCHE;", 6) == 0) {                        // ESP32 nº 1
          int noche = 0, pct = 0, mov = 0, autoLuz = 0;
          if (sscanf(buf + 6, "%d;%d;%d;%d", &noche, &pct, &mov, &autoLuz) >= 4) {
            tNoche = millis();
            esDeNoche = noche == 1;
            luzAmbiente = pct;
            if (autoLuz != luzAutoAnterior) {          // solo actúa cuando cambia la decisión
              luzAutoAnterior = autoLuz;
              pedirLuz(autoLuz == 1);
              Serial.printf("Luz automatica: %s (noche %d, luz %d %%, movimiento %d)\n",
                            autoLuz ? "ENCENDER" : "APAGAR", noche, pct, mov);
            }
          }
        } else if (strncmp(buf, "LUZ;", 4) == 0) {                          // ESP32 nº 3
          ipLuz = ip;
          hayLuz = true;
          tLuz = millis();
          if (luzPendiente >= 0) pedirLuz(luzPendiente == 1);
          bool antes = luzEncendida;
          luzEncendida = buf[4] == '1';
          if (antes != luzEncendida && !enAlarma && millis() > recordatorioHasta) dibujarPie();
        } else if (strncmp(buf, "GIRO;REPOSO", 11) == 0) {                  // CoreS3 dormido
          ipGiro = ip;
          hayGiro = true;
          tLatidoGiro = millis();
          tGiro = 0;
          sscanf(buf, "GIRO;REPOSO;%d", &bateriaGiro);
        } else if (strncmp(buf, "INC;", 4) == 0) {                          // CoreS3 despierto
          ipGiro = ip;
          hayGiro = true;
          tGiro = millis();
          tLatidoGiro = millis();
          float a, g;
          if (sscanf(buf + 4, "%f;%f", &a, &g) == 2) { inclinacion = a; giro = g; }
        } else if (strncmp(buf, "CAIDA", 5) == 0) {                         // CoreS3: caída
          ipGiro = ip;
          hayGiro = true;
          tLatidoGiro = millis();
          float p, f, a;
          if (sscanf(buf, "CAIDA;%f;%f;%f", &p, &f, &a) == 3) {
            bool cambia = fabsf(p - caidaPico) > 0.05f;
            caidaPico = p; caidaFuerza = f; caidaInclinacion = a;
            if (cambia && caidaActiva) alarmaDibujada = false;
          }
          if (vivo(tCaidaConfirmada, 3000)) {
            enviarA(ipGiro, "CAIDA_OK");          // ya atendida: se lo recordamos al CoreS3
          } else if (!caidaActiva) {
            caidaActiva = true;
            alarmaDibujada = false;
          }
        } else if (strncmp(buf, "ATENDIDA", 8) == 0) {                      // "ESTOY BIEN" en el CoreS3
          if (caidaActiva) {
            tCaidaConfirmada = millis();
            caidaActiva = false;
            Serial.println("Caida cancelada desde la pantalla del CoreS3");
            if (!sosActivo) { M5.Speaker.mute(); dibujarPantallaNormal(); }
            else alarmaDibujada = false;
          }
        }
      }
    }
    tam = udp.parsePacket();
  }
}

// ---------------------------------------------------------------------------
// Sonido
// ---------------------------------------------------------------------------
void sonidoObstaculo() {
  if (silencio || distancia <= 0 || distancia >= umbralCm || !vivo(tObstaculos, 3000)) return;
  unsigned long intervalo = 80 + (unsigned long)(520.0f * distancia / umbralCm);   // 600 ms -> 80 ms
  if (millis() - tUltimoPitido >= intervalo) {
    tUltimoPitido = millis();
    M5.Speaker.tone(distancia < umbralCm / 2 ? 2000 : 1500, 60);
  }
}

void sonidoAlarma() {
  if (millis() - tUltimaAlarma >= 300) {
    tUltimaAlarma = millis();
    tonoAlto = !tonoAlto;
    M5.Speaker.tone(tonoAlto ? 1800 : 1200, 280);
  }
}

// "Hacer sonar" desde la app: pitidos fuertes durante 5 s aunque esté en silencio
void sonidoLocalizar() {
  static bool subido = false;
  if (millis() < sonarHasta) {
    if (!subido) { M5.Speaker.setVolume(8); subido = true; }
    if (millis() - tSonar >= 220) {
      tSonar = millis();
      tonoAlto = !tonoAlto;
      M5.Speaker.tone(tonoAlto ? 2600 : 2000, 180);
    }
  } else if (subido) {
    subido = false;
    M5.Speaker.mute();
    M5.Speaker.setVolume(3);
  }
}

// ---------------------------------------------------------------------------
void setup() {
  M5.begin();
  M5.Power.begin();
  M5.Speaker.setVolume(3);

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

  Serial.begin(115200);
  Serial.printf("Red %s creada. IP del M5Stack Basic: %s\n", AP_SSID, WiFi.softAPIP().toString().c_str());

  dibujarPantallaNormal();
  M5.Speaker.tone(1500, 80);
}

void loop() {
  M5.update();
  recibirUdp();

  bool enAlarma = sosActivo || caidaActiva;
  bool enRecordatorio = !enAlarma && millis() < recordatorioHasta;

  // ---- Botones ----
  if (M5.BtnA.wasPressed() && !enAlarma) {
    if (hayLuz && vivo(tLuz, 6000)) enviarA(ipLuz, luzEncendida ? "LUZ;0" : "LUZ;1");
    else M5.Speaker.tone(400, 150);              // el ESP32 de luces no está conectado
  }
  if (M5.BtnB.wasPressed()) {
    if (enAlarma) {
      quitarAlarmas(true);
    } else if (enRecordatorio) {
      recordatorioHasta = 0;
      dibujarPantallaNormal();
    } else {
      silencio = !silencio;
      if (silencio) M5.Speaker.mute();
      dibujarPie();
    }
  }
  if (M5.BtnC.wasPressed() && !enAlarma && !enRecordatorio) {
    iUmbral = (iUmbral + 1) % 4;
    umbralCm = UMBRALES[iUmbral];
    enviarUmbral();
    dibujarDistancia();
    dibujarPie();
  }

  // ---- Salidas ----
  if (enAlarma) {
    if (!alarmaDibujada) { dibujarAlarma(); alarmaDibujada = true; }
    sonidoAlarma();
    recordatorioDibujado = false;
  } else if (enRecordatorio) {
    if (!recordatorioDibujado) { dibujarRecordatorio(); recordatorioDibujado = true; }
  } else {
    if (recordatorioDibujado) { recordatorioDibujado = false; dibujarPantallaNormal(); }
    sonidoObstaculo();
    if (millis() - tRefresco >= 500) {           // casillas y conexiones, 2 veces por segundo
      tRefresco = millis();
      dibujarCasillas();
      static int placasAntes = -1, nubeAntes = -1;
      int placas = WiFi.softAPgetStationNum();
      int nubeAhora = !vivo(tRaspi, 10000) ? 0 : (nubeOk ? 1 : 2);
      if (placas != placasAntes || nubeAhora != nubeAntes) {
        placasAntes = placas; nubeAntes = nubeAhora; dibujarCabecera();
      }
      static bool obstaculosAntes = false;
      bool v = vivo(tObstaculos, 3000);
      if (v != obstaculosAntes) { obstaculosAntes = v; dibujarDistancia(); }
    }
  }
  sonidoLocalizar();
}
