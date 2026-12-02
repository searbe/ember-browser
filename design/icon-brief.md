# Icon set brief

One document, one page ("Icons"), three rows of ten icons. `manifest.json` gives each icon's name and cell.

## Talking to Kiln
- Client: `python3 ~/Projects/kiln/tools/kiln-mcp.py TOOL 'JSON' --image-dir DIR`. Set `KILN_CLIENT` to your own unique name first (it is your identity), e.g. `export KILN_CLIENT=icons-row-1`.
- `join` first (`{"name": "..."}`), then pass the returned `"agent": N` in every call, reads included.
- Guides are files: `~/Projects/kiln/crates/kiln/src/guides/{briefing,shapes,agents}.md`. Read `briefing.md` and `shapes.md` before drawing.
- Look at your work: `inspect {"agent":N,"document":false,"region":{...},"scale":8}` writes a PNG; open it with the Read tool. Check every icon this way and fix what looks wrong.
- One icon per `edit` batch, so the human can follow and undo. Call `status` when you start. When your row is done, call `hand_over` with a one-line note. Do not call `save`.
- Only touch your own row. Never edit or delete another agent's nodes, or the lead's reference icons (arrow-left, close, search, pin) except to copy their style.

## Grid
- Cell is 24 x 24 units. Cell origin for column c, row r: x = 20 + 40c, y = 20 + 56r. Coordinates in the document are absolute, so add the origin.
- Keep ink inside the cell's 2..22 live area. Optical centre on (12, 12).

## Style: "cut"
- Outline icons. Every stroke: `{"width": 2, "color": "#1d2126", "align": "center"}`. No fills, except icons named `-filled` and small solid details (a dot, a play triangle may stay outlined).
- Kiln draws butt caps and mitred joins only. Use that: square ends, sharp corners, no rounded corners on rects. This is the set's character.
- Put points on whole units (2-wide centred strokes are then crisp). Half units only where a shape needs them.
- Straight lines at 0, 45 or 90 degrees where possible. Curves only for things that are round (lens, clock, reload arc): use ellipses or arcs.
- Leave at least 2 units of clear space between parallel strokes. Few parts: an icon must read at 24 px.
- No brand logos or trademarks. `pay` is a generic payment card, `fire` is a plain flame.
- Each icon is one group named `ic/<name>` holding named shapes. Prefer `path` geometry (`d` with absolute M/L/C/A/Z), `ellipse`, `rect` (no corner radius) and `line`. No effects, gradients, text, bitmaps, masks, rotation or combine ops: the set is exported to Android vector drawables from the raw geometry.
