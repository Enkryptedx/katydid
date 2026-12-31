#!/usr/bin/env python3
"""Fetch US supermarkets from All The Places -> data/places-atp-supermarket.json.

Same pinned run and the SHARED cleanup code as the pharmacy and fuel groups,
so the position-vs-claimed-state check and the brand field come for free.
CC0; data only, no spider code vendored. ONE GROUP (supermarket).

A place counts only when the source marks the STORE ITSELF as a grocery. A
small convenience store, a dollar store, or somewhere that only sells drinks
and snacks does not count -- `shop=convenience`, `shop=variety_store` and
`shop=kiosk` are all refused. Target is included ONLY where the source marks
groceries, not on the strength of being a big store.

WALMART COMES FROM AN EARLIER RUN. `walmart_us` in the pinned run answers
HTTP 200 with an EMPTY BODY, and has done for the pharmacy and fuel groups
too. The live run history at data.alltheplaces.xyz/runs/history.json lists the
weekly runs; walking back from newest, 2026-12-19 is UNPARSEABLE and
2026-12-12 holds only 95 records against ~4,600 US stores. 2026-12-05 is the
first COMPLETE one at 4,037, and that run date is recorded in the header
beside the main one rather than being quietly folded in.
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
OUT = os.path.join(REPO_ROOT, "data", "places-atp-supermarket.json")
RUN = "2026-12-26-13-32-33"
WALMART_RUN = "2026-12-05-13-32-33"
MIRROR = "https://alltheplaces-data.openaddresses.io/runs"

STATES_50_DC = frozenset("""
AL AK AZ AR CA CO CT DE DC FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO
MT NE NV NH NJ NM NY NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY
""".split())

#: spider -> (label, OSM name pattern)
BRANDS = {
    "walmart_us": ("Walmart", r"walmart"),
    "kroger_us": ("Kroger", r"kroger"),
    "albertsons": ("Albertsons", r"albertsons"),
    "safeway": ("Safeway", r"safeway"),
    "publix_us": ("Publix", r"publix"),
    "h_e_b_us": ("H-E-B", r"\bh.?e.?b\b"),
    "meijer_us": ("Meijer", r"meijer"),
    "hy_vee_us": ("Hy-Vee", r"hy.?vee"),
    "wegmans_us": ("Wegmans", r"wegmans"),
    "giant_eagle_us": ("Giant Eagle", r"giant.?eagle"),
    "giant_food_us": ("Giant Food", r"giant.?food"),
    "giant_food_stores": ("Giant (Martin's)", r"giant|martin"),
    "food_lion_us": ("Food Lion", r"food.?lion"),
    "winn_dixie_us": ("Winn-Dixie", r"winn.?dixie"),
    "ingles": ("Ingles", r"ingles"),
    "harris_teeter_us": ("Harris Teeter", r"harris.?teeter"),
    "aldi_sud_us": ("Aldi", r"\baldi\b"),
    "lidl_us": ("Lidl", r"\blidl\b"),
    "trader_joes_us": ("Trader Joe's", r"trader.?joe"),
    "whole_foods": ("Whole Foods", r"whole.?foods"),
    "sprouts_farmers_market": ("Sprouts", r"sprouts"),
    "fresh_market_us": ("The Fresh Market", r"fresh.?market"),
    "natural_grocers_us": ("Natural Grocers", r"natural.?grocers"),
    "grocery_outlet_us": ("Grocery Outlet", r"grocery.?outlet"),
    "save_a_lot_us": ("Save A Lot", r"save.?a.?lot"),
    "shoprite_us": ("ShopRite", r"shoprite"),
    "schnucks_us": ("Schnucks", r"schnucks"),
    "hannaford": ("Hannaford", r"hannaford"),
    "market_basket_us": ("Market Basket", r"market.?basket"),
    "price_chopper_kc_us": ("Price Chopper", r"price.?chopper"),
    "raleys_us": ("Raley's", r"raley"),
    "fareway_us": ("Fareway", r"fareway"),
    "brookshires_us": ("Brookshire's", r"brookshire"),
    "piggly_wiggly_us": ("Piggly Wiggly", r"piggly"),
    "cardenas_us": ("Cardenas", r"cardenas"),
    "costco_ca_gb_us": ("Costco", r"costco"),
    "sams_club": ("Sam's Club", r"sam.?s club"),
    "bjs_wholesale": ("BJ's Wholesale", r"bj.?s"),
    "target_us": ("Target", r"target"),
}

#: Looked for, but the source has no US spider. Listed so every brand searched
#: for is accounted for either way.
NO_US_SPIDER = {
    "Stop & Shop": "no US spider in the project",
    "Food 4 Less": "no spider of its own; arrives under kroger_us",
    "Smart & Final": "no US spider in the project",
    "WinCo Foods": "no US spider in the project",
    "Weis Markets": "no US spider in the project",
    "Earth Fare": "no US spider in the project",
}

TOO_LOW_RATIO = 0.35

#: The source's own shop tag must say grocery. Warehouse clubs carry
#: shop=wholesale and sell full groceries, so they are allowed explicitly.
GROCERY_SHOPS = {"supermarket", "grocery", "wholesale"}

#: Refused outright: these are not a grocery shop however big the sign is.
NOT_GROCERY_SHOP = {"convenience", "variety_store", "kiosk", "department_store",
                    "general", "deli", "butcher", "greengrocer", "bakery",
                    "alcohol", "wine", "beverages", "chemist", "pharmacy"}

#: Names that are a fuel kiosk, pharmacy counter, liquor store, warehouse,
#: office or pickup-only point rather than a grocery store.
# Note the plurals and the run-together forms. "ShopRite Liquors" slipped
# past \bliquor\b because the trailing s kills the word boundary, and
# "Sam'S Club Homeoffice" slipped past \boffice\b because it is one word.
# "Warehouse" is NOT matched on its own: BJ's Wholesale Club and Costco
# Wholesale are full grocery stores, and the shop tag already gates those.
NOT_GROCERY_NAME = re.compile(
    r"(\bfuel\b|\bgas\b|gasoline|\bpharmac(y|ies)\b|\bliquors?\b|"
    r"\bwines?\b|\bbeer\b|distribution cent|home ?office|corporate|"
    r"\boffices?\b|\bpickup\b|curbside|fulfillment|\bdepot\b)", re.I)

GENERIC = ("supermarket", "grocery", "grocery store", "market", "store")


def is_grocery(props: dict) -> bool:
    shop = str(props.get("shop") or "").strip().lower()
    if shop in NOT_GROCERY_SHOP:
        return False
    if shop in GROCERY_SHOPS:
        return True
    # Target: included ONLY where the source marks groceries, not for being a
    # big store. Its department list is the only evidence that counts.
    return "grocer" in str(props.get("departments") or "").lower()


def fetch(spider: str, run: str) -> str | None:
    os.makedirs(CACHE, exist_ok=True)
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


def rows_for(path: str) -> list:
    try:
        with open(path, encoding="utf-8") as fh:
            features = (json.load(fh).get("features") or [])
    except Exception:
        return []
    out = []
    for feat in features:
        props = feat.get("properties") or {}
        if not is_grocery(props):
            continue
        state = (props.get("addr:state") or "").upper()
        if state not in STATES_50_DC:
            continue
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
        if NOT_GROCERY_NAME.search(str(name)):
            continue
        if str(name).strip().lower() in GENERIC:
            brand = props.get("brand") or props.get("operator")
            if brand:
                name = brand
        lat, lon = round(float(coords[1]), 5), round(float(coords[0]), 5)
        if not in_claimed_state(lat, lon, state):
            continue
        row = {"g": "supermarket", "lat": lat, "lon": lon,
               "n": " ".join(str(name).split())[:80], "_st": state}
        brand = props.get("brand")
        if brand:
            row["b"] = " ".join(str(brand).split())[:40]
        out.append(row)
    return out


def main() -> int:
    osm = [p for p in json.load(open(
        os.path.join(REPO_ROOT, "data", "places-us.json")))[1:]
        if p["g"] == "supermarket" and p.get("n")]

    used, skipped, rows = [], [], []
    for spider, (label, pattern) in BRANDS.items():
        run = WALMART_RUN if spider == "walmart_us" else RUN
        path = fetch(spider, run)
        if not path:
            skipped.append((label, spider, f"download failed or empty body ({run})"))
            continue
        kept = rows_for(path)
        osm_n = sum(1 for p in osm if re.search(pattern, p["n"], re.I))
        if not kept:
            skipped.append((label, spider, "source marks no grocery store itself"))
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

    # Pairs within 50 m, every record against every other, each unordered
    # pair counted once. NOTHING is removed: which of a pair to keep is a
    # merge decision needing the other sources in hand.
    cell = 0.0006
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
                    if jdx <= idx:
                        continue
                    other = kept[jdx]
                    ml = math.radians((place["lat"] + other["lat"]) / 2)
                    if math.hypot(
                            (other["lon"] - place["lon"]) * 111320 * math.cos(ml),
                            (other["lat"] - place["lat"]) * 110540) <= 50:
                        pairs += 1

    for place in kept:
        place.pop("_st", None)

    header = {
        "tables": {"groups": ["supermarket"]},
        "date": time.strftime("%Y-%m-%d", time.gmtime()),
        "counts": {"supermarket": len(kept)},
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
        print(f"  {label:<20} {spider:<26} atp {n:>6,}  osm {osm_n:>6,}")
    print("SKIPPED:")
    for label, spider, why in skipped:
        print(f"  {label:<20} {spider:<26} {why}")
    print(f"country {len(kept):,} | DC {len(dc_kept):,} | Indiana {len(in_kept):,}")
    print(f"pairs within 50m (all records): {pairs:,}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
