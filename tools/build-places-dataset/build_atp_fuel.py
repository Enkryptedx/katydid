#!/usr/bin/env python3
"""Fetch US gas stations from All The Places -> data/places-atp-fuel.json.

Same pinned run and same cleanup code as the pharmacy group. CC0; data only,
no spider code vendored. ONE GROUP (fuel). Supermarkets are a separate run.

A place counts ONLY when the source marks the GAS STATION ITSELF. A store with
no fuel does not count, and neither does a site that only charges electric
cars -- `amenity=charging_station` without `amenity=fuel` is an EV charger, and
somebody looking for petrol cannot use one.
"""

from __future__ import annotations

import json
import math
import os
import re
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, HERE)

from clean_places import clean, country_is_us, in_claimed_state  # noqa: E402

CACHE = os.path.join(HERE, ".cache-atp")
OUT = os.path.join(REPO_ROOT, "data", "places-atp-fuel.json")
RUN = "2026-12-26-13-32-33"
#: Same empty-body story as the other groups; 2026-12-05 is the first
#: complete walmart_us. Recorded separately in the header.
WALMART_RUN = "2026-12-05-13-32-33"
MIRROR = "https://alltheplaces-data.openaddresses.io/runs"
BASE = f"{MIRROR}/{RUN}/output"

STATES_50_DC = frozenset("""
AL AK AZ AR CA CO CT DE DC FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO
MT NE NV NH NJ NM NY NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY
""".split())

#: spider -> (label, OSM name pattern). Dedicated fuel brands and truck stops.
BRANDS = {
    "shell": ("Shell", r"\bshell\b"),
    "exxon_mobil": ("Exxon/Mobil", r"\b(exxon|mobil)\b"),
    "chevron_us": ("Chevron", r"chevron"),
    "bp": ("BP", r"\bbp\b"),
    "sunoco_us": ("Sunoco", r"sunoco"),
    "marathon_petroleum_us": ("Marathon", r"marathon"),
    "phillips_66_conoco_76": ("Phillips 66/Conoco/76", r"(phillips.?66|conoco|\b76\b)"),
    "valero": ("Valero", r"valero"),
    "speedway_us": ("Speedway", r"speedway"),
    "circle_k": ("Circle K", r"circle.?k"),
    "seven_eleven_ca_us": ("7-Eleven", r"7.?eleven|seven.?eleven"),
    "wawa": ("Wawa", r"wawa"),
    "quiktrip_us": ("QuikTrip", r"quiktrip|\bqt\b"),
    "sheetz": ("Sheetz", r"sheetz"),
    "caseys_general_store_us": ("Casey's", r"casey"),
    "kwik_trip": ("Kwik Trip/Star", r"kwik.?(trip|star)"),
    "pilot_flying_j": ("Pilot/Flying J", r"(pilot|flying.?j)"),
    "loves_us": ("Love's", r"love.?s"),
    "travelcenters_of_america_us": ("TravelCenters", r"(travelcenters|\bta\b)"),
    "bucees_us": ("Buc-ee's", r"buc.?ee"),
    "murphy_usa_us": ("Murphy USA", r"murphy"),
    "sinclair_us": ("Sinclair", r"sinclair"),
    "cenex": ("Cenex", r"cenex"),
    "maverik": ("Maverik", r"maverik"),
    "thorntons_us": ("Thorntons", r"thornton"),
    "royal_farms": ("Royal Farms", r"royal.?farms"),
    "cumberland_farms_us": ("Cumberland Farms", r"cumberland"),
    "rutters_us": ("Rutter's", r"rutter"),
    "stewarts_shops_us": ("Stewart's", r"stewart"),
    "allsups_yesway_us": ("Allsup's/Yesway", r"(allsup|yesway)"),
    "wesco_us": ("Wesco", r"wesco"),
    "united_dairy_farmers_us": ("United Dairy Farmers", r"united.?dairy"),
    "gulf_pr_us": ("Gulf", r"\bgulf\b"),
    # grocery and warehouse stores that sell fuel
    "costco_ca_gb_us": ("Costco", r"costco"),
    "sams_club": ("Sam's Club", r"sam.?s club"),
    "bjs_wholesale": ("BJ's", r"bj.?s"),
    "kroger_us": ("Kroger", r"kroger"),
    "safeway": ("Safeway", r"safeway"),
    "meijer_us": ("Meijer", r"meijer"),
    "hy_vee_us": ("Hy-Vee", r"hy.?vee"),
    "walmart_us": ("Walmart", r"walmart"),
}

#: Brands looked for that the SOURCE DOES NOT HAVE as a US spider. Listed so
#: every brand searched for is accounted for, used or skipped.
NO_US_SPIDER = {
    # Texaco has no spider of its OWN, but it is NOT missing from the data:
    # Chevron owns the brand and chevron_us carries 1,543 Texaco-named
    # stations. Saying "no US spider" alone would read as "absent", which is
    # wrong and would send someone hunting for a brand already present.
    "Texaco": "no spider of its own, but PRESENT via chevron_us (1,543 rows)",
    "ARCO": "no spider in the project",
    "Citgo": "no spider in the project",
    "Holiday": "no spider in the project",
    "Kum & Go": "no spider in the project",
    "RaceTrac": "no spider in the project",
    "GetGo": "no spider in the project",
    "Stripes": "no spider in the project",
    "OnCue": "no spider in the project",
    "Parker's": "no spider in the project",
}

TOO_LOW_RATIO = 0.35

#: Not a gas station however the source marks it.
#: EV-ONLY operators. Deliberately a short list of unambiguous charging
#: networks, NOT a keyword filter.
#:
#: An earlier version also excluded any name containing "car wash" or
#: "charge up", and that was wrong. Checked against the source, every one of
#: those 75 rows is tagged `amenity=fuel` and they come from the Exxon,
#: Valero, Marathon, Phillips and BP locators -- "RAMERS CAR WASH AND GAS",
#: "FOSTER CITY CAR WASH & FUEL", "76 CAR WASH & 7-11", "HI LO GAS AND CAR
#: WASH". Those are filling stations that also have a car wash, and
#: "BRANDED CANOPY" is forecourt language, not an EV bay. Deleting them to
#: tidy the name list would have removed real places a driver can refuel at,
#: which is the same wrong-place failure pointed the other way.
#:
#: So the source's own `amenity=fuel` is trusted, and only operators whose
#: entire business is charging are excluded.
NOT_FUEL = re.compile(
    r"^\s*(electrify america|chargepoint|evgo|blink charging|"
    r"tesla supercharger|supercharger)\b", re.I)

GENERIC = ("gas station", "fuel", "gas", "petrol station", "service station")


def is_fuel(props: dict) -> bool:
    """The source must mark the GAS STATION itself.

    `amenity=fuel` is the marker. A site whose only amenity is
    `charging_station` is an EV charger, not a filling station, and is
    excluded -- somebody looking for petrol cannot use one.
    """
    if props.get("amenity") == "fuel":
        return True
    if "fuel" in str(props.get("departments") or "").lower():
        return True
    return False


def fetch(spider: str) -> str | None:
    os.makedirs(CACHE, exist_ok=True)
    run = WALMART_RUN if spider == "walmart_us" else RUN
    tag = spider if run == RUN else f"{spider}@{run}"
    path = os.path.join(CACHE, f"{tag}.geojson")
    if os.path.exists(path) and os.path.getsize(path) > 0:
        return path
    try:
        with urllib.request.urlopen(f"{MIRROR}/{run}/output/{spider}.geojson",
                                    timeout=300) as r:
            if r.status != 200:
                return None
            blob = r.read()
    except Exception:
        return None
    if not blob.strip():
        return None
    tmp = path + ".tmp"
    with open(tmp, "wb") as fh:
        fh.write(blob)
    os.replace(tmp, path)
    time.sleep(1.0)
    return path


def rows_for(path: str, spider: str) -> list:
    with open(path, encoding="utf-8") as fh:
        features = (json.load(fh).get("features") or [])
    out = []
    for feat in features:
        props = feat.get("properties") or {}
        if not is_fuel(props):
            continue
        state = (props.get("addr:state") or "").upper()
        if state not in STATES_50_DC:
            continue
        # "WA" is Western Australia as well as Washington. Roughly 350 rows
        # were Shell stations in PERTH that passed the two-letter test as
        # Washington, so the position must match the claimed state and a
        # country value, when present, must say US.
        if not country_is_us(props.get("addr:country")):
            continue
        if str(props.get("opening_hours") or "").lower() == "closed":
            continue
        coords = (feat.get("geometry") or {}).get("coordinates")
        if not coords or len(coords) < 2:
            continue
        name = props.get("name") or props.get("brand")
        if not name:
            continue
        if NOT_FUEL.search(str(name)):
            continue
        if str(name).strip().lower() in GENERIC:
            brand = props.get("brand") or props.get("operator")
            if brand:
                name = brand
        lat, lon = round(float(coords[1]), 5), round(float(coords[0]), 5)
        if not in_claimed_state(lat, lon, state):
            continue
        row = {"g": "fuel", "lat": lat, "lon": lon,
               "n": " ".join(str(name).split())[:80],
               "_st": state, "_sp": spider}
        # Short brand field. ~18,500 rows carry a store code or a local name
        # with no brand in it at all -- "TX0326", "LEE LIPTON MART". The
        # SOURCE's own brand is used per record, so a Texaco stays Texaco
        # instead of being folded into Chevron.
        brand = props.get("brand")
        if brand:
            row["b"] = " ".join(str(brand).split())[:40]
        out.append(row)
    return out


def main() -> int:
    osm = [p for p in json.load(open(
        os.path.join(REPO_ROOT, "data", "places-us.json")))[1:]
        if p["g"] == "fuel" and p.get("n")]

    used, skipped, rows = [], [], []
    for spider, (label, pattern) in BRANDS.items():
        path = fetch(spider)
        if not path:
            skipped.append((label, spider, "download failed or empty body"))
            continue
        kept = rows_for(path, spider)
        osm_n = sum(1 for p in osm if re.search(pattern, p["n"], re.I))
        if not kept:
            skipped.append((label, spider, "source marks no gas station itself"))
            continue
        if osm_n and (len(kept) / osm_n) < TOO_LOW_RATIO:
            skipped.append((label, spider,
                            f"far too low vs OSM {osm_n} "
                            f"(ratio {len(kept)/osm_n:.2f})"))
            continue
        used.append((label, spider, len(kept), osm_n))
        rows.extend(kept)
    for label, why in NO_US_SPIDER.items():
        skipped.append((label, "-", why))

    if not used:
        print("REFUSING to write: no brand produced any row")
        return 1

    dc = [p for p in rows if p.get("_st") == "DC"]
    ind = [p for p in rows if p.get("_st") == "IN"]
    kept, removed, marked, dupes = clean([dict(p) for p in rows])
    dc_kept, *_ = clean([dict(p) for p in dc])
    in_kept, *_ = clean([dict(p) for p in ind])

    # Close pairs: EVERY record against every other, not just a store file
    # against a brand file.
    #
    # The first version compared only store-brand against fuel-brand and
    # reported 13. That answered a narrower question than the one asked and
    # undercounted by two orders of magnitude, because most duplicates are
    # brand-against-brand -- an Exxon row and a Mobil row on one forecourt,
    # or the same site under both a parent and its sub-brand. Counted all
    # pairs it is ~1,370.
    #
    # NOTHING IS REMOVED. Which of a close pair to keep is a merge decision
    # and needs the other two sources in hand; this only measures it.
    cell = 0.0006  # ~66 m of latitude: one cell wider than the 50 m radius
    buckets: dict = {}
    for idx, place in enumerate(kept):
        buckets.setdefault((int(place["lat"] / cell),
                            int(place["lon"] / cell)), []).append(idx)
    pairs = 0
    for idx, place in enumerate(kept):
        gx, gy = int(place["lat"] / cell), int(place["lon"] / cell)
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for jdx in buckets.get((gx + dx, gy + dy), ()):
                    if jdx <= idx:        # count each unordered pair once
                        continue
                    other = kept[jdx]
                    ml = math.radians((place["lat"] + other["lat"]) / 2)
                    d = math.hypot(
                        (other["lon"] - place["lon"]) * 111320 * math.cos(ml),
                        (other["lat"] - place["lat"]) * 110540)
                    if d <= 50:
                        pairs += 1

    for place in kept:
        place.pop("_st", None)
        place.pop("_sp", None)

    header = {
        "tables": {"groups": ["fuel"]},
        "date": time.strftime("%Y-%m-%d", time.gmtime()),
        "counts": {"fuel": len(kept)},
        "run": RUN,
        "walmart_run": WALMART_RUN,
        "brands_used": {label: n for label, _s, n, _o in used},
        "brands_skipped": {label: why for label, _s, why in skipped},
        "pairs_within_50m": pairs,
        "source": "All The Places (alltheplaces.xyz), CC0. Data only; "
                  "no spider code vendored.",
        "cleaned": True,
    }
    tmp = OUT + ".tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump([header] + kept, fh, separators=(",", ":"))
        fh.flush()
        os.fsync(fh.fileno())
    os.replace(tmp, OUT)

    print(f"cleaned {len(rows):,} -> {len(kept):,}")
    for rule in sorted(removed):
        print(f"  removed {rule}: {len(removed[rule]):,}")
    print(f"  removed exact duplicates: {dupes:,}")
    print("USED:")
    for label, spider, n, osm_n in used:
        print(f"  {label:<22} {spider:<28} atp {n:>6,}  osm {osm_n:>6,}")
    print("SKIPPED:")
    for label, spider, why in skipped:
        print(f"  {label:<22} {spider:<28} {why}")
    print(f"country {len(kept):,} | DC {len(dc_kept):,} | Indiana {len(in_kept):,}")
    print(f"pairs within 50m (all records): {pairs:,}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
