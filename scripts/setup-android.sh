#!/usr/bin/env bash
# Sets up the Android toolchain for this repo on Linux x86_64: Google's Android CLI, the SDK packages
# the app needs, one emulator and the official Android skills for Claude Code. Safe to run again.
# Nothing here needs root. See docs/ANDROID.md.
set -euo pipefail

# Change these to change what gets installed.
SDK_PACKAGES=(platform-tools emulator build-tools/37.0.0 platforms/android-37.0 system-images/android-37.0/google_apis/x86_64)
EMULATOR_PROFILE="${EMULATOR_PROFILE:-medium_phone}"
INSTALLER_URL="https://dl.google.com/android/cli/latest/linux_x86_64/install.sh"
export PATH="$HOME/.local/bin:$PATH"

say() { printf '\n==> %s\n' "$*"; }
need() { command -v "$1" >/dev/null 2>&1 || { echo "Missing: $1" >&2; exit 1; }; }

[ "$(uname -s)-$(uname -m)" = "Linux-x86_64" ] || { echo "This script is for Linux x86_64." >&2; exit 1; }
need curl
need java

say "Java"
java -version 2>&1 | head -1
[ -r /dev/kvm ] && [ -w /dev/kvm ] || echo "Warning: /dev/kvm is not usable, the emulator will be very slow or will not start."

say "Android CLI"
if command -v android >/dev/null 2>&1; then
  android --version --no-metrics | head -1
else
  tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' EXIT
  curl -fsSL -o "$tmp/install.sh" "$INSTALLER_URL"
  bash "$tmp/install.sh"
  hash -r
fi

say "SDK packages"
installed="$(android sdk list --no-metrics 2>&1 || true)"
missing=()
for p in "${SDK_PACKAGES[@]}"; do
  grep -q "^ *$p " <<<"$installed" || missing+=("$p")
done
if [ "${#missing[@]}" -gt 0 ]; then
  android sdk install --no-metrics "${missing[@]}" </dev/null
else
  echo "All installed."
fi

say "Emulator"
if android emulator list --no-metrics 2>&1 | grep -qx "$EMULATOR_PROFILE"; then
  echo "$EMULATOR_PROFILE already exists."
else
  android emulator create --no-metrics "$EMULATOR_PROFILE"
fi

say "Skills for Claude Code"
android init --no-metrics
android skills add --all --agent=claude-code --no-metrics

say "Done"
echo "SDK: $(android info --no-metrics | sed -n 's/^sdk: //p')"
echo "Start the emulator with: android emulator start $EMULATOR_PROFILE"
