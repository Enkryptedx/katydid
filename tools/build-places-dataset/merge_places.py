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
#: Rule 3, across two sources: one building, whatever the signs say.
RADIUS_SAME_BUILDING = 30.0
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


#: Words that say what KIND of place it is, not WHICH place it is. Matching on
#: these joined unrelated businesses: "CVS Pharmacy" matched other drugstores
#: because both names contain "pharmacy".
STOPWORDS = frozenset("""
pharmacy pharmacies drug drugs drugstore store stores market markets
food foods grocery groceries supermarket medical center centre
hospital health healthcare gas station stations mart shop shoppe
fuel service travel plaza express company co inc llc the and
""".split())


def tokens(text) -> set:
    """Distinctive words only. A shared stopword is not evidence."""
    raw = {t for t in re.split(r"[^a-z0-9]+", str(text or "").lower())
           if len(t) > 2}
    return raw - STOPWORDS


#: Brand spellings that mean the same chain. Compared after norm(), so case
#: and punctuation are already gone.
BRAND_ALIASES = {
    "caseysgeneralstore": "caseys",
    "caseysgeneral": "caseys",
    "circlek": "circlek",
    "exxonmobil": "exxon",
    "phillips66": "phillips66",
    "conocophillips": "conoco",
    "kwikstar": "kwiktrip",
    "samsclub": "samsclub",
    "pilottravelcenter": "pilot",
    "flyingjtravelcenter": "flyingj",
    "loves": "loves",
    "lovestravelstop": "loves",
    "murphyexpress": "murphyusa",
    "walmartsupercenter": "walmart",
    "walmartneighborhoodmarket": "walmart",
}


def canon_brand(value) -> str:
    """Fold a brand to a comparable key. "BP"/"bp" and "Casey's"/"Casey's
    General Store" are the same chain and must compare equal."""
    key = norm(value)
    if not key:
        return ""
    if key in BRAND_ALIASES:
        return BRAND_ALIASES[key]
    for alias, target in BRAND_ALIASES.items():
        if key.startswith(alias) or alias.startswith(key):
            return target
    return key


def identity(place) -> str:
    """What this record calls itself: brand if present, else name."""
    return place.get("b") or place.get("n") or ""


def names_match(a, b) -> bool:
    """Does the brand or name CLEARLY match?

    Deliberately not fuzzy. Either the brands agree, or one identity contains
    the other, or they share a distinctive word. A looser test merges an
    Exxon into a Shell because both names end in "gas station".
    """
    a_brand, b_brand = canon_brand(a.get("b")), canon_brand(b.get("b"))
    if a_brand and b_brand:
        if a_brand == b_brand or a_brand in b_brand or b_brand in a_brand:
            return True
    # One side often has only a brand (All The Places) and the other only a
    # name (OpenStreetMap), so compare across the two fields as well.
    for brand, other in ((a_brand, b), (b_brand, a)):
        if not brand:
            continue
        other_name = canon_brand(other.get("n")) or norm(other.get("n"))
        if other_name and (brand == other_name or brand in other_name
                           or other_name in brand):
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


#: Rule 6. Good Neighbor Pharmacy is a BANNER over independent drugstores that
#: keep their own names, so its rows pair with a local chemist, never with a
#: national chain. "Target Pharmacy" and "Schnucks Pharmacy" are CVS-operated
#: counters, so those may join CVS.
BIG_CHAINS = ("cvs", "walgreens", "walgreen", "duanereade", "riteaid",
              "kroger", "safeway", "albertsons", "costco", "samsclub",
              "walmart", "publix", "meijer", "heb", "hyvee", "wegmans",
              "giantEagle", "aldi", "lidl", "target", "schnucks")
CVS_COUNTERS = ("targetpharmacy", "schnuckspharmacy")


def is_good_neighbor(place) -> bool:
    return "goodneighbor" in canon_brand(place.get("b")) or \
        "goodneighbor" in norm(place.get("n"))


def is_big_chain(place) -> bool:
    key = canon_brand(place.get("b")) or norm(place.get("n"))
    if not key:
        return False
    if any(c in key for c in CVS_COUNTERS):
        return True
    return any(key.startswith(c.lower()) or c.lower() in key
               for c in (x.lower() for x in BIG_CHAINS))


def both_say_police_and_sheriff(a, b) -> bool:
    """Rule 3's exception: a police department and a sheriff's office sharing
    one building stay as two places, but ONLY when both names clearly say so.
    One ambiguous name is not enough to split a single building in two."""
    a_n, b_n = norm(a.get("n")), norm(b.get("n"))
    if not a_n or not b_n:
        return False
    a_pol, a_sher = "police" in a_n, "sheriff" in a_n
    b_pol, b_sher = "police" in b_n, "sheriff" in b_n
    return (a_pol and b_sher and not a_sher and not b_pol) or \
           (a_sher and b_pol and not a_pol and not b_sher)


def pair_matches(a, b, group: str, distance: float) -> bool:
    """Is this pair the same place, at this distance?

    Distance is an argument rather than a separate radius lookup because rule
    2 for gas is a set of ALTERNATIVES -- 30 m with any brand, 150 m with the
    same brand, 75 m when one side is unnamed -- and a single radius cannot
    express that.
    """
    unnamed = not identity(a) or not identity(b)

    if group == "fuel":
        if distance <= RADIUS_FUEL:
            return True                      # one forecourt, any brand
        if distance <= RADIUS_NO_NAME and unnamed:
            return True                      # nothing to compare on
        if distance <= RADIUS and names_match(a, b):
            return True                      # same brand, a little further
        return False

    if group in ("fire_station", "police"):
        if distance <= RADIUS_SAME_BUILDING:
            # One building. Names and station numbers may disagree between
            # sources; that does not make it two buildings. The one exception
            # is a police department and a sheriff's office sharing a roof.
            return not both_say_police_and_sheriff(a, b)
        if distance <= RADIUS_STATION:
            return not different_station(a, b)
        return False

    if group == "pharmacy":
        # Rule 6.
        if is_good_neighbor(a) or is_good_neighbor(b):
            other = b if is_good_neighbor(a) else a
            if is_big_chain(other):
                return False                 # never a national chain
            return distance <= RADIUS_NO_NAME

    if unnamed:
        return distance <= RADIUS_NO_NAME
    if group == "hospital":
        return distance <= RADIUS_HOSPITAL and names_match(a, b)
    return distance <= RADIUS and names_match(a, b)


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
    # Rule 6 naming takes precedence: the local chemist's name leads.
    gn_name = good_neighbor_name(primary, other)
    if gn_name:
        base["n"] = gn_name
        base["_gn"] = True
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
            if not pair_matches(place, other, group, d):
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


#: Rule 4. Groups where a second pass runs. Drinking water is excluded: two
#: unnamed fountains 40 m apart in one park are two fountains, and a
#: name-blind pass would silently halve them.
SECOND_PASS_GROUPS = ("hospital", "fire_station", "police", "fuel",
                      "pharmacy", "supermarket")
RADIUS_SECOND_PASS = 50.0


def second_pass(rows: list, group: str) -> tuple:
    """Catch doubles the first match could not.

    Two kinds of leftover exist after the main pass. Doubles INSIDE one source
    -- OpenStreetMap carries the same firehouse twice -- are never considered
    by merge_group(), which skips same-source pairs. And a row can be stranded
    beside a pair that already joined, because rule 1 lets each place match
    once: "Painter Volunteer Fire Department" sitting next to an
    already-joined Painter station.

    Only joins when the names match or one side has no name. NEVER two
    different names, so a police department and a separate sheriff's office
    50 m apart stay two places.
    """
    if group not in SECOND_PASS_GROUPS:
        return rows, 0
    cell = RADIUS_SECOND_PASS / 111320.0 * 1.6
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
            if d > RADIUS_SECOND_PASS:
                continue
            a_id, b_id = identity(place), identity(other)
            if a_id and b_id:
                if not names_match(place, other):
                    continue          # two different names: keep both
            pairs.append((d, idx, jdx))
    pairs.sort()
    taken = [False] * len(rows)
    out, joins = [], 0
    for _d, idx, jdx in pairs:
        if taken[idx] or taken[jdx]:
            continue
        taken[idx] = taken[jdx] = True
        out.append(join_pair(rows[idx], rows[jdx]))
        joins += 1
    for idx, place in enumerate(rows):
        if not taken[idx]:
            out.append(place)
    return out, joins


def good_neighbor_name(primary, other) -> str | None:
    """Rule 6's naming: the DRUGSTORE's own name leads, banner in brackets.

    Good Neighbor Pharmacy is a buying banner over independent chemists that
    keep their own names, so "Times Pharmacy (Good Neighbor Pharmacy)" is what
    a person is looking for. Brand-first would print the banner on hundreds of
    unrelated shops and bury the only name anyone knows them by.
    """
    gn = primary if is_good_neighbor(primary) else (
        other if is_good_neighbor(other) else None)
    if gn is None:
        return None
    local = other if gn is primary else primary
    local_name = local.get("n")
    if not local_name or is_good_neighbor(local):
        return None
    return f"{local_name} (Good Neighbor Pharmacy)"[:90]


def brand_first_name(place) -> dict:
    """Rule 7. "Asheville" for an Ingles, "TX0326" for a Valero: if the name
    does not show the brand, put the brand first and keep the old name after
    it, so the row is findable without losing what the source said."""
    if place.pop("_gn", False):
        return place          # rule 6 already named it, local name first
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
    second_pass_joins: dict = {}
    for group, rows in by_group.items():
        cap = max(RADIUS_STATION, RADIUS_HOSPITAL) if group in (
            "fire_station", "police", "hospital") else RADIUS
        out, joins = merge_group(rows, group, cap)
        out, extra = second_pass(out, group)
        joins_by_group[group] = joins + extra
        second_pass_joins[group] = extra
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
        "joined_second_pass": second_pass_joins,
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
    print(f"second-pass joins: {sum(second_pass_joins.values()):,}")
    print(f"may be closed (c=1): {maybe_closed:,}")
    print(f"dropped, not full grocery: {dropped_rule8}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
