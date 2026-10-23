#!/usr/bin/env bash
# A short smoke test of the chat on an emulator: it starts a stand-in model and a backend of its own, installs a debug
# build, opens a conversation, sends two messages (one that reads the notes, one that makes an app through the planner's
# questions, its plan and the builder's steps) and
# takes a screenshot at each step. The screenshots are for a person to look at; the script fails only when a step
# cannot be done (a missing button, a server that does not start).
#
#   apps/android/scripts/chat-smoke.sh [out-dir]
#
# Settings, from the environment:
#   SERIAL=emulator-5554   the device
#   SUFFIX=.q              the build's package suffix (-PmedraSuffix), so it installs next to other copies
#   BACKEND_PORT=8791      the backend's port on this computer (the emulator reaches it at 10.0.2.2)
#   MODEL_PORT=8792        the stand-in model's port
#   PHONE=1                Jose's phone: density 480, Spanish, dark. The density is reset at the end.
#   BUILD=1                build and install the APK first (0 to use what is installed)
set -euo pipefail
export PATH="$PATH:${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools"

here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/.." && pwd)"
repo="$(cd "$android/../.." && pwd)"
out="${1:-$(mktemp -d)}"
SERIAL="${SERIAL:-emulator-5554}"
SUFFIX="${SUFFIX:-.q}"
BACKEND_PORT="${BACKEND_PORT:-8791}"
MODEL_PORT="${MODEL_PORT:-8792}"
PHONE="${PHONE:-1}"
BUILD="${BUILD:-1}"
pkg="dev.medra.app$SUFFIX"
adb=(adb -s "$SERIAL")
work="$(mktemp -d)"
mkdir -p "$out"
pids=()

cleanup() {
  for pid in "${pids[@]}"; do kill "$pid" 2>/dev/null || true; done
  if [[ "$PHONE" == 1 ]]; then "${adb[@]}" shell wm density reset >/dev/null 2>&1 || true; fi
}
trap cleanup EXIT

say() { printf '· %s\n' "$*"; }

# The node whose text or description is exactly $1 (or, as class:<name>, the first of that class), from the screen's UI tree; its centre is tapped.
tap() {
  local label="$1" tries="${2:-20}"
  for _ in $(seq "$tries"); do
    "${adb[@]}" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    local xml; xml="$("${adb[@]}" exec-out cat /sdcard/ui.xml 2>/dev/null || true)"
    local bounds
    bounds="$(python3 -c '
import re, sys
label, xml = sys.argv[1], sys.stdin.read()
for node in re.findall(r"<node [^>]*>", xml):
    text = re.search(r" text=\"([^\"]*)\"", node).group(1)
    desc = re.search(r" content-desc=\"([^\"]*)\"", node).group(1)
    kind = re.search(r" class=\"([^\"]*)\"", node).group(1)
    if label in (text, desc) or label == "class:" + kind:
        a, b, c, d = map(int, re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", node).groups())
        print((a + c) // 2, (b + d) // 2); break
' "$label" <<<"$xml")"
    if [[ -n "$bounds" ]]; then "${adb[@]}" shell input tap $bounds; return 0; fi
    sleep 0.5
  done
  echo "could not find \"$label\" on screen" >&2
  return 1
}

shot() { "${adb[@]}" exec-out screencap -p >"$out/$1.png"; say "screenshot $out/$1.png"; }

# The words go in through the keyboard's text input; a space is %s for adb.
type_and_send() {
  tap "class:android.widget.EditText"
  sleep 0.5
  "${adb[@]}" shell input text "$(printf '%s' "$1" | sed 's/ /%s/g')"
  "${adb[@]}" shell input keyevent KEYCODE_ENTER
}

say "stand-in model on $MODEL_PORT"
python3 "$here/stand_in_model.py" "$MODEL_PORT" &
pids+=($!)

say "backend on $BACKEND_PORT, data in $work"
mkdir -p "$work/notes" "$work/apps" "$work/agents"
cat >"$work/medra.toml" <<EOF
auth_required = false
agents_dir = "$work/agents"
notes_dir = "$work/notes"
apps_dir = "$work/apps"
devices_file = "$work/devices.json"
pairing_file = "$work/pairing.json"
proactive_dir = "$work/proactive"
image_find_cache_dir = "$work/images"
conversations_dir = "$work/conversations"
app_maker_dir = "$work/maker"
approval_seconds = 120

[providers.standin]
base_url = "http://127.0.0.1:$MODEL_PORT/v1"
api_key_env = "STAND_IN_KEY"

[models.default]
provider = "standin"
model = "stand-in"

[models.strong]
provider = "standin"
model = "stand-in"
EOF
(cd "$repo/services" && STAND_IN_KEY=x MEDRA_SETTINGS="$work/medra.toml" exec uv run uvicorn medra.server:create_app --factory --host 0.0.0.0 --port "$BACKEND_PORT" >"$work/backend.log" 2>&1) &
pids+=($!)
for _ in $(seq 60); do curl -sf "http://127.0.0.1:$BACKEND_PORT/agents" >/dev/null && break; sleep 0.5; done
curl -sf "http://127.0.0.1:$BACKEND_PORT/agents" >/dev/null || { echo "the backend did not start; see $work/backend.log" >&2; exit 1; }

if [[ "$BUILD" == 1 ]]; then
  say "building $pkg against http://10.0.2.2:$BACKEND_PORT"
  (cd "$android" && ./gradlew -q assembleDebug -PmedraSuffix="$SUFFIX" -PmedraBackend="http://10.0.2.2:$BACKEND_PORT")
  "${adb[@]}" install -r "$android/app/build/outputs/apk/debug/app-debug.apk" >/dev/null
fi

if [[ "$PHONE" == 1 ]]; then
  say "Jose's phone: density 480, Spanish, dark"
  "${adb[@]}" shell wm density 480
  "${adb[@]}" shell cmd locale set-app-locales "$pkg" --locales es-ES
  "${adb[@]}" shell cmd uimode night yes >/dev/null
fi

say "opening a conversation"
"${adb[@]}" shell am force-stop "$pkg"
"${adb[@]}" shell am start -n "$pkg/dev.medra.app.MainActivity" >/dev/null
sleep 3
# The ask bar on the home opens a new conversation, as a person would.
tap "Pregunta" || tap "Ask"
sleep 3
shot 01-chat-open

say "a message that reads the notes"
type_and_send "que notas tengo"
sleep 1.2
shot 02-status-while-reading
sleep 6
shot 03-answer-done

say "a message that makes an app: the planner's questions, its plan, then the builder's steps"
type_and_send "hazme una app para el agua"
sleep 4
shot 04-questions
tap "250 ml"
sleep 1
tap "2 L"
sleep 1
tap "Enviar" || tap "Send"
sleep 3
shot 05-plan
tap "Hazla" || tap "Make it"
# The builder takes one step every STEP_PAUSE seconds (stand_in_model.py): mid-build its steps show under the plan.
sleep 9
shot 06-building
sleep 16
shot 07-app-card

say "opening the app from its card"
tap "Abrir Agua" || tap "Open Agua"
sleep 3
shot 08-app-opened

say "leaving the conversation and opening it again from the home"
"${adb[@]}" shell input keyevent KEYCODE_BACK
sleep 1.5
"${adb[@]}" shell input keyevent KEYCODE_BACK
sleep 2
tap "que notas tengo"
sleep 4
shot 09-reopened

say "done: $out"
