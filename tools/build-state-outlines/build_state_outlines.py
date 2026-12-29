#!/usr/bin/env python3
"""Ship the real state shapes in the app, small enough to carry.

`offerFor()` used a rectangle per state, and rectangles overlap at every
state line: Cincinnati sits inside Kentucky's box, Kansas City is in both
Kansas's and Missouri's. This writes the SHAPES instead - simplified, but
the real outlines - as one compact asset the app reads at startup.

Source: the same Census `cb_2023_us_state_500k` boundary file the state
cuts are clipped to, so an outline and its map can never disagree.

    python3 tools/build-state-outlines/build_state_outlines.py          # write the asset
    python3 tools/build-state-outlines/build_state_outlines.py --check  # verify known points

Format (little-endian, `app/src/main/assets/state-outlines.bin`):

    magic  "KSO1"
    u16    state count
    per state:
      2 bytes  USPS code, ASCII
      4 x i32  bbox minLon, minLat, maxLon, maxLat   (degrees x 1e5)
      u16      ring count
      per ring:
        u16    point count
        i32    first lon, first lat                  (degrees x 1e5)
        per later point: zig-zag varint dLon, dLat   (degrees x 1e5)

Longitudes west of the antimeridian stay negative and Alaska's Aleutians
continue past -180 (a positive longitude becomes lon - 360), so every state
is one continuous shape and a point test needs no special case. The app
normalises a query longitude the same way.
"""
import argparse
import importlib.util
import os
import struct
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
WORK = Path(os.path.expanduser("~/katydid-maps-work"))
ASSET = REPO / "app/src/main/assets/state-outlines.bin"
SCALE = 100_000.0

# Degrees of simplification. 0.004 deg is about 400 m: far finer than the
# question being asked ("which state is this point in?"), and it keeps the
# asset under 200 KB for all 51.
TOLERANCE = 0.004

# Islands smaller than this (square degrees) are dropped. Keeps every piece
# that can hold a road - the main Hawaiian islands, the Alaskan big ones,
# Michigan's Isle Royale - and drops sandbars.
MIN_RING_AREA = 0.0008

# Points that must land in the right state, checked by --check and by the
# app's own test. The pairs are the ones rectangles get wrong.
CHECKS = [
    ("Cincinnati OH", 39.1031, -84.5120, "OH"),
    ("Covington KY", 39.0837, -84.5086, "KY"),
    ("Louisville KY", 38.2527, -85.7585, "KY"),
    ("Jeffersonville IN", 38.2776, -85.7372, "IN"),
    ("Evansville IN", 37.9716, -87.5711, "IN"),
    ("Henderson KY", 37.8362, -87.5903, "KY"),
    ("Kansas City KS", 39.1142, -94.6275, "KS"),
    ("Kansas City MO", 39.0997, -94.5786, "MO"),
    ("Washington DC", 38.9072, -77.0369, "DC"),
    ("Arlington VA", 38.8816, -77.0910, "VA"),
    ("Silver Spring MD", 38.9907, -77.0261, "MD"),
    ("Anchorage AK", 61.2181, -149.9003, "AK"),
    ("Adak AK (Aleutians, past the date line)", 51.8800, -176.6581, "AK"),
    ("Attu AK (east of the date line in the source)", 52.9100, 172.9000, "AK"),
    ("Honolulu HI", 21.3099, -157.8581, "HI"),
    ("Hilo HI", 19.7297, -155.0900, "HI"),
    ("Detroit MI", 42.3314, -83.0458, "MI"),
    ("Marquette MI (Upper Peninsula)", 46.5436, -87.3954, "MI"),
    ("New Orleans LA", 29.9511, -90.0715, "LA"),
    ("Key West FL", 24.5551, -81.7800, "FL"),
    ("Ocean City MD (across the bay from VA)", 38.3365, -75.0849, "MD"),
    ("Mid-Atlantic ocean", 36.0000, -70.0000, None),
    ("Gulf of Mexico", 26.0000, -90.0000, None),
    ("Lake Michigan", 43.5000, -87.0000, None),
    ("Toronto, Canada", 43.6532, -79.3832, None),
]


def load_builder():
    """Reuse the shapefile and DBF readers from the state-map build tool."""
    path = REPO / "tools/build-state-maps/build_state_map.py"
    spec = importlib.util.spec_from_file_location("build_state_map", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def unwrap(lon: float) -> float:
    """Alaska's Aleutians cross the antimeridian; keep one continuous frame."""
    return lon - 360.0 if lon > 0 else lon


def ring_area(ring):
    a = 0.0
    for i in range(len(ring)):
        x1, y1 = ring[i]
        x2, y2 = ring[(i + 1) % len(ring)]
        a += x1 * y2 - x2 * y1
    return abs(a) / 2.0


def simplify(ring, tolerance):
    """Douglas-Peucker on a closed ring, keeping it closed."""
    if len(ring) < 4:
        return ring
    pts = ring[:-1] if ring[0] == ring[-1] else ring[:]

    def dp(points):
        if len(points) < 3:
            return points
        x1, y1 = points[0]
        x2, y2 = points[-1]
        dx, dy = x2 - x1, y2 - y1
        span = dx * dx + dy * dy
        worst, worst_i = -1.0, 0
        for i in range(1, len(points) - 1):
            px, py = points[i]
            if span == 0:
                d = (px - x1) ** 2 + (py - y1) ** 2
            else:
                t = max(0.0, min(1.0, ((px - x1) * dx + (py - y1) * dy) / span))
                qx, qy = x1 + t * dx, y1 + t * dy
                d = (px - qx) ** 2 + (py - qy) ** 2
            if d > worst:
                worst, worst_i = d, i
        if worst > tolerance * tolerance:
            left = dp(points[: worst_i + 1])
            right = dp(points[worst_i:])
            return left[:-1] + right
        return [points[0], points[-1]]

    # Split the ring in two so the endpoints cannot both be pinned to one spot.
    half = len(pts) // 2
    out = dp(pts[: half + 1])[:-1] + dp(pts[half:] + [pts[0]])[:-1]
    if len(out) < 3:
        return ring
    return out + [out[0]]


def zigzag(n: int) -> int:
    return (n << 1) ^ (n >> 31)


def varint(n: int) -> bytes:
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def build_outlines():
    mod = load_builder()
    shp, dbf = mod.ensure_census(WORK)
    codes = mod.read_dbf_field(dbf, "STUSPS")
    shapes = mod.read_shp_polygons(shp)
    if len(codes) != len(shapes):
        raise SystemExit(f"shapefile mismatch: {len(codes)} codes, {len(shapes)} shapes")
    wanted = {c for c, _ in (l.split(None, 1) for l in
                             __import__("subprocess").run(
                                 [sys.executable, str(REPO / "tools/build-state-maps/build_state_map.py"), "--list"],
                                 capture_output=True, text=True).stdout.strip().splitlines())}
    out = {}
    for code, rings in zip(codes, shapes):
        if code not in wanted:
            continue
        kept = []
        for ring in rings:
            ring = [(unwrap(x), y) for x, y in ring]
            if ring_area(ring) < MIN_RING_AREA:
                continue
            kept.append(simplify(ring, TOLERANCE))
        if not kept:
            # Never drop a state: keep its largest ring whatever its size.
            biggest = max(rings, key=ring_area)
            kept = [simplify([(unwrap(x), y) for x, y in biggest], TOLERANCE)]
        out.setdefault(code, []).extend(kept)
    return out


def encode(outlines) -> bytes:
    body = bytearray(b"KSO1")
    body += struct.pack("<H", len(outlines))
    for code in sorted(outlines):
        rings = outlines[code]
        xs = [x for r in rings for x, _ in r]
        ys = [y for r in rings for _, y in r]
        body += code.encode("ascii")[:2].ljust(2, b"?")
        body += struct.pack("<4i", round(min(xs) * SCALE), round(min(ys) * SCALE),
                            round(max(xs) * SCALE), round(max(ys) * SCALE))
        body += struct.pack("<H", len(rings))
        for ring in rings:
            body += struct.pack("<H", len(ring))
            px = py = 0
            for i, (x, y) in enumerate(ring):
                ix, iy = round(x * SCALE), round(y * SCALE)
                if i == 0:
                    body += struct.pack("<2i", ix, iy)
                else:
                    body += varint(zigzag(ix - px)) + varint(zigzag(iy - py))
                px, py = ix, iy
    return bytes(body)


def point_in(outlines, code, lat, lon):
    """The same even-odd test the app does, for --check."""
    lon = unwrap(lon) if lon > 0 else lon
    inside = False
    for ring in outlines[code]:
        for i in range(len(ring) - 1):
            x1, y1 = ring[i]
            x2, y2 = ring[i + 1]
            if (y1 > lat) != (y2 > lat):
                xx = x1 + (lat - y1) / (y2 - y1) * (x2 - x1)
                if lon < xx:
                    inside = not inside
    return inside


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="verify the known points and print sizes")
    args = ap.parse_args()

    outlines = build_outlines()
    blob = encode(outlines)
    points = sum(len(r) for rs in outlines.values() for r in rs)
    rings = sum(len(rs) for rs in outlines.values())
    print(f"{len(outlines)} states, {rings} rings, {points} points, {len(blob)} bytes")

    ok = True
    for name, lat, lon, want in CHECKS:
        hits = [c for c in outlines if point_in(outlines, c, lat, lon)]
        got = hits[0] if len(hits) == 1 else (None if not hits else "/".join(sorted(hits)))
        flag = "ok " if got == want else "BAD"
        if got != want:
            ok = False
        print(f"  {flag} {name:42s} -> {got}  (want {want})")

    if not args.check:
        ASSET.parent.mkdir(parents=True, exist_ok=True)
        ASSET.write_bytes(blob)
        print(f"wrote {ASSET.relative_to(REPO)}")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
