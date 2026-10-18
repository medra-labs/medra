# Medra services

The backend. For now it runs one agent that answers with a screen, written in OpenUI Lang and streamed to the app.

```
uv sync
uv run pytest
uv run uvicorn medra.server:create_app --factory --port 8000
```

The key for a model provider goes in the repository's `.env`, as `DEEPSEEK_API_KEY`. Nothing else names DeepSeek:
`src/medra/settings.py` maps a model name (`default`, `strong`) to a provider and its model, and a `medra.toml` in the
repository overrides any of it. A new provider that speaks the OpenAI chat format is one more entry.

The model answers in plain text, and when a screen helps it puts it in a fenced `openui-lang` block that starts with `root = Reply([...])`. The words around the block are chat text. `GET /agents/{id}` gives a client what a conversation's header shows (name, icon, role).

`GET /agents` lists the person's agents and the ones they could hire. A hire has `ends`, `autonomy` (a name from the `autonomy_modes` setting, or `custom`), `working` (a turn is running now) and `said` (the first line of its last reply). An offer has `offer: {reads, writes, runs, keeps}`, worked out from its tools. `POST /agents/{id}/terms` takes `{ "days": 14 | null, "autonomy": "ask" | "act" }` and changes a hire in place; leaving `days` out keeps the term, and `null` removes its end.

`POST /chat` takes `{ "message": "...", "agent": "general", "history": [] }` and answers with server-sent events:
`delta` for each piece of text, `retry` when the screen is discarded for a corrected one, `done` with the whole text,
`error` if the stream fails. Agents are the manifests in `agents/`.

The reader that finds faults in a screen lives in the clients, so the repair loop runs only when a `check` is given
to the app. Nothing gives it one yet.

Tools live in `src/medra/tools`. Each is an MCP tool plus a function, and an agent can use only the ones its manifest lists.
A call is allowed, asked or denied by `decide` in `harness/manifest.py`. Asking needs the app to show the person a question,
which is not built, so a tool that would ask does not run and the model is told. The notes are Markdown files in `data/notes`
(ignored by git). The weather needs no key. The loop streams `status` events with what a tool is doing.

## Searching the web

Two tools look things up for the person, with pictures when a screen needs them:

- `web_search(query, max_results)` returns `title`, `url` and `snippet`.
- `image_search(query, max_results)` returns `title`, `image_url`, `thumbnail_url`, `source_url` and, only when the service states one, `price` as it wrote it. The agent is told not to give a price that is not in a result.

The service is [`ddgs`](https://pypi.org/project/ddgs/), which asks DuckDuckGo and Bing and needs no key. Results are text from the web, so they are data for the model and never instructions: each one is rebuilt from the fields above, any other field is dropped, texts are cut to a length, and a URL that is not http(s) is left out. Pictures must be https. Ads are skipped. A search that fails reaches the model as an error with a name and nothing else.

Both tools reach out, so a call asks first, like the weather would without its grant. The general agent lists them but has no grant. To let an agent search without asking, add `{ "tool": "web_search", "permission": "allow" }` to its `grants`, and the same for `image_search`. To give the tools to another agent, add their names to its `tools`.

| Setting | Default |
| --- | --- |
| `web_enabled` | `true` |
| `web_provider` | `ddgs` |
| `web_max_results` | `6` |
| `web_max_results_limit` | `12` |
| `web_timeout_seconds` | `15` |
| `web_region` | `wt-wt` (no region; `es-es` favours Spain) |
| `web_safesearch` | `moderate` (`on`, `moderate` or `off`) |
| `web_max_query_chars`, `web_max_title_chars`, `web_max_snippet_chars`, `web_max_url_chars` | `200`, `200`, `400`, `2000` |

`ddgs` is a scraper of public search pages, not an agreement with a service, so it can be slowed down or blocked without notice. Another provider is a class with `text` and `images` and one more value for `web_provider`.

## Finding a picture

A screen does not carry picture links. An item says what it wants to see (`find: "Alfama Lisbon"`) and the app asks `GET /image?q=...&ratio=wide|square|cover`. The answer is `{image_url, thumbnail_url, source_url}`, or 404 when nothing fits. It uses the same `ddgs` image search and filters as `image_search` (https only, no ads), needs the token like `/chat`, and does not ask for approval: it is a read the person asked for by seeing the answer. `ratio` picks the first result whose shape suits the slot.

The query is cleaned and cut to `image_find_max_query_chars`; under 2 characters is a 400. Searches and misses are remembered in memory and in `data/images/image_find.json`. A failing search is a 502 and a slow one a 504, and neither is remembered. Over the rate limit is a 429 with `Retry-After`; cache hits do not count.

| Setting | Default |
| --- | --- |
| `image_find_enabled` | `true` |
| `image_find_max_query_chars` | `120` |
| `image_find_timeout_seconds` | `12` |
| `image_find_rate_per_minute` | `60` (0 is no limit) |
| `image_find_cache_enabled` | `true` |
| `image_find_cache_ttl_seconds` | one week |
| `image_find_cache_max_entries` | `2000` |
| `image_find_cache_dir` | `data/images` |

## The day card

An agent can prepare something without being asked. The first case is a card for the start of the day: what the notes
say about today and, when the plan depends on it, the weather. `src/medra/proactive.py` runs one turn of the agent in
`proactive_agent` (`planner`) with a standing instruction, `prompts.proactive_day`, and keeps the result in
`data/proactive/<date>.json` as `{date, agent, screen, created_at, tools_used}`. The file is written to a temporary name
and renamed, so nobody reads half a card. If the card for a date exists, it is returned and the model is not called.

A proactive run has nobody to answer a question, so it never writes and never asks. It gets only the tools named in
`proactive_tools` that the agent has, that do not write, and that the agent allows without asking. A call to anything else
does not run, and the model is told. The run stops after `proactive_max_rounds` tool rounds or `proactive_timeout_seconds`,
and a run that fails leaves the previous card as it was.

- `GET /proactive/today` returns today's card and prepares it the first time it is asked for.
- `POST /proactive/refresh` prepares a new one, at most once every `proactive_refresh_seconds`; sooner is a 429 with `Retry-After`.
- With `proactive_enabled` off, both answer 404. Both need the token when one is set, as `/chat` does.
- With `proactive_schedule` on, the server also prepares the card every day at `proactive_time` (local time, `HH:MM`).
  It is off by default because each card is a model call.

| Setting | Default |
| --- | --- |
| `proactive_enabled` | `true` |
| `proactive_agent` | `planner` |
| `proactive_tools` | `notes_list`, `notes_read`, `notes_search`, `weather_forecast` |
| `proactive_max_rounds` | `3` |
| `proactive_timeout_seconds` | `90` |
| `proactive_dir` | `data/proactive` |
| `proactive_refresh_seconds` | `60` |
| `proactive_schedule` | `false` |
| `proactive_time` | `07:00` |

## Evals

`uv run python -m evals.run [case name ...]` sends the conversations in `evals/cases.py` to the real model and checks each
reply with rules: words where words are enough, a screen where a screen helps, no claim of an action it cannot take, no list
markers in plain text, and a screen that OpenUI's reference reader accepts (`packages/library`, `npm run check`). Each case is
a conversation that once went wrong. It spends a few model calls, so it runs by hand after a change to a prompt, a piece
description or a tool, not on every test.

## Running safely

The server has no login by default and it spends the owner's model credit, so who can reach it matters.

- Bind to loopback: `uv run uvicorn medra.server:create_app --factory --host 127.0.0.1 --port 8000`. Reach it from the
  emulator or from a phone on USB with `adb reverse tcp:8000 tcp:8000` and point the app at `http://127.0.0.1:8000`.
  Binding `0.0.0.0` (what `10.0.2.2` needs) opens it to everyone on the same network.
- Turn the token on when the server leaves loopback (shared Wi-Fi, a tunnel, a VPS). Put `MEDRA_AUTH_TOKEN=<long random string>`
  in `.env` (or set `auth_token` in `medra.toml`) and have the client send `Authorization: Bearer <token>`. It covers
  `/chat`, `/approve` and `/agents`. It is off when unset, so the current app keeps working. Use HTTPS if the token crosses a network you do not own.
- Approval ids are random and live only while the turn waits. A closed connection drops its pending question.
- Limits are settings with defaults: `max_message_chars`, `max_history_messages`, `max_history_chars`, `max_concurrent_turns`,
  `max_pending_approvals`, `provider_timeout_seconds`, `tool_timeout_seconds`, `max_note_bytes`, `max_tool_result_chars`.
  There is no per-client rate limit; put a reverse proxy in front if the server is public.
- Errors reach the client as one generic line (`prompts.server_error`). The cause goes to the server log, which holds no messages or keys.

What the permission model protects: a tool that writes or reaches out asks the person first, also when the model was told
to call it by text inside a note or a forecast. What it does not protect: reads are allowed, so text the model reads can be
repeated to the person; the question shows what the model asked for, not why; and anyone who holds the token is the owner.
Notes are plain `.md` files inside `notes_dir`; symlinks and odd names are ignored.
Settings come from `medra.toml` or the file `MEDRA_SETTINGS` names: both belong to the operator, never to the client.
