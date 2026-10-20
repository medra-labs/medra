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

## 5. Instant notifications (optional)

Agents and routines can send notifications. The phone fetches them on its own: every minute while Medra is open and
about every 15 minutes in the background, which Android may stretch while the phone sleeps. To get them at once, give
the server a push server of your own. Medra uses [UnifiedPush](https://unifiedpush.org), and
[ntfy](https://ntfy.sh) is a server and phone app for it that you can host yourself. Nothing goes through Google.

What travels through ntfy is only `{"medra":"check"}`: no title, no words. The phone then asks your Medra server for the
notification with its own token, as it does when it fetches on its own.

1. **Run ntfy** next to Medra, behind HTTPS like the server itself (step 2). With Docker:

   ```yaml
   services:
     ntfy:
       image: binwiederhier/ntfy:v2.11.0
       command: serve
       environment:
         NTFY_BASE_URL: https://ntfy.example.org
       ports: ["127.0.0.1:8090:80"]
       volumes: ["./ntfy:/var/cache/ntfy"]
       restart: unless-stopped
   ```

   If you lock ntfy down with `auth-default-access: deny-all`, let UnifiedPush addresses in:
   `ntfy access everyone 'up*' write-only`.
2. **Tell Medra about it** in `medra.toml`:

   ```toml
   notify_push_server = "https://ntfy.example.org"
   ```

   The server takes only phone addresses on that server, and posts to them only when a notification is sent.
3. **On the phone**, install the ntfy app (from F-Droid or the Play Store), open its settings and set the default server
   to `https://ntfy.example.org`. Open Medra: it finds ntfy, registers with it and gives the server its address. ntfy
   then lists Medra under its subscriptions.

Without step 2, or without ntfy on the phone, nothing changes: the phone keeps fetching on its own. Muting an agent, quiet
hours and the daily cap are on the server (`services/README.md`, "Notifications"), so they hold with or without the push.

## 6. Connectors (optional)

A connector is an outside service that brings tools over MCP (the Model Context Protocol): your calendar, your home.
Medra starts each one on the server, lists its tools and gives them to the agents you choose, under the same permissions
as every other tool. A tool counts as reading only when its server says it only reads; anything else asks you first. The
phone shows them under Medra settings, Connections, and from each agent's card: the state of each, the tools it brings,
which agents may use it, and an on switch. Nothing secret is typed on the phone.

Each connector is a `[[connectors]]` table in `medra.toml` (with Docker, `deploy/data/medra.toml`). A value written as
`${NAME}` is a secret: Medra reads it from the environment or from `.env` when the connector starts, and never shows it to
the model, to the phone or in a log. A connector that does not start shows as "Not connecting" with the reason, and Medra
tries again by itself with a growing wait; the rest of the server works as before. `connector_start_timeout_seconds`,
`connector_call_timeout_seconds`, `connector_ping_seconds`, `connector_retry_seconds` and `connector_retry_max_seconds`
tune this.

```toml
[[connectors]]
name = "calendar"            # short and lowercase: its tools are named calendar__<tool>
title = "Google Calendar"    # what you see
kind = "google_calendar"     # picks the phone's short guide: google_calendar, home_assistant or other
transport = "stdio"          # a program Medra starts (command, args, env), or "http" with url and headers
command = "npx"
args = ["-y", "@cocal/google-calendar-mcp@2.7.0"]
env = { GOOGLE_OAUTH_CREDENTIALS = "/app/data/connectors/google/gcp-oauth.keys.json", GOOGLE_CALENDAR_MCP_TOKEN_PATH = "/app/data/connectors/google/tokens.json" }
agents = ["general", "planner"]
# effects = { "list-events" = "read" }   # trust one tool as reading, or make one stricter
```

What you change on the phone (on or off, which agents) is kept in `data/connectors/choices.json`, over these defaults. A
stdio server's own messages go to `data/connectors/<name>.log`.

### Google Calendar

The server is [`@cocal/google-calendar-mcp`](https://github.com/nspady/google-calendar-mcp) (2.7.0, September 2026),
started with `npx`, which the Docker image includes. It uses your own Google OAuth client, so nothing goes through anyone
else's service.

1. **Make an OAuth client.** In the [Google Cloud Console](https://console.cloud.google.com/), create or pick a project and
   enable the Google Calendar API. Set up the consent screen ("External", your app's name and email) and add your own
   address as a test user under Audience. Create an OAuth client ID of type **Desktop app** and download its JSON.
2. **Sign in once, on a computer with a browser.** The sign-in opens a page on `localhost`, so it runs on your own
   computer, not on the server:

   ```bash
   GOOGLE_OAUTH_CREDENTIALS=./gcp-oauth.keys.json GOOGLE_CALENDAR_MCP_TOKEN_PATH=./tokens.json \
     npx -y @cocal/google-calendar-mcp@2.7.0 auth
   ```

   Choose your account and allow the calendar. It writes `tokens.json`.
3. **Put both files on the server**, in `deploy/data/connectors/google/` (the container sees it as
   `/app/data/connectors/google/`), add the `[[connectors]]` table above and restart Medra (`docker compose restart medra`).
   The first start downloads the package and can take longer than the start timeout; Medra then tries again by itself.

While the app stays in "Testing" on the consent screen, Google makes its sign-ins last 7 days, so step 2 is done again
each week. Publishing it to production (unverified, for your own use) makes them last.

### Home Assistant

Home Assistant has an official MCP server, the
[Model Context Protocol Server](https://www.home-assistant.io/integrations/mcp_server/) integration, at `/api/mcp`.

1. In Home Assistant, go to Settings, Devices & services, Add integration, and add **Model Context Protocol Server**. Its
   tools reach only the entities exposed to voice assistants (Settings, Voice assistants, Expose), so expose only what
   Medra may see and control.
2. Make a **long-lived access token**: your profile, Security, Long-lived access tokens, Create token. By default only an
   administrator's token may use `/api/mcp`. Copy it once.
3. Put the token in Medra's `.env` (with Docker, `deploy/.env`), never in `medra.toml` or on the phone:

   ```bash
   MEDRA_HA_TOKEN=eyJ...
   ```

4. Add the connector and restart Medra:

   ```toml
   [[connectors]]
   name = "home"
   title = "Home Assistant"
   kind = "home_assistant"
   transport = "http"
   url = "http://192.168.1.20:8123/api/mcp"   # where the Medra server reaches Home Assistant
   headers = { Authorization = "Bearer ${MEDRA_HA_TOKEN}" }
   agents = ["general"]
   ```

Turning on a light or running a script asks you first, since those tools change something. A tool that only reads the
house asks too, unless Home Assistant marks it as read-only or you add it to `effects`.

### Any other MCP server

Any server that speaks MCP over stdio or Streamable HTTP is added the same way, with `kind = "other"`. Its secrets go in
`.env`, named with `${NAME}`.
