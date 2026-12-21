#!/usr/bin/env bash
# Run on an unlocked, connected device. The browser and network engine should survive Home.
set -euo pipefail
package=${1:-com.ribiao.amber}
case "$package" in
    com.ribiao.amber|com.ribiao.amber.debug) ;;
    *) echo "Expected an Amber package" >&2; exit 2 ;;
esac

foreground_service() {
    adb shell dumpsys activity services "$package" | awk '
        /\* ServiceRecord\{/ { id = ($0 ~ /[.]SessionService[ }]/ ? $2 : ""); fg = 0 }
        /isForeground=true/ && id { fg = 1 }
        /startRequested=true/ && id && fg { print id; id = "" }
    '
}

# MainActivity uses the Kotlin namespace, independent of the installed package.
activity="$package/com.amber.browser.MainActivity"
adb shell am start -W -n "$activity" >/dev/null
before=$(foreground_service)
if [[ -z "$before" ]]; then
    echo "No started foreground session. Connect Amber before running this check." >&2
    exit 1
fi
pid=$(adb shell pidof "$package")
engine=$(adb shell pidof "$package:tunnel")
since=$(adb shell 'date "+%m-%d %H:%M:%S.000"' | tr -d '\r')
sleep 1
adb shell input keyevent HOME
sleep 35
background=$(foreground_service)
adb shell am start -W -n "$activity" >/dev/null
sleep 2
if [[ "$background" != "$before" || "$(foreground_service)" != "$before" ||
    "$(adb shell pidof "$package")" != "$pid" || "$(adb shell pidof "$package:tunnel")" != "$engine" ]]; then
    echo "Session service or process changed while in background." >&2
    exit 1
fi
events=$(adb logcat -d --pid="$pid" -T "$since" -s AmberTunnel:D)
grep -q 'Reused tunnel session' <<<"$events"
if grep -qE 'Starting tunnel session' <<<"$events"; then
    echo "Unexpected transport restart" >&2
    exit 1
fi
echo "PASS $package, same foreground service, main PID $pid and engine PID $engine"
