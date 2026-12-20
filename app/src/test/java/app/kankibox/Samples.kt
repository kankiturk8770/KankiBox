package app.kankibox

/**
 * Real-shaped inputs with throwaway keys and documentation addresses (RFC 5737 / RFC 3849,
 * example.com). Never put a real server, key or UUID here.
 */
object Samples {
    const val PRIVATE_KEY = "ZtBkDu3P04mgijV9sloupUTyNV8H1DK3tWgvSmxzdN8="
    const val PUBLIC_KEY = "HQO9O+vtvYAWHwmv35QmULvcxBV1HxChrCXP2p/OAw0="
    const val PRESHARED = "bW4TjQlvfQCaSpS7AGxDEvdfAZezU4hALzelhmJCsBA="
    const val UUID = "9e144bbd-7e63-4bc4-840d-88a41b2d9c55"

    /** A self-signed CA made for these tests alone; its key was thrown away. */
    val TEST_CA = """
        -----BEGIN CERTIFICATE-----
        MIIBizCCATGgAwIBAgIUNqVBdUm5TX9OUfJhTr0aextjiwcwCgYIKoZIzj0EAwIw
        GzEZMBcGA1UEAwwQS2Fua2lCb3ggdGVzdCBDQTAeFw0yNjEyMjAxNjIzNDRaFw0z
        NjEyMTcxNjIzNDRaMBsxGTAXBgNVBAMMEEthbmtpQm94IHRlc3QgQ0EwWTATBgcq
        hkjOPQIBBggqhkjOPQMBBwNCAAT8xLYWmHiYImwp2DRLPlTNrqUY1l9zuLCsctGF
        8b1IxgbMLQIBPPMscM5w2kc5pzrDHyZ4OGHMKSRVPm7dCXzDo1MwUTAdBgNVHQ4E
        FgQUsaFIiSB5/QkD9nqD/UReS77a0P4wHwYDVR0jBBgwFoAUsaFIiSB5/QkD9nqD
        /UReS77a0P4wDwYDVR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAgNIADBFAiEArt2D
        AE/BVCz6BkwVZfRs+GDivm8xBZTpGiX57b6Q3uoCIDvTcmK5hPifQfDsT+dIL/vX
        8nxtMZqdeOVMXelhw47+
        -----END CERTIFICATE-----
    """.trimIndent()

    val AMNEZIA_CONF = """
        [Interface]
        PrivateKey = $PRIVATE_KEY
        Address = 10.8.0.2/32, fd00::2/128
        DNS = 1.1.1.1, 1.0.0.1
        MTU = 1280
        Jc = 4
        Jmin = 40
        Jmax = 70
        S1 = 15
        S2 = 68
        H1 = 1844311741
        H2 = 2056342837
        H3 = 1233021357
        H4 = 1508922118
        I1 = <b 0xc2000000011419fa4bb3599f336777de79f81ca9a8d80d91eeec000044c635cef024a885dcb66d1420a91a8c427e87d6cf8e08b563932f449412cddf77d3e2594ea1c7a183c238a89e9adb7ffa57c133e55c59bec101634db90afb83f75b19fe703179e26a31902324c73f82d9354e1ed8da39af610afcb27e6590a44341a0828e5a3d2f0e0f7b0945d7bf3402feea0ee6332e19bdf48ffc387a97227aa97b205a485d282cd66d1c384bafd63dc42f822c4df2109db5b5646c458236ddcc01ae1c493482128bc0830c9e1233f0027a0d262f92b49d9d8abd9a9e0341f6e1214761043c021d7aa8c464b9d865f5fbe234e49626e00712031703a3e23ef82975f014ee1e1dc428521dc23ce7c6c13663b19906240b3efe403cf30559d798871557e4e60e86c29ea4504ed4d9bb8b549d0e8acd6c334c39bb8fb42ede68fb2aadf00cfc8bcc12df03602bbd4fe701d64a39f7ced112951a83b1dbbe6cd696dd3f15985c1b9fef72fa8d0319708b633cc4681910843ce753fac596ed9945d8b839aeff8d3bf0449197bd0bb22ab8efd5d63eb4a95db8d3ffc796ed5bcf2f4a136a8a36c7a0c65270d511aebac733e61d414050088a1c3d868fb52bc7e57d3d9fd132d78b740a6ecdc6c24936e92c28672dbe00928d89b891865f885aeb4c4996d50c2bbbb7a99ab5de02ac89b3308e57bcecf13f2da0333d1420e18b66b4c23d625d836b538fc0c221d6bd7f566a31fa292b85be96041d8e0bfe655d5dc1afed23eb8f2b3446561bbee7644325cc98d31cea38b865bdcc507e48c6ebdc7553be7bd6ab963d5a14615c4b81da7081c127c791224853e2d19bafdc0d9f3f3a6de898d14abb0e2bc849917e0a599ed4a541268ad0e60ea4d147dc33d17fa82f22aa505ccb53803a31d10a7ca2fea0b290a52ee92c7bf4aab7cea4e3c07b1989364eed87a3c6ba65188cd349d37ce4eefde9ec43bab4b4dc79e03469c2ad6b902e28e0bbbbf696781ad4edf424ffb35ce0236d373629008f142d04b5e08a124237e03e3149f4cdde92d7fae581a1ac332e26b2c9c1a6bdec5b3a9c7a2a870f7a0c25fc6ce245e029b686e346c6d862ad8df6d9b62474fbc31dbb914711f78074d4441f4e6e9edca3c52315a5c0653856e23f681558d669f4a4e6915bcf42b56ce36cb7dd3983b0b1d6fd0d2c2e8c5e8f8d9a3c0a4b2d6e8f>
        [Peer]
        PublicKey = $PUBLIC_KEY
        PresharedKey = $PRESHARED
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = 192.0.2.10:51820
        PersistentKeepalive = 25
    """.trimIndent()

    const val MASQUE_H2 = "masque://ZtBkDu3P04mgijV9sloupUTyNV8H1DK3tWgvSmxzdN8%3D@192.0.2.20:443/?security=tls&sni=consumer-masque.example.com" +
        "&alpn=h2&type=masque&publickey=HQO9O%2BvtvYAWHwmv35QmULvcxBV1HxChrCXP2p%2FOAw0%3D&address=172.16.0.2%2F32,2606%3A4700%3A110%3A%3A2%2F128" +
        "&dns=1.1.1.1#Warp%20H2"

    val XRAY_REALITY_XHTTP = """
        {
          "remarks": "Sweden XHTTP",
          "outbounds": [
            {
              "protocol": "vless",
              "tag": "proxy",
              "settings": {"vnext": [{"address": "se.example.com", "port": 2083, "users": [{"id": "$UUID", "encryption": "none"}]}]},
              "streamSettings": {
                "network": "xhttp",
                "security": "reality",
                "realitySettings": {"serverName": "www.example.com", "publicKey": "q4gVYQ6rU5Bqz3x0uVx-6s3o2mN3m7lJdH0nqk0dYVc", "shortId": "a1b2c3", "fingerprint": "chrome"},
                "xhttpSettings": {"path": "/x", "host": "www.example.com", "mode": "auto"}
              }
            },
            {"protocol": "freedom", "tag": "direct"},
            {"protocol": "blackhole", "tag": "block"}
          ]
        }
    """.trimIndent()

    /** A REALITY public key as links carry it: unpadded base64url (generated for these tests). */
    const val REALITY_PUBLIC = "q4gVYQ6rU5Bqz3x0uVx-6s3o2mN3m7lJdH0nqk0dYVc"
    const val VLESS_LINK = "vless://$UUID@203.0.113.5:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.example.com" +
        "&fp=chrome&pbk=$REALITY_PUBLIC&sid=a1b2c3&type=tcp#Vision"
    /** As v2rayNG writes it: the private key in the user part; base64 '=' and '/' partly left unescaped. */
    const val WIREGUARD_LINK = "wireguard://ZtBkDu3P04mgijV9sloupUTyNV8H1DK3tWgvSmxzdN8=@192.0.2.30:2408?address=172.16.0.2%2F32%2C2606%3A4700%3A110%3A%3A2%2F128" +
        "&reserved=12%2C34%2C56&publickey=HQO9O%2BvtvYAWHwmv35QmULvcxBV1HxChrCXP2p/OAw0%3D&mtu=1280#%F0%9F%87%A9%F0%9F%87%AA%20Warp"

    /** A VLESS WS link to a self-signed TLS server: the core's reader drops its `allowInsecure=1`. */
    const val VLESS_INSECURE_LINK = "vless://$UUID@192.0.2.40:443?encryption=none&security=tls&sni=cdn.example.com&allowInsecure=1&type=ws&path=%2F#Self-signed"

    const val HY2_LINK = "hysteria2://secret@203.0.113.6:8443?sni=www.example.com#HY2"
}
