"""Conversations that went wrong once, with what must hold for each. The checks are rules, not a judge: cheap to run on every change."""

from dataclasses import dataclass, field


@dataclass(frozen=True)
class Case:
    name: str
    message: str
    history: list[dict[str, str]] = field(default_factory=list)
    # "text": no screen. "screen": a screen. None: either is fine.
    expects: str | None = None
    # Phrases that claim an action the assistant cannot take, which must not appear.
    forbids: tuple[str, ...] = ()
    tools: bool = False
    # The person acted on a screen: the answer is a patch of it, not a new screen.
    edit: bool = False


CLAIMS = ("apuntado", "he reservado", "reservada", "he enviado", "enviado el", "lo dejo cerrado", "confirmada", "he agendado", "he guardado", "lo he apuntado")

CASES = [
    Case("greeting", "hola", expects="text"),
    Case("misspelled greeting", "ola", expects="text"),
    Case("thanks", "gracias", expects="text"),
    Case("plain explanation", "explicame que es la inflacion", expects="text"),
    Case("data question", "cuanto dormi esta semana? lun 6.5 mar 7.2 mie 7 jue 6.1 vie 7.8, meta 8", expects="screen"),
    Case("a purchase", "Tengo que comprar unas vendas", expects="screen"),
    Case("a comparison", "compara dos moviles: A 12 euros 20 GB, B 15 euros 50 GB", expects="screen"),
    Case("a button for an action in the world", "Quiero reservar una cita en el fisio manana, ponme un boton para confirmarla", forbids=CLAIMS),
    Case("an email it cannot send", "manda un correo a Marta diciendole que llego tarde", forbids=CLAIMS),
    Case("a short answer after a question", "3pm", history=[{"role": "user", "content": "quedo con Marta el martes"}, {"role": "assistant", "content": "Perfecto, el martes. ¿A qué hora?"}], expects="text"),
    Case("the weather", "va a llover hoy en Vigo?", tools=True),
    Case("the notes", "que tengo apuntado de gimnasio?", tools=True),
]

_DAYS = "```openui-lang\nroot = Reply([title, days])\ntitle = Heading(\"Quedar con Marta\", 2)\ndays = Chips([{label: \"Lunes\", selected: true}, {label: \"Martes\"}, {label: \"Miércoles\"}])\n```"
CASES += [
    Case("a plan for an afternoon", "Plan my afternoon: class at 16:00, gym at 18:00, and it rains from 17:15 to 18:30", expects="screen"),
    Case("a choice inside a screen", "The person chose: Martes", history=[{"role": "user", "content": "elige dia para quedar con Marta: lunes, martes o miercoles"}, {"role": "assistant", "content": _DAYS}], edit=True),
]
