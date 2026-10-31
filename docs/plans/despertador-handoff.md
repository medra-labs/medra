# Despertador as alarms: state (2026-10-31)

Built on this branch; open questions are under Open in `docs/DECISIONS.md` (2026-10-31 entries).

- Server: `services/src/medra/alarms.py` (model, carrying the old Despertador over, plans with the last good rule, agent
  tools, actions table, shadow log, active firing with read-back, talk with diff, "Buenos días", catalogue, routes),
  `services/src/medra/alarm_seed.py` and `services/alarms/despertar.template.json`, widgets in
  `services/apps/parts/alarm-clock-widget.html`. Tests: `tests/test_alarms.py`, `tests/test_alarm_widget_looks.py`.
- Phone: `apps/android/.../ui/alarms/`, `alarm/` (rings, music, morning speech), tests in `AlarmsTest`.
- Not verified: the talk proposal card with a real model, hearing the speech, music playback and the file picker, an
  `unless_confirmed` ring end to end, firing against a real Home Assistant.
- Applying Jose's seed in shadow is a manual step for the orchestrator (see the report); it was never run here.
