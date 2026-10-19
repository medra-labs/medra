#!/usr/bin/env bash
# Installs the debug build on every real phone connected over USB. Needed once: after that the phone pairs with its
# own Medra server and updates itself from it (docs/ANDROID.md).
#
#     scripts/phone-connect.sh
set -euo pipefail

APK="$(dirname "$0")/../apps/android/app/build/outputs/apk/debug/app-debug.apk"

for serial in $(adb devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}'); do
  adb -s "$serial" install -r "$APK" >/dev/null && echo "installed on $serial"
done
