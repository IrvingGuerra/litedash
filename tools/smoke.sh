#!/usr/bin/env bash
# Prueba de humo en TODOS los emuladores o pantallas conectados (Android 6 incluido):
# instala la APK, abre LiteDash, espera, y revisa que siga viva y que no haya tronado.
# Es la pasada mínima antes de publicar: lo que cambia por versión de Android (ramas
# SDK_INT, memoria, red) se prueba a mano en LD_A6; esto solo atrapa lo que se cae.
#
# Uso: tools/smoke.sh [APK]      (por defecto compila playDebug)
set -euo pipefail
cd "$(dirname "$0")/.."
source tools/lib.sh

ACT=$PKG/.MainActivity
APK=${1:-}
if [ -z "$APK" ]; then
  ./gradlew -q :app:assemblePlayDebug
  APK=app/build/outputs/apk/play/debug/app-play-debug.apk
fi

serials=$(adb devices | awk 'NR > 1 && $2 == "device" {print $1}')
[ -n "$serials" ] || { echo "No hay dispositivos conectados"; exit 1; }

failed=0
for serial in $serials; do
  SERIAL_ARGS=(-s "$serial")
  sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
  name=$(adb emu avd name 2>/dev/null | head -1 | tr -d '\r' || true)
  [ -n "$name" ] || name=$(adb shell getprop ro.product.model | tr -d '\r')
  printf '%-28s API %-3s ' "$name" "$sdk"
  # En Android 6 `adb install` acaba bien aunque la rechace (otra firma): se probaba la versión que ya estaba.
  installed=$(adb install -r -t "$APK" 2>&1 || true)
  grep -q '^Success' <<<"$installed" || { echo "FALLÓ instalar: $(grep -m1 Failure <<<"$installed")"; failed=1; continue; }
  adb shell am force-stop $PKG
  adb logcat -c
  adb shell am start -W -n $ACT >/dev/null
  # Hasta que pase la animación de entrada y el inicio quede quieto (Android 6 en 1 GB tarda más);
  # si algo se mueve sin parar, al tope se revisa igual.
  wait_idle 30 || true
  alive=$(adb shell pidof $PKG 2>/dev/null | tr -d '\r' || true)
  crashes=$(adb logcat -d -s AndroidRuntime:E | grep -c "$PKG" || true)
  if [ -n "$alive" ] && [ "$crashes" = 0 ]; then
    echo "OK"
  else
    echo "FALLÓ (viva: ${alive:-no}, errores: $crashes)"
    adb logcat -d -s AndroidRuntime:E | head -40
    failed=1
  fi
done
exit $failed
