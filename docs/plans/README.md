# Plans to v1 and after

The roadmap in `DECISIONS.md` ("Roadmap to v1 and after") split into batches. Every feature is optional: it has a
setting, and with it off Medra works as before. Each file lists its batches, what each touches and the questions that
are still open.

| File | Covers |
|---|---|
| `phase-1-memory.md` | Phase 1: memory with origin and validity, one view of what Medra knows, conversation summaries, note proposals |
| `phase-2-5-day-and-phone.md` | Phase 2: places, visits, episodes and sleep. Phase 5: on-device OCR, speech and translation as resources |
| `phase-3-4-decide-and-know.md` | Phase 3: hybrid search, event router, learned wake model. Phase 4: the learned form of answers |
| `native-navigation.md` | Under study: drop the own bar and hold Home through the assistant role |
| `keyboard-ownership.md` | Planned: the keyboard belongs to what shows a field, the home never reads it |
| `open-home.md` | Planned: an open home, a composition the person or the agent edits, with shared style values and an open registry of pieces |
| `library.md` | Planned: a library of pieces on the web and for the agent, built before the web is published |
| `v1-and-phase-6.md` | v1: optional-feature registry, robustness, battery, audit, polish. Phase 6: moving Jose's own system into Medra |

## Order

Phone batches run one at a time (one Gradle build on this machine).

1. Phase 1: 1.1 → 1.2 → 1.3, and 1.1 → 1.4 → 1.5 → 1.6, with 1.6 after 1.3.
2. Phase 2: 2.1 → 2.2 → 2.3 → 2.4 → 2.5; 2.6 after 2.4; 2.7 after 2.1 and 2.3. Phase 5 (5.1 → 5.2 → 5.3) does not
   depend on phase 2 and can run beside it.
3. Phase 3: 3.1 → 3.2 → 3.3, then 3.4 (shadow) and, once there is enough data, 3.5.
4. Phase 4: 4.1 → 4.2 → 4.3 → 4.4, then 4.5 and 4.6.
5. v1: V1 → V3 → V8 → V2 → R1–R6 (routines of fixed steps, `docs/PLATFORM.md`) → V4 → V9 → V5 → V6 → V7. V9 (added 2026-10-24, Jose): a periodic backup of the
   server's data and a way to export or delete all of it.
6. Phase 6: P1 → P2 → P4 → P5 → P7 → P3 → P6 → P8.

The learned wake model (3.5) and learned form (4.x) need weeks of data before they act, so they are built early and
stay in shadow while the rest goes on.
