"""A size or speed that nobody gave must not look like model data in the process-study report."""

import copy
import csv
import importlib.util
import os
import subprocess
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))

import psr_extract
import psr_handoff
import psr_report
import psr_validate


class _JavaClass:
    def __init__(self, names):
        self.names = names

    def getSimpleName(self):
        return self.names[0]

    def getSuperclass(self):
        return _JavaClass(self.names[1:]) if self.names[1:] else None


class _Unit:
    """Stand-in for a Java unit; ``answers`` maps the methods that this NeqSim version has to their results."""

    def __init__(self, classes, **answers):
        self.classes = classes
        for name, answer in answers.items():
            setattr(self, name, lambda value=answer: value)

    def getClass(self):
        return _JavaClass(self.classes)


SIZE = {"internal_diameter_m": 1.0, "length_m": 5.0}


def _status(unit, values):
    values = dict(values)
    origins = psr_extract.separate_start_values(unit, values)
    return values, {key: origin["status"] for key, origin in origins.items()}


def test_size_never_given_is_left_out_also_for_a_subclass():
    unit = _Unit(
        ["GasScrubber", "Separator"],
        isInternalDiameterSpecified=False,
        isSeparatorLengthSpecified=True,
    )
    assert _status(unit, SIZE) == ({"length_m": 5.0}, {"internal_diameter_m": "not_given"})


def test_given_value_equal_to_the_start_value_is_kept():
    vessel = _Unit(["Separator"], isInternalDiameterSpecified=True, isSeparatorLengthSpecified=True)
    assert _status(vessel, SIZE) == (SIZE, {})
    machine = _Unit(["Compressor"], canSelectMechanicalDesignSpeed=False)
    assert _status(machine, {"speed_rpm": 3000.0}) == ({"speed_rpm": 3000.0}, {})


def test_calculated_values_are_kept():
    vessel = _Unit(["Separator"], isInternalDiameterSpecified=False, isSeparatorLengthSpecified=False)
    calculated = {"internal_diameter_m": 1.4, "length_m": 7.1}
    assert _status(vessel, calculated) == (calculated, {})
    vessel.isAutoSized = lambda: True  # sized to exactly the start value
    assert _status(vessel, SIZE) == (SIZE, {})


def test_model_without_the_methods_gives_unconfirmed_and_not_a_guess():
    assert _status(_Unit(["Separator"]), SIZE) == (
        SIZE,
        {"internal_diameter_m": "unconfirmed", "length_m": "unconfirmed"},
    )
    assert _status(_Unit(["Compressor"]), {"speed_rpm": 3000.0})[1] == {"speed_rpm": "unconfirmed"}
    assert _status(_Unit(["Compressor"]), {"speed_rpm": 9000.0})[1] == {}
    assert _status(_Unit(["Cooler"]), SIZE)[1] == {}


def _data():
    """Two cases: K-1 has no speed in case A and 9000 rpm in case B; V-1 has an unconfirmed diameter and no length."""
    start = {"status": "not_given", "start_value": 3000.0}
    return {
        "cases": [{"id": "A", "label": ""}, {"id": "B", "label": ""}],
        "components": [],
        "streams": [],
        "equipment": [
            {
                "tag": "K-1", "area": "main", "java_class": "Compressor", "category": "compressor",
                "inlet_streams": [], "outlet_streams": [], "design": {}, "design_origin": {},
                "results": {
                    "A": {"extras": {"pressure_ratio": 3.0}, "value_origin": {"speed_rpm": start}},
                    "B": {"extras": {"pressure_ratio": 3.0, "speed_rpm": 9000.0}, "value_origin": {}},
                },
            },
            {
                "tag": "V-1", "area": "main", "java_class": "Separator", "category": "separator",
                "inlet_streams": [], "outlet_streams": [], "design": {"internal_diameter_m": 1.0},
                "design_origin": {
                    "internal_diameter_m": {"status": "unconfirmed", "start_value": 1.0},
                    "length_m": {"status": "not_given", "start_value": 5.0},
                },
                "results": {"A": {}, "B": {}},
            },
        ],
    }


def test_rows_name_the_cases_of_a_speed_and_none_for_a_size():
    rows = {(r["tag"], r["key"]): (r["status"], r["cases"]) for r in psr_extract.start_value_rows(_data())}
    assert rows == {
        ("K-1", "speed_rpm"): ("not_given", ["A"]),
        ("V-1", "internal_diameter_m"): ("unconfirmed", []),
        ("V-1", "length_m"): ("not_given", []),
    }


def test_equipment_export_marks_the_values(tmp_path):
    paths = psr_extract.write_outputs(_data(), str(tmp_path))
    with open(paths["equipment"], newline="", encoding="utf-8") as handle:
        rows = {(r["tag"], r["case"]): r for r in csv.DictReader(handle)}
    assert rows["K-1", "A"]["speed_rpm"] == ""
    assert rows["K-1", "A"]["not_given_in_model"] == "speed_rpm (start value 3000)"
    assert rows["K-1", "B"]["speed_rpm"] == "9000.0" and rows["K-1", "B"]["not_given_in_model"] == ""
    assert rows["V-1", "A"]["unconfirmed_start_values"] == "internal_diameter_m (start value 1)"
    assert rows["V-1", "A"]["not_given_in_model"] == "length_m (start value 5)"


def test_word_table_texts():
    builder = object.__new__(psr_report.ReportBuilder)
    builder.data, builder.cases, builder.S = _data(), ["A", "B"], {}
    _header, rows = builder._unit_summary("compressor", builder.data["equipment"][:1])
    assert [row[-1] for row in rows] == ["not given", "9000"]
    vessel = builder.data["equipment"][1]
    assert psr_report._values_with_origin(vessel["design"], vessel["design_origin"], 3) == [
        "internal_diameter_m=1 (unconfirmed)",
        "length_m=not given",
    ]


def test_validation_warns_only_about_printed_values():
    data = _data()
    check = psr_validate._start_value_check(data)
    assert check["status"] == "WARN" and "V-1 internal_diameter_m" in check["detail"]
    del data["equipment"][1]
    check = psr_validate._start_value_check(data)
    assert check["status"] == "PASS" and "not given and left out: K-1 speed_rpm" in check["detail"]
    detail = psr_validate._reference_detail("unit:K-1:extras.speed_rpm:A", data)
    assert "never given" in detail
    assert "value_origin" not in psr_validate._reference_detail("unit:K-1:speeds:A", data)


def test_narrative_references_preserve_start_value_origin():
    data = _data()
    result = data["equipment"][0]["results"]["A"]
    resolver = psr_report.Resolver(data, {}, {}, {})
    ref = "unit:K-1:extras.speed_rpm:A"
    metadata = "unit:K-1:value_origin.speed_rpm.start_value:A"
    assert resolver.text(ref) == "n/a"
    assert resolver.text(metadata) == "n/a"
    assert resolver.errors == [ref, metadata]
    assert resolver.used == []
    assert "provenance" in psr_validate._reference_detail(metadata, data)
    result["extras"]["speed_rpm"] = 3000.0
    result["value_origin"]["speed_rpm"]["status"] = "unconfirmed"
    assert resolver.expand(f"[[{ref}|.0f]] rpm") == "3000 (unconfirmed) rpm"
    assert resolver.used[-1]["value"] == 3000.0
    assert resolver.text("unit:K-1:extras.speed_rpm:B", ".0f") == "9000"
    assert resolver.text("unit:K-1:extras.pressure_ratio:A", ".1f") == "3.0"


def test_data_written_by_an_earlier_toolkit_still_works(tmp_path):
    data = copy.deepcopy(_data())
    for unit in data["equipment"]:
        del unit["design_origin"]
        for result in unit["results"].values():
            result.pop("value_origin", None)
    assert psr_extract.start_value_rows(data) == []
    assert psr_validate._start_value_check(data)["status"] == "PASS"
    assert psr_extract.write_outputs(data, str(tmp_path))["equipment"]


def test_handoff_carries_the_origin():
    machine, vessel = psr_handoff._equipment(_data())
    assert machine["by_case"]["A"]["value_origin"]["speed_rpm"]["status"] == "not_given"
    assert vessel["design_origin"]["length_m"]["status"] == "not_given"


def test_start_values_and_origin_with_the_installed_neqsim():
    """The table of start values must agree with NeqSim, and a given value must never be left out."""
    if importlib.util.find_spec("neqsim") is None:
        pytest.skip("requires the installed neqsim package")
    # The source integration tests must be free to start their own JVM with the checkout.
    subprocess.run([sys.executable, os.path.abspath(__file__)], check=True)


def _check_installed_start_values():
    from neqsim import jneqsim

    equipment = jneqsim.process.equipment
    for name, unit in (
        ("Separator", equipment.separator.Separator("V")),
        ("Compressor", equipment.compressor.Compressor("K")),
        ("Tank", equipment.tank.Tank("T")),
        ("DistillationColumn", equipment.distillation.DistillationColumn("C", 3, True, True)),
    ):
        _values, origins = psr_extract.unit_design({"_obj": unit})
        if name == "Compressor":
            values = {"speed_rpm": float(unit.getSpeed())}
            origins = psr_extract.separate_start_values(unit, values)
        assert {k: o["start_value"] for k, o in origins.items()} == psr_extract.START_VALUES[name], name
        knows = hasattr(unit, "isInternalDiameterSpecified") or hasattr(unit, "canSelectMechanicalDesignSpeed")
        assert {o["status"] for o in origins.values()} == {"not_given" if knows else "unconfirmed"}, name
    vessel = equipment.separator.Separator("V2")
    vessel.setInternalDiameter(1.0)
    vessel.setSeparatorLength(5.0)
    values, origins = psr_extract.unit_design({"_obj": vessel})
    assert values == SIZE
    if hasattr(vessel, "isInternalDiameterSpecified"):
        assert origins == {}


if __name__ == "__main__":
    _check_installed_start_values()
