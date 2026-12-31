"""Tests for the All The Places fuel builder. Local gate; no CI workflows."""

import json
import os
import sys
import tempfile

import pytest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import build_atp_fuel as f  # noqa: E402


def _rows(props, coords=(-80.0, 40.0)):
    feat = {"geometry": {"coordinates": list(coords)}, "properties": props}
    fd, path = tempfile.mkstemp(suffix=".geojson")
    with os.fdopen(fd, "w") as fh:
        json.dump({"type": "FeatureCollection", "features": [feat]}, fh)
    try:
        return f.rows_for(path, "test_spider")
    finally:
        os.unlink(path)


def test_the_source_must_mark_the_gas_station_itself():
    assert f.is_fuel({"amenity": "fuel"})
    assert f.is_fuel({"departments": "Fuel, Bakery"})


def test_a_store_with_no_fuel_does_not_count():
    for props in ({}, {"shop": "supermarket"}, {"amenity": "pharmacy"}):
        assert not f.is_fuel(props)


def test_an_ev_only_site_does_not_count():
    """Somebody looking for petrol cannot use a charger."""
    assert not f.is_fuel({"amenity": "charging_station"})


@pytest.mark.parametrize("name", [
    "Electrify America", "ChargePoint", "EVgo", "Blink Charging",
    "Tesla Supercharger",
])
def test_ev_only_operators_are_excluded_by_name(name):
    assert f.NOT_FUEL.search(name)


@pytest.mark.parametrize("name", [
    "RAMERS CAR WASH AND GAS",
    "FOSTER CITY CAR WASH & FUEL",
    "76 CAR WASH & 7-11",
    "HI LO GAS AND CAR WASH",
    "SPLASH BROTHERS CARWASH & GAS",
    "CHARGE UP 96 BRANDED CANOPY",
    "Charge-N-Go",
    "SAMS XPRESS CAR WASH #365",
])
def test_a_station_with_a_car_wash_is_still_a_station(name):
    """The near-miss worth keeping. An earlier filter excluded any name
    containing "car wash" or "charge up" and deleted 75 rows -- but every one
    is tagged amenity=fuel by the source and they come from the Exxon, Valero,
    Marathon, Phillips and BP locators. "BRANDED CANOPY" is forecourt
    language, not an EV bay. Tidying the name list would have removed real
    places a driver can refuel at."""
    assert not f.NOT_FUEL.search(name)
    assert _rows({"amenity": "fuel", "addr:state": "TX", "name": name})


def test_a_bare_gas_station_name_falls_back_to_brand():
    rows = _rows({"amenity": "fuel", "addr:state": "TX",
                  "name": "Gas Station", "brand": "Sinclair"})
    assert rows and rows[0]["n"] == "Sinclair"


def test_a_real_name_is_never_replaced_by_brand():
    rows = _rows({"amenity": "fuel", "addr:state": "TX",
                  "name": "Buc-ee's #34", "brand": "Buc-ee's"})
    assert rows[0]["n"] == "Buc-ee's #34"


def test_scope_is_the_50_states_plus_dc():
    assert len(f.STATES_50_DC) == 51 and "DC" in f.STATES_50_DC
    for t in ("PR", "GU", "VI", "MP", "AS"):
        assert t not in f.STATES_50_DC
    assert not _rows({"amenity": "fuel", "addr:state": "PR", "name": "Gulf"})


def test_closed_sites_are_left_out():
    assert not _rows({"amenity": "fuel", "addr:state": "TX",
                      "name": "Shell", "opening_hours": "closed"})


def test_the_run_id_is_pinned():
    assert f.RUN == "2026-12-26-13-32-33" and f.RUN in f.BASE


def test_every_brand_looked_for_is_accounted_for():
    """Charlie's rule: used or skipped, with a reason, INCLUDING brands the
    source does not have."""
    assert len(f.BRANDS) >= 40
    assert len(f.NO_US_SPIDER) >= 9
    for chain in ("ARCO", "Citgo", "RaceTrac", "Kum & Go", "Texaco"):
        assert chain in f.NO_US_SPIDER


def test_texaco_is_recorded_as_present_not_absent():
    """Texaco has no spider of its own but is NOT missing: Chevron owns the
    brand and chevron_us carries 1,543 Texaco-named stations. Saying only
    "no US spider" would read as absent and send someone hunting."""
    assert "chevron_us" in f.NO_US_SPIDER["Texaco"]


def test_empty_body_is_not_a_cached_answer():
    src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                            "build_atp_fuel.py"), encoding="utf-8").read()
    assert "os.path.getsize(path) > 0" in src
    assert "if not blob.strip():" in src


def test_clean_is_imported_not_reimplemented():
    src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                            "build_atp_fuel.py"), encoding="utf-8").read()
    assert "from clean_places import clean" in src
