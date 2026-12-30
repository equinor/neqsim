"""Integration check using a compiled NeqSim checkout, not a released jar."""

from pathlib import Path
import sys

import pytest

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "devtools"))


@pytest.mark.skipif(
    not (ROOT / "neqsim-process" / "target" / "classes").is_dir(),
    reason="requires mvnw compile",
)
def test_common_driver(tmp_path):
    pytest.importorskip("jpype")
    from neqsim_dev_setup import neqsim_init
    import psr_balances
    import psr_basis
    import psr_diagrams
    import psr_draft
    import psr_extract
    import psr_validate

    ns = neqsim_init(project_root=str(ROOT))
    process = ns.JClass("neqsim.process.processmodel.ProcessSystem")()
    fluid = ns.JClass("neqsim.thermo.system.SystemSrkEos")(298.15, 5.0)
    fluid.addComponent("methane", 1.0)
    fluid.setMixingRule("classic")
    stream = ns.JClass("neqsim.process.equipment.stream.Stream")
    feed = stream("feed", fluid)
    fuel = stream("fuel", fluid.clone())
    feed.setFlowRate(10000.0, "kg/hr")
    process.add(feed)
    process.add(fuel)
    pkg = "neqsim.process.equipment.powergeneration.gasturbine."
    spec = ns.JClass(pkg + "GasTurbineCatalog").get("LM2500")
    driver = ns.JClass(pkg + "GasTurbineUnit")("GT-1", fuel, spec)
    for i, pressure in enumerate((10.0, 20.0, 40.0)):
        stage = ns.JClass("neqsim.process.equipment.compressor.Compressor")(f"K-{i}", feed)
        stage.setOutletPressure(pressure)
        process.add(stage)
        driver.addPowerConsumer(stage)
        feed = stage.getOutletStream()
    process.add(driver)
    process.run()
    fuel.setFlowRate(driver.getFuelMassFlowKgPerHr(), "kg/hr")
    process.run()
    data = psr_extract.extract_process(process)
    turbine = next(e for e in data["equipment"] if e["tag"] == "GT-1")
    result = turbine["results"]["A"]
    assert result["power_kw"] < 0
    assert result["extras"]["thermal_efficiency"] == pytest.approx(
        -result["power_kw"] / result["extras"]["fuel_energy_kw"]
    )
    balances = psr_balances.compute_balances(data)
    assert balances["cases"]["A"]["overall"]["mass_status"] == "PASS"
    assert balances["cases"]["A"]["overall"]["energy_status"] == "PASS"
    basis = psr_draft.draft_basis(data, data["cases"], {"type": "python", "name": "train.py"})
    standards = psr_basis.load_structured(
        str(Path(psr_basis.templates_dir()) / "standards_register_template.yaml")
    )["standards"]
    checks = psr_validate.validate_all(data, basis, standards, balances, None)["checks"]
    assert next(c for c in checks if c["id"] == "EQ-GENERIC-SYMBOL")["status"] == "PASS"
    manifest = psr_diagrams.build_pfd(data, str(tmp_path))
    svg = "".join(Path(s["svg"]).read_text(encoding="utf-8") for s in manifest["sheets"])
    assert svg.count("shaft GT-1") == 4
    assert "driver (not modelled)" not in svg
    assert "A: load" in svg
