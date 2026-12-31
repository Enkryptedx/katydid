#!/usr/bin/env python3
"""Harvest important places across the 50 states + DC from OpenStreetMap.

Writes `data/places-us.json`. Like the camera harvester, **this runs at build
time on a developer machine. The app never executes it.** The app only ever
reads one static bundled file, identical for every user, so no user coordinate
is sent anywhere.

Why this exists at all: the state maps carry a `pois` layer, but it drops far
too much to be usable -- the DC file holds 8 pharmacies while DC has roughly 50
CVS stores alone. So places are gathered once here and bundled, exactly the way
the camera list is.

The Overpass machinery (endpoint probing, failover, tile subdivision, retry,
and the on-disk tile cache that makes a run resumable) is NOT reimplemented
here. It is imported from the camera harvester, which has been carrying it in
production. Only the places-specific parts live in this file: the selectors,
the exclusions, the field whitelist and the dedupe.

Python 3.9+, standard library only -- no pip install, no API key, no account.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import shutil
import sys
import time
import ssl
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))

# Reuse the camera harvester's network + tiling core instead of copying it.
sys.path.insert(0, os.path.join(REPO_ROOT, "tools", "build-camera-dataset"))
import build_camera_dataset as cam  # noqa: E402

OUT_PATH = os.path.join(REPO_ROOT, "data", "places-us.json")
CACHE_DIR = os.path.join(HERE, ".cache")
STATE_PATH = os.path.join(HERE, ".cache", "_progress.json")

#: Charlie's rule: keep at least this much room free on the Mac.
MIN_FREE_GB = 20

#: The 50 states + DC, as ISO3166-2 codes. This is the whole brief's scope.
#
# Harvested one jurisdiction at a time rather than with square tiles, because
# a square over the lower 48 also covers chunks of Canada and Mexico, and a
# boundary filter removes that problem at the source instead of needing a
# clip afterwards. It also yields per-state counts for free, which is what the
# verification step needs.
STATES = [
    "US-AL", "US-AK", "US-AZ", "US-AR", "US-CA", "US-CO", "US-CT", "US-DE",
    "US-DC", "US-FL", "US-GA", "US-HI", "US-ID", "US-IL", "US-IN", "US-IA",
    "US-KS", "US-KY", "US-LA", "US-ME", "US-MD", "US-MA", "US-MI", "US-MN",
    "US-MS", "US-MO", "US-MT", "US-NE", "US-NV", "US-NH", "US-NJ", "US-NM",
    "US-NY", "US-NC", "US-ND", "US-OH", "US-OK", "US-OR", "US-PA", "US-RI",
    "US-SC", "US-SD", "US-TN", "US-TX", "US-UT", "US-VT", "US-VA", "US-WA",
    "US-WV", "US-WI", "US-WY",
]


def area_cache_path(iso: str) -> str:
    return os.path.join(CACHE_DIR, f"area_{iso}.json")

# ---------------------------------------------------------------- groups
#
# Seven groups, each pinned to the OSM tag that actually carries it. The query
# uses `nwr` (node + way + relation) with `out center`, so a place mapped as a
# BUILDING comes back with a computed centre rather than being missed -- which
# is most hospitals, supermarkets and fire stations.
#
# Deliberately narrow. A broader selector (e.g. healthcare=* for pharmacies)
# pulls in wholesalers and clinics that are not the thing a person is looking
# for, and the brief says never guess.
GROUPS = {
    "hospital":       [('amenity', 'hospital')],
    "fire_station":   [('amenity', 'fire_station')],
    "police":         [('amenity', 'police')],
    "fuel":           [('amenity', 'fuel')],
    "pharmacy":       [('amenity', 'pharmacy')],
    "supermarket":    [('shop', 'supermarket')],
    "drinking_water": [('amenity', 'drinking_water')],
}

GROUP_ORDER = [
    "hospital", "pharmacy", "fire_station", "police",
    "fuel", "supermarket", "drinking_water",
]

# ------------------------------------------------------------ exclusions
#
# SHELTERS ARE EXCLUDED ENTIRELY AND ON PURPOSE. Some are refuges for people
# hiding from abuse, and publishing their coordinates in an app could put
# someone in danger. None of the seven groups above IS a shelter, so this
# guard exists for the overlap case -- a site tagged both, e.g. a social
# facility that also registers as a pharmacy. If any of these appear, the
# element is dropped outright rather than reclassified.
#
# Do not "fix" a thin shelter-adjacent count by relaxing this.
SHELTER_KEYS = ("social_facility", "social_facility:for", "shelter_type")
SHELTER_VALUES = ("shelter", "refuge", "womens_shelter", "abuse", "domestic_violence")

#: Tag KEY prefixes that mean the feature is not currently a real place.
DEAD_PREFIXES = ("disused:", "abandoned:", "was:", "demolished:", "razed:",
                 "removed:", "construction:", "proposed:", "planned:")

#: Tag key/value pairs that mean the same thing inline.
DEAD_PAIRS = {
    ("disused", "yes"), ("abandoned", "yes"), ("ruins", "yes"),
    ("operational_status", "closed"), ("operational_status", "disused"),
    ("operational_status", "abandoned"), ("opening_hours", "closed"),
    ("access", "private"), ("access", "no"),
}


def is_excluded(tags: dict) -> str | None:
    """Return the reason this element must not be published, or None to keep.

    Returning the REASON rather than a bool is deliberate: the run prints a
    tally per reason, so an exclusion that silently eats half a group is
    visible instead of looking like missing data.
    """
    for key in SHELTER_KEYS:
        if key in tags:
            return "shelter"
    for key, value in tags.items():
        low_v = str(value).strip().lower()
        if key == "amenity" and low_v in ("shelter", "refuge"):
            return "shelter"
        if any(marker in low_v for marker in SHELTER_VALUES) and key in (
            "amenity", "building", "healthcare", "description"
        ):
            return "shelter"
        if key.startswith(DEAD_PREFIXES):
            return "disused"
        if (key, low_v) in DEAD_PAIRS:
            return "private_or_closed"
    return None


# --------------------------------------------------------------- fields
#
# Charlie's field whitelist: group, position, name or brand, and the ER mark.
# Nothing else is carried. No phone numbers (`phone`, `contact:*`) and no
# people's names (`operator` can be an individual for a rural fire station,
# so it is not carried either).
def place_name(tags: dict) -> str | None:
    for key in ("name", "brand", "operator:brand"):
        value = tags.get(key)
        if value:
            text = " ".join(str(value).split())
            if text:
                return text[:80]
    return None


def emergency_mark(group: str, tags: dict):
    """True only when OSM explicitly says there is an emergency room.

    Anything else is None, which the app renders as "emergency room not
    listed". There is no inferring an ER from bed count, name or size -- a
    wrong yes here sends somebody to a building that cannot treat them.
    """
    if group != "hospital":
        return None
    value = str(tags.get("emergency", "")).strip().lower()
    if value == "yes":
        return True
    return None


# ---------------------------------------------------------------- query
def build_query(south: float, west: float, north: float, east: float) -> str:
    """One tile, all seven groups, nodes + ways + relations with centres."""
    parts = []
    for selectors in GROUPS.values():
        for key, value in selectors:
            parts.append(
                f'nwr["{key}"="{value}"]({south:.4f},{west:.4f},{north:.4f},{east:.4f});'
            )
    return (
        f"[out:json][timeout:{cam.QUERY_TIMEOUT}];"
        f"({''.join(parts)});"
        f"out center tags qt;"
    )


def post_strict(endpoint: str, query: str, iso: str) -> list:
    """POST one query and refuse ANY remark in the response.

    This does the HTTP itself rather than calling cam.post_overpass, and the
    reason is the whole of Charlie's requirement 2. cam.post_overpass returns
    only `elements` and DISCARDS the remark, raising solely when the remark
    contains "error", "timed out" or "out of memory". Overpass can return a
    PARTIAL result set under a differently-worded remark, which that filter
    waves through.

    A partial state cached as a complete one is the worst failure available
    here: the cache file looks finished forever, the resume logic skips it,
    and the hole is undetectable downstream. So any remark at all fails the
    state and sends it to the group-by-group retry.
    """
    payload = urllib.parse.urlencode({"data": query}).encode("utf-8")
    request = urllib.request.Request(
        endpoint,
        data=payload,
        headers={
            "Content-Type": "application/x-www-form-urlencoded",
            "Accept": "application/json",
            "User-Agent": cam.USER_AGENT,
        },
    )
    context = ssl.create_default_context()
    try:
        with urllib.request.urlopen(request, timeout=cam.HTTP_TIMEOUT,
                                    context=context) as response:
            raw = response.read().decode("utf-8", errors="replace")
            retry_after = response.headers.get("Retry-After")
    except urllib.error.HTTPError as error:
        # Honour a server that tells us how long to wait; their usage policy.
        wait = error.headers.get("Retry-After") if error.headers else None
        if wait:
            try:
                seconds = min(float(wait), 300.0)
            except ValueError:
                seconds = 60.0
            cam.log(f"    {iso}: server asked to wait {seconds:.0f}s")
            time.sleep(seconds)
        elif error.code in (429, 504):
            time.sleep(max(cam.BACKOFF, 30.0))
        raise cam.OverpassFailure(f"HTTP {error.code}") from error
    except Exception as error:
        raise cam.OverpassFailure(type(error).__name__) from error

    if retry_after:
        try:
            time.sleep(min(float(retry_after), 300.0))
        except ValueError:
            pass

    stripped = raw.lstrip()
    if not stripped.startswith("{"):
        raise cam.OverpassFailure("non-JSON response")
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise cam.OverpassFailure("undecodable JSON") from error

    remark = str(parsed.get("remark", "")).strip()
    if remark:
        raise cam.OverpassFailure(f"remark present: {remark[:110]}")
    return parsed.get("elements", [])


def build_area_query(iso: str, only_group: str | None = None) -> str:
    """All seven groups inside ONE jurisdiction, by boundary not by rectangle.

    This exists because a bounding box is not a state. The first DC probe used
    a rectangle spanning ~162 sq mi against the District's actual 68, so it
    also swept in Arlington, Alexandria, Bethesda and Silver Spring and
    reported 84 fire stations and 65 police for an area that really has about
    34 and 7. Verification counts have to be clipped to the real boundary or
    they measure the box.

    `ISO3166-2` carries US-DC and US-IN and is on the state relation, so it
    selects the jurisdiction exactly without needing a name match.
    """
    groups = GROUPS if only_group is None else {only_group: GROUPS[only_group]}
    parts = []
    for selectors in groups.values():
        for key, value in selectors:
            parts.append(f'nwr["{key}"="{value}"](area.a);')
    return (
        f"[out:json][timeout:{cam.QUERY_TIMEOUT}];"
        f'area["ISO3166-2"="{iso}"]->.a;'
        f"({''.join(parts)});"
        f"out center tags qt;"
    )


def query_area(iso: str, only_group: str | None = None) -> list:
    """Try every endpoint for one jurisdiction. Raises if all fail."""
    query = build_area_query(iso, only_group)
    failures = []
    ordered = cam.endpoints_in_preference_order()
    for index, endpoint in enumerate(ordered):
        try:
            return post_strict(endpoint, query, iso)
        except cam.OverpassFailure as failure:
            host = urllib.parse.urlparse(endpoint).netloc
            failures.append(f"{host} {failure}")
            if index < len(ordered) - 1:
                time.sleep(cam.BACKOFF)
    raise cam.OverpassFailure("; ".join(failures))


def query_area_split(iso: str) -> list:
    """Retry a failed state one GROUP at a time.

    This is the "split into smaller pieces" fallback. Seven small queries ask
    Overpass for a fraction of the result set each, which is what gets a big
    state through when the combined query exceeds a mirror's memory or time
    budget. Every piece must succeed: a partial state must never be cached.
    """
    merged = []
    for group in GROUP_ORDER:
        cam.log(f"    split {iso} {group}")
        merged.extend(query_area(iso, only_group=group))
        time.sleep(cam.SLEEP_BETWEEN)
    return merged


def write_state_atomic(path: str, kept: list) -> None:
    """Write to a temp file in the same directory, then rename.

    os.replace is atomic within a filesystem, so a run killed mid-write leaves
    either the previous file or nothing -- never a truncated state that the
    resume logic would read back as complete.
    """
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as handle:
        json.dump(kept, handle, separators=(",", ":"))
        handle.flush()
        os.fsync(handle.fileno())
    os.replace(tmp, path)


def classify(tags: dict) -> str | None:
    for group, selectors in GROUPS.items():
        for key, value in selectors:
            if str(tags.get(key, "")).strip().lower() == value:
                return group
    return None


def query_tile(south: float, west: float, north: float, east: float) -> list:
    """Try every endpoint in turn. Raises OverpassFailure only if all fail."""
    query = build_query(south, west, north, east)
    failures = []
    ordered = cam.endpoints_in_preference_order()
    for index, endpoint in enumerate(ordered):
        try:
            elements = cam.post_overpass(endpoint, query)
        except cam.OverpassFailure as failure:
            host = urllib.parse.urlparse(endpoint).netloc
            failures.append(f"{host} {failure}")
            if index < len(ordered) - 1:
                time.sleep(cam.BACKOFF)
            continue
        return elements
    raise cam.OverpassFailure("; ".join(failures))


def cache_path(south: float, west: float, north: float, east: float) -> str:
    name = f"{south:.4f}_{west:.4f}_{north:.4f}_{east:.4f}.json"
    return os.path.join(CACHE_DIR, name)


def free_gb() -> float:
    return shutil.disk_usage(REPO_ROOT).free / (1024 ** 3)


def check_disk() -> None:
    free = free_gb()
    if free < MIN_FREE_GB:
        raise SystemExit(
            f"REFUSED: only {free:.1f} GB free, need >= {MIN_FREE_GB} GB. "
            f"Nothing written."
        )


def harvest_tile(south, west, north, east, depth, use_cache, stats) -> list:
    """Query one tile, subdividing into quarters if Overpass cannot serve it.

    The cache file IS the resume mechanism: a killed run re-reads every tile it
    already fetched and only queries the remainder.
    """
    path = cache_path(south, west, north, east)
    if use_cache and os.path.exists(path):
        with open(path, "r", encoding="utf-8") as handle:
            elements = json.load(handle)
        stats["cached"] += 1
        return elements

    try:
        elements = query_tile(south, west, north, east)
    except cam.OverpassFailure as failure:
        if depth >= cam.MAX_DEPTH:
            stats["failed"] += 1
            stats["failed_tiles"].append(
                {"bbox": [south, west, north, east], "error": str(failure)}
            )
            cam.log(f"  FAILED  [{south:.2f},{west:.2f},{north:.2f},{east:.2f}] {failure}")
            return []
        cam.log(f"  split   [{south:.2f},{west:.2f},{north:.2f},{east:.2f}] ({failure})")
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
    cam.log(f"  ok      [{south:.2f},{west:.2f},{north:.2f},{east:.2f}] {len(elements)} elements")
    if stats["queried"] % 25 == 0:
        check_disk()
    time.sleep(cam.SLEEP_BETWEEN)
    return elements


# --------------------------------------------------------------- dedupe
#
# Charlie's rule: the same place mapped BOTH as a point and as a building is
# one place when it is within 100 m, same group and same name. The building
# centroid wins, because a building's centre is where the place actually is
# while the node may sit on an entrance or a label anchor.
DEDUPE_METRES = 100.0


def _norm_name(name: str | None) -> str:
    if not name:
        return ""
    return "".join(ch for ch in name.lower() if ch.isalnum())


def _metres_apart(a_lat, a_lon, b_lat, b_lon) -> float:
    mean_lat = math.radians((a_lat + b_lat) / 2.0)
    dx = (b_lon - a_lon) * 111_320.0 * math.cos(mean_lat)
    dy = (b_lat - a_lat) * 110_540.0
    return math.hypot(dx, dy)


def dedupe(places: list, stats: dict) -> list:
    """Drop point-vs-building duplicates. Keeps the building centroid."""
    # Bucket by (group, normalised name) first so this is not O(n^2) overall.
    # An unnamed place has no name to match on, so it is never deduped -- two
    # unnamed drinking fountains 40 m apart are two fountains.
    buckets: dict = {}
    singles = []
    for place in places:
        key = (place["g"], _norm_name(place.get("n")))
        if not key[1]:
            singles.append(place)
            continue
        buckets.setdefault(key, []).append(place)

    kept = list(singles)
    for group_places in buckets.values():
        # Prefer centroids (from ways/relations) over bare nodes.
        group_places.sort(key=lambda p: 0 if p.pop("_area", False) else 1)
        chosen: list = []
        for place in group_places:
            duplicate = False
            for already in chosen:
                if _metres_apart(place["lat"], place["lon"],
                                 already["lat"], already["lon"]) <= DEDUPE_METRES:
                    duplicate = True
                    break
            if duplicate:
                stats["deduped"] += 1
            else:
                chosen.append(place)
        kept.extend(chosen)
    return kept


# ----------------------------------------------------------------- main
def to_place(element: dict) -> tuple | None:
    tags = element.get("tags") or {}
    if not tags:
        return None
    group = classify(tags)
    if group is None:
        return None
    reason = is_excluded(tags)
    if reason:
        return None, reason

    if element.get("type") == "node":
        lat, lon, from_area = element.get("lat"), element.get("lon"), False
    else:
        centre = element.get("center") or {}
        lat, lon, from_area = centre.get("lat"), centre.get("lon"), True
    if lat is None or lon is None:
        return None

    place = {
        "g": group,
        "lat": round(float(lat), 5),
        "lon": round(float(lon), 5),
        "_area": from_area,
    }
    name = place_name(tags)
    if name:
        place["n"] = name
    er = emergency_mark(group, tags)
    if er is True:
        place["er"] = 1
    return place, None


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--region", action="append", choices=sorted(cam.REGIONS),
                        help="Harvest one region (repeatable).")
    parser.add_argument("--bbox", action="append", metavar="S,W,N,E",
                        help="Harvest one bounding box (repeatable). A cheap "
                             "probe to prove a change before a national run. "
                             "NOT for per-state counts: a box is not a "
                             "jurisdiction.")
    parser.add_argument("--area", action="append", metavar="ISO",
                        help="Harvest one jurisdiction by boundary, e.g. "
                             "US-DC or US-IN (repeatable). This is what the "
                             "verification counts must use.")
    parser.add_argument("--all-states", action="store_true",
                        help="Harvest all 50 states + DC by boundary. "
                             "Resumable per state: a killed or failed run "
                             "re-reads the states already cached and queries "
                             "only the gap.")
    parser.add_argument("--skip", action="append", metavar="ISO",
                        help="Skip a jurisdiction (repeatable).")
    parser.add_argument("--limit", type=int, default=None, metavar="N",
                        help="Stop after N NEW states. Cached states do not "
                             "count towards it, so repeated runs march "
                             "forward instead of re-counting work already "
                             "done. Lets the harvest be driven in "
                             "foreground batches that fit inside a command "
                             "time limit.")
    parser.add_argument("--only", action="append", metavar="ISO",
                        help="Harvest only these jurisdictions (repeatable). "
                             "Used to take a big state on its own.")
    parser.add_argument("--step", type=float, default=None,
                        help="Tile size in degrees for --bbox (default 1.0).")
    parser.add_argument("--no-cache", action="store_true",
                        help="Ignore the tile cache and re-query everything.")
    parser.add_argument("--out", default=OUT_PATH)
    args = parser.parse_args()

    check_disk()
    cam.log(f"disk: {free_gb():.1f} GB free (floor {MIN_FREE_GB} GB)")

    # Whole-country path: every jurisdiction in turn, resumable per state.
    if args.all_states:
        cam.probe_endpoints()
        os.makedirs(CACHE_DIR, exist_ok=True)
        stats = {"queried": 0, "cached": 0, "failed": 0, "failed_tiles": [],
                 "deduped": 0, "excluded": {}}
        per_state: dict = {}
        raw: list = []
        todo = [s for s in STATES if s not in (args.skip or [])]
        if args.only:
            todo = [s for s in todo if s in args.only]
        fetched_new = 0
        for index, iso in enumerate(todo, 1):
            path = area_cache_path(iso)
            if os.path.exists(path) and not args.no_cache:
                with open(path, "r", encoding="utf-8") as handle:
                    kept = json.load(handle)
                stats["cached"] += 1
                cam.log(f"[{index}/{len(todo)}] {iso} cached {len(kept)}")
            else:
                # --limit counts only states actually fetched, so a batch of
                # 4 means 4 NEW states however many are already cached.
                if args.limit is not None and fetched_new >= args.limit:
                    cam.log(f"limit {args.limit} new states reached; stopping "
                            f"before {iso}. Re-run to continue.")
                    break
                check_disk()
                try:
                    elements = query_area(iso)
                except cam.OverpassFailure as failure:
                    # Charlie's requirement 2: a cut-short answer must never be
                    # saved as a full one. post_strict already turned any
                    # remark into a failure, so landing here can mean the state
                    # was partial. Retry it split one group at a time, which is
                    # a fraction of the result set per query.
                    cam.log(f"[{index}/{len(todo)}] {iso} first try failed ({failure}); splitting")
                    try:
                        elements = query_area_split(iso)
                    except cam.OverpassFailure as split_failure:
                        # Still bad: leave it OUT of the cache entirely so a
                        # re-run picks up precisely this hole.
                        stats["failed"] += 1
                        stats["failed_tiles"].append(
                            {"area": iso, "error": str(split_failure)})
                        cam.log(f"[{index}/{len(todo)}] {iso} FAILED after split: {split_failure}")
                        continue
                kept = []
                for element in elements:
                    converted = to_place(element)
                    if converted is None:
                        continue
                    place, reason = converted
                    if reason:
                        stats["excluded"][reason] = stats["excluded"].get(reason, 0) + 1
                        continue
                    if place:
                        kept.append(place)
                # Atomic: temp file then rename, so a kill mid-write cannot
                # leave a truncated state that resume would read as complete.
                write_state_atomic(path, kept)
                stats["queried"] += 1
                fetched_new += 1
                cam.log(f"[{index}/{len(todo)}] {iso} {len(elements)} elements -> {len(kept)} kept")
                time.sleep(cam.SLEEP_BETWEEN)
            per_state[iso] = {}
            for place in kept:
                per_state[iso][place["g"]] = per_state[iso].get(place["g"], 0) + 1
            raw.extend(kept)

        done = [s for s in STATES if os.path.exists(area_cache_path(s))]
        cam.log(f"states cached: {len(done)}/51")
        if len(done) < 51:
            missing = [s for s in STATES if s not in done]
            cam.log(f"INCOMPLETE — missing {' '.join(missing)}; re-run to continue")
            return 1

        # Assemble the national file from EVERY cached state, never from just
        # the states this run happened to fetch.
        #
        # This is a bug fix, and the bug is worth stating because it is the
        # same class the strict-remark guard exists for. With --only US-NY the
        # loop filtered `todo`, so `raw` held one state, while the gate above
        # only counted cache FILES and passed -- and the run wrote a 13,100
        # place "national" file against 254,720 places sitting in the caches.
        # A partial output that looks complete is exactly what must never
        # happen, so the output is now derived from the caches on disk and is
        # independent of which states any single run touched.
        raw = []
        per_state = {}
        empty_states = []
        for iso in STATES:
            with open(area_cache_path(iso), "r", encoding="utf-8") as handle:
                kept = json.load(handle)
            if not kept:
                empty_states.append(iso)
            per_state[iso] = {}
            for place in kept:
                per_state[iso][place["g"]] = per_state[iso].get(place["g"], 0) + 1
            raw.extend(kept)
        if empty_states:
            cam.log(f"EMPTY STATES: {' '.join(empty_states)} — refusing to write")
            return 1
        cam.log(f"raw across {len(per_state)} jurisdictions: {len(raw):,}")
        places = dedupe(raw, stats)
        for place in places:
            place.pop("_area", None)
        places.sort(key=lambda p: (p["g"], p["lat"], p["lon"]))
        counts: dict = {}
        for place in places:
            counts[place["g"]] = counts.get(place["g"], 0) + 1
        header = {
            "tables": {"groups": GROUP_ORDER},
            "date": time.strftime("%Y-%m-%d", time.gmtime()),
            "counts": counts,
            "per_state": per_state,
            "source": "OpenStreetMap contributors, ODbL 1.0 "
                      "(openstreetmap.org/copyright), via the Overpass API",
        }
        os.makedirs(os.path.dirname(args.out), exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as handle:
            json.dump([header] + places, handle, separators=(",", ":"))
        cam.log(f"wrote {args.out}: {len(places):,} places")
        for group in GROUP_ORDER:
            cam.log(f"  {group:<16} {counts.get(group, 0):,}")
        cam.log(f"deduped: {stats['deduped']:,}")
        for reason, number in sorted(stats["excluded"].items()):
            cam.log(f"excluded {reason}: {number:,}")
        if stats["failed"]:
            cam.log(f"FAILED: {[f['area'] for f in stats['failed_tiles']]} — rerun to resume")
        return 1 if stats["failed"] else 0

    # Boundary-scoped path: one query per jurisdiction, no tiling.
    if args.area:
        cam.probe_endpoints()
        stats = {"queried": 0, "cached": 0, "failed": 0, "failed_tiles": [],
                 "deduped": 0, "excluded": {}}
        raw: list = []
        for iso in args.area:
            cam.log(f"area {iso}")
            elements = query_area(iso)
            cam.log(f"  {len(elements)} elements")
            for element in elements:
                converted = to_place(element)
                if converted is None:
                    continue
                place, reason = converted
                if reason:
                    stats["excluded"][reason] = stats["excluded"].get(reason, 0) + 1
                    continue
                if place:
                    raw.append(place)
        places = dedupe(raw, stats)
        for place in places:
            place.pop("_area", None)
        counts: dict = {}
        for place in places:
            counts[place["g"]] = counts.get(place["g"], 0) + 1
        cam.log(f"total {len(places):,}")
        for group in GROUP_ORDER:
            cam.log(f"  {group:<16} {counts.get(group, 0):,}")
        er = sum(1 for p in places if p.get("er") == 1)
        hosp = counts.get("hospital", 0)
        cam.log(f"  hospitals with ER tagged: {er} of {hosp} "
                f"({hosp - er} read 'emergency room not listed')")
        cam.log(f"deduped: {stats['deduped']:,}")
        for reason, number in sorted(stats["excluded"].items()):
            cam.log(f"excluded {reason}: {number:,}")
        if args.out and args.out != OUT_PATH:
            with open(args.out, "w", encoding="utf-8") as handle:
                json.dump(places, handle, separators=(",", ":"))
            cam.log(f"wrote {args.out}")
        return 0

    # Build the tile list from either explicit boxes or the named regions.
    work: list = []
    if args.bbox:
        step = args.step or 1.0
        for raw_box in args.bbox:
            south, west, north, east = (float(v) for v in raw_box.split(","))
            work.append((raw_box, cam.tiles_for((south, west, north, east, step))))
    else:
        regions = args.region or list(cam.REGION_ORDER)
        # The brief is the 50 states + DC, so the territories are not harvested
        # by default; they stay reachable with --region if that ever changes.
        regions = [r for r in regions
                   if r in ("conus", "alaska", "aleutians", "hawaii")]
        for region in regions:
            work.append((region, cam.tiles_for(cam.REGIONS[region])))

    cam.probe_endpoints()

    stats = {"queried": 0, "cached": 0, "failed": 0, "failed_tiles": [],
             "deduped": 0, "excluded": {}}
    raw: list = []
    for label, tiles in work:
        cam.log(f"{label}: {len(tiles)} tiles")
        for south, west, north, east in tiles:
            for element in harvest_tile(south, west, north, east, 0,
                                        not args.no_cache, stats):
                converted = to_place(element)
                if converted is None:
                    continue
                place, reason = converted
                if reason:
                    stats["excluded"][reason] = stats["excluded"].get(reason, 0) + 1
                    continue
                if place:
                    raw.append(place)

    cam.log(f"raw kept: {len(raw):,}")
    places = dedupe(raw, stats)
    for place in places:
        place.pop("_area", None)
    places.sort(key=lambda p: (p["g"], p["lat"], p["lon"]))

    counts: dict = {}
    for place in places:
        counts[place["g"]] = counts.get(place["g"], 0) + 1

    header = {
        "tables": {"groups": GROUP_ORDER},
        "date": time.strftime("%Y-%m-%d", time.gmtime()),
        "counts": counts,
        "source": "OpenStreetMap contributors, ODbL 1.0 "
                  "(openstreetmap.org/copyright), via the Overpass API",
    }
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump([header] + places, handle, separators=(",", ":"))

    cam.log(f"wrote {args.out}: {len(places):,} places")
    for group in GROUP_ORDER:
        cam.log(f"  {group:<16} {counts.get(group, 0):,}")
    cam.log(f"deduped: {stats['deduped']:,}")
    for reason, number in sorted(stats["excluded"].items()):
        cam.log(f"excluded {reason}: {number:,}")
    if stats["failed"]:
        cam.log(f"FAILED TILES: {stats['failed']} — rerun to resume")
    return 1 if stats["failed"] else 0


if __name__ == "__main__":
    raise SystemExit(main())
