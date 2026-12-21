#!/usr/bin/env bash
# Shared build paths. CI can explicitly supply all SDK and cache directories.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ "$(uname -s)" == Darwin ]]; then
  # Studio launched from Finder does not always inherit the terminal PATH.
  export PATH="$PATH:/opt/homebrew/bin:/usr/local/bin:/usr/local/go/bin"
  export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
  export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
else
  export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
fi
: "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
if [[ -z "${ANDROID_NDK_HOME:-}" && -f "$ROOT/.tools/android-ndk/source.properties" ]]; then
  export ANDROID_NDK_HOME="$ROOT/.tools/android-ndk"
fi
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.2.12479018}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$ROOT/.tools/gradle}"
export GOPATH="${GOPATH:-$ROOT/.tools/go}"
export GOWORK=off
export GOMODCACHE="${GOMODCACHE:-$ROOT/.tools/go/pkg/mod}"
export GOCACHE="${GOCACHE:-$ROOT/.tools/go/cache}"
export GOBIN="$ROOT/.tools/bin"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/build-tools/36.0.0:$ANDROID_HOME/platform-tools:$GOBIN:$PATH"
