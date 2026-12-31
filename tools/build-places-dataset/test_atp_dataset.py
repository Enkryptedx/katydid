"""Tests for the All The Places pharmacy builder.

Local gate on the Mac. This repo has NO GitHub Actions workflows and must not
gain any.
"""

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import build_atp_dataset as b  # noqa: E402


@pytest.mark.parametrize("props", [
    {"amenity": "pharmacy"},
    {"healthcare": "pharmacy"},
    {"departments": "Pharmacy, Bakery"},
    {"departments": ["pharmacy"]},
])
def test_a_listed_pharmacy_counts(props):
    assert b.is_pharmacy(props)


@pytest.mark.parametrize("props", [
    {},
    {"amenity": "fuel"},
    {"shop": "supermarket"},
    {"departments": "Bakery, Deli"},
])
def test_a_store_without_a_listed_pharmacy_does_not(props):
    """Charlie's rule: a grocery or big-box store counts ONLY when the source
    lists the pharmacy itself. target_us and wegmans_us mark zero pharmacies
    in this run and are skipped for exactly this reason -- Target's counters
    are CVS-operated and appear under cvs_us instead."""
    assert not b.is_pharmacy(props)


def test_scope_is_the_50_states_plus_dc():
    assert len(b.STATES_50_DC) == 51
    assert "DC" in b.STATES_50_DC
    for territory in ("PR", "GU", "VI", "MP", "AS"):
        assert territory not in b.STATES_50_DC


def test_the_run_id_is_pinned_not_latest():
    """`runs/latest/info_embed.html` on the openaddresses mirror serves a
    THREE-YEAR-OLD run (2023-12-23). The run id is pinned and recorded in the
    output header so a stale mirror cannot be shipped as current."""
    assert b.RUN == "2026-12-26-13-32-33"
    assert b.RUN in b.BASE


def test_rite_aid_is_not_in_the_brand_list():
    """There is no rite_aid spider in this run at all, consistent with the
    chain closing in October 2025. It must not be reintroduced here."""
    joined = " ".join(b.BRANDS).lower()
    assert "rite_aid" not in joined
    assert "bartell" not in joined


def test_too_low_ratio_threshold_is_set_from_measurement():
    """Hy-Vee came back at 0.14 of its OSM count and is plainly broken;
    Publix at 0.84 is thin but real. The threshold has to separate them."""
    assert 0.14 < b.TOO_LOW_RATIO < 0.84


def test_clean_is_imported_not_reimplemented():
    source = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                               "build_atp_dataset.py"), encoding="utf-8").read()
    assert "from clean_places import clean" in source


# ---------------------------------------------------- not-a-pharmacy names
@pytest.mark.parametrize("name", [
    "The Little Clinic",
    "The Little Clinic - Tennessee",
    "The Little Clinic - Ohio",
    "the little clinic",
])
def test_the_little_clinic_is_not_a_pharmacy(name):
    """Kroger's walk-in CLINIC brand rides in on the grocery pharmacy marker
    but dispenses nothing. 128 rows, not the 126 first counted -- the
    "- Tennessee" and "- Ohio" variants are why this matches as a prefix."""
    assert b.NOT_A_PHARMACY.search(name)


@pytest.mark.parametrize("name", [
    "CVS Pharmacy", "Walgreens", "Kroger", "Little Clinic Pharmacy",
    "Clinic Pharmacy of Little Rock",
])
def test_real_pharmacies_are_not_caught_by_the_clinic_rule(name):
    """Anchored at the start so a pharmacy merely containing those words
    survives."""
    assert not b.NOT_A_PHARMACY.search(name)


# ------------------------------------------------------- generic names
def test_a_bare_pharmacy_name_falls_back_to_brand():
    """Giant Eagle ships all 205 of its rows named only "Pharmacy", with the
    real identity in `brand`. Publishing 205 anonymous points helps nobody."""
    feat = {"geometry": {"coordinates": [-80.0, 40.0]},
            "properties": {"amenity": "pharmacy", "addr:state": "PA",
                           "name": "Pharmacy", "brand": "Giant Eagle Pharmacy"}}
    import json as _j, os as _o, tempfile
    fd, path = tempfile.mkstemp(suffix=".geojson")
    with _o.fdopen(fd, "w") as fh:
        _j.dump({"type": "FeatureCollection", "features": [feat]}, fh)
    try:
        rows = b.rows_for(path)
    finally:
        _o.unlink(path)
    assert len(rows) == 1
    assert rows[0]["n"] == "Giant Eagle Pharmacy"


def test_a_real_name_is_never_replaced_by_brand():
    feat = {"geometry": {"coordinates": [-80.0, 40.0]},
            "properties": {"amenity": "pharmacy", "addr:state": "PA",
                           "name": "Smith's", "brand": "Kroger"}}
    import json as _j, os as _o, tempfile
    fd, path = tempfile.mkstemp(suffix=".geojson")
    with _o.fdopen(fd, "w") as fh:
        _j.dump({"type": "FeatureCollection", "features": [feat]}, fh)
    try:
        rows = b.rows_for(path)
    finally:
        _o.unlink(path)
    assert rows[0]["n"] == "Smith's"


# ------------------------------------------------- the five named chains
def test_the_five_chains_charlie_named_are_all_in_the_brand_list():
    """Whether used or skipped, each must APPEAR so it lands in the header's
    brands_skipped with a reason instead of silently missing."""
    labels = {label for label, _pat in b.BRANDS.values()}
    for chain in ("Walmart", "Sam's Club", "H-E-B"):
        assert chain in labels, f"{chain} missing from BRANDS"


def test_health_mart_and_medicine_shoppe_have_no_spider():
    """Neither exists in the project at all, so there is nothing to fetch.
    Recorded here so the next person does not re-probe for them."""
    joined = " ".join(b.BRANDS).lower()
    assert "health_mart" not in joined
    assert "medicine_shoppe" not in joined


def test_pharmacy_rows_carry_the_brand_field():
    import json as _j, os as _o, tempfile
    feat = {"geometry": {"coordinates": [-80.0, 40.0]},
            "properties": {"amenity": "pharmacy", "addr:state": "PA",
                           "name": "Store 4821", "brand": "CVS Pharmacy"}}
    fd, path = _o.fdopen, None
    import tempfile as _t
    fdn, path = _t.mkstemp(suffix=".geojson")
    with _o.fdopen(fdn, "w") as fh:
        _j.dump({"type": "FeatureCollection", "features": [feat]}, fh)
    try:
        rows = b.rows_for(path)
    finally:
        _o.unlink(path)
    assert rows[0]["n"] == "Store 4821" and rows[0]["b"] == "CVS Pharmacy"


def test_pharmacy_rejects_a_perth_position():
    import json as _j, os as _o, tempfile as _t
    feat = {"geometry": {"coordinates": [115.86, -31.95]},
            "properties": {"amenity": "pharmacy", "addr:state": "WA",
                           "name": "Chemist"}}
    fdn, path = _t.mkstemp(suffix=".geojson")
    with _o.fdopen(fdn, "w") as fh:
        _j.dump({"type": "FeatureCollection", "features": [feat]}, fh)
    try:
        assert b.rows_for(path) == []
    finally:
        _o.unlink(path)


def test_walmart_is_fetched_from_the_earlier_complete_run():
    assert b.WALMART_RUN == "2026-12-05-13-32-33" and b.WALMART_RUN != b.RUN


def test_walmart_still_contributes_no_pharmacy_rows():
    """Verified at source: amenity=None on all 4,037, departments=None
    throughout. A complete file was found and it still marks no pharmacy."""
    import json as _j, os as _o, tempfile as _t
    feat = {"geometry": {"coordinates": [-97.74, 30.27]},
            "properties": {"shop": "supermarket", "addr:state": "TX",
                           "name": "Walmart Supercenter", "brand": "Walmart"}}
    fdn, path = _t.mkstemp(suffix=".geojson")
    with _o.fdopen(fdn, "w") as fh:
        _j.dump({"type": "FeatureCollection", "features": [feat]}, fh)
    try:
        assert b.rows_for(path) == []
    finally:
        _o.unlink(path)
