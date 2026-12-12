"""Size the equipment of a synthetic four-well subsea tie-back with NeqSim.

The script builds the production path of one drill centre (wellstream, Christmas trees, well
jumpers, cluster manifold, export jumper, PLET, flowline, flexible riser) plus the control
umbilical, runs the NeqSim mechanical design and cost estimate of every subsea item, and writes
the result to ``target/subsea-equipment-design/design.json``.

All inputs are synthetic and public. Run from the repository root after ``./mvnw compile``::

    python examples/subsea-equipment-design/design.py
"""

import json
import math
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "devtools"))
from neqsim_dev_setup import neqsim_init

OUTPUT = REPO / "target" / "subsea-equipment-design"

# ── Design basis (synthetic) ────────────────────────────────────────────────────────────────
WATER_DEPTH_M = 350.0
WELLS = ("A-1", "A-2", "A-3", "A-4")
WELL_RATE_KG_H = 55000.0
WELLHEAD_PRESSURE_BARA = 180.0
WELLHEAD_TEMPERATURE_C = 85.0
SHUT_IN_PRESSURE_BARA = 310.0
DESIGN_TEMPERATURE_C = 110.0
SEABED_TEMPERATURE_C = 4.0
FLOWLINE_LENGTH_M = 4200.0
FLOWLINE_ID_M = 0.254
RISER_LENGTH_M = 620.0
UMBILICAL_LENGTH_M = 4600.0
COMPOSITION_MOL = {
    "nitrogen": 0.5,
    "CO2": 1.5,
    "methane": 62.0,
    "ethane": 8.0,
    "propane": 5.0,
    "n-butane": 3.0,
    "n-pentane": 2.0,
    "n-hexane": 2.0,
    "n-heptane": 6.0,
    "n-octane": 5.0,
    "nC10": 5.0,
}


def _round(value, digits=3):
    """Round a Java or Python number; non-finite values become ``None``."""
    value = float(value)
    return round(value, digits) if math.isfinite(value) else None


def _cost(design):
    """Cost and installation summary of a NeqSim subsea mechanical design."""
    return {
        "equipment_cost_musd": _round(design.getEquipmentCostUSD() / 1e6),
        "installation_cost_musd": _round(design.getInstallationCostUSD() / 1e6),
        "total_cost_musd": _round(design.getTotalCostUSD() / 1e6),
        "vessel_days": _round(design.getVesselDays(), 1),
        "design_standard": str(design.getDesignStandardCode()),
    }


def _stream_state(stream):
    """Pressure, temperature and mass rate of a NeqSim stream."""
    return {
        "pressure_bara": _round(stream.getPressure("bara"), 2),
        "temperature_C": _round(stream.getTemperature("C"), 2),
        "mass_rate_kg_h": _round(stream.getFlowRate("kg/hr"), 0),
    }


def run_design():
    """Run the process path and the mechanical designs; return a JSON-compatible summary."""
    neqsim_init(project_root=REPO, verbose=False)
    import jpype as jp

    neqsim = jp.JPackage("neqsim")
    subsea = neqsim.process.equipment.subsea
    Stream = neqsim.process.equipment.stream.Stream

    fluid = neqsim.thermo.system.SystemSrkEos(
        273.15 + WELLHEAD_TEMPERATURE_C, WELLHEAD_PRESSURE_BARA
    )
    for component, moles in COMPOSITION_MOL.items():
        fluid.addComponent(component, moles)
    fluid.setMixingRule("classic")
    fluid.setMultiPhaseCheck(True)

    manifold = subsea.SubseaManifold("Manifold M-1", len(WELLS))
    manifold.setManifoldType(subsea.SubseaManifold.ManifoldType.PRODUCTION_TEST)
    manifold.setWaterDepth(WATER_DEPTH_M)
    manifold.setDesignPressure(SHUT_IN_PRESSURE_BARA)
    manifold.setDesignTemperature(DESIGN_TEMPERATURE_C)
    manifold.setProductionHeaderSizeInches(10.0)
    manifold.setTestHeaderSizeInches(6.0)
    manifold.setBranchSizeInches(6.0)

    equipment = []
    process = neqsim.process.processmodel.ProcessSystem("Subsea tie-back")
    for well in WELLS:
        wellstream = Stream(f"Well {well}", fluid.clone())
        wellstream.setFlowRate(WELL_RATE_KG_H, "kg/hr")
        wellstream.setTemperature(WELLHEAD_TEMPERATURE_C, "C")
        wellstream.setPressure(WELLHEAD_PRESSURE_BARA, "bara")
        process.add(wellstream)

        tree = subsea.SubseaTree(f"XT {well}", wellstream)
        tree.setTreeType(subsea.SubseaTree.TreeType.HORIZONTAL)
        tree.setPressureRating(subsea.SubseaTree.PressureRating.PR10000)
        tree.setWaterDepth(WATER_DEPTH_M)
        tree.setDesignPressure(SHUT_IN_PRESSURE_BARA)
        tree.setDesignTemperature(DESIGN_TEMPERATURE_C)
        tree.setBoreSizeInches(5.125)
        tree.setChokeOpening(70.0)
        process.add(tree)

        jumper = subsea.SubseaJumper.createRigidMShape(
            f"Jumper {well}", tree.getOutletStream(), 40.0
        )
        jumper.setHorizontalSpan(26.0)
        jumper.setVerticalRise(6.0)
        jumper.setWaterDepth(WATER_DEPTH_M)
        jumper.setDesignPressure(SHUT_IN_PRESSURE_BARA)
        jumper.setDesignTemperature(DESIGN_TEMPERATURE_C)
        jumper.setNominalBoreInches(6.0)
        jumper.setOuterDiameterInches(6.625)
        jumper.setMaterialGrade("X65")
        process.add(jumper)
        manifold.addWellStream(jumper.getOutletStream(), well)
        manifold.routeToProduction(well)
        equipment.append(("xmas_tree", tree))
        equipment.append(("jumper", jumper))
    process.add(manifold)
    equipment.append(("manifold", manifold))
    # The manifold publishes its production header stream on the first run; downstream
    # equipment holds that same stream object afterwards.
    process.run()

    export_jumper = subsea.SubseaJumper.createRigidMShape(
        "Export jumper", manifold.getProductionStream(), 46.0
    )
    export_jumper.setHorizontalSpan(32.0)
    export_jumper.setVerticalRise(6.0)
    export_jumper.setWaterDepth(WATER_DEPTH_M)
    export_jumper.setDesignPressure(SHUT_IN_PRESSURE_BARA)
    export_jumper.setDesignTemperature(DESIGN_TEMPERATURE_C)
    export_jumper.setNominalBoreInches(10.0)
    export_jumper.setOuterDiameterInches(10.75)
    export_jumper.setMaterialGrade("X65")
    process.add(export_jumper)
    equipment.append(("jumper", export_jumper))

    plet = subsea.PLET("Flowline PLET", export_jumper.getOutletStream())
    plet.setWaterDepth(WATER_DEPTH_M)
    plet.setDesignPressure(SHUT_IN_PRESSURE_BARA)
    plet.setDesignTemperature(DESIGN_TEMPERATURE_C)
    plet.setNominalBoreInches(10.0)
    plet.setConnectionType(subsea.PLET.ConnectionType.VERTICAL_HUB)
    plet.setStructureType(subsea.PLET.StructureType.GRAVITY_BASE)
    plet.setHasIsolationValve(True)
    process.add(plet)
    equipment.append(("plet", plet))

    flowline = neqsim.process.equipment.pipeline.PipeBeggsAndBrills(
        "Production flowline", plet.getOutletStream()
    )
    flowline.setLength(FLOWLINE_LENGTH_M)
    flowline.setElevation(0.0)
    flowline.setDiameter(FLOWLINE_ID_M)
    flowline.setPipeWallRoughness(4.5e-5)
    flowline.setNumberOfIncrements(40)
    flowline.setConstantSurfaceTemperature(SEABED_TEMPERATURE_C, "C")
    flowline.setHeatTransferCoefficient(4.0)
    process.add(flowline)

    riser = subsea.FlexiblePipe("Production riser", flowline.getOutletStream())
    riser.setPipeType(subsea.FlexiblePipe.PipeType.UNBONDED)
    riser.setApplication(subsea.FlexiblePipe.Application.DYNAMIC_RISER)
    riser.setRiserConfiguration(subsea.FlexiblePipe.RiserConfiguration.LAZY_WAVE)
    riser.setInnerDiameterInches(10.0)
    riser.setLength(RISER_LENGTH_M)
    riser.setWaterDepth(WATER_DEPTH_M)
    riser.setDesignPressure(SHUT_IN_PRESSURE_BARA)
    riser.setDesignTemperature(DESIGN_TEMPERATURE_C)
    process.add(riser)
    equipment.append(("riser", riser))

    process.run()

    umbilical = subsea.Umbilical("Control umbilical")
    umbilical.setLength(UMBILICAL_LENGTH_M)
    umbilical.setWaterDepth(WATER_DEPTH_M)
    umbilical.addHydraulicLine("HP supply A", 12.7, 690.0)
    umbilical.addHydraulicLine("HP supply B", 12.7, 690.0)
    umbilical.addHydraulicLine("LP supply A", 12.7, 345.0)
    umbilical.addHydraulicLine("LP supply B", 12.7, 345.0)
    umbilical.addChemicalLine("MEG", 25.4, 345.0)
    umbilical.addChemicalLine("Scale inhibitor", 12.7, 345.0)
    umbilical.addElectricalCable("Power and signal A", 4, 1000.0)
    umbilical.addElectricalCable("Power and signal B", 4, 1000.0)
    umbilical.addFiberOptic("Fibre", 12)
    umbilical.run()
    equipment.append(("umbilical", umbilical))

    summary = {
        "title": "Synthetic four-well subsea tie-back",
        "basis": {
            "water_depth_m": WATER_DEPTH_M,
            "wells": list(WELLS),
            "well_rate_kg_h": WELL_RATE_KG_H,
            "wellhead_pressure_bara": WELLHEAD_PRESSURE_BARA,
            "wellhead_temperature_C": WELLHEAD_TEMPERATURE_C,
            "shut_in_pressure_bara": SHUT_IN_PRESSURE_BARA,
            "design_temperature_C": DESIGN_TEMPERATURE_C,
            "flowline_length_m": FLOWLINE_LENGTH_M,
            "flowline_inner_diameter_m": FLOWLINE_ID_M,
            "riser_length_m": RISER_LENGTH_M,
            "umbilical_length_m": UMBILICAL_LENGTH_M,
            "equation_of_state": "SRK, classic mixing rule",
            "data_origin": "synthetic public example",
        },
        "process": {
            "tree_outlet": _stream_state(equipment[0][1].getOutletStream()),
            "manifold_outlet": _stream_state(manifold.getProductionStream()),
            "plet_outlet": _stream_state(plet.getOutletStream()),
            "flowline_outlet": _stream_state(flowline.getOutletStream()),
            "riser_top": _stream_state(riser.getOutletStream()),
            "flowline_pressure_drop_bar": _round(
                plet.getOutletStream().getPressure("bara")
                - flowline.getOutletStream().getPressure("bara"),
                2,
            ),
        },
        "equipment": [],
    }

    total_cost = 0.0
    for kind, item in equipment:
        item.initMechanicalDesign()
        design = item.getMechanicalDesign()
        design.readDesignSpecifications()
        design.calcDesign()
        design.calculateCostEstimate()
        record = {"name": str(item.getName()), "type": kind}
        if kind == "xmas_tree":
            record.update(
                tree_type=str(item.getTreeType()),
                pressure_rating=str(item.getPressureRating()),
                bore_in=_round(item.getBoreSizeInches()),
                height_m=_round(item.getTreeHeight()),
                footprint_m=_round(item.getTreeDiameter()),
                dry_weight_t=_round(item.getDryWeight(), 1),
                bore_wall_thickness_mm=_round(design.getBoreWallThickness(), 1),
                test_pressure_bar=_round(design.getTestPressure(), 0),
                connector_capacity_kN=_round(design.getConnectorCapacity(), 0),
            )
        elif kind == "jumper":
            record.update(
                jumper_type=str(item.getJumperType()),
                length_m=_round(item.getLength(), 1),
                horizontal_span_m=_round(item.getHorizontalSpan(), 1),
                vertical_rise_m=_round(item.getVerticalRise(), 1),
                outer_diameter_in=_round(item.getOuterDiameterInches()),
                required_wall_thickness_mm=_round(design.getRequiredWallThickness(), 1),
                hoop_stress_MPa=_round(design.getHoopStress(), 0),
                unity_check=_round(design.getUnityCheck(), 2),
                bend_radius_ok=bool(design.isBendRadiusOK()),
            )
        elif kind == "manifold":
            record.update(
                manifold_type=str(item.getManifoldType()),
                slots=int(item.getNumberOfSlots()),
                active_wells=int(item.getActiveWellCount()),
                length_m=_round(item.getStructureLength()),
                width_m=_round(item.getStructureWidth()),
                height_m=_round(item.getStructureHeight()),
                dry_weight_t=_round(item.getDryWeight(), 1),
                foundation=str(item.getFoundationType()),
                production_header_in=_round(item.getProductionHeaderSizeInches()),
                test_header_in=_round(item.getTestHeaderSizeInches()),
                production_header_wall_mm=_round(
                    design.getProductionHeaderWallThickness(), 1
                ),
                test_header_wall_mm=_round(design.getTestHeaderWallThickness(), 1),
            )
        elif kind == "plet":
            record.update(
                connection_type=str(item.getConnectionType()),
                structure_type=str(item.getStructureType()),
                bore_in=_round(item.getNominalBoreInches()),
                hubs=int(item.getNumberOfHubs()),
                length_m=_round(item.getStructureLength()),
                width_m=_round(item.getStructureWidth()),
                height_m=_round(item.getStructureHeight()),
                dry_weight_t=_round(item.getDryWeight(), 1),
                hub_wall_thickness_mm=_round(design.getHubWallThickness(), 1),
                required_mudmat_area_m2=_round(design.getRequiredMudmatArea(), 1),
                required_foundation_weight_t=_round(
                    design.getRequiredFoundationWeight(), 1
                ),
            )
        elif kind == "riser":
            record.update(
                configuration=str(item.getRiserConfiguration()),
                pipe_type=str(item.getPipeType()),
                length_m=_round(item.getLength(), 0),
                inner_diameter_in=_round(item.getInnerDiameterInches()),
                outer_diameter_mm=_round(item.getOuterDiameterMm(), 0),
                minimum_bend_radius_m=_round(design.getCalculatedMBR(), 2),
                required_burst_pressure_bar=_round(
                    design.getRequiredBurstPressure(), 0
                ),
                required_tensile_capacity_kN=_round(
                    design.getRequiredTensileCapacity(), 0
                ),
            )
        elif kind == "umbilical":
            record.update(
                length_m=_round(item.getLength(), 0),
                overall_diameter_mm=_round(item.getOverallDiameterMm(), 0),
                hydraulic_lines=int(item.getHydraulicLineCount()),
                chemical_lines=int(item.getChemicalLineCount()),
                electrical_cables=int(item.getElectricalCableCount()),
                fibre_optic_elements=int(item.getFiberOpticCount()),
                hydraulic_tube_wall_mm=_round(
                    design.getHydraulicTubeWallThickness(), 2
                ),
                chemical_tube_wall_mm=_round(design.getChemicalTubeWallThickness(), 2),
                design_top_tension_kN=_round(design.getDesignTopTensionKN(), 0),
                design_acceptable=bool(design.isDesignAcceptable()),
            )
        record["cost"] = _cost(design)
        total_cost += record["cost"]["total_cost_musd"] or 0.0
        summary["equipment"].append(record)
    summary["total_subsea_cost_musd"] = _round(total_cost, 1)
    return summary


def main():
    """Run the design and write ``design.json``."""
    summary = run_design()
    OUTPUT.mkdir(parents=True, exist_ok=True)
    path = OUTPUT / "design.json"
    path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(f"Wrote {path}")
    print(
        f"Riser-top pressure: {summary['process']['riser_top']['pressure_bara']} bara"
    )
    print(f"Subsea hardware and installation: {summary['total_subsea_cost_musd']} MUSD")
    for record in summary["equipment"]:
        print(
            f"  {record['type']:10s} {record['name']:22s} {record['cost']['total_cost_musd']:8.2f} MUSD"
        )
    return summary


if __name__ == "__main__":
    main()
