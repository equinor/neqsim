---
name: neqsim-field-development
description: "Field development workflows, concept selection, and integrated project evaluation using NeqSim. USE WHEN: performing field development studies, concept screening, tieback analysis, production forecasting, or integrated field planning. Covers the full lifecycle from discovery through operations with NeqSim's field development classes."
last_verified: "2026-12-31"
---

# NeqSim Field Development Skill

Comprehensive reference for oil & gas field development using NeqSim's field
development framework. Covers the full lifecycle from discovery through
decommissioning, with emphasis on concept selection, production forecasting,
economics, and risk assessment.

---

## Field Development Lifecycle (Decision Gates)

| Phase | Decision Gate | Fidelity | Accuracy | NeqSim Focus |
|-------|--------------|----------|----------|--------------|
| Discovery | — | SCREENING | ±50% | Volumetrics, PVT lab, analogs |
| Feasibility | DG1 | SCREENING | ±50% | Flow assurance screening, cost correlations, Arps decline |
| Concept Select | DG2 | CONCEPTUAL | ±30% | EOS tuning, IPR/VLP, process simulation, concept ranking |
| FEED | DG3/DG4 | DETAILED | ±20% | Full process model, reservoir coupling, Monte Carlo NPV |
| Operations | — | DETAILED | ±10% | History matching, debottlenecking, optimization |
| Late Life | — | DETAILED | ±20% | IOR/EOR, recompletion, decommissioning cost |

### Gate Packages: Verdict Versus Full Deliverable Set

- **A gate verdict is not a gate package.** A readiness verdict (ready/review/not_ready) answers
  "can we go to the gate". A full package answers "here is every product the gate requires, with
  an owner and a status". When the user asks to "deliver according to DG1" (or any gate), build a
  product register: one row per required product, a status from a fixed taxonomy (Evidenced /
  Partly evidenced / Draft for review / Owner action / Not applicable - confirm), the evidence
  path and the owning role. Never label the result as gate approval; the readiness label stays
  at most "ready for owner review".
- **Build a concept long list before capacity sizing.** Development concepts (FPSO, tie-back,
  subsea-to-shore, phased, joint development) are different from capacity variants of one concept
  (e.g. 100/150/180 kbbl/d). Screen the long list first, record why concepts are dropped, then size
  the kept concepts. Capacity variants alone do not satisfy a concept-screening product.
- **StudyClass is not an AACE class or gate status.** A screening study class (A/B/C) says how
  deep the work went; the cost estimate carries its own AACE class (5 to 1); the gate carries its
  own readiness. Report all three separately. NeqSim `StudyClass` letters also run opposite to
  company estimate classes (Equinor GL0430 / WR1244: A at DG0, B feasibility at DG1, C concept
  study at DG2, D FEED at DG3). A company "C-study" uses `facilities-study-agent` and skill
  `enterprise-facilities-study-class` (energy-project-agents). They give the per-discipline
  WR1244/WR1245 requirements and the earlier-study basis, which the study either builds on or
  produces itself.
- **Placeholder sources stay placeholders.** Fiscal, tariff or price inputs marked as examples
  must be labelled as such in the package and listed as owner actions.
- Company gate product lists and governance live in enterprise skills (for Equinor:
  `enterprise-field-development-decision-gate`, `gate_package.py`); keep them out of this repo.

### Workflow Orchestration

```java
FieldConcept tieback = FieldConcept.builder("Subsea tie-back")
    .reservoir(ReservoirInput.gasCondensate()
        .resourceEstimate(30.0, "GSm3")          // in place
        .recoveryFactor(0.65)
        .reservoirPressure(350.0)                // bara
        .reservoirTemperature(95.0).build())     // °C
    .wells(WellsInput.builder().producerCount(4).ratePerWell(1.5, "MSm3/d").build())
    .infrastructure(InfrastructureInput.builder()
        .processingLocation(InfrastructureInput.ProcessingLocation.HOST_PLATFORM)
        .tiebackLength(25.0).waterDepth(350.0).build())  // km, m
    .build();

FieldDevelopmentWorkflow workflow = new FieldDevelopmentWorkflow("Field Name", tieback)
    .setFidelityLevel(FidelityLevel.SCREENING)
    .setCountryCode("NO")
    .setPrices(75.0, 0.30, 0.02)                 // oil USD/bbl, gas USD/Sm3, gas tariff USD/Sm3
    .setProductionTiming(2030, 20, 5.0, 0.12);   // first year, years, plateau years, decline per year

WorkflowResult result = workflow.run();
System.out.println(result.getSummary());         // read the notes: what limits production, what is not sold
```

- `result.gasProfile` (Sm3) and `result.oilProfile` (bbl) are volumes **per year**. Never multiply them with 365.
- Production stops at the recoverable volume: `resourceEstimate` x `recoveryFactor`. Give the volume that belongs to
  the field. The builder has a default of 25 GSm3.
- The well rate of an oil concept is oil, and the gas follows from the gas-oil ratio. That gas is sold unless the export
  type is `STABILIZED_OIL`. Condensate from a gas concept is not included.
- The investment is 77 % two years before start and 23 % the year before. Change it with `setInvestmentShares`.
- `DETAILED` with `setReservoir` and `addWell` depletes the `SimpleReservoir`, so the rates follow its pressure. The
  plateau, the decline rate and the recovery factor are then not used.

### Key Result Classes

| Class | Key Fields |
|-------|-----------|
| `WorkflowResult` | npv (MUSD), irr (0-1), paybackYears, breakevenGasPrice, breakevenOilPrice, gasProfile, oilProfile, notes, economicsReport, cashFlowResult, totalPowerMW, co2IntensityKgPerBoe |
| `ConceptKPIs` | Scores and key figures from `ConceptEvaluator` |
| `CashFlowResult` | Year-by-year revenue, opex, capex, tax, net_cash_flow, cumulative_dcf |

---

## Concept Selection (Multi-Concept Comparison)

### Define Concepts

```java
// Concept 1: the tie-back above. Concept 2: a new platform with the same reservoir and more wells
FieldConcept platform = FieldConcept.builder("New platform")
    .reservoir(tieback.getReservoir())
    .wells(WellsInput.builder().producerCount(6).ratePerWell(1.5, "MSm3/d").build())
    .infrastructure(InfrastructureInput.builder()
        .processingLocation(InfrastructureInput.ProcessingLocation.PLATFORM).waterDepth(350.0).build())
    .build();
```

### Compare Concepts by Value

```java
List<FieldDevelopmentWorkflow> cases = new ArrayList<>();
for (FieldConcept concept : Arrays.asList(tieback, platform)) {
  cases.add(new FieldDevelopmentWorkflow(concept.getName(), concept)
      .setPrices(75.0, 0.30, 0.02).setProductionTiming(2030, 20, 5.0, 0.12));
}
System.out.println(FieldDevelopmentWorkflow.generateComparisonReport(cases));
```

`BatchConceptRunner` gives scores for value, technology and emissions. Give it prices, so that the economic score uses net
present value before tax: `new BatchConceptRunner(new ConceptEvaluator().setPrices(0.30, 75.0))` (USD/Sm3 gas, USD/bbl
oil). Without prices the score uses cost per produced barrel of oil equivalent. Concepts without wells, rate or volume
are not ranked, see `getNotRankedResults()`. For a decision, compare after-tax values from `FieldDevelopmentWorkflow`.

### Physically Coupled Lifetime Comparison

Use `process.fielddevelopment.lifecycle` after rapid screening when reservoir pressure, well/SURF hydraulics,
processing capacity, gas injection and economics must share one time-dependent state:

```java
FieldLifecycleEvaluator evaluator = new FieldLifecycleEvaluator();
List<FieldLifecycleResult> ranked = evaluator.evaluateAll(
    NorwegianOilFieldCase.createDevelopmentPortfolio());
```

`FieldLifecycleModel` accepts a user-built `ProcessSystem` or a complete multi-area `ProcessModel`, so screening
concepts can be refined without replacing the lifecycle/economic interface. Use
`existingSurfAndFacility(...)` when the new field enters a shared existing SURF area before a host facility; wire the
areas with shared streams and map host feeds at their actual subsea or topsides entry points. Whole-model execution,
power, sizing and `area::equipment` bottlenecks then include both SURF and processing. Each concept must own an
independent mutable reservoir/process model.
Use `FacilityLifecycleStrategy.greenfield(...)` to auto-size a new detailed processing facility from design cases. Use
`FacilityLifecycleStrategy.tieback(...)` with the existing `HostFacility`, `ProductionProfileSeries`,
`CapacityAllocationPolicy`, and `HoldbackPolicy` types for a producing-host tieback. Connect the model's optional host
oil/gas/water feeds to the real shared process so annual `FieldLifecycleResult` records host load, admitted satellite
rate, deliberate holdback, capacity-deferred oil, operating and requested utilization, and their primary bottlenecks.
Set `FieldLifecycleModel.setProductionPotentialProvider(...)` when a detailed NeqSim well/network model or imported
reservoir schedule should replace the reference aggregate PI/water-cut potential calculation.

Use `AreaDevelopmentPortfolio` when one discovery can be routed to several independently modeled producing assets or
to a new facility. Add one `AreaDevelopmentOption` per host/tieback route or greenfield alternative, then use
`AreaDevelopmentEvaluator` to compare route identity, NPV, break-even, recovery, deferment, utilization, bottlenecks
and specification compliance. Each option must own its reservoir, SURF and mutable process state.

Attach `FieldProductSpecifications` to each configuration to check live export-gas CO2/H2S/O2, ISO 6976 GCV/Wobbe,
dew points, stabilized-oil RVP/BS&W and treated-water oil-in-water. The built-in evaluator uses NeqSim stream
analysers and standards; connect
`FieldProductQualityProvider` where a real facility has a dedicated water-treatment or online-analyser model. Choose
`REPORT_ONLY` for diagnostics or `REJECT_OPTION` to exclude non-compliant options from the area recommendation.

For brownfield studies, preserve actual equipment limits (`autoSizeDetailedProcess(false)`). For greenfield studies,
run the process at the simultaneous design case, auto-size equipment with the selected design margin, and use explicit
oil/gas/water/liquid nameplates for non-coincident component peak cases. Put any debottleneck capacity change in
`capacityFromYear(...)` and its CAPEX in `FieldLifecycleConfiguration`.
Use `FacilityModificationPlanner.analyse(result, targetUtilization)` to create traceable screening candidates from
annual requested utilization and deferred oil. Implement, size and cost each candidate in a cloned detailed process
before comparing its rerun lifecycle; the planner's multiplier is not a substitute for that engineering model.
See `docs/fielddevelopment/FIELD_LIFECYCLE_SIMULATION.md` for the connection points and fidelity boundaries.

---

## Reservoir & Well Modeling

### Material Balance (SimpleReservoir)

```java
SimpleReservoir reservoir = new SimpleReservoir("Main Reservoir");
reservoir.setUseCorrectedVolume(true);  // before setReservoirFluid; same basis as stream volume rates
// Gas, oil and water volumes in m3 at reservoir conditions. Give 0 for a phase that the fluid does not have
// at the start, such as gas in oil above its bubble point. Check getUnusedInitialVolumes() afterwards.
reservoir.setReservoirFluid(fluid.clone(), gasVolume, oilVolume, waterVolume);
reservoir.setRockCompressibility(5.0e-5);     // 1/bar, optional
reservoir.setPotAquifer(5.0e6, 1.0e-4);       // m3 and 1/bar, optional
StreamInterface producer = reservoir.addOilProducer("P1");
producer.setFlowRate(oilRateKgPerDay, "kg/day");
reservoir.run(UUID.randomUUID());

for (int month = 0; month < 240; month++) {
    reservoir.runTransient(30.0 * 24.0 * 3600.0, UUID.randomUUID());
    pressureProfile[month] = reservoir.getReservoirFluid().getPressure("bara");
}
```

### Inverse Material Balance / Reserves Surveillance

Regress OGIP/OOIP, drive mechanism and aquifer support directly from a measured
pressure-vs-cumulative-production history (the "inverse" of the forward
`SimpleReservoir` model). Package
`neqsim.pvtsimulation.reservoirproperties.materialbalance`:

```java
import neqsim.pvtsimulation.reservoirproperties.materialbalance.GasMaterialBalance;
import neqsim.pvtsimulation.reservoirproperties.materialbalance.OilMaterialBalance;
import neqsim.pvtsimulation.reservoirproperties.materialbalance.VanEverdingenHurstAquifer;

// Gas: P/Z straight line → OGIP (+ Cole plot aquifer diagnostic)
GasMaterialBalance.Result g = GasMaterialBalance.fitVolumetric(pressure, z, gp);
double ogip = g.getOgip();

// Oil: Havlena-Odeh depletion / gas-cap / water drive + Pirson drive indices
OilMaterialBalance.Result o = OilMaterialBalance.fitGasCapDrive(f, eo, eg);

// Aquifer: Van Everdingen-Hurst / Carter-Tracy cumulative influx + ECLIPSE AQUTAB
double u = VanEverdingenHurstAquifer.aquiferConstant(phi, ct, h, re, angleDeg);
double[] we = VanEverdingenHurstAquifer.cumulativeInfluxCarterTracy(tD, deltaP, u, reD);
```

See the `neqsim-production-optimization` skill for the full surveillance workflow.

For radial input conversion, use inner reservoir radius in metres. Compressibility
is 1/Pa for `dimensionlessTime` and 1/bar for `aquiferConstant`: ctBar=1e5*ctPa.
Physical zeros are distinct from invalid inputs or an unrepresentable positive
conversion; do not turn a conversion exception into a zero-support scenario.

For radial support, the infinite-acting pressure/analytic derivative use a
qualified mathematical spectral kernel. A finite
`reD` (outer/inner radius ratio, 1.01 to 1e12) gives the diffusion response of an
aquifer with a sealed outer boundary; up to NeqSim 4.0.0-alpha.1 it was an
approximation with too little influx at early time. See
`docs/pvtsimulation/reservoir_material_balance.md#sealed-annulus-response`, and do not
equate it with segregated Fetkovich coupling. Carter–Tracy timestep convergence does
not remove its intrinsic
approximation error. Mathematical references are not measured field acceptance. The current
`infinite-radial/initialization65/` fixture records initialization-only identity,
concurrent first fallback and cold/warm/deferred runtime tradeoffs. Its parent
`optimization64/` retains the positive-tail correction and complete numerical
boundary controls. The current `scaling66/` receipt qualifies normalized CT
arithmetic across scales, analytic step/ramp limits, signed cumulative projection
and explicit invalid/unrepresentable histories. Its numerical controls do not test
the sealed annulus. Preserve all historical receipts at their
exact revisions; current CT values are checked against original independent
criteria rather than claimed bit-identical to the earlier recurrence evaluation.

### Injection Strategy (Voidage Replacement)

```java
InjectionStrategy strategy = InjectionStrategy.waterInjection(1.0);  // VRR = 1.0
InjectionResult injection = strategy.calculateInjection(
    reservoir, oilRate, gasRate, waterRate
);
double requiredInjection = injection.waterInjectionRate;  // Sm3/d
```

### Multi-Compartment Reservoir with Bo/Bg Voidage

`MultiCompartmentReservoir` solves `V*ct*dP/dt = q_inj - q_prod + sum T(Pj-Pi)` in reservoir
volume. Rates without a phase are **reservoir-volume-equivalent** (no conversion). For surface
rates use the phase-aware overloads, otherwise oil voidage is understated by Bo and injected gas
overstated by 1/Bg (about 400x at 880 bara; Bacalhau-type volatile oil with gas injection):

```java
reservoir.addProductionRate("P-1", "North", 4000.0, "oil");       // Sm3/d STO, x Bo (flash)
reservoir.addInjectionRate("GI-1", "South", 1.5e6, injectionGas); // Sm3/d, x Bg of injection gas
reservoir.addInjectionRate("WI-1", "North", 3000.0, "water");     // x Bw (default 1.0)
reservoir.setFormationVolumeFactor("North", "oil", 1.8);           // optional fixed override
reservoir.runTimeStep(86400.0);
double voidage = reservoir.getVoidageRate("North", "rm3/day");
double vrr = reservoir.getVoidageReplacementRatio("North");        // NaN if no production
```

Bo = reservoir volume of the compartment fluid / stock-tank oil (15 C, 1.01325 bara); Bg uses the
gas liberated at standard conditions (or the supplied injection fluid); flashes are cached per
pressure band (`setFvfPressureBand`).

Total compressibility follows the compartment fluid unless `setCompressibility` fixes it. Do not fix it
for a gas compartment: it is about 1/p and must change during depletion. For an aquifer use a CPA fluid or
fix the value (about 9e-5 1/bar with rock). `runTimeStep` throws `IllegalStateException` when the rate would
take a compartment below 1 bara; reduce the rate. Verified by `MultiCompartmentReservoirFvfTest` and
`MultiCompartmentReservoirCompressibilityTest`; see
`docs/process/out_of_zone_injection.md`.

### Well Performance (IPR/VLP Nodal Analysis)

```java
WellSystem well = new WellSystem("Producer-1", reservoirStream);
well.setIPRModel(WellSystem.IPRModel.VOGEL);
well.setVogelParameters(qTest, pwfTest, pRes);
well.setTubingLength(2500.0, "m");
well.setTubingDiameter(4.0, "in");
well.setPressureDropCorrelation(
    TubingPerformance.PressureDropCorrelation.BEGGS_BRILL);
well.setWellheadPressure(50.0, "bara");
well.run();

double operatingRate = well.getOperatingFlowRate("Sm3/day");
double operatingBHP = well.getBottomHolePressure("bara");
boolean solved = well.isOperatingPointConverged();  // always check this
```

Without a process unit, `TubingPerformance.findOperatingPoint(wellFlow, whp, "bara")` (reservoir package) gives the rate in
Sm3/day and the bottom-hole pressure for every `WellFlow` inflow model. Rate 0 means that the well can not flow, and NaN
that no solution was found. It also finds the flowing point of wells that can not start alone. In NeqSim 3.32.0 and older
it always gives 0 for gas wells and for wells without a productivity index: use `WellSystem` there.

### Production Network

```java
NetworkSolver network = new NetworkSolver("Gathering System");
network.addWell(well1, 3.0);   // 3 km flowline
network.addWell(well2, 5.5);   // 5.5 km flowline
network.setSolutionMode(SolutionMode.FIXED_MANIFOLD_PRESSURE);
network.setManifoldPressure(60.0);
NetworkResult result = network.solve();
```

---

## Production Forecasting

### Decline Curves (Arps)

Check `bAtUpperBound` (1 when the fit reaches `bUpperBound`, 0 otherwise).
The default ceiling is 1.0. An explicit ceiling up to 2.0 can describe
transient history. Reserve extrapolation still requires an independently
qualified decline model. Remaining reserves are zero from the economic cutoff.

```java
ProductionProfile profile = new ProductionProfile();
profile.setDeclineModel(ProductionProfile.DeclineModel.EXPONENTIAL);
profile.setPeakRate(25000.0);          // boe/d
profile.setDeclineRate(0.15);          // 15% per year
profile.setPlateauDuration(3);         // years
profile.setProjectLife(25);            // years
double[] annualRates = profile.generateProfile();
```

### Decline-Curve History Matching (Arps + Duong)

Fit decline parameters to a measured rate-time history and estimate EUR with
`neqsim.pvtsimulation.util.DeclineCurveAnalysis` (static, unit-agnostic):

```java
import neqsim.pvtsimulation.util.DeclineCurveAnalysis;

Map<String, Double> arps = DeclineCurveAnalysis.fitArps(t, q);       // qi, di, b, rSquared, bUpperBound, bAtUpperBound
double eur = DeclineCurveAnalysis.eurFromFit(arps, qEconLimit);
Map<String, Double> duong = DeclineCurveAnalysis.fitDuong(t, q);     // q1, a, m for tight/shale wells
```

### Production Scheduling

```java
// reservoir: a SimpleReservoir whose producers have their potential rate, for example
// StreamInterface well = reservoir.addGasProducer("G-1"); well.setFlowRate(10.0, "MSm3/day");
FieldProductionScheduler scheduler = new FieldProductionScheduler("Offshore field");
scheduler.addReservoir(reservoir);
scheduler.setFacility(facility);                 // optional, built on the producer streams
scheduler.setPlateauRate(5.0, "MSm3/day");       // gas
scheduler.setPlateauDuration(3.0, "years");      // without a duration the plateau is not used
scheduler.setMinimumRate(0.5, "MSm3/day");
scheduler.setLowPressureLimit(50.0);             // bara

FieldProductionScheduler.ProductionSchedule schedule =
    scheduler.generateSchedule(LocalDate.of(2027, 1, 1), 20.0, 91.25); // years, days per step
double gas = schedule.getCumulativeGas("GSm3");
String limit = schedule.getSteps().get(0).getLimitingFactor(); // Reservoir, Plateau, Facility: ...
String end = schedule.getEndReason();
```

The reported rates are the rates that leave the reservoir. When a unit in the facility is above its capacity, all
gas and oil producers are reduced by the same factor until the highest utilization is 1, and the unit is named in
`getLimitingFactor()`. The facility must receive the producer streams; otherwise `generateSchedule` throws. The
forecast changes the reservoir, so use a new `SimpleReservoir` for each case. The well potential does not fall with
the pressure. `getDiscountedOperatingCashFlow()` has no investment and no tax; use `CashFlowEngine` for NPV.

### Well Scheduling

```java
WellScheduler wells = new WellScheduler();
wells.addWell("G-1", 4.0e6, "Sm3/day");          // the name of the producer, and its potential
WellScheduler.WellRecord newWell = wells.addWell("G-2", 4.0e6, "Sm3/day");
newWell.setStatus(WellScheduler.WellStatus.DRILLING, LocalDate.of(2027, 1, 1));
newWell.setStatus(WellScheduler.WellStatus.PRODUCING, LocalDate.of(2027, 7, 1));
wells.scheduleIntervention(WellScheduler.Intervention.builder("G-1")
    .type(WellScheduler.InterventionType.COILED_TUBING)
    .startDate(LocalDate.of(2028, 6, 1)).durationDays(14).expectedGain(0.10).build());

scheduler.setWellScheduler(wells);               // before generateSchedule
```

Days without production are averaged over the time step, and the gain counts from the day after the intervention.
`FieldProductionScheduler` uses the dates you give: it does not plan rigs or drilling days. To fit the jobs to a rig
limit, call `wells.optimizeSchedule(start, end, maxConcurrentInterventions)` first, check that
`getUnscheduledInterventions()` is empty, and use the dates of `getOptimizedSchedule()`.

---

## Facility Design Integration

### Building a Process System from Concept

```java
FacilityBuilder builder = new FacilityBuilder();
FacilityConfig config = new FacilityConfig();
config.setInletPressure(85.0);     // bara
config.setExportPressure(150.0);   // bara
config.setDesignRate(50000.0);     // boe/d

// Add processing blocks
config.addBlock(BlockType.INLET_SEPARATION, new BlockConfig()
    .set("stages", 2)
    .set("hp_pressure", 70.0)
    .set("lp_pressure", 5.0));
config.addBlock(BlockType.GAS_COMPRESSION, new BlockConfig()
    .set("stages", 3)
    .set("export_pressure", 150.0));
config.addBlock(BlockType.DEHYDRATION, new BlockConfig()
    .set("type", "TEG"));

ProcessSystem process = builder.build(config, fluid);
process.run();
```

### Bottleneck Analysis

```java
BottleneckAnalyzer analyzer = new BottleneckAnalyzer(process);
analyzer.setReservoirDecline(reservoir);
analyzer.setRateRange(10000, 60000, 5000);  // min, max, step (boe/d)
Map<String, Double> bottlenecks = analyzer.findBottlenecks();
```

---

## Subsea Production Systems

### Tieback Analysis

```java
FieldConcept discovery = FieldConcept.builder("Satellite")
    .reservoir(ReservoirInput.richGas().resourceEstimate(30.0, "GSm3").recoveryFactor(0.70).build())
    .wells(WellsInput.builder().producerCount(4).ratePerWell(1.5, "MSm3/d").tubeheadPressure(180.0).build())
    .infrastructure(InfrastructureInput.subseaTieback().waterDepth(350.0).build()).build();

List<HostFacility> hosts = Arrays.asList(
    HostFacility.builder("Platform A").location(61.18, 3.0).waterDepth(300.0).spareGasCapacity(10.0)
        .minTieInPressure(60.0).build(),
    HostFacility.builder("Platform B").location(61.81, 3.0).waterDepth(300.0).spareGasCapacity(10.0)
        .minTieInPressure(60.0).build());

TiebackReport report = new TiebackAnalyzer().analyze(discovery, hosts, 61.0, 3.0);
TiebackOption best = report.getBestFeasibleOption();
String table = report.getSummary();
```

- Give the rate per well in `Sm3/d` or `MSm3/d` for gas, and in `bbl/d` or `Sm3/d` for oil. Other units give an error.
- With more than one host, each host gets the distance from its own coordinates. The tie-back length in the concept is
  used for a single host, or when a location is missing. `getDistanceBasis()` tells which one was used.
- Production stops at the resource estimate times the recovery factor. `getProductionBasis()` tells whether the wells or
  the volume limit it.
- `Hydraulics` is `CHECK` when the arrival conditions did not pass. Such a host is still ranked by value, so read the
  reason in the summary before you recommend it.

### Host impact of a tie-in on a benchmarked host model

When the host already has a benchmarked NeqSim `ProcessModel`, assess the tie-in on a
reproducible copy of that model:

1. Record the baseline model version, operating window and constraint basis. If the host package
   and workspace require incompatible NeqSim JARs, use separate Python processes with explicit
   classpaths and exchange inputs/results; do not mix those JARs in one JVM.
2. Use the tie-in fluid's own composition and PVT evidence with compatible EOS, mixing rules and
   component definitions. If only host-fluid data are available, label that fluid as a surrogate
   and quantify the sensitivity. Recombine oil, gas, water and lift gas on a molar basis; document
   standard-volume reference conditions, GOR and water-cut definitions, and verify them by flashing
   the reconstructed fluid. Initialize compositions before reading mole fractions.
3. Connect the additional `Stream` to the intended inlet `Mixer` using the host model's supported
   extension point. Include each external feed exactly once in total and component balances and
   check the energy balance. An unaccounted feed requires a boundary-accounting correction, not a
   change that hides a residual. Preserve the baseline for comparison.
4. Run plateau, mid-life and late-life points over the relevant benchmark windows. Report both
   absolute and incremental compressor power, separator utilisation, export oil and produced water
   against documented limits. Identify constraints already exceeded in the baseline separately
   from those introduced by the tie-in; do not assume a universal utilisation threshold.

### Evaluate tubing and line back-pressure during depletion

Use the coupled reservoir inflow and tubing/flowline outflow response to determine feasible rates
as reservoir pressure, water cut, GOR, gas lift and host pressure change. Bubble point alone does
not define a minimum flowing bottom-hole pressure or a recovery ceiling. Establish flow/no-flow
conditions from the available reservoir pressure and the required pressure at the same datum.

Reuse the current VFP generation and import/export APIs (see `MultiScenarioVFPGenerator` and
`neqsim-subsea-and-wells`), checking units, datum depth, axis definitions, feasible points and the
reservoir simulator's table format. Compare gas-lift and injection scenarios on the same basis.
If a VFP table causes convergence trouble, inspect interpolation, operating branches and control
switching. Do not force BHP versus rate to be monotonic just to obtain convergence. The
[OPM VFP consistency guidance](https://opm.github.io/opm-flow-editor-support/keywords/VFPCHK.html)
discusses crossing curves at adjacent tubing-head pressures, a different check from monotonicity
with rate. Preserve the original table and validate any justified conditioning against the
hydraulic model before using it for recovery or economic conclusions.

### Subsea System Configuration

```java
SubseaProductionSystem subsea = new SubseaProductionSystem("Subsea System");
subsea.setNumberOfWells(4);
subsea.setWaterDepth(350.0);
subsea.setFlowlineLength(25.0);
subsea.setUmbilicalLength(27.0);
subsea.setRiserType("flexible");
subsea.setTreeType("vertical");
subsea.setHasManifold(true);
subsea.setManifoldWells(4);
```

---

## Key NeqSim Classes for Field Development

| Package | Class | Purpose |
|---------|-------|---------|
| `process.fielddevelopment.workflow` | `FieldDevelopmentWorkflow` | Master orchestrator |
| `process.fielddevelopment.concept` | `FieldConcept`, `ReservoirInput`, `WellsInput`, `InfrastructureInput` | Concept definition |
| `process.fielddevelopment.evaluation` | `ConceptEvaluator`, `BatchConceptRunner`, `DevelopmentOptionRanker` | Concept comparison |
| `process.fielddevelopment.evaluation` | `BottleneckAnalyzer`, `MonteCarloRunner`, `ScenarioAnalyzer` | Analysis tools |
| `process.fielddevelopment.screening` | `FlowAssuranceScreener`, `SafetyScreener`, `EconomicsEstimator`, `EmissionsTracker` | Screening |
| `process.fielddevelopment.economics` | `CashFlowEngine`, `NorwegianTaxModel`, `SensitivityAnalyzer` | Economics |
| `process.fielddevelopment.facility` | `FacilityBuilder`, `FacilityConfig`, `ConceptToProcessLinker` | Process facility |
| `process.fielddevelopment.tieback` | `TiebackAnalyzer`, `TiebackOption`, `HostFacility` | Tieback screening |
| `process.fielddevelopment.subsea` | `SubseaProductionSystem` | Subsea systems |
| `process.fielddevelopment.network` | `NetworkSolver`, `NetworkResult` | Production network |
| `process.fielddevelopment.reservoir` | `InjectionStrategy`, `TransientWellModel` | Reservoir support |
| `process.equipment.reservoir` | `SimpleReservoir`, `WellFlow`, `WellSystem`, `TubingPerformance` | Reservoir/well equipment |
| `process.equipment.subsea` | `SubseaWell`, `SubseaManifold`, `SimpleFlowLine`, etc. | Subsea equipment |
| `process.util.fielddevelopment` | `ProductionProfile`, `WellScheduler`, `FacilityCapacity`, `DCFCalculator` | Utilities |
| `process.mechanicaldesign.subsea` | `WellMechanicalDesign`, `SURFCostEstimator` | Well & SURF cost |

---

## Common Patterns & Pitfalls

### Always Verify API Before Use
NeqSim's field development classes are under active development. Before using any
class, search the source to confirm:
1. The class exists and compiles
2. Constructor signatures match expected parameters
3. Methods have the expected return types

### Temperature Units
- `ReservoirInput.setReservoirTemperature()` — **Celsius** (field development classes)
- `SystemSrkEos(T, P)` constructor — **Kelvin**
- Always confirm with source which convention each class uses

### Production Rate Units
- NeqSim process equipment: `setFlowRate(value, "kg/hr")` or `"Sm3/hr"`
- Field development classes: typically boe/d or Sm3/d
- Always specify units explicitly

### EOS Selection for Field Development
| Fluid Type | EOS | Mixing Rule | Notes |
|-----------|-----|-------------|-------|
| Dry gas | `SystemSrkEos` | `"classic"` | Simplest, fastest |
| Gas condensate | `SystemSrkEos` or `SystemPrEos` | `"classic"` | PR better for liquid densities |
| Black oil | `SystemPrEos` | `"classic"` | Need C7+ characterization |
| Oil + water + MEG | `SystemSrkCPAstatoil` | `10` | CPA for polar systems |
| CO2-rich (CCS) | `SystemSrkCPAstatoil` | `10` | CPA for CO2-water |
| HP/HT reservoir | `SystemPrEos` or `SystemSrkEos` | `"classic"` | Validate against PVT data |

### Fiscal Regime
- Norwegian NCS (from 2022): 22% corporate + 71.8% special tax on the cash flow after corporate tax = 78% marginal rate
- UK UKCS: 30% ring-fence CT + 10% supplementary charge = 40% marginal rate
- Generic: Configurable via `GenericTaxModel`
- Always use `CashFlowEngine` with the correct country code

### Staged-option VPbo / DG1 screening for an unappraised HPHT discovery (lessons from Afrodite PL293)

- Value the decision as a staged option (stop / commit now / mature to DG2 then develop only if positive); an at-break-even project (NPV about 0 at P50) still has positive EMV when maturation is cheap, so state EMV of maturing, not just P50 NPV.
- Host life is a cost, not a constraint: price the years the profile outlives the host plan (host-alive cost, PV) and report a COP-shift curve; ullage rarely discriminates, host life and cost do.
- Reservoir-model need is a value-of-information question: EVPI on volume vs EVSI of a sidetrack vs its net cost, with the well-count rule (about 45 % of volume over a 4-year plateau).
- Cluster upside: report the share of nearby discovered gas that must be tied in for NPV > 0, not a single NPV.
- Report break-even gas price from the model by bisection, never a rounded literal; keep literals out of narrative strings (derive them from the results dict).
- HPHT dew point: do not trust `dewPointPressureFlash` (wrong root at 168 C); use a TP-flash bisection and CCE dropout. `TiebackAnalyzer` rejects shallow hosts through its water-depth gate; screen those hosts with the explicit pipe model.

### Back-pressure routing screening (gas-condensate well versus receiving pressure)

Use when a well can tie into several receivers at different pressures (e.g. LP manifold, dew-point plant, a
1st-stage separator) and the question is what the receiving pressure costs in recoverable gas.

- Chain, all in NeqSim: PR/Peneloux fluid with C7+ plus fraction -> CCE/CVD benchmark against lab data -> CVD material balance (cumulative
  produced fraction, gas Z and viscosity, surface condensate yield) -> tubing VLP table `WHP(Pwf, q)` from `PipeBeggsAndBrills`
  for 3-5 depletion states -> flowline + riser dP table -> required wellhead pressure = separator pressure + dP + choke margin.
- Inflow: radial pseudo-pressure equation with skin, non-Darcy `D*q` and a condensate-banking productivity loss below the dew point.
  Without a test, calibrate the effective kh to the reservoir team's profile and say so; report the ranking against kh, not only the level.
- Read the answer as recoverable gas versus constant separator pressure (about 5-7 MSm3 per bar for a 600 MSm3 well); receiving-capacity
  limits mostly shift gas in time, so also report cumulative gas in the first three years.
- Check the minimum hydrate-free rate per receiver (higher receiving pressure raises the hydrate temperature and the minimum rate).
- Worked implementation: a task-local `p4lib.py` (CCE/CVD loop, pipe, compressor, hydrate helpers) and `p4model.py` (vectorised engine); promote
  to a tested helper when a second task needs it (NIP-03/NIP-04 in the originating task).

### Qualification output retention

Keep required regression inputs, compact independent references and reproduction
scripts in Git. Store bulky generated qualification histories and repeated
before/after matrices outside the checkout, preserving full outputs, hashes and
public provenance. The radial fixture README documents restoration for PR #4924.
Do not re-add its archived run outputs during campaign continuation.
