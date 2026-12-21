<div align="center">

# KankiBox

**A fast, private Android VPN client on one core — every protocol, one tap.**

[فارسی](#فارسی) · [English](#english)

</div>

## English

KankiBox runs every protocol in a single in-process core, [Concord](https://github.com/concord-net/concord), so there is no engine switching and no second app to install.

### Protocols

| Family | Protocols |
| --- | --- |
| V2Ray | VLESS (REALITY, Vision, XHTTP, WS, gRPC, H2, HTTPUpgrade), VMess, Trojan |
| QUIC | Hysteria 2, Hysteria, TUIC, MASQUE (H3 / H2) |
| WireGuard | WireGuard, AmneziaWG (Jc/Jmin/Jmax, S1–S4, H1–H4, I1–I5) |
| Others | Shadowsocks (+ plugins), ShadowsocksR, SOCKS5, HTTP, AnyTLS, Snell |

### Import anything

- Share links: `vless://`, `vmess://`, `trojan://`, `ss://`, `hysteria2://`, `hy2://`, `tuic://`, `wireguard://`, `masque://`, `anytls://` …
- Subscriptions (base64, plain links, Clash/Mihomo YAML) with usage, expiry and auto-update.
- WireGuard and AmneziaWG `.conf` files, Xray JSON configs, Clash/Mihomo YAML profiles.
- From the clipboard, a QR code, a file, the share sheet or a link (`kankibox://install-sub?url=…`).

### Features

- Protocol, transport, security and TCP/UDP badges on every server.
- Real delay tests the way v2rayNG runs them: a full request through each server, timed on a warm connection, and one retry before a server counts as failed. Sort by delay, auto-select the fastest.
- Remove failed or duplicate servers, copy every link at once (export), share any server as a link or QR code.
- Clash profiles run whole: their proxy groups (select, url-test, fallback, load-balance, smart), rules, sub-rules, rule and proxy providers and proxy chains, on top of the leak-safe defaults. Pick a server in any group from the Groups page, or turn the profile off and use its servers alone.
- Smart routing for Iran: `.ir` and Iranian IPs direct, optional ad blocking, custom rules.
- DNS: Fake-IP or real IP, DoH/DoT/DoQ remote DNS, direct DNS for Iranian domains, no DNS or IPv6 leaks.
- Per-app routing, local HTTP/SOCKS proxy, LAN sharing, Quick Settings tile, Always-on VPN.
- Tap the status bar to test the connection (real delay, exit country and flag); live speed in the notification, logs to copy, a diagnostics file to share (what the core runs, settings in counts, the log with addresses, links and keys hidden).
- Service check through the running connection: Google, YouTube Premium, ChatGPT, Gemini, Claude, GitHub, Netflix, Spotify, Discord and TikTok, with the region each one sees.
- Servers and settings encrypted with the Android Keystore; no backups, no analytics, no ads.
- A server list like v2rayNG's: a tab per subscription, side menu and status bar; light, dark or system theme; Persian and English, right-to-left layout.

### Build

```sh
export ANDROID_HOME=/path/to/android-sdk ANDROID_NDK_HOME=$ANDROID_HOME/ndk/29.0.14206865
./scripts/build-core.sh          # builds Concord + JNI glue for arm64-v8a, armeabi-v7a, x86_64
./gradlew assembleRelease        # signing from KB_KEYSTORE, KB_KEYSTORE_PASS, KB_KEY_ALIAS
```

Needs JDK 17, Android SDK 36, NDK 29 and Rust 1.100 (pinned by `rust-toolchain.toml`).

A `v*` tag runs `.github/workflows/release.yml`: it publishes the signed APKs as a GitHub release and sends the phone APKs to Telegram. It needs the repository secrets `KB_KEYSTORE_BASE64`, `KB_KEYSTORE_PASS`, `KB_KEY_ALIAS`, `TG_BOT_TOKEN` and `TG_CHAT_ID`.

### License

GPL-3.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

## فارسی

<div dir="rtl">

کنکی‌باکس همه پروتکل‌ها را با یک هسته، [Concord](https://github.com/concord-net/concord)، داخل خود برنامه اجرا می‌کند؛ بدون عوض کردن هسته و بدون نصب برنامه دوم.

### پروتکل‌ها

VLESS (با REALITY، Vision، XHTTP، WS، gRPC، H2، HTTPUpgrade)، VMess، Trojan، Hysteria 2، Hysteria، TUIC، MASQUE (H3 و H2)، WireGuard، AmneziaWG، Shadowsocks، ShadowsocksR، SOCKS5، HTTP، AnyTLS و Snell.

### وارد کردن کانفیگ

- لینک‌های اشتراک‌گذاری مثل `vless://`، `vmess://`، `trojan://`، `ss://`، `hysteria2://`، `tuic://`، `masque://` و بقیه.
- ساب (base64، لینک ساده، YAML کلش) با نمایش حجم مصرفی، تاریخ انقضا و به‌روزرسانی خودکار.
- فایل‌های ‎.conf‎ وایرگارد و امنزیا، کانفیگ JSON ایکس‌ری و پروفایل YAML کلش و میهومو.
- از کلیپ‌بورد، کد QR، فایل، منوی اشتراک‌گذاری یا لینک (`kankibox://install-sub?url=…`).

### امکانات

- نشان پروتکل، ترنسپورت، امنیت و TCP/UDP برای هر سرور.
- تست پینگ واقعی مثل v2rayNG: یک درخواست کامل از هر سرور، اندازه‌گیری روی اتصال گرم و یک بار تلاش دوباره پیش از خراب حساب کردن سرور. مرتب‌سازی بر اساس پینگ و انتخاب خودکار سریع‌ترین.
- حذف سرورهای خراب یا تکراری، کپی همه لینک‌ها با هم و اشتراک هر سرور با لینک یا کد QR.
- پروفایل‌های کلش کامل اجرا می‌شوند: گروه‌ها (select، url-test، fallback، load-balance، smart)، قوانین، sub-rule، providerها و زنجیره پروکسی، روی تنظیمات امن و بدون نشت برنامه. انتخاب سرور در هر گروه از صفحه گروه‌ها، یا خاموش کردن پروفایل و استفاده از سرورهایش به تنهایی.
- مسیریابی هوشمند برای ایران: سایت‌ها و IPهای ایرانی مستقیم، مسدود کردن تبلیغات و قوانین دلخواه.
- DNS با Fake-IP یا IP واقعی، DoH/DoT/DoQ، DNS مستقیم برای دامنه‌های ایرانی، بدون نشت DNS یا IPv6.
- پروکسی برای برنامه‌های انتخابی، پروکسی محلی HTTP/SOCKS، اشتراک روی شبکه محلی، کاشی تنظیمات سریع و VPN همیشه روشن.
- تست اتصال با لمس نوار وضعیت (پینگ واقعی، پرچم و کشور خروجی)، سرعت زنده در اعلان و لاگ قابل کپی و اشتراک.
- بررسی سرویس‌ها از همان اتصال: گوگل، یوتیوب پریمیوم، ChatGPT، Gemini، Claude، GitHub، نتفلیکس، اسپاتیفای، دیسکورد و تیک‌تاک، همراه با کشوری که هر سرویس می‌بیند.
- سرورها و تنظیمات با Android Keystore رمز می‌شوند؛ بدون بکاپ ابری، بدون آمارگیری و بدون تبلیغ.
- فهرست سرورها مثل v2rayNG: یک زبانه برای هر ساب، منوی کناری و نوار وضعیت؛ تم روشن، تیره یا هماهنگ با سیستم؛ فارسی و انگلیسی، راست‌چین.

</div>
