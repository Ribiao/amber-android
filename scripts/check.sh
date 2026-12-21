#!/usr/bin/env bash
# Check the same unified application locally and on Linux CI. Never sign or install.
set -euo pipefail
source "$(dirname "$0")/env.sh"
[[ $# == 0 ]] || { echo "usage: $0" >&2; exit 2; }
(
  cd "$ROOT/tunnel"
  go mod tidy -diff
  go mod verify
  go test -mod=readonly -count=1 ./...
)
(
  cd "$ROOT/android"
  ./gradlew --no-daemon --max-workers="${AMBER_WORKERS:-3}" \
    :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
)
python3 "$ROOT/scripts/verify-apk.py"
