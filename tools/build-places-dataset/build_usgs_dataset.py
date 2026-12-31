#!/usr/bin/env python3
"""Fetch hospitals, fire/EMS stations and police stations from USGS.

Source: USGS National Structures Dataset, served from The National Map's
`structures` MapServer. Licence read from the publisher and recorded in this
tool's README: **U.S. Public Domain**, credit `Credit: U.S. Geological Survey`.

Writes `data/places-usgs.json` as its own file, beside the OpenStreetMap one.
Nothing is merged here.

Three layers, and only three:

    14  Hospitals/Medical Centers
    16  Fire Stations/EMS Stations
    18  Police Stations

**Layer 15 (Ambulance Services) and layer 19 (Prisons/Correctional
Facilities) are never queried.** Prisons are excluded by the brief, and an
ambulance depot is not somewhere a person goes for help. Layer 16 covers EMS
*stations*, which is what was asked for. The service also exposes a duplicate
set at 49/51/53 under a second group; both return identical fields and counts,
so one set is used and the other ignored.

COMPLETENESS IS ENFORCED, NOT ASSUMED. Each layer is asked for its own record
count first (`returnCountOnly`), then paged through. If the number received
does not equal the number promised, the file is NOT written. A short answer
that looks complete is the failure mode this whole pipeline keeps guarding
against.

Python 3.9+, standard library only.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, HERE)

from clean_places import clean  # noqa: E402  (same rules, not re-implemented)

OUT_PATH = os.path.join(REPO_ROOT, "data", "places-usgs.json")
CACHE_DIR = os.path.join(HERE, ".cache-usgs")

BASE = ("https://carto.nationalmap.gov/arcgis/rest/services/"
        "structures/MapServer")

#: group -> layer id. Ambulance (15) and prisons (19) are deliberately absent.
LAYERS = {
    "hospital": 14,
    "fire_station": 16,
    "police": 18,
}

#: The 50 states + DC. USGS covers the territories too, and the brief's scope
#: is the 50 states + DC, so anything else is dropped to match the
#: OpenStreetMap list, which was harvested per-jurisdiction and never
#: included them. Measured on the first full fetch: 242 records outside this
#: set -- PR 183, GU 25, VI 23, MP 8, AS 3.
STATES_50_DC = frozenset("""
AL AK AZ AR CA CO CT DE DC FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO
MT NE NV NH NJ NM NY NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY
""".split())

PAGE = 2000          # the service's own maxRecordCount
SLEEP_BETWEEN = 1.0
HTTP_TIMEOUT = 180
MIN_FREE_GB = 20
USER_AGENT = ("katydid-dataset-builder/1.0 "
              "(+https://github.com/Enkryptedx/katydid)")

#: Only what the brief allows to be kept: group, position, name, ER mark.
#: STATE is fetched purely to produce the per-state verification counts and is
#: dropped before anything is written.
OUT_FIELDS = "NAME,STATE"


def log(message: str) -> None:
    print(message, flush=True)


def free_gb() -> float:
    return shutil.disk_usage(REPO_ROOT).free / (1024 ** 3)


def check_disk() -> None:
    free = free_gb()
    if free < MIN_FREE_GB:
        raise SystemExit(f"REFUSED: {free:.1f} GB free, need >= {MIN_FREE_GB}")


class UsgsFailure(Exception):
    pass


def _get(url: str) -> dict:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    context = ssl.create_default_context()
    try:
        with urllib.request.urlopen(request, timeout=HTTP_TIMEOUT,
                                    context=context) as response:
            raw = response.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as error:
        wait = error.headers.get("Retry-After") if error.headers else None
        if wait:
            try:
                time.sleep(min(float(wait), 300.0))
            except ValueError:
                time.sleep(30.0)
        raise UsgsFailure(f"HTTP {error.code}") from error
    except Exception as error:
        raise UsgsFailure(type(error).__name__) from error

    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise UsgsFailure("undecodable JSON") from error

    # ArcGIS reports failure INSIDE a 200 body, which is the same trap as an
    # Overpass remark: read as data it looks like an empty page.
    if isinstance(parsed, dict) and "error" in parsed:
        detail = parsed["error"]
        raise UsgsFailure(f"service error {detail.get('code')}: "
                          f"{str(detail.get('message'))[:80]}")
    return parsed


def promised_count(layer: int) -> int:
    url = (f"{BASE}/{layer}/query?where=1%3D1&returnCountOnly=true&f=json")
    data = _get(url)
    if "count" not in data:
        raise UsgsFailure(f"layer {layer}: no count in response")
    return int(data["count"])


def fetch_page(layer: int, offset: int) -> list:
    params = urllib.parse.urlencode({
        "where": "1=1",
        "outFields": OUT_FIELDS,
        "returnGeometry": "true",
        "outSR": "4326",
        "orderByFields": "OBJECTID",   # stable paging; without it pages repeat
        "resultOffset": offset,
        "resultRecordCount": PAGE,
        "f": "json",
    })
    data = _get(f"{BASE}/{layer}/query?{params}")
    return data.get("features") or []


def _attr(attrs: dict, key: str):
    """Read an attribute whatever case the service used for the key.

    This exists because of a real and nearly-shipped failure. The query asks
    for `outFields=NAME,STATE`, but the service answers with the keys
    LOWERCASED -- `name`, `state`. Reading `attrs["NAME"]` therefore returned
    None for every single record, and the first run wrote 76,753 places with
    no names at all.

    What makes that dangerous rather than merely wrong: the promised-vs-
    received gate PASSED, because the record counts were exactly right. Only
    the content was gutted. Every name-based cleanup rule silently matched
    nothing, the specialty mark came out 0 against OpenStreetMap's 605, and
    the per-state counts came out 0. A count check cannot see an empty field,
    so the field read is checked separately below.
    """
    if key in attrs:
        return attrs[key]
    lowered = key.lower()
    if lowered in attrs:
        return attrs[lowered]
    for existing, value in attrs.items():
        if existing.lower() == lowered:
            return value
    return None


def to_place(group: str, feature: dict) -> dict | None:
    attrs = feature.get("attributes") or {}
    geom = feature.get("geometry") or {}
    lat, lon = geom.get("y"), geom.get("x")
    if lat is None or lon is None:
        return None
    place = {
        "g": group,
        "lat": round(float(lat), 5),
        "lon": round(float(lon), 5),
    }
    name = _attr(attrs, "NAME")
    if name:
        place["n"] = " ".join(str(name).split())[:80]
    state = _attr(attrs, "STATE")
    if state:
        place["_st"] = str(state).strip().upper()
    # NOTE: no ER mark is set here. USGS exposes no emergency-room field --
    # FTYPE/FCODE carry a single value (800/80012), ADMINTYPE is null
    # throughout and POINTLOCATIONTYPE is always 1 -- so an ER mark from this
    # source would be invented. The brief says the ER mark comes only from
    # OpenStreetMap, and this source could not supply one anyway.
    return place


def harvest_group(group: str, layer: int, use_cache: bool) -> tuple:
    """Return (places, promised, received). Raises if the service misbehaves."""
    cache = os.path.join(CACHE_DIR, f"{group}.json")
    if use_cache and os.path.exists(cache):
        with open(cache, "r", encoding="utf-8") as handle:
            blob = json.load(handle)
        log(f"  {group}: cached {len(blob['places']):,} "
            f"(promised {blob['promised']:,})")
        return blob["places"], blob["promised"], blob["received"]

    promised = promised_count(layer)
    log(f"  {group}: layer {layer} promises {promised:,}")
    places: list = []
    received = 0
    offset = 0
    while offset < promised:
        features = fetch_page(layer, offset)
        if not features:
            # An empty page before the promised total means the service
            # stopped early. Refuse rather than cache a short answer.
            raise UsgsFailure(
                f"{group}: empty page at offset {offset} of {promised}")
        received += len(features)
        for feature in features:
            place = to_place(group, feature)
            if place:
                places.append(place)
        # A count check cannot detect an empty FIELD, which is exactly how the
        # nameless first run passed. Assert on the first page that names and
        # states actually arrived, and fail loudly here rather than writing a
        # gutted file that looks complete.
        if offset == 0:
            named = sum(1 for p in places if p.get("n"))
            stated = sum(1 for p in places if p.get("_st"))
            if named == 0 or stated == 0:
                raise UsgsFailure(
                    f"{group}: first page returned {named} names and "
                    f"{stated} states out of {len(places)} - the attribute "
                    f"keys are probably cased differently again")
        offset += len(features)
        log(f"    {group}: {received:,}/{promised:,}")
        check_disk()
        time.sleep(SLEEP_BETWEEN)

    os.makedirs(CACHE_DIR, exist_ok=True)
    tmp = cache + ".tmp"
    with open(tmp, "w", encoding="utf-8") as handle:
        json.dump({"promised": promised, "received": received,
                   "places": places}, handle, separators=(",", ":"))
        handle.flush()
        os.fsync(handle.fileno())
    os.replace(tmp, cache)
    return places, promised, received


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--group", action="append", choices=sorted(LAYERS),
                        help="Fetch one group (repeatable).")
    parser.add_argument("--no-cache", action="store_true")
    parser.add_argument("--out", default=OUT_PATH)
    args = parser.parse_args()

    check_disk()
    log(f"disk: {free_gb():.1f} GB free")

    groups = args.group or list(LAYERS)
    raw: list = []
    ledger: dict = {}
    for group in groups:
        places, promised, received = harvest_group(
            group, LAYERS[group], not args.no_cache)
        ledger[group] = {"promised": promised, "received": received}
        raw.extend(places)

    # Scope to the 50 states + DC. Done AFTER the promised-vs-received check,
    # deliberately: the gate is about whether the service gave us everything
    # it said it had, so narrowing the scope first would make that check
    # compare against a number nobody promised.
    outside = [p for p in raw if p.get("_st") not in STATES_50_DC]
    if outside:
        from collections import Counter as _Counter
        tally_out = _Counter(p.get("_st") or "(none)" for p in outside)
        log(f"\noutside the 50 states + DC: {len(outside):,} removed")
        for state, count in tally_out.most_common():
            log(f"  {state:<8} {count:,}")
        raw = [p for p in raw if p.get("_st") in STATES_50_DC]

    # Completeness gate, per group. Refuse to write on ANY shortfall.
    log("\npromised vs received:")
    complete = True
    for group in sorted(ledger):
        row = ledger[group]
        mark = "ok" if row["promised"] == row["received"] else "MISMATCH"
        if mark != "ok":
            complete = False
        log(f"  {group:<14} promised {row['promised']:>7,}  "
            f"received {row['received']:>7,}  {mark}")
    if len(ledger) < len(LAYERS):
        log(f"  only {len(ledger)} of {len(LAYERS)} groups fetched")
        complete = False
    if not complete:
        log("\nREFUSING to write: a group is short or missing.")
        return 1

    # Per-state counts come from the STATE attribute before it is dropped.
    dc = [p for p in raw if p.get("_st") == "DC"]
    indiana = [p for p in raw if p.get("_st") == "IN"]

    def tally(rows):
        out: dict = {}
        for place in rows:
            out[place["g"]] = out.get(place["g"], 0) + 1
        return out

    before = tally(raw)
    dc_before, in_before = tally(dc), tally(indiana)

    kept, removed, marked, dupes = clean([dict(p) for p in raw])
    dc_kept, _r, _m, _d = clean([dict(p) for p in dc])
    in_kept, _r2, _m2, _d2 = clean([dict(p) for p in indiana])

    for place in kept:
        place.pop("_st", None)

    after = tally(kept)
    log(f"\ncleanup: {len(raw):,} -> {len(kept):,}")
    for rule in sorted(removed):
        log(f"  removed {rule}: {len(removed[rule]):,}")
    log(f"  removed exact duplicates: {dupes:,}")
    log(f"  marked specialty: {len(marked):,}")

    header = {
        "tables": {"groups": sorted(LAYERS)},
        "date": time.strftime("%Y-%m-%d", time.gmtime()),
        "counts": after,
        "promised_vs_received": ledger,
        "source": "USGS National Structures Dataset, The National Map. "
                  "U.S. Public Domain. Credit: U.S. Geological Survey",
        "excluded_layers": {
            "15": "Ambulance Services (not a place a person goes for help)",
            "19": "Prisons/Correctional Facilities (excluded by brief)",
        },
        "cleaned": True,
    }
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    tmp = args.out + ".tmp"
    with open(tmp, "w", encoding="utf-8") as handle:
        json.dump([header] + kept, handle, separators=(",", ":"))
        handle.flush()
        os.fsync(handle.fileno())
    os.replace(tmp, args.out)

    log(f"\nwrote {args.out}: {len(kept):,} places")
    log("\ncountry, before -> after cleanup:")
    for group in sorted(LAYERS):
        log(f"  {group:<14} {before.get(group, 0):>7,} -> {after.get(group, 0):>7,}")
    log(f"DC    : {len(dc):,} -> {len(dc_kept):,}   {tally(dc_kept)}")
    log(f"Indiana: {len(indiana):,} -> {len(in_kept):,}   {tally(in_kept)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
