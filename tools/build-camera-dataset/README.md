# build-camera-dataset

Harvests `man_made=surveillance` nodes across the United States from
OpenStreetMap and writes `data/cameras-us.json`.

**This runs at build time, on a developer machine. The app never executes it.**
That separation is the whole point of Stage 4: the app downloads one static
file from a URL that is identical for every user, so no user coordinate is ever
sent anywhere.

## Re-running it

```bash
python3 tools/build-camera-dataset/build_camera_dataset.py
```

Python 3.9+, standard library only — no pip install, no API key, no account.

Useful flags:

| Flag | Effect |
| --- | --- |
| `--region conus` | Harvest one region (repeatable). Choices: `conus`, `alaska`, `aleutians`, `hawaii`, `puerto-rico`, `guam-cnmi`, `american-samoa`. |
| `--no-cache` | Ignore the tile cache and re-query everything. |
| `--out PATH` | Write somewhere other than `data/cameras-us.json`. |

Then commit the regenerated file:

```bash
git add data/cameras-us.json
git commit -m "Refresh camera dataset"
```

The app picks it up automatically: it re-downloads whenever its cached copy is
older than seven days (`Tuning.DATASET_MAX_AGE_MS`).

## How it behaves

- **Endpoints are probed once** at startup and the live ones are used first.
  Most of the public Overpass fleet is down at any given moment, and
  rediscovering that per tile previously cost minutes of wall clock per tile.
- **Tiles subdivide on failure.** Each region starts on a coarse grid; any tile
  Overpass cannot serve is split into quarters and retried, down to
  `MAX_DEPTH`. Dense areas such as southern California and the northeast
  corridor reliably need this.
- **Failure is never mistaken for emptiness.** A 5xx, an XHTML error page
  served as HTTP 200, or a 200 whose JSON carries an error `remark` are all
  treated as failures. Accepting any of them would silently punch a
  camera-shaped hole in the dataset, and the app would render that hole as a
  confident green "Clear".
- **Tiles are cached** under `.cache/` (git-ignored), so an interrupted run
  resumes instead of re-querying. The script exits non-zero and lists the
  bounding boxes if anything failed at max depth.
- **Results are deduplicated** by node id *and* by rounded position. Directional
  ALPR installations are routinely mapped as several nodes on one point; those
  duplicates only inflate the file and cannot change a nearest-camera distance.

## Output format

A minified JSON array, sorted by latitude then longitude so refresh diffs stay
meaningful:

```json
[{"lat":40.74812,"lon":-73.98566,"type":"ALPR"},{"lat":40.74899,"lon":-73.98471}]
```

Coordinates are rounded to 5 decimal places (~1.1 m). `type` comes from
`surveillance:type`, falling back to `surveillance`, and is omitted when absent.

## Last run

| | |
| --- | --- |
| Date | 2026-12-20 |
| Cameras | 195,110 |
| Tiles queried | 107 (0 failed) |
| Size | 9.3 MB raw, ~1.4 MB gzipped over the wire |
| Elapsed | ~58 min |

Type breakdown: ALPR 147,500 · camera 37,675 · gunshot_detector 4,286 ·
untagged 3,556 · other 2,093.

## Scheduling a refresh

Nothing is scheduled yet. When it is, the job needs to run the script, commit
the result, and push — the app requires no release, since it fetches the raw
file. Budget around an hour and expect the public Overpass instances to be
flaky; the script's retry and subdivision logic is what absorbs that.
