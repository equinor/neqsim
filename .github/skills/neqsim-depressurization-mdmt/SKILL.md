---
name: neqsim-depressurization-mdmt
version: "1.1.2"
description: "Emergency depressurization (blowdown) per API 521 and MDMT assessment per ASME UCS-66 / API 579 / EN 13445 with a VU-flash transient model. USE WHEN: sizing a blowdown valve, producing a P-vs-time curve under fire or depressurization, checking MDMT against blowdown end-temperature, supplying relief/flare source terms, or separating blowdown from trapped-liquid rupture. Anchors on DepressurizationSimulator and MDMTCalculator."
last_verified: "2026-12-29"
requires:
  java_packages:
    - neqsim.process.safety.depressurization
    - neqsim.process.safety.mdmt
---

# NeqSim Depressurization & MDMT Skill

Transient blowdown / depressurization for inventory release on fire or
controlled emergency, plus the minimum design metal temperature (MDMT) check
that drives material selection. The two are linked: blowdown end-temperatures
(often −80 to −120 °C for hydrocarbon gas) usually drive MDMT, which in turn
drives whether LTCS, low-temperature carbon-Mn, 3.5 % Ni or 9 % Ni / 304L is
required.

## When to Use

- Sizing a blowdown / depressurization valve to reach 50 % pressure in 15 min
  (API 521 §5.20 fire case) or 7 bar in some operator standards
- Generating P(t), T(t), m(t) curves for the relief / flare load case
- Screening MDMT against end-of-blowdown vessel-wall temperature
- Producing source terms for the flare network (`neqsim-relief-flare-network`)
- Distinguishing depressurization cases from blocked-in liquid fire rupture cases,
  where `neqsim-trapped-liquid-fire-rupture` is the primary workflow

Distinct from `neqsim-relief-flare-network` (steady-state PSV sizing) and
`neqsim-dynamic-simulation` (continuous-process transients) — this skill is the
specific blowdown + MDMT pair.

## Standards

- **API 521** 7th ed. — Pressure-relieving and depressuring systems (§5.20 blowdown)
- **API STD 520** — PSV sizing, used for choke check at the BDV
- **ASME UCS-66 / UCS-66.1** — MDMT impact-test exemption curves (carbon steel)
- **ASME UHA-51** — austenitic stainless steel low-temperature service
- **API 579 / FFS-1 §3** — fitness-for-service, MDMT for in-service vessels
- **EN 13445-2 Annex B** — European MDMT and impact-test approach
- **NORSOK L-002** — piping system design (low-temperature operation)

## Method 1 — Blowdown Simulation (VU-flash)

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.process.safety.depressurization.DepressurizationSimulator;
import neqsim.process.safety.depressurization.DepressurizationSimulator.DepressurizationResult;

SystemInterface gas = new SystemSrkEos(273.15 + 25.0, 100.0); // K, bara
gas.addComponent("methane", 0.85);
gas.addComponent("ethane", 0.10);
gas.addComponent("propane", 0.05);
gas.setMixingRule("classic");

// Vessel volume (m3), orifice diameter (m), discharge coefficient, back pressure (Pa absolute)
DepressurizationSimulator sim = new DepressurizationSimulator(gas, 50.0, 0.035, 0.72, 1.5e5);
sim.setWall(40000.0, 90.0, 470.0, 50.0); // steel kg, inside area m2, J/(kg K), film W/(m2 K)
sim.setTimeStep(1.0).setMaxTime(900.0);  // s
DepressurizationResult result = sim.run();

List<Double> timeS = result.time;
List<Double> pressureBara = result.pressureBara;
List<Double> fluidTemperatureK = result.temperatureK;
List<Double> massFlowKgPerS = result.massFlowKgPerS;
double halfPressureTimeS = result.timeToHalfPressure; // NaN when not reached
double coldestWallC = result.minWallTemperatureK - 273.15;
```

Vessel volume, orifice and back pressure are constructor arguments. The back pressure is in **Pa**, the
result pressures are in bara. The simulator scales the amount of fluid to the vessel volume, so the number
of moles in the fluid does not matter. `run()` changes the fluid: clone it first if you need the start state.

The simulator uses the U–V flash at every step: internal energy decreases by `h_out · ṁ · Δt` and the
volume is held constant, so each step is a consistent thermodynamic state. Without `setWall` the wall
temperature is the fluid temperature, which is much colder than a thick steel wall gets.

**Always check `result.isCompleted()` before you report a criterion.** When a state can not be solved, even
with shorter time steps, the simulation stops, both criteria are `false` ("not evaluated") and
`result.failureReason` says when and where. Do not report that as a failed criterion. Report the points before
the stop and the reason. For CO₂ the usual reason is the triple point (5.2 bara), where dry ice forms and the
fluid model ends. For `VesselDepressurization`, check that `getFailedFlashSteps()` is 0.

Vessels with a pure liquid (CO₂, propane, ammonia, LNG) are supported. NeqSim 3.32.0 and earlier gave pressure
jumps of several hundred bar for them and still reported the criteria as met. With those versions, add 0.5 to
1 % of a similar component and check that `vuFlashFallbackCount` is near 0.

### Fire case

API 521 fire heat input for a wetted area A in m² (adequate drainage and prompt firefighting):

`Q = 43 200 · F · A^0.82  [W]`, which is `43.2 · F · A^0.82  [kW]`

Without adequate drainage and firefighting the constant is 70 900 for W. F is the environment factor, 1.0
for a bare vessel. Take a lower factor for insulation from API 521, and only when the insulation stays in
place in a fire.

```java
double wettedAreaM2 = 40.0;
double environmentFactor = 1.0; // bare vessel
double fireHeatW = 43200.0 * environmentFactor * Math.pow(wettedAreaM2, 0.82); // W
sim.setFireHeatInput(fireHeatW); // W, before sim.run()
```

The simulator takes the heat input directly, so any API 521, NFPA 30 or NORSOK correlation can be used
upstream. Check the unit: this value is in W.

## Method 2 — BDV Sizing Iteration

1. Start from a target such as 50 % of the initial pressure in 15 min (API 521), 7 barg in 15 min, or the relevant company/project criterion from the private basis.
2. Run the simulator for an orifice diameter and read `timeToHalfPressure` or `timeTo7BargS`.
3. Repeat until the target is met without choking the flare header. There is no built-in sizing method. The time falls when the diameter grows, so bisection works:

```java
double smallM = 0.005;
double largeM = 0.100;
for (int i = 0; i < 12; i++) {
  double diameterM = 0.5 * (smallM + largeM);
  DepressurizationResult trial =
      new DepressurizationSimulator(gas.clone(), 50.0, diameterM, 0.72, 1.5e5).setTimeStep(2.0).run();
  if (trial.halfPressureCriterionMet) {
    largeM = diameterM; // fast enough, try a smaller orifice
  } else {
    smallM = diameterM;
  }
}
double orificeDiameterM = largeM;
```

Start `gas` in the initial state here, not after a `run()`, and check that the largest diameter meets the target.

4. Run the final size with `setWall` and check the coldest wall temperature against the MDMT (Method 3).

## Method 3 — MDMT Assessment

```java
import neqsim.process.safety.mdmt.MDMTCalculator;
import neqsim.process.safety.mdmt.MDMTCalculator.MaterialCurve;

// SA-516 Gr 70, normalized: curve D. Governing thickness in mm.
MDMTCalculator mdmt = new MDMTCalculator(MaterialCurve.D, 50.0);
mdmt.setStressRatio(0.80); // stress at the coldest condition / allowable stress
double mdmtC = mdmt.getMDMT_C(); // about -31 °C
List<String> warnings = mdmt.getWarnings();
```

You choose the curve from the notes to Fig. UCS-66. The calculator does not look up a material name.

| Curve | Examples |
|---|---|
| A | Steel that is not listed for another curve, SA-105 flanges as forged |
| B | SA-516 Gr 65 and 70 not normalized, SA-106 Gr B pipe |
| C | SA-516 Gr 55 and 60 not normalized |
| D | SA-516 normalized (all grades), SA-537 |

The calculator covers UCS-66 (curves A to D) and UCS-66.1 (reduction for low stress), and never goes below
-48 °C. It does not cover UCS-66(b)(3) for a stress ratio of 0.35 or lower, PWHT credit, UG-20(f),
stainless steel, API 579 or EN 13445. Above 100 mm it returns 50 °C, because welded parts then need impact
testing. `getWarnings()` tells when one of these limits applies. This is screening: confirm the value in the code
edition of the project before you select a material.

NeqSim 3.32.0 and older give an MDMT that is up to about 30 °C too cold, which is unsafe. With those
versions, read the figures in the code instead of using this class.

### Pass / fail check

```java
double marginC = 5.0; // project margin
boolean acceptable = mdmt.isAcceptable(coldestWallC - marginC);
String report = mdmt.report(coldestWallC);
```

If it fails: tougher or impact tested steel, a slower blowdown, or a lower stress at the coldest
condition. A **thicker** wall makes the exemption temperature warmer, but it also lowers the stress ratio
and cools more slowly, so calculate it and do not assume that it helps.

Many company practices add a 5-10 °C margin between blowdown end-temperature
and MDMT. Record the actual project or operator margin in the private task
basis instead of hard-coding it in public guidance.

## Method 4 — Source Term to Flare Network

```java
double peakKgPerS = Collections.max(result.massFlowKgPerS);
int peakIndex = result.massFlowKgPerS.indexOf(peakKgPerS);
double peakTimeS = result.time.get(peakIndex);
```

Use the peak flow for the flare header and the radiation check. For several vessels use
`MultiVesselBlowdownStudy` (Method 5), and see `neqsim-relief-flare-network` for the network.

## Method 4b — Separators with Live Liquid: Vapour-Only Withdrawal (MANDATORY CHECK)

A blowdown valve is mounted on **top** of the vessel, so a separator, scrubber or knock-out
drum holding live liquid discharges **vapour** while the liquid flashes and feeds more vapour
into the release. Discharging the bulk composition instead drains heavy liquid through the
orifice: it understates the flare load and overstates the cooling, and the mass balance still
closes, so nothing fails.

`DepressurizationSimulator` handles this from NeqSim 3.20 onward:

```java
import neqsim.process.safety.depressurization.DepressurizationSimulator.WithdrawalMode;

DepressurizationSimulator sim = new DepressurizationSimulator(fluid, V, dOrifice, Cd, pBack);
sim.setWithdrawalMode(WithdrawalMode.AUTO);   // default
DepressurizationResult res = sim.run();
boolean twoPhase = res.vapourWithdrawalUsed;  // true when a step discharged vapour
```

- **AUTO** (default) discharges vapour whenever the inventory is multiphase and is identical
  to BULK for a single-phase inventory, so a dry-gas segment is unaffected.
- **VAPOUR** forces it; **BULK** restores the legacy behaviour for comparison.
- On a real first-stage separator the flash gas from the oil holdup can be a third of the
  total flare load. Operator flare reports often quote `vapour fraction = 1.00` for such a
  segment, which means the liquid contribution is not in the approved basis either — say so
  rather than silently matching their number.
- `run()` removes moles from the **fluid you passed in** (no clone). Record the component
  moles before `run()`; start minus end is the per-component composition sent to flare,
  which is what flare CO2 needs: $m_{CO_2} = 44.01\,(\eta \sum_i n_{C,i} N_i + N_{CO_2})$
  with $\eta \approx 0.98$ combustion efficiency. Clone first if you need the start state later.
- A pip-installed `neqsim` older than 3.20 has no `setWithdrawalMode` (AttributeError);
  load the workspace classes through `devtools/neqsim_dev_setup.py` instead.

From `TrappedInventoryCalculator`, use `createTotalInventoryFluid()` with `getTotalVolumeM3()` for a segment
with liquid. `createDepressurizationFluid()` is the gas only, for `getTotalGasVolumeM3()`. For a rich gas vessel
with 30 % liquid at 40 bara, the time to 7 bara was 415 s with the liquid and 210 s with the gas only, and the
lowest temperature 1.3 °C and -88.8 °C (PR, 20 mm orifice, 2026-12-27). Run both when the level is uncertain.

### Cross-check the transient against a decomposed inventory

For a deliverable, back the transient with a path-independent inventory calculation:
flare load = (gas-space inventory − gas remaining at the flare back pressure) + (vapour
formed when the liquid holdup is flashed to the back pressure). Each term is a single TP
flash of a stream that exists in the process documentation, so every number is traceable.
Expect the transient to give slightly more, because continuous stripping of light ends drives
further vaporisation.

### If you write your own withdrawal loop, three traps

```java
// TRAP 1 — phase identification. Below roughly 20 bara NeqSim may label the OIL phase
// GAS for a rich hydrocarbon mixture. Selecting the vapour with getPhase(i).getType() then
// strips LIQUID out of the vessel, and the mass balance still closes, so nothing throws.
// Use the helper, which selects by lowest density and returns -1 when no phase is vapour:
int iVap = DepressurizationSimulator.vapourPhaseIndex(fluid);

// TRAP 2 — assert the removed stream is actually vapour. A hydrocarbon blowdown stream
// should stay well under ~45 g/mol. Check it EVERY step; this is what catches trap 1.
// TRAP 3 — component moles. phase.getComponent(n).getNumberOfMolesInPhase() is not
// reliably phase-local. Use the phase total against the phase mole fraction:
double dnTotal = fraction * fluid.getPhase(iVap).getNumberOfMolesInPhase();
double dnComponent = dnTotal * fluid.getPhase(iVap).getComponent(name).getx();
```

Remove at most about a quarter of the vapour phase per step. Emptying most of the vapour
space in one step makes the constant-volume flash swing, because the liquid flashes back to
refill it.

Pseudo-component naming: `addTBPfraction("C6gas", ...)` is stored as `C6gas_PC`. Never put
`+` in a TBP name, and resolve the internal name from `getComponentNames()` by prefix before
calling `addComponent(name, -moles)`.

### Report both CO2 numbers

For an emissions answer, separate the CO2 **already in the gas** (typically 1–3 mol%, so a
few hundred kg) from the CO2 **produced by burning the release** (roughly 2.7 kg CO2 per kg
hydrocarbon, so tonnes). The combustion term is two orders of magnitude larger and is the
one that goes into emission reporting. State the assumed flare combustion efficiency, and
give the CO2-equivalent of the unburned methane for the failed-ignition case
(GWP-100 = 28, IPCC AR5) — that is typically ~5x the climate effect of a successful flaring.

### Time is rarely the binding constraint — temperature is

API 521 §5.20 (half pressure in 15 min) is usually met with a large margin on a correctly
sized BDV. What actually governs is auto-refrigeration against the vessel MDMT and the
downstream pipe class design temperature. Always report the minimum temperature next to
both limits, and recommend throttling a **planned** depressurisation through the pressure
control valve down to a moderate pressure before opening the BDV, so the fast cold
excursion is reserved for genuine emergency depressurisation.

## Method 5 — Coupled Multi-Vessel Blowdown to a Shared Header (API 521 §7)

When several vessels blow down simultaneously into one flare/disposal header, the
**combined** load — not any single vessel — sizes the header. `MultiVesselBlowdownStudy`
superimposes each source on a common time grid and checks the header Mach at the peak.

```java
import neqsim.process.safety.depressurization.MultiVesselBlowdownStudy;
import neqsim.process.safety.depressurization.MultiVesselBlowdownStudy.MultiVesselBlowdownResult;

MultiVesselBlowdownResult res = new MultiVesselBlowdownStudy()
    .addSource("V-100", bdvSim100)        // configured DepressurizationSimulator
    .addSource("V-200", bdvSim200)
    .addSourceResult("V-300", precomputed) // or a pre-computed DepressurizationResult
    .setHeader(0.6, 1.5, 288.15, 0.020, 1.30) // D[m], P[bara], T[K], M[kg/mol], gamma
    .setMaxAllowableMach(0.70)             // API 521 §7 / NORSOK P-002
    .run();

double peak   = res.getPeakTotalMassFlowKgPerS();
double tPeak  = res.getPeakTimeS();
double mach   = res.getHeaderMach();
boolean okMach = res.isHeaderMachAcceptable();
String report  = res.summary();
```

Use `addSourceResult(...)` with a pre-computed `DepressurizationResult` to avoid
re-running the (slow) VU-flash transient for vessels already simulated.

## Method 5b — Governed STID/TR2000 Dynamic Blowdown + Flare Handoff

For agentic engineering studies that start from STID/P&ID drawings, line lists,
equipment lists, and TR2000 pipe/valve/material evidence, use the governed data
source and runner instead of stitching transient notebooks together by hand.

The example assumes `fireReliefScenario` is a reviewed vapour `ReliefScenario` with the
external-fire demand and properties evaluated at the declared relieving conditions. Omit
`psvContingency` for a blowdown-only study. BDV discharge is reported separately.

Key classes:

- `LineEquipmentListEvidence` — reviewed line-list and equipment-list rows used
  to build the dynamic model.
- `DynamicBlowdownFlareStudyDataSource` — source-traceable package with one
  `BlowdownSource` per protected equipment item plus header, flare, PSV, fire,
  topology, and evidence status.
- `DynamicBlowdownFlareStudyRunner` — runs `DepressurizationSimulator`, aggregates
  loads with `MultiVesselBlowdownStudy`, sizes PSV orifices through
  `ReliefValveSizing`, and estimates peak/cumulative flare heat, emissions,
  radiation distance, and capacity utilization.
- `DynamicBlowdownFlareStudyHandoff` — versioned JSON package containing
  `dynamic_blowdown_flare_result.v2` and `dynamic_blowdown_flare_load_handoff.v2`.

```java
LineEquipmentListEvidence lineEq = LineEquipmentListEvidence.builder("line-eq-001")
    .lineListReviewed(true)
    .equipmentListReviewed(true)
    .addEquipment("V-100", "separator", 50.0, 85.0, 70.0, 313.15)
    .addLine("BD-100", "V-100", "FLARE-HDR", 6.0, 0.154, 0.007, 45.0, "DD100", "API 5L X52")
    .build();

DynamicBlowdownFlareStudyDataSource.BlowdownSource source =
    DynamicBlowdownFlareStudyDataSource.BlowdownSource.builder("V-100", gas)
        .equipmentTag("V-100")
        .vesselVolumeM3(50.0)
        .orificeDiameterM(0.035)
        .dischargeCoefficient(0.72)
        .backPressureBara(1.5)
        .api521FireCase(120.0, true, true)
        .psvBasis(85.0, 0.21, false, false)
        .psvContingency(fireReliefScenario, 1.5, "V-100 external-fire relief calculation")
        .build();

DynamicBlowdownFlareStudyDataSource data = DynamicBlowdownFlareStudyDataSource.builder("BD-FLARE-001")
    .lineEquipmentListEvidence(lineEq)
    .addSource(source)
    .flareHeader(0.6, 1.5, 288.15, 0.020, 1.30)
    .flareGeometry(0.8, 50.0, 0.20)
    .stidDiagramReviewed(true)
    .lineEquipmentListsReviewed(true)
    .vesselInventoryReviewed(true)
    .valveSizingBasisReviewed(true)
    .psvBasisReviewed(true)
    .flareSystemBasisReviewed(true)
    .fireCaseReviewed(true)
    .standardsReviewed(false)
    .build();

DynamicBlowdownFlareStudyHandoff handoff = DynamicBlowdownFlareStudyRunner.builder()
    .timeStepSeconds(1.0)
    .maxTimeSeconds(900.0)
    .build()
    .run(data);
```

Readiness semantics mirror the pipe-fire runner: missing source fluid, volume,
BDV/orifice diameter, discharge coefficient, or flare backpressure blocks the
calculation; missing reviewed topology, TR2000, PSV, fire, or flare capacity
evidence keeps the result at screening level.

## Method 6 — ESD Response-Time Budget (NOG 070 / IEC 61511)

The blowdown / isolation only mitigates the relief load if the ESD valve actually
closes in time. `EsdResponseTimeSimulator` sums the SIF loop contributions and
compares against the allowable budget.

```java
import neqsim.process.safety.esd.EsdResponseTimeSimulator;
import neqsim.process.safety.esd.EsdResponseTimeSimulator.EsdResponseTimeResult;

EsdResponseTimeResult esd = new EsdResponseTimeSimulator()
    .setSifTag("SIF-2001 ESDV closure")
    .addDetection("PT-2001 detection", 2.0)        // s
    .addLogic("Logic solver scan + 2oo3 vote", 0.5)
    .addValve("ESDV-2001 close", 1.0, 18.0)        // solenoid delay, valve stroke
    .setAllowableResponseTimeS(45.0)
    .evaluate();

double total  = esd.getTotalResponseTimeS();
double margin = esd.getMarginS();
boolean ok    = esd.isWithinBudget();
```

This is a budgeting tool — it does not replace certified SIS proof testing or
FAT/SAT. Pair with `neqsim-process-safety` for the SIL determination of the SIF.

## Method 7 — Vessel Thermomechanical Safety Models

When a single-temperature lumped model is not enough — gas/liquid temperature
bifurcation in a fire, transient PSV sizing conservatism, fast filling, cryogenic
boil-off, through-wall thermal lag, or wall rupture — use the dedicated
thermomechanical classes. They reproduce the application cases of Andreasen
(2026), *J. Loss Prev. Process Ind.* 103, 106088, and are covered by committed
regression tests. See `docs/safety/vessel_thermomechanical_safety.md` for the
full guide.

```java
// Two-temperature (non-equilibrium) fire blowdown — gas superheats, liquid stays cold
import neqsim.process.safety.depressurization.NonEquilibriumBlowdownModel;
import neqsim.process.safety.depressurization.NonEquilibriumBlowdownModel.NemResult;
NonEquilibriumBlowdownModel nem =
    new NonEquilibriumBlowdownModel(fluid, 10.0, 0.025, 0.72, 1.0e5);
nem.setFireExposure(0.9, 1100.0, 30.0, 25.0).setWall(8000.0, 470.0);
nem.setTimeStep(1.0).setMaxTime(600.0).setStopPressure(1.5e5);
NemResult bd = nem.run();
double bifurcationK = bd.maxTemperatureBifurcationK;

// Dynamic PSV sizing — quantify API 521 steady-state oversizing (§4.1)
import neqsim.process.safety.depressurization.DynamicPsvSizingStudy;
DynamicPsvSizingStudy.SizingComparison cmp =
    new DynamicPsvSizingStudy(gas, 1.0, 150000.0, 11.0e5, 0.21, 1.0e5)
        .setBlowdownFraction(0.1).setDischargeCoefficient(0.975).run();
if (cmp.status != DynamicPsvSizingStudy.SizingStatus.FEASIBLE) {
  throw new IllegalStateException(cmp.status + ": " + cmp.terminationReason);
}
double oversizing = cmp.oversizingRatio; // > 1 => steady-state conservative

// Fast filling of a Type IV hydrogen cylinder — liner temperature limits (§4.2)
import neqsim.process.safety.depressurization.VesselFillingSimulator;
VesselFillingSimulator.VesselFillingResult fill =
    new VesselFillingSimulator(h2, 0.06)
        .setInletConditions(283.15, 360.0, 0.015)
        .setTargetPressure(351.0)
        .setLinerTemperatureLimits(233.15, 338.15)
        .setTimeStep(1.0).setMaxTime(4000.0).run();
boolean linerOk = fill.linerLimitsMet;
// Stops at the target or the supply pressure, whichever is lower. Check fill.stopReason,
// fill.warnings and, for vessels with liquid, fill.finalLiquidVolumeFraction.

// Cryogenic boil-off vs insulation thickness (§4.3)
import neqsim.process.util.heattransfer.BoilOffCalculator;
double boilOff = new BoilOffCalculator()
    .setSurfaceArea(150.0).setOuterFilmCoefficient(10.0)
    .setInsulationConductivity(0.025).setAmbientTemperatureK(288.15)
    .setFluidTemperatureK(253.15).setLatentHeat(320000.0)
    .boilOffRateKgPerH(0.30);

// Fire/blowdown wall rupture vs temperature-derated strength (§4.4)
import neqsim.process.safety.rupture.VesselRuptureAnalyzer;
import neqsim.process.safety.rupture.MaterialStrengthCurve;
MaterialStrengthCurve steel = MaterialStrengthCurve.carbonSteel("CS", 245.0e6, 415.0e6);
VesselRuptureAnalyzer.VesselRuptureResult rup =
    new VesselRuptureAnalyzer(0.5, 0.012, steel).analyze(timeS, pressurePa, metalTempK);
boolean ruptured = rup.ruptured; // bare LPG vessel ruptures in minutes; PFP prevents it
```

Supporting classes: `CompositeWallConduction` (1D transient multi-layer wall,
Crank-Nicolson; use the static `biotNumber(...)` helper — lumped is fine for
`Bi < 0.1`), `VesselHeatTransferCorrelations` (Woodfield filling Nusselt,
Rohsenow nucleate boiling), and `BlockedOutletOverpressureAnalyzer` (blocked-in
charging overpressure with relief-demand flag).

## Common Pitfalls

- **Adiabatic vs fire case** — running adiabatic blowdown gives the *coldest*
  end-temperature (worst for MDMT). Running fire case gives the *highest peak
  flow* (worst for flare network). Both must be checked separately.
- **Single component vs multi-component** — MDMT is driven by the
  end-of-blowdown temperature, which depends on JT coefficient and is sensitive
  to ethane / propane content. Always use a representative composition, not a
  pure-methane simplification.
- **Ignoring liquid level** — vessels with liquid have huge thermal mass; the
  gas phase cools quickly while the liquid holds temperature. The simulator
  handles two-phase systems automatically.
- **Choked vs sub-critical flow** — the BDV chokes for most of the blowdown.
  Make sure the simulator's flow model uses choked-flow correlations until
  P_vessel / P_back < 1/r_critical.
- **Stress ratio = 1** — using 1.0 for stress ratio gives the most conservative
  MDMT. Operating-pressure stress ratio (0.30–0.40) usually relaxes MDMT by
  10–30 °C.
- **[Vessel inventory](../../../docs/process/equipment/vessel_depressurization.md)** — on a fresh vessel,
  `run()` initializes mass. After `runSimulation`, report the first mass sample as initial kg and
  `vessel.getMass()` as current kg. A sparse history can omit the last time step.
- **`VesselDepressurization` with gas/oil/water** (fixed 2026-11-21, `VesselDepressurizationMultiLiquidTest`):
  `runSimulation` now calls `run()` itself when it has not been called (before, the inventory was the
  feed's flow-rate moles and the pressure collapsed to about 0 bara in step 1). An initial liquid level
  is now shared between oil and water instead of filled once per liquid phase (before, 40 bara jumped
  to 87 bara in step 1). `CALCULATED`/`TRANSIENT_WALL` steps refresh transport properties, so the
  liquid film coefficient no longer throws "Heat capacity, viscosity, and thermal conductivity must be
  positive". With SRK-CPA and three phases each VU step is still slow (about 10 s per step on a
  2-core runner, measured 2026-11-21); use SRK for screening sweeps or `NonEquilibriumBlowdownModel`
  for the gas/liquid temperature split.
- **`VesselDepressurization` vents vapour only when liquid is present** (since 2026-11-21,
  `setVapourOnlyDischarge`, default true). Earlier versions used mixture Z/MW/gamma at the orifice and
  removed all phases in proportion: about 3x the vapour rate, liquid drained through the BDV, and a vent
  temperature from a molar enthalpy (30 K too warm). Re-run older two-phase blowdown results.
- **Equilibrium blowdown with liquid present under-predicts gas cooling** — a single-temperature VU
  model pins the gas to the liquid temperature. For MDMT also run a dry-vessel (gas-only) case from
  the PSV set pressure or use `NonEquilibriumBlowdownModel`; in a 105 m³ separator study the
  equilibrium wet case bottomed at +50 °C while the dry case reached −41 °C.
- **`NonEquilibriumBlowdownModel` applies a fire by default.** For a cold (MDMT) blowdown call
  `setFireEnabled(false)`. Since 2026-11-21 the vapour balance includes flow-work cooling; before that a
  no-fire run kept the gas at its initial temperature, so older NEM MDMT results are not conservative.
  The liquid zone also flashes at each new pressure (`setFlashBoilOffEnabled`).
- **Read the coldest metal from `minimumMetalTemperatureK`, not from `wallTemperatureK`.** The first is the coldest
  inner surface of the dry or wetted wall, the second the mean of all metal. Both pressures of the model are in **Pa**.
  The vapour-side film coefficient is calculated from the vapour state; call `setInsideGasCoefficient(h)` only to test
  the sensitivity, and use `setWallMaterial(15.0, 7900.0)` for austenitic stainless steel. Report the result as
  screening and give the coldest fluid temperature as the lower bound.
- **NeqSim 3.32.0 and earlier give a too warm wall and liquid from `NonEquilibriumBlowdownModel`.** They use one
  lumped wall, a constant 30 W/(m²·K) and a flash that takes no latent heat from the liquid. In a 50 m³ condensate case
  from 100 to 5 bara the liquid ended at 14 °C instead of −5 °C, and the coldest wall was 14.4 °C instead of 7.3 °C.
  Rerun older cold blowdown results.

## Time-resolved flare loads

Read `flareLoad.profile` in the dynamic handoff for the simultaneous source
mixture flashed at the configured header pressure. The component flows and
enthalpies are available for both tip gas and material retained in knockout.
Use the separate heat, mass, molar and CO₂ peak times for the respective checks.
`BlowdownFlareLoadTest` exercises conservation and changing source mixtures.

## Verification Tests

```bash
./mvnw test '-Dtest=DepressurizationSimulatorTest,MultiVesselBlowdownStudyTest,EsdResponseTimeSimulatorTest,DocSafetyComplianceExamplesTest#testEsdResponseTimeExample'
./mvnw test -Dtest=DynamicPsvSizingStudyTest,VesselFillingSimulatorTest,VesselRuptureAnalyzerTest,BoilOffCalculatorTest
```

## See Also

- `neqsim-relief-flare-network` — PSV sizing, flare radiation, header back-pressure
- `neqsim-firewater-deluge-design` — blowdown is the primary barrier for a pressurised inventory; compare the blowdown time against the time exposed steel survives before deciding how much fire water is worth adding
- `neqsim-trapped-liquid-fire-rupture` — blocked-in liquid thermal expansion, PFP demand, and rupture source-term handoff
- `neqsim-dynamic-simulation` — continuous-process transients with controllers
- `neqsim-consequence-analysis` — what happens after the released gas ignites
- `neqsim-flow-assurance` — JT cooling and hydrate formation in blowdown
- `neqsim-process-safety` — LOPA / SIL for the blowdown SIF (BDV-SIF)
