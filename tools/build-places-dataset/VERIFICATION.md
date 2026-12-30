# Places dataset — verification log

Data gathered 2026-12-30 from OpenStreetMap via the Overpass API.
© OpenStreetMap contributors, ODbL 1.0 (openstreetmap.org/copyright).

Counts below are **boundary-clipped** (`--area US-DC`, `--area US-IN`), not
bounding boxes. A box is not a jurisdiction: the first DC probe used a
rectangle of ~162 sq mi against the District's actual 68 and so also covered
Arlington, Alexandria, Bethesda and Silver Spring, reporting 84 fire stations
and 65 police for an area that really has roughly 34 and 7.

## District of Columbia (US-DC)

| Group | Count |
| --- | --- |
| hospital | 13 |
| pharmacy | 50 |
| fire_station | 38 |
| police | 40 |
| fuel | 107 |
| supermarket | 76 |
| drinking_water | 184 |
| **total** | **508** |

4 deduped · 1 disused and 1 private/closed excluded.
Hospitals: 8 of 13 carry `emergency=yes`; the other 5 read "emergency room
not listed" rather than being guessed either way.

## Indiana (US-IN)

| Group | Count |
| --- | --- |
| hospital | 192 |
| pharmacy | 373 |
| fire_station | 615 |
| police | 194 |
| fuel | 2,555 |
| supermarket | 734 |
| drinking_water | 350 |
| **total** | **5,013** |

87 deduped · 3 disused and 6 private/closed excluded.
Hospitals: 119 of 192 carry `emergency=yes`; 73 read "emergency room not
listed". 175 of 192 have a name.

## Check: 10 well-known Indiana hospitals

Verified by **name and location together**, within a per-city tolerance.
A name-substring check alone reported a misleading 10 of 10 by matching the
wrong facilities — `methodist hospitals - southlake campus` (Gary) for IU
Health Methodist, `perry county memorial hospital` (southern Indiana) for
Memorial Hospital of South Bend, and `parkview wabash hospital` for Parkview
Regional. Those are different buildings tens of miles away. The location
check is what makes this number mean anything.

| Hospital | Found | Distance | ER |
| --- | --- | --- | --- |
| IU Health Methodist, Indianapolis | Indiana University Health Methodist | 0.7 km | tagged |
| Sidney & Lois Eskenazi, Indianapolis | Sidney & Lois Eskenazi Hospital | 0.6 km | tagged |
| Riley Hospital for Children | Riley Hospital for Children | 0.2 km | tagged |
| Ascension St. Vincent, Indianapolis | Peyton Manning Children's Hospital | 3.3 km | tagged |
| Community Hospital East | Community Hospital East | 0.6 km | tagged |
| IU Health University Hospital | IU Health University Hospital | 0.1 km | not listed |
| Parkview Regional, Fort Wayne | Parkview Regional Medical Center | 2.5 km | tagged |
| Lutheran Hospital, Fort Wayne | Lutheran Hospital | 2.7 km | tagged |
| Memorial Hospital, South Bend | Memorial Hospital of South Bend | 0.1 km | tagged |
| Deaconess, Evansville | Deaconess Hospital | 1.3 km | tagged |

**10 of 10 present.** One caveat kept deliberately: the Ascension St. Vincent
row matched the children's hospital on that campus, not the main adult
hospital record, so it is a campus match rather than an exact one.

## Groups that look thin — not hidden

- **Indiana pharmacies, 373.** Indiana realistically has well over a thousand
  retail pharmacies once CVS, Walgreens, Kroger, Meijer and Walmart counters
  are included. This is the thinnest group relative to reality and should be
  stated as incomplete wherever it is surfaced.
- **DC pharmacies, 50.** Suspiciously close to the ~50 CVS stores DC is said
  to have on its own, which implies most non-CVS pharmacies are missing. The
  District's official open-data comparison is **still outstanding** and is the
  check that settles it.
- **drinking_water** is sparse by nature — it depends entirely on local
  mappers, so a low count is not evidence of absence.
- **DC police, 40** against 7 districts is NOT necessarily wrong: OSM tags
  substations plus Capitol, Park and Transit police separately. Flagged as
  needing a definition before it is called a gap.

## Still outstanding

- National harvest (50 states + DC) — not yet run.
- DC pharmacies vs the District's official open-data list, and the share held.
- Comparison against each state map's own `pois` layer.
- Bundling to `places-us.json.bin` and the 8 MB check.
- In-app reader, lookup time, memory.
