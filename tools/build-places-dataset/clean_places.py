#!/usr/bin/env python3
"""Clean the harvested places file: things that would send someone wrong.

Runs as a SEPARATE step after the harvest, against `data/places-us.json`, so
nothing ever has to be downloaded again to re-clean. Every rule reports a
count and prints examples, because a cleanup rule that is too strict is worse
than no rule -- it deletes real places silently.

Specialty hospitals are MARKED, never deleted: they get `"t": "specialty"` so
the app can keep them out of the main hospital list while still being able to
show them.

One field the brief hoped for is not available. The harvest kept only group,
position, name and the ER mark, so `healthcare:speciality` is NOT in the file
and the specialty rule is name-based only. Re-harvesting to add that tag would
mean re-downloading all 51 states, which this step exists to avoid. Recorded
rather than worked around.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from collections import Counter, defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
DEFAULT_IN = os.path.join(REPO_ROOT, "data", "places-us.json")

# ---------------------------------------------------------------- patterns

#: Mental-health hospitals. Marked specialty, not removed.
MENTAL = re.compile(
    r"\b(behaviou?ral|mental health|psychiatric|psychiatry|psychiatrist|"
    r"behavioral health|state hospital for the insane)\b", re.I)

#: Rehabilitation / recovery hospitals. Marked specialty, not removed.
REHAB = re.compile(
    r"\b(rehab|rehabilitation|recovery center|recovery centre|"
    r"detox|substance abuse|addiction)\b", re.I)

#: Animal medicine. Removed: a vet cannot treat a person.
#: Note these are few, because vets are tagged amenity=veterinary which the
#: harvest never queried. This rule is a safety net, not a bulk filter.
ANIMAL = re.compile(
    r"(veterinar|animal (hospital|clinic|care|medical|emergency)|"
    r"\bequine\b|\bpet (hospital|clinic|care)\b|banfield|\bvca\b)", re.I)

#: Custody and enforcement sites that are not a police station you can walk
#: into for help.
POLICE_DROP = re.compile(
    r"\b(jail|detention|detention center|correctional|corrections|prison|"
    r"penitentiary|impound|tow (yard|lot)|border patrol|"
    r"immigration and customs|\bice\b processing)\b", re.I)

#: Removed even when the name also names a sheriff or police department,
#: because these are a custody or support UNIT rather than somewhere a person
#: can walk in for help.
POLICE_HARD_DROP = re.compile(
    r"\b(training|academy|impound|tow (yard|lot)|"
    r"corrections bureau|corrections division|correctional bureau|"
    r"jail division|detention division|warrants division)\b", re.I)

#: Rescues a police place whose name ALSO says it is a sheriff's office or a
#: police department/station.
#:
#: Why this exists: the first pass removed anything matching jail/detention,
#: which swept up "Garza County Sheriff's Office & Jail" and "Traill County
#: Sheriff's Department/Jail". In a small county that shared building IS the
#: only law enforcement for miles, so deleting it is the wrong-place failure
#: this cleanup is supposed to prevent, pointing the other way. A name that is
#: ONLY a jail ("Harris County Jail") still goes.
POLICE_RESCUE = re.compile(
    r"(sheriff|police department|police dept|police station|"
    r"\bpolice\b.*\b(hq|headquarters|precinct|substation|post)\b|"
    r"\b(hq|headquarters|precinct|substation)\b.*\bpolice\b|"
    r"state (police|patrol)|highway patrol|marshal's office|public safety)",
    re.I)

#: Training-only sites, for both police and fire.
TRAINING = re.compile(
    r"\b(training (center|centre|facility|academy|ground|grounds|site|tower)|"
    r"fire academy|police academy|academy|burn building|burn tower|"
    r"drill (ground|grounds|tower)|training)\b", re.I)

#: Words proving a REAL operational station, used to rescue a site whose name
#: merely also mentions training -- "Fire Station 2 & Training" stays.
REAL_STATION = re.compile(
    r"\b(station|engine|ladder|truck|company|co\.|battalion|headquarters|"
    r"hq|department|dept|firehouse|fire hall|precinct|substation|post)\b", re.I)

#: Chains that have shut every store nationwide. A closed chain is the same
#: wrong-place failure as a closed branch, just 898 times over.
#:
#: Rite Aid closed all of its stores in October 2025, so every remaining
#: "Rite Aid" in OpenStreetMap is a shopfront that is not there any more.
#: OSM carried 898 of them.
#:
#: Bartell Drugs is included for the same reason: Rite Aid acquired it in 2020
#: and it went down with the parent. OSM carried 5, and NONE of them carries
#: any open/closed marker -- the source shows no evidence either way, which is
#: not evidence that one survived. Removed on that basis, and the count is
#: small enough to restore by name if any turns out to be trading.
CLOSED_CHAIN = re.compile(r"\b(rite[\s\-]*aide?s?|bartell[\s\-]*drugs?)\b", re.I)

#: Brands that may have TAKEN OVER a closed chain's site. A name carrying one
#: of these is kept even if it also still says the old chain -- "CVS (former
#: Rite Aid)" is an open CVS, and deleting it would remove a real pharmacy.
#: Zero such names exist in the current OSM extract, so this guard is
#: protecting against the next refresh rather than today's data.
SUCCESSOR_BRAND = re.compile(
    r"\b(cvs|walgreens|walgreen|duane reade|rite care|"
    r"kroger|safeway|albertsons|walmart|target|costco|publix|"
    r"health ?mart|good ?neighbor)\b", re.I)

#: Permanently shut. "formerly" is EXCLUDED on purpose: it usually introduces
#: a previous name for a station that is open today, e.g. "Sandy Spring Fire
#: Station 4 (Formerly Atlanta Station 39)". Matching "former" as a whole word
#: catches "(Former)" and "[Former!]" where a startswith test would not, while
#: the negative lookahead keeps "formerly" safe.
CLOSED = re.compile(
    r"(\bformer\b(?!ly)|\bclosed\b|\bdisused\b|\babandoned\b|\bdemolished\b|"
    r"\bno longer\b|\binactive\b|\bout of service\b|\bvacant\b|\bdefunct\b)",
    re.I)

#: Says THIS place is shut. A successor brand cannot override these.
CLOSED_DEFINITE = re.compile(
    r"(\bclosed\b|\bdisused\b|\babandoned\b|\bdemolished\b|\bno longer\b|"
    r"\binactive\b|\bout of service\b|\bvacant\b|\bdefunct\b)", re.I)

#: "former" on its own, which may describe the PREVIOUS OCCUPANT rather than
#: this place. "CVS Pharmacy (former Rite Aid)" is an open CVS.
#:
#: Split out after a spot-check caught the ordering bug: the closed rule ran
#: before the closed-chain rule, so that CVS was deleted as "former" before
#: the successor-brand guard was ever consulted. A name with no successor
#: brand -- "Former DFW Airport Fire Station 2" -- is still removed.
FORMER_WORD = re.compile(r"\bformer\b(?!ly)", re.I)


# ──────────────────────────────────────────────────────────────────────
# Is this position really inside the state it claims?
#
# WHY THIS EXISTS. About 350 rows sat outside the United States entirely, most
# of them Shell stations in PERTH, AUSTRALIA. Their `addr:state` reads "WA" --
# Western Australia -- and a set-membership test on those two letters passed
# them as Washington. A country check alone would not have caught them either,
# because many rows carry no country at all.
#
# So the position is checked AGAINST THE STATE IT CLAIMS. Perth sits at about
# -31.95, 115.86, nowhere near Washington's box, and is refused.
#
# The boxes are deliberately generous: this is a gross-error filter for
# another continent, not a boundary test. A station a mile over a state line
# is not the problem being solved, and tightening these would start throwing
# away real places.
#
# ALASKA AND HAWAII ARE NOT AFTERTHOUGHTS. Alaska needs TWO boxes because the
# Aleutians cross the 180th meridian into POSITIVE longitude; a single
# -180..-129 box silently drops Attu, Shemya and Adak. Hawaii is its own box
# far out in the Pacific. Both are pinned by tests.
_STATE_BOX = {
    "AL": (30.1, -88.6, 35.1, -84.8), "AZ": (31.2, -115.0, 37.1, -109.0),
    "AR": (32.9, -94.7, 36.6, -89.6), "CA": (32.4, -124.5, 42.1, -114.0),
    "CO": (36.9, -109.2, 41.1, -102.0), "CT": (40.9, -73.8, 42.1, -71.7),
    "DE": (38.4, -75.9, 39.9, -74.9), "DC": (38.7, -77.2, 39.0, -76.8),
    "FL": (24.4, -87.7, 31.1, -79.9), "GA": (30.3, -85.7, 35.1, -80.7),
    "ID": (41.9, -117.3, 49.1, -110.9), "IL": (36.9, -91.6, 42.6, -87.4),
    "IN": (37.7, -88.2, 41.8, -84.7), "IA": (40.3, -96.7, 43.6, -90.1),
    "KS": (36.9, -102.1, 40.1, -94.5), "KY": (36.4, -89.7, 39.2, -81.9),
    "LA": (28.8, -94.1, 33.1, -88.7), "ME": (42.9, -71.2, 47.6, -66.9),
    "MD": (37.8, -79.6, 39.8, -74.9), "MA": (41.1, -73.6, 43.0, -69.8),
    "MI": (41.6, -90.5, 48.4, -82.3), "MN": (43.4, -97.3, 49.5, -89.4),
    "MS": (30.1, -91.7, 35.1, -88.0), "MO": (35.9, -95.9, 40.7, -89.0),
    "MT": (44.3, -116.1, 49.1, -104.0), "NE": (39.9, -104.1, 43.1, -95.2),
    "NV": (34.9, -120.1, 42.1, -114.0), "NH": (42.6, -72.6, 45.4, -70.6),
    "NJ": (38.8, -75.6, 41.4, -73.8), "NM": (31.2, -109.2, 37.1, -102.9),
    "NY": (40.4, -79.9, 45.1, -71.8), "NC": (33.7, -84.4, 36.7, -75.4),
    "ND": (45.8, -104.1, 49.1, -96.5), "OH": (38.3, -84.9, 42.4, -80.4),
    "OK": (33.6, -103.1, 37.1, -94.4), "OR": (41.9, -124.7, 46.4, -116.4),
    "PA": (39.6, -80.6, 42.4, -74.6), "RI": (41.1, -71.9, 42.1, -71.0),
    "SC": (32.0, -83.4, 35.3, -78.4), "SD": (42.4, -104.1, 46.0, -96.4),
    "TN": (34.9, -90.4, 36.8, -81.6), "TX": (25.7, -106.7, 36.6, -93.4),
    "UT": (36.9, -114.1, 42.1, -109.0), "VT": (42.6, -73.5, 45.1, -71.4),
    "VA": (36.5, -83.7, 39.5, -75.1), "WA": (45.5, -124.9, 49.1, -116.8),
    "WV": (37.1, -82.7, 40.7, -77.6), "WI": (42.4, -92.9, 47.4, -86.2),
    "WY": (40.9, -111.1, 45.1, -104.0), "HI": (18.8, -160.4, 22.4, -154.7),
}
#: Alaska: mainland box plus the Aleutian tail across the 180th meridian.
_AK_BOXES = ((51.0, -180.0, 71.6, -129.0), (51.0, 172.0, 54.5, 180.0))


def in_claimed_state(lat, lon, state) -> bool:
    """True when the position plausibly sits in the state it claims."""
    if lat is None or lon is None or not state:
        return False
    state = str(state).strip().upper()
    if state == "AK":
        return any(s <= lat <= n and w <= lon <= e for s, w, n, e in _AK_BOXES)
    box = _STATE_BOX.get(state)
    if box is None:
        return False
    s, w, n, e = box
    return s <= lat <= n and w <= lon <= e


def country_is_us(value) -> bool:
    """A country value, WHEN PRESENT, must say US. Absent is not a failure:
    many rows carry no country at all, which is why the position check is the
    load-bearing one rather than this."""
    if not value:
        return True
    return str(value).strip().upper() in ("US", "USA", "UNITED STATES")


def clean(places: list, verbose: bool = True) -> tuple:
    removed: dict = defaultdict(list)
    marked: list = []
    kept: list = []

    for place in places:
        name = place.get("n") or ""
        group = place["g"]

        # 1. Animal medicine -- any group. A veterinary pharmacy will not fill
        #    a human prescription either, so it goes with the vets.
        if name and ANIMAL.search(name):
            removed["animal/vet"].append(place)
            continue

        # 2. Permanently shut, any group. A word saying THIS place is shut
        #    always wins; a bare "former" is overridden by a successor brand,
        #    because it is then describing who used to be here.
        if name and CLOSED_DEFINITE.search(name):
            removed["closed/former"].append(place)
            continue
        if name and FORMER_WORD.search(name) and not SUCCESSOR_BRAND.search(name):
            removed["closed/former"].append(place)
            continue

        # 2b. A chain that closed every store. Skipped when the name also
        #     carries a successor brand, because that site reopened as
        #     somebody else and is a real pharmacy today.
        if name and CLOSED_CHAIN.search(name) and not SUCCESSOR_BRAND.search(name):
            removed["closed chain (Rite Aid / Bartell)"].append(place)
            continue

        # 3. Police: custody and enforcement-only sites.
        #    A shared sheriff's-office-and-jail building is KEPT; a name that
        #    is only a jail, or that names a custody/support unit, is not.
        if group == "police" and name:
            if POLICE_HARD_DROP.search(name):
                removed["police: custody/support unit"].append(place)
                continue
            if POLICE_DROP.search(name) and not POLICE_RESCUE.search(name):
                removed["police: custody only"].append(place)
                continue

        # 4. Training-only, fire. A name that also proves a real operational
        #    station is kept, so "Fire Station 2 & Training" stays.
        #    (Police training is handled above by POLICE_HARD_DROP, which is
        #    unconditional: a sheriff's training academy is still not a place
        #    to walk into for help.)
        if group == "fire_station" and name and TRAINING.search(name):
            if not REAL_STATION.search(name):
                removed[f"{group}: training-only"].append(place)
                continue

        # 5. Specialty hospitals -- MARKED, not removed. An ER mark wins:
        #    Arnold Palmer Hospital for Children carries one, so it is never
        #    marked specialty however its name reads.
        if group == "hospital" and name and place.get("er") != 1:
            if MENTAL.search(name):
                place["t"] = "specialty"
                marked.append(("mental health", place))
            elif REHAB.search(name):
                place["t"] = "specialty"
                marked.append(("rehab", place))

        kept.append(place)

    # 6. Exact copies: same group AND same position. Keep the first, and
    #    prefer one that carries a name over one that does not.
    seen: dict = {}
    order: list = []
    exact_dupes = 0
    for place in kept:
        key = (place["g"], place["lat"], place["lon"])
        if key in seen:
            exact_dupes += 1
            prior = seen[key]
            # Keep the richer record: a name beats no name, an ER mark counts.
            if (not prior.get("n") and place.get("n")) or \
               (place.get("er") == 1 and prior.get("er") != 1):
                seen[key].clear()
                seen[key].update(place)
            continue
        seen[key] = place
        order.append(place)
    deduped = order

    return deduped, removed, marked, exact_dupes


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--in", dest="src", default=DEFAULT_IN)
    parser.add_argument("--out", dest="dst", default=DEFAULT_IN)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--examples", type=int, default=10)
    args = parser.parse_args()

    with open(args.src, "r", encoding="utf-8") as handle:
        data = json.load(handle)
    header, places = data[0], data[1:]
    before = len(places)
    before_groups = Counter(p["g"] for p in places)

    kept, removed, marked, exact_dupes = clean(places)

    print(f"before: {before:,} places")
    print(f"after:  {len(kept):,} places  "
          f"({before - len(kept):,} removed)\n")

    print("REMOVED, by rule:")
    for rule in sorted(removed):
        rows = removed[rule]
        print(f"\n  {rule}: {len(rows)}")
        for place in rows[:args.examples]:
            print(f"      {place['g']:<14} {(place.get('n') or '(unnamed)')[:52]}")
    print(f"\n  exact duplicates (same group + position): {exact_dupes}")

    print(f"\nMARKED specialty (kept, flagged t=specialty): {len(marked)}")
    by_kind: dict = defaultdict(list)
    for kind, place in marked:
        by_kind[kind].append(place)
    for kind in sorted(by_kind):
        rows = by_kind[kind]
        print(f"\n  {kind}: {len(rows)}")
        for place in rows[:args.examples]:
            print(f"      {(place.get('n') or '')[:58]}")

    # Guard rails the owner named explicitly.
    names = {(p.get("n") or "").lower() for p in kept}
    checks = [
        ("Arnold Palmer Hospital for Children present",
         any("arnold palmer" in n for n in names)),
        ("Arnold Palmer NOT marked specialty",
         all(p.get("t") != "specialty" for p in kept
             if "arnold palmer" in (p.get("n") or "").lower())),
        ("'Formerly' station kept",
         any("formerly" in n for n in names)),
    ]
    print("\nGUARDS:")
    ok = True
    for label, passed in checks:
        print(f"  {'PASS' if passed else 'FAIL'}  {label}")
        ok = ok and passed
    if not ok:
        print("\nREFUSING to write: a guard failed.")
        return 1

    after_groups = Counter(p["g"] for p in kept)
    print("\nby group, before -> after:")
    for group in sorted(before_groups):
        print(f"  {group:<16} {before_groups[group]:>8,} -> {after_groups[group]:>8,}")
    spec = sum(1 for p in kept if p.get("t") == "specialty")
    print(f"  hospitals flagged specialty: {spec:,}")

    if args.dry_run:
        print("\n--dry-run: nothing written")
        return 0

    header = dict(header)
    header["counts"] = dict(after_groups)
    header["cleaned"] = True
    tmp = args.dst + ".tmp"
    with open(tmp, "w", encoding="utf-8") as handle:
        json.dump([header] + kept, handle, separators=(",", ":"))
        handle.flush()
        os.fsync(handle.fileno())
    os.replace(tmp, args.dst)
    print(f"\nwrote {args.dst}: {len(kept):,} places")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
