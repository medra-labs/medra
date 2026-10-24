"""Writes the draft "qué trae" page for one release: the version file the server got, its notes' pictures and any
screenshots given, in <out>/<version code>.html with the pictures inside it, so the one file can be sent as it is.

    python3 report.py <medra.json> <notes images folder> <out folder> [screenshot ...]

It is a draft for the person to look over and send; release.sh writes it into docs/local/novedades/, which git ignores.
"""

import base64
import html
import json
import pathlib
import sys

# The page is for Jose, so its few fixed words are in his language. The notes bring their own.
WORDS = {
    "lang": "es",
    "title": "Qué trae la versión {name}",
    "code": "Versión {code} · {name}",
    "pictures": "Capturas",
    "draft": "Borrador escrito por release.sh. Revísalo antes de enviarlo.",
}


def main(argv: list[str]) -> int:
    info_file, images_dir, out_dir, *shots = argv
    info = json.loads(pathlib.Path(info_file).read_text())
    code, name = info["version_code"], info["version_name"]
    notes = info.get("whats_new") or {}
    out = pathlib.Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)

    pictures: dict[str, str] = {}
    sources = [pathlib.Path(images_dir) / n for n in notes.get("images") or []] + [pathlib.Path(s) for s in shots]
    for source in sources:
        if not source.is_file():
            print(f"Not found, left out: {source}", file=sys.stderr)
            continue
        kind = "jpeg" if source.suffix.lower() in (".jpg", ".jpeg") else source.suffix.lower().lstrip(".")
        pictures.setdefault(source.name, f"data:image/{kind};base64,{base64.b64encode(source.read_bytes()).decode()}")

    title = notes.get("title") or info.get("notes") or ""
    items = "".join(f"<li>{html.escape(item.get('text', ''))}</li>" for item in notes.get("items") or [])
    figures = "".join(
        f'<figure><img src="{data}" alt="{html.escape(n)}"></figure>' for n, data in pictures.items()
    )
    page = f"""<!doctype html>
<html lang="{WORDS['lang']}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{html.escape(WORDS['title'].format(name=name))}</title>
<style>
:root {{ --bg: #fbfaf7; --fg: #1d1c1a; --muted: #6b6862; --line: #e4e1da; }}
@media (prefers-color-scheme: dark) {{ :root {{ --bg: #161514; --fg: #ecebe7; --muted: #a29f98; --line: #2e2c29; }} }}
body {{ margin: 0; background: var(--bg); color: var(--fg); font: 16px/1.5 system-ui, sans-serif; }}
main {{ max-width: 720px; margin: 0 auto; padding: 32px 16px; }}
.meta, .draft {{ color: var(--muted); font-size: 14px; }}
li {{ margin: 8px 0; }}
.shots {{ display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 16px; }}
figure {{ margin: 0; }}
img {{ width: 100%; border: 1px solid var(--line); border-radius: 12px; }}
</style>
</head>
<body>
<main>
<p class="draft">{html.escape(WORDS['draft'])}</p>
<h1>{html.escape(title)}</h1>
<p class="meta">{html.escape(WORDS['code'].format(code=code, name=name))}</p>
<ul>{items}</ul>
{f'<h2>{html.escape(WORDS["pictures"])}</h2><div class="shots">{figures}</div>' if figures else ''}
</main>
</body>
</html>
"""
    target = out / f"{code}.html"
    target.write_text(page)
    print(target)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
