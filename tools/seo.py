#!/usr/bin/env python3
"""Datos para buscadores e IA de la web (site/).

Pone en cada página un bloque JSON-LD (SoftwareApplication + preguntas frecuentes tomadas de los
<details> que ya se ven en la página) entre <!-- seo:begin --> y <!-- seo:end -->, rehace
site/sitemap.xml y pone al día la versión, el peso, los autos y los países de site/llms.txt. La versión sale de
version.properties y el peso de la APK de la última release de GitHub (con `gh`; si no contesta,
se queda el que ya estaba).

Correr después de publicar una versión o de cambiar preguntas:  python3 tools/seo.py
"""
import datetime
import html
import json
import pathlib
import re
import subprocess

ROOT = pathlib.Path(__file__).resolve().parent.parent
SITE = ROOT / "site"
BASE = "https://litedash.dev"
PLAY = "https://play.google.com/store/apps/details?id=com.irvingguerra.litedash"
PLAY_CONNECT = PLAY + ".connect"
REPO = "https://github.com/IrvingGuerra/litedash"
APK_BYTES = None  # peso exacto, si GitHub contestó: las «veces» se redondean igual que en la página
HEAVIEST_MB = 29.3  # CarWebGuru, el más pesado de la comparativa (tools/compare.py)
AUTHOR = {"@type": "Person", "name": "Irving Guerra", "url": "https://irvingguerra.github.io/"}

FEATURES = {
    "es": [
        "Pantalla de inicio (launcher) para pantallas Android de auto y moto (head units) de 6\" a 11\"",
        "Escáner OBD2 integrado con adaptador ELM327 (Bluetooth, BLE, Wi-Fi o USB): salud del auto, códigos de falla, monitores de verificación, gráficas en vivo, 0 a 100 y registro de viajes",
        "Presión de llantas TPMS con receptor USB, sensores Bluetooth o de fábrica por OBD, con avisos de presión baja y fugas",
        "Control de la radio FM de fábrica de la pantalla (TopWay, NWD, Hengchen) en su propio widget",
        "Reproductor de música USB propio y radio por internet con las estaciones cercanas",
        "Música de Bluetooth y de apps como Spotify o YouTube Music con carátula y controles",
        "Navegación sin conexión en 84 países: baja tu estado, tu región o una zona de OpenStreetMap, busca un lugar, traza la ruta y síguela vuelta por vuelta con tu auto en 3D, sin internet, claves de API ni cuentas",
        "Guía por voz, límite de velocidad de cada calle y avisos de altos, topes, radares y casetas",
        "La pantalla de tu celular en un widget, y mandar un lugar desde el celular, con LiteDash Connect",
        "Mapa en vivo, plano o en 3D, con tu auto en vez de la flecha y el nombre de la calle; también de fondo en el inicio, y acceso directo a Waze y Google Maps",
        "Velocímetro por OBD o GPS con varios estilos, tacómetro, temperatura, gasolina, batería y turbo",
        "Tu auto en 3D de un catálogo de 28 modelos, de tu color y con giro de 360°",
        "Doce Diseños de un toque (acomodo, colores y foto de fondo de día y de noche) y Diseños propios guardados con su nombre",
        "Widgets que se mueven y cambian de tamaño en hasta 5 páginas, con un fondo por página, plantillas de acomodo y tarjetas de vidrio, esmeriladas o lisas con borde opcional",
        "Mandos al volante, día y noche por hora, sensor de luz o faros, pantalla dividida",
        "Acceso directo a Zlink, AutoKit, CarLink y Open Headunit (Android Auto y CarPlay)",
        "App opcional LiteDash Connect: garage con cada auto, historial de viajes, llantas y motor, aspecto y foto de fondo desde el celular, y la música del celular en la pantalla",
        "Todo opcional y apagado de fábrica; funciona desde Android 6.0 con 1 GB de RAM",
    ],
    "en": [
        "Home screen (launcher) for Android car and motorcycle head units from 6\" to 11\"",
        "Built-in OBD2 scanner with an ELM327 adapter (Bluetooth, BLE, Wi-Fi or USB): car health, trouble codes, readiness monitors, live charts, 0–100 timer and trip log",
        "TPMS tire pressure with a USB receiver, Bluetooth sensors or factory sensors over OBD, with low-pressure and leak alerts",
        "Control of the head unit's factory FM radio (TopWay, NWD, Hengchen) in its own widget",
        "Own USB music player and internet radio with nearby stations",
        "Bluetooth music and apps like Spotify or YouTube Music with album art and controls",
        "Offline navigation in 84 countries: download your state, region or an area from OpenStreetMap, search for a place, get a route and follow it turn by turn with your car in 3D, with no internet, API keys or accounts",
        "Voice guidance, each street's speed limit and alerts for stop signs, speed bumps, cameras and tolls",
        "Your phone's screen in a widget, and sending a place from your phone, with LiteDash Connect",
        "Live map, flat or 3D, with your car instead of the arrow and the street name; also as the home screen background, and one-tap Waze and Google Maps",
        "OBD or GPS speedometer in several styles, tachometer, temperature, fuel, battery and boost",
        "Your car in 3D from a catalog of 28 models, in your color, with 360° spin",
        "Twelve one-tap Designs (layout, colors and a day and a night wallpaper photo) and your own saved Designs",
        "Movable, resizable widgets on up to 5 pages, a wallpaper per page, layout templates and glass, frosted or plain cards with an optional border",
        "Steering wheel buttons, day/night by time, light sensor or headlights, split screen",
        "One-tap Zlink, AutoKit, CarLink and Open Headunit (Android Auto and CarPlay)",
        "Optional LiteDash Connect app: a garage with each car, trip, tire and engine history, the screen's look and wallpaper from your phone, and your phone's music on the screen",
        "Everything optional and off by default; runs on Android 6.0 with 1 GB of RAM",
    ],
}

CONNECT_FEATURES = {
    "es": [
        "Lo que suena en tu celular (Spotify, YouTube Music…) en el widget Música de LiteDash",
        "Carátula, avance y controles de reproducción en la pantalla del auto",
        "La pantalla de tu celular en un widget de LiteDash, solo para ver (LiteDash 1.10.0 y Connect 1.2.0)",
        "Manda un lugar desde Compartir en Google Maps, Waze o cualquier app y la pantalla abre la ruta (LiteDash 1.8.0 y Connect 1.1.0)",
        "La siguiente vuelta de Google Maps o Waze en el widget Mapa (LiteDash 1.8.0 y Connect 1.1.0)",
        "Se vincula con un código QR o un código de 6 dígitos; enlace cifrado por el hotspot o Wi-Fi, sin internet",
        "Gratis y sin anuncios",
    ],
    "en": [
        "What's playing on your phone (Spotify, YouTube Music…) in LiteDash's Music widget",
        "Album art, progress and playback controls on your car screen",
        "Your phone's screen in a LiteDash widget, view only (LiteDash 1.10.0 and Connect 1.2.0)",
        "Send a place from Share in Google Maps, Waze or any app and the screen opens the route (LiteDash 1.8.0 and Connect 1.1.0)",
        "The next turn from Google Maps or Waze in the Map widget (LiteDash 1.8.0 and Connect 1.1.0)",
        "Links with a QR code or a 6-digit code; encrypted link over hotspot or Wi-Fi, no internet needed",
        "Free and ad-free",
    ],
}

# Páginas: ruta en la web → (archivo, idioma, qué app describe, ruta de la otra versión).
PAGES = {
    "/": ("index.html", "es", "launcher", "/en/"),
    "/en/": ("en/index.html", "en", "launcher", "/"),
    "/connect/": ("connect/index.html", "es", "connect", "/en/connect/"),
    "/en/connect/": ("en/connect/index.html", "en", "connect", "/connect/"),
    "/compare/": ("compare/index.html", "es", "compare", "/en/compare/"),
    "/en/compare/": ("en/compare/index.html", "en", "compare", "/compare/"),
}
# Solo para el sitemap (sin bloque).
EXTRA = {
    "/privacidad/": ("privacidad/index.html", "es", None, "/en/privacy/"),
    "/en/privacy/": ("en/privacy/index.html", "en", None, "/privacidad/"),
    "/translate/": ("translate/index.html", "es", None, "/en/translate/"),
    "/en/translate/": ("en/translate/index.html", "en", None, "/translate/"),
}


def version():
    for line in (ROOT / "version.properties").read_text().splitlines():
        if line.startswith("VERSION_NAME="):
            return line.split("=", 1)[1].strip()
    raise SystemExit("Sin VERSION_NAME")


def apk_mb(ver):
    """Peso de la APK de la release de ESTA versión (no de la última), para no mezclar versión y peso."""
    try:
        out = subprocess.run(
            ["gh", "release", "view", f"v{ver}", "--repo", "IrvingGuerra/litedash", "--json", "assets",
             "-q", '.assets[] | select(.name=="litedash.apk") | .size'],
            capture_output=True, text=True, timeout=30, check=True).stdout.strip()
        global APK_BYTES
        APK_BYTES = int(out)
        return f"{APK_BYTES / 1e6:.1f}"
    except Exception:
        print(f"Aviso: no hay release v{ver} en GitHub (¿aún no se publica?); se deja el peso anterior")
        return None


def text(fragment):
    """HTML de una respuesta → texto plano."""
    return html.unescape(re.sub(r"<[^>]+>", "", fragment)).strip()


def faqs(page):
    found = re.findall(r"<details><summary>(.*?)</summary>(.*?)</details>", page, re.S)
    return [{"@type": "Question", "name": text(q),
             "acceptedAnswer": {"@type": "Answer", "text": text(a)}} for q, a in found]


def app_data(kind, lang, url, ver, mb):
    if kind == "connect":
        return {
            "@type": "SoftwareApplication",
            "name": "LiteDash Connect",
            "applicationCategory": "UtilitiesApplication",
            "operatingSystem": "Android",
            "description": ("App de celular compañera de LiteDash: pone en la pantalla del auto lo que suena en tu celular, con carátula y controles, la pantalla de tu celular en un widget y los lugares que mandas desde el celular."
                            if lang == "es" else
                            "Companion phone app for LiteDash: shows what's playing on your phone on your car screen, with album art and controls, your phone's screen in a widget and the places you send from your phone."),
            "url": url,
            "installUrl": PLAY_CONNECT,
            "downloadUrl": PLAY_CONNECT,
            "image": f"{BASE}/img/connect/og.jpg",
            "featureList": CONNECT_FEATURES[lang],
            "offers": {"@type": "Offer", "price": "0", "priceCurrency": "USD"},
            "isAccessibleForFree": True,
            "isRelatedTo": {"@type": "SoftwareApplication", "name": "LiteDash", "url": f"{BASE}/"},
            "author": AUTHOR,
            "inLanguage": lang,
        }
    data = {
        "@type": "SoftwareApplication",
        "name": "LiteDash",
        "alternateName": ["LiteDash Launcher", "LiteDash car launcher"],
        "applicationCategory": "UtilitiesApplication",
        "applicationSubCategory": "Car launcher" if lang == "en" else "Launcher para auto",
        "operatingSystem": "Android 6.0+",
        "softwareVersion": ver,
        "description": ("Launcher ligero y de código abierto para pantallas Android de auto y moto: escáner OBD2, presión de llantas TPMS, radio FM de fábrica, reproductor USB, navegación sin conexión, Diseños de un toque con tarjetas de vidrio, velocímetros y tu auto en 3D."
                        if lang == "es" else
                        "Lightweight, open-source launcher for Android car and motorcycle head units: OBD2 scanner, TPMS tire pressure, factory FM radio, USB player, offline navigation, one-tap Designs with glass cards, speedometers and your car in 3D."),
        "url": url,
        "downloadUrl": f"{REPO}/releases/latest/download/litedash.apk",
        "installUrl": PLAY,
        "image": f"{BASE}/img/og{'' if lang == 'es' else '-en'}.jpg",
        "screenshot": f"{BASE}/img/inicio-oscuro{'' if lang == 'es' else '-en'}.webp",
        "featureList": FEATURES[lang],
        "offers": {"@type": "Offer", "price": "0", "priceCurrency": "USD"},
        "isAccessibleForFree": True,
        "license": "https://www.gnu.org/licenses/gpl-3.0.html",
        "sameAs": [REPO, PLAY],
        "author": AUTHOR,
        "inLanguage": lang,
    }
    if mb:
        data["fileSize"] = f"{mb} MB"
    return data


def block(path, lang, kind, other, page, ver, mb):
    url = BASE + path
    graph = []
    if kind in ("launcher", "connect"):
        graph.append(app_data(kind, lang, url, ver, mb))
    q = faqs(page)
    if q:
        graph.append({"@type": "FAQPage", "url": url, "inLanguage": lang, "mainEntity": q})
    lines = [f'  <link rel="alternate" hreflang="x-default" href="{BASE}{path if lang == "en" else other}">']
    if graph:
        doc = json.dumps({"@context": "https://schema.org", "@graph": graph}, ensure_ascii=False, indent=1)
        lines.append('  <script type="application/ld+json">\n' + doc + "\n  </script>")
    return "  <!-- seo:begin -->\n" + "\n".join(lines) + "\n  <!-- seo:end -->\n"


def github_counts():
    """Estrellas, forks y descargas del repo para dejarlas escritas en la portada (si la API de GitHub
    no contesta en el navegador, se ve el número real del día de publicar y no uno viejo)."""
    def gh(*args):
        return subprocess.run(["gh", "api", *args], capture_output=True, text=True, timeout=60, check=True).stdout
    try:
        repo = json.loads(gh("repos/IrvingGuerra/litedash"))
        releases = json.loads(gh("repos/IrvingGuerra/litedash/releases?per_page=100", "--paginate", "--slurp"))
        flat = [r for page in releases for r in (page if isinstance(page, list) else [page])]
        downloads = sum(a["download_count"] for r in flat for a in r["assets"] if a["name"].endswith(".apk"))
        return repo["stargazers_count"], repo["forks_count"], downloads // 100 * 100
    except Exception:
        return None


def bake(page, lang, ver, mb, counts):
    """Escribe en el HTML los números que el JS de la página también refresca en vivo."""
    fmt = lambda n: f"{n:,}"  # es-MX y en-US escriben igual: 10,900
    def put(cls, value):
        nonlocal page
        # La clase tiene que ser una palabra completa del atributo («version» no toca «version-corta»).
        page = re.sub(r'(<(\w+)[^>]*class="(?:[^"]*\s)?' + cls + r'(?:\s[^"]*)?"[^>]*>)[^<]*(</\2>)',
                      lambda m: m.group(1) + value + m.group(3), page)
    put("version-corta", ver)
    if mb:
        put("version", f"{ver} · {mb} MB")
        put("apk-mb", mb)
        # Lo mismo donde no hay JS que lo refresque: el atributo, las veces, la barra y las descripciones.
        page = re.sub(r'(class="apk-mb" value=")[\d.]+', lambda m: m.group(1) + mb, page)
        if APK_BYTES:  # las veces y la barra piden el peso exacto: el redondeado puede dar otro número
            size = APK_BYTES / 1e6
            times = round(HEAVIEST_MB / size)
            page = re.sub(r'(class="apk-veces" value=")\d+(">)\d+', lambda m: f"{m.group(1)}{times}{m.group(2)}{times}", page)
            page = re.sub(r'(apk-barra" style="width:)[\d.]+%', lambda m: f"{m.group(1)}{size / HEAVIEST_MB * 100:.1f}%", page)
        page = re.sub(r'(<meta (?:name|property)="(?:og:|twitter:)?description" content=")([^"]*)"',
                      lambda m: m.group(1) + re.sub(r"\b\d\.\d MB", f"{mb} MB", m.group(2)) + '"', page)
    if counts:
        stars, forks, downloads = counts
        put("gh-estrellas", fmt(stars))
        put("gh-forks", fmt(forks))
        put("gh-descargas", fmt(downloads) + "+")
    return page


def llms(ver, mb):
    """site/llms.txt: la versión (con mes y año), el peso de la APK y los números de autos y países de FEATURES."""
    f = SITE / "llms.txt"
    if not f.exists():
        return
    page = f.read_text()
    today = datetime.date.today()  # el archivo está en inglés (sin depender del locale)
    month = ["January", "February", "March", "April", "May", "June", "July", "August", "September",
             "October", "November", "December"][today.month - 1] + f" {today.year}"
    page = re.sub(r"Latest version: [\d.]+ \([^)]*\)", f"Latest version: {ver} ({month})", page)
    if mb:
        page = re.sub(r"The APK is about [\d.]+ MB", f"The APK is about {mb} MB", page)
        page = re.sub(r"Download size: ~[\d.]+ MB", f"Download size: ~{mb} MB", page)
    if APK_BYTES:
        page = re.sub(r"\d+ times lighter than CarWebGuru", f"{round(HEAVIEST_MB * 1e6 / APK_BYTES)} times lighter than CarWebGuru", page)
    models = re.search(r"catalog of (\d+) models", " ".join(FEATURES["en"]))
    if models:
        page = re.sub(r"catalog of \d+ pre-rendered models", f"catalog of {models.group(1)} pre-rendered models", page)
    countries = re.search(r"in (\d+) countries", " ".join(FEATURES["en"]))
    if countries:
        page = re.sub(r"\b\d+ countries", f"{countries.group(1)} countries", page)
    f.write_text(page)


def main():
    ver = version()
    mb = apk_mb(ver)
    counts = github_counts()
    if mb is None:
        old = re.search(r'"fileSize": "([\d.]+) MB"', (SITE / "index.html").read_text())
        mb = old.group(1) if old else None
    today = datetime.date.today().isoformat()
    urls = []
    for path, (file, lang, kind, other) in {**PAGES, **EXTRA}.items():
        f = SITE / file
        if not f.exists():
            continue
        urls.append((path, lang, other))
        if kind is None:
            continue
        page = f.read_text()
        page = re.sub(r"  <!-- seo:begin -->.*?<!-- seo:end -->\n", "", page, flags=re.S)
        page = page.replace("</head>", block(path, lang, kind, other, page, ver, mb) + "</head>", 1)
        if kind == "launcher":
            page = bake(page, lang, ver, mb, counts)
        f.write_text(page)
    out = ['<?xml version="1.0" encoding="UTF-8"?>',
           '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">']
    for path, lang, other in urls:
        out.append("  <url>")
        out.append(f"    <loc>{BASE}{path}</loc>")
        out.append(f"    <lastmod>{today}</lastmod>")
        es, en = (path, other) if lang == "es" else (other, path)
        out.append(f'    <xhtml:link rel="alternate" hreflang="es" href="{BASE}{es}"/>')
        out.append(f'    <xhtml:link rel="alternate" hreflang="en" href="{BASE}{en}"/>')
        out.append("  </url>")
    out.append("</urlset>")
    (SITE / "sitemap.xml").write_text("\n".join(out) + "\n")
    llms(ver, mb)
    print(f"LiteDash {ver}, APK {mb} MB, GitHub {counts}; {len(urls)} páginas en el sitemap")


if __name__ == "__main__":
    main()
