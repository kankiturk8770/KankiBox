package app.kankibox.editor

import app.kankibox.editor.FieldKind.BYTES
import app.kankibox.editor.FieldKind.CHOICE
import app.kankibox.editor.FieldKind.LIST
import app.kankibox.editor.FieldKind.MULTILINE
import app.kankibox.editor.FieldKind.NUMBER
import app.kankibox.editor.FieldKind.NUMBER_CHOICE
import app.kankibox.editor.FieldKind.PORT
import app.kankibox.editor.FieldKind.SECRET
import app.kankibox.editor.FieldKind.SWITCH
import app.kankibox.editor.FieldKind.TEXT
import app.kankibox.editor.FormSection.OPTIONS
import app.kankibox.editor.FormSection.SECURITY
import app.kankibox.editor.FormSection.SERVER
import app.kankibox.editor.FormSection.TRANSPORT

/** How the add page groups the protocols. */
enum class Family { POPULAR, TUNNEL, OTHER }

/**
 * A form for every proxy type the core runs as a server, with the options it reads for that type
 * (Concord `crates/config/src/proxy/parse*`), and the values it accepts where it takes only a few.
 * `direct`, `reject`, `dns` and `rematch` are routing targets, not servers, and have none.
 */
object ProxyForms {
    private val FINGERPRINTS = listOf("", "chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random")
    private val V2RAY_NETWORKS = listOf("", "ws", "httpupgrade", "grpc", "h2", "http", "xhttp")
    private val TROJAN_NETWORKS = listOf("", "ws", "httpupgrade", "grpc", "xhttp")
    private val SS_CIPHERS = listOf(
        "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305", "aes-128-gcm", "aes-256-gcm",
        "chacha20-ietf-poly1305", "xchacha20-ietf-poly1305", "aes-128-ccm", "aes-256-ccm", "aes-128-gcm-siv", "aes-256-gcm-siv",
        "2022-blake3-chacha8-poly1305", "aes-128-ctr", "aes-192-ctr", "aes-256-ctr", "aes-128-cfb", "aes-192-cfb", "aes-256-cfb",
        "rc4-md5", "chacha20-ietf", "none",
    )
    private val VMESS_CIPHERS = listOf("auto", "aes-128-gcm", "chacha20-poly1305")
    private val QUIC_CONGESTION = listOf("", "bbr", "cubic", "new_reno")

    private val forms: List<Pair<Family, ProxyForm>> = listOf(
        Family.POPULAR to form("vless", "VLESS") {
            server()
            field("uuid", TEXT, required = true, hint = UUID_HINT)
            field("flow", CHOICE, choices = listOf("", "xtls-rprx-vision"))
            transport(V2RAY_NETWORKS)
            tls(nameKey = "servername", reality = true, switchable = true)
            field("encryption", TEXT, OPTIONS, hint = "none")
            field("packet-encoding", CHOICE, OPTIONS, choices = listOf("", "xudp", "packetaddr"))
            // Vision splices the inner TLS itself; streams multiplexed over it are not.
            mux { it["flow"].isNullOrEmpty() }
            udp()
        },
        Family.POPULAR to form("vmess", "VMess") {
            server()
            field("uuid", TEXT, required = true, hint = UUID_HINT)
            field("alterId", NUMBER, hint = "0")
            field("cipher", CHOICE, required = true, choices = VMESS_CIPHERS, initial = "auto")
            transport(V2RAY_NETWORKS)
            tls(nameKey = "servername", reality = true, switchable = true)
            field("packet-encoding", CHOICE, OPTIONS, choices = listOf("", "xudp", "packetaddr"))
            field("global-padding", SWITCH, OPTIONS)
            field("authenticated-length", SWITCH, OPTIONS)
            mux()
            udp()
        },
        Family.POPULAR to form("trojan", "Trojan") {
            server()
            field("password", SECRET, required = true)
            transport(TROJAN_NETWORKS)
            tls(nameKey = "sni", reality = true, switchable = false)
            mux()
            udp()
        },
        Family.POPULAR to form("ss", "Shadowsocks") {
            server()
            field("cipher", CHOICE, required = true, choices = SS_CIPHERS, initial = SS_CIPHERS.first())
            field("password", SECRET, required = true)
            val plugin = { values: Map<String, String> -> values["plugin"].orEmpty() }
            field("plugin", CHOICE, TRANSPORT, choices = listOf("", "obfs", "v2ray-plugin", "gost-plugin", "shadow-tls"))
            field("plugin-opts.mode", CHOICE, TRANSPORT, required = true, choices = listOf("tls", "http")) { plugin(it) == "obfs" }
            field("plugin-opts.mode", CHOICE, TRANSPORT, required = true, choices = listOf("websocket")) { plugin(it) in WS_PLUGINS }
            field("plugin-opts.host", TEXT, TRANSPORT, hint = "example.com") { plugin(it).isNotEmpty() }
            field("plugin-opts.path", TEXT, TRANSPORT, hint = "/") { plugin(it) in WS_PLUGINS }
            field("plugin-opts.tls", SWITCH, TRANSPORT) { plugin(it) in WS_PLUGINS }
            field("plugin-opts.mux", SWITCH, TRANSPORT) { plugin(it) in WS_PLUGINS }
            field("plugin-opts.skip-cert-verify", SWITCH, TRANSPORT) { plugin(it) in WS_PLUGINS || plugin(it) == "shadow-tls" }
            field("plugin-opts.password", SECRET, TRANSPORT) { plugin(it) == "shadow-tls" }
            field("plugin-opts.version", NUMBER_CHOICE, TRANSPORT, choices = listOf("", "1", "2", "3")) { plugin(it) == "shadow-tls" }
            field("client-fingerprint", CHOICE, TRANSPORT, choices = FINGERPRINTS) { plugin(it) == "shadow-tls" }
            field("udp-over-tcp", SWITCH, OPTIONS)
            mux()
            udp()
        },
        Family.POPULAR to form("hysteria2", "Hysteria2", oneOf = listOf("port" to "ports")) {
            server(portRequired = false)
            field("ports", TEXT, hint = "443,20000-30000")
            field("password", SECRET)
            field("up", TEXT, hint = "50 Mbps")
            field("down", TEXT, hint = "100 Mbps")
            field("obfs", CHOICE, TRANSPORT, choices = listOf("", "salamander"))
            field("obfs-password", SECRET, TRANSPORT, required = true) { it["obfs"].orEmpty().isNotEmpty() }
            tls(nameKey = "sni", reality = false, switchable = false, fingerprint = false)
            field("hop-interval", TEXT, OPTIONS, hint = "30")
        },
        Family.POPULAR to form("tuic", "TUIC") {
            server()
            field("uuid", TEXT, hint = UUID_HINT)
            field("password", SECRET)
            field("token", SECRET, OPTIONS)
            field("congestion-controller", CHOICE, TRANSPORT, choices = QUIC_CONGESTION)
            field("udp-relay-mode", CHOICE, TRANSPORT, choices = listOf("", "native", "quic"))
            tls(nameKey = "sni", reality = false, switchable = false, fingerprint = false)
            field("disable-sni", SWITCH, SECURITY)
            field("reduce-rtt", SWITCH, OPTIONS)
            field("heartbeat-interval", NUMBER, OPTIONS, hint = "10000")
        },
        Family.POPULAR to form("anytls", "AnyTLS") {
            server()
            field("password", SECRET, required = true)
            tls(nameKey = "sni", reality = false, switchable = false)
            field("idle-session-check-interval", NUMBER, OPTIONS, hint = "30")
            field("idle-session-timeout", NUMBER, OPTIONS, hint = "30")
            field("min-idle-session", NUMBER, OPTIONS, hint = "0")
            udp()
        },
        Family.TUNNEL to form("wireguard", "WireGuard / AmneziaWG") {
            server()
            field("private-key", SECRET, required = true)
            field("public-key", TEXT, required = true)
            field("pre-shared-key", SECRET)
            field("ip", TEXT, hint = "172.16.0.2")
            field("ipv6", TEXT, hint = "fd01::2")
            field("reserved", BYTES, hint = "0, 0, 0")
            field("mtu", NUMBER, OPTIONS, hint = "1280")
            field("persistent-keepalive", NUMBER, OPTIONS, hint = "25")
            field("remote-dns-resolve", SWITCH, OPTIONS)
            field("dns", LIST, OPTIONS, hint = "1.1.1.1, 2606:4700:4700::1111") { it["remote-dns-resolve"] == "true" }
            for (key in listOf("jc", "jmin", "jmax", "s1", "s2")) field("amnezia-wg-option.$key", NUMBER, TRANSPORT)
            for (key in listOf("h1", "h2", "h3", "h4")) field("amnezia-wg-option.$key", TEXT, TRANSPORT)
            udp()
        },
        Family.TUNNEL to form("masque", "MASQUE") {
            server()
            field("private-key", SECRET, required = true)
            field("public-key", TEXT, required = true)
            field("ip", TEXT, hint = "172.16.0.2")
            field("ipv6", TEXT, hint = "fd01::2")
            field("network", CHOICE, TRANSPORT, choices = listOf("", "h2", "h3-l4proxy"), blank = "h3")
            field("congestion-controller", CHOICE, TRANSPORT, choices = QUIC_CONGESTION)
            field("sni", TEXT, SECURITY, hint = "example.com")
            field("uri", TEXT, SECURITY)
            field("skip-cert-verify", SWITCH, SECURITY)
            field("mtu", NUMBER, OPTIONS, hint = "1280")
            field("remote-dns-resolve", SWITCH, OPTIONS)
            field("dns", LIST, OPTIONS, hint = "1.1.1.1") { it["remote-dns-resolve"] == "true" }
            udp()
        },
        Family.TUNNEL to form("openvpn", "OpenVPN") {
            server()
            field("proto", CHOICE, choices = listOf("", "tcp"), blank = "udp")
            field("username", TEXT)
            field("password", SECRET)
            field("cipher", CHOICE, SECURITY, choices = listOf("AES-256-GCM", "AES-128-GCM", "AES-192-GCM", "CHACHA20-POLY1305", "AES-256-CBC", "AES-192-CBC", "AES-128-CBC"), initial = "AES-256-GCM")
            field("auth", CHOICE, SECURITY, choices = listOf("", "SHA1", "SHA384", "SHA512", "MD5"), blank = "SHA256")
            field("ca", MULTILINE, SECURITY, required = true, hint = PEM_HINT)
            field("cert", MULTILINE, SECURITY, hint = PEM_HINT)
            field("key", MULTILINE, SECURITY)
            field("tls-auth", MULTILINE, SECURITY)
            field("key-direction", CHOICE, SECURITY, choices = listOf("", "0", "1")) { it["tls-auth"].orEmpty().isNotBlank() }
            field("tls-crypt", MULTILINE, SECURITY)
            field("mtu", NUMBER, OPTIONS, hint = "1400")
            field("remote-dns-resolve", SWITCH, OPTIONS)
            field("dns", LIST, OPTIONS, hint = "1.1.1.1") { it["remote-dns-resolve"] == "true" }
            udp()
        },
        Family.OTHER to form("hysteria", "Hysteria", oneOf = listOf("port" to "ports")) {
            server(portRequired = false)
            field("ports", TEXT, hint = "443,20000-30000")
            field("auth-str", SECRET)
            field("up", TEXT, required = true, hint = "50 Mbps")
            field("down", TEXT, required = true, hint = "100 Mbps")
            field("protocol", CHOICE, TRANSPORT, choices = listOf("", "udp", "wechat-video", "faketcp"))
            field("obfs", SECRET, TRANSPORT)
            tls(nameKey = "sni", reality = false, switchable = false, fingerprint = false)
            field("fast-open", SWITCH, OPTIONS)
            field("disable-mtu-discovery", SWITCH, OPTIONS)
        },
        Family.OTHER to form("socks5", "SOCKS5") {
            server()
            field("username", TEXT)
            field("password", SECRET)
            field("tls", SWITCH, SECURITY)
            field("skip-cert-verify", SWITCH, SECURITY) { it["tls"] == "true" }
            udp()
        },
        Family.OTHER to form("http", "HTTP") {
            server()
            field("username", TEXT)
            field("password", SECRET)
            field("tls", SWITCH, SECURITY)
            field("sni", TEXT, SECURITY, hint = "example.com") { it["tls"] == "true" }
            field("skip-cert-verify", SWITCH, SECURITY) { it["tls"] == "true" }
        },
        Family.OTHER to form("ssh", "SSH") {
            server(portHint = "22")
            field("username", TEXT, required = true)
            field("password", SECRET)
            field("private-key", MULTILINE, SECURITY)
            field("private-key-passphrase", SECRET, SECURITY)
            field("host-key", LIST, SECURITY)
            field("host-key-algorithms", LIST, OPTIONS)
        },
        Family.OTHER to form("naive", "NaiveProxy") {
            server()
            field("username", TEXT)
            field("password", SECRET)
            field("quic", SWITCH, TRANSPORT)
            field("quic-congestion-control", CHOICE, TRANSPORT, choices = listOf("", "bbr", "cubic", "reno")) { it["quic"] == "true" }
            field("sni", TEXT, SECURITY, hint = "example.com")
            field("skip-cert-verify", SWITCH, SECURITY)
            field("udp-over-tcp", SWITCH, OPTIONS)
            field("insecure-concurrency", NUMBER, OPTIONS, hint = "1")
            udp()
        },
        Family.OTHER to form("snell", "Snell") {
            server()
            field("psk", SECRET, required = true)
            field("version", NUMBER_CHOICE, choices = listOf("", "1", "2", "3", "4", "5"))
            field("obfs-opts.mode", CHOICE, TRANSPORT, choices = listOf("", "http", "tls"))
            field("obfs-opts.host", TEXT, TRANSPORT, hint = "example.com") { it["obfs-opts.mode"].orEmpty().isNotEmpty() }
            field("reuse", SWITCH, OPTIONS)
            udp()
        },
        Family.OTHER to form("mieru", "Mieru", oneOf = listOf("port" to "port-range")) {
            server(portRequired = false)
            field("port-range", TEXT, hint = "2090-2099")
            field("transport", CHOICE, required = true, choices = listOf("TCP", "UDP"), initial = "TCP")
            field("username", TEXT, required = true)
            field("password", SECRET, required = true)
            field("multiplexing", CHOICE, OPTIONS, choices = listOf("", "MULTIPLEXING_OFF", "MULTIPLEXING_LOW", "MULTIPLEXING_MIDDLE", "MULTIPLEXING_HIGH"))
            field("handshake-mode", CHOICE, OPTIONS, choices = listOf("", "HANDSHAKE_STANDARD", "HANDSHAKE_NO_WAIT"))
            udp()
        },
        Family.OTHER to form("shadowquic", "ShadowQUIC") {
            server()
            field("username", TEXT)
            field("password", SECRET)
            field("congestion-controller", CHOICE, TRANSPORT, choices = QUIC_CONGESTION)
            field("sni", TEXT, SECURITY, hint = "example.com")
            field("alpn", LIST, SECURITY, hint = "h3")
            field("udp-over-stream", SWITCH, OPTIONS)
            udp()
        },
        Family.OTHER to form("ssr", "ShadowsocksR") {
            server()
            field("cipher", CHOICE, required = true, choices = SS_CIPHERS.filterNot { it.startsWith("2022-") }, initial = "aes-256-cfb")
            field("password", SECRET, required = true)
            field(
                "obfs", CHOICE, TRANSPORT, required = true, initial = "plain",
                choices = listOf("plain", "http_simple", "http_post", "random_head", "tls1.2_ticket_auth", "tls1.2_ticket_fastauth"),
            )
            field("obfs-param", TEXT, TRANSPORT)
            field(
                "protocol", CHOICE, TRANSPORT, required = true, initial = "origin",
                choices = listOf("origin", "auth_sha1_v4", "auth_aes128_md5", "auth_aes128_sha1", "auth_chain_a", "auth_chain_b"),
            )
            field("protocol-param", TEXT, TRANSPORT)
            udp()
        },
        Family.OTHER to form("gost-relay", "GOST relay") {
            server()
            field("username", TEXT)
            field("password", SECRET)
            field("tls", SWITCH, SECURITY)
            field("sni", TEXT, SECURITY, hint = "example.com") { it["tls"] == "true" }
            field("client-fingerprint", CHOICE, SECURITY, choices = FINGERPRINTS) { it["tls"] == "true" }
            field("skip-cert-verify", SWITCH, SECURITY) { it["tls"] == "true" }
            field("mux", SWITCH, OPTIONS)
            field("forward", SWITCH, OPTIONS)
            udp()
        },
    )

    /** Every type with a form, grouped as the add page shows them. */
    val families: List<Pair<Family, List<ProxyForm>>> =
        Family.entries.map { family -> family to forms.filter { it.first == family }.map { it.second } }

    val types: List<String> = forms.map { it.second.type }

    fun of(type: String): ProxyForm? = forms.firstOrNull { it.second.type == type.lowercase() }?.second

    private const val UUID_HINT = "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
    private const val PEM_HINT = "-----BEGIN CERTIFICATE-----"
    private val WS_PLUGINS = setOf("v2ray-plugin", "gost-plugin")

    private fun form(type: String, title: String, oneOf: List<Pair<String, String>> = emptyList(), block: FormBuilder.() -> Unit) =
        ProxyForm(type, title, FormBuilder().apply(block).fields, oneOf)

    private class FormBuilder {
        val fields = mutableListOf<FormField>()

        fun field(
            key: String,
            kind: FieldKind,
            section: FormSection = SERVER,
            required: Boolean = false,
            choices: List<String> = emptyList(),
            hint: String = "",
            blank: String? = null,
            initial: String = "",
            explicitFalse: Boolean = false,
            shownWhen: ((Map<String, String>) -> Boolean)? = null,
        ) {
            fields += FormField(key, kind, section, required, choices, hint, blank, initial, explicitFalse, shownWhen)
        }

        fun server(portRequired: Boolean = true, portHint: String = "443") {
            field("server", TEXT, required = true, hint = "example.com")
            field("port", PORT, required = portRequired, hint = portHint)
        }

        /**
         * sing-mux (`smux`): the streams of many connections over one. sing-box and Concord servers
         * serve it; Xray servers (3x-ui, Marzban) do not, so it stays off unless turned on.
         */
        fun mux(allowed: (Map<String, String>) -> Boolean = { true }) {
            val on = { values: Map<String, String> -> allowed(values) && values["smux.enabled"] == "true" }
            field("smux.enabled", SWITCH, OPTIONS, shownWhen = allowed)
            field("smux.protocol", CHOICE, OPTIONS, choices = listOf("", "smux", "yamux"), blank = "h2mux", shownWhen = on)
            field("smux.max-connections", NUMBER, OPTIONS, hint = "4", shownWhen = on)
            field("smux.padding", SWITCH, OPTIONS, shownWhen = on)
        }

        /** UDP relay: on unless turned off, as every import makes it. */
        fun udp() = field("udp", SWITCH, OPTIONS, initial = "true", explicitFalse = true)

        /** The network under VMess, VLESS or Trojan and its options; an empty network is plain TCP. */
        fun transport(networks: List<String>) {
            val network = { values: Map<String, String> -> values["network"].orEmpty() }
            val ws = setOf("ws", "httpupgrade")
            field("network", CHOICE, TRANSPORT, choices = networks, blank = "tcp")
            field("ws-opts.path", TEXT, TRANSPORT, hint = "/") { network(it) in ws }
            field("ws-opts.headers.Host", TEXT, TRANSPORT, hint = "example.com") { network(it) in ws }
            field("ws-opts.max-early-data", NUMBER, TRANSPORT, hint = "2048") { network(it) == "ws" }
            field("ws-opts.early-data-header-name", TEXT, TRANSPORT, hint = "Sec-WebSocket-Protocol") { network(it) == "ws" }
            field("grpc-opts.grpc-service-name", TEXT, TRANSPORT) { network(it) == "grpc" }
            field("h2-opts.host", LIST, TRANSPORT, hint = "example.com") { network(it) == "h2" }
            field("h2-opts.path", TEXT, TRANSPORT, hint = "/") { network(it) == "h2" }
            field("http-opts.method", TEXT, TRANSPORT, hint = "GET") { network(it) == "http" }
            field("http-opts.path", LIST, TRANSPORT, hint = "/") { network(it) == "http" }
            field("http-opts.headers.Host", LIST, TRANSPORT, hint = "example.com") { network(it) == "http" }
            field("xhttp-opts.path", TEXT, TRANSPORT, hint = "/") { network(it) == "xhttp" }
            field("xhttp-opts.host", TEXT, TRANSPORT, hint = "example.com") { network(it) == "xhttp" }
            field("xhttp-opts.mode", CHOICE, TRANSPORT, choices = listOf("", "auto", "packet-up", "stream-up", "stream-one")) { network(it) == "xhttp" }
        }

        /**
         * TLS options; [switchable] when TLS is a choice (VMess, VLESS). REALITY is on when its
         * public key is set; the import defaults add its ML-KEM share and a fingerprint.
         */
        fun tls(nameKey: String, reality: Boolean, switchable: Boolean, fingerprint: Boolean = true) {
            val on: ((Map<String, String>) -> Boolean)? = if (switchable) { values -> values["tls"] == "true" } else null
            if (switchable) field("tls", SWITCH, SECURITY)
            field(nameKey, TEXT, SECURITY, hint = "example.com", shownWhen = on)
            field("alpn", LIST, SECURITY, hint = "h2, http/1.1", shownWhen = on)
            if (fingerprint) field("client-fingerprint", CHOICE, SECURITY, choices = FINGERPRINTS, shownWhen = on)
            field("skip-cert-verify", SWITCH, SECURITY, shownWhen = on)
            if (reality) {
                field("reality-opts.public-key", TEXT, SECURITY, shownWhen = on)
                field("reality-opts.short-id", TEXT, SECURITY, shownWhen = on)
            }
        }
    }
}
