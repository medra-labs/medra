# Despertador as alarms: handoff (2026-10-30, stopped early)

Work stopped because the machine was shutting down. Server side is at its very start; the Android side was handed to a
parallel agent and its state is in its own commits under `apps/android/` on this branch.

## Done (server)

- `services/src/medra/settings.py`: new `alarm_clock.*` settings for the alarms (agent, talk prompt and timeout, limits,
  ring grace, home check timing, fire catch-up, words by language for the carried-over norms and the action names).
  `_plan_prompt` is defined but not wired (plan: move it into the agent's routine prompt instead and delete it).
  Spanish words for these settings in `services/src/medra/words/settings.es.json` are NOT written yet, so
  `tests/test_person_words.py` fails until they are.
- `services/src/medra/home_assistant.py`: `Home.call(domain, service, data)` through the kept connection and the network rule.
- `services/src/medra/alarm_clock.py`: `LEGACY = "despertador"`; `AlarmClock.legacy` hook (the old Despertador as one
  alarm), `mode()` and `ruling(days)`; `nights(alarm=LEGACY)` filters rows by `alarm` (rows without it are the old
  Despertador's), `keep` trims over every alarm's rows; `fires` flag (active not refused once firing exists). The four
  existing alarm-clock test files pass (82 tests).

## Not started (server), in order

1. `services/src/medra/alarms.py`: `ACTIONS` table (sound, vibrate, ha_light, ha_script, ha_tv, ha_switch, words,
   music_app, music_file, ring) with one rule `what_happens(kind, mode)` and a table test; `Alarm`/`AlarmAction` models;
   `AlarmBook` in `alarm_clock.dir/alarms.json`, migrating lazily from the settings (derived live until the first write,
   only when the old Despertador was in use; snapshot of the old settings kept as `migrated_from`); `occurrence`/`next_of`;
   rings with marks; firing for active alarms (HA call + state read back, verified when all confirm, else the phone
   rings); shadow log `shadow.jsonl`; fallback rows for norms-only alarms at the evening and `plan_at` slots; emit
   `alarm_plan_due` after them.
2. Tools `alarms_read` and `alarm_plan_set` (reads back before success); new `EventKind.ALARM_PLAN_DUE` with its words
   (settings.py lines near 704, 1199, 1229, 1919, 1981) and Android `WakeWords.kt`; routine "Planear las alarmas" in
   `services/agents/alarm-clock.json` listening to it.
3. Routes: `GET/POST /alarms`, `PUT/DELETE /alarms/{id}`, `POST /alarms/{id}/skip`, `GET /alarms/actions`,
   `POST /alarms/{id}/talk` and `/talk/{proposal}/apply`, `GET/POST /alarms/rings` (contract as given to the Android agent).
   Wire in `server.py` next to the AlarmClock (`apps.sources`, tools, loop, Home, emit, the agent's model for talk).
4. Widgets 4x2, 4x1, 2x1, 2x2 as a new HTML part in `services/apps/parts/` (Tu día's family, clock dial) and
   `services/apps/alarm-clock.json` `widget`; data from `apps/alarm.py`; render tests over `app_maker_widget_sizes`.
5. Seed: a template with no personal data plus an import step for Jose's "Despertar" (norms only, shadow, replaces the
   legacy alarm keeping its id). Not run against his server.
6. `docs/DECISIONS.md` Open entries ("Assistant's choice."): native Compose screen for the app, lazy migration, words
   action not firing yet, event kind for planning.

## Android

WIP commit 37e7d2a0. NOTHING compiled or tested; Gradle and the emulator were never started.

- Written: `alarm/Alarms.kt` (model of the `/alarms` contract, `ACTION_RULES`, `fireOf`, `ringsToSet`, `localRings` for
  fixed-time alarms without a server), `alarm/AlarmsClient.kt`, `alarm/AlarmRings.kt` (one exact ring per night, re-armed,
  polls only for `unless_confirmed`), `alarm/RingMusic.kt` (MediaBrowser or play-from-search, checks `isMusicActive`),
  `settings/AlarmsSettings.kt`, `res/values{,-es}/alarms.xml`.
- Changed: `AlarmFallback` (setAt/cancelAt/isOwnRing, rearm calls AlarmRings), `AlarmRing.start` (music, vibrate, falls
  back to the alarm sound after `musicCheckSeconds`), manifest (AlarmRingsReceiver, music queries), `Offline.kt`, and
  `AlarmRings.refresh` from `Push.kt`, `MedraApplication.kt`, `QuestionWatch.kt`.
- Not started: every Compose screen (`ui/alarms`: list with night line, detail with clock dial, editor, 3b picker, talk
  panel), routing the alarm-clock app to it (AppActivity, NavKey Alarms, `medra://alarms`), calm switch variant,
  `AlarmsTest` table tests.
- Next: first compile (expect import and `AlarmFallback.setAt` fixes; `OfflineRuleTest` may need the new paths), then UI,
  tests and the emulator walk at density 480, Spanish, dark.
- Assumptions: ring nights on the phone are prefixed `alarm:`; local fixed-time nights are `<id>@<date>T<HH:MM>`; music in
  rings is `{package, query}` or `{uri}`.
