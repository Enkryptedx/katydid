#!/usr/bin/env python3
"""Fetch US chain pharmacies from All The Places and write places-atp-pharmacy.json.

Source: All The Places (alltheplaces.xyz). Licence read from the publisher and
recorded in this tool's README: downloads are **CC0**; the spider software is
MIT and is NOT vendored here -- only the published data is used.

ONE GROUP ONLY (pharmacy). Gas stations and supermarkets are separate runs.

Two traps this file exists to remember:

1. **The stale mirror.** `alltheplaces-data.openaddresses.io/runs/latest/
   info_embed.html` serves a THREE-YEAR-OLD run (2023-12-23). The live index is
   `data.alltheplaces.xyz/runs/latest/info_embed.html`, which currently points
   at 2026-12-26-13-32-33. Always read the run id from the live index and
   record it in the output header; never assume "latest" means latest.

2. **Spider names are not `<brand>_pharmacy_us`.** Guessing that pattern 404s
   on everything. The real names come from the repo tree
   (`locations/spiders/*.py`): `cvs_us`, `walgreens` (no suffix), `kroger_us`,
   `albertsons`, `safeway`, `costco_ca_gb_us`, `good_neighbor_pharmacy`...
   There is NO `rite_aid` spider at all, which is consistent with the chain
   closing in October 2025.

Only the brand files needed are fetched, one at a time, never the 3.76 GB
full-run zip.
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
OUT = os.path.join(REPO_ROOT, "data", "places-atp-pharmacy.json")
RUN = "2026-12-26-13-32-33"
#: walmart_us answers HTTP 200 with an EMPTY BODY in the pinned run. Walking
#: the live run history back from newest, 2026-12-19 is unparseable and
#: 2026-12-12 holds 95 records against ~4,600 stores; 2026-12-05 is the first
#: COMPLETE one at 4,037. Recorded separately in the header, never folded in.
WALMART_RUN = "2026-12-05-13-32-33"
MIRROR = "https://alltheplaces-data.openaddresses.io/runs"
BASE = f"{MIRROR}/{RUN}/output"

STATES_50_DC = frozenset("""
AL AK AZ AR CA CO CT DE DC FL GA HI ID IL IN IA KS KY LA ME MD MA MI MN MS MO
MT NE NV NH NJ NM NY NC ND OH OK OR PA RI SC SD TN TX UT VT VA WA WV WI WY
""".split())

#: spider -> (label, OSM name pattern used for the sanity comparison)
BRANDS = {
    "cvs_us": ("CVS", r"\bcvs\b"),
    "walgreens": ("Walgreens", r"walgreen"),
    "good_neighbor_pharmacy": ("Good Neighbor", r"good.?neighbor"),
    "kroger_us": ("Kroger", r"kroger"),
    "albertsons": ("Albertsons", r"albertsons"),
    "safeway": ("Safeway", r"safeway"),
    "costco_ca_gb_us": ("Costco", r"costco"),
    "meijer_us": ("Meijer", r"meijer"),
    "giant_eagle_us": ("Giant Eagle", r"giant.?eagle"),
    "publix_us": ("Publix", r"publix"),
    "h_e_b_us": ("H-E-B", r"\bh.?e.?b\b"),
    "walmart_us": ("Walmart", r"walmart"),
    "sams_club": ("Sam's Club", r"sam.?s club"),
    "hy_vee_us": ("Hy-Vee", r"hy.?vee"),
    "target_us": ("Target", r"target"),
    "wegmans_us": ("Wegmans", r"wegmans"),
}

#: Names that are NOT a pharmacy even though the source marked one. The Little
#: Clinic is Kroger's walk-in CLINIC brand: it rides in on the grocery
#: pharmacy marker but dispenses nothing, and sending someone there for a
#: prescription is the wrong-place failure this pipeline exists to prevent.
#: 128 rows, not the 126 first counted -- there are "- Tennessee" and
#: "- Ohio" variants too, which is why this matches as a prefix.
NOT_A_PHARMACY = re.compile(r"^\s*the little clinic\b", re.I)

#: A brand is skipped when it holds under this share of the OSM count for the
#: same brand. Set from measurement: Hy-Vee came back at 0.14 and is plainly
#: broken, while Publix at 0.84 is thin but real.
TOO_LOW_RATIO = 0.35


def is_pharmacy(props: dict) -> bool:
    """Charlie's rule: a grocery or big-box store counts only when the source
    lists the PHARMACY ITSELF, not merely the store."""
    return (props.get("amenity") == "pharmacy"
            or props.get("healthcare") == "pharmacy"
            or "pharmacy" in str(props.get("departments") or "").lower())


def fetch(spider: str) -> str | None:
    os.makedirs(CACHE, exist_ok=True)
    run = WALMART_RUN if spider == "walmart_us" else RUN
    tag = spider if run == RUN else f"{spider}@{run}"
    path = os.path.join(CACHE, f"{tag}.geojson")
    # A 0-byte file is NOT a cached answer. walmart_us returned HTTP 200 with
    # an empty body in this run, and an `os.path.exists` check alone read that
    # back as complete on the retry -- the same truncated-cache-as-complete
    # trap the harvester's atomic writes exist to stop.
    if os.path.exists(path) and os.path.getsize(path) > 0:
        return path
    url = f"{MIRROR}/{run}/output/{spider}.geojson"
    try:
        with urllib.request.urlopen(url, timeout=300) as r:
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
    time.sleep(1.0)          # their usage limits
    return path


def rows_for(path: str) -> list:
    with open(path, encoding="utf-8") as fh:
        features = (json.load(fh).get("features") or [])
    out = []
    for feat in features:
        props = feat.get("properties") or {}
        if not is_pharmacy(props):
            continue
        state = (props.get("addr:state") or "").upper()
        if state not in STATES_50_DC:
            continue
        # "WA" is Western Australia as well as Washington. The two-letter test
        # alone passed Perth as Washington, so the POSITION must match the
        # state it claims, and a country value (when present) must say US.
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
        if NOT_A_PHARMACY.search(str(name)):
            continue
        # A bare "Pharmacy" names nothing a person could look for. Giant Eagle
        # ships all 205 of its rows that way, with the real identity only in
        # `brand` ("Giant Eagle Pharmacy"), so prefer brand when the name is
        # generic rather than publishing 205 anonymous points.
        if str(name).strip().lower() in ("pharmacy", "rx", "drug store"):
            brand = props.get("brand") or props.get("operator")
            if brand:
                name = brand
        lat, lon = round(float(coords[1]), 5), round(float(coords[0]), 5)
        if not in_claimed_state(lat, lon, state):
            continue
        row = {"g": "pharmacy", "lat": lat, "lon": lon,
               "n": " ".join(str(name).split())[:80], "_st": state}
        # Short brand field. The merge needs it: ~18,500 fuel rows and many
        # pharmacy rows carry a store-code or local name with no brand in it.
        # The SOURCE's own brand is used per record, so Texaco stays Texaco
        # rather than being folded into its parent.
        brand = props.get("brand")
        if brand:
            row["b"] = " ".join(str(brand).split())[:40]
        out.append(row)
    return out


def main() -> int:
    osm = [p for p in json.load(open(
        os.path.join(REPO_ROOT, "data", "places-us.json")))[1:]
        if p["g"] == "pharmacy" and p.get("n")]

    used, skipped, rows = [], [], []
    for spider, (label, pattern) in BRANDS.items():
        path = fetch(spider)
        if not path:
            skipped.append((label, spider, "download failed"))
            continue
        kept = rows_for(path)
        osm_n = sum(1 for p in osm if re.search(pattern, p["n"], re.I))
        if not kept:
            skipped.append((label, spider, "source lists no pharmacy itself"))
            continue
        if osm_n and (len(kept) / osm_n) < TOO_LOW_RATIO:
            skipped.append((label, spider,
                            f"far too low vs OSM {osm_n} "
                            f"(ratio {len(kept)/osm_n:.2f})"))
            continue
        used.append((label, spider, len(kept), osm_n))
        rows.extend(kept)

    if not used:
        print("REFUSING to write: no brand produced any row")
        return 1

    dc = [p for p in rows if p.get("_st") == "DC"]
    ind = [p for p in rows if p.get("_st") == "IN"]
    kept, removed, marked, dupes = clean([dict(p) for p in rows])
    dc_kept, *_ = clean([dict(p) for p in dc])
    in_kept, *_ = clean([dict(p) for p in ind])
    for place in kept:
        place.pop("_st", None)

    header = {
        "tables": {"groups": ["pharmacy"]},
        "date": time.strftime("%Y-%m-%d", time.gmtime()),
        "counts": {"pharmacy": len(kept)},
        "run": RUN,
        "walmart_run": WALMART_RUN,
        "brands_used": {label: n for label, _s, n, _o in used},
        "brands_skipped": {label: why for label, _s, why in skipped},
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
        print(f"  {label:<15} {spider:<24} atp {n:>6,}  osm {osm_n:>6,}")
    print("SKIPPED:")
    for label, spider, why in skipped:
        print(f"  {label:<15} {spider:<24} {why}")
    print(f"country {len(kept):,} | DC {len(dc_kept):,} | Indiana {len(in_kept):,}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
