#!/usr/bin/env bash
# Build the ARM64 bridge from source. No local settings or signing data needed.
set -euo pipefail
umask 077
source "$(dirname "$0")/../scripts/env.sh"
[[ $# == 0 ]] || { echo "usage: $0" >&2; exit 2; }
grep -Eq '^Pkg.Revision[[:space:]]*=[[:space:]]*27\.2\.12479018[[:space:]]*$' "$ANDROID_NDK_HOME/source.properties" || { echo "Install Android NDK 27.2.12479018" >&2; exit 1; }
mkdir -p "$GOBIN" "$ROOT/android/app/libs"
mobile_tools=v0.0.0-20261210021432-8278c22f72ca
# Pin the exact generator separately from the mobile library in go.mod.
for tool in gomobile gobind; do
  go install -trimpath "golang.org/x/mobile/cmd/$tool@$mobile_tools"
done

# gomobile writes absolute local replace directives into the native Go build
# info even with -trimpath. Work in an anonymous, private /tmp tree for BOTH
# engines. In particular, don't let the macOS per-account TMPDIR leak.
stage="$(mktemp -d /tmp/amber-mobile.XXXXXXXXXX)"
trap 'chmod -R u+w "$stage"; rm -rf "$stage"' EXIT
export TMPDIR="$stage/work"
mkdir "$TMPDIR"
cd "$ROOT/tunnel"
cp -R go.mod go.sum proxy engines mobile linkinfo "$stage/"
go mod download github.com/netbirdio/netbird
upstream="$(go list -m -f '{{.Dir}}' github.com/netbirdio/netbird)"
discovery="client/internal/stdnet/discover_pion.go"
test -f "$upstream/$discovery" || { echo "Missing NetBird interface discovery source" >&2; exit 1; }
cp -R "$upstream" "$stage/netbird"
chmod u+w "$stage/netbird/$discovery"
cp android-overlay/discover_pion.go.txt "$stage/netbird/$discovery"
chmod u+w "$stage/netbird/client/android"
cp android-overlay/auth_context.go.txt "$stage/netbird/client/android/amber_context.go"
cd "$stage"
go mod edit -replace=github.com/netbirdio/netbird=./netbird

gomobile bind -trimpath \
  -ldflags="-s -w -checklinkname=0 -extldflags=-Wl,-z,max-page-size=16384" \
  -target=android/arm64 -androidapi 26 \
  -o "$ROOT/android/app/libs/amber.aar" ./mobile
