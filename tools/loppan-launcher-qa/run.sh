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
# Use the currently published version as baseline, and a signed PR artifact
# as candidate. This branch cannot publish either artifact.
curl -fSsL --retry 2 "https://github.com/bananofil-wq/Familjekalender4.0/releases/download/v4.3.20261205.1123/Familjekalender-4.3.20261205.1123.apk" -o "$w/baseline.apk"
candidate_run=47567457842
echo "Waiting for signed candidate from pull request build $candidate_run"
timeout 700 gh run watch "$candidate_run" --repo bananofil-wq/Familjekalender4.0 --interval 12 --exit-status
mkdir -p "$w/signed-candidate"
gh run download "$candidate_run" --repo bananofil-wq/Familjekalender4.0 --pattern 'Familjekalender-update-*' -D "$w/signed-candidate"
candidate_apk=$(find "$w/signed-candidate" -name '*.apk' -print -quit)
test -s "$candidate_apk"
cp "$candidate_apk" "$w/candidate.apk"
for n in baseline candidate; do
  "$b/apksigner" verify --print-certs "$w/$n.apk" | grep -qFi 436f7944e248e24a416a068dd87ec594f964019ca5fffb078b2d17d191aafda9
  "$b/aapt2" dump badging "$w/$n.apk" | grep "^package:" | tee "$out/version-$n.txt"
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
a shell wm size 920x1920
a shell wm density 320
a shell wm dismiss-keyguard
home=$(a shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | grep -E 'nexuslauncher/|launcher3/' | head -1 | xargs)
test -n "$home"
echo "Launcher $home" | tee "$out/launcher.txt"
a shell cmd package set-home-activity "$home" || true
a install -r "$w/baseline.apk"
a root
timeout 30 "$adb_bin" -s "$serial" wait-for-device
test "$(a shell id -u | tr -d '\r')" = 0
source seed.sh
source dump.sh
seed -
a shell input keyevent KEYCODE_HOME
sleep 3

empty_test_workspace() {
  test "$(a shell getprop ro.kernel.qemu | tr -d '\r')" = 1
  local pkg=com.google.android.apps.nexuslauncher dir db localdb suffix
  dir="$w/before-picker"
  mkdir -p "$dir"
  a shell am force-stop "$pkg"
  mapfile -t all_dbs < <(a shell "find /data/user/0/$pkg/databases -maxdepth 1 -name '*.db'" | tr -d '\r')
  for db in "${all_dbs[@]}"; do
    localdb="$dir/${db##*/}"
    a pull "$db" "$localdb" >/dev/null
    for suffix in wal shm; do
      if a shell "test -e '$db-$suffix'"; then a pull "$db-$suffix" "$localdb-$suffix" >/dev/null; fi
    done
    if python3 - "$localdb" <<'PY'
import sqlite3,sys
with sqlite3.connect(sys.argv[1]) as db:
 if not db.execute("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='favorites'").fetchone()[0]:
  sys.exit(1)
 db.execute('DELETE FROM favorites WHERE container=-100')
 db.commit()
 db.execute('PRAGMA wal_checkpoint(TRUNCATE)')
PY
    then
      a push "$localdb" /data/local/tmp/loppan-qa-empty.db >/dev/null
      a shell "cat /data/local/tmp/loppan-qa-empty.db > '$db'; rm -f '$db-wal' '$db-shm'; restorecon '$db'"
    fi
  done
  a shell am start -W -n "$home" -a android.intent.action.MAIN -c android.intent.category.HOME
  sleep 3
}
empty_test_workspace
dump base-home
# Use the launcher’s actual widget chooser and long-press/drag behavior.
center() { python3 uicoord.py "$out/$1.xml" "$2"; }
a shell input swipe 450 1150 450 1150 1000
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
dump home-baseline
# Work with actual launcher frame bounds, not assumed widget dimensions.
bounds() {
  python3 - "$out/$1.xml" "$2" <<'PY'
import re,sys,xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).iter('node'):
 if n.get('resource-id','').endswith(':id/'+sys.argv[2]):
  print(' '.join(re.findall(r'\d+',n.get('bounds')))); break
else: sys.exit(1)
PY
}
resize_cycles() {
  local v="$1" n label from bx by bX bY hx hy to x y
  for n in 1 2 3; do
    label="$v-$n"
    if [ "$n" = 1 ]; then from="home-$v"; else from="after-$v-$((n-1))"; fi
    read -r x y <<<"$(center "$from" widget_loppan_clock)"
    a shell input swipe "$x" "$y" "$x" "$y" 1200
    sleep 2
    dump "before-$label"
    read -r bx by bX bY <<<"$(bounds "before-$label" widget_resize_frame)"
    hx=$(((bx+bX)/2))
    hy=$((bY-3))
    if xy=$(center "before-$label" widget_resize_bottom_handle); then
      read -r hx hy <<<"$xy"
    fi
    if [ "$n" = 2 ]; then
      to=$((hy-450))
    else
      to=$((hy+530))
      if [ "$to" -gt 1800 ]; then to=1800; fi
    fi
    a shell input swipe "$hx" "$hy" "$hx" "$to" 850
    sleep 3
    dump "resize-$label"
    grep -q 'widget_resize_frame' "$out/resize-$label.xml"
    # Same dismissal as the previous verified run: tap blank workspace beside the card.
    a shell input tap 890 1510
    sleep 2
    dump "tap-after-$label"
    if grep -q 'widget_resize_frame' "$out/tap-after-$label.xml"; then
      a shell input keyevent KEYCODE_BACK
      sleep 2
    fi
    dump "after-$label"
    if grep -q 'widget_resize_frame' "$out/after-$label.xml"; then
      echo "Resize frame did not close on $label"; return 18
    fi
  done
}
prepare_full() {
  local v="$1" x y x1 y1
  read -r x y <<<"$(center "home-$v" widget_loppan_clock)"
  a shell input swipe "$x" "$y" "$x" "$y" 1200
  sleep 2
  dump "initial-frame-$v"
  if xy=$(center "initial-frame-$v" widget_resize_right_handle); then
    read -r x1 y1 <<<"$xy"
    if [ "$x1" -lt 835 ]; then a shell input swipe "$x1" "$y1" 890 "$y1" 900; fi
  fi
  sleep 2
  dump "wide-frame-$v"
  if xy=$(center "wide-frame-$v" widget_resize_top_handle); then
    read -r x1 y1 <<<"$xy"
    if [ "$y1" -gt 150 ]; then a shell input swipe "$x1" "$y1" "$x1" 126 900; fi
  fi
  sleep 2
  dump "top-frame-$v"
  if xy=$(center "top-frame-$v" widget_resize_bottom_handle); then
    read -r x1 y1 <<<"$xy"
    if [ "$y1" -lt 1400 ]; then a shell input swipe "$x1" "$y1" "$x1" 1470 900; fi
  fi
  sleep 3
  dump "full-resize-$v"
  grep -q 'widget_resize_frame' "$out/full-resize-$v.xml"
  a shell input tap 890 1510
  sleep 2
  dump "full-tap-after-$v"
  if grep -q 'widget_resize_frame' "$out/full-tap-after-$v.xml"; then
    a shell input keyevent KEYCODE_BACK
    sleep 2
  fi
  dump "full-after-$v"
  if grep -q 'widget_resize_frame' "$out/full-after-$v.xml"; then
    echo "Resize frame did not close on full $v"; return 18
  fi
  cp "$out/full-after-$v.xml" "$out/home-$v.xml"
}

place_on_tall_test_page() {
  local l=com.google.android.apps.nexuslauncher dry db target paired component
  dry="$w/launcher-layout"
  mkdir -p "$dry"
  a shell am force-stop "$l"
  mapfile -t launcher_dbs < <(a shell "find /data/user/0/$l/databases -name '*.db' -maxdepth 1" | tr -d '\r')
  for db in "${launcher_dbs[@]}"; do
    a pull "$db" "$dry/${db##*/}" >/dev/null
    for paired in wal shm; do
      if a shell "test -e '$db-$paired'"; then a pull "$db-$paired" "$dry/${db##*/}-$paired" >/dev/null; fi
    done
  done
  target=$(python3 - "$dry" "$id" <<'PY'
import sqlite3,sys
from pathlib import Path
w=Path(sys.argv[1])
for path in w.glob('*.db'):
 try:
  with sqlite3.connect(path) as db:
   row=db.execute('SELECT screen,cellX,cellY,spanX,spanY FROM favorites WHERE appWidgetId=?', (int(sys.argv[2]),)).fetchone()
   if row is None: continue
   old,x,y,width,height=row
   existing=db.execute('SELECT max(screen) FROM favorites WHERE container=-100').fetchone()[0]
   dst=max(0,existing or 0)+1
   # Only reposition this synthetic widget on an otherwise empty test page.
   db.execute('UPDATE favorites SET screen=?, cellY=0, spanY=? WHERE appWidgetId=?',(dst,height+y,int(sys.argv[2])))
   db.commit()
   db.execute('PRAGMA wal_checkpoint(TRUNCATE)')
   (w/'geometry.txt').write_text(f'Before: {row}; page: {dst}; top row: 0; span: {width}x{height+y}\n')
   print(path.name)
   break
 except sqlite3.DatabaseError as exc:
  print(f'Skipping {path.name}: {exc}',file=sys.stderr)
else: sys.exit('Could not locate the native launcher widget in its DB')
PY
)
  cat "$dry/geometry.txt" | tee "$out/launcher-layout.txt"
  db="/data/user/0/$l/databases/$target"
  a push "$dry/$target" /data/local/tmp/loppan-qa-launcher.db >/dev/null
  a shell "cat /data/local/tmp/loppan-qa-launcher.db > '$db'; rm -f '$db-wal' '$db-shm'; restorecon '$db'"
  a shell am start -W -n "$home" -a android.intent.action.MAIN -c android.intent.category.HOME
  sleep 3
  select_tall_page tall-page-baseline
}
select_tall_page() {
  local capture="$1"
  dump "$capture"
  for i in 1 2 3 4; do
    if grep -q 'se.familjekalender.app:id/widget_date"' "$out/$capture.xml"; then return 0; fi
    a shell input swipe 800 720 160 720 500
    sleep 2
    dump "$capture"
  done
  echo "Tall launcher test page was not visible"
  return 19
}
close_tall() {
  local v="$1" x y
  read -r x y <<<"$(center "tall-page-$v" widget_date)"
  a shell input swipe "$x" "$y" "$x" "$y" 1200
  sleep 2
  dump "tall-resize-$v"
  grep -q 'widget_resize_frame' "$out/tall-resize-$v.xml"
  a shell dumpsys appwidget > "$out/tall-options-before-$v.txt"
  a shell input tap 890 1510
  sleep 2
  dump "tall-tap-after-$v"
  if grep -q 'widget_resize_frame' "$out/tall-tap-after-$v.xml"; then
    a shell input keyevent KEYCODE_BACK
    sleep 2
  fi
  dump "tall-after-$v"
  if grep -q 'widget_resize_frame' "$out/tall-after-$v.xml"; then return 18; fi
  a shell dumpsys appwidget > "$out/tall-options-after-$v.txt"
}

prepare_full baseline
place_on_tall_test_page
close_tall baseline
seed "$id" ORIGINAL_WIDGET
a shell input keyevent KEYCODE_HOME
sleep 3
select_tall_page tall-page-original
close_tall original
a install -r "$w/candidate.apk"
sleep 3
seed "$id" LOPPAN_WIDGET
a shell input keyevent KEYCODE_HOME
sleep 3
select_tall_page tall-page-candidate
close_tall candidate
python3 - "$out" <<'PY' | tee "$out/geometry.txt"
import sys,re,xml.etree.ElementTree as ET
from pathlib import Path
w=Path(sys.argv[1])
def bounds(n,label,optional=False):
 r=ET.parse(w/(n+'.xml'))
 for item in r.iter('node'):
  if item.get('resource-id','').endswith(':id/'+label):
   return tuple(map(int,re.findall(r'\d+',item.get('bounds'))))
 if optional: return None
 raise ValueError(f'{n}: {label} missing')

geometry={}
for v in ('baseline','original','candidate'):
 f=bounds(f'tall-resize-{v}','widget_resize_frame')
 a,b=(bounds(f'tall-{mode}-{v}','widget_content') for mode in ('resize','after'))
 p,q=(bounds(f'tall-{mode}-{v}','widget_loppan_portrait',optional=True) for mode in ('resize','after'))
 geometry[v]=(f,a,b,p,q)
 print(f'{v} tall frame {f}; card {a} -> {b}; portrait {p} -> {q}')
old,ref,new=(geometry[k] for k in ('baseline','original','candidate'))
assert old[0] == ref[0] == new[0], 'Theme comparison was not in the same native slot'
assert ref[3] is None and ref[4] is None, 'Nuvarande theme did not take effect'
assert new[1] == new[2], 'Candidate card moved on exit'
assert new[2] == ref[2], f'Candidate footprint {new[2]} did not match Nuvarande {ref[2]}'
assert new[3] is not None and new[3] == new[4], 'Candidate did not keep a visible photo on exit'
assert old[2] != ref[2], 'Baseline did not reproduce the reported mismatch'
assert (new[4][2]-new[4][0],new[4][3]-new[4][1]) == (old[4][2]-old[4][0],old[4][3]-old[4][1]), 'Portrait size changed'
for id in ('widget_quick_add','widget_todo','widget_shopping','widget_event_list','widget_week_reminders_title'):
 bounds('tall-after-candidate',id)
PY
