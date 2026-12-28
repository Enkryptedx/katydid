#!/usr/bin/env python3
"""Harvest a STATE DOT's published traffic-camera LOCATIONS into the dataset.

THIS RUNS AT BUILD TIME, ON A DEVELOPER MACHINE. The app never contacts KYTC,
Esri, or any state agency. Katydid downloads one static file from one URL that
is byte-identical for every user; that is what keeps user coordinates on the
device, and adding a state source must not change it.

## Licence posture - READ THIS BEFORE ADDING A STATE

Each state entry records the exact licence text, the item IDs it came from, and
the page it was read on, into `data/state-sources/<state>.json`. That sidecar is
the audit trail: if a licence cannot be quoted and attributed to a specific
item, the state does not go in.

**Kentucky's grant is currently UNRESOLVED and this tool does not pretend
otherwise.** The CC0 statement is published by KYTC on its own site and on the
Web Map item `0666efd2054343b080b5c2f0924ef2ae`, but the data layer
`trafficCamerasCur_Prd/FeatureServer/0` reports
`serviceItemId = 00715d24d2bf42e5abc1fab8a08d45eb`, an item carrying only a
warranty disclaimer. Both IDs are recorded in the sidecar so the gap is visible
rather than buried. Harvesting is safe; MERGING TO THE DEFAULT BRANCH IS NOT,
until someone decides whether an owner's own site statement binds the layer.

## Why the type string carries a suffix

Rows are typed `traffic_monitoring_camera:KYTC`, not plain
`traffic_monitoring_camera`. Two properties follow, and both are tested:

1. The app's `classifyCameraType()` matches with `value.contains(
   "traffic_monitoring_camera")`, so the suffixed string still sorts into
   `CameraKind.TRAFFIC` - same pin colour, same toggle, same non-alerting
   behaviour.
2. `build_traffic_camera_dataset.py` drops its own previous rows with an
   EXACT comparison (`type != TYPE_TRAFFIC` and not in `LEGACY_TRAFFIC_TYPES`),
   so `traffic_monitoring_camera:KYTC` is not equal to
   `traffic_monitoring_camera` and survives an OSM re-harvest untouched.

## Ordering requirement

`build_camera_dataset.py` REWRITES `data/cameras-us.json` wholesale - it does
not merge. So the pipeline order is fixed:

    1. build_camera_dataset.py          (surveillance, rewrites the file)
    2. build_enforcement_dataset.py     (merges speed / red-light)
    3. build_traffic_camera_dataset.py  (merges OSM traffic cameras)
    4. build_state_camera_dataset.py    (merges state DOT cameras)  <- LAST

Running the state tool before the surveillance harvester silently discards it.

Usage::

    python3 tools/build-state-camera-dataset/build_state_camera_dataset.py --state KY
    python3 tools/build-state-camera-dataset/build_state_camera_dataset.py --state KY --no-merge
    python3 tools/build-state-camera-dataset/build_state_camera_dataset.py --remove-state KY
    python3 tools/build-state-camera-dataset/build_state_camera_dataset.py --state KY --near-osm 50
"""

from __future__ import annotations

import argparse
import datetime
import json
import math
import os
import ssl
import sys
import urllib.parse
import urllib.request

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
CAMERAS_PATH = os.path.join(REPO_ROOT, "data", "cameras-us.json")
SOURCES_DIR = os.path.join(REPO_ROOT, "data", "state-sources")

USER_AGENT = "katydid-dataset-builder/1.0 (+https://github.com/Enkryptedx/katydid)"

# The reserved base string the app matches on. A state suffix is appended.
TYPE_TRAFFIC_BASE = "traffic_monitoring_camera"

# Fields that must NEVER be written to the sidecar or the dataset, whatever a
# source offers. Image and stream references are not locations, they are live
# endpoints - baking one would point users at a third-party server.
FORBIDDEN_FIELDS = (
    "snapshot", "image", "imageurl", "imagename", "videourl", "video",
    "imgpath", "streamurl", "stream", "thumbnail", "url",
)


class StateSource:
    """One state's published camera layer and the licence read off it."""

    def __init__(
        self,
        code: str,
        name: str,
        agency: str,
        layer_url: str,
        where: str,
        expect: int,
        fields: dict,
        licence_quote: str,
        licence_url: str,
        licence_page: str,
        item_ids: dict,
        licence_status: str,
    ):
        self.code = code
        self.name = name
        self.agency = agency
        self.layer_url = layer_url
        self.where = where
        self.expect = expect
        self.fields = fields
        self.licence_quote = licence_quote
        self.licence_url = licence_url
        self.licence_page = licence_page
        self.item_ids = item_ids
        self.licence_status = licence_status

    @property
    def type_string(self) -> str:
        return f"{TYPE_TRAFFIC_BASE}:{self.code_suffix}"

    @property
    def code_suffix(self) -> str:
        return self.agency_short

    @property
    def agency_short(self) -> str:
        return self.agency.split()[0] if self.agency else self.code


KENTUCKY = StateSource(
    code="KY",
    name="Kentucky",
    agency="KYTC",
    layer_url=(
        "https://services2.arcgis.com/CcI36Pduqd0OR4W9/arcgis/rest/services/"
        "trafficCamerasCur_Prd/FeatureServer/0"
    ),
    # Only rows the source itself labels Kentucky. The 9 rows with state=null
    # sit on the Indiana side of the border and are deliberately excluded -
    # Katydid must not claim KYTC publishes cameras in another state.
    where="state='Kentucky'",
    expect=247,
    fields={
        "id": "id",
        "highway": "highway",
        "county": "county",
        "milemarker": "milemarker",
        "latitude": "latitude",
        "longitude": "longitude",
    },
    licence_quote=(
        "KYTC publishes this data under the Creative Commons Zero (CC0) license. "
        "The data is public domain and KYTC does not warrant the data. It is the "
        "users' responsibility to determine if it is appropriate for their "
        "purposes. For further details about the CC0 license, please refer to "
        "https://creativecommons.org/publicdomain/zero/1.0/"
    ),
    licence_url="https://creativecommons.org/publicdomain/zero/1.0/",
    licence_page="https://maps.kytc.ky.gov/trafficcameras/",
    item_ids={
        "web_map_carrying_cc0": "0666efd2054343b080b5c2f0924ef2ae",
        "data_layer_serviceItemId": "00715d24d2bf42e5abc1fab8a08d45eb",
    },
    licence_status=(
        "UNRESOLVED: the CC0 text is published by KYTC on its own site and on the "
        "Web Map item, but the data layer's serviceItemId resolves to an item "
        "carrying only a warranty disclaimer. Not cleared for merge to the "
        "default branch."
    ),
)

SOURCES = {"KY": KENTUCKY}


def log(message: str) -> None:
    print(message, file=sys.stderr, flush=True)


def fetch_features(source: StateSource) -> list:
    """One query. No paging needed at these volumes, but exceededTransferLimit
    is checked so a silently truncated response can never look complete."""
    params = {
        "where": source.where,
        "outFields": ",".join(sorted(set(source.fields.values()))),
        "returnGeometry": "true",
        "outSR": "4326",
        "f": "json",
    }
    url = f"{source.layer_url}/query?{urllib.parse.urlencode(params)}"
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(
        request, timeout=180, context=ssl.create_default_context()
    ) as response:
        raw = response.read().decode("utf-8", errors="replace")
    if not raw.lstrip().startswith("{"):
        raise SystemExit("non-JSON response from the layer")
    parsed = json.loads(raw)
    if parsed.get("error"):
        raise SystemExit(f"layer error: {parsed['error']}")
    if parsed.get("exceededTransferLimit"):
        raise SystemExit(
            "exceededTransferLimit=true - the response is truncated; add paging "
            "before trusting this count"
        )
    return parsed.get("features", [])


def build_rows(source: StateSource, features: list) -> list:
    """Sidecar rows: locations + route only, never an image or stream field."""
    rows = []
    seen = set()
    for feature in features:
        attributes = feature.get("attributes") or {}
        geometry = feature.get("geometry") or {}
        latitude = geometry.get("y", attributes.get("latitude"))
        longitude = geometry.get("x", attributes.get("longitude"))
        if latitude is None or longitude is None:
            continue
        latitude = round(float(latitude), 5)
        longitude = round(float(longitude), 5)
        key = (latitude, longitude)
        if key in seen:
            continue
        seen.add(key)
        row = {
            "id": attributes.get("id"),
            "lat": latitude,
            "lon": longitude,
            "highway": attributes.get("highway"),
            "county": attributes.get("county"),
            "milemarker": attributes.get("milemarker"),
        }
        for field in list(row):
            if field.lower() in FORBIDDEN_FIELDS:
                raise SystemExit(f"refusing to write forbidden field {field!r}")
        rows.append(row)
    rows.sort(key=lambda r: (r["lat"], r["lon"]))
    return rows


def write_sidecar(source: StateSource, rows: list) -> str:
    os.makedirs(SOURCES_DIR, exist_ok=True)
    path = os.path.join(SOURCES_DIR, f"{source.name.lower()}.json")
    document = {
        "state": source.name,
        "state_code": source.code,
        "agency": source.agency,
        "dataset_type_string": source.type_string,
        "source_layer_url": source.layer_url,
        "source_where": source.where,
        "licence_quote": source.licence_quote,
        "licence_url": source.licence_url,
        "licence_page": source.licence_page,
        "item_ids": source.item_ids,
        "licence_status": source.licence_status,
        "harvest_date": datetime.date.today().isoformat(),
        "camera_count": len(rows),
        "excluded": (
            "Rows with state=null (9 as of this harvest) are Indiana-side "
            "cameras and are excluded by the source_where filter."
        ),
        "omitted_fields": (
            "The layer also exposes 'snapshot', plus name/status/district/"
            "description/direction/updateTS. The snapshot field is an image "
            "reference and is deliberately never stored. Only locations and "
            "route identifiers are kept."
        ),
        "cameras": rows,
    }
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(document, handle, indent=2, ensure_ascii=False)
        handle.write("\n")
    return path


def load_cameras(path: str) -> list:
    if not os.path.exists(path):
        return []
    with open(path, "r", encoding="utf-8") as handle:
        return json.load(handle)


def merge(path: str, type_string: str, rows: list) -> dict:
    """Replace this state's own rows, never duplicate, never touch others."""
    existing = load_cameras(path)
    before = len(existing)
    kept = [e for e in existing if e.get("type") != type_string]
    removed = before - len(kept)
    added = [
        {"lat": r["lat"], "lon": r["lon"], "type": type_string} for r in rows
    ]
    merged = kept + added
    # Identical sort to every other harvester, so refresh diffs stay readable.
    merged.sort(key=lambda c: (c["lat"], c["lon"], str(c.get("type") or "")))
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(merged, handle, separators=(",", ":"), ensure_ascii=False)
    return {
        "before": before,
        "removed_own": removed,
        "added": len(added),
        "after": len(merged),
        "others_untouched": before - removed,
    }


def remove_state(path: str, type_string: str) -> dict:
    existing = load_cameras(path)
    before = len(existing)
    kept = [e for e in existing if e.get("type") != type_string]
    with open(path, "w", encoding="utf-8") as handle:
        json.dump(kept, handle, separators=(",", ":"), ensure_ascii=False)
    return {"before": before, "removed": before - len(kept), "after": len(kept)}


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    radius = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * radius * math.asin(math.sqrt(a))


def near_osm(path: str, rows: list, metres: float) -> dict:
    """Report OSM traffic cameras close to a state camera. DELETES NOTHING."""
    existing = load_cameras(path)
    osm = [
        e for e in existing
        if str(e.get("type") or "") == TYPE_TRAFFIC_BASE
    ]
    delta = metres / 111320.0
    pairs = []
    for row in rows:
        for candidate in osm:
            if abs(candidate["lat"] - row["lat"]) > delta:
                continue
            if abs(candidate["lon"] - row["lon"]) > delta * 1.4:
                continue
            d = haversine_m(row["lat"], row["lon"], candidate["lat"], candidate["lon"])
            if d <= metres:
                pairs.append(
                    {
                        "state_camera": {"id": row["id"], "lat": row["lat"], "lon": row["lon"],
                                          "highway": row["highway"], "county": row["county"]},
                        "osm_camera": {"lat": candidate["lat"], "lon": candidate["lon"]},
                        "metres": round(d, 1),
                    }
                )
    pairs.sort(key=lambda p: p["metres"])
    return {"osm_traffic_rows_scanned": len(osm), "pairs": pairs}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--state", choices=sorted(SOURCES))
    parser.add_argument("--remove-state", choices=sorted(SOURCES))
    parser.add_argument("--cameras", default=CAMERAS_PATH)
    parser.add_argument("--no-merge", action="store_true")
    parser.add_argument("--near-osm", type=float, default=None,
                        help="report OSM traffic cameras within N metres; deletes nothing")
    args = parser.parse_args()

    if args.remove_state:
        source = SOURCES[args.remove_state]
        stats = remove_state(args.cameras, source.type_string)
        log(f"removed {source.name} ({source.type_string})")
        log(f"  {stats['before']} -> {stats['after']} rows ({stats['removed']} removed)")
        return 0

    if not args.state:
        parser.error("--state or --remove-state is required")

    source = SOURCES[args.state]
    log(f"{source.name} ({source.agency}) <- {source.layer_url}")
    log(f"  where: {source.where}")
    features = fetch_features(source)
    log(f"  features returned: {len(features)}")

    drift = abs(len(features) - source.expect) / max(source.expect, 1)
    if drift > 0.10:
        raise SystemExit(
            f"STOP: expected ~{source.expect}, got {len(features)} "
            f"({drift:.0%} off). Investigate before writing anything."
        )
    log(f"  within 10% of expected {source.expect}: yes ({drift:.1%} drift)")

    rows = build_rows(source, features)
    log(f"  usable rows after dedupe: {len(rows)}")

    sidecar = write_sidecar(source, rows)
    log(f"  sidecar: {sidecar}")

    if args.near_osm is not None:
        report = near_osm(args.cameras, rows, args.near_osm)
        log("")
        log(f"OSM traffic cameras within {args.near_osm:.0f} m of a {source.name} camera:")
        log(f"  OSM traffic rows scanned: {report['osm_traffic_rows_scanned']}")
        log(f"  pairs found: {len(report['pairs'])}")
        for pair in report["pairs"][:5]:
            log(f"    {pair['metres']:>6.1f} m  state id={pair['state_camera']['id']} "
                f"({pair['state_camera']['highway']}, {pair['state_camera']['county']}) "
                f"<-> osm {pair['osm_camera']['lat']},{pair['osm_camera']['lon']}")
        log("  (reported only - nothing deleted)")

    if not args.no_merge:
        stats = merge(args.cameras, source.type_string, rows)
        log("")
        log(f"merge into {args.cameras}:")
        log(f"  before             : {stats['before']}")
        log(f"  own rows removed   : {stats['removed_own']}  (re-run safe)")
        log(f"  rows added         : {stats['added']}")
        log(f"  after              : {stats['after']}")
        log(f"  other rows untouched: {stats['others_untouched']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
