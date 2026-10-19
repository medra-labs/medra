# Running your own Medra server

Medra's server runs wherever you want it: a computer at home, a VPS or a cloud instance. Each person runs their own, and
the phone pairs with it. There are no accounts: a server is one person, and every phone paired with it is theirs.

## 1. Start it

You need Docker and a model key (DeepSeek by default, see `services/README.md`).

```bash
cd deploy        # in a checkout of this repository
echo "DEEPSEEK_API_KEY=..." > .env
docker compose up -d --build
```

`deploy/docker-compose.yml` builds the image from `deploy/Dockerfile` and listens on `127.0.0.1:8000` only
(`MEDRA_PORT` changes the port). What the server keeps (notes, apps, agents, the paired phones, the app's latest build)
lives in `deploy/data`. `curl localhost:8000/health` answers `{"ok": true}` when it is up. Set `TZ` to your time zone
(`TZ=Europe/Madrid docker compose up -d`), so the times the server writes, such as "updated at 09:10", are yours.

## 2. Give it an HTTPS address

The phone talks to the server over HTTPS. Any of these works:

- **Tailscale serve.** Private: only your own devices reach it, and the phone needs the Tailscale app on.
  `tailscale serve --bg --https=8444 http://127.0.0.1:8000` gives `https://<machine>.<tailnet>.ts.net:8444`.
- **Cloudflare Tunnel.** Public, with no open port: `cloudflared tunnel --url http://127.0.0.1:8000`, or a named tunnel
  with your own domain.
- **A reverse proxy with Let's Encrypt.** Public, on a machine with a domain: Caddy needs one line,
  `medra.example.org { reverse_proxy 127.0.0.1:8000 }`.

A public address is safe to use because every call needs a device token (step 3). The server refuses everything except
`/health` and `/pair` without one.

## 3. Pair the phone

```bash
docker exec -it medra python -m medra.pair --url https://medra.example.org
```

It prints a QR and a short code. The code works once, for ten minutes. On the phone, Medra opens "Connect with your
Medra" the first time (later it is "Your Medra" on the home): scan the QR, or type the address and the code. The QR also
opens Medra straight from the phone's camera.

The server keeps a SHA-256 of each phone's token, never the token. `python -m medra.pair --list` shows the paired phones
and `--revoke <id>` lets one go; "Disconnect" on the phone does the same for itself. `MEDRA_AUTH_TOKEN` in `.env` is an
admin token that is also let in, for scripts.

## 4. Updates of the app

The server also hands out the Android app. Put a build and its version file in `deploy/data/app/`:

```
deploy/data/app/medra.apk
deploy/data/app/medra.json   {"version_code": 412, "version_name": "2026.10.19-abc1234", "notes": "..."}
```

The phone asks `GET /app/latest` when it starts and once a day, and shows "There is a new version · Update". It downloads
the APK, checks its SHA-256 and opens the system installer. Each build must be signed with the same key as the one on the
phone, or Android refuses it. `deploy/brainserver/deploy.sh` does all of this for one server; use it as an example.

### What a version brings

The version file can carry release notes, `whats_new`. With them the line says "There is a new version · See what's
new" and opens a page with the notes and the Update button; after the update, the first open shows the same page once.

```json
{
  "version_code": 412,
  "version_name": "2026.10.19-abc1234",
  "notes": "Cards for what agents do",
  "whats_new": {
    "title": "Cards for what agents do",
    "items": [
      {"icon": "notebook-pen", "text": "A note an agent writes or changes shows in the conversation, with its first line."},
      {"icon": "bell", "text": "A question while you are away is a notification."}
    ],
    "images": ["cards.png"]
  }
}
```

- `title` is the page's heading. `notes` is for older phones, which show only that line.
- `items` are a few lines (at most `app_release_notes_items`, 8), each with an `icon` from the
  [Lucide](https://lucide.dev/icons) set by its name. An unknown icon shows a sparkle.
- `images` are file names in `deploy/data/app/notes/` (`app_release_notes_dir`), served with the same token at
  `GET /app/notes/<name>`: PNG, JPEG or WebP. A name that is not there is left out.

`deploy/brainserver/deploy.sh` takes the notes from the repository, so they can be written with each release: the first
of `MEDRA_NOTES=<file>`, `deploy/notes/<version code>.json` and `deploy/notes/latest.json` that exists. The file is the
`whats_new` object above, and its pictures are in `deploy/notes/images/`. `deploy/notes/example.json` shows the shape.
Without a file the version has no page, only the line.
