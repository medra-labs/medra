"""Pages that are swiped one at a time follow one rule (packages/contract/sandbox/medra.css, `.m-snap-x` and `.m-snap-y`):
the browser scrolls and snaps them, a fling stops at the next page, and the scroll stays inside the part. Over every
part Medra ships and every example the app maker reads: none snaps with a rule of its own."""

import re
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
CSS = (ROOT / "packages" / "contract" / "sandbox" / "medra.css").read_text()
SOURCES = sorted((ROOT / "services" / "apps" / "parts").glob("*.html")) + sorted((ROOT / "services" / "skills" / "app-maker").rglob("*.md"))
AXES = ("x", "y")


def rule(selector: str) -> str:
    """The declarations of the stylesheet rule that has [selector] as one of its selectors, all of them joined."""
    plain = re.sub(r"/\*.*?\*/", "", CSS, flags=re.S)
    found = [body for sel, body in re.findall(r"([^{}]+)\{([^{}]*)\}", plain) if selector in [s.strip() for s in sel.split(",")]]
    assert found, selector
    return " ".join(found)


@pytest.mark.parametrize("axis", AXES)
def test_the_shared_rule_scrolls_snaps_stops_and_keeps_the_scroll_inside(axis):
    page = rule(f".m-snap-{axis}")
    assert f"scroll-snap-type: {axis} mandatory" in page
    assert f"overflow-{axis}: auto" in page
    assert "overscroll-behavior: contain" in rule(f".m-snap-{axis}")
    children = rule(f".m-snap-{axis} > *")
    assert "scroll-snap-align: start" in children and "scroll-snap-stop: always" in children and "flex: none" in children


@pytest.mark.parametrize("source", SOURCES, ids=lambda p: p.name)
def test_no_part_snaps_pages_with_a_rule_of_its_own(source):
    text = source.read_text()
    assert not re.search(r"scroll-snap-(type|align)", text), f"{source.name} snaps with its own rule: give the container `m-snap-x` or `m-snap-y`"
    assert not re.search(r"scroll(Left|To)\s*[=(][^;]*(touch|pointer)", text, re.I)


def test_tiempo_slides_its_places_with_the_shared_rule():
    part = (ROOT / "services" / "apps" / "parts" / "weather-app.html").read_text()
    assert re.search(r'class="pages m-snap-x"', part)
    # The dots follow the scroll with a compositor-only move, and a push that says the same thing draws nothing.
    assert "translateX(" in part and "if (now === drawn) return;" in part
