# A library of pieces

Status: planned (2026-11-07). Steps 1 and 2 of the order are built (2026-11-07; the page is typechecked and was seen in a browser, not published). It comes from Jose's wish for a part of Medra's web that works as a library or marketplace of generic elements like the ones people make for their phones, and that the agent can consult.

## The idea

A library of things Medra can add: widgets, apps, and later whole looks. It has two readers. A person browses it on a page of the web, sees how each one looks and adds it to their own Medra. The agent reads the same entries before it makes something from nothing: when a request is not very specific, it first looks for an entry that already does it, and adapts that one. It saves work and makes the same thing come out the same way twice.

The web is not published and nothing here depends on it being so. The page can be built now inside `apps/web`, and it works with no server of its own, because the library is data in the repository.

## What exists

- App templates in `services/apps` (counter, countdown, hydration, mood, sleep, weather, tracker, checklist and others), each a JSON file with its parameters, the screen and the widget as OpenUI programs.
- The catalogue of interface pieces and `Sandbox` for free-form ones, and a manifest that everything Medra makes shares (the decision of 2026-10-16).
- `apps/web`, a Vue and Vite project that is today the landing and the demo.
- The agent's `app_starter` and `app_make`, which already start from a template.

So the first entries are not new work: they are the templates that already exist, described for people.

## Decided by Jose (2026-11-07)

- The sub-site is started now, unpublished.
- The agent consults it to save work when the request is not very specific.

## Proposals, not decisions

1. **One index, two readers.** An entry is a small manifest: a name, what it is, a preview, what it needs (data, the network hosts it declares, permissions) and a pointer to its template or program. The index is generated from the files, so the page and the agent read the same thing and it cannot drift.
2. **The agent's tool is a search (built).** `library_search` returns entries by what is asked; the agent decides whether one fits, starts from it with `app_starter`, and says so. Reading the library asks for no permission. Using an entry follows the permissions its pieces already have.
3. **Adding is to your own Medra.** A link or a QR opens the entry in the person's Medra and adds it to their server. Nothing is installed on someone else's server and nothing of theirs leaves it.
4. **What an entry asks for is shown before it is added**, for instance a host it connects to, as a part already declares `network:<host>`.
5. **First entries are generic**: an image, a line of text, a clock, a counter, a countdown, and the ones the templates already cover. Whole looks come later, when looks exist.
6. **Who publishes** stays open: in the repository first, by changes that are reviewed, as other projects do with their community plugin lists.

## Order

1. The entry format and the index generated from `services/apps`.
2. The sub-page in `apps/web` listing the entries with previews, unpublished.
3. The agent's search tool over the same index.
4. The first generic entries, together with the generic widgets of `open-home.md`.
5. Adding from the page to a person's own Medra.

Nothing personal goes in the repository: entries carry no one's data, and the examples are made up.

## Built so far

- `services/src/medra/library.py`: the entry format (`LibraryEntry`: name by language, summary, icon, what it fits, reads, keeps, unlocks, the slots a person names, what it needs, and `source`) and `build_index`, which makes one entry for every template a person may choose. `python -m medra.library` writes `packages/contract/library/index.json`, and `--check` says whether it is current. `tests/test_library.py` runs over every template: the entry matches its template, carries no program and no placeholder, and the file in the repository is what the templates give.
- The first index has 18 entries, all the listed templates. Some of them (the alarm, the home's blocks, sleep) belong to Jose's own system more than to a generic library; which ones the page shows is not decided.
- `apps/web/src/components/LibraryPage.vue`: the sub-page, at `#biblioteca`, in Spanish and English. It reads `packages/contract/library/index.json` (exported by `@medra/contract` as `library/*`) and lists every entry with its icon, name, summary, what it gives, what the person chooses and what it asks for, with a search box. Cards are filled, with no outline. It is not linked from the landing and has no preview yet.
- Seen on the page: the alarm clock's summary speaks of the Despertador and "the house", so it belongs to Jose's own system and not to a generic library. Which entries the page hides is still open.

## Prompts (2026-11-08)

The library also holds prompts: an entry of kind `prompt` carries the text to give an assistant, by language, and the web's button copies that text instead of a "Make me" request. The first is "Tidy my home", which asks the assistant to propose a plan, wait for a yes and then use the home actions (`docs/plans/open-home.md`, step 4). More can be added the same way, as one entry in `medra/library.py`.

## The Copy button's request (2026-11-08)

Every app and piece carries an example request with real details ("Make me a water tracker with a goal of 2 litres"), in each language it has: `ask` in the template, and in its locale for another language. The index copies it, the web page gives it, and a test refuses an entry without it in English and Spanish. It is an example, not the exact words a person must use. A prompt carries its own text instead.
