"""Check issue #5313 reference points and parity of the two shipped CSVs."""

import csv
import gzip
from pathlib import Path
import subprocess
import sys

import pytest

ROOT = Path(__file__).resolve().parents[2]
CP_FIELDS = ("CPA", "CPB", "CPC", "CPD", "CPE")


def _open_csv(path: Path):
    if path.suffix == ".gz":
        return gzip.open(path, "rt", encoding="utf-8-sig", newline="")
    return path.open(encoding="utf-8-sig", newline="")


def test_copied_component_cp():
    """Check the stored files directly, before the extended loader overlays standard rows."""
    inventory = ROOT / "docs/thermo/data/copied_cp_references.csv"
    with inventory.open(encoding="utf-8", newline="") as stream:
        references = {row["name"]: row for row in csv.DictReader(stream)}
    assert len(references) == 34

    tables = []
    for filename in ("COMP.csv", "COMP_EXT.csv.gz"):
        path = ROOT / "neqsim-thermo/src/main/resources/data" / filename
        selected = {}
        with _open_csv(path) as stream:
            for row in csv.DictReader(stream):
                name = row["NAME"]
                if name not in references:
                    continue
                reference = references[name]
                assert name not in selected
                assert row["CASnumber"] == reference["CAS"]
                coefficients = tuple(float(row[field]) for field in CP_FIELDS)
                selected[name] = coefficients
                for index in (1, 2, 3):
                    temperature = float(reference[f"T{index}_K"])
                    expected = float(reference[f"Cp{index}_J_mol_K"])
                    actual = sum(c * temperature**i for i, c in enumerate(coefficients))
                    # Allow for rounding of the reference, residual, and stored coefficients.
                    tolerance = (
                        expected * float(reference["max_fit_error_pct"]) / 100 + 0.001
                    )
                    assert abs(actual - expected) <= tolerance, (
                        filename,
                        name,
                        temperature,
                    )
        assert selected.keys() == references.keys()
        tables.append(selected)
    assert tables[0] == tables[1]


@pytest.mark.parametrize(
    ("script", "expected"),
    [
        ("audit_methyl_abbreviations.py", "abbreviated methyl names parsed:"),
        ("report_hc_umrpru_gap.py", "HC components in COMP.csv"),
    ],
)
def test_read_only_database_tools_find_thermo_resources(script, expected):
    result = subprocess.run(
        [sys.executable, str(ROOT / "devtools" / script)],
        cwd=ROOT,
        capture_output=True,
        text=True,
        check=True,
    )
    assert expected in result.stdout
