#!/usr/bin/env bash
# Puts Jose's Medra on brainserver, gives it an address inside the tailnet, and hands it the app's latest build.
#   deploy/brainserver/deploy.sh          build the app, copy, build the server, start
#   deploy/brainserver/deploy.sh status   what runs, the address, and the build the server offers
#   deploy/brainserver/deploy.sh pair     a pairing code and QR for a phone (run it in a terminal)
# MEDRA_APK_BUILD=0 takes the APK already in apps/android/app/build/outputs/apk/debug/ instead of building it; it must
# be a plain build (no -PmedraBackend). MEDRA_APK_BUILD=skip leaves the build the server has as it is.
# MEDRA_NOTES=path/to/notes.json picks the release notes; otherwise deploy/notes/<version code>.json or latest.json.
# It never copies the key: the person puts it in /home/jose/medra/deploy/brainserver/.env.
set -euo pipefail
HOST="${MEDRA_HOST:-brainserver}"
DEST="${MEDRA_DEST:-/home/jose/medra}"
PORT="${MEDRA_TAILNET_PORT:-8444}"
URL="${MEDRA_URL:-https://brainserver.tail4e1627.ts.net:$PORT}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/apps/android/app/build/outputs/apk/debug"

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

# The app: a debug build signed with this computer's debug key, so it installs over the one on the phone.
APK_BUILD="${MEDRA_APK_BUILD:-1}"
if [ "$APK_BUILD" = "1" ]; then
  (cd "$ROOT/apps/android" && ./gradlew --no-daemon -q :app:assembleDebug -PmedraBackend=)
fi
if [ "$APK_BUILD" != "skip" ]; then
  test -s "$OUT/app-debug.apk" || { echo "There is no APK in $OUT. Build it, or run without MEDRA_APK_BUILD=0." >&2; exit 2; }
  STAGE="$(mktemp -d)"
  trap 'rm -rf "$STAGE"' EXIT
  cp "$OUT/app-debug.apk" "$STAGE/medra.apk"
  mkdir -p "$STAGE/notes"
  # The version comes from the build's own metadata, so the file and the APK always agree. The release notes are the
  # first of MEDRA_NOTES, deploy/notes/<version code>.json and deploy/notes/latest.json that exists
  # (docs/SELF-HOSTING.md), and the pictures they name are taken from deploy/notes/images/.
  python3 - "$OUT/output-metadata.json" "$(git -C "$ROOT" log -1 --format=%s)" "$ROOT/deploy/notes" "${MEDRA_NOTES:-}" "$STAGE/notes" > "$STAGE/medra.json" <<'EOF'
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
fi

ssh "$HOST" "mkdir -p $DEST/deploy/brainserver/data/app"
rsync -az --delete \
  --include='/services/' --include='/services/pyproject.toml' --include='/services/uv.lock' --include='/services/README.md' \
  --include='/services/src/***' --include='/services/agents/***' --include='/services/apps/***' --include='/services/skills/***' \
  --include='/packages/' --include='/packages/library/' --include='/packages/library/generated/***' \
  --include='/packages/contract/' --include='/packages/contract/sandbox/***' \
  --include='/deploy/' --include='/deploy/Dockerfile' --include='/deploy/brainserver/' --include='/deploy/brainserver/docker-compose.yml' --include='/deploy/brainserver/medra.toml' \
  --exclude='*' "$ROOT/" "$HOST:$DEST/"

if ! ssh "$HOST" "test -s $DEST/deploy/brainserver/.env"; then
  echo "Falta la clave: copia tu .env con  scp .env $HOST:$DEST/deploy/brainserver/.env  y vuelve a lanzar esto." >&2
  exit 2
fi
# Connector sign-ins are kept encrypted with a key of this server's own. Made once, if missing, on the server itself;
# it is never printed nor copied off it.
ssh "$HOST" "cd $DEST/deploy/brainserver && grep -q '^MEDRA_CONNECTOR_KEY=' .env || printf 'MEDRA_CONNECTOR_KEY=%s\\n' \"\$(python3 -c 'import base64,os;print(base64.urlsafe_b64encode(os.urandom(32)).decode())')\" >> .env"
ssh "$HOST" "cd $DEST/deploy/brainserver && docker compose up -d --build"
# HTTPS inside the tailnet only. Always another port: 443 is Vaultwarden and 8443 Armario.
ssh "$HOST" "tailscale serve --bg --https=$PORT http://127.0.0.1:8000"
ssh "$HOST" "tailscale serve status"

# The APK goes in last, with its version file after it, so the server never describes a file that is not there yet.
if [ "$APK_BUILD" != "skip" ]; then
  # The notes' pictures go before the version file that names them.
  rsync -az --delete "$STAGE/notes/" "$HOST:$DEST/deploy/brainserver/data/app/notes/"
  rsync -az "$STAGE/medra.apk" "$HOST:$DEST/deploy/brainserver/data/app/medra.apk"
  rsync -az "$STAGE/medra.json" "$HOST:$DEST/deploy/brainserver/data/app/medra.json"
  echo "The server offers version $(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d["version_code"], d["version_name"])' "$STAGE/medra.json")."
fi
