"""Every text tone against every surface it sits on, in light and dark, on all three sides: the tokens a part and a
generated app get (packages/contract/sandbox/medra.css), the web demo's (apps/web/src/styles.css) and the phone's
theme (apps/android/.../theme/Color.kt). Small text needs 4.5:1 (WCAG AA), the same bar the app maker's look check uses."""

import re

import pytest

from medra.maker.render import ROOT

SANDBOX_CSS = ROOT / "packages" / "contract" / "sandbox" / "medra.css"
WEB_CSS = ROOT / "apps" / "web" / "src" / "styles.css"
COLOR_KT = ROOT / "apps" / "android" / "app" / "src" / "main" / "java" / "dev" / "medra" / "app" / "theme" / "Color.kt"

SMALL, LARGE = 4.5, 3.0
SURFACES = ("ground", "surface", "raised")
# Each text tone, the surfaces it sits on, and the ratio it needs. None of them is kept for large text only, so all
# need the small-text bar. Muted must stay quieter than fg2, which stays quieter than fg.
TEXT = {
    "fg": (SURFACES, SMALL),
    "fg2": (SURFACES, SMALL),
    "muted": (SURFACES, SMALL),
    "fill-ink": (("fill",), SMALL),
}


def luminance(hex_color: str) -> float:
    channels = [int(hex_color[i : i + 2], 16) / 255 for i in (0, 2, 4)]
    linear = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in channels]
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]


def contrast(a: str, b: str) -> float:
    la, lb = sorted((luminance(a), luminance(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def css_block(css: str, selector: str) -> dict[str, str]:
    start = css.index(selector + " {")
    body = css[start : css.index("}", start)]
    return {name: value.lower() for name, value in re.findall(r"--([\w-]+):\s*#([0-9a-fA-F]{6})\b", body)}


def css_themes(css: str, light: str, dark: str) -> dict[str, dict[str, str]]:
    base = css_block(css, light)
    return {"light": base, "dark": {**base, **css_block(css, dark)}}


def kotlin_themes() -> dict[str, dict[str, str]]:
    colors = dict(re.findall(r"val (\w+) = Color\(0xFF([0-9A-Fa-f]{6})\)", COLOR_KT.read_text()))

    def theme(suffix: str, fill_ink: str) -> dict[str, str]:
        return {
            "ground": colors[f"Ground{suffix}"],
            "surface": colors[f"Surface{suffix}"],
            "raised": colors[f"Raised{suffix}"],
            "fg": colors[f"Ink{suffix}"],
            "fg2": colors[f"InkSecondary{suffix}"],
            "fill": colors[f"Fill{suffix}"],
            "fill-ink": colors[fill_ink],
        }

    # Theme.kt: onPrimary (text on the fill) is RaisedLight in light and GroundDark in dark.
    return {"light": theme("Light", "RaisedLight"), "dark": theme("Dark", "GroundDark")}


def sides() -> dict[str, dict[str, dict[str, str]]]:
    web = WEB_CSS.read_text()
    web_themes = css_themes(web, ":root", ':root[data-theme="dark"]')
    # The demo also turns dark when the system is dark; that block must say the same as the forced one.
    assert css_block(web, ':root:not([data-theme="light"])') == css_block(web, ':root[data-theme="dark"]')
    return {
        "sandbox": css_themes(SANDBOX_CSS.read_text(), ":where(:root)", ':where(:root[data-theme="dark"])'),
        "web": web_themes,
        "android": kotlin_themes(),
    }


CASES = [
    (side, theme, text, surface, need)
    for side, themes in sides().items()
    for theme, tokens in themes.items()
    for text, (surfaces, need) in TEXT.items()
    if text in tokens
    for surface in surfaces
]


@pytest.mark.parametrize(("side", "theme", "text", "surface", "need"), CASES, ids=lambda v: str(v))
def test_text_reads_on_its_surface(side, theme, text, surface, need):
    tokens = sides()[side][theme]
    ratio = contrast(tokens[text], tokens[surface])
    assert ratio >= need, f"{side} {theme}: --{text} #{tokens[text]} on --{surface} #{tokens[surface]} is {ratio:.2f}:1"


@pytest.mark.parametrize("side", ["sandbox", "web", "android"])
@pytest.mark.parametrize("theme", ["light", "dark"])
def test_quieter_tones_stay_quieter(side, theme):
    tokens = sides()[side][theme]
    tones = [t for t in ("fg", "fg2", "muted") if t in tokens]
    for surface in SURFACES:
        ratios = [contrast(tokens[t], tokens[surface]) for t in tones]
        assert ratios == sorted(ratios, reverse=True), f"{side} {theme} on {surface}: {dict(zip(tones, ratios))}"


def test_every_side_has_every_text_tone_it_draws():
    found = sides()
    assert {"fg", "fg2", "muted", "fill-ink"} <= found["sandbox"]["light"].keys()
    assert {"fg", "fg2", "muted", "fill-ink"} <= found["web"]["dark"].keys()
    assert {"fg", "fg2", "fill-ink"} <= found["android"]["dark"].keys()
