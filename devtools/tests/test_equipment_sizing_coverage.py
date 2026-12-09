"""Sizing inventory covers Java-facing routes without turning discovery into design evidence."""

import csv

import pytest

import equipment_sizing_coverage as audit


@pytest.fixture(scope="module")
def rows():
    return {row["equipment_class"]: row for row in audit.inventory()}


def test_distinguishes_generically_constructible_models_and_physical_design(rows):
    recycle = rows[audit.PREFIX + "util.Recycle"]
    assert recycle["scope"] == "calculation"
    assert recycle["design_type"] == "MechanicalDesign"
    pump = rows[audit.PREFIX + "pump.Pump"]
    assert pump["coverage"] == "direct design dispatch"
    assert pump["design_type"] == "PumpMechanicalDesign"
    assert (
        rows[audit.PREFIX + "pump.ESPPump"]["coverage"] == "inherited design dispatch"
    )
    assert rows[audit.PREFIX + "compressor.CompressorTrain"]["scope"] == "assembly"


def test_factory_maps_special_constructor_aliases_and_name_collisions(rows):
    assert set(
        rows[audit.PREFIX + "distillation.DistillationColumn"]["factory_names"].split(
            "|"
        )
    ) == {"DistillationColumn", "Column"}
    assert "Pipeline" in rows[audit.PREFIX + "pipeline.AdiabaticPipe"][
        "factory_names"
    ].split("|")
    assert rows[audit.PREFIX + "ejector.Ejector"]["factory_names"] == ""
    assert "Hydrocyclone" in rows[audit.PREFIX + "separator.Hydrocyclone"][
        "factory_names"
    ].split("|")
    assert rows[audit.PREFIX + "watertreatment.Hydrocyclone"]["factory_names"] == ""
    for name in ["separator.Hydrocyclone", "watertreatment.Hydrocyclone"]:
        assert (
            rows[audit.PREFIX + name]["design_type"] == "HydrocycloneMechanicalDesign"
        )
    spellings = [
        name
        for row in rows.values()
        for name in row["factory_names"].split("|")
        if name
    ]
    assert len(spellings) == len(set(spellings))


def test_distinguishes_ratings_and_routes_that_require_specific_checks(rows):
    assert (
        rows[audit.PREFIX + "subsea.FloatingSubstructure"]["additional_route"]
        == "getSteelWeight"
    )
    for name in ["distillation.Condenser", "distillation.Reboiler"]:
        assert rows[audit.PREFIX + name]["scope"] == "column internal"
        assert "parent column EquipmentList" in rows[audit.PREFIX + name]["scope_note"]
    assert (
        "getTECMechanicalDesign"
        in rows[audit.PREFIX + "expander.TurboExpanderCompressor"]["additional_route"]
    )


def test_nonphysical_resource_excludes_hardware_and_matches_sources(rows):
    contents = audit.nonphysical_text(rows.values())
    assert contents == (audit.ROOT / audit.NONPHYSICAL).read_text()
    names = contents.splitlines()
    assert names == sorted(set(names))
    assert audit.PREFIX + "util.Recycle" in names
    assert audit.PREFIX + "stream.Stream" in names
    assert audit.scope_for("stream.UnreviewedDevice") == "physical candidate"
    for k in [
        "separator.Crystallizer",
        "compressor.CompressorTrain",
        "subsea.FloatingSubstructure",
    ]:
        assert audit.PREFIX + k not in names
    with (audit.ROOT / audit.OUTPUT).open(newline="") as source:
        assert list(csv.DictReader(source)) == list(rows.values())


def test_each_physical_candidate_has_an_identified_route(rows):
    missing = [
        name
        for name, row in rows.items()
        if row["scope"] == "physical candidate"
        and row["coverage"] == "no equipment-specific route identified"
    ]
    assert not missing, (
        "Review missing sizing routes or document an explicit equipment scope: "
        + ", ".join(missing)
    )
