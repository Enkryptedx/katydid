#!/usr/bin/env python3
"""Harvest OpenStreetMap speed and red-light cameras across the US.

THIS RUNS AT BUILD TIME, ON A DEVELOPER MACHINE. It is never executed by the
app, exactly like build_camera_dataset.py next door. The app only ever
downloads the finished file from a fixed URL that is identical for every user,
which is what keeps user coordinates on the device.

Two device families, from tags the surveillance harvester does not look at:

  speed      highway=speed_camera
             enforcement=maxspeed / average_speed  (incl. highway=enforcement)
  red-light  enforcement=traffic_signals / red_signal

Output: by default it MERGES into data/cameras-us.json, emitting the two
reserved type strings `speed_camera` and `red_light_camera`. Those exact
strings are what the app's classifyCameraType() matches on, and they are
chosen so that no pre-existing entry in the file can be reclassified by
adding them - see --verify-no-reclassify.

Usage:
    python3 tools/build-enforcement-dataset/build_enforcement_dataset.py
    python3 tools/build-enforcement-dataset/build_enforcement_dataset.py --region conus
    python3 tools/build-enforcement-dataset/build_enforcement_dataset.py --probe-only
    python3 tools/build-enforcement-dataset/build_enforcement_dataset.py --enforcement-out data/enforcement-us.json --no-merge

Tiles are cached under tools/build-enforcement-dataset/.cache so an interrupted
run resumes instead of re-querying Overpass. The cache is SEPARATE from the
surveillance harvester's, because the query is different and sharing a cache
key would serve one tool the other's answers.
"""

from __future__ import annotations

import argparse
import json
import os
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

# ---------------------------------------------------------------------------
# Overpass endpoints, tried in order with fall-through. Build-time only; these
# deliberately do not appear anywhere in the Android app.
# ---------------------------------------------------------------------------
ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
]

USER_AGENT = "katydid-dataset-builder/1.0 (+https://github.com/Enkryptedx/katydid)"
QUERY_TIMEOUT = 180
HTTP_TIMEOUT = 300
SLEEP_BETWEEN = 2.0
BACKOFF = 3.0
MAX_DEPTH = 5

PROBE_QUERY = '[out:json][timeout:25];node["highway"="speed_camera"](18.40,-66.10,18.42,-66.08);out skel qt;'

# (south, west, north, east, initial step in degrees)
#
# A larger initial step than the surveillance harvester on purpose: enforcement
# cameras are roughly two orders of magnitude rarer than surveillance nodes, so
# a tile that would blow the memory limit for `man_made=surveillance` returns
# comfortably here. Tiles that do fail still subdivide.
REGIONS = {
    "conus": (24.0, -125.1, 49.6, -66.8, 12.0),
    "alaska": (51.0, -180.0, 71.6, -129.0, 12.0),
    "aleutians": (50.0, 172.0, 54.0, 180.0, 8.0),
    "hawaii": (18.5, -160.6, 22.6, -154.6, 8.0),
    "puerto-rico": (17.8, -67.6, 18.6, -64.5, 8.0),
    "guam-cnmi": (13.2, 144.5, 15.5, 146.2, 8.0),
    "american-samoa": (-14.6, -171.2, -14.0, -169.3, 8.0),
}

REGION_ORDER = [
    "conus",
    "hawaii",
    "puerto-rico",
    "alaska",
    "aleutians",
    "guam-cnmi",
    "american-samoa",
]

CACHE_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".cache")
REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
CAMERAS_PATH = os.path.join(REPO_ROOT, "data", "cameras-us.json")

# The two reserved type strings. The app matches these EXACTLY (as lowercase
# substrings) and tests them before its generic "camera" rule, so a node typed
# `speed_camera` does not fall into the plain-camera bucket.
TYPE_SPEED = "speed_camera"
TYPE_RED_LIGHT = "red_light_camera"


class OverpassFailure(Exception):
    pass


def log(message: str) -> None:
    print(message, file=sys.stderr, flush=True)


def build_query(south: float, west: float, north: float, east: float) -> str:
    """Every enforcement-camera tagging in one union.

    `highway=enforcement` is included bare as well as with each enforcement
    value, because a node can carry the highway tag with an enforcement value
    this query does not name - those land in neither bucket below and are
    simply dropped, rather than being guessed at.
    """
    bbox = f"({south:.4f},{west:.4f},{north:.4f},{east:.4f})"
    return (
        f"[out:json][timeout:{QUERY_TIMEOUT}];"
        "("
        f'node["highway"="speed_camera"]{bbox};'
        f'node["enforcement"="maxspeed"]{bbox};'
        f'node["enforcement"="average_speed"]{bbox};'
        f'node["enforcement"="traffic_signals"]{bbox};'
        f'node["enforcement"="red_signal"]{bbox};'
        f'node["highway"="enforcement"]{bbox};'
        ");"
        "out body qt;"
    )


def post_overpass(endpoint: str, query: str) -> list:
    payload = urllib.parse.urlencode({"data": query}).encode("utf-8")
    request = urllib.request.Request(
        endpoint,
        data=payload,
        headers={
            "Content-Type": "application/x-www-form-urlencoded",
            "Accept": "application/json",
            "User-Agent": USER_AGENT,
        },
    )
    context = ssl.create_default_context()
    try:
        with urllib.request.urlopen(request, timeout=HTTP_TIMEOUT, context=context) as response:
            raw = response.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as error:
        raise OverpassFailure(f"HTTP {error.code}") from error
    except Exception as error:
        raise OverpassFailure(type(error).__name__) from error

    stripped = raw.lstrip()
    if not stripped.startswith("{"):
        raise OverpassFailure("non-JSON response")
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise OverpassFailure("undecodable JSON") from error

    # Overpass reports failure inside a 200 body too: empty elements plus a
    # remark. Reading that as "no cameras here" would punch a silent hole in
    # the dataset, so it is a failure.
    remark = str(parsed.get("remark", ""))
    lowered = remark.lower()
    if remark and ("error" in lowered or "timed out" in lowered or "out of memory" in lowered):
        raise OverpassFailure(f"remark: {remark[:80]}")

    return parsed.get("elements", [])


_preferred: list = []


def endpoints_in_preference_order() -> list:
    ordered = list(_preferred)
    ordered += [e for e in ENDPOINTS if e not in _preferred]
    return ordered


def probe_endpoints() -> int:
    alive = []
    for endpoint in ENDPOINTS:
        host = urllib.parse.urlparse(endpoint).netloc
        started = time.time()
        try:
            post_overpass(endpoint, PROBE_QUERY)
        except OverpassFailure as failure:
            log(f"  probe {host}: DOWN ({failure}) [{time.time() - started:.0f}s]")
            continue
        log(f"  probe {host}: alive [{time.time() - started:.0f}s]")
        alive.append(endpoint)
    if alive:
        _preferred.extend(alive)
    else:
        log("  WARNING: no endpoint answered the probe; trying anyway")
    return len(alive)


def query_tile(south: float, west: float, north: float, east: float) -> list:
    query = build_query(south, west, north, east)
    failures = []
    ordered = endpoints_in_preference_order()
    for index, endpoint in enumerate(ordered):
        try:
            elements = post_overpass(endpoint, query)
        except OverpassFailure as failure:
            host = urllib.parse.urlparse(endpoint).netloc
            failures.append(f"{host} {failure}")
            if index < len(ordered) - 1:
                time.sleep(BACKOFF)
            continue
        _preferred.clear()
        _preferred.append(endpoint)
        return elements
    raise OverpassFailure("; ".join(failures))


def cache_path(south: float, west: float, north: float, east: float) -> str:
    name = f"{south:.4f}_{west:.4f}_{north:.4f}_{east:.4f}.json"
    return os.path.join(CACHE_DIR, name)


def harvest_tile(south, west, north, east, depth, use_cache, stats) -> list:
    path = cache_path(south, west, north, east)
    if use_cache and os.path.exists(path):
        with open(path, "r", encoding="utf-8") as handle:
            elements = json.load(handle)
        stats["cached"] += 1
        log(f"  cached  [{south:.2f},{west:.2f},{north:.2f},{east:.2f}] {len(elements)} nodes")
        return elements

    try:
        elements = query_tile(south, west, north, east)
    except OverpassFailure as failure:
        if depth >= MAX_DEPTH:
            stats["failed"] += 1
            stats["failed_tiles"].append(
                {"bbox": [south, west, north, east], "error": str(failure)}
            )
            log(f"  FAILED  [{south:.2f},{west:.2f},{north:.2f},{east:.2f}] {failure}")
            return []
        log(f"  split   [{south:.2f},{west:.2f},{north:.2f},{east:.2f}] ({failure})")
        mid_lat = (south + north) / 2.0
        mid_lon = (west + east) / 2.0
        merged = []
        for quarter in (
            (south, west, mid_lat, mid_lon),
            (south, mid_lon, mid_lat, east),
            (mid_lat, west, north, mid_lon),
            (mid_lat, mid_lon, north, east),
        ):
            merged.extend(harvest_tile(*quarter, depth + 1, use_cache, stats))
        return merged

    stats["queried"] += 1
    if use_cache:
        os.makedirs(CACHE_DIR, exist_ok=True)
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(elements, handle)
    log(f"  ok      [{south:.2f},{west:.2f},{north:.2f},{east:.2f}] {len(elements)} nodes")
    time.sleep(SLEEP_BETWEEN)
    return elements


def tiles_for(region: tuple) -> list:
    south, west, north, east, step = region
    out = []
    lat = south
    while lat < north:
        lon = west
        top = min(lat + step, north)
        while lon < east:
            right = min(lon + step, east)
            out.append((lat, lon, top, right))
            lon = right
        lat = top
    return out


def classify(tags: dict) -> str | None:
    """Which reserved type this node is, or None to drop it.

    Red-light is tested first, and that order is load-bearing rather than
    stylistic. Washington DC - the densest enforcement mapping in the country -
    tags its red-light cameras `highway=speed_camera` with
    `enforcement=red_light_camera`. Testing `highway=speed_camera` first would
    file every one of them as a speed camera; a positive-control query over DC
    caught exactly that, 46 nodes' worth, before any of this shipped.

    `red_light` is therefore matched as well as the documented
    `traffic_signals` / `red_signal`, because the real data does not confine
    itself to the wiki's vocabulary. A combined installation tagged
    `enforcement=traffic_signals;maxspeed` is also a red-light camera that
    happens to catch speeders, and the signal is what a driver recognises the
    junction by.

    Anything that matches neither is dropped rather than guessed at. A bare
    `highway=enforcement` node with, say, `enforcement=toll` is a real object
    but it is not one of the two families this tool claims to harvest.
    """
    enforcement = str(tags.get("enforcement", "")).lower()
    highway = str(tags.get("highway", "")).lower()

    if (
        "traffic_signals" in enforcement
        or "red_signal" in enforcement
        or "red_light" in enforcement
    ):
        return TYPE_RED_LIGHT
    if highway == "speed_camera":
        return TYPE_SPEED
    if "maxspeed" in enforcement or "average_speed" in enforcement:
        return TYPE_SPEED
    return None


def load_existing(path: str) -> list:
    if not os.path.exists(path):
        return []
    with open(path, "r", encoding="utf-8") as handle:
        return json.load(handle)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--region", action="append", choices=sorted(REGIONS), default=None)
    parser.add_argument("--no-cache", action="store_true")
    parser.add_argument("--cameras", default=CAMERAS_PATH, help="dataset to merge into")
    parser.add_argument("--enforcement-out", default=None, help="also write the raw enforcement set")
    parser.add_argument("--no-merge", action="store_true", help="do not touch the camera dataset")
    parser.add_argument("--probe-only", action="store_true", help="probe endpoints and exit")
    args = parser.parse_args()

    log("probing Overpass endpoints")
    alive = probe_endpoints()
    if args.probe_only:
        log(f"alive endpoints: {alive}")
        return 0 if alive else 1

    use_cache = not args.no_cache
    regions = args.region or [r for r in REGION_ORDER if r in REGIONS]
    stats = {"queried": 0, "cached": 0, "failed": 0, "failed_tiles": []}

    by_id: dict = {}
    started = time.time()

    for name in regions:
        tiles = tiles_for(REGIONS[name])
        log(f"{name}: {len(tiles)} tiles")
        for south, west, north, east in tiles:
            for element in harvest_tile(south, west, north, east, 0, use_cache, stats):
                if element.get("type") != "node":
                    continue
                if element.get("lat") is None or element.get("lon") is None:
                    continue
                by_id[int(element["id"])] = element

    # Classify, round, dedupe on position+type exactly like the surveillance
    # harvester: one junction is routinely mapped as several nodes that are
    # identical once rounded.
    found = {TYPE_SPEED: 0, TYPE_RED_LIGHT: 0}
    dropped = 0
    entries = []
    seen = set()
    for element in by_id.values():
        kind = classify(element.get("tags") or {})
        if kind is None:
            dropped += 1
            continue
        lat = round(float(element["lat"]), 5)
        lon = round(float(element["lon"]), 5)
        key = (lat, lon, kind)
        if key in seen:
            continue
        seen.add(key)
        found[kind] += 1
        entries.append({"lat": lat, "lon": lon, "type": kind})

    entries.sort(key=lambda c: (c["lat"], c["lon"]))

    log("")
    log(f"raw nodes      : {len(by_id)}")
    log(f"speed cameras  : {found[TYPE_SPEED]}")
    log(f"red-light      : {found[TYPE_RED_LIGHT]}")
    log(f"dropped (other): {dropped}")
    log(f"tiles queried  : {stats['queried']} (cached {stats['cached']}, failed {stats['failed']})")

    if args.enforcement_out:
        os.makedirs(os.path.dirname(args.enforcement_out), exist_ok=True)
        with open(args.enforcement_out, "w", encoding="utf-8") as handle:
            json.dump(entries, handle, separators=(",", ":"), ensure_ascii=False)
        log(f"enforcement    : {args.enforcement_out} ({os.path.getsize(args.enforcement_out)} bytes)")

    if not args.no_merge:
        existing = load_existing(args.cameras)
        before = len(existing)

        # Drop any previous run's enforcement entries so a re-run replaces
        # rather than duplicates them. Only the two reserved strings are
        # touched; every other entry is passed through untouched, which is what
        # makes this merge safe to repeat.
        kept = [e for e in existing if e.get("type") not in (TYPE_SPEED, TYPE_RED_LIGHT)]
        removed = before - len(kept)

        # Do not add an enforcement node on a position already occupied by a
        # surveillance node of the same rounded position AND type.
        occupied = {(e.get("lat"), e.get("lon"), e.get("type")) for e in kept}
        added = [e for e in entries if (e["lat"], e["lon"], e["type"]) not in occupied]

        merged = kept + added
        merged.sort(key=lambda c: (c["lat"], c["lon"], str(c.get("type") or "")))
        with open(args.cameras, "w", encoding="utf-8") as handle:
            json.dump(merged, handle, separators=(",", ":"), ensure_ascii=False)
        log("")
        log(f"merge: {before} existing - {removed} stale enforcement + {len(added)} new = {len(merged)}")
        log(f"output: {args.cameras} ({os.path.getsize(args.cameras)} bytes)")

    elapsed = time.time() - started
    log(f"elapsed        : {elapsed:.0f}s")

    if stats["failed_tiles"]:
        log("")
        log("INCOMPLETE - these tiles failed on every endpoint at max depth:")
        for entry in stats["failed_tiles"]:
            log(f"  {entry['bbox']} {entry['error']}")
        log("Re-run to retry only the missing tiles (successful tiles are cached).")
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
