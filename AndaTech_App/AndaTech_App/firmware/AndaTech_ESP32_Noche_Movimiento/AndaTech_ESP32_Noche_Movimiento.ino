/*
 * AndaTech · ESP32 nº 1 · FOTODIODO (noche/día) + HC-SR04 (detector de movimiento nocturno)
 * ----------------------------------------------------------------------------------------
 * Luz automática del andador:
 *   - El FOTODIODO mide la luz ambiente y decide si es de NOCHE o de DÍA.
 *   - De DÍA el HC-SR04 está DORMIDO (no mide) y la luz automática está apagada.
 *   - De NOCHE el HC-SR04 se DESPIERTA: aprende la distancia normal que tiene delante y, si
 *     detecta un CAMBIO GRANDE de distancia (alguien se acerca o el andador se mueve), pide
 *     encender las luces durante TIEMPO_LUZ_MS desde el último movimiento.
 *   Este ESP32 NO tiene las luces: se lo pide al M5Stack Basic, que se lo manda al ESP32 nº 3.
 *
 *  Envía (UDP a 192.168.4.1, puerto 4210 · el Basic lo reenvía a la Raspberry y a la app):
 *    "NOCHE;<noche 0/1>;<luz %>;<movimiento 0/1>;<luz automatica 0/1>"
 *        cada 2 s y en el momento en que cambia algo
 *
 *  Monitor serie (115200 baudios): cada segundo escribe la luz, si es de noche, la distancia
 *  medida y la de referencia. Escribe  noche  /  dia  para forzar el modo (pruebas en clase
 *  con luz) y  auto  para volver al fotodiodo.
 *
 *  Placa en Arduino IDE: "ESP32 Dev Module"   ·   No necesita librerías extra
 *
 *  CONEXIONES
 *   HC-SR04 (4 patas: VCC · TRIG · ECHO · GND)
 *     VCC  -> VIN (5 V) del ESP32
 *     GND  -> GND
 *     TRIG -> GPIO 5
 *     ECHO -> resistencia 1 kΩ -> nudo -> GPIO 18
 *             nudo -> 1 kΩ + 220 Ω (en serie) -> GND
 *             (divisor de tensión: ¡el ECHO da 5 V y el ESP32 solo aguanta 3,3 V!)
 *
 *   Fotodiodo (2 patas: LARGA = ánodo (+) · CORTA = cátodo (−))
 *     pata CORTA -> 3V3                  (va "al revés" a propósito: polarización inversa)
 *     pata LARGA -> nudo
 *     nudo -> GPIO 34
 *     nudo -> resistencia 100 kΩ -> GND
 *     Más luz = más corriente = más tensión en el GPIO 34 = más %.
 *     Si siempre marca ~80 % y no cambia al taparlo, está al revés: dale la vuelta.
 *     Si marca casi 0 % incluso con luz, usa una resistencia mayor (470 kΩ o 1 MΩ).
 *
 *   GPIO 34 es del ADC1 (lee con la WiFi encendida). No uséis pines del ADC2 (0, 2, 4, 12-15,
 *   25-27) para el fotodiodo. Colocad el fotodiodo mirando hacia ARRIBA y lejos de los LED.
 *   El HC-SR04 de esta placa y el del ESP32 nº 2 deben apuntar a sitios distintos (si se
 *   miran entre sí, uno oye el eco del otro).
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
const int PIN_FOTODIODO = 34;

// ---------- Ajustes de luz ambiente ----------
const bool MAS_LUZ_MAS_VALOR = true;          // false si el % SUBE al tapar el sensor
const int UMBRAL_NOCHE_PCT = 20;              // por debajo de esto (%) se considera de noche...
const int UMBRAL_DIA_PCT = 30;                // ...y por encima de esto, de día (histéresis)
const int UMBRAL_DIA_CON_LUZ_PCT = 55;        // con la luz del andador encendida hace falta más luz
const unsigned long CONFIRMAR_CAMBIO_MS = 5000;   // el cambio noche/día debe durar 5 s

// ---------- Ajustes del detector de movimiento (HC-SR04) ----------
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

WiFiUDP udp;
float luzFiltrada = -1;           // % de luz (0-100) suavizado
bool noche = false;
bool movimiento = false;
bool luzAuto = false;
unsigned long tCandidato = 0;     // desde cuándo la luz apunta al cambio noche/día
unsigned long tMovimiento = 0;    // último movimiento detectado de noche
unsigned long tEnvio = 0, tSerie = 0, tSinWifi = 0, tMedida = 0;
int forzado = -1;                 // -1 automático · 0 día · 1 noche (órdenes del monitor serie)
String lineaSerie;

// Estado del HC-SR04
bool despierto = false;
unsigned long tDespertar = 0;
float referencia = -1;            // distancia "normal" delante del sensor (cm)
float sumaCalibrar = 0;
int nCalibrar = 0;
float ultimaDistancia = -1;
int lecturasCambio = 0;
unsigned long tSinCambio = 0;
float distanciaEstable = -1;      // para adoptar una referencia nueva si el andador se ha movido
unsigned long tEstable = 0;

// ---------------------------------------------------------------------------
// Fotodiodo
// ---------------------------------------------------------------------------
int leerLuzPct() {
  long suma = 0;
  for (int i = 0; i < 8; i++) { suma += analogRead(PIN_FOTODIODO); delayMicroseconds(200); }
  float pct = (suma / 8.0f) * 100.0f / 4095.0f;
  if (!MAS_LUZ_MAS_VALOR) pct = 100.0f - pct;
  return (int)constrain(pct, 0.0f, 100.0f);
}

void enviarEstado() {
  tEnvio = millis();
  if (WiFi.status() != WL_CONNECTED) return;
  char msg[40];
  snprintf(msg, sizeof(msg), "NOCHE;%d;%d;%d;%d", noche ? 1 : 0, (int)lroundf(luzFiltrada),
           movimiento ? 1 : 0, luzAuto ? 1 : 0);
  udp.beginPacket(IP_M5, PUERTO_M5);
  udp.print(msg);
  udp.endPacket();
}

// Día / noche con histéresis y confirmación (no parpadea al pasar una sombra)
void actualizarNoche() {
  int pct = leerLuzPct();
  luzFiltrada = luzFiltrada < 0 ? pct : luzFiltrada * 0.8f + pct * 0.2f;
  bool candidato = noche;
  if (forzado >= 0) {
    candidato = forzado == 1;
  } else if (noche) {
    int umbralDia = luzAuto ? UMBRAL_DIA_CON_LUZ_PCT : UMBRAL_DIA_PCT;
    if (luzFiltrada > umbralDia) candidato = false;
  } else if (luzFiltrada < UMBRAL_NOCHE_PCT) {
    candidato = true;
  }
  if (candidato == noche) { tCandidato = 0; return; }
  if (forzado >= 0 || (tCandidato != 0 && millis() - tCandidato >= CONFIRMAR_CAMBIO_MS)) {
    noche = candidato;
    tCandidato = 0;
    if (!noche) tMovimiento = 0;
    Serial.printf(">>> Ahora es de %s (luz %.0f %%)\n", noche ? "NOCHE" : "DIA", luzFiltrada);
    enviarEstado();
  } else if (tCandidato == 0) {
    tCandidato = millis();
  }
}

// ---------------------------------------------------------------------------
// HC-SR04: solo mide de noche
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

void ponerMovimiento(bool hay) {
  if (hay == movimiento) return;
  movimiento = hay;
  Serial.printf("Movimiento: %s (distancia %.0f cm, normal %.0f cm)\n", hay ? "SI" : "no", ultimaDistancia, referencia);
  enviarEstado();
}

void actualizarMovimiento() {
  // De día el sensor duerme
  if (!noche) {
    if (despierto) {
      despierto = false;
      Serial.println("HC-SR04 dormido (es de dia)");
    }
    ponerMovimiento(false);
    return;
  }
  if (!despierto) {                              // acaba de anochecer: se despierta y calibra
    despierto = true;
    tDespertar = millis();
    referencia = -1;
    sumaCalibrar = 0;
    nCalibrar = 0;
    lecturasCambio = 0;
    Serial.println("HC-SR04 despierto (es de noche): aprendiendo la distancia normal...");
  }
  if (millis() - tMedida < PERIODO_MEDIDA_MS) return;
  tMedida = millis();
  float d = medirDistancia();
  ultimaDistancia = d;

  if (referencia < 0) {                          // calibración
    sumaCalibrar += d;
    nCalibrar++;
    if (millis() - tDespertar >= CALIBRAR_MS && nCalibrar > 0) {
      referencia = sumaCalibrar / nCalibrar;
      distanciaEstable = referencia;
      tEstable = millis();
      Serial.printf("Distancia normal: %.0f cm. Vigilando cambios de mas de %.0f cm\n", referencia,
                    max(CAMBIO_MINIMO_CM, referencia * CAMBIO_MINIMO_RELATIVO));
    }
    return;
  }

  float umbral = max(CAMBIO_MINIMO_CM, referencia * CAMBIO_MINIMO_RELATIVO);
  bool cambioGrande = fabsf(d - referencia) >= umbral;
  if (cambioGrande) {
    lecturasCambio++;
    if (lecturasCambio >= LECTURAS_PARA_CONFIRMAR) {
      tMovimiento = millis();
      tSinCambio = 0;
      ponerMovimiento(true);
    }
  } else {
    lecturasCambio = 0;
    referencia = referencia * 0.97f + d * 0.03f;   // se adapta despacio a pequeños cambios
    if (tSinCambio == 0) tSinCambio = millis();
    if (movimiento && millis() - tSinCambio >= 1000) ponerMovimiento(false);
  }

  // Si la distancia nueva se queda fija 10 s (el andador se ha aparcado en otro sitio),
  // pasa a ser la normal y deja de contar como movimiento.
  if (fabsf(d - distanciaEstable) < 10.0f) {
    if (cambioGrande && millis() - tEstable >= NUEVA_REFERENCIA_MS) {
      referencia = d;
      lecturasCambio = 0;
      ponerMovimiento(false);
      Serial.printf("Nueva distancia normal: %.0f cm\n", referencia);
    }
  } else {
    distanciaEstable = d;
    tEstable = millis();
  }
}

void actualizarLuzAuto() {
  bool quiere = noche && tMovimiento != 0 && millis() - tMovimiento < TIEMPO_LUZ_MS;
  if (quiere != luzAuto) {
    luzAuto = quiere;
    Serial.printf(">>> Luz automatica %s\n", luzAuto ? "ENCENDIDA" : "APAGADA");
    enviarEstado();
  }
}

// ---------------------------------------------------------------------------
// Serie y WiFi
// ---------------------------------------------------------------------------
void leerSerie() {
  while (Serial.available()) {
    char ch = Serial.read();
    if (ch == '\n' || ch == '\r') {
      lineaSerie.trim();
      lineaSerie.toLowerCase();
      if (lineaSerie == "noche") { forzado = 1; Serial.println("Modo forzado: NOCHE"); }
      else if (lineaSerie == "dia") { forzado = 0; Serial.println("Modo forzado: DIA"); }
      else if (lineaSerie == "auto") { forzado = -1; Serial.println("Modo automatico (fotodiodo)"); }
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
    enviarEstado();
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
  pinMode(PIN_TRIG, OUTPUT);
  pinMode(PIN_ECHO, INPUT);
  digitalWrite(PIN_TRIG, LOW);
  analogReadResolution(12);
  analogSetPinAttenuation(PIN_FOTODIODO, ADC_11db);   // rango completo 0-3,3 V
  Serial.println("\nAndaTech · ESP32 fotodiodo + HC-SR04 (luz automatica de noche)");
  Serial.println("Escribe 'noche', 'dia' o 'auto' para probar sin esperar a que anochezca");
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  luzFiltrada = leerLuzPct();
  noche = luzFiltrada < UMBRAL_NOCHE_PCT;
}

void loop() {
  leerSerie();
  vigilarWifi();
  actualizarNoche();
  actualizarMovimiento();
  actualizarLuzAuto();
  if (millis() - tEnvio >= PERIODO_ENVIO_MS) enviarEstado();
  if (millis() - tSerie >= 1000) {
    tSerie = millis();
    if (despierto && referencia >= 0)
      Serial.printf("Luz %3.0f %% -> NOCHE%s | distancia %3.0f cm (normal %3.0f) | movimiento %s | luz auto %s\n",
                    luzFiltrada, forzado >= 0 ? " (forzado)" : "", ultimaDistancia, referencia,
                    movimiento ? "SI" : "no", luzAuto ? "ON" : "OFF");
    else
      Serial.printf("Luz %3.0f %% -> %s%s | HC-SR04 %s | luz auto %s\n", luzFiltrada, noche ? "NOCHE" : "DIA",
                    forzado >= 0 ? " (forzado)" : "", despierto ? "calibrando" : "dormido", luzAuto ? "ON" : "OFF");
  }
  delay(10);
}
