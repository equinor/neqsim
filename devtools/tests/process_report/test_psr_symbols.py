"""Equipment symbols of the process-report drawings: class lookup, drawing and column nozzles."""

import json
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "devtools"))

import psr_diagrams  # noqa: E402
import psr_extract  # noqa: E402
import psr_symbols  # noqa: E402

GAS = [{"type": "gas", "mass_fraction": 1.0}]
LIQUID = [{"type": "aqueous", "mass_fraction": 1.0}]


def _equipment_rules():
    return [r for r in psr_symbols.symbol_rules().values() if r.role == "EQUIPMENT"]


def _stream(sid, source, target, phases):
    return {
        "id": sid,
        "name": sid,
        "kind": "internal" if source and target else ("product" if source else "feed"),
        "producers": [source] if source else [],
        "consumers": [target] if target else [],
        "area": "a",
        "results": {"A": {"available": True, "mass_kg_h": 1.0, "phases": phases}},
    }


def _unit(tag, java_class, inlets, outlets, **extra):
    record = {
        "tag": tag,
        "area": "a",
        "java_class": java_class,
        "category": psr_extract.classify([java_class]),
        "inlet_streams": inlets,
        "outlet_streams": outlets,
        "results": {"A": {}},
    }
    record.update(extra)
    return record


def _draw(tmp_path, equipment, streams):
    """Draw one sheet; returns its layout and its SVG text."""
    manifest = psr_diagrams.build_pfd(
        {"equipment": equipment, "streams": streams}, str(tmp_path)
    )
    sheet = json.loads(Path(manifest["spec"]).read_text(encoding="utf-8"))["sheets"][0]
    return sheet, Path(manifest["sheets"][0]["svg"]).read_text(encoding="utf-8")


def test_every_class_has_a_symbol_or_is_an_allowed_box():
    rules = _equipment_rules()
    assert len(rules) > 200
    missing = [
        r.class_name
        for r in rules
        if r.symbol not in psr_symbols.DRAWIO_TO_REPORT
        and r.symbol not in psr_symbols.BOXED_SYMBOLS
    ]
    assert missing == []
    boxed = {
        r.class_name
        for r in rules
        if psr_symbols.find_symbol([r.class_name], psr_extract.classify([r.class_name]))
        == psr_symbols.GENERIC
    }
    assert boxed <= {r.class_name for r in rules if r.symbol in psr_symbols.BOXED_SYMBOLS}


def test_every_symbol_can_be_drawn_and_has_a_legend():
    for rule in _equipment_rules():
        category = psr_extract.classify([rule.class_name])
        key = psr_symbols.find_symbol([rule.class_name], category)
        symbol = psr_diagrams.make_symbol(category, rule.class_name, 1.0, 1, 1, key)
        assert symbol.key == key, rule.class_name
        assert symbol.draw(0.0, 0.0)
        assert symbol.edge_half(0.0) >= 0.0
        assert key in psr_diagrams.LEGEND_NAMES
        assert psr_diagrams._mini_symbol(key).draw(0.0, 0.0)


@pytest.mark.parametrize(
    "chain,category,symbol",
    [
        (["Expander", "Compressor"], "expander", "expander"),
        (["TurboExpanderCompressor", "Expander", "Compressor"], "compressor", "turbo_expander"),
        (["Reboiler", "SimpleTray", "Mixer"], "heater", "reboiler"),
        (["Condenser", "SimpleTray", "Mixer"], "cooler", "cooler"),
        (["Fermenter", "StirredTankReactor"], "reactor", "stirred_reactor"),
        (["MembraneSeparator"], "separator", "membrane"),
        (["Hydrocyclone", "Separator"], "separator", "hydrocyclone"),
        (["SafetyValve", "ThrottlingValve"], "valve", "safety_valve"),
        (["ESDValve", "ThrottlingValve"], "valve", "shutdown_valve"),
        (["SimpleAmineRegenerator"], "column", "regenerator"),
        (["ThreePhaseGasScrubber", "ThreePhaseSeparator"], "separator", "scrubber"),
        (["RefrigerationSystem"], "other", "package"),
        # A user subclass follows its closest relative.
        (["MyExpander", "Expander", "Compressor"], "expander", "expander"),
        # No rule: keywords, and at last the generic box.
        (["MyPump"], "pump", "pump"),
        (["SomethingNew"], "other", "generic"),
        ([""], "other", "generic"),
        # A component splitter keeps the tee.
        (["ComponentSplitter"], "splitter", "splitter"),
    ],
)
def test_class_gives_category_and_symbol(chain, category, symbol):
    assert psr_extract.classify(chain) == category
    assert psr_symbols.find_symbol(chain, category) == symbol


def test_subclass_with_its_own_rule_is_not_corrected_as_its_superclass():
    # CompressorTrain is not in CLASS_CATEGORIES, so its superclass must not be searched.
    assert psr_symbols.class_category(["CompressorTrain", "Expander"]) is None


def test_generic_check_reads_old_and_new_data_files():
    assert psr_symbols.is_generic({"java_class": "SomethingNew", "category": "other"})
    assert not psr_symbols.is_generic({"java_class": "Flare", "category": "other"})
    assert not psr_symbols.is_generic({"java_class": "MyFlare", "category": "other", "symbol": "flare"})
    assert psr_symbols.is_generic({})


def _absorber(java_class, **extra):
    streams = [
        _stream("GAS", None, "T", GAS),
        _stream("SOLVENT", None, "T", LIQUID),
        _stream("SWEET", "T", None, GAS),
        _stream("RICH", "T", None, LIQUID),
    ]
    return [_unit("T", java_class, ["GAS", "SOLVENT"], ["SWEET", "RICH"], **extra)], streams


@pytest.mark.parametrize(
    "extra", [{}, {"inlet_phases": {"GAS": "gas", "SOLVENT": "liquid"}}]
)
def test_absorber_has_gas_in_at_the_bottom_and_solvent_at_the_top(tmp_path, extra):
    sheet, svg = _draw(tmp_path, *_absorber("SimpleAmineAbsorber", **extra))
    column = sheet["units"][0]
    assert column["symbol"] == "column_packed"
    y = {p["stream"]: p["y"] for p in column["ports"]["in"]}
    assert y["GAS"] > column["y"] + 0.25 * column["h"]
    assert y["SOLVENT"] < column["y"] - 0.25 * column["h"]
    assert ">absorber<" in svg


def test_feeds_of_a_distillation_column_stay_at_mid_height(tmp_path):
    sheet, _ = _draw(tmp_path, *_absorber("DistillationColumn"))
    column = sheet["units"][0]
    assert all(
        abs(p["y"] - column["y"]) < 0.2 * column["h"] for p in column["ports"]["in"]
    )


@pytest.mark.parametrize("ranks", [[0], [2], [0, 2], [0, 1, 2], [0] * 6 + [2] * 6])
@pytest.mark.parametrize("scale", [0.6, 1.0])
def test_column_inlets_are_in_order_and_on_the_column(ranks, scale):
    symbol = psr_diagrams.make_symbol(
        "column", "", scale, len(ranks), 2, "column_packed"
    )
    offsets = symbol.offsets("in", ranks)
    assert len(offsets) == len(ranks)
    assert offsets == sorted(offsets)
    assert max(map(abs, offsets)) <= symbol.h / 2.0
    assert all(b - a > 1.0 for a, b in zip(offsets, offsets[1:]))


@pytest.mark.skipif(
    not (ROOT / "neqsim-process" / "target" / "classes").is_dir(),
    reason="requires mvnw compile",
)
def test_solved_amine_loop_with_expander(tmp_path):
    pytest.importorskip("jpype")
    from neqsim_dev_setup import neqsim_init

    import pfd_layout_check
    import process_study_report
    import psr_balances

    ns = neqsim_init(project_root=str(ROOT))
    equipment = "neqsim.process.equipment."

    def stream(name, flow, composition):
        fluid = ns.JClass("neqsim.thermo.system.SystemSrkEos")(313.15, 60.0)
        for component in ("methane", "CO2", "water", "MDEA"):
            fluid.addComponent(component, composition.get(component, 1.0e-12))
        fluid.setMixingRule("classic")
        result = ns.JClass(equipment + "stream.Stream")(name, fluid)
        result.setFlowRate(flow, "kg/hr")
        return result

    sour = stream("sour gas", 1.0e5, {"methane": 0.94, "CO2": 0.06})
    lean = stream("lean amine", 2.5e5, {"CO2": 0.0013, "water": 0.8687, "MDEA": 0.13})
    absorber = ns.JClass(equipment + "absorber.SimpleAmineAbsorber")("T-100")
    absorber.setSourGasInStream(sour)
    absorber.setLeanAmineInStream(lean)
    valve = ns.JClass(equipment + "valve.ThrottlingValve")(
        "LV-100", absorber.getRichAmineOutStream()
    )
    valve.setOutletPressure(2.0)
    regenerator = ns.JClass(equipment + "absorber.SimpleAmineRegenerator")(
        "T-200", valve.getOutletStream()
    )
    expander = ns.JClass(equipment + "expander.Expander")(
        "EX-100", absorber.getSweetGasOutStream()
    )
    expander.setOutletPressure(30.0)
    expander.setIsentropicEfficiency(0.8)
    process = ns.JClass("neqsim.process.processmodel.ProcessSystem")()
    for unit in (sour, lean, absorber, valve, regenerator, expander):
        process.add(unit)
    process.run()

    data = psr_extract.extract_process(process)
    units = {u["tag"]: u for u in data["equipment"]}
    assert data["meta"]["generic_symbol_units"] == []
    assert units["T-200"]["symbol"] == "regenerator"
    assert units["T-100"]["inlet_phases"] == {"S001": "gas", "S002": "liquid"}
    result = units["T-200"]["results"]["A"]
    assert result["duty_kw"] is None
    assert result["extras"]["reboiler_duty_kw"] == pytest.approx(
        float(regenerator.getReboilerDutyKW())
    )
    power = units["EX-100"]["results"]["A"]
    assert units["EX-100"]["category"] == "expander"
    assert power["power_kw"] < 0
    assert power["extras"]["isentropic_efficiency"] == pytest.approx(0.8)
    assert "polytropic_efficiency" not in power["extras"]

    balances = psr_balances.compute_balances(data)["cases"]["A"]["units"]
    status = {b["tag"]: (b["mass_status"], b["energy_status"]) for b in balances}
    assert status["EX-100"] == ("PASS", "PASS")
    assert status["T-200"] == ("PASS", "N/A")

    lines = process_study_report.default_equipment_data(data, "A")
    assert [line.split(" = ")[0] for line in lines["T-200"][:2]] == ["Q reb", "T reb"]
    assert lines["EX-100"][0].startswith("W recovered = ")
    manifest = psr_diagrams.build_pfd(data, str(tmp_path), equipment_data=lines)
    svg = manifest["sheets"][0]["svg"]
    text = Path(svg).read_text(encoding="utf-8")
    assert "generic symbol" not in text
    assert "mol/mol" in text
    # 2 is a layout error; 1 is only a remark about free space on this small sheet.
    assert pfd_layout_check.main([svg]) < 2


def test_expander_table_has_the_efficiency_that_was_used():
    from types import SimpleNamespace

    import psr_report

    unit = {
        "tag": "EX",
        "inlet_streams": [],
        "outlet_streams": [],
        "results": {"A": {"power_kw": -5.0, "extras": {"isentropic_efficiency": 0.8}}},
    }
    report = SimpleNamespace(cases=["A"], _end_result=lambda *_: {})
    header, rows = psr_report.ReportBuilder._unit_summary(report, "expander", [unit])
    row = dict(zip(header, rows[0]))
    assert len(header) == len(rows[0])
    assert row["Isentropic eff."] == "0.8"
    assert row["Polytropic eff."] == "n/a"
    header, rows = psr_report.ReportBuilder._unit_summary(report, "compressor", [unit])
    assert len(header) == len(rows[0]) and "Isentropic eff." not in header
