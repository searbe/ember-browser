#!/usr/bin/env python3
"""Export the "Icons" page of browser-icons.kiln to Android vector drawables.

Reads the document from a running Kiln (the document must be open there) and overwrites the drawables listed in
TARGETS inside the Android checkout. A target keeps the colour its previous version used. Run:

    python3 export_android.py [--list]
"""
import json, os, re, subprocess, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ANDROID = os.path.join(HERE, "..")
KILN = os.path.expanduser("~/Projects/kiln/tools/kiln-mcp.py")
ADS = "android-design-system/design-system/src/main/res/drawable/"
APP = "app/src/main/res/drawable/"
BROWSER_UI = "browser/browser-ui/src/main/res/drawable/"

# Kiln icon name -> drawables it replaces. The dp size comes from the file name.
TARGETS = {
    "arrow-left": [ADS + "ic_arrow_left_24.xml"],
    "arrow-right": [ADS + "ic_arrow_right_24.xml"],
    "reload": [ADS + "ic_reload_24.xml"],
    "close": [ADS + "ic_close_24.xml", ADS + "ic_close_16.xml"],
    "plus": [ADS + "ic_add_24.xml", ADS + "ic_add_16.xml"],
    "menu": [ADS + "ic_menu_hamburger_24.xml", ADS + "ic_menu_vertical_24.xml"],
    "search": [ADS + "ic_find_search_24.xml", ADS + "ic_find_search_16.xml"],
    "fire": [ADS + "ic_fire_24.xml", ADS + "ic_fire_outline_24.xml", ADS + "ic_fire_outline_16.xml"],
    "bookmark": [ADS + "ic_bookmark_24.xml", ADS + "ic_bookmark_16.xml"],
    "share": [ADS + "ic_share_android_24.xml", ADS + "ic_share_android_16.xml"],
    "download": [ADS + "ic_downloads_24.xml"],
    "find-in-page": [ADS + "ic_find_in_page_24.xml"],
    "print": [ADS + "ic_print_24.xml"],
    "desktop": [ADS + "ic_device_desktop_24.xml", ADS + "ic_device_desktop_16.xml"],
    "fullscreen-enter": [BROWSER_UI + "ic_fullscreen_24.xml"],
    "settings": [ADS + "ic_settings_24.xml", ADS + "ic_settings_16.xml"],
    "trash": [ADS + "ic_trash_24.xml"],
    "pin": [APP + "ic_pin_16.xml"],
    "pin-filled": [APP + "ic_pin_solid_16.xml"],
    "pay": [APP + "ic_pay_24.xml"],
}

HEADER = """<!--
  ~ Copyright (c) 2026 DuckDuckGo
  ~
  ~ Licensed under the Apache License, Version 2.0 (the "License");
  ~ you may not use this file except in compliance with the License.
  ~ You may obtain a copy of the License at
  ~
  ~     http://www.apache.org/licenses/LICENSE-2.0
  ~
  ~ Unless required by applicable law or agreed to in writing, software
  ~ distributed under the License is distributed on an "AS IS" BASIS,
  ~ WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  ~ See the License for the specific language governing permissions and
  ~ limitations under the License.
  -->
"""


def num(v):
    return ("%.3f" % v).rstrip("0").rstrip(".")


def path_data(geometry, ox, oy, inset=0.0):
    t = geometry["type"]
    if t == "path":
        out = []
        for sp in geometry["subpaths"]:
            nodes = sp["nodes"]
            out.append("M%s,%s" % (num(nodes[0]["x"] - ox), num(nodes[0]["y"] - oy)))
            pairs = list(zip(nodes, nodes[1:])) + ([(nodes[-1], nodes[0])] if sp.get("closed") else [])
            for a, b in pairs:
                if "handle_out" in a or "handle_in" in b:
                    c1 = a.get("handle_out", [a["x"], a["y"]])
                    c2 = b.get("handle_in", [b["x"], b["y"]])
                    out.append("C%s,%s %s,%s %s,%s" % tuple(num(v) for v in (
                        c1[0] - ox, c1[1] - oy, c2[0] - ox, c2[1] - oy, b["x"] - ox, b["y"] - oy)))
                else:
                    out.append("L%s,%s" % (num(b["x"] - ox), num(b["y"] - oy)))
            if sp.get("closed"):
                out.append("Z")
        return "".join(out)
    x, y = geometry["x"] - ox + inset, geometry["y"] - oy + inset
    w, h = geometry["width"] - 2 * inset, geometry["height"] - 2 * inset
    if t == "rect":
        if geometry.get("corner_radius") or geometry.get("corner_radii"):
            raise SystemExit("rounded rects are not supported: the set has square corners")
        return "M%s,%sH%sV%sH%sZ" % (num(x), num(y), num(x + w), num(y + h), num(x))
    if t == "ellipse":
        rx, ry = w / 2, h / 2
        return "M%s,%sA%s,%s 0 1,0 %s,%sA%s,%s 0 1,0 %s,%sZ" % (
            num(x), num(y + ry), num(rx), num(ry), num(x + w), num(y + ry), num(rx), num(ry), num(x), num(y + ry))
    if t == "line":
        return "M%s,%sL%s,%s" % (num(geometry["x1"] - ox), num(geometry["y1"] - oy),
                                 num(geometry["x2"] - ox), num(geometry["y2"] - oy))
    raise SystemExit("unsupported geometry: " + t)


def shapes(node):
    if node.get("hidden"):
        return
    if node["kind"] == "shape":
        yield node
    elif node["kind"] == "group":
        for child in node.get("children", []):
            yield from shapes(child)
    else:
        raise SystemExit("unsupported node kind in %s: %s" % (node.get("name"), node["kind"]))


def vector(icon, ox, oy, size, colour):
    paths = []
    for shape in shapes(icon):
        if shape.get("effects") or shape.get("rotation"):
            raise SystemExit("%s: effects and rotation are not exported" % icon["name"])
        geometry, stroke, fill = shape["geometry"], shape.get("stroke"), shape.get("fill")
        attrs = []
        if fill:
            attrs.append('android:fillColor="%s"' % colour)
        inset = 0.0
        if stroke:
            closed_box = geometry["type"] in ("rect", "ellipse")
            align = stroke.get("align", "inside")
            if closed_box and align != "center":
                inset = stroke["width"] / 2 * (1 if align == "inside" else -1)
            attrs.append('android:strokeColor="%s"' % colour)
            attrs.append('android:strokeWidth="%s"' % num(stroke["width"]))
        attrs.insert(0, 'android:pathData="%s"' % path_data(geometry, ox, oy, inset))
        paths.append("    <path\n        " + "\n        ".join(attrs) + " />\n")
    return (HEADER + '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="%ddp"\n    android:height="%ddp"\n'
            '    android:viewportWidth="24"\n    android:viewportHeight="24">\n' % (size, size)
            + "".join(paths) + "</vector>\n")


def previous_colour(path):
    try:
        text = open(path).read()
    except FileNotFoundError:
        return "#FF000000"
    found = re.search(r'android:(?:fill|stroke)Color="([^"]+)"', text)
    return found.group(1) if found else "#FF000000"


def main():
    manifest = json.load(open(os.path.join(HERE, "manifest.json")))
    cells = {name: (manifest["origin"][0] + manifest["pitch"][0] * c, manifest["origin"][1] + manifest["pitch"][1] * r)
             for r, row in enumerate(manifest["rows"]) for c, name in enumerate(row)}
    env = dict(os.environ, KILN_CLIENT="icon-export")
    def call(tool, args):
        raw = subprocess.run([sys.executable, KILN, tool, json.dumps(args)], env=env, capture_output=True, text=True, check=True).stdout
        return json.loads(raw[raw.index("{"):])
    agent = call("join", {"name": "Icon export"})["agent"]
    doc = call("inspect", {"agent": agent, "page": "Icons", "render": False})
    icons = {n["name"][3:]: n for n in doc["document"]["nodes"] if n.get("name", "").startswith("ic/")}
    if "--list" in sys.argv:
        for name in sorted(icons):
            print(name, "->", ", ".join(os.path.basename(t) for t in TARGETS.get(name, [])) or "(not used yet)")
        return
    for name, targets in TARGETS.items():
        ox, oy = cells[name]
        for target in targets:
            path = os.path.join(ANDROID, target)
            size = int(re.search(r"_(\d+)\.xml$", target).group(1))
            open(path, "w").write(vector(icons[name], ox, oy, size, previous_colour(path)))
            print("wrote", target)


if __name__ == "__main__":
    main()
