"""Audit source-level sizing routes for all concrete Java process equipment.

Run from any directory. The CSV describes routes and applicability, not certified sizing.
"""

import argparse
import csv
import io
import re
from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PREFIX = "neqsim.process.equipment."
INTERFACE = PREFIX + "ProcessEquipmentInterface"
OUTPUT = Path("docs/process/mechanical_design/equipment-sizing-coverage.csv")
NONPHYSICAL = Path(
    "neqsim-process/src/main/resources/neqsim/process/mechanicaldesign/nonphysical-equipment.txt"
)
FIELDS = (
    "equipment_class",
    "factory_names",
    "scope",
    "design_owner",
    "design_type",
    "additional_route",
    "coverage",
    "scope_note",
)
COMMENTS = re.compile(
    r"""("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')|/\*.*?\*/|//[^\n]*""", re.S
)
METHOD = re.compile(
    r"^  (?:public|default)\s+(?:(?:static|final|synchronized)\s+)*"
    r"[\w.<>\[\], ?]+?\s+(\w+)\s*\(",
    re.M,
)
GET_DESIGN = re.compile(r"^  public\s+([\w.]+)\s+getMechanicalDesign\(\s*\)\s*\{", re.M)
NEW_DESIGN = re.compile(r"\bnew\s+([\w.]+)\s*\(\s*this\b")

# This cross-check distinguishes unit operations from physical items. Names are relative
# to the equipment package unless an absolute name is supplied. New types stay visible.
VIRTUAL = set(
    """
compressor.RecycleFlowCoordinator energy.EnergyNetworkSolver lng.LNGAgeingScenario
stream.EquilibriumStream stream.IronIonSaturationStream stream.NeqStream stream.ScalePotentialCheckStream
stream.Stream stream.VirtualStream neqsim.process.safety.release.IdealGasPipeDecompression
neqsim.process.safety.release.NonEquilibriumReleaseInventory neqsim.process.safety.release.RealGasPipeDecompression
neqsim.process.safety.release.ReleaseInventory
reservoir.AnnularLeakagePath reservoir.CementDegradationModel reservoir.InjectionConformanceMonitor
reservoir.MultiCompartmentReservoir reservoir.ReservoirCVDsim reservoir.ReservoirDiffLibsim
reservoir.ReservoirTPsim reservoir.SimpleReservoir reservoir.TubingPerformance
splitter.ComponentSplitter tank.VesselDepressurization util.Adjuster util.AntiSurgeCalculator
util.Calculator util.CompressorShaftCalculator util.FlowRateAdjuster util.FlowSetter util.GORfitter
util.MPFMfitter util.MoleFractionControllerUtil util.MultiVariableAdjuster util.NeqSimUnit
util.ProductionRateFitter util.Recycle util.SetPoint util.Setter util.SpreadsheetBlock
util.StreamSaturatorUtil util.StreamTransition util.UnisimCalculator util.PressureDrop
reactor.SulfurDepositionAnalyser reactor.IronSulfideOxidationSource
""".split()
)
ASSEMBLIES = set(
    """
adsorber.PSACascade compressor.CompressorTrain energy.CommittedEnergyGenerator energy.ThermalUtilitySource
energy.ThermalUtilityConsumer flare.network.FlareHeaderNetwork powergeneration.CombinedCycleSystem
powergeneration.OffshoreEnergySystem powergeneration.WindFarm powergeneration.gasturbine.PlatformPowerSystemUnit
reactor.MultiBurnerFiredHeater reactor.sulfurrecovery.SulfurRecoveryUnit reactor.sulfurrecovery.TailGasTreatmentUnit
refrigeration.RefrigerationSystem reservoir.WellSystem solidhandling.BioFeedstockPreparation
subsea.SubseaSeparationStation util.FuelGasSystem util.LubeOilSystem util.UtilityAirSystem
watertreatment.ProducedWaterTreatmentTrain
""".split()
)
INTERNAL = set(
    """
distillation.SimpleTray distillation.ReactiveTray distillation.VLSolidTray distillation.Condenser distillation.Reboiler
""".split()
)
MODEL = set(
    """
energy.EnergyConverter energy.LoadMappedEnergyConverter energy.PrimeMover expander.ExpanderOld
expander.MapTurboExpanderCompressor pipeline.VfpPipeline powergeneration.GasTurbineVendorPerformance
splitter.ComponentCaptureUnit
""".split()
)
# A physical rating/calculated load is useful, but cannot be reported as reverse sizing.
# Use exact method names to make a removed/renamed API fail the inventory check.
ADDITIONAL = {
    "neqsim.process.chemistry.equipment.InhibitorInjectionPoint": (
        "sizeMeteringPumpLitresPerHour",
        "pump volume rate and day tank usable volume; pump head, materials and turndown require a separate specification",
    ),
    "tank.MountainCavern": (
        "sizeForWorkingLiquidInventory",
        "working liquid inventory and level swing; excavation and geotechnical design require site data",
    ),
    "heatexchanger.MultiEffectEvaporator": (
        "sizeForEffectDuties",
        "per-effect thermal design duties, net temperature approaches and U; heating area only",
    ),
    "diffpressure.Orifice": (
        "sizeForDesignDifferential",
        "bore at design differential; check service and metering validity",
    ),
    "heatexchanger.Dryer": (
        "sizeHeatingSurface",
        "thermal surface from duty, U and effective temperature difference",
    ),
    "powergeneration.CombinedCycleSystem": (
        "autoSize",
        "component capacities and integrated rated power; use constituent package designs",
    ),
    "separator.Crystallizer": (
        "sizeForResidenceTime",
        "active volume from throughput and residence time; kinetics and internals require confirmation",
    ),
    "separator.LiquidLiquidExtractor": (
        "sizeContactStageVolume",
        "contacting volume from residence time, feed rate and fill",
    ),
    "separator.PressureFilter": (
        "sizeForFiltrateFlux",
        "active filter area at specified net filtrate flux; cake and cycling require test data",
    ),
    "separator.RotaryVacuumFilter": (
        "sizeForFiltrateFlux",
        "active filter area at specified net filtrate flux; drum and drive require vendor data",
    ),
    "separator.ScrewPress": (
        "sizeInletFlightDiameter",
        "inlet screw flight diameter at specified operating speed, geometry ratios and fill",
    ),
    "separator.SolidsCentrifuge": (
        "sizeEquivalentSettlingArea",
        "equivalent settling area at measured settling speed and capture efficiency",
    ),
    "absorber.SimpleAmineRegenerator": (
        "getReboilerDutyKW",
        "thermal load; column hydraulics require a stage basis",
    ),
    "compressor.MinimumFlowSpill": (
        "getSpillCoolingDuty",
        "bypass cooler duty; valve and cooler require individual design",
    ),
    "subsea.SubseaPowerCable": (
        "selectConductorArea",
        "conductor selection against current and voltage drop",
    ),
    "ejector.Ejector": (
        "getMechanicalDesign",
        "nozzle, mixing section and diffuser geometry from ejector operation",
    ),
    "powergeneration.gasturbine.GasTurbineUnit": (
        "selectInstalledUnitCount",
        "identical catalogue packages at the site rating and standby requirement",
    ),
    "subsea.SimpleFlowLine": ("getPipeline", "size the embedded AdiabaticTwoPhasePipe"),
    "splitter.BiogasUpgrader": (
        "getEnergyConsumptionKW",
        "specific-energy demand; upgrading technology and vendor sizing required",
    ),
    "separator.SolidsSeparator": (
        "getPowerConsumption",
        "generic split and specific power; select the separation mechanism",
    ),
    "solidhandling.BioFeedstockPreparation": (
        "getPowerKW",
        "preparation train power at feed rate",
    ),
    "powergeneration.SteamTurbine": (
        "autoSize",
        "shaft power rating at the design operating point",
    ),
    "powergeneration.HRSG": (
        "autoSize",
        "thermal duty rating at the design operating point",
    ),
    "absorber.H2SScavenger": (
        "calculateRequiredInjectionRate",
        "chemical injection rate only",
    ),
    "pipeline.twophasepipe.TransientPipe": (
        "getMechanicalDesignCalculator",
        "separate pipe design calculator",
    ),
    "util.LubeOilSystem": (
        "getReservoirTotalVolume",
        "console pump, lube reservoir and heat loads",
    ),
    "util.UtilityAirSystem": ("autoSize", "utility air package sizing"),
    "tank.VesselDepressurization": (
        "calculateRequiredOrificeDiameter",
        "blowdown restriction diameter",
    ),
    "subsea.MooringSystem": (
        "getRequiredAnchorCapacity",
        "line length, mass and required anchor capacity",
    ),
    "subsea.FloatingSubstructure": (
        "getSteelWeight",
        "hydrostatic and weight rating at supplied geometry",
    ),
    "distillation.ShortcutDistillationColumn": (
        "getActualNumberOfStages",
        "stage/reflux and duty estimates",
    ),
    "expander.Expander": (
        "getExpanderMechanicalDesign",
        "use expander-specific design",
    ),
    "expander.TurboExpanderCompressor": (
        "getTECMechanicalDesign",
        "coupled machine design",
    ),
    "distillation.Condenser": (
        "getDuty",
        "internal duty; parent column EquipmentList emits a separate condenser exchanger with utility U and MTD",
    ),
    "distillation.Reboiler": (
        "getDuty",
        "internal duty; parent column EquipmentList emits a separate reboiler exchanger with utility U and MTD",
    ),
    "powergeneration.GasTurbine": (
        "getTurbineMechanicalDesign",
        "turbine package design accessed directly or through its compressor-compatible adapter",
    ),
    "separator.Hydrocyclone": (
        "getMechanicalDesign",
        "liner and housing design using supplied liner ratings; qualify free gas and separation duty",
    ),
}


@dataclass
class JavaType:
    name: str
    package: str
    parents: list
    concrete: bool
    code: str
    methods: set


def source_types(root):
    """Read named top-level declarations and their imported or package-qualified parents."""
    types = {}
    for path in (root / "neqsim-process/src/main/java").rglob("*.java"):
        name = path.stem
        if name in {"package-info", "module-info"}:
            continue
        code = COMMENTS.sub(lambda m: m[1] or " ", path.read_text(encoding="utf-8"))
        declaration = re.search(
            r"^(?P<mods>(?:(?:public|abstract|final|strictfp)\s+)*)"
            r"(?P<kind>class|interface)\s+" + re.escape(name) + r"\b([^{};]*)\{",
            code,
            re.M,
        )
        if not declaration:
            continue
        package = re.search(r"\bpackage\s+([\w.]+);", code)[1]
        imports = {
            x.rsplit(".", 1)[-1]: x for x in re.findall(r"\bimport\s+([\w.]+);", code)
        }
        parents = re.findall(r"(?:extends|implements|,)\s*([\w.]+)", declaration[3])
        qualified = [
            p if "." in p else imports.get(p, package + "." + p) for p in parents
        ]
        types[package + "." + name] = JavaType(
            name,
            package,
            qualified,
            declaration["kind"] == "class" and "abstract" not in declaration["mods"],
            code,
            set(METHOD.findall(code)),
        )
    return types


def hierarchy(name, types):
    """Visit the Java class first, then its declared superclass and interfaces."""
    if name in types:
        yield name
        for parent in types[name].parents:
            yield from hierarchy(parent, types)


def scope_for(name):
    """Separate installed-unit candidates from models, internal elements and roll-ups."""
    if name in VIRTUAL:
        return "calculation"
    if (
        name.startswith(("network.", "neqsim.process.processmodel.processmodules."))
        or name in ASSEMBLIES
    ):
        return "assembly"
    if name.startswith("neqsim.process.processmodel.") or name in MODEL:
        return "representation"
    if name in INTERNAL:
        return "column internal"
    return "physical candidate"


def method_body(code, signature):
    """Extract a selected Java method body using balanced braces."""
    found = signature.search(code)
    if not found:
        return ""
    depth = 1
    for m in re.finditer(r"[{}]", code[found.end() :]):
        depth += 1 if m[0] == "{" else -1
        if not depth:
            return code[found.end() : found.end() + m.start()]
    raise ValueError("Unbalanced Java method")


def design_route(chain, types):
    """Resolve getter and initializer separately, including covariant/specialized constructors."""
    getter = next((k for k in chain if GET_DESIGN.search(types[k].code)), None)
    if not getter:
        return "", ""
    code = types[getter].code
    body = method_body(code, GET_DESIGN)
    initializer = re.compile(r"\bpublic\s+void\s+initMechanicalDesign\(\s*\)\s*\{")
    initialize = next(
        (
            method_body(types[k].code, initializer)
            for k in chain
            if initializer.search(types[k].code)
        ),
        "",
    )
    constructed = NEW_DESIGN.findall(body) or NEW_DESIGN.findall(initialize)
    short_name = (constructed[0] if constructed else GET_DESIGN.search(code)[1]).rsplit(
        ".", 1
    )[-1]
    return getter, short_name


def factory_names(types, candidates):
    """Model the name-only factory's constructor, enum and explicit string routing precedence."""
    code = types[PREFIX + "EquipmentFactory"].code
    imports = {
        x.rsplit(".", 1)[-1]: x for x in re.findall(r"\bimport\s+([\w.]+);", code)
    }
    named = {}
    for full in sorted(candidates):
        unit = types[full]
        constructor = rf"\bpublic\s+{unit.name}\s*\(\s*(?:final\s+)?String\s+\w+\s*\)"
        if full.startswith(PREFIX) and re.search(constructor, unit.code):
            named.setdefault(unit.name, full)
    enum_routes = {}
    for cases, target in re.findall(r"((?:case \w+:\s*)+)return new (\w+)\(", code):
        for alias in re.findall(r"case (\w+):", cases):
            enum_routes[alias] = imports[target]
    # Explicit String cases can redirect a discoverable name (e.g. Pipeline -> AdiabaticPipe).
    canonical = {**named, **enum_routes}
    routes = defaultdict(set)
    for cases, enum in re.findall(
        r'((?:case "[^"]+":\s*)+)return createEquipment\(name, EquipmentEnum\.(\w+)\)',
        code,
    ):
        for spelling in re.findall(r'case "([^"]+)":', cases):
            if enum in enum_routes:
                routes[spelling.lower()].add(enum_routes[enum])
    result = defaultdict(list)
    for name, target in sorted(canonical.items()):
        actual = routes.get(name.lower(), {target})
        if len(actual) != 1:
            raise ValueError(f"Ambiguous factory mapping for {name}")
        result[next(iter(actual))].append(name)
    return result


def inventory(root=ROOT):
    """Generate one row for each concrete implementation of ProcessEquipmentInterface."""
    types = source_types(root)
    candidates = {k: list(hierarchy(k, types)) for k, t in types.items() if t.concrete}
    candidates = {k: chain for k, chain in candidates.items() if INTERFACE in chain}
    names = factory_names(types, candidates)
    rows = []
    for k, chain in sorted(candidates.items()):
        name = k.removeprefix(PREFIX)
        scope = scope_for(name)
        owner, design = design_route(chain, types)
        extra = []
        note = ""
        methods = set().union(*(types[c].methods for c in chain))
        if name in ADDITIONAL:
            method, note = ADDITIONAL[name]
            if method not in methods:
                raise ValueError(f"Review the stale sizing reference {k}#{method}")
            extra.append(method)
        if "selectInputPowerRatingW" in methods:
            extra.append("selectInputPowerRatingW")
        if "getRequiredInputPowerForOutput" in methods:
            extra.append("getRequiredInputPowerForOutput")
            if not note:
                note = "input power requirement; catalogue rating and construction are separate"
        extra.extend(
            sorted(
                m
                for m in methods
                if (m == "autoSize" or re.fullmatch(r"size[A-Z]\w*", m))
                and m not in extra
            )
        )
        if scope in {"calculation", "column internal", "representation"}:
            coverage = "scope-specific"
        elif design and design != "MechanicalDesign":
            coverage = (
                "direct design dispatch" if owner == k else "inherited design dispatch"
            )
        elif extra:
            coverage = "separate engineering route"
        elif scope == "assembly":
            coverage = "assess constituent units"
        else:
            coverage = "no equipment-specific route identified"
        rows.append(
            dict(
                zip(
                    FIELDS,
                    (
                        k,
                        "|".join(names[k]),
                        scope,
                        owner,
                        design,
                        "|".join(extra),
                        coverage,
                        note,
                    ),
                )
            )
        )
    return rows


def csv_text(rows):
    """Return a portable CSV with a stable column and row order."""
    result = io.StringIO()
    writer = csv.DictWriter(result, FIELDS, lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    return result.getvalue()


def nonphysical_text(rows):
    """Allowlist confirmed computation-only units for generic mechanical dispatch."""
    return "".join(
        r["equipment_class"] + "\n"
        for r in rows
        if r["scope"] == "calculation"
        and r["design_type"] == "MechanicalDesign"
        and not r["additional_route"]
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check", action="store_true", help="fail if the checked-in inventory is stale"
    )
    parser.add_argument("--output", type=Path, default=ROOT / OUTPUT)
    parser.add_argument("--nonphysical", type=Path, default=ROOT / NONPHYSICAL)
    args = parser.parse_args()
    rows = inventory()
    for path, data in [
        (args.output, csv_text(rows)),
        (args.nonphysical, nonphysical_text(rows)),
    ]:
        if args.check:
            if not path.exists() or path.read_text(encoding="utf-8") != data:
                raise SystemExit(
                    f"{path.name} changed. Regenerate and review the changed rows."
                )
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(data, encoding="utf-8")
    print(
        f"{len(rows)} concrete equipment types; "
        f"{sum(len(r['factory_names'].split('|')) for r in rows if r['factory_names'])} canonical factory names"
    )
    for label, count in sorted(Counter(r["coverage"] for r in rows).items()):
        print(f"  {count:3d}  {label}")


if __name__ == "__main__":
    main()
