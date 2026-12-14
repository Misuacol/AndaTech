#!/usr/bin/env python3
"""
Simulador del andador AndaTech: publica por MQTT telemetría realista (paseos, temperatura,
batería, luz, obstáculos y posición) y, de vez en cuando, caídas o pulsaciones del SOS.
Sirve para probar la pasarela, Firebase y la app sin el hardware.

  python3 simulador_andador.py                          (broker local de la Raspberry)
  (Se ejecuta EN la Raspberry: por seguridad la pasarela no acepta telemetría ni avisos sin
   firmar que lleguen por el broker público de la nube.)
  python3 simulador_andador.py --evento caida-grave     (envía un único aviso y termina)
  python3 simulador_andador.py --antiguo                (formato del Sprint 2: andatech/andador01)
"""
import argparse
import json
import math
import random
import time

import paho.mqtt.client as mqtt

EVENTOS = {
    "caida-leve": {"tipo": "CAIDA", "gravedad": "LEVE", "picoG": 1.6, "fuerzaN": 110, "inclinacion": 64},
    "caida-moderada": {"tipo": "CAIDA", "gravedad": "MODERADA", "picoG": 2.9, "fuerzaN": 200, "inclinacion": 78},
    "caida-grave": {"tipo": "CAIDA", "gravedad": "FUERTE", "picoG": 4.8, "fuerzaN": 330, "inclinacion": 86},
    "sos": {"tipo": "SOS"},
    "obstaculo": {"tipo": "OBSTACULO", "distancia": 28},
}


def cliente(nombre):
    ident = "andatech-simulador-%s-%d" % (nombre, random.randint(0, 9999))
    if hasattr(mqtt, "CallbackAPIVersion"):
        return mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=ident)
    return mqtt.Client(client_id=ident)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="localhost")
    ap.add_argument("--puerto", type=int, default=1883)
    ap.add_argument("--prefijo", default="andatech")
    ap.add_argument("--id", default="andador01")
    ap.add_argument("--intervalo", type=float, default=2.0, help="segundos entre mensajes")
    ap.add_argument("--lat", type=float, default=38.99677)
    ap.add_argument("--lon", type=float, default=-0.16610)
    ap.add_argument("--evento", choices=sorted(EVENTOS), help="envía solo este aviso y termina")
    ap.add_argument("--antiguo", action="store_true", help="formato del Sprint 2 (andatech/andador01)")
    ap.add_argument("--duracion", type=float, default=0, help="segundos de simulación (0 = sin fin)")
    ap.add_argument("--caidas", type=float, default=0.004, help="probabilidad de caída en cada mensaje")
    a = ap.parse_args()

    c = cliente(a.id)
    c.connect(a.host, a.puerto, 30)
    c.loop_start()
    base = "%s/%s" % (a.prefijo, a.id)

    def al_mensaje(cl, ud, msg):
        print("⬅️  %s %s" % (msg.topic, msg.payload.decode(errors="replace")))

    c.on_message = al_mensaje
    c.subscribe([(base + "/orden", 1), (base + "/ack", 1), (base + "/alerta", 1)])

    if a.evento:
        d = dict(EVENTOS[a.evento], origen="simulador", t=int(time.time() * 1000))
        c.publish(base + "/evento", json.dumps(d), qos=1).wait_for_publish(5)
        print("➡️  %s/evento %s" % (base, d))
        time.sleep(2)
        c.loop_stop()
        return

    lat, lon = a.lat, a.lon
    bateria, andando, cambio = 87.0, False, time.time() + 20
    rumbo = random.uniform(0, 2 * math.pi)
    inicio = time.time()
    print("Simulando %s en %s:%d (Ctrl+C para parar)" % (a.id, a.host, a.puerto))
    try:
        while not a.duracion or time.time() - inicio < a.duracion:
            if time.time() > cambio:   # alterna paseos y descansos
                andando = not andando
                cambio = time.time() + random.uniform(40, 120) if andando else time.time() + random.uniform(30, 90)
                rumbo += random.uniform(-1, 1)
            if andando:
                paso = 0.8 * a.intervalo / 111_000          # ~0,8 m/s
                lat += paso * math.cos(rumbo)
                lon += paso * math.sin(rumbo) / math.cos(math.radians(lat))
                rumbo += random.uniform(-0.25, 0.25)
                bateria -= 0.02
            hora = time.localtime().tm_hour
            lux = random.uniform(250, 600) if 8 <= hora < 19 else random.uniform(2, 15)
            distancia = random.choice([random.uniform(60, 300)] * 12 + [random.uniform(20, 45)]) if andando else 300
            telemetria = {
                "temperatura": round(22.5 + math.sin(time.time() / 600) + random.uniform(-0.2, 0.2), 1),
                "humedad": round(52 + random.uniform(-2, 2)),
                "bateria": round(bateria),
                "lux": round(lux),
                "luz": lux < 20,
                "distancia": round(distancia),
                "inclinacion": round(random.uniform(1, 6) if andando else random.uniform(0, 2)),
                "andando": andando,
                "lat": round(lat, 6),
                "lon": round(lon, 6),
            }
            if a.antiguo:
                antiguo = {"temperatura": telemetria["temperatura"], "humedad": telemetria["humedad"],
                           "bateria": telemetria["bateria"], "es_alerta": False}
                if random.random() < a.caidas:
                    antiguo.update({"es_alerta": True, "titulo": "Caída detectada", "descripcion": "Gravedad MODERADA"})
                c.publish("andatech/andador01", json.dumps(antiguo), qos=1)
            else:
                c.publish(base + "/telemetria", json.dumps(telemetria), qos=0)
                if random.random() < a.caidas:
                    nombre = random.choice(["caida-leve", "caida-leve", "caida-moderada", "caida-grave", "sos"])
                    c.publish(base + "/evento", json.dumps(dict(EVENTOS[nombre], origen="simulador")), qos=1)
                    print("⚠️  Simulado: %s" % nombre)
            print("➡️  %s" % telemetria)
            time.sleep(a.intervalo)
    except KeyboardInterrupt:
        pass
    c.loop_stop()


if __name__ == "__main__":
    main()
