"""Tests for the three-source merge. One per rule. Local gate; no CI."""

import json
import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import merge_places as m  # noqa: E402
import state_shapes as ss  # noqa: E402


def P(g, lat, lon, s, n=None, b=None, **kw):
    row = {"g": g, "lat": lat, "lon": lon, "s": s}
    if n:
        row["n"] = n
    if b:
        row["b"] = b
    row.update(kw)
    return row


def _off(metres_east):
    """Degrees of longitude for a given eastward distance at lat 40."""
    import math
    return metres_east / (111320.0 * math.cos(math.radians(40.0)))


# ---- rule 1: same group only, one match each, closest first --------------
def test_different_groups_never_match():
    rows = [P("pharmacy", 40.0, -80.0, "o", "CVS"),
            P("supermarket", 40.0, -80.0, "a", "CVS")]
    out, joins = m.merge_group(rows, "pharmacy", m.RADIUS)
    assert joins == 0


def test_a_place_matches_one_place_only_and_closest_wins():
    """Two ATP candidates near one OSM row: the nearer one takes it and the
    farther one survives on its own, rather than both folding in."""
    near = P("pharmacy", 40.0, -80.0 + _off(10), "a", "CVS Pharmacy")
    far = P("pharmacy", 40.0, -80.0 + _off(120), "a", "CVS Pharmacy")
    rows = [P("pharmacy", 40.0, -80.0, "o", "CVS"), near, far]
    out, joins = m.merge_group(rows, "pharmacy", m.RADIUS)
    assert joins == 1
    assert len(out) == 2
    assert any(r["s"] == "ao" for r in out)


def test_same_source_rows_are_not_cross_matched():
    rows = [P("pharmacy", 40.0, -80.0, "o", "CVS"),
            P("pharmacy", 40.0, -80.0 + _off(20), "o", "CVS")]
    out, joins = m.merge_group(rows, "pharmacy", m.RADIUS)
    assert joins == 0


# ---- rule 2: 150 m / 300 m hospitals / 75 m when unnamed -----------------
def test_matching_name_within_150m_joins():
    rows = [P("pharmacy", 40.0, -80.0, "o", "Walgreens"),
            P("pharmacy", 40.0, -80.0 + _off(140), "a", "Walgreens")]
    assert m.merge_group(rows, "pharmacy", m.RADIUS)[1] == 1


def test_beyond_150m_does_not_join():
    rows = [P("pharmacy", 40.0, -80.0, "o", "Walgreens"),
            P("pharmacy", 40.0, -80.0 + _off(200), "a", "Walgreens")]
    assert m.merge_group(rows, "pharmacy", m.RADIUS)[1] == 0


def test_a_different_name_does_not_join_even_when_close():
    rows = [P("pharmacy", 40.0, -80.0, "o", "Walgreens"),
            P("pharmacy", 40.0, -80.0 + _off(20), "a", "CVS Pharmacy")]
    assert m.merge_group(rows, "pharmacy", m.RADIUS)[1] == 0


def test_hospitals_get_300m():
    rows = [P("hospital", 40.0, -80.0, "o", "Mercy Hospital"),
            P("hospital", 40.0, -80.0 + _off(260), "u", "Mercy Hospital")]
    assert m.merge_group(rows, "hospital", m.RADIUS_HOSPITAL)[1] == 1


def test_an_unnamed_side_needs_75m():
    """Nothing to compare, so the position carries the whole decision."""
    close = [P("supermarket", 40.0, -80.0, "o"),
             P("supermarket", 40.0, -80.0 + _off(60), "a", "Aldi")]
    far = [P("supermarket", 40.0, -80.0, "o"),
           P("supermarket", 40.0, -80.0 + _off(120), "a", "Aldi")]
    assert m.merge_group(close, "supermarket", m.RADIUS)[1] == 1
    assert m.merge_group(far, "supermarket", m.RADIUS)[1] == 0


# ---- rule 3: fire and police ---------------------------------------------
def test_stations_within_300m_join():
    rows = [P("fire_station", 40.0, -80.0, "o", "Fire Station 7"),
            P("fire_station", 40.0, -80.0 + _off(250), "u", "Station 7")]
    assert m.merge_group(rows, "fire_station", m.RADIUS_STATION)[1] == 1


def test_different_station_numbers_stay_separate():
    rows = [P("fire_station", 40.0, -80.0, "o", "Fire Station 7"),
            P("fire_station", 40.0, -80.0 + _off(100), "u", "Fire Station 12")]
    assert m.merge_group(rows, "fire_station", m.RADIUS_STATION)[1] == 0


def test_clearly_different_departments_stay_separate():
    rows = [P("police", 40.0, -80.0, "o", "Springfield Police Department"),
            P("police", 40.0, -80.0 + _off(80), "u", "Capitol Transit Authority")]
    assert m.merge_group(rows, "police", m.RADIUS_STATION)[1] == 0


def test_unsure_keeps_both_is_not_triggered_by_a_shared_word():
    """"Unsure" must not become "merge everything": a shared word is enough
    to join, a positively different number or no shared word is not."""
    rows = [P("police", 40.0, -80.0, "o", "Springfield Police Department"),
            P("police", 40.0, -80.0 + _off(80), "u", "Springfield Police HQ")]
    assert m.merge_group(rows, "police", m.RADIUS_STATION)[1] == 1


# ---- rule 4: fuel, 30 m, brands may differ, ATP brand wins ---------------
def test_fuel_within_30m_joins_across_different_brands():
    rows = [P("fuel", 40.0, -80.0, "o", "Exxon", b="Exxon"),
            P("fuel", 40.0, -80.0 + _off(25), "a", "Mobil", b="Mobil")]
    out, joins = m.merge_group(rows, "fuel", m.RADIUS)
    assert joins == 1
    joined = [r for r in out if r["s"] == "ao"][0]
    assert joined["b"] == "Mobil", "the All The Places brand is newer"


def test_fuel_beyond_30m_stays_separate():
    rows = [P("fuel", 40.0, -80.0, "o", "Exxon"),
            P("fuel", 40.0, -80.0 + _off(60), "a", "Mobil")]
    assert m.merge_group(rows, "fuel", m.RADIUS)[1] == 0


# ---- rule 5: inside one ATP file -----------------------------------------
def test_intra_atp_joins_only_when_the_brand_matches():
    same = [P("fuel", 40.0, -80.0, "a", "Costco", b="Costco"),
            P("fuel", 40.0, -80.0 + _off(30), "a", "Costco Gasoline", b="Costco")]
    assert m.join_intra_atp(same)[1] == 1


def test_two_gas_brands_across_the_street_stay_separate():
    rows = [P("fuel", 40.0, -80.0, "a", "Shell", b="Shell"),
            P("fuel", 40.0, -80.0 + _off(30), "a", "BP", b="BP")]
    assert m.join_intra_atp(rows)[1] == 0


# ---- rule 6: OSM position, ER from OSM only, specialty from either -------
def test_the_openstreetmap_position_is_kept():
    osm = P("hospital", 40.0, -80.0, "o", "Mercy")
    usgs = P("hospital", 40.001, -80.001, "u", "Mercy")
    joined = m.join_pair(usgs, osm)
    assert (joined["lat"], joined["lon"]) == (40.0, -80.0)


def test_the_er_mark_comes_only_from_openstreetmap():
    osm = P("hospital", 40.0, -80.0, "o", "Mercy")
    usgs = P("hospital", 40.0, -80.0, "u", "Mercy", er=1)
    assert "er" not in m.join_pair(usgs, osm)
    osm_er = P("hospital", 40.0, -80.0, "o", "Mercy", er=1)
    assert m.join_pair(osm_er, usgs)["er"] == 1


def test_specialty_is_kept_if_either_source_has_it():
    osm = P("hospital", 40.0, -80.0, "o", "Serenity")
    usgs = P("hospital", 40.0, -80.0, "u", "Serenity", t="specialty")
    assert m.join_pair(osm, usgs)["t"] == "specialty"


def test_sources_are_recorded_on_every_joined_place():
    joined = m.join_pair(P("fuel", 40.0, -80.0, "o", "Shell"),
                         P("fuel", 40.0, -80.0, "a", "Shell"))
    assert set(joined["s"]) == {"o", "a"}


# ---- rule 7: brand-first naming ------------------------------------------
@pytest.mark.parametrize("name,brand,expect", [
    ("Asheville", "Ingles", "Ingles (Asheville)"),
    ("TX0326", "Valero", "Valero (TX0326)"),
])
def test_a_name_that_hides_the_brand_gets_the_brand_first(name, brand, expect):
    assert m.brand_first_name({"n": name, "b": brand})["n"] == expect


def test_a_name_that_already_shows_the_brand_is_left_alone():
    assert m.brand_first_name({"n": "Ingles Markets", "b": "Ingles"})["n"] \
        == "Ingles Markets"


# ---- rule 8: not full grocery stores -------------------------------------
@pytest.mark.parametrize("name", ["Hy-Vee HealthMarket Rx", "Fast & Fresh Hy-Vee"])
def test_the_two_hy_vee_formats_are_dropped(name):
    assert m.norm(name) in {m.norm(x) for x in m.SUPERMARKET_DROP}


def test_an_ordinary_hy_vee_is_not_dropped():
    assert m.norm("Hy-Vee") not in {m.norm(x) for x in m.SUPERMARKET_DROP}


# ---- rule 9: may be closed ------------------------------------------------
def test_the_maybe_closed_radius_is_300m():
    assert m.RADIUS_MAYBE_CLOSED == 300.0


def test_the_written_file_marks_may_be_closed_and_keeps_them():
    path = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(
        os.path.abspath(__file__)))), "data", "places-merged.json")
    if not os.path.exists(path):
        pytest.skip("merged file not built")
    blob = json.load(open(path))
    header, rows = blob[0], blob[1:]
    flagged = [r for r in rows if r.get("c") == 1]
    assert len(flagged) == header["maybe_closed"] > 0
    for row in flagged:
        assert row["g"] == "pharmacy" and row["s"] == "o"


# ---- attribution: real Census outlines, not a bounding box ---------------
@pytest.mark.parametrize("label,lat,lon,inside", [
    ("White House", 38.8977, -77.0365, True),
    ("Arlington VA", 38.8816, -77.0910, False),
    ("Bethesda MD", 38.9847, -77.0947, False),
    ("Alexandria VA", 38.8048, -77.0469, False),
    ("Silver Spring MD", 38.9907, -77.0261, False),
])
def test_dc_attribution_uses_the_real_outline(label, lat, lon, inside):
    """A box is not a jurisdiction. The DC box spans ~162 sq mi against the
    District's 68, and attributing by box reported 542 DC fuel stations
    against 109 from OSM and 68 from ATP."""
    assert ss.in_state(lat, lon, "DC") is inside, label


def test_indiana_attribution_excludes_cincinnati():
    assert ss.in_state(39.7684, -86.1581, "IN")
    assert not ss.in_state(39.1031, -84.5120, "IN")


def test_the_aleutians_past_180_are_still_alaska():
    assert ss.in_state(52.91, 172.94, "AK")


def test_all_51_outlines_load():
    assert len(ss.states()) == 51 and "DC" in ss.states()


# ---- header ---------------------------------------------------------------
def test_the_header_carries_dates_and_three_credits():
    path = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(
        os.path.abspath(__file__)))), "data", "places-merged.json")
    if not os.path.exists(path):
        pytest.skip("merged file not built")
    header = json.load(open(path))[0]
    assert len(header["credits"]) == 3
    assert any("OpenStreetMap" in c for c in header["credits"])
    assert any("Geological Survey" in c for c in header["credits"])
    assert any("All The Places" in c for c in header["credits"])
    assert header["source_dates"]["openstreetmap"]
    assert header["source_dates"]["alltheplaces_run"]
    assert header["sources_key"] == {"o": "OpenStreetMap", "u": "USGS",
                                     "a": "All The Places"}
