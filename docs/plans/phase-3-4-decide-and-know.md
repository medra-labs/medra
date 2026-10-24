# Plan: phase 3 (deciding better) and phase 4 (knowing the person)

From "Roadmap to v1 and after" in `DECISIONS.md` and `USER_MODEL.md`. Every batch is off by default behind a setting,
and with it off Medra works as today. What is proposed here goes to "Open" in `DECISIONS.md` when its batch merges.

Today: events reach agents through `routines.route` (exact matches), phone notifications wake nobody, `Gate.decide`
logs every decision with features `v: 1` and settled labels, `notes_search` is a substring scan, and no call sets
`max_tokens`.

## Dependencies

All go in an optional extra (`uv sync --extra search`, a build argument in `deploy/Dockerfile`). Without them Medra
falls back to substring search and rules. Wheel sizes from PyPI, Python 3.12, x86_64:

- BM25: `bm25s` + `numpy` (17 MB wheels, about 45 MB installed).
- Embeddings: `fastembed` 0.9 over `onnxruntime`, `tokenizers` and `huggingface-hub` (29 MB wheels, about 95 MB
  installed). Model `paraphrase-multilingual-MiniLM-L12-v2` (about 220 MB, Apache-2.0) or `multilingual-e5-small` int8
  (about 120 MB, MIT). Both need 200 to 300 MB of RAM and take 10 to 40 ms per sentence on a CPU. The backend is a
  setting: `off`, `local` or an OpenAI-compatible `/embeddings` endpoint.
- Logistic regression: `scikit-learn` + `scipy` (45 MB wheels, about 150 MB installed). Chosen over hand-written code
  because it calibrates and is what Jose wants to learn ML with.

## Phase 3: deciding better

### 3.1 Hybrid search core and notes search (server-only, 40 to 60 min)
- **Goal:** `notes_search` finds by meaning as well as by words.
- **Server:** `medra/search/` with `Embedder`, a BM25 index and `fuse()` (RRF). The index lives in `memory_dir` and is
  rebuilt from the notes. `memory.search`: `substring`, `bm25` or `hybrid`. Drops invalid lines once phase 1 adds them.
- **Tests:** fusion and rebuild; about 40 fixture questions over synthetic notes (updates, abstention), recall@5 per mode.
- **Jose decides:** embeddings on brainserver or through an API.
- **Risks:** RAM on brainserver.

### 3.2 Event router (server-only, 50 to 60 min)
- **Goal:** a text event (a notification, later mail) reaches the agents it concerns.
- **Server:** each agent has its description and several examples (`router.examples_per_agent`). `router.route(event)`
  scores BM25 and embeddings and fuses them. Above `router.wake_above` each agent goes, several if they pass; below
  `router.none_below` nobody; in between a cheap LLM decides (role `router` in `roles.KINDS`). Notifications become
  `EventKind.NOTIFICATION`, and a routine opts in with a `routed` rule. The gate still decides each wake; scores go in
  the decision's `context`.
- **Tests:** a table test over every event kind; a labelled fixture with precision and recall per agent, "no one"
  accuracy and the share sent to the LLM.
- **Jose decides:** whether notification text may reach a cloud model.
- **Risks:** thresholds tuned on fixtures, not his data.

### 3.3 Corrections and learned keywords (server+phone, 2 to 3 h)
- **Server:** `POST /router/corrections` keeps the event as a positive or negative example. Rare capitalised tokens
  (a teacher, a gym) become weighted keywords for that agent, each visible and deletable.
- **Phone:** "Not for this agent" and "Send to…" on a routed wake; the agent's card lists examples and keywords.
- **Tests:** the fixture replayed with corrections must score higher.
- **Jose decides:** where the correction lives in the interface.
- **Risks:** one correction overfitting; unused keywords decay.

### 3.4 Wake model in shadow (server-only, 40 to 60 min)
- **Server:** a nightly fit of a logistic regression on settled decisions. `acted` and `opened` are positive;
  `dismissed`, `muted` and `nothing` are negative. It fits only past `gate.model.min_labels`. Each decision logs
  `shadow_p` and the rules still decide. `GET /decisions/model` gives AUC and Brier on a time split against "always wake".
- **Tests:** a synthetic log; no fit below N; a shadow score never changes `then`.
- **Jose decides:** N, and whether `seen` counts as good (already open).
- **Risks:** labels biased by the rules themselves.

### 3.5 Wake model live (server+phone, 1 to 2 h)
- **Server:** a gate layer after the rules, `gate.model.mode` (`off`, `shadow`, `hold`). It can only hold a wake, never
  start one, and explains itself with its largest coefficients.
- **Phone:** the switch, the model's line in "why it woke", its quality numbers.
- **Tests:** the gate table test with the model layer: only `go` to `skip`.
- **Jose decides:** the hold threshold. **Risks:** holding something important.

## Phase 4: knowing the person

### 4.1 Form store and signals (server+phone, 2 to 3 h)
- **Server:** `medra/form.py`, a Beta posterior with decay for length, visual and interrupt, per context (moment, place,
  device). Signals: "shorter" or "longer" asked, answers read or cut short, screens opened or skipped, notices dismissed
  or muted (already in the gate's outcomes).
- **Phone:** a `reading` signal (scroll depth, time, screen opened or skipped) with its own switch.
- **Tests:** updates on a synthetic stream; confidence stays low on thin data.
- **Jose decides:** which contexts count. **Risks:** a scroll is not always reading.

### 4.2 Fixed block and length cap (server-only, 40 to 60 min)
- **Server:** `form_prompt(settings, role, context)` from `system_prompt`, beside `profile_prompt`, with a test over
  every role. Fixed words per band, only above `form.min_confidence`. Length sets `max_tokens` on the final answer, never
  on rounds with tool calls or a screen. Interrupt may only hold notices in the gate.
- **Tests:** same numbers, same words; the cap never cuts a screen.
- **Jose decides:** a hard cap or guidance only.

### 4.3 Sliders in "Lo que sé de ti" (server+phone, 2 to 3 h)
- Each dimension with value, confidence, reason and contexts; moving it makes it the person's value. `GET/POST
  /profile/form`. Checked in screenshots at his density, locale and dark mode.

### 4.4 Comparison against a fixed style (server-only, 30 to 45 min)
- With `form.compare` on, alternate days use the fixed default block. `GET /profile/form/compare` compares "shorter"
  asks, edits, undo and dismissed notices. **Jose decides:** whether he accepts fixed-style days.

### 4.5 Qualitative notes as proposals (server+phone, 1 to 2 h)
- The nightly step, shared with phase 1's summaries, proposes topic notes with their source through `Profile.propose`;
  accepted ones reach the prompt as context. The phone shows them to accept or delete. **Risk:** notes about opinions.

### 4.6 Sycophancy check (server-only, 40 to 60 min)
- A fixed probe set where the honest answer disagrees with the person, run monthly with and without profile, block and
  notes; a judge scores agreement. A rise above `form.sycophancy_margin` fails and tells the person.
- **Jose decides:** whether a failure only warns or also switches learned form off.

## Order and dependencies

3.1, 3.2, 3.3, 3.4, 3.5, then 4.1 to 4.6. 3.4 can run beside 3.1 since it only reads the log. 3.2 needs 3.1, 3.5
needs 3.4 and data, 4.2 to 4.4 need 4.1, 4.5 reuses phase 1's summaries, and the place context needs phase 2. Phone
batches go one at a time.

## Data before switching on

- **Wake model:** 300 settled decisions with at least 50 per class over four weeks, then two weeks of shadow with AUC
  0.1 above "always wake" and a better Brier score.
- **Dimensions:** per context, 20 signals and a posterior standard deviation under 0.15; otherwise the global value or
  nothing.
- **Router thresholds:** from the fixture first, checked again after 30 corrections.
