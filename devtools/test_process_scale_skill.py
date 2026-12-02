"""Regression cases for reading a single COMPSALT table over the Java bridge."""

import importlib.util
from pathlib import Path
from unittest.mock import Mock

import pytest

SCRIPT = (
    Path(__file__).resolve().parents[1]
    / ".github/skills/neqsim-process-scale"
    / "scripts/screen_station.py"
)
spec = importlib.util.spec_from_file_location("screen_station", SCRIPT)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


@pytest.fixture()
def solved():
    fluid = Mock()
    fluid.getTemperature.return_value = 25.0
    fluid.getPressure.return_value = 5.0
    fluid.hasPhaseType.return_value = True
    aqueous = fluid.getPhase.return_value
    aqueous.hasComponent.return_value = False
    aqueous.getComponent.return_value.getFlowRate.return_value = 20.0
    return fluid


def test_table_is_shared_by_minerals_and_live_state_is_preserved(solved):
    ops = Mock()
    ops.return_value.getResultTable.return_value = [
        ["Salt", "relative solubility", ""],
        ["CaCO3", "1.61", ""],
        ["NaCl", "0.01", ""],
    ]
    rows = module.screen_station(
        "LP", solved, ["CaCO3", "NaCl", "BaSO4"], ops, qualification_gaps=[]
    )
    ops.assert_called_once_with(solved.clone.return_value)
    ops.return_value.checkScalePotential.assert_called_once()
    assert [r["status"] for r in rows] == [
        "supersaturated",
        "at_or_below_saturation",
        "unqualified",
    ]
    assert rows[0]["SR"] == 1.61
    assert rows[1]["SI"] == -2
    assert rows[2]["SR"] is None


def test_qualification_dry_and_meg_skip_the_solver(solved):
    ops = Mock()

    def check(gaps):
        return module.screen_station(
            "LP", solved, ["CaCO3"], ops, qualification_gaps=gaps
        )[0]

    assert check(["carbon balance failed"])["reason"] == "carbon balance failed"
    solved.hasPhaseType.return_value = False
    assert check([])["status"] == "no_aqueous_phase"
    solved.hasPhaseType.return_value = True
    aqueous = solved.getPhase.return_value
    aqueous.hasComponent.return_value = True
    aqueous.getComponent.return_value.getNumberOfMolesInPhase.return_value = 0.1
    assert "MEG" in check([])["reason"]
    ops.assert_not_called()
