#!/usr/bin/env python3
"""Render Katydid's bundled coarse base map.

Writes `app/src/main/assets/basemap/{z}/{x}/{y}.webp` — the Layer 1 tiles that
ship inside the APK so the map always draws, everywhere, with no network call.

**This runs at build time, on a developer machine. The app never executes it,
and the app never downloads these tiles — they are already in the APK.**

Why it renders from Natural Earth instead of harvesting a tile server
--------------------------------------------------------------------
Tiles that ship inside the APK are redistribution, so they have to be clean on
licence *and* on the source's terms of use. Measured 2026-12-22:

  * `tile.openstreetmap.org`  — answers HTTP 200 with a 6725-byte placeholder
    and an `x-blocked: Access denied` header. Bulk download is refused outright
    by the OSMF tile policy.
  * `basemaps.cartocdn.com`   — answers HTTP 200 with a byte-identical
    2049-byte blank for every tile; the raster basemaps are retired.
  * `a.tile.openstreetmap.fr` / `tile.opentopomap.org` — serve real tiles, but
    both forbid bulk downloading for redistribution.

Natural Earth is public domain (no attribution required, though we credit it
anyway), so it can be rendered, bundled and shipped without a landmine. It is
also the right *kind* of data for this layer: coastlines, lakes, state lines,
urban areas, highways and town points — i.e. exactly a highway/town-level
overview, and nothing finer that we would be throwing away at z8.

Street-level detail is Layer 2, which the user downloads on their own device by
explicitly tapping "Save this area" (see `MapTiles.kt`).

Usage
-----
    python3 tools/build-base-tiles/build_base_tiles.py --fetch

`--fetch` downloads the Natural Earth GeoJSON into the (gitignored) cache first;
leave it off to re-render from an existing cache. Needs Pillow:

    python3 -m venv venv && ./venv/bin/pip install pillow
"""

from __future__ import annotations

import argparse
import json
import math
import os
import shutil
import sys
import urllib.request
from typing import Iterable

try:
    from PIL import Image, ImageDraw, ImageFont
except ImportError:  # pragma: no cover - operator-facing message
    sys.exit("Pillow is required: python3 -m venv venv && ./venv/bin/pip install pillow")

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
CACHE = os.path.join(HERE, ".cache")
OUT = os.path.join(REPO, "app", "src", "main", "assets", "basemap")

NE_BASE = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson"
LAYERS = (
    "ne_10m_land",
    "ne_10m_lakes",
    "ne_10m_urban_areas",
    "ne_10m_roads",
    "ne_10m_populated_places_simple",
    "ne_10m_admin_0_boundary_lines_land",
    "ne_10m_admin_1_states_provinces_lines",
)

# ---------------------------------------------------------------- coverage --
TILE = 256
SS = 2  # supersample factor; the canvas is drawn at SSx and box-filtered down
MARGIN = 96  # final-scale px of overdraw per band, so band seams do not clip

# The whole world at overview zoom, so a zoomed-out map is never a hole, then
# the continental US at the zooms where a bundled tile set is still small.
WORLD_MAX_Z = 4
CONUS_MAX_Z = 8
# Generous margin on CONUS: Maine to Washington, Key West to the 49th parallel.
CONUS = (-126.5, 22.0, -64.5, 51.5)  # west, south, east, north

MAX_LAT = 85.0511287798066

# -------------------------------------------------------------------- style --
C_WATER = (168, 206, 220)
C_LAND = (243, 240, 234)
C_URBAN = (226, 219, 208)
C_LAKE = C_WATER
C_STATE = (201, 193, 182)
C_COUNTRY = (146, 138, 128)
C_MOTORWAY = (223, 141, 66)
C_HIGHWAY = (238, 190, 112)
C_ROAD = (209, 201, 190)
C_PLACE = (74, 80, 86)
C_LABEL = (46, 52, 58)
C_HALO = (255, 255, 255)

FONT_CANDIDATES = (
    "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
    "/System/Library/Fonts/Supplemental/Arial.ttf",
    "/Library/Fonts/Arial.ttf",
)


def log(msg: str) -> None:
    print(msg, flush=True)


# --------------------------------------------------------------- fetch data --
def fetch_layers() -> None:
    os.makedirs(CACHE, exist_ok=True)
    for name in LAYERS:
        path = os.path.join(CACHE, name + ".geojson")
        if os.path.exists(path) and os.path.getsize(path) > 1024:
            log(f"  cached  {name}")
            continue
        url = f"{NE_BASE}/{name}.geojson"
        tmp = path + ".part"
        with urllib.request.urlopen(url, timeout=300) as r:
            if r.status != 200:
                raise SystemExit(f"{name}: HTTP {r.status}")
            with open(tmp, "wb") as fh:
                shutil.copyfileobj(r, fh)
        # Refuse a truncated or error body rather than caching it.
        if os.path.getsize(tmp) < 1024:
            raise SystemExit(f"{name}: body too small ({os.path.getsize(tmp)} bytes)")
        with open(tmp, "rb") as fh:
            if fh.read(1) != b"{":
                raise SystemExit(f"{name}: body is not JSON")
        os.replace(tmp, path)
        log(f"  fetched {name} ({os.path.getsize(path)} bytes)")


# ------------------------------------------------------------ geometry prep --
class Shape:
    """One drawable geometry plus its lon/lat bounds, for cheap culling."""

    __slots__ = ("rings", "w", "s", "e", "n", "props")

    def __init__(self, rings: list[list[tuple[float, float]]], props: dict):
        self.rings = rings
        self.props = props
        xs = [p[0] for r in rings for p in r]
        ys = [p[1] for r in rings for p in r]
        self.w, self.e = min(xs), max(xs)
        self.s, self.n = min(ys), max(ys)

    def intersects(self, w: float, s: float, e: float, n: float) -> bool:
        return not (self.e < w or self.w > e or self.n < s or self.s > n)


def _rings(geom: dict) -> Iterable[list[tuple[float, float]]]:
    t = geom.get("type")
    c = geom.get("coordinates")
    if c is None:
        return
    if t == "Polygon":
        for ring in c:
            yield [(p[0], p[1]) for p in ring]
    elif t == "MultiPolygon":
        for poly in c:
            for ring in poly:
                yield [(p[0], p[1]) for p in ring]
    elif t == "LineString":
        yield [(p[0], p[1]) for p in c]
    elif t == "MultiLineString":
        for line in c:
            yield [(p[0], p[1]) for p in line]
    elif t == "Point":
        yield [(c[0], c[1])]


def load(name: str, keep=None, split_parts: bool = True) -> list[Shape]:
    with open(os.path.join(CACHE, name + ".geojson"), "rb") as fh:
        data = json.load(fh)
    out: list[Shape] = []
    for feat in data["features"]:
        props = feat.get("properties") or {}
        if keep is not None and not keep(props):
            continue
        geom = feat.get("geometry") or {}
        rings = [r for r in _rings(geom) if r]
        if not rings:
            continue
        if split_parts:
            # One Shape per ring: a MultiPolygon spanning a continent would
            # otherwise never be culled out of any band.
            out.extend(Shape([r], props) for r in rings)
        else:
            out.append(Shape(rings, props))
    log(f"  {name}: {len(out)} shapes")
    return out


# ----------------------------------------------------------- zoom behaviour --
def road_style(z: int, props: dict):
    """(colour, final-scale width) for a road at this zoom, or None to skip."""
    t = props.get("type")
    rank = props.get("scalerank") or 0
    if t in ("Major Highway", "Beltway", "Bypass"):
        if z <= 3:
            return None
        return C_MOTORWAY, (1.0 if z <= 5 else 1.3 if z == 6 else 1.7)
    if t == "Secondary Highway":
        if z < 6:
            return None
        return C_HIGHWAY, (1.0 if z == 6 else 1.2 if z == 7 else 1.5)
    if t in ("Road", "Unknown", "Track"):
        if z < 8 or rank > 10:
            return None
        return C_ROAD, 1.0
    return None


def place_rank_limit(z: int) -> int:
    """Highest Natural Earth scalerank drawn at this zoom (lower = bigger city)."""
    return {4: 1, 5: 3, 6: 4, 7: 6, 8: 7}.get(z, -1)


def label_size(z: int) -> int:
    return {5: 9, 6: 10, 7: 10, 8: 11}.get(z, 0)


# ------------------------------------------------------------------ render --
def mercator_y(lat: float) -> float:
    lat = max(-MAX_LAT, min(MAX_LAT, lat))
    r = math.radians(lat)
    return (1.0 - math.log(math.tan(r) + 1.0 / math.cos(r)) / math.pi) / 2.0


def tile_x(lon: float, z: int) -> int:
    return int((lon + 180.0) / 360.0 * (1 << z))


def tile_y(lat: float, z: int) -> int:
    return int(mercator_y(lat) * (1 << z))


def render_zoom(z: int, layers: dict, font_path: str | None, stats: dict) -> None:
    if z <= WORLD_MAX_Z:
        x0, x1, y0, y1 = 0, (1 << z) - 1, 0, (1 << z) - 1
        west, south, east, north = -180.0, -MAX_LAT, 180.0, MAX_LAT
    else:
        west, south, east, north = CONUS
        x0, x1 = tile_x(west, z), tile_x(east, z)
        y0, y1 = tile_y(north, z), tile_y(south, z)

    cols = x1 - x0 + 1
    rows = y1 - y0 + 1
    world = float(TILE * (1 << z))

    # Keep one band's supersampled canvas to a sane size.
    band_rows = max(1, min(rows, int(2_000_000 / max(1, cols * TILE * SS * SS))))
    log(f"z{z}: {cols}x{rows} tiles ({cols * rows}), bands of {band_rows} row(s)")

    font = None
    fsize = label_size(z)
    if font_path and fsize:
        font = ImageFont.truetype(font_path, fsize * SS)

    for ry0 in range(y0, y1 + 1, band_rows):
        ry1 = min(y1, ry0 + band_rows - 1)
        m = MARGIN * SS
        cw = cols * TILE * SS + 2 * m
        ch = (ry1 - ry0 + 1) * TILE * SS + 2 * m
        ox = x0 * TILE * SS - m
        oy = ry0 * TILE * SS - m

        # Band bounds in lon/lat, widened by the margin, for culling.
        bw = (ox / (world * SS)) * 360.0 - 180.0
        be = ((ox + cw) / (world * SS)) * 360.0 - 180.0
        yn = oy / (world * SS)
        ys = (oy + ch) / (world * SS)
        bn = math.degrees(math.atan(math.sinh(math.pi * (1.0 - 2.0 * yn))))
        bs = math.degrees(math.atan(math.sinh(math.pi * (1.0 - 2.0 * ys))))

        img = Image.new("RGB", (cw, ch), C_WATER)
        draw = ImageDraw.Draw(img)

        def px(lon: float, lat: float) -> tuple[float, float]:
            return (
                (lon + 180.0) / 360.0 * world * SS - ox,
                mercator_y(lat) * world * SS - oy,
            )

        def project(ring):
            return [px(p[0], p[1]) for p in ring]

        def polys(shapes, colour, keep=None):
            for sh in shapes:
                if not sh.intersects(bw, bs, be, bn):
                    continue
                if keep is not None and not keep(sh.props):
                    continue
                pts = project(sh.rings[0])
                if len(pts) >= 3:
                    draw.polygon(pts, fill=colour)

        def lines(shapes, colour, width, keep=None):
            w = max(1, int(round(width * SS)))
            for sh in shapes:
                if not sh.intersects(bw, bs, be, bn):
                    continue
                if keep is not None and not keep(sh.props):
                    continue
                pts = project(sh.rings[0])
                if len(pts) >= 2:
                    draw.line(pts, fill=colour, width=w, joint="curve")

        # Painter's order: land, urban, water, borders, roads, places.
        polys(layers["land"], C_LAND)
        if z >= 5:
            polys(
                layers["urban"],
                C_URBAN,
                keep=lambda p: (p.get("min_zoom") or 0) <= z + 1,
            )
        if z >= 2:
            polys(
                layers["lakes"],
                C_LAKE,
                keep=lambda p: (p.get("min_zoom") or 0) <= z + 1.5,
            )
        if z >= 4:
            lines(layers["states"], C_STATE, 1.0)
        if z >= 2:
            lines(layers["countries"], C_COUNTRY, 1.0 if z <= 4 else 1.4)

        # Roads: motorways last so they sit on top of the smaller classes.
        for want in ("Road", "Secondary Highway", "Major Highway"):
            for sh in layers["roads"]:
                t = sh.props.get("type")
                bucket = (
                    "Major Highway"
                    if t in ("Major Highway", "Beltway", "Bypass")
                    else "Secondary Highway"
                    if t == "Secondary Highway"
                    else "Road"
                )
                if bucket != want:
                    continue
                style = road_style(z, sh.props)
                if style is None or not sh.intersects(bw, bs, be, bn):
                    continue
                colour, width = style
                pts = project(sh.rings[0])
                if len(pts) >= 2:
                    draw.line(
                        pts,
                        fill=colour,
                        width=max(1, int(round(width * SS))),
                        joint="curve",
                    )

        limit = place_rank_limit(z)
        if limit >= 0:
            dot = max(1, int(round((1.6 if z <= 6 else 2.2) * SS)))
            for sh in layers["places"]:
                if (sh.props.get("scalerank") or 99) > limit:
                    continue
                if not sh.intersects(bw, bs, be, bn):
                    continue
                x, y = px(sh.rings[0][0][0], sh.rings[0][0][1])
                draw.ellipse(
                    (x - dot, y - dot, x + dot, y + dot),
                    fill=C_PLACE,
                    outline=C_HALO,
                    width=max(1, SS // 2),
                )
                name = sh.props.get("name")
                if font is not None and name:
                    draw.text(
                        (x + dot + 2 * SS, y),
                        name,
                        font=font,
                        fill=C_LABEL,
                        anchor="lm",
                        stroke_width=max(1, SS),
                        stroke_fill=C_HALO,
                    )

        # Box-filter down, then drop the overdraw margin so what remains is an
        # exact whole number of tiles.
        small = img.resize((cw // SS, ch // SS), Image.LANCZOS)
        img.close()
        small = small.crop(
            (MARGIN, MARGIN, small.width - MARGIN, small.height - MARGIN)
        )

        for ty in range(ry0, ry1 + 1):
            for tx in range(x0, x1 + 1):
                box = (
                    (tx - x0) * TILE,
                    (ty - ry0) * TILE,
                    (tx - x0 + 1) * TILE,
                    (ty - ry0 + 1) * TILE,
                )
                tile = small.crop(box)
                d = os.path.join(OUT, str(z), str(tx))
                os.makedirs(d, exist_ok=True)
                path = os.path.join(d, f"{ty}.webp")
                # Lossless: these are flat vector-derived fills, so lossless
                # WebP beats a lossy one at this size and keeps hairline roads
                # and label edges crisp instead of ringing.
                tile.save(path, format="WEBP", lossless=True, quality=90, method=6)
                stats["tiles"] += 1
                stats["bytes"] += os.path.getsize(path)
        small.close()
        log(f"  z{z} rows {ry0}-{ry1} done ({stats['tiles']} tiles, {stats['bytes'] / 1e6:.1f} MB)")


def main() -> int:
    global OUT

    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--fetch", action="store_true", help="download Natural Earth first")
    ap.add_argument("--max-zoom", type=int, default=CONUS_MAX_Z)
    ap.add_argument("--out", default=OUT)
    args = ap.parse_args()

    OUT = args.out

    if args.fetch:
        log("Fetching Natural Earth (public domain)...")
        fetch_layers()
    missing = [n for n in LAYERS if not os.path.exists(os.path.join(CACHE, n + ".geojson"))]
    if missing:
        raise SystemExit(f"missing cached layers: {missing} - re-run with --fetch")

    log("Loading layers...")
    layers = {
        "land": load("ne_10m_land"),
        "lakes": load("ne_10m_lakes"),
        "urban": load("ne_10m_urban_areas"),
        "countries": load("ne_10m_admin_0_boundary_lines_land"),
        "states": load("ne_10m_admin_1_states_provinces_lines"),
        "roads": load(
            "ne_10m_roads", keep=lambda p: p.get("continent") == "North America"
        ),
        "places": load("ne_10m_populated_places_simple"),
    }

    font_path = next((p for p in FONT_CANDIDATES if os.path.exists(p)), None)
    if font_path is None:
        log("WARNING: no TrueType font found; tiles will have no town labels")

    if os.path.isdir(OUT):
        shutil.rmtree(OUT)
    os.makedirs(OUT, exist_ok=True)

    stats = {"tiles": 0, "bytes": 0}
    for z in range(0, args.max_zoom + 1):
        render_zoom(z, layers, font_path, stats)

    log(
        f"\nDONE: {stats['tiles']} tiles, {stats['bytes'] / 1e6:.2f} MB"
        f" (avg {stats['bytes'] / max(1, stats['tiles']):.0f} B/tile)"
    )
    log(f"Wrote {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
