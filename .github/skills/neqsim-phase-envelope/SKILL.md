---
name: neqsim-phase-envelope
description: "Generate, plot, interpret, validate, and troubleshoot NeqSim PT phase envelopes. USE WHEN: calculating phase envelopes, dew and bubble curves, cricondenbar, cricondentherm, critical points, retrograde regions, envelope segments, or fixing Michelsen continuation and singular-Jacobian failures caused by zero or trace components."
last_verified: "2027-01-02"
---

# NeqSim PT Phase Envelopes

## Overview

Use this skill to generate physically interpretable PT phase envelopes and to modify the
Michelsen continuation solver safely. Prefer the structured segment API, verify branch
identity from physics, and preserve the caller's thermodynamic system.

## Route the Task

- Use `@thermo-fluid` for envelope generation, plotting, properties, and solver defects.
- Chain to `neqsim-eos-regression` or `@pvt-simulation` when matching lab data or tuning EOS parameters.
- Chain to `neqsim-flow-assurance` for operating-path, hydrate, wax, or pipeline assessments.
- Chain to `neqsim-ccs-hydrogen` for CO2/H2 impurity envelopes.
- Chain to `neqsim-troubleshooting` when continuation does not converge or output is incomplete.

## Workflow

### 1. Verify the API and inputs

Read these sources before generating or changing code:

- `ThermodynamicOperations.calcPTphaseEnvelope(...)` and `getEnvelopeSegments()`
- `PTPhaseEnvelopeMichelsen` result getters and continuation settings
- `EnvelopeSegment` getters and `PhaseType`
- Neighboring tests in `PTPhaseEnvelopeMichelsenTest`, `PTPhaseEnvelopeRobustnessTest`, and
  `PTPhaseEnvelopeSegmentsTest`

Validate that temperature is in K, pressure is in bara, component amounts are finite and
non-negative, and the mixing rule is set. Choose the EOS from the fluid chemistry, not from
the desired plot shape. For characterized feeds, record the unit of each normal boiling
point. Pass Celsius as the fifth argument `"C"` to `addTBPfraction2`; the four-argument
form expects kelvin. When converting to UMR-CPA, use the system returned by `setModel("UMR-CPA")`
and flash it before reading its equilibrium phases.

### 2. Handle zero and trace components correctly

The Michelsen Jacobian contains terms divided by overall mole fraction $z_i$. Components with
zero or numerically negligible $z_i$ can therefore make the Jacobian singular.

- Current `PTPhaseEnvelopeMichelsen` excludes components with $z_i < 10^{-12}$ from a private
  clone after composition initialization.
- Do not remove components from the caller's `SystemInterface`.
- Do not discard physically meaningful trace impurities at or above the threshold merely to
  obtain convergence. Their impact can be important for CO2 quality, water behavior, and H2S.
- When changing the threshold or filtering logic, add a regression proving both finite envelope
  output and unchanged caller composition.

### 3. Generate the envelope

```java
SystemInterface fluid = new SystemSrkEos(273.15 + 25.0, 50.0);
fluid.addComponent("methane", 0.85);
fluid.addComponent("ethane", 0.10);
fluid.addComponent("propane", 0.05);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
ops.calcPTphaseEnvelope(true, 1.0);

List<EnvelopeSegment> segments = ops.getEnvelopeSegments();
double[] cricondenbar = ops.get("cricondenbar");
double[] cricondentherm = ops.get("cricondentherm");
```

Use `calcPTphaseEnvelope(true, lowPressureBara)` when the start side and lower pressure
matter. Use the no-argument overload for the standard calculation. When maintaining direct callers of the legacy
`PTphaseEnvelope` class, check both extremum coordinates for finite values before
interpreting them or reading their associated compositions. A trace with no valid
point publishes `NaN` for its temperature and pressure.

### 4. Consume structured segments by default

Use `getEnvelopeSegments()` for plotting, JSON export, and AI-generated analysis. Each segment
is contiguous and contains no `NaN` branch separators.

```java
for (EnvelopeSegment segment : ops.getEnvelopeSegments()) {
  double[] temperaturesK = segment.getTemperatures();
  double[] pressuresBara = segment.getPressures();
  EnvelopeSegment.PhaseType storedType = segment.getPhaseType();
  // Plot each segment independently; do not connect separate segments.
}
```

The legacy `ops.get("dewT")`, `ops.get("dewP")`, `ops.get("bubT")`, and
`ops.get("bubP")` arrays remain supported. They may contain intentional `NaN` values that mark
branch breaks. Never reject an envelope solely because these flat arrays contain `NaN`; reject
infinities and require finite physical points.

### 5. Classify physical branches

For `calcPTphaseEnvelope(true, 1.0)`, stored dew/bubble labels can be swapped by the historical
Michelsen tracing order. This applies to legacy array names and can affect `EnvelopeSegment`
stored `PhaseType` labels. Do not infer physical identity from a getter or enum name alone.

Classify the physical dew side as the branch containing the cricondentherm, normally the branch
with the highest finite temperature. The other side is the physical bubble branch. Preserve
segment boundaries while grouping segments by physical side.

```python
finite_a = branch_a_t[np.isfinite(branch_a_t)]
finite_b = branch_b_t[np.isfinite(branch_b_t)]
if finite_a.max() > finite_b.max():
    dew_t, dew_p = branch_a_t, branch_a_p
    bubble_t, bubble_p = branch_b_t, branch_b_p
else:
    dew_t, dew_p = branch_b_t, branch_b_p
    bubble_t, bubble_p = branch_a_t, branch_a_p
```

If the branches have overlapping maxima or an unusual topology, use the reported
cricondentherm point and critical-point continuity instead of relying only on maximum
temperature.

### 6. Validate the result

Distinguish a bounded incomplete trace from a closed vapor-liquid loop. Highly
asymmetric hydrocarbon boundaries may continue into liquid-liquid coexistence
after a critical crossing; legacy dew/bubble labels alone do not identify that
phase topology. A pressure- or point-limit exception retains converged diagnostic
segments, makes `isEnvelopeClosed()` false and leaves overall extrema NaN. Do not
silently publish retained maxima as cricondenbar/cricondentherm or remove a real
liquid-liquid branch to obtain closure. When the bubble line rises to low temperature after the critical point, the
trace does not throw. This happens with hydrogen, helium or neon, and with fluids that split into two liquids, such as
methane/nC10. The bubble line is open (`PTPhaseEnvelopeMichelsen.isBubbleLineOpen()`), the cricondentherm is complete, and the cricondenbar is the
highest pressure before the line rises again at low temperature (`NaN` when it never falls). Report it with that note.
With more than about 40 % hydrogen, much nitrogen, much H2S in methane, or a few percent of heavy oil in methane the dew
line itself rises to the pressure limit. Then `isDewLineOpen()` is true, the cricondentherm is complete, and there is no
cricondenbar below the limit.
With water, methanol, ethanol or a glycol, check `isAqueousDewLineSeparated()`. When it is true, the envelope and its
extrema are for the fluid without `getSeparatedComponents()`, and the aqueous dew line is in
`getAqueousDewLineTemperatures()`/`getAqueousDewLinePressures()`. Report both: liquid can form far outside the envelope.
The methane/n-hexane/nC10 SRK regression
and its independent direct-equation onset reference are in
`AsymmetricSrkLiquidLiquidEnvelopeTest` and
`neqsim-process/src/test/resources/neqsim/thermodynamicoperations/phaseenvelopeops/asymmetric-srk-liquid-liquid/`.


Require all applicable checks:

1. At least one non-empty structured segment.
2. At least one finite point on each expected physical branch.
3. No infinite temperatures or pressures.
4. Positive pressures and physically plausible temperatures.
5. Cricondentherm equals the maximum finite envelope temperature within numerical tolerance.
6. Cricondenbar equals the maximum finite envelope pressure within numerical tolerance.
7. Bubble and dew branches meet in the critical point: for a single-pass trace the last point of one
   segment and the first point of the next both equal `criticalPoint1`. A gap there means a release
   older than the controlled critical-point passage, or a failed passage.
8. The original fluid still has the same component count and composition.
9. Benchmark key points against lab, literature, or another trusted EOS implementation when
   results drive an engineering decision.

Do not require every flat-array value to be finite because `NaN` is the branch-break sentinel.

## Solver Change Protocol

When modifying `PTPhaseEnvelopeMichelsen` or `SysNewtonRhapsonPhaseEnvelope`:

1. Add a focused regression that fails before the code change.
2. Assert physical outputs, not only `assertDoesNotThrow`.
3. Cover zero fraction, near-zero fraction, ordinary gas, and a heavy/TBP mixture as relevant.
4. Verify the operation may use a filtered clone while the caller's system is unchanged.
5. Preserve two-pass continuation, critical-point handling, and segment construction.
6. Run the focused regression immediately after the first edit.
7. Run the full Michelsen and robustness test classes.
8. Run the focused Java 17 core test, Spotless, Checkstyle, and JavaDoc gates.

Focused Windows commands:

```powershell
.\mvnw.cmd test "-Dtest=PTPhaseEnvelopeMichelsenTest#testMethod"
.\mvnw.cmd test "-Dtest=PTPhaseEnvelopeMichelsenTest,PTPhaseEnvelopeRobustnessTest,PTPhaseEnvelopeSegmentsTest"
.\mvnw.cmd -pl :neqsim-process test "-Dtest=PTPhaseEnvelopeMichelsenTest#testMethod" "-Djacoco.skip=true"
.\mvnw.cmd spotless:apply
.\mvnw.cmd spotless:check
```

Use Java language features available to the Java 17 core target. Use Log4j2
rather than `System.out` or `System.err`.

## Troubleshooting

| Symptom | Likely cause | Action |
|---|---|---|
| Singular Jacobian or division by $z_i$ | Zero/negligible component reached continuation equations | Confirm the current private-clone filter runs after `init(0)`; never mutate the caller |
| Envelope arrays contain `NaN` | Intentional break between disjoint traced segments | Use `getEnvelopeSegments()` or split flat arrays on `NaN` |
| Bubble and dew labels look reversed | Historical stored-label behavior with bubble-first tracing | Classify from cricondentherm and physical topology |
| Empty or very short branch | Poor start point, extreme composition, unsuitable EOS, or continuation failure | Check logs, lower start pressure, simplify a clone for diagnosis, and compare with neighboring robustness tests |
| `IllegalStateException` "reached its pressure or point limit" although the dew curve and critical point look complete | NeqSim 3.32.0 or older with an asymmetric mixture such as methane/n-heptane, or a pressure limit below twice the highest dew point pressure. The bubble curve continues as a liquid-liquid boundary that rises to the pressure limit | Newer code returns the envelope with `isBubbleLineOpen()` true; else raise `setMaxPressure`, or read the segments from `ops.getOperation()` |
| `IllegalStateException` or a cricondenbar equal to the critical pressure for gas with 40 % hydrogen or more | NeqSim release before `isDewLineOpen()`. The critical pressure is not a cricondenbar there; two phases exist above it | Use code with `isDewLineOpen()`; else use the dew points for the cricondentherm only and report no cricondenbar |
| `IllegalStateException`, or a cricondentherm far from that of the dry gas, with water, methanol or glycol in the fluid | NeqSim release before `isAqueousDewLineSeparated()`. The trace followed the aqueous dew line; CO2 with 10 ppm water gave -37.6 °C instead of 29.7 °C without a warning | Use code with `isAqueousDewLineSeparated()`; else remove these components from a clone for the envelope, and calculate the aqueous dew point at fixed pressures |
| `IllegalStateException` "reached its pressure or point limit ... on dew trace" for nitrogen-rich gas or methane with a few percent of heavy oil | NeqSim code where `isDewLineOpen()` covers only hydrogen, helium and neon (4.0.0-alpha.2 or older) | Use newer code; else read the dew points from `ops.getOperation()`. The highest temperature is the cricondentherm when it lies at less than half the pressure limit |
| `isBubbleLineOpen()` is true without hydrogen, helium or neon | The rising part of the bubble curve is a liquid-liquid boundary, and it can lie inside another two-phase region | Confirm with a `TPflash` with `setMultiPhaseCheck(true)` on either side of the boundary; report the cricondenbar only when it is finite |
| Envelope with GERG-2008 or EOS-CG takes seconds, or PC-SAFT fails at the first point | NeqSim release before the analytical multi-fluid derivatives and the PC-SAFT derivative fix | Run on the source checkout classes |
| Gap between dew and bubble curves at the critical point | NeqSim release without the controlled critical-point passage (for example the PyPI JAR) | Upgrade to a release that includes it, or in a source checkout run on its classes (`devtools/neqsim_dev_setup.py`); the curves then share the critical point |
| `criticalPoint1` is `[0, 0]` and the cricondentherm is far too low for CO2/ethane, H2S/propane, H2S/ethane or another mixture with an azeotrope | NeqSim release before `isTopMissing()`. The trace stopped at the azeotrope without a warning; 80 % H2S in propane gave 226 K instead of 360 K | Use code with `isTopMissing()`; else scan with dew point flashes at fixed pressures |
| `isTopMissing()` is true | The trace ended before a critical point, as for methane with about 2 % nC20 or benzene | Do not report the cricondentherm or cricondenbar; start from the other side or scan with flashes |
| Unrealistic critical point | Wrong EOS, uncharacterized heavy end, bad composition, or unit error | Validate inputs, characterize plus fractions, and benchmark independently |
| Trace impurity disappears | Fraction is below the numerical filter threshold | Decide whether it is physically relevant; if so, use a defensible non-negligible composition and document sensitivity |
| Envelope reports a cricondentherm far colder than a direct flash finds liquid at | Michelsen continuation truncated the dew branch | Verify with a flash scan (below) before trusting any envelope on a lean gas with a small heavy tail |
| `dewPointTemperatureFlash` returns the initial temperature guess unchanged | Degenerate incipient-liquid seed | Fixed for zero-fraction water (see below). Water-free mixtures are checked with TP flashes and either give the right dew point or throw. For wet fluids, reseed near the expected root |
| Point dew point is on the cold (retrograde) branch, or above the cricondentherm | NeqSim up to 3.32.0: the flash took a false root | Newer versions always return the warm branch. With 3.32.0, seed the flash at the cricondentherm temperature, assert `T_dew <= T_cricondentherm`, and check with a TP flash 1 K on each side |

### Always Cross-Check a Lean Gas With a Flash Scan

On a lean gas with a small heavy tail the Michelsen continuation can **truncate the dew
branch and still return a plausible-looking envelope**. Observed on a 90.5 mol% methane
gas-cap gas with 0.25 mol% C7+: `calcPTphaseEnvelope(true, 1.0)` reported a
cricondentherm of −66 °C, while a direct `TPflash` at 6 °C and 45 bara found 0.9 mol%
liquid — the true cricondentherm was +41 °C. Nothing in the envelope output flagged the
truncation, and the error would have hidden the whole liquid-handling and slugging issue
for a subsea tie-back.

Cheap guard: bisect on the phase count at one or two pressures and compare.

```python
def dew_point_temperature(fluid, pressure_bara, t_high=90.0, t_low=-60.0):
    """Upper (retrograde) dew temperature by bisection on the phase count."""
    lo, hi = t_low, t_high
    for _ in range(40):
        mid = 0.5 * (lo + hi)
        w = fluid.clone()
        w.setTemperature(273.15 + mid)
        w.setPressure(pressure_bara)
        ThermodynamicOperations(w).TPflash()
        if int(w.getNumberOfPhases()) > 1:
            lo = mid
        else:
            hi = mid
    return 0.5 * (lo + hi)
```

If the scan and the envelope disagree by more than a few kelvin, trust the scan and
report the envelope as unreliable for that fluid.

### Dew Pressure of a Lean Gas Condensate: Do Not Trust dewPointPressureFlash Alone

Observed (Sprø/Drø task, SRK, 86.3 % methane, 6.5 % ethane, 1.0 mol % C7+ TBP, GOR 13 700 Sm3/Sm3):
`dewPointPressureFlash()` started at 200 bara returned **0.46 bara at 40 °C** and 225 / 215 bara at 60 / 90 °C,
while a TP-flash phase-count scan from 600 bara down (bisection on the phase count) gave 210 / 200 / 164 bara and
`RobustPhaseEnvelope` gave a cricondenbar of 211 bara. Use the scan (step down 10 bara until two phases appear,
then bisect) and keep `RobustPhaseEnvelope` as the cricondenbar bound; require `p_dew(T) <= cricondenbar`.

### Point Dew-Point Flashes on Wet Gas

`ThermodynamicOperations.dewPointTemperatureFlash()` seeds an aqueous incipient
liquid whenever water carries moles, so on a wet gas it returns the **water** dew
point. For a hydrocarbon dew point, clone the fluid and
`removeComponent("water")` first.

Versions after 3.32.0 check the answer for water-free, nonreactive mixtures and return the upper
(warm) dew branch from any start temperature, or throw when no dew point exists. They do not return the
temperature where a cold liquid splits into two liquids (methane with CO2 or H2S below about 200 K).
Older versions can return it, so check there that phase 0 of the answer is a gas and not a dense liquid.
`NoDewPointException` means that the temperature is above the cricondentherm, or the pressure above the cricondenbar. Report
that, and do not retry with another start value. `getLimitTemperature()` and `getLimitPressure()` give
the limit. A plain `IsNaNException` is another failure, and its message gives what is known. With 3.32.0,
seed the flash at the cricondentherm temperature so it descends onto the upper branch rather than
a low-temperature root:

```java
double[] cct = envOps.get("cricondentherm"); // [T (K), P (bara)]
hcFluid.setPressure(pBara, "bara");
hcFluid.setTemperature(cct[0]);
hcFluid.init(0);
new ThermodynamicOperations(hcFluid).dewPointTemperatureFlash();
```

Zero-fraction water no longer changes the result: the aqueous seed is gated on
`ConstantDutyTemperatureFlash.hasSignificantWater`, so a component with
$z_i = 0$ behaves like an absent one.

## Output Convention

Report:

- EOS and mixing rule
- normalized composition and any filtered numerical-zero components
- critical point, cricondenbar, and cricondentherm with K/bara units
- physically classified dew and bubble segments
- operating points or paths overlaid on the envelope when relevant
- convergence or filtering warnings
- benchmark source and deviations for decision-critical work

## Silent Truncation of the Cricondenbar (READ THIS)

`calcPTphaseEnvelope` marches along the saturation curve and reports the highest pressure it
visits. For mixtures carrying several trace heavy components the march can **terminate early**,
and the endpoint of the partial trace is then reported as the cricondenbar — with no exception, no
warning, and a plausible-looking number.

Observed case: a rich natural gas whose true cricondenbar is 123.4 bara at −6 °C was reported at
62.0 bara at −65.8 °C — **49.8 % low**. Used for a dense-phase pipeline design that would have set
the minimum operating pressure at 77 bara instead of 138 bara, and the line would have run
two-phase while believed single-phase.

**Always cross-check any cricondenbar that feeds a design decision.** Use
`neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.RobustPhaseEnvelope`,
which finds the boundary by a flash grid plus bisection and is independent of continuation:

```java
RobustPhaseEnvelope env = new RobustPhaseEnvelope(fluid);
env.setTemperatureRange(150.0, 350.0);
env.setPressureRange(1.0, 300.0);
env.calculate();
double pcb = env.getCricondenbarPressure();
boolean suspect = env.continuationLooksTruncated(continuationValue, 0.10);
```

Symptoms that a continuation result is truncated:
- The cricondenbar temperature sits at an implausible extreme (well below −50 °C for a
  hydrocarbon gas).
- The cricondentherm is far colder than the heaviest component's boiling point suggests.
- Adding or removing a trace component changes the cricondenbar by more than a few bar.

## Known Limitations

- Stored branch labels can differ from physical branch identity for bubble-first tracing.
- Cubic-EOS envelope accuracy depends on heavy-end characterization and binary interaction
  parameters; numerical convergence does not prove physical accuracy.
- PT phase envelopes do not replace hydrate, wax, solid, electrolyte, or reactive-equilibrium
  boundaries. Add those analyses through their dedicated skills.
