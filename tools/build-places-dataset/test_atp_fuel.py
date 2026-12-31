"""Tests for the All The Places fuel builder. Local gate; no CI workflows."""

import json
import os
import sys
import tempfile

import pytest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import build_atp_fuel as f  # noqa: E402


# Austin, Texas -- the default state in these fixtures is TX, so the default
# position must actually BE in Texas. It was (-80.0, 40.0), which is
# Pennsylvania, and every TX fixture broke the moment the position-vs-claimed-
# state check landed. The check was right; the fixture was wrong.
def _rows(props, coords=(-97.74, 30.27)):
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


# ----------------------------------------------------------- brand field
def test_brand_is_carried_in_a_short_b_field():
    """~18,500 fuel rows carry a store code or a local name with no brand in
    it -- "TX0326", "LEE LIPTON MART". The merge needs the brand."""
    rows = _rows({"amenity": "fuel", "addr:state": "TX",
                  "name": "TX0326", "brand": "Exxon"})
    assert rows[0]["n"] == "TX0326"
    assert rows[0]["b"] == "Exxon"


def test_the_sources_own_brand_is_used_per_record():
    """So a Texaco stays Texaco instead of being folded into Chevron, even
    though it arrives under chevron_us."""
    rows = _rows({"amenity": "fuel", "addr:state": "TX",
                  "name": "LEE LIPTON MART", "brand": "Texaco"})
    assert rows[0]["b"] == "Texaco"


def test_no_brand_field_when_the_source_gives_none():
    rows = _rows({"amenity": "fuel", "addr:state": "TX", "name": "Joe's Gas"})
    assert "b" not in rows[0]


# ------------------------------------------------- position vs claimed state
def test_a_perth_shell_station_is_refused():
    """addr:state "WA" is Western Australia as well as Washington."""
    assert not _rows({"amenity": "fuel", "addr:state": "WA",
                      "name": "Shell", "brand": "Shell"},
                     coords=(115.86, -31.95))


def test_a_seattle_shell_station_is_kept():
    assert _rows({"amenity": "fuel", "addr:state": "WA", "name": "Shell"},
                 coords=(-122.33, 47.61))


def test_an_aleutian_station_past_180_is_kept():
    assert _rows({"amenity": "fuel", "addr:state": "AK", "name": "Shell"},
                 coords=(172.94, 52.91))


def test_a_foreign_country_value_is_refused_even_with_a_us_looking_state():
    assert not _rows({"amenity": "fuel", "addr:state": "WA", "name": "Shell",
                      "addr:country": "AU"}, coords=(-122.33, 47.61))


# ------------------------------------------------------------ close pairs
def test_the_pair_count_compares_every_record_with_every_other():
    """The first version compared only store files against brand files and
    reported 13 -- two orders of magnitude low, because most duplicates are
    brand-against-brand: an Exxon row and a Mobil row on one forecourt. The
    all-pairs count is ~1,361. Nothing is removed either way."""
    src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                            "build_atp_fuel.py"), encoding="utf-8").read()
    assert "pairs_within_50m" in src
    assert "store_brand_pairs_within_50m" not in src
    assert "if jdx <= idx:" in src, "each unordered pair must be counted once"


def test_the_written_header_records_the_pair_count():
    path = os.path.join(os.path.dirname(os.path.dirname(
        os.path.dirname(os.path.abspath(__file__)))), "data",
        "places-atp-fuel.json")
    if not os.path.exists(path):
        pytest.skip("fuel file not built in this checkout")
    header = json.load(open(path))[0]
    assert header["pairs_within_50m"] > 1000


def test_walmart_is_fetched_from_the_earlier_complete_run():
    """walmart_us is empty in the pinned run, so the builder reaches back to
    the first complete weekly run and records that date in the header."""
    assert f.WALMART_RUN == "2026-12-05-13-32-33"
    assert f.WALMART_RUN != f.RUN


def test_walmart_still_contributes_no_fuel_rows():
    """Checked at the SOURCE, not inferred from the filter: that file carries
    amenity=None on all 4,037 features, shop=supermarket on 4,034, and
    departments=None throughout. It marks no gas station itself, so it adds
    nothing here -- "don't assume every Walmart has a pharmacy" turned out to
    apply to fuel as well."""
    assert not _rows({"shop": "supermarket", "addr:state": "TX",
                      "name": "Walmart Supercenter", "brand": "Walmart"})
