#!/usr/bin/env python3
"""Harvest OpenStreetMap traffic / road-**monitoring** cameras across the US.

THIS RUNS AT BUILD TIME, ON A DEVELOPER MACHINE. It is never executed by the
app, exactly like the two harvesters next door. The app only ever downloads the
finished file from a fixed URL that is identical for every user, which is what
keeps user coordinates on the device.

What this harvests, and what it deliberately refuses
----------------------------------------------------

The target is the traffic-flow camera a driver passes on a highway or at a
junction: a state-DOT / 511 / city-traffic monitoring camera. It is NOT a plate
reader and NOT an enforcement camera, and the whole value of the category is
that it stays separate from both.

OSM has no single tag for this, so three taggings are queried:

  1. ``man_made=surveillance`` + ``surveillance:zone=traffic``   (the main one)
  2. ``surveillance=traffic``                                     (a variant
     some editors use instead of the ``surveillance:zone`` key)
  3. ``man_made=monitoring_station`` + ``monitoring:traffic``, **only when the
     node also carries a camera tag** - see ``classify`` for why.

Measured counts across CONUS before this tool was written (``out count``):

  ==========================================================  =======
  ``man_made=surveillance`` + ``surveillance:zone=traffic``   138,604
  ... of those, ``surveillance:type`` is ALPR/gunshot/radar    129,014
  ... of those, the remainder this tool wants                    9,590
  ``surveillance=traffic`` with no ``man_made``                     63
  ``man_made=monitoring_station`` + ``monitoring:traffic``          935
  ... of those, carrying a ``camera:*`` tag                        628
  ``highway=camera`` / ``highway=traffic_camera``                    0
  ``traffic_camera=*``                                               0
  ==========================================================  =======

**The zone tag is not the device.** 93% of the traffic-zone nodes in the
country are plate readers - a Flock or Motorola ALPR is tagged
``surveillance:zone=traffic`` because it watches the roadway. Classifying on
the zone alone would move 129,014 plate readers into a benign, deliberately
non-alerting category and silently switch off the ALPR alert over most of the
US. A positive control over Washington DC caught this before any of it shipped:
477 zone=traffic nodes there, of which 427 are ALPR. The device type is
therefore an exclusion rule, not a hint, and it is tested first.

**The ``highway=*`` camera tags do not exist here.** ``highway=camera``,
``highway=traffic_camera`` and ``traffic_camera=*`` each return exactly zero
nodes across CONUS. They are not queried; a query for a tag with no instances
is not harmless, it is a tile's worth of wall clock and an invitation to
believe the dataset covers something it does not.

Relabelling versus adding
-------------------------

Roughly 9,100 of these nodes are ALREADY in ``data/cameras-us.json``, written
by ``build-camera-dataset`` as plain ``type=camera`` - because that harvester
records ``surveillance:type`` and never looked at ``surveillance:zone``. So
most of this category is a **relabel of existing rows**, not new pins, and
appending would put a second pin on top of every one of them.

The merge therefore reproduces the exact key the surveillance harvester used
(``camera_type()`` below is a copy of its function) and replaces that one row.
Matching on the full ``(lat, lon, original type)`` key rather than on position
alone is what makes this safe: a pole carrying both an ALPR and a traffic
camera is two rows in the file, and only the traffic one is touched.

Output: by default it MERGES into ``data/cameras-us.json``, emitting the one
reserved type string ``traffic_monitoring_camera``. That exact string is what the
app's ``classifyCameraType()`` matches, and it is chosen so that no
pre-existing entry in the file can be reclassified by adding the rule - see
``--verify-no-reclassify``.

Usage::

    python3 tools/build-traffic-camera-dataset/build_traffic_camera_dataset.py
    python3 tools/build-traffic-camera-dataset/build_traffic_camera_dataset.py --region conus
    python3 tools/build-traffic-camera-dataset/build_traffic_camera_dataset.py --probe-only
    python3 tools/build-traffic-camera-dataset/build_traffic_camera_dataset.py --control-run
    python3 tools/build-traffic-camera-dataset/build_traffic_camera_dataset.py --verify-no-reclassify

Tiles are cached under ``tools/build-traffic-camera-dataset/.cache`` so an
interrupted run resumes instead of re-querying Overpass. The cache is SEPARATE
from the other two harvesters' caches, because the query is different and
sharing a cache key would serve one tool the other's answers.
"""

from __future__ import annotations

import argparse
import collections
import json
import os
import re
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

# ---------------------------------------------------------------------------
# Overpass endpoints, tried in order with fall-through. Build-time only; these
# deliberately do not appear anywhere in the Android app.
# ---------------------------------------------------------------------------
ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
]

USER_AGENT = "katydid-dataset-builder/1.0 (+https://github.com/Enkryptedx/katydid)"
QUERY_TIMEOUT = 300
HTTP_TIMEOUT = 420
SLEEP_BETWEEN = 3.0
BACKOFF = 5.0
MAX_DEPTH = 5

PROBE_QUERY = (
    '[out:json][timeout:25];'
    'node["man_made"="surveillance"]["surveillance:zone"="traffic"]'
    '(38.88,-77.05,38.92,-77.00);out skel qt;'
)

# A known-dense positive control, used by --control-run. Washington DC has the
# densest traffic-zone mapping in the country AND the worst ALPR-versus-camera
# mix, so it exercises the exclusion rule rather than just the query.
CONTROL_BBOX = (38.79, -77.12, 39.00, -76.90)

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
# almost every camera, so they are harvested first.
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
CAMERAS_PATH = os.path.join(REPO_ROOT, "data", "cameras-us.json")

# The reserved type string. The app matches this EXACTLY (as a lowercase
# substring) and tests it before its generic "camera" rule, so a node typed
# `traffic_monitoring_camera` does not fall into the plain-camera bucket.
#
# Named "monitoring" rather than "dot" because ~9% of the harvest is Canadian
# municipal cameras, for which a US Department of Transportation is simply the
# wrong owner. It also shows in the app's tap popup, like `speed_camera` does,
# so a US-only word here would reach the screen.
TYPE_TRAFFIC = "traffic_monitoring_camera"

# Type strings this tool has emitted in the past.
#
# The merge drops its own previous rows by matching TYPE_TRAFFIC, so a rename
# would quietly stop recognising the old ones and append a second pin on top of
# every camera from the last run. `traffic_dot_camera` shipped briefly before
# the category was renamed to drop the US-only "DOT"; it is listed here so the
# merge stays repeatable across that rename.
LEGACY_TRAFFIC_TYPES = ("traffic_dot_camera",)

# Type strings owned by the other two harvesters. A node carrying one of these
# is already represented in its own category and must never gain a second,
# benign pin here.
TYPE_SPEED = "speed_camera"
TYPE_RED_LIGHT = "red_light_camera"

# Device types that are NOT traffic monitoring, matched case-insensitively as
# substrings of `surveillance:type`.
#
# Order of business: this is an EXCLUSION list, applied before anything else.
# See the module docstring for the DC control run that made it load-bearing.
#
# - alpr/alrp/anpr  plate readers, including the recurring transposition and
#                   the British spelling. 93% of traffic-zone nodes.
# - gun/shot        acoustic gunshot detection, in every spelling OSM carries.
# - radar           `camera;radar` is a speed-enforcement pairing.
# - afr/biometric   face recognition. Emphatically not traffic flow.
NOT_TRAFFIC_MONITORING = (
    "alpr",
    "alrp",
    "anpr",
    "gun",
    "shot",
    "radar",
    "afr",
    "biometric",
)

# Enforcement words, checked against BOTH `surveillance:type` AND the
# `surveillance` value.
#
# The DC control run is why this exists and why it spans two keys. Three nodes
# there are tagged `surveillance:type=camera` + `surveillance:zone=traffic` +
# `surveillance=red_light`: the device type says "camera" and the zone says
# "traffic", so the rules above admit them, while the data is plainly saying
# the thing watches a red light. Calling those benign monitoring cameras is the
# same wrong-direction error as the ALPR trap - it files an enforcement camera
# into a category that deliberately never alerts - so the enforcement
# vocabulary is excluded wherever it appears.
#
# `traffic` itself is obviously NOT in this list: it is the value being matched
# on. And `highway=traffic_signals` is still not consulted here, because that
# tag means the node is also a signal rather than that it enforces anything.
# Matched against the NORMALISED string (see `normalise`), so separators cannot
# defeat them. The first national run is why: `speed_camera` was in this list
# but the shipped file also carries `'Speed Camera'`, `'Speed'`, `'speed'` and
# `'RedLight'`, none of which matched, and every one of them was relabelled as a
# benign non-alerting traffic camera. Normalising to `speedcamera` / `redlight`
# closes that whole class of miss at once.
ENFORCEMENT_WORDS = (
    "redlight",
    "redsignal",
    "trafficsignals",
    "maxspeed",
    "averagespeed",
    # Bare "speed" rather than only "speedcamera". It subsumes maxspeed and
    # averagespeed, and nothing in the measured keep-list contains it. A camera
    # whose only description is "speed" is not something to file as benign.
    "speed",
    "violation",
    "stopsign",
    # Both spellings. The shipped data really does carry
    # 'Destracted Driver Detect'.
    "distracted",
    "destracted",
    # Face recognition. 'afr' and 'biometric' are in NOT_TRAFFIC_MONITORING
    # already; this catches the spelled-out form, which one node uses.
    "facial",
    "facerecognition",
)

# Words meaning "this is not a camera at all".
#
# Enumerated from the measured output of the first national run rather than
# imagined: these are the actual `surveillance:type` strings that arrived on
# traffic-zone nodes. A roadside inductive loop, a weather mast, a transponder
# reader or a vehicle-height sensor is real infrastructure, but drawing it as a
# camera in a category literally named "camera" invents surveillance that is not
# there.
#
# Only consulted when the node shows no evidence of a camera - see
# `looks_like_a_camera`, which is what keeps `'camera;sensor'` (a camera AND a
# sensor) in while dropping a bare `'sensor'`.
NOT_A_CAMERA = (
    "sensor",
    "transponder",
    "weather",
    "nirs",
    "signaltrace",
    "vehicleheight",
    "drone",
    "roadcondition",
)

# Describes WHO is watched rather than whether there is a lens, so unlike
# NOT_A_CAMERA these are not overridable by camera evidence - a camera is
# exactly what they are, and that is the problem.
#
# A camera whose own tagging says it watches people, or serves "public safety",
# is arguably MORE worth the user's attention than a traffic-flow camera, so
# quietly filing it as "noted, lowest concern" in a category that never alerts
# would be precisely the wrong way round. These keep whichever category they
# already had.
NOT_TRAFFIC_PURPOSE = (
    "people",
    "publicsafety",
)

# Evidence that a node really is a camera, matched on the normalised string.
CAMERA_WORDS = ("camera", "cam", "webcam", "ptz", "pantiltzoom", "cctv", "video")


def normalise(value: str) -> str:
    """Lowercase and strip every non-alphanumeric character.

    `Speed Camera`, `speed_camera` and `SpeedCamera` all collapse to
    `speedcamera`, so one token matches every spelling an editor might use.
    Matching raw strings instead is what let four enforcement spellings through
    the first national run.
    """
    return re.sub(r"[^a-z0-9]", "", str(value or "").lower())


def looks_like_a_camera(tags: dict, *normalised: str) -> bool:
    """Whether anything about this node says "camera".

    Either the type strings carry a camera word, or the node carries one of
    OSM's `camera:*` descriptors - which only get added to something with a
    lens.
    """
    if any(word in text for text in normalised for word in CAMERA_WORDS):
        return True
    return any(key in tags for key in ("camera:type", "camera:mount", "camera:direction"))

# The same exclusions as an Overpass regex, applied in the query so a tile's
# response carries ~9.6k nodes nationally instead of ~138k. It is a bandwidth
# and tile-size optimisation ONLY: every element that comes back is still run
# through `classify()`, so a spelling this regex misses is caught in Python
# rather than shipped.
NOT_TRAFFIC_REGEX = "|".join(NOT_TRAFFIC_MONITORING)


class OverpassFailure(Exception):
    pass


def log(message: str) -> None:
    print(message, file=sys.stderr, flush=True)


def build_query(south: float, west: float, north: float, east: float) -> str:
    """The three traffic-monitoring taggings in one union.

    The `surveillance:type` exclusion is applied with `!~ ,i` on the two
    surveillance selectors. Overpass treats a *missing* key as matching a
    negated regex, which is what we want: a traffic-zone camera with no
    `surveillance:type` at all (363 nationally) is still a camera.
    """
    bbox = f"({south:.4f},{west:.4f},{north:.4f},{east:.4f})"
    return (
        f"[out:json][timeout:{QUERY_TIMEOUT}];"
        "("
        f'node["man_made"="surveillance"]["surveillance:zone"="traffic"]'
        f'["surveillance:type"!~"{NOT_TRAFFIC_REGEX}",i]{bbox};'
        f'node["surveillance"="traffic"]'
        f'["surveillance:type"!~"{NOT_TRAFFIC_REGEX}",i]{bbox};'
        f'node["man_made"="monitoring_station"]["monitoring:traffic"]{bbox};'
        ");"
        "out body qt;"
    )


def post_overpass(endpoint: str, query: str) -> list:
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
    except Exception as error:
        raise OverpassFailure(type(error).__name__) from error

    stripped = raw.lstrip()
    if not stripped.startswith("{"):
        raise OverpassFailure("non-JSON response")
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError as error:
        raise OverpassFailure("undecodable JSON") from error

    # Overpass reports failure inside a 200 body too: empty elements plus a
    # remark. Reading that as "no cameras here" would punch a silent hole in
    # the dataset, so it is a failure.
    remark = str(parsed.get("remark", ""))
    lowered = remark.lower()
    if remark and ("error" in lowered or "timed out" in lowered or "out of memory" in lowered):
        raise OverpassFailure(f"remark: {remark[:80]}")

    return parsed.get("elements", [])


_preferred: list = []


def endpoints_in_preference_order() -> list:
    ordered = list(_preferred)
    ordered += [e for e in ENDPOINTS if e not in _preferred]
    return ordered


def probe_endpoints() -> int:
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
        _preferred.extend(alive)
    else:
        log("  WARNING: no endpoint answered the probe; trying anyway")
    return len(alive)


def query_tile(south: float, west: float, north: float, east: float) -> list:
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


def harvest_tile(south, west, north, east, depth, use_cache, stats) -> list:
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


def camera_type(tags: dict) -> str | None:
    """EXACT copy of build_camera_dataset.camera_type().

    Not a near-copy and not an import: this reproduces the key the surveillance
    harvester wrote into the shipped file, so the merge below can find the one
    row that represents this node and relabel it instead of adding a duplicate
    pin beside it. If that harvester's function ever changes, this must change
    with it or the merge silently stops matching and starts appending.
    """
    for key in ("surveillance:type", "surveillance"):
        value = tags.get(key)
        if isinstance(value, str) and value.strip():
            return value.strip()[:24]
    return None


def classify(tags: dict) -> str | None:
    """Whether this node is a traffic / road-monitoring camera.

    Returns [TYPE_TRAFFIC] or None to drop. The order here is load-bearing and
    the exclusions come first; see the module docstring for the DC control run
    that proved why.
    """
    stype = normalise(tags.get("surveillance:type"))
    surveillance = normalise(tags.get("surveillance"))
    highway = str(tags.get("highway", "")).lower()
    man_made = str(tags.get("man_made", "")).lower()
    zone = str(tags.get("surveillance:zone", "")).lower()

    # 1. Device-type exclusions, before anything else. A plate reader in the
    #    traffic zone is a plate reader.
    #
    #    Checked against BOTH keys, not just `surveillance:type`. This rule
    #    originally tested `surveillance:type` alone, and the first national run
    #    caught the hole: `camera_type()` - and OSM practice - falls back to the
    #    `surveillance` key when `surveillance:type` is absent, so a plate
    #    reader tagged `surveillance=alpr` with no `surveillance:type` carried
    #    an empty stype, matched nothing here, and was relabelled as a benign
    #    non-alerting traffic camera. Exactly one row in the country, and
    #    exactly the failure this exclusion exists to prevent. The tell was the
    #    merge diff: the shipped file's `alpr` row count dropped 22 -> 21.
    for token in NOT_TRAFFIC_MONITORING:
        if token in stype or token in surveillance:
            return None

    # 1b. Enforcement and biometric vocabulary, on both keys and normalised.
    for token in ENFORCEMENT_WORDS:
        if token in stype or token in surveillance:
            return None

    # 1c. Cameras pointed at people rather than at traffic. Not overridable.
    for token in NOT_TRAFFIC_PURPOSE:
        if token in stype or token in surveillance:
            return None

    # 1d. Things that are not cameras, unless the node shows it has one.
    #
    #     The override is load-bearing and measured: ~50 traffic-zone nodes are
    #     typed `sensor`, `weather`, `NIRS` or `Road Conditions` while ALSO
    #     carrying `camera:type` / `camera:mount`. Somebody mapped a lens on
    #     them, and a road-weather or road-condition camera is a real
    #     roadside camera - so camera evidence wins over a loose type word.
    #     A bare `sensor` with no camera tag stays dropped.
    if not looks_like_a_camera(tags, stype, surveillance):
        for token in NOT_A_CAMERA:
            if token in stype or token in surveillance:
                return None

    # 2. Enforcement exclusions. These nodes belong to the enforcement
    #    harvester's two categories and already have their own pins; a second
    #    non-alerting pin on top of a speed camera would be worse than no pin.
    #
    #    Note what is NOT excluded: `highway=traffic_signals`. That tag means
    #    the node is also a traffic signal, not that it enforces anything - DC
    #    carries it on ordinary monitoring cameras at junctions. Only the
    #    `enforcement` key and the two enforcement `highway` values count.
    if "enforcement" in tags:
        return None
    if highway in ("speed_camera", "enforcement"):
        return None

    # 3. A monitoring station is only a camera when it says it has one.
    #
    #    `man_made=monitoring_station` + `monitoring:traffic=yes` is a traffic
    #    monitoring site, which across the US is far more often an inductive
    #    loop, a radar counter or a weigh-station telemetry mast than a camera
    #    (935 nationally, of which 628 carry a camera tag). Drawing a loop
    #    detector as a camera would be inventing surveillance, so the camera
    #    tag is required rather than assumed.
    if man_made == "monitoring_station":
        if "camera:type" in tags or "camera:mount" in tags or "camera:direction" in tags:
            return TYPE_TRAFFIC
        return None

    # 4. The two surveillance taggings. Either the zone key or the older
    #    `surveillance=traffic` value is enough, having survived the exclusions.
    if zone == "traffic" or surveillance == "traffic":
        return TYPE_TRAFFIC

    return None


def drop_reason(tags: dict) -> str:
    """Why classify() refused this node, for the control run's report.

    A bare count of drops cannot distinguish "the exclusion rules are working"
    from "the query is returning something unexpected", and that distinction is
    the entire point of running a positive control.
    """
    stype = normalise(tags.get("surveillance:type"))
    surveillance = normalise(tags.get("surveillance"))
    highway = str(tags.get("highway", "")).lower()
    for token in NOT_TRAFFIC_MONITORING:
        if token in stype or token in surveillance:
            return f"device type excluded ({token!r})"
    for token in ENFORCEMENT_WORDS:
        if token in stype or token in surveillance:
            return f"enforcement/biometric word excluded ({token!r})"
    for token in NOT_TRAFFIC_PURPOSE:
        if token in stype or token in surveillance:
            return f"watches people, not traffic ({token!r})"
    if not looks_like_a_camera(tags, stype, surveillance):
        for token in NOT_A_CAMERA:
            if token in stype or token in surveillance:
                return f"not a camera ({token!r})"
    if "enforcement" in tags:
        return f"carries enforcement={tags.get('enforcement')!r}"
    if highway in ("speed_camera", "enforcement"):
        return f"highway={highway!r}"
    if str(tags.get("man_made", "")).lower() == "monitoring_station":
        return "monitoring_station with no camera tag (sensor, not a camera)"
    return "no traffic zone or surveillance=traffic"


def load_existing(path: str) -> list:
    if not os.path.exists(path):
        return []
    with open(path, "r", encoding="utf-8") as handle:
        return json.load(handle)


def app_classify(type_value, *, with_traffic_rule: bool) -> str:
    """A faithful port of the app's classifyCameraType(), both before and after.

    Used by --verify-no-reclassify to prove, over every row in the shipped
    file, that adding the `traffic_dot_camera` rule moves nothing that was
    already there. Kept in step with CameraData.kt by hand; the point is to
    catch a loose token, and a loose token here would be the same mistake.
    """
    value = (type_value or "").lower().strip()
    if not value:
        return "OTHER"
    if "alpr" in value or "alrp" in value or "anpr" in value:
        return "ALPR"
    if any(
        token in value
        for token in (
            "gunshot", "gun_shot", "gun shot", "gun-shot", "shotspotter",
            "shot_spotter", "shot spotter", "gunfire", "acoustic_detection",
        )
    ):
        return "GUNSHOT"
    if with_traffic_rule and "traffic_monitoring_camera" in value:
        return "TRAFFIC"
    if "red_light_camera" in value:
        return "RED_LIGHT"
    if "speed_camera" in value:
        return "SPEED"
    if any(
        token in value
        for token in ("camera", "webcam", "ptz", "pan tilt zoom", "red_light", "traffic")
    ):
        return "CAMERA"
    return "OTHER"


def verify_no_reclassify(path: str) -> int:
    """Diff old-versus-new app classification across every existing record."""
    existing = load_existing(path)
    changed = collections.Counter()
    near_misses = collections.Counter()
    for entry in existing:
        raw = entry.get("type")
        before = app_classify(raw, with_traffic_rule=False)
        after = app_classify(raw, with_traffic_rule=True)
        if before != after:
            changed[(raw, before, after)] += 1
        if raw and "traffic" in str(raw).lower():
            near_misses[raw] += 1

    log(f"scanned {len(existing)} existing records")
    log("")
    log("rows whose type string contains 'traffic' (the near misses that COULD move):")
    for raw, count in near_misses.most_common():
        log(f"  {count:6d}  {raw!r} -> {app_classify(raw, with_traffic_rule=True)}")
    log(f"  total near misses: {sum(near_misses.values())}")
    log("")
    total_changed = sum(changed.values())
    log(f"reclassified by adding the traffic rule: {total_changed}")
    for (raw, before, after), count in changed.most_common():
        log(f"  {count:6d}  {raw!r}  {before} -> {after}")
    return 0 if total_changed == 0 else 1


def control_run() -> int:
    """One query over the dense positive control, with the tag split printed.

    A zero from a broken query is indistinguishable from honest absence, so a
    nationwide total is not trustworthy until this has been read. It prints the
    raw tag combinations BEFORE classification and the classifier's split
    after, and checks the two add up.
    """
    south, west, north, east = CONTROL_BBOX
    log(f"control run over [{south},{west},{north},{east}] (Washington DC)")

    # Deliberately the UNFILTERED query, so the exclusion rule is measured
    # rather than hidden inside the Overpass regex.
    unfiltered = (
        f"[out:json][timeout:{QUERY_TIMEOUT}];"
        "("
        f'node["man_made"="surveillance"]["surveillance:zone"="traffic"]'
        f"({south},{west},{north},{east});"
        f'node["surveillance"="traffic"]({south},{west},{north},{east});'
        f'node["man_made"="monitoring_station"]["monitoring:traffic"]'
        f"({south},{west},{north},{east});"
        ");"
        "out body qt;"
    )
    elements = post_overpass(endpoints_in_preference_order()[0], unfiltered)
    log(f"raw nodes = {len(elements)}")
    log("")
    log("tag combinations as they actually arrive:")
    combos = collections.Counter(
        (
            tags.get("surveillance:type"),
            tags.get("surveillance:zone"),
            tags.get("surveillance"),
            tags.get("man_made"),
            tags.get("highway"),
        )
        for tags in (element.get("tags") or {} for element in elements)
    )
    for combo, count in combos.most_common(12):
        log(f"  {count:5d}  type={combo[0]!r} zone={combo[1]!r} surv={combo[2]!r} "
            f"man_made={combo[3]!r} highway={combo[4]!r}")

    log("")
    kept = 0
    dropped: collections.Counter = collections.Counter()
    for element in elements:
        tags = element.get("tags") or {}
        if classify(tags) == TYPE_TRAFFIC:
            kept += 1
        else:
            dropped[drop_reason(tags)] += 1
    log(f"classified as traffic monitoring : {kept}")
    log(f"dropped                          : {sum(dropped.values())}")
    for reason, count in dropped.most_common(10):
        log(f"    {count:5d}  {reason}")
    log("")
    if kept + sum(dropped.values()) != len(elements):
        log("MISMATCH: the split does not add up to the raw count")
        return 1
    log(f"split adds up: {kept} + {sum(dropped.values())} = {len(elements)}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--region", action="append", choices=sorted(REGIONS), default=None)
    parser.add_argument("--no-cache", action="store_true")
    parser.add_argument("--cameras", default=CAMERAS_PATH, help="dataset to merge into")
    parser.add_argument("--traffic-out", default=None, help="also write the raw traffic set")
    parser.add_argument("--no-merge", action="store_true", help="do not touch the camera dataset")
    parser.add_argument("--probe-only", action="store_true", help="probe endpoints and exit")
    parser.add_argument("--control-run", action="store_true", help="dense positive control, then exit")
    parser.add_argument(
        "--verify-no-reclassify",
        action="store_true",
        help="diff app classification over the shipped file and exit",
    )
    args = parser.parse_args()

    if args.verify_no_reclassify:
        return verify_no_reclassify(args.cameras)

    log("probing Overpass endpoints")
    alive = probe_endpoints()
    if args.probe_only:
        log(f"alive endpoints: {alive}")
        return 0 if alive else 1
    if args.control_run:
        return control_run()

    use_cache = not args.no_cache
    regions = args.region or [r for r in REGION_ORDER if r in REGIONS]
    stats = {"queried": 0, "cached": 0, "failed": 0, "failed_tiles": []}

    by_id: dict = {}
    started = time.time()

    for name in regions:
        tiles = tiles_for(REGIONS[name])
        log(f"{name}: {len(tiles)} tiles")
        for south, west, north, east in tiles:
            for element in harvest_tile(south, west, north, east, 0, use_cache, stats):
                if element.get("type") != "node":
                    continue
                if element.get("lat") is None or element.get("lon") is None:
                    continue
                by_id[int(element["id"])] = element

    # Classify, round, dedupe on position exactly like the other two
    # harvesters: one gantry is routinely mapped as several nodes that are
    # identical once rounded to ~1.1 m.
    entries = []
    seen = set()
    dropped = 0
    operators: collections.Counter = collections.Counter()
    # (lat, lon, original surveillance type) -> the row the surveillance
    # harvester would have written for this same node.
    origin_keys: dict = {}

    for element in by_id.values():
        tags = element.get("tags") or {}
        if classify(tags) != TYPE_TRAFFIC:
            dropped += 1
            continue
        lat = round(float(element["lat"]), 5)
        lon = round(float(element["lon"]), 5)
        key = (lat, lon)
        if key in seen:
            continue
        seen.add(key)
        operators[tags.get("operator") or "(no operator tag)"] += 1
        origin_keys[(lat, lon, camera_type(tags))] = True
        entries.append({"lat": lat, "lon": lon, "type": TYPE_TRAFFIC})

    entries.sort(key=lambda c: (c["lat"], c["lon"]))

    log("")
    log(f"raw nodes        : {len(by_id)}")
    log(f"traffic cameras  : {len(entries)}")
    log(f"dropped (other)  : {dropped}")
    log(f"tiles queried    : {stats['queried']} (cached {stats['cached']}, failed {stats['failed']})")
    log("")
    log("top operators (honesty check on the 'DOT' half of the label):")
    for operator, count in operators.most_common(12):
        log(f"  {count:6d}  {operator}")

    if args.traffic_out:
        os.makedirs(os.path.dirname(args.traffic_out), exist_ok=True)
        with open(args.traffic_out, "w", encoding="utf-8") as handle:
            json.dump(entries, handle, separators=(",", ":"), ensure_ascii=False)
        log(f"traffic set      : {args.traffic_out} ({os.path.getsize(args.traffic_out)} bytes)")

    if not args.no_merge:
        existing = load_existing(args.cameras)
        before = len(existing)

        # Drop any previous run's traffic entries so a re-run replaces rather
        # than duplicates them. Only the one reserved string is touched; every
        # other entry is passed through, which is what makes this repeatable.
        kept = [
            e
            for e in existing
            if e.get("type") != TYPE_TRAFFIC and e.get("type") not in LEGACY_TRAFFIC_TYPES
        ]
        removed_stale = before - len(kept)

        # RELABEL, don't append. Drop the surveillance harvester's own row for
        # each node we are about to emit, matched on the exact key it wrote -
        # position AND original type - so a pole carrying both an ALPR and a
        # traffic camera keeps its ALPR row untouched.
        relabelled = 0
        survivors = []
        for entry in kept:
            key = (entry.get("lat"), entry.get("lon"), entry.get("type"))
            if key in origin_keys:
                relabelled += 1
                continue
            survivors.append(entry)

        # Co-location with a plate reader is EXPECTED, and must not be filtered.
        #
        # This block used to drop any traffic row landing on a position already
        # held by an ALPR or enforcement row, on the theory that a collision
        # could only mean the exclusion rule had leaked. That theory was wrong
        # twice over, and the first full run proved it:
        #
        #   1. It is not a leak. All 379 colliding nodes in the national run are
        #      genuine `surveillance:type=camera` + `surveillance:zone=traffic`
        #      nodes, and ZERO carry an excluded token. They collide with
        #      *separate* ALPR nodes that round to the same position - a plate
        #      reader and a traffic camera on one gantry, within 1.1 m. The
        #      exclusion rule works per node, on tags, and cannot be judged by
        #      what a neighbouring node is.
        #
        #   2. The filter destroyed data. The relabel step above had already
        #      removed each of those nodes' original surveillance row, so
        #      dropping the replacement deleted 379 real cameras from the
        #      dataset and put nothing back. A guard meant to prevent a wrong
        #      pin was silently removing right ones.
        #
        # The dataset's own model settles it: build_camera_dataset dedupes on
        # (lat, lon, TYPE), not on position, so several devices at one position
        # have always been several rows. A traffic camera beside a plate reader
        # is exactly that case.
        #
        # The count is still worth printing - "this pole also carries an ALPR"
        # is real information - so it is reported as a fact rather than a
        # warning, and nothing is filtered on it.
        co_located_positions = {
            (e.get("lat"), e.get("lon"))
            for e in survivors
            if str(e.get("type") or "").lower() in ("alpr", TYPE_SPEED, TYPE_RED_LIGHT)
        }
        shared_pole = [e for e in entries if (e["lat"], e["lon"]) in co_located_positions]
        added = entries

        merged = survivors + added
        merged.sort(key=lambda c: (c["lat"], c["lon"], str(c.get("type") or "")))
        with open(args.cameras, "w", encoding="utf-8") as handle:
            json.dump(merged, handle, separators=(",", ":"), ensure_ascii=False)
        log("")
        log(f"merge: {before} existing")
        log(f"       - {removed_stale} stale traffic rows from a previous run")
        log(f"       - {relabelled} surveillance rows RELABELLED as traffic")
        log(f"       + {len(added)} traffic rows")
        log(f"       = {len(merged)} total")
        log(f"  of the {len(entries)} harvested, {len(entries) - relabelled} were new pins, "
            f"{relabelled} were already in the file as plain surveillance")
        log(f"  sharing a position with a plate reader or enforcement camera: "
            f"{len(shared_pole)} (kept - one pole, two real devices, two rows)")
        if len(merged) != len(survivors) + len(entries):
            log("  ERROR: merge arithmetic does not balance")
            return 1
        log(f"output: {args.cameras} ({os.path.getsize(args.cameras)} bytes)")

    elapsed = time.time() - started
    log(f"elapsed          : {elapsed:.0f}s")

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
