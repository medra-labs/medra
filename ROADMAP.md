# Roadmap

Provisional. Nothing is scheduled. Each step should leave something that works on its own.

The order changed on 2026-10-17 (see `docs/DECISIONS.md`). From here: client polish and motion, then a small proactive slice, then connections and per-agent memory, then the router and a local model, and last the system making things. The list below keeps the original numbering.

1. **Ideas and docs.** Vision, decisions, design language. Done. The launcher follows the web demo, and whether it is the home screen and whether it shows the apps are settings.
2. **Shell.** A native Android app in Kotlin that can also act as the home screen, with the apps still reachable underneath. It runs in the emulator first, and on a real phone once there is one. A first version exists: it can be the home screen and shows the apps.
3. **Client.** The interface in Compose, in the elastic-ui design language, with a home, a chat and cards that open in place. The catalogue of pieces is written down with test cases the backend shares. The Android client already draws every piece of the contract and plays all the scenarios, with the same files as the web demo.
4. **First agent.** A general agent on a harness of our own in Python: a loop, tools for the agent such as web search and notes, and memory kept as Markdown notes. It talks to a model API at first. Conversations have a history, and each message shows the name and icon of the agent that wrote it.
5. **Specialists.** A router and small specialist models, each for one job. An agent can start others, and agents can talk to each other, all in view of the person.
6. **Proactive layer.** A small always-on watcher that wakes larger models when needed. Each step is optional.
7. **The system makes things.** Skills, agents, mini-apps and adapters created from repeated habits, with suggest or act set per kind. It starts with what the person asks for in words, not with habits: an answer's screen can be saved as an app of their own (a name, an icon, its state kept) and sits in the home grid; the same screens then go on the home screen as widgets; only after that does the system suggest them from what the person repeats.
8. **Deeper system access.** Only if the app with its home screen mode turns out not to be enough.

## Along the way

Things that will come alongside the steps, without a fixed place in the order:

- **A real phone.** One to live with the app day to day, starting with one already at hand. A used Pixel only if a custom ROM gets tested. Each step can then be seen on a real device.
- **Widgets.** Home screen widgets that show Medra's screens: the Ask bar, the day card, an agent at work, and later any app of the person's. Built with Jetpack Glance, which Android 16 and 17 move onto Remote Compose, so one description can render in the launcher. References: Nothing's Essential Apps and Playground (a prompt becomes a widget, with only location, calendar and contacts as permissions, shared through a small hub), Google's Create My Widget (Gemini builds a widget from a sentence), and Tasker for how far people take their own phones.
- **Landing page.** Done, in English and Spanish: the question, what Medra is, the demo playing in a phone and where it stands. It reuses the demo and its scenarios, so the landing, the demo and later the app all show the same moments.
- **Web demo.** A browser version with sample data, so anyone can try Medra without installing anything. The first version exists, with 21 scenarios and no model. Next come more scenarios from real cases and logs, and a place to host it.
- **OpenUI.** Open an issue, and maybe contribute a Compose renderer, if the project is interested.
- **Hero image or short clip for the README,** once something runs and there is something to show.
- **Name and domain check** before any public launch.
- **License,** decided when the repository opens.
- **Spanish versions** of the public pages. The landing and the README have them.

Open questions are tracked in `docs/DECISIONS.md`.
