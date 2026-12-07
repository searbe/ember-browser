# App logo brief

A launcher icon for a personal fork of a privacy web browser on Android. The human is watching Kiln live and will pick between three concepts, one per agent.

## Talking to Kiln
- Client: `python3 ~/Projects/kiln/tools/kiln-mcp.py TOOL 'JSON' --image-dir DIR`. Set `KILN_CLIENT` to your own unique name first.
- `join` first, then pass the returned `"agent": N` in every call, reads included.
- Read `~/Projects/kiln/crates/kiln/src/guides/{briefing,shapes,components,illustration,agents}.md` before drawing.
- The document already has a page "Icons" with the app's 30 toolbar icons. Do not edit it; inspect it (`"page": "Icons"`, scale 4) to see the house style.
- Work only on your own page. Create it with `page_add` (name given in your task, 432 x 432, a background colour of your choice), and pass `"into": {"page": "<your page>"}` on adds and `"page": "<your page>"` on inspects.
- Small, meaningful `edit` batches so the human can follow. `status` when you start, `hand_over` with a one-line note when done. Do not call `save` or `open`.

## The mark
- Android adaptive icon: the canvas is 432 x 432 (108dp at 4x). Launchers crop it to a circle, squircle or rounded square, so everything that matters must sit inside the centred safe circle of diameter 264 (centre 216,216, radius 132). The background must fill the whole canvas.
- Two layers, as two top-level groups: `background` (full-bleed colour or one simple gradient) and `foreground` (the mark).
- House style: geometric, square-cut, sharp mitred corners, straight lines at 0/45/90 where the idea allows, few parts. Kiln strokes have butt caps and mitred joins only. Fills are welcome here (unlike the toolbar icons). Flat colour, at most one linear gradient; no shadows, bevels, glows, textures, bitmaps or text.
- It must read at 48 px: check with `inspect` at `"scale": 0.11` as well as at full size.
- Must not resemble DuckDuckGo's logo (no duck, no orange-red disc) or any other browser's logo (no compass in a ring, no fox, no globe-with-swirl, no four-colour wheel). No letters.
- Pick a restrained palette of two or three colours and state the hex values in your report. The toolbar icons' ink is #1d2126 and their page is #f4f3ef, if you want to relate to them.

## Deliver
- Your page with the finished mark, plus, to the right of nothing else: keep the page to the icon only.
- Report: the concept in one sentence, the palette, the top-level group ids, and what you would still improve.
