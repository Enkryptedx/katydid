"""Tests for the All The Places supermarket builder. Local gate; no CI."""

import json
import os
import sys
import tempfile

import pytest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import build_atp_supermarket as s  # noqa: E402


def _rows(props, coords=(-97.74, 30.27)):   # Austin, TX -- matches state TX
    feat = {"geometry": {"coordinates": list(coords)}, "properties": props}
    fd, path = tempfile.mkstemp(suffix=".geojson")
    with os.fdopen(fd, "w") as fh:
        json.dump({"type": "FeatureCollection", "features": [feat]}, fh)
    try:
        return s.rows_for(path)
    finally:
        os.unlink(path)


@pytest.mark.parametrize("shop", ["supermarket", "grocery", "wholesale"])
def test_a_grocery_shop_counts(shop):
    assert s.is_grocery({"shop": shop})


@pytest.mark.parametrize("shop", [
    "convenience", "variety_store", "kiosk", "department_store", "alcohol",
    "beverages", "deli", "bakery", "pharmacy",
])
def test_a_convenience_dollar_or_snack_shop_does_not(shop):
    """Charlie's rule: a small convenience store, a dollar store, or a place
    that only sells drinks and snacks is not a supermarket."""
    assert not s.is_grocery({"shop": shop})


def test_target_counts_only_where_the_source_marks_groceries():
    """Not on the strength of being a big store."""
    assert not s.is_grocery({"shop": "department_store"})
    assert s.is_grocery({"departments": "Grocery, Pharmacy, Optical"})


@pytest.mark.parametrize("name", [
    "ShopRite Liquors",
    "Sam'S Club Homeoffice Sam's Club",
    "Kroger Fuel Center",
    "Safeway Pharmacy",
    "Walmart Pickup",
])
def test_non_grocery_names_are_refused(name):
    """Found by auditing the names. "ShopRite Liquors" slipped past
    \\bliquor\\b because the trailing s kills the word boundary, and
    "Homeoffice" slipped past \\boffice\\b because it is one word."""
    assert s.NOT_GROCERY_NAME.search(name)


@pytest.mark.parametrize("name", [
    "Dollar Fresh Hy-Vee",
    "BJ's Wholesale Club",
    "Costco Wholesale",
    "Whole Foods Market",
])
def test_real_grocery_formats_survive_the_name_audit(name):
    """Dollar Fresh is Hy-Vee's value GROCERY banner, not a dollar store, and
    the warehouse clubs sell full groceries. "warehouse" is deliberately not
    matched on its own for exactly this reason."""
    assert not s.NOT_GROCERY_NAME.search(name)


def test_walmart_comes_from_an_earlier_run_and_says_so():
    """walmart_us is empty in the pinned run and has been for pharmacy and
    fuel too. Walking back the live run history: 2026-12-19 is unparseable,
    2026-12-12 holds 95 records against ~4,600 stores, 2026-12-05 is the
    first complete one at 4,037."""
    assert s.WALMART_RUN == "2026-12-05-13-32-33"
    assert s.WALMART_RUN != s.RUN


def test_the_header_records_both_run_dates():
    path = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(
        os.path.abspath(__file__)))), "data", "places-atp-supermarket.json")
    if not os.path.exists(path):
        pytest.skip("supermarket file not built in this checkout")
    header = json.load(open(path))[0]
    assert header["run"] == s.RUN
    assert header["walmart_run"] == s.WALMART_RUN


def test_scope_and_position_checks_are_inherited():
    assert len(s.STATES_50_DC) == 51 and "DC" in s.STATES_50_DC
    # Perth claims "WA" too.
    assert not _rows({"shop": "supermarket", "addr:state": "WA",
                      "name": "Coles"}, coords=(115.86, -31.95))
    assert _rows({"shop": "supermarket", "addr:state": "WA",
                  "name": "Safeway"}, coords=(-122.33, 47.61))


def test_brand_is_carried():
    rows = _rows({"shop": "supermarket", "addr:state": "TX",
                  "name": "Store 221", "brand": "H-E-B"})
    assert rows[0]["b"] == "H-E-B" and rows[0]["n"] == "Store 221"


def test_a_generic_name_falls_back_to_brand():
    rows = _rows({"shop": "supermarket", "addr:state": "TX",
                  "name": "Supermarket", "brand": "Fiesta Mart"})
    assert rows[0]["n"] == "Fiesta Mart"


def test_closed_stores_are_left_out():
    assert not _rows({"shop": "supermarket", "addr:state": "TX",
                      "name": "Kroger", "opening_hours": "closed"})


def test_pairs_are_counted_all_against_all_and_nothing_removed():
    src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                            "build_atp_supermarket.py"), encoding="utf-8").read()
    assert "pairs_within_50m" in src and "if jdx <= idx:" in src


def test_every_brand_looked_for_is_accounted_for():
    assert len(s.BRANDS) >= 35
    for chain in ("Stop & Shop", "WinCo Foods", "Weis Markets", "Food 4 Less"):
        assert chain in s.NO_US_SPIDER


def test_clean_and_geo_are_imported_not_reimplemented():
    src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                            "build_atp_supermarket.py"), encoding="utf-8").read()
    assert "from clean_places import clean, country_is_us, in_claimed_state" in src
