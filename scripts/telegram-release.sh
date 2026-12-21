#!/usr/bin/env bash
# Sends the phone APKs of a build and their checksums to a Telegram chat through a bot.
# Usage: telegram-release.sh DIST_DIR TITLE LINK, with TG_BOT_TOKEN and TG_CHAT_ID set;
# telegram-release.sh --check only validates those two, so a bad secret fails before the build.
# Bot uploads stop at 50 MB, so the universal APK is reached through LINK, not sent.
set -euo pipefail

readonly MAX_UPLOAD_BYTES=50000000
readonly FILES=(
  "app-arm64-v8a-release.apk|arm64-v8a, most phones"
  "app-armeabi-v7a-release.apk|armeabi-v7a, older phones"
)

if [[ ! "${TG_BOT_TOKEN:-}" =~ ^[0-9]{5,}:[A-Za-z0-9_-]{30,}$ ]]; then
  echo "::error::TG_BOT_TOKEN is missing or is not a bot token from @BotFather" >&2
  exit 1
fi
if [[ ! "${TG_CHAT_ID:-}" =~ ^-?[0-9]{1,20}$ ]]; then
  echo "::error::TG_CHAT_ID is missing or is not a numeric chat id" >&2
  exit 1
fi
if [[ "${1:-}" == "--check" && $# -eq 1 ]]; then
  exit 0
fi
if (( $# != 3 )); then
  echo "usage: telegram-release.sh DIST_DIR TITLE LINK | --check" >&2
  exit 2
fi
dist="$1"
title="$2"
link="$3"

# The token goes to curl through its config on stdin, never on its command line. HTTP/1.1, as an
# upload over HTTP/2 to the Bot API can stall with nothing sent or answered; a transfer that moves
# under STALL_BYTES a second for STALL_SECONDS is cut and retried rather than waited on.
readonly STALL_BYTES=1024 STALL_SECONDS=60
send() {
  local path="$1" caption="$2" body
  if ! body=$(printf 'url = "https://api.telegram.org/bot%s/sendDocument"\n' "$TG_BOT_TOKEN" |
    curl --silent --show-error --fail-with-body --http1.1 --retry 3 --retry-delay 5 --max-time 300 \
      --speed-limit "$STALL_BYTES" --speed-time "$STALL_SECONDS" --config - \
      --form-string "chat_id=$TG_CHAT_ID" --form "document=@$path" --form-string "caption=$caption"); then
    echo "::error::Telegram refused $(basename "$path"): ${body:-no answer}" >&2
    exit 1
  fi
}

for entry in "${FILES[@]}"; do
  path="$dist/${entry%%|*}"
  if [[ ! -f "$path" ]]; then
    echo "::error::$path was not built" >&2
    exit 1
  fi
  size=$(stat -c %s "$path")
  if (( size > MAX_UPLOAD_BYTES )); then
    echo "::error::$(basename "$path") is $size bytes, over the $MAX_UPLOAD_BYTES a bot may send" >&2
    exit 1
  fi
done

for entry in "${FILES[@]}"; do
  send "$dist/${entry%%|*}" "$title · ${entry#*|}"
done
send "$dist/SHA256SUMS" "$title · SHA-256 of every APK. All builds: $link"
echo "Sent ${#FILES[@]} APKs and SHA256SUMS to Telegram"
