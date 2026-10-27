# Launch video: explorations

Material from thinking about the launch video. None of it is decided. What is decided is in `../DECISIONS.md` and `../LAUNCH-VIDEO.md`.

## features/

A feature sheet of ten pages, 16:9, built from real screens of the web demo. Each page has one sentence and the screens that show it.

- `medra-features.pdf`: the sheet, ready to read or share.
- `features.html`: its source. Open it in a browser, or rebuild the PDF with Chromium:

  ```bash
  chromium --headless --no-sandbox --allow-file-access-from-files --virtual-time-budget=20000 \
    --no-pdf-header-footer --print-to-pdf=medra-features.pdf file://$PWD/features.html
  ```

  The pages are 1920 x 1080 and each image sits at a fixed position, because Chromium drops images from a flex row when it prints.
- `shots/`: phone-framed screenshots of the demo (1020 x 1890), taken from the running demo. The ones in `shots/` itself are the ones the sheet uses. The sheet also uses `assets/readme/hero.png` and `assets/readme/shots/` from the repo.

The sheet follows `../DESIGN.md`: tones and not shadows, grey by default, and violet only where an agent is.

## drafts/

A first storyboard, horizontal and vertical, made of abstract shapes. Dropped: it showed no real screens and read as generic. Kept to see what was tried.

## research/

- `iphone-launch-notes.md`: a search on whether the 2007 iPhone was a bet and how it was framed. The agent that did it could only read search summaries, not pages, so nothing in it is checked against the sources.
- `reference-clip-analysis.md`: a measured reading of a short reference clip, for how it uses cuts and sound. The clip itself is not in the repo.
- `demo-inventory.md`: what each of the 21 demo scenarios shows, which agents take part and which controls a response has.

## Not here

Footage, audio or text from the 2007 iPhone launch or from any Apple material, and the reference clip. The video uses none of it (`../LAUNCH-VIDEO.md`, "Rights").
