#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
w=/tmp/loppan-launcher-qa
mkdir -p "$w"/{test,classes,dex}
out="$w/test"
b="$ANDROID_HOME/build-tools/36.0.0"
adb_bin="$ANDROID_HOME/platform-tools/adb"
export ADB_SERVER_PORT=5037
serial=emulator-5564
a() { "$adb_bin" -s "$serial" "$@"; }
for n in 1119 1121; do
  v="4.3.20261205.$n"
  curl -fSsL --retry 2 "https://github.com/bananofil-wq/Familjekalender4.0/releases/download/v$v/Familjekalender-$v.apk" -o "$w/$n.apk"
  "$b/apksigner" verify --print-certs "$w/$n.apk" | grep -qFi 436f7944e248e24a416a068dd87ec594f964019ca5fffb078b2d17d191aafda9
done
# Synthetic two-tone fixture, no real data or personal images.
python3 - "$out/portrait.png" <<'PY'
import sys,zlib,struct
w,h=560,282
def chunk(name,data): return struct.pack('!I',len(data))+name+data+struct.pack('!I',zlib.crc32(name+data))
px=bytearray()
for y in range(h):
 px.append(0)
 for x in range(w):
  px.extend((237,204,158) if (x-410)**2+(y-104)**2<45**2 else (40+x//12,51+x//20,34+x//25))
open(sys.argv[1],'wb').write(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('!2I5B',w,h,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(px))+chunk(b'IEND',b''))
PY
echo "Starting Android 16 emulator"
"$ANDROID_HOME/emulator/emulator" -accel-check
"$adb_bin" start-server
"$ANDROID_HOME/emulator/emulator" -avd loppan-qa -port 5564 -no-window -no-snapshot -no-boot-anim -no-audio -no-metrics -gpu swiftshader_indirect -memory 4096 -cores 4 -accel on -skip-adb-auth > "$out/emulator.log" 2>&1 &
emu=$!
trap 'timeout 15 "$adb_bin" -s "$serial" logcat -d > "$out/android.log" 2>/dev/null || true; tail -50 "$out/emulator.log"; kill "$emu" 2>/dev/null || true' EXIT
ready=
for i in $(seq 1 36); do
  kill -0 "$emu" || { echo "Emulator exited before launcher test"; exit 11; }
  ready=$(timeout 7 "$adb_bin" -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d "\r" || true)
  if [[ "$ready" == 1 ]]; then break; fi
  if [[ $((i%5)) == 0 ]]; then
    echo "Waiting for guest boot ($i)"
    "$adb_bin" devices -l
  fi
  sleep 4
done
test "$ready" = 1 || { echo "Android never started its launcher"; exit 12; }
echo "Android booted; starting launcher path"
a shell cmd connectivity airplane-mode enable
a shell svc wifi disable
a shell svc data disable
a shell settings put global device_provisioned 1
a shell settings put secure user_setup_complete 1
a shell settings put global animator_duration_scale 0
a shell settings put global transition_animation_scale 0
a shell settings put global window_animation_scale 0
a shell wm size 920x2048
a shell wm density 400
a shell wm dismiss-keyguard
home=$(a shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | grep -E 'nexuslauncher/|launcher3/' | head -1 | xargs)
test -n "$home"
echo "Launcher $home" | tee "$out/launcher.txt"
a shell cmd package set-home-activity "$home" || true
a install -r "$w/1119.apk"
a root
timeout 30 "$adb_bin" -s "$serial" wait-for-device
test "$(a shell id -u | tr -d '\r')" = 0
source seed.sh
source dump.sh
seed -
a shell input keyevent KEYCODE_HOME
sleep 3
dump base-home
# Use the launcher’s actual widget chooser and long-press/drag behavior.
center() { python3 uicoord.py "$out/$1.xml" "$2"; }
a shell input swipe 450 770 450 770 1000
sleep 2
dump widget-menu
xy=$(center widget-menu 'Widgets')
a shell input tap $xy
sleep 3
dump widget-list
list=widget-list
if xy=$(center widget-list 'widgets_search_bar_edit_text'); then
  a shell input tap $xy
  a shell input text Familjekalender
  sleep 2
  dump widget-search
  list=widget-search
else
  for i in $(seq 1 4); do
    if grep -qi 'text="Familjekalendern"' "$out/$list.xml"; then break; fi
    a shell input swipe 450 1400 450 770 550
    sleep 2
    dump widget-list
  done
fi
xy=$(python3 - "$out/$list.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).iter('node'):
 if n.get('class') != 'android.widget.EditText' and n.get('text','').strip().lower() in {'familjekalender','familjekalendern'}:
  x,y,X,Y=map(int,re.findall(r'\d+',n.get('bounds')))
  if X>x and Y>y: print((x+X)//2,(y+Y)//2); break
else: sys.exit(1)
PY
)
a shell input tap $xy
sleep 2
dump widget-expanded
activated=0
for key in widget_preview_container widget_preview widget_cell widget_image; do
  if xy=$(center widget-expanded "$key"); then
    read -r px py <<<"$xy"
    a shell input draganddrop "$px" "$py" 450 580 1200
    activated=1
    break
  fi
done
if [ "$activated" != 1 ]; then
  echo "Launcher widget preview was not found"
  exit 16
fi
sleep 3
dump first-home
for i in $(seq 1 3); do
  if grep -q 'widget_root' "$out/first-home.xml"; then break; fi
  a shell input keyevent KEYCODE_HOME
  a shell input swipe 800 950 180 950 440
  sleep 2
  dump first-home
done
a shell dumpsys appwidget > "$out/appwidget.txt"
id=$(python3 - "$out/appwidget.txt" <<'PY'
import re,sys
s=open(sys.argv[1]).read()
for rec in re.split(r'(?m)^\s*\[\d+\]\s+id=',s)[1:]:
 if 'FamilyCalendarWidget' in rec and 'provider' in rec:
  print(re.match(r'\d+',rec).group()); break
else: sys.exit(1)
PY
)
seed "$id"
a shell input keyevent KEYCODE_HOME
sleep 3
dump home-1119
xy=$(center home-1119 widget_loppan_clock)
read -r x y <<<"$xy"
a shell input swipe "$x" "$y" "$x" "$y" 1200
sleep 2
dump before-tall
read -r hx hy <<<"$(center before-tall widget_resize_bottom_handle || python3 - "$out/before-tall.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).iter('node'):
 if n.get('resource-id','').endswith(':id/widget_root'):
  x,y,X,Y=map(int,re.findall(r'\d+',n.get('bounds')))
  print((x+X)//2,Y); break
else: sys.exit(1)
PY
)"
if [ "$hy" -lt 1480 ]; then a shell input swipe "$hx" "$hy" "$hx" 1620 900; fi
sleep 2
close_resize() {
  local version="$1"
  grep -q 'widget_resize_frame' "$out/resize-$version.xml"
  # Tap actual empty workspace to the right of this near-full-width widget.
  a shell input tap 832 1450
  sleep 2
  dump "tap-after-$version"
  if grep -q 'widget_resize_frame' "$out/tap-after-$version.xml"; then
    a shell input keyevent KEYCODE_BACK
    sleep 2
  fi
  dump "after-$version"
  if grep -q 'widget_resize_frame' "$out/after-$version.xml"; then
    echo "Resize frame did not close on $version"; exit 18
  fi
}
dump resize-1119
close_resize 1119
a install -r "$w/1121.apk"
sleep 3
a shell am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n se.familjekalender.app/.FamilyCalendarWidget --eia appWidgetIds "$id"
a shell input keyevent KEYCODE_HOME
sleep 3
dump home-1121
read -r x y <<<"$(center home-1121 widget_loppan_clock)"
a shell input swipe "$x" "$y" "$x" "$y" 1200
sleep 2
dump resize-1121
close_resize 1121
python3 - "$out" <<'PY'
import sys,re,xml.etree.ElementTree as ET
from pathlib import Path
w=Path(sys.argv[1])
def bounds(n,label):
 r=ET.parse(w/(n+'.xml'))
 for item in r.iter('node'):
  if item.get('resource-id','').endswith(':id/'+label):
   return tuple(map(int,re.findall(r'\d+',item.get('bounds'))))
 raise ValueError(f'{n}: {label} missing')
for v in ('1119','1121'):
 a,b=(bounds(f'{mode}-{v}','widget_content') for mode in ('resize','after'))
 p,q=(bounds(f'{mode}-{v}','widget_loppan_portrait') for mode in ('resize','after'))
 print(f'{v} resize content {a}, after {b}; portrait {p} -> {q}')
 if v=='1121': assert a==b, f'card moved after resize: {a} -> {b}'
PY
