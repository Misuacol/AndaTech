# AndaTech · Firmware de las placas (montaje, pines y pruebas)

> **Todas las placas están programadas por TAREAS de FreeRTOS** (`xTaskCreatePinnedToCore`) que
> se comunican con **colas**, **mutex**, **notificaciones**, **grupos de eventos** y, para el
> botón SOS, una **interrupción** (ISR → semáforo). `loop()` no hace nada: `vTaskDelete(NULL)`.

Cinco placas, un programa para cada una. El M5Stack Basic crea la WiFi del andador
`AndaTech-M5` (clave `andatech2026`, IP 192.168.4.1); las demás placas y la Raspberry Pi se
conectan a ella. La Raspberry (IP fija **192.168.4.200**) sube todo a Firebase y a la app.

| Carpeta | Placa | Placa en Arduino IDE | Qué hace |
|---|---|---|---|
| `AndaTech_M5Basic_Central` | M5Stack **Basic** | `M5Stack-Core-ESP32` | Crea la red, pantalla, altavoz y botones. Luz automática, alarmas, recordatorios y «hacer sonar» de la app |
| `AndaTech_M5CoreS3_Caida_Camara` | M5Stack **CoreS3** | `M5CoreS3` (paquete M5Stack) | Caída (IMU) + **foto** + botón táctil **ESTOY BIEN** |
| `AndaTech_ESP32_Noche_Movimiento` | ESP32 nº 1 | `ESP32 Dev Module` | **LDR LM393** (noche/día) + **HC-SR04** (movimiento de noche) → luz automática |
| `AndaTech_ESP32_Obstaculos_SOS_Temperatura` | ESP32 nº 2 | `ESP32 Dev Module` | **HC-SR04** + **botón SOS** + **DHT** (temperatura y humedad) |
| `AndaTech_ESP32_Luces` | ESP32 nº 3 | `ESP32 Dev Module` | Solo las **luces** LED |

```
 ESP32 nº1 LDR + HC-SR04 ──NOCHE──┐                         ┌─ LUZ;1/0 ──► ESP32 nº3 luces
 ESP32 nº2 HC-SR04+SOS+DHT ─DIST/SOS/AMB─► M5Stack BASIC ───┤─ UMBRAL ───► ESP32 nº2
 ESP32 nº3 luces ──────────LUZ────┘      192.168.4.1:4210   └─ CAIDA_OK ─► CoreS3
 CoreS3 ──INC/CAIDA/ATENDIDA──────┘            │ reenvía todo
 CoreS3 ──CAIDA / ATENDIDA (directo) + foto HTTP──► RASPBERRY PI 192.168.4.200 ──► Firebase ──► App
```

---

## 1. Preparar Arduino IDE (una vez)

1. **Archivo → Preferencias → URLs adicionales de gestor de tarjetas** (separadas por coma):
   - `https://espressif.github.io/arduino-esp32/package_esp32_index.json`
   - `https://static-cdn.m5stack.com/resource/arduino/package_m5stack_index.json`
2. **Herramientas → Placa → Gestor de tarjetas**: instala `esp32` (Espressif) y `M5Stack`.
3. **Herramientas → Gestionar librerías**: `M5Stack` (para el Basic), `M5Unified` (CoreS3; instala
   también `M5GFX`) y `DHT sensor library` de Adafruit (acepta `Adafruit Unified Sensor`).
4. Cada carpeta se abre con su `.ino`. Elige la placa de la tabla, el puerto COM y **Subir**.
   Monitor serie a **115200** baudios para ver qué hace cada una.

## 2. Montaje y pines

> Todas las placas comparten **GND** con sus sensores. Los ESP32 solo aguantan **3,3 V** en los pines.

### ESP32 nº 1 · LDR (LM393) + HC-SR04 (luz automática de noche)

**Cómo funciona:** de día la tarea del HC-SR04 está **bloqueada** (no mide). Cuando el LDR detecta
que es de noche, la despierta con una notificación: aprende en 1,5 s la distancia «normal» que tiene
delante y, si mide un **cambio grande** (≥ 30 cm y ≥ 25 % de esa distancia, dos medidas seguidas),
pide al M5Stack Basic que encienda las luces del ESP32 nº 3 durante **60 s** desde el último movimiento.

| Componente | Pata | Va a |
|---|---|---|
| Módulo LDR LM393 | VCC | **3V3** (¡no a 5 V: AO llegaría a 5 V!) |
| Módulo LDR LM393 | GND | GND |
| Módulo LDR LM393 | **DO** | **GPIO 19** (digital: decide noche/día) |
| Módulo LDR LM393 | **AO** | **GPIO 34** (analógico: % de luz para el Basic y la app) |
| HC-SR04 | VCC / GND | **VIN (5 V)** / GND |
| HC-SR04 | TRIG | **GPIO 5** |
| HC-SR04 | ECHO | **1 kΩ** → nudo → **GPIO 18** · nudo → 1 kΩ + 220 Ω → GND (¡el ECHO da 5 V!) |

**Ajustar el LDR (potenciómetro azul del módulo):**
1. Abre el monitor serie (115200). Cada segundo sale `LDR xx % (DO luz/oscuro) -> DIA/NOCHE`.
2. Con la luz normal de la clase gira el potenciómetro hasta que el LED «DO» del módulo **se
   encienda** (DO = luz). Al **tapar** el LDR con la mano el LED se apaga y el monitor pone
   `DO oscuro`; a los 3 s cambia a **NOCHE** y el HC-SR04 se despierta.
3. Si el % **sube** al taparlo, cambia `AO_MAS_LUZ_MAS_VALOR`. Si DO va al revés (pone «oscuro»
   con luz), cambia `DO_NIVEL_OSCURO` a `LOW`.
4. Para usar el AO con umbrales en % en vez del potenciómetro: `NOCHE_POR_DO = false` y ajusta
   `UMBRAL_NOCHE_PCT` / `UMBRAL_DIA_PCT`.
5. Para la demo con luz escribe **`noche`** en el monitor serie (y **`auto`** para volver).

- **GPIO 34** es del ADC1, el único tipo que lee con la WiFi encendida (no uséis 0, 2, 4, 12-15, 25-27 para AO).
- LDR **mirando hacia arriba y lejos de los LED**, o la propia luz le hará creer que es de día.
- HC-SR04 apuntando hacia donde se acerca la persona. **No** lo pongáis mirando al HC-SR04 del
  ESP32 nº 2: los dos usan 40 kHz y uno oiría el eco del otro.

### ESP32 nº 2 · Proximidad HC-SR04 + botón SOS + temperatura DHT

| Componente | Pata | Va a |
|---|---|---|
| HC-SR04 | VCC / GND | **VIN (5 V)** / GND |
| HC-SR04 | TRIG | **GPIO 5** |
| HC-SR04 | ECHO | **1 kΩ** → nudo → **GPIO 18** · nudo → 1 kΩ + 220 Ω → GND (¡el ECHO da 5 V!) |
| Pulsador SOS | una pata / la diagonal | **GPIO 23** / GND |
| LED aviso (opcional) | pata larga / corta | 220 Ω → **GPIO 4** / GND |
| DHT (módulo 3 patas) | + / − / S | **3V3** (no 5 V) / GND / **GPIO 27** |

DHT suelto de 4 patas: añade 10 kΩ entre DATA y 3V3. En el código: `DHT11` (azul) o `DHT22` (blanco).

### ESP32 nº 3 · Luces

| Montaje A (recomendado, transistor PN2222) | Va a |
|---|---|
| **GPIO 26** → 220 Ω | **B** (pata central del PN2222) |
| **E** (izquierda, cara plana hacia ti) | GND |
| 5V (VIN) → 18 Ω → LED1 (+) ; LED1 (−) | **C** (derecha) |
| 5V (VIN) → 18 Ω → LED2 (+) ; LED2 (−) | **C** (derecha) |

El orden E·B·C es el del **PN2222A**; si el vuestro pone **P2N2222A**, el orden es C·B·E (miradlo
en su hoja de datos antes de soldar).

Montaje B sin transistor: GPIO 26 → 18 Ω → LED1 → GND y GPIO 25 → 18 Ω → LED2 → GND.
**Nunca** 5V → LED → pin del ESP32.

### M5Stack CoreS3 · Caída + foto + «ESTOY BIEN»
Sin cables (batería interna o USB-C). Bien sujeto al chasis del andador, de pie.
- Herramientas → **PSRAM: «OPI PSRAM»** (la foto la necesita).
- `USAR_REPOSO 0` mientras probáis o subís código (dormido se desconecta el USB). Para el uso real, `1`.
- MicroSD opcional (FAT32): guarda una copia de cada foto en `/andatech/caida_0001.jpg`…
- La foto va por HTTP a `http://192.168.4.200:5000/foto` (la Raspberry) y aparece en el aviso de la app.

### M5Stack Basic · Central
Sin cables. **Enciéndelo el primero**: crea la red.

## 3. Qué cambia respecto a la versión anterior

- **CoreS3**: botón táctil **ESTOY BIEN** en la pantalla de caída (mantener 2 s, con barra de
  progreso). Quita el aviso en el Basic, en la Raspberry y en la app (queda *Atendido por la persona*).
  La caída y el «estoy bien» se envían **también directamente a la Raspberry**, así llegan a la app
  aunque el Basic falle. Tocando la parte de arriba se ve la foto.
- **Programación por tareas** en las 5 placas (ver el apartado 5).
- **ESP32 nº 1**: LDR LM393 (DO → GPIO 19, AO → GPIO 34) + HC-SR04. De noche el HC-SR04 se
  despierta y, con un cambio grande de distancia, se encienden las luces 60 s. De día duerme.
- **ESP32 nº 2**: un solo programa para HC-SR04 + SOS + DHT (antes eran dos placas).
- **Basic**: luz automática, «hacer sonar» y recordatorios desde la app (se ven en la pantalla), y
  la alarma se apaga sola si la atienden desde la app o desde el CoreS3.

## 4. Mensajes (UDP)

| De → A | Mensaje |
|---|---|
| ESP32 nº 1 → Basic (4210) | `NOCHE;<noche 0/1>;<luz %>;<mov 0/1>;<luz auto 0/1>` cada 2 s y al cambiar |
| ESP32 nº 2 → Basic | `DIST;<cm>` · `SOS` · `AMB;<t>;<h>` / `AMB;ERR` |
| ESP32 nº 3 → Basic | `LUZ;1` / `LUZ;0` |
| CoreS3 → Basic (+ Raspberry*) | `INC;<grados>;<giro>` · `GIRO;REPOSO;<bat>` · `CAIDA;<g>;<N>;<grados>`* · `ATENDIDA;CORES3`* |
| Basic → placas (4211) | `UMBRAL;<cm>` · `LUZ;1/0` · `CAIDA_OK` · `PULSERA_CAIDA;<g>` (al CoreS3) |
| Raspberry → Basic (4210) | `PASARELA;1/0` · `APP_LUZ;1/0` · `APP_SONAR` · `APP_RECORDATORIO;<texto>` · `APP_ATENDIDA` · `PULSERA_CAIDA;<g>` |
| Raspberry → CoreS3 (4211, difusión) | `CAIDA_OK` · `PULSERA_CAIDA;<g>` |

**Pulsera Blautic (caída de la persona).** La Raspberry lee la pulsera por Bluetooth (`pulsera.py`) y,
si detecta una caída (golpe y después quieta), crea el aviso en Firebase y envía `PULSERA_CAIDA;<g>`:
el **Basic** muestra «CAIDA (PULSERA)» con alarma (se quita con **B**) y el **CoreS3** pone la pantalla
roja con **ESTOY BIEN** y hace la foto, sin mandar otro `CAIDA` (el aviso ya existe). Atenderla en
cualquiera de los tres sitios (B, ESTOY BIEN o la app) la quita en todos.
| Basic → Raspberry (4210) | copia de todo lo de las placas · `ATENDIDA` (botón B) |

## 5. Programación por tareas (FreeRTOS)

| Placa | Tareas (núcleo · prioridad) | Comunicación entre tareas |
|---|---|---|
| **M5Stack Basic** | `red` (0 · 3) dueña del UDP · `botones` (1 · 2) · `pantalla` (1 · 2) única que dibuja · `sonido` (1 · 1) único que usa el altavoz | `mutexEstado` protege los datos · `colaEnvio` (lo que hay que mandar por UDP) · `colaSonido` · notificaciones con **bits** a la pantalla (qué zona redibujar) |
| **CoreS3** | `sensor` (1 · 3) IMU + máquina de estados y *light sleep* · `pantalla` (1 · 2) dibujo + táctil · `red` (0 · 2) WiFi/UDP · `foto` (0 · 1) cámara + SD + HTTP · `sonido` (1 · 1) | **grupo de eventos** (WiFi OK, WiFi apagada, CAIDA_OK, ESTOY BIEN, calibrar) · `mutexI2C` (IMU, táctil y cámara comparten bus) · `mutexSPI` (pantalla y microSD) · `mutexDatos` · `colaEnvio` · notificación a `foto` al confirmarse la caída |
| **ESP32 nº 1** LDR + HC-SR04 | `ldr` (1 · 2) · `distancia` (1 · 3) bloqueada de día · `control` (1 · 2) luz automática · `red` (0 · 2) · `serie` (1 · 1) | `mutexEstado` · `colaEnvio` · `ldr` **despierta** a `distancia` con una notificación al anochecer · todas avisan a `control` con notificaciones |
| **ESP32 nº 2** HC-SR04 + SOS + DHT | `sos` (1 · 4) · `distancia` (1 · 3) periodo exacto con `vTaskDelayUntil` · `ambiente` (1 · 1) · `led` (1 · 1) · `red` (0 · 2) | **interrupción** del botón → **semáforo** → `sos` (antirrebote en la tarea) · `colaEnvio` · variables `volatile` |
| **ESP32 nº 3** luces | `luces` (1 · 3) única que toca los pines · `red` (0 · 2) · `serie` (1 · 1) | `colaOrdenes` (red y serie → luces) · `colaEnvio` (estado cada 2 s con el *timeout* de la cola) |

Reglas que siguen todas: **un solo dueño** por recurso (UDP, pantalla, altavoz, pines de la luz);
las demás tareas le piden cosas por **cola** o **notificación**. Los datos compartidos van con
**mutex** y la pantalla dibuja sobre una **copia** para no bloquear a nadie. La WiFi va en el
núcleo 0 (donde está la pila de red de ESP-IDF) y los sensores en el 1.
