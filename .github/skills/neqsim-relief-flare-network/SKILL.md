---
name: neqsim-relief-flare-network
version: "1.3.1"
description: "Relief and flare design - PSV sizing per API 520 (gas/liquid/two-phase, fire), API 521 fire heat input, flare load summation, tip sizing, radiation contours, flare header network hydraulics (back pressure, Mach, rho v2), and the TR3001 overpressure-study engine. USE WHEN: PSV sizing, relief contingencies, thermal relief of trapped liquid, flare hydraulics or radiation, or a TR3001/API 521 study. Anchors on ReliefValveSizing, safety.overpressure, FlareHeaderNetwork, Flare, SafetyValve."
last_verified: "2026-12-26"
requires:
  java_packages: [neqsim.process.util.fire, neqsim.process.safety.overpressure, neqsim.process.equipment.flare, neqsim.process.equipment.flare.network, neqsim.process.equipment.valve]
---

# NeqSim Relief & Flare Network Skill

Relief-system screening and simulation: individual PSV sizing, native valve response,
plant load summation, flare-tip selection and consequence estimates. References include
**API 520**, **API 521**, **API 537**, **ISO 4126** and **ISO 23251**; using these
APIs does not establish compliance, certified capacity or installation approval.

**PSV unit/API correction, 2026-11-05:** `ReliefValveSizing` pressures are **Pa absolute**,
not barg or bara. Native `SafetyValve` and `SafetyReliefValve` pressure settings use
**bara**. Convert explicitly at that boundary. Do not infer a capacity, orifice-area or
certified-coefficient basis from a dynamic model's Cv. Select accumulation, blowdown,
back-pressure and radiation limits from the applicable project/code/vendor basis;
the example fractions below are study inputs, not universal acceptance limits.

For a shared PSV, inspect `OverpressureStudyResult.getScenarioResults()` and report both the area-governing
`getGoverningScenario()` and the disposal `getMaximumLoadScenario()`. Re-evaluate older results. Carry each
case's properties and installed piping checks into the relief register. Match offshore equipment tags and declared
PSV tags in the engineering report's `apiRp14cProtectionReview` section.

## When to Use

- Sizing a single PSV (gas / liquid / two-phase / fire case)
- Checking whether a blocked-in liquid segment needs thermal relief or source-term
    handoff after rupture screening
- API 521 fire heat input on wetted area
- Aggregating simultaneous relief loads to a flare header
- Flare tip diameter and stack height (radiation)
- Header hydraulics: back-pressure on PSVs, Mach < 0.7
- Sour-gas dispersion check (toxic clouds)

Standards: **API 520 Part I/II**, **API 521** (relief contingencies + radiation),
**API 537** (flare equipment), **NFPA 30**, **EN ISO 23251**.

## Native PSV response and canonical P&ID feedback

Use `SafetyReliefValve` for a self-acting native pressure/hysteresis response with
declared lift lag, dwell and rate limits. Execute the UUID overload used by
`ProcessSystem`; a direct method-only ramp is not evidence that the process runner
exercises the same response. Keep opening at set pressure, full-open pressure and
reseat pressure distinct. Enable the native gas choked-flow capacity limit for credited gas relief response.
Record `getPressureReliefConfiguration()` and the actual
lift, flow and ordered pop/reseat observations. A cycle count is not an acoustic or
mechanical chatter model.

Algebraic `run()`/`run(UUID)` and steady-mode transient dispatch preserve the
connected source flow and fluid identity while evaluating outlet capacity on a
private inlet workspace. Finite transient mode publishes withdrawal at both
ports; give it a dedicated tee branch and aggregate downstream demands before
upstream inventory integration. Do not use algebraic capacity as a balanced
parallel withdrawal or dynamic-response result.

For a process/P&ID feedback study:

1. Connect the actual valve to a protected-vessel gas branch and an explicit
   downstream pressure boundary through a source-backed tee. Refresh branch
   intensive state before valve hydraulics; aggregate both actual demands before
   the vessel consumes its outlet boundary. Do not prescribe an arbitrary relief
   split or reconcile inventory afterwards.
2. Import it with `PidPressureReliefImporter` into the existing `PidDesignModel`.
   The initial supported route is an exact CONVENTIONAL `SafetyReliefValve`, LINEAR trim and a
   real two-outlet `Splitter`. Record a capacity-basis evidence reference; a
   self-acting PSV receives no fabricated controller or SIF signal.
3. Use `PidPressureReliefValidator` to apply canonical settings to an isolated
   process copy, read them back, fingerprint the actual configuration and attach
   strict native scenario evidence. Reject stale bindings, wrong endpoints,
   unsupported trim, secondary valve controllers/travel and ignored settings.
4. Check no-demand standby, actual relief demand, failed/limited relief,
   back-pressure sensitivity, slow response and recovery/refinement as applicable.
   Reseating requires an earlier observed opening and subsequent physical seating;
   an initially closed sample cannot satisfy recovery. No-demand PASS is not
   successful protection on a demand.
5. Retain full-window sampled pressure checks, actual positive discharge and
   unwanted-relief checks separately from per-vessel component, mass and energy
   closure. A successful response cannot clear numerical FAIL/HOLD or establish
   unobserved continuous peaks, certified sizing, SRS/SIL/IPL credit or construction
   approval. Check actual snapshot coverage before claiming transactional rollback
   of the entire process.

The synthetic `AdvancedV101PsvStudyTest`, `PidNativePressureReliefTest` and
`SafetyReliefValveUuidTest` provide executable examples and regression evidence.
See the [PSV workflow guide](../../../docs/process/safety/psv-pid-verification.md)
and [P&ID synthesis](../../../docs/pid-design-synthesis.md) for canonical authority,
source identities, explicit absolute-to-gauge references and separate engineering
review gates.

## Pattern 1 — Gas-phase area screening

```java
import neqsim.process.util.fire.ReliefValveSizing;
import neqsim.process.util.fire.ReliefValveSizing.PSVSizingResult;

PSVSizingResult psv = ReliefValveSizing.calculateRequiredArea(
    5000.0 / 3600.0, // kg/s
    110.0e5,         // set pressure, Pa absolute
    0.10,            // explicit example overpressure fraction
    1.013e5,         // back pressure, Pa absolute
    333.15,          // K
    0.018,           // kg/mol
    0.95,            // compressibility factor
    1.30,            // Cp/Cv
    false,           // balanced bellows
    false            // rupture disc upstream
);

double area_m2 = psv.getRequiredArea();
String orifice = psv.getRecommendedOrifice(); // orifice of ONE valve
int valves = psv.getNumberOfValves();         // above 1 when the area is larger than T, 26 in2
double capacity_kg_s = psv.getTotalMassFlowCapacity(); // real capacity of all valves, not the input flow
```

Never report the orifice letter without `getNumberOfValves()`: a demand of 74 in² needs `3 x T`, not one T.

This exact gas call and the following liquid, two-phase and fire calls are exercised
by `ReliefValveSizingDocumentationTest`. See the complete tested unit contract in
[`relief_valve_sizing_api.md`](../../../docs/safety/relief_valve_sizing_api.md).
The selected standard area is a screening result, not a vendor capacity certificate.

The gas area assumes full valve lift. At high back pressure, check
`ReliefValveSizing.backPressureWarnings(...)` (in `runRelief`: `warnings`). For a
balanced-bellows valve, give the supplier's back pressure factor (`suppliedKb` in
Java, `bellowsBackPressureFactor` in `runRelief`). Give the built-up part of the
back pressure separately when it is known (`builtUpBackPressure_bar`).

## Pattern 2 — Wetted-area fire heat-input screening

```java
double Q_fire_W = ReliefValveSizing.calculateAPI521FireHeatInput(
    80.0, // wetted area, m2
    true, // adequate drainage
    true  // prompt firefighting is credited for this scenario
);
```

This helper is not a vessel energy-inventory simulation. Use an actual dynamic
vessel, declared heat input and a connected relief device to study pressure response.
Do not substitute an assumed latent heat for a phase/enthalpy calculation or invent
an insulation/firefighting credit not implemented and supported by project evidence.

## Pattern 3 — Liquid area screening

```java
import neqsim.process.util.fire.ReliefValveSizing.LiquidPSVSizingResult;

LiquidPSVSizingResult lpsv = ReliefValveSizing.calculateLiquidReliefArea(
    50.0 / 3600.0, // m3/s at relieving conditions
    850.0,         // kg/m3
    25.0e5,        // set pressure, Pa absolute
    0.10,          // explicit example overpressure fraction
    1.013e5,       // back pressure, Pa absolute
    0.004,         // dynamic viscosity, Pa s
    false          // balanced bellows
);
```

Kv uses the Reynolds number in the selected standard orifice, as in API 520 (`getReynoldsNumber()`). NeqSim 3.32.0 and
earlier used the calculated area, which gave too small areas for thick oil (593 instead of 688 mm2 for 0.012 m3/s at
5 Pa s): calculate them again. When `isViscosityCorrectionAtLimit()` is true, Kv is held at 0.2 and the area can be too
small; ask for a capacity that is tested for the viscosity.

## Pattern 4 — Two-phase area screening

```java
double area = ReliefValveSizing.calculateTwoPhaseReliefArea(
    30000.0 / 3600.0, // kg/s
    80.0e5,          // set pressure, Pa absolute
    0.10,            // explicit example overpressure fraction
    5.0e5,           // back pressure, Pa absolute
    373.15,          // K
    0.30,            // gas mass fraction
    50.0,            // gas density, kg/m3
    700.0,           // liquid density, kg/m3
    250000.0,        // latent heat, J/kg
    2500.0           // liquid heat capacity, J/(kg K)
);
```

This gives 906 mm2. Use it only for a mixture at boiling conditions, or liquid at its boiling point (gas fraction 0),
not for liquid below its boiling point. `calculateTwoPhaseNozzle(...)` gives omega, the critical pressure ratio and the
mass flux for a check; `runRelief` returns them in `nozzleFlow`. Two-phase areas from NeqSim 3.32.0 and earlier are 2 to
15 times too small: calculate them again.

## Pattern 4b — Integrated Overpressure Study (TR3001 / API 521)

For a full overpressure-protection study on one protected item — enumerate
credible relief contingencies, pick the governing case, size the PSV, and check
acceptance — use `neqsim.process.safety.overpressure`. Each cause calculator is
fluent and returns an immutable `ReliefScenario`; the engine sizes all credible demands with the applicable vapour, liquid or
two-phase method and selects the largest required area. The highest mass rate controls the individual disposal load.

```java
import neqsim.process.safety.overpressure.*;

// 1. Cause scenarios (fluent → ReliefScenario)
ReliefScenario blocked = new BlockedOutletRelief().setName("Blocked gas outlet")
    .setInflowRateKgPerHr(36000.0).setReliefPressureBara(50.0)
    .setReliefTemperatureC(20.0).setFluid(gas).calculate();
ReliefScenario fire = new FireCaseRelief().setName("Pool fire")
    .setVesselDiameterM(2.0).setWettedHeightM(3.0)   // or setWettedAreaM2(..)
    .setHasDrainage(true).setHasFireFighting(true)
    .setReliefPressureBara(60.0)
    .setFluid(vesselLiquid).calculate();              // latent heat from the vessel liquid

// 2. Engine: governing case + sizing + acceptance
ProtectedItem item = new ProtectedItem("V-100", 100.0)   // tag, MAWP [bara]
    .setReliefSetPressureBara(100.0).setBackPressureBara(1.5);
OverpressureStudyResult result = new OverpressureProtectionStudy(item)
    .addScenario(blocked).addScenario(fire).evaluate();

result.getGoverningScenario().getName();   // worst credible case
result.getRequiredAreaIn2();               // API 526 required orifice area
result.getRecommendedOrifice();            // orifice letter
result.isCapacityAdequate();               // false when one orifice is not enough; see getWarnings()
result.getAcceptance().getAccumulationFraction();  // vs 1.10 / 1.16 / 1.21

// 3. TR3001 compliance findings (PASS/FAIL/NEEDS_REVIEW)
List<ComplianceFinding> findings = new TR3001ComplianceChecker().check(result);
boolean compliant = new TR3001ComplianceChecker().isCompliant(findings);

// 4. Roll relief loads up to a disposal header (API 521 §5.3)
ReliefDisposalResult disposal = new ReliefDisposalNetwork("Fire zone 1")
    .addRelief(resultA, true).addRelief(resultB, true).calculate();
disposal.getTotalSimultaneousKgPerS();   // simultaneous header load
disposal.getPeakSingleKgPerS();          // largest single contributor
disposal.getGoverningContributor();
```

- Cause calculators: `BlockedOutletRelief`, `CheckValveLeakRelief`,
  `ControlValveFailureRelief`, `TubeRuptureRelief`, `FireCaseRelief`.
- Always supply the fluid. Without it the leak and valve classes can only assume gas, and the fire
  class uses 350 kJ/kg. With it, liquid, two-phase and dense gas (Z below 0.8) get the real flow, and
  the scenario has the phase after the restriction. Search the assumptions for `WARNING`.
- `FireCaseRelief`: give the vessel content, not a gas sample. The latent heat is found at the bubble
  point for the relief pressure. Set `setLatentHeatJPerKg` only when you have a better value.
- `ControlValveFailureRelief.setCv` uses IEC 60534-2-1 with xT 0.75 and FL 0.90. Set
  `setPressureDropRatioFactor` and `setLiquidPressureRecoveryFactor` from the valve data sheet.
- Set `ReliefScenario` phase to `LIQUID` (with `densityKgPerM3`/`viscosityPaS`)
  or `TWO_PHASE` (with `gasMassFraction`, `gasDensityKgPerM3`,
  `liquidDensityKgPerM3`, `latentHeatJPerKg`, `liquidHeatCapacityJPerKgK`) to
  trigger the matching sizing path; missing two-phase inputs are reported as warnings.
- The engine's screening factors are not universal code limits. Record the protected
  item's MAWP, gauge/absolute basis, contingency, number of installed devices,
  governing edition and project-approved accumulation criterion separately.
- Verified by `OverpressureProtectionStudyTest`, `OverpressureExtensionsTest` and
  `ReliefLoadPhaseTest`.

> **Adequacy is judged by AREA.** For gas, `calculateRequiredArea` and
> `calculateMassFlowCapacity` use the same nozzle equation, so the required area
> passes the required flow within 0.1% (no rupture disk or supplied `Kb`). NeqSim
> 3.32.0 and older gave up to about 3 times too large area in subcritical flow.
> The liquid and two-phase methods have no matching capacity method.

### PSV in process JSON

A `SafetyValve` unit with `pressureSpec` is closed in steady state below the set pressure. Its `reliefSizing`
property sizes the orifice for fire, blocked-outlet and thermal-expansion cases from the solved flowsheet. Fields
and an example: [JSON guide](../../../docs/integration/web_api_json_process_builder.md#safety-valves). In Java, call
`setClosedBelowSetPressure(true)` and `setReliefSizingBasis(...)`, then `SafetyValveReliefSizing.calculate(valve)`.

## Pattern 5 — Flare Tip & Stack (API 537 + 521 §6)

```java
import neqsim.process.equipment.flare.Flare;

Flare flare = new Flare("MainFlare");
flare.setInletStream(reliefStream);
flare.setRadiantFraction(0.30);                // typical 0.20–0.40
flare.setTipDiameter(0.5);                     // m
flare.setDesignHeatDutyCapacity(150.0, "MW");
flare.run(UUID.randomUUID());

// Radiation at ground distance
double q_Wm2 = flare.estimateRadiationHeatFlux(75.0);   // 75 m
double dSafe = flare.radiationDistanceForFlux(4730.0);  // example 4.73 kW/m2 threshold
```

Illustrative radiation screening levels; verify the applicable exposure duration,
receptor location and governing project/standard basis before acceptance:

| Receiver                           | Allowable flux (kW/m²)      |
| ---------------------------------- | --------------------------- |
| Personnel — emergency only         | 9.46                        |
| Personnel — escape (≤1 min)        | 6.31                        |
| Property line / 2-min escape       | 4.73                        |
| Solar background                   | ~1.0 (subtract from above)  |

### Pattern 5b — Detailed Flare Flame & Sterile-Zone (API 537)

For sterile-zone radii, wind-tilted flame geometry, and flare noise, use
`Api537FlareFlameModel` (Kent 1968 flame length + tilt + iso-flux solver):

```java
import neqsim.process.safety.fire.Api537FlareFlameModel;

Api537FlareFlameModel flame = new Api537FlareFlameModel(
        50.0,      // relief mass flow [kg/s]
        50.0e6,    // heat of combustion [J/kg]
        0.20,      // radiant fraction
        200.0)     // tip exit velocity [m/s]
    .setStackHeightM(40.0)
    .setWindSpeedMPerS(10.0);

double lFlame = flame.flameLengthM();
double tilt   = flame.flameTiltRad();
double r158   = flame.sterileZoneRadiusM(Api537FlareFlameModel.FLUX_1_58_KW); // ~personnel continuous
double r473   = flame.sterileZoneRadiusM(Api537FlareFlameModel.FLUX_4_73_KW); // property line
double r946   = flame.sterileZoneRadiusM(Api537FlareFlameModel.FLUX_9_46_KW); // emergency-only
double q75    = flame.heatFluxAtGroundDistance(75.0);  // W/m²
double pwl    = flame.soundPowerLevelDb();
double spl    = flame.soundPressureLevelDb(100.0);
```

Verified by `Api537FlareFlameModelTest`. Radii are nested (lower flux reaches
further); flame tilts downwind and the tip moves horizontally with wind speed.
Height and wind speed must be finite and nonnegative. Transmissivity must be a
finite fraction in [0, 1]. Invalid values throw `IllegalArgumentException`.

## Pattern 6 — Plant Load Summation

For each contingency (general power failure, total reflux failure, fire zone):
1. List PSVs that lift simultaneously
2. Sum mass flows at each PSV at its **relieving** conditions. Use the total capacity of the selected
   orifices, which is larger than the required relief rate
3. Pick the **governing** contingency (highest header load)
4. Size the flare for that load

```java
double totalReliefLoad = psvs.stream()
    .filter(p -> isActiveDuring(p, contingency))
    .mapToDouble(p -> p.getTotalMassFlowCapacity())
    .sum();
```

For **simultaneous blowdown** contingencies (multiple BDVs into one header), use
`MultiVesselBlowdownStudy` (see `neqsim-depressurization-mdmt`) — it superimposes
the transient blowdown curves on a common time grid and reports the **peak**
combined header mass flow and the header Mach at that instant, which is the load
that actually sizes the header.

## Pattern 7 — Header Back-Pressure & Mach

Use the actual downstream stream/header pressure in the connected hydraulic model.
Distinguish superimposed from built-up back pressure and evaluate the selected valve's
certified operating envelope. A conventional/balanced/pilot label does not by itself
justify a fixed allowable percentage or correction factor.

`SafetyReliefValve` exposes `setValveType`, `setBackpressureSensitivity` and `setKbMax`
for its empirical response model. These parameters do not replace certified vendor
curves. Legacy `SafetyValve` uses `setPressureSpec` in bara; it has no
`setSetPressure`, `setBackPressure` or `getBackPressureCorrectionFactor` APIs.
Do not call those nonexistent overloads or pass barg to a bara setter.

### Solving the header network: `FlareHeaderNetwork`

`neqsim.process.equipment.flare.network.FlareHeaderNetwork` is the unit operation for the header
system: sources (relief, blowdown and control valves), pipes, tees, parallel and looped headers, a
knock-out drum and the tip. It gives the static and total back pressure of every source, static
pressure, temperature, Mach number and rho v2 at both ends of every pipe, and the Mach number at
the tip exit. It finds the flow direction of the pipes in loops. Doc with tested examples:
`docs/process/equipment/flare_header_network.md`.

```java
FlareHeaderNetwork header = new FlareHeaderNetwork("HP flare");
header.addSource(new FlareNetworkSource("PSV-A", "outlet A", gas, 30.0, 320.0, 4.0)); // bara, K, kg/s
header.addSource(FlareNetworkSource.fromValve("BDV", "outlet B", blowdownValve)); // follows the process
header.addPipe(new FlareNetworkPipe("tail A", "outlet A", "tee", 0.20, 15.0) // from, to, ID m, length m
    .setFittingLoss(0.0, 60.0).setWallThickness(0.0082).setMachLimit(0.7));
header.addPipe(new FlareNetworkPipe("tail B", "outlet B", "tee", 0.20, 15.0).setMachLimit(0.7));
header.addPipe(new FlareNetworkPipe("header", "tee", "tip", 0.30, 80.0).setMachLimit(0.6).setRhoV2Limit(200000.0));
header.addNode(FlareNetworkNode.tee("tee", "tail B", 90.0)); // branch pipe and angle
header.addNode(FlareNetworkNode.tip("tip") // or a vendor curve / loss coefficient
    .setExitDiameter(0.25).setExitMachLimit(1.0)); // tip exit bore, m, and its Mach limit
header.run(); // or process.add(header) after the valves; header.getOutletStream() feeds a Flare
double back = header.getSource("PSV-A").getBackPressure(); // static, bara
double total = header.getSource("PSV-A").getTotalBackPressure(); // static + rho v2 / 2, bara
double tipMach = header.getTipExitMach(); // 1 with a warning if the exit is sonic
double tipPressure = header.getTipExitPressure(); // bara, above atmospheric if the exit is sonic
List<String> reversed = header.getReversedPipes(); // pipes that flow against the direction given
List<String> violations = header.getLimitViolations(); // Mach, rho v2, allowable back pressure
double perValve = header.findMaximumSourceFlow(Arrays.asList("PSV-A"), 1.0, 12.0, 0.01); // kg/s
double aivMargin = Tr1951AivNetwork.fromFlareNetwork(header, true).worstMarginDb(); // positive fails
```

Rules that keep the result right:

- Run `validate()` first; it names every node that must be declared (tee, knock-out drum, tip)
  and the fix. A tee needs its branch pipe; for a branch that is not at 90 degrees also
  `setAngleRunPipe`.
- Set limits on **every** pipe class, including pipes that carry only control-valve flow. Their
  Mach number rises when the PSV rate falls, because the header pressure falls.
- Give each pipe in the direction it is drawn. The network finds the flow direction of loop pipes
  for the source flows of the case: it turns pipes that cannot carry the flow as given and pipes
  that get no flow in the solution. Do not take directions from another solver or fix them by
  hand. Read `getReversedPipes()`; the set changes with the relief case (six pipes with all valves
  open and four with only the control valves in the network measured below). A warning "carries
  no flow" marks a cross-link whose end pressures differ by less than the tee loss.
- Classify pipes (tail pipe, sub-header, main header, drum-to-tip header) from the solved flow
  direction (`getInletNode()`, `getOutletNode()`), not from the from and to nodes given.
- The back-pressure limit of `setAllowableBackPressure` is checked on the static pressure. Compare
  `getTotalBackPressure()` yourself if the criterion is on total pressure.
- Read `getWarnings()`: choked pipes, a sonic contraction at a valve outlet flange, a source
  whose back pressure is not below its upstream pressure, liquid found by an equilibrium flash.
- Transient: `runTransient` is quasi-steady and keeps peak back pressure, Mach and rho v2. Check
  `getResidenceTime()` against the time scale of the source flows.

Measured 1 December 2026 against a commercial steady-state flare network solver (SRK, isenthalpic)
on one looped network with 6 sources, 61 pipes, 39 tees, a knock-out drum and a tip curve, at four
PSV rates: back pressure within 0.32 %, Mach within 0.006, pipe pressure within 0.52 %, flow split
within 0.18 %. The inlet pressure of a choked pipe differs (13 % in one 0.075 m pipe). Single-phase
gas only. With the pipes given as drawn in the reference model (six loop pipes against the flow) the
same six directions were found and the results did not change. With only the control valves
relieving, 1.1884 bara at the closed safety valves against 1.1881 bara in the reference. Solution
time 0.1 to 0.6 s per case against 20 to 240 s in the reference solver.

Check header hydraulics and project Mach/velocity criteria separately. Include the
actual relief line and disposal destination in the canonical P&ID; a drawn off-page
connector alone is not a simulated flare network or validated back-pressure model.

## Pattern 7b — Maximum PSV rate into a flare network (AIV, Mach, back pressure)

Use `neqsim.process.safety.overpressure.PsvFlareRateLimit` when the question is "what
is the largest rate this PSV group can relieve" rather than "is this rate acceptable".
Feed it flare-solver data (`FlareHeaderNetwork` or another flare network solver) at three or more
PSV rates: PSV outlet back pressure per source, Mach utilisation on the flow path and
back-pressure utilisation. It returns the rate at which each limit is reached and the
governing one; AIV is evaluated per pipe along each route with TR1951 v7.03 equations
(a) source level, (b) 0.06 L/Di attenuation, (d) energy sum of sources sharing a pipe
and (e) acceptance 173.6 - 0.125 Di/t. Pipes shared by several PSVs must be the same
`RouteSegment` object so their levels add. Add control valves that relieve in the same
scenario with `addFixedSource`. Doc: `docs/safety/psv_flare_rate_limit.md`.

Ask before running, because each one moved the answer more than the hydraulics in a
study of four 8 inch PSVs into an 18/20/36 inch header (2026-11-30):

- whether the TR1951 7.3 +5 dB PSV credit applies (51.8 versus 93.7 t/h per PSV; with
  the credit Mach governs instead of AIV);
- the relieving-pressure definition (protected equipment versus PSV inlet) and whether
  every PSV in the scenario relieves simultaneously (one source in that file was 13 kg/h);
- the control valve datasheet if a Cg is wanted: xT, C1, upstream temperature and the
  line downstream of the valve.

Flare solvers often do not converge at low PSV rates while the AIV limit lies below the
converged range. Fit the back pressure (`Source.setBackPressureData`, quadratic) from the
converged points and say in the report that the AIV-limited rate is extrapolated.
Cross-check: the TR1951 equation (a) level must agree with the solver's own source sound
power level (a commercial solver agreed to 0.01 dB). All AIV methods in NeqSim use this equation
(kg/s and K); up to NeqSim 3.32 `AcousticInducedVibrationScreening.screen` was 9.9 dB higher.

PSV inlet pressure at the limiting rate: `PsvFlareRateLimit.psvInletPressure(prel,
dpRef, rate, rateRef)` scales the solver's inlet-line loss with flow squared.

For the control valve that feeds the PSVs, `getCg()` is Cv x 1360 (ISA US-unit constant),
not a vendor Cg. Use `valve.getCg(c1)` with the vendor C1, or
`ControlValveSizing.c1FromXt(xT)` = 39.76 sqrt(xT) when only xT is known.

### Work process: all criteria simultaneously (flare capacity, PSV inlet, control-valve Cg)

When the basis lists several criteria, the accepted rate is the highest rate at which all of
them pass at the same time. Typical criteria are built-up back pressure, Mach per pipe class,
flare-tip Mach, rho v2 in every pipe and AIV. The governing criterion is only the first one to
fail. A study of four PSVs (2026-11-30) applied this method: it found 206.6 t/h in total, with
TR1951 AIV governing and every other criterion at 0.94 or below.

A commonly requested basis, to use when the requester gives no other and to confirm with them:
total back pressure at each PSV outlet 12 barg; Mach 0.7 in tail pipes, 0.8 in all headers upstream
of the knock-out drum and 1.0 from the drum to the tip and at the tip exit; rho v2 200 000 kg/(m s2) in
every flowing pipe; AIV against the project limits. A design standard can set a lower header limit
(often 0.6): record the basis as an assumption and report the rate at that limit too. In the study
below, 0.6 gave 401 t/h and 0.8 about 536 t/h, with rho v2 in the sub-header then governing.
At the accepted rate, report as findings (with the rate at which each is reached): the PSV vendor
allowable back pressure and 30 % of set pressure for balanced valves, the inlet 3 % rule, and the PSV
capacity at the calculated back pressure against the flow per operating PSV.

1. Run the scenario with the PSV rates scaled together, so the split stays equal in every
   trial. In NeqSim, `FlareHeaderNetwork.findMaximumSourceFlow` does this search for the Mach,
   rho v2 and back-pressure limits set on the pipes and sources; with an external solver, scale
   the rates yourself. Use a coarse sweep first, then a second sweep that brackets the boundary. Report
   only converged solves as "final accepted" and "first failed". Name trial factors so they
   stay distinct at three decimals.
   A study of four PSVs was repeated in NeqSim alone on 2026-12-01 (network data from the model
   file, pipes as drawn): maximum rate 100 703 kg/h per PSV against 100 328 kg/h (+0.37 %), the
   same governing pipe and criterion, the same verdict in 34 of 37 trials (the three others lie
   between the two limits), 0.15 s per solve. A model file is then needed only as the source of
   the network data.
2. Evaluate each trial against every criterion. In Python, the community skill
   `neqsim-unisim-flare-automation` provides this as `evaluate_run` and `select_trials`
   (pipe classes, tip exit-plane Mach, rho v2 in all flowing pipes, built-up back pressure).
   In Java, add each criterion as a utilisation curve with
   `PsvFlareRateLimit.addUtilisationLimit(name, factors, valueOverLimit)`. `evaluate` then
   returns the passing boundary before the first exceedance in the requested interval. It checks
   linear interpolation knots and quadratic extrema, and bounds AIV between trial factors.
   `failingCriteria(f, credit)` and `utilisation(f, credit)` give the trial record.
3. Check rho v2 and Mach in pipes that carry only control-valve flow as well. In that study the
   highest rho v2 (94 % of the limit) was in a control-valve line, independent of the PSV rate, and
   the Mach number of a short control-valve tail pipe rose from 0.48 to 0.83 as the PSV rate fell
   from 100 to 50 %. Include pipes that flow against their drawn direction in a looped header.
4. PSV inlet pressure when the relieving pressure is set at the PSV inlet flange: calculate
   backward from the flange through the isometrics. Include friction, fittings, elevation and
   acceleration, give each header section the flow of the PSVs downstream of it, and use the
   path that needs the highest pressure. In NeqSim, take a `FlareGasStream.atConditions` at the
   flange state and call `FlareCompressibleFlow.pipeInletPressure` for each piece (a
   `FlareNetworkPipe` with length, rise and fittings K = A + B fT) and
   `FlareCompressibleFlow.staticFromTotal` where the bore or the flow changes. That gave 33.290
   bara against 33.285 bara from an isothermal step integration (2026-12-01).
   `PsvFlareRateLimit.requiredUpstreamPressure` covers the simple flow-squared case. Check the
   non-recoverable loss against 3 % of set pressure.
5. Control-valve P2: find where the valve sits before sizing it, using the P&ID. In that study
   the valve was the inlet separator gas-outlet PCV with the PSVs directly downstream.
   P2 is the static pressure at its outlet flange: the PSV take-off pressure plus the loss in the
   line between them, including the velocity change at the outlet expander. Size the valve to
   IEC 60534-2-1 with `ControlValveSizing_IEC_60534.sizeControlValveGas` and the datasheet C1
   (`setxT((C1/39.76)^2)`), check choked flow, the travel at the rated Cg, outlet Mach and TR1951
   AIV downstream of the valve. If the mass-flow form W = N6 C Y sqrt(x P1 rho1) is written out
   with pressure in bar, N6 = 27.3 gives Cv and N6 = 31.6 gives Kv: a result with 27.3 is already
   Cv and must not be multiplied by 1.156 again (a study of 2026-11-30 overstated Cv by 15.6 %
   that way; found on 2026-12-01 by comparing with the NeqSim class). Use the Fisher universal gas
   equation as an independent check (Q = sqrt(520/(G T)) Cg P1 sin(...)); it is for ideal gas, so
   multiply its Cg by sqrt(Z1). The two then agreed within 1 % (31 177 against 31 480).
6. Size the control valve over a range of upstream pressures as well as the design value (for
   example from the given pressure up to the design pressure of the upstream vessel) and plot
   upstream pressure against Cg, with choked flow, travel at the rated Cg, the flow the existing
   valve would pass and AIV downstream of the valve at each pressure. A bigger valve raises the
   fail-open relief rate: screen PSV capacity, flare capacity, valve AIV, the upstream separator
   and the downstream system before recommending it.
7. The AIV source level uses the static PSV back pressure
   (`FlareNetworkSource.getBackPressure()`). Total pressure gives a level about 0.1 dB lower.
8. When the project AIV basis is the TR1951 calculation spreadsheet (Rev. 2.00), check every trial
   flow against its Start and End limits, columns X and Z. Use either the sheet itself (enter the PSV
   flow and outlet pressures, then recalculate) or
   `neqsim.process.safety.vibration.Tr1951AivNetwork`, which reproduces the sheet to 0.001 dB. The
   sheet's credits can move the governing criterion: 6.56 dB for 60 min duration, and +5 dB design
   improvement at the Start of the PSV source segments. In that study the maximum flow went from
   207 t/h (AIV) to 375 t/h (main-header Mach). `Tr1951AivNetwork.fromFlareNetwork` builds the
   segments from a solved `FlareHeaderNetwork`. Report a row without a duration entry; it gets no
   credit and becomes the worst AIV row.

## Pattern 8 — Dispersion of Unignited Release

```java
FlareDispersionSurrogateDTO disp = flare.getDispersionSurrogate();
// Use to bound H2S / SO2 ground concentration vs. IDLH/ERPG-2
```

For a governed production-readiness record, use
`neqsim.process.engineering.safety.FlareConsequenceCalculation`. It combines explicit
point-source radiation, neutral Gaussian centerline dispersion, spherical noise spreading,
and tip-Mach constraints in one typed result with uncertainty and provenance. Set
`productionQualification=true` only with standards/evidence references and
`consequenceMethodApplicability=approved`. This is a screening interface, not a substitute
for validated complex-terrain, stability-class, toxic, combustion, or detailed acoustic
modeling.

## Steady dry-gas discharge into one header

Choose by the question: `FlareHeaderNetwork` (Pattern 7) answers "what are the back pressure and
Mach number at these relief flows" for a header system of any layout; `SteadyFlareGasNetwork`
answers "how much can these fixed-opening devices discharge into one header and tip".

Use `SteadyFlareGasNetwork.rate` for the simultaneous fixed-opening capacity of tagged branches
with individual inlet and tailpipe losses. Supply the project device pressure limits, gas properties,
pipe geometry and tip characteristic. Use `SteadyFlareGasNetwork.TipCurve` for rated dry-gas
flow (kg/s) and absolute tip-inlet pressure (bara) points on the modeled gas and outlet basis.
Inspect each capacity and outlet-pressure margin alongside
the network mass residual and pipe Mach values. For a blowdown history, recreate the source
pressures and openings at the common sampled peak and call `ratePeakGasCapacity`. See the
[worked gas-network example](../../../docs/safety/depressurization_per_API_521.md#steady-dry-gas-capacity-at-a-coincident-load).

## Common Mistakes

| Mistake                                                   | Fix                                                                  |
| --------------------------------------------------------- | -------------------------------------------------------------------- |
| Treating a sample accumulation fraction as code approval   | Establish the contingency, applicable code/edition and pressure basis; declare the approved criterion |
| Wetted area = total surface                               | Establish actual wetted geometry, fire exposure and applicable standard limits |
| Inventing drainage, insulation or firefighting credit      | Verify project evidence and the exact helper implementation; the smaller coefficient requires adequate drainage and prompt firefighting |
| Adding all PSV capacities for header                      | Use the governing **contingency**, not sum of nameplate capacities   |
| Assuming a discharge coefficient from a service label     | Obtain the applicable certified/vendor coefficient and correction-factor basis |
| Ignoring Mach and built-up pressure in the header          | Evaluate actual compressible hydraulics; a project Mach margin is not the sonic choking condition |
| Ignoring inlet-line loss and valve/system interaction      | Check applicable installation criteria and engineering-analysis requirements; a pressure-loss percentage alone does not prove chatter |
| Treating an API 526 letter as certified relief adequacy    | Check selected area, service, certified coefficients and vendor capacity; apply project margin explicitly |
| Comparing `getCg()` with a vendor Cg                       | `getCg()` is Cv x 1360; use `getCg(c1)` with the vendor C1 (or `ControlValveSizing.c1FromXt`) |
| Checking AIV only in the PSV tail pipe                     | Evaluate every pipe to the flare tip and add the sources that share it (`PsvFlareRateLimit`, `Tr1951AivNetwork.fromFlareNetwork`); a shared sub-header governed in one study |
| Leaving out a tip exit narrower than the stack             | Give the vendor curve, or `setExitDiameter` without one: a sonic exit raises the back pressure of every source (2.2 to 3.5 bara in an invented case with a 0.35 m exit on a 0.59 m stack, 2026-12-24) |
| Setting Mach limits only on the PSV route                  | Set limits on every pipe of `FlareHeaderNetwork`; control-valve tail pipes speed up when the header pressure falls |

## Validation Checklist

- [ ] Each contingency has a documented worst-case mass flow
- [ ] Wetted-area calculation records geometry, exposure and applicable limits
- [ ] Drainage / insulation credits supported by P&ID review
- [ ] Header hydraulics meet the declared project Mach/velocity criteria at peak load
- [ ] Superimposed/built-up back pressure meets the selected device's approved envelope
- [ ] Inlet-line losses and stability meet applicable installation/vendor requirements
- [ ] Radiation meets the declared location, exposure-time and background criteria
- [ ] Dispersion check at flame-out (toxic species)
- [ ] Results saved to `results.json` under `relief_system` with PSV table + flare load summary

## Related Skills

- [`neqsim-process-safety`](../neqsim-process-safety/SKILL.md) — when PSV is the IPL of last resort in LOPA
- [`neqsim-firewater-deluge-design`](../neqsim-firewater-deluge-design/SKILL.md) — fire-water demand for the area, which competes with the relief and flare load for the same simultaneous-demand budget
- [`neqsim-trapped-liquid-fire-rupture`](../neqsim-trapped-liquid-fire-rupture/SKILL.md) — blocked-in liquid fire rupture screening before thermal relief/PFP decisions
- [`neqsim-depressurization-mdmt`](../neqsim-depressurization-mdmt/SKILL.md) — blowdown transients + `MultiVesselBlowdownStudy` for coupled header loads
- [`neqsim-consequence-analysis`](../neqsim-consequence-analysis/SKILL.md) — `Api537FlareFlameModel` radiation/noise and hazardous-area zoning
- [`neqsim-dynamic-simulation`](../neqsim-dynamic-simulation/SKILL.md) — depressurization (blowdown) is separate from PSV
- [`neqsim-mechanical-design`](../neqsim-api-patterns/SKILL.md) — PSV mechanical via `SafetyValveMechanicalDesign`
- [`neqsim-standards-lookup`](../neqsim-standards-lookup/SKILL.md) — API 520 / 521 / 526 / 537
