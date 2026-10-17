#!/usr/bin/env bash
# Makes the backend on this computer reachable from a real phone over USB, and optionally installs the app.
#
#     scripts/phone-connect.sh            # reverse port 8000 for every real phone connected
#     scripts/phone-connect.sh --install  # and install the debug build first
#
# `adb reverse` is lost whenever the phone reconnects (a cable wiggle, a lock, a reboot), and then the app says the
# assistant did not answer. Run this again when that happens.
set -euo pipefail

PORT="${MEDRA_PORT:-8000}"
APK="$(dirname "$0")/../apps/android/app/build/outputs/apk/debug/app-debug.apk"

for serial in $(adb devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}'); do
  if [[ "${1:-}" == "--install" ]]; then adb -s "$serial" install -r "$APK" >/dev/null && echo "installed on $serial"; fi
  adb -s "$serial" reverse "tcp:$PORT" "tcp:$PORT" >/dev/null
  echo "$serial: localhost:$PORT reaches this computer"
done
