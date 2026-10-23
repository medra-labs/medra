import json
import shutil
import subprocess

import pytest

from medra.check import faults_in, library_check
from medra.settings import Settings


def test_the_verdict_becomes_sentences_the_model_can_act_on():
    verdict = {"errors": [{"code": "type-mismatch", "component": "Row", "message": 'field "/icon" expects one of [...] but got "nube-rara"'}], "unresolved": ["detail"]}
    assert faults_in(verdict) == ['Row: field "/icon" expects one of [...] but got "nube-rara"', "detail is used but never defined"]
    assert faults_in({"errors": [], "unresolved": []}) == []
    # The statement is named when the reader knows it, so the model can write that one alone.
    assert faults_in({"errors": [{"component": "Row", "statement": "water", "message": "bad"}]}) == ["water (Row): bad"]


def test_nothing_is_checked_when_the_reader_is_off_or_missing(tmp_path):
    assert library_check(Settings(check_enabled=False)) is None
    assert library_check(Settings(check_script=tmp_path / "missing.js")) is None


def test_only_the_screen_is_read_and_a_reader_that_fails_never_blocks(tmp_path):
    script = tmp_path / "check.js"
    script.write_text("")
    seen = []

    def fake(command, input, **_):
        seen.append(input)
        return subprocess.CompletedProcess(command, 0, stdout=json.dumps({"errors": [{"component": "Row", "message": "bad"}], "unresolved": []}), stderr="")

    check = library_check(Settings(check_script=script), run=fake)
    if check is None:
        pytest.skip("Node is not installed")
    assert check("Just words, no screen.") == []
    assert check("Hola.\n```openui-lang\nroot = Reply([a])\n```\nChau.") == ["Row: bad"]
    assert seen == ["root = Reply([a])\n"]

    def broken(command, input, **_):
        raise subprocess.TimeoutExpired(command, 1)

    assert library_check(Settings(check_script=script), run=broken)("```openui-lang\nx\n```") == []


@pytest.mark.skipif(shutil.which("node") is None or not Settings().check_script.exists(), reason="needs Node and the bundled reader")
def test_the_real_reader_finds_an_icon_that_does_not_exist():
    check = library_check(Settings())
    assert check('```openui-lang\nroot = Reply([t])\nt = Text("hola")\n```') == []
    faults = check('```openui-lang\nroot = Reply([r])\nr = Row("a", null, "b", null, null, null, "nube-rara")\n```')
    assert faults and "Row" in faults[0]
