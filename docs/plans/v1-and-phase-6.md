# Plan: v1 (testing and polishing) and phase 6 (Jose's system into Medra)

Follows "Roadmap to v1 and after" (2026-10-24) in `DECISIONS.md`. Phone work runs on emulator-5554, one Gradle build at a time.

## Jose's system today (outside Medra)

- **brain-tracker** (FastAPI + SQLite, VPS): the phone posts location, screen events and screentime; it derives sleep, workouts (gym geofence), commits per day, daily and weekly summaries, correlations.
- **Hermes** (talked to on Discord): sleep check 12:00, workouts 22:00, GitHub commits, Coach Boxeo 22:20, Coach Carrera Laboral 22:35, system review and daily summary 23:30, Sunday reflection, memory consolidation 03:00.
- **Alarm chain:** Calendar "Despertar" (Mon–Fri) → Hermes plans the time from sleep at 06:00 → fires 06:45 → VPS script → Home Assistant webhooks on brainserver: light, then TV → TV opens tv-bridge.
- **Panel** on brainserver: sleep, workouts, code, summaries, correlations, home (temperature, humidity, plug).
- **Home Assistant:** Tapo bulb and plug, SwitchBot meter, bedroom TV.

## v1 batches

**V1 · Every optional piece off (server, 45 min)**
- Goal: turning off any optional piece leaves the rest working.
- Changes: one registry of optional pieces (signals, learners, adviser, morning summary, routines, connectors, notify sources, suggestions, offers); a table test turns each off alone and runs a chat turn, a routine and `GET /offers`.

**V2 · Every optional piece off (phone, 2 h)**
- Goal: the same table on Android (home blocks, collectors, "Añadir a Medra", "Lo que sé de ti").
- Checks: JVM table test; emulator walk with all off, then all on.

**V3 · Server restarts and missed wakes (server, 60 min)**
- Goal: a restart during a turn, a routine or 03:30 consolidation loses nothing and runs nothing twice.
- Changes: one catch-up rule for every scheduled kind (routines, morning, consolidation), like `morning.catch_up_hours`; recheck that a waiting "sí" survives a restart (audit F4).
- Checks: tests that stop the scheduler across each kind's time; no double notification after catch-up.

**V4 · Offline phone (phone, 2 h)**
- Goal: no server or no network never loses signals or a message.
- Changes: signal batches stay on the phone until acknowledged (cap in settings); one offline line across screens.
- Checks: an hour in airplane mode, then reconnect; counts match.

**V5 · Performance and battery (phone, 3 h)**
- Goal: measured cold start, home jank and battery cost of collectors.
- Changes: Perfetto traces, fixes to the worst three, wakelocks of the WorkManager batch. Before/after numbers in the report.
- Jose: a target for daily battery cost.
- Risk: emulator battery numbers are only relative.

**V6 · Full re-audit (phone, 3 h)**
- Goal: the 2026-10-23 method again: emulator at density 480, Spanish, dark and light, a server seeded with a week of use, a few real model calls; findings grouped by kind with S/M/L effort and a top ten.
- Output: HTML in `docs/local/auditoria/` with zoomed screenshots. Jose picks what gets fixed.

**V7 · Polish against DESIGN.md (phone, 2–3 h per round)**
- Goal: fix the chosen findings (colour kinds, one strong tone per view, header icons, motion, reduced motion).
- Checks: zoomed screenshots against `DESIGN.md` and elastic-ui `DECISIONS.md`/`USAGE.md`; each bug found becomes a test.

**V8 · Routine deploy and "qué trae" (server, 45 min)**
- Goal: one command: tests, build, `deploy/brainserver/deploy.sh`, release with `whats_new`, and the "qué trae" HTML with screenshots sent to Jose.
- Checks: health check after deploy; the app sees the new version. A deploy mid-routine is covered by V3.

## Phase 6 batches

Rule for every step: **shadow first** (Medra computes and logs, the old system acts), then **switch** (Medra acts, the old job is paused, not deleted), then **retire** only when Jose says. Switching back is resuming the old job and setting the Medra piece to shadow or off.

**P1 · Despertador in shadow (server, 60 min)**
- Goal: Medra works out the wake time from sleep and the "Despertar" calendar (from `learning.alarm`) and logs "Medra would wake you at X" next to the time Hermes chose.
- Changes: an app template with a mode (`off`, `shadow`, `active`); lead time, earliest time, days and steps (light, then TV, the gap) as params; the Home Assistant connector, read-only in shadow.
- Checks: a week of side-by-side times. No risk to his chain: nothing fires.
- Jose: the HA token; whether Medra reads the calendar through the phone signal or the Google Calendar connector.

**P2 · Despertador app (phone, 2 h)**
- Goal: the app shows tonight's time, why, the steps and the mode; the time changes in place. Checked at his density, locale and dark.
- Built on the server (2026-10-25): the `alarm-clock` template and its part, the change by hand (`POST /alarm-clock/time`, the `alarm_clock_set` tool), read back before it says it worked. Still to do: the walk on the emulator at his density, locale and dark.

**P3 · Despertador active (server, 45 min)**
- Goal: at the time, Medra calls HA (light, then TV, which opens tv-bridge) and checks each entity's state before it reports success.
- Side by side: a test morning on a weekend with Hermes untouched.
- Switch: Jose pauses Hermes's 06:00 plan and the VPS 06:45 trigger; Medra mode `active`.
- Switch back: mode `shadow`, resume both Hermes jobs.
- Risk: a missed wake. Mitigation: if HA does not confirm, a phone notification with sound; P3 only after V3.
- Prepared in shadow (2026-10-25): the `after_sleep` rule and the morning plan, the routine as a template (`services/routines/despertador.json`, always paused, `GET /alarm-clock/routine`), the `alarm-clock` agent, and `POST /alarm-clock/compare`. What is still missing is in `DECISIONS.md`, Open.

**P4 · Coaches as Medra agents (server, 45 min)**
- Goal: Coach Boxeo and Coach Carrera Laboral as hired agents with routines at 22:20 and 22:35, results as notifications and conversations.
- Side by side: both run for a week; Hermes on Discord, Medra on the phone.
- Jose: gives the two coach prompts and what each may read and do.
- Switch / back: pause or resume the Hermes cron; the Medra routine has its own switch.
- Prepared (2026-10-25): `coach-sport` and `coach-career` as templates with generic instructions and their routines paused. Jose's own versions live outside the repo.

**P5 · Signals: Medra's collectors plus history import (server 60 min, phone check 1 h)**
- Goal: Medra's collectors (built) take over location, screen and app use; brain-tracker's history comes in once.
- Changes: a one-time importer from a SQLite export into the data layer, tagged by source, dry-run first; workouts as visits to the named gym; commits via the GitHub connector.
- Side by side: the phone posts to both for two weeks; compare nightly sleep and workouts.
- Jose: turns the collectors on on his phone; hands over the export file.
- Switch back: brain-tracker keeps running; delete imported items by source.
- Risk: double battery cost while both collect.

**P6 · Panel views as Medra apps (phone, 2–3 h)**
- Goal: sleep, workouts, code, correlations and home (temperature, humidity, plug through HA) as Medra apps.
- Side by side: the brainserver panel stays up; same numbers for the same day. Correlations read the import until Medra has enough data.
- Prepared (2026-10-25): five live templates (Sueño, Entrenos, Código, Casa, Correlaciones) read through one rule, `apps/panel.py`, and `GET /panel/{view}` gives the same figures for the comparison. Código waits for the GitHub connector and Casa for the sensors the person picks. What is still open is in `DECISIONS.md`, Open.

**P7 · Daily summary and weekly reflection (server, 45 min)**
- Goal: the adviser's 23:30 review, Sunday reflection and the morning summary replace Hermes's.
- Side by side: a week of both. Medra's 03:30 consolidation replaces Hermes's 03:00.

**P8 · Retire (server, 20 min each)**
- Goal: when Jose says so, per piece: stop the Hermes job, set brain-tracker read-only, archive the panel.

## Order

V1 → V3 → V8 → V2 → V4 → V5 → V6 → V7 (rounds), then P1 → P2 → P4 → P5 → P7 → P3 → P6 → P8.
P3 waits until P1 has a clean shadow week. P4 and P7 are server-only and can run in the shadow weeks of P1 and P5.

## Open questions for Jose

1. Despertador: if HA fails, should the phone ring as a fallback?
2. Calendar from the phone signal or the Google Calendar connector?
3. How long is a shadow period before switching: one week or two?
4. Does Hermes keep anything after phase 6 (Discord chat), or does it go entirely?
5. Hermes's memory: import it into Medra's memory, or start clean?
