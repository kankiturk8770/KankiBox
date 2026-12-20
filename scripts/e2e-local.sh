#!/usr/bin/env bash
# Runs CoreEndToEndTest against the real Concord core and local Xray servers on loopback:
# VLESS REALITY (Vision and XHTTP), VLESS WS over a self-signed TLS (allowInsecure), VLESS raw with
# the HTTP header (a link and an Xray JSON file), VMess WS, VMess XHTTP (a v2rayN JSON link with no
# name), Trojan TLS, Trojan REALITY, Trojan WS with a Host the server checks, Trojan XHTTP,
# Shadowsocks 2022 and WireGuard (a .conf file, a v2rayNG wireguard:// link and an AmneziaVPN key),
# and a Clash profile run with its own groups and rules. DelayEndToEndTest times five of them behind a
# relay that adds a round trip, pasted and as a subscription body, against v2rayNG's warm-request delay.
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
readonly TROJAN_REALITY_PORT=31008 TROJAN_WS_PORT=31009 TROJAN_XHTTP_PORT=31010 VMESS_XHTTP_PORT=31011 VLESS_HTTP_PORT=31012
# A far server: a relay in front of five servers delays every chunk LAG_MS each way and each
# connect by one round trip, so a delay test has a round trip to measure (see DelayEndToEndTest).
readonly LAG_MS=50 LAG_VISION_PORT=31101 LAG_XHTTP_PORT=31102 LAG_VLESS_TLS_PORT=31103 LAG_TROJAN_PORT=31104 LAG_SS_PORT=31105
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
wg_key="$("$xray" wg)"
wg_key_private="$(awk -F': ' '/^PrivateKey/ {print $2}' <<< "$wg_key")"
wg_key_public="$(awk -F': ' '/PublicKey/ {print $2}' <<< "$wg_key")"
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
    {"listen": "127.0.0.1", "port": $TROJAN_REALITY_PORT, "protocol": "trojan",
     "settings": {"clients": [{"password": "$trojan_password"}]},
     "streamSettings": {"network": "tcp", "security": "reality", "realitySettings": reality}},
    # The server checks the Host header: the link's host= must reach it.
    {"listen": "127.0.0.1", "port": $TROJAN_WS_PORT, "protocol": "trojan",
     "settings": {"clients": [{"password": "$trojan_password"}]},
     "streamSettings": {"network": "ws", "wsSettings": {"path": "/tw", "host": "cdn.example.com"}, "security": "tls", "tlsSettings": tls}},
    {"listen": "127.0.0.1", "port": $TROJAN_XHTTP_PORT, "protocol": "trojan",
     "settings": {"clients": [{"password": "$trojan_password"}]},
     "streamSettings": {"network": "xhttp", "xhttpSettings": {"path": "/tx", "mode": "auto"}, "security": "tls", "tlsSettings": tls}},
    {"listen": "127.0.0.1", "port": $VMESS_XHTTP_PORT, "protocol": "vmess",
     "settings": {"clients": [{"id": "$uuid"}]},
     "streamSettings": {"network": "xhttp", "xhttpSettings": {"path": "/vx", "mode": "auto"}}},
    {"listen": "127.0.0.1", "port": $VLESS_HTTP_PORT, "protocol": "vless",
     "settings": {"clients": [{"id": "$uuid"}], "decryption": "none"},
     "streamSettings": {"network": "raw", "rawSettings": {"header": {"type": "http", "request": {"path": ["/h"]}}}}},
    {"listen": "127.0.0.1", "port": $SS_PORT, "protocol": "shadowsocks",
     "settings": {"method": "2022-blake3-aes-128-gcm", "password": "$ss_password", "network": "tcp,udp"}},
    {"listen": "127.0.0.1", "port": $WG_PORT, "protocol": "wireguard",
     "settings": {"secretKey": "$wg_server_private", "peers": [{"publicKey": "$wg_client_public", "allowedIPs": ["10.9.0.2/32"]},
                                                           {"publicKey": "$wg_link_public", "allowedIPs": ["10.9.0.3/32"]},
                                                           {"publicKey": "$wg_key_public", "allowedIPs": ["10.9.0.4/32"]}], "mtu": 1420,
                  "noKernelTun": True}},
]
json.dump({"log": {"loglevel": "warning"}, "inbounds": inbounds, "outbounds": [{"protocol": "freedom",
    # Xray blocks private targets by default; the test page lives on this host.
    "settings": {"finalRules": [{"action": "allow", "ip": ["$target_ip/32"]}]}}]}, open(sys.argv[1], "w"))
PY

vmess_json="{\"v\":\"2\",\"ps\":\"VMess WS\",\"add\":\"127.0.0.1\",\"port\":\"$VMESS_PORT\",\"id\":\"$uuid\",\"aid\":\"0\",\"net\":\"ws\",\"path\":\"/vm\",\"type\":\"none\",\"host\":\"\",\"tls\":\"\"}"
# No "ps" (the core drops such links), Xray's older "splithttp" name, and the mode where v2rayN keeps it.
vmess_xhttp_json="{\"v\":\"2\",\"add\":\"127.0.0.1\",\"port\":\"$VMESS_XHTTP_PORT\",\"id\":\"$uuid\",\"aid\":\"0\",\"net\":\"splithttp\",\"path\":\"/vx\",\"type\":\"auto\",\"host\":\"\",\"tls\":\"\"}"
ss_user="$(printf '%s' "2022-blake3-aes-128-gcm:$ss_password" | base64 -w0 | tr '+/' '-_' | tr -d '=')"
{
  # The Vision link has no fp: the importer must add the browser fingerprint itself.
  echo "vless://$uuid@127.0.0.1:$VISION_PORT?encryption=none&flow=xtls-rprx-vision&security=reality&sni=test.example.com&pbk=$reality_public&sid=$short_id&type=tcp#Vision"
  echo "vless://$uuid@127.0.0.1:$XHTTP_PORT?encryption=none&security=reality&sni=test.example.com&fp=chrome&pbk=$reality_public&sid=$short_id&type=xhttp&path=%2Fx&mode=auto#XHTTP"
  # Self-signed: only allowInsecure=1 lets it connect, as in v2rayNG.
  echo "vless://$uuid@127.0.0.1:$VLESS_TLS_PORT?encryption=none&security=tls&sni=test.example.com&allowInsecure=1&type=ws&path=%2Fvl#VLESS TLS insecure"
  echo "vmess://$(printf '%s' "$vmess_json" | base64 -w0)"
  echo "trojan://$trojan_password@127.0.0.1:$TROJAN_PORT?security=tls&sni=test.example.com&allowInsecure=1&type=tcp#Trojan"
  echo "trojan://$trojan_password@127.0.0.1:$TROJAN_REALITY_PORT?security=reality&sni=test.example.com&pbk=$reality_public&sid=$short_id&type=tcp#Trojan REALITY"
  echo "trojan://$trojan_password@127.0.0.1:$TROJAN_WS_PORT?security=tls&sni=test.example.com&insecure=1&type=ws&host=cdn.example.com&path=%2Ftw#Trojan WS"
  echo "trojan://$trojan_password@127.0.0.1:$TROJAN_XHTTP_PORT?security=tls&sni=test.example.com&allowInsecure=1&type=xhttp&path=%2Ftx&mode=auto#Trojan XHTTP"
  echo "vmess://$(printf '%s' "$vmess_xhttp_json" | base64 -w0)"
  echo "vless://$uuid@127.0.0.1:$VLESS_HTTP_PORT?encryption=none&security=none&type=raw&headerType=http&path=%2Fh&host=www.example.com#VLESS HTTP header"
  echo "ss://$ss_user@127.0.0.1:$SS_PORT#SS2022"
  key="$(python3 -I -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$wg_link_private")"
  peer="$(python3 -I -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$wg_server_public")"
  echo "wireguard://$key@127.0.0.1:$WG_PORT?address=10.9.0.3%2F32&publickey=$peer&mtu=1420#WG link"
} > "$work/inputs/links.txt"
# The same kinds of server behind the relay, as a panel lists them.
mkdir -p "$work/lag"
{
  echo "vless://$uuid@127.0.0.1:$LAG_VISION_PORT?type=tcp&security=reality&pbk=$reality_public&fp=chrome&sni=test.example.com&sid=$short_id&spx=%2F&flow=xtls-rprx-vision#Far Vision"
  echo "vless://$uuid@127.0.0.1:$LAG_XHTTP_PORT?type=xhttp&path=%2Fx&host=&mode=auto&security=reality&pbk=$reality_public&fp=chrome&sni=test.example.com&sid=$short_id&spx=%2F#Far XHTTP"
  echo "vless://$uuid@127.0.0.1:$LAG_VLESS_TLS_PORT?type=ws&path=%2Fvl&host=&security=tls&sni=test.example.com&alpn=http%2F1.1&allowInsecure=1&fp=chrome#Far WS TLS"
  echo "trojan://$trojan_password@127.0.0.1:$LAG_TROJAN_PORT?security=tls&sni=test.example.com&allowInsecure=1&type=tcp#Far Trojan"
  echo "ss://$ss_user@127.0.0.1:$LAG_SS_PORT#Far SS2022"
} > "$work/lag/links.txt"
cat > "$work/relay.py" << 'PY'
"""Delays each chunk by argv[1] ms each way and each connect by one round trip; argv[2:] are listen:target ports."""
import asyncio, sys, time

DELAY = int(sys.argv[1]) / 1000.0
PAIRS = [tuple(int(p) for p in pair.split(":")) for pair in sys.argv[2:]]

async def pump(reader, writer):
    queue = asyncio.Queue()

    async def feed():
        while True:
            data = await reader.read(65536)
            await queue.put((time.monotonic() + DELAY, data))
            if not data:
                return

    async def drain():
        while True:
            due, data = await queue.get()
            wait = due - time.monotonic()
            if wait > 0:
                await asyncio.sleep(wait)
            if not data:
                if writer.can_write_eof():
                    writer.write_eof()
                return
            writer.write(data)
            await writer.drain()

    try:
        await asyncio.gather(feed(), drain())
    except OSError:
        writer.close()

async def handle(target, client_reader, client_writer):
    await asyncio.sleep(2 * DELAY)
    try:
        server_reader, server_writer = await asyncio.open_connection("127.0.0.1", target)
    except OSError:
        client_writer.close()
        return
    await asyncio.gather(pump(client_reader, server_writer), pump(server_reader, client_writer), return_exceptions=True)
    client_writer.close()
    server_writer.close()

async def main():
    servers = [await asyncio.start_server(lambda r, w, t=target: handle(t, r, w), "127.0.0.1", listen) for listen, target in PAIRS]
    await asyncio.gather(*(server.serve_forever() for server in servers))

asyncio.run(main())
PY
cat > "$work/inputs/xray-http.json" << JSON
{"remarks": "Xray HTTP header", "outbounds": [{"protocol": "vless", "tag": "proxy",
  "settings": {"vnext": [{"address": "127.0.0.1", "port": $VLESS_HTTP_PORT, "users": [{"id": "$uuid", "encryption": "none"}]}]},
  "streamSettings": {"network": "tcp", "tcpSettings": {"header": {"type": "http", "request": {"method": "GET", "path": ["/h"],
    "headers": {"Host": ["www.example.com"]}}}}}}, {"protocol": "freedom", "tag": "direct"}]}
JSON
# An AmneziaVPN key as its app shares one: qCompress (big-endian length + zlib) of the server JSON, base64url.
python3 -I - "$work/inputs/amnezia.txt" "$wg_key_private" "$wg_server_public" "$WG_PORT" << 'PY'
import base64, json, struct, sys, zlib
out, private, peer, port = sys.argv[1:]
conf = (f"[Interface]\nAddress = 10.9.0.4/32\nDNS = $PRIMARY_DNS, $SECONDARY_DNS\nPrivateKey = {private}\nMTU = 1420\n"
        f"Jc = 0\nJmin = 0\nJmax = 0\nS1 = 0\nS2 = 0\nH1 = 1\nH2 = 2\nH3 = 3\nH4 = 4\n\n"
        f"[Peer]\nPublicKey = {peer}\nAllowedIPs = 0.0.0.0/0\nEndpoint = 127.0.0.1:{port}\nPersistentKeepalive = 25\n")
last = json.dumps({"config": conf, "hostName": "127.0.0.1", "port": int(port)})
server = {"containers": [{"container": "amnezia-awg", "awg": {"last_config": last, "port": port, "transport_proto": "udp"}}],
          "defaultContainer": "amnezia-awg", "description": "Amnezia key", "dns1": "1.1.1.1", "dns2": "1.0.0.1", "hostName": "127.0.0.1"}
data = json.dumps(server).encode()
key = base64.urlsafe_b64encode(struct.pack(">I", len(data)) + zlib.compress(data)).decode().rstrip("=")
open(out, "w").write("vpn://" + key + "\n")
PY
# A Clash profile as panels send it: their own header, DNS and TUN (KankiBox's replace them), an
# anchor shared by two servers, groups and rules. It must run whole, picks included.
cat > "$work/inputs/clash.yaml" << YAML
port: 7890
mode: rule
log-level: info
dns: {enable: true, enhanced-mode: fake-ip, nameserver: [https://1.1.1.1/dns-query]}
tun: {enable: true, stack: system}
x-tls: &tls {sni: test.example.com, skip-cert-verify: true}
proxies:
  - {name: "Trojan YAML", type: trojan, server: 127.0.0.1, port: $TROJAN_PORT, password: "$trojan_password", <<: *tls}
  - {name: "SS YAML", type: ss, server: 127.0.0.1, port: $SS_PORT, cipher: 2022-blake3-aes-128-gcm, password: "$ss_password"}
proxy-groups:
  - {name: "🚀 Proxy", type: select, proxies: ["♻️ Auto", "🎯 Manual"]}
  - {name: "♻️ Auto", type: url-test, proxies: ["Trojan YAML", "SS YAML"], url: "$TARGET", interval: 300}
  - {name: "🎯 Manual", type: select, proxies: ["Trojan YAML", "SS YAML"]}
rules:
  - DOMAIN-SUFFIX,example.com,🎯 Manual
  - MATCH,🚀 Proxy
YAML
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

# The test target keeps connections alive (HTTP/1.1), as generate_204 endpoints do: a delay test
# times its second request on the connection, and http.server's HTTP/1.0 closes after the first.
cat > "$work/web.py" << 'PY'
import functools
import http.server
import sys


class Handler(http.server.SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"


port, bind, directory = int(sys.argv[1]), sys.argv[2], sys.argv[3]
http.server.ThreadingHTTPServer((bind, port), functools.partial(Handler, directory=directory)).serve_forever()
PY
python3 -I "$work/web.py" "$HTTP_PORT" "$target_ip" "$work/www" > "$work/http.log" 2>&1 & pids+=($!)
"$xray" run -c "$work/server.json" > "$work/xray.log" 2>&1 & pids+=($!)
python3 -I "$work/relay.py" "$LAG_MS" "$LAG_VISION_PORT:$VISION_PORT" "$LAG_XHTTP_PORT:$XHTTP_PORT" \
  "$LAG_VLESS_TLS_PORT:$VLESS_TLS_PORT" "$LAG_TROJAN_PORT:$TROJAN_PORT" "$LAG_SS_PORT:$SS_PORT" > "$work/relay.log" 2>&1 & pids+=($!)

# Wait for the servers by polling them (bounded), not by guessing a delay.
for _ in $(seq 1 50); do
  if curl --silent --max-time 1 "$TARGET" > /dev/null && grep -q "started" "$work/xray.log"; then break; fi
  sleep 0.2
done
grep -q "started" "$work/xray.log" || { echo "e2e: xray did not start" >&2; cat "$work/xray.log" >&2; exit 1; }

cd "$root"
log="$work/gradle.log"
mkdir -p "$work/home"
if ! KB_E2E_HOME="$work/home" KB_E2E_CONCORD="$concord" KB_E2E_INPUTS="$work/inputs" KB_E2E_URL="$TARGET" KB_E2E_EXIT="$EXIT_LOC" \
  KB_E2E_LAG="$work/lag" KB_E2E_LAG_RTT="$((2 * LAG_MS))" \
  ./gradlew --no-daemon :app:testDebugUnitTest --tests 'app.kankibox.e2e.*' --rerun-tasks -i > "$log" 2>&1; then
  grep -E "e2e:|FAILED|AssertionError|Exception" "$log" >&2
  echo "e2e: failed; rerun with KB_E2E_KEEP=1 to keep the logs in the work directory" >&2
  exit 1
fi
grep "e2e:" "$log"
for test in CoreEndToEndTest DelayEndToEndTest; do
  result="$root/app/build/test-results/testDebugUnitTest/TEST-app.kankibox.e2e.$test.xml"
  if [[ ! -f "$result" ]] || grep -q "<skipped" "$result"; then
    echo "e2e: $test was skipped or did not run; its inputs were not seen" >&2
    exit 1
  fi
done
echo "e2e: passed"
