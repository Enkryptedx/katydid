#!/usr/bin/env python3
"""Combine the five source files into data/places-merged.json.

Reads only; the five sources are never modified.

    OSM    data/places-us.json              every group
    USGS   data/places-usgs.json            hospital, fire_station, police
    ATP    data/places-atp-pharmacy.json    pharmacy
           data/places-atp-fuel.json        fuel
           data/places-atp-supermarket.json supermarket

Every output record carries `s`, the sources it came from: "o" OpenStreetMap,
"u" USGS, "a" All The Places, concatenated when a place was joined.

The matching rules are Charlie's, and each one is pinned by a test. The one
worth restating here is the tie-breaking: a place matches ONE other place
only, and candidates are taken CLOSEST FIRST across the whole group, so a
station does not get claimed by a far neighbour merely because that pair was
considered earlier.
"""

from __future__ import annotations

import json
import math
import os
import re
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, HERE)

# Attribution uses the REAL Census outlines, not a bounding box. The DC box
# spans ~162 sq mi against the District's actual 68, and attributing by box
# counted Arlington, Alexandria, Bethesda and Silver Spring as Washington --
# it reported 542 DC fuel stations against 109 from OSM and 68 from ATP.
from state_shapes import in_state  # noqa: E402

DATA = os.path.join(REPO_ROOT, "data")
OUT = os.path.join(DATA, "places-merged.json")

OSM_FILE = "places-us.json"
USGS_FILE = "places-usgs.json"
ATP_FILES = {
    "pharmacy": "places-atp-pharmacy.json",
    "fuel": "places-atp-fuel.json",
    "supermarket": "places-atp-supermarket.json",
}

# ------------------------------------------------------------- distances
#: Rule 2, general case.
RADIUS = 150.0
#: Rule 2, hospitals are large sites; the pin can sit on a different wing.
RADIUS_HOSPITAL = 300.0
#: Rule 2, when one side has no name or brand there is nothing to compare, so
#: the position has to carry the whole decision and the bar is tighter.
RADIUS_NO_NAME = 75.0
#: Rule 3, fire and police.
RADIUS_STATION = 300.0
#: Rule 4, fuel: one forecourt, even under two different brands.
RADIUS_FUEL = 30.0
#: Rule 5, inside one ATP file.
RADIUS_INTRA_ATP = 50.0
#: Rule 9, how far to look before calling an OSM store possibly closed.
RADIUS_MAYBE_CLOSED = 300.0

#: Rule 8: not full grocery stores.
SUPERMARKET_DROP = (
    "hy-vee healthmarket rx",
    "fast & fresh hy-vee",
)


def metres(a_lat, a_lon, b_lat, b_lon) -> float:
    mean = math.radians((a_lat + b_lat) / 2.0)
    return math.hypot((b_lon - a_lon) * 111320.0 * math.cos(mean),
                      (b_lat - a_lat) * 110540.0)


def norm(text) -> str:
    return "".join(ch for ch in str(text or "").lower() if ch.isalnum())


def tokens(text) -> set:
    return {t for t in re.split(r"[^a-z0-9]+", str(text or "").lower()) if len(t) > 2}


def identity(place) -> str:
    """What this record calls itself: brand if present, else name."""
    return place.get("b") or place.get("n") or ""


def names_match(a, b) -> bool:
    """Does the brand or name CLEARLY match?

    Deliberately not fuzzy. Either the brands agree, or one identity contains
    the other, or they share a distinctive word. A looser test merges an
    Exxon into a Shell because both names end in "gas station".
    """
    a_brand, b_brand = norm(a.get("b")), norm(b.get("b"))
    if a_brand and b_brand:
        if a_brand == b_brand or a_brand in b_brand or b_brand in a_brand:
            return True
    a_id, b_id = norm(identity(a)), norm(identity(b))
    if not a_id or not b_id:
        return False
    if a_id == b_id or a_id in b_id or b_id in a_id:
        return True
    shared = tokens(identity(a)) & tokens(identity(b))
    return bool(shared)


_STATION_NO = re.compile(r"\b(?:no|number|#|station|engine|house|co|unit)?\s*#?(\d{1,4})\b", re.I)


def station_numbers(text) -> set:
    return set(_STATION_NO.findall(str(text or "")))


def different_station(a, b) -> bool:
    """Rule 3's exception: different station numbers, or clearly different
    departments. If neither is evident we are UNSURE, which means keep both
    is decided by the caller -- this only reports a positive difference."""
    a_no, b_no = station_numbers(a.get("n")), station_numbers(b.get("n"))
    if a_no and b_no and not (a_no & b_no):
        return True
    a_tok, b_tok = tokens(a.get("n")), tokens(b.get("n"))
    if a_tok and b_tok and not (a_tok & b_tok):
        # No word in common at all: two different departments sharing a block.
        return True
    return False


def may_match(a, b, group: str) -> bool:
    """Is this pair the same place? Distance is checked by the caller."""
    if group == "fuel":
        # Rule 4: one forecourt. Brands may differ -- a site rebrands and the
        # two sources disagree about which sign is up.
        return True
    if group in ("fire_station", "police"):
        # Rule 3: same place unless positively different.
        return not different_station(a, b)
    if not identity(a) or not identity(b):
        # Rule 2: "if one of them has no name or brand, 75 metres is enough".
        # There is nothing to compare, so POSITION decides alone -- and
        # radius_for() has already tightened the distance to 75 m for exactly
        # this case. names_match() returns False on a missing identity, so
        # without this branch the 75 m rule was unreachable dead code: an
        # unnamed OSM row 60 m from an Aldi never joined.
        return True
    return names_match(a, b)


def radius_for(a, b, group: str) -> float:
    if group == "fuel":
        return RADIUS_FUEL
    if group in ("fire_station", "police"):
        return RADIUS_STATION
    if not identity(a) or not identity(b):
        return RADIUS_NO_NAME
    if group == "hospital":
        return RADIUS_HOSPITAL
    return RADIUS


# ------------------------------------------------------------------ load
def load(path: str, source: str) -> tuple:
    with open(os.path.join(DATA, path), encoding="utf-8") as fh:
        blob = json.load(fh)
    header, rows = blob[0], blob[1:]
    for row in rows:
        row["s"] = source
    return header, rows


def grid_key(place, cell: float):
    return (int(place["lat"] / cell), int(place["lon"] / cell))


def neighbours(buckets, place, cell: float):
    gx, gy = grid_key(place, cell)
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            for idx in buckets.get((gx + dx, gy + dy), ()):
                yield idx


def join_pair(primary, other) -> dict:
    """Rule 6. OSM position wins; ER only from OSM; specialty from either."""
    osm = primary if "o" in primary["s"] else (
        other if "o" in other["s"] else None)
    base = dict(osm or primary)
    if osm is not None:
        base["lat"], base["lon"] = osm["lat"], osm["lon"]
    # Sources, in a stable order so the field is comparable.
    merged_src = "".join(sorted(set(primary["s"]) | set(other["s"])))
    base["s"] = merged_src
    # Name: prefer one that is not a bare code, then fill brand.
    for cand in (primary, other):
        if cand.get("n") and not base.get("n"):
            base["n"] = cand["n"]
    # Rule 4: the All The Places brand is newer, so it wins for fuel.
    atp = primary if "a" in primary["s"] else (
        other if "a" in other["s"] else None)
    for cand in ((atp, primary, other) if atp else (primary, other)):
        if cand and cand.get("b"):
            base["b"] = cand["b"]
            break
    # ER mark comes ONLY from OpenStreetMap, never invented from elsewhere.
    base.pop("er", None)
    if osm is not None and osm.get("er") == 1:
        base["er"] = 1
    # Specialty if EITHER source says so.
    if primary.get("t") == "specialty" or other.get("t") == "specialty":
        base["t"] = "specialty"
    return base


def merge_group(rows: list, group: str, radius_cap: float) -> tuple:
    """Greedy closest-first join within one group. Returns (merged, joins).

    Rule 1's "same group only" is enforced HERE, not left to the caller.
    main() does group the rows first, but a guarantee that lives only in the
    caller is not a guarantee -- a test pointed a mixed list at this function
    and it happily matched a pharmacy to a supermarket on the same spot.
    """
    rows = [r for r in rows if r["g"] == group]
    cell = radius_cap / 111320.0 * 1.6
    buckets: dict = {}
    for idx, place in enumerate(rows):
        buckets.setdefault(grid_key(place, cell), []).append(idx)

    # Collect every candidate pair once, then take them CLOSEST FIRST.
    pairs = []
    for idx, place in enumerate(rows):
        for jdx in neighbours(buckets, place, cell):
            if jdx <= idx:
                continue
            other = rows[jdx]
            if place["s"] == other["s"]:
                continue          # same source: handled by rule 5 separately
            d = metres(place["lat"], place["lon"], other["lat"], other["lon"])
            if d > radius_for(place, other, group):
                continue
            if not may_match(place, other, group):
                continue
            pairs.append((d, idx, jdx))
    pairs.sort()

    taken = [False] * len(rows)
    out, joins = [], 0
    for _d, idx, jdx in pairs:
        if taken[idx] or taken[jdx]:
            continue              # rule 1: one match each
        taken[idx] = taken[jdx] = True
        out.append(join_pair(rows[idx], rows[jdx]))
        joins += 1
    for idx, place in enumerate(rows):
        if not taken[idx]:
            out.append(place)
    return out, joins


def join_intra_atp(rows: list) -> tuple:
    """Rule 5: inside ONE All The Places file, join pairs within 50 m only
    when the brand matches, or one is the store and one is its gas brand.

    Two different gas brands across the street stay separate, which is why
    this cannot reuse the fuel rule above -- that one deliberately ignores
    brand, and applying it here would fuse a Shell into the BP opposite.
    """
    cell = RADIUS_INTRA_ATP / 111320.0 * 1.6
    buckets: dict = {}
    for idx, place in enumerate(rows):
        buckets.setdefault(grid_key(place, cell), []).append(idx)
    pairs = []
    for idx, place in enumerate(rows):
        for jdx in neighbours(buckets, place, cell):
            if jdx <= idx:
                continue
            other = rows[jdx]
            d = metres(place["lat"], place["lon"], other["lat"], other["lon"])
            if d > RADIUS_INTRA_ATP:
                continue
            if not names_match(place, other):
                continue
            pairs.append((d, idx, jdx))
    pairs.sort()
    taken = [False] * len(rows)
    out, joins = [], 0
    for _d, idx, jdx in pairs:
        if taken[idx] or taken[jdx]:
            continue
        taken[idx] = taken[jdx] = True
        keep = dict(rows[idx])
        if not keep.get("n") and rows[jdx].get("n"):
            keep["n"] = rows[jdx]["n"]
        if not keep.get("b") and rows[jdx].get("b"):
            keep["b"] = rows[jdx]["b"]
        out.append(keep)
        joins += 1
    for idx, place in enumerate(rows):
        if not taken[idx]:
            out.append(place)
    return out, joins


def brand_first_name(place) -> dict:
    """Rule 7. "Asheville" for an Ingles, "TX0326" for a Valero: if the name
    does not show the brand, put the brand first and keep the old name after
    it, so the row is findable without losing what the source said."""
    brand, name = place.get("b"), place.get("n")
    if not brand or not name:
        return place
    if norm(brand) in norm(name) or tokens(brand) & tokens(name):
        return place
    place["n"] = f"{brand} ({name})"[:90]
    return place


def main() -> int:
    osm_h, osm = load(OSM_FILE, "o")
    usgs_h, usgs = load(USGS_FILE, "u")
    atp_headers, atp = {}, {}
    for group, path in ATP_FILES.items():
        header, rows = load(path, "a")
        atp_headers[group] = header
        atp[group] = rows

    # Rule 8, before anything is matched.
    dropped_rule8 = 0
    cleaned = []
    for row in atp["supermarket"]:
        if norm(row.get("n")) in {norm(x) for x in SUPERMARKET_DROP}:
            dropped_rule8 += 1
            continue
        cleaned.append(row)
    atp["supermarket"] = cleaned

    before: dict = {}
    for rows in (osm, usgs, *atp.values()):
        for row in rows:
            before[row["g"]] = before.get(row["g"], 0) + 1

    # Rule 5 first: tidy inside each ATP file before crossing sources.
    intra_joins = 0
    for group in atp:
        atp[group], joined = join_intra_atp(atp[group])
        intra_joins += joined

    by_group: dict = {}
    for rows in (osm, usgs, *atp.values()):
        for row in rows:
            by_group.setdefault(row["g"], []).append(row)

    merged: list = []
    joins_by_group: dict = {}
    for group, rows in by_group.items():
        cap = max(RADIUS_STATION, RADIUS_HOSPITAL) if group in (
            "fire_station", "police", "hospital") else RADIUS
        out, joins = merge_group(rows, group, cap)
        joins_by_group[group] = joins
        merged.extend(out)

    # Rule 9: an OSM CVS or Walgreens with no ATP pharmacy within 300 m.
    atp_ph = [r for r in merged if r["g"] == "pharmacy" and "a" in r["s"]]
    cell = RADIUS_MAYBE_CLOSED / 111320.0 * 1.6
    buckets: dict = {}
    for idx, place in enumerate(atp_ph):
        buckets.setdefault(grid_key(place, cell), []).append(idx)
    maybe_closed = 0
    chain = re.compile(r"(\bcvs\b|walgreen)", re.I)
    for place in merged:
        if place["g"] != "pharmacy" or place["s"] != "o":
            continue
        if not chain.search(str(place.get("n") or "")):
            continue
        found = False
        for idx in neighbours(buckets, place, cell):
            other = atp_ph[idx]
            if metres(place["lat"], place["lon"],
                      other["lat"], other["lon"]) <= RADIUS_MAYBE_CLOSED:
                found = True
                break
        if not found:
            place["c"] = 1
            maybe_closed += 1

    for place in merged:
        brand_first_name(place)
    merged.sort(key=lambda p: (p["g"], p["lat"], p["lon"]))

    after: dict = {}
    dc: dict = {}
    ind: dict = {}
    for place in merged:
        g = place["g"]
        after[g] = after.get(g, 0) + 1
        if in_state(place["lat"], place["lon"], "DC"):
            dc[g] = dc.get(g, 0) + 1
        if in_state(place["lat"], place["lon"], "IN"):
            ind[g] = ind.get(g, 0) + 1

    header = {
        "tables": {"groups": sorted(after)},
        "date": time.strftime("%Y-%m-%d", time.gmtime()),
        "counts": after,
        "counts_dc": dc,
        "counts_indiana": ind,
        "joined": joins_by_group,
        "joined_within_atp": intra_joins,
        "maybe_closed": maybe_closed,
        "dropped_not_full_grocery": dropped_rule8,
        "source_dates": {
            "openstreetmap": osm_h.get("date"),
            "usgs": usgs_h.get("date"),
            "alltheplaces": {g: h.get("date") for g, h in atp_headers.items()},
            "alltheplaces_run": atp_headers["fuel"].get("run"),
            "alltheplaces_walmart_run": atp_headers["fuel"].get("walmart_run"),
        },
        "credits": [
            "© OpenStreetMap contributors, ODbL 1.0 "
            "(openstreetmap.org/copyright)",
            "USGS National Structures Dataset, U.S. Public Domain. "
            "Credit: U.S. Geological Survey",
            "All The Places (alltheplaces.xyz), CC0",
        ],
        "sources_key": {"o": "OpenStreetMap", "u": "USGS",
                        "a": "All The Places"},
    }
    tmp = OUT + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump([header] + merged, fh, separators=(",", ":"))
        fh.flush()
        os.fsync(fh.fileno())
    os.replace(tmp, OUT)

    print(f"wrote {OUT}: {len(merged):,} places")
    print(f"{'group':<16}{'before':>10}{'after':>10}{'joined':>9}"
          f"{'DC':>7}{'IN':>8}")
    for group in sorted(after):
        print(f"  {group:<14}{before.get(group,0):>10,}{after[group]:>10,}"
              f"{joins_by_group.get(group,0):>9,}{dc.get(group,0):>7,}"
              f"{ind.get(group,0):>8,}")
    print(f"joined inside ATP files: {intra_joins:,}")
    print(f"may be closed (c=1): {maybe_closed:,}")
    print(f"dropped, not full grocery: {dropped_rule8}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
