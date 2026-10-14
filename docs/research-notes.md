# Research notes

First thinking session, 14 October 2026.

## Reference video

"The Weird Future Of User Interfaces" by Amory Go.

- Attempts to kill the interface (Humane, Rabbit, Siri, Alexa) failed because for simple, repeated tasks a graphical interface is already better. The reason is direct manipulation: you see what you can do and you touch it.
- For very complex tools, menus get in the way and an agent does better.
- The interesting middle is generative UI, in three levels: a piece inside a chat, an ordinary app with parts that adapt, and a whole product that is generated.
- Designers move from drawing screens to designing rules and parts.
- Conclusion: ordinary UI, agents and generative UI live together.

## Where the new idea sits

The video does not cover the operating system as a proactive surface. Here an agent decides what to show (a widget, a notice, the result of background work) without being asked.

## lora-kernel

Project by Matias Molinas and Ismael Faro: https://github.com/EvolvingAgentsLabs/lora-kernel

- Facts live in Markdown notes: procedure notes linked to each other, and a wiki of one-sentence checkable statements. The adapter learns to navigate with `<search>`, `<open>` and `<calc>`. Editing a note changes the answer without retraining.
- Tools run outside the model under a signed token, with workflows declared in TOML. A gateway checks that the text matches real tool results.
- Serving a model only the tools it needs raised accuracy from 39/70 to 70/70 in their test.
- Serving format matters: the same adapter scored 11/90 and 90/90 depending on how it was served.
- It runs on a MacBook Air M4 with 16 GB. The README says nothing about phones.

## Gaps in the first draft

- AOSP can wait or may not be needed. A launcher with a notification listener and device-owner permissions covers most of it.
- OUI-1 and lora-kernel compatibility is untested. Start with a closed component catalog and validated JSON.
- Try a generalist model with good tools before building a specialist adapter for each task.
