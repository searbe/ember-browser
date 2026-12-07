# Design sources

The icons and the launcher icon are drawn in Kiln, a graphics editor.

| File | What it is |
| --- | --- |
| `browser-icons.kiln` | The Kiln document. Page "Icons" holds the 30 toolbar icons, pages "Logo A" to "Logo C" the launcher icon concepts. "Logo A" (Ember) is the one in use. |
| `manifest.json` | The name and grid cell of each toolbar icon. |
| `icon-brief.md`, `logo-brief.md` | The style rules the icons and logos were drawn to. |
| `export_android.py` | Writes the toolbar icons into the app as vector drawables. |

## Changing an icon

1. Open `browser-icons.kiln` in Kiln and edit the icon on the "Icons" page.
2. With Kiln still running, run `python3 design/export_android.py`.
3. Build the app.

`python3 design/export_android.py --list` shows which drawables each icon replaces. Icons marked
"not used yet" are drawn but not wired into the app.

The launcher icon is not exported by the script. Its paths are copied by hand from the "Logo A" page into
`app/src/main/res/drawable-anydpi/ic_launcher_ember_foreground.xml`, `ic_launcher_ember_monochrome.xml` and
`android-design-system/design-system/src/main/res/drawable/ic_dax_splash_screen_icon.xml`.
