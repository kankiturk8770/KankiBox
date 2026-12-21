#!/usr/bin/env bash
# The VPN on a real Android system: a booting emulator (adb), the debug APK, and a Concord binary
# that serves as the proxy server on the host (10.0.2.2 from the emulator). Imports a server from
# a link, connects from the Quick Settings tile, checks that traffic and DNS go through the tunnel
# and the server, that IPv6 is routed into it, changes the MTU while connected (the tunnel must
# reopen with it), downloads the GeoIP database (the running profile must take it), disconnects.
# Usage: emulator-test.sh APK CONCORD_BINARY WORK_DIR
set -euo pipefail

readonly PKG=app.kankibox
readonly TILE="$PKG/.vpn.ToggleTileService"
readonly SS_PORT=20002
readonly WAIT_S=90 BOOT_WAIT_S=600 GEO_WAIT_S=180 TILE_TRIES=3 TILE_WAIT_S=15
readonly NAME="CI server"
readonly PROBE_HOST=www.gstatic.com

apk="$1"
concord="$2"
work="$3"
mkdir -p "$work/server"
server_pid=""

cleanup() {
  local status=$?
  if [[ -n "$server_pid" ]] && kill -0 "$server_pid" 2> /dev/null; then kill "$server_pid"; fi
  adb logcat -d -s KankiBox:V AndroidRuntime:E > "$work/logcat.txt"
  # On a failure, what was on screen: most failures are a step that never found its button.
  if ((status != 0)); then
    adb exec-out screencap -p > "$work/screen.png"
    adb shell uiautomator dump /sdcard/kb-ui.xml > /dev/null
    adb exec-out cat /sdcard/kb-ui.xml > "$work/ui.txt"
    adb shell run-as "$PKG" ls -la files/core > "$work/core-home.txt" 2>&1
    adb logcat -d --pid="$(adb shell pidof "$PKG" | tr -d '\r')" > "$work/app-logcat.txt" 2>&1
    { adb shell ls -l /sys/class/net; adb shell ip addr; adb shell ip route show table all; adb shell ip -6 route show table all; } > "$work/net.txt" 2>&1
  fi
}
trap cleanup EXIT

step() { echo "emulator-test: $*"; }
fail() {
  echo "emulator-test: FAIL: $*" >&2
  exit 1
}

# Runs "$@" once a second until it succeeds, for at most $1 seconds.
await() {
  local limit="$1" what="$2" i
  shift 2
  for ((i = 0; i < limit; i++)); do
    if "$@"; then return 0; fi
    sleep 1
  done
  fail "timed out after ${limit}s waiting for $what"
}

# A dead emulator process (EMULATOR_PID, when the caller started one) fails at once instead of at the boot limit.
booted() {
  if [[ -n "${EMULATOR_PID:-}" ]] && ! kill -0 "$EMULATOR_PID" 2> /dev/null; then fail "the emulator process exited"; fi
  [[ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" == 1 ]]
}
# Outputs are captured whole before matching: a reader that stops early would cut adb off (SIGPIPE).
# The VPN's interface, whatever number the system gave it. The shell cannot read /sys/class/net/*/ files
# (SELinux), so state and MTU come from ip link.
# Sets TUN_NAME, TUN_FLAGS and TUN_MTU from the first tunN line of ip link; fails when there is none.
tun_read() {
  [[ "$(adb shell ip link | tr -d '\r')" =~ [0-9]+:\ (tun[0-9]+):\ \<([^\>]*)\>\ mtu\ ([0-9]+) ]] || return 1
  TUN_NAME="${BASH_REMATCH[1]}" TUN_FLAGS="${BASH_REMATCH[2]}" TUN_MTU="${BASH_REMATCH[3]}"
}
tun_name() { tun_read && echo "$TUN_NAME"; }
tun_up() { tun_read && [[ ",$TUN_FLAGS," == *",UP,"* ]]; }
tun_gone() { ! tun_read; }
tun_mtu() { tun_read && echo "$TUN_MTU"; }
mtu_is() { tun_read && [[ "$TUN_MTU" == "$1" ]]; }
logged() { [[ "$(adb logcat -d -s KankiBox:V)" == *"$1"* ]]; }

# The centre of the first node on screen whose text or description is $1 (or of class $1).
find_node() {
  adb shell uiautomator dump /sdcard/kb-ui.xml > /dev/null
  adb exec-out cat /sdcard/kb-ui.xml | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
want = sys.argv[1]
for node in ET.parse(sys.stdin).iter("node"):
    if want in (node.get("text"), node.get("content-desc"), node.get("class")):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)' "$1"
}

# The centre of the node named $2 on the same row as the node named $1 (a row's own button).
find_in_row() {
  adb shell uiautomator dump /sdcard/kb-ui.xml > /dev/null
  adb exec-out cat /sdcard/kb-ui.xml | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
label, button = sys.argv[1], sys.argv[2]
nodes = [(n, list(map(int, re.findall(r"\d+", n.get("bounds"))))) for n in ET.parse(sys.stdin).iter("node")]
named = lambda want: [b for n, b in nodes if want in (n.get("text"), n.get("content-desc"))]
for x1, y1, x2, y2 in named(label):
    for bx1, by1, bx2, by2 in named(button):
        if by1 <= (y1 + y2) // 2 <= by2 or y1 <= (by1 + by2) // 2 <= y2:
            print((bx1 + bx2) // 2, (by1 + by2) // 2)
            sys.exit(0)
sys.exit(1)' "$1" "$2"
}

# Taps the button $2 in the row of $1, scrolling down to find it.
tap_in_row() {
  local at i
  for ((i = 0; i < 20; i++)); do
    if at="$(find_in_row "$1" "$2")"; then
      adb shell input tap "${at% *}" "${at#* }"
      return 0
    fi
    adb shell input swipe 540 1700 540 900 300
  done
  fail "'$2' next to '$1' never appeared on screen"
}

# Taps $1, scrolling down to find it when $2 is "scroll".
tap() {
  local at i
  for ((i = 0; i < 20; i++)); do
    if at="$(find_node "$1")"; then
      adb shell input tap "${at% *}" "${at#* }"
      return 0
    fi
    if [[ "${2:-}" == scroll ]]; then adb shell input swipe 540 1700 540 900 300; else sleep 1; fi
  done
  fail "'$1' never appeared on screen"
}

# An HTTP request from the device shell, an app like any other to the VPN.
probe() {
  adb shell "printf 'GET /generate_204 HTTP/1.1\r\nHost: $PROBE_HOST\r\nConnection: close\r\n\r\n' | toybox nc -w 10 $PROBE_HOST 80 | head -1" | tr -d '\r'
}

# The request reached the internet through the proxy server, not around it.
through_server() {
  local before="$1" answer
  answer="$(probe)"
  [[ "$answer" == *" 204"* ]] || fail "no answer through the tunnel: '$answer'"
  await "$WAIT_S" "the server to log the request" served_more "$before"
}

# SystemUI binds a tile service only while Quick Settings is open, and binds it asynchronously: a click
# before that is dropped. Each try waits for the service to log $1, at most TILE_TRIES times.
click_tile() {
  local i j
  for ((i = 0; i < TILE_TRIES; i++)); do
    adb shell cmd statusbar expand-settings
    await "$WAIT_S" "the tile to be listed" tile_listed
    adb shell cmd statusbar click-tile "$TILE"
    for ((j = 0; j < TILE_WAIT_S; j++)); do
      if logged "$1"; then
        adb shell cmd statusbar collapse
        return 0
      fi
      sleep 1
    done
    adb shell cmd statusbar collapse
  done
  fail "the tile click never reached the service ('$1' not logged after $TILE_TRIES tries)"
}
tile_listed() { [[ "$(adb shell dumpsys activity services "$PKG/.vpn.ToggleTileService")" == *"ServiceRecord"* ]]; }
v4_default() { [[ "$(adb shell ip route show table all)" == *"default dev $1 "* ]]; }
v6_default() { [[ "$(adb shell ip -6 route show table all)" == *"default dev $1 "* ]]; }
no_tun_route() { [[ "$(adb shell ip route show table all; adb shell ip -6 route show table all)" != *"dev tun"* ]]; }
crashed() { [[ "$(adb logcat -d -s AndroidRuntime:E)" == *"Process: $PKG"* ]]; }

# How many requests to the probe host the server has relayed (grep -c prints 0 and exits 1 for none).
served() { grep -c -- "--> $PROBE_HOST:80" "$work/server.log" || [[ $? == 1 ]]; }
served_more() { (( $(served) > $1 )); }
server_started() { grep -q 'started' "$work/server.log"; }

step "waiting for the emulator to boot"
await "$BOOT_WAIT_S" "boot" booted
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

step "starting the proxy server"
password="$(openssl rand -hex 16)"
cat > "$work/server/config.yaml" << EOF
log-level: info
mode: rule
listeners:
  - {name: ss-in, type: shadowsocks, listen: 127.0.0.1, port: $SS_PORT, cipher: aes-128-gcm, password: "$password"}
rules: ["MATCH,DIRECT"]
EOF
"$concord" run -d "$work/server" -c "$work/server/config.yaml" > "$work/server.log" 2>&1 &
server_pid=$!
await "$WAIT_S" "the server to listen" server_started

step "installing $apk"
adb install -r -g "$apk"
adb shell appops set "$PKG" ACTIVATE_VPN allow
adb logcat -c

step "importing a server from a link"
userinfo="$(printf 'aes-128-gcm:%s' "$password" | base64 -w0 | tr '+/' '-_' | tr -d '=')"
adb shell "am start -W -a android.intent.action.VIEW -d 'ss://$userinfo@10.0.2.2:$SS_PORT#CI%20server' $PKG" > /dev/null
tap "Import"
await "$WAIT_S" "the server in the list" find_node "$NAME" > /dev/null

step "connecting from the tile"
adb shell cmd statusbar add-tile "$TILE"
click_tile "vpn: connecting"
await "$WAIT_S" "the tunnel" tun_up
await "$WAIT_S" "the VPN to connect" logged "vpn: connected"
tun="$(tun_name)"
step "the tunnel is $tun"
mtu_is 9000 || fail "tunnel MTU is '$(tun_mtu)', want 9000"
# netd installs the VPN's routes shortly after the interface comes up.
await "$WAIT_S" "an IPv4 default route into the tunnel" v4_default "$tun"
await "$WAIT_S" "an IPv6 default route into the tunnel (without it IPv6 would leak)" v6_default "$tun"
resolved="$(adb shell "ping -c 1 -W 2 $PROBE_HOST 2>&1 | head -1" | tr -d '\r')"
[[ "$resolved" == *"(198.18."* ]] || fail "DNS was not answered by the core (fake-ip): '$resolved'"
step "DNS through the core: $resolved"
through_server "$(served)"
step "traffic went through the server"

step "changing the MTU while connected"
adb shell am start -n "$PKG/.ui.MainActivity" > /dev/null
tap "Menu"
tap "Settings"
tap "MTU" scroll
tap "android.widget.EditText"
adb shell input keyevent KEYCODE_MOVE_END
for _ in 1 2 3 4 5 6; do adb shell input keyevent KEYCODE_DEL; done
adb shell input text 1400
tap "Save"
await "$WAIT_S" "the tunnel to reopen with MTU 1400" mtu_is 1400
logged "opening a new tunnel" || fail "the service did not log reopening the tunnel"
through_server "$(served)"
step "the new tunnel carries traffic"

step "downloading the GeoIP database while connected"
tap_in_row "GeoIP" "Update"
await "$GEO_WAIT_S" "the running profile to take the database" logged "geoip true"
through_server "$(served)"

step "disconnecting from the tile"
click_tile "vpn: disconnect"
await "$WAIT_S" "the tunnel to close" tun_gone
await "$WAIT_S" "the tunnel routes to go" no_tun_route
if crashed; then fail "the app crashed"; fi

step "reconnecting from the app's connect button: the state machine must start again after a stop"
adb logcat -c
adb shell am start -n "$PKG/.ui.MainActivity" > /dev/null
adb shell input keyevent KEYCODE_BACK
tap "Connect"
await "$WAIT_S" "the tunnel" tun_up
await "$WAIT_S" "the VPN to connect again" logged "vpn: connected"
mtu_is 1400 || fail "the saved MTU did not survive a reconnect"
through_server "$(served)"
tap "Disconnect"
await "$WAIT_S" "the tunnel to close" tun_gone
if crashed; then fail "the app crashed"; fi
step "all checks passed"
