#!/usr/bin/env bash
# Puts the backend on brainserver and gives it an address inside the tailnet.
#   deploy/brainserver/deploy.sh          copy, build, start
#   deploy/brainserver/deploy.sh status   what runs, and the address
# It never copies the key: the person puts it in /home/jose/medra/deploy/brainserver/.env.
set -euo pipefail
HOST="${MEDRA_HOST:-brainserver}"
DEST="${MEDRA_DEST:-/home/jose/medra}"
PORT="${MEDRA_TAILNET_PORT:-8444}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"

if [ "${1:-}" = "status" ]; then
  ssh "$HOST" "docker ps --filter name=medra --format '{{.Names}} {{.Status}}'; tailscale serve status | grep -A1 ':$PORT' || true"
  exit 0
fi

ssh "$HOST" "mkdir -p $DEST/deploy/brainserver/data"
rsync -az --delete \
  --include='/services/' --include='/services/pyproject.toml' --include='/services/uv.lock' --include='/services/README.md' \
  --include='/services/src/***' --include='/services/agents/***' --include='/services/apps/***' \
  --include='/packages/' --include='/packages/library/' --include='/packages/library/generated/***' \
  --include='/deploy/' --include='/deploy/brainserver/' --include='/deploy/brainserver/Dockerfile' --include='/deploy/brainserver/docker-compose.yml' \
  --exclude='*' "$ROOT/" "$HOST:$DEST/"

if ! ssh "$HOST" "test -s $DEST/deploy/brainserver/.env"; then
  echo "Falta la clave: copia tu .env con  scp .env $HOST:$DEST/deploy/brainserver/.env  y vuelve a lanzar esto." >&2
  exit 2
fi
ssh "$HOST" "cd $DEST/deploy/brainserver && docker compose up -d --build"
# HTTPS inside the tailnet only. Always another port: 443 is Vaultwarden and 8443 Armario.
ssh "$HOST" "tailscale serve --bg --https=$PORT http://127.0.0.1:8000"
ssh "$HOST" "tailscale serve status"
