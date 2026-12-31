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
