# AndaTech · App Android + Raspberry Pi + Firebase

Andador inteligente que detecta caídas (leves, moderadas y graves), SOS, obstáculos, temperatura,
batería y salida de la zona segura, y avisa en tiempo real a los **cuidadores** (usuario principal
de la app). Equipo: Paula Bayo, Tommaso D'Urso, Raúl del Bosque García, Manuel Chillerón Cano y
Marta Isabel Suárez.

```
 ESP32 / M5Stack (sensores) ──UDP──┐
 M5Stack CoreS3 (caída + foto) ────┼──► Raspberry Pi (pasarela Python) ──► Cloud Firestore / Storage
                        MQTT local ┘          │  ▲                                  │ tiempo real
                                              ▼  │ órdenes (MQTT → UDP)             ▼
                                         Broker MQTT en la nube ◄──────────► App Android (Java)
```

## Carpetas

| Carpeta | Contenido |
|---|---|
| `app/` | App Android (Java, Material Design 3). |
| `firebase/` | `firestore.rules` (reglas detalladas), `firestore.indexes.json` (índices compuestos), `storage.rules`, `database.rules.json` (Realtime Database cerrada: la app no la usa), `firebase.json`. |
| `raspberry_pi/` | Pasarela Python (`andatech_pasarela.py`), `config.ini`, `instalar.sh` (instalación en un paso), simulador y QR del andador. |
| `firmware/` | Código de las 5 placas (M5Stack Basic, CoreS3 caída + foto + «ESTOY BIEN», ESP32 fotodiodo + HC-SR04 (luz de noche), ESP32 HC-SR04 + SOS + DHT, ESP32 luces) con **pines y montaje** en `firmware/README.md`. |
| `ENVIAR_A_LA_RASPBERRY.bat` | Copia e instala la pasarela en la Raspberry desde Windows. |
| `COMPROBACION.md` | **Lista paso a paso para comprobar que todo funciona** (app, Firebase, MQTT, Raspberry, M5Stack). |

## Puesta en marcha

1. **Android Studio**: abrir la carpeta del proyecto y ejecutar (`app/google-services.json` ya apunta al proyecto `andatech-7c91c`).
   La versión de depuración se firma con la clave del proyecto `app/andatech-debug.keystore` (la misma en
   todos los ordenadores): su huella SHA-1 ya está en Firebase (login con Google) y su *key hash* en Meta
   (login con Facebook), así que no hay que registrar nada al compilar en otro PC. Si el móvil tenía una
   versión anterior firmada con otra clave, Android Studio pedirá desinstalarla: se acepta y listo.
2. **Firebase → Authentication → Método de inicio de sesión**: Correo/contraseña, Google y Facebook (ya
   activos). Facebook usa la app **AndaTech** de Meta for Developers (ID `1877228930080845`, en
   `res/values/facebook.xml`; su clave secreta solo está en Firebase). Mientras la app de Meta esté
   *sin publicar* (modo desarrollo) solo pueden entrar con Facebook las personas con un rol en ella:
   para que otro compañero pruebe, *Meta → Roles de la app → Roles → Añadir personas → Evaluador*.
3. **Firestore** (ya hecho en `andatech-7c91c`): base de datos `(default)` en `europe-southwest1`
   (Madrid), reglas de `firebase/firestore.rules` publicadas y los **17 índices compuestos** de
   `firebase/firestore.indexes.json` creados. En otro proyecto: `firebase deploy --only firestore`
   (Firebase CLI) o pegar las reglas en la consola y crear los índices a mano. Aunque falte algún
   índice la app sigue funcionando: repite la consulta de forma más sencilla y filtra en el móvil
   (`EscuchaEventos`). La **Realtime Database** no se usa y sus reglas están cerradas
   (`firebase/database.rules.json`: nadie lee ni escribe).
4. **Storage** (opcional): si está activado se usa para las fotos; si no, se guarda una miniatura en
   Firestore y todo sigue funcionando (`FotoRepositorio`). Reglas en `firebase/storage.rules`.
5. **Raspberry Pi**: doble clic en **`ENVIAR_A_LA_RASPBERRY.bat`** (Windows): copia `raspberry_pi/` a la
   Raspberry y ejecuta `instalar.sh`, que lo deja todo funcionando (detalles en `raspberry_pi/README.md`).
   El QR para vincular el andador en la app es `raspberry_pi/QR_andador01_imprimir.pdf` (para imprimir) o `qr_andador01.png`.
6. **CoreS3**: `firmware/AndaTech_M5CoreS3_Caida_Camara` ya envía la foto a la Raspberry
   (`http://192.168.4.200:5000/foto`, IP fija que pone `instalar.sh`).
7. **Diagnóstico técnico** (oculto para el usuario final): en *Acerca de*, pulsar 7 veces seguidas
   sobre la versión abre la consola de conexión con los andadores (estado de la conexión, presencia de
   la Raspberry, latencia, mensajes y evento de prueba). Así se puede comprobar todo el sistema sin que
   el cliente vea detalles técnicos.

## Pantallas

* **Splash** (API SplashScreen) → **Login** propio (correo, Google y Facebook) / **Registro** (verificación de correo).
* **Inicio**: saludo y resumen del día · **buscador** por nombre de la persona · **historias** horizontales
  de andadores con foto (y botón **+** para añadir) · **mapa** con todos los andadores (posición de los
  sensores) · últimos avisos · estado MQTT · menú lateral · botón flotante.
* **Banner superior** en todas las pantallas: logo (vuelve al inicio), **notificaciones** con contador,
  **Acerca de** y **perfil**.
* **Andador** (al pulsar una historia o un marcador): cabecera plegable con foto, edad, sexo y nivel de
  dependencia, botones **Editar**, **Eliminar** y QR, y pestañas **Resumen** (sensores en directo,
  actividad de hoy, control remoto MQTT, contactos, QR), **Avisos** (filtros y colores por gravedad),
  **Estadísticas** (tiempo andado y caídas 7/30 días), **Ubicación** (mapa, zona segura, recorrido, mi
  posición) y **Ficha médica** (alergias, enfermedades, medicación e historial médico con adjuntos).
* **Añadir / editar andador**: lectura del **QR** del andador, foto (cámara o galería), nombre, edad,
  sexo, dependencia, **contactos** (también desde la agenda), ficha médica y datos del andador.
* **Notificaciones**: todas las de todos los andadores con **filtros configurables** (andador, tipo,
  gravedad, no leídos, rango de fechas, orden) y recuento por gravedad.
* **Perfil**, **Cambiar contraseña**, **Ajustes** (modo día/noche/automático con el sensor de luz y
  vigilancia en segundo plano) y **Acerca de** (con el diagnóstico técnico oculto).
* La app está pensada como **producto final**: el usuario no ve datos de prueba ni detalles técnicos
  (MQTT, Raspberry, broker…). Solo ve su andador, sus avisos y el *Control a distancia* (sonar, luz,
  recordatorio) con la confirmación «✓ El andador lo ha recibido».

Colores de gravedad (iguales en toda la app): **Leve** verde azulado · **Moderada** ámbar ·
**Grave** rojo · **Info** azul. El firmware llama «FUERTE» a la caída grave y se aceptan también
«SUAVE»/«MEDIA»: se normalizan a LEVE / MODERADA / GRAVE (`Gravedad.normalizar`).

## Correcciones del Sprint 2 → qué se ha hecho

| Corrección | Solución |
|---|---|
| Consolidar Raspberry Pi → MQTT → Firebase → App | Pasarela Python única (`raspberry_pi/`) que recibe MQTT/UDP/HTTP, escribe en Firestore y reenvía a la app por MQTT; la app escucha Firestore en tiempo real y MQTT en directo. |
| Modelo de datos más rico | Perfiles de cuidador, persona mayor con ficha médica, historial de avisos, resumen diario, lecturas, historial médico y metadatos de acceso (ver «Modelo de datos»). |
| Consultas complejas visibles en la app | Pantalla de notificaciones con filtros combinables, búsqueda por prefijo, consultas de grupo, `count()` y la consulta activa escrita en pantalla. |
| Geolocalización real del andador | Posición que envían los sensores (o GPS por UART de la Raspberry / ubicación fija), mapa de todos los andadores, zona segura con aviso, recorrido de 24 h y «cómo llegar». |
| Modo claro / oscuro | Tema día/noche completo, interruptor en el menú lateral y modo automático con el sensor de luz. |
| Paneles más ricos para cuidadores y familia | Inicio con resumen del día, detalle con 5 pestañas, estadísticas con gráficos, varios cuidadores por andador (QR compartido). |
| Diseño visual más trabajado | Material 3, Poppins, colores por gravedad, historias con anillo de estado, cabeceras curvas, estados vacíos, animaciones. |
| Hacer visible el valor de MQTT en la demo | Datos «En directo» en el resumen y *Control a distancia* (sonar, luz, recordatorio) con confirmación del andador; para la demo técnica, el diagnóstico oculto (7 pulsaciones sobre la versión en *Acerca de*) con latencia, presencia de la pasarela y evento de prueba que recorre todo el sistema. |

## Rúbrica → dónde se cumple

| Criterio | Implementación |
|---|---|
| **Elementos de diseño** | Material 3 con tema propio día/noche (`values/themes.xml`, `values-night/colors.xml`), tipografía Poppins (`res/font`), iconos Material Symbols, **splash screen** (`SplashActivity`, `Theme.AndaTech.Splash`), icono adaptativo, **Acerca de** (`AcercaDeActivity`). |
| **Navegación** | **Barra de acciones** común (`BaseActivity`, `menu_principal`), **menú hamburguesa** (`DrawerLayout` en `pagina_inicio.xml`), **pestañas** (`TabLayout` + `ViewPager2` en `AndadorDetalleActivity`), **botones flotantes** (`ExtendedFloatingActionButton` en inicio y detalle), hojas inferiores, *CollapsingToolbarLayout*. |
| **RecyclerView** (varios, con imágenes/iconos) | Historias horizontales con foto (`AndadorHistoriaAdapter`), avisos agrupados por día con 2 tipos de vista, `ListAdapter`+`DiffUtil` y deslizar (`EventoAdapter`, `DeslizarLeido`), contactos con llamada/SMS (`ContactoAdapter`), historial médico (`RegistroMedicoAdapter`), accesos (`AccesoAdapter`), diagnóstico técnico (`MensajeMqttAdapter`), equipo en cuadrícula (`AcercaDeActivity`). |
| **Intenciones** | Llamar, SMS, correo, web, mapas y «cómo llegar», compartir texto e imagen con `FileProvider`, ajustes del sistema (`Intenciones`), agenda (`ACTION_PICK`), cámara (`TakePicture`), galería (`PickVisualMedia`), documentos (`OpenDocument`), lector QR (ZXing), enlace profundo `andatech://andador/...`. |
| **Ciclo de vida** | Registro en Logcat (`BaseActivity`, etiqueta `CicloVida`), oyentes de Firestore que se abren en `onStart` y se cierran en `onStop`, `ViewModel` compartido que sobrevive a los giros (`AndadorViewModel`), `onSaveInstanceState` de filtros y formulario, MQTT retenido/soltado por pantalla (`MqttGestor`), mapa `onResume/onPause`, sensor de luz como `LifecycleObserver`. |
| **Permisos** | Notificaciones (Android 13+), cámara, ubicación fina/aproximada; con explicación previa y enlace a Ajustes si se deniegan. |
| **Servicios, notificaciones, receptores y sensores** | Servicio en **primer plano** `MonitorService` (tipo *specialUse*), **notificaciones** con canales, acciones (Ver, Llamar, Atendido) y colores por gravedad (`NotificacionesHelper`), **receptores** de arranque (`ArranqueReceiver`), batería baja (`BateriaReceiver`), modo avión y acción de notificación (`AccionNotificacionReceiver`), **sensor de luz** para el modo noche automático (`SensorLuzTema`, `AjustesActivity`). |
| **Autentificación** | IU personalizada (`LoginActivity`, `RegistroActivity`), correo y contraseña con verificación del correo y recuperación de contraseña, Google (FirebaseUI) y **Facebook** (SDK de Facebook → `FacebookAuthProvider`; si el correo ya tenía cuenta, se une Facebook a ella al entrar con el otro método). |
| **Datos de usuario** | `PerfilActivity`: foto (cámara/galería, Storage), nombre, teléfono, parentesco, centro, **correo** (`verifyBeforeUpdateEmail`), **contraseña** (`CambiarContrasenaActivity` con reautenticación), preferencias de avisos, últimos accesos y cierre de sesión. |
| **Diseño NoSQL** | Colecciones raíz `usuarios` y `andadores`; subcolecciones `accesos`, `eventos`, `diario`, `lecturas`, `historialMedico`; **listas en documento** (`cuidadores`, `persona.contactos`, `alergias`, `enfermedades`, `medicacion`); mapas anidados (`persona`, `estado`, `estadisticas`, `zonaSegura`); `GeoPoint`. |
| **Acceso en tiempo real** | `addSnapshotListener` en inicio, detalle, avisos, notificaciones, perfil, contador del banner y servicio; escrituras con lotes (`WriteBatch`), `FieldValue.increment`, `arrayUnion/arrayRemove`, `serverTimestamp`. |
| **Listados desde Firestore** | Historias y mapa con fotos, avisos con foto de la caída, contactos, historial médico, accesos… |
| **Consultas** | **Configurables desde la app** (`ConsultaEventos`: andador, tipo, gravedad, no leídos, fechas, orden; `collectionGroup`), búsqueda por **prefijo** de nombre, `array-contains`, rangos de fechas, **agregación `count()`** (`EstadisticasFragment`), consultas que necesitan **índice compuesto** (`firebase/firestore.indexes.json`) con plan B si falta. |
| **Reglas** | `firebase/firestore.rules`: funciones, validación de tipos y longitudes, campos permitidos, quién puede cambiar qué (cuidador, propietario, unirse con código, desvincularse, reclamar andador sin dueño), consulta de grupo, historial inmutable. `firebase/storage.rules`: tamaño y tipo de archivo. `firebase/database.rules.json`: Realtime Database cerrada. Órdenes MQTT firmadas (ver *Seguridad*). |
| **Extras** | Mapas y **geolocalización** (osmdroid/OpenStreetMap, zona segura / geofencing, recorrido, mi posición), **Firebase Storage** (si el proyecto lo tiene activado; si no, miniatura en Firestore), **lector QR** y generación de QR, gráficos propios (`GraficoBarrasView`), modo offline de Firestore, diagnóstico técnico oculto, foto automática de la caída. |
| **Raspberry Pi** | `raspberry_pi/andatech_pasarela.py`: MQTT local + nube, **acceso a Firebase**, **GPIO** (zumbador y LED), **UART** (GPS NMEA), **cámara** (foto del CoreS3 por HTTP o cámara de la Pi), UDP con los ESP32, alertas automáticas y servicio systemd. |
| **MQTT** | Telemetría en directo, avisos, órdenes de la app al andador (sonar, luz, recordatorio) con confirmación firmada, presencia de la pasarela con último deseo y medida de latencia en el diagnóstico oculto (`MqttGestor`, `ConsolaMqttActivity`). Si la red bloquea el puerto 1883, la app usa sola el 8883 cifrado (TLS). |

## Modelo de datos (Firestore)

```
usuarios/{uid}                nombre, correo, telefono, parentesco, centro, fotoUrl, rol,
                              preferencias{notifCaidas…}, andadores[], numeroAccesos…
  accesos/{id}                fecha, metodo, dispositivo, versionApp
andadores/{id}                nombre, modelo, codigoVinculacion, propietario, cuidadores[],
                              persona{nombre, edad, sexo, nivelDependencia, fotoUrl, grupoSanguineo,
                                      contactos[], alergias[], enfermedades[], medicacion[], notasMedicas},
                              estado{temperatura, humedad, bateria, luz, lux, distancia, inclinacion,
                                     andando, ultimaConexion},
                              ubicacion(GeoPoint), ubicacionFuente, zonaSegura{activa, lat, lon, radio},
                              estadisticas{caidas, caidasLeves, caidasModeradas, caidasGraves, sos,
                                           obstaculos, segundosAndando, ultimaCaida},
                              hoy{dia, segundosAndando, caidas}, ultimoEvento{…}
  eventos/{id}                tipo, gravedad, titulo, descripcion, fecha, leido, atendido, atendidoPor,
                              datos{picoG, fuerzaN…}, ubicacion, fotoUrl, cuidadores[], origen
  diario/{yyyy-MM-dd}         segundosAndando, caidas, caidasLeves/Moderadas/Graves, sos, obstaculos
  lecturas/{id}               fecha, ubicacion, temperatura, humedad, bateria
  historialMedico/{id}        titulo, tipo, fecha, profesional, descripcion, adjuntoUrl, creadoPor
```

## MQTT (prefijo `andatech`, configurable en Ajustes y en la Raspberry)

| Topic | Quién publica | Contenido |
|---|---|---|
| `andatech/{id}/telemetria` | andador | sensores (JSON) |
| `andatech/{id}/evento` | andador / app (prueba, **firmada**) | caída, SOS, obstáculo… |
| `andatech/{id}/estado` | Raspberry (retenido) | último estado normalizado (sin posición en el broker público) |
| `andatech/{id}/alerta` | Raspberry | aviso ya guardado en Firestore |
| `andatech/{id}/cmd` | app (**firmada**) | `SONAR`, `LUZ_ON`, `LUZ_OFF`, `CAIDA_OK`, `RECORDATORIO` + `t`, `n`, `firma` |
| `andatech/{id}/ack` | Raspberry | confirmación de la orden |
| `andatech/pasarela/estado` | Raspberry (retenido + último deseo) | online / offline |
| `andatech/ping` → `andatech/pong` | app → Raspberry | latencia |

## Seguridad

* **Firestore**: nadie lee nada sin iniciar sesión; cada cuidador solo ve sus andadores, y el código de
  vinculación (QR) solo lo pueden leer sus cuidadores. Cada escritura se valida (`firestore.rules`).
* **Realtime Database**: no se usa y está **cerrada** (`".read": false, ".write": false`).
* **Clave de servicio** (`raspberry_pi/credenciales.json`): solo en la Raspberry; no va en el zip ni en git.
* **Facebook**: el SDK solo se usa para iniciar sesión; sin estadísticas automáticas ni identificador de
  publicidad (permisos `AD_ID` y *adservices* quitados en el manifiesto). La clave secreta de la app de
  Meta solo está en Firebase; en la app van el App ID y el *client token*, que son públicos.
* **Copias de seguridad desactivadas** (`allowBackup=false` + reglas de exclusión): la sesión y los
  ajustes no salen del móvil.
* **MQTT** (broker público `broker.hivemq.com`): la app **firma** cada orden y cada aviso de prueba con
  HMAC-SHA256 usando el código de vinculación del andador (`util/FirmaMqtt.java`). La Raspberry comprueba
  la firma, que tenga menos de 5 minutos y que no se repita; si no, la descarta y responde `ack` con
  `"ok": false`. Solo obedece órdenes para **su** andador, ignora la telemetría que llegue por la nube y
  no publica la posición ni nombres en el broker público. Si la red bloquea el 1883, la app se conecta
  sola por el 8883 cifrado (TLS); en la Raspberry, `puerto = 8883` en `config.ini`.
* **Raspberry**: Mosquitto solo escucha en `127.0.0.1`; UDP y fotos solo desde la WiFi del andador
  (`redes_permitidas`); textos saneados y página de estado sin HTML inyectado.
