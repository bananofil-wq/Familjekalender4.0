dump() {
  local name="$1"
  a shell rm -f /data/local/tmp/loppan-ui.xml
  timeout 14 "$adb_bin" -P "$ADB_SERVER_PORT" -s "$serial" shell uiautomator dump /data/local/tmp/loppan-ui.xml >/tmp/loppan-launcher-qa/test/${name}-dump.log 2>&1 || true
  a pull /data/local/tmp/loppan-ui.xml "/tmp/loppan-launcher-qa/test/$name.xml" >/dev/null || true
  a exec-out screencap -p > "/tmp/loppan-launcher-qa/test/$name.png"
}
