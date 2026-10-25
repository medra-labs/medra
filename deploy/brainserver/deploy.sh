#!/usr/bin/env bash
# Puts Jose's Medra on brainserver, gives it an address inside the tailnet, and hands it the app's latest build.
#   deploy/brainserver/deploy.sh          build the app, copy, build the server, start
#   deploy/brainserver/deploy.sh status   what runs, the address, and the build the server offers
#   deploy/brainserver/deploy.sh pair     a pairing code and QR for a phone (run it in a terminal)
# MEDRA_APK_BUILD=0 takes the APK already in apps/android/app/build/outputs/apk/release/ instead of building it; it must
# be a plain build (no -PmedraBackend). MEDRA_APK_BUILD=skip leaves the build the server has as it is.
# MEDRA_APK_VARIANT=debug hands out a debug build instead of the release one.
# MEDRA_NOTES=path/to/notes.json picks the release notes; otherwise deploy/notes/<version code>.json or latest.json.
# It never copies the key: the person puts it in /home/jose/medra/deploy/brainserver/.env.
# MEDRA_DRY_RUN=1 prints what it would do and touches neither Gradle nor the server. deploy/brainserver/release.sh wraps
# this with the checks before (clean tree, tests, no AI attribution) and the report after; see docs/SELF-HOSTING.md.
set -euo pipefail
HOST="${MEDRA_HOST:-brainserver}"
DEST="${MEDRA_DEST:-/home/jose/medra}"
PORT="${MEDRA_TAILNET_PORT:-8444}"
URL="${MEDRA_URL:-https://brainserver.tail4e1627.ts.net:$PORT}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# The phone gets the release build: not debuggable, so it starts and scrolls faster (docs/DECISIONS.md, "Open").
VARIANT="${MEDRA_APK_VARIANT:-release}"
OUT="$ROOT/apps/android/app/build/outputs/apk/$VARIANT"
APK="app-$VARIANT.apk"
TASK=":app:assemble$(printf '%s' "${VARIANT:0:1}" | tr '[:lower:]' '[:upper:]')${VARIANT:1}"
HERE="$ROOT/deploy/brainserver"
DRY="${MEDRA_DRY_RUN:-0}"
# The build machine has little memory: Gradle runs in a scope with a ceiling and few workers, and its daemons stop after.
GRADLE="${MEDRA_GRADLE:-./gradlew}"
GRADLE_MEMORY_MAX="${MEDRA_GRADLE_MEMORY_MAX:-4G}"
# The JVM heap inside that cap; Kotlin compiles in the same process so the cap holds the whole build.
GRADLE_HEAP="${MEDRA_GRADLE_HEAP:-2g}"
GRADLE_WORKERS="${MEDRA_GRADLE_WORKERS:-2}"
# How long the new server has to answer /health before the previous image comes back, and how often it is asked.
HEALTH_TIMEOUT="${MEDRA_HEALTH_TIMEOUT:-120}"
HEALTH_INTERVAL="${MEDRA_HEALTH_INTERVAL:-3}"
# Ports other services own on Tailscale serve; a deploy must leave them exactly as they were.
KEEP_PORTS="${MEDRA_KEEP_PORTS:-443 8443}"

# Everything that changes something goes through run, so a dry run only prints it.
run() {
  if [ "$DRY" = "1" ]; then printf '+ %s\n' "$*" >&2; else "$@"; fi
}

healthy() {
  local deadline=$((SECONDS + HEALTH_TIMEOUT))
  while :; do
    curl -fsS --max-time 5 "$URL/health" >/dev/null 2>&1 && return 0
    [ "$SECONDS" -ge "$deadline" ] && return 1
    sleep "$HEALTH_INTERVAL"
  done
}

case "${1:-}" in
  status)
    ssh "$HOST" "docker ps --filter name=medra --format '{{.Names}} {{.Status}}'; tailscale serve status | grep -A1 ':$PORT' || true; cat $DEST/deploy/brainserver/data/app/medra.json 2>/dev/null || echo 'no app build offered'"
    exit 0
    ;;
  pair)
    ssh -t "$HOST" "docker exec -it medra python -m medra.pair --url $URL"
    exit 0
    ;;
esac

# The app: signed with this computer's debug key, release or debug, so it installs over the one on the phone.
APK_BUILD="${MEDRA_APK_BUILD:-1}"
if [ "$APK_BUILD" = "1" ]; then
  built=0
  (cd "$ROOT/apps/android" && run systemd-run --user --scope -q -p "MemoryMax=$GRADLE_MEMORY_MAX" -p MemorySwapMax=0 \
    "$GRADLE" --no-daemon -q --max-workers="$GRADLE_WORKERS" "-Dorg.gradle.jvmargs=-Xmx$GRADLE_HEAP" \
    -Pkotlin.compiler.execution.strategy=in-process "$TASK" -PmedraBackend=) || built=$?
  (cd "$ROOT/apps/android" && run "$GRADLE" --stop -q) || true
  [ "$built" = "0" ] || { echo "The app did not build (exit $built)." >&2; exit "$built"; }
fi
if [ "$APK_BUILD" != "skip" ]; then
  STAGE="$(mktemp -d)"
  trap 'rm -rf "$STAGE"' EXIT
  if [ "$DRY" = "1" ] && ! [ -s "$OUT/$APK" ]; then
    # A dry run builds nothing, so it describes the version the next build would be.
    mkdir -p "$STAGE/out"
    printf '{"elements":[{"versionCode":%s,"versionName":"dry-run"}]}' "$(git -C "$ROOT" rev-list --count HEAD)" > "$STAGE/out/output-metadata.json"
    : > "$STAGE/medra.apk"
    META="$STAGE/out/output-metadata.json"
  else
    test -s "$OUT/$APK" || { echo "There is no APK in $OUT. Build it, or run without MEDRA_APK_BUILD=0." >&2; exit 2; }
    cp "$OUT/$APK" "$STAGE/medra.apk"
    META="$OUT/output-metadata.json"
  fi
  mkdir -p "$STAGE/notes"
  # The version comes from the build's own metadata, so the file and the APK always agree. The release notes are the
  # first of MEDRA_NOTES, deploy/notes/<version code>.json and deploy/notes/latest.json that exists
  # (docs/SELF-HOSTING.md), and the pictures they name are taken from deploy/notes/images/.
  python3 - "$META" "$(git -C "$ROOT" log -1 --format=%s)" "$ROOT/deploy/notes" "${MEDRA_NOTES:-}" "$STAGE/notes" > "$STAGE/medra.json" <<'EOF'
import json, pathlib, re, shutil, sys
element = json.load(open(sys.argv[1]))["elements"][0]
folder, chosen, stage = pathlib.Path(sys.argv[3]), sys.argv[4], pathlib.Path(sys.argv[5])
info = {"version_code": element["versionCode"], "version_name": element["versionName"], "notes": sys.argv[2]}
tries = [pathlib.Path(chosen)] if chosen else [folder / f"{element['versionCode']}.json", folder / "latest.json"]
found = next((p for p in tries if p.is_file()), None)
if found:
    notes = json.loads(found.read_text())
    for name in notes.get("images") or []:
        source = folder / "images" / name
        if not re.match(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,99}\.(png|jpg|jpeg|webp)$", name) or not source.is_file():
            sys.exit(f"{found}: the picture {name} is not in {folder / 'images'}")
        shutil.copy(source, stage / name)
    info["whats_new"] = notes
    info["notes"] = notes.get("title") or info["notes"]
    print(f"Release notes: {found}", file=sys.stderr)
print(json.dumps(info, ensure_ascii=False))
EOF
  # release.sh writes its report from the same version file the server gets.
  [ -z "${MEDRA_RELEASE_INFO:-}" ] || cp "$STAGE/medra.json" "$MEDRA_RELEASE_INFO"
fi

# What Tailscale serve gives the other services before anything changes, and the image running now, to go back to.
if [ "$DRY" = "1" ]; then
  echo "+ ssh $HOST tailscale serve status  (ports $KEEP_PORTS must stay as they are)" >&2
  PREVIOUS=""
else
  SERVE_BEFORE="$(ssh "$HOST" "tailscale serve status" | python3 "$HERE/serve_ports.py" $KEEP_PORTS)" || {
    echo "Tailscale serve does not show every port of $KEEP_PORTS on $HOST. Nothing was changed; look at it first." >&2
    exit 3
  }
  PREVIOUS="$(ssh "$HOST" "docker inspect --format '{{.Image}} {{.Config.Image}}' medra 2>/dev/null" || true)"
fi
if [ -n "$PREVIOUS" ]; then
  PREVIOUS_ID="${PREVIOUS%% *}"
  IMAGE="${PREVIOUS#* }"
  IMAGE="${IMAGE%%:*}"
  # A tag keeps the old image from being pruned as dangling once the new build takes its name.
  run ssh "$HOST" "docker tag $PREVIOUS_ID $IMAGE:previous"
fi

run ssh "$HOST" "mkdir -p $DEST/deploy/brainserver/data/app"
run rsync -az --delete \
  --include='/services/' --include='/services/pyproject.toml' --include='/services/uv.lock' --include='/services/README.md' \
  --include='/services/src/***' --include='/services/agents/***' --include='/services/apps/***' --include='/services/skills/***' \
  --include='/packages/' --include='/packages/library/' --include='/packages/library/generated/***' \
  --include='/packages/contract/' --include='/packages/contract/sandbox/***' \
  --include='/deploy/' --include='/deploy/Dockerfile' --include='/deploy/brainserver/' --include='/deploy/brainserver/docker-compose.yml' --include='/deploy/brainserver/medra.toml' \
  --exclude='*' "$ROOT/" "$HOST:$DEST/"

if [ "$DRY" != "1" ] && ! ssh "$HOST" "test -s $DEST/deploy/brainserver/.env"; then
  echo "Falta la clave: copia tu .env con  scp .env $HOST:$DEST/deploy/brainserver/.env  y vuelve a lanzar esto." >&2
  exit 2
fi
# Connector sign-ins are kept encrypted with a key of this server's own. Made once, if missing, on the server itself;
# it is never printed nor copied off it.
run ssh "$HOST" "cd $DEST/deploy/brainserver && grep -q '^MEDRA_CONNECTOR_KEY=' .env || printf 'MEDRA_CONNECTOR_KEY=%s\\n' \"\$(python3 -c 'import base64,os;print(base64.urlsafe_b64encode(os.urandom(32)).decode())')\" >> .env"
run ssh "$HOST" "cd $DEST/deploy/brainserver && docker compose up -d --build"
# HTTPS inside the tailnet only. Always another port: 443 is Vaultwarden and 8443 Armario.
run ssh "$HOST" "tailscale serve --bg --https=$PORT http://127.0.0.1:8000"
if [ "$DRY" != "1" ]; then
  SERVE_AFTER="$(ssh "$HOST" "tailscale serve status" | python3 "$HERE/serve_ports.py" $KEEP_PORTS)" || true
  if [ "$SERVE_AFTER" != "$SERVE_BEFORE" ]; then
    printf 'Tailscale serve changed for ports %s. Before:\n%s\nAfter:\n%s\nThe app was not handed out; put them back by hand.\n' \
      "$KEEP_PORTS" "$SERVE_BEFORE" "$SERVE_AFTER" >&2
    exit 4
  fi
fi

# The new server must answer before the phone is told about a new app. If it does not, the previous image comes back.
if [ "$DRY" = "1" ]; then
  echo "+ curl $URL/health  (up to ${HEALTH_TIMEOUT}s; the previous image comes back if it does not answer)" >&2
elif ! healthy; then
  if [ -z "$PREVIOUS" ]; then
    echo "The server does not answer $URL/health after ${HEALTH_TIMEOUT}s, and there was no earlier image to go back to." >&2
    exit 5
  fi
  echo "The server does not answer $URL/health after ${HEALTH_TIMEOUT}s. Going back to the previous image." >&2
  ssh "$HOST" "cd $DEST/deploy/brainserver && docker tag $IMAGE:previous $IMAGE:latest && docker compose up -d --no-build"
  if healthy; then
    echo "The previous image runs again and answers. The app was not handed out." >&2
  else
    echo "The previous image does not answer either; $URL may be the problem, not the image." >&2
  fi
  exit 5
fi

# The APK goes in last, with its version file after it, so the server never describes a file that is not there yet.
if [ "$APK_BUILD" != "skip" ]; then
  # The notes' pictures go before the version file that names them.
  run rsync -az --delete "$STAGE/notes/" "$HOST:$DEST/deploy/brainserver/data/app/notes/"
  run rsync -az "$STAGE/medra.apk" "$HOST:$DEST/deploy/brainserver/data/app/medra.apk"
  run rsync -az "$STAGE/medra.json" "$HOST:$DEST/deploy/brainserver/data/app/medra.json"
  # What the phone will be offered is the file on the server, so that is what is checked.
  if [ "$DRY" != "1" ] && ! ssh "$HOST" "cat $DEST/deploy/brainserver/data/app/medra.json" | cmp -s - "$STAGE/medra.json"; then
    echo "The server's version file is not the one just sent." >&2
    exit 6
  fi
  echo "The server offers version $(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["version_code"], d["version_name"])' "$STAGE/medra.json")."
fi
