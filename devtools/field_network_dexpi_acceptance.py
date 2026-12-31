#!/usr/bin/env python3
"""Generate and independently validate the canonical mixed-fidelity SURF BFD.

The acceptance uses the existing ``FieldNetworkTopology``,
``FieldNetworkBlockFlowProjection`` and ``EngineeringDiagramDelivery`` owners. It
does not implement network, hydraulic, DEXPI or drawing semantics in Python.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "devtools"))

import dexpi_conformance_check
from neqsim_dev_setup import neqsim_init, verify_loaded_source

EXPECTED_HYDRAULIC_MODELS = {
    "production-flowline": "BEGGS_BRILL",
    "production-riser": "TWO_FLUID",
    "injection-line": "DARCY_WEISBACH",
}


def _enum(ns, outer: str, inner: str, value: str):
    """Return one Java enum value from the current source-backed JVM."""
    return ns.JClass(f"{outer}${inner}").valueOf(value)


def _source_revision(project_root: Path) -> str:
    """Return the exact Git revision when the source checkout provides one."""
    expected = os.environ.get("GITHUB_SHA")
    if expected:
        return expected
    completed = subprocess.run(
        ["git", "rev-parse", "HEAD"],
        cwd=project_root,
        capture_output=True,
        text=True,
        check=False,
    )
    return completed.stdout.strip() if completed.returncode == 0 else "unknown"


def _sha256(path: Path) -> str:
    """Return the SHA-256 digest of one artifact."""
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def build_delivery(project_root: Path, delivery_directory: Path) -> dict:
    """Build the canonical mixed-fidelity field and deliver its assessed BFD.

    Args:
        project_root: NeqSim source checkout containing compiled
            ``neqsim-process/target/classes``.
        delivery_directory: New directory for the controlled diagram delivery.

    Returns:
        Delivery report, canonical topology JSON and source code location.
    """
    ns = neqsim_init(project_root=project_root, verbose=False)
    loaded_source = verify_loaded_source(project_root / "neqsim-process/target/classes")
    topology_class = ns.JClass("neqsim.process.equipment.network.FieldNetworkTopology")
    topology = topology_class("mixed SURF network")
    network = topology.getHydraulicNetwork()

    fluid = ns.JClass("neqsim.thermo.system.SystemSrkEos")(298.15, 100.0)
    fluid.addComponent("methane", 0.95)
    fluid.addComponent("ethane", 0.05)
    fluid.setMixingRule("classic")
    network.setFluidTemplate(fluid)
    network.setSolverType(
        _enum(
            ns,
            "neqsim.process.equipment.network.LoopedPipeNetwork",
            "SolverType",
            "NEWTON_RAPHSON",
        )
    )

    node_role = lambda value: _enum(  # noqa: E731 - compact Java enum adapter
        ns,
        "neqsim.process.equipment.network.FieldNetworkTopology",
        "NodeRole",
        value,
    )
    edge_role = lambda value: _enum(  # noqa: E731 - compact Java enum adapter
        ns,
        "neqsim.process.equipment.network.FieldNetworkTopology",
        "EdgeRole",
        value,
    )
    service = lambda value: _enum(  # noqa: E731 - compact Java enum adapter
        ns,
        "neqsim.process.equipment.network.FieldNetworkTopology",
        "Service",
        value,
    )
    direction = _enum(
        ns,
        "neqsim.process.equipment.network.FieldNetworkTopology",
        "FlowDirection",
        "FROM_TO",
    )
    model = lambda value: _enum(  # noqa: E731 - compact Java enum adapter
        ns,
        "neqsim.process.equipment.network.LoopedPipeNetwork",
        "PipeModelType",
        value,
    )

    topology.addPressureSource(
        "prod-well",
        "XT-101",
        node_role("PRODUCTION_WELL"),
        service("PRODUCTION"),
        150.0,
        3600.0,
        -300.0,
    )
    topology.addJunction(
        "template",
        "TM-101",
        node_role("TEMPLATE"),
        service("PRODUCTION"),
        -300.0,
    )
    topology.addFixedPressureSink(
        "host",
        "HOST-01",
        node_role("HOST"),
        service("PRODUCTION"),
        40.0,
        0.0,
    )
    topology.addPipe(
        "production-flowline",
        "FL-101",
        edge_role("FLOWLINE"),
        service("PRODUCTION"),
        direction,
        "prod-well",
        "production",
        "template",
        "slot-1",
        5000.0,
        0.25,
        model("BEGGS_BRILL"),
    )
    topology.addPipe(
        "production-riser",
        "RI-101",
        edge_role("RISER"),
        service("PRODUCTION"),
        direction,
        "template",
        "export",
        "host",
        "arrival",
        1200.0,
        0.30,
        model("TWO_FLUID"),
    )
    topology.addPressureSource(
        "injection-source",
        "P-201",
        node_role("INJECTION_SOURCE"),
        service("INJECTION"),
        180.0,
        3600.0,
        0.0,
    )
    topology.addDemandSink(
        "injector",
        "XT-201",
        node_role("INJECTION_WELL"),
        service("INJECTION"),
        3600.0,
        -300.0,
    )
    topology.addPipe(
        "injection-line",
        "WI-201",
        edge_role("PIPELINE"),
        service("INJECTION"),
        direction,
        "injection-source",
        "discharge",
        "injector",
        "injection",
        6500.0,
        0.20,
        model("DARCY_WEISBACH"),
    )

    sections = ns.JClass("java.util.LinkedHashMap")()
    sections.put("prod-well", "Production gathering")
    sections.put("template", "Production gathering")
    sections.put("host", "Host reception")
    sections.put("injection-source", "Injection supply")
    sections.put("injector", "Injection wells")
    projection = ns.JClass(
        "neqsim.process.processmodel.diagram.FieldNetworkBlockFlowProjection"
    ).fromFieldNetworkTopology(topology, "FIELD-A", "A", sections)

    content_profile = _enum(
        ns,
        "neqsim.process.engineering.model.EngineeringDiagramDocumentSet",
        "ContentProfile",
        "BFD",
    )
    request = (
        ns.JClass(
            "neqsim.process.processmodel.diagram.EngineeringDiagramDelivery$Request"
        )
        .builder(
            "FIELD-A",
            "A",
            "BFD-FIELD-A-001",
            "Production and injection SURF BFD",
            content_profile,
        )
        .build()
    )
    metadata_class = ns.JClass(
        "neqsim.process.processmodel.dexpi.Dexpi20PlantExportMetadata"
    )
    plant_property = _enum(
        ns,
        "neqsim.process.processmodel.dexpi.Dexpi20PlantExportMetadata",
        "PlantProperty",
        "PROCESS_PLANT_IDENTIFICATION_CODE",
    )
    metadata = (
        metadata_class.builder(
            "2026-12-12T08:30:00+01:00",
            "NeqSim",
            "Equinor",
            "campaign-4228",
        )
        .plantProperty(plant_property, "FIELD-A")
        .build()
    )
    java_path = ns.JClass("java.nio.file.Paths").get(
        str(delivery_directory.resolve()), []
    )
    delivery = ns.JClass(
        "neqsim.process.processmodel.diagram.EngineeringDiagramDelivery"
    ).deliver(projection, java_path, request, metadata)
    return {
        "deliveryComplete": bool(delivery.isComplete()),
        "delivery": json.loads(str(delivery.toJson())),
        "topologyJson": str(topology.toJson()),
        "loadedSource": str(loaded_source),
    }


def assess_acceptance(
    delivery_result: dict, conformance: dict
) -> tuple[str, list[str]]:
    """Evaluate the field identity and independent consumer gates."""
    reasons = []
    if not delivery_result.get("deliveryComplete"):
        reasons.append("EngineeringDiagramDelivery reported an incomplete delivery")
    delivery = delivery_result.get("delivery", {})
    evidence = delivery.get("sourceEvidence", {})
    models = evidence.get("fieldEdgeProperties", {})
    observed = {
        edge_id: (models.get(edge_id) or {}).get("hydraulicModel")
        for edge_id in EXPECTED_HYDRAULIC_MODELS
    }
    if observed != EXPECTED_HYDRAULIC_MODELS:
        reasons.append(f"canonical edge-local hydraulic identity changed: {observed!r}")
    if evidence.get("hydraulicStateIncluded") is not False:
        reasons.append(
            "BFD delivery did not explicitly exclude hydraulic runtime state"
        )
    if conformance.get("verdict") != "PASS":
        reasons.append(
            "independent DEXPI consumer gate did not pass: "
            + str(conformance.get("verdict"))
        )
    identity = conformance.get("identity", {})
    if (identity.get("specificationVersion"), identity.get("profile")) != (
        "2.0.1",
        "Process",
    ):
        reasons.append(f"unexpected DEXPI identity: {identity!r}")
    return ("PASS" if not reasons else "FAIL", reasons)


def run(project_root: Path, output_root: Path, pydexpi: Path | None) -> dict:
    """Generate one delivery and run NeqSim plus pyDEXPI qualification."""
    output_root.mkdir(parents=True, exist_ok=False)
    delivery_directory = output_root / "delivery"
    delivery_result = build_delivery(project_root, delivery_directory)
    topology_path = output_root / "canonical-field-topology.json"
    topology_path.write_text(
        delivery_result.pop("topologyJson") + "\n", encoding="utf-8"
    )
    dexpi_path = delivery_directory / "dexpi-process.xml"
    identity = dexpi_conformance_check.identify(dexpi_path)
    conformance = {
        "profile": "neqsim_dexpi_conformance_check.v2",
        "file": str(dexpi_path),
        "identity": identity,
        "neqsimAssessment": dexpi_conformance_check.run_neqsim_assessment(
            dexpi_path, identity, project_root
        ),
        "pyDexpi": dexpi_conformance_check.run_pydexpi(
            dexpi_path,
            dexpi_conformance_check.find_pydexpi(pydexpi),
            "mandatory",
        ),
        "notCertified": ("Not a DEXPI EV certificate and not a named CAE round trip"),
    }
    conformance["verdict"], conformance["reasons"] = dexpi_conformance_check.verdict(
        conformance, "2.0.1"
    )
    overall, reasons = assess_acceptance(delivery_result, conformance)
    report = {
        "profile": "neqsim_field_network_dexpi_acceptance.v1",
        "verdict": overall,
        "reasons": reasons,
        "sourceRevision": _source_revision(project_root),
        "loadedSource": delivery_result["loadedSource"],
        "canonicalTopology": str(topology_path),
        "dexpiFile": str(dexpi_path),
        "dexpiSha256": _sha256(dexpi_path),
        "expectedHydraulicModels": EXPECTED_HYDRAULIC_MODELS,
        "delivery": delivery_result["delivery"],
        "conformance": conformance,
        "qualificationBoundary": {
            "qualified": (
                "exact-source software delivery, DEXPI 2.0.1 Process identity, "
                "NeqSim conformance assessment and pyDEXPI mandatory rules"
            ),
            "notQualified": [
                "named commercial CAE import or round trip",
                "accountable drawing review or approval",
                "hydraulic accuracy or transient qualification",
                "construction or operating fitness",
            ],
        },
    }
    report_path = output_root / "field-network-dexpi-qualification.json"
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    return report


def main(argv: list[str] | None = None) -> int:
    """Run the command-line acceptance workflow."""
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--project-root", type=Path, default=ROOT)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--pydexpi", type=Path)
    args = parser.parse_args(argv)
    report = run(args.project_root.resolve(), args.output.resolve(), args.pydexpi)
    print(json.dumps({"verdict": report["verdict"], "reasons": report["reasons"]}))
    return 0 if report["verdict"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
