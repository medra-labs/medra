# Medra services

The backend. For now it runs one agent that answers with a screen, written in OpenUI Lang and streamed to the app.

```
uv sync
uv run pytest
uv run uvicorn medra.server:create_app --factory --port 8000
```

The key for a model provider goes in the repository's `.env`, as `DEEPSEEK_API_KEY`. Nothing else names DeepSeek:
`src/medra/settings.py` maps a model name (`default`, `strong`) to a provider and its model, and a `medra.toml` in the
repository overrides any of it. A new provider that speaks the OpenAI chat format is one more entry.

The model answers in plain text, and when a screen helps it puts it in a fenced `openui-lang` block that starts with `root = Reply([...])`. The words around the block are chat text. `GET /agents/{id}` gives a client what a conversation's header shows (name, icon, role).

`POST /chat` takes `{ "message": "...", "agent": "general", "history": [] }` and answers with server-sent events:
`delta` for each piece of text, `retry` when the screen is discarded for a corrected one, `done` with the whole text,
`error` if the stream fails. Agents are the manifests in `agents/`.

The reader that finds faults in a screen lives in the clients, so the repair loop runs only when a `check` is given
to the app. Nothing gives it one yet.

Tools live in `src/medra/tools`. Each is an MCP tool plus a function, and an agent can use only the ones its manifest lists.
A call is allowed, asked or denied by `decide` in `harness/manifest.py`. Asking needs the app to show the person a question,
which is not built, so a tool that would ask does not run and the model is told. The notes are Markdown files in `data/notes`
(ignored by git). The weather needs no key. The loop streams `status` events with what a tool is doing.

## Evals

`uv run python -m evals.run [case name ...]` sends the conversations in `evals/cases.py` to the real model and checks each
reply with rules: words where words are enough, a screen where a screen helps, no claim of an action it cannot take, no list
markers in plain text, and a screen that OpenUI's reference reader accepts (`packages/library`, `npm run check`). Each case is
a conversation that once went wrong. It spends a few model calls, so it runs by hand after a change to a prompt, a piece
description or a tool, not on every test.
