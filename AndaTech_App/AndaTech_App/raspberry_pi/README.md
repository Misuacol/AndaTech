# Pasarela Raspberry Pi · AndaTech

La Raspberry Pi une el andador con la nube y con la app:

```
ESP32 / M5Stack ── MQTT (Mosquitto de la Pi) ──┐
ESP32 / M5Stack ── UDP (puerto 4210) ──────────┤
CoreS3 (foto de la caída) ── HTTP POST /foto ──┼──► andatech_pasarela.py ──► Cloud Firestore + Storage
GPS por UART · zumbador/LED por GPIO · cámara ─┘            │                      │ (tiempo real)
                                                            └── MQTT en la nube ◄──┴──► App Android
```

## Qué hace

| Función | Cómo |
|---|---|
| Estado del andador en la app | Escribe `andadores/{id}.estado` (temperatura, humedad, batería, luz, lux, distancia, inclinación, andando) y `ultimaConexion` en Firestore. |
| Telemetría en directo | Publica `andatech/{id}/estado` (retenido) en el broker de la nube; la app lo pinta al instante («MQTT en directo»). |
| Avisos | Caídas (leve / moderada / grave según el pico en g, igual que el firmware), SOS, obstáculos, temperatura extrema, batería baja, salida de la zona segura, inactividad y pérdida de conexión → `andadores/{id}/eventos`. |
| Estadísticas | Suma el tiempo andando y las caídas por gravedad en `hoy`, `estadisticas` y `diario/{yyyy-MM-dd}`. |
| Recorrido | Guarda lecturas con la posición en `lecturas` (cada 5 min, cada minuto si anda). |
| Fotos | Recibe la foto del CoreS3 (`POST /foto`) y la sube a Storage (o la guarda como miniatura si no hay Storage). Opcional: cámara de la propia Raspberry. |
| Órdenes de la app | `SONAR`, `LUZ_ON`, `LUZ_OFF`, `CAIDA_OK`, `RECORDATORIO;texto` → UDP (puerto 4211) + MQTT local + zumbador/LED; responde con `ack`. |
| Presencia y latencia | `andatech/pasarela/estado` (online/offline con último deseo) y `ping` → `pong`. |
| Compatibilidad | Sigue aceptando el formato del Sprint 2 en `andatech/andador1`. |

## Cómo se conecta con vuestro andador

```
 ESP32 obstáculos ─┐                                  ┌─► UMBRAL      → ESP32 obstáculos
 ESP32 ambiente   ─┤  UDP 4210   ┌────────────────┐   ├─► LUZ;1/0     → ESP32 luz
 ESP32 luz        ─┼────────────►│ M5Stack BASIC  │───┤
 CoreS3 caída     ─┘             │ WiFi AndaTech-M5│   └─► CAIDA_OK    → CoreS3
        │                        │  192.168.4.1   │
        │ foto (HTTP)            └──────┬─────────┘
        │               copia de todo ▲ │ ▲ "PASARELA;1" cada 3 s · "APP_LUZ;1/0"
        ▼                    (UDP)    │ ▼ │
 ┌──────────────────────────────────────────┐
 │ RASPBERRY PI · 192.168.4.200 (WiFi)      │  Internet por cable o móvil USB
 │ andatech_pasarela.py                     │──► Firestore + MQTT nube ──► App
 └──────────────────────────────────────────┘
```

* El M5Stack Basic aprende la IP de la Raspberry por el mensaje `PASARELA;1` y le reenvía todo
  (`DIST`, `AMB`, `LUZ`, `INC`, `GIRO`, `CAIDA`, `SOS`, `ATENDIDA`). En su pantalla pone **NUBE OK**
  cuando la Raspberry llega a Firebase.
* La red AndaTech-M5 no tiene Internet: la Raspberry usa la WiFi para el andador y el **cable de red**
  (o el **móvil por USB** con «Compartir conexión») para Firebase.

## Instalación (un paso)

Esta carpeta ya trae `credenciales.json` (clave de Firebase), `config.ini` rellenado
(andador `andador01`, prefijo MQTT `andatech` y broker `broker.hivemq.com`, los mismos que la app)
y el QR `qr_andador01.png`.

**Desde Windows:** doble clic en `ENVIAR_A_LA_RASPBERRY.bat` (carpeta superior). Pide
`usuario@raspberry` (p. ej. `manu@raspigrupo2.local`) y la contraseña; copia la carpeta y ejecuta
`instalar.sh`.

**A mano** (equivalente):
```bash
scp -r raspberry_pi USUARIO@raspigrupo2.local:~/
ssh USUARIO@raspigrupo2.local
cd ~/raspberry_pi && bash instalar.sh
```

`instalar.sh` instala Mosquitto, el entorno de Python, prueba la conexión con Firebase, crea el
servicio `andatech-pasarela` (arranca solo al encender), muestra el QR y configura la WiFi
**AndaTech-M5 con IP fija 192.168.4.200**. Ver lo que hace la pasarela:
```bash
journalctl -u andatech-pasarela -f
```
Estado en el navegador: `http://raspigrupo2.local:5000`.

**Vincular el andador en la app:** *Inicio → +* (se abre la cámara) y escanea `QR_andador01_imprimir.pdf` o `qr_andador01.png`
(o `venv/bin/python andatech_pasarela.py --qr` en la Raspberry).

**Prueba sin placas ni Firebase:** `venv/bin/python andatech_pasarela.py --sin-firebase` y en otra
terminal `venv/bin/python simulador_andador.py`.

⚠️ `credenciales.json` da control total del proyecto de Firebase: no la subáis a GitHub, Drive ni
al grupo (ya está en `.gitignore`).

## Formato de los mensajes (firmware)

**Telemetría** — `andatech/{id}/telemetria` (JSON, cada 1-5 s). Todos los campos son opcionales:
```json
{"temperatura": 22.5, "humedad": 51, "bateria": 87, "lux": 320, "luz": false,
 "distancia": 140, "inclinacion": 4, "andando": true, "lat": 38.99677, "lon": -0.16610}
```
**Aviso** — `andatech/{id}/evento`:
```json
{"tipo": "CAIDA", "gravedad": "FUERTE", "picoG": 4.6, "fuerzaN": 320, "inclinacion": 80}
{"tipo": "SOS"}
```
`gravedad` admite LEVE/SUAVE, MODERADA/MEDIA y GRAVE/FUERTE; si no viene se calcula con `picoG`
(LEVE < 2 g · MODERADA 2-4 g · GRAVE ≥ 4 g).

**UDP** (puerto 4210, lo reenvía el M5Stack Basic): `DIST;<cm>` · `AMB;<temp>;<hum>` · `LUZ;1/0` ·
`INC;<grados>;<giro>` · `GIRO;REPOSO;<bateria>` · `CAIDA;<pico g>;<fuerza N>;<grados>` · `SOS` ·
`ATENDIDA` (botón B: la última caída o SOS queda atendida en la app).

**Órdenes** que recibe el andador (UDP puerto 4211 y MQTT `andatech/{id}/orden`):
`SONAR`, `LUZ_ON`, `LUZ_OFF`, `CAIDA_OK`, `RECORDATORIO;<texto>`.

**Foto del CoreS3**: `SERVIDOR_FOTOS = "http://192.168.4.200:5000/foto";` (ya puesto en `firmware/`).

## Seguridad

* **Broker público de la nube** (`broker.hivemq.com`): la pasarela **no acepta telemetría** que llegue
  por él, y las **órdenes** (`/cmd`) y los **avisos** (`/evento`) solo se aceptan si vienen **firmados**
  por la app con HMAC-SHA256 usando el **código de vinculación** del andador (que solo conocen sus
  cuidadores y la Raspberry). Cada firma lleva hora y un número único: caduca a los 5 minutos y no se
  puede reutilizar. Una orden sin firma válida se responde con `ack` `"ok": false`.
* Por la nube solo se aceptan órdenes y avisos del andador **de esta Raspberry** (`andador_id`): aunque
  alguien cree otro andador en la app y firme con su código, no puede hacer sonar el vuestro.
* Al broker público **no se envía la posición** ni ningún nombre (solo valores de sensores y el tipo de
  aviso). La ubicación la ven los cuidadores en la app, protegida por las reglas de Firestore.
* **UDP 4210** y **POST /foto** solo se aceptan desde `redes_permitidas` (la WiFi AndaTech-M5 y la propia
  Raspberry); la foto, además, solo para vuestro andador. **Mosquitto local** solo escucha en `127.0.0.1`.
* El texto de un RECORDATORIO se limpia (sin `;` ni saltos de línea) antes de enviarlo por UDP, y la
  página `http://…:5000` escapa todo lo que muestra (sin HTML inyectado).
* Conexión cifrada opcional: `puerto = 8883` (o `tls = true`) en `[mqtt_nube]`. La app ya usa sola el
  8883 cifrado si la red bloquea el 1883.
* `credenciales.json` nunca sale de la Raspberry (está en `.gitignore`).

## Pines GPIO (opcional)
Zumbador activo en **GPIO18** y LED en **GPIO23** (numeración BCM, con su resistencia). Se cambian en `config.ini`.
