#!/usr/bin/env python3
"""Finge ser el celular (LiteDash Connect) para probar el módulo Celular sin la app.

Habla Link v1: escucha en el puerto 47600, hace el saludo con la llave del QR, manda su
`info`, contesta `ping` e imprime todo lo que recibe de la pantalla. El emulador de Android
llega a esta Mac por 10.0.2.2, que además es su puerta de enlace: LiteDash lo encuentra solo.

Necesita el paquete `cryptography` (AES-GCM). Una sola vez:

    python3 -m venv ~/.venvs/litedash-link
    ~/.venvs/litedash-link/bin/pip install cryptography

Uso (con ese Python):

    link-phone-sim.py "litedash://link?v=1&id=...&k=..."     # el texto del QR
    link-phone-sim.py --id 0011223344556677 --key AAEC...     # o el id y la llave (base64url)
    link-phone-sim.py                                         # pregunta por el texto del QR

Opciones: --port 47600 · --name "Pixel de prueba" · --app 0.1.0 · --bye N (se despide
`bye` N segundos después de vincularse: la pantalla debe olvidar el vínculo) · --once (termina
al cerrarse la primera conexión) · --beacon HOST[:PUERTO] (manda el faro UDP a esa dirección
cada 2 s mientras no hay conexión; para el emulador: `adb emu redir add udp:47600:47600` y
--beacon 127.0.0.1). Escribe `bye` + Enter para despedirse a mano.

Tu auto (§5d–§5h): --caps music,car,state declara esas capacidades en el `info` del celular. Con la
conexión abierta, órdenes por la entrada (una por línea; también sirve `tail -f órdenes.txt | sim`):

    color FF0000            setCar con el color (RRGGBB)
    finish metallic         setCar con el acabado (manda la entrada del catálogo del auto actual)
    gloss 0.8               setCar con el brillo
    name Mi auto            setCar con el nombre ("name" solo = el de fábrica)
    car ID                  setCar con el auto ID y su entrada del catálogo real
    car-url ID URL          igual, con la url del paquete cambiada a URL (fuera de la release del catálogo, la
                            pantalla no usa esa entrada: contesta `failed`)
    bomb ID                 setCar con una entrada inventada para ID cuyo paquete es un zip que se expande a 64 MB
                            (con su SHA-256 de verdad); si la pantalla lo pide con `need`, se lo manda: debe rechazarlo
    generic                 setCar con id "" (el sedán genérico)
    report                  pide el diagnóstico de la pantalla (`report`)
    raw {"t":...}           manda ese JSON tal cual
    send-pkg ID KIND URL    manda en partes `pkg` el archivo de URL como si fuera ese paquete (sin revisar nada:
                            para probar que la pantalla rechaza uno que no coincide)

A un `carJob` con `need`, el simulador baja el archivo real (la url original), revisa su SHA-256 y lo manda en
partes `pkg` de 64 KiB; si el paquete es de los cerrados y la pantalla mandó su pedido (`ask`), antes lo lleva al
servidor y le pasa la respuesta (`pkgKey`). Imprime `car` (sin la imagen), `carJob`, `state` y `report`.

Proyección (§5n, la pantalla del celular en la del auto): --project A.h264[,B.h264] proyecta esos videos (H.264
Anexo B, Constrained Baseline; los de prueba están en litedash-claude/prototipos/proyeccion/, `hacer.sh` los rehace):

    link-phone-sim.py --id ... --key ... --project prueba-pie.h264,prueba-acostado.h264

Con eso el celular declara `project`, manda `proj {"on":true,"w","h"}` en cuanto llega el `info` de la pantalla (si
ella declara `project`) y acepta en el mismo puerto la segunda conexión con `"ch":"video"` (solo con la sesión de control
activa y proyectando; si no, `idle`). Manda los cuadros (formato, config, clave, cuadro) solo mientras la pantalla diga
`projWatch on:true`, al `fps` que pida (tope 30) y en bucle; `key:true` salta al siguiente cuadro clave. `max` solo se
anota en el log (no se reescala). Órdenes por la entrada:

    pie / acostado          cambia de video como si el celular girara (el que tenga esa palabra en el nombre, si no
                            el 1.º / el 2.º): manda `proj` con el tamaño nuevo y por el video formato + config + clave
    proyoff / proyon        deja de proyectar (`proj on:false` y cierra el video) / vuelve a proyectar
    lento / normal          simula un hotspot lento (400 ms más entre cuadros) / lo quita

Las órdenes se atienden en ≤ 1 s. Cada segundo imprime cuántos cuadros y KB/s van. Al caerse el control se cierra el
video, pero el simulador sigue «proyectando» (en un celular real Android pediría permiso otra vez).

La pantalla solo pide el paquete (`need`) si no tiene internet. Para probarlo en el emulador sin cortar el enlace,
un proxy que no existe: `adb shell settings put global http_proxy 10.0.2.2:9` (y para quitarlo, `... http_proxy :0`).
"""
import argparse
import base64
import copy
import hashlib
import hmac
import io
import json
import os
import select
import socket
import sys
import threading
import time
import urllib.request
import zipfile
from urllib.parse import parse_qs, urlsplit

try:
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
except ImportError:
    sys.exit("Falta el paquete cryptography: mira cómo instalarlo al inicio de este archivo.")

HELLO_SECONDS = 5
HELLO_LINE_MAX = 1024
LINE_MAX = 256 * 1024
PING_SECONDS = 20
SILENCE_SECONDS = 45
CATALOG = "https://github.com/IrvingGuerra/litedash/releases/download/catalogo/catalogo.json"
PART = 64 * 1024
RELEASES = "https://github.com/IrvingGuerra/litedash/releases/download/"


def tag(key, label, nc, ns):
    return hmac.new(key, label + nc + ns, hashlib.sha256).digest()


def beacon(key):
    nonce = os.urandom(8)
    seal = hmac.new(key, b"LD-LINK-1 beacon" + nonce, hashlib.sha256).digest()[:8]
    return ("LD-LINK-1 beacon %s %s" % (nonce.hex(), seal.hex())).encode()


def announce(key, target, quiet):
    host, _, port = target.partition(":")
    out = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    out.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    while True:
        if not quiet.is_set():
            out.sendto(beacon(key), (host, int(port or 47600)))
        time.sleep(2)


def code(key):
    digest = hmac.new(key, b"LD-LINK-1 code", hashlib.sha256).digest()
    return "%04d" % (int.from_bytes(digest[:4], "big") % 10000)


def log(*parts):
    # Una sola escritura por renglón: el video y el control escriben desde hilos distintos.
    print(" ".join([time.strftime("%H:%M:%S")] + [str(p) for p in parts]), flush=True)


class Lines:
    """Líneas terminadas en \\n de un socket, con tope de tamaño."""

    def __init__(self, conn):
        self.conn = conn
        self.pending = b""

    def read(self, limit):
        while b"\n" not in self.pending:
            if len(self.pending) > limit:
                raise ValueError("línea demasiado larga")
            chunk = self.conn.recv(65536)
            if not chunk:
                return None
            self.pending += chunk
        line, self.pending = self.pending.split(b"\n", 1)
        if len(line) > limit:
            raise ValueError("línea demasiado larga")
        return line


class Channel:
    """El canal cifrado: AES-256-GCM, nonce = 4 ceros + contador de 8 bytes, por dirección."""

    def __init__(self, conn, send_key, receive_key):
        self.conn = conn
        self.out = AESGCM(send_key)
        self.inp = AESGCM(receive_key)
        self.sent = 0
        self.received = 0
        self.lock = threading.Lock()
        self.last_sent = time.monotonic()

    def send(self, message, quiet=False):
        with self.lock:
            nonce = bytes(4) + self.sent.to_bytes(8, "big")
            self.sent += 1
            sealed = self.out.encrypt(nonce, json.dumps(message, ensure_ascii=False).encode(), None)
            self.conn.sendall(base64.b64encode(sealed) + b"\n")
            self.last_sent = time.monotonic()
        if not quiet:
            log("→", shown(message))

    def open(self, line):
        nonce = bytes(4) + self.received.to_bytes(8, "big")
        self.received += 1
        return json.loads(self.inp.decrypt(nonce, base64.b64decode(line, validate=True), None))


def shown(message):
    """Lo que se imprime: sin la imagen del auto ni los datos de las partes (miden mucho)."""
    out = dict(message)
    for field in ("webp", "data"):
        if field in out:
            out[field] = "<%d caracteres>" % len(out[field])
    if out.get("t") == "report" and "text" in out:
        out["text"] = "%d caracteres:\n%s" % (len(out["text"]), out["text"])
    return out


class Catalog:
    """El catálogo real (para mandar `entry` en setCar) y los archivos que pide la pantalla con `need`."""

    def __init__(self, url):
        self.url = url
        self.entries = None
        self.sent = {}  # id → la entrada original (con su url de verdad)

    def entry(self, car_id):
        if self.entries is None:
            with urllib.request.urlopen(self.url, timeout=30) as r:
                catalog = json.load(r)
                self.entries = {a["id"]: a for a in catalog.get("cars") or catalog["autos"]}
        found = self.entries.get(car_id)
        if found is None:
            raise KeyError("el catálogo no trae %s" % car_id)
        self.sent[car_id] = found
        return copy.deepcopy(found)

    def bomb(self, car_id):
        """Una entrada para [car_id] cuyo paquete es un zip pequeño que se expande a 64 MB de ceros."""
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("auto.json", json.dumps({"id": car_id, "nombre": "Bomba", "giro": 1}))
            z.writestr("giro/00.webp", bytes(64 << 20))
        data = buffer.getvalue()
        entry = {"id": car_id, "nombre": "Bomba de prueba", "marca": "Prueba", "anio": 2026,
                 "url": RELEASES + "no-existe/bomba.zip", "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
        self.sent[car_id] = dict(entry, data=data)
        log("bomba: zip de %d bytes que se expande a 64 MB" % len(data))
        return entry

    def file(self, car_id, kind):
        e = self.sent.get(car_id) or self.entry(car_id)
        if "data" in e:
            return e["data"]
        target = e["acabado"] if kind == "finish" else e
        with urllib.request.urlopen(target["url"], timeout=120) as r:
            data = r.read()
        if hashlib.sha256(data).hexdigest() != target["sha256"]:
            raise ValueError("el archivo bajado no coincide con su SHA-256")
        return data


def package_key(ask, data):
    """Para un paquete cerrado: lleva el pedido de la pantalla al servidor y regresa el `pkgKey` (§5f-bis)."""
    kid = data[4]
    if ask.get("kid") != kid:
        raise ValueError("la pantalla firma para otras llaves (%s) que las del paquete (%s)" % (ask.get("kid"), kid))
    body = json.dumps({"file": ask.get("file"), "screen": ask.get("screen"), "kid": kid, "sig": ask.get("sig")}).encode()
    request = urllib.request.Request(os.environ.get("LITEDASH_KEY_URL", KEY_URL), body, {"Content-Type": "application/json", "User-Agent": "LiteDashConnect"})
    with urllib.request.urlopen(request, timeout=30) as r:
        return {"t": "pkgKey", "file": ask.get("file"), "kid": kid, "half": json.load(r)["half"]}


def send_package(channel, catalog, car_id, kind, url=None, ask=None):
    """Baja el paquete (o lo que haya en [url]) y lo manda en partes `pkg` (§5f)."""
    try:
        if url:
            with urllib.request.urlopen(url, timeout=120) as r:
                data = r.read()
        else:
            data = catalog.file(car_id, kind)
        if ask and data[:4] == b"LDC2":
            channel.send(package_key(ask, data), quiet=True)
            log("paquete cerrado: mandé a la pantalla lo que contestó el servidor (pkgKey)")
    except Exception as error:
        log("no pude bajar el paquete:", repr(error))
        return
    total = max(1, (len(data) + PART - 1) // PART)
    log("mando %s/%s: %d bytes en %d partes" % (car_id, kind, len(data), total))
    for n in range(total):
        chunk = data[n * PART:(n + 1) * PART]
        channel.send({"t": "pkg", "id": car_id, "kind": kind, "n": n, "of": total, "data": base64.b64encode(chunk).decode()}, quiet=n not in (0, total - 1))


KEY_URL = "https://litedash.dev/car/v2/key"
VIDEO_FRAME_MAX = 2 * 1024 * 1024
KEY_EVERY = 0.4
SLOW_SECONDS = 0.4
START_CODE = b"\x00\x00\x00\x01"
FORMAT, CONFIG, KEY_FRAME, FRAME = 1, 2, 3, 4
PROJECT_WORDS = ("pie", "acostado", "proyoff", "proyon", "lento", "normal")


def nal_units(data):
    """Las NAL de un flujo Anexo B, sin su código de inicio ni los ceros de relleno."""
    starts = []
    i = data.find(b"\x00\x00\x01")
    while i >= 0:
        starts.append(i + 3)
        i = data.find(b"\x00\x00\x01", i + 3)
    for n, start in enumerate(starts):
        end = starts[n + 1] - 3 if n + 1 < len(starts) else len(data)
        while end > start and data[end - 1] == 0:
            end -= 1
        if end > start:
            yield data[start:end]


def unescape(nal):
    """Quita los bytes de prevención (00 00 03 → 00 00)."""
    out = bytearray()
    zeros = 0
    for b in nal:
        if zeros >= 2 and b == 3:
            zeros = 0
            continue
        out.append(b)
        zeros = zeros + 1 if b == 0 else 0
    return bytes(out)


class Bits:
    def __init__(self, data):
        self.data = data
        self.pos = 0

    def bit(self):
        b = (self.data[self.pos >> 3] >> (7 - (self.pos & 7))) & 1
        self.pos += 1
        return b

    def bits(self, n):
        v = 0
        for _ in range(n):
            v = (v << 1) | self.bit()
        return v

    def ue(self):
        zeros = 0
        while self.bit() == 0:
            zeros += 1
        return (1 << zeros) - 1 + self.bits(zeros)

    def se(self):
        k = self.ue()
        return (k + 1) // 2 if k & 1 else -(k // 2)


def sps_size(nal):
    """Ancho y alto (ya recortados) de un SPS."""
    r = Bits(unescape(nal[1:]))
    profile = r.bits(8)
    r.bits(16)  # restricciones y nivel
    r.ue()
    chroma, separate = 1, 0
    if profile in (100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135):
        chroma = r.ue()
        if chroma == 3:
            separate = r.bit()
        r.ue()
        r.ue()
        r.bit()
        if r.bit():  # matrices de escala: solo hay que saltarlas
            for i in range(12 if chroma == 3 else 8):
                if r.bit():
                    last = following = 8
                    for _ in range(16 if i < 6 else 64):
                        if following:
                            following = (last + r.se() + 256) % 256
                        last = following or last
    r.ue()
    poc = r.ue()
    if poc == 0:
        r.ue()
    elif poc == 1:
        r.bit()
        r.se()
        r.se()
        for _ in range(r.ue()):
            r.se()
    r.ue()
    r.bit()
    width_mbs = r.ue() + 1
    height_units = r.ue() + 1
    frames_only = r.bit()
    if not frames_only:
        r.bit()
    r.bit()
    left = right = top = bottom = 0
    if r.bit():
        left, right, top, bottom = r.ue(), r.ue(), r.ue(), r.ue()
    if chroma == 0 or separate:
        unit_x, unit_y = 1, 2 - frames_only
    else:
        unit_x, unit_y = (1 if chroma == 3 else 2), (2 if chroma == 1 else 1) * (2 - frames_only)
    return (width_mbs * 16 - unit_x * (left + right),
            (2 - frames_only) * height_units * 16 - unit_y * (top + bottom))


class Clip:
    """Un .h264 partido en unidades de acceso: ("key", config, datos) o ("frame", None, datos)."""

    def __init__(self, path):
        self.name = os.path.splitext(os.path.basename(path))[0]
        with open(path, "rb") as f:
            data = f.read()
        self.units = []
        self.size = None
        config = None
        unit, has_slice = [], False
        for nal in list(nal_units(data)) + [None]:
            kind = nal[0] & 0x1F if nal is not None else None
            # Empieza otra unidad: fin del archivo, AUD/SEI/SPS/PPS tras una rebanada, o una
            # rebanada con first_mb_in_slice == 0 (su ue(v) empieza con 1).
            if nal is None or (has_slice and (kind in (6, 7, 8, 9) or (kind in (1, 5) and len(nal) > 1 and nal[1] & 0x80))):
                if has_slice:
                    params = [n for n in unit if n[0] & 0x1F in (7, 8)]
                    if params:
                        config = b"".join(START_CODE + n for n in params)
                        if self.size is None:
                            self.size = sps_size(next(n for n in params if n[0] & 0x1F == 7))
                    rest = b"".join(START_CODE + n for n in unit if n[0] & 0x1F not in (7, 8))
                    if any(n[0] & 0x1F == 5 for n in unit):
                        if config is None:
                            raise ValueError("%s: cuadro clave sin SPS/PPS antes" % path)
                        self.units.append(("key", config, rest))
                    else:
                        self.units.append(("frame", None, rest))
                unit, has_slice = [], False
            if nal is None:
                break
            unit.append(nal)
            if kind in (1, 5):
                has_slice = True
        self.keys = [i for i, u in enumerate(self.units) if u[0] == "key"]
        if not self.keys:
            raise ValueError("%s no trae cuadros clave (IDR)" % path)

    def next_key(self, pos):
        """El índice del siguiente cuadro clave desde pos (inclusive), dando la vuelta."""
        for i in self.keys:
            if i >= pos:
                return i
        return self.keys[0]


class Projector:
    """Estado de la proyección (§5n), compartido por la conexión de control y la de video."""

    def __init__(self, paths):
        self.clips = [Clip(p) for p in paths]
        for c in self.clips:
            log("video %s: %dx%d, %d cuadros, %d claves" % (c.name, c.size[0], c.size[1], len(c.units), len(c.keys)))
        self.active = 0
        self.on = True  # el celular «proyecta»
        self.lock = threading.Condition()
        self.reset_session()
        self.video = None  # el socket de video activo
        self.slow = False
        self.restart = True  # mandar formato + config + clave

    def reset_session(self):
        self.control = None
        self.screen_wants = False  # la pantalla declaró "project"
        self.watching = False
        self.fps = 30
        self.max = None
        self.want_key = False

    def clip(self):
        return self.clips[self.active]

    def message(self):
        if not self.on:
            return {"t": "proj", "on": False}
        w, h = self.clip().size
        return {"t": "proj", "on": True, "w": w, "h": h}

    def admits(self):
        with self.lock:
            return self.on and self.control is not None and self.screen_wants

    def close_video(self):
        with self.lock:
            video, self.video = self.video, None
            self.lock.notify_all()
        if video is not None:
            try:
                video.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            video.close()

    def heard_info(self, message, channel):
        with self.lock:
            self.screen_wants = "project" in (message.get("caps") or [])
        if not self.screen_wants:
            log("proyección: la pantalla no declara `project`: no mando `proj`")
        elif self.on:
            channel.send(self.message())

    def heard_watch(self, message):
        with self.lock:
            on = bool(message.get("on"))
            if on and not self.watching:
                log("proyección: la pantalla mira → vuelvo a codificar (config + clave)")
            elif not on and self.watching:
                log("proyección: la pantalla dejó de mirar → no mando cuadros")
            self.watching = on
            fps = message.get("fps")
            if isinstance(fps, (int, float)) and fps > 0:
                self.fps = max(1, min(30, int(fps)))
            biggest = message.get("max")
            if isinstance(biggest, (int, float)) and int(biggest) != self.max:
                self.max = int(biggest)
                if max(self.clip().size) > self.max:
                    log("proyección: la pantalla pide lado largo ≤ %d y el video es %dx%d (el simulador no reescala)"
                        % (self.max, self.clip().size[0], self.clip().size[1]))
            if message.get("key"):
                self.want_key = True
            log("projWatch: on=%s max=%s fps=%s (uso %d) key=%s"
                % (message.get("on"), message.get("max"), message.get("fps"), self.fps, bool(message.get("key"))))
            self.lock.notify_all()

    def command(self, word, channel):
        """Órdenes de la terminal: pie, acostado, proyoff, proyon, lento, normal."""
        if word in ("pie", "acostado"):
            found = [i for i, c in enumerate(self.clips) if word in c.name]
            index = found[0] if found else (0 if word == "pie" else 1)
            if index >= len(self.clips):
                log("proyección: no hay un segundo video (pásalo en --project A,B)")
                return
            with self.lock:
                self.active = index
                self.restart = True
                self.lock.notify_all()
            log("proyección: el celular «giró» → %s %dx%d" % (self.clip().name, *self.clip().size))
            if self.on and channel is not None:
                channel.send(self.message())
        elif word == "proyoff":
            with self.lock:
                self.on = False
            log("proyección: apagada (cierro el video)")
            self.close_video()
            if channel is not None:
                channel.send(self.message())
        elif word == "proyon":
            with self.lock:
                self.on = True
                self.restart = True
            log("proyección: prendida")
            if channel is not None and self.screen_wants:
                channel.send(self.message())
        elif word in ("lento", "normal"):
            self.slow = word == "lento"
            log("proyección: hotspot lento (+%d ms por cuadro)" % (SLOW_SECONDS * 1000) if self.slow else "proyección: ritmo normal")

    def attach(self, conn):
        """Una conexión de video nueva cierra la anterior (una a la vez)."""
        with self.lock:
            old, self.video = self.video, conn
            self.restart = True
            self.lock.notify_all()
        if old is not None:
            log("proyección: otra conexión de video: cierro la anterior")
            try:
                old.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def stream(self, conn, sealer):
        """Manda los cuadros por conn mientras sea la conexión de video activa."""
        counter = 0

        def send(kind, pts, payload):
            nonlocal counter
            text = bytes([kind]) + int(pts).to_bytes(8, "big", signed=True) + payload
            sealed = sealer.encrypt(bytes(4) + counter.to_bytes(8, "big"), text, None)
            counter += 1
            if len(sealed) > VIDEO_FRAME_MAX:
                raise ValueError("cuadro de %d bytes: pasa de 2 MiB" % len(sealed))
            conn.sendall(len(sealed).to_bytes(4, "big") + sealed)
            return 4 + len(sealed)

        clip, pos, pts = None, 0, 0
        was_watching, last_key = False, 0.0
        due = time.monotonic()
        frames = sent = 0
        second = time.monotonic()
        while True:
            # La pantalla no escribe nada después de `auth`: si el socket se puede leer es que cerró.
            readable, _, _ = select.select([conn], [], [], 0)
            if readable and not conn.recv(1):
                if self.video is conn:
                    log("video: la pantalla cerró la conexión")
                return
            with self.lock:
                if self.video is not conn or not self.on or self.control is None:
                    return
                if not self.watching:
                    was_watching = False
                    self.lock.wait(0.2)
                    continue
                fps, slow = self.fps, self.slow
                need_config = new_format = False
                now = time.monotonic()
                if self.restart or clip is None:
                    self.restart, self.want_key = False, False
                    clip = self.clip()
                    pos = clip.keys[0]
                    need_config = new_format = True
                elif not was_watching:
                    pos, need_config = clip.next_key(pos), True
                elif self.want_key and now - last_key >= KEY_EVERY:
                    self.want_key = False
                    pos, need_config = clip.next_key(pos + 1), True
                    log("video → cuadro clave a pedido (cuadro %d)" % pos)
                was_watching = True
            if new_format:
                sent += send(FORMAT, pts, json.dumps({"w": clip.size[0], "h": clip.size[1], "codec": "avc"}).encode())
                log("video → formato %dx%d (%s)" % (clip.size[0], clip.size[1], clip.name))
            kind, config, payload = clip.units[pos]
            if need_config:
                last_key = now
            if kind == "key":
                sent += send(CONFIG, pts, config) if need_config else 0
                sent += send(KEY_FRAME, pts, payload)
            else:
                sent += send(FRAME, pts, payload)
            frames += 1
            pts += 1e6 / fps
            pos = (pos + 1) % len(clip.units)
            if time.monotonic() - second >= 1:
                log("video: %d cuadros/s, %.0f KB/s (%s, %d fps%s)"
                    % (frames, sent / 1024 / (time.monotonic() - second), clip.name, fps, ", lento" if slow else ""))
                frames = sent = 0
                second = time.monotonic()
            due = max(due + 1 / fps, time.monotonic() - 1 / fps)
            wait = due - time.monotonic() + (SLOW_SECONDS if slow else 0)
            if wait > 0:
                time.sleep(wait)
            if slow:
                due = time.monotonic()


def order(text, channel, catalog, last_car):
    """Una orden escrita (ver al inicio del archivo) → el mensaje para la pantalla."""
    word, _, rest = text.strip().partition(" ")
    rest = rest.strip()
    if word == "color":
        return {"t": "setCar", "color": rest}
    if word == "gloss":
        return {"t": "setCar", "gloss": float(rest)}
    if word == "name":
        return {"t": "setCar", "name": rest}
    if word == "generic":
        return {"t": "setCar", "id": ""}
    if word == "report":
        return {"t": "report", "id": os.urandom(16).hex()}
    if word == "raw":
        return json.loads(rest)
    if word == "send-pkg":
        car_id, kind, url = rest.split()
        threading.Thread(target=send_package, args=(channel, catalog, car_id, kind, url), daemon=True).start()
        return None
    if word == "car":
        return {"t": "setCar", "id": rest, "entry": catalog.entry(rest)}
    if word == "car-url":
        car_id, url = rest.split()
        entry = catalog.entry(car_id)
        entry["url"] = url
        return {"t": "setCar", "id": car_id, "entry": entry}
    if word == "bomb":
        return {"t": "setCar", "id": rest, "entry": catalog.bomb(rest)}
    if word == "finish":
        message = {"t": "setCar", "finish": rest}
        car_id = last_car.get("id")
        if car_id:
            message["entry"] = catalog.entry(car_id)
        return message
    log("orden desconocida:", text.strip())
    return None


def check_hello(conn, hello, screen_id):
    """Revisa el `hello` de la pantalla (§3). False = cerrar."""
    if hello.get("t") != "hello":
        return False
    if hello.get("v") != 1:
        conn.sendall(b'{"t":"error","code":"version"}\n')
        log("versión desconocida:", hello.get("v"))
        return False
    if hello.get("id") != screen_id:
        log("no conozco esa pantalla (id %s): cierro sin contestar" % hello.get("id"))
        return False
    return True


def answer_hello(conn, lines, hello, key):
    """Contesta el `hello` y revisa el `auth`. Regresa (nc, ns) o None si la pantalla no tiene la llave."""
    nc = base64.b64decode(hello["nc"], validate=True)
    if len(nc) != 16:
        return None
    ns = os.urandom(16)
    answer = {"t": "hello", "v": 1, "ns": base64.b64encode(ns).decode(),
              "mac": base64.b64encode(tag(key, b"LD-LINK-1 srv", nc, ns)).decode()}
    conn.sendall(json.dumps(answer).encode() + b"\n")
    auth = json.loads(lines.read(HELLO_LINE_MAX) or b"{}")
    mac = base64.b64decode(auth.get("mac", ""))
    if auth.get("t") != "auth" or not hmac.compare_digest(mac, tag(key, b"LD-LINK-1 cli", nc, ns)):
        log("la pantalla no tiene la llave: cierro")
        return None
    return nc, ns


def serve_video(conn, lines, hello, screen_id, key, projector):
    """La segunda conexión (§5n): solo celular → pantalla, binaria, con Kvid."""
    if not check_hello(conn, hello, screen_id):
        return
    if projector is None or not projector.admits():
        conn.sendall(b'{"t":"error","code":"idle"}\n')
        log("video: no hay sesión activa o no proyecto: `idle`")
        return
    shake = answer_hello(conn, lines, hello, key)
    if shake is None:
        return
    log("video: saludo correcto")
    conn.settimeout(None)
    projector.attach(conn)
    try:
        projector.stream(conn, AESGCM(tag(key, b"LD-LINK-1 vid", *shake)))
    finally:
        with projector.lock:
            if projector.video is conn:
                projector.video = None
        log("video: conexión terminada")


def serve(conn, lines, hello, args, screen_id, key, current):
    """Atiende la conexión de control. Regresa True si el vínculo terminó (alguien mandó `bye`)."""
    if not check_hello(conn, hello, screen_id):
        return False
    shake = answer_hello(conn, lines, hello, key)
    if shake is None:
        return False
    nc, ns = shake
    log("saludo correcto")
    channel = Channel(conn, tag(key, b"LD-LINK-1 s2c", nc, ns), tag(key, b"LD-LINK-1 c2s", nc, ns))
    caps = [c for c in args.caps.split(",") if c]
    projector = current.get("projector")
    if projector is not None:
        if "project" not in caps:
            caps.append("project")
        with projector.lock:
            projector.reset_session()
            projector.control = channel
    info = {"t": "info", "role": "phone", "app": args.app, "name": args.name, "caps": caps}
    if "car" in caps:
        info["carImg"] = ""
    channel.send(info)
    linked = time.monotonic()
    heard = time.monotonic()
    catalog = current.setdefault("catalog", Catalog(args.catalog))
    last_car = current.setdefault("car", {})
    while True:
        while current.get("orders"):
            text = current["orders"].pop(0)
            if text.strip() in PROJECT_WORDS:
                if projector is None:
                    log("sin --project no hay proyección")
                else:
                    projector.command(text.strip(), channel)
                continue
            try:
                message = order(text, channel, catalog, last_car)
            except Exception as error:
                log("no se pudo armar la orden:", repr(error))
                message = None
            if message is not None:
                channel.send(message)
        if current.pop("bye", False) or (args.bye is not None and time.monotonic() - linked >= args.bye):
            channel.send({"t": "bye", "reason": "unlink"})
            log("me despedí: la pantalla debe olvidar el vínculo")
            return True
        now = time.monotonic()
        if now - heard >= SILENCE_SECONDS:
            log("45 s de silencio: conexión caída")
            return False
        if now - max(heard, channel.last_sent) >= PING_SECONDS:
            channel.send({"t": "ping"})
        conn.settimeout(1)
        try:
            line = lines.read(LINE_MAX)
        except socket.timeout:
            continue
        if line is None:
            log("la pantalla cerró")
            return False
        message = channel.open(line)
        heard = time.monotonic()
        log("←", shown(message))
        kind = message.get("t")
        if projector is not None and kind == "info":
            projector.heard_info(message, channel)
        elif projector is not None and kind == "projWatch":
            projector.heard_watch(message)
        if kind == "car":
            last_car.clear()
            last_car.update(message)
        elif kind == "carJob" and message.get("step") == "need":
            threading.Thread(target=send_package, args=(channel, catalog, message.get("id"), message.get("kind"), None, message.get("ask")), daemon=True).start()
        if kind == "ping":
            channel.send({"t": "pong"})
        elif kind == "bye":
            log("la pantalla se desvinculó: olvido su llave")
            return True


def typed(current):
    """`bye` + Enter se despide de la pantalla conectada; lo demás son órdenes de tu auto (ver al inicio)."""
    for line in sys.stdin:
        if line.strip() == "bye":
            current["bye"] = True
        elif line.strip():
            current.setdefault("orders", []).append(line)


def main():
    parser = argparse.ArgumentParser(description="Simulador del celular para LiteDash (Link v1).")
    parser.add_argument("qr", nargs="?", help="el texto del QR (litedash://link?...)")
    parser.add_argument("--id", help="id de la pantalla (16 hex)")
    parser.add_argument("--key", help="llave en base64url (43 caracteres)")
    parser.add_argument("--port", type=int, default=47600)
    parser.add_argument("--name", default="Simulador de celular")
    parser.add_argument("--app", default="0.1.0-sim")
    parser.add_argument("--bye", type=float, metavar="N", help="despedirse N segundos después de vincularse")
    parser.add_argument("--once", action="store_true", help="terminar al cerrarse la primera conexión")
    parser.add_argument("--beacon", metavar="HOST[:PUERTO]", help="mandar el faro UDP a esa dirección")
    parser.add_argument("--caps", default="", help="capacidades del celular separadas por coma (music,car,state)")
    parser.add_argument("--project", metavar="A.h264[,B.h264]", help="proyectar estos videos (Anexo B) por §5n")
    parser.add_argument("--catalog", default=CATALOG, help="catalogo.json de donde salen las entradas de `car`")
    args = parser.parse_args()

    screen_id, key_text = args.id, args.key
    if not (screen_id and key_text):
        text = args.qr or input("Texto del QR: ").strip()
        link = urlsplit(text)
        fields = parse_qs(link.query)
        if link.scheme != "litedash" or link.netloc != "link" or fields.get("v") != ["1"]:
            sys.exit("Ese texto no es un QR de LiteDash (litedash://link?v=1&...).")
        screen_id, key_text = fields["id"][0], fields["k"][0]
        log("QR de:", fields.get("n", ["—"])[0], "·", fields.get("s", ["—"])[0])
    key = base64.urlsafe_b64decode(key_text + "=" * (-len(key_text) % 4))
    if len(key) != 32:
        sys.exit("La llave debe ser de 32 bytes.")
    log("pantalla %s · código de confirmación %s" % (screen_id, code(key)))

    current = {}
    if args.project:
        try:
            current["projector"] = Projector([p for p in args.project.split(",") if p])
        except (OSError, ValueError) as error:
            sys.exit("No pude leer el video: %s" % error)
    threading.Thread(target=typed, args=(current,), daemon=True).start()
    server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind(("0.0.0.0", args.port))
    server.listen(4)
    server.settimeout(1)
    log("escuchando en el puerto %d" % args.port)
    connected = threading.Event()
    if args.beacon:
        threading.Thread(target=announce, args=(key, args.beacon, connected), daemon=True).start()
        log("faro hacia", args.beacon)
    done = threading.Event()
    control = threading.Lock()  # una conexión de control a la vez, como antes

    def handle(conn, address):
        log("conexión de %s:%d" % address)
        projector = current.get("projector")
        try:
            conn.settimeout(HELLO_SECONDS)
            lines = Lines(conn)
            hello = json.loads(lines.read(HELLO_LINE_MAX) or b"{}")
            log("←", hello)
            if hello.get("ch") == "video":
                serve_video(conn, lines, hello, screen_id, key, projector)
                return
            with control:
                ended = False
                connected.set()
                try:
                    ended = serve(conn, lines, hello, args, screen_id, key, current)
                except Exception as error:  # una línea que no descifra, JSON roto, conexión cortada…
                    log("conexión cerrada:", repr(error))
                finally:
                    connected.clear()
                    if projector is not None:
                        with projector.lock:
                            projector.reset_session()
                        projector.close_video()
                if ended:
                    log("vínculo terminado")
                if ended or args.once:
                    done.set()
        except Exception as error:
            log("conexión cerrada:", repr(error))
        finally:
            conn.close()

    while not done.is_set():
        try:
            conn, address = server.accept()
        except socket.timeout:
            continue
        threading.Thread(target=handle, args=(conn, address), daemon=True).start()

if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
