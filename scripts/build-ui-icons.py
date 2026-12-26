# /// script
# requires-python = ">=3.11"
# dependencies = ["pillow==13.0.0", "resvg-py==0.6.0"]
# ///
"""Run `uv run scripts/build-ui-icons.py [path/to/msdfgen]` with msdfgen 1.13.1.

Each icon is a single filled SVG path (including its cutouts). The atlas uses
top-left coordinates and six texels of distance range, as in UiMsdfIconAtlas.
"""
import io
import json
import subprocess
import sys
import tempfile
from pathlib import Path
from xml.etree import ElementTree

import resvg_py
from PIL import Image, ImageChops, ImageOps

ASSETS = Path(__file__).resolve().parents[1] / "src/main/resources/assets"
VECTOR = ASSETS / "phaze/vector"
ATLAS = ASSETS / "phaze/msdf/ui_icons"
RANGE = 6
WIDTH = 1920
GAP = 8

# Existing vanilla-namespace resources and aliases share the same source art.
VANILLA = {
    "back_arrow": "menu/back_arrow", "bell": "menu/bell",
    "bps": "modules/movement_speed", "check": "menu/check", "clock": "configs/time",
    "cloud": "configs/cloud", "cpu": "modules/memory_hud", "cross": "menu/cross",
    "down_triangle": "menu/down_triangle", "color_picker/triangle": "menu/down_triangle",
    "edit": "menu/edit", "file": "configs/file", "file_import": "configs/file_import",
    "frame": "modules/animations", "icon": "modules/pack_display_hud",
    "inv": "modules/inventory_hud", "keys": "modules/binds", "loc": "menu/location_filled",
    "modules/arrow": "menu/arrow_up", "ping": "modules/ping_hud", "ping_old": "modules/ping_hud",
    "potion": "modules/potion_hud", "ram": "modules/memory_hud", "reset": "menu/reset",
    "search": "menu/search", "server": "menu/server",
    "settings": "menu/settings_gui", "share": "menu/share", "size": "configs/size",
    "tps": "modules/tps_hud", "trash": "menu/trash", "user": "menu/user",
    "xyz": "modules/coordinates_hud",
}


def sources():
    icons = {"minecraft:textures/" + k + ".png": v for k, v in VANILLA.items()}
    for folder in ("menu", "modules", "configs", "cosmetics"):
        for path in sorted((VECTOR / folder).glob("*.svg")):
            name = path.stem
            if name in {"code_badge", "phaze_user_badge", "settings_gui", "arrow_up", "bell", "server"}:
                continue
            key = f"{folder}/{name}"
            if folder == "cosmetics" and not name.startswith(("eye", "sort_")):
                key = "cosmetics/category_" + name
            if name == "options_settings":  # The module card's gear lives under menu/ at runtime.
                key = "menu/options_settings"
            icons[f"phaze:textures/{key}.png"] = f"{folder}/{name}"
    icons["phaze:textures/menu/settings_outline.png"] = "menu/settings_filled"
    icons["phaze:textures/down_triangle.png"] = "menu/down_triangle"
    return icons


def render(svg, scale):
    png = resvg_py.svg_to_bytes(svg_path=str(svg), zoom=scale, skip_system_fonts=True)
    return Image.open(io.BytesIO(png)).convert("RGBA")


def bounds(x, y, right, bottom):
    return dict(left=x, top=y, right=right, bottom=bottom)


def centered_cell(x, y, w, h, l, t, r, b):
    # Move the sampling window, keeping all texels and the original quad size.
    # Leave one sample of tolerance for rounding in the 4x reference mask.
    dx, dy = (l + r - w) / 2, (t + b - h) / 2
    dx = dx if abs(dx) > .125 else 0
    dy = dy if abs(dy) > .125 else 0
    if max(abs(dx), abs(dy)) > GAP / 2 or min(l - dx, t - dy, w + dx - r, h + dy - b) < 0:
        raise ValueError("Center the SVG in its viewBox before packing this tile")
    return bounds(x + dx, y + dy, x + w + dx, y + h + dy)


def distance_field(tool, path, output, scale):
    reference = render(path, scale * 4).getchannel("A")
    w, h = reference.width // 4, reference.height // 4
    subprocess.run([tool, "msdf", "-svg", path, "-dimensions", str(w), str(h),
                    "-scale", str(scale), "-pxrange", str(RANGE), "-o", output], check=True)
    tile = Image.open(output).convert("RGB")
    # Compare the RGB median used by the shader with an independent SVG render.
    r, g, b = tile.split()
    median = ImageChops.lighter(ImageChops.darker(r, g), ImageChops.darker(ImageChops.lighter(r, g), b))
    coverage = median.point(lambda v: (v - 127.5) * RANGE + 127.5)
    error = ImageChops.difference(coverage, reference.resize((w, h), Image.Resampling.BOX))
    wrong = sum(error.histogram()[128:])
    if wrong > w * h * .002 or not reference.getbbox():
        raise ValueError(f"MSDF silhouette mismatch ({wrong} pixels): {path}")
    return tile, [v / 4 for v in reference.getbbox()]


def fallback(key, svg):
    if key == "phaze:textures/menu/flashback.png":
        return  # Keep the original camera bitmap, including its native padding.
    namespace, filename = key.split(":")
    path = ASSETS / namespace / filename
    module = key.startswith("phaze:textures/modules/")
    if path.exists():
        with Image.open(path) as old:
            size = old.size
    elif module or key == "phaze:textures/menu/settings_filled.png":
        size = (256, 256)
    else:
        return  # Atlas-only resource.
    image = ImageOps.pad(render(svg, 24), size, method=Image.Resampling.LANCZOS)
    if path.stem == "tab_gray":
        alpha = image.getchannel("A")
        image = Image.new("RGBA", size, "#c8c8c8")
        image.putalpha(alpha)
    image.save(path)
    meta = path.with_suffix(".png.mcmeta")
    if module and not meta.exists():
        meta.write_text('{\n  "texture": {\n    "blur": true\n  }\n}\n', encoding="utf-8")


def build(tool):
    icons = sources()
    cells, tiles = {}, []
    x = y = GAP
    row_height = 0
    with tempfile.TemporaryDirectory() as temp:
        for name in sorted(set(icons.values())):
            svg = VECTOR / (name + ".svg")
            root = ElementTree.parse(svg).getroot()
            if len(root) != 1 or not root[0].tag.endswith("}path"):
                raise ValueError(f"Merge all shapes into one filled path: {svg}")
            scale = 8 if name == "modules/scoreboard_hud" else 4
            tile, (l, t, r, b) = distance_field(tool, svg, Path(temp) / "tile.png", scale)
            w, h = tile.size
            if x + w + GAP > WIDTH:
                x, y, row_height = GAP, y + row_height + GAP, 0
            tiles.append((tile, (x, y)))
            cells[name] = dict(contentAspectRatio=w / h, atlasBounds=centered_cell(x, y, w, h, l, t, r, b),
                               inkBounds=bounds(x + l, y + t, x + r, y + b))
            x += w + GAP
            row_height = max(row_height, h)

    atlas = Image.new("RGB", (WIDTH, y + row_height + GAP))
    for tile, position in tiles:
        atlas.paste(tile, position)
    data = dict(atlas=dict(type="msdf", texture="phaze:msdf/ui_icons.png", distanceRange=RANGE,
                           width=atlas.width, height=atlas.height),
                icons=[dict(id=k, **cells[v]) for k, v in sorted(icons.items())])
    atlas.save(ATLAS.with_suffix(".png"))
    ATLAS.with_suffix(".json").write_text(json.dumps(data, separators=(",", ":")), encoding="utf-8")
    for key, name in {**icons, "phaze:textures/menu/tab_gray.png": "menu/tab",
                     "phazeclient:textures/modules/zoom.png": "modules/zoom"}.items():
        fallback(key, VECTOR / (name + ".svg"))
    print(f"Verified {len(tiles)} SVGs, packed {len(icons)} identifiers into {atlas.size}")


if __name__ == "__main__":
    build(sys.argv[1] if len(sys.argv) > 1 else "msdfgen")
