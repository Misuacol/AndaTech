#!/usr/bin/env python3
"""
==============================================================================================
 AndaTech · PASARELA RASPBERRY PI
==============================================================================================
 Une los dispositivos del andador (ESP32 / M5Stack) con la nube y con la app:

   ESP32 / M5Stack ──MQTT local──┐                     ┌── Cloud Firestore (estado, avisos,
   ESP32 / M5Stack ──UDP─────────┤                     │   estadísticas, recorrido)
   CoreS3 (foto) ──HTTP POST─────┤──► RASPBERRY PI ───►├── Firebase Storage (fotos de caídas)
   GPS (UART) / GPIO / cámara ───┘                     └── MQTT en la nube ◄──► APP ANDROID
                                                           (telemetría en directo, órdenes,
                                                            ping, presencia de la pasarela)

 Red del andador (firmware actual): el M5Stack Basic crea la WiFi "AndaTech-M5"
 (192.168.4.1) y reenvía por UDP 4210 a la Raspberry todo lo que le llega de las placas
 (DIST, AMB, NOCHE, LUZ, INC, GIRO, CAIDA, SOS, ATENDIDA). La Raspberry le manda "PASARELA;1"
 cada 3 s (así aprende su IP; 1 = llega a Firebase) y las órdenes de la app: "APP_LUZ;1/0",
 "APP_SONAR", "APP_RECORDATORIO;texto" y "APP_ATENDIDA".
 El CoreS3 envía además CAIDA y ATENDIDA;CORES3 directamente a 192.168.4.200:4210 (no depende
 del Basic) y sube la foto de la caída por HTTP a http://192.168.4.200:5000/foto.

 Topics (prefijo configurable, por defecto "andatech"):
   {p}/{id}/telemetria   ← sensores (JSON)                {p}/{id}/estado   → último estado (retenido)
   {p}/{id}/evento       ← caída, SOS, obstáculo…         {p}/{id}/alerta   → aviso ya guardado
   {p}/{id}/cmd          ← órdenes de la app              {p}/{id}/ack      → confirmación de orden
   {p}/ping              ← medida de latencia             {p}/pong          → respuesta
   {p}/pasarela/estado   → "online"/"offline" (retenido + último deseo)
   andatech/andador1     ← formato antiguo del Sprint 2 (se sigue aceptando)

 Uso:
   python3 andatech_pasarela.py                     (usa config.ini)
   python3 andatech_pasarela.py --sin-firebase      (pruebas sin credenciales)
   python3 andatech_pasarela.py --qr                (muestra el QR para vincular el andador)
==============================================================================================
"""
import argparse
import configparser
import datetime as dt
import hashlib
import hmac
import html
import ipaddress
import json
import logging
import math
import os
import queue
import random
import re
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import paho.mqtt.client as mqtt

from almacen import SERVIDOR, Fecha, FirestoreAlmacen, Incremento, MemoriaAlmacen, Punto, data_url

VERSION = "3.0"
log = logging.getLogger("pasarela")
ID_VALIDO = re.compile(r"^[A-Za-z0-9_-]{3,40}$")

# ============================================================================ utilidades


def ahora_ms():
    return int(time.time() * 1000)


def clave_dia(momento=None):
    return (momento or dt.datetime.now()).strftime("%Y-%m-%d")


def medianoche_local():
    hoy = dt.datetime.now().astimezone()
    return hoy.replace(hour=0, minute=0, second=0, microsecond=0)


def numero(v):
    if v is None or isinstance(v, bool):
        return None
    try:
        x = float(str(v).replace(",", "."))
        return None if math.isnan(x) else x
    except (TypeError, ValueError):
        return None


def booleano(v):
    if isinstance(v, bool):
        return v
    if v is None:
        return None
    t = str(v).strip().lower()
    if t in ("1", "true", "on", "si", "sí", "encendida", "encendido", "yes"):
        return True
    if t in ("0", "false", "off", "no", "apagada", "apagado"):
        return False
    return None


def distancia_m(lat1, lon1, lat2, lon2):
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def gravedad_por_pico(g):
    """Mismos umbrales que el firmware del CoreS3: LEVE < 2 g · MODERADA 2-4 g · GRAVE >= 4 g."""
    if g is None:
        return None
    if g >= 4.0:
        return "GRAVE"
    if g >= 2.0:
        return "MODERADA"
    return "LEVE"


def normalizar_gravedad(texto):
    """El firmware dice FUERTE; algunos textos dicen SUAVE o MEDIA. La app usa LEVE/MODERADA/GRAVE."""
    if not texto:
        return None
    t = str(texto).strip().upper()
    if t in ("LEVE", "SUAVE", "BAJA", "LOW"):
        return "LEVE"
    if t in ("MODERADA", "MEDIA", "MEDIO", "MEDIUM"):
        return "MODERADA"
    if t in ("GRAVE", "FUERTE", "ALTA", "SEVERA", "HIGH"):
        return "GRAVE"
    if t == "INFO":
        return "INFO"
    return None


def tipo_desde_texto(texto):
    t = (texto or "").lower()
    if "caid" in t or "caíd" in t or "fall" in t:
        return "CAIDA"
    if "sos" in t or "emergen" in t or "boton" in t or "botón" in t or "panico" in t:
        return "SOS"
    if "obst" in t or "escal" in t:
        return "OBSTACULO"
    if "temp" in t or "calor" in t or "frio" in t or "frío" in t:
        return "TEMPERATURA"
    if "bater" in t:
        return "BATERIA"
    if "zona" in t:
        return "ZONA"
    return "INFO"


TIPOS = {"CAIDA", "SOS", "OBSTACULO", "TEMPERATURA", "BATERIA", "ZONA", "CONEXION", "INACTIVIDAD", "NOTA", "INFO"}

TITULOS = {
    ("CAIDA", "LEVE"): ("Caída leve", "El andador ha detectado una caída leve. Comprueba que todo está bien."),
    ("CAIDA", "MODERADA"): ("Caída moderada", "Caída con impacto moderado. Conviene llamar o acercarse."),
    ("CAIDA", "GRAVE"): ("Caída grave", "¡Caída con impacto fuerte! Llama o acude cuanto antes."),
    ("SOS", None): ("Botón SOS pulsado", "Se ha pulsado el botón rojo de emergencia del andador."),
    ("OBSTACULO", None): ("Obstáculo cercano", "El sensor de proximidad ha detectado un obstáculo o escalón."),
    ("TEMPERATURA", None): ("Temperatura extrema", "La temperatura ambiente está fuera del rango seguro."),
    ("BATERIA", None): ("Batería baja", "La batería del andador se está agotando. Ponlo a cargar."),
    ("ZONA", None): ("Fuera de la zona segura", "El andador ha salido de la zona segura configurada."),
    ("CONEXION", None): ("Andador sin conexión", "El andador ha dejado de enviar datos."),
    ("INACTIVIDAD", None): ("Inactividad prolongada", "No se detecta movimiento desde hace un buen rato."),
    ("INFO", None): ("Aviso del andador", ""),
}


def textos_por_defecto(tipo, gravedad):
    return TITULOS.get((tipo, gravedad)) or TITULOS.get((tipo, None)) or TITULOS[("INFO", None)]


# ============================================================================ configuración

PREDETERMINADA = """
[general]
andador_id = andador01
nombre = Andador 1
codigo =
prefijo = andatech
topic_antiguo = andatech/andador01
crear_andadores_desde_nube = false

[mqtt_local]
activar = true
host = localhost
puerto = 1883
usuario =
clave =

[mqtt_nube]
activar = true
host = broker.hivemq.com
puerto = 1883
tls = false
usuario =
clave =

[firebase]
credenciales = credenciales.json
bucket =

[intervalos]
firestore_s = 10
lectura_s = 300
lectura_andando_s = 60

[alertas]
temp_max = 32
temp_min = 12
bateria_baja = 20
obstaculo_cm = 50
obstaculo_espera_s = 300
inactividad_min = 120
inactividad_desde = 9
inactividad_hasta = 21
sin_datos_min = 3

[ubicacion]
lat =
lon =
gps_puerto =
gps_baudios = 9600

[udp]
escuchar = true
puerto_escucha = 4210
puerto_ordenes = 4211
difusion = 255.255.255.255
destinos =
central = 192.168.4.1
puerto_central = 4210
latido_s = 3
# Solo se aceptan mensajes UDP y fotos (POST /foto) que vengan de estas redes
redes_permitidas = 192.168.4.0/24, 127.0.0.0/8

[http]
activar = true
puerto = 5000

[gpio]
activar = true
zumbador = 18
led = 23

[camara]
camara_pi = false
espera_s = 15
comando = rpicam-still -n -t 800 --width 800 --height 600 -o {salida}
"""


class Config:
    def __init__(self, ruta):
        self.ruta = ruta
        self.cp = configparser.ConfigParser()
        self.cp.read_string(PREDETERMINADA)
        if ruta and os.path.exists(ruta):
            self.cp.read(ruta, encoding="utf-8")
            log.info("Configuración: %s", ruta)
        else:
            log.warning("No existe %s: se usan los valores por defecto", ruta)

    def txt(self, s, k):
        return self.cp.get(s, k, fallback="").strip()

    def ent(self, s, k):
        return self.cp.getint(s, k)

    def dec(self, s, k):
        v = self.txt(s, k)
        return float(v) if v else None

    def si(self, s, k):
        return self.cp.getboolean(s, k)

    def guardar_codigo(self, codigo):
        """Guarda el código de vinculación generado para que el QR no cambie."""
        self.cp.set("general", "codigo", codigo)
        if not self.ruta:
            return
        try:
            existente = configparser.ConfigParser()
            if os.path.exists(self.ruta):
                existente.read(self.ruta, encoding="utf-8")
            if not existente.has_section("general"):
                existente.add_section("general")
            existente.set("general", "codigo", codigo)
            with open(self.ruta, "w", encoding="utf-8") as f:
                existente.write(f)
        except OSError as e:
            log.warning("No se pudo guardar el código en %s: %s", self.ruta, e)


def nuevo_codigo():
    alfabeto = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   # sin 0/O ni 1/I para leerlo sin errores
    return "".join(random.SystemRandom().choice(alfabeto) for _ in range(6))


def firma_mqtt(clave, tema, t, n, *campos):
    """HMAC-SHA256 (hex) de "tema|t|n|campo1|campo2…" con el código de vinculación del andador.
    La app firma igual (util/FirmaMqtt.java): solo quien conoce el código puede dar órdenes."""
    base = "|".join([tema, str(t), str(n)] + ["" if c is None else str(c) for c in campos])
    return hmac.new(clave.encode("utf-8"), base.encode("utf-8"), hashlib.sha256).hexdigest()


def firma_texto(clave, tema, cuerpo):
    """Firma de un mensaje que publica la Raspberry en la nube (estado, alerta, ack): HMAC-SHA256 de
    "tema|texto". Se añade al final como ,"firma":"…"} y la app la comprueba antes de fiarse."""
    return hmac.new(clave.encode("utf-8"), (tema + "|" + cuerpo).encode("utf-8"), hashlib.sha256).hexdigest()


def enlace_qr(andador_id, codigo):
    return "andatech://andador/%s?codigo=%s" % (andador_id, codigo)


# ============================================================================ actuadores (GPIO)


class Actuadores:
    """Zumbador y LED conectados a la Raspberry Pi (opcionales, con gpiozero)."""

    def __init__(self, cfg: Config):
        self.zumbador = self.led = None
        if not cfg.si("gpio", "activar"):
            return
        try:
            from gpiozero import LED, Buzzer
            self.zumbador = Buzzer(cfg.ent("gpio", "zumbador"))
            self.led = LED(cfg.ent("gpio", "led"))
            log.info("GPIO listo: zumbador GPIO%s · LED GPIO%s", cfg.txt("gpio", "zumbador"), cfg.txt("gpio", "led"))
        except Exception as e:
            log.info("GPIO no disponible (%s): se simulan los actuadores", e.__class__.__name__)

    def pitar(self, veces=3):
        log.info("🔊 Zumbador: %d pitidos", veces)
        if self.zumbador:
            self.zumbador.beep(on_time=0.15, off_time=0.15, n=veces, background=True)

    def alarma(self, segundos=8):
        log.info("🚨 Alarma local %d s", segundos)
        if self.zumbador:
            self.zumbador.beep(on_time=0.3, off_time=0.2, n=max(1, int(segundos / 0.5)), background=True)
        if self.led:
            self.led.blink(on_time=0.25, off_time=0.25, n=max(1, int(segundos / 0.5)), background=True)

    def luz(self, encendida):
        log.info("💡 LED de la Raspberry %s", "ON" if encendida else "OFF")
        if self.led:
            (self.led.on if encendida else self.led.off)()


# ============================================================================ GPS por UART


class GpsUart(threading.Thread):
    """Lee frases NMEA ($GPRMC / $GNRMC) de un GPS conectado al UART de la Raspberry Pi."""

    def __init__(self, puerto, baudios):
        super().__init__(daemon=True, name="gps")
        self.puerto, self.baudios = puerto, baudios
        self.fijo = None   # (lat, lon, time)

    @staticmethod
    def _coordenada(valor, hemisferio):
        if not valor:
            return None
        grados = int(float(valor) / 100)
        minutos = float(valor) - grados * 100
        r = grados + minutos / 60.0
        return -r if hemisferio in ("S", "W") else r

    def run(self):
        try:
            import serial
        except ImportError:
            log.warning("pyserial no instalado: GPS desactivado")
            return
        while True:
            try:
                with serial.Serial(self.puerto, self.baudios, timeout=2) as s:
                    log.info("GPS leyendo %s a %d baudios", self.puerto, self.baudios)
                    while True:
                        linea = s.readline().decode("ascii", errors="ignore").strip()
                        if linea[3:6] == "RMC":
                            p = linea.split(",")
                            if len(p) > 6 and p[2] == "A":   # A = posición válida
                                lat = self._coordenada(p[3], p[4])
                                lon = self._coordenada(p[5], p[6])
                                if lat is not None and lon is not None:
                                    self.fijo = (lat, lon, time.time())
            except Exception as e:
                log.warning("GPS: %s (reintento en 10 s)", e)
                time.sleep(10)

    def posicion(self, max_edad=120):
        if self.fijo and time.time() - self.fijo[2] < max_edad:
            return self.fijo[0], self.fijo[1]
        return None


# ============================================================================ MQTT


class ClienteMqtt:
    """Un cliente MQTT (local o nube) con último deseo y reconexión automática."""

    def __init__(self, nombre, cfg: Config, seccion, pasarela):
        self.nombre = nombre
        self.pasarela = pasarela
        self.host = cfg.txt(seccion, "host")
        self.puerto = cfg.ent(seccion, "puerto")
        self.prefijo = pasarela.prefijo
        self.conectado = False
        ident = "andatech-pasarela-%s-%s" % (socket.gethostname()[:12], nombre)
        if hasattr(mqtt, "CallbackAPIVersion"):   # paho-mqtt 2.x
            self.c = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=ident, clean_session=True)
        else:                                     # paho-mqtt 1.x (apt de Raspberry Pi OS)
            self.c = mqtt.Client(client_id=ident, clean_session=True)
        usuario = cfg.txt(seccion, "usuario")
        if usuario:
            self.c.username_pw_set(usuario, cfg.txt(seccion, "clave"))
        if self.puerto == 8883 or (cfg.cp.has_option(seccion, "tls") and cfg.si(seccion, "tls")):
            self.c.tls_set()    # MQTT cifrado (TLS) con los certificados del sistema
        self.c.will_set(self.prefijo + "/pasarela/estado", self._presencia("offline"), qos=1, retain=True)
        self.c.on_connect = self._al_conectar
        self.c.on_disconnect = self._al_desconectar
        self.c.on_message = self._al_mensaje
        self.c.reconnect_delay_set(1, 30)

    def _presencia(self, estado):
        return json.dumps({"estado": estado, "host": socket.gethostname(), "version": VERSION, "t": ahora_ms()})

    def arrancar(self):
        try:
            self.c.connect_async(self.host, self.puerto, keepalive=30)
            self.c.loop_start()
            log.info("MQTT %s → %s:%d", self.nombre, self.host, self.puerto)
        except Exception as e:
            log.error("MQTT %s no arranca: %s", self.nombre, e)

    def parar(self):
        try:
            if self.conectado:
                self.c.publish(self.prefijo + "/pasarela/estado", self._presencia("offline"), qos=1, retain=True).wait_for_publish(2)
            self.c.disconnect()
            self.c.loop_stop()
        except Exception:
            pass

    def _al_conectar(self, cliente, userdata, flags, rc, properties=None):
        codigo = getattr(rc, "value", rc)
        if codigo != 0:
            log.error("MQTT %s rechazó la conexión (código %s)", self.nombre, rc)
            return
        self.conectado = True
        p = self.prefijo
        temas = [(p + "/+/telemetria", 0), (p + "/+/evento", 1), (p + "/+/cmd", 1), (p + "/ping", 0)]
        antiguo = self.pasarela.cfg.txt("general", "topic_antiguo")
        if antiguo:
            temas.append((antiguo, 1))
        cliente.subscribe(temas)
        cliente.publish(p + "/pasarela/estado", self._presencia("online"), qos=1, retain=True)
        log.info("MQTT %s conectado y suscrito (%s)", self.nombre, ", ".join(t for t, _ in temas))

    def _al_desconectar(self, cliente, userdata, *args):
        self.conectado = False
        log.warning("MQTT %s desconectado (reintentando…)", self.nombre)

    def _al_mensaje(self, cliente, userdata, msg):
        try:
            self.pasarela.recibir_mqtt(self, msg.topic, msg.payload.decode("utf-8", errors="replace"), msg.retain)
        except Exception:
            log.exception("Error procesando %s", msg.topic)

    def publicar(self, tema, datos, qos=0, retener=False):
        if not self.conectado:
            return False
        texto = datos if isinstance(datos, str) else json.dumps(datos, ensure_ascii=False)
        self.c.publish(tema, texto, qos=qos, retain=retener)
        return True


# ============================================================================ estado en memoria


class EstadoAndador:
    def __init__(self, aid):
        self.id = aid
        self.doc = None                  # copia del documento de Firestore
        self.doc_leido = 0.0
        self.existe = None
        self.visto = 0.0                 # última telemetría
        self.valores = {}                # temperatura, humedad, bateria, luz…
        self.andando = None
        self.ultima_actividad = time.time()
        self.seg_andando_pendientes = 0.0
        self.ultimo_volcado = 0.0
        self.volcado_forzado = True
        self.ultima_lectura = 0.0
        self.ultimo_mqtt = 0.0
        self.ubicacion = None            # (lat, lon, fuente)
        self.ubicacion_escrita = None    # (lat, lon, time)
        self.hoy = None                  # día de "hoy" en el documento
        self.temp_max = self.temp_min = None
        self.alertas = set()             # TEMP, BAT, ZONA, OFFLINE, INACT
        self.ultimo_obstaculo = 0.0
        self.ultima_caida = None         # (evento_id, time, gravedad)
        self.ultima_caida_udp = 0.0      # para no repetir el aviso que el CoreS3 envía cada segundo
        self.ultimo_sos_udp = 0.0        # el ESP32 manda cada SOS dos veces (por si se pierde uno)
        self.ignorar_caidas_hasta = 0.0  # justo después de atender una caída llegan copias rezagadas
        self.ultima_alarma_id = None     # última caída o SOS (el botón B del central la marca atendida)


# ============================================================================ pasarela


class Pasarela:
    def __init__(self, cfg: Config, almacen):
        self.cfg = cfg
        self.almacen = almacen
        self.prefijo = cfg.txt("general", "prefijo") or "andatech"
        self.id_defecto = cfg.txt("general", "andador_id") or "andador01"
        # Andadores cuyas placas están conectadas a ESTA Raspberry: solo para ellos se aceptan
        # órdenes y avisos que llegan por el broker público (si no, cualquiera que creara un
        # andador en la app podría hacer sonar el nuestro con órdenes firmadas con SU código).
        self.propios = {self.id_defecto}
        self.andadores = {}
        self.cerrojo = threading.RLock()
        self.trabajos = queue.Queue()
        self.vistos = {}                 # anti-duplicados
        self.nonces = {}                 # firmas ya usadas (contra repeticiones)
        self.redes = []
        for red in (self.cfg.txt("udp", "redes_permitidas") or "").split(","):
            if red.strip():
                try:
                    self.redes.append(ipaddress.ip_network(red.strip(), strict=False))
                except ValueError:
                    log.warning("Red no válida en redes_permitidas: %s", red)
        self.parada = threading.Event()
        self.actuadores = Actuadores(cfg)
        self.gps = None
        self.local = ClienteMqtt("local", cfg, "mqtt_local", self) if cfg.si("mqtt_local", "activar") else None
        self.nube = ClienteMqtt("nube", cfg, "mqtt_nube", self) if cfg.si("mqtt_nube", "activar") else None
        self.contadores = {"telemetrias": 0, "eventos": 0, "ordenes": 0, "fotos": 0, "errores": 0}
        self.firebase_ok = False         # se envía al M5Stack central en el latido "PASARELA;1/0"

    # ------------------------------------------------------------------ arranque / parada
    def arrancar(self):
        threading.Thread(target=self._trabajador, daemon=True, name="firestore").start()
        threading.Thread(target=self._vigilante, daemon=True, name="vigilante").start()
        if self.cfg.txt("ubicacion", "gps_puerto"):
            self.gps = GpsUart(self.cfg.txt("ubicacion", "gps_puerto"), self.cfg.ent("ubicacion", "gps_baudios"))
            self.gps.start()
        if self.cfg.si("udp", "escuchar"):
            threading.Thread(target=self._escuchar_udp, daemon=True, name="udp").start()
        if self.cfg.txt("udp", "central"):
            threading.Thread(target=self._latido_central, daemon=True, name="latido").start()
        if self.cfg.si("http", "activar"):
            iniciar_http(self, self.cfg.ent("http", "puerto"))
        for c in (self.local, self.nube):
            if c:
                c.arrancar()
        self._asegurar_andador(self.id_defecto, permitir_crear=True)

    def parar(self):
        self.parada.set()
        for c in (self.local, self.nube):
            if c:
                c.parar()

    # ------------------------------------------------------------------ cola de escrituras
    def encolar(self, descripcion, funcion):
        self.trabajos.put((descripcion, funcion, 0))

    def _trabajador(self):
        while True:
            descripcion, funcion, intentos = self.trabajos.get()
            try:
                funcion()
                self.firebase_ok = not isinstance(self.almacen, MemoriaAlmacen)
            except Exception as e:
                self.firebase_ok = False
                if intentos < 2 and "NotFound" not in e.__class__.__name__:
                    log.warning("Reintentando «%s» (%s)", descripcion, e)
                    time.sleep(2 * (intentos + 1))
                    self.trabajos.put((descripcion, funcion, intentos + 1))
                else:
                    self.contadores["errores"] += 1
                    log.error("No se pudo «%s»: %s", descripcion, e)

    def esperar_cola(self, tiempo=10):
        fin = time.time() + tiempo
        while not self.trabajos.empty() and time.time() < fin:
            time.sleep(0.1)
        time.sleep(0.3)

    # ------------------------------------------------------------------ andadores
    def _asegurar_andador(self, aid, permitir_crear):
        """Devuelve el estado en memoria del andador (y crea su documento si no existe)."""
        with self.cerrojo:
            e = self.andadores.get(aid)
            if e and e.existe:
                return e
            if e is None:
                e = EstadoAndador(aid)
                self.andadores[aid] = e
        if e.existe is None or (not e.existe and permitir_crear):
            try:
                doc = self.almacen.leer_andador(aid)
            except Exception as ex:
                log.warning("No se pudo leer el andador %s: %s", aid, ex)
                self.firebase_ok = False
                doc = None
                e.existe = None
                return e
            self.firebase_ok = not isinstance(self.almacen, MemoriaAlmacen)
            if doc is not None:
                e.doc, e.existe, e.doc_leido = doc, True, time.time()
                e.hoy = (doc.get("hoy") or {}).get("dia")
                log.info("Andador %s cargado (cuidadores: %d)", aid, len(doc.get("cuidadores", [])))
            elif permitir_crear:
                self._crear_andador(e)
            else:
                e.existe = False
        return e

    def _crear_andador(self, e):
        """Andador nuevo SIN DUEÑO: el primer cuidador lo vinculará leyendo su QR."""
        if e.id == self.id_defecto:
            codigo = self.cfg.txt("general", "codigo")
            if not codigo:
                codigo = nuevo_codigo()
                self.cfg.guardar_codigo(codigo)
            nombre = self.cfg.txt("general", "nombre") or "Andador " + e.id
        else:
            codigo, nombre = nuevo_codigo(), "Andador " + e.id
        datos = {
            "nombre": nombre, "modelo": "AndaTech", "codigoVinculacion": codigo,
            "propietario": "", "cuidadores": [], "fechaAlta": SERVIDOR, "origen": "pasarela",
            "estadisticas": {"caidas": 0, "caidasLeves": 0, "caidasModeradas": 0, "caidasGraves": 0,
                             "sos": 0, "obstaculos": 0, "segundosAndando": 0},
            "hoy": {"dia": clave_dia(), "segundosAndando": 0, "caidas": 0},
            "zonaSegura": {"activa": False, "radio": 300},
        }
        self.almacen.crear_andador(e.id, datos)
        e.doc, e.existe, e.doc_leido, e.hoy = {"nombre": nombre, "cuidadores": [], "codigoVinculacion": codigo}, True, time.time(), clave_dia()
        log.warning("Andador NUEVO %s creado sin dueño. Vincúlalo en la app con el QR: %s", e.id, enlace_qr(e.id, codigo))

    def _refrescar_doc(self, e, forzar=False):
        if not e.existe or (not forzar and time.time() - e.doc_leido < 60):
            return
        try:
            doc = self.almacen.leer_andador(e.id)
            if doc is None:
                log.warning("El andador %s se ha borrado en Firestore", e.id)
                e.existe, e.doc = None, None
                return
            e.doc, e.doc_leido = doc, time.time()
        except Exception as ex:
            log.debug("Refresco de %s fallido: %s", e.id, ex)

    # ------------------------------------------------------------------ entrada MQTT
    def recibir_mqtt(self, cliente, tema, texto, retenido):
        if retenido and tema.endswith("/cmd"):
            return   # una orden retenida antigua no se vuelve a ejecutar
        firma = hashlib.sha1((tema + "|" + texto).encode()).hexdigest()
        ahora = time.time()
        with self.cerrojo:
            if ahora - self.vistos.get(firma, 0) < 4:
                return   # el mismo mensaje llegó por los dos brokers
            self.vistos[firma] = ahora
            if len(self.vistos) > 500:
                self.vistos = {k: v for k, v in self.vistos.items() if ahora - v < 30}
        datos = self._json(texto)
        desde_nube = cliente is self.nube
        antiguo = self.cfg.txt("general", "topic_antiguo")
        if antiguo and tema == antiguo:
            if not desde_nube:   # formato del Sprint 2: solo desde el broker local
                self._formato_antiguo(datos or {}, texto)
            return
        partes = tema.split("/")
        if partes[0] != self.prefijo:
            return
        if tema == self.prefijo + "/ping":
            respuesta = dict(datos or {})
            respuesta.update({"pasarela": socket.gethostname(), "tPasarela": ahora_ms()})
            cliente.publicar(self.prefijo + "/pong", respuesta)
            return
        if len(partes) != 3:
            return
        aid, clase = partes[1], partes[2]
        if not ID_VALIDO.match(aid):
            log.debug("ID de andador no válido: %s", aid)
            return
        if desde_nube:
            # El broker de la nube es público: la telemetría solo se acepta de las placas (broker
            # local / UDP) y las órdenes y eventos tienen que venir firmados por la app.
            if clase == "telemetria":
                return
            if clase in ("cmd", "evento") and aid not in self.propios:
                log.debug("Ignorado %s: esta Raspberry no gestiona %s", tema, aid)
                return
            if clase in ("cmd", "evento") and not self._firma_valida(aid, tema, clase, datos):
                log.warning("🔒 Descartado %s: sin firma válida", tema)
                if clase == "cmd":
                    self.publicar_firmado(cliente, aid, "ack", {"cmd": (datos or {}).get("cmd"), "ok": False,
                                                                "error": "firma no válida", "t": ahora_ms()})
                return
        permitir = (not desde_nube) or self.cfg.si("general", "crear_andadores_desde_nube")
        if clase == "telemetria":
            if datos is not None:
                self.procesar_telemetria(aid, datos, permitir)
        elif clase == "evento":
            if datos is None:
                datos = {"tipo": tipo_desde_texto(texto), "titulo": texto[:100]}
            self.procesar_evento(aid, datos, permitir, origen=datos.get("origen") or ("app" if desde_nube else "andador"))
        elif clase == "cmd":
            self.procesar_orden(aid, datos or {"cmd": texto.strip().upper()}, cliente)

    def publicar_firmado(self, cliente, aid, clase, datos, qos=0, retener=False):
        """Publica en {prefijo}/{aid}/{clase}. En el broker público el texto va firmado con el código de
        vinculación: así nadie puede hacer creer a la app datos o confirmaciones falsas."""
        tema = "%s/%s/%s" % (self.prefijo, aid, clase)
        if cliente is not self.nube:
            return cliente.publicar(tema, datos, qos=qos, retener=retener)
        cuerpo = json.dumps(datos, separators=(",", ":"), default=str)     # solo ASCII
        clave = self._clave_andador(aid)
        if clave and cuerpo.endswith("}") and len(cuerpo) > 2:
            cuerpo = cuerpo[:-1] + ',"firma":"%s"}' % firma_texto(clave, tema, cuerpo)
        return cliente.publicar(tema, cuerpo, qos=qos, retener=retener)

    def _clave_andador(self, aid, refrescar=False):
        """Código de vinculación del andador (el que tienen sus cuidadores en la app)."""
        e = self._asegurar_andador(aid, False)
        if refrescar and e.existe and time.time() - (e.doc_leido or 0) > 20:
            try:
                doc = self.almacen.leer_andador(aid)
                if doc is not None:
                    e.doc, e.doc_leido = doc, time.time()
            except Exception as ex:
                log.debug("No se pudo releer %s: %s", aid, ex)
        clave = (e.doc or {}).get("codigoVinculacion") if e.existe else None
        if not clave and aid == self.id_defecto:
            clave = self.cfg.txt("general", "codigo")
        return clave

    def _firma_valida(self, aid, tema, clase, d):
        """Orden/aviso de la nube: HMAC-SHA256 con el código de vinculación, de hace menos de 5 min
        y con un número único (n) que no se haya usado ya (así no sirve reenviar uno capturado)."""
        if not isinstance(d, dict):
            return False
        firma, t, n = d.get("firma"), d.get("t"), d.get("n")
        if not (isinstance(firma, str) and isinstance(n, str) and isinstance(t, int)) or isinstance(t, bool):
            return False
        if len(firma) != 64 or not 4 <= len(n) <= 64:
            return False
        if abs(ahora_ms() - t) > 5 * 60 * 1000:      # más de 5 min de diferencia: caducada
            return False
        campos = (d.get("cmd"), d.get("texto")) if clase == "cmd" else (d.get("tipo"), d.get("gravedad"))
        recibida = firma.lower().encode("utf-8", errors="replace")
        for intento in range(2):                     # 2.º intento: el código pudo cambiar en la app
            clave = self._clave_andador(aid, refrescar=intento == 1)
            if clave and hmac.compare_digest(recibida, firma_mqtt(clave, tema, t, n, *campos).encode("ascii")):
                usado, ahora = aid + ":" + n, time.time()
                with self.cerrojo:
                    if usado in self.nonces:         # repetición de un mensaje ya aceptado
                        return False
                    self.nonces[usado] = ahora
                    if len(self.nonces) > 2000:
                        self.nonces = {k: v for k, v in self.nonces.items() if ahora - v < 600}
                return True
        return False

    def origen_permitido(self, ip):
        """UDP y fotos solo desde la red del andador (AndaTech-M5) o la propia Raspberry."""
        if not self.redes:
            return True
        try:
            direccion = ipaddress.ip_address(ip)
        except ValueError:
            return False
        return any(direccion in red for red in self.redes)

    @staticmethod
    def _json(texto):
        try:
            v = json.loads(texto)
            return v if isinstance(v, dict) else None
        except ValueError:
            return None

    def _formato_antiguo(self, d, texto):
        """Sprint 2: andatech/andador1 {"temperatura","humedad","bateria","es_alerta","titulo","descripcion"}"""
        aid = self.id_defecto
        self.procesar_telemetria(aid, d, True)
        if booleano(d.get("es_alerta")):
            titulo = d.get("titulo") or "Alerta"
            descripcion = d.get("descripcion") or ""
            tipo = d.get("tipo") or tipo_desde_texto(titulo + " " + descripcion)
            grav = normalizar_gravedad(d.get("gravedad"))
            if not grav:
                for palabra in re.findall(r"[A-Za-zÁÉÍÓÚáéíóú]+", (titulo + " " + descripcion).upper()):
                    grav = normalizar_gravedad(palabra)
                    if grav:
                        break
            self.procesar_evento(aid, {"tipo": tipo, "gravedad": grav, "titulo": titulo, "descripcion": descripcion,
                                       "picoG": d.get("picoG")}, True, origen="andador")

    # ------------------------------------------------------------------ telemetría
    ALIAS = {
        "temperatura": ("temperatura", "temp", "t_c", "temperature"),
        "humedad": ("humedad", "hum", "humidity"),
        "bateria": ("bateria", "bat", "battery", "bateria_pct"),
        "lux": ("lux", "luz_lux", "luminosidad", "light"),
        "distancia": ("distancia", "dist", "distancia_cm", "proximidad"),
        "inclinacion": ("inclinacion", "angulo", "grados", "pitch"),
        "giro": ("giro", "gyro", "velocidad_giro"),
    }

    def procesar_telemetria(self, aid, d, permitir_crear=True):
        e = self._asegurar_andador(aid, permitir_crear)
        if not e.existe:
            log.debug("Telemetría de %s ignorada (no existe y no se puede crear desde aquí)", aid)
            return
        self.contadores["telemetrias"] += 1
        ahora = time.time()
        valores = {}
        for clave, nombres in self.ALIAS.items():
            for n in nombres:
                if n in d and numero(d[n]) is not None:
                    valores[clave] = numero(d[n])
                    break
        luz = booleano(d.get("luz", d.get("led", d.get("luces"))))
        if luz is not None:
            valores["luz"] = luz
        noche = booleano(d.get("noche"))     # fotodiodo del ESP32 de luz ambiente
        if noche is not None:
            valores["noche"] = noche
        andando = booleano(d.get("andando", d.get("movimiento", d.get("caminando"))))
        if andando is None and "giro" in valores:
            andando = valores["giro"] > 15   # grados/s del giroscopio
        if andando is None and "pasos" in d and numero(d["pasos"]) is not None:
            anteriores = e.valores.get("pasos")
            valores["pasos"] = numero(d["pasos"])
            andando = anteriores is not None and valores["pasos"] > anteriores
        if andando is not None:
            valores["andando"] = andando
        if "bateria" in valores:
            valores["bateria"] = int(max(0, min(100, round(valores["bateria"]))))

        # Tiempo andando: se suma el intervalo desde la telemetría anterior (máx. 30 s)
        with self.cerrojo:
            if e.visto and e.andando:
                e.seg_andando_pendientes += min(30.0, ahora - e.visto)
            cambio_importante = (e.visto == 0 or ("luz" in valores and valores["luz"] != e.valores.get("luz"))
                                 or ("andando" in valores and valores["andando"] != e.andando))
            if "OFFLINE" in e.alertas:
                e.alertas.discard("OFFLINE")
                self._evento_sistema(e, "CONEXION", "INFO", "Andador conectado de nuevo",
                                     "El andador vuelve a enviar datos.")
            e.visto = ahora
            e.valores.update(valores)
            if andando is not None:
                e.andando = andando
            if andando:
                e.ultima_actividad = ahora
                e.alertas.discard("INACT")
            if cambio_importante:
                e.volcado_forzado = True
            t = valores.get("temperatura")
            if t is not None:
                e.temp_max = t if e.temp_max is None else max(e.temp_max, t)
                e.temp_min = t if e.temp_min is None else min(e.temp_min, t)

        # Ubicación: GPS del andador → GPS por UART de la Raspberry → ubicación configurada
        lat, lon = numero(d.get("lat", d.get("latitud"))), numero(d.get("lon", d.get("lng", d.get("longitud"))))
        if lat is not None and lon is not None and (lat, lon) != (0.0, 0.0):
            e.ubicacion = (lat, lon, "gps")
        elif self.gps and self.gps.posicion():
            p = self.gps.posicion()
            e.ubicacion = (p[0], p[1], "gps")
        elif self.cfg.dec("ubicacion", "lat") is not None and self.cfg.dec("ubicacion", "lon") is not None and e.ubicacion is None:
            e.ubicacion = (self.cfg.dec("ubicacion", "lat"), self.cfg.dec("ubicacion", "lon"), "config")

        self._publicar_estado(e)
        self._comprobar_alertas(e)
        if e.volcado_forzado or ahora - e.ultimo_volcado >= self.cfg.ent("intervalos", "firestore_s"):
            self._volcar(e)

    def _publicar_estado(self, e):
        """Último estado RETENIDO por MQTT: la app lo pinta al instante ("MQTT en directo")."""
        ahora = time.time()
        if ahora - e.ultimo_mqtt < 1.0:
            return
        e.ultimo_mqtt = ahora
        estado = {k: v for k, v in e.valores.items() if k != "pasos"}
        estado["t"] = ahora_ms()
        if self.nube:
            # broker público: firmado y sin posición (la ven los cuidadores en la app, desde Firestore)
            self.publicar_firmado(self.nube, e.id, "estado", estado, qos=0, retener=True)
        if self.local:
            if e.ubicacion:
                estado = dict(estado, lat=e.ubicacion[0], lon=e.ubicacion[1])
            self.publicar_firmado(self.local, e.id, "estado", estado, qos=0, retener=True)

    def _volcar(self, e):
        """Escribe en Firestore el estado, el tiempo andado y (de vez en cuando) una lectura."""
        ahora = time.time()
        with self.cerrojo:
            e.ultimo_volcado, e.volcado_forzado = ahora, False
            seg = int(e.seg_andando_pendientes)
            e.seg_andando_pendientes -= seg
            valores = dict(e.valores)
            ubic = e.ubicacion
            dia = clave_dia()
            dia_nuevo = e.hoy != dia
            e.hoy = dia
            tmax, tmin = e.temp_max, e.temp_min
        cambios = {"estado." + k: v for k, v in valores.items() if k in
                   ("temperatura", "humedad", "bateria", "luz", "lux", "noche", "distancia", "inclinacion", "andando")}
        cambios["estado.ultimaConexion"] = SERVIDOR
        if dia_nuevo:
            cambios["hoy"] = {"dia": dia, "segundosAndando": seg, "caidas": 0}
        elif seg:
            cambios["hoy.segundosAndando"] = Incremento(seg)
        if seg:
            cambios["estadisticas.segundosAndando"] = Incremento(seg)
        if ubic:
            anterior = e.ubicacion_escrita
            if (anterior is None or distancia_m(anterior[0], anterior[1], ubic[0], ubic[1]) > 5
                    or ahora - anterior[2] > 600):
                cambios["ubicacion"] = Punto(ubic[0], ubic[1])
                cambios["ubicacionFuente"] = ubic[2]
                cambios["ubicacionFecha"] = SERVIDOR
                e.ubicacion_escrita = (ubic[0], ubic[1], ahora)
        diario = {"dia": dia, "fecha": Fecha(medianoche_local())}
        if seg:
            diario["segundosAndando"] = Incremento(seg)
        if tmax is not None:
            diario["tempMax"], diario["tempMin"] = tmax, tmin
        self.encolar("estado de " + e.id, lambda: self.almacen.actualizar_andador(e.id, cambios))
        if len(diario) > 2:
            self.encolar("diario de " + e.id, lambda: self.almacen.fusionar_diario(e.id, dia, diario))
        intervalo = self.cfg.ent("intervalos", "lectura_andando_s" if e.andando else "lectura_s")
        if ahora - e.ultima_lectura >= intervalo:
            e.ultima_lectura = ahora
            lectura = {"fecha": SERVIDOR, "origen": "pasarela"}
            for k in ("temperatura", "humedad", "bateria", "distancia", "lux"):
                if k in valores:
                    lectura[k] = valores[k]
            if ubic:
                lectura["ubicacion"] = Punto(ubic[0], ubic[1])
            self.encolar("lectura de " + e.id, lambda: self.almacen.crear_lectura(e.id, lectura))

    # ------------------------------------------------------------------ alertas automáticas
    def _comprobar_alertas(self, e):
        a = self.cfg
        v = e.valores
        t = v.get("temperatura")
        if t is not None:
            if (t > a.dec("alertas", "temp_max") or t < a.dec("alertas", "temp_min")) and "TEMP" not in e.alertas:
                e.alertas.add("TEMP")
                self._evento_sistema(e, "TEMPERATURA", "MODERADA", "Temperatura extrema: %.1f °C" % t,
                                     "La temperatura está fuera del rango seguro (%.0f-%.0f °C)." % (a.dec("alertas", "temp_min"), a.dec("alertas", "temp_max")),
                                     {"temperatura": round(t, 1)})
            elif a.dec("alertas", "temp_min") + 1 < t < a.dec("alertas", "temp_max") - 1:
                e.alertas.discard("TEMP")
        b = v.get("bateria")
        if b is not None:
            umbral = a.dec("alertas", "bateria_baja")
            if b <= umbral and "BAT" not in e.alertas:
                e.alertas.add("BAT")
                self._evento_sistema(e, "BATERIA", "MODERADA" if b <= 10 else "LEVE", "Batería baja: %d %%" % b,
                                     "Pon a cargar el andador para que siga avisando.", {"bateria": b})
            elif b > umbral + 5:
                e.alertas.discard("BAT")
        dist = v.get("distancia")
        if dist is not None and 0 < dist < a.dec("alertas", "obstaculo_cm") \
                and time.time() - e.ultimo_obstaculo > a.dec("alertas", "obstaculo_espera_s"):
            e.ultimo_obstaculo = time.time()
            self.procesar_evento(e.id, {"tipo": "OBSTACULO", "gravedad": "LEVE", "distancia": dist,
                                        "titulo": "Obstáculo a %d cm" % dist}, True, origen="pasarela")
        # Zona segura (geofencing)
        zona = (e.doc or {}).get("zonaSegura") or {}
        if e.ubicacion and zona.get("activa") and zona.get("lat") is not None and zona.get("lon") is not None:
            radio = float(zona.get("radio") or 300)
            d = distancia_m(zona["lat"], zona["lon"], e.ubicacion[0], e.ubicacion[1])
            if d > radio and "ZONA" not in e.alertas:
                e.alertas.add("ZONA")
                self._evento_sistema(e, "ZONA", "GRAVE" if d > 2 * radio else "MODERADA", "Fuera de la zona segura",
                                     "El andador está a %d m del centro de la zona (radio %d m)." % (d, radio),
                                     {"distanciaZona": round(d - radio)})
            elif d < radio * 0.9 and "ZONA" in e.alertas:
                e.alertas.discard("ZONA")
                self._evento_sistema(e, "ZONA", "INFO", "Ha vuelto a la zona segura", "El andador vuelve a estar dentro de la zona.")

    def _evento_sistema(self, e, tipo, gravedad, titulo, descripcion, datos=None):
        d = {"tipo": tipo, "gravedad": gravedad, "titulo": titulo, "descripcion": descripcion}
        if datos:
            d.update(datos)
        self.procesar_evento(e.id, d, True, origen="pasarela")

    # ------------------------------------------------------------------ eventos
    CLAVES_DATOS = ("picoG", "fuerzaN", "inclinacion", "temperatura", "humedad", "bateria", "distancia",
                    "lux", "distanciaZona", "minutos", "dispositivo")

    def procesar_evento(self, aid, d, permitir_crear=True, origen="andador"):
        e = self._asegurar_andador(aid, permitir_crear)
        if not e.existe:
            log.info("Evento para %s ignorado: el andador no existe", aid)
            return None
        self._refrescar_doc(e)
        self.contadores["eventos"] += 1
        tipo = str(d.get("tipo") or tipo_desde_texto(d.get("titulo", ""))).upper()
        if tipo in ("CAÍDA", "FALL"):
            tipo = "CAIDA"
        if tipo not in TIPOS:
            tipo = "INFO"
        pico = numero(d.get("picoG", d.get("pico", d.get("g"))))
        gravedad = normalizar_gravedad(d.get("gravedad")) or (gravedad_por_pico(pico) if tipo == "CAIDA" else None)
        if not gravedad:
            gravedad = {"CAIDA": "MODERADA", "SOS": "GRAVE", "OBSTACULO": "LEVE"}.get(tipo, "INFO")
        titulo_def, desc_def = textos_por_defecto(tipo, gravedad)
        titulo = str(d.get("titulo") or titulo_def)[:120]
        descripcion = str(d.get("descripcion") or desc_def)[:1000]
        if d.get("prueba"):
            titulo = "[Prueba] " + titulo
        datos = {}
        for k in self.CLAVES_DATOS:
            if k in d and d[k] is not None:
                datos[k] = numero(d[k]) if numero(d[k]) is not None else d[k]
        if pico is not None:
            datos["picoG"] = round(pico, 2)
        doc = e.doc or {}
        persona = doc.get("persona") or {}
        evento = {
            "tipo": tipo, "gravedad": gravedad, "titulo": titulo, "descripcion": descripcion,
            "fecha": SERVIDOR, "leido": False, "atendido": False,
            "andadorId": aid, "andadorNombre": doc.get("nombre") or aid,
            "personaNombre": persona.get("nombre", ""),
            "cuidadores": list(doc.get("cuidadores") or []),
            "datos": datos, "origen": origen, "fotoUrl": "",
        }
        if e.ubicacion:
            evento["ubicacion"] = Punto(e.ubicacion[0], e.ubicacion[1])
        resultado = {"id": None, "listo": threading.Event()}

        def guardar():
            resultado["id"] = self.almacen.crear_evento(aid, evento)
            resultado["listo"].set()
            if tipo == "CAIDA":
                e.ultima_caida = (resultado["id"], time.time(), gravedad)
            if tipo in ("CAIDA", "SOS"):
                e.ultima_alarma_id = resultado["id"]
            log.info("📌 Aviso guardado %s/%s: %s (%s)", aid, resultado["id"], titulo, gravedad)
            aviso = {"id": resultado["id"], "tipo": tipo, "gravedad": gravedad, "titulo": titulo, "t": ahora_ms()}
            for c in (self.nube, self.local):
                if c:
                    self.publicar_firmado(c, aid, "alerta", aviso, qos=1)
            if d.get("prueba") or origen.startswith("app"):
                for c in (self.nube, self.local):
                    if c:
                        self.publicar_firmado(c, aid, "ack", {"evento": resultado["id"], "ok": True,
                                                              "estado": "guardado en Firestore", "t": ahora_ms()}, qos=1)

        self.encolar("aviso de " + aid, guardar)
        self._actualizar_estadisticas(e, tipo, gravedad, titulo)

        # Actuadores locales y cámara
        if tipo == "SOS" or (tipo == "CAIDA" and gravedad == "GRAVE"):
            self.actuadores.alarma()
        if tipo == "CAIDA" and self.cfg.si("camara", "camara_pi"):
            threading.Timer(self.cfg.ent("camara", "espera_s"), self._foto_camara_pi, args=(e,)).start()
        return resultado

    def _actualizar_estadisticas(self, e, tipo, gravedad, titulo):
        dia = clave_dia()
        cambios = {"ultimoEvento": {"tipo": tipo, "gravedad": gravedad, "titulo": titulo, "fecha": SERVIDOR}}
        diario = {"dia": dia, "fecha": Fecha(medianoche_local())}
        campo_grav = {"LEVE": "caidasLeves", "MODERADA": "caidasModeradas", "GRAVE": "caidasGraves"}.get(gravedad)
        if tipo == "CAIDA":
            cambios["estadisticas.caidas"] = Incremento(1)
            cambios["estadisticas.ultimaCaida"] = SERVIDOR
            diario["caidas"] = Incremento(1)
            if campo_grav:
                cambios["estadisticas." + campo_grav] = Incremento(1)
                diario[campo_grav] = Incremento(1)
            with self.cerrojo:
                dia_nuevo = e.hoy != dia
                e.hoy = dia
            if dia_nuevo:
                cambios["hoy"] = {"dia": dia, "segundosAndando": 0, "caidas": 1}
            else:
                cambios["hoy.caidas"] = Incremento(1)
        elif tipo == "SOS":
            cambios["estadisticas.sos"] = Incremento(1)
            diario["sos"] = Incremento(1)
        elif tipo == "OBSTACULO":
            cambios["estadisticas.obstaculos"] = Incremento(1)
            diario["obstaculos"] = Incremento(1)
        self.encolar("estadísticas de " + e.id, lambda: self.almacen.actualizar_andador(e.id, cambios))
        if len(diario) > 2:
            self.encolar("diario de " + e.id, lambda: self.almacen.fusionar_diario(e.id, dia, diario))

    # ------------------------------------------------------------------ fotos de las caídas
    def foto_recibida(self, aid, jpeg, cabeceras):
        """POST /foto del CoreS3 (cabeceras X-Gravedad, X-Pico-G, X-Fuerza-N, X-Inclinacion)."""
        self.contadores["fotos"] += 1
        e = self._asegurar_andador(aid, True)
        # Si el aviso de la caída acaba de llegar pero aún se está guardando, se espera un poco
        fin = time.time() + 10
        while e.ultima_caida and e.ultima_caida[0] is None and time.time() - e.ultima_caida[1] < 15 and time.time() < fin:
            time.sleep(0.2)
        ultima = e.ultima_caida
        if ultima and time.time() - ultima[1] < 180 and ultima[0]:
            eid = ultima[0]
        else:
            # La foto trae los datos de la caída: si el aviso no había llegado se crea ahora
            d = {"tipo": "CAIDA", "gravedad": cabeceras.get("X-Gravedad"), "picoG": cabeceras.get("X-Pico-G"),
                 "fuerzaN": cabeceras.get("X-Fuerza-N"), "inclinacion": cabeceras.get("X-Inclinacion"),
                 "dispositivo": "M5Stack CoreS3"}
            r = self.procesar_evento(aid, d, True, origen="andador")
            if r:
                r["listo"].wait(15)
            eid = r["id"] if r else None
        if not eid:
            return None
        self.encolar("foto de " + aid, lambda: self._guardar_foto(aid, eid, jpeg))
        return eid

    def _guardar_foto(self, aid, eid, jpeg):
        url = self.almacen.subir_foto("caidas/%s/%s.jpg" % (aid, eid), jpeg) or data_url(jpeg)
        if not url:
            log.warning("Foto demasiado grande para guardarla sin Storage (instala Pillow)")
            return
        self.almacen.actualizar_evento(aid, eid, {"fotoUrl": url})
        log.info("📷 Foto añadida al aviso %s/%s", aid, eid)

    def _foto_camara_pi(self, e):
        """Cámara de la Raspberry Pi (opcional): foto si el aviso aún no tiene la del CoreS3."""
        ultima = e.ultima_caida
        if not ultima or not ultima[0]:
            return
        salida = os.path.join(tempfile.gettempdir(), "andatech_caida.jpg")
        comando = self.cfg.txt("camara", "comando").format(salida=salida)
        if not shutil.which(comando.split()[0]):
            comando = comando.replace("rpicam-still", "libcamera-still")
        try:
            subprocess.run(comando.split(), check=True, timeout=20, capture_output=True)
            with open(salida, "rb") as f:
                jpeg = f.read()
            self.encolar("foto cámara Pi", lambda: self._guardar_foto(e.id, ultima[0], jpeg))
        except Exception as ex:
            log.warning("Cámara de la Raspberry no disponible: %s", ex)

    # ------------------------------------------------------------------ órdenes de la app
    ORDENES = {"SONAR", "LUZ_ON", "LUZ_OFF", "CAIDA_OK", "RECORDATORIO"}

    def procesar_orden(self, aid, d, cliente):
        orden = str(d.get("cmd", "")).upper().strip()
        if orden not in self.ORDENES:
            log.info("Orden desconocida para %s: %s", aid, orden)
            return
        self.contadores["ordenes"] += 1
        # el texto viaja por UDP como "RECORDATORIO;texto": sin ';' ni caracteres de control
        texto = re.sub(r"[;\x00-\x1f\x7f]", " ", str(d.get("texto") or "")).strip()[:60]
        # 1) a los ESP32 / M5Stack por UDP (mismo formato de texto que usa el firmware)
        mensaje = orden + (";" + texto if orden == "RECORDATORIO" and texto else "")
        enviado_udp = self.enviar_udp(mensaje)
        # el M5Stack Basic central tiene la pantalla y el altavoz, y manda en el ESP32 de luces
        if orden in ("LUZ_ON", "LUZ_OFF"):
            enviado_udp = self.enviar_central("APP_LUZ;%d" % (orden == "LUZ_ON")) or enviado_udp
        elif orden == "SONAR":
            enviado_udp = self.enviar_central("APP_SONAR") or enviado_udp
        elif orden == "RECORDATORIO":
            enviado_udp = self.enviar_central("APP_RECORDATORIO;" + texto) or enviado_udp
        elif orden == "CAIDA_OK":
            enviado_udp = self.enviar_central("APP_ATENDIDA") or enviado_udp
            if aid in self.andadores:
                self._caida_atendida(self.andadores[aid])
        # 2) a los dispositivos que escuchan MQTT en la red local
        if self.local:
            self.local.publicar("%s/%s/orden" % (self.prefijo, aid), {"cmd": orden, "texto": texto, "t": ahora_ms()}, qos=1)
        # 3) actuadores de la propia Raspberry Pi
        if orden == "SONAR":
            self.actuadores.pitar(5)
        elif orden in ("LUZ_ON", "LUZ_OFF"):
            self.actuadores.luz(orden == "LUZ_ON")
        elif orden == "RECORDATORIO":
            self.actuadores.pitar(2)
        log.info("➡️  Orden %s para %s (UDP %s)", mensaje, aid, "sí" if enviado_udp else "no")
        ack = {"cmd": orden, "ok": True, "via": "udp+mqtt" if enviado_udp else "mqtt", "pasarela": socket.gethostname(), "t": ahora_ms()}
        for c in (self.nube, self.local):
            if c:
                self.publicar_firmado(c, aid, "ack", ack, qos=1)

    def enviar_udp(self, mensaje):
        puerto = self.cfg.ent("udp", "puerto_ordenes")
        destinos = [x.strip() for x in self.cfg.txt("udp", "destinos").split(",") if x.strip()]
        destinos.append(self.cfg.txt("udp", "difusion") or "255.255.255.255")
        ok = False
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
                s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
                for ip in destinos:
                    try:
                        s.sendto(mensaje.encode("utf-8"), (ip, puerto))
                        ok = True
                    except OSError as e:
                        log.debug("UDP a %s: %s", ip, e)
        except OSError as e:
            log.warning("UDP no disponible: %s", e)
        return ok

    def enviar_central(self, mensaje):
        """Mensaje al M5Stack Basic central (red AndaTech-M5, 192.168.4.1:4210)."""
        ip = self.cfg.txt("udp", "central")
        if not ip:
            return False
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
                s.sendto(mensaje.encode("utf-8"), (ip, self.cfg.ent("udp", "puerto_central")))
            return True
        except OSError as e:
            log.debug("UDP al central %s: %s", ip, e)
            return False

    def _latido_central(self):
        """Cada 3 s "PASARELA;1" (o ";0" si no llega a Firebase): así el M5Stack central aprende
        la IP de la Raspberry y le reenvía todo lo que recibe de las placas."""
        espera = max(1, self.cfg.ent("udp", "latido_s"))
        while not self.parada.is_set():
            self.enviar_central("PASARELA;%d" % (1 if self.firebase_ok else 0))
            self.parada.wait(espera)

    # ------------------------------------------------------------------ UDP entrante
    def _escuchar_udp(self):
        puerto = self.cfg.ent("udp", "puerto_escucha")
        try:
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            s.bind(("", puerto))
        except OSError as e:
            log.warning("No se puede escuchar UDP en %d: %s", puerto, e)
            return
        log.info("UDP escuchando en el puerto %d", puerto)
        while not self.parada.is_set():
            try:
                datos, origen = s.recvfrom(2048)
                if not self.origen_permitido(origen[0]):
                    log.debug("UDP ignorado de %s (fuera de redes_permitidas)", origen[0])
                    continue
                self.procesar_udp(datos.decode("utf-8", errors="replace").strip(), origen[0])
            except Exception:
                log.exception("Error en UDP")

    def procesar_udp(self, texto, ip=""):
        """Mensajes de texto del firmware: CAIDA;pico;fuerza;grados · INC;grados;giro ·
        GIRO;REPOSO;bateria · SOS · DIST;cm · AMB;t;h · LUZ;0/1 · NOCHE;n;%;mov;auto ·
        ATENDIDA[;CORES3] · o un JSON de telemetría."""
        aid = self.id_defecto
        if texto.startswith("{"):
            d = self._json(texto) or {}
            aid = d.get("andador", aid)
            if "tipo" in d:
                self.procesar_evento(aid, d, True, origen="andador")
            else:
                self.procesar_telemetria(aid, d, True)
            return
        p = texto.split(";")
        clave = p[0].upper()
        if clave == "CAIDA" and len(p) >= 2:
            e = self._asegurar_andador(aid, True)
            ahora = time.time()
            if ahora < e.ignorar_caidas_hasta:
                return   # copia rezagada de una caída que ya se ha atendido
            if ahora - e.ultima_caida_udp < 60:
                # el CoreS3 repite el aviso cada segundo (y llega por el Basic y directo):
                # mientras siga llegando es la MISMA caída, aunque dure varios minutos
                e.ultima_caida_udp = ahora
                return
            e.ultima_caida_udp = ahora
            e.ultima_caida = (None, time.time(), None)
            self.procesar_evento(aid, {"tipo": "CAIDA", "picoG": p[1], "fuerzaN": p[2] if len(p) > 2 else None,
                                       "inclinacion": p[3] if len(p) > 3 else None, "dispositivo": "M5Stack CoreS3"},
                                 True, origen="andador")
        elif clave == "INC" and len(p) >= 2:
            self.procesar_telemetria(aid, {"inclinacion": p[1], "giro": p[2] if len(p) > 2 else None}, True)
        elif clave == "GIRO" and len(p) >= 3:
            self.procesar_telemetria(aid, {"bateria": p[2]}, True)
        elif clave == "SOS":
            e = self._asegurar_andador(aid, True)
            if time.time() - e.ultimo_sos_udp < 10:
                return   # copia del mismo SOS
            e.ultimo_sos_udp = time.time()
            self.procesar_evento(aid, {"tipo": "SOS"}, True, origen="andador")
        elif clave in ("OBST", "OBSTACULO", "DIST") and len(p) >= 2:
            self.procesar_telemetria(aid, {"distancia": p[1]}, True)
        elif clave == "AMB" and len(p) >= 3:
            self.procesar_telemetria(aid, {"temperatura": p[1], "humedad": p[2]}, True)
        elif clave == "LUZ" and len(p) >= 2:
            self.procesar_telemetria(aid, {"luz": p[1] == "1"}, True)
        elif clave == "NOCHE" and len(p) >= 2:
            # ESP32 con fotodiodo + HC-SR04: NOCHE;<noche>;<luz %>;<movimiento>;<luz automática>
            self.procesar_telemetria(aid, {"noche": p[1] == "1"}, True)
        elif clave == "ATENDIDA":
            self.alarma_atendida_en_andador(aid, p[1].upper() if len(p) > 1 else "")

    @staticmethod
    def _caida_atendida(e):
        """Los "CAIDA" que aún vengan de camino (5 s) no son una caída nueva; después, sí."""
        e.ignorar_caidas_hasta = time.time() + 5
        e.ultima_caida_udp = 0.0

    def alarma_atendida_en_andador(self, aid, origen=""):
        """Botón B del M5Stack central o "ESTOY BIEN" en la pantalla del CoreS3: la última
        caída o SOS queda como atendida (el CoreS3 lo manda por dos caminos; basta una vez)."""
        e = self._asegurar_andador(aid, False)
        if not e.existe:
            return
        self._caida_atendida(e)
        quien = "La persona, desde la pantalla del andador" if origen == "CORES3" else "Botón del andador"

        def marcar():
            eid = e.ultima_alarma_id
            if not eid:
                return
            self.almacen.actualizar_evento(aid, eid, {"atendido": True, "leido": True,
                                                      "atendidoPor": quien, "atendidoEn": SERVIDOR})
            log.info("✅ Aviso %s/%s atendido (%s)", aid, eid, quien)
            e.ultima_alarma_id = None

        self.encolar("aviso atendido en " + aid, marcar)

    # ------------------------------------------------------------------ vigilancia periódica
    def _vigilante(self):
        while not self.parada.wait(15):
            ahora = time.time()
            for e in list(self.andadores.values()):
                if not e.existe:
                    continue
                self._refrescar_doc(e)
                if e.visto:
                    # Sin datos → aviso de conexión
                    if ahora - e.visto > self.cfg.ent("alertas", "sin_datos_min") * 60 and "OFFLINE" not in e.alertas:
                        e.alertas.add("OFFLINE")
                        self._evento_sistema(e, "CONEXION", "MODERADA", "Andador sin conexión",
                                             "No llegan datos del andador desde hace más de %d minutos." % self.cfg.ent("alertas", "sin_datos_min"))
                    # Inactividad prolongada (solo de día)
                    hora = dt.datetime.now().hour
                    minutos = (ahora - e.ultima_actividad) / 60
                    if (self.cfg.ent("alertas", "inactividad_desde") <= hora < self.cfg.ent("alertas", "inactividad_hasta")
                            and minutos > self.cfg.ent("alertas", "inactividad_min") and "INACT" not in e.alertas
                            and "OFFLINE" not in e.alertas and e.andando is not None):
                        e.alertas.add("INACT")
                        self._evento_sistema(e, "INACTIVIDAD", "LEVE", "Sin movimiento desde hace %d min" % minutos,
                                             "No se ha detectado actividad con el andador.", {"minutos": int(minutos)})
                    # Vuelca el tiempo andado pendiente aunque no lleguen más mensajes
                    if e.seg_andando_pendientes >= 1 and ahora - e.ultimo_volcado > 30:
                        self._volcar(e)

    # ------------------------------------------------------------------ estado (HTTP)
    def resumen(self):
        return {
            "version": VERSION, "host": socket.gethostname(), "prefijo": self.prefijo,
            "mqtt_local": bool(self.local and self.local.conectado), "mqtt_nube": bool(self.nube and self.nube.conectado),
            "contadores": self.contadores, "cola": self.trabajos.qsize(),
            "andadores": {
                a.id: {"existe": a.existe, "visto_hace_s": round(time.time() - a.visto) if a.visto else None,
                       "valores": a.valores, "alertas": sorted(a.alertas),
                       # la posición exacta solo la ven los cuidadores en la app, no esta página
                       "con_ubicacion": bool(a.ubicacion), "cuidadores": len((a.doc or {}).get("cuidadores", []))}
                for a in self.andadores.values()
            },
        }


# ============================================================================ servidor HTTP


def iniciar_http(pasarela: Pasarela, puerto):
    class Manejador(BaseHTTPRequestHandler):
        def log_message(self, formato, *args):
            log.debug("HTTP %s", formato % args)

        def _responder(self, codigo, cuerpo, tipo="application/json"):
            datos = cuerpo.encode("utf-8") if isinstance(cuerpo, str) else cuerpo
            self.send_response(codigo)
            self.send_header("Content-Type", tipo + "; charset=utf-8")
            self.send_header("Content-Length", str(len(datos)))
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(datos)

        def do_GET(self):
            if self.path.startswith("/estado"):
                self._responder(200, json.dumps(pasarela.resumen(), ensure_ascii=False, indent=1, default=str))
                return
            r = pasarela.resumen()
            esc = lambda v: html.escape(str(v))
            filas = "".join(
                "<tr><td>%s</td><td>%s</td><td>%s</td><td>%s</td></tr>" % (
                    esc(aid), "hace %s s" % a["visto_hace_s"] if a["visto_hace_s"] is not None else "—",
                    esc(", ".join("%s=%s" % kv for kv in a["valores"].items())), esc(", ".join(a["alertas"]) or "—"))
                for aid, a in r["andadores"].items())
            pagina = ("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>"
                      "<meta http-equiv=refresh content=5><title>Pasarela AndaTech</title>"
                      "<body style='font-family:sans-serif;background:#071134;color:#fff;padding:16px'>"
                      "<h2>Pasarela AndaTech · %s</h2><p>MQTT local: %s · MQTT nube: %s · cola Firestore: %d</p>"
                      "<p>%s</p><table border=1 cellpadding=6 style='border-collapse:collapse'>"
                      "<tr><th>Andador</th><th>Últimos datos</th><th>Valores</th><th>Alertas</th></tr>%s</table>"
                      % (esc(r["host"]), "✅" if r["mqtt_local"] else "❌", "✅" if r["mqtt_nube"] else "❌", r["cola"],
                         esc(r["contadores"]), filas))
            self._responder(200, pagina, "text/html")

        def do_POST(self):
            if not self.path.startswith("/foto"):
                self._responder(404, '{"ok":false}')
                return
            if not pasarela.origen_permitido(self.client_address[0]):
                self._responder(403, '{"ok":false,"error":"origen"}')
                return
            try:
                largo = int(self.headers.get("Content-Length") or 0)
            except ValueError:
                largo = 0
            if largo <= 0 or largo > 4_000_000:
                self._responder(400, '{"ok":false,"error":"tamaño"}')
                return
            jpeg = self.rfile.read(largo)
            aid = self.headers.get("X-Andador") or pasarela.id_defecto
            m = re.search(r"andador=([A-Za-z0-9_-]{3,40})", self.path)
            if m:
                aid = m.group(1)
            if aid not in pasarela.propios:
                self._responder(403, '{"ok":false,"error":"andador"}')
                return
            cab = {k: self.headers.get(k) for k in ("X-Gravedad", "X-Pico-G", "X-Fuerza-N", "X-Inclinacion", "X-Foto")}
            eid = pasarela.foto_recibida(aid, jpeg, cab)
            self._responder(200 if eid else 500, json.dumps({"ok": bool(eid), "evento": eid}))

    class Servidor(ThreadingHTTPServer):
        daemon_threads = True

        def handle_error(self, request, client_address):
            # p. ej. el CoreS3 cierra la conexión antes de leer la respuesta: no es un fallo de la pasarela
            log.debug("HTTP: conexión de %s cortada (%s)", client_address[0], sys.exc_info()[1])

    servidor = Servidor(("0.0.0.0", puerto), Manejador)
    threading.Thread(target=servidor.serve_forever, daemon=True, name="http").start()
    log.info("HTTP en http://%s:%d  (POST /foto · GET /estado)", socket.gethostname(), puerto)
    return servidor


# ============================================================================ QR de vinculación


def mostrar_qr(cfg: Config):
    aid = cfg.txt("general", "andador_id") or "andador01"
    codigo = cfg.txt("general", "codigo")
    if not codigo:
        codigo = nuevo_codigo()
        cfg.guardar_codigo(codigo)
    enlace = enlace_qr(aid, codigo)
    print("\nAndador: %s\nCódigo de vinculación: %s\nContenido del QR: %s\n" % (aid, codigo, enlace))
    try:
        import qrcode
        qr = qrcode.QRCode(border=2)
        qr.add_data(enlace)
        qr.make(fit=True)
        qr.print_ascii(invert=True)
        nombre = "qr_%s.png" % aid
        qr.make_image().save(nombre)
        print("\nImagen guardada en %s (imprímela y pégala en el andador)" % nombre)
    except ImportError:
        print("(Instala 'qrcode[pil]' para ver el QR aquí o genera uno con el texto de arriba)")


# ============================================================================ principal


def main():
    ap = argparse.ArgumentParser(description="Pasarela AndaTech: ESP32/M5Stack ⇄ MQTT ⇄ Firebase ⇄ App")
    ap.add_argument("--config", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "config.ini"))
    ap.add_argument("--sin-firebase", action="store_true", help="no usa Firebase (guarda en almacen_pruebas.json)")
    ap.add_argument("--qr", action="store_true", help="muestra el QR para vincular el andador y sale")
    ap.add_argument("-v", "--detalle", action="store_true", help="mensajes de depuración")
    args = ap.parse_args()
    logging.basicConfig(level=logging.DEBUG if args.detalle else logging.INFO,
                        format="%(asctime)s %(levelname)-7s %(name)s: %(message)s", datefmt="%H:%M:%S")
    for ruidoso in ("urllib3", "google", "grpc"):
        logging.getLogger(ruidoso).setLevel(logging.WARNING)
    cfg = Config(args.config)
    if args.qr:
        mostrar_qr(cfg)
        return
    if args.sin_firebase:
        almacen = MemoriaAlmacen(os.path.join(os.path.dirname(args.config) or ".", "almacen_pruebas.json"))
        log.warning("Modo PRUEBAS: sin Firebase (los datos se guardan en almacen_pruebas.json)")
    else:
        ruta = cfg.txt("firebase", "credenciales")
        if not os.path.isabs(ruta):
            ruta = os.path.join(os.path.dirname(os.path.abspath(args.config)), ruta)
        if not os.path.exists(ruta):
            log.error("No encuentro las credenciales de Firebase: %s\n"
                      "Descárgalas en Configuración del proyecto → Cuentas de servicio → Generar nueva clave privada.", ruta)
            sys.exit(1)
        almacen = FirestoreAlmacen(ruta, cfg.txt("firebase", "bucket"))
        log.info("Conectado a Firebase (%s)", cfg.txt("firebase", "bucket") or "sin Storage")
    pasarela = Pasarela(cfg, almacen)
    pasarela.arrancar()

    def salir(*_):
        log.info("Cerrando la pasarela…")
        pasarela.parar()
        sys.exit(0)

    signal.signal(signal.SIGINT, salir)
    signal.signal(signal.SIGTERM, salir)
    while True:
        time.sleep(3600)


if __name__ == "__main__":
    main()
