# Cómo comprobar que TODO funciona · AndaTech

Lista para quien reciba la carpeta. Ve en orden: cada bloque usa lo del anterior. Lo marcado con
✅ es lo que tienes que ver para darlo por bueno.

> **Usa siempre esta carpeta (o el zip nuevo)**, no copias antiguas. El error
> `resource style/AndaTech not found` era de una copia vieja y ya está corregido.

---

## 1. Abrir y compilar la app (Android Studio)

1. Descomprime el zip en una ruta corta y sin tildes, por ejemplo `C:\AndaTech`.
2. Android Studio → **File → Open** → elige la carpeta que contiene `settings.gradle.kts` → **Trust Project**.
3. Espera a que termine **Gradle Sync** (la primera vez descarga librerías, unos minutos, con Internet).
4. **Build → Make Project** (martillo). ✅ `BUILD SUCCESSFUL`.
5. Conecta el móvil (opciones de desarrollador → depuración USB) o usa un emulador **con Google Play**
   y pulsa **Run ▶**.
   - Si dice que la firma no coincide con la app ya instalada (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`),
     acepta desinstalar la versión anterior: ahora todas las copias se firman con la clave del
     proyecto (`app/andatech-debug.keystore`), que ya está registrada en Firebase y en Meta.

## 2. Inicio de sesión (Firebase Authentication)

| Prueba | Qué hacer | ✅ Resultado |
|---|---|---|
| Registro por correo | Login → **¿No tienes cuenta? Regístrate** | Llega un correo de verificación; hasta pulsar el enlace no deja entrar |
| Correo y contraseña | Pulsa el enlace del correo y entra | Pantalla de inicio |
| Recuperar contraseña | **¿Olvidaste la contraseña?** | Llega el correo para cambiarla |
| Google | **Continuar con Google** | Entra sin pedir contraseña |
| Facebook | **Continuar con Facebook** | Entra con la cuenta de Facebook (ver nota) |
| Mismo correo en dos métodos | Entra con Facebook usando un correo que ya tenía cuenta | Avisa; al entrar con correo o Google se une Facebook («Facebook unido a tu cuenta») |
| Perfil | Menú ☰ → **Perfil** | Método de acceso y **últimos accesos** con su icono |
| Cerrar sesión | Menú ☰ → **Cerrar sesión** | Vuelve al login (también cierra la sesión de Facebook) |

En la consola: **Firebase → Authentication → Usuarios** ✅ aparece cada usuario con su proveedor.

> **Nota Facebook:** la app de Meta está *sin publicar* (modo desarrollo). Solo pueden entrar con
> Facebook las cuentas con un rol en ella (ahora la de Manu). Para que entre otra persona:
> developers.facebook.com → app **AndaTech** → **Roles de la app → Roles → Añadir personas →
> Evaluador**; esa persona acepta la invitación en developers.facebook.com/requests.

## 3. Datos y Firestore

1. Inicio → **+**: se abre directamente la **cámara para escanear el QR** del andador (es la ÚNICA forma
   de añadirlo; el ID y el código no se pueden escribir a mano). Después se completan los datos de la
   persona (los campos con **\*** son obligatorios), sus contactos y su ficha médica.
   ✅ Sin escanear, «Guardar» avisa «Escanea el código QR del andador para añadirlo».
2. Prueba en la app: lista de andadores (historias con foto y **minutos andados hoy de cada uno**),
   **detalle** con pestañas (resumen, avisos, estadísticas, ubicación, ficha médica), **filtros de
   avisos**, contactos (llamar / SMS), **compartir QR**, editar persona y foto.
3. **Mapa general** (Inicio): ✅ todos los andadores de la cuenta, con su **zona segura** dibujada
   (azul dentro, roja fuera). Al pulsar un andador se abre **su** mapa (pestaña Ubicación): activar la
   zona segura, cambiar el **radio** con la barra, **mantener pulsado** en el mapa para mover el centro
   (o «Centrar en el andador») y **Guardar zona**. ✅ Si el andador sale de la zona, la Raspberry crea
   el aviso «Fuera de la zona segura» y en Inicio sube la cifra «fuera de zona».
4. Texto grande: Ajustes del móvil → Pantalla → **tamaño de fuente al máximo**. ✅ Ningún texto se corta
   (los botones pasan a dos líneas y las cifras se ajustan solas).
5. Consola **Firebase → Firestore Database → Datos**. ✅ Colecciones `usuarios/{uid}` (con
   `accesos`) y `andadores/{id}` (con `eventos`, `diario`, `lecturas`, `historialMedico`).
6. **Reglas** (Firestore → Reglas → *Área de pruebas*): por ejemplo, `get` de
   `/andadores/andador01` **sin autenticar** → ✅ *Denegado*.
7. **Realtime Database → Reglas**: ✅ `".read": false, ".write": false` (no se usa; cerrada). Si llega
   otra vez el correo «reglas inseguras», es un aviso atrasado: Firebase revisa las reglas cada pocos
   días y deja de enviarlo solo.

## 4. Raspberry Pi (pasarela)

Hace falta `raspberry_pi/credenciales.json` (clave de la cuenta de servicio de Firebase). **No va en
el zip** porque da acceso total a la base de datos: la tiene Manu y se pasa en mano (USB), nunca por
chat ni subida a internet. Si se pierde: Firebase → Configuración del proyecto → **Cuentas de
servicio → Generar nueva clave privada**, guardarla con ese nombre en `raspberry_pi/`.

1. Raspberry encendida y en la misma red que el PC (nombre `raspigrupo2`).
2. En Windows, doble clic en **`ENVIAR_A_LA_RASPBERRY.bat`** → pon `usuario@raspigrupo2.local` y la
   contraseña de la Raspberry. Copia la carpeta y ejecuta `instalar.sh` (8 pasos).
   ✅ `Firebase OK` y `Pasarela en marcha ✔`.
3. Comprobaciones (por SSH: `ssh usuario@raspigrupo2.local`):
   - `systemctl status andatech-pasarela` → ✅ `active (running)`
   - `journalctl -u andatech-pasarela -f` → registro en directo (Ctrl+C para salir)
   - En el navegador del PC: **http://raspigrupo2.local:5000** → ✅ MQTT local ✅, MQTT nube ✅ y el
     andador `andador01`.
4. **Vincular el andador en la app**: Inicio → **+** → se abre la cámara → escanea
   `raspberry_pi/QR_andador01_imprimir.pdf` (impreso y pegado en el andador, o abierto en la pantalla
   del PC) → escribe el nombre de la persona → **Guardar**. ✅ Aparece *andador01* y en Firestore el
   documento `andadores/andador01` con `codigoVinculacion: 3LJYB6` y tú como `propietario`.
   Otro miembro del grupo escanea el mismo QR con su cuenta → queda como **cuidador** del mismo andador.
5. Sin placas, se puede simular desde la Raspberry:
   `cd ~/raspberry_pi && venv/bin/python simulador_andador.py --duracion 30` (datos en directo) o
   `venv/bin/python simulador_andador.py --evento caida-moderada` (también `caida-leve`,
   `caida-grave`, `sos`, `obstaculo`). ✅ Notificación en el móvil y aviso en la app.

## 5. MQTT (app ⇄ broker ⇄ Raspberry)

Lo que ve el usuario: en el detalle del andador → **Resumen**, el *Control a distancia* (Sonar, Luz,
Recordar) muestra «Enviando al andador…» y después **«✓ El andador lo ha recibido»**; con datos
llegando, la etiqueta de los valores pasa a **En directo**. Nada de broker, Raspberry ni latencia.

Para la parte técnica (profesor): **Acerca de → pulsar 7 veces seguidas sobre la versión** →
*Diagnóstico técnico*:

| Prueba | ✅ Resultado |
|---|---|
| Estado | **Conectado** a `broker.hivemq.com`, prefijo `andatech` |
| Pasarela | **Raspberry Pi (pasarela) en línea** (si está encendida) |
| **Ping** | Latencia en milisegundos (respuesta `andatech/pong`) |
| Órdenes (Sonar, Luz ON/OFF) | Llega `ack` de la Raspberry |
| **Evento de prueba** (caída leve/moderada/grave o SOS) | La Raspberry lo guarda en Firestore → notificación + aviso en la lista |


**Seguridad (opcional, para enseñarlo):** con *MQTT Explorer* conectado a `broker.hivemq.com`, publica
en `andatech/andador01/cmd` el texto `{"cmd":"SONAR"}`. ✅ La Raspberry **no** obedece y responde en
`/ack` con `"ok": false, "error": "firma no válida"`. Solo valen las órdenes firmadas por la app con el
código de vinculación del andador. Una orden repetida, caducada (más de 5 min) o para otro andador
también se descarta.

## 6. Hardware del andador

Montaje, pines y cómo subir cada programa: **`firmware/README.md`**.

1. Orden de encendido: **Raspberry** (cable de red para Internet) → **M5Stack Basic** (crea la WiFi
   `AndaTech-M5`) → los **3 ESP32** → **CoreS3**. La Raspberry se une sola a la WiFi con la IP fija
   `192.168.4.200`. ✅ En la cabecera del Basic: **NUBE OK** y el punto verde (3 o más conectados).
2. Sensores: ✅ en el Basic, distancia, TEMP, HUMEDAD y la casilla **NOCHE/DIA**; en la app (Resumen
   del andador), los mismos valores y «Luz: Apagada · de día».
3. **Luz automática**: tapa el fotodiodo (o escribe `noche` en el monitor serie del ESP32 nº 1) y pasa
   la mano por delante del HC-SR04 del ESP32 nº 1. ✅ Se encienden las luces 60 s; la casilla del Basic
   pone NOCHE · ON.
4. Desde la app, en el **Control a distancia** del andador: **Luz**, **Sonar** y **Recordar**.
   ✅ Luces encendidas/apagadas, el Basic pita 5 s, el recordatorio aparece en la pantalla del Basic,
   y en la app «✓ El andador lo ha recibido».
5. **Caída** con el CoreS3 (tumba el andador más de 55° durante 1 s). ✅ Pantalla roja en el CoreS3 y
   en el Basic, notificación «Caída …» en el móvil y, en el aviso, la **foto**.
6. **ESTOY BIEN**: en el CoreS3 mantén pulsado el botón blanco 2 s (se rellena de verde).
   ✅ Se apaga la alarma del Basic y en la app el aviso queda **Atendido · La persona, desde la
   pantalla del andador**. (También valen el botón **B** del Basic o «Marcar como atendido» en la app,
   que apaga la alarma del andador.)
7. Botón **SOS** (ESP32 nº 2). ✅ Alarma en el Basic y aviso SOS urgente en la app.
8. Estado de la Raspberry en el navegador: **http://raspigrupo2.local:5000** ✅ el andador con sus
   valores y los contadores de mensajes.

## 7. Si algo falla

| Problema | Solución |
|---|---|
| `resource style/AndaTech not found` | Copia antigua: usa esta carpeta / el zip nuevo |
| Gradle no sincroniza | Internet; **File → Sync Project with Gradle Files**; usar el JDK de Android Studio |
| Google: «Error de configuración» | Comprueba que se compila con la clave del proyecto (`app/andatech-debug.keystore`); su SHA-1 `9F:3E:99:…:E3:31` está en Firebase |
| Facebook: «la app no está disponible / no activa» | La cuenta no tiene rol en la app de Meta → añadirla como **Evaluador** (punto 2) |
| Facebook: «Invalid key hash» | Añadir en Meta (Configuración de la app → Básica → Android) el hash que muestra el error |
| El andador no recibe las órdenes | La app ya prueba sola el puerto cifrado 8883 si la red bloquea el 1883 (p. ej. eduroam). Si sigue sin ir, prueba con datos móviles; en la Raspberry, `puerto = 8883` en `config.ini` |
| Orden «no aceptada / firma no válida» | El código del andador cambió: abre el andador en la app y espera 1 minuto (la Raspberry lo relee) |
| Raspberry «Firebase ERROR» | Falta `credenciales.json` o la hora de la Raspberry es incorrecta |
| No llegan notificaciones | Permitir notificaciones a AndaTech y quitarle el ahorro de batería |
