"""A stand-in for the model, for checking the chat on the emulator without a key: it speaks the OpenAI chat format as
a stream and plays a fixed script, slowly enough to see each status line.

- A message with "app" in it asks for app_make (a water tracker), which the phone must allow, then answers.
- A message with "abre" or "open" answers with a screen that holds a Shortcut to the app "agua".
- A turn a routine woke reads the notes, or with "apunta" in its prompt writes to one (which asks), or with "avísame" or
  "notify" sends a notification (services/src/medra/tools/notify.py), then says what it did.
- A message with "recuerda" or "remember" keeps a line in the note "gimnasio" (notes_add, which asks), then says so in a line.
- Anything else reads the notes (notes_list, which needs no question) and answers in a few words.

Run: python3 stand_in_model.py <port>. Point a backend at it with a provider whose base_url is http://127.0.0.1:<port>/v1.
"""

import json
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PAUSE = 0.35  # seconds between chunks, so a status line can be seen and photographed


def chunk(delta: dict, finish: str | None = None) -> bytes:
    body = {"id": "x", "object": "chat.completion.chunk", "created": 0, "model": "stand-in", "choices": [{"index": 0, "delta": delta, "finish_reason": finish}]}
    return f"data: {json.dumps(body)}\n\n".encode()


def tool_call(name: str, arguments: dict) -> list[bytes]:
    return [
        chunk({"role": "assistant", "tool_calls": [{"index": 0, "id": "call_1", "type": "function", "function": {"name": name, "arguments": ""}}]}),
        chunk({"tool_calls": [{"index": 0, "function": {"arguments": json.dumps(arguments)}}]}),
        chunk({}, "tool_calls"),
    ]


def words(text: str) -> list[bytes]:
    parts = [text[i : i + 12] for i in range(0, len(text), 12)]
    return [chunk({"role": "assistant", "content": p}) for p in parts] + [chunk({}, "stop")]


def script(messages: list[dict]) -> list[bytes]:
    last = messages[-1]
    asked = next((m.get("content") or "" for m in reversed(messages) if m.get("role") == "user"), "").lower()
    routine = "your routine" in asked  # a turn a routine woke (services/src/medra/wake)
    notifies = routine and ("avísame" in asked or "notify" in asked)
    if last.get("role") == "tool":
        if notifies:
            sent = "Sent to" in (last.get("content") or "")
            return words("Te he avisado: hoy no tienes nada pendiente." if sent else "Hoy no tienes nada pendiente; no te he avisado.")
        if routine:
            return words("Apunté «pan» en tu lista de la compra." if "apunta" in asked else "Hoy no tienes nada pendiente en tus notas.")
        if "recuerda" in asked or "remember" in asked:
            return words("Lo apunto en «gimnasio»: prefieres entrenar por la tarde.")
        if "app" in asked:
            return words("Hecha: ya puedes apuntar tus vasos de agua.")
        return words("Tienes pocas notas por ahora. ¿Quieres que apunte algo?")
    if notifies:
        return tool_call("notify", {"title": "Tu resumen de la tarde", "line": "Hoy no tienes nada pendiente en tus notas."})
    if routine and "apunta" in asked:
        return tool_call("notes_add", {"name": "Compra", "text": "pan"})
    if routine:
        return tool_call("notes_list", {})
    if "abre" in asked or "open" in asked:
        return words('Aquí la tienes.\n\n```openui-lang\nroot = Reply([s])\ns = Shortcut("agua", "Lleva la cuenta de tus vasos")\n```')
    if "recuerda" in asked or "remember" in asked:
        return tool_call("notes_add", {"name": "gimnasio", "text": "- Prefiere entrenar por la tarde", "group": "routines"})
    if "app" in asked:
        return tool_call("app_make", {"template": "tracker", "params": {"what": "Agua", "unit": "vasos"}, "language": "es"})
    return tool_call("notes_list", {})


class Handler(BaseHTTPRequestHandler):
    def do_POST(self) -> None:
        body = json.loads(self.rfile.read(int(self.headers.get("content-length", 0))) or b"{}")
        self.send_response(200)
        self.send_header("content-type", "text/event-stream")
        self.end_headers()
        for piece in script(body.get("messages", [])):
            self.wfile.write(piece)
            self.wfile.flush()
            time.sleep(PAUSE)
        self.wfile.write(b"data: [DONE]\n\n")

    def log_message(self, *args) -> None:
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 8790), Handler).serve_forever()
