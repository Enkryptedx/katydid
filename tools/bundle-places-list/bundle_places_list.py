#!/usr/bin/env python3
"""Put the merged places list inside the app, compressed, with its real dates.

Writes two assets, the same way the camera list is stored:

    app/src/main/assets/places-us.bin        the list, gzip -9
    app/src/main/assets/places-us.meta.json  dates, counts, sha256, credits

The `.bin` suffix is what stops the packager recompressing an already
compressed asset; there is no `noCompress` block in build.gradle.kts, so the
name is doing that job.

WHY A COLUMNAR BINARY RATHER THAN GZIPPED JSON. The reader must not hold
317,142 objects in memory. Parsing JSON builds one object per place and a
String per name whether the caller wants them or not. This format is a few
primitive arrays: the whole list loads as three IntArrays, a ByteArray of
flags and one UTF-8 blob, and a place only becomes an object when a query
returns it. It also makes the nearest-neighbour scan a tight loop over ints.

Byte-identical on every run: records are sorted, gzip gets mtime=0, and no
timestamp of the build itself goes into the file -- only the SOURCE dates.

Format (little-endian), `places-us.bin`:

    magic   "KPL1"
    u8      group count
    per group: u8 name length, name bytes (ASCII)
    per group: u32 record count          (groups appear in this order)
    then, for every record in group order, then by lat, then lon:
      i32   lat  (degrees x 1e5)
      i32   lon  (degrees x 1e5)
      u8    flags: bit0 emergency room, bit1 specialty, bit2 may be closed
      u32   name offset into the blob
      u16   name length in bytes
    u32     name blob length
    bytes   name blob, UTF-8
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import os
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
SOURCE = os.path.join(REPO, "data", "places-merged.json")
ASSETS = os.path.join(REPO, "app", "src", "main", "assets")
BIN = os.path.join(ASSETS, "places-us.bin")
META = os.path.join(ASSETS, "places-us.meta.json")

SCALE = 100_000.0
MAX_APK_BYTES = 8 * 1024 * 1024

FLAG_ER = 1
FLAG_SPECIALTY = 2
FLAG_CLOSED = 4


def build(rows: list, groups: list) -> bytes:
    body = bytearray()
    body += b"KPL1"
    body += struct.pack("<B", len(groups))
    for name in groups:
        raw = name.encode("ascii")
        body += struct.pack("<B", len(raw)) + raw

    by_group = {g: [] for g in groups}
    for row in rows:
        by_group[row["g"]].append(row)
    for g in groups:
        # Sorted so the bytes do not depend on input order.
        by_group[g].sort(key=lambda r: (r["lat"], r["lon"], r.get("n") or ""))
        body += struct.pack("<I", len(by_group[g]))

    blob = bytearray()
    offsets: dict = {}
    records = bytearray()
    for g in groups:
        for row in by_group[g]:
            name = (row.get("n") or "").encode("utf-8")
            if name:
                key = bytes(name)
                if key not in offsets:
                    offsets[key] = len(blob)
                    blob += key
                offset, length = offsets[key], len(name)
            else:
                offset, length = 0, 0
            flags = 0
            if row.get("er") == 1:
                flags |= FLAG_ER
            if row.get("t") == "specialty":
                flags |= FLAG_SPECIALTY
            if row.get("c") == 1:
                flags |= FLAG_CLOSED
            records += struct.pack(
                "<iiBIH",
                int(round(row["lat"] * SCALE)),
                int(round(row["lon"] * SCALE)),
                flags, offset, length)
    body += records
    body += struct.pack("<I", len(blob))
    body += blob
    return bytes(body)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true",
                    help="report only; write nothing")
    args = ap.parse_args()

    with open(SOURCE, encoding="utf-8") as fh:
        blob = json.load(fh)
    header, rows = blob[0], blob[1:]
    groups = sorted({r["g"] for r in rows})

    raw = build(rows, groups)
    packed = gzip.compress(raw, 9, mtime=0)   # mtime 0: byte-identical rebuilds

    counts = {}
    for row in rows:
        counts[row["g"]] = counts.get(row["g"], 0) + 1

    meta = {
        "groups": groups,
        "counts": counts,
        "total": len(rows),
        "rawBytes": len(raw),
        "gzipBytes": len(packed),
        "sha256": hashlib.sha256(raw).hexdigest(),
        "source": "data/places-merged.json",
        # The SOURCE dates, never the build time -- a build clock in here
        # would break byte-identical rebuilds and tell the user nothing.
        "sourceDates": header.get("source_dates"),
        "dataDate": header.get("date"),
        "credits": header.get("credits"),
        "flags": {"emergencyRoom": FLAG_ER, "specialty": FLAG_SPECIALTY,
                  "mayBeClosed": FLAG_CLOSED},
        "mayBeClosed": header.get("maybe_closed"),
    }

    print(f"{len(rows):,} places, {len(raw):,} B raw, {len(packed):,} B gzip "
          f"({100 * len(packed) / len(raw):.1f}%)")
    for g in groups:
        print(f"  {g:<16} {counts[g]:>8,}")
    if len(packed) > MAX_APK_BYTES:
        print(f"REFUSING: {len(packed):,} B exceeds the {MAX_APK_BYTES:,} B "
              f"APK budget")
        return 1
    print(f"APK budget: {len(packed):,} / {MAX_APK_BYTES:,} B "
          f"({100 * len(packed) / MAX_APK_BYTES:.1f}%)")

    if args.check:
        return 0

    os.makedirs(ASSETS, exist_ok=True)
    for path, payload in ((BIN, packed),
                          (META, json.dumps(meta, indent=2,
                                            sort_keys=True).encode() + b"\n")):
        tmp = path + ".tmp"
        with open(tmp, "wb") as fh:
            fh.write(payload)
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(tmp, path)
    print(f"wrote {BIN}")
    print(f"wrote {META}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
