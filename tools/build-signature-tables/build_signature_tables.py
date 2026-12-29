#!/usr/bin/env python3
"""Generate Katydid's BLE company-ID and WiFi OUI signature tables.

THIS RUNS AT BUILD TIME, ON A DEVELOPER MACHINE. It emits Kotlin source that is
committed to the repo; the app never executes it and never fetches either
registry at runtime.

## Sources, and why only these

Every identifier is derived from a **public primary registry**:

  * IEEE MA-L registry   https://standards-oui.ieee.org/oui/oui.csv
  * Bluetooth SIG company identifiers
        https://bitbucket.org/bluetooth-SIG/public/raw/main/
            assigned_numbers/company_identifiers/company_identifiers.yaml

Cross-checked against the Nordic Semiconductor mirror of the same SIG list,
which is a convenience copy of the registry rather than a second opinion.

**Nothing here is derived from RF Sentinel or any other GPL-licensed project.**
Katydid is Apache-2.0 and RF Sentinel is GPL-3.0, so copying their tables or
code would relicense this tree. The vendor *questions* ("does Axon have a
company ID?") are obvious ones to ask; the answers are taken only from the
registries above, which are published by the bodies that issue the numbers.

## What a registry match can and cannot say

An IEEE OUI names **who made the radio**. A Bluetooth SIG company ID names
**who registered the identifier**. Neither names the product, and neither says
anything about what a given unit is doing right now. Zebra's prefix is on far
more warehouse label printers than citation printers; Meta's is on far more
Quest headsets than Ray-Ban glasses. That is why every entry carries an explicit
confidence tier and why the weak ones say so in the UI.

Usage::

    python3 tools/build-signature-tables/build_signature_tables.py --fetch
    python3 tools/build-signature-tables/build_signature_tables.py --report
"""

from __future__ import annotations

import argparse
import csv
import json
import os
import re
import ssl
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
CACHE = os.path.join(HERE, ".cache")

OUI_URL = "https://standards-oui.ieee.org/oui/oui.csv"
# MA-M (28-bit) and MA-S (36-bit) assignments. A company that owns one of
# these does NOT own the 24 bits above it: that block is an IEEE container
# shared by thousands of unrelated firms, so it must never be matched on its
# first six hex digits.
MAM_URL = "https://standards-oui.ieee.org/oui28/mam.csv"
MAS_URL = "https://standards-oui.ieee.org/oui36/oui36.csv"
SIG_URL = (
    "https://bitbucket.org/bluetooth-SIG/public/raw/main/"
    "assigned_numbers/company_identifiers/company_identifiers.yaml"
)
SIG_MIRROR_URL = (
    "https://raw.githubusercontent.com/NordicSemiconductor/"
    "bluetooth-numbers-database/master/v1/company_ids.json"
)

# ---------------------------------------------------------------------------
# Which registered organisations belong to which category.
#
# Matching is on the registry's own organisation-name field. Each pattern is
# anchored enough to exclude an unrelated company that merely contains the
# word - the `EXCLUDE` list below is the measured result of checking what each
# pattern actually caught, not a precaution.
# ---------------------------------------------------------------------------
OUI_GROUPS = {
    # Axon Enterprise is the renamed TASER International: body cameras, docks,
    # and in-car systems. A narrow, surveillance-only product line, which is
    # why it rates a strong tier.
    "axon": [r"^Axon Enterprise", r"^TASER"],
    # Other body-camera vendors whose registered name is unambiguous.
    "bodycam_other": [r"^Digital Ally", r"^WatchGuard Video"],
    # Body and in-car camera makers, one group each so the card can name the
    # maker it actually matched rather than a list of four.
    "vievu": [r"^VIEVU"],
    "utility_bodycam": [r"^Utility, Inc"],
    "icop": [r"^ICOP Digital"],
    "l3_mobilevision": [r"^L-3 Communications Mobile-Vision"],
    # ---- gear that is listed but never alerts -------------------------------
    # Speed radar. A match is as likely to be a roadside speed-display sign as
    # a patrol car: the same makers sell both.
    "applied_concepts": [r"^Applied Concepts"],
    "kustom_signals": [r"^KUSTOM SIGNALS"],
    "decatur": [r"^Decatur Electronics"],
    # Plate readers.
    "selex_es": [r"^Selex ES"],
    "genetec": [r"^Genetec"],
    "neology": [r"^Neology"],
    "flock_safety": [r"^Flock Safety"],
    # Gunshot sensors.
    "shotspotter": [r"^ShotSpotter"],
    # Surveillance trailers.
    "lvt": [r"^LVT$"],
    # Fingerprint scanners.
    "crossmatch": [r"^Cross ?Match", r"^Crossmatch"],
    # Police and fire radios, alongside Motorola and Harris already here.
    "tait": [r"^Tait Electronics", r"^TAIT Global"],
    "ef_johnson": [r"^E\.F\. Johnson"],
    "bk_technologies": [r"^BK Technologies"],
    # Video that is as often on a bus or a building as on a patrol car.
    "safety_vision": [r"^Safety Vision"],
    "pro_vision": [r"^PRO-VISION"],
    "ipro": [r"^i-PRO"],
    # Vehicle routers. Ambulances, buses and shops use these too.
    "cradlepoint": [r"^CradlePoint"],
    "sierra_wireless": [r"^Sierra Wireless"],
    "peplink": [r"^Peplink"],
    "pepwave": [r"^Pepwave", r"^PePWave"],
    # Drones.
    "skydio": [r"^Skydio"],
    # Public-safety radio and in-car systems.
    "motorola_solutions": [r"^Motorola Solutions", r"^MOTOROLA SOLUTIONS"],
    # Harris Corporation pre-dates the 2019 L3Harris merger. Deliberately NOT
    # including the L-3 Communications prefixes: every one of them registers to
    # an aerospace or infrared-imaging division (Geneva Aerospace, Aviation
    # Recorders, Display Systems, Infrared Products, Targa Systems), none of
    # which is public-safety gear a passer-by would encounter.
    "harris": [r"^Harris Corporation$"],
    # Mobile and label printers.
    "zebra": [r"^Zebra Technologies"],
    # "Brother, Brother & Sons ApS" is a different company entirely and is
    # excluded by requiring "Brother Industries".
    "brother": [r"^Brother industries", r"^Brother Industries"],
    # Smart / recording glasses.
    "vuzix": [r"^Vuzix"],
    "meta": [r"^Meta Platforms"],
    # Home / network cameras. These extend the table the camera stage already
    # shipped; the overlap is intentional and deduped at generation time.
    "home_camera": [
        r"^Amcrest",
        r"^Ring LLC$",
        r"^Wyze",
        r"^Hangzhou Tuya",
        r"^Tuya",
    ],
}

# Bluetooth SIG company identifiers, matched on the SIG's own name field.
SIG_GROUPS = {
    "axon": [r"^TASER International"],
    # A holster sensor reports a drawn weapon. Yardarm is the only registered
    # maker of one; the ID says who registered it, never that a gun was drawn.
    "yardarm": [r"^Yardarm"],
    "tait": [r"^Tait International"],
    "motorola_solutions": [r"^Motorola Solutions$"],
    "zebra": [r"^Zebra Technologies"],
    "brother": [r"^Brother Industries"],
    "vuzix": [r"^Vuzix"],
    "meta": [r"^Meta Platforms"],
    "snap": [r"^Snapchat Inc$"],
    "home_camera": [r"^Hangzhou Tuya", r"^Wyze Labs"],
}

# Organisations a pattern catches that must NOT be in the output. Kept as an
# explicit list so the exclusion is reviewable rather than implicit in a regex.
EXCLUDE_NAMES = {
    "Axon Networks Inc.",        # 1990s networking company, unrelated to Axon Enterprise
    "AXON NETWORKS, INC.",
    "Axona Limited",
    "Axonne Inc.",
    "Brother, Brother & Sons ApS",
    "Wyzelink Systems Inc.",     # unrelated to Wyze Labs
}


def log(msg: str) -> None:
    print(msg, file=sys.stderr, flush=True)


def fetch(url: str, path: str) -> None:
    os.makedirs(CACHE, exist_ok=True)
    log(f"  fetching {url}")
    request = urllib.request.Request(url, headers={"User-Agent": "katydid-signature-builder/1.0"})
    with urllib.request.urlopen(request, timeout=300, context=ssl.create_default_context()) as r:
        body = r.read()
    if len(body) < 10_000:
        raise SystemExit(f"refusing a suspiciously small download from {url}: {len(body)} bytes")
    with open(path, "wb") as handle:
        handle.write(body)
    log(f"    {len(body)} bytes -> {path}")


def load_sig() -> list[tuple[int, str]]:
    text = open(os.path.join(CACHE, "company_identifiers.yaml"), encoding="utf-8",
                errors="replace").read()
    pairs = [
        (int(v, 16), n.strip().strip('"').strip("'"))
        for v, n in re.findall(r"-\s*value:\s*(0x[0-9A-Fa-f]+)\s*\n\s*name:\s*(.*)", text)
    ]
    if len(pairs) < 2000:
        raise SystemExit(f"SIG list parsed to only {len(pairs)} entries; format may have changed")
    return pairs


def load_sig_mirror() -> dict[int, str]:
    path = os.path.join(CACHE, "company_ids.json")
    if not os.path.exists(path):
        return {}
    return {e["code"]: e["name"] for e in json.load(open(path, encoding="utf-8", errors="replace"))}


def load_csv_registry(filename: str, minimum: int) -> list[tuple[str, str]]:
    """One IEEE CSV: [(assignment, organisation)]. Assignments are 6, 7 or 9 hex digits."""
    path = os.path.join(CACHE, filename)
    rows = list(csv.DictReader(open(path, encoding="utf-8", errors="replace")))
    if len(rows) < minimum:
        raise SystemExit(f"{filename} parsed to only {len(rows)} rows; download may be truncated")
    return [(r["Assignment"].strip().upper(), r["Organization Name"].strip()) for r in rows]


def container_prefixes() -> list[str]:
    """
    The 24-bit blocks that hold MA-M or MA-S assignments.

    These are the prefixes a six-digit lookup must refuse. 70:B3:D5 alone
    covers over four thousand different companies and MA-L calls it only
    "IEEE Registration Authority"; reporting that as the maker of a radio
    would be worse than saying nothing.
    """
    mam = load_csv_registry("mam.csv", 2_000)
    mas = load_csv_registry("oui36.csv", 2_000)
    return sorted({a[:6] for a, _ in mam} | {a[:6] for a, _ in mas})


def load_oui() -> list[tuple[str, str]]:
    path = os.path.join(CACHE, "oui.csv")
    rows = list(csv.DictReader(open(path, encoding="utf-8", errors="replace")))
    if len(rows) < 20_000:
        raise SystemExit(f"OUI registry parsed to only {len(rows)} rows; download may be truncated")
    return [(r["Assignment"].strip().upper(), r["Organization Name"].strip()) for r in rows]


def match_groups(entries, groups, key_index: int, name_index: int):
    out: dict[str, list] = {g: [] for g in groups}
    for entry in entries:
        name = entry[name_index]
        if name in EXCLUDE_NAMES:
            continue
        for group, patterns in groups.items():
            if any(re.search(p, name) for p in patterns):
                out[group].append(entry)
                break
    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fetch", action="store_true", help="re-download both registries")
    parser.add_argument("--report", action="store_true", help="print what matched and exit")
    args = parser.parse_args()

    if args.fetch or not os.path.exists(os.path.join(CACHE, "oui.csv")):
        log("downloading registries")
        fetch(OUI_URL, os.path.join(CACHE, "oui.csv"))
        fetch(MAM_URL, os.path.join(CACHE, "mam.csv"))
        fetch(MAS_URL, os.path.join(CACHE, "oui36.csv"))
        fetch(SIG_URL, os.path.join(CACHE, "company_identifiers.yaml"))
        try:
            fetch(SIG_MIRROR_URL, os.path.join(CACHE, "company_ids.json"))
        except Exception as error:   # the mirror is a convenience, not a requirement
            log(f"  mirror unavailable ({type(error).__name__}); continuing without cross-check")

    sig = load_sig()
    mirror = load_sig_mirror()
    oui = load_oui()
    log(f"SIG entries: {len(sig)}   OUI rows: {len(oui)}   mirror entries: {len(mirror)}")

    sig_hits = match_groups(sig, SIG_GROUPS, 0, 1)
    # Groups are matched against ALL THREE registries, so a maker that owns a
    # 28- or 36-bit block is found under its own full-length assignment rather
    # than being missed or, worse, matched on a shared container.
    oui_all = oui + load_csv_registry("mam.csv", 2_000) + load_csv_registry("oui36.csv", 2_000)
    oui_hits = match_groups(oui_all, OUI_GROUPS, 0, 1)

    log("")
    log("=== Bluetooth SIG company IDs ===")
    for group, hits in sig_hits.items():
        for code, name in sorted(hits):
            mirrored = mirror.get(code)
            if mirrored is None:
                state = "not in mirror"
            elif mirrored.strip().lower() == name.strip().lower():
                state = "mirror agrees"
            else:
                state = f"MIRROR DISAGREES: {mirrored!r}"
            log(f"  {group:20} 0x{code:04X}  {name}   [{state}]")
        if not hits:
            log(f"  {group:20} (none found in the registry)")

    log("")
    log("=== IEEE OUI prefixes ===")
    for group, hits in oui_hits.items():
        names = sorted({n for _, n in hits})
        log(f"  {group:20} {len(hits):3d} prefixes   {names}")
        if not hits:
            log(f"  {group:20} (none found in the registry)")

    if args.report:
        return 0

    emit(sig_hits, oui_hits, mirror)
    return 0


def emit(sig_hits, oui_hits, mirror) -> None:
    """Write the Kotlin tables."""
    out_path = os.path.join(
        REPO_ROOT, "app", "src", "main", "java", "com", "katydid", "app", "SignatureTables.kt"
    )
    lines: list[str] = []
    w = lines.append
    w("package com.katydid.app")
    w("")
    w("/**")
    w(" * Vendor identifier tables for the signature library.")
    w(" *")
    w(" * GENERATED DATA, not hand-recalled. Regenerate with")
    w(" * `tools/build-signature-tables/build_signature_tables.py`; do not edit by hand.")
    w(" *")
    w(" * Sources, both public primary registries:")
    w(" *")
    w(" * - Bluetooth SIG company identifiers (assigned_numbers), cross-checked against")
    w(" *   the Nordic Semiconductor mirror of the same list.")
    w(" * - IEEE MA-L registry (standards-oui.ieee.org/oui/oui.csv).")
    w(" *")
    w(" * Nothing here is derived from any GPL-licensed project; Katydid is Apache-2.0.")
    w(" *")
    w(" * A company ID names who REGISTERED the identifier and an OUI names who MADE")
    w(" * THE RADIO. Neither names the product and neither says what a unit is doing,")
    w(" * which is why every consumer of these tables attaches a confidence tier.")
    w(" */")
    w("internal object SignatureTables {")
    w("")
    for group, hits in sorted(sig_hits.items()):
        const = f"SIG_{group.upper()}"
        w(f"    /** Bluetooth SIG company IDs: {group}. */")
        w(f"    val {const}: Map<Int, String> = mapOf(")
        for code, name in sorted(hits):
            safe = name.replace("\\", "").replace('"', "'")
            w(f'        0x{code:04X} to "{safe}",')
        w("    )")
        w("")
    for group, hits in sorted(oui_hits.items()):
        const = f"OUI_{group.upper()}"
        prefixes = sorted({a for a, _ in hits})
        names = sorted({n for _, n in hits})
        w(f"    /** IEEE OUI prefixes: {group} ({', '.join(names)}). */")
        w(f"    val {const}: Set<String> = setOf(")
        for chunk_start in range(0, len(prefixes), 6):
            chunk = prefixes[chunk_start:chunk_start + 6]
            w("        " + ", ".join(f'"{p}"' for p in chunk) + ",")
        w("    )")
        w("")
    # ---- the 24-bit blocks a six-digit lookup must refuse ----
    containers = container_prefixes()
    w("")
    w("    /**")
    w("     * The 24-bit blocks that hold MA-M (28-bit) or MA-S (36-bit) assignments.")
    w("     *")
    w("     * A company owning one of those smaller blocks does NOT own the 24 bits")
    w("     * above it. 70:B3:D5 covers over four thousand unrelated firms and the")
    w("     * MA-L registry calls it only IEEE Registration Authority, so naming a")
    w("     * maker from six digits here would be a guess dressed as a fact. Matching")
    w("     * refuses these prefixes and falls back to the longer assignment or to")
    w("     * nothing at all.")
    w("     */")
    w("    val CONTAINER_PREFIXES: Set<String> = setOf(")
    for chunk_start in range(0, len(containers), 8):
        chunk = containers[chunk_start:chunk_start + 8]
        w("        " + ", ".join(f'"{c}"' for c in chunk) + ",")
    w("    )")
    w("}")
    with open(out_path, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines) + "\n")
    log("")
    log(f"wrote {out_path}")


if __name__ == "__main__":
    sys.exit(main())
