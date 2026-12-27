# build-traffic-camera-dataset

Harvests **traffic / road-monitoring cameras** across the United States from
OpenStreetMap and merges them into `data/cameras-us.json` under the reserved
type string `traffic_monitoring_camera`.

> The category is named "road-monitoring", not "DOT". About 9% of the harvest is
> Canadian municipal cameras (see *the box is not only the United States*
> below), and a US state Department of Transportation is the wrong owner for a
> *Ville de Montréal* camera. The reserved type string also reaches the screen —
> the app's tap popup shows the raw type, as it already does for `speed_camera`
> — so a US-only word there would have been visible to users outside the US.

**This runs at build time, on a developer machine. The app never executes it.**
The app downloads one static file from a URL that is identical for every user,
so no user coordinate is ever sent anywhere.

## What counts as a traffic camera here

The target is the camera a driver passes on a highway or at a junction: a state
DOT / 511 / city-traffic **monitoring** camera. It is not a plate reader and not an
enforcement camera, and keeping it apart from both is the entire point of the
category.

Three taggings are queried:

| Tagging | CONUS nodes |
| --- | --- |
| `man_made=surveillance` + `surveillance:zone=traffic` | 138,604 |
| `surveillance=traffic` (the older variant key) | 14,900 |
| `man_made=monitoring_station` + `monitoring:traffic` | 935 |

Three more were measured and are **deliberately not queried**, because each
returns exactly zero nodes across CONUS: `highway=camera`,
`highway=traffic_camera`, `traffic_camera=*`. A query for a tag with no
instances is not harmless — it costs a tile's worth of wall clock and invites
the belief that the dataset covers something it does not.

## The trap this tool exists to avoid

**`surveillance:zone=traffic` is not the device, it is where the device
points.** Of the 138,604 traffic-zone nodes in the country, **129,014 are plate
readers** — a Flock or Motorola ALPR carries that zone tag because it watches
the roadway.

Classifying on the zone alone would have moved 129,014 plate readers into a
category that is deliberately non-alerting, silently switching off the ALPR
proximity alert across most of the US. A positive control over Washington DC
caught it before any of this shipped: 484 nodes there, of which 437 are ALPR.

So the device type is an **exclusion rule applied first**, not a hint:

- `surveillance:type` naming a plate reader (`alpr`, `alrp`, `anpr`), gunshot
  detection (`gun`, `shot`), speed radar (`radar`), or face recognition (`afr`,
  `biometric`) → dropped.
- Enforcement vocabulary (`red_light`, `red_signal`, `traffic_signals`,
  `maxspeed`, `average_speed`, `speed_camera`) on **either** surveillance key →
  dropped. The same DC control run found three nodes tagged
  `surveillance:type=camera` + `surveillance:zone=traffic` +
  `surveillance=red_light`; the first two tags admit them and the third says
  plainly what they are.
- Any node carrying an `enforcement` key, or `highway=speed_camera` /
  `highway=enforcement` → dropped. It already has a pin in its own category.
- `man_made=monitoring_station` is only emitted when it **also carries a camera
  tag** (`camera:type`, `camera:mount` or `camera:direction`). Across the US
  935 traffic monitoring stations are mapped and only 628 carry one; the rest
  are inductive loops, radar counters and weigh-station telemetry masts.
  Drawing a loop detector as a camera would be inventing surveillance.
- Device words that are **not a camera at all** (`sensor`, `transponder`,
  `weather`, `nirs`, `signaltrace`, `vehicleheight`, `drone`, `roadcondition`)
  → dropped, *unless* the node carries a `camera:*` descriptor. That override is
  measured, not assumed: ~50 traffic-zone nodes are typed `sensor` or `weather`
  while also carrying `camera:type`, and a DOT road-weather camera is a real
  roadside camera. A bare `sensor` with no camera tag stays dropped.
- Words describing **who is watched** rather than whether there is a lens
  (`people`, `publicsafety`) → dropped, and *not* overridable by camera
  evidence. A camera whose own tagging says it watches people deserves more of
  the user's attention than a flow camera, so filing it under "lowest concern"
  in a category that never alerts would be exactly the wrong way round.

### All matching is separator-insensitive

Every token above is matched against a **normalised** string — lowercased with
every non-alphanumeric character stripped — so `Speed Camera`, `speed_camera`
and `SpeedCamera` all collapse to `speedcamera`.

This is not tidiness. The first national run matched raw strings and leaked
four separate enforcement spellings into the benign category: `'Speed Camera'`,
`'Speed'`, `'speed'` and `'RedLight'`, plus `'facial recognition'`,
`'stop sign violation came'` and `'Destracted Driver Detect'` (the misspelling
is in the source data). Normalising closes that entire class of miss at once.

### Both keys, always

Exclusions are tested against `surveillance:type` **and** `surveillance`.
`camera_type()` falls back to the `surveillance` key when `surveillance:type` is
absent, so a plate reader tagged `surveillance=alpr` with no `surveillance:type`
had an empty type string, matched no exclusion, and was relabelled as a benign
non-alerting traffic camera. One row in the country — and exactly the failure
the exclusion exists to prevent. The tell was the merge diff: the shipped file's
`alpr` count dropped 22 → 21.

Note what is **not** excluded: `highway=traffic_signals`. That tag means the
node is also a traffic signal, not that it enforces anything — DC carries it on
ordinary monitoring cameras at junctions.

## Relabelling, not appending

Roughly 9,100 of these nodes were **already** in `data/cameras-us.json`, written
by `build-camera-dataset` as plain `type=camera`, because that harvester records
`surveillance:type` and never looked at `surveillance:zone`. Most of this
category is therefore a relabel of rows that already ship, not new pins —
appending would have put a second pin on top of every one of them.

The merge reproduces the **exact key** the surveillance harvester wrote
(`camera_type()` here is a copy of its function) and removes that one row before
adding the traffic row. Matching on the full `(lat, lon, original type)` key
rather than on position alone is what makes it safe: a pole carrying both an
ALPR and a traffic camera is two rows in the file, and only the traffic one is
touched.

> `camera_type()` is a copy, not an import. If `build_camera_dataset.py`'s
> version ever changes, this one must change with it, or the merge silently
> stops matching and starts appending duplicate pins.

### Co-location is kept, never filtered

377 of these cameras sit on a position already held by a plate reader or an
enforcement camera — one gantry carrying two real devices, mapped as two OSM
nodes that round to the same 1.1 m.

An earlier version of the merge **dropped** those, on the theory that a position
collision could only mean the exclusion rule had leaked. That was wrong twice
over, and the first national run proved it: zero of the colliding nodes carried
an excluded token, and because the relabel step had already removed each one's
original row, dropping the replacement **deleted 379 real cameras from the
dataset and put nothing back**. A guard meant to prevent one wrong pin was
silently removing right ones.

The dataset's own model settles it — `build_camera_dataset` dedupes on
`(lat, lon, type)`, not on position, so several devices at one spot have always
been several rows. The count is still printed, because "this pole also carries a
plate reader" is real information, but nothing is filtered on it.

The merge is repeatable: a re-run first drops every existing
`traffic_monitoring_camera` row, so running it twice replaces rather than
duplicates.

## Re-running it

```bash
python3 tools/build-traffic-camera-dataset/build_traffic_camera_dataset.py
```

Python 3.9+, standard library only — no pip install, no API key, no account.

| Flag | Effect |
| --- | --- |
| `--control-run` | One query over the dense DC control. Prints raw tag combinations, the classifier's split, and checks the two add up. **Run this after any change to `classify()`.** |
| `--verify-no-reclassify` | Diffs the app's old-versus-new classification across every row in the shipped file. Must print 0. |
| `--probe-only` | Probe the Overpass endpoints and exit. |
| `--region conus` | Harvest one region (repeatable). |
| `--no-cache` | Ignore the tile cache and re-query everything. |
| `--traffic-out PATH` | Also write the raw traffic set on its own. |
| `--no-merge` | Do not touch `data/cameras-us.json`. |

Tiles are cached under `.cache/` (git-ignored), separate from the other two
harvesters' caches because the query is different and a shared cache key would
serve one tool the other's answers.

## Coverage, stated honestly

OSM's coverage of traffic cameras is **partial**. Around ten thousand are mapped
nationwide; the true number of DOT CCTV cameras is materially higher, because
mapping them is volunteer work and most states' 511 camera inventories have
never been imported. Some cameras Charlie drives past are simply not in OSM, and
no amount of harvesting fixes that.

Pulling the full 50-state DOT/511 feeds is a separate and much bigger job: fifty
different APIs, fifty licences, most of them requiring a live per-request fetch
that would defeat the on-device model this app is built on. It is out of scope
here, and the app's map footer says the coverage is partial rather than
implying completeness.

## Output format

Rows merged into the shared minified array, sorted by latitude then longitude:

```json
{"lat":38.89517,"lon":-77.02142,"type":"traffic_monitoring_camera"}
```

Coordinates are rounded to 5 decimal places (~1.1 m) and deduplicated on
position, exactly like the other two harvesters.

## Last run

| | |
| --- | --- |
| Date | 2026-12-27 |
| Traffic cameras | 10,628 |
| Of those, already in the file as plain surveillance | 9,989 (relabelled) |
| Of those, genuinely new pins | 639 |
| Sharing a pole with a plate reader / enforcement cam | 377 (kept) |
| Dataset rows | 197,354 → 197,993 |
| Tiles queried | 77 (0 failed, 5 subdivided) |
| Elapsed | ~29 min |

Top operators, as the honesty check on who actually runs these:

| Operator | Cameras |
| --- | --- |
| *(no operator tag)* | 7,054 |
| Ville de Montréal | 427 |
| City of Ottawa | 384 |
| Utah DOT | 357 |
| California Highway Patrol | 348 |
| Washington State DOT | 183 |
| Massachusetts DOT | 163 |
| Minnesota DOT | 157 |
| Caltrans | 124 |
| Texas DOT | 123 |

**Two thirds carry no operator tag at all.** That is the main reason the
category is named for what the camera *watches* rather than for who owns it:
ownership is unknown for most of these pins, while "it monitors a road" is true
of every one of them.

### Known: the box is not only the United States

The CONUS bounding box reaches 49.6°N, which includes southern Canada, so the
run picks up roughly **940 Canadian municipal cameras** (Montréal 427, Ottawa
384, MTO 77 and others) — about 9% of the category. They are genuine traffic
monitoring cameras and useful to anyone driving near the border, but "DOT" was
the wrong word for a *Ville de Montréal* camera — which is why the label now
reads "road-monitoring" instead.

This is inherited, not new: the same bounding box is used by
`build-camera-dataset`, and the already-shipped file carries ~4,800 rows in the
same region. The new category is simply more visibly affected, because Montréal
and Ottawa have mapped their traffic cameras far more thoroughly than most US
cities have. Flagged for a decision rather than silently clipped — removing them
would make the app worse near the border, and clipping only this one category
would be inconsistent with the other two harvesters.

## Shipping rule

**The regenerated dataset and the app's classifier rule must land in the same
commit.** `Tuning.DATASET_URL` points at the default branch, so the data file
reaches every installed build ahead of any app change. Merging the data alone
would hand existing installs rows typed `traffic_monitoring_camera` that their older
`classifyCameraType()` sorts into the generic camera bucket — the new pins would
appear in cyan, in the wrong category, with no toggle. The pins appear correctly
on merge, and the two halves cannot land separately.
