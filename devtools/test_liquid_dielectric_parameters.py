"""Verify liquid permittivity in both shipped tables before the extended loader overlays rows."""

import csv
from pathlib import Path

DATA = Path(__file__).resolve().parents[1] / "src/main/resources/data"
FIELDS = tuple(f"DIELECTRICPARAMETER{i}" for i in range(1, 6))

# CAS, absolute tolerance, (T in K, relative permittivity). Sources and ranges
# are given in the ionic and electrolyte section of the component database guide.
REFERENCES = {
    "acetone": ("67-64-1", 0.21, [(278.15, 22.80), (298.15, 20.59), (313.15, 19.12)]),
    "1-propanol": ("71-23-8", 0.34, [(278.15, 23.37), (298.15, 20.42), (323.15, 17.11)]),
    "i-propanol": ("67-63-0", 0.07, [(283.15, 21.73), (298.15, 19.30), (318.15, 16.21)]),
    "n-hexane": ("110-54-3", 0.001, [(248.15, 1.9540), (273.15, 1.9178), (298.15, 1.8799)]),
    # NBS Circular 514, entry at 20 C and endpoints evaluated with its tabulated slope.
    "n-pentane": ("109-66-0", 0.001, [(223.15, 1.956), (293.15, 1.844), (303.15, 1.828)]),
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
    for filename, aliases in (("COMP.csv", STANDARD_ALIASES), ("COMP_EXT.csv", EXTENDED_ALIASES)):
        expected_names = set(REFERENCES) | {"MEG"} | set(aliases)
        selected = {}
        with (DATA / filename).open(encoding="utf-8-sig", newline="") as stream:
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
                actual = a + b / temperature + temperature * (c + temperature * (d + temperature * e))
                assert abs(actual - reference) <= tolerance, (filename, name, temperature, actual)
        for alias, parent in aliases.items():
            assert selected[alias] == selected[parent], (filename, alias)
        tables.append(selected)

    standard, extended = tables
    for name in standard:
        assert standard[name] == extended[name], name
