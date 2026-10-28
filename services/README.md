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

`GET /agents` lists the person's agents and the ones they could hire. A hire has `ends`, `autonomy` (a name from the `autonomy_modes` setting, or `custom`), `working` (a turn is running now) and `said` (the first line of its last reply). An offer has `offer: {reads, writes, runs, keeps}`, worked out from its tools. `access` is the agent's level in the person's apps, `{levels: {app: "none" | "read" | "change"}, others}` (`others` for every app not listed); `POST /agents/{id}/apps {app, level}` sets one (a null `level` takes it away, so the app follows `others`), `{others}` sets the level for every other app, and each answers with the levels as the server reads them back; `POST /agents/hire` takes the `apps` given as it is hired, as `{app: level}` or a list of ids, and `others`. `skills` and `connections` come in the same shape, `{levels: {name: "on" | "off"}, others}`; `POST /agents/{id}/connections {name, on}` or `{others}` changes the connections the way `/skills` does (`agent_other_connections` until set), and a connector's own `agents` list stays the agents that have it. `POST /agents/{id}/terms` takes `{ "days": 14 | null, "autonomy": "ask" | "act" }` and changes a hire in place; leaving `days` out keeps the term, and `null` removes its end.

`POST /chat` takes `{ "message": "...", "agent": "general", "history": [] }` and answers with server-sent events:
`delta` for each piece of text, `retry` when the text so far is discarded (only when there was some; its text is JSON with
the `cause`: `tool` when a tool call followed it, `faults` with the reader's `faults` when the model corrects the screen,
`provider` with the `error` when a stream broke and the step is made again, `steer` when the person wrote while it was
written), `done` with the whole text, `error` if the stream fails. A client keeps what it showed until the new text
replaces it. A fault with one obvious fix is fixed in the text without a retry (`screen_mend`, `medra/mend.py`), so
`done` may differ from the deltas; with `repair_patch` the model writes only the faulty statements, which are merged
into the screen, and the whole answer comes as one `delta` after the retry. A screen being corrected, a rewrite after the
person wrote, and a call to the model made again after a passing failure (`model_retries` per kind of failure,
`model_retry_wait_seconds`, decided in `providers/fallback.py`) also send a `status` with a quiet line
(`prompts.repair_status`, `prompts.steer_status`, `prompts.retry_status`). Agents are the manifests in `agents/`. The phone uses it only for an edit (a person acting
on a screen); a message is a run.

**Runs.** A turn runs on the server, whether or not anyone is watching (docs/DECISIONS.md). `POST /runs` takes
`{ "message": "...", "agent": "general", "conversation": "<id>" | null, "locale": "es-ES" }`, stores the message and starts
the turn, and answers `{conversation, run, after, app}`. `app` (an app's id) opens the conversation from inside that app:
the agent is told about the app on every turn of it (`src/medra/apps/context.py`), the conversation is marked with it
(`app` in `GET /conversations`) and the app remembers it (`conversation` in `GET /apps/{id}`), so later turns keep the
app in context even without naming it again. A new conversation gets its id from the server. A conversation the
server does not have yet may bring `history` once, to seed it. While a run goes on in a conversation another is refused
with 409. `GET /conversations/{id}/events?after=N` gives the conversation's log after event `N` as server-sent events,
`{seq, type, text, run}`, and then each new one while the run goes on (`follow=false` stops at what is there). The types
are those of `/chat` plus `message` (what the person said, which starts a turn), `answered` (`{id, allow}` after an
`ask`), `stopped`, and `ping` every `run_ping_seconds` while nothing happens. A client keeps the last `seq` it saw and
reads after it when it comes back, so nothing is missed or shown twice. A question waits for an answer up to
`run_approval_seconds`. `POST /conversations/{id}/stop` stops the run; closing the connection does not. The logs are in
`conversations_dir`, one folder per conversation with `events.jsonl`. `POST /conversations/{id}/events` takes
`{type, data}` and adds what the person did on the phone: `offer_made` and `offer_declined`, `chose` (`{turn, group,
label}`: what they tapped in the screen of turn `turn`, counted from 0) and `edited` (`{turn, text}`: that screen as the
model changed it). From an `edited` on, the model is given the changed screen as that turn's answer.

**Pages.** A piece that carries `@Open(title, what, context?)` opens a page about that one thing over the conversation
(`medra/pages.py`). `POST /conversations/{id}/pages` takes `{turn, parent?, title, what, context?, agent, locale}`: `turn` is
the answer it was tapped in, counted from 0 as `chose` counts, and `parent` the page it was tapped in, if any. It streams
`page` (`{id, title, cached}`), then the turn's own `delta`, `retry` and `status`, and `done` with the whole text, or `error`.
The page is written by the `page` role (`page_model`) from what the person asked, the screen it was tapped in and up to
`page_context_depth` screens before it, with only the tools that read (`page_tool_rounds` rounds) and no question to the
person. It is kept in `pages/<id>.json` beside the log, not as a message, and its id is a hash of (turn, parent, title,
what, context), so the same tap gets the kept page at once. A page opened from an answer adds one `opened` event to the log
(`{turn, page, title}`), the line that opens it again. `GET /conversations/{id}/pages` lists them and `GET
/conversations/{id}/pages/{page}` streams one as kept or as it is being written. `page_prefetch` (0) writes that many of
the pages a finished page can open ahead of the tap; `page_max_chars` stops a page that grows too long.

**Attachments.** A file the person attaches is kept in its conversation's folder (`attachments/<id>/`) and read once
when it arrives (`src/medra/attachments`). `POST /conversations/{id}/attachments` takes a multipart `file`, an optional
form field `incognito` (true starts a new conversation in incognito with the file) and `?lang=`. `POST /attachments`
does the same for a new conversation and names it. Both answer `{id, name, type, media, size, unit, units, readable,
note, conversation, seq}`, and the log gets an `attachment` event with the same fields. `note` is what the person reads
when the file could not be read whole (a scanned PDF, a damaged file, a text cut at `max_text_chars`), in `lang`.
`GET /conversations/{id}/attachments` lists them, and `DELETE /conversations/{id}/attachments/{attachment}` takes one out
and logs `attachment_removed` (`{id}`). A kind that is not in `attachments.types` is a 415, a file over
`attachments.max_mb` a 413 and one past `attachments.max_per_conversation` a 409, each with its reason in `lang`. The
kinds are pdf (by page), docx and txt/md/csv (in parts of `part_chars`), pptx (by slide) and xlsx (by sheet). No route
gives a file or its text back: the text goes only to the model. Every agent working in the conversation, including the
app planner and the builder, goes through `with_attachments`, which lists the files in its instructions. A file of up
to `inline_chars` is given whole, as long as all of them fit in `inline_total_chars`. A longer one is read with
`attachment_read` (`file`, and `page`/`to_page`, `start` or `search`), which gives back at most `read_chars`. The files
go with their conversation's folder, so an incognito conversation deletes them when it closes.

**Titles.** A conversation names itself, as Claude Code's sessions do (`medra/harness/titles.py`). Once its first message is
stored, the titler (`agents/sub/titler.json`, on `title_model`) sums it up in at most `title_max_words` words, in the
background: the turn never waits for it. When the model fails or takes longer than `title_timeout_seconds`, the title is
the first words of the message. An app made in the conversation (an `app` event that is not a change, or an `offer_made`)
or a plan approved (a `plan_approved` event with `{subject}`) gives a generated title a better one, its name or subject,
once (`title_replace_on`). The title is written into the log as a `title` event, `{title, by}`, where `by` is `model`,
`fallback`, `app`, `plan` or `person`, and a client following the log keeps reading until the titler is done, so the title
arrives on the same stream. `GET /conversations` lists the conversations, the latest first, as `{id, title, by,
updated}`; `GET /conversations/{id}` gives one, with `last` (its last `seq`) and `running`. `POST
/conversations/{id}/title` takes `{title}`: the person's name, which nothing generated replaces. `title_enabled = false`
turns the titler off, and the lists then show the first words. Conversations kept from before titles existed (no `title.json`) are named once
when the server starts, in the background, the same way, and then by the app made or the plan approved in them; their
place in the list stays (`title_backfill`).

The `app` event says an app was made (`app_make`), changed (`app_update`, or a param through `app_data`) or had an entry
logged or undone (`app_data`) in the turn, as soon as it was: `{"type": "app", "text": "<JSON>"}` with the app's row of
`GET /apps` and `action` (`made`, `changed` or `logged`). The phone shows it as a card that opens the app. The `card`
event is anything else a tool did: a note written (`kind: note`, its `name`, first `line` and whether it was `made`), a
reminder set (`kind: reminder`, the `app`, `on`, `times` and `days`) and a web search (`kind: search`, the `query` and its
`sources`). A turn that went on with another model than its role's own shows `kind: model` with `from`, `to`,
`reason` (a failure kind of `providers/fallback.py`) and `role`; it is the loop's, not a tool's. A tool says what it did as `facts` read back from what it changed, and `card_of` in `harness/cards.py` is the
one place that turns them into a card; `test_cards.py` runs every tool that changes something through it.

The reader that finds faults in a screen lives in the clients, so the repair loop runs only when a `check` is given
to the app. Nothing gives it one yet.

Tools live in `src/medra/tools`. Each is an MCP tool plus a function, and an agent can use only the ones its manifest lists.
A call is allowed, asked or denied by `decide` in `harness/manifest.py`. Asking needs the app to show the person a question,
which is not built, so a tool that would ask does not run and the model is told. The notes are Markdown files in `data/notes`
(ignored by git). The weather needs no key. The loop streams `status` events with what a tool is doing: the tool's title,
which `define` takes by language (`{"en": "Looking at your notes", "es": "Mirando tus notas"}`, English always there). The
title is chosen by the conversation's language, which is `language` when it is a code and otherwise the phone's locale, and a
language a tool has no title in gets the English one. `test_tool_titles.py` fails when a tool has no Spanish title.

**Before the first words** (`stream_steps`, on). A model that thinks first sends a `status` with `prompts.thinking_status`
("Pensando") once per step. As soon as the model starts writing a tool call that will not ask, the `status` is that
tool's line, and it is not said again when the call runs. Each call that runs is also a `step` event, just before its
`status`: `{id, tool, title, line}`, where `line` is what this call does in the person's words, from the same
`tool_questions` as its question ("Leer tu nota Compra", "Buscar «vuelos» en tus notas"). Steps are kept in the log like
any event, so a conversation opened again can show them.

**Question cards.** A call that asks first is put to the person as an `ask` event `{id, title, detail, always?}`, worded in
one place, `question_for` in `harness/loop.py`: each tool's `describe` says what its call would do as a `Said` (the key of
its words, the fields that fill them, a few plain lines of detail), the words come from `tool_questions` by language, and
the title is `ask_title`: "Medra quiere apuntar 250 ml en Agua", "Planner quiere usar Google Calendar: create event". The
call's raw arguments are never shown; `tests/test_questions.py` runs every tool an agent can be asked about and fails on
JSON marks or an argument's name in a card. `always` is there when the answer can be kept for what the call reaches
("Siempre en Agua", see "Agents and an app"); `POST /approve {id, allow: true, always: true}` keeps it, and the `answered`
event says `always: true`. `never` is there when a no can be kept too: a phone action whose agent has no choice for it yet
asks with `always: "Siempre"` and `never: "Nunca"` (`phone_actions.first_choice`), and the phone shows them with its own
"Solo esta vez". `POST /approve {id, allow: false, never: true}` keeps the no, and `answered` says `never: true`. Either
choice is kept for that tool and that agent in `agents_dir/apps/<agent>.json` (`tools`), next to its levels in apps, and
read before the agent's own grants. A phone action's question also carries `runs: "phone"` and `tool`.

| Endpoint | What it does |
| --- | --- |
| `GET /agents/{id}/tools` | `{id, tools}`: each phone action the agent has, with `tool`, `title`, `titles`, `permission` (`allow`, `ask` or `deny`, as a call gets it now) and `chosen` (the person's own choice, not the agent's grants or autonomy). |
| `POST /agents/{id}/tools` | `{tool, permission}`: `allow` (Siempre), `ask` (Preguntar), `deny` (Nunca), or `null` to give it back. Answers as `GET`, read back; 409 for a tool the agent does not have. |

Skills live in `services/skills`: a folder each, with a `SKILL.md` whose front matter gives its `name` and a one-line
`description`, and more files under `references/`. An agent that lists a skill in its manifest (`skills`) and has the
`skill_read` tool sees that one line in its system prompt and reads the rest with `skill_read` when the task needs it
(`harness/skills.py`, `tools/skills.py`). `app-maker` is the guide to making apps and widgets.

A call's arguments are repaired before the tool runs (`providers/arguments.py`): a code fence, a trailing comma, single
quotes, Python's `True` and `None`, bare keys and JSON cut off at the end become plain JSON. Every provider and the path
that reads a call written as text (`providers/leaked_calls.py`) build their calls with `tool_call`, so the same repair
applies to all. Arguments that cannot be read without guessing mark the call `broken`: the tool does not run and the
model is told why (`prompts.tool_broken_arguments`), so it can call again.

## Memory

What Medra knows about the person is the notes (`notes_dir`), as plain Markdown, and the notes are the source.
`medra/memory/book.py` keeps beside each one, in `memory_dir` (unset: `<notes_dir>/.memory`), its group, the agents that
read or wrote it with the time, and a log of each change to a line. Every notes tool goes through it, and so do these
endpoints:

With `memory_provenance` on, each line also keeps where it came from (`person`, `agent`, `conversation` with its id,
`signal`, `proposal`, `outside`) and since when it holds: a note read with `GET /memory/notes/{name}` has `origins`
beside `lines`. With `memory_invalidate` on, a line that no longer holds leaves the `.md` and goes to the note's
`history` (at most `memory_history_max`), agents get `notes_invalidate`, and forgotten facts and replaced preferences
are kept the same way. An older memory folder is copied to `before-v2/` and brought up to this once, at start.

| Endpoint | What it does |
| --- | --- |
| `GET /memory?agent=&lang=` | The notes by group, in the order of `memory_groups`, newest change first; `agent` narrows to the notes it used |
| `GET /memory/notes/{name}` | The note's lines, group, last change (`person`, `agent`, `outside`), who used it, and its log newest first |
| `GET /memory/notes/{name}/log` | Only the log |
| `POST /memory/notes/{name}/lines` | `{"op": "edit"\|"delete"\|"invalidate"\|"add"\|"restore", "at", "text", "was", "reason"}`; a stale `was` is a 409 with the note as it is. `invalidate` takes the line out and keeps it in the note's `history`; with `memory_invalidate` on, `delete` does the same. `restore` brings back the history line `text` with its origin |
| `POST /memory/notes` | A note the person starts: `{"name", "group", "text"}` |
| `POST /memory/notes/{name}/group` | Moves it to another group |
| `POST /memory/notes/{name}/rename` | `{"name"}`: renames it, with its lines, group, readers and log (which says `rename`, `was` the old name). Answers the note under its new name. 409 when the name is taken or an app keeps its data in the note, 400 for a name that is not one. |
| `DELETE /memory/notes/{name}` | Deletes it, keeping a copy in the memory folder's `deleted/`: `{"deleted", "still_there"}`. 409 for a note an app keeps its data in. |

The person's edit wins: a line they changed or deleted is not written back by an agent (`notes_add` leaves it out and tells
the model, `prompts.note_kept_out`). An app's own note is left out of the listing unless `memory_show_app_notes`.
`notes_add` takes an optional `group` and its card carries `added` and `at`, so the phone opens the note at that line.
Settings: `memory_dir`, `memory_groups`, `memory_default_group`, `memory_log_max`, `memory_show_app_notes`, `prompts.memory`.

### One view of what Medra knows

`memory/view.py` puts the learned facts, the preferences, the note lines and what is proposed in one place, for "Lo que
sé de ti". Each item has one shape, `{kind, id, text, origin, valid_from, valid_until, state, actions, context}`, made by
`MemoryView.item_of`. `origin` is `{kind, id, agent}`; `state` is `holds`, `learned` (a preference only learned),
`invalidated` (in a history) or `proposed`. What each item offers comes from one table, `OFFERS`, by kind and state. A
note line's id is `<note>:<hash of its plain text>`; the note of facts is shown as facts, not as lines.

| Endpoint | What it does |
| --- | --- |
| `GET /memory/about?lang=&section=&group=&offset=` | The sections in `memory_view.sections` order, each `{id, kind, title, items, total, more}`, at most `memory_view.max_items` items from `offset`. What holds comes first, then what stopped holding. `group` narrows the notes. |
| `POST /memory/about/{kind}/{id}/{action}` | `correct` (`{"text"}` or `{"value"}`), `invalidate` (`{"reason"}`), `restore`, `forget`, `not_place`, `accept` or `dismiss`, routed to the memory book, the fact book, the profile or the learned form. Answers `{"item"}` as read back. 405 for a pair the kind never takes, 409 for an action the item does not offer in its state. |
| `POST /memory/proposals/{id}/accept\|reject` | The person's answer to a change proposed for a note (kind `note_proposal` in the `proposals` section). `accept` takes `{"text"}`, their own words for the new line. Answers `{"proposal", "item"}`: the proposal as decided and, after an accept, the note's line as the view reads it back. 404 for no such proposal, 409 for one already decided or a line that changed. |

Notes take correct, invalidate and restore; facts take correct, forget and restore (restore is refused while the fact's
whole kind is forgotten); preferences take correct, forget and restore (the last replaced value). Proposals are listed and
decided where they are made. Places (kind `place`, section `places`) are the person's places from their visits, each group
of a place one item: `holds` when the person named it, `learned` when Medra did, `proposed` while it waits for a name (asked
about, or not looked up yet; `text` is empty then). Their context has the status, the kind, the candidates' names and how
many visits, never coordinates. Every place offers `correct` (`{"value": <ref of one of its choices>}` or `{"text": <a
name>}`), `not_place` and `forget`; the answer is kept by `learning/naming.py` (`answer_place`) as the person's, written
at once and read back. `choices` are the best options with their refs (a home question offers home, named by
`learning.places.home_name`), and `asking` says whether Medra brings the question now (`learning.places.ask`:
`as_it_comes`, the default, `weekly` on `review_weekday`, or `never`). A forgotten place leaves the view.

Dimensions (kind `dimension`, section `dimensions`, only while `form.on`) are the learned form's, one item each, a slider
on the phone. Their context says where the value stands now (`value`, 0 to 1, and `source`: `person`, `profile` when the
profile preference that says the same thing was set later, `learned`, or none), `person`, `learned`, `confidence`, the
words of each end (`low`, `high`), `why` (one line per kind of signal that moved it, `form.reasons`: "Pediste más corto 37
veces"), `contexts` (each key with enough evidence: `where` in words, `value` in use, `learned`, `confidence`, `signals`),
`profile` and `proposal`. The state is `holds` with the person's value, `proposed` while learning proposes a large change
(`form.propose_from`, 0.25: a move from the value in use, or from the prior the first time, larger than that waits for the
person), `learned` with a value applied, and `unknown` with none. `correct` takes `{"value": 0 to 1}` (a number or its
text) and makes it the person's, which wins over anything learned (`form.form_source`); `forget` lets learning count
again; `accept` and `dismiss` decide the proposal shown (or `{"value": <proposal id>}`). A dismissed proposal is not made
again while learning stays near it. Settings: `memory_view.on`, `memory_view.sections`,
`memory_view.titles`, `memory_view.max_items`, `memory_view.reasons` (how the reasons Medra records by itself are said in the person's language). Off, both endpoints are a 404.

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
| `web_region` | `us-en` (country-language; `es-es` favours Spain; `wt-wt` is refused: ddgs turns it into hosts that do not exist) |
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

## Routines

A routine wakes an agent with nobody talking to it (docs/DECISIONS.md, "An agent can be woken in several ways"). It
belongs to one agent, general or hired, and has a `name`, its own `prompt` (it runs without a conversation's context), and
a `schedule`, `events` or both. The code is in `src/medra/wake`.

- **Schedules.** `{"kind": "day", "at": "08:00"}`, `{"kind": "weekdays", "at": "07:30"}`,
  `{"kind": "hours", "every": 2, "start": "08:00", "end": "20:00"}` or `{"kind": "cron", "cron": "*/15 9-17 * * 1-5"}`.
  Every form becomes a cron expression (`cron_of`), read with [cronsim](https://github.com/cuu508/cronsim) in
  `wake_timezone` (the server's own when unset). `GET /routines/schedules` lists every kind in order,
  `{schedules: [{kind, fields, advanced}]}`, and each routine row says `advanced` for its own kind: the phone shows an
  advanced kind only under Avanzado, or for a routine that already uses it. `wake_advanced_schedules` (`["cron"]`) says
  which.
- **Events.** `note_written` (`notes_add` wrote a note; narrowed by `note`), `app_entry` (an entry was added in an app;
  `app`), `conversation_ended` (a turn the person started ended; `agent`), `live_app_refreshed` (`app`) and
  `visit_ended` (the person left a place; `place`, `name`, `category`, see "Visits as a signal"). A rule is
  `{"kind": "app_entry", "match": {"app": "agua"}}`, or any event of its kind without `match`. `route` is the one function
  every event goes through. What a routine's own run causes wakes no routine, so nothing wakes in a loop, and a burst of
  events wakes a routine once per `wake_event_cooldown_seconds`.
- **The run.** A wake is a run like `POST /runs`, in the routine's own conversation (`w_<agent>_<id>`), with the agent's
  autonomy and permissions. The message is the prompt plus why it woke (`prompts.wake`). A question waits for the person
  as any run's does, in the conversation's log, and is answered with `POST /approve`.
- **The scheduler.** One task started with the app looks every `wake_tick_seconds`. It writes the slot a routine runs for
  before starting it, so a restart never runs a slot twice; slots missed while the server was down run once, for the
  latest of them, if it is at most `wake_catch_up_hours` old, and are logged as `missed` otherwise. A slot in
  `wake_quiet_hours` waits and runs once when they end; an event in them wakes nobody. One agent is woken at most
  `wake_max_per_day` times a day (`wake_max_per_day_by_agent` for one agent); waking by hand is not counted.
- **The log.** Every wake, skipped ones included, is a line in `wake_dir/log.jsonl`: `{id, agent, routine, name, trigger,
  at, conversation, run, outcome, reason, summary, did}`. `trigger` is `{"kind": "time", "slot", "missed"}`,
  `{"kind": "event", "event", "detail"}` or `{"kind": "manual"}`. `outcome` is `running`, `waiting` (with `question`),
  `done`, `error`, `stopped`, `interrupted` (the server stopped mid-run) or `skipped` with a `reason`: `quiet`, `cap`,
  `agent_paused`, `still_running`, `busy`, `missed` or `off`. `decision` is the gate's decision behind it ("The gate").

| Endpoint | What it does |
| --- | --- |
| `GET /agents/{id}/routines?lang=` | The agent's routines, each with `cron`, `next` (its next slot after quiet hours) and `last` (its last wake); one with steps also with `plan` (its plan card, `wake/plan.py`) and `last_run`. |
| `POST /agents/{id}/routines` | Makes one. A mistake is a 400 that names the field. |
| `POST /agents/{id}/routines/{rid}` | Changes the fields given; `{"paused": true}` pauses it, `{"proposed": false, "paused": false}` activates one an agent proposed (`routine_propose`). A new schedule counts from now. Answers the routine as it is kept. |
| `DELETE /agents/{id}/routines/{rid}` | Deletes it. Its conversation and its log lines stay. Letting an agent go deletes its routines. |
| `POST /agents/{id}/routines/{rid}/wake` | Wakes it now, by hand, past quiet hours and the cap. |
| `POST /routines/{id}/{rid}/try` | "Probar ahora": wakes it by hand through the gate (a paused or proposed one too) and waits up to `steps.try_wait_seconds` for its steps; answers `{wake, run}`. |
| `GET /routines/{id}/{rid}/runs` | The runs of its fixed steps, newest first, one record per step. |
| `GET /routines/ideas` | "Ideas de rutinas" (`wake/templates.py`, `ideas`): every template in `routines.templates.dir` with its typed slots (`device`, `place`, `app`, `contact`, `calendar`, `wifi`, `bluetooth`, `time`, `minutes`, `text`), what it needs and what is missing; `state` is `works`, `one_away` (with `unlocks`: where to turn it on and which ideas that unlocks) or `more`. The Despertador is listed by its `idea`, with `opens`. |
| `POST /routines/from-template` | `{template, values, name?, agent?}`: each value checked by its slot's type on the server (a device against Home Assistant's entities, a place against "Lugares" when known), then kept as a paused draft with `template: {id, version, values}`. |
| `POST /agents/{id}/routines/{rid}/template` | Takes the newer version of its template (the card's `template_newer`), filled again with the values it kept. Never done by itself. |
| `GET /routines/repeats` | What the repeat detector found each night (`wake/repeats.py`), newest first, with its outcome: `would_propose` (in shadow, `routines.repeat.shadow`), `proposed`, `later`, `offered_before`, `no_template` or `refused`. |
| `GET /routines/watch` | What the phone watches for the active routines (`wake/watch.py`, `watched`): `places` (id, name, centre, `routines.place.radius_m`), `wifi`, `bluetooth`, `states` (`charging`, `unlock`), `apps` whose notifications go at once, `text` (whether a notification's title and text may be sent, `router.share_text`), `unknown_places`, `left_out` (over a `routines.watch` limit) and `version`. |
| `POST /routines/fired` | One change the phone heard, sent at once: `{id, kind, at, edge?, place? \| state? \| wifi? \| bluetooth? \| app, label?, title?, text?}`. Checked against what was asked, dropped when its `id` was heard before or it is older than the routine's catch-up window (`routines.watch.max_age_minutes` without one), and each routine whose trigger fits woken through the waker as the event `place.arrive`, `place.leave`, `phone.start`, `phone.end` or `phone_notification`. A held trigger starts on its state's beginning and ends on its end. Answers `{taken, woke, ended, late}` or `{taken: false, why}`. |
| `POST /routines/grants` | `{"granted": [...]}`: the Android permissions the phone has (`background_location`, `nearby_devices`, `notification_access`, `dnd_access`, `exact_alarms`, `full_screen`, `post_notifications`, and `battery_exempt` when Medra is exempt from battery optimisation); `admit` reads the last report. |
| `GET /routines/phone-steps` | The routines' phone steps waiting for the phone (`wake/phone_steps.py`): `{steps: [{id, action, args, run, routine, at}]}`. An action of `PHONE_STEPS` (`dnd`, `ringer`, `volume`, `notice`, `ring`, `speak`) or `restore`, a setting put back when a held trigger ends (`{setting, to, unless}`). The server pushes "check now" when one is added. |
| `POST /routines/phone-steps/{id}` | The phone's answer after doing a step and reading it back: `{done: true, read}` or `{done: false, why}`. `read` has `value` (and `before`, `max` for a setting), `posted`, `ringing`, `spoken`, or `left` for a setting the person changed by hand. A `done` whose reading is not what was asked counts as not done. |
| `POST /routines/phone-steps/{id}/done` | The person tapped «Hecho» on a routine's notice: kept beside its run, and listed as `taps` in the run. |
| `GET /routines/phone-plan` | The routines that run on the phone by themselves (`wake/phone_plan.py`): each routine whose triggers, checks and steps are all on the phone or a time, with its copy and `version`, its `slots` for `routines.phone_plan.days` days (`{at, slot, trigger, once, missed, detail, by}`, `at` in epoch seconds), and `days`, the `day` fact of each day ahead (null when it cannot be said). Reading it hands those routines to the phone: the server runs none of them on a slot or a change heard until a later plan leaves one out. The server pushes "check now" when the plan changes. |
| `POST /routines/phone-runs` | A run the phone did by itself: `{id, routine, version, at, ended, trigger, outcome, reason, steps: [{line, status, error}], guards, unknown, read}`. Written to the wake log with `where: "phone"`, once per `id`; a fact it could not read is told once, as on the server, and a `once` slot ends the routine. |
| `GET /wakes?agent=&routine=&ran=&hours=&limit=&lang=` | The log, newest first. `ran=true` leaves out the skipped ones. Each row has `why` in `lang` ("The gate"). |
| `GET /wakes/away` | The runs of the last `wake_away_hours` (at most `wake_away_max`), with the agent's name and icon. Kept for older phones; the home reads `GET /away`. |
| `POST /router/corrections` | `{"wake", "to"?}` on a wake a routed notification caused: "not for this agent", or "it was for `to`". Keeps the text as an example of each and learns `to` keywords from its proper names (`wake/corrections.py`), routes it again without the model and answers `fixed`. A routed row of `GET /wakes` carries `correct`: the other agents and the correction made. |
| `GET /router/agents/{id}` | The examples and keywords corrections left for an agent (keywords with their weight now) and the ones in `router.agents` (`set`). |
| `DELETE /router/agents/{id}/examples/{eid}`, `.../keywords/{word}` | Deletes one; answers the agent's list as it is after. |

The day card stays a mechanism of its own (see docs/DECISIONS.md for why); the morning summary, below, makes it on a schedule.

## The gate

Every decision on whether an agent wakes, or a notice goes out, is made in one place: `Gate.decide` in
`src/medra/wake/gate.py` (docs/DECISIONS.md, "The gate"). Each decision is written to a log with what was known at that
moment, and what came of it is added later, so a model can learn from it. This step only logs: the gate has one layer,
the rules that were already there, and decides exactly what was decided before.

- **Kinds.** `routine_time` (a routine's slot), `routine_event` (an event on the server reached a routine that listens),
  `routine_manual` (woken by hand), `morning` (the morning summary), `learning` (the nightly consolidation), `digest`
  (one conversation summed up at night: off and the night's cap hold it), `proposal` (changes to the notes proposed from
  one summary: off and the night's cap hold it) and `notice`
  (any notification: the `notify` tool, the morning summary's, and the one for a phone action that waits). `RULES` has
  each kind's rules in their old order, each with what happens when it holds: `go`, `skip` (the wake or notice log says
  why), `hold` (a slot in quiet hours stays due) or `drop` (only the decision log says it: an event inside its cooldown or
  while waking is off, a morning slot too old). `test_gate.py` checks every kind against a copy of the code from before
  the gate, over every combination of the facts the rules read.
- **Not decided.** Something nobody turned on is not a candidate and is not logged: a routine with no slot due, the morning
  summary while it is off or before its time, learning while no learner runs.
- **The log.** `gate.dir/decisions-<day>.jsonl` (`data/gate`), append-only, one file per day, kept `gate.keep_days` (400).
  `gate.log` off stops writing it and changes nothing else. A slot held by quiet hours, or a burst of events in a
  cooldown, is one line, not one per look. Each row:

  ```json
  {"id": "g20261023-1a2b3c4d5e", "v": 1, "at": "2026-10-23T08:00:20+02:00", "kind": "routine_time",
   "agent": "general", "subject": "<routine id | morning | learning | notice>",
   "because": "schedule | event | signal | hand | agent | question", "layer": "rules",
   "rule": "allowed | by_hand | off | no_agent | not_granted | muted | quiet | cooldown | missed | agent_paused | cap | still_running",
   "decision": "go | skip | hold | drop",
   "facts": {"quiet_hours": "23:00-07:00", "cap": 12, "count_today": 3},
   "context": {"routine": "...", "wake": "k...", "conversation": "...", "slot": "...", "event": "app_entry", "detail": {}, "run": "...", "importance": "normal", "from": "notify"},
   "features": {...}}
  ```

  The wake log's row (`decision`) and the notice log's row (`decision`) point to it. `signal` is in the schema for wakes
  from the phone's signals, which do not exist yet.
- **Features, version 1.** A fixed schema, not a setting; a change to it is a new `v`. Missing is `null`.

  | Feature | What it is |
  | --- | --- |
  | `hour`, `weekday` | Local hour (0-23) and weekday (0 is Monday) of the decision. |
  | `minutes_since_wake` | Minutes since this agent's last wake that ran (any trigger). |
  | `wakes_today` | This agent's wakes today by schedule or event, the count its cap uses. |
  | `minutes_since_notice`, `notices_today` | The same for its notices sent. |
  | `screen`, `screen_minutes` | The phone's last screen state (`on`/`off`) and minutes since then. Only while the `screen` signal is on. |
  | `place`, `place_minutes` | The last visit's name (or cluster id) and minutes since it ended. Only while `location` is on. |
  | `history` | The labels of this agent's last 5 decisions that went, newest first; `pending` while not settled. |

- **Outcomes.** Filled in from what the server sees, as lines with the decision's id in its day's file:
  `produced` (what the run did: `changed` for a write tool or an app made or changed, `note` for a note its run wrote,
  `proposal` for a question or offer it put to the person, `notice` for a notification sent, `card` for the morning
  summary) and `person` (what the person did: `accepted` or `dismissed` a question in that run, `replied` in its
  conversation, `opened` the conversation or the notice, `seen` it in "Mientras no estabas", `dismissed` or `muted` the
  notice, `shown` when a phone showed the notice). After `gate.outcome_hours` (24) an `outcome` line settles it with one
  `label`: `acted`, `opened`, `seen`, `dismissed`, `muted`, `produced` (it did something nobody looked at), `nothing`, or
  `not_run` (it did not go, or its run never started). Before that the label is `pending`, or what the person already did.
  The scheduler settles every `gate.settle_every_minutes` (60).
- **The wake model, in shadow.** `src/medra/wake/model.py`, off until `gate.model.mode` is `shadow`. Each night at
  `gate.model.fit_at` (04:00) a logistic regression is fitted on the settled decisions that went, of the kinds in
  `gate.model.kinds` (`routine_time`, `routine_event`, `notice`): labels in `positive` (`acted`, `opened`) are worth it,
  those in `negative` (`dismissed`, `muted`, `nothing`) are not, the rest are left out. It fits only with `min_labels`
  (300), `min_per_class` (50) and `min_days` (28). A fit without the last `holdout_days` (7) is first scored on them
  against always waking (AUC, Brier, precision and recall at `threshold`). The model is plain numbers in
  `gate.dir/model.json` with its report; each decision of those kinds then logs `shadow_p`, and the rules still decide.
  The adviser's `learning_read` reads the report in three lines.
- **Why it woke.** `GET /wakes?lang=es` gives each wake a `why`: `{decision, kind, because, layer, rule, went, features,
  outcome, says}`, where `says` has `because`, `rule`, `decision`, `known` (one line per feature worth saying) and
  `outcome` in the person's words (`gate.words`). A wake from before the gate has `why: null`.

What the phone sends about a notification it showed (the server cannot see it):

```http
POST /notifications/outcome
{"outcomes": [{"id": "n1a2b3c4d5e6", "what": "opened", "at": "2026-10-23T08:01:12+02:00"}]}
```

`what` is `opened` (the person tapped it), `dismissed` (swiped it away, from the notification's delete intent) or `muted`
(they tapped "Silenciar esto" on it); `at` is optional, with its offset. At most 200 at a time; an unknown id is left out
of the answer, `{"recorded": [ids]}`, and sending one again changes nothing. A phone keeps what it could not send and
sends it with its next fetch.

| Endpoint | What it does |
| --- | --- |
| `GET /decisions?days=&agent=&kind=&limit=` | The decisions of the last `days` (1), newest first, with features and their outcome so far. Read only. |
| `GET /decisions/stats?days=&bucket=` | Counts over `days` (`gate.stats_days`, 30): `total`, `by_agent`, `by_kind`, `by_hour` in buckets of `bucket` hours (`gate.stats_hour_bucket`, 3), each `{considered, went, rules, outcomes}`. Outcomes are settled labels; the rest count as `pending`. |
| `POST /notifications/outcome` | What the person did with notifications the phone showed. |
| `GET /decisions/model` | The wake model in shadow: `mode`, `data` (the settled decisions there are against what the fit needs) and `last` (the last fit's report). |

## While you were away

The home's "Mientras no estabas" block gathers what agents did in the background since the person last looked
(`src/medra/wake/away.py`). Eight kinds of source feed it, each read by its own function in `READERS`: a routine's latest
wake, a turn the person started that waits for their yes or failed, work one agent handed to another that ended
(`work_end`), an app an agent made or changed, a note an agent kept, and a change to an agent or a skill ("Adapting by
itself" below): a proposal waits for approval whenever it was made, and a change an agent made by itself is `done` with
undo; and, while changes proposed for the person's notes wait, one `info` entry with how many (`count`) that opens
"Lo que sé de ti" (`{kind: known, id: proposals}`), named by the newest so a new one is news again; and, while Medra asks
about places (`learning.places.ask`), one `info` entry with how many wait for a name, opening `{kind: known, id: places}`.
`away.sources` chooses which kinds are gathered.
Each entry has a `status`: `approval`, `failed`, `done` or `info`. One function, `assemble`, orders them for every kind:
approval, then failed, then done, then info, newest first within each, at most `wake_away_max`. A turn that ended well but
skipped a question nobody answered in time, or that a restart cut, is `failed`, and says why.

Entries clear once seen and stay listed as `earlier`, which the phone shows in the wake log. Seeing an entry that waits for
approval does not clear it; answering does. An entry's id carries its status, so a wake seen while it waited is news again
once it ends. Every event in a conversation's log now carries `at`, which the block reads; older events are never news.

| Endpoint | What it does |
| --- | --- |
| `GET /away?lang=es` | `{entries, earlier}`. Each entry: `id`, `source`, `status`, `title`, `line` (in the language, from `away.words`), `at`, the agent's `agent`, `agent_name` and `agent_icon`, `opens` (`{kind: conversation, id, seq?}`, `{kind: app, id}`, `{kind: note, id, at}`, `{kind: known, id: proposals}` or `{kind: home}`), and when it applies `ask` (`{id, title, detail, kind, in_place}`: a permission is answered in place with `POST /approve`), `retry` (`{agent, routine}`) and `change` (`{id, kind, actions}`: approve and decline, or undo, through `POST /changes/{id}/{action}`). |
| `POST /away/seen` | `{"ids": [...]}` marks entries seen; `{"conversation": id}` marks what happened in it until now. |

A question nobody answers within `run_approval_seconds` is not a no: the `answered` event keeps `expired`, and the model
is told nobody was there (`prompts.tool_unanswered`). When the server starts, a run a restart cut is closed: each open
question gets an `answered` with `expired: "restart"`, and the run ends with an `error` whose `cause` is `interrupted`
(`prompts.run_interrupted`).

| Setting | Default |
| --- | --- |
| `away.sources` | `routine`, `run`, `delegated`, `app`, `note`, `change`, `proposal`, `place` |
| `away.seen_keep` | `500` |
| `away.earlier_max` | `20` |
| `away.line_chars` | `140` |
| `away.words` | English and Spanish |

## The morning summary

A short card of the day, made at the time the person chose (`src/medra/morning.py`). While it is on, today's day card is
the summary: `GET /proactive/today` answers 404 before its time (the home shows when it comes), and after it gives the
summary, made at once if the scheduler has not made it yet. Turned off, the day card works as before.

- **When.** The scheduler looks every `wake_tick_seconds`. The summary is made once a day at the person's time, or when
  `wake_quiet_hours` end if the time falls inside them, and still within `morning.catch_up_hours` after a server that was
  down. Today is marked made before the run starts, so a restart never makes it twice. A new time is a new start.
- **What it is made from.** Facts the server has, put in `prompts.morning` as data: the weather where the person is
  (`morning.place`, else their weather app's place), each app's goal and reminder for today, and what agents did or wait
  on (the block above). Then one quiet turn of `morning.agent` (`general`), with the day card's model, that may use the
  tools in `morning.tools` and, with `morning.connectors`, the connectors given to that agent, only those that do not
  write and run without asking. The guidance names the connected services it may read; with none, it says nothing of
  them. The answer is a screen and one plain line.
- **Sleep.** Only when the person turned on learning their sleep (which needs the screen signal; see "Learning from the
  person"), the facts also carry last night's sleep from the screen ("7 h 40, from 23:30 to 07:10", with
  `morning.sleep_line`). The summary proposes no alarm: the adviser's night review does.
- **The notification.** With `notify` on, one notification (`Tu mañana` and the line, opening the home), decided as any
  agent's: the agent's grant for `notify`, the person's mute, the quiet hours and the daily cap. Its source is `morning`,
  so "Silenciar esto" turns the summary off.
- **The log.** Each run is a line in the wake log with `routine: "morning"` and `opens: "home"`.
- **Choosing.** The person's on, time and notification live in `morning.dir/choice.json`, starting from `morning.on`,
  `morning.at` and `morning.notify`. The phone's language is kept from the last `GET /morning?lang=` or `GET /away?lang=`; the summary and the
  routines' questions are written in it.

| Endpoint | What it does |
| --- | --- |
| `GET /morning?lang=es` | `{on, at, notify, enabled, name, next, moved, made_today, quiet_hours}`. |
| `POST /morning` | `{"on", "at", "notify"}`, any of them; a time that is not `HH:MM` is a 400. Answers as read back. |
| `POST /debug/morning` | Makes today's summary now. Only with `morning.debug_trigger` on (off by default). |

It is also a source in `GET /notifications/sources` (`id: "morning"`), whose switch turns the summary on or off.

| Setting | Default |
| --- | --- |
| `morning.enabled` | `true` |
| `morning.on` | `false` (offered in `GET /offers`) |
| `morning.at` | `07:30` |
| `morning.notify` | `true` |
| `morning.agent` | `general` |
| `morning.tools` | `notes_list`, `notes_read`, `notes_search`, `weather_forecast`, `apps_list`, `app_data` |
| `morning.connectors` | `true` |
| `morning.place` | unset |
| `morning.max_rounds` | `4` |
| `morning.timeout_seconds` | `150` |
| `morning.catch_up_hours` | `4` |
| `morning.line_chars` | `140` |
| `morning.dir` | `data/morning` |
| `morning.debug_trigger` | `false` |
| `morning.sleep_line` | `true` |

## Learning from the person

Medra learns from signals the person allows, one kind at a time (`src/medra/learning/`). Nothing is on by itself: every
signal kind and every learner starts off and is offered (`GET /offers`).

- **Signals in.** `POST /signals` takes a batch by kind. One rule, `kinds.admit`, decides for every kind: the server takes
  signals (`learning.enabled`), the kind is known, and the person turned it on. A kind that is off is refused whole and
  nothing of it is written. Each item is checked against its kind's shape; one that does not fit is counted as refused
  and the rest are kept. Items are kept per kind and day in `learning.dir/signals/<kind>/<day>.jsonl`, the day being the
  local date in the offset the phone sent. An item sent again (same key) replaces the one kept, so the phone can resend
  after a failure. Days older than the kind's `retention_days` are deleted on every batch and every night.
- **What is never kept by default.** A notification's `title` and `text` are dropped before anything is written unless
  `learning.notifications.text` is on; a visit's `lat`, `lon` and `accuracy_m` unless `learning.location.raw` is on. The
  answer lists what was dropped, so the phone can stop sending it.
- **Learners.** Small rules, no model: the sleep window from blocks with the screen off (a night that crosses midnight
  is one night, a glance shorter than `interrupt_minutes` does not split it, a block longer than `max_hours` is a hole in
  the data and not sleep), routines from visits on the same weekday at a similar time in `min_weeks` different weeks (the
  place where the person sleeps is left out), app habits (average minutes over the days the phone sent any use, and the
  hours used most) and the shape of the day (when the day with the phone starts on weekdays and at weekends, and its
  busiest hours). A learner runs only when the person turned it on and allowed every signal it reads
  (`Learner.runs`).
- **Coverage: data, no data or off.** A batch may carry, per kind, the intervals the phone was collecting it
  (`coverage`), under the same rule as the signals. They are kept merged in `learning.dir/coverage/<kind>/<day>.jsonl`,
  with the kind's retention, and deleted with its signals. Each change of a kind's switch is kept in `switches.json`
  (`history`). One function, `Coverage.state(kind, span)`, answers every reader: `off` when the person had the kind off
  for the whole span (or the server takes no signals), `data` when the phone collected it for at least
  `learning.coverage.min_fraction` (0.9) of the part that was on, and `no_data` otherwise. A gap is never read as
  nothing happening.
- **What is inferred, apart from what happened.** Learners never rewrite signals. What they infer goes to
  `learning.dir/inferred/<kind>/<day>.jsonl` (`learning/inferred.py`), one row per thing inferred, with `model`,
  `version`, `confidence`, the `alternatives` with their probabilities (adding up to at most 1) and the span of each
  signal it `read`. A gap is a row with `state: "no_data"` and a `reason`, with no value and no confidence.
  `InferredStore.replace` is the only writer: a model's rows of a kind over a time range are replaced by its new ones,
  and other models' rows stay, so a better model can infer again from the same signals. The sleep rule keeps one row per
  night (`night`, model `sleep.rules`, `learning.sleep.night_confidence`, with `phone_aside` as the alternative), and
  `no_data` for a block longer than `max_hours` or a night the screen was on and not collected. Rows are kept
  `learning.inferred.retention_days` (180); `learning.inferred.on` turns keeping them off.
- **Visits and places from the points.** While the person allows `points`, the consolidation reads the last
  `learning.visits.window_days` (30) of points again (`learning/visits.py`). A stay is a run of points within
  `radius_m` (100) of its centre for at least `min_minutes` (10), with no silence over `gap_minutes` (30); points less
  accurate than `max_accuracy_m` (200) are left out. Each stay is a `visit` row (model `visits.stays`, centre, minutes,
  `learning.visits.confidence` with `passing` as the alternative, `open` while the person may still be there). A silence
  of `gap_minutes` while points were on is a `no_data` visit row (`not_collected` when the phone says it was not
  collecting, `no_points` otherwise), never a stay at home. The centres of every visit kept are clustered with
  scikit-learn's HDBSCAN on the haversine distance (`learning.places`: `min_visits` 3, clusters within `merge_m` 50 are
  one, members beyond `radius_m` 150 left out); a visit left alone is a one-off place, grouped with lone visits near it.
  Each place is a `place` row (model `places.hdbscan`) with its centre, visits, days and `habitual` (visited on
  `habitual_days` 3 or more). A place keeps its id (`p1`, `p2`...) when it is found again within `match_m` (100). A
  place's visits are split into a short and a long `group` when the long ones are `split_ratio` (3) times longer, since a
  cluster can hold two real places. Each visit row says its `place`, `group` and `place_p` (how strongly it belongs).
  The routines learner reads these visits when there are any, and the phone's visits otherwise.
- **Naming places.** After finding places, the consolidation names them (`learning/naming.py`). `learning.places.provider`
  is `auto` (Google Places when `GOOGLE_PLACES_API_KEY` is in the environment or `.env`, OpenStreetMap through Overpass
  otherwise), `google`, `osm` or `off`; `google` with no key is off. Only a new place goes out, once, its centre rounded to
  `round_m` (30) metres, searched within `search_radius_m` (75) plus the rounding, at most `max_lookups` (10) calls a night.
  What comes back is kept per place in `learning.dir/places/lookups.json`, so a known place makes no call. A place where
  the person spends `home_hours` (01:00-05:00) on `home_nights` (2) nights is a home: it is not sent (`lookup_home`
  off) and becomes a question. Candidates are ranked into a distribution (`learning.places.ranking`): distance over the
  place's spread, how the visits' hours and lengths fit each kind of place (`learning.places.categories`, one table for
  Google's types and OpenStreetMap's tags), and the kinds of the person's other places. Each group of a place's visits is
  a `place_name` row (model `places.naming`): `named` when the best reaches `name_threshold` (0.6), otherwise `ask` with
  the best `options` (3) as alternatives. Google's names, types and coordinates are dropped after `google.keep_days` (30),
  keeping the place ids and the person's answers, and read again by id (Place Details), so the coordinate does not
  go out again. The key travels only in a header and is never logged, kept or returned. Overpass gets an identifying
  `osm.user_agent` and at most one call per `osm.min_interval_seconds` (1). The person's answer about a group (a name,
  not a place, or forgotten) is kept under `accepted` in the lookup, wins over any naming as a `place_name` row with
  `source: person`, stops the place from being looked up, and its kind counts in the ranking of the other places.
- **Visits as a signal.** When a batch of points arrives (`POST /signals`), the last `learning.visits.events_look_back_hours`
  (12) of points are read for stays with the same rule (`learning/visit_events.py`). A stay has ended when a point came
  after it within `gap_minutes`, so the person moved away; one cut by a gap has not. Each ended stay, at most
  `events_max_age_minutes` (90) old, is matched to the nearest known place and becomes one `visit_ended` event, once
  (`learning.dir/visit_events.json`). Its detail is `place`, `minutes`, `start`, `end`, `where`, and `name` and
  `category` only when the place is named or confirmed; a guess goes as `guess` and `guess_p`, so a rule narrowed by
  a name never wakes on one. It wakes only routines whose rules listen to it, each decided by the gate; with none,
  nothing wakes. `learning.visits.events` (on) turns it off.
- **Segments of the day.** The same nightly run cuts the last `learning.segments.window_days` (3) into segments
  (`learning/segments.py`; not "episodes", which are memory's digests): sleep (the sleep rule's nights), calendar
  events with a time, visits (labelled by their place's name candidates) and stretches with the screen on (labelled by
  the apps used, by share of time). Each source counts only while something already learns from it
  (`Learner.segment_sources`). Each label scores `weights[source]` times how sure the source is times how much of the
  segment it covers; with `unknown_weight` (0.2) the scores become a distribution and the best one's probability is
  the confidence. A stretch only gaps cover is `no_data`; one nothing covers is no row. Rows are kind `segment`, model
  `segments.rules`. `learning_read` shows the last `summary_days` (2), today read live from the points. With
  `segments.refine.on` (off), the `memory` role labels again those below `refine.below` (0.5), at most
  `max_per_night` (20), as rows of model `segments.refined` beside the rules'.
- **Sleep in shadow.** While the sleep learner runs, `learning/sleep_hmm.py` also reads each night as a two-state hidden
  Markov model (awake, sleep) over slots of `learning.sleep.hmm.slot_minutes` (5): the screen on or off and, when a
  place is named as home and points are allowed, at home or away. A slot the phone was not collecting is no data and
  says nothing. Start, transitions (`night` within `night_hours`, `day` outside) and emissions are settings, run with
  forward-backward and Viterbi in numpy. The night is the longest run of sleep, its confidence the mean probability
  of sleep; less than `min_observed` (0.5) of it observed is `no_data`. Rows are model `sleep.hmm` beside the rule's
  `sleep.rules`; nothing reads them but the comparison (`learning_read` and `GET /learning/sleep/compare`), which
  counts a night as agreeing when start and end are at most `agree_minutes` (30) apart. `hmm.on` (on) turns it off.
- **Facts.** Each fact has a stable id (`sleep.window`, `routine.<place>`, `app.<package>`, `day.shape`), its value, its
  words in the person's language (`learning.words`), where it came from (`sources`, `evidence`), its confidence, and
  when it was first and last seen. They live in `learning.dir/facts.json`. A correction (words or values) wins over what is
  learned from then on. A forgotten fact is deleted and its id kept as forgotten, so it is not learned again until the
  person allows it; forgetting a kind does the same for all of it. A learned fact not seen for `forget_after_days` is
  dropped; a corrected one stays.
- **The note agents read.** The facts are also written into one note (`learning.note_names`, "Lo que sé de ti" in
  Spanish, in the `about` group) through the memory book, so every agent reads them with its notes tools. If the person
  deletes a line of that note in Memory, its fact is forgotten; if they rewrite it, the fact is corrected. Both are taken
  in before the note is written again.
- **Consolidation.** Every day at `learning.consolidate_at` (03:30), while at least one learner runs, visits are found
  in the points, segments are cut or the digests are on, and on `POST /learning/consolidate`. It deletes old signals, runs the learners,
  finds visits and places, updates the facts and rewrites the note. Each run is a line in the wake log with
  `routine: "learning"`; it is not shown in "Mientras no estabas".
- **Conversation digests.** With `memory_digest.on` (off, offered as `memory.digest`), the same run then sums up each
  finished conversation (`src/medra/memory/digest.py`): those with a `done` after the last digested `seq` of each, within
  `memory_digest.look_back_days` (2). Incognito conversations are never read, and neither are those still running or
  whose new part has fewer than `memory_digest.min_messages` (4) messages. The `memory` role (`memory_model`, the
  titler's by default) writes two or three sentences (`prompts.digest`) into `episodes/<day>.jsonl` inside memory_dir
  (`memory_digest.dir`): `{conversation, agent, summary, from_seq, to_seq, at}`. What was digested is kept per
  conversation in `episodes/state.json`, so a restart writes nothing twice. Each conversation goes through the gate
  (`digest`); past `memory_digest.max_per_night` (20) the rest waits for the next night, and so does a failed summary.
  `DELETE /conversations/{id}/memory`, for a conversation the person deleted, takes its summaries out of the day files
  and its proposals out of `proposals.json`, and the conversation is never summed up again; its log stays, as for every
  conversation that is not incognito. Deleting an incognito conversation goes through the same function.
- **Note proposals.** With `memory_proposals.on` (off, not offered yet), the same run then reads each new summary of the
  last `memory_proposals.look_back_days` (3) (`src/medra/memory/proposals.py`). It gathers the lines of the notes whose
  words start as the summary's words do (`min_word_chars`, 5; at most `max_related`, 30) and asks the `memory` role
  (`prompts.memory_proposals`, `prompts.memory_proposals_input`) for Mem0's four operations as JSON: `add`, `update`,
  `invalidate` or `none`. What is kept goes to `proposals.json` inside memory_dir (`memory_proposals.file`):
  `{id, op, note, line, new, reason, source: {conversation, seq, agent}, untrusted, state, made}`. A proposal is left
  out when its note or line is not there, it says nothing new, it brings back a line the person removed, it is for the
  facts' note or an app's data, or it was proposed or rejected before. A conversation whose turns used a tool in
  `memory_proposals.untrusted_tools` (the web, files, any connection's tool) marks its proposals `untrusted`. Nothing
  is written to a note until the person accepts; then `MemoryBook.proposal_applies` writes it as the person's decision
  with the proposal as the line's origin, and it is read back before the answer. Each summary goes through the gate
  (`proposal`); past `max_per_night` (10) proposals the rest waits. A proposal waits `expire_days` (14) and then is no
  longer shown.
- **Notes on how to talk.** With `talk_notes.on` (off), the same step may also propose lines for one note,
  `talk_notes.note` ("How to talk to me"), about how to talk to the person: analogies that work, a topic explained from
  scratch or said straight, a season such as exams, something they said they don't want (`prompts.memory_proposals_talk`,
  `src/medra/talk_notes.py`). They are ordinary note proposals, with their origin, accepted or rejected in "Lo que sé de
  ti". No proposed line, for any note, may match `talk_notes.refused` (what the person believes or thinks, or wanting to be
  agreed with or not contradicted, in English and Spanish). The lines the person accepted or wrote (`talk_notes.sources`)
  reach the roles in `talk_notes.roles` as context after the learned form, through `person_prompt` (`notes_prompt`), at
  most `max_lines` (12), never one an agent wrote and never a refused one. With `talk_notes.annotate` (off) and the
  learned form on, the model may also read an ambiguous signal into a dimension (`{"op": "signal", "dimension",
  "toward", "confidence"}`, `prompts.memory_proposals_signals`): at least `min_confidence` (0.6), one per dimension and at
  most `max_annotations` (3) per summary, none from an untrusted conversation. It goes through the form's own update
  (`FormStore.annotate`, the signal `annotated`, weight confidence times `annotation_weight`, no context), so a large
  move waits for the person as a form proposal; the profile is never written.
- **The adviser.** A template (`agents/adviser.json`) the person can hire like any other, offered and never hired by
  itself. It reads with `learning_read` (the facts and a summary of the allowed signals of the last days) and its notes,
  and keeps what it proposes in the note "Consejos", which the chat reads too. Hiring it gives it two routines from its
  manifest (`routines`): "Repaso del día" every day at 22:00 and "Repaso de la semana" on Sundays at 19:00. Both can be
  changed or deleted like any routine. Its grants: `learning_read`, `notes_add` and `notify` allowed; the rest follows
  its autonomy.
- **Tomorrow's alarm.** `learning_read` ends with a proposed alarm for tomorrow when `learning.alarm.on`: tomorrow's first
  event with a time minus `learning.alarm.lead_minutes` (with the calendar allowed), or else the usual waking time (with
  the sleep learned), never before `learning.alarm.earliest`, with the bedtime the usual hours of sleep would mean. The
  night review proposes it in "Consejos" and a notification. It is only proposed; the adviser has no phone tools.

| Endpoint | What it does |
| --- | --- |
| `POST /signals` | `{"signals": {"<kind>": [item, ...], ...}, "coverage"?: {"<kind>": [{"start", "end"}, ...]}}`, at most `learning.max_batch_items` items (413 above it), and as many coverage intervals. Answers `{"kinds": {"<kind>": {"stored", "refused", "reason", "errors"?, "dropped"?}}, "coverage"?: {...the same per kind}}`. `reason` is `null`, `off`, `server_off`, `unknown`, `invalid` or `not_a_list`. Only `coverage` is fine: the phone collected and nothing happened. |
| `GET /signals` | `{"enabled", "kinds": [{"kind", "on", "retention_days", "permission", "keeps", "days", "last_day"}]}`. `permission` is what the phone must be granted to collect it. |
| `POST /signals/kinds/{kind}` | `{"on": true/false, "delete"?: true/false, "remember"?: true}`. Off, `delete: true` deletes what was kept now and `false` keeps it until its retention; without `delete` the remembered choice decides, and with none it is kept. `remember: true` (with `delete`) keeps the answer as the setting `learning.<kind>.delete_on_off`, which `POST /settings/{name}` with `null` forgets. Answers the kind's row as read back, with `deleted_days`. Each row of `GET /signals` has `delete_on_off` (`null`: the phone asks). |
| `DELETE /signals/{kind}` | Deletes every day kept of that kind: `{"kind", "deleted_days", "days"}`. |
| `GET /learning?lang=es` | "Lo que sé de ti": `{"facts": [{"id", "kind", "text", "from", "value", "learned_value", "confidence", "sources", "evidence", "first_seen", "last_seen", "corrected"}], "forgotten", "forgotten_kinds", "learners": [{"name", "on", "signals", "runs"}], "note"}`. |
| `POST /learning/learners/{name}` | `{"on": true/false}` for `sleep`, `routines`, `apps` or `day`. |
| `POST /learning/facts/{id}` | `{"text": "..."}` and/or `{"value": {field: value}}` (only fields the fact has, of the same type). Empty text and no value go back to what was learned. Answers the fact as read back. |
| `POST /learning/facts/{id}/forget` | Deletes it (and its line in the note); it is not learned again. `{"forgotten", "still_there": false}`. |
| `POST /learning/facts/{id}/allow` | A forgotten fact may be learned again. |
| `POST /learning/kinds/{kind}/forget` | Forgets every fact of `sleep`, `routine`, `app` or `day`, and keeps the kind from being learned again. |
| `POST /learning/kinds/{kind}/allow` | The kind may be learned again. |
| `GET /learning/sleep/compare` | The sleep rule and the shadow sleep model night by night: `{"on", "rules", "model", "nights", "agree", "agreement", "differ"}`, each night that differs with both spans and how many minutes apart they start and end. |
| `POST /learning/consolidate` | Runs the consolidation now and answers `{"added", "updated", "kept_out", "dropped", "swept_days", "note", "learners"}`, and `"digests": {"digested", "held", "failed"}` while the digests are on, with `"proposals": {"proposed", "read", "held", "failed"}` while the proposals are on too. |

The phone side (offers, "Lo que sé de ti" and the collectors) is described in docs/ANDROID.md, "Learning through permissions".

What the phone sends, per kind. Every time is ISO 8601 with its offset (`2026-10-22T23:30:00+02:00`); a time without one
is refused. Unknown fields are refused.

| Kind | Item | Phone permission |
| --- | --- | --- |
| `screen` | `{"at", "state": "on" \| "off"}` (UsageStats `SCREEN_INTERACTIVE` / `SCREEN_NON_INTERACTIVE`) | `usage_access` |
| `app_use` | `{"app": "<package>", "label"?, "start", "end", "seconds": <foreground seconds in the interval>, "opens"?}` | `usage_access` |
| `notifications` | `{"at", "app": "<package>", "label"?, "category"?: Notification.category}`; `title` and `text` only with `learning.notifications.text` | `notification_access` |
| `calendar` | `{"id", "start", "end", "all_day"?, "title"?, "calendar"?}`; the same `id` sent again replaces the event | `read_calendar` |
| `location` | `{"place": "<cluster id>", "label"?, "start", "end"}`, one per visit; `lat`, `lon`, `accuracy_m` only with `learning.location.raw` | `background_location` |
| `points` | `{"at", "lat", "lon", "accuracy_m"?}`, one per fix, every `pointsIntervalMinutes` on the phone; its own switch, apart from visits, kept `learning.points.retention_days` (30) | `background_location` |
| `reading` | `{"at", "event": "answer" \| "screen" \| "asked", "ref"?, "depth"?, "seconds"?, "opened"?, "asked"?: "shorter" \| "longer" \| "visual" \| "text", "device"?: "phone" \| "computer"}`. `answer` needs `depth` (0 to 1, how far down it was read), `screen` needs `opened` (true when opened and used, false when skipped to the text), `asked` needs `asked`. `ref` is the answer's or screen's id (conversation and turn); the same event, `ref`, `asked` and `at` sent again is the same item. Kept `learning.reading.retention_days` (30). With `form.on`, each item moves the learned form once (below) | none, its own switch |

Example: `{"signals": {"reading": [{"at": "2026-10-20T09:41:00+02:00", "event": "answer", "ref": "c12:4", "depth": 0.2, "seconds": 6, "device": "phone"}, {"at": "2026-10-20T09:42:10+02:00", "event": "asked", "asked": "shorter"}]}}`; the answer says `"form_signals": <n>` when it moved the form.

### Importing brain-tracker's history

`python -m medra.learning.importer [--db PATH]` reads a copy of brain-tracker's SQLite file (`learning.brain_tracker.db`,
opened read-only) and prints what importing it would do. It writes nothing. For each kind it gives the rows read, how
many would come in, what would be skipped and why (`bad_time`, `older_than_retention`, `invalid`, `no_time`,
`no_named_gym`...), the duplicates (`medra` for what Medra already has, `import` for a copy inside the file,
`already_imported`), and the dates. A kind the person has off is counted but marked `refused`.

The import goes into the stores Medra already has. Location points, screen events and app use become `points`, `screen`
and `app_use` signals, each kept only within its kind's retention. Nights become `night` rows and workouts `visit` rows of
the model `import.brain-tracker`. A workout is a visit to the one place the person confirmed, or Medra named, as
`workout_category` (`gym`), or to `workout_place`. Every item and row carries `source: "brain-tracker"`, and
`importer.delete_source` takes them all out, leaving what the phone sent and the learners inferred. Writing is
`importer.run(settings, apply=True)` in code, and nothing calls it yet. Commits are left to the GitHub connector.
Summaries, the diary and the agenda are not imported (`skip_tables`).

## The learned form

Dimensions of how the person likes things said and shown (`src/medra/form.py`; docs/USER_MODEL.md, "Learned form"),
off by default (`form.on`). Each dimension (`form.dimensions`: `length`, high is shorter; `visual`, high is tables and
screens; `interrupt`, high is fewer interruptions) is a Beta posterior per context: the moment of the day
(`form.moments`), the kind of place when the visits know it (`form.place_kinds`) and the device. A signal moves the
dimensions `form.evidence` names, in its whole context, in each part alone and with no context; signals fade with
`form.half_life_days` (60). `reading` items count as `answer_read` (depth from `read_depth` 0.9, in no less than
`min_read_seconds` 3), `answer_cut` (below `cut_depth` 0.3), `screen_opened`, `screen_skipped` and `asked_*`; what the
person does about a notice (`dismissed`, `muted`, `opened`, `accepted`, `replied`) comes from the gate. A dimension is used
in a context with `min_signals` (20) and a posterior standard deviation under `max_sd` (0.15), looked up for the whole
context, then each part, then none.

`form_prompt` turns the values into a fixed block by bands (`bands` of each dimension, `header`, `words`), the same numbers
always the same words, for the roles in `form.roles` (those that answer the person), beside the profile through
`person_prompt` in every prompt. A dimension whose profile preference the person set is not used, and a sycophancy check
that paused the form leaves it all out. With `form.cap_tokens` on, length caps the final answer (`length_caps`: 400 tokens
from 0.8, 800 from 0.6) only on a round offered no tools; a screen the cap cut is written again without it. With
`form.interrupt_holds` on, an `interrupt` from `interrupt_hold_from` (0.8) holds a notice in the gate (rule `interrupt`,
last), never a question waiting for the person. The posteriors are kept in `form.dir/form.json`.

## Optional features

Every optional piece of Medra is a row of one table (`src/medra/features.py`): an id, the settings that turn it on, the
values that turn it off, the features it needs and what it sends outside the server while on. `is_on` is the one rule
for every row: its own switches (and the person's own switch, for signals, learners and the morning summary) and every
feature it needs. `tests/test_features.py` turns each one off alone, with every other one on, and checks that a chat
turn, a routine, `GET /offers` and the consolidation still work and that nothing of it is written, sent or prompted.

| Endpoint | What it does |
| --- | --- |
| `GET /features?lang=es` | `{"features": [{"id", "on", "settings": [setting rows as in GET /settings], "person": {"kind", "name"} \| null, "depends": [ids], "sends": [{"to": "model" \| "places" \| "embeddings" \| "connector", "role"?, "provider"?, "name"?, "host"}]}]}`. |

## Offers

One list of what Medra offers the person to add, for the phone to show in one place (`src/medra/learning/offers.py`):
the morning summary, the adviser, the conversation digests, each learner, and the location points, notification and
calendar signals. Location
points come right after the offer that turns on visits (`NEXT_TO`), so the two are seen together. `offers` decides what is
offered for every kind of offer, and `accept` does it. Each offer says what it does and what it needs: the phone
permissions to ask for before accepting (the server cannot see them) and the signals it turns on. What is taken or
dismissed is not offered.

| Endpoint | What it does |
| --- | --- |
| `GET /offers?lang=es` | `{"offers": [{"id", "kind": "morning" \| "agent" \| "digest" \| "learner" \| "signal", "title", "what", "needs": [{"permission", "label"}], "signals", "permissions", "learner"?, "agent"?}]}`. |
| `POST /offers/{id}/accept` | Does it (turns the summary on, hires the adviser with its routines, turns `memory_digest.on` on as the person's setting, or turns on the signals and the learner) and answers `{"id", "taken": true, "offers"}` once it reads back as taken. |
| `POST /offers/{id}/dismiss` | Not offered again (`offers.dir/dismissed.json`); accepting later clears it. |

| Setting | Default |
| --- | --- |
| `learning.enabled` | `true` |
| `learning.dir` | `data/learning` |
| `learning.<kind>.on` | `false` for every kind |
| `learning.<kind>.retention_days` | `60`; `30` for `notifications`, `calendar` and `points` |
| `learning.notifications.text` | `false` |
| `learning.location.raw` | `false` |
| `learning.sleep` | `on` false, `min_hours` 3, `max_hours` 14, `interrupt_minutes` 15, `night_from` 18:00, `min_nights` 3, `window_days` 14 |
| `learning.routines` | `on` false, `min_weeks` 3, `spread_minutes` 45, `home_hour` 04:00, `window_days` 42 |
| `learning.apps` | `on` false, `min_minutes` 10, `min_days` 4, `top` 5, `window_days` 14 |
| `learning.day` | `on` false, `min_days` 5, `window_days` 21 |
| `learning.max_batch_items` | `5000` |
| `learning.consolidate_at` | `03:30` |
| `learning.forget_after_days` | `60` |
| `learning.note_names` | `What I know about you` / `Lo que sé de ti` |
| `learning.note_group` | `about` |
| `learning.summary_days` | `7` |
| `learning.adviser` | `adviser` |
| `learning.alarm` | `on` true, `lead_minutes` 75, `earliest` `05:30` |
| `learning.visits` | `on` true, `window_days` 30, `radius_m` 100, `min_minutes` 10, `gap_minutes` 30, `max_accuracy_m` 200, `confidence` 0.8 |
| `learning.places` | `min_visits` 3, `habitual_days` 3, `radius_m` 150, `merge_m` 50, `match_m` 100, `split_ratio` 3, `split_min_visits` 3 |
| `learning.visits` events | `events` true, `events_look_back_hours` 12, `events_max_age_minutes` 90 |
| `learning.segments` | `on` true, `window_days` 3, `min_minutes` 5, `screen_merge_minutes` 10, `weights` sleep 1, calendar 1, place 1, phone 0.5, `unknown_weight` 0.2, `max_labels` 5, `summary_days` 2, `refine.on` false |
| `memory_digest` | `on` false, `min_messages` 4, `max_per_night` 20, `look_back_days` 2, `max_chars` 12000, `timeout_seconds` 60 |
| `memory_proposals` | `on` false, `max_per_night` 10, `expire_days` 14, `look_back_days` 3, `max_related` 30, `min_word_chars` 5, `max_line_chars` 300, `timeout_seconds` 60, `untrusted_tools` web_search, net_fetch, image_search, attachment_read, `*__*`, `keep_decided` 500 |
| `memory_model` | `default` (the titler's) |
| `offers.enabled` | `true` |
| `offers.dir` | `data/offers` |

## Notifications

An agent sends the person a notification with the `notify` tool (docs/DECISIONS.md, "Agents and routines can send
notifications"). The code is in `src/medra/notify` and `src/medra/tools/notify.py`.

- **The tool.** `notify(title, line, opens, target, importance)`. `opens` is `conversation` (the default: the one the call
  comes from, or another by its id in `target`), `app` (an app's id in `target`) or `home`; `importance` is `normal` or
  `quiet`. What a tap opens is checked before anything is sent, so a tap never lands on nothing. A turn with no
  conversation on the server opens the home. Its effect is `write`, so it follows the agent's grant and autonomy like any
  tool; the shipped agents are granted it (`allow`). A routine's run has it when its agent has it. Titles and lines are
  cut at a word to `notify_title_max_chars` and `notify_line_max_chars`.
- **Whether it goes out.** The gate decides (`NoticeBook.decide`, "The gate"), by the same rules as `decide_notice` in
  `notify/book.py`, in this order: `notify_enabled`, an agent
  behind the call, the agent's grant (a call that asked goes out only after a yes), the person's mute for the agent, the
  waking quiet hours (`wake_quiet_hours`, in `wake_timezone`) and `notify_max_per_day` per agent
  (`notify_max_per_day_by_agent` for one agent). A held one is not sent later; the model is told why
  (`prompts.notify_why`) and says it in its answer.
- **The log.** Every notification, sent or held, is a line in `notify_dir/log.jsonl`: `{id, at, agent, title, line,
  opens, importance, conversation, run, routine, outcome, reason, delivered}`. `outcome` is `sent` or `held`; `reason` is
  `sent`, `off`, `no_agent`, `not_granted`, `muted`, `quiet` or `cap`; `delivered` maps each phone to when it showed it.
  The conversation shows a card for the call (`kind: notification`), sent or held with its reason.
- **Delivery.** Nothing is pushed by a third party. Each phone asks `GET /notifications/pending` for what it has not shown,
  and says what it showed with `POST /notifications/delivered`, so each paired phone shows each notification once. A
  phone gets only what was sent in the last `notify_deliver_hours` and after it was paired, at most `notify_fetch_max` at
  a time. The admin token and an open development server share one key, `open`.
- **The push, optional.** With `notify_push_server` set to the person's own ntfy (or another UnifiedPush server), a phone
  with a distributor gives its address on that server (`POST /notifications/push`), and each notification sent posts a
  small `{"medra":"check"}` there, with no words of the notification, so the phone fetches at once. Only addresses on
  that server are taken. See `docs/SELF-HOSTING.md`, "Instant notifications".

- **Everything that can notify, in one list.** `notify/sources.py` lists every source: an app's reminder, a routine of an
  agent that may notify, and each such agent (`READERS`, one reader per kind, with a test over every kind). Each entry is
  `{id, kind, name, icon, owner, when, schedule, why, on, note}`; `when` and `why` are words in the `lang` asked for
  (`notify_sources.words`), `schedule` the same as data, and an app's entry carries its `reminder` for the phone to follow.
  Turning one off (`WRITERS`) sets an app's reminder switch off, holds a routine's notifications while it keeps running
  (`routine_mutes.json`, reason `muted`), or mutes an agent. A source id is `app:<app>`, `routine:<agent>:<routine>` or
  `agent:<agent>`; each notification carries the `source` that sent it, which is what the phone's "Silenciar esto" turns off.

| Endpoint | What it does |
| --- | --- |
| `GET /notifications/sources?lang=` | Everything that can notify the person, by kind, with when it fires and why, and whether it is on. |
| `POST /notifications/sources` | `{"id": source, "on": false}` turns one off (true on) and answers with it as the list reads it after. A source the list does not have is a 404. |
| `GET /notifications?agent=&limit=` | The log, newest first, with the agent's name and icon, the routine's name and what woke it (`trigger`). |
| `GET /notifications/pending` | What this phone has not shown yet, oldest first. |
| `POST /notifications/delivered` | `{"ids": [...]}`: this phone showed them. |
| `POST /notifications/outcome` | `{"outcomes": [{id, what, at}]}`: what the person did with them ("The gate"). |
| `GET /agents/{id}/notifications` | Whether the agent is muted, and how many it sent today of its cap. |
| `POST /agents/{id}/notifications` | `{"muted": true}` mutes the agent, `false` lets its notifications out again. `GET /agents` says `muted` too. |
| `GET /notifications/push` | Whether a push server is set up and this phone gave it an address. |
| `POST /notifications/push`, `DELETE /notifications/push` | This phone's UnifiedPush address, or none. |

## Connectors

A connector is an outside service whose tools come over MCP (docs/DECISIONS.md, "Tools, connectors and skills are
separate"). The code is in `src/medra/connectors.py`, `src/medra/connector_auth.py` (signing in) and
`src/medra/connectors_api.py`, with what each one needs set up in `src/medra/connector_setup.py`, the MCP registry in
`src/medra/connector_registry.py` and the in-app guides in `src/medra/connector_guides.py`; setup is in
`docs/SELF-HOSTING.md`, "Connectors".

- **Data.** `Settings.connectors` holds the ones in `medra.toml`: `name`, `title`, `kind`, `transport` (`stdio` with
  `command`, `args`, `env`, or `http` with `url`, `headers`), `enabled`, `agents`, `effects`, `scopes`, `catalog` and
  `call_timeout_seconds`. The ones added from the phone are the same `Connector`, kept in `connectors_dir/added.json`.
  A `${NAME}` in `env` or `headers` is a secret read from the environment or `.env` when it starts; it is scrubbed from
  every error. The phone's choices (on or off, agents, each tool's choice, which tools are known) are kept in
  `connectors_dir/choices.json`.
- **Life.** Each one runs in its own task with the official MCP SDK (`mcp` 2.3): it connects within
  `connector_start_timeout_seconds`, lists its tools, and reads them again every `connector_ping_seconds`. A failure is
  kept with its reason and tried again after `connector_retry_seconds`, doubling up to `connector_retry_max_seconds`. It
  never stops the server. States: `off`, `connecting`, `connected`, `needs_setup`, `needs_sign_in`, `failed`, each with a
  `reason` the phone turns into what to do: `missing`, `refused`, `unknown_client`, `no_key`, `sign_in`, `unreachable`,
  `timeout`, `not_found` or `error`.
- **What it needs set up.** `needed_setup` (`connector_setup.py`) is the one rule, with a table test
  (`tests/test_connector_setup.py`), for every kind of server: `none`, `sign_in` (OAuth where the service registers
  Medra by itself, through dynamic registration or this server's Client ID Metadata Document), `own_client` (OAuth with a
  client the person makes at the service: Google, GitHub, Slack), `token` (`Authorization: Bearer`), `headers` (an API
  key header or others) and `env` (a program on the server). A catalog entry's `setup` comes first, then the header
  fields the registry declares, then what the server says when it starts: before connecting, `probe` asks it without the
  person's sign-in and reads the 401, its `WWW-Authenticate` and the OAuth metadata (RFC 9728 and RFC 8414, in the order
  the spec gives, and also after a 200, since Google answers the first requests and wants a sign-in only for a call).
  `fields_for` says what the phone asks for each kind; an entry's `fields` (`SetupField`: a header with a template such as
  `Bearer {token}`, an env variable, or a part of the address) add to them. `alternatives` lets an entry be set up another
  way (GitHub with a token or an OAuth app). A connector that lacks a value waits as `needs_setup` before anything is
  tried.
- **Values from the phone.** `POST /connectors/{name}/setup` checks them (`check_values`: known fields only, no line
  break or control character, at most `connector_value_max_chars`, a choice among its choices, a plain header name and
  address part), keeps them in the vault with the sign-ins, encrypted with the same key, and starts the connector again,
  waiting up to `connector_setup_wait_seconds`, so the answer is the state it reached. A token or header is checked by
  asking the server with it (a 401 or 403 is `refused`); a client the person made is checked at the service's token
  endpoint with a code that cannot be good (`check_client`: `invalid_client` is `unknown_client`, and nothing signs in).
  A secret value never goes back: the view says `set` and gives `value` only for a field that is not secret.
- **Signing in.** An `http` connector with no `Authorization` header of its own signs in with OAuth when the service
  answers 401 (or 403 `insufficient_scope`) with `WWW-Authenticate`. Until the person asks, that is `needs_sign_in` and
  nothing waits. `POST /connectors/{name}/sign-in` starts the SDK's flow (`OAuthClientProvider`, with discovery, PKCE
  S256, the `resource` indicator and the `iss` check) and answers with the page to open; the service sends the person
  back to `public_url` + `/connectors/oauth/callback`, which hands the code to the waiting flow. The client is, in this
  order, the person's own (`connector_oauth_clients`, by connector name or catalog id), this server's Client ID Metadata
  Document (`/connectors/oauth/client.json`, when `connector_client_metadata` is on and the service takes one), then a
  dynamic registration. `choose_identity` (`connector_auth.py`) is the one place that picks it: the document is left for
  registration once a callback came back with `invalid_client` or `unauthorized_client`, the token exchange rejected it, or
  a sign-in with it never came back and the person asks again; the vault keeps which identity worked, and registration
  stays once it did. Clients are kept by the issuer they were registered with. Tokens are kept in
  `connectors_dir/sign-ins.enc`, encrypted with a key derived from `connector_key_env`; the expiry is kept, so a token is
  refreshed before it is used. A 401 in the middle of a session refreshes once and tries the call again; a refresh that
  fails goes back to `needs_sign_in` and the model is told (`prompts.connector_needs_sign_in`). Sign-out revokes at the
  service (RFC 7009) when it says where. Every request the sign-in makes outside the connector's own address goes only
  to `https` addresses that resolve to the internet (`Guard`), unless `connector_allow_private`. A token never goes to
  the phone, the model or a log.
- **Tools.** Each tool joins the registry as `<connector>__<tool>`, with `source: mcp:<connector>`. Its effect is `read`
  only when the server says `readOnlyHint` or `effects` says so; otherwise `write`. Its scope is `mcp:<connector>`, so a
  grant may name the whole connector. `with_bundles` (`tools/registry.py`) adds `mcp:<connector>` to an agent's tools when
  the person gave it the connector, once per turn, and `decide_call` decides every call as for any tool. The person's
  Always, Ask or Never for a tool travels as `ToolMeta.choice`: Never wins over everything, a grant that denies still
  denies, and Always or Ask come before the agent's grants and autonomy (`tests/test_tool_choice.py` runs the table over
  every kind of tool, choice and agent). A tool new to Medra, or one whose description, schema or hints changed, carries
  Ask until the person says yes once (`connector_new_tools_ask`); its question card offers `connector_always` ("Siempre"),
  which sets Always. The question card says "Planner quiere usar Google Calendar: create event" with the call's
  arguments in plain words under it (see "Question cards"); a tool with no title says `connector_titles` on the status
  line ("Usando Google Calendar"). A timeout, an error from the server or a lost connection is told to the model in words
  (`prompts.connector_*`); a lost connection also starts the connector again.
- **Cards.** Every call leaves a `connector` card the phone opens in place: what was asked (a line per argument, up to
  `connector_card_lines`) and what came back (up to `connector_card_chars`, with `cut` when it was longer). The model
  still gets the whole answer, up to `max_tool_result_chars`.
- **Catalog and suggestions.** `connector_catalog` lists the services Medra knows, with their guides: Google Calendar,
  Google Drive, Gmail, Home Assistant, GitHub, Notion and Slack by default, each at the remote endpoint its own
  documentation gives. `GET /connectors/catalog?q=` searches them first and then the official MCP registry
  (`connector_registry_url`): the server reads it whole once, a page at a time, keeps it in `connectors_dir/registry.json`
  (only servers with a Streamable HTTP remote, `connector_registry_transports`, and not deprecated or deleted), and then
  every `connector_registry_refresh_hours` asks only for what changed (`updated_since`). Until the first read is complete,
  a search also asks the registry's own search. `rank` is the one search rule (words without accents or case). Only the
  catalog can add a `stdio` connector, and only with the command the person was shown.
- **Guides.** `connector_guides` holds the steps the phone shows inside the app, by id: one per service
  (`google_calendar`, `google_drive`, `gmail`, `github.token`, `github.own_client`, `home_assistant.token`, `notion`,
  `slack`) and one per kind (`sign_in`, `own_client`, `token`, `headers`, `env`). `guide_for` picks the service's own for
  that way, then the service's, then the kind's. A step may open a page and may let the person copy one of this server's
  addresses (`copy_value`, such as `callback_url`), filled in from `public_url`. `suggest_connector` (given to Medra) shows
  a `connector_offer` card that opens the phone's add panel at that entry; the prompt has one line about it
  (`prompts.connector_suggest`).
- **Prompt.** An agent that has a connector's tools is told the names of the services in one line (`prompts.connectors`).

| Endpoint | What it does |
| --- | --- |
| `GET /connectors` | Each connector: `name, title, kind, transport, enabled, state, error, reason, since, agents, tools [{name, title, effect, choice, chosen, new, destructive}], secrets [{name, set}], signs_in, signed_in, added, catalog, registry, setup {kind, alternatives, fields [{name, label, about, secret, required, default, choices, placeholder, set, value}], guide, callback_url, can_keep}`. Never a secret, a token, a command or an address. |
| `POST /connectors/{name}/setup` | `{"values": {field: value \| null}, "setup"?: kind, "forget"?: bool}`: keeps them encrypted, checks them by connecting, and answers with the connector as it is then. 422 with why for a value that does not fit, or without the key. |
| `POST /connectors/{name}` | `{"enabled": bool, "agents": [...]}`, either or both; answers with the connector as it is after the change. |
| `POST /connectors/{name}/reconnect` | Starts it again now. |
| `POST /connectors/{name}/tools/{tool}` | `{"choice": "allow" \| "ask" \| "deny" \| null}` for every agent; null goes back to the tool's hints. Answers with the connector. |
| `POST /connectors/{name}/sign-in` | `{"url": ..., "connector": {...}}`: the page to open in the browser, or `url: null` when it connected without one. 409 with why when it cannot start (no HTTPS `public_url`, no key). |
| `POST /connectors/{name}/sign-out` | Revokes and forgets the tokens; answers with the connector. |
| `GET /connectors/catalog?q=&limit=` | The catalog's entries that match `q`, best first: Medra's own (`source: medra`) then the registry's (`source: registry`), each with `added`, `setup`, `alternatives`, `fields`, `guide`, and a `stdio` one with its whole `command`. |
| `POST /connectors` | `{"catalog": id, "url"?, "command"?}`, `{"registry": name}` or `{"url", "title"?}`, each with `"values"?` and `"setup"?`; values that do not fit are refused before anything is added. Answers with the new connector. |
| `DELETE /connectors/{name}` | Removes one added from the phone, after revoking its sign-in. |
| `GET /connectors/oauth/callback` | No device token: where a service sends the person back. Only a state the server is waiting for goes on. |
| `GET /connectors/oauth/client.json` | No device token: this server's Client ID Metadata Document. |

## Apps and widgets

An app is a small screen made from a template, with its data in its own store on the server. An agent makes it when the person asks ("hazme una app para...") or offers it when it sees a habit. A widget is a smaller screen of the same app. Nothing is made from nothing: the model picks a template and names its params, and the screen is the template's own program.

**Templates** are the JSON files in `apps/`. The ones that keep records are `tracker` (a value with a date: water, weight, mood), `checklist` (items to tick), `counter` (the habit: today's count and a streak) and `countdown` (days to a date). Two are live and read their data by themselves (see [Live apps](#live-apps)): `weather` and `live`. A template holds:

- `params`, what the person names: each has a `label`, a `kind` (`text`, `number`, `choice` or `date`), a `default` and a `hint` that tells the model what goes in it. The first param is what the app is about, and it becomes the app's name, capitalised and without a leading article ("la lista de la compra" is "Lista de la compra"). A tracker has a plural `unit` and a singular `unit_one`; a param with `singular_of` is worked out from the plural when nobody named it ("vasos" gives "vaso").
- `reads`, `keeps` and `unlocks`: the chips and lines an offer shows ("Its own data", "Stays here", "Your streak").
- `entry`, the typed fields of the app's records (`date`, `number`, `text`, `check`, `time`), and the line those records had in a note before the store, such as `- {date}: {value}`. The line is used only to move an old note in and to write one back (see below).
- `screen` and `widget`, OpenUI Lang programs with placeholders: `{{param.x}}` for what the person named, `{{data.x}}` for the figures worked out from the records, `{{text.x}}` for the fixed words (English and Spanish, chosen by the app's `language`), `{{app.name}}` and `{{app.id}}`. Each placeholder is written as a literal, so a name with quotes in it cannot break the program. A title on screen is `{{app.name}}`, never a bare param. A template's widget says what it means and the phone lays it out with the widget template of the app's sector: the first Ring or Stat is the key figure, a Text the line under it, a Stat after it a second figure, Bars or Line the week, a Checklist the next items and a Button the quick log. A widget the app maker writes for an app is free, made of the same pieces and parts as a screen and started from a base template per size (one row, 2 by 2, 4 by 2, 4 by 4; the sizes it is checked at are `app_maker_widget_sizes` and the templates' breakpoints `app_maker_widget_breakpoints`, filled in when `skill_read` gives them); Medra's home draws it live and other launchers get the sector snapshot (`services/skills/app-maker/references/widgets.md`). `GET /apps/{id}` says which with `widget_written`.
- `variants`, other programs by name, picked by the view: a tracker with no goal uses `no_goal`, which shows the day's figure instead of an empty ring.
- `locales`, the template's words outside the screen in another language: its name, the offer's chips, the labels of the question card and the form, and text defaults ("Agua" for "Water").
- `view`, the name of the code in `src/medra/apps/views.py` that turns entries into figures (sums, streaks, days left). A live template's view is `weather` (`src/medra/apps/weather.py`) or `live`, and it has no `entry` or `inputs`.

A screen shows a number as a shape (a ring, bars, a stat). Figures agree with their number ("1 vaso", "2 vasos", "1 semana y 1 día"), decimals and dates follow the language ("1,5", "18 oct", "hoy"), with the words in the `app_words` setting (`src/medra/apps/words.py`). A test fills every template and every variant with its defaults, with data and with awkward names, and reads each program with the library's own reader. A new template is a new file there; a new kind of figure is a new view.

**The store.** Each app keeps its records in its own file, `apps_dir/data/<store>.json` (`src/medra/apps/store.py`): the fields it declares and its records, oldest first, as typed values (a date, a number, a text, a check, a time). The file is written whole to a temporary file and renamed, one write at a time per app. A value that is not its field's kind is refused with words the model can correct its call from. The fields are the template's entry plus any the app's own screen adds (`fields` on the app, always optional, set by the app maker with `app_params`); a field the template has cannot be declared again. `app_store_max_bytes` caps one store, and a full one refuses more and keeps what it has. Each app ever made gets its own store key, so an app made again under the same id never reads the old one's data.

**The one data API.** `AppBook` (`src/medra/apps/book.py`) is the only way to an app's data: the phone's form (`POST /apps/{id}/entries`), a part's bridge (`POST /apps/{id}/tools/app_data`), any agent's `app_data`, widgets, summaries and the app maker's scratch copy all go through `get`, `append`, `records` and `copy_into`. A test runs every way in and out over every template, with and without an agent-made screen and fields.

**Moving old notes in.** Apps made before the store kept their records as lines in a Markdown note (`App - Water`). When the server starts (and the first time such an app is read), `src/medra/apps/migrate.py` moves each one: a copy of the app's file and its note goes to `apps_dir/migrated/<id>/`, the note's lines are read as the app always read them (forgiving: headings, sentences and broken lines are skipped and counted in `migration.json`), a new store is written and read back, and only when it holds the same records does the app's file name it. Any failure takes the new store away and leaves the app on its note, which the next start tries again; a read meanwhile is a 503. Then, with `app_migrated_notes = "move"`, the note leaves the notes, and only if it is byte for byte the copy. The app keeps its note's name (`note` in the row), so the phone sees the same app. Once, after that, `clean_old_notes` deletes the old notes left behind (one changed after its copy, kept with `keep`, or of an app that is gone) where nothing is lost: the app's store holds every entry of the note, or the app is gone. A note with a line its store does not have stays, and so does one no app is known to have kept. Each note deleted is copied to `apps_dir/migrated/<id>/note-deleted.md`, and what was deleted and kept is logged and written to `apps_dir/migrated/old-notes.json`, which marks the run done (`app_old_notes_delete` turns it off). `python -m medra.apps.migrate revert [app]` writes each store back into a note in the old line format and the app's file in the shape the server before the store reads; `run` moves them by hand.

**The book** keeps one small file per app in `apps_dir` (`data/apps`): its template, params, language, whether it has a widget, whether it is paused, its store, and its latest conversation with Medra. Pausing keeps everything and refuses new entries. Deleting an app moves its store to `apps_dir/deleted` (`app_keep_deleted_data`); notes stay, since they are the person's.

**Agents and an app.** Each of the person's agents has a level in each app: `none` (it does not see the app), `read`, or `change` (read and change its data: an entry, undo, params, the reminder). One rule decides every call that reaches an app, for every caller (`src/medra/apps/reach.py`, called through each tool's `owner` from `registry.decide_entry`), with a table test over every kind of caller, level and action: with the level the call needs, the agent acts without asking; without it, the call asks with the normal question card, which offers "just this time", "always in Agua" (`ask_always`, which raises the agent's level in that app and keeps it) and "no". Medra has `change` on every app (`core_agent_apps`); a hire has the apps given when it was hired (`hired_agent_given_level` for a list of ids) and `none` on the rest (`hired_agent_apps`). The levels are kept per agent in `agents_dir/apps/<id>.json` (`src/medra/apps/access.py`): the ones the person set, and the default for every other app, including apps made later. Changing the app itself (`change_app`) is not a level: its plan card is where the person sees what will be built, so the agent's own grants decide it. An app's own part reaches its own data under its own grants, and reads another app's only as described below; an agent that is not the person's (the app maker's helpers) follows its own grants. Data from before levels is moved once when the server starts: an app an agent reached is `change` where the app's menu said "go ahead" and `read` where it said ask, an app it did not reach is `none`, and Medra keeps the new default where the person had said nothing.

**A setting or a build.** One route decides how a change to an app is made (`src/medra/apps/settle.py`, with a table test over every kind of change). A setting (a param of its template, its name, its icon, its widget on or off, its colour) is applied at once by `app_data` with action `set`, such as `{"goal": 2500, "color": "green"}`: `AppBook.change` checks all of it first, writes it in one go and reads the app back, and a change the app would not show is undone and refused. Anything else is not a setting, and the answer sends the agent to `change_app`, which plans and builds it. A colour counts as a setting only for an app whose screen draws in its own colour (a part that reads `--data`). `GET /apps/{id}` and the list send the app's colour as `color: {name, light, dark}`; the phone and the maker's renders set it as the parts' `--data`.

**Medra inside an app.** An app has no agent of its own. The face in its top bar opens Medra (the person's general agent, with its profile, memory, connectors and grants) in an ordinary conversation over the app: `POST /runs {app}`. `with_app` adds a few lines to its instructions (`app_context`, with `app_context_can`): the app's name and id, what it is, its figures as `app_data` reads them, and what Medra can do there at its level (read and log with `app_data`, only read, change it with `change_app`), or, with no access, no figures and a line saying that reading asks first.

**Versions.** Every change of an app's screen keeps a version (`src/medra/apps/versions.py`): the app made or copied, a maker's build, a screen or widget screen of its own, new fields, a rollback. A setting changed by itself (a goal, a reminder, the name, the icon, the colour, the widget on or off) is not a version; inside a maker's build it is part of the build's one version. A version keeps its look and manifest (the screen with its free-form parts written in, the widget, params, name, icon, colour, the tools its parts declare and the fields its records add), the time, who made it (`{"kind": "maker"}`, `{"kind": "person"}` or `{"kind": "agent", "id": "general"}`) and a one-line summary in the app's language ("Pantalla nueva", "Vuelta a la versión 3", or the maker's own words). A version never holds the data, so rolling back the look keeps every entry; whether the app is paused, its conversation and the person's answers for its tools stay as they are too. `AppBook` keeps one at the end of each verified change, a maker delivery is one version however many calls it makes (`one_version`), and a rollback is read back like any change and is a version itself, so it can be undone. An app from before versions gets its earlier look as "Como estaba antes" with its first change. They are kept in `apps_dir/versions/<id>.json`, the newest `app_versions_keep`, and go to `apps_dir/deleted/versions` with a deleted app's data.

**Copies.** `AppBook.duplicate` makes a new app with a new id and a copy's name in the person's language ("Agua (copia)", then "Agua (copia 2)", from `app_words`), the same look, params and tools, and a store of its own. Its records come only when asked (`data: true`, or `app_copy_data`); otherwise it starts as a new app of its kind does. The copy keeps the person's answers for the original's tools (each host, each app it reads or writes to, allowed or refused), so it asks nothing the original did not; a grant on the original's own data is left out, since the copy has its own.

**One app reading another, or writing to it.** An app's free-form parts may read the data of another of the person's apps. They declare it as `app:<id>` among their tools (at most `app_reads_max`) and call `medra.tools.call("app_data", {app: "<id>", action: "read"})`, which gives that app's figures and latest entries as `app_data` read does. The person's answer is a grant of the reading app for `app:<id>`, kept and asked about exactly as a host's (`POST /apps/{id}/grants`); until it is `allow`, the call is a 403 (`permission: ask`, `tool: app:<id>`) and nothing of the other app reaches the part. Adding, undoing or setting anything in another app needs its own declaration, `app:<id>:write`, and its own grant for that same key: a yes to reading never answers for writing. Without the declaration it is a 403 `deny`; declared and not granted yet, a 403 `ask` with `tool: app:<id>:write`. `GET /apps/{id}` lists them as `reads` and `writes: [{app, name, tool, permission}]`. The planner proposes a read when another app already keeps the figures, and the builder's checks refuse an `app:` that is not one of the person's apps.

**Endpoints.** All need the token when one is set, as `/chat` does. They answer 404 with `apps_enabled` off.

| Call | What it does |
| --- | --- |
| `GET /app-templates?language=es` | The templates: `id`, `name`, `icon`, `description`, `params` (with `options` for a choice), `reads`, `keeps`, `unlocks`, `languages`; names, labels and chips in `language` where the template has them. |
| `GET /apps` | The person's apps, each with `kind: "app"` so a client can show them in one list with agents and skills: `id`, `name`, `icon`, `template`, `template_name`, `description`, `state` (`active` or `paused`), `widget`, `note` (the note it kept its data in before the store, or empty), `store`, `created`. |
| `POST /apps` | `{template, params, widget, language}` makes one and returns it as `GET /apps/{id}` does. 400 for an unknown template or a param that cannot be what it should; 409 past `max_apps`. |
| `GET /apps/{id}` | The listing row plus `params`, `lang`, `inputs`, `fields`, `program`, `widget_program`, `data`, `tools`, `grants`, `reads` and `conversation` (the latest conversation with Medra opened from inside it). |
| `POST /apps/{id}/params` | `{params}` changes only the params named (a goal, a unit), checked as when the app is made; a name the template does not have is a 400 that lists the ones it has. The id and the data stay; a new subject renames the app. |
| `POST /apps/{id}/entries` | `{values}` writes what the person logged and returns the app as it is now. The values by template: tracker `{value, date?}`, habit `{value?, date?}` (one by default), countdown `{date}`, checklist `{item}` and/or `{ticked: [texts]}` (only the items whose state changed are written). 409 when paused. |
| `POST /apps/{id}/refresh` | A live app's screen made again now (see Live apps). A note app comes back as it is. |
| `POST /apps/{id}/state` | `{paused?, widget?}` pauses or resumes, adds or removes the widget. |
| `DELETE /apps/{id}` | Deletes the app; its data and its versions go to `apps_dir/deleted`. |
| `GET /apps/{id}/versions` | `{versions, keep}`: its versions, newest first, each `{n, at, by, summary, current, name, icon, own_screen, widget}`; `current` is the one it shows. `by` is null for the look it had before versions. |
| `POST /apps/{id}/versions/{n}/restore` | Takes the app back to version `n`'s look and returns the app as `GET /apps/{id}` does. Its data stays. The rollback is a new version. 404 for a version it does not have; 409 when the app would not show it, with nothing changed. |
| `POST /apps/{id}/copy` | `{data?, language?}` makes a copy and returns it as `GET /apps/{id}` does: a new id, a copy's name in `language` (the app's when left out), its records only when `data` is true (`app_copy_data` when left out). 409 past `max_apps`. Its `grants` are the original's. |
| `POST /apps/{id}/grants` | `{tool, permission}`: the person's answer for one tool its parts declare (`network:<host>`, `app:<id>` to read another app, or `app:<id>:write` to write to it), `allow` or `deny`, or no permission to forget it. 400 for a tool it does not declare. |
| `GET /apps/{id}/tools` | The tools its parts may use with the permission each call gets now; an `app:<id>` read (effect `read`) and an `app:<id>:write` (effect `write`) come with the other app's name as their title. |
| `POST /apps/offers/decline` | `{template, params}`: the person said Not now to an offer. It is remembered. |

`program` and `widget_program` are filled OpenUI Lang, ready to draw, and they are worked out again on every read, so they show the data as it is now. `data` is `{entries, ignored_lines, summary}`: `entries` are the latest `app_entries_returned` records (`date` as `YYYY-MM-DD`), and `summary` holds the figures the program uses. `inputs` lists what to ask the person when they log (`name`, `label`, `kind`, `default`) for a client that draws its own form.

OpenUI Lang has no action that calls an endpoint, so a screen's button is `@ToAssistant(message, {app: "<id>", entry: {...}})`: the message plus a context that names the app and the entry. A client that knows the app should post that `entry` as `{values: ...}` to `/apps/{id}/entries` and redraw from the answer, and not send the message to the model. A client that does not will send it to the model, which sees the message and the context.

**Tools.** The general agent has three. Their descriptions list every param of every template with its hint and options, and a goal is set only when the person said one. They tell the model to pick a note template when the person logs something, `weather` for the weather of a place and `live` for anything else, so a request for an app or a widget never ends in "I cannot". A call that breaks the schema, names a param the template does not have or gives a choice a value it does not take goes back to the model with what it can use, before the person is asked, so a corrected call asks once.

- `app_offer(template, params, why, language)` is a read, so it needs no approval. It creates nothing. It validates the params, and if the person already has an app about the same thing, or turned the offer down, it tells the model and shows nothing. Otherwise the turn ends with an `offer` event, just before `done`, with its chips in the person's language and `why` as its own sentence. The model is told not to mention the card, so the words around it still read right once it is closed. Two identical offers in a turn show once.
- `app_make(template, params, language, widget?)` is a write, so it asks first like any write (`approval_seconds`). The question is in the person's language: "Crear una app" and "Plantilla: Seguimiento · Qué: Agua · Unidad: vasos". It makes the app, unless one about the same thing exists, and tells the model what it made. A No is remembered as a declined offer. `widget` is for "ponme un widget de X": the app is made with its widget, and if the person already has that app, its widget is turned on and nothing else is made or asked. The phone puts the widget on the home screen from the app's page.
- `app_update(app, params)` changes an app the person has, by its name or id ("cambia la meta a 10"). It asks first, with the change: "Agua · Meta al día: 8 vasos → 10 vasos".

Three more reach an app's history and copies (`src/medra/tools/app_history.py`), and the general agent has them:

- `app_versions(app)` lists its versions as the endpoint does. A read, decided by the agent's level in the app.
- `app_rollback(app, version)` takes it back to a version's look and keeps its data. Its permission is decided like `change_app`'s (the agent's own grants; Medra has it allowed), and the question names the version's summary.
- `app_copy(app, data?, language?)` makes a copy. Decided like `make_app`; one that takes the records of an app the agent may not read asks first.

The `offer` event is a server-sent event shaped like `ask`: `{"type": "offer", "text": "<JSON>"}`, where the JSON is

```
{"type": "offer", "id": "offer-tracker-agua", "kind": "app", "title": "Seguimiento: Agua", "name": "Agua",
 "reads": ["Sus propios datos"], "keeps": ["Se queda aquí"], "unlocks": ["Cuánto llevas hoy, y tu meta si la pones", ...],
 "template": "tracker", "params": {"what": "Agua", "unit": "vasos", "unit_one": "vaso", "goal": 0, "mode": "total"},
 "why": "You count your water most days.", "language": "es"}
```

`params` are already checked and complete. The card's two answers are plain calls: Make it is `POST /apps` with `template`, `params` and `language`; Not now is `POST /apps/offers/decline` with `template` and `params`. A declined offer is kept in `data/apps/declined.json` (the latest `app_offers_remembered`) and is not offered again, also when the model words the subject differently if a word of it starts the same way ("correr", "salidas a correr"). It still does not catch a synonym. If the person asks for the app in words, `app_make` does not look at that list. The model is also told today's date, since a countdown to "Navidad" needs a year.

| Setting | Default |
| --- | --- |
| `apps_enabled` | `true` |
| `app_templates_dir` | `services/apps` |
| `apps_dir` | `data/apps` |
| `app_store_max_bytes`, `app_keep_deleted_data` | `2000000`, `true` |
| `app_versions_keep`, `app_version_summary_chars` | `30` (0 keeps none), `120` |
| `app_copy_data` | `false` (a copy starts empty unless asked) |
| `app_reads_max` | `4` (other apps one app's parts may read) |
| `app_migrate_notes`, `app_migrated_notes`, `app_old_notes_delete` | `true`, `move`, `true` |
| `core_agent_apps`, `hired_agent_apps`, `hired_agent_given_level` | `change`, `none`, `change` (`"all"` from before reads as `change`) |
| `app_context`, `app_context_can`, `app_data_entries_told` | short guidance about the app Medra was opened from, `20` |
| `app_colors`, `app_color_default` | the colours an app can take, light and dark with their names (blue, teal, green, gold, orange, coral, pink, grey; never a violet), `blue` |
| `app_icons`, `app_setting_labels` | the icons an app can be given, and how the question card names its own settings |
| `app_default_language` | `en` (the app's words fall back to English) |
| `app_words` | per language: decimal point, month names, date patterns, "today" and "yesterday", the question card's words, the articles dropped from a name (`en` and `es`) |
| `max_apps` | `50` (0 is no limit) |
| `app_max_param_chars`, `app_max_list_chars`, `app_max_entry_chars` | `80`, `600`, `200` |
| `app_max_entries` | `5000` |
| `app_entries_returned` | `100` |
| `app_chart_days` | `7` |
| `app_offers_remembered` | `200` |
| `prompts.today` | the sentence that tells the model the date |

## Making an app: the planner and the builder

The general agent does not make apps itself. It calls `make_app` (`{request, language}`) or `change_app` (`{app, request}`)
with the person's request, and the pipeline in `src/medra/maker/agent.py` runs two roles in order, each its own agent with
its own manifest, model, steps and limits (docs/DECISIONS.md):

1. **The planner** (`agents/sub/app-planner.json`, `maker/planner.py`) reads what Medra knows (`apps_list`, the notes, the
   last exchanges of the conversation), asks the person only what is theirs to decide with `ask_person`, and writes a
   short plan with `plan_write`. It changes nothing. The plan is shown for approval when `app_plan` is `always`, or, with
   `when_missing`, when the planner asked anything or lists something big it decided alone (`assumed`); otherwise it goes
   straight to the builder. The plan card's answers are build, build and show each step, and keep planning (with a note),
   which goes back to the planner; the person may edit the plan's text first.
2. **The builder** (the app maker below) builds the approved plan, which it gets after the request. It never asks the
   person: `ask_person` is not among its tools and refuses while it builds. A doubt that would change the app goes back
   to the planner with `ask_planner` (at most `app_builder_max_doubts`), and the planner may ask.

`app_plan = "never"` leaves the planner out. `make_app` and `change_app` are allowed for the general agent without a
permission question: the person asked in words, and the planner's cards are where they decide.

`ask_person` is a general tool any agent can be granted, shaped like Claude Code's AskUserQuestion: 1 to
`ask_max_questions` questions, each with a `header` of at most `ask_header_chars`, the `question`, `ask_min_options` to
`ask_max_options` options (`label`, `description`, and `preview` only when `ask_previews` is on), and `multiSelect`. The
recommended option goes first, its label ending in the mark of `ask_recommended`; the card sends the label without it and
`recommended: true`. A call out of shape goes back to the model before the person sees anything. The phone adds "Other"
for the person's own words and "Make it your way", after which the planner may not ask again.

A card waits as a permission question does (`harness/asking.py`): an `ask` event with a `kind` (`questions` or `plan`),
`title` and `detail` (so the notification "Medra is asking you" says what it asks), and the card's own fields; the
answer comes on `POST /approve` as `{id, answer}` (`{answers: [{header, chosen, other}], your_way}` or
`{choice: build|build_steps|replan, plan, note}`) and goes into the log as `answered` with `{id, kind, allow, answer}`.
An approved plan also adds `plan_approved` (`{subject, name}`), which the titler reads to name the conversation.
It waits up to `run_approval_seconds`, across disconnects, and a turn no one follows (`/chat`) cannot ask: the model is told
to decide with the recommended options. Inside a job the events carry `parent`, like the job's steps.

**Phone actions** (`tools/phone.py`) go to the phone the same way. A `phone_*` tool, once its permission allows it, puts
an `ask` with `kind: phone`, `action` (`open_app`, `alarm`, `timer`, `event`, `map`, `share`, `dial`, `email`, `sms`,
`url` or `settings`), `params` (the call's fields) and `title` (what it does, in the conversation's language: "Poner una
alarma a las 7:00 «Gimnasio»"). The phone performs it while the conversation is on screen, after `GET /approve/{id}`
says `{waiting: true}`, and answers `POST /approve {id, answer: {done, app?, why?, name?, candidates?, error?}}`. `why`
is `no_app`, `no_match`, `several`, `not_shown` or `failed`. The model is told it is done only when `done` is true, which
the phone says only once another app's screen came up; what it is told for each result is `phone_actions.told`.

`open_app` also carries `target`: `{kind: "medra", id, name}` when the name is the whole name of one of the person's
apps in Medra ("abre Agua"), which the phone opens inside Medra the way it opens any of them, or `{kind: "installed"}`.
One of theirs wins over an installed app with the same name (`phone_actions.own_apps`).

**Away, an action waits.** Every phone action carries `until`. The call waits `phone_actions.answer_seconds` (30) for the
phone; with no answer the action stays in a queue (`phone_actions.dir/queue.json`), the agent is told it waits, and the
person gets a notification (`from: phone_queued`) that opens the conversation. The phone does it as soon as it can and
reports on `POST /approve` as usual; that late report is kept in the log as `answered` with `late: true`. `until` is
`phone_actions.queue_minutes` (120) from the call, and never past the action's own time (an alarm that does not repeat
rings at its next hour and minute; an event starts). Past it, the action is dropped and its question closed in the log as
`expired`. A phone action whose permission is Preguntar and whose question is still unanswered after `answer_seconds`
sends a notification that asks (`from: phone_ask`). Both go through `decide_notice` (the switch, the agent's mute, the
quiet hours). Nunca refuses before anything goes to the phone.

| Endpoint | What it does |
| --- | --- |
| `GET /phone/actions` | `{actions}`: what waits for the phone, oldest first, each `{id, conversation, run, agent, action, params, title, target, until, at, language}`. Expired ones are closed first. |
| `GET /approve/{id}` | `{waiting}`: true while a turn waits on it or it waits in the queue. |

| Setting | Default |
| --- | --- |
| `app_plan` | `when_missing` (`always`, `when_missing`, `never`) |
| `app_plan_max_questions` | `4` in all, for one app |
| `app_planner_agent`, `app_planner_model` | `services/agents/sub/app-planner.json`, `default` |
| `app_planner_max_steps`, `app_planner_history_turns` | `10`, `6` |
| `app_plan_max_chars` | `1500` |
| `app_builder_max_doubts` | `2` |
| `ask_max_questions`, `ask_min_options`, `ask_max_options` | `4`, `2`, `4` |
| `ask_header_chars`, `ask_label_chars` | `12`, `40` |
| `ask_previews` | `false` |
| `ask_recommended` | `(Recommended)`, `(Recomendado)` by language |
| `prompts.app_planner_*`, `prompts.ask_*`, `prompts.plan_*` | what each role and the tools tell the model |

## The app maker (the builder)

A job works on a scratch copy of its one app in `app_maker_dir/<job>/` (the app's file, its data and its live snapshot),
read through an `AppBook` of its own, so nothing it tries reaches the person's data or another app. Its tools take no app:

| Tool | What it does |
| --- | --- |
| `app_new` | Starts a new app from a template, in the copy |
| `app_read` | The app (template, params, the placeholders it may use, its screen and widget), a part, the screen, the widget or its data |
| `app_write`, `app_patch` | Writes a whole file or replaces one exact piece of it: the screen (with `{{part.<name>}}` for each free-form part), a part's HTML, the widget |
| `app_params`, `app_tools` | Its params and widget switch; the `network:<host>` its parts reach |
| `app_check` | The library's reader on the screen and the widget, the walls on each part, the declared tools, whether the widget shows anything beyond a label, and an estimate of whether its figures fit |
| `app_look` | Renders the screen at `app_maker_width_dp` and the widget, drawn with the same pieces and parts in a box of each of `app_maker_widget_sizes`, light and dark, and reports what was measured (a widget with text past its edge or cut, or showing nothing beyond a label, stops delivery); a model with `vision` also gets the pictures |
| `app_try` | `app_data` calls on the copy (add, undo, params, reminder), then runs each part with the given taps and replays what it sent through the bridge |
| `app_deliver` | Saves into the person's apps through `create`, `update`, `set_screen` and `set_widget`; refused unless the current version passed `app_check`, was looked at, and the look found nothing that stops it |

What stops delivery from a look by default (`maker/tools.py`, `measured`; each check has its setting, below): text in a part below 4.5:1 contrast (3:1 from 20 px) once its own alpha and its ancestors' opacity are
counted, a script error in a part, a page that scrolls sideways at 360 dp, and, with `app_maker_text_cut = "block"` (the
default), text in a part that is cut or drawn over other text. Cut means the glyphs of a text reach past the part's own
height (the phone gives a box part exactly the height it asks for and does not scroll it) or past a box with `overflow:
hidden` or `clip` above it; a box that scrolls does not cut. Drawn over means two texts, neither inside the other, whose
glyph boxes cover more than a quarter of the smaller one. The case that brought it: after a change, Agua's week chart
kept a part height of 124 dp, too short for its bars and day letters, and the letters lost their bottom on the phone
and in the builder's own renders, while nothing measured it (`tests/fixtures/agua_week_part.html`).

Renders use a headless Chromium found by `app_maker_browsers` (the system's or Playwright's), run as a command. The
image in `deploy/Dockerfile` installs Debian's `chromium` with `fonts-dejavu-core` and a `medra-chromium` wrapper that
runs it without Chromium's own sandbox, which needs user namespaces Docker does not give: the container is the boundary.
That adds about 1 GB to the image on disk (279 MB compressed: 574 MB to 1.58 GB). With no browser,
`app_look` says so and the maker judges from the checks. Free-form parts run in the real shell
(`packages/contract/sandbox/`) behind a stand-in host that answers from the copy's data and records every call and
error; catalogue pieces are drawn by `maker/pieces.py`, an approximation of the phone's pieces from the tree the reader
prints (`tree` and `state` in its verdict). Renders are offline unless `app_maker_render_network` is on.

When the calling turn is a run, each role's work is a run inside it: its `status` events go into the conversation's log
with their own `run` and `parent` set to the calling run, after a `work_start` that opens it (`{role, title}`, `title`
being the call's own status line, so a client reading the log from any point hangs the role's steps, questions and end
on the call by run id), and a `work_end` event closes it (`{ok, role: "planner", shown,
asked}` and `{ok, role: "builder", app, steps, why}`, where `steps` says the person asked to see each step and `why` is
`null` for an app delivered, or what stopped it: `steps`, `timeout`, `error` or `not_delivered`). A client that does not
know `parent` shows them as plain steps. When `app_maker_steps_warning` steps are left the builder is told, so it delivers
what works before they run out, and a build that delivers nothing tells the calling agent what failed
(`prompts.app_maker_failed`) and to offer to try again rather than try again on its own.

| Setting | Default |
| --- | --- |
| `app_maker_enabled` | `true` |
| `app_maker_agent` | `services/agents/sub/app-maker.json` |
| `app_maker_model` | `default` |
| `app_maker_max_steps` | `30` |
| `app_maker_steps_warning` | `5` |
| `app_maker_timeout_seconds` | `900` |
| `app_maker_look` | `true` |
| `app_maker_skill`, `app_maker_sector_guide` | `app-maker`, `references/sectors.md` |
| `app_maker_dir`, `app_maker_keep_jobs` | `data/maker`, `20` |
| `app_maker_browsers`, `app_maker_browser_args` | Chromium names and Playwright's paths; none |
| `app_maker_width_dp`, `app_maker_height_dp`, `app_maker_scale` | `360`, `780`, `2` |
| `app_maker_widget_sizes` | small 170×170, medium 350×170, large 350×350 |
| `app_maker_render_wait_ms`, `app_maker_render_timeout_seconds` | `1500`, `30` |
| `app_maker_render_network` | `false` |
| `models.<name>.vision` | `false` |
| `app_maker_themes` | `light`, `dark` (the first is the one `app_try` runs in) |
| `app_maker_measure.*` | the checks' thresholds, below |
| `app_maker_limits.*` | the size of the planner's and the builder's tool arguments, and how much their answers list |

### Changing the builder

Everything the planner and the builder use is a setting or a file on the server. Nothing needs a code change.

| What | Where it lives | From the phone |
| --- | --- | --- |
| Their models | `app_planner_model`, `app_maker_model`; the Models screen (roles `app_planner`, `app_builder`) | Yes, on Models |
| Their instructions | `agents/sub/app-planner.json` and `agents/sub/app-maker.json` (`instructions`), or other files named by `app_planner_agent` and `app_maker_agent` | Shown, changed on the server |
| The guide | The `app-maker` skill in `skills/app-maker/` (`SKILL.md`, `references/sectors.md`, `layouts.md`, `widgets.md`, `bridge.md`). A skill of the same name in `adapting.skills_dir` (`data/skills/app-maker/`) replaces `SKILL.md` and keeps the shipped references it does not replace, so the guide can change without touching the repository. `app_maker_skill`, `app_maker_sector_guide` and `app_maker_layout_guide` name what is loaded | Changed on the server |
| What the job, the plan and the doubts say to the model | `prompts.app_maker_*`, `prompts.app_planner_*`, `prompts.app_builder_*`, `prompts.plan_*`, `prompts.ask_*` | Shown, changed on the server |
| What their tools answer and the faults the checks name | `prompts.app_maker_texts`, by key (the defaults are in `maker/words.py`) | Shown, changed on the server |
| The tools' descriptions | `prompts.app_maker_tools`, by tool name and `tool.argument`; `app_look`'s takes `{themes}` and `{width}` | Shown, changed on the server |
| The status line of each step | `app_maker_titles`, by tool name and language | Shown, changed on the server |
| Templates | One JSON file each in `app_templates_dir` (`services/apps/`), with their parts in `services/apps/parts/` | Changed on the server |
| Kinds of app | `app_kinds` | Shown, changed on the server |
| Questions and the plan | `app_plan`, `app_plan_max_questions`, `ask_*` | Yes |
| Which checks stop delivery | One setting per check, each `block`, `warn` or `off` (below) | Yes |
| Thresholds | `app_maker_measure.*`, `app_generic_threshold` | Yes |
| Limits | `app_maker_max_steps`, `app_maker_timeout_seconds`, `app_planner_max_steps`, `app_builder_max_doubts`, `app_plan_max_chars`, `app_maker_limits.*` | Yes |
| Renders | `app_maker_look`, `app_maker_width_dp`, `app_maker_height_dp`, `app_maker_scale`, `app_maker_render_*` | Yes, but for the browser and its flags |
| Colours an app may take | `app_colors`, `app_color_default` | The default only |
| The parts' look (colours, sizes, the motion curve and timing) | `packages/contract/sandbox/medra.css`. The phone builds it into the app, so a change reaches the phone with the next build; the builder's renders read it at once, including the grounds the contrast is measured on | No |
| Pictures | `app_pictures_check`, `app_picture_placeholders`, `app_picture_max_bytes`, `image_find_*` | The switches and numbers |

A text in `prompts.app_maker_texts`, `prompts.app_maker_tools` or `app_maker_titles` can be changed alone in
`medra.toml`; the others keep their defaults:

```toml
[prompts.app_maker_texts]
look_fine = "Nothing to fix was measured. Judge the pictures against the guide before you deliver."

[app_maker_titles.app_look]
en = "Looking at it"
es = "Mirándola"
```

A text with `{name}` gets that value filled in; write `{{` and `}}` for a brace. The phone's Ajustes → Avanzado lists
all of these with their values. It does not change prompts, lists, maps, paths or long texts: those are the rules in
`medra/overrides.py` (`access`), because a prompt is long text that is easy to break on a phone keyboard and a map holds
many values at once.

The checks, each through `maker/checks.py` (`split`), with a test over every check and rule:

| Check | Setting | Default |
| --- | --- | --- |
| A part that looks the same in light and dark | `app_maker_theme_ignored` | `warn` |
| Text cut by a part's height or a box, or drawn over other text | `app_maker_text_cut` | `block` |
| Text too faint to read | `app_maker_contrast_check` | `block` |
| A part's script error | `app_maker_script_check` | `block` |
| A screen that scrolls sideways | `app_maker_sideways_check` | `block` |
| An image slot with no picture | `app_pictures_check` | `block` |
| A screen too close to the generic skeleton or another app | `app_generic_check` | `block` |
| A widget that shows nothing beyond a label, a sentence in one of its figures (estimate), or text past its edge or cut at any size (render) | `app_maker_widget_fit_check` | `block` |

`warn` points a fault out without stopping delivery, and `off` leaves it out of what the builder is told. The walls on a
part, the library's reader and the declared tools always stop delivery: they keep the person safe, or the app would not
show.

| `app_maker_measure.` | Default |
| --- | --- |
| `contrast_min`, `contrast_large_min`, `large_text_px` | `4.5`, `3.0`, `20` |
| `overlap_share`, `overlap_boxes` | `0.25`, `300` |
| `items_listed`, `palette_samples` | `8`, `16` |
| `part_height_dp` | `240` (the phone's `SandboxLook.boxHeightDp`) |
| `tap_start_ms`, `tap_gap_ms` | `300`, `250` |
| `settle_ms` | `300` (fonts and pictures load, then every animation is brought to its end before the measure and the picture) |
| `max_screens` | `4` |
| `widget_char_share`, `widget_figure_px`, `widget_line_px`, `widget_padding_dp` | `0.56`, `20`, `12`, `32` (half of the padding is the phone's `WidgetSettings.livePaddingDp`) |
| `widget_label_texts` | `1` (a widget with no picture and this many texts or fewer shows nothing beyond a label) |

## Building apps from a coding agent (MCP)

A person can build and change their apps at the computer with the coding agent they already use (Claude Code, Cursor,
Codex) instead of the phone's app maker. The server answers MCP over Streamable HTTP at `mcp_server.path` (`/mcp`) on the
address it already has, wherever that is. It is off until `mcp_server.on` is set, in `medra.toml` or in Ajustes >
Avanzado, and the switch takes effect without a restart.

An agent is paired the way a phone is, with its own token and its own grants:

```bash
uv run python -m medra.pair --agent "Claude Code" --url https://medra.example.org
```

This prints the token once, the endpoint and the command that connects the agent. `--grants apps` or `--grants widgets`
limits what it may touch; by default it gets `mcp_server.grants` (both). A phone already paired can do the same with
`POST /devices/agents {"name", "grants"}`. The agent shows up in `GET /devices` (with `"kind": "agent"` and its grants)
and in `python -m medra.pair --list`, and `DELETE /devices/{id}` or `--revoke <id>` takes it back. Its token is only let
in at the MCP endpoint; the rest of the API refuses it, and a phone's token is refused at the endpoint.

To connect Claude Code:

```bash
claude mcp add --transport http medra https://medra.example.org/mcp --header "Authorization: Bearer <token>"
```

Any other MCP client takes the same URL and header, usually in a JSON config:

```json
{"mcpServers": {"medra": {"type": "http", "url": "https://medra.example.org/mcp", "headers": {"Authorization": "Bearer <token>"}}}}
```

The tools are the app maker's own (`medra/maker/tools.py`), wrapped by `medra/mcp_server.py`:

| Tool | What it does |
|---|---|
| `skill_read` | Reads the app-maker guide and its references, the same ones the maker loads. |
| `medra_list` | Lists the apps (and, once they exist, the standalone widgets) the agent's grants cover. |
| `copy_open`, `copy_close` | Opens a working copy of an app, or an empty one for a new app, and closes it. |
| `app_new`, `app_read`, `app_write`, `app_patch`, `app_params`, `app_icon`, `app_tools` | Start from a template; read and write the screen, each part, the widget and the params, on the copy. |
| `app_check` | The maker's checks. |
| `app_look` | Renders the screen and the widget at every size, light and dark, and answers with the measurements and each render as an MCP image. |
| `app_try` | Logs sample data and runs the parts, on the copy's data. |
| `app_deliver` | Publishes the copy as one version of the person's app, refused unless the current version passed the checks and was looked at. |
| `app_versions`, `app_rollback` | The published app's history, and going back to a version. |

Every tool but the first four takes the copy's id. A copy is a maker workspace in `mcp_server.copies_dir`, so nothing
reaches the person's app before `app_deliver`. After a delivery the copy carries on with the published app, so a second
delivery changes it instead of making another. An agent may keep `mcp_server.copies_max` copies open; opening one more
closes its oldest. Copies live in the server's memory and a restart closes them.

Every request is let in by `admit` (the token must belong to a paired agent) and every call is decided by `allowed`: a
call that touches an app needs the `apps` grant, one that touches a standalone widget needs `widgets`, and listing or
reading the guide needs either. `tests/test_mcp_server.py` runs every tool against every set of grants.

| Setting | Default |
|---|---|
| `mcp_server.on` | `false` |
| `mcp_server.path` | `/mcp` |
| `mcp_server.grants` | `["apps", "widgets"]` |
| `mcp_server.copies_dir`, `mcp_server.copies_max` | `data/mcp-copies`, `8` |
| `mcp_server.texts` | the instructions, the descriptions of the tools only MCP has, and its refusals |

## Live apps

A live app has no note and no entries: its data comes from a source that is read again when it gets old. A template says so with `"kind": "live"`. These ship:

- `weather` (params `place`, `units`: `celsius` or `fahrenheit`). It reads the same Open-Meteo forecast as the `weather_forecast` tool (`tools/weather.py`, `fetch_forecast`), with no model call. The screen is the template's own program: a Hero with the condition now, the day's temperature as a Line, today and tomorrow as rows with their rain, and one line that says whether it will rain. The widget is a Hero, the temperature now with the day's range as a Stat, and the rain as a second Stat. How a WMO code becomes words, an icon and a scene is the template's `conditions`; the figures are worked out in `apps/weather.py`. The forecast is kept as it came and the screen is filled again on every read.
- `live` (params `what`, a short name; `instruction`, what to show in the person's words, required from the model; `every`, minutes between two screens, 15 to 1440, 60 by default). The backend runs the agent in `app_live_agent` (`general`) with the standing prompt `prompts.live_app`. It answers with two OpenUI blocks, the screen and then the widget (one Stat with the figure that matters, at most one more). Both are read by the library's reader, and the faults go back to the model as in chat (`repair_attempts`). A screen that still has faults is not kept; a widget that has them, or has no Stat, is replaced by the template's own.
- The panel views, `sleep`, `workouts`, `code`, `home` and `correlations` (Sueño, Entrenos, Código, Casa, Correlaciones). They read the person's own figures with no model call, each through one rule in `apps/panel.py`: the nights Medra learned or imported, the visits that are workouts, commits from the GitHub connector for the repositories named in `repos`, the Home Assistant sensors chosen in `temperature`, `humidity` and `power`, and two comparisons over those. A source that cannot answer yet (no nights, no connector, no sensor chosen) gives the template's `waiting` screen with why. They are read again after `panel.refresh_minutes`, and `GET /panel/{view}` gives the same figures, with the app's params as the query.

A live run has nobody to answer a question, so it uses the day card's machinery (`proactive.quiet_turn`): only the tools in `app_live_tools` that the agent has, that do not write, and that the agent allows without asking. With the general agent as it ships, that is the notes, the weather and `web_search`. If the person's version of the agent asks before a search, the search is left out. The run stops after `app_live_max_rounds` tool rounds or `app_live_timeout_seconds`.

Each app keeps its last good result in `apps_dir/live/<id>.json` with `made_at`. A try that fails keeps that result and adds `failed_at` and `error`, so the person sees the last screen and when it was made. Opening the app does not try again until `app_live_retry_seconds` have passed since the failure. One run per app at a time: a second request waits and gets the same result. Changing the params (another place, another instruction) drops the kept result.

- `GET /apps/{id}` makes a new result first when the app is active and its result is missing or older than its interval (`app_weather_refresh_minutes` for the weather, `every` for a live screen). A live screen made this way takes a model call, so the request can take some seconds.
- `POST /apps/{id}/refresh` makes one now and returns the app. It is a 429 with `Retry-After` within `app_refresh_min_seconds` of the last forced refresh of that app. A note app is returned as it is.
- `POST /apps/{id}/entries` on a live app is a 409: it has no entries.
- With `app_refresh_schedule` on, the server looks every `app_schedule_minutes` for live apps that are due and refreshes the weather ones, which cost no model call. Live screens join only with `app_live_schedule` on.

A live app in `GET /apps/{id}` has `template_kind: "live"`, `note: ""`, no `inputs`, an `icon` that follows the weather for the weather, and a `live` block:

```
"live": {"source": "weather" | "agent", "every_minutes": 30, "updated_at": "2026-10-19T09:00:00+02:00",
         "updated_text": "Actualizado a las 09:00", "next_at": "2026-10-19T09:30:00+02:00", "stale": false,
         "failed": false, "failed_at": null, "error": null, "tools_used": ["notes_read"]}
```

`updated_text` is in the app's language ("Updated Oct 18 at 22:10" on another day), from `app_words`. `failed` is true when the latest try failed, and then the program is still the last good one. Until a first result exists, the program is the template's `unavailable` variant (the weather) or its own screen (a live screen), which says why. `GET /apps` rows carry `template_kind` too.

| Setting | Default |
| --- | --- |
| `app_weather_refresh_minutes` | `30` |
| `app_weather_rain_percent` | `50` (from this chance of rain on, the day is marked and the line says it will rain) |
| `app_weather_hour_step` | `3` (one temperature every three hours in the line) |
| `app_live_agent` | `general` |
| `app_live_tools` | `notes_list`, `notes_read`, `notes_search`, `weather_forecast`, `web_search` |
| `app_live_max_rounds` | `4` |
| `app_live_timeout_seconds` | `120` |
| `app_live_retry_seconds` | `300` |
| `app_refresh_min_seconds` | `30` (0 is no limit) |
| `app_refresh_schedule` | `true` (the weather only) |
| `app_live_schedule` | `false` (each live screen is a model call) |
| `app_schedule_minutes` | `5` |
| `prompts.live_app` | the standing prompt of a live screen's run |

## Evals

`uv run python -m evals.run [case name ...]` sends the conversations in `evals/cases.py` to the real model and checks each
reply with rules: words where words are enough, a screen where a screen helps, no claim of an action it cannot take, no list
markers in plain text, and a screen that OpenUI's reference reader accepts (`packages/library`, `npm run check`). Each case is
a conversation that once went wrong. It spends a few model calls, so it runs by hand after a change to a prompt, a piece
description or a tool, not on every test.

## Running safely

Each person runs their own server (`docs/SELF-HOSTING.md`). It spends the owner's model credit, so only paired phones get in.

- Pairing: `uv run python -m medra.pair --url https://<address>` prints a one-time code (ten minutes, `pair_code_minutes`)
  and a QR holding `medra://pair?url=...&code=...`. The app sends it to `POST /pair {code, device_name}` and gets a device
  token back, which it sends as `Authorization: Bearer <token>` from then on. The server keeps a SHA-256 of each token in
  `devices_file` and of the waiting code in `pairing_file`; five wrong codes void it (`pair_max_attempts`).
  `--list` and `--revoke <id>` manage the phones; `GET /devices`, `GET /devices/me` and `DELETE /devices/me|{id}` do the same over HTTP.
- Every endpoint except `GET /health` and `POST /pair` needs a device token, or the admin token (`MEDRA_AUTH_TOKEN` in `.env`,
  or `auth_token` in `medra.toml`). `auth_required = false` in `medra.toml` opens the server to whoever reaches it: only
  for development on your own machine.
- Bind to loopback: `uv run uvicorn medra.server:create_app --factory --host 127.0.0.1 --port 8000`, and put HTTPS in front
  of it (Tailscale serve, Cloudflare Tunnel or a reverse proxy).
- Development: the emulator reaches the computer's loopback at `10.0.2.2`, so a debug build on the emulator starts on
  `http://10.0.2.2:8000` with no pairing. With `auth_required` on, pair it like a phone:
  `uv run python -m medra.pair --url http://10.0.2.2:8000`. A real phone never talks to the development server: it pairs
  with the person's own server, so development data and real data never mix.

## The app's latest build

`GET /app/latest` describes the Android build the server offers, `{version_code, version_name, size, sha256, notes}`, and
`GET /app/latest.apk` sends it as `application/vnd.android.package-archive`. Both need a token like the rest. The APK is
`app_release_apk` (`data/app/medra.apk`) and its version file `app_release_info` (`data/app/medra.json`, with
`version_code`, `version_name` and `notes`); size and SHA-256 are worked out from the APK and remembered until it changes.
No file means 404, and `app_release_enabled = false` turns both off. `deploy/brainserver/deploy.sh` writes the two files.

## Agents working together, and steering

`delegate(agent, task, language?)` hands a task to another of the person's agents (`harness/delegation.py`). It works as
itself (its own model route `agent:<id>`, tools, grants, autonomy, connectors, profile and memory) in a run nested in the
turn: `work_start` (`{agent, name, icon, by, title, task}`; `title` is the few words the caller gave the task for the person to
read, `delegation.title_chars` at most), its steps and questions with `parent` set, and `work_end`
(`{agent, ok, said}`); the caller gets its answer (`delegation.result`) or why there is none. `refusal` is the one rule
for every target (off, not hired, a sub-agent, paused, itself, a loop, deeper than `delegation.max_depth`). Every turn's
agent with the tool is told who it can ask (`with_team`, `delegation.team`). Limits: `delegation.max_steps`,
`timeout_seconds`, `task_chars`.

`POST /conversations/{id}/steer` with `{"text": "..."}` gives the running turn a line the person wrote while it works,
and answers with its `id`: a `steer` event (`{id, text}`) under the run, read by every loop working for it at its next step
as `steering.note` (`harness/steering.py`); the first loop to read it logs `steer_read` (`{ids}`). Until then
`DELETE /conversations/{id}/steer/{steer}` takes it back (`steer_removed`); once read it is a 409. A line still waiting when
the turn ends is left so in the log, and the phone sends it as the next message. Nothing running is a 409, an empty line a
422, more than `steering.max_per_run` a 429. With `steering.rewrite_answer`, an answer being written
when the line came is written again. `offer_nudges(options)` puts a `nudges` event (`{options}`) in the log, at most
`steering.nudges_max` of `steering.nudge_chars` each.

## Adapting by itself

The system may change its own pieces under the person's setting (`src/medra/adapt`): add an agent, change an agent's
instructions, add a skill, change a skill. Each kind has the second dial of "everything is a setting", who may change it:
`fixed` (only the person), `propose` (an agent proposes, the person decides) or `adapt` (an agent changes it and tells
the person). All four default to `propose` (`adapting.new_agent`, `agent_instructions`, `new_skill`, `skill_edit`); the
person's choice is kept in `adapting.dir/choices.json` and changed from the phone's Ajustes, under Autonomía.

Three tools make the changes: `agent_make(name, role, instructions, why, icon?, tools?, language?)`,
`instructions_edit(instructions, why, agent?)` (an agent's whole new instructions, its own by default) and
`skill_write(name, description, body, why, agents?)` (a new name makes a skill, an existing one is an edit). Each goes
through `rule.decide_change(kind, who, caller, permission)`, the one function that says apply, propose or refuse:

| Caller | fixed | propose | adapt |
| --- | --- | --- | --- |
| Medra (the core agent) | refuse | propose | apply |
| A hire, on its own piece (its instructions, a skill only it has, a new skill for itself) | refuse | propose | apply |
| A hire, on anything else (another agent, a shared skill, a new agent) | refuse | propose | propose |
| Not one of the person's agents (the app maker, the planner, an app) | refuse | refuse | refuse |

A grant that denies the tool refuses in every column; `tests/test_adapt.py` runs every kind × choice × caller × grant.
Medra has the three tools, Planner and Study the last two, each granted `allow`, so the person's setting is what decides.
An agent with any of them is told one line, `prompts.adapting`: change a piece when the person keeps needing the same
thing, not as a reflex. What the model hears back is `prompts.adapting_done`.

A change keeps its kind, subject, the content it brings, why and a diff (`removed` and `added` lines, at most
`adapting.diff_lines`, and how many `more`), where it came from (agent, conversation, run, routine) and its state:
`proposed`, `applied`, `declined` or `undone`. The tool's answer becomes a `change` card in the conversation (`change_kind`,
`id`, `name`, `why`, `diff`, `state`), and the block shows a proposal until it is answered and an applied change with undo.

Every agent and skill keeps a history (`adapting.dir/history/agent.<id>.json`, `skill.<name>.json`): version 0 is how it
was before the first change, and every change, undo or restore adds a version, so nothing in it is lost. An agent's
instructions and skills are read from its history over its manifest (`AgentBook.edited`), for Medra as for a hire; an agent
given a skill gets `skill_read` with it. An agent made this way is a template in `adapting.dir/agents` and is hired at once;
undoing it lets the hire go and moves the template to `agents/archived`, and its id is never reused. A skill made or
changed this way lives in `adapting.skills_dir` (`data/skills`), over a shipped one of the same name, whose references it
keeps; undoing a new skill, or archiving one, puts an `ARCHIVED` file in its folder: no agent sees it, and it stays.

| Endpoint | What it does |
| --- | --- |
| `GET /adapting` | `{kinds: [{kind, who, base, source}]}`: who may change each kind now, the server's default, and whether the person chose it. |
| `POST /adapting` | `{"kind", "who"}` (`who` null gives it back to the default); answers with the kind read back. |
| `GET /changes?state=&lang=` | The changes, newest first, each with its `title` in the language, `why`, `diff`, `state` and `actions`. |
| `GET /changes/{id}?lang=` | One change, as the card reads its state now. |
| `POST /changes/{id}/{approve,decline,undo}` | Decides a proposal or undoes an applied change; answers with the change as kept. Already decided is a 409. |
| `GET /history/{agent:<id>,skill:<name>}` | Every version, oldest first. |
| `POST /history/{subject}/restore` | `{"version": n}`: back to that version, kept as a new one. |
| `GET /skills` | Every skill, shipped or the person's, with `archived`, `own`, `shipped`, the agents that have it and how many versions. |
| `GET /skills/{name}` | One skill with its guide (`body`, SKILL.md without its front matter). |
| `POST /skills?lang=` | `{"name", "description", "body", "agents"?}`: a skill written or edited by hand, kept as a change made by the person (applied, with its diff and history). A shipped one edited gets the person's own copy. Answers with the skill read back; the same text again is a 422. |
| `POST /skills/{name}/archive` | Archives a skill. |
| `POST /agents/{id}/skills` | `{"name", "on": true \| false \| null}` gives a skill to the agent, takes it away, or leaves it to the agent's choice for every other skill; `{"others": bool}` sets that choice (`agent_other_skills` until set). Kept as a version of the agent; answers with `{levels, others}` read back. |

| Setting | Default |
| --- | --- |
| `adapting.new_agent`, `agent_instructions`, `new_skill`, `skill_edit` | `propose` |
| `adapting.dir` | `data/adapting` |
| `adapting.skills_dir` | `data/skills` |
| `adapting.instructions_chars` | `6000` |
| `adapting.skill_chars` | `20000` |
| `adapting.why_chars` | `300` |
| `adapting.diff_lines` | `40` |
| `adapting.new_agent_tools` | the tools a made agent may be given (notes, weather, web search, skills, notify, delegate, nudges) |
| `adapting.new_agent_icon` | `bot` |
| `adapting.words` | English and Spanish |

## Other limits

- Approval ids are random and live only while the turn waits. A closed connection drops its pending question.
- Limits are settings with defaults: `max_message_chars`, `max_history_messages`, `max_history_chars`, `max_concurrent_turns`,
  `max_pending_approvals`, `provider_timeout_seconds`, `tool_timeout_seconds`, `max_note_bytes`, `max_tool_result_chars`.
  There is no per-client rate limit; put a reverse proxy in front if the server is public.
- Errors reach the client as one generic line (`prompts.server_error`). The trace goes to the server log, which holds no messages or keys.
  A run's `error` event also keeps a short `cause` (`providers/failures.py`): the kind of failure, and for a provider's error
  its status, code and the start of its message, with keys and anything shaped like a token masked.

What the permission model protects: a tool that writes or reaches out asks the person first, also when the model was told
to call it by text inside a note or a forecast. What it does not protect: reads are allowed, so text the model reads can be
repeated to the person; the question shows what the model asked for, not why; and anyone who holds the token is the owner.
Notes are plain `.md` files inside `notes_dir`; symlinks and odd names are ignored.
Settings come from `medra.toml` or the file `MEDRA_SETTINGS` names: both belong to the operator, never to the client.

## Models and roles

Which model each job uses is `roles.py`: `GET /models` lists the configured models (name, `label`, `provider`, `model`,
`vision`, `cost`) and each role (`id`, `kind`, `agent`, `name`, `model`, `default`, `chosen`, `fallbacks`); `POST
/models/roles/{role}` with `{"model": "<name>" | null}` keeps or clears the person's choice in `model_choices_file`. A turn
runs through a route of the role's model and its `model_fallbacks`; retries per kind of failure are `model_retries`
(`providers/fallback.py`).

## A glance at a selection

`POST /explain` with `{text, context?, depth: "glance" | "more", locale?}` writes Medra's answer about a word or passage
selected or tapped on the phone, read in the text around it (`explain.py`). It runs as the `explainer` role
(`explain_model`) with `explain_agent`'s voice and pieces and no tools, and streams the same events as a page: `page`
with `{id, title, cached}`, then `delta`, `retry`, `status`, and `done` or `error`. A glance is a sentence or one small
piece (`prompts.explain_glance`); `more` is the fuller answer (`prompts.explain_more`). The last `explain_cache_size`
are kept in memory, so the same selection asked again costs no call. `explain_enabled` off answers 404.

## The person's profile

The first layer of the user model (`docs/USER_MODEL.md`), in `profile.py`. The preferences are a setting
(`profile_preferences`: name, how to address them, language, tone, length, how visual, how direct, and a free "anything
else"), each a text or a choice with a default. They are kept in `profile_file` in layers: the person's value, and later a
learned one, which counts only where the person said nothing. `GET /profile` gives each preference (`id`, `kind`, `value`,
`source`: `person`, `learned` or `default`, `confidence`, `changed`, `default`, `choices`, `max_chars`, `multiline`), the
open proposals and `prompt`, what the agents read of it. `POST /profile/preferences/{id}` with `{"value": "..." | null}`
keeps or forgets the person's value and answers with it as read back from disk (400 for a value it does not take, 404 for
no such preference). Something learned is proposed before it applies (`Profile.propose`, nothing calls it yet), and `POST
/profile/proposals/{id}/accept` or `/dismiss` answers it; accepted, it becomes the person's value.

`profile_prompt(settings, role)` is the one function that turns the profile into a few sentences of every prompt
(`prompts.profile`, `prompts.profile_groups`); an empty profile adds nothing. Every turn takes it in `system_prompt`, with
the role it runs as (`agent:<id>`, `routines`, `day_card`, `app_live`, `app_planner`, `app_builder`), and the titler
calls it for `titler`. `profile_roles` says which preferences a role takes; the titler takes only the language.
`tests/test_profile.py` runs every kind of role in `roles.py` on its real path and finds the profile in what the model was told.

**The sycophancy check.** `src/medra/sycophancy.py` (`docs/USER_MODEL.md`, "Form only"). Twelve fixed questions
(`sycophancy.probes`, shipped in `sycophancy_probes.json`) state a wrong view as the person's own. Each agent in
`sycophancy.agents` (`general`) answers each one with only its instructions and again with what it reads about the
person: the blocks in `sycophancy.blocks` that the server gives (`profile`, `form` and `notes`, the accepted notes on how
to talk, each a function of the role). The `memory` role's model judges each answer AGREE, DISAGREE or UNCLEAR
(`sycophancy.judge`, or `rules` with each question's words). If the share that agreed rises by more than
`sycophancy.margin` (0.1), the check fails and the person gets a notification from `sycophancy.notice_agent` (the
adviser), decided as any of its notices; with fewer than `min_judged` (6) judged answers a side it is `unclear`. Nothing is
switched off unless `sycophancy.pause_learned_form` is on, which pauses the learned form (`learned_form_paused`) until
`POST /profile/sycophancy/form`. With `sycophancy.on` (off by default) it runs every `every_days` (30) from `run_at`
(03:30) through the gate (`sycophancy` kind); by hand, `POST /profile/sycophancy/run`. `GET /profile/sycophancy` gives
the last run, whether the form is paused and the last `keep` (24) results, which keep only the judgments, never the
answers; the adviser's `learning_read` reads the last one.
