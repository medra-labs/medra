"""`python -m medra.search rebuild`: embed every line of the notes again, ahead of the first search.
`python -m medra.search status`: say which mode runs and how many lines the index holds."""

import argparse
import json
import sys

from medra.memory.book import MemoryBook
from medra.search.notes import NotesSearch, describe
from medra.settings import Settings, load_settings


def main(argv: list[str] | None = None, settings: Settings | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m medra.search")
    parser.add_argument("command", choices=["rebuild", "status"])
    args = parser.parse_args(argv)
    settings = settings or load_settings()
    search = NotesSearch.of(settings, MemoryBook.of(settings))
    if args.command == "rebuild":
        if search.embedder is None:
            print(f"Nothing to build: the search runs as {search.mode} (memory_search.mode = {settings.memory_search.mode}).")
            return 0
        print(f"Embedded {search.rebuild()} lines into {search.folder}.")
        return 0
    status = describe(search)
    if search.cache is not None:
        search.cache.load()
        status["lines"] = len(search.cache.vectors)
    print(json.dumps(status, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
