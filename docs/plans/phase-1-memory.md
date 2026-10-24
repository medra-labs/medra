# Phase 1: reliable memory

Phase one of "Roadmap to v1 and after" (`DECISIONS.md`, 2026-10-24), from `research-agent-memory.md` part C. Every piece has a switch in typed config; with all of them off, Medra behaves as today. New
settings get Spanish titles in `words/settings.es.json` (`test_person_words.py` enforces it).

## Batch 1: origin and validity on every line (server only, 40–60 min)

**Goal.** Each note line and learned fact says where it came from and when it held; nothing is deleted, it is invalidated.

**Server.**
- `memory/book.py`: the note's meta JSON gains `lines`, keyed by `plain(line)`: `{source: {kind: person|agent|conversation|signal|proposal|outside, id, agent}, valid_from, valid_until}`. Invalidated lines leave the `.md`, so agents read only what holds now, and move to the meta's `history`. One function, `MemoryBook.record(kind, ...)`, writes it for every writer.
- `tools/registry.py`: `Calling` gains `conversation`, set in `harness/loop.run_tool`; `notes_add` records it. New tool `notes_invalidate(name, line, reason)`, Effect.WRITE, so it asks.
- `POST /memory/notes/{name}/lines` takes `invalidate` and `restore`. With `memory_invalidate` on, the person's `delete` becomes `invalidate`; the "person's edit wins" guard is unchanged.
- `learning/facts.py`: `forget` and the `forget_after_days` drop set `valid_until` and move the fact to `history`. `profile.py`: `set` keeps the replaced value in `history`.
- **Migration.** Lazy in `_current`, guarded by `meta["version"] = 2`: each line takes its origin from the latest matching `add` in the log, else `outside` with the file's mtime. A one-off pass at start backs up `memory_dir` to `before-v2/` and checks every note's hash after.

**Settings.** `memory_provenance` (Origen de cada línea, on), `memory_invalidate` (Invalidar en vez de borrar, on), `memory_history_max` (Historial por nota, 500).

**Tests.** A table test over every writer kind (person, agent, routine, adviser, app, learning, outside edit) through `record`; migration of fixture notes with and without logs; switches off reproduce today's behaviour.

**Jose decides.** Question 1.

**Risks.** Two lines with the same `plain` share one record.

## Batch 2: one view of what Medra knows (server only, 30–45 min)

**Goal.** One endpoint feeds "Lo que sé de ti": notes, facts, preferences, proposals, and later dimensions.

**Server.** New `memory/view.py`. `GET /memory/about?lang=` returns sections in `memory_view.sections` order (default `facts, preferences, notes, proposals`; `dimensions` reserved). Every item has one shape: `{kind, id, text, origin, valid_from, valid_until, state, actions}`, made by one function, `item_of(kind, raw)`. `POST /memory/about/{kind}/{id}/{action}` (correct, invalidate, restore, forget) goes through `apply(kind, action)`, which routes to `MemoryBook`, `FactBook` or `Profile` and answers with the item as read back from disk.

**Settings.** `memory_view.on` (Un solo sitio para lo que sé de ti, on), `memory_view.sections`.

**Tests.** A table test over every kind × action, including refused pairs, each checking the read-back item.

**Risks.** Many notes: paginate by group.

## Batch 3: "Lo que sé de ti" as the one place (server + phone, 2–3 h)

**Goal.** The person sees and corrects everything in one screen.

**Phone.** `ui/learning/LearningScreen.kt` reads `GET /memory/about` and shows its sections; the note view from `ui/memory/MemoryScreen.kt` moves in as a section (groups, open-in-place editing). Each item shows its origin and dates; invalidated lines struck through under "Historial". One `memoryAction(kind, action)` in Kotlin decides what each item offers, with a table test; actions go through `Removals` with Undo. "Lo que sabe" on an agent's card and the "Recordado" chat card open the same screen. With `memory_view.on` off the old Memoria screen stays.

**Tests.** `memoryAction` table test, `MemoryScreenUiTest` moved over, emulator walk at density 480, Spanish, light and dark, zoomed screenshots against `DESIGN.md` and elastic-ui.

**Jose sees.** The merged screen and the "qué trae" report.

**Risks.** A long screen; sections collapse.

## Batch 4: conversation digests (server only, 30–45 min)

**Goal.** Each finished conversation gets a short summary, the episodic layer.

**Server.** `memory/digest.py`, run inside the nightly consolidation after the learners. It reads conversations with a `done` since the last digested `seq` (kept in `episodes/state.json`), skips incognito and those under `min_messages`, summarises with a new `memory` role (`memory_model`, default the titler's) and writes `episodes/<day>.jsonl`: `{conversation, agent, summary, from_seq, to_seq, at}`. `Gate.decide` gains `Kind.DIGEST`. It joins `GET /offers`, off by default.

**Settings.** `memory_digest.on` (Resumir cada conversación, off), `.min_messages` (4), `.max_per_night` (20), `prompts.digest`.

**Tests.** Fake provider: right conversations, never incognito, idempotent across restarts; gate table test.

**Risks.** Cost per night; capped by `max_per_night`.

## Batch 5: note proposals (server only, 45–60 min)

**Goal.** From each digest, the model proposes add, update or invalidate; the person decides.

**Server.** `memory/proposals.py`. Per digest, it gathers related lines (`notes_search`; hybrid search is phase 3) and asks for Mem0's four operations as JSON. Kept in `memory_dir/proposals.json`: `{id, op, note, line, new, reason, source: {conversation, seq}, untrusted, state, made}`. A rejected one is not proposed again. `POST /memory/proposals/{id}/accept|reject`, accept with optional edited text, applied through `MemoryBook.record(kind=proposal)` and read back. Web, mail or notification content in the conversation marks it `untrusted`.

**Settings.** `memory_proposals.on` (Proponer cambios a tus notas, off), `.max_per_night` (10), `.expire_days` (14), `prompts.memory_proposals`.

**Tests.** LongMemEval-style fixtures (fact updated, contradicted, nothing worth keeping) with a scripted model; accept, edit, reject; dedupe.

**Risks.** Noisy proposals; measure accept rate before raising limits.

## Batch 6: proposals on the phone (server + phone, 1–2 h)

**Goal.** The person accepts, edits or rejects each proposal.

**Phone.** A "Propuestas" section in "Lo que sé de ti": op in words (Añadir, Cambiar, Ya no vale), old and new line, the reason, origin linked to the conversation; Aceptar, Editar y aceptar, Rechazar, with Undo. Where else they show is question 2.

**Tests.** Unit tests for the three ops, emulator walk as in batch 3.

## Order and dependencies

1 → 2 → 3, and 1 → 4 → 5 → 6, with 6 after 3. Batch 4 can run beside 2 or 3 (at most two agents, one Gradle build).
Total about 3–3.5 h of server batches and 3–5 h of phone batches.

## Open questions for Jose

1. When the person removes a line, is "Ya no es así" (invalidate, kept in history, out of the agents' sight) enough, or
   should "Borrar para siempre" sit next to it, also wiping its history?
2. Besides "Lo que sé de ti", should a new proposal show as a quiet row in "Mientras no estabas", or only wait in the
   screen? (It answers "Proposals on the phone", open since 2026-10-20.)
