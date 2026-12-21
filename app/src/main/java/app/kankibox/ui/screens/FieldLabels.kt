package app.kankibox.ui.screens

import androidx.annotation.StringRes
import app.kankibox.R
import app.kankibox.editor.FormSection

/**
 * The words for the options most servers have; any other option is shown by its key as the core
 * names it (`ws-opts.max-early-data`), which is how its documentation names it too.
 */
@StringRes
fun fieldLabel(key: String): Int? = LABELS[key] ?: LABELS[key.substringAfterLast('.')]

@StringRes
fun sectionLabel(section: FormSection): Int = when (section) {
    FormSection.SERVER -> R.string.section_server
    FormSection.TRANSPORT -> R.string.section_transport
    FormSection.SECURITY -> R.string.section_security
    FormSection.OPTIONS -> R.string.section_options
}

private val LABELS = mapOf(
    "server" to R.string.field_server,
    "port" to R.string.field_port,
    "ports" to R.string.field_ports,
    "port-range" to R.string.field_ports,
    "uuid" to R.string.field_uuid,
    "password" to R.string.field_password,
    "auth-str" to R.string.field_password,
    "username" to R.string.field_username,
    "cipher" to R.string.field_cipher,
    "flow" to R.string.field_flow,
    "network" to R.string.field_network,
    "tls" to R.string.field_tls,
    "servername" to R.string.field_sni,
    "sni" to R.string.field_sni,
    "alpn" to R.string.field_alpn,
    "client-fingerprint" to R.string.field_fingerprint,
    "skip-cert-verify" to R.string.field_insecure,
    "reality-opts.public-key" to R.string.field_reality_key,
    "reality-opts.short-id" to R.string.field_reality_short_id,
    "path" to R.string.field_path,
    "Host" to R.string.field_host,
    "host" to R.string.field_host,
    "grpc-service-name" to R.string.field_grpc_service,
    "mode" to R.string.field_mode,
    "udp" to R.string.field_udp,
    "up" to R.string.field_up,
    "down" to R.string.field_down,
    "obfs" to R.string.field_obfs,
    "obfs-password" to R.string.field_obfs_password,
    "private-key" to R.string.field_private_key,
    "public-key" to R.string.field_public_key,
    "pre-shared-key" to R.string.field_psk,
    "psk" to R.string.field_psk,
    "ip" to R.string.field_ip,
    "ipv6" to R.string.field_ipv6,
    "reserved" to R.string.field_reserved,
    "mtu" to R.string.field_mtu,
    "persistent-keepalive" to R.string.field_keepalive,
    "remote-dns-resolve" to R.string.field_remote_dns,
    "dns" to R.string.field_dns,
    "congestion-controller" to R.string.field_congestion,
    "quic-congestion-control" to R.string.field_congestion,
    "plugin" to R.string.field_plugin,
    "protocol" to R.string.field_protocol,
    "proto" to R.string.field_protocol,
    "version" to R.string.field_version,
    "token" to R.string.field_token,
    "udp-relay-mode" to R.string.field_udp_relay_mode,
    "packet-encoding" to R.string.field_packet_encoding,
    "transport" to R.string.field_network,
    "smux.enabled" to R.string.field_mux,
    "smux.protocol" to R.string.field_mux_protocol,
    "smux.max-connections" to R.string.field_mux_connections,
    "smux.padding" to R.string.field_mux_padding,
)
