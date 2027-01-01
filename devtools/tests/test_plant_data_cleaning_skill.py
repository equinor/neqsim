"""Runs the cleaning recipe of the neqsim-plant-data skill as it is printed in SKILL.md."""

from pathlib import Path

import numpy as np
import pandas as pd
import pytest

SKILL = Path(__file__).resolve().parents[2] / ".github/skills/neqsim-plant-data/SKILL.md"
TAGS = {"comp_suction_P": "P", "comp_suction_T": "T", "comp_power": "W", "comp_speed": "N"}


def code_between(start, end):
    """Return the text of SKILL.md from one marker up to the next, both found once."""
    text = SKILL.read_text(encoding="utf-8")
    assert text.count(start) == 1
    return text.split(start)[1].split(end)[0]


@pytest.fixture(scope="module")
def recipe():
    """Execute the printed cleaning block and return its names."""
    section = code_between("### Cleaning Function", "## Deployment Workflow")
    names = {}
    exec(section.split("```python")[1].split("```")[0], names)  # noqa: S102
    return names


@pytest.fixture()
def clean(recipe):
    def run(df, tags=TAGS, **options):
        return recipe["clean_plant_data"](
            df, tags, recipe["TAG_LIMITS"], recipe["RUNNING_ABOVE"], **options
        )

    return run


def winter_day(samples=288, stopped=36):
    """Invented day: -12 degC suction, a stop first, and readings with some noise."""
    noise = np.random.default_rng(1).normal(0.0, 0.01, samples)
    runs = np.arange(samples) >= stopped
    return pd.DataFrame(
        {
            "P": 35.0 + noise,
            "T": -12.0 + noise,
            "W": np.where(runs, 3.0 + noise, 0.0),
            "N": np.where(runs, 9000.0 + noise, 0.0),
        },
        index=pd.date_range("2027-01-01", periods=samples, freq="5min"),
    )


def test_cold_temperatures_and_the_stop_are_kept(clean):
    raw = winter_day()
    before = raw.copy()
    data, frozen = clean(raw)
    pd.testing.assert_frame_equal(data[raw.columns], raw)
    pd.testing.assert_frame_equal(raw, before)
    assert not frozen.any().any()
    assert (data["running"] == 0).sum() == 36
    assert data["W"].mean() == pytest.approx(2.625, abs=0.01)
    assert data.loc[data["running"] == 1, "W"].mean() == pytest.approx(3.0, abs=0.01)


def test_a_bad_reading_is_removed_from_its_own_tag_only(clean):
    raw = winter_day()
    raw.iloc[100, raw.columns.get_loc("P")] = 0.0
    raw.iloc[101, raw.columns.get_loc("T")] = -273.0
    raw.iloc[102, raw.columns.get_loc("T")] = np.inf
    data, _ = clean(raw)
    assert data["P"].isna().sum() == 1
    assert data["T"].isna().sum() == 2
    assert data[["W", "N", "running"]].notna().all().all()


def test_zero_drift_of_a_stopped_machine_is_a_stop(clean):
    raw = winter_day()
    raw.iloc[:36, raw.columns.get_loc("W")] = -0.02
    data, frozen = clean(raw)
    assert data["W"].notna().all()
    assert (data["running"] == 0).sum() == 36
    assert not frozen["W"].any()


@pytest.mark.parametrize("stopped", [0, 36])
def test_a_constant_signal_is_flagged_as_a_whole_and_kept(clean, stopped):
    raw = winter_day(stopped=stopped)
    raw["P"] = 35.0
    data, frozen = clean(raw)
    assert frozen["P"].all()
    assert data["P"].eq(35.0).all()


@pytest.mark.parametrize("length, flagged", [(11, 0), (12, 12)])
def test_only_long_runs_are_frozen_also_at_the_start(clean, length, flagged):
    raw = winter_day(stopped=0)
    raw.iloc[:length, raw.columns.get_loc("P")] = 35.0
    _, frozen = clean(raw)
    assert frozen["P"].sum() == flagged
    assert frozen["P"].iloc[:length].all() == bool(flagged)


def test_gaps_do_not_count_as_frozen_samples(clean):
    raw = winter_day(stopped=0)
    column = raw.columns.get_loc("P")
    raw.iloc[:30, column] = np.nan
    raw.iloc[50:61, column] = 35.0
    raw.iloc[61:90, column] = np.nan
    _, frozen = clean(raw)
    assert not frozen["P"].any()


@pytest.mark.parametrize("second_run, flagged", [(6, 0), (12, 12)])
def test_a_gap_breaks_a_run_of_equal_readings(clean, second_run, flagged):
    raw = winter_day(stopped=0)
    column = raw.columns.get_loc("P")
    raw.iloc[:6, column] = 35.0
    raw.iloc[6:16, column] = np.nan
    raw.iloc[16 : 16 + second_run, column] = 35.0
    data, frozen = clean(raw)
    assert data["P"].isna().sum() == 10
    assert frozen["P"].sum() == flagged
    assert not frozen["P"].iloc[:16].any()
    assert frozen["P"].iloc[16 : 16 + second_run].all() == bool(flagged)


def test_state_is_unknown_when_indicators_disagree_or_are_missing(clean):
    raw = winter_day(stopped=0)
    raw.iloc[10:40, raw.columns.get_loc("W")] = 0.0
    raw.iloc[50, [raw.columns.get_loc("W"), raw.columns.get_loc("N")]] = np.nan
    raw.iloc[60, raw.columns.get_loc("W")] = np.nan
    data, frozen = clean(raw)
    assert data["running"].iloc[10:40].isna().all()
    assert np.isnan(data["running"].iloc[50])
    assert data["running"].iloc[60] == 1
    # Power stuck at zero while the speed shows a running machine is suspect.
    assert frozen["W"].iloc[10:40].all()


def test_data_without_running_indicators(clean):
    raw = winter_day()[["P", "T"]]
    data, frozen = clean(raw)
    assert data["running"].isna().all()
    assert not frozen.any().any()


def test_text_all_gaps_and_empty_data(clean):
    raw = winter_day().astype(object)
    raw.iloc[5, 0] = "Bad Input"
    raw["T"] = np.nan
    data, frozen = clean(raw)
    assert data["P"].isna().sum() == 1
    assert data["P"].dtype == float
    assert not frozen["T"].any()
    data, frozen = clean(winter_day().iloc[:0])
    assert len(data) == len(frozen) == 0


def test_duplicate_timestamps(clean):
    raw = winter_day()
    data, frozen = clean(pd.concat([raw, raw.iloc[-1:]]))
    assert len(data) == len(frozen) == 289


def test_bad_arguments_are_refused(recipe, clean):
    with pytest.raises(ValueError, match="comp_suction_P"):
        recipe["clean_plant_data"](winter_day(), TAGS, {}, {})
    with pytest.raises(ValueError, match="at least 2"):
        clean(winter_day(), frozen_samples=1)


def test_report_warns_about_a_wrong_limit_and_a_missing_tag(recipe, clean, capsys):
    raw = winter_day()
    raw["P"] = 0.0  # for example gauge pressure at standstill, read as absolute
    tags = {**TAGS, "comp_flow": "F"}
    data, frozen = clean(raw, tags)
    recipe["print_cleaning_report"](raw, data, frozen, tags)
    printed = capsys.readouterr().out
    assert "288 outside the limits" in printed
    assert printed.count("WARNING") == 1
    assert "comp_flow (F): NOT IN THE DATA" in printed
    assert "Running 252, stopped 36, unknown 0 of 288" in printed


def test_cleaning_step_of_the_end_to_end_example(recipe, tmp_path):
    step = code_between("# ── 5. CLEAN: filter bad data, save cleaned CSV ──", "# ── 6.")
    raw = winter_day()
    exec(step, {**recipe, "df_raw": raw, "TAG_MAP": TAGS, "REFS_DIR": tmp_path})  # noqa: S102
    saved = pd.read_csv(tmp_path / "plant_data_cleaned.csv", index_col=0, parse_dates=True)
    assert len(saved) == 288
    assert saved["T"].max() < 0
    assert (saved["running"] == 0).sum() == 36
