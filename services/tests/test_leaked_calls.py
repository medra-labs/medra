import json

from medra.providers.leaked_calls import LeakedCalls

MARKUP = (
    "<｜｜DSML｜｜ calls>\n<｜｜DSML｜｜ invoke name=\"app_update\">\n"
    "<｜｜DSML｜｜ parameter name=\"app\" string=\"true\">Filo Scroll</｜｜DSML｜｜ parameter>\n"
    "<｜｜DSML｜｜ parameter name=\"params\" string=\"false\">{\"every\": 60, \"what\": \"Filo\"}</｜｜DSML｜｜ parameter>\n"
    "<｜｜DSML｜｜ parameter name=\"screen\" string=\"true\">root = Reply([t])\nt = TextContent(\"<b>hola</b>\")</｜｜DSML｜｜ parameter>\n"
    "</｜｜DSML｜｜ invoke>\n</｜｜DSML｜｜ calls>"
)


def run(pieces):
    leaked = LeakedCalls()
    shown = "".join(leaked.feed(p) for p in pieces)
    rest, calls = leaked.finish()
    return shown + rest, calls


def test_a_tool_call_written_as_text_never_reaches_the_person_and_becomes_a_call():
    text = "Lo cambio ahora. " + MARKUP
    for size in (1, 3, 7, 50, len(text)):
        shown, calls = run([text[i : i + size] for i in range(0, len(text), size)])
        assert shown == "Lo cambio ahora. ", size
        assert len(calls) == 1 and calls[0].name == "app_update"
        args = json.loads(calls[0].arguments)
        assert args["app"] == "Filo Scroll" and args["params"] == {"every": 60, "what": "Filo"}
        assert args["screen"].endswith('TextContent("<b>hola</b>")')


def test_plain_text_with_angle_brackets_passes_whole():
    text = "Si a < b y b <c, entonces a < c. <b>negrita</b>"
    for size in (1, 4, len(text)):
        shown, calls = run([text[i : i + size] for i in range(0, len(text), size)])
        assert shown == text and calls == []
