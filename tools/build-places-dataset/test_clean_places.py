"""Unit tests for the places cleanup rules.

Runs on the Mac: `python3 -m pytest tools/build-places-dataset/ -q`.
This repo has NO GitHub Actions workflows and must not gain any, so these are
a local gate, not a CI gate.

Every case here is one that was wrong in a real run, or one the owner named
explicitly. The point of the file is that a future tightening of a rule cannot
silently delete a real place again: the cleanup's own in-run guards used to be
the only protection, and an assertion inside a script is only checked when
somebody runs the script.
"""

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from clean_places import clean  # noqa: E402


def _survives(name, group, er=None):
    """True if a place with this name survives the cleanup."""
    place = {"g": group, "lat": 40.0, "lon": -80.0, "n": name}
    if er is not None:
        place["er"] = er
    kept, _removed, _marked, _dupes = clean([place])
    return bool(kept)


def _marked_specialty(name, group, er=None):
    place = {"g": group, "lat": 40.0, "lon": -80.0, "n": name}
    if er is not None:
        place["er"] = er
    kept, _removed, _marked, _dupes = clean([place])
    assert kept, f"{name!r} was removed, expected it to survive"
    return kept[0].get("t") == "specialty"


# ---------------------------------------------------------------- police
#
# The jail rule removed sheriff's offices that share a building with the jail.
# In a small county that building IS the only law enforcement for miles, so
# deleting it is the same wrong-place failure the cleanup exists to prevent,
# pointing the other way.
@pytest.mark.parametrize("name", [
    "Garza County Sheriff's Office & Jail",
    "Traill County Sheriff's Department/Jail",
    "Blue Earth County Sheriff's Office & Jail",
    "Blaine County Sheriff's Office / Jail",
    "Charleston County Sheriff's Office - Detention Center",
    "Charlotte County Sheriff's Office - Corrections",
    "Albany County Detention Center, Police and Sheriff Station.",
    "Calcasieu Parish Sheriff's Office - Prison",
])
def test_sheriff_sharing_a_jail_building_stays(name):
    assert _survives(name, "police"), f"{name!r} must stay"


@pytest.mark.parametrize("name", [
    "Harris County Jail",
    "Seminole County Jail",
    "Kapolei Juvenille Detention Facility",
    "Berkeley County Detention Center",
    "Falfurrias Border Patrol Station",
    "Old Jail",
])
def test_custody_only_goes(name):
    assert not _survives(name, "police"), f"{name!r} must go"


@pytest.mark.parametrize("name", [
    # Named a sheriff or police department, but still a custody or support
    # UNIT rather than somewhere a person can walk in for help.
    "Hillsborough County Sheriff's Office Jail Division I",
    "Lee County Sheriff's Office Corrections Bureau Jail",
    "Corpus Christi Police Department - Impound",
    "SAPD Training Academy",
    "Alachua County Sheriff's Office - Training",
    "Anchorage Police Department Training Center",
])
def test_custody_or_support_unit_goes_even_when_it_says_police(name):
    assert not _survives(name, "police"), f"{name!r} must go"


# ------------------------------------------------------------------ fire
def test_real_station_that_also_trains_stays():
    assert _survives("Fire Station 2 & Training", "fire_station")


@pytest.mark.parametrize("name", [
    "Plano Fire Training Center",
    "San Antonio Fire Training Academy",
    "Mississippi State Fire Academy",
    "The Roberts Family Training Field",
])
def test_training_only_fire_sites_go(name):
    assert not _survives(name, "fire_station"), f"{name!r} must go"


# -------------------------------------------------------------- hospitals
def test_arnold_palmer_stays_and_is_not_specialty():
    """The owner's named case. An ER mark overrides the specialty rule, so
    this is protected by the mechanism rather than by a hand-coded exception.
    """
    assert _survives("Arnold Palmer Hospital for Children", "hospital", er=1)
    assert not _marked_specialty(
        "Arnold Palmer Hospital for Children", "hospital", er=1)


@pytest.mark.parametrize("name", [
    "Jackson Behavioral Health Hospital",
    "South Texas Behavioral Health Center",
    "New Horizons Of Treasure Coast - Mental Health Center",
])
def test_mental_health_is_marked_not_removed(name):
    assert _survives(name, "hospital"), f"{name!r} must not be deleted"
    assert _marked_specialty(name, "hospital"), f"{name!r} must be flagged"


@pytest.mark.parametrize("name", [
    "West Gables Rehabilitation Hospital",
    "HealthSouth Rehabilitation Center of Miami",
    "Centerstone Bradenton - Hospital and Addiction Center",
])
def test_rehab_is_marked_not_removed(name):
    assert _survives(name, "hospital"), f"{name!r} must not be deleted"
    assert _marked_specialty(name, "hospital"), f"{name!r} must be flagged"


def test_an_er_mark_beats_a_specialty_name():
    """A behavioral hospital that does carry an ER stays in the main list."""
    assert not _marked_specialty("Palms Behavioral Health", "hospital", er=1)
    assert _marked_specialty("Palms Behavioral Health", "hospital")


# ----------------------------------------------------------------- animal
@pytest.mark.parametrize("name,group", [
    ("Apex Veterinary Specialists", "hospital"),
    ("Express Veterinary Pharmacy", "pharmacy"),
    ("Golden Gate Veterinary Compounding Pharmacy", "pharmacy"),
])
def test_animal_medicine_goes(name, group):
    assert not _survives(name, group), f"{name!r} must go"


# ------------------------------------------------------------ closed/former
def test_formerly_describes_an_open_station_and_stays():
    """The trap. "Formerly" usually introduces a station's previous name."""
    assert _survives(
        "Sandy Spring Fire Station 4 (Formerly Atlanta Station 39)",
        "fire_station")


@pytest.mark.parametrize("name", [
    "Former DFW Airport Fire Station 2",
    "(Former) Plymouth Fire Station 7",
    "[Former!] Etna Fire Department",
    "Indianapolis Fire Department - Former Station 3",
    "South Palm Beach Fire Department (closed)",
    "Eureka Fire House (CLOSED)",
    "Los Angeles County Fire Department (Out of Service)",
])
def test_closed_and_former_go(name):
    """Note (Former) and [Former!] do not START with "former", so a
    startswith test would keep them while a bare substring test would delete
    the "Formerly" station above. Whole-word with a negative lookahead is
    what gets both right."""
    assert not _survives(name, "fire_station"), f"{name!r} must go"


# ------------------------------------------------------------- duplicates
def test_exact_duplicates_collapse_to_one():
    rows = [
        {"g": "fuel", "lat": 40.0, "lon": -80.0, "n": "Shell"},
        {"g": "fuel", "lat": 40.0, "lon": -80.0, "n": "Shell"},
    ]
    kept, _removed, _marked, dupes = clean(rows)
    assert len(kept) == 1
    assert dupes == 1


def test_same_position_different_group_is_not_a_duplicate():
    """A pharmacy counter inside a supermarket is two real places."""
    rows = [
        {"g": "supermarket", "lat": 40.0, "lon": -80.0, "n": "Kroger"},
        {"g": "pharmacy", "lat": 40.0, "lon": -80.0, "n": "Kroger Pharmacy"},
    ]
    kept, _removed, _marked, dupes = clean(rows)
    assert len(kept) == 2
    assert dupes == 0


def test_unnamed_places_are_never_deduped_by_name():
    """Two unnamed drinking fountains metres apart are two fountains."""
    rows = [
        {"g": "drinking_water", "lat": 40.0, "lon": -80.0},
        {"g": "drinking_water", "lat": 40.0005, "lon": -80.0005},
    ]
    kept, _removed, _marked, _dupes = clean(rows)
    assert len(kept) == 2


# ---------------------------------------------------------------- shelters
def test_no_shelter_rule_lives_here():
    """Shelters are excluded at HARVEST time, by tag, not by name.

    This test exists to stop someone adding a name-based shelter rule later:
    a refuge for people hiding from abuse must never be matched by name in a
    file that ships, because the name itself is the sensitive part.
    """
    source = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                               "clean_places.py"), encoding="utf-8").read()
    body = "\n".join(line for line in source.splitlines()
                     if not line.strip().startswith("#"))
    assert "shelter" not in body.lower(), (
        "shelter filtering belongs in the harvester's tag rules, not in a "
        "name-matching cleanup"
    )
