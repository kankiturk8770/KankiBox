#!/usr/bin/env bash
# Runs CoreEndToEndTest against the real Concord core and local Xray servers on loopback:
# VLESS REALITY (Vision and XHTTP), VLESS WS over a self-signed TLS (allowInsecure), VMess WS,
# Trojan TLS, Shadowsocks 2022 and WireGuard (a .conf file and a v2rayNG wireguard:// link).
# Keys, UUIDs and the certificate are made fresh for every run; nothing secret is kept.
#
#   KB_XRAY_BIN=/path/to/xray KB_CONCORD_BIN=/path/to/concord ./scripts/e2e-local.sh
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
xray="${KB_XRAY_BIN:?set KB_XRAY_BIN to an Xray binary}"
concord="${KB_CONCORD_BIN:?set KB_CONCORD_BIN to a Concord desktop binary}"
for tool in openssl python3 curl; do
  command -v "$tool" > /dev/null || { echo "e2e: $tool is required" >&2; exit 1; }
done

work="$(mktemp -d)"
pids=()
cleanup() {
  local pid
  for pid in "${pids[@]}"; do kill "$pid" 2> /dev/null || echo "e2e: process $pid already stopped"; done
  if [[ "${KB_E2E_KEEP:-0}" == 1 ]]; then echo "e2e: kept $work"; else rm -rf "$work"; fi
}
trap cleanup EXIT

readonly HTTP_PORT=31080 VISION_PORT=31001 XHTTP_PORT=31002 VMESS_PORT=31003
readonly TROJAN_PORT=31004 SS_PORT=31005 WG_PORT=31006 VLESS_TLS_PORT=31007
# The page mimics a Cloudflare trace: the core's exit probe takes only a body naming a public
# address, and the app reads the exit from `ip=` and `loc=` (a documentation address here).
readonly EXIT_IP="203.0.113.7" EXIT_LOC="IR"
# The test page is served on this host's own address: a WireGuard peer cannot reach loopback.
target_ip="$(hostname -I | awk '{print $1}')"
[[ "$target_ip" =~ ^[0-9]+(\.[0-9]+){3}$ ]] || { echo "e2e: no IPv4 address on this host" >&2; exit 1; }
readonly TARGET="http://$target_ip:$HTTP_PORT/"

mkdir -p "$work/www" "$work/inputs"
printf 'ip=%s\nloc=%s\n' "$EXIT_IP" "$EXIT_LOC" > "$work/www/index.html"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 1 \
  -subj "/CN=test.example.com" -addext "subjectAltName=DNS:test.example.com" \
  -keyout "$work/key.pem" -out "$work/cert.pem" 2> /dev/null

uuid="$("$xray" uuid)"
reality="$("$xray" x25519)"
reality_private="$(awk -F': ' '/^PrivateKey/ {print $2}' <<< "$reality")"
reality_public="$(awk -F': ' '/PublicKey/ {print $2}' <<< "$reality")"
short_id="$(openssl rand -hex 8)"
wg_server="$("$xray" wg)"
wg_client="$("$xray" wg)"
wg_server_private="$(awk -F': ' '/^PrivateKey/ {print $2}' <<< "$wg_server")"
wg_server_public="$(awk -F': ' '/PublicKey/ {print $2}' <<< "$wg_server")"
wg_client_private="$(awk -F': ' '/^PrivateKey/ {print $2}' <<< "$wg_client")"
wg_client_public="$(awk -F': ' '/PublicKey/ {print $2}' <<< "$wg_client")"
# The wireguard:// link is a second peer: one key used from two sockets would fight over the endpoint.
wg_link="$("$xray" wg)"
wg_link_private="$(awk -F': ' '/^PrivateKey/ {print $2}' <<< "$wg_link")"
wg_link_public="$(awk -F': ' '/PublicKey/ {print $2}' <<< "$wg_link")"
ss_password="$(openssl rand -base64 16)"
trojan_password="$(openssl rand -hex 12)"

python3 - "$work/server.json" << PY
import json, sys
# REALITY borrows the handshake of Xray's own TLS inbound: a Go TLS 1.3 server that, like real
# dests, takes X25519MLKEM768 (OpenSSL 3.0's s_server does not, and clients then fail to authenticate).
reality = {"show": False, "dest": "127.0.0.1:$TROJAN_PORT", "xver": 0, "serverNames": ["test.example.com"],
           "privateKey": "$reality_private", "shortIds": ["$short_id"]}
tls = {"certificates": [{"certificateFile": "$work/cert.pem", "keyFile": "$work/key.pem"}]}
inbounds = [
    {"listen": "127.0.0.1", "port": $VISION_PORT, "protocol": "vless",
     "settings": {"clients": [{"id": "$uuid", "flow": "xtls-rprx-vision"}], "decryption": "none"},
     "streamSettings": {"network": "tcp", "security": "reality", "realitySettings": reality}},
    {"listen": "127.0.0.1", "port": $XHTTP_PORT, "protocol": "vless",
     "settings": {"clients": [{"id": "$uuid"}], "decryption": "none"},
     "streamSettings": {"network": "xhttp", "xhttpSettings": {"path": "/x", "mode": "auto"}, "security": "reality", "realitySettings": reality}},
    {"listen": "127.0.0.1", "port": $VLESS_TLS_PORT, "protocol": "vless",
     "settings": {"clients": [{"id": "$uuid"}], "decryption": "none"},
     "streamSettings": {"network": "ws", "wsSettings": {"path": "/vl"}, "security": "tls", "tlsSettings": tls}},
    {"listen": "127.0.0.1", "port": $VMESS_PORT, "protocol": "vmess",
     "settings": {"clients": [{"id": "$uuid"}]},
     "streamSettings": {"network": "ws", "wsSettings": {"path": "/vm"}}},
    {"listen": "127.0.0.1", "port": $TROJAN_PORT, "protocol": "trojan",
     "settings": {"clients": [{"password": "$trojan_password"}]},
     "streamSettings": {"network": "tcp", "security": "tls", "tlsSettings": tls}},
    {"listen": "127.0.0.1", "port": $SS_PORT, "protocol": "shadowsocks",
     "settings": {"method": "2022-blake3-aes-128-gcm", "password": "$ss_password", "network": "tcp,udp"}},
    {"listen": "127.0.0.1", "port": $WG_PORT, "protocol": "wireguard",
     "settings": {"secretKey": "$wg_server_private", "peers": [{"publicKey": "$wg_client_public", "allowedIPs": ["10.9.0.2/32"]},
                                                           {"publicKey": "$wg_link_public", "allowedIPs": ["10.9.0.3/32"]}], "mtu": 1420,
                  "noKernelTun": True}},
]
json.dump({"log": {"loglevel": "warning"}, "inbounds": inbounds, "outbounds": [{"protocol": "freedom",
    # Xray blocks private targets by default; the test page lives on this host.
    "settings": {"finalRules": [{"action": "allow", "ip": ["$target_ip/32"]}]}}]}, open(sys.argv[1], "w"))
PY

vmess_json="{\"v\":\"2\",\"ps\":\"VMess WS\",\"add\":\"127.0.0.1\",\"port\":\"$VMESS_PORT\",\"id\":\"$uuid\",\"aid\":\"0\",\"net\":\"ws\",\"path\":\"/vm\",\"type\":\"none\",\"host\":\"\",\"tls\":\"\"}"
ss_user="$(printf '%s' "2022-blake3-aes-128-gcm:$ss_password" | base64 -w0 | tr '+/' '-_' | tr -d '=')"
{
  # The Vision link has no fp: the importer must add the browser fingerprint itself.
  echo "vless://$uuid@127.0.0.1:$VISION_PORT?encryption=none&flow=xtls-rprx-vision&security=reality&sni=test.example.com&pbk=$reality_public&sid=$short_id&type=tcp#Vision"
  echo "vless://$uuid@127.0.0.1:$XHTTP_PORT?encryption=none&security=reality&sni=test.example.com&fp=chrome&pbk=$reality_public&sid=$short_id&type=xhttp&path=%2Fx&mode=auto#XHTTP"
  # Self-signed: only allowInsecure=1 lets it connect, as in v2rayNG.
  echo "vless://$uuid@127.0.0.1:$VLESS_TLS_PORT?encryption=none&security=tls&sni=test.example.com&allowInsecure=1&type=ws&path=%2Fvl#VLESS TLS insecure"
  echo "vmess://$(printf '%s' "$vmess_json" | base64 -w0)"
  echo "trojan://$trojan_password@127.0.0.1:$TROJAN_PORT?security=tls&sni=test.example.com&allowInsecure=1&type=tcp#Trojan"
  echo "ss://$ss_user@127.0.0.1:$SS_PORT#SS2022"
  key="$(python3 -I -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$wg_link_private")"
  peer="$(python3 -I -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$wg_server_public")"
  echo "wireguard://$key@127.0.0.1:$WG_PORT?address=10.9.0.3%2F32&publickey=$peer&mtu=1420#WG link"
} > "$work/inputs/links.txt"
cat > "$work/inputs/wireguard.conf" << CONF
[Interface]
PrivateKey = $wg_client_private
Address = 10.9.0.2/32
MTU = 1420

[Peer]
PublicKey = $wg_server_public
AllowedIPs = 0.0.0.0/0
Endpoint = 127.0.0.1:$WG_PORT
CONF

python3 -I -m http.server "$HTTP_PORT" --bind "$target_ip" --directory "$work/www" > "$work/http.log" 2>&1 & pids+=($!)
"$xray" run -c "$work/server.json" > "$work/xray.log" 2>&1 & pids+=($!)

# Wait for the servers by polling them (bounded), not by guessing a delay.
for _ in $(seq 1 50); do
  if curl --silent --max-time 1 "$TARGET" > /dev/null && grep -q "started" "$work/xray.log"; then break; fi
  sleep 0.2
done
grep -q "started" "$work/xray.log" || { echo "e2e: xray did not start" >&2; cat "$work/xray.log" >&2; exit 1; }

cd "$root"
log="$work/gradle.log"
mkdir -p "$work/home"
if ! KB_E2E_HOME="$work/home" KB_E2E_CONCORD="$concord" KB_E2E_INPUTS="$work/inputs" KB_E2E_URL="$TARGET" KB_E2E_EXIT="$EXIT_IP $EXIT_LOC" \
  ./gradlew --no-daemon :app:testDebugUnitTest --tests 'app.kankibox.e2e.*' --rerun-tasks -i > "$log" 2>&1; then
  grep -E "e2e:|FAILED|AssertionError|Exception" "$log" >&2
  echo "e2e: failed; rerun with KB_E2E_KEEP=1 to keep the logs in the work directory" >&2
  exit 1
fi
grep "e2e:" "$log"
result="$root/app/build/test-results/testDebugUnitTest/TEST-app.kankibox.e2e.CoreEndToEndTest.xml"
if grep -q "<skipped" "$result"; then
  echo "e2e: the test was skipped; its inputs were not seen" >&2
  exit 1
fi
echo "e2e: passed"
