#!/usr/bin/env bash
# Validates the runtime profiles the unit tests generate (app/build/test-profiles/*.yaml)
# with the real Concord core, in Android mode, so a profile the core would refuse never ships.
set -euo pipefail

readonly CONCORD_TAG="v0.1.0+3"
readonly CONCORD_ASSET="concord-v0.1.0.3-x86_64-unknown-linux-gnu"
readonly CONCORD_SHA256="37e26a3c11c7ab8f7a0696561b5fca315f954bd4b8595209df9173caf75c740b"

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
profiles="$root/app/build/test-profiles"
bin="${KB_CONCORD_BIN:-$root/build/concord/$CONCORD_ASSET}"

fetch() {
  local tmp
  mkdir -p "$(dirname "$bin")"
  tmp="$(mktemp "$bin.XXXXXX")"
  trap 'rm -f "$tmp"' RETURN
  curl --fail --location --silent --show-error --proto '=https' --max-time 300 \
    --output "$tmp" \
    "https://github.com/concord-net/concord/releases/download/${CONCORD_TAG//+/%2B}/$CONCORD_ASSET"
  echo "$CONCORD_SHA256  $tmp" | sha256sum --check --quiet
  chmod 0755 "$tmp"
  mv "$tmp" "$bin"
}

[[ -x "$bin" ]] || fetch
echo "$CONCORD_SHA256  $bin" | sha256sum --check --quiet

shopt -s nullglob
files=("$profiles"/*.yaml)
if (( ${#files[@]} == 0 )); then
  echo "check-profiles: no profiles in $profiles; run ./gradlew testDebugUnitTest first" >&2
  exit 1
fi

failed=0
for file in "${files[@]}"; do
  # The core prints {"warnings": [...]} or {"error": "..."}; any error fails the build, and so
  # does a key or proxy option it ignores: everything the app writes must be something it reads.
  if out="$(timeout 60 "$bin" -t --android -c "$file" 2>&1)" \
    && [[ "$out" != *'"code":"proxy_option"'* && "$out" != *'"code":"unknown_key"'* ]]; then
    echo "ok    $(basename "$file")  $out"
  else
    echo "FAIL  $(basename "$file")  $out" >&2
    failed=1
  fi
done
exit "$failed"
