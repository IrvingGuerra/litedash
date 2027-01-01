#!/usr/bin/env python3
"""
Simulador de un ELM327 por Wi-Fi (TCP) para probar el Taller sin el auto.

    python3 tools/elm327-sim.py [puerto] [--caliente] [--sin-carga] [...]   # 35000 por defecto; --help

En el emulador de Android: Taller → Wi-Fi → 10.0.2.2:35000. Simula un auto con luz de
falla, dos códigos guardados (P0420, P0133), uno pendiente (P0171), el monitor EVAP
pendiente y datos en vivo que cambian (velocidad, rpm, temperatura, gasolina, turbo…).
Para probar las alertas: --caliente (motor a 112 °C) y --sin-carga (alternador sin cargar,
12.2 V con el motor andando). También contesta la presión de llantas de fábrica (Llantas →
Auto (OBD)) como el módulo de su marca: ver MODULES; con --sin-tpms no la da.
--reset-drops: como los escáneres Wi-Fi baratos que cortan la conexión al recibir ATZ.
A 22F40D contesta 5A fijo (para «Datos propios»: con A-40 son 50).
--encabezados: como los clones que ignoran ATH0, el modo 01 llega con "7E8" y el largo.

Para reproducir clones malos (solo en las consultas del modo 01, así la preparación sale siempre):
  --drop-prompt 0.05   omite el ">" en esa fracción de respuestas (LiteDash espera 3 s y resincroniza con ATI)
  --late-prompt 0.05   manda el ">" 3.5 s tarde en esa fracción (pasado el plazo: desfasa la siguiente)
  --engine-off FILE    mientras exista FILE el auto no contesta: "SEARCHING..." y a los 6 s "UNABLE TO CONNECT"
  --no-data 0D,0C      esos PIDs contestan "NO DATA" aunque el auto diga que los tiene

    python3 tools/elm327-sim.py --drop-prompt 0.05 --no-data 0F
"""
import argparse
import math
import os
import random
import socketserver
import time

parser = argparse.ArgumentParser(description="ELM327 simulado por TCP (ver el inicio del archivo).")
parser.add_argument("port", nargs="?", type=int, default=35000, help="puerto (35000 por defecto)")
parser.add_argument("--caliente", action="store_true", help="motor a 112 °C")
parser.add_argument("--sin-temperatura", action="store_true",
                    help='temperaturas "no disponible" (FF), como algunos autos (motor, admisión, aire y aceite)')
parser.add_argument("--sin-carga", action="store_true", help="alternador sin cargar (12.2 V)")
parser.add_argument("--sin-tpms", action="store_true", help="sin presión de llantas de fábrica")
parser.add_argument("--jeep", choices=["wrangler", "gc", "renegade"],
                    help="un Jeep (VIN 1C4…) con su módulo de llantas (740; el Renegade en la red B, 18DAC7F1) en vez del Lancer")
parser.add_argument("--reset-drops", action="store_true", help="corta la conexión al recibir ATZ")
parser.add_argument("--sin-maf", action="store_true", help="sin flujo de aire (10) ni gasto de gasolina (5E)")
parser.add_argument("--dos-computadoras", action="store_true",
                    help="la caja contesta las páginas de PIDs antes que el motor (solo rpm, velocidad y temperatura)")
parser.add_argument("--mixed-codes", action="store_true",
                    help="motor (4 códigos) y caja (4 códigos) contestan a la vez y sus tramas llegan revueltas")
parser.add_argument("--silent-codes", action="store_true",
                    help='a los códigos (03, 07, 0A) contesta "NO DATA", aunque el motor dice tener')
parser.add_argument("--no-voltage", action="store_true", help="sin el PID 42: el voltaje lo mide el adaptador (ATRV, 11.5 V)")
parser.add_argument("--encabezados", action="store_true", help='modo 01 con "7E8" y el largo (ignora ATH0)')
parser.add_argument("--drop-prompt", type=float, default=0.0, metavar="F", help='fracción de respuestas sin ">"')
parser.add_argument("--late-prompt", type=float, default=0.0, metavar="F", help='fracción de respuestas con el ">" 3.5 s tarde')
parser.add_argument("--no-data", default="", metavar="PID,…", help='PIDs (hex) que contestan "NO DATA"')
parser.add_argument("--engine-off", metavar="FILE", help="mientras exista FILE, el auto está apagado (busca 6 s y no conecta)")
ARGS = parser.parse_args()

HOT = ARGS.caliente
NO_TEMPERATURE = ARGS.sin_temperatura
NOT_CHARGING = ARGS.sin_carga
NO_TPMS = ARGS.sin_tpms
HEADERS = ARGS.encabezados
NO_DATA = {int(p, 16) for p in ARGS.no_data.split(",") if p.strip()}
# Lo que tarda el ">" tardío: más que el plazo de LiteDash (3 s).
LATE_PROMPT_S = 3.5
# Lo que busca el adaptador a un auto apagado antes de rendirse.
SEARCH_S = 6
# El protocolo elegido (ATSP): "0"/"6" = el motor ("7" en el Renegade: 29 bits, encabezado DB33F1); "B" = la red de
# carrocería del Renegade (ahí el motor no contesta).
ENGINE_PROTO = "7" if ARGS.jeep == "renegade" else "6"
ENGINE_HEADER = "DB33F1" if ARGS.jeep == "renegade" else "7DF"


class Session:
    """Lo que recuerda el adaptador en una conexión: a qué módulo se le habla (ATSH; de fábrica, el motor) y el
    protocolo (ATSP). Cada conexión empieza con el suyo y ATZ/ATD lo regresan a lo de fábrica, como un ELM real."""

    def __init__(self):
        self.reset()

    def reset(self):
        self.header = ENGINE_HEADER
        self.proto = "0"
        self.headers = False


def multi(data):
    """Una respuesta larga como la da el ELM327 sin encabezados: largo y tramas "0:", "1:"…"""
    lines = ["%03X" % (len(data) // 2), "0:" + data[:12]]
    rest, n = data[12:], 1
    while rest:
        lines.append("%X:" % (n % 16) + rest[:14])
        rest, n = rest[14:], n + 1
    return "\r".join(lines)


def mixed_codes(headers):
    """Motor P0133 P0420 P0171 P0300 y caja P0700 P0715 P0720 P0730, con sus tramas intercaladas."""
    if headers:
        return "7E8100A430401330420\r7E9100A430407000715\r7E92107200730AAAAAA\r7E82101710300AAAAAA"
    return "00A\r0:430401330420\r00A\r0:430407000715\r1:07200730AAAAAA\r1:01710300AAAAAA"


def tpms(module_header, request):
    """La presión de llantas de fábrica: (encabezado, petición) -> respuesta (sin el 62/61), o None."""
    if NO_TPMS:
        return None
    return MODULES.get((module_header, request))


def mitsubishi(request, psi, temp):
    """Mitsubishi GS (ASX, Outlander Sport, Lancer): 13 bytes; psi = d[8]/5, °C = d[9] − 50."""
    def answer():
        # La presión baja poco a poco en la trasera derecha (fuga lenta) para ver que se mueve.
        p = psi - (time.time() - START) / 600 if request == "2125" else psi
        return "61" + request[2:] + "00C20DB9F3830196" + "%02X%02X" % (round(p * 5), temp + 50) + "0F"
    return answer


# (ATSH, petición) -> función que da la respuesta positiva completa: las recetas de FactoryTires.kt
# que se prueban sin auto (el VIN del simulador es de un Lancer: JA3…).
MODULES = {
    ("600", "2123"): mitsubishi("2123", 32, 28),
    ("600", "2126"): mitsubishi("2126", 31, 29),
    ("600", "2124"): mitsubishi("2124", 33, 26),
    ("600", "2125"): mitsubishi("2125", 30, 27),
}



def jeep(request, psi, temp, wrangler):
    """Jeep 740 → 4C0: Wrangler JL/Gladiator = 00, psi×4, °C+50; Grand Cherokee = psi÷0.398, °C+50 (capturas de OBDb)."""
    def answer():
        if wrangler:
            return "62" + request[2:] + "00%02X%02X00055C" % (round(psi * 4), temp + 50)
        return "62" + request[2:] + "%02X%02X0B01DF" % (round(psi / 0.398), temp + 50)
    return answer


def renegade(request, kpa, temp):
    """Renegade, RFHUB por la red B: 62 40Bx, kPa×10 (2 bytes), 00 00, °C+60… (captura real de un Renegade 2016)."""
    def answer():
        return "62" + request[2:] + "%04X0000%02X0183DC0200" % (round(kpa * 10), temp + 60)
    return answer


if ARGS.jeep == "renegade":
    MODULES = {("DAC7F1", "2240B%d" % (i + 1)): renegade("2240B%d" % (i + 1), k, t)
               for i, (k, t) in enumerate([(230.6, -2), (230.6, -3), (208.6, -5), (225.1, -6)])}
elif ARGS.jeep:
    W = ARGS.jeep == "wrangler"
    MODULES = {("740", "22A0F%d" % (i + 1)): jeep("22A0F%d" % (i + 1), p, t, W) for i, (p, t) in enumerate([(36, 20), (35, 21), (33, 19), (34, 22)])}
VIN = {"wrangler": "1C4HJXDG5JW000123", "gc": "1C4RJFBG0LC000123", "renegade": "1C4BU0000GP000123"}.get(ARGS.jeep, "JA32W8FV0AU000123")

# PIDs del modo 01 que "tiene" este auto.
PIDS = {0x01, 0x04, 0x05, 0x06, 0x07, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x1F, 0x21, 0x2F, 0x31, 0x33, 0x42, 0x46, 0x5C, 0x5E}
if ARGS.sin_maf:
    PIDS -= {0x10, 0x5E}
if ARGS.no_voltage:
    PIDS -= {0x42}
# Cuándo "arrancó el motor" (para el PID 1F, tiempo con el motor encendido).
START = time.time()
codes = {"03": ["P0420", "P0133"], "07": ["P0171"], "0A": []}
mil = True


def bitmap(base):
    v = 0
    for i in range(32):
        pid = base + i + 1
        if pid in PIDS or (i == 31 and any(p > pid for p in PIDS)):
            v |= 1 << (31 - i)
    return "%08X" % v


def code_bytes(code):
    first = "PCBU".index(code[0]) << 6 | int(code[1]) << 4 | int(code[2], 16)
    return "%02X%s" % (first, code[3:])


def live(pid):
    t = time.time()
    speed = 60 + 40 * math.sin(t / 6)
    rpm = 900 + speed * 32
    coolant = 112 if HOT else 90
    timing = 12 + speed / 10
    liters_hour = 1.0 + speed / 12
    values = {
        0x04: "%02X" % int(30 + speed / 2),
        0x05: "%02X" % (coolant + 40),
        # Ajuste de mezcla: corto ±3 % que va y viene, largo +2 % fijo (128 = 0 %).
        0x06: "%02X" % (128 + int(3 * math.sin(t / 4))),
        0x07: "%02X" % (128 + round(2 * 128 / 100)),
        # Presión de gasolina 351 kPa (A × 3).
        0x0A: "%02X" % 117,
        0x0E: "%02X" % int((timing + 64) * 2),
        0x11: "%02X" % int((15 + speed / 2) * 255 / 100),
        0x1F: "%04X" % int(t - START),
        0x21: "%04X" % 42,
        # Distancia desde que se borraron los códigos: sube 1 km cada 15 s, para ver contar el servicio por kilometraje.
        0x31: "%04X" % (1234 + int((t - START) / 15)),
        # Admisión de 60 a 160 kPa: con el aire a 78 kPa (CDMX) el turbo llega a ~12 psi.
        0x0B: "%02X" % int(60 + speed),
        0x0C: "%04X" % int(rpm * 4),
        0x0D: "%02X" % int(speed),
        0x0F: "%02X" % (32 + 40),
        0x10: "%04X" % int((3 + speed / 10) * 100),
        0x2F: "%02X" % int(0.62 * 255),
        0x33: "%02X" % 78,
        0x42: "%04X" % (12200 if NOT_CHARGING else 14100),
        0x46: "%02X" % (26 + 40),
        0x5C: "%02X" % (coolant + 5 + 40),
        0x5E: "%04X" % int(liters_hour * 20),
    }
    if NO_TEMPERATURE:
        values.update({p: "FF" for p in (0x05, 0x0F, 0x46, 0x5C)})
    return values.get(pid)


def reply(cmd, session):
    global mil
    cmd = cmd.replace(" ", "").upper()
    if cmd in ("ATZ", "ATD"):
        session.reset()
        return "\r\rELM327 v1.5" if cmd == "ATZ" else "OK"
    if cmd.startswith("ATSH"):
        session.header = cmd[4:]
        return "OK"
    if cmd.startswith("ATSP"):
        session.proto = cmd[4:].lstrip("A") or "0"
        return "OK"
    header, proto = session.header, session.proto
    if cmd in ("ATH0", "ATH1"):
        session.headers = cmd == "ATH1"
        return "OK"
    if cmd == "ATDPN":
        return "AB" if proto == "B" else "A" + ENGINE_PROTO
    # Por la red B solo contesta el RFHUB; un 29 bits fuera de ella, nadie.
    if not cmd.startswith("AT") and (proto == "B") != (ARGS.jeep == "renegade" and header == "DAC7F1"):
        return "NO DATA"
    # El motor solo contesta en su protocolo y con su encabezado (un 7DF que se queda puesto en 29 bits lo deja mudo).
    if not cmd.startswith("AT") and proto not in ("0", ENGINE_PROTO, "B"):
        return "NO DATA"
    if header != ENGINE_HEADER and not cmd.startswith("AT"):
        answer = tpms(header, cmd)
        if answer is None:
            return "NO DATA"
        text = answer()
        return text if len(text) <= 14 else multi(text)
    if cmd == "ATI":
        return "ELM327 v1.5"
    if cmd == "ATRV":
        return "11.5V" if ARGS.no_voltage else "12.6V"
    if cmd.startswith("AT"):
        return "OK"
    if cmd in ("03", "07", "0A"):
        if ARGS.silent_codes:
            return "NO DATA"
        cs = codes[cmd]
        if ARGS.mixed_codes and cmd == "03" and cs:
            return mixed_codes(session.headers)
        if not cs:
            return "%02X00" % (int(cmd, 16) + 0x40)
        return "%02X%02X%s" % (int(cmd, 16) + 0x40, len(cs), "".join(code_bytes(c) for c in cs))
    if cmd == "04":
        codes["03"], codes["07"] = [], []
        mil = False
        return "44"
    if cmd == "0902":
        vin = VIN.encode().hex().upper()
        data = "490201" + vin
        return "014\r0:" + data[0:12] + "\r1:" + data[12:26] + "\r2:" + data[26:40]
    if cmd == "22F40D":
        # Un dato de fabricante para probar «Datos propios»: con la fórmula A-40 da 50.
        return "62F40D5A"
    if len(cmd) == 4 and cmd.startswith("01"):
        out = mode01(cmd)
        return "7E8%02X%s" % (len(out) // 2, out) if HEADERS and out.startswith("41") else out
    return "?"


def mode01(cmd):
    pid = int(cmd[2:], 16)
    if pid in (0x00, 0x20, 0x40, 0x60):
        engine = "41%02X%s" % (pid, bitmap(pid))
        if ARGS.dos_computadoras:
            return "41%02X%s\r%s" % (pid, "88180001" if pid == 0 else "00000000", engine)
        return engine
    if pid == 0x01:
        a = (0x80 if mil else 0) | len(codes["03"])
        # B: los tres continuos soportados y listos. C: catalizador, EVAP, O2, calentador. D: EVAP pendiente.
        return "4101%02X07650%d" % (a, 4 if mil else 0)
    value = live(pid) if pid in PIDS and pid not in NO_DATA else None
    return "41%02X%s" % (pid, value) if value else "NO DATA"


class Handler(socketserver.BaseRequestHandler):
    def handle(self):
        print("Conectado", self.client_address)
        session = Session()
        buf = b""
        while True:
            data = self.request.recv(256)
            if not data:
                break
            buf += data
            while b"\r" in buf:
                line, buf = buf.split(b"\r", 1)
                cmd = line.decode(errors="ignore").strip()
                if not cmd:
                    continue
                if ARGS.engine_off and os.path.exists(ARGS.engine_off) and not cmd.upper().startswith("AT"):
                    print(cmd, "-> apagado")
                    self.request.sendall(b"SEARCHING...")
                    time.sleep(SEARCH_S)
                    self.request.sendall(b"\rUNABLE TO CONNECT\r\r>")
                    continue
                if ARGS.reset_drops and cmd.upper() == "ATZ":
                    print("ATZ -> corte")
                    return
                out = reply(cmd, session)
                prompt = prompt_fate(cmd)
                print(cmd, "->", out.replace("\r", " | "), "" if prompt == "ok" else "[" + prompt + "]")
                if prompt == "drop":
                    self.request.sendall((out + "\r\r").encode())
                elif prompt == "late":
                    self.request.sendall((out + "\r\r").encode())
                    time.sleep(LATE_PROMPT_S)
                    self.request.sendall(b">")
                else:
                    self.request.sendall((out + "\r\r>").encode())


def prompt_fate(cmd):
    """Qué pasa con el ">" de esta respuesta: "ok", "drop" (no se manda) o "late" (tarde). Solo en los datos del
    modo 01 (no en las páginas 0100/0120… de la preparación)."""
    cmd = cmd.replace(" ", "").upper()
    if not cmd.startswith("01") or cmd in ("0100", "0120", "0140", "0160"):
        return "ok"
    r = random.random()
    if r < ARGS.drop_prompt:
        return "drop"
    if r < ARGS.drop_prompt + ARGS.late_prompt:
        return "late"
    return "ok"


if __name__ == "__main__":
    port = ARGS.port
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    with socketserver.ThreadingTCPServer(("0.0.0.0", port), Handler) as server:
        print("ELM327 simulado en el puerto", port)
        server.serve_forever()
