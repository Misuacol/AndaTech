"""
Capa de datos de la pasarela AndaTech.

FirestoreAlmacen  → escribe en Cloud Firestore y Firebase Storage con el SDK de
                    administración (firebase-admin). Las reglas de seguridad no se aplican al
                    SDK de administración, por eso la Raspberry Pi puede escribir el estado de
                    los sensores, las estadísticas y los avisos.
MemoriaAlmacen    → guarda todo en memoria y en un JSON. Sirve para probar la pasarela sin
                    credenciales (python3 andatech_pasarela.py --sin-firebase).

Estructura que escribe (la misma que lee la app):
  andadores/{id}                       estado, ubicacion, hoy, estadisticas, ultimoEvento…
  andadores/{id}/eventos/{evento}      avisos (con la lista "cuidadores" copiada del andador)
  andadores/{id}/diario/{yyyy-MM-dd}   resumen diario (tiempo andado, caídas por gravedad…)
  andadores/{id}/lecturas/{lectura}    lecturas periódicas (temperatura, batería, posición)
"""
import base64
import copy
import datetime as dt
import json
import logging
import threading
import uuid
from urllib.parse import quote

log = logging.getLogger("almacen")

# Marcadores para que el código de la pasarela no dependa de firebase_admin
SERVIDOR = "__SERVER_TIMESTAMP__"


class Incremento:
    def __init__(self, n):
        self.n = n

    def __repr__(self):
        return f"Incremento({self.n})"


class Punto:
    """Coordenadas (se convierte en GeoPoint de Firestore)."""

    def __init__(self, lat, lon):
        self.lat, self.lon = float(lat), float(lon)

    def __repr__(self):
        return f"Punto({self.lat:.5f}, {self.lon:.5f})"


class Fecha:
    """Fecha concreta (se convierte en Timestamp de Firestore)."""

    def __init__(self, momento: dt.datetime):
        self.momento = momento


# ---------------------------------------------------------------------------------------------
class FirestoreAlmacen:
    def __init__(self, credenciales, bucket=""):
        import firebase_admin
        from firebase_admin import credentials, firestore
        from google.cloud import firestore as gcf
        opciones = {"storageBucket": bucket} if bucket else None
        if not firebase_admin._apps:
            firebase_admin.initialize_app(credentials.Certificate(credenciales), opciones)
        self._db = firestore.client()
        self._gcf = gcf
        self._bucket_nombre = bucket
        self._storage_ok = bool(bucket)

    # -- conversión de los marcadores a tipos de Firestore
    def _conv(self, v):
        g = self._gcf
        if v is SERVIDOR or v == SERVIDOR:
            return g.SERVER_TIMESTAMP
        if isinstance(v, Incremento):
            return g.Increment(v.n)
        if isinstance(v, Punto):
            return g.GeoPoint(v.lat, v.lon)
        if isinstance(v, Fecha):
            return v.momento
        if isinstance(v, dict):
            return {k: self._conv(x) for k, x in v.items()}
        if isinstance(v, (list, tuple)):
            return [self._conv(x) for x in v]
        return v

    def _andador(self, aid):
        return self._db.collection("andadores").document(aid)

    def leer_andador(self, aid):
        d = self._andador(aid).get()
        return d.to_dict() if d.exists else None

    def crear_andador(self, aid, datos):
        self._andador(aid).set(self._conv(datos), merge=True)

    def actualizar_andador(self, aid, cambios):
        """cambios con claves "a.b" (campos anidados)."""
        self._andador(aid).update(self._conv(cambios))

    def fusionar_andador(self, aid, datos):
        self._andador(aid).set(self._conv(datos), merge=True)

    def crear_evento(self, aid, datos):
        ref = self._andador(aid).collection("eventos").document()
        ref.set(self._conv(datos))
        return ref.id

    def actualizar_evento(self, aid, eid, cambios):
        self._andador(aid).collection("eventos").document(eid).update(self._conv(cambios))

    def fusionar_diario(self, aid, dia, datos):
        self._andador(aid).collection("diario").document(dia).set(self._conv(datos), merge=True)

    def crear_lectura(self, aid, datos):
        self._andador(aid).collection("lecturas").document().set(self._conv(datos))

    def subir_foto(self, ruta, jpeg: bytes):
        """Sube la foto a Storage y devuelve una URL de descarga con token (como la app)."""
        if not self._storage_ok:
            return None
        try:
            from firebase_admin import storage
            blob = storage.bucket().blob(ruta)
            token = str(uuid.uuid4())
            blob.metadata = {"firebaseStorageDownloadTokens": token}
            blob.upload_from_string(jpeg, content_type="image/jpeg")
            return ("https://firebasestorage.googleapis.com/v0/b/%s/o/%s?alt=media&token=%s"
                    % (self._bucket_nombre, quote(ruta, safe=""), token))
        except Exception as e:  # Storage no activado, sin permisos…
            log.warning("Storage no disponible (%s): la foto se guardará en Firestore", e)
            self._storage_ok = False
            return None


# ---------------------------------------------------------------------------------------------
class MemoriaAlmacen:
    """Almacén de pruebas: mismo comportamiento (merge, incrementos, campos anidados)."""

    def __init__(self, fichero="almacen_pruebas.json"):
        self.datos = {}          # aid -> {"doc": {...}, "eventos": {}, "diario": {}, "lecturas": []}
        self.fichero = fichero
        self._cerrojo = threading.Lock()

    @staticmethod
    def _valor(v, anterior=None):
        if v is SERVIDOR or v == SERVIDOR:
            return dt.datetime.now(dt.timezone.utc).isoformat()
        if isinstance(v, Incremento):
            return (anterior if isinstance(anterior, (int, float)) else 0) + v.n
        if isinstance(v, Punto):
            return {"lat": v.lat, "lon": v.lon}
        if isinstance(v, Fecha):
            return v.momento.isoformat()
        if isinstance(v, (list, tuple)):
            return [MemoriaAlmacen._valor(x) for x in v]
        return v

    def _fusionar(self, destino, datos):
        for k, v in datos.items():
            if isinstance(v, dict) and not isinstance(v, (Incremento, Punto, Fecha)):
                sub = destino.get(k)
                if not isinstance(sub, dict):
                    sub = {}
                destino[k] = sub
                self._fusionar(sub, v)
            else:
                destino[k] = self._valor(v, destino.get(k))

    def _actualizar_anidado(self, destino, cambios):
        for ruta, v in cambios.items():
            partes = ruta.split(".")
            d = destino
            for p in partes[:-1]:
                if not isinstance(d.get(p), dict):
                    d[p] = {}
                d = d[p]
            if isinstance(v, dict):
                d[partes[-1]] = {}
                self._fusionar(d[partes[-1]], v)
            else:
                d[partes[-1]] = self._valor(v, d.get(partes[-1]))

    def _entrada(self, aid):
        return self.datos.setdefault(aid, {"doc": None, "eventos": {}, "diario": {}, "lecturas": []})

    def leer_andador(self, aid):
        with self._cerrojo:
            e = self.datos.get(aid)
            return copy.deepcopy(e["doc"]) if e and e["doc"] is not None else None

    def crear_andador(self, aid, datos):
        self.fusionar_andador(aid, datos)

    def fusionar_andador(self, aid, datos):
        with self._cerrojo:
            e = self._entrada(aid)
            if e["doc"] is None:
                e["doc"] = {}
            self._fusionar(e["doc"], datos)
        self._guardar()

    def actualizar_andador(self, aid, cambios):
        with self._cerrojo:
            e = self._entrada(aid)
            if e["doc"] is None:
                raise KeyError("No existe el andador " + aid)
            self._actualizar_anidado(e["doc"], cambios)
        self._guardar()

    def crear_evento(self, aid, datos):
        eid = uuid.uuid4().hex[:20]
        with self._cerrojo:
            ev = {}
            self._fusionar(ev, datos)
            self._entrada(aid)["eventos"][eid] = ev
        self._guardar()
        return eid

    def actualizar_evento(self, aid, eid, cambios):
        with self._cerrojo:
            self._actualizar_anidado(self._entrada(aid)["eventos"][eid], cambios)
        self._guardar()

    def fusionar_diario(self, aid, dia, datos):
        with self._cerrojo:
            d = self._entrada(aid)["diario"].setdefault(dia, {})
            self._fusionar(d, datos)
        self._guardar()

    def crear_lectura(self, aid, datos):
        with self._cerrojo:
            l = {}
            self._fusionar(l, datos)
            self._entrada(aid)["lecturas"].append(l)
        self._guardar()

    def subir_foto(self, ruta, jpeg):
        return None   # sin Storage: la pasarela usará una miniatura en base64

    def _guardar(self):
        if not self.fichero:
            return
        try:
            with self._cerrojo:
                texto = json.dumps(self.datos, ensure_ascii=False, indent=1, default=str)
            with open(self.fichero, "w", encoding="utf-8") as f:
                f.write(texto)
        except OSError as e:
            log.debug("No se pudo guardar %s: %s", self.fichero, e)


def data_url(jpeg: bytes, max_bytes=300_000):
    """Miniatura en base64 para guardar la foto dentro del documento si no hay Storage."""
    try:
        from PIL import Image
        import io
        img = Image.open(io.BytesIO(jpeg))
        img.thumbnail((480, 480))
        salida = io.BytesIO()
        img.convert("RGB").save(salida, "JPEG", quality=70)
        jpeg = salida.getvalue()
    except Exception:
        pass   # sin Pillow: se usa la foto tal cual si no es demasiado grande
    if len(jpeg) > max_bytes:
        return None
    return "data:image/jpeg;base64," + base64.b64encode(jpeg).decode("ascii")
