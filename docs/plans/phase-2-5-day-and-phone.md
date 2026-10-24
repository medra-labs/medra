# Plan: phase 2 (understanding the day) and phase 5 (on-device capabilities)

From "Roadmap to v1 and after" and the place, visit, data layer and on-device entries in `DECISIONS.md`. Everything
starts off and is offered. Sizes use measured history: server-only 20-60 min of agent time, phone batches with
emulator walks 1-3 h, one Gradle build at a time.

## What exists today

The phone clusters fixes into 150 m places and sends only finished visits of 20 min or more; coordinates stay on the
phone unless `learning.location.raw` is on. It takes one fix per 30-minute batch, which is too sparse to find short
stays. Learners are rules (`learners.py`); sleep is the longest screen-off block, and a block over `max_hours` is
skipped. The server has no numpy or scikit-learn.

## Phase 2

### 2.1 What happened, what is inferred, and gaps (server-only, 40-60 min)
- Goal: the data layer from the 2026-10-24 decision, ready before anything infers.
- Server: an inferred store (`data/learning/inferred/<kind>/<day>.jsonl`) where each row carries `model`, `version`,
  `confidence`, the alternatives with their probabilities and the span of signals it read. Signals stay untouched. A
  `coverage` record per kind (intervals the phone was collecting) and one function, `coverage.state(kind, span)`, that
  answers `data`, `no_data` or `off`. The sleep learner's skipped nights become `no_data` rows.
- Tests: a table over every kind × on/off/no batch; re-inference replaces a model's rows without touching signals.
- Risk: overlaps phase 1's origin and validity of facts. Reuse its schema if it lands first.

### 2.2 Points from the phone (server+phone, 1.5-3 h)
- Goal: enough raw fixes for the server to find stays, one-offs included.
- Server: new kind `points` (lat, lon, accuracy, at) in `KINDS`, off by default, own switch, retention
  (`learning.points.retention_days`, 30) and offer. Batches may carry `coverage`.
- Phone: a fused location request at `LearningSettings.pointsIntervalMinutes` (5) at balanced power, kept until the
  batch goes; coverage windows per kind. `mayCollect` covers `points`. The phone visits stay for anyone who keeps
  coordinates on the phone.
- Tests: `SignalKindsTest` and the server table gain `points`; emulator walk with a GPX route.
- Jose: whether `points` should be offered as part of location or apart.
- Risk: battery. Measure a day on the emulator profile and keep the interval a setting.

### 2.3 Visits and habitual places (server-only, 45-60 min)
- Server: stay detection (distance and time thresholds in `learning.visits`), then HDBSCAN (`sklearn.cluster.HDBSCAN`,
  search-first: the standard implementation, adds scikit-learn) over stay centres into places. Place ids stay stable
  across runs by matching old centres. A cluster's visits are split by duration before naming. Visits and places are
  inferred rows; `routines` reads them when present.
- Tests: synthetic traces (home, class, gym, a one-off café, a gap), golden visits; a gap gives `no_data`, never "at home".
- Jose: an export of his own history (Timeline or brain-tracker) to check thresholds, if he wants.

### 2.4 Naming through a provider (server-only, 45-60 min)
- Server: `places.provider` = `google` | `osm` | `off`, with Google Places Nearby Search (New) and Overpass behind one
  interface. Only a new place's centre goes out, once, rounded (`places.round_m`). Keep `place_id` and the accepted name;
  drop other Google content after 30 days. Ranking (distance over accuracy, time-of-day and duration priors by
  category, history) gives a distribution. Above `places.name_threshold` it names the place; below it, or for a private
  home, it makes a question with the best 3.
- Tests: recorded provider responses; ranking table; cache means a known place makes no call.
- Jose: the Google key (the one from his ML lessons) in the server's secrets, and Google or OSM as default.
- Risk: Google sees a coordinate per new place; cost at about 30 places a month stays in the free tier.

### 2.5 Asking once (server+phone, 1.5-2.5 h)
- Server: `GET /learning/questions` and an answer route; `places.ask` = `as_it_comes` | `weekly` | `never`. An answer is
  stored as confirmed and the place is never asked again.
- Phone: the question in "Lo que sé de ti" and the day's summary, three options to tap, "Otro" and "Casa de alguien";
  a "Lugares" group to rename or forget a place. It shows the name the server returns.
- Tests: ViewModel table over every answer; emulator walk at his density, locale and dark.
- Jose: the wording of the question.

### 2.6 Episodes and visits as a signal (server-only, 45-60 min)
- Server: the day cut into episodes from visits, calendar, sleep and screen sessions, each with a label distribution
  (place category, event title, app kinds) and a confidence. Labels are an open vocabulary, not a fixed list. A finished
  visit becomes a gate event that only wakes an agent set to listen; `learning_read` and the night review read the day.
- Tests: synthetic days; with no listening agent a visit wakes nothing (gate table).
- Jose: whether an LLM labeller may refine low-confidence episodes (setting, off).

### 2.7 Sleep as an HMM fused with location (server-only, 45-60 min)
- Server: two states per 5-min slot; screen, app use and being at the home place as observations; forward-backward in
  numpy with parameters as settings (hmmlearn checked: in limited maintenance, and two states need a few lines).
  Slots without coverage are `no_data`. `learning.sleep.model` = `rules` | `hmm`, with the HMM in shadow first.
- Tests: synthetic nights with glances, a night away, a dead phone; shadow comparison against rules.
- Risk: no home place without points; it falls back to screen only.

## Phase 5

### 5.1 Capabilities as resources (server-only, 40-60 min)
- Server: `capabilities.<id>` (ocr, listen, speak, translate) with `on` and options; a grant key `cap:<id>` per app and
  agent through `app_permission` and `decide_call`; the app maker reads which are on, and `bridge.md` documents them.
  Agents reach them as phone actions under Siempre/Preguntar/Nunca.
- Tests: a table over every capability × caller kind (app, agent, web demo) × off/on/granted.

### 5.2 Bridge, OCR and speech out (server+phone, 2-3 h)
- Phone: `medra.ocr(image?)` (no image opens the photo picker; ML Kit Text Recognition v2, unbundled) and
  `medra.speak(text, opts)` (`TextToSpeech`) in `bridge.js` and `PieceSandbox`, through one `capabilityAllowed` rule.
  A call that is off fails like a missing grant. The web demo fails the same way for now.
- Tests: `bridge.test.mjs`; a Kotlin table; emulator walk with a receipt photo.
- Risk: a phone without Play services has no unbundled model; the call fails cleanly.

### 5.3 Speech in and translation (server+phone, 2-3 h)
- Phone: `medra.listen()` through the system dialog (no permission); `live` mode with `SpeechRecognizer` asks for the
  microphone. `medra.translate` with ML Kit, packs downloaded on demand (`capabilities.translate.wifi_only`), language ID
  bundled, attribution in Créditos.
- Tests: bridge and Kotlin tables; emulator walk es↔en.
- Jose: whether live listening is worth the microphone permission now.

## Order and dependencies

1. 2.1, then 2.2 (points need coverage), then 2.3, 2.4, 2.5 in that order.
2. 2.6 needs 2.4; 2.7 needs 2.1 and 2.3.
3. 5.1, then 5.2, then 5.3. Phase 5 does not depend on phase 2.
4. Server-only batches can run beside a phone batch; phone batches (2.2, 2.5, 5.2, 5.3) go one at a time.
5. Total: about 4.5-6 h of server batches and 7-11.5 h of phone batches.
