# build-places-dataset

Harvests important places across the 50 states + DC from OpenStreetMap and
writes `data/places-us.json`.

**This runs at build time, on a developer machine. The app never executes it.**
The app reads one static bundled file, identical for every user, so no user
coordinate is ever sent anywhere.

## Why not the state maps' `pois` layer

The state maps already carry a `pois` layer, but it drops far too much to be
usable: the DC file holds **8 pharmacies**, while DC has roughly 50 CVS stores
alone. Places are therefore gathered once here and bundled, the same way the
camera list is.

## Running it

```bash
python3 tools/build-places-dataset/build_places_dataset.py
```

Python 3.9+, standard library only — no pip install, no API key, no account.

| Flag | Effect |
| --- | --- |
| `--region conus` | Harvest one region (repeatable): `conus`, `alaska`, `aleutians`, `hawaii`. |
| `--no-cache` | Ignore the tile cache and re-query everything. |
| `--out PATH` | Write somewhere other than `data/places-us.json`. |

**It is resumable.** Every tile's response is cached under `.cache/`, so a run
that is killed or that loses the network re-reads what it already has and
queries only the remainder. Re-run the same command to resume; the exit status
is non-zero while any tile is still failing.

It refuses to start, and re-checks every 25 queries, if the Mac has less than
**20 GB** free.

## Groups

Seven, each pinned to the tag that actually carries it. The query uses `nwr`
(node + way + relation) with `out center`, so a place mapped as a **building**
comes back with a computed centre instead of being missed — which is most
hospitals, supermarkets and fire stations.

| Group | OSM tag |
| --- | --- |
| hospital | `amenity=hospital` |
| pharmacy | `amenity=pharmacy` |
| fire_station | `amenity=fire_station` |
| police | `amenity=police` |
| fuel | `amenity=fuel` |
| supermarket | `shop=supermarket` |
| drinking_water | `amenity=drinking_water` |

Hospitals carry `er: 1` **only** when OSM says `emergency=yes`. Anything else
is left unset and the app reads it as "emergency room not listed". There is no
inferring an ER from bed count, name or size — a wrong yes sends somebody to a
building that cannot treat them.

## What is deliberately excluded

- **Shelters of every kind, entirely.** Some are refuges for people hiding from
  abuse, and publishing their coordinates could put someone in danger. None of
  the seven groups *is* a shelter, so the guard covers the overlap case — a
  site tagged both. Do not relax it to improve a thin count.
- Anything tagged private, closed, disused, abandoned, demolished, under
  construction or proposed.

## Fields kept

Group, position, name or brand, and the ER mark. Nothing else. **No phone
numbers and no people's names** — `operator` is not carried either, because it
is an individual's name on some rural fire stations.

## Duplicates

The same place mapped both as a point and as a building is one place when the
two are within **100 m** with the same group and the same name. The building
centroid wins: a building's centre is where the place is, while the node may
sit on an entrance or a label anchor. Unnamed places are never deduped — two
unnamed drinking fountains 40 m apart are two fountains.


## Sources and licenses

Three sources. Each licence page was read directly from the publisher before
any data was used — not from a search result or a summary.

### 1. OpenStreetMap (all seven groups)

- **Licence:** ODbL 1.0 — <https://openstreetmap.org/copyright>
- Accessed through the Overpass API.
- Attribution required: **© OpenStreetMap contributors**.

### 2. USGS National Structures Dataset (hospitals, fire/EMS, police)

- **Licence page read:**
  <https://www.usgs.gov/information-policies-and-instructions/copyrights-and-credits>
- **Verbatim:** "USGS-authored or produced data and information are considered
  to be in the U.S. Public Domain."
- **Verdict: U.S. Public Domain.** Clears the public-domain requirement.
- USGS asks that credit be given; the citation form they give is
  `Credit: U.S. Geological Survey`. Carried beside the data and in About.
- **Prisons are deliberately not taken from this source.**

### 3. All The Places (US chains: pharmacies, fuel, supermarkets)

- **Licence page read:** <https://alltheplaces.xyz/>
- **Verbatim:** "The downloads provided above and the data contained therein
  are released under Creative Commons' CC-0 waiver. The spider software that
  produces this data is licensed under the MIT license."
- **Verdict: data CC0**, software MIT. Clears the CC0 requirement. Only the
  data is used; none of their spider code is vendored.
- Downloads are gzipped ndjson, one GeoJSON feature per line, refreshed
  weekly. Only the specific brand files needed are fetched, never the full
  45M-record dump.

**Neither added source is copyleft and neither is GPL**, so the no-GPL rule
holds for data as well as code.

## Attribution

Place data: **© OpenStreetMap contributors, ODbL 1.0**
(openstreetmap.org/copyright), via the Overpass API. The same credit is carried
in the data file header, beside the bundled asset, and in the app's About
screen.
