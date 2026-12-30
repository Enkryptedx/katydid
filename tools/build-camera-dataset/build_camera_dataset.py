#!/usr/bin/env python3
"""Harvest OpenStreetMap surveillance cameras across the US into a static file.

THIS RUNS AT BUILD TIME, ON A DEVELOPER MACHINE. It is never executed by the
app. The app only ever downloads the finished file from a fixed URL that is
identical for every user, which is what keeps user coordinates on the device.

Output: data/cameras-us.json - a minified JSON array of {"lat","lon","type"?},
coordinates rounded to 5 decimal places (~1.1 m).

Usage:
    python3 tools/build-camera-dataset/build_camera_dataset.py
    python3 tools/build-camera-dataset/build_camera_dataset.py --region conus
    python3 tools/build-camera-dataset/build_camera_dataset.py --no-cache

Tiles are cached under tools/build-camera-dataset/.cache so an interrupted run
resumes instead of re-querying Overpass. Delete that directory (or pass
--no-cache) to force a full refresh.
"""

from __future__ import annotations

import argparse
import json
from datetime import datetime, timezone
import os
import re
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

# ---------------------------------------------------------------------------
# Overpass endpoints, tried in order with fall-through.
#
# These are BUILD-TIME endpoints only and deliberately do NOT appear anywhere
# in the Android app any more. The queries below are whole-state bounding
# boxes with no connection to any user's position.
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

# Probe query used once at startup to find which instances are actually alive.
# Most of the public Overpass fleet is frequently down; re-discovering that per
# tile cost minutes of wall clock per tile for no information.
PROBE_QUERY = '[out:json][timeout:25];node["man_made"="surveillance"](18.40,-66.10,18.42,-66.08);out skel qt;'

# (south, west, north, east, initial step in degrees)
REGIONS = {
    "conus": (24.0, -125.1, 49.6, -66.8, 8.0),
    "alaska": (51.0, -180.0, 71.6, -129.0, 8.0),
    "aleutians": (50.0, 172.0, 54.0, 180.0, 4.0),
    "hawaii": (18.5, -160.6, 22.6, -154.6, 4.0),
    "puerto-rico": (17.8, -67.6, 18.6, -64.5, 4.0),
    "guam-cnmi": (13.2, 144.5, 15.5, 146.2, 4.0),
    "american-samoa": (-14.6, -171.2, -14.0, -169.3, 4.0),
}

# Deliberately not alphabetical: the lower 48 carry almost every user and
# almost every camera, so they are harvested first. If a run has to be cut
# short, what already landed is the part that matters.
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
OUT_PATH = os.path.join(REPO_ROOT, "data", "cameras-us.json")


class OverpassFailure(Exception):
    pass


def log(message: str) -> None:
    print(message, file=sys.stderr, flush=True)


def build_query(south: float, west: float, north: float, east: float) -> str:
    return (
        f"[out:json][timeout:{QUERY_TIMEOUT}];"
        f'node["man_made"="surveillance"]'
        f"({south:.4f},{west:.4f},{north:.4f},{east:.4f});"
        f"out body qt;"
    )


def post_overpass(endpoint: str, query: str) -> list:
    """One attempt against one endpoint. Raises OverpassFailure on anything odd."""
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
    except Exception as error:  # timeout, DNS, TLS, reset
        raise OverpassFailure(type(error).__name__) from error

    stripped = raw.lstrip()
    if not stripped.startswith("{"):
        # A loaded mirror answers 200 with an XHTML OSM3S error page.
        raise OverpassFailure("non-JSON response")
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise OverpassFailure("undecodable JSON") from error

    # Overpass also reports failure inside a 200 body: empty elements plus a
    # remark. Reading that as "no cameras here" would silently punch a hole in
    # the dataset, so treat it as a failure.
    remark = str(parsed.get("remark", ""))
    lowered = remark.lower()
    if remark and ("error" in lowered or "timed out" in lowered or "out of memory" in lowered):
        raise OverpassFailure(f"remark: {remark[:80]}")

    return parsed.get("elements", [])


# Whichever endpoint answered last is tried first next time. With most of the
# public instances down, re-probing the dead ones for every tile wasted far
# more wall-clock time than the queries themselves.
_preferred: list[str] = []


def endpoints_in_preference_order() -> list:
    ordered = list(_preferred)
    ordered += [e for e in ENDPOINTS if e not in _preferred]
    return ordered


def probe_endpoints() -> None:
    """Find the live instances once, so no tile pays to rediscover the dead."""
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
        # Live instances first, dead ones kept as a last resort in case they
        # recover partway through a long run.
        _preferred.extend(alive)
    else:
        log("  WARNING: no endpoint answered the probe; trying anyway")


def query_tile(south: float, west: float, north: float, east: float) -> list:
    """Try every endpoint in turn. Raises OverpassFailure only if all fail."""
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


def harvest_tile(
    south: float,
    west: float,
    north: float,
    east: float,
    depth: int,
    use_cache: bool,
    stats: dict,
) -> list:
    """Query one tile, subdividing into quarters if Overpass cannot serve it."""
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


# Types owned by the other two harvesters, which merge into the same file.
# This script must never emit or delete them.
RESERVED_TYPES = frozenset({"speed_camera", "red_light_camera", "traffic_monitoring_camera"})


def load_existing(path: str) -> list:
    """The file as it stands, or [] when there is none yet."""
    if not os.path.exists(path):
        return []
    try:
        with open(path, "r", encoding="utf-8") as handle:
            data = json.load(handle)
    except (OSError, ValueError):
        return []
    return data if isinstance(data, list) else []


# ---------------------------------------------------------------------------
# Manufacturer cleaning
#
# Three separate problems, deliberately handled by three different mechanisms,
# because the safe answer differs for each:
#
#  1. NON-NAMES ('?', 'N/A', 'Unkn', 'POLICE', a URL, a Wikidata id). These
#     carry no vendor information and are dropped outright.
#  2. CASE AND SPACING variants ('FLOCK SAFETY', 'Flock safety', 'FlockSafety').
#     Safe to fold automatically: fold to lowercase-without-punctuation and
#     keep the most common spelling as the canonical one.
#  3. MISSPELLINGS ('Flock Saftey', 'Mortorola Solutions', 'Genetech'). These
#     are curated BY HAND below and never guessed.
#
# Why 3 is not automated: a similarity matcher pairs 'Axon communications'
# with 'Axis communications' at 0.85, and those are two different companies -
# Axon Enterprise (the Taser firm) and Axis Communications (the Swedish camera
# maker). Auto-merging would silently attribute one vendor's cameras to
# another, which is worse than leaving a typo in the table. Anything not on
# this list keeps its own entry.
MANUFACTURER_DROP = frozenset(
    {
        "?", "??", "-", "--", "n/a", "na", "none", "null", "nil", "no", "yes",
        "unknown", "unkn", "unk", "other", "various", "misc",
        # Not vendors: an operator category, or the word for the thing itself.
        "police", "camera", "cameras", "cctv", "surveillance", "anpr", "alpr",
        "private", "city", "county", "government",
    }
)

# Hand-curated. Key is the folded form (lowercase, alphanumerics only).
MANUFACTURER_ALIASES = {
    # Flock Safety and its misspellings / suffixed forms.
    "flocksaftey": "Flock Safety",
    "flowsafety": "Flock Safety",
    "flocksafetyinc": "Flock Safety",
    "flockgroupinc": "Flock Safety",
    "flocksurveillance": "Flock Safety",
    "flock": "Flock Safety",
    # Motorola.
    "mortorolasolutions": "Motorola Solutions",
    "motorolasolution": "Motorola Solutions",
    "motorola": "Motorola Solutions",
    # Genetec.
    "genetech": "Genetec",
    "gentec": "Genetec",
    # Axon Enterprise.
    "axonenterprice": "Axon Enterprise",
    "axonenterprises": "Axon Enterprise",
    # Axis Communications. 'axis' alone is unambiguous in this dataset.
    "axis": "Axis Communications",
    # Ekin.
    "ekinxspotter": "Ekin Box Spotter",
    "ekinspotter": "Ekin Box Spotter",
    # LiveView Technologies, which also appears as its initials.
    "lvt": "LiveView Technologies",
    "liveviewtechnologies": "LiveView Technologies",
}


def fold_manufacturer(name: str) -> str:
    """Lowercase, alphanumerics only - the key case/spacing variants share."""
    return re.sub(r"[^a-z0-9]", "", name.lower())


def clean_manufacturer(value) -> str | None:
    """A usable vendor name, or None to record no manufacturer at all."""
    name = clean_tag(value)
    if not name:
        return None
    # Trailing separators from multi-value tags ('Motorola Solutions;').
    name = name.strip().strip(";,/|").strip()
    if not name:
        return None
    lowered = name.lower()
    if lowered in MANUFACTURER_DROP:
        return None
    if lowered.startswith(("http://", "https://", "www.")):
        return None
    if re.fullmatch(r"q\d+", lowered):          # a Wikidata id, not a name
        return None
    if not re.search(r"[a-z]", lowered):        # digits/punctuation only
        return None
    folded = fold_manufacturer(name)
    if not folded:
        return None
    if folded in MANUFACTURER_ALIASES:
        return MANUFACTURER_ALIASES[folded]
    # Two letters or fewer and not a known alias: too ambiguous to attribute.
    if len(folded) <= 2:
        return None
    return name


# Types that must never be overwritten by a reserved row.
#
# Mirrors the ALPR and GUNSHOT arms of classifyCameraType in the app, and the
# rule order matters for the same reason it does there: "ALPR;camera" is a
# plate reader that also contains the word "camera".
def is_protected_type(value) -> bool:
    text = (value or "").lower().strip()
    if not text:
        return False
    if "alpr" in text or "alrp" in text or "anpr" in text:
        return True
    for marker in (
        "gunshot", "gun_shot", "gun shot", "gun-shot",
        "shotspotter", "shot_spotter", "shot spotter",
        "gunfire", "acoustic_detection",
    ):
        if marker in text:
            return True
    return False


def clean_tag(value) -> str | None:
    if not isinstance(value, str):
        return None
    text = value.strip()
    return text[:48] if text else None


def parse_bearing(tags: dict) -> int | None:
    """A compass bearing in whole degrees, or None.

    `direction` also carries cardinal words (N, SSW) and occasionally a range;
    only a plain number is taken, because a wrong bearing is worse than none.
    """
    for key in ("direction", "camera:direction"):
        raw = tags.get(key)
        if not isinstance(raw, str):
            continue
        text = raw.strip()
        if not text:
            continue
        try:
            return int(round(float(text))) % 360
        except ValueError:
            continue
    return None


def camera_type(tags: dict) -> str | None:
    for key in ("surveillance:type", "surveillance"):
        value = tags.get(key)
        if isinstance(value, str) and value.strip():
            return value.strip()[:24]
    return None


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--region", action="append", choices=sorted(REGIONS), default=None)
    parser.add_argument("--no-cache", action="store_true")
    parser.add_argument("--out", default=OUT_PATH)
    args = parser.parse_args()

    use_cache = not args.no_cache
    regions = args.region or [r for r in REGION_ORDER if r in REGIONS]
    stats = {"queried": 0, "cached": 0, "failed": 0, "failed_tiles": []}

    log("probing Overpass endpoints")
    probe_endpoints()

    by_id: dict[int, dict] = {}
    started = time.time()

    for name in regions:
        tiles = tiles_for(REGIONS[name])
        log(f"{name}: {len(tiles)} tiles")
        for south, west, north, east in tiles:
            for element in harvest_tile(south, west, north, east, 0, use_cache, stats):
                if element.get("type") != "node":
                    continue
                lat = element.get("lat")
                lon = element.get("lon")
                if lat is None or lon is None:
                    continue
                by_id[int(element["id"])] = element

    # Dedupe on the rounded position, as before - ONE pin per position and
    # kind, so the camera count does not move.
    #
    # What changed: the merged nodes' bearings are no longer thrown away. A
    # directional ALPR site is routinely mapped as several nodes on one point,
    # and measuring the cache showed 1,233 merge groups whose members DISAGREE
    # on direction - two thirds of them by 90 degrees or more, including
    # gantries with 0/180 and sites carrying all four approaches. Dropping
    # those lost the only tag that says which way the camera looks. They are
    # now collected onto the single surviving pin.
    grouped: dict[tuple, dict] = {}
    for element in by_id.values():
        tags = element.get("tags") or {}
        lat = round(float(element["lat"]), 5)
        lon = round(float(element["lon"]), 5)
        kind = camera_type(tags)
        key = (lat, lon, kind)
        slot = grouped.get(key)
        if slot is None:
            slot = {"lat": lat, "lon": lon, "kind": kind, "dirs": [], "mf": None}
            grouped[key] = slot
        bearing = parse_bearing(tags)
        if bearing is not None and bearing not in slot["dirs"]:
            slot["dirs"].append(bearing)
        if slot["mf"] is None:
            maker = clean_manufacturer(tags.get("manufacturer")) or clean_manufacturer(
                tags.get("brand")
            )
            if maker:
                slot["mf"] = maker

    # Manufacturer goes in a lookup table: 366 distinct names repeat across
    # ~195k rows, so an index plus one table is far smaller than the strings.
    mf_table: list[str] = []
    mf_index: dict[str, int] = {}
    cameras = []
    for slot in grouped.values():
        entry = {"lat": slot["lat"], "lon": slot["lon"]}
        if slot["kind"]:
            entry["type"] = slot["kind"]
        if slot["mf"]:
            name = slot["mf"]
            if name not in mf_index:
                mf_index[name] = len(mf_table)
                mf_table.append(name)
            entry["m"] = mf_index[name]
        if slot["dirs"]:
            entry["d"] = sorted(slot["dirs"])
        cameras.append(entry)

    # Rows this harvester does not own must survive its rewrite.
    #
    # build_enforcement_dataset.py and build_traffic_camera_dataset.py MERGE
    # their rows into this same file. This script rewrites the file whole, so
    # without this it silently deletes every speed, red-light and traffic row
    # - 12,872 of them in the current dataset - and the only symptom would be
    # those pins quietly disappearing from the app.
    preserved = []
    existing = load_existing(args.out)
    for row in existing:
        if not isinstance(row, dict):
            continue
        if row.get("type") in RESERVED_TYPES:
            preserved.append(row)
    if preserved:
        # A reserved row is usually a RELABEL of a row this harvester also
        # emits, not an extra pin: the traffic harvester's own README says
        # ~9,100 of its nodes were already in the file as surveillance rows.
        # So the reserved row normally WINS at its position and ours is
        # dropped, which is what stops the file gaining a duplicate pin per
        # relabel (10,506 of them when this was first written).
        #
        # BUT NEVER OVER A PLATE READER OR A GUNSHOT DETECTOR.
        #
        # A reserved row may replace a PLAIN camera row and nothing else.
        # 417 positions carried both an ALPR row and a reserved row (377
        # traffic, 24 red-light, 16 speed), and letting the reserved row win
        # there silently retyped a plate reader into a traffic camera. The
        # consequence is not cosmetic: TRAFFIC, SPEED and RED_LIGHT all have
        # alerts = false, so every one of those 417 plate readers stopped
        # raising the proximity warning entirely. A camera that quietly stops
        # alerting is the worst failure this dataset can produce.
        #
        # Both rows are kept at those positions instead. The map draws two
        # pins; the alert logic sees the plate reader.
        reserved_positions = {(row.get("lat"), row.get("lon")) for row in preserved}
        before_drop = len(cameras)
        kept_protected = 0
        survivors = []
        for c in cameras:
            if (c["lat"], c["lon"]) not in reserved_positions:
                survivors.append(c)
                continue
            if is_protected_type(c.get("type")):
                survivors.append(c)
                kept_protected += 1
                continue
            # A plain camera row: the reserved label is the better one.
        cameras = survivors
        superseded = before_drop - len(cameras)
        cameras.extend(preserved)
        log(
            f"preserved    : {len(preserved)} reserved-type rows "
            f"({superseded} plain rows superseded, "
            f"{kept_protected} ALPR/gunshot rows kept alongside)"
        )

    # Stable order keeps the committed file's diff meaningful between refreshes.
    cameras.sort(key=lambda c: (c["lat"], c["lon"]))

    # The lookup tables ride in a header object with NO lat/lon.
    #
    # That shape is deliberate: the app's parser drops any row without both
    # coordinates and skips unknown keys, so the header is invisible to the
    # version already on people's phones. The file stays a flat JSON array and
    # an old build reads exactly the same cameras out of it.
    # The date the data was harvested, beside the tables in the same header.
    # Without it a downloaded list knows only the day it arrived, which the app
    # was then showing as though it were the date of the data itself. Older app
    # versions skip header keys they do not know, so adding this is safe.
    harvested = datetime.now(timezone.utc).strftime("%Y-%m-%d")
    payload = [{"tables": {"mf": mf_table}, "date": harvested}] + cameras

    # BUILD-FAILING GUARD: no position may lose its ALPR or gunshot label.
    #
    # The only acceptable reason for one to disappear is that OSM itself no
    # longer has a camera there. Anything else - a relabel, a dedupe rule, a
    # reserved-row merge - is a plate reader that silently stops alerting,
    # because TRAFFIC, SPEED and RED_LIGHT all carry alerts = false. This has
    # already happened once, to 417 positions, and the symptom was invisible.
    #
    # Checked before the file is written, and a failure writes nothing.
    harvested_positions = {
        (round(float(e["lat"]), 5), round(float(e["lon"]), 5)) for e in by_id.values()
    }
    protected_now = {
        (c["lat"], c["lon"]) for c in cameras if is_protected_type(c.get("type"))
    }
    regressions = []
    for row in existing:
        if not isinstance(row, dict) or not is_protected_type(row.get("type")):
            continue
        position = (row.get("lat"), row.get("lon"))
        if position in protected_now:
            continue
        if position not in harvested_positions:
            continue  # OSM dropped it: legitimate
        regressions.append((position, row.get("type")))
    if regressions:
        log("")
        log(f"REFUSING TO WRITE: {len(regressions)} positions would lose an "
            f"ALPR/gunshot label while OSM still has a camera there.")
        for position, was in regressions[:10]:
            log(f"  {position[0]:.5f},{position[1]:.5f} was {was!r}")
        log("Those cameras would stop raising the proximity alert. "
            "Nothing was written.")
        return 3
    log(f"alert guard  : {len(protected_now)} ALPR/gunshot positions, 0 regressions")

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(payload, handle, separators=(",", ":"), ensure_ascii=False)
    log(f"manufacturers: {len(mf_table)} distinct, pooled into a lookup table")
    log(f"directions   : {sum(1 for c in cameras if c.get('d'))} rows carry at least one bearing")

    elapsed = time.time() - started
    size = os.path.getsize(args.out)
    log("")
    log(f"cameras      : {len(cameras)}")
    log(f"tiles queried: {stats['queried']} (cached {stats['cached']}, failed {stats['failed']})")
    log(f"output       : {args.out} ({size} bytes)")
    log(f"elapsed      : {elapsed:.0f}s")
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
