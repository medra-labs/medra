"""The app maker's base widget templates (skills/app-maker/references/widgets/) as the builder reads them: their
breakpoints are named, not written, so they follow the settings (app_maker_widget_breakpoints), and the guide lists the
sizes the maker checks (app_maker_widget_sizes) as they are set."""

from pathlib import Path

from medra.settings import Settings

TEMPLATES = Path(__file__).resolve().parents[3] / "skills" / "app-maker" / "references" / "widgets"


def widget_fills(settings: Settings) -> dict[str, str]:
    """The names a template or the guide uses, with their values now: `{widget_narrow}` (the widest a two-cell widget
    is), `{widget_wide}` (one past it), `{widget_short}` (the tallest a one-row widget is), `{widget_taller}` (one past
    it), `{widget_tall}` (from where a widget is tall), all in dp, and `{widget_sizes}`, the sizes the maker checks."""
    bp = settings.app_maker_widget_breakpoints
    sizes = ", ".join(f"{name} ({w} by {h} dp)" for name, (w, h) in settings.app_maker_widget_sizes.items())
    return {
        "{widget_narrow}": str(bp.narrow_dp),
        "{widget_wide}": str(bp.narrow_dp + 1),
        "{widget_short}": str(bp.short_dp),
        "{widget_taller}": str(bp.short_dp + 1),
        "{widget_tall}": str(bp.tall_dp),
        "{widget_sizes}": sizes,
    }


def fill(text: str, settings: Settings) -> str:
    """[text] with the widget names filled in; any other brace (CSS, a script) is left as it is."""
    for name, value in widget_fills(settings).items():
        text = text.replace(name, value)
    return text


def widget_template(name: str, settings: Settings) -> str:
    """One base template (small, medium, large, strip) as the builder reads it."""
    return fill((TEMPLATES / f"{name}.html").read_text(encoding="utf-8"), settings)
