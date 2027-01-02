"""Test all UniSimToNeqSim output modes with a synthetic model.

No COM / UniSim installation needed — constructs test data in-memory.
"""

import json
import math
import os
import sys
import tempfile
import types

sys.path.insert(
    0, os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
)

from unisim_reader import (
    UniSimComponent,
    UniSimFlowsheet,
    UniSimFluidPackage,
    UniSimModel,
    UniSimOperation,
    UniSimReader,
    UniSimStreamData,
    UniSimToNeqSim,
)


def _build_test_model():
    """Create a synthetic gas processing plant model."""
    return UniSimModel(
        file_path=r"C:\test\GasPlant.usc",
        file_name="GasPlant.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[
                    UniSimComponent("Methane", 0),
                    UniSimComponent("Ethane", 1),
                    UniSimComponent("Propane", 2),
                    UniSimComponent("n-Butane", 3),
                    UniSimComponent("CO2", 4),
                    UniSimComponent("Nitrogen", 5),
                ],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed Gas",
                    temperature_C=35.0,
                    pressure_bara=85.0,
                    mass_flow_kgh=50000.0,
                    composition={
                        "Methane": 0.80,
                        "Ethane": 0.08,
                        "Propane": 0.05,
                        "n-Butane": 0.02,
                        "CO2": 0.03,
                        "Nitrogen": 0.02,
                    },
                ),
                UniSimStreamData("Cooled Feed", temperature_C=15.0, pressure_bara=84.5),
                UniSimStreamData("Sep Gas", temperature_C=15.0, pressure_bara=84.0),
                UniSimStreamData("Sep Liquid", temperature_C=15.0, pressure_bara=84.0),
                UniSimStreamData("MP Gas", temperature_C=15.0, pressure_bara=30.0),
                UniSimStreamData("MP Oil", temperature_C=15.0, pressure_bara=30.0),
                UniSimStreamData("MP Water", temperature_C=15.0, pressure_bara=30.0),
                UniSimStreamData(
                    "Scrubber Gas", temperature_C=14.0, pressure_bara=83.0
                ),
                UniSimStreamData(
                    "Scrubber Liq", temperature_C=14.0, pressure_bara=83.0
                ),
                UniSimStreamData(
                    "Compressed Gas", temperature_C=95.0, pressure_bara=150.0
                ),
                UniSimStreamData("Export Gas", temperature_C=40.0, pressure_bara=149.0),
                UniSimStreamData(
                    "Dry Export Gas", temperature_C=40.0, pressure_bara=148.5
                ),
                UniSimStreamData(
                    "Export Condensate", temperature_C=40.0, pressure_bara=148.5
                ),
                UniSimStreamData(
                    "Recycled Condensate", temperature_C=40.0, pressure_bara=148.5
                ),
                UniSimStreamData("Mixed Feed", temperature_C=35.0, pressure_bara=85.0),
            ],
            operations=[
                UniSimOperation(
                    "Inlet Cooler",
                    "coolerop",
                    feeds=["Mixed Feed"],
                    products=["Cooled Feed"],
                    properties={"outlet_temperature_C": 15.0},
                ),
                UniSimOperation(
                    "HP Separator",
                    "flashtank",
                    feeds=["Cooled Feed"],
                    products=["Sep Gas", "Sep Liquid"],
                ),
                UniSimOperation(
                    "MP Separator",
                    "sep3op",
                    feeds=["Sep Liquid"],
                    products=["MP Gas", "MP Oil", "MP Water"],
                    properties={
                        "entrainment": [
                            {
                                "value": 0.084,
                                "specType": "volume",
                                "specifiedStream": "product",
                                "phaseFrom": "aqueous",
                                "phaseTo": "oil",
                            },
                            {
                                "value": 0.002,
                                "specType": "volume",
                                "specifiedStream": "product",
                                "phaseFrom": "oil",
                                "phaseTo": "aqueous",
                            },
                        ],
                    },
                ),
                UniSimOperation(
                    "Inlet Scrubber",
                    "flashtank",
                    feeds=["Sep Gas"],
                    products=["Scrubber Gas", "Scrubber Liq"],
                    properties={"detected_vertical": True},
                ),
                UniSimOperation(
                    "Export Compressor",
                    "compressor",
                    feeds=["Scrubber Gas"],
                    products=["Compressed Gas"],
                    properties={
                        "outlet_pressure_bara": 150.0,
                        "adiabatic_efficiency": 0.75,
                    },
                ),
                UniSimOperation(
                    "Aftercooler",
                    "coolerop",
                    feeds=["Compressed Gas"],
                    products=["Export Gas"],
                    properties={"outlet_temperature_C": 40.0},
                ),
                # Aftercooler produces condensate that recycles back
                UniSimOperation(
                    "Export Flash",
                    "flashtank",
                    feeds=["Export Gas"],
                    products=["Dry Export Gas", "Export Condensate"],
                ),
                UniSimOperation(
                    "Condensate Recycle",
                    "recycle",
                    feeds=["Export Condensate"],
                    products=["Recycled Condensate"],
                    properties={"tolerance": 1e-2},
                ),
                UniSimOperation(
                    "Feed Mixer",
                    "mixerop",
                    feeds=["Feed Gas", "Recycled Condensate"],
                    products=["Mixed Feed"],
                ),
                # Adjuster: adjust compressor outlet pressure to hit
                # a target temperature on the export gas stream
                UniSimOperation(
                    "Temp Adjuster",
                    "adjust",
                    feeds=[],
                    products=[],
                    properties={
                        "adjusted_object_name": "Export Compressor",
                        "adjusted_variable": "pressure",
                        "target_object_name": "Aftercooler",
                        "target_variable": "temperature",
                        "target_value": 313.15,
                        "tolerance": 0.5,
                    },
                ),
            ],
        ),
    )


def _component(
    name,
    index,
    tc,
    pc,
    omega,
    mw,
    tboil=None,
    vcrit=None,
    volume_shift=None,
    parachor=None,
):
    """Create a synthetic UniSim component with E300 properties."""
    return UniSimComponent(
        name=name,
        index=index,
        is_hypothetical=name.endswith("*"),
        tc_K=tc,
        pc_bara=pc,
        acentric_factor=omega,
        mw=mw,
        tboil_K=tboil,
        vcrit_m3_kgmol=vcrit,
        volume_shift=volume_shift,
        parachor=parachor,
    )


class _FakeQuantity:
    """Small stand-in for a UniSim COM quantity object."""

    def __init__(self, values_by_unit):
        self.values_by_unit = values_by_unit

    def GetValue(self, unit=None):
        """Return the configured value for the requested unit."""
        key = unit if unit in self.values_by_unit else None
        if key in self.values_by_unit:
            return self.values_by_unit[key]
        raise AttributeError(unit)


class _FakeComponentWithoutAcentricFactor:
    """Component whose UniSim COM surface lacks AcentricFactor."""

    name = "Methane"
    Name = "Methane"
    CriticalTemperature = _FakeQuantity({"K": 190.56})
    CriticalPressure = _FakeQuantity({"bar": 45.99})
    MolecularWeight = _FakeQuantity({None: 16.043})
    NormalBoilingPt = _FakeQuantity({"K": 111.66})
    CriticalVolume = _FakeQuantity({"m3/kgmole": 0.099})

    def __getattr__(self, attribute_name):
        """Raise the same style of missing-property error seen in COM."""
        if attribute_name == "AcentricFactor":
            raise AttributeError("Item.AcentricFactor")
        raise AttributeError(attribute_name)


class _FakeComponentWithAcentricity:
    """Component exposing the real UniSim COM name for the acentric factor."""

    name = "C29-C35*"
    Name = "C29-C35*"
    Acentricity = _FakeQuantity({None: 1.277})
    CriticalTemperature = _FakeQuantity({"K": 829.84})
    CriticalPressure = _FakeQuantity({"bar": 13.632})
    MolecularWeight = _FakeQuantity({None: 438.573})
    NormalBoilingPt = _FakeQuantity({"K": 733.32})
    CriticalVolume = _FakeQuantity({"m3/kgmole": 1.6})

    def __getattr__(self, attribute_name):
        """Raise the same style of missing-property error seen in COM."""
        raise AttributeError(attribute_name)


def _build_e300_test_model(tmpdir):
    """Create a model with an exported PR-LK E300 fluid package."""
    components = [
        _component("Methane", 0, 190.56, 45.99, 0.011, 16.043, 111.66, 0.099),
        _component("Ethane", 1, 305.32, 48.72, 0.099, 30.070, 184.55, 0.148),
        _component("n-Butane", 2, 425.12, 37.96, 0.200, 58.124, 272.65, 0.255),
        _component("CO2", 3, 304.13, 73.77, 0.225, 44.010, 194.67, 0.094),
        _component("Nitrogen", 4, 126.20, 33.95, 0.037, 28.014, 77.36, 0.090),
        _component(
            "OilPseudo*",
            5,
            640.0,
            20.0,
            0.720,
            180.0,
            520.0,
            0.700,
            volume_shift=0.045,
            parachor=240.0,
        ),
        _component(
            "C7+",
            6,
            700.0,
            18.0,
            0.850,
            230.0,
            570.0,
            0.850,
            volume_shift=0.055,
            parachor=290.0,
        ),
    ]
    bips = [[0.0 for _ in components] for _ in components]
    bips[1][0] = bips[0][1] = 0.011
    bips[3][0] = bips[0][3] = 0.095
    bips[5][0] = bips[0][5] = 0.020
    bips[6][0] = bips[0][6] = 0.025

    fluid_package = UniSimFluidPackage(
        name="PR-LK Basis",
        property_package="Peng-Robinson - LK",
        components=components,
        bips=bips,
        reference_composition=[0.70, 0.08, 0.04, 0.05, 0.03, 0.06, 0.04],
    )
    fluid_package.write_e300(os.path.join(tmpdir, "pr_lk_basis.e300"))

    return UniSimModel(
        file_path=r"C:\test\E300GasPlant.usc",
        file_name="E300GasPlant.usc",
        fluid_packages=[fluid_package],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed Gas",
                    temperature_C=42.0,
                    pressure_bara=92.0,
                    mass_flow_kgh=25000.0,
                    composition={
                        "Methane": 0.74,
                        "Ethane": 0.08,
                        "n-Butane": 0.04,
                        "CO2": 0.05,
                        "Nitrogen": 0.03,
                        "OilPseudo*": 0.06,
                        "C7+": 0.04,
                    },
                ),
                UniSimStreamData(
                    "Balanced Gas", temperature_C=42.0, pressure_bara=92.0
                ),
                UniSimStreamData("Virtual Gas", temperature_C=42.0, pressure_bara=92.0),
            ],
            operations=[
                UniSimOperation("Spreadsheet 1", "spreadsheetop", feeds=["Feed Gas"]),
                UniSimOperation(
                    "Balance 1",
                    "balanceop",
                    feeds=["Feed Gas"],
                    products=["Balanced Gas"],
                    properties={
                        "adjusted_object_name": "Feed Gas",
                        "adjusted_variable": "flowRate",
                        "target_object_name": "Feed Gas",
                        "target_variable": "pressure",
                        "target_value": 92.0,
                    },
                ),
                UniSimOperation(
                    "Virtual 1",
                    "virtualstreamop",
                    feeds=["Feed Gas"],
                    products=["Virtual Gas"],
                ),
                UniSimOperation("Logic 1", "logicalop"),
            ],
        ),
    )


def _build_multi_e300_test_model(tmpdir):
    """Create a model with two exported E300 fluid packages."""
    model = _build_e300_test_model(tmpdir)

    water_components = [
        _component("Water", 0, 647.10, 220.64, 0.344, 18.015, 373.15, 0.056),
        _component("Methane", 1, 190.56, 45.99, 0.011, 16.043, 111.66, 0.099),
    ]
    water_bips = [[0.0 for _ in water_components] for _ in water_components]
    water_bips[0][1] = water_bips[1][0] = 0.120

    water_package = UniSimFluidPackage(
        name="Water Service Basis",
        property_package="SRK",
        components=water_components,
        bips=water_bips,
        reference_composition=[0.95, 0.05],
    )
    water_package.write_e300(os.path.join(tmpdir, "water_service_basis.e300"))
    model.fluid_packages.append(water_package)
    return model


def test_to_python():
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    py_code = converter.to_python()
    n = len(py_code.splitlines())
    print(f"  to_python(): {n} lines")
    assert "ProcessSystem" in py_code
    assert "process.run()" in py_code
    assert "addComponent" in py_code
    assert "setMixingRule" in py_code
    # Check equipment appears
    assert "Inlet Cooler" in py_code or "inlet_cooler" in py_code
    assert "HP Separator" in py_code or "hp_separator" in py_code
    assert "MP Separator" in py_code or "mp_separator" in py_code
    # Check three-phase separator type used
    assert "ThreePhaseSeparator" in py_code
    # Check vertical separator maps to GasScrubber
    assert "GasScrubber" in py_code
    assert "Inlet Scrubber" in py_code or "inlet_scrubber" in py_code
    # Check entrainment is set
    assert "setEntrainment" in py_code
    print("  PASS")


def test_feed_composition_emitted():
    """Feed streams must carry their OWN composition, not a shared clone.

    Regression guard for the converter fix: without this, every feed is
    ``fluid.clone()`` (one default composition) so downstream separators all
    flash an identical fluid and report the same RVP/GOR regardless of feed.
    """
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    py_code = converter.to_python()
    # The runtime helper is emitted exactly once.
    assert "def _set_feed_composition(" in py_code
    assert py_code.count("def _set_feed_composition(") == 1
    # The external feed that has a composition gets a per-feed call.
    assert "_set_feed_composition(" in py_code
    # Feed Gas composition values are carried through onto the feed stream.
    assert '"Methane": 0.8' in py_code
    assert '"CO2": 0.03' in py_code
    print("  PASS")


def test_feed_composition_in_json():
    """to_json() must carry each feed's composition under its properties."""
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    js = converter.to_json()
    feeds = [
        u
        for u in js["process"]
        if u.get("type") == "Stream" and u.get("name") == "Feed Gas"
    ]
    assert feeds, "Feed Gas stream missing from JSON process"
    comp = feeds[0].get("properties", {}).get("composition")
    assert comp is not None, "Feed Gas has no composition in JSON"
    assert abs(comp.get("Methane", 0.0) - 0.80) < 1e-9
    assert abs(comp.get("CO2", 0.0) - 0.03) < 1e-9
    print("  PASS")


def test_to_notebook():
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    nb = converter.to_notebook()
    assert nb["nbformat"] == 4
    code_cells = [c for c in nb["cells"] if c["cell_type"] == "code"]
    md_cells = [c for c in nb["cells"] if c["cell_type"] == "markdown"]
    total = len(nb["cells"])
    print(
        f"  to_notebook(): {total} cells ({len(code_cells)} code, {len(md_cells)} markdown)"
    )
    assert len(code_cells) >= 4  # imports, fluid, feeds, run
    assert len(md_cells) >= 3  # title, fluid, process
    # Check markdown has equipment descriptions
    all_md = " ".join(
        " ".join(c["source"]) if isinstance(c["source"], list) else c["source"]
        for c in md_cells
    )
    assert "HP Separator" in all_md
    assert "Compressor" in all_md or "Export Compressor" in all_md
    print("  PASS")


def test_save_notebook():
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    fd, tmp = tempfile.mkstemp(suffix=".ipynb")
    os.close(fd)
    try:
        converter.save_notebook(tmp)
        with open(tmp) as f:
            loaded = json.load(f)
        assert loaded["nbformat"] == 4
        assert len(loaded["cells"]) > 0
        print(f"  save_notebook(): wrote {os.path.getsize(tmp)} bytes")
        print("  PASS")
    finally:
        os.unlink(tmp)


def test_to_eot_simulator():
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    eot_code = converter.to_eot_simulator(class_name="GasPlantSim")
    n = len(eot_code.splitlines())
    print(f"  to_eot_simulator(): {n} lines")
    assert "class GasPlantSim(BaseSimulator)" in eot_code
    assert "def build_process(self)" in eot_code
    assert "get_stream" in eot_code
    # Should use eot factories for known types
    assert "get_cooler" in eot_code
    assert "get_compressor" in eot_code
    assert "get_separator" in eot_code
    print("  PASS")


def test_save_eot_simulator():
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    fd, tmp = tempfile.mkstemp(suffix=".py")
    os.close(fd)
    try:
        converter.save_eot_simulator(tmp, class_name="GasPlantSim")
        with open(tmp) as f:
            content = f.read()
        assert "class GasPlantSim" in content
        print(f"  save_eot_simulator(): wrote {os.path.getsize(tmp)} bytes")
        print("  PASS")
    finally:
        os.unlink(tmp)


def test_to_eot_notebook():
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    nb = converter.to_eot_notebook(class_name="GasPlantSim")
    assert nb["nbformat"] == 4
    total = len(nb["cells"])
    code_cells = [c for c in nb["cells"] if c["cell_type"] == "code"]
    md_cells = [c for c in nb["cells"] if c["cell_type"] == "markdown"]
    print(
        f"  to_eot_notebook(): {total} cells ({len(code_cells)} code, {len(md_cells)} markdown)"
    )
    assert total > 3
    # Should contain the simulator class definition
    all_code = " ".join(
        " ".join(c["source"]) if isinstance(c["source"], list) else c["source"]
        for c in code_cells
    )
    assert "GasPlantSim" in all_code
    print("  PASS")


def test_code_consistency():
    """Verify Python and Notebook produce identical process logic."""
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    py_code = converter.to_python()
    nb = converter.to_notebook()

    # Extract all code from notebook
    nb_code_parts = []
    for c in nb["cells"]:
        if c["cell_type"] != "code":
            continue
        src = c["source"]
        if isinstance(src, list):
            nb_code_parts.extend(src)
        else:
            nb_code_parts.append(src)
    nb_code = "\n".join(nb_code_parts)

    # Key functional fragments must appear in both
    fragments = [
        'addComponent("methane"',
        "setMixingRule",
        "process.run()",
        "process.add(",
        "setFlowRate",
        "setTemperature",
    ]
    all_ok = True
    for frag in fragments:
        py_has = frag in py_code
        nb_has = frag in nb_code
        status = "OK" if py_has == nb_has else "MISMATCH"
        print(f"  {frag:45s}  py={py_has!s:5s}  nb={nb_has!s:5s}  [{status}]")
        if py_has != nb_has:
            all_ok = False
    assert all_ok, "Python/Notebook code mismatch"
    print("  PASS")


def test_to_json():
    """Verify JSON output has correct types, ports, and entrainment."""
    model = _build_test_model()
    converter = UniSimToNeqSim(model)
    result = converter.to_json()
    process = result["process"]
    print(f"  to_json(): {len(process)} process entries")

    # Check fluid section
    assert "fluid" in result
    assert result["fluid"]["model"] in ("SRK", "PR")
    assert "methane" in result["fluid"]["components"]

    # Collect types from process array
    types_by_name = {e["name"]: e["type"] for e in process if "name" in e}

    # Vertical separator should be GasScrubber
    assert (
        types_by_name.get("Inlet Scrubber") == "GasScrubber"
    ), f"Expected GasScrubber, got {types_by_name.get('Inlet Scrubber')}"

    # 3-phase separator should be ThreePhaseSeparator
    assert types_by_name.get("MP Separator") == "ThreePhaseSeparator"

    # HP Separator should be plain Separator
    assert types_by_name.get("HP Separator") == "Separator"

    # Check entrainment property on MP Separator
    mp_entry = next(e for e in process if e.get("name") == "MP Separator")
    assert "properties" in mp_entry
    assert "entrainment" in mp_entry["properties"]
    ent = mp_entry["properties"]["entrainment"]
    assert len(ent) == 2
    assert ent[0]["phaseFrom"] == "aqueous"
    assert ent[0]["phaseTo"] == "oil"

    # Check inlet references use dot-notation for separator ports
    comp_entry = next(e for e in process if e.get("name") == "Export Compressor")
    assert "inlet" in comp_entry
    # Should reference Inlet Scrubber's gas port
    assert "Inlet Scrubber.gasOut" in comp_entry["inlet"]

    # --- Recycle loop assertions ---

    # Recycle entry should exist with correct type and tolerance
    assert (
        types_by_name.get("Condensate Recycle") == "Recycle"
    ), f"Expected Recycle, got {types_by_name.get('Condensate Recycle')}"
    rcy_entry = next(e for e in process if e.get("name") == "Condensate Recycle")
    assert "inlet" in rcy_entry
    # Recycle inlet should reference Export Flash liquid port
    assert (
        "Export Flash.liquidOut" in rcy_entry["inlet"]
    ), f"Expected Export Flash.liquidOut, got {rcy_entry['inlet']}"
    # Recycle should have tolerance property
    assert "properties" in rcy_entry
    assert rcy_entry["properties"].get("tolerance") == 1e-2

    # Feed Mixer should exist and reference both Feed Gas and Recycle outlet
    mixer_entry = next(e for e in process if e.get("name") == "Feed Mixer")
    assert mixer_entry["type"] == "Mixer"
    assert "inlets" in mixer_entry
    # One inlet should be the external feed, other should be the recycle outlet
    inlet_refs = mixer_entry["inlets"]
    assert len(inlet_refs) == 2
    has_recycle_ref = any("Condensate Recycle" in ref for ref in inlet_refs)
    assert (
        has_recycle_ref
    ), f"Mixer should reference Condensate Recycle outlet, got: {inlet_refs}"

    # Export Flash should be a Separator (2-phase flashtank)
    assert types_by_name.get("Export Flash") == "Separator"

    # --- Adjuster assertions ---

    # Adjuster entry should exist with correct type
    assert (
        types_by_name.get("Temp Adjuster") == "Adjuster"
    ), f"Expected Adjuster, got {types_by_name.get('Temp Adjuster')}"
    adj_entry = next(e for e in process if e.get("name") == "Temp Adjuster")
    assert "properties" in adj_entry
    adj_props = adj_entry["properties"]
    # Check adjusted variable references
    assert adj_props.get("adjustedEquipment") == "Export Compressor"
    assert adj_props.get("adjustedVariable") == "pressure"
    # Check target variable references
    assert adj_props.get("targetEquipment") == "Aftercooler"
    assert adj_props.get("targetVariable") == "temperature"
    assert adj_props.get("targetValue") == 313.15
    # Check tolerance
    assert adj_props.get("tolerance") == 0.5

    print("  PASS")


def test_build_and_run_accepts_missing_connections(monkeypatch):
    """A converted model with skipped sources still runs its connected part."""
    definitions = []

    class FakeProcessSystem:
        """Record the definition that is sent to NeqSim."""

        @staticmethod
        def fromJsonAndRun(json_text, *_):
            """Store one process definition."""
            definitions.append(json.loads(json_text))
            return "result"

    processmodel = types.SimpleNamespace(ProcessSystem=FakeProcessSystem)
    jneqsim = types.SimpleNamespace(
        process=types.SimpleNamespace(processmodel=processmodel)
    )
    monkeypatch.setitem(sys.modules, "neqsim", types.SimpleNamespace(jneqsim=jneqsim))

    converter = UniSimToNeqSim(_build_test_model())

    assert converter.build_and_run(verbose=False) == "result"
    assert definitions[0]["allowUnresolvedInlets"] is True
    assert "allowUnresolvedInlets" not in converter.to_json()


def test_operation_handler_registry_documents_mapping_strategy():
    """Verify UniSim operation mapping policy is explicit and typed."""
    balance_handler = UniSimReader.get_operation_handler("balanceop")
    assert balance_handler is not None
    assert balance_handler.neqsim_type == "UnisimCalculator"
    assert balance_handler.strategy == "adapter"
    assert balance_handler.stream_role == "material"
    assert UniSimReader.is_material_stream_operation("balanceop")

    virtual_handler = UniSimReader.get_operation_handler("virtualstreamop")
    assert virtual_handler is not None
    assert virtual_handler.neqsim_type == "UnisimCalculator"
    assert virtual_handler.strategy == "adapter"
    assert UniSimReader.is_material_stream_operation("virtualstreamop")

    spreadsheet_handler = UniSimReader.get_operation_handler("spreadsheetop")
    assert spreadsheet_handler is not None
    assert spreadsheet_handler.neqsim_type == "SpreadsheetBlock"
    assert spreadsheet_handler.strategy == "reference"
    assert spreadsheet_handler.stream_role == "reference"
    assert not UniSimReader.is_material_stream_operation("spreadsheetop")

    logic_handler = UniSimReader.get_operation_handler("logicalop")
    assert logic_handler is not None
    assert logic_handler.strategy == "control"
    assert logic_handler.stream_role == "none"
    assert not UniSimReader.is_material_stream_operation("logicalop")

    assert UniSimReader.get_operation_handler("unknownop") is None
    assert UniSimReader.is_material_stream_operation("unknownop")

    print("  PASS")


def test_missing_acentric_factor_uses_edmister_fallback():
    """Verify missing UniSim AcentricFactor does not block E300 export."""
    reader = UniSimReader()
    extracted_component = UniSimComponent("Methane", 0)
    reader._populate_component_properties(
        _FakeComponentWithoutAcentricFactor(), extracted_component
    )

    expected_omega = (3.0 / 7.0) * math.log10(extracted_component.pc_bara / 1.01325) / (
        extracted_component.tc_K / extracted_component.tboil_K - 1.0
    ) - 1.0
    assert extracted_component.tc_K == 190.56
    assert extracted_component.pc_bara == 45.99
    assert extracted_component.mw == 16.043
    assert extracted_component.acentric_factor is not None
    assert abs(extracted_component.acentric_factor - expected_omega) < 1e-12

    with tempfile.TemporaryDirectory() as tmpdir:
        fluid_package = UniSimFluidPackage(
            name="COM Missing Acentric",
            property_package="Peng-Robinson",
            components=[extracted_component],
        )
        e300_path = fluid_package.write_e300(
            os.path.join(tmpdir, "missing_acentric.e300")
        )
        with open(e300_path, encoding="utf-8") as e300_file:
            e300_text = e300_file.read()

    assert "ACF" in e300_text
    assert f"{expected_omega:.6f}" in e300_text
    print("  PASS")


def test_acentricity_attribute_is_preferred_over_edmister_estimate():
    """UniSim exposes the acentric factor as 'Acentricity'; use it verbatim.

    Reading the Edmister estimate instead silently changes the EOS alpha
    function and shifts every bubble point / TVP of the converted fluid.
    """
    reader = UniSimReader()
    extracted_component = UniSimComponent("C29-C35*", 0)
    reader._populate_component_properties(
        _FakeComponentWithAcentricity(), extracted_component
    )

    assert extracted_component.acentric_factor == 1.277
    print("  PASS")


def test_package_vector_does_not_overwrite_component_acentricity():
    """A property-package acentricity vector must not clobber the COM value."""

    class _FakePropertyPackage:
        Acentricity = _FakeQuantity({None: None})
        Acentricities = (0.11, 0.22)

        def __getattr__(self, attribute_name):
            raise AttributeError(attribute_name)

    class _FakeFluidPackage:
        PropertyPackage = _FakePropertyPackage()

    reader = UniSimReader()
    pkg = UniSimFluidPackage(
        name="Common PVT",
        property_package="SRK",
        components=[
            UniSimComponent("C29-C35*", 0, acentric_factor=1.277),
            UniSimComponent("C36-C43*", 1),
        ],
    )
    reader._populate_property_package_vectors(_FakeFluidPackage(), pkg)

    assert pkg.components[0].acentric_factor == 1.277
    assert pkg.components[1].acentric_factor == 0.22
    print("  PASS")


def test_e300_fluid_package_export_and_usage():
    """Verify UniSim fluid packages export to E300 and are consumed as E300."""
    with tempfile.TemporaryDirectory() as tmpdir:
        model = _build_e300_test_model(tmpdir)
        fluid_package = model.fluid_packages[0]
        with open(fluid_package.e300_file_path, encoding="utf-8") as e300_file:
            e300_text = e300_file.read()

        assert "PRLKCORR" in e300_text
        assert "PRCORR" not in e300_text
        assert "C1" in e300_text
        assert "C2" in e300_text
        assert "C4" in e300_text
        assert "N2" in e300_text
        assert "OilPseudo*" in e300_text
        assert "C7plus" in e300_text
        assert "BIC" in e300_text
        assert "0.0950" in e300_text
        assert "PARACHOR" in e300_text
        assert "SSHIFT" in e300_text

        converter = UniSimToNeqSim(model)
        result = converter.to_json()
        fluid = result["fluid"]
        assert fluid["model"] == "PR_LK"
        assert fluid["e300FilePath"] == fluid_package.e300_file_path
        assert fluid["componentCount"] == len(fluid_package.components)
        assert fluid["componentNames"][:5] == ["C1", "C2", "C4", "CO2", "N2"]
        assert fluid["componentNames"][-1] == "C7plus"
        assert len(result["fluidPackages"]) == 1
        assert (
            result["fluidPackages"][0]["e300FilePath"] == fluid_package.e300_file_path
        )
        assert (
            result["fluids"][result["fluidPackages"][0]["fluidRef"]]["e300FilePath"]
            == fluid_package.e300_file_path
        )

        mapping_by_type = {
            item["unisimType"]: item for item in result["_unisim_operation_mapping"]
        }
        assert mapping_by_type["balanceop"]["strategy"] == "adapter"
        assert mapping_by_type["balanceop"]["neqsimType"] == "UnisimCalculator"
        assert mapping_by_type["virtualstreamop"]["strategy"] == "adapter"
        assert mapping_by_type["virtualstreamop"]["streamRole"] == "material"
        assert mapping_by_type["spreadsheetop"]["strategy"] == "reference"
        assert mapping_by_type["logicalop"]["streamRole"] == "none"

        py_code = converter.to_python()
        assert "EclipseFluidReadWrite.read" in py_code
        assert "UnisimCalculator" in py_code
        assert "addComponent" not in py_code.split("# Process definition")[0]

        process = result["process"]
        types_by_name = {entry["name"]: entry["type"] for entry in process}
        assert types_by_name.get("Spreadsheet 1") == "SpreadsheetBlock"
        assert types_by_name.get("Balance 1") == "UnisimCalculator"
        assert types_by_name.get("Virtual 1") == "UnisimCalculator"
        assert "Logic 1" not in types_by_name
        spreadsheet_entry = next(e for e in process if e["name"] == "Spreadsheet 1")
        assert "inlet" not in spreadsheet_entry
        balance_entry = next(e for e in process if e["name"] == "Balance 1")
        assert balance_entry["inlet"] == "Feed Gas"
        assert balance_entry["properties"]["sourceOperationType"] == "balanceop"
        virtual_entry = next(e for e in process if e["name"] == "Virtual 1")
        assert virtual_entry["inlet"] == "Feed Gas"
        assert virtual_entry["properties"]["sourceOperationType"] == "virtualstreamop"

    print("  PASS")


def test_all_fluid_packages_are_exposed_as_e300():
    """Verify every UniSim fluid package becomes a named E300 fluid."""
    with tempfile.TemporaryDirectory() as tmpdir:
        model = _build_multi_e300_test_model(tmpdir)
        converter = UniSimToNeqSim(model)
        result = converter.to_json()

        assert len(model.fluid_packages) == 2
        assert len(result["fluidPackages"]) == 2
        assert len(result["fluids"]) == 2
        assert result["fluid"]["e300FilePath"] == model.fluid_packages[0].e300_file_path

        e300_paths = [fp.e300_file_path for fp in model.fluid_packages]
        assert len(set(e300_paths)) == len(model.fluid_packages)
        for e300_path in e300_paths:
            assert e300_path is not None
            assert os.path.exists(e300_path)

        for package_entry in result["fluidPackages"]:
            fluid_ref = package_entry["fluidRef"]
            assert fluid_ref in result["fluids"]
            assert (
                package_entry["e300FilePath"]
                == result["fluids"][fluid_ref]["e300FilePath"]
            )
            assert os.path.exists(package_entry["e300FilePath"])

        py_code = converter.to_python()
        assert py_code.count("EclipseFluidReadWrite.read") >= 2
    print("  PASS")


def test_compressor_discharge_temperature_when_efficiency_missing():
    """Compressor without a UniSim efficiency reproduces the source discharge
    temperature (NeqSim back-solves the efficiency) instead of guessing 0.75."""
    model = UniSimModel(
        file_path=r"C:\test\Comp.usc",
        file_name="Comp.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[
                    UniSimComponent("Methane", 0),
                    UniSimComponent("Ethane", 1),
                ],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed",
                    temperature_C=30.0,
                    pressure_bara=60.0,
                    mass_flow_kgh=50000.0,
                    composition={"Methane": 0.9, "Ethane": 0.1},
                ),
                UniSimStreamData("Disch", temperature_C=138.8, pressure_bara=198.0),
            ],
            operations=[
                UniSimOperation(
                    "K-100",
                    "compressor",
                    feeds=["Feed"],
                    products=["Disch"],
                    properties={"outlet_pressure_bara": 198.0},  # no efficiency
                ),
            ],
        ),
    )
    py_code = UniSimToNeqSim(model).to_python()
    # Drives the source discharge temperature instead of guessing 0.75
    assert 'setOutletTemperature(138.8, "C")' in py_code, py_code
    assert "setIsentropicEfficiency(0.75)" not in py_code

    # JSON path likewise carries the outlet temperature (in Kelvin)
    result = UniSimToNeqSim(model).to_json()
    k100 = next(e for e in result["process"] if e.get("name") == "K-100")
    assert "outletTemperature" in k100["properties"]
    assert abs(k100["properties"]["outletTemperature"] - (138.8 + 273.15)) < 1e-6
    print("  PASS")


def test_two_stream_heat_exchanger_pins_hot_outlet_temperature():
    """A two-stream heat exchanger (heatexop) with known UniSim outlet
    temperatures is emitted with the hot-side outlet pinned via the
    "outTemperature" specification (setOutTemperature), so NeqSim reproduces the
    process outlet exactly and energy-balances the cold side. This matches
    UniSim far better than a UA value when a recycle side circulates a different
    rate than the source model (previously no heat was transferred at all)."""
    model = UniSimModel(
        file_path=r"C:\test\HX.usc",
        file_name="HX.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[
                    UniSimComponent("Methane", 0),
                    UniSimComponent("Ethane", 1),
                ],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Hot In",
                    temperature_C=65.5,
                    pressure_bara=5.5,
                    mass_flow_kgh=693609.0,
                    composition={"Methane": 0.5, "Ethane": 0.5},
                ),
                UniSimStreamData(
                    "Cold In",
                    temperature_C=25.0,
                    pressure_bara=13.0,
                    mass_flow_kgh=732397.0,
                    composition={"Methane": 0.5, "Ethane": 0.5},
                ),
                UniSimStreamData("Hot Out", temperature_C=33.0, pressure_bara=5.5),
                UniSimStreamData("Cold Out", temperature_C=55.0, pressure_bara=11.3),
            ],
            operations=[
                UniSimOperation(
                    "HX-1",
                    "heatexop",
                    feeds=["Hot In", "Cold In"],
                    products=["Hot Out", "Cold Out"],
                    properties={"duty_kW": 12751.0},
                ),
            ],
        ),
    )
    py_code = UniSimToNeqSim(model).to_python()
    assert "HeatExchanger" in py_code
    # Hot side is feed 0 (65.5 C > 25 C) -> pin side 0 to its outlet temp 33 C
    assert ".setOutStreamSpecificationNumber(0)" in py_code, py_code
    assert '.setOutTemperature(33.0, "C")' in py_code, py_code
    print("  PASS")


def test_cooler_outlet_pressure_letdown_is_transferred():
    """A UniSim cooler/heater outlet-pressure letdown is transferred to the
    NeqSim Cooler/Heater (so a downstream separator flashes at the right
    pressure). Applied for any real drop; recycle stability is provided by the
    transferred pipe geometry (PipeBeggsAndBrills), not by suppressing the drop."""

    def _model(downstream_op):
        return UniSimModel(
            file_path=r"C:\test\P.usc",
            file_name="P.usc",
            fluid_packages=[
                UniSimFluidPackage(
                    name="Basis-1",
                    property_package="Peng-Robinson",
                    components=[
                        UniSimComponent("Methane", 0),
                        UniSimComponent("Ethane", 1),
                    ],
                )
            ],
            flowsheet=UniSimFlowsheet(
                name="Main",
                material_streams=[
                    UniSimStreamData(
                        "Feed",
                        temperature_C=40.0,
                        pressure_bara=60.0,
                        mass_flow_kgh=50000.0,
                        composition={"Methane": 0.9, "Ethane": 0.1},
                    ),
                    UniSimStreamData("Cooled", temperature_C=20.0, pressure_bara=9.0),
                    UniSimStreamData("Down Out", temperature_C=20.0, pressure_bara=5.0),
                ],
                operations=[
                    UniSimOperation(
                        "E-1",
                        "coolerop",
                        feeds=["Feed"],
                        products=["Cooled"],
                        properties={
                            "outlet_temperature_C": 20.0,
                            "outlet_pressure_bara": 9.0,
                        },
                    ),
                    downstream_op,
                ],
            ),
        )

    # Cooled -> valve: drop transferred
    valve = UniSimOperation(
        "V-1",
        "valveop",
        feeds=["Cooled"],
        products=["Down Out"],
        properties={"outlet_pressure_bara": 5.0},
    )
    py_valve = UniSimToNeqSim(_model(valve)).to_python()
    assert 'setOutletPressure(9.0, "bara")' in py_valve, py_valve

    # Cooled -> separator: drop ALSO transferred (so it flashes at the right P)
    sep = UniSimOperation(
        "S-1", "flashtank", feeds=["Cooled"], products=["Down Out", "Sep Liq"]
    )
    py_sep = UniSimToNeqSim(_model(sep)).to_python()
    assert 'setOutletPressure(9.0, "bara")' in py_sep, py_sep
    print("  PASS")


def test_pipe_segment_geometry_uses_beggs_and_brills():
    """A UniSim pipe with extracted length + diameter is emitted as a
    PipeBeggsAndBrills with length, diameter, elevation and roughness set."""
    model = UniSimModel(
        file_path=r"C:\test\Pipe.usc",
        file_name="Pipe.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[
                    UniSimComponent("Methane", 0),
                    UniSimComponent("Ethane", 1),
                ],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Pin",
                    temperature_C=6.0,
                    pressure_bara=9.0,
                    mass_flow_kgh=60000.0,
                    composition={"Methane": 0.95, "Ethane": 0.05},
                ),
                UniSimStreamData("Pout", temperature_C=6.0, pressure_bara=8.0),
            ],
            operations=[
                UniSimOperation(
                    "Riser",
                    "pipeseg",
                    feeds=["Pin"],
                    products=["Pout"],
                    properties={
                        "length_m": 1200.0,
                        "diameter_m": 0.3175,
                        "elevation_m": 400.0,
                        "roughness_m": 4.572e-05,
                    },
                ),
            ],
        ),
    )
    py_code = UniSimToNeqSim(model).to_python()
    assert 'PipeBeggsAndBrills("Riser"' in py_code, py_code
    assert ".setLength(1200.0)" in py_code
    assert ".setElevation(400.0)" in py_code
    assert ".setPipeWallRoughness(" in py_code
    print("  PASS")


def test_distillation_column_config_emitted():
    """A UniSim distillation column is emitted as a NeqSim DistillationColumn
    with its tray count, condenser/reboiler flags, feed tray and operating specs
    (reflux ratio, top/bottom pressure) carried into the JSON builder props, so
    the NeqSim column converges to the same configuration as the source."""
    model = UniSimModel(
        file_path=r"C:\test\Col.usc",
        file_name="Col.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[
                    UniSimComponent("Propane", 0),
                    UniSimComponent("n-Butane", 1),
                    UniSimComponent("n-Pentane", 2),
                ],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Col Feed",
                    temperature_C=60.0,
                    pressure_bara=10.0,
                    mass_flow_kgh=1000.0,
                    composition={"Propane": 0.4, "n-Butane": 0.35, "n-Pentane": 0.25},
                ),
                UniSimStreamData("Ovhd", temperature_C=45.0, pressure_bara=10.0),
                UniSimStreamData("Btms", temperature_C=90.0, pressure_bara=10.5),
            ],
            operations=[
                UniSimOperation(
                    "deC3",
                    "columnop",
                    feeds=["Col Feed"],
                    products=["Ovhd", "Btms"],
                    properties={
                        "numberOfTrays": 8,
                        "feedTray": 4,
                        "refluxRatio": 1.8,
                        "hasReboiler": True,
                        "hasCondenser": True,
                        "topPressure": 10.0,
                        "bottomPressure": 10.5,
                    },
                ),
            ],
        ),
    )
    result = UniSimToNeqSim(model).to_json()
    col = next(e for e in result["process"] if e.get("name") == "deC3")
    assert col["type"] == "DistillationColumn", col
    p = col["properties"]
    assert p["numberOfTrays"] == 8, p
    assert p["feedTray"] == 4, p
    assert p["hasReboiler"] is True and p["hasCondenser"] is True, p
    assert abs(p["refluxRatio"] - 1.8) < 1e-9, p
    assert abs(p["topPressure"] - 10.0) < 1e-9, p
    assert abs(p["bottomPressure"] - 10.5) < 1e-9, p
    # The Python path also builds a configured DistillationColumn.
    py_code = UniSimToNeqSim(model).to_python()
    assert 'DistillationColumn("deC3"' in py_code, py_code
    print("  PASS")


def test_setpoint_wires_source_to_target():
    """A UniSim SET is emitted as a NeqSim SetPoint that copies a variable from a
    source unit onto a target unit (target = multiplier*source + offset), so the
    link stays live when an upstream input is changed."""
    model = UniSimModel(
        file_path=r"C:\test\Set.usc",
        file_name="Set.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[UniSimComponent("Methane", 0)],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "A",
                    temperature_C=40.0,
                    pressure_bara=50.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 1.0},
                ),
                UniSimStreamData(
                    "B",
                    temperature_C=40.0,
                    pressure_bara=50.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 1.0},
                ),
            ],
            operations=[
                UniSimOperation(
                    "SET-1",
                    "setop",
                    properties={
                        "source_object_name": "A",
                        "source_variable": "Temperature",
                        "target_object_name": "B",
                        "target_variable": "Temperature",
                        "multiplier": 1.0,
                        "offset": 5.0,
                    },
                ),
            ],
        ),
    )
    result = UniSimToNeqSim(model).to_json()
    sp = next(e for e in result["process"] if e.get("name") == "SET-1")
    assert sp["type"] == "SetPoint", sp
    p = sp["properties"]
    assert p["sourceEquipment"] == "A", p
    assert p["sourceVariable"] == "temperature", p
    assert p["targetEquipment"] == "B", p
    assert p["targetVariable"] == "temperature", p
    assert abs(p["multiplier"] - 1.0) < 1e-9, p
    assert abs(p["offset"] - 5.0) < 1e-9, p
    print("  PASS")


def test_adjuster_wires_adjusted_and_target():
    """A UniSim ADJUST is emitted as a NeqSim Adjuster that varies an adjusted
    variable on one unit until a target variable on another unit meets a value,
    so it re-solves when an input changes (not baked in)."""
    model = UniSimModel(
        file_path=r"C:\test\Adj.usc",
        file_name="Adj.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[UniSimComponent("Methane", 0)],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed",
                    temperature_C=40.0,
                    pressure_bara=50.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 1.0},
                ),
            ],
            operations=[
                UniSimOperation(
                    "ADJ-1",
                    "adjust",
                    properties={
                        "adjusted_object_name": "Feed",
                        "adjusted_variable": "pressure",
                        "target_object_name": "Feed",
                        "target_variable": "temperature",
                        "target_value": 300.0,
                        "tolerance": 0.1,
                        "step_size": 2.0,
                    },
                ),
            ],
        ),
    )
    result = UniSimToNeqSim(model).to_json()
    adj = next(e for e in result["process"] if e.get("name") == "ADJ-1")
    assert adj["type"] == "Adjuster", adj
    p = adj["properties"]
    assert p["adjustedEquipment"] == "Feed", p
    assert p["adjustedVariable"] == "pressure", p
    assert p["targetEquipment"] == "Feed", p
    assert p["targetVariable"] == "temperature", p
    assert abs(p["targetValue"] - 300.0) < 1e-9, p
    assert abs(p["tolerance"] - 0.1) < 1e-9, p
    assert abs(p["stepSize"] - 2.0) < 1e-9, p
    print("  PASS")


def test_main_flowsheet_producer_wins_for_duplicate_stream_tag():
    """A template must not capture a main-flowsheet stream tag.

    UniSim templates reuse plain numeric stream names, so both the main
    flowsheet and a template can produce a stream called "13".  With a
    flowsheet-blind producer map the template's block won, and the main
    flowsheet consumer was wired to it.  On Gullfaks C this connected the main
    mixer MIX-111 to the Tordis MIX-100, feeding it a 1.5e6 kg/hr stream instead
    of a 16 000 kg/hr one and making the recompression recycle diverge.
    """
    model = UniSimModel(
        file_path=r"C:\test\Dup2.usc",
        file_name="Dup2.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[UniSimComponent("Methane", 0)],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Main feed",
                    temperature_C=30.0,
                    pressure_bara=60.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 1.0},
                ),
                UniSimStreamData(
                    "13", temperature_C=30.0, pressure_bara=60.0, mass_flow_kgh=1000.0
                ),
                UniSimStreamData("Main out", temperature_C=30.0, pressure_bara=60.0),
                UniSimStreamData(
                    "Sub feed",
                    temperature_C=30.0,
                    pressure_bara=60.0,
                    mass_flow_kgh=9.0e6,
                    composition={"Methane": 1.0},
                ),
                UniSimStreamData("Sub out", temperature_C=30.0, pressure_bara=60.0),
            ],
            operations=[
                # main-flowsheet producer of "13"
                UniSimOperation(
                    "MAIN-PROD", "mixerop", feeds=["Main feed"], products=["13"]
                ),
                # main-flowsheet consumer of "13"
                UniSimOperation(
                    "MAIN-CONS", "mixerop", feeds=["13"], products=["Main out"]
                ),
                UniSimOperation(
                    "TPL1", "templateop", feeds=["Sub feed"], products=["Sub out"]
                ),
            ],
            sub_flowsheets=[
                UniSimFlowsheet(
                    name="TPL1",
                    material_streams=[],
                    # template ALSO produces a stream called "13"
                    operations=[
                        UniSimOperation(
                            "TPL-PROD",
                            "mixerop",
                            feeds=["Sub feed"],
                            products=["13", "Sub out"],
                        )
                    ],
                )
            ],
        ),
    )

    code = UniSimToNeqSim(model).to_python()
    cons_line = next(ln for ln in code.splitlines() if "MAIN_CONS.addStream(" in ln)
    assert "MAIN_PROD" in cons_line, cons_line
    assert "TPL_PROD" not in cons_line, cons_line
    print("  PASS")


def test_component_splitter_always_gets_sized_split_factors():
    """A ComponentSplitter must never run with the default length-1 factor array.

    NeqSim indexes one split factor per component, so an unset ComponentSplitter
    throws "Index 1 out of bounds for length 1" inside run().  ProcessSystem.run()
    aborts the pass at the first throwing unit, so every downstream unit keeps its
    seeded inlet clone.  Regression for Gullfaks C, where the glycol contactors
    24-VB01 / 24-VB02 / GFB_dehyd silently stopped the whole main train.
    """
    model = UniSimModel(
        file_path=r"C:\test\Frac.usc",
        file_name="Frac.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[UniSimComponent("Methane", 0), UniSimComponent("H2O", 1)],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Wet gas",
                    temperature_C=30.0,
                    pressure_bara=60.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 0.99, "H2O": 0.01},
                ),
                UniSimStreamData("Dry gas", temperature_C=30.0, pressure_bara=60.0),
                UniSimStreamData("Water out", temperature_C=30.0, pressure_bara=60.0),
            ],
            operations=[
                # No split_factors extracted -> must still be sized, not left
                # at the default length-1 array.
                UniSimOperation(
                    "24-VB02",
                    "fractop",
                    feeds=["Wet gas"],
                    products=["Dry gas", "Water out"],
                    properties={},
                ),
            ],
        ),
    )

    code = UniSimToNeqSim(model).to_python()
    assert 'ComponentSplitter("24-VB02"' in code, code
    assert "setSplitFactors" in code, code
    print("  PASS")


def test_unwirable_adjuster_is_skipped():
    """An ADJUST whose target UniSim COM hides must not be emitted.

    UniSim COM exposes an ADJUST's adjusted object but usually not its target
    object, so the converted Adjuster gets neither an adjusted nor a target
    variable.  Such a unit can never converge, keeps the ProcessSystem reporting
    NOT SOLVED and burns the outer iteration budget.  Its effect is already in
    the converged feed values the snapshot carries.  Gullfaks C has 42 of them.
    """

    def _model(with_target):
        props = {
            "adjusted_object_name": "Feed",
            "adjusted_variable": "massflow",
            "target_variable": "temperature",
            "target_value": 300.0,
            "tolerance": 0.01,
            "step_size": 1.0,
        }
        if with_target:
            props["target_object_name"] = "Product"
        return UniSimModel(
            file_path=r"C:\test\Adj.usc",
            file_name="Adj.usc",
            fluid_packages=[
                UniSimFluidPackage(
                    name="Basis-1",
                    property_package="Peng-Robinson",
                    components=[UniSimComponent("Methane", 0)],
                )
            ],
            flowsheet=UniSimFlowsheet(
                name="Main",
                material_streams=[
                    UniSimStreamData(
                        "Feed",
                        temperature_C=30.0,
                        pressure_bara=60.0,
                        mass_flow_kgh=1000.0,
                        composition={"Methane": 1.0},
                    ),
                    UniSimStreamData("Product", temperature_C=25.0, pressure_bara=30.0),
                ],
                operations=[
                    UniSimOperation(
                        "V-1",
                        "valveop",
                        feeds=["Feed"],
                        products=["Product"],
                        properties={"outlet_pressure_bara": 30.0},
                    ),
                    UniSimOperation("ADJ-1", "adjust", properties=props),
                ],
            ),
        )

    unwirable = UniSimToNeqSim(_model(with_target=False))
    code = unwirable.to_python()
    assert 'Adjuster("ADJ-1")' not in code, code
    assert 'SKIPPED (Adjuster): "ADJ-1"' in code, code
    names = {e.get("name") for e in unwirable.to_json()["process"]}
    assert "ADJ-1" not in names, names

    wirable = UniSimToNeqSim(_model(with_target=True))
    code2 = wirable.to_python()
    assert 'Adjuster("ADJ-1")' in code2, code2
    names2 = {e.get("name") for e in wirable.to_json()["process"]}
    assert "ADJ-1" in names2, names2
    print("  PASS")


def test_separator_flash_pressure_drop_transferred():
    """A UniSim flash vessel's own operating pressure must reach NeqSim.

    UniSim stock-tank chains drop pressure inside the flash block (65 -> 19 -> 2
    -> 1.013 bara).  A NeqSim Separator inherits the inlet pressure and only
    phase-splits, so without transferring the drop every staged flash happens at
    feed pressure.  Regression for Gullfaks C, whose four templates each carry a
    Flash1..Flash4 stock-tank chain.
    """
    model = UniSimModel(
        file_path=r"C:\test\Flash.usc",
        file_name="Flash.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[
                    UniSimComponent("Methane", 0),
                    UniSimComponent("Propane", 1),
                ],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed",
                    temperature_C=60.0,
                    pressure_bara=65.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 0.5, "Propane": 0.5},
                ),
                UniSimStreamData("F2 gas", temperature_C=55.0, pressure_bara=19.0),
                UniSimStreamData("F2 liq", temperature_C=55.0, pressure_bara=19.0),
                UniSimStreamData("Iso gas", temperature_C=55.0, pressure_bara=19.0),
                UniSimStreamData("Iso liq", temperature_C=55.0, pressure_bara=19.0),
            ],
            operations=[
                UniSimOperation(
                    "Flash2",
                    "flashtank",
                    feeds=["Feed"],
                    products=["F2 gas", "F2 liq"],
                    properties={"has_water_product": False},
                ),
                # Same inlet and outlet pressure -> nothing to transfer.
                UniSimOperation(
                    "Isobaric",
                    "flashtank",
                    feeds=["F2 gas"],
                    products=["Iso gas", "Iso liq"],
                    properties={"has_water_product": False},
                ),
            ],
        ),
    )

    conv = UniSimToNeqSim(model)
    py_code = conv.to_python()
    assert "Flash2" in py_code, py_code
    assert "setPressureDrop(46.0)" in py_code, py_code

    entries = {e.get("name"): e for e in conv.to_json()["process"]}
    assert abs(entries["Flash2"]["properties"]["pressureDrop"] - 46.0) < 1e-9, entries
    assert "pressureDrop" not in (entries["Isobaric"].get("properties") or {}), entries
    print("  PASS")


def test_mixer_outlet_pressure_transferred_when_header_is_held():
    """A held header pressure must survive a standard-condition make-up inlet.

    UniSim frequently holds a header at process pressure while a water/make-up
    stream defined at 1.013 bara joins it (the boost pump is not drawn).  A
    NeqSim Mixer takes the LOWEST active inlet pressure, so without transferring
    the UniSim outlet pressure the 1 bara inlet collapses the whole downstream
    train.  Regression for Gullfaks C, where eight 1.013 bara water feeds fed
    57.5 bara headers.
    """

    def _model(header_out_p):
        return UniSimModel(
            file_path=r"C:\test\Mix.usc",
            file_name="Mix.usc",
            fluid_packages=[
                UniSimFluidPackage(
                    name="Basis-1",
                    property_package="Peng-Robinson",
                    components=[
                        UniSimComponent("Methane", 0),
                        UniSimComponent("H2O", 1),
                    ],
                )
            ],
            flowsheet=UniSimFlowsheet(
                name="Main",
                material_streams=[
                    UniSimStreamData(
                        "Header in",
                        temperature_C=60.0,
                        pressure_bara=57.5,
                        mass_flow_kgh=1000.0,
                        composition={"Methane": 1.0},
                    ),
                    UniSimStreamData(
                        "Water",
                        temperature_C=15.0,
                        pressure_bara=1.0132,
                        mass_flow_kgh=500.0,
                        composition={"H2O": 1.0},
                    ),
                    UniSimStreamData(
                        "Header out",
                        temperature_C=55.0,
                        pressure_bara=header_out_p,
                        mass_flow_kgh=1500.0,
                    ),
                ],
                operations=[
                    UniSimOperation(
                        "MIX-104",
                        "mixerop",
                        feeds=["Header in", "Water"],
                        products=["Header out"],
                    ),
                ],
            ),
        )

    # Header held at 57.5 bara -> the specification must be transferred.
    held = UniSimToNeqSim(_model(57.5))
    py_code = held.to_python()
    assert 'Mixer("MIX-104")' in py_code, py_code
    assert 'setOutletPressure(57.5, "bara")' in py_code, py_code

    entry = next(e for e in held.to_json()["process"] if e.get("name") == "MIX-104")
    assert abs(entry["properties"]["outletPressure"] - 57.5) < 1e-9, entry

    # Ordinary mixing (outlet == lowest inlet) must keep NeqSim's default rule.
    plain = UniSimToNeqSim(_model(1.0132))
    plain_code = plain.to_python()
    assert "setOutletPressure" not in plain_code, plain_code
    plain_entry = next(
        e for e in plain.to_json()["process"] if e.get("name") == "MIX-104"
    )
    assert "outletPressure" not in (plain_entry.get("properties") or {}), plain_entry
    print("  PASS")


def test_duplicate_operation_name_across_subflowsheet_does_not_steal_ref():
    """A same-named block in a sub-flowsheet must not capture parent refs.

    UniSim allows the same operation name in the main flowsheet and in every
    template.  Regression for Gullfaks C (GFC_2013.USC), which has four
    ``TEE-101`` tees: the main-flowsheet one has 4 outlets, the template ones
    have 2.  With a shared name map the last-registered (2-outlet) tee won, so a
    main-flowsheet consumer of outlet 3 was emitted against the wrong splitter
    and threw ArrayIndexOutOfBoundsException at run time.
    """
    model = UniSimModel(
        file_path=r"C:\test\Dup.usc",
        file_name="Dup.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="Peng-Robinson",
                components=[
                    UniSimComponent("Methane", 0),
                    UniSimComponent("Ethane", 1),
                ],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed",
                    temperature_C=30.0,
                    pressure_bara=60.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 0.9, "Ethane": 0.1},
                ),
                UniSimStreamData("T0", temperature_C=30.0, pressure_bara=60.0),
                UniSimStreamData("T1", temperature_C=30.0, pressure_bara=60.0),
                UniSimStreamData("T2", temperature_C=30.0, pressure_bara=60.0),
                UniSimStreamData("T3", temperature_C=30.0, pressure_bara=60.0),
                UniSimStreamData("T3 out", temperature_C=20.0, pressure_bara=30.0),
                UniSimStreamData(
                    "SubFeed",
                    temperature_C=30.0,
                    pressure_bara=60.0,
                    mass_flow_kgh=500.0,
                    composition={"Methane": 0.9, "Ethane": 0.1},
                ),
                UniSimStreamData("S0", temperature_C=30.0, pressure_bara=60.0),
                UniSimStreamData("S1", temperature_C=30.0, pressure_bara=60.0),
            ],
            operations=[
                # main-flowsheet TEE-101 with FOUR outlets
                UniSimOperation(
                    "TEE-101",
                    "teeop",
                    feeds=["Feed"],
                    products=["T0", "T1", "T2", "T3"],
                ),
                # main-flowsheet consumer of the FOURTH outlet
                UniSimOperation(
                    "V-3",
                    "valveop",
                    feeds=["T3"],
                    products=["T3 out"],
                    properties={"outlet_pressure_bara": 30.0},
                ),
                UniSimOperation(
                    "TPL1", "templateop", feeds=["SubFeed"], products=["S0", "S1"]
                ),
            ],
            sub_flowsheets=[
                UniSimFlowsheet(
                    name="TPL1",
                    material_streams=[],
                    # same name, only TWO outlets
                    operations=[
                        UniSimOperation(
                            "TEE-101", "teeop", feeds=["SubFeed"], products=["S0", "S1"]
                        )
                    ],
                )
            ],
        ),
    )

    py_code = UniSimToNeqSim(model).to_python()

    four_outlet_var = None
    two_outlet_var = None
    for line in py_code.splitlines():
        stripped = line.strip()
        if 'Splitter("TEE-101"' not in stripped:
            continue
        var = stripped.split("=")[0].strip()
        if stripped.rstrip().endswith(", 4)"):
            four_outlet_var = var
        elif stripped.rstrip().endswith(", 2)"):
            two_outlet_var = var

    assert four_outlet_var, py_code
    assert two_outlet_var, py_code
    assert four_outlet_var != two_outlet_var, py_code

    valve_line = next(
        ln for ln in py_code.splitlines() if 'ThrottlingValve("V-3"' in ln
    )
    # The main-flowsheet valve must take outlet 3 of the FOUR-outlet tee.
    assert f"{four_outlet_var}.getSplitStream(int(3))" in valve_line, valve_line
    assert two_outlet_var not in valve_line, valve_line
    print("  PASS")


class _FakeValue:
    """Stand-in for a UniSim RealVariable exposing ``GetValue``."""

    def __init__(self, value):
        self._value = value

    def GetValue(self, unit=None):
        """Return the wrapped value regardless of the requested unit."""
        return self._value


class _FakeStream:
    """Stand-in for a UniSim stream COM object."""

    def __init__(self, name, vapour_fraction=0.0, pressure_bara=1.0):
        self.Name = name
        self.VapourFraction = _FakeValue(vapour_fraction)
        self.Pressure = _FakeValue(pressure_bara)


class _FakeCollection:
    """Stand-in for a UniSim COM collection."""

    def __init__(self, items):
        self._items = list(items)

    @property
    def Count(self):
        """Number of items in the collection."""
        return len(self._items)

    def Item(self, index):
        """Return the item at ``index``."""
        return self._items[index]


class _FakeInternal:
    """Stand-in for a column-internal COM operation."""

    def __init__(self, name, type_name, products=(), trays=None, feed_stages=()):
        self.Name = name
        self.TypeName = type_name
        self.AttachedProducts = _FakeCollection([_FakeStream(p) for p in products])
        if trays is not None:
            self.NumberOfTrays = trays
        if feed_stages:
            self.FeedStages = _FakeCollection([_FakeStream(s) for s in feed_stages])


class _FakeColumnFlowsheet:
    """Stand-in for a UniSim ColumnFlowsheet COM object."""

    def __init__(self, material_streams, energy_streams, operations, reflux_ratio):
        self.MaterialStreams = _FakeCollection(material_streams)
        self.EnergyStreams = _FakeCollection([_FakeStream(n) for n in energy_streams])
        self.Operations = _FakeCollection(operations)
        self.RefluxRatio = reflux_ratio


class _FakeColumn:
    """Stand-in for a UniSim column COM operation."""

    def __init__(
        self, name, type_name, attached_feeds, attached_products, column_flowsheet
    ):
        self.Name = name
        self.TypeName = type_name
        self.AttachedFeeds = _FakeCollection([_FakeStream(n) for n in attached_feeds])
        self.AttachedProducts = _FakeCollection(
            [_FakeStream(n) for n in attached_products]
        )
        self.ColumnFlowsheet = column_flowsheet


def _fake_depropanizer():
    """Build a fake UniSim column matching the R510 TUTOR1 DePropanizer."""
    material = [
        _FakeStream("TowerFeed", vapour_fraction=0.2, pressure_bara=13.9),
        _FakeStream("Ovhd", vapour_fraction=1.0, pressure_bara=13.79),
        _FakeStream("LiquidProd", vapour_fraction=0.0, pressure_bara=14.13),
    ]
    internals = [
        _FakeInternal(
            "Main TS",
            "traysection",
            products=("To Reboiler", "To Condenser"),
            trays=10,
            feed_stages=("5__Main TS",),
        ),
        _FakeInternal(
            "Condenser", "partialcondenser", products=("Ovhd", "Reflux", "CondDuty")
        ),
        _FakeInternal("Reboiler", "bpreboiler", products=("LiquidProd", "Boilup")),
    ]
    flowsheet = _FakeColumnFlowsheet(
        material_streams=material,
        energy_streams=("CondDuty", "RebDuty"),
        operations=internals,
        reflux_ratio=0.9999421,
    )
    # AttachedProducts deliberately lists bottoms BEFORE overhead, as UniSim does.
    return _FakeColumn(
        "DePropanizer",
        "distillation",
        attached_feeds=("TowerFeed", "RebDuty"),
        attached_products=("LiquidProd", "Ovhd", "CondDuty"),
        column_flowsheet=flowsheet,
    )


def test_column_connections_come_from_attached_streams():
    """A UniSim column exposes AttachedFeeds/AttachedProducts, not Feeds/Products.

    Without reading those the generic extractor found no feeds and the converter
    dropped every column from the flowsheet. Energy duties must be separated from
    material streams and the products ordered overhead-first, because the
    converter maps product index 0 to the column gas outlet."""
    reader = UniSimReader()
    op_data = UniSimOperation("DePropanizer", "distillation")
    reader._extract_column(_fake_depropanizer(), op_data)

    assert op_data.feeds == ["TowerFeed"], op_data.feeds
    assert op_data.energy_feeds == ["RebDuty"], op_data.energy_feeds
    assert op_data.products == ["Ovhd", "LiquidProd"], op_data.products
    assert op_data.energy_products == ["CondDuty"], op_data.energy_products

    props = op_data.properties
    assert props["numberOfTrays"] == 10, props
    assert props["hasCondenser"] is True, props
    assert props["hasReboiler"] is True, props
    assert props["feedStages"] == [5], props
    assert abs(props["refluxRatio"] - 0.9999421) < 1e-6, props
    assert abs(props["topPressure"] - 13.79) < 1e-6, props
    assert abs(props["bottomPressure"] - 14.13) < 1e-6, props
    print("  PASS")


def test_column_feed_stage_maps_to_neqsim_tray_index():
    """UniSim counts tray-section stages from the top; NeqSim counts trays from
    the bottom with the reboiler at index 0. A stage-5-of-10 feed must land on
    NeqSim tray 6, not on the naive column midpoint."""
    op = UniSimOperation("deC3", "distillation", properties={"feedStages": [5]})
    assert UniSimToNeqSim._column_feed_tray(op, 10, True, True) == 6
    # Top stage of an absorber without a reboiler maps to the topmost tray.
    top_feed = UniSimOperation("abs", "absorber", properties={"feedStages": [1]})
    assert UniSimToNeqSim._column_feed_tray(top_feed, 6, False, False) == 5
    # No stage information falls back to the middle of the column.
    bare = UniSimOperation("bare", "distillation")
    assert UniSimToNeqSim._column_feed_tray(bare, 10, True, True) == 6
    print("  PASS")


def test_unisim_sample_operation_types_are_mapped():
    """Every operation type found in the UniSim R510 sample library must resolve
    to a handler, so no unit is silently dropped from a converted flowsheet."""
    seen_in_samples = [
        "sep1op",
        "olgapipe",
        "firedheaterop",
        "pemelectrolyzer",
        "alkalineelectrolyzer",
        "gasifierop",
        "gasifieroppy",
        "gsfrxsecop",
        "ratedistillation",
        "refluxedabsorber",
        "streamcutterop",
        "fanoutop",
        "selectionop",
        "genesimop",
        "machinelearningtoolop",
        "fluidizedcatalyticcrackerop",
        "isomerizationreactorop",
        "fluidizedcatalyticcrackertemplate",
        "isomerizationtemplate",
    ]
    for type_name in seen_in_samples:
        handler = UniSimReader.get_operation_handler(type_name)
        assert handler is not None, f"unmapped UniSim operation: {type_name}"

    # Physical equipment must map to real NeqSim classes, not to a placeholder.
    assert UniSimReader.OPERATION_TYPE_MAP["pemelectrolyzer"] == "Electrolyzer"
    assert UniSimReader.OPERATION_TYPE_MAP["firedheaterop"] == "FiredHeater"
    assert UniSimReader.OPERATION_TYPE_MAP["sep1op"] == "Separator"
    # Control and non-physical utilities must not create material topology.
    for type_name in ("fanoutop", "selectionop", "genesimop", "machinelearningtoolop"):
        handler = UniSimReader.get_operation_handler(type_name)
        assert not handler.is_material_stream_operation, type_name
    print("  PASS")


def test_electrolyzer_and_fired_heater_are_emitted():
    """PEM electrolyzer and fired heater blocks build real NeqSim equipment."""
    model = UniSimModel(
        file_path=r"C:\test\H2.usc",
        file_name="H2.usc",
        fluid_packages=[
            UniSimFluidPackage(
                name="Basis-1",
                property_package="SRK",
                components=[UniSimComponent("Water", 0)],
            )
        ],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed Water",
                    temperature_C=25.0,
                    pressure_bara=5.0,
                    mass_flow_kgh=100.0,
                    composition={"Water": 1.0},
                ),
                UniSimStreamData("H2 Out", temperature_C=60.0, pressure_bara=5.0),
                UniSimStreamData("Hot Water", temperature_C=90.0, pressure_bara=5.0),
            ],
            operations=[
                UniSimOperation(
                    "EL-100",
                    "pemelectrolyzer",
                    feeds=["Feed Water"],
                    products=["H2 Out"],
                ),
                UniSimOperation(
                    "FH-100",
                    "firedheaterop",
                    feeds=["Feed Water"],
                    products=["Hot Water"],
                    properties={"outlet_temperature_C": 90.0},
                ),
            ],
        ),
    )
    py_code = UniSimToNeqSim(model).to_python()
    assert 'Electrolyzer("EL-100"' in py_code, py_code
    assert "setTechnology(ElectrolyzerTechnology.PEM)" in py_code, py_code
    assert 'FiredHeater("FH-100"' in py_code, py_code
    print("  PASS")


def _single_component_package():
    """Return a one-component fluid package for wiring-only tests."""
    return UniSimFluidPackage(
        name="Basis-1",
        property_package="SRK",
        components=[UniSimComponent("Methane", 0)],
    )


def test_unit_without_inlet_gets_a_synthetic_boundary_feed():
    """Equipment built as Type(name, inletStream) throws on a null stream and
    aborts the whole process.run(). UniSim does not expose every block's feed
    through COM, so the converter must synthesise a boundary feed seeded from
    the unit's product rather than emit a None inlet or drop the unit (which
    would leave dangling references in the generated model)."""
    model = UniSimModel(
        file_path=r"C:\test\NoFeed.usc",
        file_name="NoFeed.usc",
        fluid_packages=[_single_component_package()],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Gas",
                    temperature_C=20.0,
                    pressure_bara=50.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 1.0},
                ),
                UniSimStreamData(
                    "Pipe Out",
                    temperature_C=19.0,
                    pressure_bara=48.0,
                    mass_flow_kgh=900.0,
                    composition={"Methane": 1.0},
                ),
            ],
            operations=[
                # No feeds extracted from UniSim for this pipe.
                UniSimOperation(
                    "OLGAPipe-100", "olgapipe", feeds=[], products=["Pipe Out"]
                ),
            ],
        ),
    )
    py_code = UniSimToNeqSim(model).to_python()
    assert 'AdiabaticPipe("OLGAPipe-100", None)' not in py_code, py_code
    assert "OLGAPipe-100 feed" in py_code, py_code
    assert '.setFlowRate(900.0, "kg/hr")' in py_code, py_code
    print("  PASS")


def test_absorber_feed_trays_are_inside_the_column():
    """NeqSim numbers trays from the bottom (0) to the top (n-1) and rejects an
    out-of-range feed tray. An absorber must feed gas at the bottom tray and the
    lean solvent at the top tray, both inside 0..n-1."""
    model = UniSimModel(
        file_path=r"C:\test\Abs.usc",
        file_name="Abs.usc",
        fluid_packages=[_single_component_package()],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Sour Gas",
                    temperature_C=40.0,
                    pressure_bara=50.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 1.0},
                ),
                UniSimStreamData(
                    "Lean Solvent",
                    temperature_C=40.0,
                    pressure_bara=50.0,
                    mass_flow_kgh=5000.0,
                    composition={"Methane": 1.0},
                ),
                UniSimStreamData("Sweet Gas", temperature_C=42.0, pressure_bara=49.0),
                UniSimStreamData(
                    "Rich Solvent", temperature_C=45.0, pressure_bara=49.0
                ),
            ],
            operations=[
                UniSimOperation(
                    "T-100",
                    "absorber",
                    feeds=["Sour Gas", "Lean Solvent"],
                    products=["Sweet Gas", "Rich Solvent"],
                    properties={"numberOfStages": 20},
                ),
            ],
        ),
    )
    py_code = UniSimToNeqSim(model).to_python()
    feed_lines = [ln for ln in py_code.splitlines() if "addFeedStream(" in ln]
    assert len(feed_lines) == 2, feed_lines
    trays = [int(ln.rsplit(",", 1)[1].strip(" )")) for ln in feed_lines]
    assert trays == [0, 19], feed_lines
    print("  PASS")


def test_converted_column_gets_a_hard_iteration_cap():
    """A converted column starts far from the UniSim solution and can iterate
    without converging, which hangs the whole process.run(). Every generated
    column must carry a hard iteration cap."""
    model = UniSimModel(
        file_path=r"C:\test\Col2.usc",
        file_name="Col2.usc",
        fluid_packages=[_single_component_package()],
        flowsheet=UniSimFlowsheet(
            name="Main",
            material_streams=[
                UniSimStreamData(
                    "Feed",
                    temperature_C=60.0,
                    pressure_bara=10.0,
                    mass_flow_kgh=1000.0,
                    composition={"Methane": 1.0},
                ),
                UniSimStreamData("Top", temperature_C=40.0, pressure_bara=10.0),
                UniSimStreamData("Bot", temperature_C=90.0, pressure_bara=10.5),
            ],
            operations=[
                UniSimOperation(
                    "T-200",
                    "distillation",
                    feeds=["Feed"],
                    products=["Top", "Bot"],
                    properties={
                        "numberOfTrays": 8,
                        "hasReboiler": True,
                        "hasCondenser": True,
                    },
                ),
            ],
        ),
    )
    py_code = UniSimToNeqSim(model).to_python()
    assert (
        f"setMaxNumberOfIterations(" f"{UniSimToNeqSim.COLUMN_MAX_ITERATIONS}, True)"
    ) in py_code, py_code
    print("  PASS")


def test_tear_outlet_accessor_matches_the_producer_type():
    """Closing a forward-reference tear calls the producer's outlet accessor.
    Splitters and component splitters expose getSplitStream(i), not
    getOutletStream(), and multi-outlet or non-process-outlet units must not be
    torn at all."""
    accessors = UniSimToNeqSim.TEAR_OUTLET_ACCESSORS
    assert accessors["Splitter"] == "getSplitStream(int(0))"
    assert accessors["ComponentSplitter"] == "getSplitStream(int(0))"
    for type_name in (
        "DistillationColumn",
        "Absorber",
        "Electrolyzer",
        "Separator",
        "ThreePhaseSeparator",
        "HeatExchanger",
    ):
        assert type_name in UniSimToNeqSim.TEAR_SKIP_TYPES, type_name
    print("  PASS")


if __name__ == "__main__":
    tests = [
        ("to_python", test_to_python),
        ("to_notebook", test_to_notebook),
        ("save_notebook", test_save_notebook),
        ("to_eot_simulator", test_to_eot_simulator),
        ("save_eot_simulator", test_save_eot_simulator),
        ("to_eot_notebook", test_to_eot_notebook),
        ("code_consistency", test_code_consistency),
        ("to_json", test_to_json),
        (
            "operation_handler_registry_documents_mapping_strategy",
            test_operation_handler_registry_documents_mapping_strategy,
        ),
        (
            "missing_acentric_factor_uses_edmister_fallback",
            test_missing_acentric_factor_uses_edmister_fallback,
        ),
        (
            "acentricity_attribute_is_preferred_over_edmister_estimate",
            test_acentricity_attribute_is_preferred_over_edmister_estimate,
        ),
        (
            "package_vector_does_not_overwrite_component_acentricity",
            test_package_vector_does_not_overwrite_component_acentricity,
        ),
        (
            "e300_fluid_package_export_and_usage",
            test_e300_fluid_package_export_and_usage,
        ),
        (
            "all_fluid_packages_are_exposed_as_e300",
            test_all_fluid_packages_are_exposed_as_e300,
        ),
        (
            "compressor_discharge_temperature_when_efficiency_missing",
            test_compressor_discharge_temperature_when_efficiency_missing,
        ),
        (
            "two_stream_heat_exchanger_pins_hot_outlet_temperature",
            test_two_stream_heat_exchanger_pins_hot_outlet_temperature,
        ),
        (
            "cooler_outlet_pressure_letdown_is_transferred",
            test_cooler_outlet_pressure_letdown_is_transferred,
        ),
        (
            "pipe_segment_geometry_uses_beggs_and_brills",
            test_pipe_segment_geometry_uses_beggs_and_brills,
        ),
        ("distillation_column_config_emitted", test_distillation_column_config_emitted),
        ("setpoint_wires_source_to_target", test_setpoint_wires_source_to_target),
        ("adjuster_wires_adjusted_and_target", test_adjuster_wires_adjusted_and_target),
    ]
    passed = 0
    failed = 0
    for name, fn in tests:
        print(f"\n--- {name} ---")
        try:
            fn()
            passed += 1
        except Exception as e:
            print(f"  FAIL: {e}")
            import traceback

            traceback.print_exc()
            failed += 1
    print(f"\n{'='*50}")
    print(f"Results: {passed} passed, {failed} failed out of {len(tests)}")
    if failed:
        sys.exit(1)
    print("ALL TESTS PASSED")


def test_fill_energy_from_streams_enthalpy_balance():
    """Empty energy streams are filled from the stream enthalpy balance."""
    fs = UniSimFlowsheet(name="Main")
    fs.material_streams = [
        UniSimStreamData("in", mass_flow_kgh=36000.0, enthalpy_kJkg=-4000.0),
        UniSimStreamData("out", mass_flow_kgh=36000.0, enthalpy_kJkg=-3900.0),
        UniSimStreamData("hot", mass_flow_kgh=7200.0, enthalpy_kJkg=-3800.0),
        UniSimStreamData("cold", mass_flow_kgh=7200.0, enthalpy_kJkg=-3900.0),
    ]
    comp = UniSimOperation("K-100", "compressor", feeds=["in"], products=["out"])
    comp.properties = {"duty_kW": None, "power_kW": None}
    cooler = UniSimOperation("E-100", "coolerop", feeds=["hot"], products=["cold"])
    cooler.properties = {"duty_kW": None}
    known = UniSimOperation("E-101", "coolerop", feeds=["hot"], products=["cold"])
    known.properties = {"duty_kW": 123.0, "duty_source": "unisim:Duty"}
    fs.operations = [comp, cooler, known]

    assert UniSimReader.fill_energy_from_streams(fs) == 2
    # 36000 kg/h x 100 kJ/kg / 3600 = 1000 kW shaft power
    assert math.isclose(comp.properties["power_kW"], 1000.0)
    assert comp.properties["power_source"] == "enthalpy_balance"
    # 7200 kg/h x 100 kJ/kg / 3600 = 200 kW removed, reported positive
    assert math.isclose(cooler.properties["duty_kW"], 200.0)
    assert known.properties["duty_kW"] == 123.0
