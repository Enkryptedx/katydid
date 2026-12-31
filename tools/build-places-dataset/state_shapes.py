#!/usr/bin/env python3
"""Point-in-state against the REAL Census outlines already in the app.

Reads `app/src/main/assets/state-outlines.bin`, built by
tools/build-state-outlines from the Census `cb_2023_us_state_500k` file.

WHY THIS EXISTS, and it is not a nicety. A bounding box is not a
jurisdiction. The DC box spans roughly 162 sq mi against the District's
actual 68, so attributing merged places to DC by box counted Arlington,
Alexandria, Bethesda and Silver Spring as Washington -- it reported 542 fuel
stations in DC against 109 from OpenStreetMap and 68 from All The Places.

The asset's own builder says the same thing in its docstring: it exists
because "rectangles overlap at every state line: Cincinnati sits inside
Kentucky's box, Kansas City is in both Kansas's and Missouri's". The shapes
were already in the repo; the box was a shortcut that repeated a mistake this
project had already fixed once.

Format (little-endian), from build_state_outlines.py:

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
"""

from __future__ import annotations

import os
import struct

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
ASSET = os.path.join(REPO_ROOT, "app", "src", "main", "assets",
                     "state-outlines.bin")
SCALE = 100_000.0

_STATES: dict | None = None


def _zigzag(blob: bytes, pos: int) -> tuple:
    """Read one zig-zag varint. Returns (value, new_pos)."""
    shift = 0
    raw = 0
    while True:
        byte = blob[pos]
        pos += 1
        raw |= (byte & 0x7F) << shift
        if not byte & 0x80:
            break
        shift += 7
    return (raw >> 1) ^ -(raw & 1), pos


def _load() -> dict:
    global _STATES
    if _STATES is not None:
        return _STATES
    with open(ASSET, "rb") as fh:
        blob = fh.read()
    if blob[:4] != b"KSO1":
        raise ValueError("state-outlines.bin: bad magic")
    pos = 4
    (count,) = struct.unpack_from("<H", blob, pos)
    pos += 2
    states: dict = {}
    for _ in range(count):
        usps = blob[pos:pos + 2].decode("ascii")
        pos += 2
        min_lon, min_lat, max_lon, max_lat = struct.unpack_from("<4i", blob, pos)
        pos += 16
        (rings,) = struct.unpack_from("<H", blob, pos)
        pos += 2
        shape = []
        for _r in range(rings):
            (points,) = struct.unpack_from("<H", blob, pos)
            pos += 2
            lon, lat = struct.unpack_from("<2i", blob, pos)
            pos += 8
            ring = [(lon / SCALE, lat / SCALE)]
            for _p in range(points - 1):
                d_lon, pos = _zigzag(blob, pos)
                d_lat, pos = _zigzag(blob, pos)
                lon += d_lon
                lat += d_lat
                ring.append((lon / SCALE, lat / SCALE))
            shape.append(ring)
        states[usps] = {
            "bbox": (min_lat / SCALE, min_lon / SCALE,
                     max_lat / SCALE, max_lon / SCALE),
            "rings": shape,
        }
    _STATES = states
    return states


def states() -> dict:
    return _load()


def _in_ring(lat: float, lon: float, ring) -> bool:
    """Ray casting. Ring points are (lon, lat)."""
    inside = False
    count = len(ring)
    j = count - 1
    for i in range(count):
        xi, yi = ring[i]
        xj, yj = ring[j]
        if (yi > lat) != (yj > lat):
            x_at = (xj - xi) * (lat - yi) / (yj - yi) + xi
            if lon < x_at:
                inside = not inside
        j = i
    return inside


def in_state(lat, lon, usps: str) -> bool:
    """True when the point is inside the state's real outline.

    Alaska's Aleutians continue past -180 in this asset (a positive longitude
    is stored as lon - 360), so a query longitude is normalised the same way
    the app does it rather than being special-cased.
    """
    if lat is None or lon is None or not usps:
        return False
    data = _load().get(str(usps).strip().upper())
    if data is None:
        return False
    if lon > 0:
        candidates = (lon, lon - 360.0)
    else:
        candidates = (lon,)
    min_lat, min_lon, max_lat, max_lon = data["bbox"]
    for query_lon in candidates:
        if not (min_lat <= lat <= max_lat and min_lon <= query_lon <= max_lon):
            continue
        hits = 0
        for ring in data["rings"]:
            if _in_ring(lat, query_lon, ring):
                hits += 1
        if hits % 2 == 1:
            return True
    return False
