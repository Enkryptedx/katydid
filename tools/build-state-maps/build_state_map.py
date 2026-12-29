#!/usr/bin/env python3
"""
Cut one US state (or DC) out of the Protomaps planet build as a PMTiles
archive, clipped to its real boundary, and record where it came from.

    python3 build_state_map.py KY                 # build Kentucky
    python3 build_state_map.py TX --dry-run       # size only, download nothing
    python3 build_state_map.py --list             # the 51 codes this knows

Design rules (owner's, 2026-12-28):

- Never fetch the planet. `pmtiles extract` reads a REMOTE archive over HTTP
  range requests and pulls only the tiles the region needs.
- Cut to the REAL boundary (`--region`, a GeoJSON MultiPolygon from the Census
  cartographic boundary file), never a bounding box: a bbox drags in slices of
  every neighbour and roughly doubles the archive.
- Max zoom 14 unless told otherwise.
- One state at a time; the caller deletes the working copy after upload.
- Map files are never committed. Output goes to a directory OUTSIDE the repo
  (default `~/katydid-maps-work/out`), and the repo's .gitignore refuses
  `*.pmtiles` regardless.
- Record provenance next to the file: Protomaps build date, OSM replication
  time read out of the archive, size, SHA-256, max zoom, boundary vintage.

No third-party Python packages: the shapefile and DBF readers below are the
few dozen lines the ESRI/dBASE formats actually need, so this runs on a bare
`python3` with nothing installed.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path

# --- what this knows --------------------------------------------------------

#: USPS code -> name, all 50 states plus DC. The order is the one the app's
#: catalog uses, so a diff against the Kotlin side is a diff of the same list.
STATES: dict[str, str] = {
    "AL": "Alabama", "AK": "Alaska", "AZ": "Arizona", "AR": "Arkansas",
    "CA": "California", "CO": "Colorado", "CT": "Connecticut", "DE": "Delaware",
    "DC": "District of Columbia", "FL": "Florida", "GA": "Georgia", "HI": "Hawaii",
    "ID": "Idaho", "IL": "Illinois", "IN": "Indiana", "IA": "Iowa",
    "KS": "Kansas", "KY": "Kentucky", "LA": "Louisiana", "ME": "Maine",
    "MD": "Maryland", "MA": "Massachusetts", "MI": "Michigan", "MN": "Minnesota",
    "MS": "Mississippi", "MO": "Missouri", "MT": "Montana", "NE": "Nebraska",
    "NV": "Nevada", "NH": "New Hampshire", "NJ": "New Jersey", "NM": "New Mexico",
    "NY": "New York", "NC": "North Carolina", "ND": "North Dakota", "OH": "Ohio",
    "OK": "Oklahoma", "OR": "Oregon", "PA": "Pennsylvania", "RI": "Rhode Island",
    "SC": "South Carolina", "SD": "South Dakota", "TN": "Tennessee", "TX": "Texas",
    "UT": "Utah", "VT": "Vermont", "VA": "Virginia", "WA": "Washington",
    "WV": "West Virginia", "WI": "Wisconsin", "WY": "Wyoming",
}

CENSUS_VINTAGE = "2023"
CENSUS_ZIP = (
    f"https://www2.census.gov/geo/tiger/GENZ{CENSUS_VINTAGE}/shp/"
    f"cb_{CENSUS_VINTAGE}_us_state_500k.zip"
)
PROTOMAPS_BUILD = "https://build.protomaps.com/{date}.pmtiles"
DEFAULT_MAXZOOM = 14
MIN_FREE_GB = 20

# --- minimal shapefile + dbf readers (stdlib only) --------------------------


def read_dbf_field(path: Path, field: str) -> list[str]:
    """Returns one column of a dBASE III/IV file, one string per record."""
    with open(path, "rb") as f:
        head = f.read(32)
        n_records = struct.unpack("<I", head[4:8])[0]
        header_len, record_len = struct.unpack("<HH", head[8:12])
        fields = []
        pos = 32
        while True:
            f.seek(pos)
            desc = f.read(32)
            if desc[0] == 0x0D:
                break
            name = desc[:11].split(b"\x00", 1)[0].decode("ascii")
            length = desc[16]
            fields.append((name, length))
            pos += 32
        offsets = {}
        off = 1  # deletion flag byte
        for name, length in fields:
            offsets[name] = (off, length)
            off += length
        if field not in offsets:
            raise SystemExit(f"DBF has no field {field}; has {[n for n, _ in fields]}")
        start, length = offsets[field]
        out = []
        f.seek(header_len)
        for _ in range(n_records):
            rec = f.read(record_len)
            out.append(rec[start:start + length].decode("latin-1").strip())
        return out


def read_shp_polygons(path: Path) -> list[list[list[tuple[float, float]]]]:
    """Returns one list of rings per record (shape type 5, Polygon)."""
    shapes = []
    with open(path, "rb") as f:
        f.read(100)  # main header
        while True:
            rec_head = f.read(8)
            if len(rec_head) < 8:
                break
            (_, content_len) = struct.unpack(">ii", rec_head)
            content = f.read(content_len * 2)
            shape_type = struct.unpack("<i", content[:4])[0]
            if shape_type == 0:
                shapes.append([])
                continue
            if shape_type != 5:
                raise SystemExit(f"unexpected shape type {shape_type}; wanted 5 (Polygon)")
            num_parts, num_points = struct.unpack("<ii", content[36:44])
            parts = list(struct.unpack(f"<{num_parts}i", content[44:44 + 4 * num_parts]))
            pts_off = 44 + 4 * num_parts
            pts = struct.unpack(f"<{2 * num_points}d", content[pts_off:pts_off + 16 * num_points])
            points = [(pts[i], pts[i + 1]) for i in range(0, len(pts), 2)]
            parts.append(num_points)
            rings = [points[parts[i]:parts[i + 1]] for i in range(num_parts)]
            shapes.append(rings)
    return shapes


def signed_area(ring: list[tuple[float, float]]) -> float:
    a = 0.0
    for i in range(len(ring) - 1):
        x1, y1 = ring[i]
        x2, y2 = ring[i + 1]
        a += x1 * y2 - x2 * y1
    return a / 2.0


def rings_to_multipolygon(rings: list[list[tuple[float, float]]]) -> dict:
    """
    Shapefile polygons list outer rings clockwise and holes anticlockwise, in
    sequence. GeoJSON wants the opposite winding and explicit polygon grouping:
    each clockwise ring opens a new polygon and following anticlockwise rings
    are its holes.
    """
    polygons: list[list[list[list[float]]]] = []
    for ring in rings:
        coords = [[round(x, 6), round(y, 6)] for x, y in ring]
        if signed_area(ring) < 0:  # clockwise in shapefile = outer
            polygons.append([list(reversed(coords))])
        else:
            if not polygons:
                polygons.append([list(reversed(coords))])
            else:
                polygons[-1].append(list(reversed(coords)))
    return {"type": "MultiPolygon", "coordinates": polygons}


# --- helpers -----------------------------------------------------------------


def free_gb(path: Path) -> float:
    usage = shutil.disk_usage(path)
    return usage.free / 1e9


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def latest_protomaps_build(max_back_days: int = 7) -> str:
    """Probes build.protomaps.com for today's build, falling back a few days."""
    today = dt.date.today()
    for back in range(max_back_days + 1):
        date = (today - dt.timedelta(days=back)).strftime("%Y%m%d")
        # The bucket answers 403 to Python's default User-Agent; any real one is fine.
        req = urllib.request.Request(
            PROTOMAPS_BUILD.format(date=date),
            headers={"Range": "bytes=0-0", "User-Agent": "katydid-build-state-maps/1.0"},
        )
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                if r.status in (200, 206):
                    return date
        except Exception:
            continue
    raise SystemExit("no Protomaps build found in the last week")


def ensure_census(work: Path) -> tuple[Path, Path]:
    shp = work / f"cb_{CENSUS_VINTAGE}_us_state_500k.shp"
    dbf = shp.with_suffix(".dbf")
    if shp.exists() and dbf.exists():
        return shp, dbf
    z = work / "census_states.zip"
    print(f"fetching {CENSUS_ZIP}")
    urllib.request.urlretrieve(CENSUS_ZIP, z)
    with zipfile.ZipFile(z) as zf:
        zf.extractall(work)
    return shp, dbf


def state_geojson(work: Path, code: str) -> Path:
    shp, dbf = ensure_census(work)
    codes = read_dbf_field(dbf, "STUSPS")
    shapes = read_shp_polygons(shp)
    if len(codes) != len(shapes):
        raise SystemExit(f"dbf has {len(codes)} records, shp has {len(shapes)}")
    try:
        idx = codes.index(code)
    except ValueError:
        raise SystemExit(f"{code} not in Census file; codes: {sorted(codes)}")
    geom = rings_to_multipolygon(shapes[idx])
    out = work / f"{code}.boundary.geojson"
    out.write_text(json.dumps({"type": "Feature", "properties": {"STUSPS": code}, "geometry": geom}))
    return out


def pmtiles_show(path: Path) -> dict:
    """Pulls the few provenance fields the record wants out of `pmtiles show`."""
    text = subprocess.run(["pmtiles", "show", str(path)], check=True, capture_output=True, text=True).stdout
    out: dict[str, str] = {}
    for key, pattern in {
        "max_zoom": r"^max zoom:\s*(\d+)",
        "osm_replication_time": r"^planetiler:osm:osmosisreplicationtime\s+(\S+)",
        "planetiler_version": r"^planetiler:version\s+(\S+)",
        "schema_version": r"^version\s+(\S+)",
        "tile_count": r"^tile entries count:\s*(\d+)",
    }.items():
        m = re.search(pattern, text, re.M)
        if m:
            out[key] = m.group(1)
    return out


def parse_dry_run(text: str) -> dict:
    """
    `pmtiles extract --dry-run` prints lines like
      "fetching 12345 tiles, 23 requests ... 180.4 MB"
    Formats have drifted between CLI versions, so this is tolerant: it keeps
    the whole tail and pulls the numbers it recognises.
    """
    out = {"raw": text.strip().splitlines()[-6:]}
    m = re.search(r"([\d,]+)\s+tiles", text)
    if m:
        out["tiles"] = int(m.group(1).replace(",", ""))
    # Prefer the archive size over the transfer size (which includes overfetch).
    m = re.search(r"archive size of\s*([\d.]+)\s*(KB|MB|GB)\b", text) or re.search(r"([\d.]+)\s*(KB|MB|GB)\b", text)
    if m:
        n = float(m.group(1))
        unit = {"KB": 1e3, "MB": 1e6, "GB": 1e9}[m.group(2)]
        out["estimated_bytes"] = int(n * unit)
    m = re.search(r"(\d+)\s+total requests", text)
    if m:
        out["requests"] = int(m.group(1))
    return out


# --- main ----------------------------------------------------------------------


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("code", nargs="?", help="USPS state code, e.g. KY")
    ap.add_argument("--list", action="store_true", help="print the 51 codes and exit")
    ap.add_argument("--dry-run", action="store_true", help="measure only; download nothing")
    ap.add_argument("--maxzoom", type=int, default=DEFAULT_MAXZOOM)
    ap.add_argument("--build", help="Protomaps build date YYYYMMDD (default: latest available)")
    ap.add_argument("--work", default=os.path.expanduser("~/katydid-maps-work"), help="scratch dir, outside the repo")
    ap.add_argument("--min-free-gb", type=float, default=MIN_FREE_GB)
    args = ap.parse_args()

    if args.list:
        for code, name in STATES.items():
            print(code, name)
        return 0
    if not args.code:
        ap.error("a state code is required")
    code = args.code.upper()
    if code not in STATES:
        raise SystemExit(f"unknown code {code}; use --list")

    work = Path(args.work)
    out_dir = work / "out"
    out_dir.mkdir(parents=True, exist_ok=True)

    # Refuse to start low on disk, before anything is fetched.
    free_before = free_gb(work)
    print(f"free disk: {free_before:.1f} GB")
    if free_before < args.min_free_gb:
        raise SystemExit(f"STOP: {free_before:.1f} GB free is under the {args.min_free_gb} GB floor")

    if shutil.which("pmtiles") is None:
        raise SystemExit("pmtiles CLI not found (brew install pmtiles)")

    build = args.build or latest_protomaps_build()
    src = PROTOMAPS_BUILD.format(date=build)
    region = state_geojson(work, code)
    target = out_dir / f"katydid-{code}-z{args.maxzoom}-{build}.pmtiles"

    cmd = ["pmtiles", "extract", src, str(target), f"--region={region}", f"--maxzoom={args.maxzoom}"]
    if args.dry_run:
        cmd.append("--dry-run")
    print("$", " ".join(cmd))
    proc = subprocess.run(cmd, capture_output=True, text=True)
    sys.stdout.write(proc.stdout)
    sys.stderr.write(proc.stderr)
    if proc.returncode != 0:
        raise SystemExit(f"pmtiles extract failed ({proc.returncode})")

    if args.dry_run:
        est = parse_dry_run(proc.stdout + proc.stderr)
        record = {
            "state": code, "name": STATES[code], "dry_run": True, "protomaps_build": build,
            "source": src, "maxzoom": args.maxzoom, "boundary": f"Census cb_{CENSUS_VINTAGE}_us_state_500k", **est,
        }
        (out_dir / f"{code}.dry-run.json").write_text(json.dumps(record, indent=2))
        print(json.dumps(record, indent=2))
        return 0

    size = target.stat().st_size
    digest = sha256(target)
    record = {
        "state": code,
        "name": STATES[code],
        "file": target.name,
        "bytes": size,
        "sha256": digest,
        "maxzoom": args.maxzoom,
        "protomaps_build": build,
        "source": src,
        "boundary": f"Census cb_{CENSUS_VINTAGE}_us_state_500k (STUSPS={code})",
        "built_at_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        **pmtiles_show(target),
    }
    (out_dir / f"{code}.json").write_text(json.dumps(record, indent=2))
    print(json.dumps(record, indent=2))
    print(f"free disk after: {free_gb(work):.1f} GB")
    return 0


if __name__ == "__main__":
    sys.exit(main())
