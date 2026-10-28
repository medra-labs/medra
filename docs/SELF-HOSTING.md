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
(`MEDRA_PORT` changes the port). What the server keeps (notes, apps, agents, what it learned, the paired phones, the
app's latest build) lives in `deploy/data`. `curl localhost:8000/health` answers `{"ok": true}` when it is up. Set `TZ` to your time zone
(`TZ=Europe/Madrid docker compose up -d`), so the times the server writes, such as "updated at 09:10", are yours.

## 2. Give it an HTTPS address

The phone talks to the server over HTTPS. Any of these works:

- **Tailscale serve.** Private: only your own devices reach it, and the phone needs the Tailscale app on.
  `tailscale serve --bg --https=8444 http://127.0.0.1:8000` gives `https://<machine>.<tailnet>.ts.net:8444`.
- **Cloudflare Tunnel.** Public, with no open port: `cloudflared tunnel --url http://127.0.0.1:8000`, or a named tunnel
  with your own domain.
- **A reverse proxy with Let's Encrypt.** Public, on a machine with a domain: Caddy needs one line,
  `medra.example.org { reverse_proxy 127.0.0.1:8000 }`.

A public address is safe because every call needs a device token (step 3). The server refuses everything except
`/health`, `/pair` and the two addresses a connector's sign-in uses without one.

Write the address in `medra.toml` too, as `public_url = "https://<machine>.<tailnet>.ts.net:8444"`: signing in to a
connector sends the browser back to it (step 6).

## 3. Pair the phone

```bash
docker exec -it medra python -m medra.pair --url https://medra.example.org
```

It prints a QR and a short code. The code works once, for ten minutes. On the phone, Medra opens "Connect with your
Medra" the first time (later it is "Your Medra" in Settings, Connections): scan the QR, or type the address and the code. The QR also
opens Medra straight from the phone's camera.

The server keeps a SHA-256 of each phone's token, never the token. `python -m medra.pair --list` shows the paired phones
and `--revoke <id>` lets one go; "Disconnect" on the phone does the same for itself. `MEDRA_AUTH_TOKEN` in `.env` is an
admin token that is also let in, for scripts.

### A coding agent (optional)

To build apps at the computer with Claude Code, Cursor or Codex, turn on Medra's MCP server (`[mcp_server] on = true` in
`medra.toml`, or Ajustes > Avanzado on the phone) and pair the agent:

```bash
docker exec -it medra python -m medra.pair --agent "Claude Code" --url https://medra.example.org
```

It prints the agent's token, shown only this once, and the command that connects it:

```bash
claude mcp add --transport http medra https://medra.example.org/mcp --header "Authorization: Bearer <token>"
```

Other clients take the same address and `Authorization` header in their MCP config. The agent's token only opens
`/mcp`, and only for apps and widgets (`--grants apps` narrows it). `--list` shows it next to the phones and `--revoke <id>`
takes it back. More in `services/README.md`, "Building apps from a coding agent (MCP)".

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

### One release in one command

`deploy/brainserver/release.sh` is the whole release for one server, run from a checkout:

```
deploy/brainserver/release.sh --dry-run --shot ~/shots/home.png   # rehearse: local checks, the page, nothing remote
deploy/brainserver/release.sh --shot ~/shots/home.png             # release
deploy/brainserver/release.sh --full --push                       # every server test first, push the branch after
```

In order, it:

1. Refuses when `git status` shows changes. A release is made from commits only.
2. Refuses when a commit not yet on the branch's upstream (or `origin/main`) names an AI in its author, committer or
   message (`MEDRA_ATTRIBUTION_PATTERN`, by default `claude|anthropic|co-authored`, any case). It lists the lines.
3. Runs the tests: a fast set by default (`MEDRA_TESTS_FAST`, about 30 seconds), every server test with `--full`
   (`MEDRA_TESTS_FULL`, about 7 minutes). A failure stops it before anything is built.
4. Runs `deploy.sh`, which now:
   - builds the app inside `systemd-run --user --scope -q -p MemoryMax=4G -p MemorySwapMax=0` with `--max-workers=2`,
     a 2 GB heap and Kotlin compiling in process, then runs `./gradlew --stop` (`MEDRA_GRADLE_MEMORY_MAX`, `MEDRA_GRADLE_WORKERS`, `MEDRA_GRADLE`);
   - reads `tailscale serve status` before anything changes and stops, untouched, if a port of `MEDRA_KEEP_PORTS`
     (`443 8443`) is not served;
   - tags the image running now as `<image>:previous`, then copies and starts the new server;
   - checks that the blocks for those ports are the same after `tailscale serve` as before, and stops before the app
     is handed out if they are not;
   - waits for `GET /health` at the tailnet address (`MEDRA_HEALTH_TIMEOUT`, 120 seconds, asked every
     `MEDRA_HEALTH_INTERVAL`, 3). With no answer, it puts `<image>:previous` back as the running image, starts it
     without building, and stops without handing out the app;
   - copies the APK and its version file, and checks that the file on the server is the one it sent.
5. Writes a draft page of what the version brings in `docs/local/novedades/<version code>.html` (`MEDRA_REPORT_DIR`),
   from the release notes, their pictures and every `--shot` given. The folder is ignored by git. Look it over before
   sending it.
6. With `--push`, runs `git push`.

`--dry-run` (or `MEDRA_DRY_RUN=1` for `deploy.sh` alone) runs steps 1 and 2, prints the rest, and writes the page for the
version the next build would be. It runs neither Gradle nor `ssh`, `rsync` nor `curl`.
`services/tests/test_deploy_script.py` runs both scripts in a throwaway repository with those commands stubbed, through each way a release can stop.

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

Without step 2, or without ntfy on the phone, the phone keeps fetching on its own. Muting an agent, quiet hours and the daily cap are on the server (`services/README.md`, "Notifications"), so they hold with or without the push.

## 6. Connectors (optional)

A connector is an outside service that brings tools over MCP (the Model Context Protocol): your calendar, your home.
Medra starts each one on the server, lists its tools and gives them to the agents you choose, under the same permissions
as every other tool. The phone shows them in Settings, Connections, MCP servers, and on each agent's card: the state
of each, the tools it brings, which agents may use it, and an on switch.

### Adding one from the phone

In MCP servers, the + opens a list you can search. First come the services Medra knows, each with a guide
(`connector_catalog`: Google Calendar, Google Drive, Gmail, Home Assistant, GitHub, Notion and Slack by default), then
every remote server in the official [MCP Registry](https://registry.modelcontextprotocol.io). Your server keeps a copy of
the registry in `data/connectors/registry.json` and refreshes it every 6 hours (`connector_registry_refresh_hours`);
`connector_registry_url = ""` turns it off. The last row adds any remote MCP server by its address.

Picking a service shows what it needs, and the phone asks only for that:

| What the server needs | What the phone asks |
| --- | --- |
| Nothing | Nothing. |
| A sign-in where the service registers Medra by itself (Notion, Linear) | Nothing; then "Iniciar sesión". |
| Your own OAuth client (Google, Slack, GitHub's sign-in) | The client ID and secret, with a guide and the callback URL to paste. |
| A token or API key (Home Assistant, GitHub's token) | The token, sent as `Authorization: Bearer`. |
| Header values (an `X-API-Key`) | The values the registry or the service names. |
| Variables for a program on the server | The variables the catalog entry names. |

Medra works this out by asking the server itself when it starts, and from what the catalog or the registry says. What
you type is kept encrypted on the server with the sign-ins (it needs `MEDRA_CONNECTOR_KEY`, below) and never comes back
to the phone. "Guardar y comprobar" connects with it straight away, and the card shows what happened: connected, ready to
sign in, or why not, such as a key the service refused or a client ID it does not know.

What you add is kept on the server in `data/connectors/added.json`, next to the ones in `medra.toml`. A connector that
runs a program on the server (stdio) can only come from the catalog, which you write in `medra.toml`; the phone shows its
whole command and asks before it is added.

### Signing in

A remote service that wants an account answers Medra with "sign in first" (HTTP 401). The connector then shows "Hay que
iniciar sesión" with a button. The sign-in runs on the server, as the MCP authorization spec describes:

1. The phone asks the server for the service's sign-in page, and opens it in the browser over Medra.
2. You sign in there and allow Medra. The service sends the browser back to your server, to
   `<public_url>/connectors/oauth/callback`, which takes the code and gets the tokens.
3. The browser page says it is connected and sends you back to MCP servers, where the connector shows "Conectada".

What this needs on the server:

- **An HTTPS address in `public_url`** (step 2). The service sends you back there, and services only send you to HTTPS.
  With Tailscale serve the address only works from your own devices, which is enough: the browser that comes back is on
  your phone.
- **A key for the sign-ins.** Tokens are kept on the server, encrypted, in `data/connectors/sign-ins.enc`. The key comes
  from `.env`: put a long random text there once, for example `MEDRA_CONNECTOR_KEY=$(openssl rand -base64 32)`. Losing it
  or changing it means signing in again. Without it the button says what is missing.

Tokens never go to the phone, the model or the log. Medra refreshes them by itself, and "Cerrar sesión" asks the service
to forget them (when it says where) and deletes them here.

How Medra presents itself to the service, in this order:

1. **Your own OAuth client**, when you made one at the service. Google, Slack and GitHub's sign-in only work this way.
   The phone asks for it, with a guide for each service and the callback URL to copy. You can also put it in
   `medra.toml`, by the connector's name or the catalog entry's id, with the secret in `.env`:

   ```toml
   [connector_oauth_clients.google_calendar]
   client_id = "1234-abc.apps.googleusercontent.com"
   client_secret = "${GOOGLE_MCP_CLIENT_SECRET}"
   ```

   At the service, give the client your server's sign-in address, `<public_url>/connectors/oauth/callback`, as its
   redirect URI.
2. **This server's Client ID Metadata Document**, at `<public_url>/connectors/oauth/client.json`, for a service that takes
   one. The service fetches that address itself, so it only works when `public_url` can be reached from the internet
   (Tailscale Funnel, Cloudflare Tunnel, a reverse proxy). Behind Tailscale serve the service cannot fetch it: it says
   so on its own page or sends you back with an error. Tap "Iniciar sesión" again and Medra uses the next way, and keeps
   using it for that connector. `connector_client_metadata = false` skips the document altogether.
3. **Dynamic registration**, which most services that sign in on their own still offer: Medra registers itself the first
   time and keeps the registration for that service.

While it signs in, Medra follows only `https` addresses on the internet, besides the connector's own address, so a
service cannot point your server at your router or anything else at home. `connector_allow_private = true` lifts that,
for a service on your own network that signs in with an address there.

### Each tool: Siempre, Preguntar or Nunca

A connector's page lists its tools in two groups, the ones that read and the ones that change something, each with
Siempre, Preguntar or Nunca, for every agent. The starting point comes from what the server says: a tool that says it
only reads runs without asking, and the rest ask. A tool new to Medra asks the first time even if it says it only
reads, and so does one whose server changed its description; the question has a "Siempre" answer. Nunca wins over any
grant an agent has.

### In medra.toml

A connector can also be a `[[connectors]]` table in `medra.toml` (with Docker, `deploy/data/medra.toml`). A value written
as `${NAME}` is a secret: Medra reads it from the environment or from `.env` when the connector starts, and never shows it
to the model, to the phone or in a log. A connector that does not start shows as "No conecta" with the reason, and Medra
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

An `http` connector with its own `Authorization` header uses that header and never signs in. What you change on the
phone (on or off, which agents, each tool's choice) is kept in `data/connectors/choices.json`. A stdio server's own
messages go to `data/connectors/<name>.log`.

A catalog entry that runs a program looks like this; the phone shows `command` and `args` in full before adding it:

```toml
[[connector_catalog]]
id = "calendar_local"
title = "Google Calendar (on the server)"
kind = "google_calendar"
transport = "stdio"
command = "npx"
args = ["-y", "@cocal/google-calendar-mcp@2.7.0"]
about = { en = "Your agents can look at your events.", es = "Tus agentes pueden mirar tus eventos." }
```

Writing `connector_catalog` replaces the default list, so copy the entries you want to keep from
`services/src/medra/settings.py` (`default_catalog`).

### Google Calendar, Drive and Gmail

Google runs MCP servers for Calendar (`https://calendarmcp.googleapis.com/mcp/v1`), Drive
(`https://drivemcp.googleapis.com/mcp/v1`) and Gmail (`https://gmailmcp.googleapis.com/mcp/v1`)
([its guide](https://developers.google.com/workspace/guides/configure-mcp-servers)). They are in the Workspace Developer
Preview and sign in only with your own OAuth client. The phone walks you through it when you pick one:

1. Join the [Workspace Developer Preview](https://developers.google.com/workspace/preview) and pick or create a project
   in the [Google Cloud Console](https://console.cloud.google.com/).
2. Enable the service's API and its MCP API (for Calendar, `calendar-json.googleapis.com` and
   `calendarmcp.googleapis.com`).
3. In Google Auth Platform, choose External as the audience and add your own address as a test user.
4. Create a client of type **Web application**, with `<public_url>/connectors/oauth/callback` as its authorized redirect
   URI. Google takes only a public domain name there, never a bare IP; a Tailscale `ts.net` name works.
5. On the phone, type the client ID and secret and tap "Guardar y comprobar". Medra asks Google whether it knows the
   client (nothing is signed in for that), then shows "Iniciar sesión".

While the app is in Testing, Google ends the sign-in after 7 days and Medra asks for it again. This holds for both ways.

The older way for Calendar still works: [`@cocal/google-calendar-mcp`](https://github.com/nspady/google-calendar-mcp)
over stdio, with the table above, a Desktop app client and a sign-in run once on a computer with a browser
(`GOOGLE_OAUTH_CREDENTIALS=./gcp-oauth.keys.json GOOGLE_CALENDAR_MCP_TOKEN_PATH=./tokens.json npx -y
@cocal/google-calendar-mcp@2.7.0 auth`), whose two files go in `deploy/data/connectors/google/`.

### Home Assistant

Home Assistant has an official MCP server, the
[Model Context Protocol Server](https://www.home-assistant.io/integrations/mcp_server/) integration, at `/api/mcp`. In
Home Assistant, go to Settings, Devices & services, Add integration, and add **Model Context Protocol Server**. Its tools
reach only the entities exposed to voice assistants (Settings, Voice assistants, Expose), so expose only what Medra may
see and control. By default only an administrator may use `/api/mcp`.

- **From the phone, with a token.** Make a long-lived access token (your profile, Security, at the bottom), add Home
  Assistant from the +, give it the address where the Medra server reaches it (such as
  `http://192.168.1.20:8123/api/mcp`) and paste the token. The guide in the app has links that open each page.
- **From the phone, signing in.** Pick "Iniciando sesión" under "Cómo" on its card. Home Assistant takes a Client ID
  Metadata Document; if it cannot fetch your server's, tap "Iniciar sesión" once more and Medra registers instead.
- **In `medra.toml`, with a token.** Make the same token, put it in `.env` as `MEDRA_HA_TOKEN=eyJ...`, and add the
  connector:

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

### GitHub, Slack and Notion

- **GitHub** runs its MCP server at `https://api.githubcopilot.com/mcp/`
  ([github-mcp-server](https://github.com/github/github-mcp-server)). From the phone, paste a fine-grained personal access
  token, or pick "Tu cliente OAuth" and give it an OAuth app of your own, with the callback above.
- **Slack** runs its MCP server at `https://mcp.slack.com/mcp`. It signs in only with a Slack app you create for your
  workspace; the guide in the app gives the steps and the redirect URL.
- **Notion** runs its MCP server at `https://mcp.notion.com/mcp`
  ([its guide](https://developers.notion.com/docs/get-started-with-mcp)) and signs in on its own: add it from the + and
  tap "Iniciar sesión".

### Any other MCP server

A remote one is found in the + by searching the registry, or added by its address; Medra asks it what it needs. One that
runs on the server goes in `medra.toml`, as a connector or a catalog entry, with `kind = "other"`. Its secrets go in
`.env`, named with `${NAME}`, or the catalog entry names them as fields the phone asks for:

```toml
[[connector_catalog]]
id = "weather_local"
title = "Weather (on the server)"
transport = "stdio"
command = "npx"
args = ["-y", "some-weather-mcp@1.2.0"]
fields = [{ name = "api_key", env = "WEATHER_API_KEY", label = { en = "API key", es = "Clave de API" } }]
```

## 7. Optional features

Each piece of Medra beyond the basics is a row of one table (`services/src/medra/features.py`): the settings that turn
it on, the features it needs, and what it sends outside your server while it is on. With a piece off, Medra works
without it. `GET /features?lang=es` lists every row, whether it is on now, and where it sends things (a model, a place
service, an embeddings service, a connector).

On by default: each line of a note keeps its origin and validity and can be invalidated and restored, "Lo que sé de ti"
shows everything in one place, and the decision log of the gate is kept. Signals and learners stay off until the person
turns them on from the phone ("Añadir a Medra"). The rest is off until you turn it on in `deploy/data/medra.toml`:

```toml
[memory_search]
mode = "hybrid"            # notes by words and meaning; "bm25" for words only

[memory_digest]
on = true                  # sum up each finished conversation at night

[memory_proposals]
on = true                  # propose changes to the notes from those summaries; nothing is written until accepted

[router]
enabled = true             # send a phone notification to the agents it concerns (needs the notifications signal)

[gate.model]
mode = "shadow"            # fit a model of when an agent should wake; it only records, the rules still decide

[form]
on = true                  # learn how long and how visual answers should be, and how often to interrupt

[sycophancy]
on = true                  # once a month, the same questions with and without what the agents read about the person

[alarm_clock]
mode = "shadow"            # each evening, work out tomorrow's wake and record it; nothing fires

[capabilities.ocr]
on = true                  # likewise listen, speak and translate: models on the phone, offered to apps and agents
```

Every name, default and range is in `services/src/medra/settings.py`, and `services/README.md` says what each does.

- **Searching by meaning** needs the `search` extra in the image, about 100 MB more:
  `docker compose build --build-arg EXTRAS=search`, or `args: { EXTRAS: search }` under `build` in the compose file.
  The model is downloaded once, on the first search, into `deploy/data/models` (about 220 MB). It needs about 630 MB of
  RAM while loaded and is let go after 10 idle minutes (`memory_search.unload_after_seconds`). Lines are embedded on
  your server; `memory_search.embeddings = "api"` sends every line of the notes to an embeddings service instead.
  Without the extra, `hybrid` searches the notes as written.
- **Naming places.** While visits are found, a new place is named once. With `GOOGLE_PLACES_API_KEY` in `.env` it asks
  Google Places, otherwise OpenStreetMap through Overpass; `learning.places.provider = "off"` sends nothing. What goes
  out is the place's centre rounded to 30 metres, at most 10 lookups a night. A place where the person sleeps is not
  sent: Medra asks the person about it instead.
- **After a restart.** Every job that runs at a time of day (routines, the morning summary, the nightly consolidation,
  the wake model's fit, the sycophancy check, the day card, the alarm clock, the nightly copy) marks its slot before it
  starts, so a restart never runs one twice. A slot missed while the server was down runs once when it is back, if it is recent
  enough (each job has its own window, such as `learning.consolidate_catch_up_hours`), and is skipped otherwise.

## 8. Copies, export and deleting everything

**The nightly copy.** At 04:30 the server copies its data folder (`deploy/data`) into `deploy/data/backups`, as
`medra-<date>T<time>.tar.gz`, and keeps the newest seven. It is on by default and nothing leaves your server. What
rebuilds by itself stays out: the notes' search, the downloaded model, found images, the app maker's scratch and the
app's build. The server keeps running while it copies; each file goes in whole, as it was when it was read. Change it
under `[backup]` in `medra.toml`:

```toml
[backup]
on = true
at = "04:30"
keep = 7                   # how many copies stay; the oldest go first
dir = "/app/backups"       # where they go; see below
exclude = []               # more paths inside the data folder to leave out
```

A copy on the same disk does not survive that disk. To keep them on another one, mount it in the compose file and point
`backup.dir` at it:

```yaml
    volumes:
      - ./data:/app/data
      - /mnt/other-disk/medra-backups:/app/backups
```

`GET /backups` lists the copies and `POST /backups` makes one now. From the shell:
`docker exec medra python -m medra.backup make` (or `list`).

**Restoring a copy.** Stop the server, restore, start it again:

```bash
cd deploy
docker compose stop medra
docker compose run --rm --no-deps medra python -m medra.backup restore /app/data/backups/medra-2026-10-24T043000.tar.gz
docker compose start medra
```

Whatever was in the data folder goes first to `data/.before-restore/<date>/`, so restoring the wrong copy loses
nothing. The copies stay where they are. The command checks that every file of the copy is back at its size and prints
what it did. Once Medra works as you expect, delete `.before-restore`. The paired phones are in the copy, so they keep
working; the search rebuilds itself on the first search.

**Export.** `POST /export` answers with one zip of everything that is the person's: notes, what was learned, signals,
places, the learned form, conversations, summaries, apps, agents, settings and connectors. Each place has its own folder
in the zip, and `medra-export.json` lists them. The paired phones' tokens are not in it.

**Deleting everything.** `POST /forget-everything` with no body answers with what it will delete, what it keeps and a
confirmation that is valid for five minutes (`forget.confirm_seconds`). The same call with `{"confirm": "<it>"}` deletes
everything Medra knows about the person: notes and their summaries, what was learned and the places, the learned form,
the profile, conversations, apps, agents and routines, the day cards, the logs and the nightly copies
(`forget.backups`). It keeps the paired phones, the settings, the model choices and the connectors, so the phone still
works. It checks on disk that nothing is left before it answers, then the server starts again, so nothing it held in
memory is written back; with Docker's `restart: unless-stopped` it comes back by itself. It also changes the data epoch
(`forget.epoch_file`), which `GET /devices/me` gives as `data_epoch`: the phone sees it the next time it reaches the
server and deletes what it kept, its conversations included. The phone has no screens for export and deletion yet; for
now they are these two calls.
