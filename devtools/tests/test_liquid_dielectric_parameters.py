"""Verify liquid permittivity in both shipped tables before the extended loader overlays rows."""

import csv
import gzip
from pathlib import Path

DATA = Path(__file__).resolve().parents[2] / "neqsim-process/src/main/resources/data"
FIELDS = tuple(f"DIELECTRICPARAMETER{i}" for i in range(1, 6))


def _open_csv(path: Path):
    if path.suffix == ".gz":
        return gzip.open(path, "rt", encoding="utf-8-sig", newline="")
    return path.open(encoding="utf-8-sig", newline="")

# CAS, absolute tolerance, (T in K, relative permittivity). Sources and ranges
# are given in the ionic and electrolyte section of the component database guide.
REFERENCES = {
    "acetone": ("67-64-1", 0.21, [(278.15, 22.80), (298.15, 20.59), (313.15, 19.12)]),
    "1-propanol": (
        "71-23-8",
        0.34,
        [(278.15, 23.37), (298.15, 20.42), (323.15, 17.11)],
    ),
    "i-propanol": (
        "67-63-0",
        0.07,
        [(283.15, 21.73), (298.15, 19.30), (318.15, 16.21)],
    ),
    "n-hexane": (
        "110-54-3",
        0.001,
        [(248.15, 1.9540), (273.15, 1.9178), (298.15, 1.8799)],
    ),
    # NBS Circular 514, entry at 20 C and endpoints evaluated with its tabulated slope.
    "n-pentane": (
        "109-66-0",
        0.001,
        [(223.15, 1.956), (293.15, 1.844), (303.15, 1.828)],
    ),
    # CRC correlation at 143 K, checked against the NBS observation at 20 C.
    "i-pentane": ("78-78-4", 0.002, [(143.0, 2.0494), (293.15, 1.843)]),
}

STANDARD_ALIASES = {"MEGPVTsim18": "MEG", "MEGPVTsim19": "MEG"}
EXTENDED_ALIASES = {
    **STANDARD_ALIASES,
    "ethylene glycol": "MEG",
    "isopropanol": "i-propanol",
    "hexane": "n-hexane",
    "pentane": "n-pentane",
    "isopentane": "i-pentane",
}


def test_liquid_dielectric_parameters():
    tables = []
    for filename, aliases in (
        ("COMP.csv", STANDARD_ALIASES),
        ("COMP_EXT.csv.gz", EXTENDED_ALIASES),
    ):
        expected_names = set(REFERENCES) | {"MEG"} | set(aliases)
        selected = {}
        with _open_csv(DATA / filename) as stream:
            for row in csv.DictReader(stream):
                name = row["NAME"]
                if name not in expected_names:
                    continue
                assert name not in selected, (filename, name)
                parent = aliases.get(name, name)
                expected_cas = "107-21-1" if parent == "MEG" else REFERENCES[parent][0]
                assert row["CASnumber"] == expected_cas, (filename, name)
                selected[name] = tuple(float(row[field]) for field in FIELDS)

        assert selected.keys() == expected_names
        for name, (_, tolerance, points) in REFERENCES.items():
            a, b, c, d, e = selected[name]
            for temperature, reference in points:
                actual = (
                    a
                    + b / temperature
                    + temperature * (c + temperature * (d + temperature * e))
                )
                assert abs(actual - reference) <= tolerance, (
                    filename,
                    name,
                    temperature,
                    actual,
                )
        for alias, parent in aliases.items():
            assert selected[alias] == selected[parent], (filename, alias)
        tables.append(selected)

    standard, extended = tables
    for name in standard:
        assert standard[name] == extended[name], name


def test_expanded_liquid_references():
    """Check the source-to-NeqSim coefficient mapping, each alias and the measured datum."""
    inventory = DATA.parents[3] / "docs/thermo/data/liquid_permittivity_references.csv"
    with inventory.open(encoding="utf-8", newline="") as stream:
        references = list(csv.DictReader(stream))
    assert len({r["CAS"] for r in references}) == len(references)
    tables = []
    for filename, column in (
        ("COMP.csv", "standard_names"),
        ("COMP_EXT.csv.gz", "extended_names"),
    ):
        expected = {}
        for reference in references:
            for name in filter(None, reference[column].split("|")):
                assert name not in expected
                expected[name] = reference
        parents = {r["canonical"] for r in references if r["canonical"]}
        rows = {}
        with _open_csv(DATA / filename) as stream:
            for row in csv.DictReader(stream):
                name = row["NAME"]
                if name in expected or name in parents:
                    assert name not in rows
                    rows[name] = (
                        row["CASnumber"],
                        tuple(float(row[f]) for f in FIELDS),
                    )

        assert rows.keys() == expected.keys() | parents
        for name, reference in expected.items():
            cas, coefficients = rows[name]
            assert cas == reference["CAS"], (filename, name)
            if reference["canonical"]:
                # A few legacy extended parent rows carry a placeholder CAS.
                # Resolve the named parent against its authoritative standard row.
                parent_table = tables[0] if tables else rows
                assert rows[name] == parent_table[reference["canonical"]], (
                    filename,
                    name,
                )
                continue

            # The handbook and NBS expressions have no inverse-temperature term.
            a, b, c, d = (float(reference[key]) for key in "ABCD")
            assert coefficients == (a, 0.0, b, c, d), (filename, name)
            tref = float(reference["Tref_K"])
            if reference["basis"] == "optical estimate":
                assert not reference["epsilon_ref"]
                assert (b, c, d) == (0, 0, 0)
                assert abs(a - float(reference["n_D"]) ** 2) <= 5.1e-7
                assert not reference["Tmin_K"] and not reference["Tmax_K"]
                continue
            observed = float(reference["epsilon_ref"])
            calculated = a + tref * (b + tref * (c + tref * d))
            if reference["basis"].endswith("point"):
                assert (b, c, d) == (0, 0, 0)
                assert calculated == observed
                assert not reference["Tmin_K"] and not reference["Tmax_K"]
            else:
                low, high = float(reference["Tmin_K"]), float(reference["Tmax_K"])
                for t in (low, (low + high) / 2, high):
                    assert a + t * (b + t * (c + t * d)) >= 1, (filename, name, t)
                if low - 0.5 <= tref <= high + 0.5:
                    assert abs(calculated - observed) <= 0.1 * observed, (
                        filename,
                        name,
                    )
        tables.append(rows)

    standard, extended = tables
    for name in standard.keys() & extended.keys():
        assert standard[name][1] == extended[name][1], name

    # Independent static data from NPL MAT 23 section 6 and NBS Circular 514.
    for name, temperature, observed, tolerance in (
        ("cyclohexane", 298.15, 2.015, 0.002),
        ("1-butanol", 298.15, 17.53, 0.21),
        ("dimethyl sulfoxide", 298.15, 46.49, 0.35),
        ("n-octane", 293.15, 1.948, 0.002),
        ("hydrogen peroxide", 273.15, 84.2, 0.16),
    ):
        a, b, c, d, e = extended[name][1]
        actual = (
            a
            + b / temperature
            + temperature * (c + temperature * (d + temperature * e))
        )
        assert abs(actual - observed) <= tolerance, name


def test_optical_approximation_against_measured_hydrocarbons():
    """Compare optical estimates with static observations at temperatures within 2 K."""
    source = (
        DATA.parents[3] / "docs/thermo/data/liquid_permittivity_optical_controls.csv"
    )
    with source.open(encoding="utf-8", newline="") as stream:
        controls = list(csv.DictReader(stream))
    assert len({r["CAS"] for r in controls}) == len(controls) == 36
    errors = []
    for row in controls:
        assert abs(float(row["RI_T_K"]) - float(row["static_T_K"])) <= 2.0
        expected = float(row["epsilon_static"])
        errors.append(abs(float(row["n_D"]) ** 2 - expected) / expected)
    assert max(errors) < 0.017
    assert sum(errors) / len(errors) < 0.0042
