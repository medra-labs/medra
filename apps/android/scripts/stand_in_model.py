"""A stand-in for the model, for checking the chat on the emulator without a key: it speaks the OpenAI chat format as
a stream and plays a fixed script, slowly enough to see each status line.

- A message with "app" in it asks for make_app, which hands the job to the app maker's roles (services/src/medra/maker):
  the planner asks two questions in one card and writes a plan the person approves, and the builder starts a water
  app from the hydration template, tries it, looks at it (which checks it first) and delivers it, one step every
  STEP_PAUSE seconds so each line of the build can be seen. Then the agent says the app is made.
- A message with "abre" or "open" answers with a screen that holds a Shortcut to the app "agua".
- A turn a routine woke reads the notes, or with "apunta" in its prompt writes to one (which asks), or with "avísame" or
  "notify" sends a notification (services/src/medra/tools/notify.py), then says what it did.
- A message with "recuerda" or "remember" keeps a line in the note "gimnasio" (notes_add, which asks), then says so in a line.
- An app's own agent ("Ask this app"): "apunta ... 5" logs 5 through app_data, anything else reads the app; then one line.
- A message with "semana" answers with a week of bars that are all zero so far (a top of 0 while the screen is written),
  streamed slowly, for checking that a data piece never crashes while it arrives.
- A message with "lisboa" answers with three rows that open a page each (@Open); the page is written slowly, its root
  first and then each piece, so it can be seen growing piece by piece.
- A message with "hidratación" or "hydration" answers with a day of water whose Row puts an icon name in its `app` (the fault seen on
  Jose's server, which the server fixes by itself) and names a piece it never writes (which the model must correct). Told
  to correct only the statements with faults, it writes the missing one after STEP_PAUSE * 2 seconds, so the screen held
  while it is fixed can be seen; told to write the whole screen, it writes it again.
- A message that asks the phone to do something calls the phone action for it (services/src/medra/tools/phone.py):
  "alarma", "temporizador", "calendario", "llegar", "llama", "comparte", "correo", "sms", "ajustes", "enlace" or
  "abre la app <name>". Then it says in a line what the phone answered.
- A message with "pasos" or "steps" makes three calls that need no question (list the notes, search them, read one), one
  every STEP_PAUSE seconds, before its first words, so the steps drawn under the status line can be seen.
- A glance at a selection (services/src/medra/explain.py) answers with one sentence and a small card; its fuller answer
  ("asked for more") with a few lines and rows. A message with "copérnico" answers with a paragraph to select words in.
- Anything else reads the notes (notes_list, which needs no question) and answers in a few words.

Run: python3 stand_in_model.py <port>. Point a backend at it with a provider whose base_url is http://127.0.0.1:<port>/v1.
"""

import json
import os
import re
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PAUSE = 0.35  # seconds between chunks, so a status line can be seen and photographed
STEP_PAUSE = float(os.environ.get("STEP_PAUSE", "2.5"))  # seconds before each of the builder's calls: a real model takes this long and more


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


def inside_app(messages: list[dict], asked: str) -> list[bytes]:
    """An app's own agent ("Ask this app"): "apunta ... 5" logs 5 with app_data, anything else reads the app, then a line."""
    last = messages[-1]
    if last.get("role") == "tool":
        try:
            told = json.loads(last.get("content") or "{}")
        except ValueError:
            return words("No he podido leer la app.")
        summary = told.get("summary") or {}
        figure = summary.get("ring_sub") or summary.get("today_text") or summary.get("total_text") or f"{len(told.get('entries') or [])} registros"
        return words(("Apuntado. " if "apunta" in asked else "") + f"Llevas {figure}.")
    found = re.search(r"(\d+(?:[.,]\d+)?)", asked)
    if "apunta" in asked and found:
        return tool_call("app_data", {"action": "add", "values": {"value": float(found.group(1).replace(",", "."))}})
    return tool_call("app_data", {"action": "read"})


def tools_done(messages: list[dict]) -> list[str]:
    """The tools this turn has called so far, in order."""
    return [c["function"]["name"] for m in messages if m.get("role") == "assistant" for c in m.get("tool_calls") or []]


def planner(messages: list[dict]) -> list[bytes]:
    """The app planner: two questions in one card, then the plan, which the person approves on the phone."""
    done = tools_done(messages)
    if "ask_person" not in done:
        return tool_call("ask_person", {"language": "es", "questions": [
            {"header": "Vasos", "question": "¿De qué tamaño son tus vasos?", "options": [
                {"label": "250 ml (Recomendado)", "description": "Un vaso normal."}, {"label": "330 ml", "description": "Una lata o un vaso grande."}]},
            {"header": "Meta", "question": "¿Cuánta agua quieres beber al día?", "options": [
                {"label": "2 L (Recomendado)", "description": "Lo habitual para un adulto."}, {"label": "1,5 L", "description": "Una meta más suave."}]},
        ]})
    if "plan_write" not in done:
        return tool_call("plan_write", {
            "name": "Agua", "subject": "App para el agua", "language": "es", "assumed": [],
            "plan": "Para qué: llevar el agua que bebes cada día, vaso a vaso.\nQué muestra:\n- Un vaso grande que se llena hasta la meta del día, con lo que llevas y lo que falta.\n"
            "- Tus vasos, para apuntar uno con un toque.\n- La semana, día a día.\nQué guarda: cada vaso con su hora.",
            "design": {"kind": "hydration", "feel": "Fresca y tranquila.", "interaction": "Tocar un vaso para servirlo.", "life": "El agua sube y se asienta.", "structure": "Un vaso grande y los vasos de la persona."},
        })
    return words("El plan está aprobado; el constructor empieza.")


BUILD = [
    ("app_new", {"template": "hydration", "params": {"what": "Agua", "cups": "250, 330"}, "widget": False, "language": "es"}),
    ("app_read", {"what": "app"}),
    ("app_try", {"calls": [{"action": "add", "values": {"value": 250}}]}),
    ("app_look", {}),
    ("app_deliver", {}),
]


def builder(messages: list[dict]) -> list[bytes]:
    """The app builder: one call of BUILD per step, then its report. A call that was refused is not tried again."""
    step = len(tools_done(messages))
    if step < len(BUILD):
        time.sleep(STEP_PAUSE)
        return tool_call(*BUILD[step])
    return words("Hecha: un vaso que se llena con tus vasos de 250 y 330 ml. La comprobé, la probé con un vaso y la miré en claro y oscuro.")


# Words in a message, and the phone action each one asks for (services/src/medra/tools/phone.py).
PHONE = [
    ("alarma", "phone_alarm", {"hour": 7, "minute": 0, "label": "Gimnasio"}),
    ("temporizador", "phone_timer", {"seconds": 600, "label": "Pasta"}),
    ("calendario", "phone_event", {"title": "Dentista", "start": "2026-10-24T18:00", "end": "2026-10-24T19:00", "location": "Rúa Urzaiz 5, Vigo"}),
    ("llegar", "phone_map", {"place": "Praza de España, Vigo", "directions": True, "mode": "walking"}),
    ("llama", "phone_dial", {"number": "+34 600 123 456"}),
    ("comparte", "phone_share", {"text": "Nos vemos a las 8 en la plaza"}),
    ("correo", "phone_email", {"to": ["ana@example.org"], "subject": "La cena", "body": "¿Te va el viernes?"}),
    ("sms", "phone_sms", {"to": "600123456", "body": "Llego en 10 minutos"}),
    ("ajustes", "phone_settings", {"page": "wifi"}),
    ("enlace", "phone_open_url", {"url": "https://developer.android.com/guide/components/intents-common"}),
]


def phone(asked: str) -> list[bytes] | None:
    """The phone action a message asks for, or None."""
    found = re.search(r"abre la app (.+)", asked)
    if found:
        return tool_call("phone_open_app", {"name": found.group(1).strip()})
    for word, name, args in PHONE:
        if word in asked:
            return tool_call(name, args)
    return None


def script(messages: list[dict]) -> list[bytes]:
    last = messages[-1]
    system = messages[0].get("content") or ""
    if "You are Medra's app planner" in system:
        return planner(messages)
    if "You are Medra's app builder" in system:
        return builder(messages)
    asked = next((m.get("content") or "" for m in reversed(messages) if m.get("role") == "user"), "").lower()
    if "You live inside the person's app" in (messages[0].get("content") or ""):
        return inside_app(messages, asked)
    routine = "your routine" in asked  # a turn a routine woke (services/src/medra/wake)
    notifies = routine and ("avísame" in asked or "notify" in asked)
    if "wants a glance at it" in asked:
        return words(
            'El Sol en el centro y la Tierra girando a su alrededor.\n\n```openui-lang\nroot = Reply([d])\n'
            'd = Callout("Heliocentrismo", "Modelo del cosmos con el Sol en el centro", "neutral", null, "quiet")\n```'
        )
    if "asked for more" in asked:
        return words(
            'Es el modelo en el que los planetas, la Tierra incluida, giran alrededor del Sol.\n\n```openui-lang\nroot = Reply([a, b])\n'
            'a = Row("Copérnico lo publica", null, "1543", "De revolutionibus", "neutral", "book-open")\n'
            'b = Row("Galileo lo apoya con el telescopio", null, "1610", "Sidereus nuncius", "neutral", "telescope")\n```\n'
            'En este texto es el cambio que Copérnico propone frente a Ptolomeo.'
        )
    if "copérnico" in asked or "copernico" in asked:
        return words(
            "Copérnico propuso un modelo heliocéntrico en el siglo XVI, aunque tardó décadas en aceptarse entre los astrónomos de su época. "
            "Hasta entonces dominaba el modelo geocéntrico de Ptolomeo, que explicaba el movimiento de los planetas con epiciclos."
        )
    if "pasos" in asked or "steps" in asked:
        calls = [("notes_list", {}), ("notes_search", {"query": "vuelos"}), ("notes_read", {"name": "gimnasio"})]
        since = max((i for i, m in enumerate(messages) if m.get("role") == "user"), default=0)
        done = len(tools_done(messages[since:]))
        time.sleep(STEP_PAUSE)
        if done < len(calls):
            return tool_call(*calls[done])
        return words("He mirado tus notas, buscado «vuelos» y leído «gimnasio»: no hay vuelos apuntados todavía.")
    if last.get("role") == "tool" and tools_done(messages)[-1:] and tools_done(messages)[-1].startswith("phone_"):
        told = last.get("content") or ""
        return words("Hecho: lo tienes en pantalla." if told.startswith(("Done on the phone", "Opened")) else "No ha salido: " + told[:120])
    if last.get("role") == "tool":
        if notifies:
            sent = "Sent to" in (last.get("content") or "")
            return words("Te he avisado: hoy no tienes nada pendiente." if sent else "Hoy no tienes nada pendiente; no te he avisado.")
        if routine:
            return words("Apunté «pan» en tu lista de la compra." if "apunta" in asked else "Hoy no tienes nada pendiente en tus notas.")
        if "recuerda" in asked or "remember" in asked:
            return words("Lo apunto en «gimnasio»: prefieres entrenar por la tarde.")
        if "app" in asked:
            told = last.get("content") or ""
            return words("Hecha: ya puedes apuntar tus vasos de agua." if "Agua" in told and "not" not in told[:40].lower() else "No he podido hacerla: " + told[:160])
        return words("Tienes pocas notas por ahora. ¿Quieres que apunte algo?")
    if notifies:
        return tool_call("notify", {"title": "Tu resumen de la tarde", "line": "Hoy no tienes nada pendiente en tus notas."})
    if routine and "apunta" in asked:
        return tool_call("notes_add", {"name": "Compra", "text": "pan"})
    if routine:
        return tool_call("notes_list", {})
    asked_phone = phone(asked) if not routine else None
    if asked_phone is not None:
        return asked_phone
    if "write only the statements" in asked:
        time.sleep(STEP_PAUSE * 2)
        return words('```openui-lang\ntip = Callout("Te faltan 2 vasos", "Uno con la comida y otro a media tarde.", "neutral", null, "quiet")\n```')
    if "write the whole screen again" in asked:
        time.sleep(STEP_PAUSE * 2)
        return words(WATER.replace("root = Reply([intro, water, glasses, tip])", "root = Reply([intro, water, glasses])"))
    if "hidrat" in asked or "hydrat" in asked:
        return words(WATER)
    if "semana" in asked:
        return words(
            'Esta semana llevas poco.\n\n```openui-lang\nroot = Reply([m, b])\n'
            'm = Metric("Agua hoy", "0", [0, 0, 0, 0, 0, 0, 0], "L", "Aún nada", 0, ["L", "M", "X", "J", "V", "S", "D"], [0, 0, 0, 0, 0, 0, 0], 0, 2)\n'
            'b = Bars([0, 0, 0, 0, 0, 0, 0], "Litros por día", ["L", "M", "X", "J", "V", "S", "D"], 6, 2, 0, "L")\n```\nApunta lo que bebas y lo verás aquí.'
        )
    if "opens as a page of its own" in asked:
        return page()
    if "lisboa" in asked:
        return words(
            'Tres sitios para empezar.\n\n```openui-lang\nroot = Reply([a, b, c])\n'
            'a = Row("Alfama", @Open("Alfama", "Una ruta a pie por Alfama"))\n'
            'b = Row("Belém", @Open("Belém", "Qué ver en Belém"))\n'
            'c = Row("Chiado", @Open("Chiado", "Cafés y librerías del Chiado"))\n```'
        )
    if "abre" in asked or "open" in asked:
        return words('Aquí la tienes.\n\n```openui-lang\nroot = Reply([s])\ns = Shortcut("agua", "Lleva la cuenta de tus vasos")\n```')
    if "recuerda" in asked or "remember" in asked:
        return tool_call("notes_add", {"name": "gimnasio", "text": "- Prefiere entrenar por la tarde", "group": "routines"})
    if "app" in asked:
        return tool_call("make_app", {"request": asked, "language": "es"})
    return tool_call("notes_list", {})


WATER = (
    "Así vas hoy con el agua.\n\n```openui-lang\nroot = Reply([intro, water, glasses, tip])\n"
    'intro = Text("Llevas tres cuartos de lo que te propusiste.")\n'
    'water = Row("Agua", null, "1,5 l de 2 l", "hoy", "neutral", "glass-water")\n'
    'glasses = Progress("Vasos", 0.75)\n```\nSigue así.'
)


def page() -> list[bytes]:
    """A page opened by a tap, written slowly enough to see it grow piece by piece: its root first, then each piece."""
    time.sleep(STEP_PAUSE)
    return words(
        "Una ruta corta por el barrio más antiguo.\n\n```openui-lang\nroot = Reply([intro, stops, tip, more])\n"
        'intro = Metric("Duración", "2 h", [1, 2], "h", "A pie", 2, ["Ida", "Vuelta"], [1, 2], 0, 3)\n'
        'stops = Carousel([{title: "Sé de Lisboa", find: "Lisbon Cathedral"}, {title: "Miradouro de Santa Luzia", find: "Miradouro Santa Luzia"}, {title: "Castillo de San Jorge", find: "Sao Jorge Castle"}], "poster")\n'
        'tip = Row("Mejor al atardecer, cuando baja el calor")\n'
        'more = Button("Otra ruta", @ToAssistant("Enséñame otra ruta"))\n```'
    )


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
