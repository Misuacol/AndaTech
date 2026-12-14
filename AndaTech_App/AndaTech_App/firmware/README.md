# AndaTech · Firmware de las placas (montaje, pines y pruebas)

Cinco placas, un programa para cada una. El M5Stack Basic crea la WiFi del andador
`AndaTech-M5` (clave `andatech2026`, IP 192.168.4.1); las demás placas y la Raspberry Pi se
conectan a ella. La Raspberry (IP fija **192.168.4.200**) sube todo a Firebase y a la app.

| Carpeta | Placa | Placa en Arduino IDE | Qué hace |
|---|---|---|---|
| `AndaTech_M5Basic_Central` | M5Stack **Basic** | `M5Stack-Core-ESP32` | Crea la red, pantalla, altavoz y botones. Luz automática, alarmas, recordatorios y «hacer sonar» de la app |
| `AndaTech_M5CoreS3_Caida_Camara` | M5Stack **CoreS3** | `M5CoreS3` (paquete M5Stack) | Caída (IMU) + **foto** + botón táctil **ESTOY BIEN** |
| `AndaTech_ESP32_Noche_Movimiento` | ESP32 nº 1 | `ESP32 Dev Module` | **Fotodiodo** (noche/día) + **HC-SR04** (movimiento de noche) → luz automática |
| `AndaTech_ESP32_Obstaculos_SOS_Temperatura` | ESP32 nº 2 | `ESP32 Dev Module` | **HC-SR04** + **botón SOS** + **DHT** (temperatura y humedad) |
| `AndaTech_ESP32_Luces` | ESP32 nº 3 | `ESP32 Dev Module` | Solo las **luces** LED |

```
 ESP32 nº1 fotodiodo+SR04 ─NOCHE──┐                         ┌─ LUZ;1/0 ──► ESP32 nº3 luces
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

### ESP32 nº 1 · Fotodiodo + HC-SR04 (luz automática de noche)

**Cómo funciona:** de día el HC-SR04 está **dormido**. Cuando el fotodiodo detecta que es de noche,
el HC-SR04 **se despierta**, aprende en 1,5 s la distancia «normal» que tiene delante y, si mide un
**cambio grande** (≥ 30 cm y ≥ 25 % de esa distancia, dos medidas seguidas), pide al M5Stack Basic
que encienda las luces del ESP32 nº 3 durante **60 s** desde el último movimiento.

| Componente | Pata | Va a |
|---|---|---|
| HC-SR04 | VCC | **VIN (5 V)** |
| HC-SR04 | GND | GND |
| HC-SR04 | TRIG | **GPIO 5** |
| HC-SR04 | ECHO | **1 kΩ** → nudo → **GPIO 18** · nudo → 1 kΩ + 220 Ω → GND (¡el ECHO da 5 V!) |
| Fotodiodo | pata **CORTA** (cátodo, −) | **3V3** |
| Fotodiodo | pata **LARGA** (ánodo, +) | nudo → **GPIO 34** · nudo → **100 kΩ** → GND |

```
   3V3 ────────┐
               │  pata CORTA (−)
            ┌──┴──┐
            │  ▲  │  FOTODIODO  (va "al revés" a propósito: así la luz genera corriente)
            └──┬──┘
               │  pata LARGA (+)
               ├──────────────► GPIO 34
               │
             [100 kΩ]
               │
   GND ────────┘
```

- **Comprobar el fotodiodo** con el monitor serie (115200): con luz debe marcar un % alto y al
  taparlo con la mano debe **bajar**.
  - Siempre ~80 % y no cambia al taparlo → está **al revés**: dale la vuelta.
  - Casi 0 % incluso con luz → resistencia **mayor** (470 kΩ o 1 MΩ).
  - Si el fotodiodo es **negro** (de infrarrojos) apenas ve la luz LED de interior: con luz del
    techo puede creer que es de noche. Ajusta `UMBRAL_NOCHE_PCT` (20 %) y `UMBRAL_DIA_PCT` (30 %).
- **GPIO 34** es del ADC1, el único tipo que lee con la WiFi encendida (no uséis 0, 2, 4, 12-15, 25-27).
- Fotodiodo **mirando hacia arriba y lejos de los LED**, o la propia luz le hará creer que es de día.
- HC-SR04 apuntando hacia donde se acerca la persona (p. ej. el lado de la cama). **No** lo pongáis
  mirando al HC-SR04 del ESP32 nº 2: los dos usan 40 kHz y uno oiría el eco del otro.
- Para probar de día escribe **`noche`** en el monitor serie (y **`auto`** para volver). Verás
  «HC-SR04 despierto», la distancia normal y, al pasar la mano, «Movimiento: SI» y «Luz automatica ENCENDIDA».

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
- **ESP32 nº 1 nuevo**: fotodiodo + HC-SR04. De noche el HC-SR04 se despierta y, con un cambio grande
  de distancia, se encienden las luces 60 s. De día duerme.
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
| Basic → placas (4211) | `UMBRAL;<cm>` · `LUZ;1/0` · `CAIDA_OK` |
| Raspberry → Basic (4210) | `PASARELA;1/0` · `APP_LUZ;1/0` · `APP_SONAR` · `APP_RECORDATORIO;<texto>` · `APP_ATENDIDA` |
| Basic → Raspberry (4210) | copia de todo lo de las placas · `ATENDIDA` (botón B) |
