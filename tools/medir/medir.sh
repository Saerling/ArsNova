#!/usr/bin/env bash
# Consumo de la app en un emulador de tableta. El mismo guion antes y después: solo cambia el APK.
set -u
P=com.arsnova; A=$P/.MainActivity
mkdir -p medidas
say() { echo "$*" | tee -a $R; }
ADB=$(command -v adb); adb() { timeout 90 "$ADB" "$@"; }   # si el emulador se cae, no esperar para siempre
adb root; adb wait-for-device; sleep 3
# sin red: que no salga el aviso de versión nueva encima de las capturas
adb shell svc wifi disable; adb shell svc data disable
# todas las versiones de tools/medir/version, una tras otra en el mismo emulador y con el mismo guion
for TAG in $(cat tools/medir/version); do
R=medidas/$TAG.txt; : > $R
adb uninstall $P >/dev/null 2>&1
say "version $TAG"
say "apk_bytes $(stat -c%s app-$TAG.apk)"
adb install -r -g app-$TAG.apk
APPDIR=$(adb shell pm path $P | head -1 | sed 's/package://; s#/base.apk##' | tr -d '\r')
say "instalado_recien_kb $(adb shell du -sk $APPDIR | cut -f1)"
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 0
adb shell cmd uimode night yes
adb shell am start -W -n $A >/dev/null; sleep 8; adb shell am force-stop $P
python3 tools/medir/sembrar.py /tmp/nb
U=$(adb shell stat -c %u /data/data/$P | tr -d '\r')
adb shell mkdir -p /data/data/$P/files/nb; adb shell rm -f /data/data/$P/files/nb/index.json
adb push /tmp/nb/. /data/data/$P/files/nb/ >/dev/null
adb shell chown -R $U:$U /data/data/$P/files; adb shell chcon -R $(adb shell ls -dZ /data/data/$P | awk '{print $1}') /data/data/$P/files
adb shell am start -W -n $A >/dev/null; sleep 10; adb shell am force-stop $P
T=""
for i in 1 2 3 4 5 6 7 8 9; do
  adb shell am force-stop $P; sleep 3
  T="$T $(adb shell am start -W -n $A | grep TotalTime | tr -dc '0-9')"
  sleep 5
done
say "arranque_ms $T"
say "cuadernos_listados $(adb shell cat /data/data/$P/files/nb/index.json | grep -o '"id"' | wc -l)"
say "arranque_mediana_ms $(echo $T | tr ' ' '\n' | sort -n | sed -n 5p)"
# lo mismo con las animaciones quitadas (la versión nueva abre entonces sin portada): dice cuánto cuesta la portada
adb shell settings put global animator_duration_scale 0; T=""
for i in 1 2 3 4 5 6 7 8 9; do
  adb shell am force-stop $P; sleep 3
  T="$T $(adb shell am start -W -n $A | grep TotalTime | tr -dc '0-9')"
  sleep 5
done
adb shell settings put global animator_duration_scale 1
say "arranque_sin_animaciones_ms $T"
say "arranque_sin_animaciones_mediana_ms $(echo $T | tr ' ' '\n' | sort -n | sed -n 5p)"
# restos de una importación cortada (50 MB, como los que deja StarNote): ¿siguen después de abrir la app?
adb shell am force-stop $P
adb shell mkdir -p /data/data/$P/cache; adb shell dd if=/dev/zero of=/data/data/$P/cache/starnote-resto.zip bs=1048576 count=50 2>/dev/null
adb shell chown -R $U:$U /data/data/$P/cache; adb shell chcon -R $(adb shell ls -dZ /data/data/$P | awk '{print $1}') /data/data/$P/cache
sleep 2
adb shell am force-stop $P; sleep 2
adb shell am start -W -n $A >/dev/null; sleep 1; adb exec-out screencap -p > medidas/$TAG-1-apertura.png
sleep 14; adb exec-out screencap -p > medidas/$TAG-2-inicio.png
PID=$(adb shell pidof $P | tr -d '\r')
say "memoria_pss_kb $(adb shell dumpsys meminfo $P | grep -E 'TOTAL PSS|TOTAL:' | head -1 | tr -s ' ' | sed 's/^ *//' | grep -oE '[0-9]+' | head -1)"
adb shell dumpsys meminfo $P | sed -n '/App Summary/,/TOTAL/p' | tee -a $R
j() { adb shell cat /proc/$PID/stat | awk '{print $14+$15}'; }
a=$(j); adb shell dumpsys gfxinfo $P reset >/dev/null; sleep 20; b=$(j)
say "cpu_en_reposo_ticks_20s $((b-a))"
say "cuadros_en_reposo_20s $(adb shell dumpsys gfxinfo $P | grep 'Total frames rendered' | head -1 | tr -dc '0-9')"
tocar() { # toca el elemento cuyo texto o descripción es $1
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
  python3 - "$1" <<'PY' > /tmp/xy || return 1
import re,sys
x=open('/tmp/u.xml').read()
for n in re.findall(r'<node [^>]*>', x):
    if re.search(r'(text|content-desc)="%s"' % re.escape(sys.argv[1]), n):
        a,b,c,d=map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups()); print((a+c)//2,(b+d)//2); break
else: sys.exit(1)
PY
  adb shell input tap $(cat /tmp/xy); sleep 3
}
foto() { adb exec-out screencap -p > medidas/$TAG-$1.png; }
pss() { adb shell dumpsys meminfo $P | grep -E 'TOTAL PSS|TOTAL:' | head -1 | grep -oE '[0-9]+' | head -1; }
say "restos_de_importar_que_quedan_kb $(adb shell "du -sk /data/data/$P/cache/starnote-resto.zip 2>/dev/null || echo 0" | awk '{print $1}')"
say "datos_kb $(adb shell du -sk /data/data/$P | cut -f1)"
say "cache_kb $(adb shell du -sk /data/data/$P/cache | cut -f1)"
say "instalado_kb $(adb shell du -sk $APPDIR | cut -f1)"
if tocar "Entrenar"; then foto 3-entrenar; tocar "Inicio"; fi
if tocar "Ajustes"; then foto 4-ajustes; adb shell input keyevent 4; sleep 2; fi
adb shell input keyevent 3; sleep 6
say "memoria_en_segundo_plano_pss_kb $(pss)"
adb logcat -d -b crash | grep -m20 -E "FATAL|$P" | tee -a $R
done
# ¿al actualizar encima (lo que pasa en la tablet) siguen los cuadernos?
set -- $(cat tools/medir/version); R=medidas/actualizar.txt; : > $R
adb uninstall $P >/dev/null 2>&1; adb install -r -g app-$1.apk; adb shell am start -W -n $A >/dev/null; sleep 8; adb shell am force-stop $P
U=$(adb shell stat -c %u /data/data/$P | tr -d '\r'); adb shell mkdir -p /data/data/$P/files/nb; adb shell rm -f /data/data/$P/files/nb/index.json
adb push /tmp/nb/. /data/data/$P/files/nb/ >/dev/null; adb shell chown -R $U:$U /data/data/$P/files; adb shell chcon -R $(adb shell ls -dZ /data/data/$P | awk '{print $1}') /data/data/$P/files
adb shell am start -W -n $A >/dev/null; sleep 10; adb shell am force-stop $P
adb install -r -g app-$2.apk; adb shell am start -W -n $A >/dev/null; sleep 14
adb exec-out screencap -p > medidas/actualizar.png
U2=$(adb shell stat -c %u /data/data/$P | tr -d '\r'); say "uid_antes_y_despues $U $U2"
say "cuadernos_en_indice_tras_actualizar $(adb shell cat /data/data/$P/files/nb/index.json | grep -o '"id"' | wc -l)"
