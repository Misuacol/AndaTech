#!/bin/bash
# =============================================================================================
#  AndaTech · Instalación COMPLETA de la pasarela en la Raspberry Pi (un solo comando)
#
#     cd ~/raspberry_pi && bash instalar.sh
#
#  Hace todo lo de README.md: paquetes, Mosquitto, entorno de Python, prueba de Firebase,
#  servicio que arranca solo al encender, QR del andador y la WiFi AndaTech-M5 con IP fija
#  192.168.4.200 (la que usa el CoreS3 para mandar la foto de la caída).
#  Se puede repetir sin problema: si algo ya está hecho, lo deja igual.
# =============================================================================================
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
USUARIO="$(id -un)"
SERVICIO=andatech-pasarela
cd "$DIR"

verde() { printf '\033[1;32m%s\033[0m\n' "$1"; }
aviso() { printf '\033[1;33m%s\033[0m\n' "$1"; }
error() { printf '\033[1;31m%s\033[0m\n' "$1"; }

verde "== 1/8 · Comprobaciones"
if [ "$USUARIO" = "root" ]; then
    error "Ejecútalo con tu usuario normal (sin sudo): bash instalar.sh"; exit 1
fi
if [ ! -f credenciales.json ]; then
    error "Falta credenciales.json (clave de la cuenta de servicio de Firebase) en $DIR"; exit 1
fi
[ -f config.ini ] || cp config.ini.example config.ini
# Por si los ficheros se han editado en Windows (finales de línea CRLF)
sed -i 's/\r$//' config.ini andatech_pasarela.py almacen.py simulador_andador.py 2>/dev/null || true
echo "Carpeta: $DIR · usuario: $USUARIO"

verde "== 2/8 · Paquetes del sistema (tarda unos minutos la primera vez)"
sudo apt-get update -qq
sudo apt-get install -y -qq python3-venv python3-pip mosquitto mosquitto-clients avahi-daemon \
    python3-lgpio python3-gpiozero >/dev/null || \
sudo apt-get install -y -qq python3-venv python3-pip mosquitto mosquitto-clients avahi-daemon >/dev/null

verde "== 3/8 · Mosquitto (broker MQTT local para las placas)"
sudo cp mosquitto/andatech.conf /etc/mosquitto/conf.d/andatech.conf
sudo systemctl enable mosquitto >/dev/null 2>&1 || true
sudo systemctl restart mosquitto

verde "== 4/8 · Entorno de Python"
# --system-site-packages: así gpiozero usa el lgpio del sistema (zumbador y LED)
[ -d venv ] || python3 -m venv --system-site-packages venv
venv/bin/pip install -q --upgrade pip
venv/bin/pip install -q -r requirements.txt

verde "== 5/8 · Prueba de conexión con Firebase"
if venv/bin/python - <<'EOF'
import json, sys
import firebase_admin
from firebase_admin import credentials, firestore
cred = credentials.Certificate("credenciales.json")
firebase_admin.initialize_app(cred)
db = firestore.client()
list(db.collection("andadores").limit(1).stream())
print("Firebase OK · proyecto", json.load(open("credenciales.json"))["project_id"])
EOF
then :; else
    aviso "No se pudo llegar a Firebase todavía (¿hay Internet por cable o por el móvil?)."
    aviso "La pasarela se instala igual y lo reintentará sola."
fi

verde "== 6/8 · Servicio (arranca solo al encender la Raspberry)"
sudo tee /etc/systemd/system/$SERVICIO.service >/dev/null <<EOF
[Unit]
Description=Pasarela AndaTech (M5Stack/ESP32 - MQTT - Firebase - App)
After=network-online.target mosquitto.service
Wants=network-online.target

[Service]
User=$USUARIO
WorkingDirectory=$DIR
ExecStart=$DIR/venv/bin/python $DIR/andatech_pasarela.py --config $DIR/config.ini
Restart=always
RestartSec=5
Environment=PYTHONUNBUFFERED=1

[Install]
WantedBy=multi-user.target
EOF
sudo systemctl daemon-reload
sudo systemctl enable $SERVICIO >/dev/null 2>&1
sudo systemctl restart $SERVICIO
sleep 3
if systemctl is-active --quiet $SERVICIO; then
    verde "Pasarela en marcha ✔  (ver lo que hace: journalctl -u $SERVICIO -f)"
else
    error "La pasarela no ha arrancado. Mira el motivo con: journalctl -u $SERVICIO -n 40"
fi

verde "== 7/8 · QR del andador (también está en qr_andador01.png)"
venv/bin/python andatech_pasarela.py --config config.ini --qr || true

verde "== 8/8 · WiFi del andador: AndaTech-M5 con IP fija 192.168.4.200"
if command -v nmcli >/dev/null 2>&1; then
    sudo nmcli connection delete AndaTech-M5 >/dev/null 2>&1 || true
    sudo nmcli connection add type wifi ifname wlan0 con-name AndaTech-M5 ssid AndaTech-M5 \
        wifi-sec.key-mgmt wpa-psk wifi-sec.psk andatech2026 \
        ipv4.method manual ipv4.addresses 192.168.4.200/24 ipv4.never-default yes \
        ipv6.method disabled connection.autoconnect yes connection.autoconnect-priority 50 >/dev/null
    SALIDA="$(ip route show default 2>/dev/null | awk '{print $5; exit}')"
    if [ -n "$SALIDA" ] && [ "$SALIDA" != "wlan0" ]; then
        echo "Internet va por $SALIDA: conecto ya la WiFi a AndaTech-M5 (enciende el M5Stack Basic)."
        sudo nmcli connection up AndaTech-M5 >/dev/null 2>&1 \
            && verde "Conectada a AndaTech-M5 ✔ (192.168.4.200)" \
            || aviso "No veo la red AndaTech-M5: enciende el M5Stack Basic; se conectará sola."
    else
        aviso "Ahora mismo Internet llega por la WiFi (wlan0). La WiFi solo puede estar en una red:"
        aviso "conecta el cable de red (o el móvil por USB con «Compartir conexión») y reinicia"
        aviso "(sudo reboot). Al arrancar con el M5Stack encendido se unirá sola a AndaTech-M5."
    fi
else
    aviso "Este sistema no usa NetworkManager. Conecta la WiFi a AndaTech-M5 (clave andatech2026)"
    aviso "con IP fija 192.168.4.200 desde la configuración de red."
fi

echo
verde "¡Listo! En el M5Stack Basic la cabecera pasará a «NUBE OK» en unos segundos."
echo "Estado de la pasarela en el navegador: http://$(hostname).local:5000"
