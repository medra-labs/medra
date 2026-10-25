# OpenUI for Kotlin

What it would take to read OpenUI Lang on Android, found on 17 October 2026, from the OpenUI repository and spec and from the DeepSeek docs. It was written before anything was built.

Status: built since. Medra reads OpenUI Lang with a Kotlin core of its own, `packages/openui-kotlin`, checked with the spec's conformance fixtures and used by the Android app as a library (`DECISIONS.md`, Made, 2026-10-17). The rest of this page is the research as it was.

## What OpenUI is

A short, line-based language the model writes to describe a screen. Each line names a value, and a name can be used before it is defined:

```
root = Card([header, chart])
header = Header("Monthly Revenue")
chart = BarChart(labels, [series])
```

The client parses it as it streams, so every partial text is a valid page. A mistake drops the smallest broken piece and the rest still renders. State, expressions and actions run in the client, with no round trip to the model. The claim is up to 67% fewer tokens than the same screen in JSON. That figure is OpenUI's own.

## The state of the spec

OpenUI 1.0 has a written spec (`spec/` in [thesysdev/openui](https://github.com/thesysdev/openui)) made for other implementations:

- `language.md` has the grammar (about 30 lines of EBNF), the entry rules, hoisting, evaluation, streaming, state, actions, incremental editing and the error codes.
- `fixtures/1.0/` has 59 conformance cases in eight areas: grammar, entry, streaming, evaluation, state, actions, editing and errors. Each is an input and the JSON that a correct client must produce. A client claims conformance by passing them.
- `prompt.md` describes the library spec, the system prompt and the message format.

The TypeScript core, `lang-core`, is about 6,700 lines for the parser and the runtime, without telemetry. Vue, Svelte and Angular renderers exist on top of it, between 600 and 2,500 lines each. React is the reference.

## What already exists for Kotlin

- Issue [#395](https://github.com/thesysdev/openui/issues/395), "Native Kotlin integration", is open and labelled `help wanted`. It asks for what Medra needs: typed component libraries, prompt generation, a streaming parser and a Compose renderer.
- Pull request [#614](https://github.com/thesysdev/openui/pull/614) answers it. It adds about 1,400 lines in one commit from 7 June, with no review or comment since. Its parser is 529 lines and it has 4 tests, which the author did not run because Gradle was not installed. The TypeScript parser alone is ten times that, so it is a subset. It looks like a starting point, not an implementation of 1.0.
- No other Kotlin or Compose port turned up in a GitHub search.

## Ways to get it into the app

| Way | What it takes | What it costs |
| --- | --- | --- |
| Write the Kotlin core against the spec | Lexer and parser, hoisting and entry, streaming with implicit closing, evaluator and the 15 built-ins, errors and recovery, state and actions, editing. Queries and mutations can wait. The 59 fixtures are the test. | Most work, no extra runtime. The core is plain Kotlin and its tests run on the JVM. |
| Run `lang-core` in an embedded JavaScript engine | Bundle the core, load it in an engine such as QuickJS, pass chunks in and read the tree out as JSON. | Least code. It adds a second runtime to a launcher, with its size, start time and debugging. The notes in `DECISIONS.md` already say it needs a one-day test. |
| A simpler format of our own, as Kolmi has | A grammar of about 150 lines. | Cheap, but it is not OpenUI and nothing outside Medra reads it. |
| Keep JSON | What the app reads today. | Nothing new. See the next section. |

## Why the format matters with DeepSeek

DeepSeek's JSON output mode only promises valid JSON (`response_format` of `json_object`). The docs do not mention that it enforces a schema, and they warn that the content may come back empty. A model that writes JSON for Medra therefore needs checking and repair on our side, and a streamed JSON tree is not a valid page until it closes. OpenUI Lang is built for exactly that: it renders every partial text, and drops only what is broken. This is an argument, not a measurement. It has not been tried with DeepSeek.

## Where the prompt comes from

The library, meaning the pieces Medra draws, would be written once as an OpenUI library spec. The system prompt is generated from it. The generator is 794 lines of TypeScript in `lang-core`. The backend is in Python, so the cleanest way is to generate the prompt in the pnpm workspace, next to the contract, and ship it as a file the backend reads. That avoids a second port.

One thing changes. The scenarios jump between steps with `to: 3`, which only means something in a scripted demo. In OpenUI the equivalent is an action such as `@ToAssistant("...")` that goes back to the model. The pieces stay the same.

## Where it stands

The Kotlin core is written: `packages/openui-kotlin`. It reads OpenUI Lang 1.0 with streaming, evaluation, state, actions and edit merging, and it passes all 59 conformance fixtures at both levels, plus its own tests. The module's README says what is missing. The Android app does not use it yet.

## The plan that was followed

1. A plain Kotlin module with the lexer, the parser and the program model, tested against the `grammar`, `entry` and `errors` fixtures.
2. Streaming and editing, against `streaming` and `editing`.
3. The evaluator, state and actions, against `evaluation`, `state` and `actions`.
4. The library spec for Medra's pieces and a mapper from the OpenUI tree to the pieces the app already draws.
5. Offer the module to OpenUI as the answer to #395, or start from #614 together with its author.

Steps 1 to 3 are done. Step 4 is half done: `packages/library` describes the pieces as an OpenUI library, derived from the contract, and `pnpm --filter @medra/library generate` writes `generated/library.json` and `generated/prompt.txt`, which the Kotlin tests read. The module is wired into `apps/android` as a composite build, and `OpenUiMapper` turns a session's tree into the app's `Piece`, with the statement name as the id of a pressed piece so a tap goes back to `Session.click`. Two limits: a button written inline in an array has no statement, so it cannot be tapped (the prompt already asks for references), and a piece the contract decoder rejects (half a value while the text is still arriving) is left out and reported as `invalid-piece` instead of crashing. A sample in `packages/library/samples` streams into the app on the emulator with `adb shell am start -n dev.medra.app/.MainActivity --es openui morning`, and draws with the same pieces as the scenarios. A reply is plain text, a screen, or both, as `docs/DESIGN.md` says of conversations: the model writes words as plain text and puts a screen in one fenced block (`root = Reply([...])`, a frameless component that the app draws as a group). The app splits the text at the fence, shows the words as they arrive and reads the block into a session. The Ask bar on the home screen opens a chat that sends the message to `services` (the emulator reaches the computer at `10.0.2.2:8000`), reads the stream into a session and draws the screen as it fills in. A tap inside a screen writes nothing in the thread. The app tells the model what was chosen with `edit: true`, the model answers with a patch (only the statements that change), and `Editing.merge` joins it into the turn's screen, which changes where it is. Checked on the emulator with DeepSeek: a question about a week of sleep came back as a card with a figure and bars. Not checked: the layout with the keyboard open, and a tap on a pressed piece of a model-written screen. The agent can use tools: `services/src/medra/tools` has the person's notes (read only) and the weather from Open-Meteo, as MCP tools with a permission decided by the manifest. The weather reaches out to the web, so it asks by default, and the general agent has a grant that lets it run. While a tool runs, the app shows a line of status. Asking is not built yet: a tool that needs approval does not run, and the model is told so. Conversations are saved on the phone, one JSON file each (the person's words and the assistant's text, from which the screens are read again), and the home screen lists them newest first with the same thread rows as the scenarios. Then step 5.
