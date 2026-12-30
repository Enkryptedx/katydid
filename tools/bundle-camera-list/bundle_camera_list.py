#!/usr/bin/env python3
"""Put the camera list inside the app, compressed, with its real date.

A first start with no internet used to show an empty map: the list only
existed as a download. This writes two assets:

    app/src/main/assets/cameras-us.json.gz    the list, gzip -9
    app/src/main/assets/cameras-us.meta.json  its date, size, count, SHA-256

The date is the commit date of `data/cameras-us.json`, which is when the
data was actually harvested - not when the APK was built, and never
"today". The app compares it with the date of any downloaded copy and uses
whichever is newer.

    python3 tools/bundle-camera-list/bundle_camera_list.py
    python3 tools/bundle-camera-list/bundle_camera_list.py --check
"""
import argparse
import gzip
import hashlib
import json
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent.parent
SOURCE = REPO / "data/cameras-us.json"
ASSETS = REPO / "app/src/main/assets"
# NOT ".gz": the Android packager gunzips any asset whose name ends in .gz and
# stores it under the stripped name, so the app opens a file that is not there.
# This reverted once already and left the app reading a stale, undated asset.
GZ = ASSETS / "cameras-us.json.bin"
META = ASSETS / "cameras-us.meta.json"


def commit_date(path: Path) -> tuple[str, int]:
    """(YYYY-MM-DD, epoch millis) of the commit that last touched the file."""
    out = subprocess.run(["git", "log", "-1", "--format=%cI", "--", str(path.relative_to(REPO))],
                         cwd=REPO, capture_output=True, text=True).stdout.strip()
    if not out:
        raise SystemExit("the camera list is not committed; cannot date it")
    when = datetime.fromisoformat(out).astimezone(timezone.utc)
    return when.strftime("%Y-%m-%d"), int(when.timestamp() * 1000)


def has_header(path: Path) -> bool:
    """The list may open with a lookup-table object rather than a camera."""
    with path.open("rb") as f:
        start = f.read(64).decode("utf-8", "replace")
    return start.lstrip().startswith('[{"tables"')


def count_cameras(path: Path) -> int:
    """
    One pass, counting the objects in the top-level array - minus the
    lookup-table header, which is not a camera. The app's own parser reads
    it the same way, and the two counts must agree.
    """
    n = 0
    depth = 0
    in_string = False
    escape = False
    with path.open("rb") as f:
        while chunk := f.read(1 << 20):
            for b in chunk:
                c = chr(b)
                if in_string:
                    if escape:
                        escape = False
                    elif c == "\\":
                        escape = True
                    elif c == '"':
                        in_string = False
                    continue
                if c == '"':
                    in_string = True
                elif c == "{":
                    if depth == 0:
                        n += 1
                    depth += 1
                elif c == "}":
                    depth -= 1
    return n - 1 if has_header(path) else n


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="report only; write nothing")
    args = ap.parse_args()

    if not SOURCE.is_file():
        raise SystemExit(f"missing {SOURCE}")
    raw = SOURCE.read_bytes()
    date, epoch_ms = commit_date(SOURCE)
    count = count_cameras(SOURCE)
    blob = gzip.compress(raw, 9, mtime=0)      # mtime 0: byte-identical rebuilds
    meta = {
        "date": date,
        "epochMs": epoch_ms,
        "bytes": len(raw),
        "sha256": hashlib.sha256(raw).hexdigest(),
        "count": count,
        "gzipBytes": len(blob),
        "source": "data/cameras-us.json",
        "attribution": "Camera locations from OpenStreetMap contributors, ODbL.",
    }
    print(f"{count:,} cameras, {len(raw):,} B raw, {len(blob):,} B gzip "
          f"({100 * len(blob) / len(raw):.1f}%), data dated {date}")

    if args.check:
        if GZ.is_file():
            same = GZ.read_bytes() == blob
            print(f"asset present, up to date: {'yes' if same else 'NO - rerun without --check'}")
            return 0 if same else 1
        print("asset missing - rerun without --check")
        return 1

    ASSETS.mkdir(parents=True, exist_ok=True)
    GZ.write_bytes(blob)
    META.write_text(json.dumps(meta, indent=2) + "\n")
    print(f"wrote {GZ.relative_to(REPO)} and {META.relative_to(REPO)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
