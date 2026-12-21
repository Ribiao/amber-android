#!/usr/bin/env bash
# Local release only. No credentials in Gradle, process arguments or Git.
set -euo pipefail
umask 077
source "$(dirname "$0")/../scripts/env.sh"
store="${AMBER_KEYSTORE:-$HOME/.android/amber/amber-release.p12}"
alias_name="${AMBER_KEY_ALIAS:-amber-release}"
dest="${AMBER_DIST_DIR:-$ROOT/dist}"
pin="$ROOT/.local/release-cert.sha256"
expected="${AMBER_CERT_SHA256:-}"
if [[ -z "$expected" && -f "$pin" ]]; then
  expected=$(cat "$pin")
fi
fail() { echo "$*" >&2; exit 1; }
[[ "$expected" =~ ^[a-f0-9]{64}$ ]] || fail "Set the trusted release certificate SHA-256 (lowercase hex)."
[[ -r "$store" ]] || fail "Provide the existing PKCS12 release keystore."
if [[ -n "${AMBER_PASSWORD_FILE:-}" ]]; then
  [[ -r "$AMBER_PASSWORD_FILE" ]] || fail "Cannot read password file."
elif [[ "$(uname -s)" != Darwin ]]; then
  fail "Provide AMBER_PASSWORD_FILE outside the checkout."
fi
password() {
  if [[ -n "${AMBER_PASSWORD_FILE:-}" ]]; then
    cat "$AMBER_PASSWORD_FILE"
  else
    security find-generic-password -a "$alias_name" -s com.amber.browser.release-signing -w
  fi
}
[[ $# == 0 ]] || fail "Usage: ./android/release.sh"
"$ROOT/scripts/check.sh"

mkdir -p "$dest"
stage=$(mktemp -d "$dest/.signing.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
unsigned="$ROOT/android/app/build/outputs/apk/release/app-release-unsigned.apk"
info=$(aapt dump badging "$unsigned")
version=$(sed -n "1s/.*versionName='\([^']*\)'.*/\1/p" <<<"$info")
code=$(sed -n "1s/.*versionCode='\([^']*\)'.*/\1/p" <<<"$info")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$code" =~ ^[0-9]+$ ]] || fail "Bad version."
[[ ! -e "$dest/$version" ]] || fail "Release directory already exists. Refusing to overwrite."
apk="$stage/Amber-Android-$version.apk"
password | apksigner sign --ks "$store" --ks-type PKCS12 --ks-key-alias "$alias_name" \
  --ks-pass stdin --v4-signing-enabled false --out "$apk" "$unsigned"
report=$(apksigner verify --verbose --print-certs "$apk")
actual=$(awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print $NF}' <<<"$report")
[[ "$actual" == "$expected" ]] || fail "Unexpected signing certificate."
python3 "$ROOT/scripts/verify-apk.py" "$apk"
(cd "$stage" && shasum -a 256 ./*.apk > SHA256SUMS)
# Rename within one filesystem. An existing populated release must never be replaced.
python3 - "$stage" "$dest/$version" <<'PY'
from pathlib import Path
import sys
source, target = map(Path, sys.argv[1:])
if target.exists():
    raise SystemExit("Release directory already exists")
source.rename(target)
PY
echo "Signed and verified $dest/$version/Amber-Android-$version.apk"
