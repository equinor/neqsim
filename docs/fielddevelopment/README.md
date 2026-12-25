---
title: Field Development Framework Documentation
description: Field-development documentation for digital field twins spanning exploration through decommissioning.
---

This folder documents NeqSim's field-development screening and integration capabilities from concept selection through late life. The APIs combine reservoir assumptions, facility screening, process-model generation, host-capacity checks, economics, emissions, and reservoir-simulator handoffs.

The high-level helpers are screening tools. They do not by themselves provide a calibrated reservoir model, a design-grade well model, or an independently reviewed cost estimate. Preserve the engineering basis, units, fluid characterization, uncertainty, and validation evidence when moving a concept into detailed design.

---

See [Well and SURF Network Integration](SURF_NETWORK_INTEGRATION) for the current capability audit, edge-local Beggs-Brill/two-fluid selection and remaining campaign qualification.

Completion-to-facility sand screening now has one canonical handoff:
[Sand from well screens to plant piping](../process/pipeline-sand-transport). It maps measured screen retention into size-binned downstream mass rates, then advances one opt-in study per grain class and pipe over solved hydraulics. Completed-pig receiver mass remains a separate ledger. This is a separate sensitivity and ledger workflow, not a screen-design or resolved-pigging qualification; keep it outside thermodynamic fluid composition and field-network pressure/flow closure.

## Overview Documents

| Document | Description |
|----------|-------------|
| [DIGITAL_FIELD_TWIN.md](DIGITAL_FIELD_TWIN) | **Start here!** Architecture showing how NeqSim integrates all lifecycle phases |
| [MATHEMATICAL_REFERENCE.md](MATHEMATICAL_REFERENCE) | Mathematical foundations for all calculations (EoS, economics, flow) |
| [API_GUIDE.md](API_GUIDE) | Source-anchored concept, screening-KPI, option-ranking, unit, and engineering-boundary guide |
| [DECISION_ENGINE_WORKFLOWS.md](DECISION_ENGINE_WORKFLOWS) | Decision-engine workflows for tiebacks, greenfield concepts, portfolios, process coupling, reservoir exports, and report-ready tables |
| [HOST_TIE_IN_CAPACITY.md](HOST_TIE_IN_CAPACITY) | Host capacity, holdback, process-equipment bottlenecks, and debottleneck decisions for brownfield tiebacks |
| [INTEGRATED_PRODUCTION_MODELLING.md](INTEGRATED_PRODUCTION_MODELLING) | **Reservoir-to-market IPM** &mdash; reservoir drives, well deliverability curves, network solver, gas-lift allocation, well-test matching, artificial-lift pumps, and choke optimisation (GAP/PROSPER/MBAL + Pipesim style) |
| [OLGA_WELL_GENKEY_EXPORT.md](OLGA_WELL_GENKEY_EXPORT) | Auditable OLGA well GENKEY fragment from inflow and trajectory data, with synthetic-screening provenance, non-fabrication boundaries, and an executable Java 17 example |
| [HYBRID_RESERVOIR_NETWORK_MODEL.md](HYBRID_RESERVOIR_NETWORK_MODEL) | Production profiles and network what-ifs from Eclipse or OPM Flow results: reservoir state against cumulative production, well rates from inflow, lift curves and network back-pressure, three fidelity modes, measured accuracy against OPM Flow |
| [FIELD_LIFECYCLE_SIMULATION.md](FIELD_LIFECYCLE_SIMULATION) | Time-marching field and area concepts with multi-host routing, facility sizing, product specifications, NPV and break-even |
| [WELL_PLANNING_PHYSICS.md](WELL_PLANNING_PHYSICS) | Screening well-planning physics: wellbore temperature, drift-flux tubing, gas-condensate inflow, APB and tubing movement, hydrate-inhibitor treatment, injector hydraulics, nodal analysis |

---

## Model Continuity and Integration Boundaries

NeqSim can preserve thermodynamic consistency across a workflow when the caller explicitly passes or clones the same calibrated `SystemInterface`. The field-development convenience classes do not automatically propagate a tuned fluid through every calculation.

### PVT to process

Create and calibrate the fluid first, then pass a clone to each inlet `Stream`. A generated model from `ConceptToProcessLinker` instead creates a representative SRK screening fluid from the `FieldConcept` inputs. Replace that generated fluid or build the detailed `ProcessSystem` explicitly when tuned PVT behavior is required.

### Reservoir to facilities

`ReservoirCouplingExporter.generateVfpProd(String, SystemInterface, int)` accepts a fluid object and produces Eclipse-style VFP keywords. The current implementation uses a screening hydrostatic/friction correlation; it is not a full wellbore or compositional-flow calculation. Configure the export format with `setFormat(ExportFormat)`, retrieve text with `getEclipseKeywords()`, and write it with `exportToFile(String)`. Validate design work against a qualified well and flowline model.

### Technical screening to economics

`ConceptEvaluator.evaluate(FieldConcept)` auto-generates a facility configuration and combines simplified production, flow-assurance, safety, emissions, and economics screeners. Treat the resulting KPIs as comparative concept-screening evidence, not as project sanction or design certification.

---

## Horner Pressure-Buildup Screening

Merged correction [#4829](https://github.com/equinor/neqsim/pull/4829) makes
`TransientWellModel.calculateBuildup(double)` consistent with the same
line-source solution used for drawdown. For an infinite-acting reservoir, the
Horner slope in bar per log cycle is

$m=rac{2.303q_rmu}{4pi kh},$

where `q_r` is the reservoir-condition rate in m³/s, `mu` is viscosity in
Pa·s, `k` is permeability in m², and `h` is formation thickness in metres.
The extrapolated pressure is

$P^*=p_{ws}(Delta t)+mlog_{10}left(rac{t_p+Delta t}{Delta t}
ight).$

The result reports `permeabilityFromSlope` in mD,
`skinFromIntercept` from the one-hour intercept, `extrapolatedPressure` in
bara, and `hornerSlope` in bar/log cycle. The input rate remains Sm³/day;
`formationVolumeFactor` converts it to reservoir volume.

The following Java 17 program reproduces the corrected synthetic control. The
documentation regression suite compiles and executes this exact marked source.

<!-- field-development-horner-example: buildup-screening -->
```java
import neqsim.process.fielddevelopment.reservoir.TransientWellModel;
import neqsim.process.fielddevelopment.reservoir.TransientWellModel.BuildupResult;

public final class TransientWellHornerExample {
  private TransientWellHornerExample() {}

  public static void main(String[] args) {
    TransientWellModel well = new TransientWellModel();
    well.setReservoirPressure(300.0, "bara");
    well.setPermeability(100.0, "mD");
    well.setFormationThickness(20.0, "m");
    well.setPorosity(0.20);
    well.setTotalCompressibility(1.5e-4, "1/bar");
    well.setFluidViscosity(2.0, "cP");
    well.setWellboreRadius(0.1, "m");
    well.setSkinFactor(2.0);
    well.setFormationVolumeFactor(1.2);
    well.setDrainageRadius(500.0, "m");

    well.addRateChange(0.0, 100.0);
    well.addRateChange(1000.0, 0.0);

    BuildupResult result = well.calculateBuildup(10.0);
    requireNear("permeability", 100.0, result.permeabilityFromSlope, 1.0);
    requireNear("skin", 2.0, result.skinFromIntercept, 0.1);
    requireNear("P*", 300.0, result.extrapolatedPressure, 0.05);
    if (!(result.hornerSlope > 0.0
        && result.extrapolatedPressure > result.shutInPressure)) {
      throw new IllegalStateException("Invalid Horner pressure ordering");
    }
  }

  private static void requireNear(
      String name, double expected, double actual, double tolerance) {
    if (!Double.isFinite(actual) || Math.abs(actual - expected) > tolerance) {
      throw new IllegalStateException(
          name + " expected " + expected + " +/- " + tolerance + " but was " + actual);
    }
  }
}
```

This is a deterministic line-source screening check, not a replacement for
well-test data conditioning, diagnostic-plot selection, boundary-model
selection, pressure-gauge quality control, uncertainty analysis, or independent
reservoir-engineering interpretation.

The example has the default boundary type `INFINITE`. With `setBoundaryType`,
`NO_FLOW` gives a closed reservoir that loses pressure as it is emptied, and
`CONSTANT_PRESSURE` gives steady flow from the drainage radius. The equations
and limits are in [Mathematical reference, section 2.4](MATHEMATICAL_REFERENCE.md#24-transientwellmodel-equations).

## Package Structure

```
neqsim.process.fielddevelopment/
├── concept/           # Core data structures (FieldConcept, ReservoirInput, etc.)
│   ├── GreenfieldConceptFactory
│   └── DevelopmentCaseTemplate
├── economics/         # NPV, tax, portfolio optimization
│   ├── CashFlowEngine
│   ├── NorwegianTaxModel
│   └── PortfolioOptimizer
├── evaluation/        # Decision support
│   ├── ConceptEvaluator
│   ├── DevelopmentOptionRanker
│   └── MonteCarloRunner
├── facility/          # Process generation
│   ├── ConceptToProcessLinker
│   └── FacilityBuilder
├── lifecycle/         # Executable reservoir-to-market lifetime and area concepts
│   ├── AreaDevelopmentPortfolio
│   ├── FieldLifecycleSimulator
│   ├── FieldLifecycleModel (ProcessSystem/ProcessModel + existing SURF)
│   ├── FacilityLifecycleStrategy
│   ├── FacilityCapacityAllocator
│   ├── FacilityModificationPlanner
│   ├── FieldProductSpecifications
│   └── NorwegianOilFieldCase (greenfield + multi-host area portfolio)
├── network/           # Pipeline network
│   ├── MultiphaseFlowIntegrator
│   └── NetworkSolver
├── reservoir/         # Reservoir coupling
│   ├── ReservoirCouplingExporter
│   └── TransientWellModel
├── screening/         # Technical screening
│   ├── FlowAssuranceScreener
│   ├── ArtificialLiftScreener
│   └── EmissionsTracker
├── subsea/            # Subsea systems
│   └── SubseaProductionSystem
└── tieback/           # Tieback analysis
    ├── TiebackAnalyzer
    ├── HostFacility
    └── capacity/      # Host tie-in capacity and holdback planning
        ├── TieInCapacityPlanner
        ├── ProductionProfileSeries
        └── HostTieInPoint
```

---

## Executable Screening Workflow

The following Java 17 program exercises the current public APIs for concept evaluation, option ranking, host-capacity holdback, process generation, reservoir export, and SURF cost screening. It validates key results before logging them. Replace the illustrative assumptions and screening correlations with project data and independently reviewed models before using the results for an engineering decision.

The documentation regression suite extracts, compiles, and executes this exact marked source so the public workflow cannot drift from the current API.

<!-- field-development-overview-example: screening-workflow -->
```java
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.fielddevelopment.concept.DevelopmentCaseTemplate;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.GreenfieldConceptFactory;
import neqsim.process.fielddevelopment.evaluation.ConceptEvaluator;
import neqsim.process.fielddevelopment.evaluation.ConceptKPIs;
import neqsim.process.fielddevelopment.evaluation.DevelopmentOptionRanker;
import neqsim.process.fielddevelopment.evaluation.DevelopmentOptionRanker.Criterion;
import neqsim.process.fielddevelopment.evaluation.DevelopmentOptionRanker.DevelopmentOption;
import neqsim.process.fielddevelopment.evaluation.DevelopmentOptionRanker.RankingResult;
import neqsim.process.fielddevelopment.facility.ConceptToProcessLinker;
import neqsim.process.fielddevelopment.facility.ConceptToProcessLinker.FidelityLevel;
import neqsim.process.fielddevelopment.reservoir.ReservoirCouplingExporter;
import neqsim.process.fielddevelopment.reservoir.ReservoirCouplingExporter.ExportFormat;
import neqsim.process.fielddevelopment.reservoir.ReservoirCouplingExporter.VfpTable;
import neqsim.process.fielddevelopment.tieback.HostFacility;
import neqsim.process.fielddevelopment.tieback.capacity.CapacityAllocationPolicy;
import neqsim.process.fielddevelopment.tieback.capacity.HoldbackPolicy;
import neqsim.process.fielddevelopment.tieback.capacity.ProductionProfileSeries;
import neqsim.process.fielddevelopment.tieback.capacity.TieInCapacityPlanner;
import neqsim.process.fielddevelopment.tieback.capacity.TieInCapacityResult;
import neqsim.process.mechanicaldesign.subsea.SubseaCostEstimator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class FieldDevelopmentOverviewExample {
  private static final Logger logger =
      LogManager.getLogger(FieldDevelopmentOverviewExample.class);

  private FieldDevelopmentOverviewExample() {}

  public static void main(String[] args) throws Exception {
    FieldConcept concept =
        FieldConcept.gasTieback("Demo gas tieback", 30.0, 2, 0.8);
    ConceptKPIs kpis = new ConceptEvaluator().evaluate(concept);

    DevelopmentCaseTemplate tieback =
        GreenfieldConceptFactory.subseaTieback("Book tieback");
    DevelopmentCaseTemplate fpso =
        GreenfieldConceptFactory.standaloneFpso("Book FPSO");

    DevelopmentOptionRanker ranker = new DevelopmentOptionRanker();
    DevelopmentOption fpsoOption = ranker.addOption("FPSO");
    fpsoOption.setScore(Criterion.NPV, 1200.0);
    fpsoOption.setScore(Criterion.CO2_INTENSITY, 12.0);
    DevelopmentOption tiebackOption = ranker.addOption("Tieback");
    tiebackOption.setScore(Criterion.NPV, 650.0);
    tiebackOption.setScore(Criterion.CO2_INTENSITY, 7.0);
    RankingResult ranking = ranker.rank();

    HostFacility host =
        HostFacility.builder("Brownfield host").gasCapacity(10.0).build();
    ProductionProfileSeries base =
        new ProductionProfileSeries("base")
            .addPeriod(2028, 7.0, 0.0, 0.0, 0.0);
    ProductionProfileSeries satellite =
        new ProductionProfileSeries("satellite")
            .addPeriod(2028, 4.0, 0.0, 0.0, 0.0);
    TieInCapacityResult capacity =
        new TieInCapacityPlanner(host)
            .setHostProductionProfile(base)
            .setSatelliteProductionProfile(satellite)
            .setAllocationPolicy(CapacityAllocationPolicy.BASE_FIRST)
            .setHoldbackPolicy(HoldbackPolicy.DEFER_TO_LATER_YEARS)
            .run();

    ConceptToProcessLinker linker = new ConceptToProcessLinker();
    ProcessSystem process =
        linker.generateProcessSystem(concept, FidelityLevel.CONCEPT);
    process.run();
    double powerMW = linker.getTotalPowerMW(process);

    SystemInterface baseFluid = new SystemSrkEos(358.15, 250.0);
    baseFluid.addComponent("methane", 0.85);
    baseFluid.addComponent("ethane", 0.08);
    baseFluid.addComponent("propane", 0.04);
    baseFluid.addComponent("n-butane", 0.02);
    baseFluid.addComponent("CO2", 0.01);
    baseFluid.setMixingRule("classic");

    ReservoirCouplingExporter exporter =
        new ReservoirCouplingExporter(process);
    exporter.setFormat(ExportFormat.ECLIPSE_100);
    exporter.setPressureRange(40.0, 60.0, 2);
    exporter.setRateRange(500.0, 1000.0, 2);
    exporter.setWctRange(0.0, 0.5, 2);
    exporter.setGorRange(100.0, 300.0, 2);
    VfpTable vfp = exporter.generateVfpProd("PROD-A1", baseFluid, 1);
    String eclipseKeywords = exporter.getEclipseKeywords();

    Path output = Files.createTempFile("neqsim-vfp-", ".inc");
    try {
      exporter.exportToFile(output.toString());

      SubseaCostEstimator cost =
          new SubseaCostEstimator(SubseaCostEstimator.Region.NORWAY);
      cost.calculateTreeCost(10000.0, 7.0, 380.0, true, false);
      double treeCostUSD = cost.getTotalCost();
      cost.calculateManifoldCost(6, 80.0, 380.0, true);
      double manifoldCostUSD = cost.getTotalCost();
      cost.calculateUmbilicalCost(48.0, 4, 3, 2, 380.0, false);
      double umbilicalCostUSD = cost.getTotalCost();
      cost.calculateFlexiblePipeCost(1200.0, 8.0, 380.0, true, true);
      double riserCostUSD = cost.getTotalCost();

      if (kpis.getTotalCapexMUSD() <= 0.0
          || tieback.getFacilityConfig() == null
          || fpso.getFacilityConfig() == null
          || ranking.getRankedOptions().isEmpty()
          || !capacity.hasHoldback()
          || process.size() < 2
          || powerMW < 0.0
          || vfp.getBhpValues()[0][0][0][0][0]
              <= vfp.getThpValues()[0]
          || !eclipseKeywords.contains("VFPPROD")
          || Files.size(output) == 0L
          || treeCostUSD <= 0.0
          || manifoldCostUSD <= 0.0
          || umbilicalCostUSD <= 0.0
          || riserCostUSD <= 0.0) {
        throw new IllegalStateException(
            "Field-development screening validation failed");
      }

      logger.info(
          "Concept {}: CAPEX {} MUSD, field life {} years, "
              + "recovery {}%, CO2 intensity {} kg/boe",
          concept.getName(),
          kpis.getTotalCapexMUSD(),
          kpis.getFieldLifeYears(),
          kpis.getEstimatedRecoveryPercent(),
          kpis.getCo2IntensityKgPerBoe());
      logger.info(
          "Recommended option {}, held-back gas {} MSm3, "
              + "process power {} MW, VFP file {}",
          ranking.getBestOption().getName(),
          capacity.getTotalHeldBackGasMSm3(),
          powerMW,
          output);
      logger.info(
          "Screening costs (USD): tree {}, manifold {}, "
              + "umbilical {}, flexible riser {}",
          treeCostUSD,
          manifoldCostUSD,
          umbilicalCostUSD,
          riserCostUSD);
    } finally {
      Files.deleteIfExists(output);
    }
  }
}
```

Expected checks are qualitative rather than fixed output snapshots: positive screening CAPEX and costs, populated templates and ranking, detected host holdback, a runnable generated process, a VFP bottom-hole pressure above tubing-head pressure, and a non-empty Eclipse keyword file. Results depend on the assumptions and should be reported with their units and screening limitations.

---

## SURF Equipment Classes

NeqSim provides screening and mechanical-design helpers for SURF (Subsea, Umbilical, Riser, Flowline) equipment in `neqsim.process.equipment.subsea`:

| Class | Description |
|-------|-------------|
| `SubseaTree` | Christmas tree for well control (horizontal/vertical) |
| `SubseaManifold` | Production/test/injection routing with well slots |
| `PLET` | Pipeline End Termination structures |
| `PLEM` | Pipeline End Manifold with multiple connections |
| `SubseaJumper` | Rigid or flexible inter-equipment connections |
| `Umbilical` | Control, power, and chemical injection lines |
| `FlexiblePipe` | Dynamic risers and static flowlines |
| `SubseaBooster` | Multiphase pumps and wet gas compressors |

Depending on the equipment type, the mechanical-design helper can provide:

- screening wall-thickness and structural calculations;
- standard-oriented checks that still require project verification;
- regionalized screening-cost estimates;
- bill-of-material and JSON-report outputs.

See [SURF Subsea Equipment Guide](../process/SURF_SUBSEA_EQUIPMENT) for detailed documentation.

---

## Related Documentation

| Topic | Document |
|-------|----------|
| Integrated Field Lifecycle Simulation | [FIELD_LIFECYCLE_SIMULATION.md](FIELD_LIFECYCLE_SIMULATION) — detailed wells/SURF/process lifetime, multi-host area routing, product specifications, bottlenecks, NPV and break-even |
| SURF Subsea Equipment | [SURF_SUBSEA_EQUIPMENT.md](../process/SURF_SUBSEA_EQUIPMENT) |
| SURF Line-Design Optimization | [SURF_LINE_DESIGN_OPTIMIZATION.md](SURF_LINE_DESIGN_OPTIMIZATION) — uniform and route-profiled thermal alternatives on the canonical network edge |
| Published Arrival-Temperature Acceptance | [PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE.md](PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE) — open buried-pipeline comparator for steady thermal length scaling |
| Late-Life Operations | [LATE_LIFE_OPERATIONS.md](LATE_LIFE_OPERATIONS) |
| Field Development Strategy | [FIELD_DEVELOPMENT_STRATEGY.md](FIELD_DEVELOPMENT_STRATEGY) |
| Integrated Framework | [INTEGRATED_FIELD_DEVELOPMENT_FRAMEWORK.md](INTEGRATED_FIELD_DEVELOPMENT_FRAMEWORK) |
| Decision Engine Workflows | [DECISION_ENGINE_WORKFLOWS.md](DECISION_ENGINE_WORKFLOWS) |
| **Multi-Scenario Production Optimization** | [MULTI_SCENARIO_PRODUCTION_OPTIMIZATION.md](MULTI_SCENARIO_PRODUCTION_OPTIMIZATION) |

---

## Executable Notebook Examples

The following developer notebooks import NeqSim Java classes from the workspace through `devtools/neqsim_dev_setup.py`, making them suitable for unreleased field-development APIs:

| Notebook | Description |
|----------|-------------|
| [field_development_decision_engine.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/field_development_decision_engine.ipynb) | Standardized concept templates, lifecycle emissions, MCDA ranking, portfolio optimization, and report-ready tables |
| [field_development_process_reservoir_coupling.ipynb](https://github.com/equinor/neqsim/blob/master/examples/notebooks/field_development_process_reservoir_coupling.ipynb) | Tieback route networks, multi-well gathering allocation, concept-to-process linking, and VFP/schedule export |

---

## See Also

- [Process Simulation Guide](../wiki/process_simulation)
- [Thermodynamic Models](../thermo/thermodynamic_models)
- [Economics Module](../process/economics/)
- [Reference Manual Index](../REFERENCE_MANUAL_INDEX)

---

## AI Agent & Skills

Use `@field-development` in VS Code Copilot Chat for AI-assisted field development workflows.
This agent automatically loads the following skills:

| Skill | Scope |
|-------|-------|
| `neqsim-field-development` | Lifecycle workflows, concept selection, reservoir/well/facility APIs |
| `neqsim-field-economics` | NPV, IRR, cash flow, tax regimes (Norwegian NCS, UK), cost estimation |
| `neqsim-subsea-and-wells` | Subsea systems, casing design (API 5C3), SURF costs, tieback analysis |
| `neqsim-production-optimization` | Decline curves, bottleneck analysis, gas lift, IOR/EOR screening |

See [AI Agents Reference](../integration/ai_agents_reference) for the full catalog.
