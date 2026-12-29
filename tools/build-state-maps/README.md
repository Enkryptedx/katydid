# build-state-maps

Cuts one US state (or DC) out of the Protomaps daily planet build as a
PMTiles vector archive, clipped to its real Census boundary, max zoom 14, and
records exactly where it came from. The app downloads these as offline state
maps (`StateMapCatalog.kt` carries the fingerprints).

```
python3 tools/build-state-maps/build_state_map.py KY            # build
python3 tools/build-state-maps/build_state_map.py TX --dry-run  # size only
python3 tools/build-state-maps/build_state_map.py --list        # 51 codes
```

Needs only `pmtiles` (`brew install pmtiles`) and a bare `python3`: the
shapefile and DBF readers are in the script, so nothing is pip-installed.

## Rules the script enforces

- **Checks free disk first** and stops under 20 GB (`--min-free-gb`).
- **Never fetches the planet.** `pmtiles extract` reads the remote archive over
  HTTP range requests; a state is ~100-200 requests.
- **Cuts to the boundary, not a bbox** (`--region`), from
  `cb_2023_us_state_500k` (Census cartographic boundary, 1:500k).
- **Works outside the repo** (`~/katydid-maps-work`, override with `--work`).
  `*.pmtiles` is gitignored as well; map files are never committed.
- **Records provenance** beside each file as `<CODE>.json`: bytes, SHA-256,
  Protomaps build date, OSM replication time (read from the archive itself -
  it dates the data, the filename only dates the render), planetiler and
  schema versions, boundary vintage.

## Publishing

Assets go on a GitHub Release of `Enkryptedx/katydid` named
`state-maps-<build>`, one `.pmtiles` and its `.json` per state. Upload one
state at a time, check the asset size against the record, then delete the
working copy. The app's catalog URL form is

```
https://github.com/Enkryptedx/katydid/releases/download/state-maps-<build>/katydid-<CODE>-z14-<build>.pmtiles
```

and the SHA-256 shipped in the APK must match the record, or the app rejects
the download.

## Published

- `state-maps-20261228` (2026-12-28): KY 105,729,755 B, IN 137,703,050 B. Both
  downloaded back from the public URLs and SHA-256-verified against `records/`.

## Records

`records/` holds the provenance JSON for every state that has been built or
measured, copied from the work directory. These are a few hundred bytes each
and are the only thing from a build that is committed.

## Attribution

Map data © OpenStreetMap contributors, available under the Open Database License (ODbL):
<https://www.openstreetmap.org/copyright> · <https://opendatacommons.org/licenses/odbl/1-0/>

Tiles built with [Protomaps](https://protomaps.com/) (basemap build, planetiler).
State and DC boundaries: **US Census Bureau** `cb_2023_us_state_500k` cartographic
boundary files (public domain).

The archive metadata carries the same attribution, and the release page repeats it.
