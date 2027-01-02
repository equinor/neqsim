---
title: Phase Envelope and Critical Points Guide
description: Guide to calculating phase envelopes in NeqSim including bubble point, dew point curves, cricondenbar, cricondentherm, and quality lines for natural gas and oil systems.
---

The phase envelope defines the boundary between single-phase and two-phase regions. This guide explains how to calculate phase envelopes and extract key points like cricondenbar and cricondentherm using NeqSim.

## Key Concepts

| Term | Definition | Importance |
|------|------------|------------|
| **Bubble Point** | Pressure/temperature where first vapor bubble forms | Oil systems, pipeline pressure |
| **Dew Point** | Pressure/temperature where first liquid droplet forms | Gas systems, condensation |
| **Cricondenbar** | Maximum pressure on phase envelope | Gas processing design |
| **Cricondentherm** | Maximum temperature on phase envelope | Pipeline operations |
| **Critical Point** | Where bubble and dew point curves meet | Phase behavior understanding |
| **Quality Lines** | Constant liquid fraction within two-phase region | Flash calculations |

---

## Algorithm Overview

NeqSim uses a **continuation method** (Newton-Raphson based) to trace the phase envelope. Understanding the algorithm helps interpret results and troubleshoot issues.

### How the Algorithm Works

1. **Starting Point Selection**: Based on the `bubblePointFirst` parameter:
   - `bubblePointFirst=true`: Starts at low pressure, finds bubble point using the **most volatile** component (lowest critical temperature)
   - `bubblePointFirst=false` (default): Starts at low pressure, finds dew point using the **least volatile** component (highest critical temperature)

2. **Initial Temperature Estimation**: Uses Wilson K-value correlation to estimate starting temperature at the specified low pressure

3. **Envelope Tracing**: Newton-Raphson solver steps along the envelope, adjusting T and P to maintain phase equilibrium

4. **Critical Point Passage**: The tracer lands a short distance before the critical point, then steps to the mirrored state on the other side with the phase types exchanged:
   - The critical point is interpolated at ln K = 0 between the points on either side
   - It is stored as the last point of one branch and the first point of the other, so the dew and bubble curves meet in it
   - Tracing continues on the other side

5. **Automatic Restart**: If the algorithm fails before completing, it automatically restarts from the opposite end to capture the full envelope

6. **Cricondenbar/Cricondentherm Refinement**: After tracing, the discrete maximum-pressure and maximum-temperature estimates can be refined by finding a zero of the local envelope slope (see [Direct Cricondenbar and Cricondentherm Refinement](#direct-cricondenbar-and-cricondentherm-refinement))
   - The reported cricondentherm and cricondenbar are converged points of the curve and are part of the returned
     arrays; the highest traced point alone would be a few tenths of a kelvin or bar low with 10 K steps.

**Models and speed.** The tracer takes steps of up to 10 K or 10 bar and needs about three equation-of-state
evaluations per point. GERG-2008 (including the hydrogen and ammonia variants) and EOS-CG have analytical fugacity
derivatives and are traced the same way as cubic equations; a natural gas envelope with GERG-2008 takes a few
hundredths of a second. PC-SAFT traces with numerical second derivatives and is slower.

**Open envelopes.** Some mixtures have no closed envelope: below the temperature where the light component can
form a second liquid, the bubble curve continues as a liquid-liquid boundary that rises with falling temperature
(methane with 20 % n-heptane on SRK is an example, below about 140 K). The dew curve can rise in the same way. The trace
follows the curve to the pressure limit and returns what is complete below it; see "Open bubble line" and "Open dew
line" below.

### Retaining the initial dew branch

For gas-quality screening, `ThermodynamicOperations.calcPTphaseEnvelopeUntilDewTurn()`
starts on the dew side at 1 bara using a copy of the feed. Inspect the returned
tracer’s `isStoppedAtDewTurn()`. When true, `getEnvelopeSegments()` on the
operations object retains the dew trace through the last sample where both
temperature and pressure fell before both rose. The first rising step is excluded.
A turn in only one coordinate leaves continuation unchanged.

This is a sampling criterion. The location depends on step size and does not
identify a critical point or establish phase stability. On this partial result,
`isEnvelopeClosed()` is false and the critical point and global extrema are
unavailable (NaN). Use the retained temperatures (K) and pressures (bara) for
screening and verify the warm dew branch with separate dew-temperature flashes
at the pressures of interest. If the flag is false, apply the usual convergence
checks below. Pressure and point limits still raise an exception.
Use the default `calcPTphaseEnvelope()` to follow additional folds.

### Convergence and UMR-PRU

The `SystemUMRPRUMCEosNew` tracer uses the current phase composition and phase
fraction when initializing the volume-corrected PR translation derivatives.
Changing the phase fraction from a saturation seed must not reuse derivatives
from the preceding phase inventory or require a second initialization. The PR
cubic is solved for the untranslated volume before applying the volume shift;
this preserves liquid roots whose translated volume is below the co-volume.
Level-zero initialization also refreshes translation properties, including a
user-specified temperature derivative.

Continuation accepts a point only after a finite Newton correction below
`1e-5` and an equilibrium residual below `1e-8`. Iteration exhaustion, a
non-finite state, a stalled continuation step, or a trivial multicomponent
`K = 1` solution triggers a bounded retry and, if necessary, the opposite-side
trace. Rejected points do not contribute to the returned arrays or extrema.
If neither trace produces a converged point, the calculation throws
`IllegalStateException`; extrema remain unavailable (`NaN`) instead of being
replaced with the input temperature and pressure. Reaching the configured
pressure or point limit also throws, sets both extrema to `NaN`, and makes
`isEnvelopeClosed()` return false. Converged segments remain available for
diagnostics after this exception. A partially traced envelope
can still contain valid points: inspect its segments and `isEnvelopeClosed()`
before treating it as a complete boundary. This method counts finite points,
not segment separators, and is not proof that two restarted branches meet.

**Missing top.** When the trace of a mixture ends before a critical point, `isTopMissing()` is true and
`isEnvelopeClosed()` is false. The points are valid, but the cricondentherm and cricondenbar are only the highest values
of the traced part. Do not use them as limits. An azeotrope, as in CO2/ethane or H2S/propane, does not cause this: the
trace goes through it to the critical point.

**Open bubble line.** With hydrogen, helium or neon the bubble line turns up at low temperature and does not
close. That is not an error: the trace is cut when the rising line passes 100 K
(`PTPhaseEnvelopeMichelsen.setMinOpenLineTemperature`) or the pressure limit, `isBubbleLineOpen()` is true,
`isEnvelopeClosed()` is false, and `getOpenBubbleLineTemperature()` tells where it was cut. The cricondentherm is
complete. The cricondenbar is the highest pressure before the line turns up, so there are two phases above it at low
temperature. It is `NaN` when the line rises all the way from the critical point, for example with 20 % hydrogen.

The same happens in fluids that split into two liquids at low temperature, such as 70 % methane with 30 % n-decane, or a
hydrocarbon liquid with much nitrogen. The line is then followed to the pressure limit. The limit must be more than
twice the highest dew point pressure, or both the limit and the critical pressure more than twice the pressure at the
cricondentherm. The rising part is a boundary between two liquids. It can lie inside another two-phase region, so confirm
a point on it with a flash with `setMultiPhaseCheck(true)`. It can also still close far above the limit, as nitrogen with
n-hexadecane does.

**Open dew line.** With more hydrogen the critical point moves up fast. For a natural gas with SRK it is at 240 bara
with 30 % hydrogen, 580 bara with 40 % and 790 bara with 42 %. From about 45 % the dew line itself rises to the default
limit of 1,000 bara. This is the normal case for refinery gas, recycle gas and coke oven gas. The dew line up to the
limit and the cricondentherm are then returned, `isDewLineOpen()` is true, `getOpenDewLineTemperature()` tells where the
line was cut, and `isEnvelopeClosed()` is false. The cricondenbar is `NaN`, because there are two phases above the limit.
The pressure limit must be more than twice the pressure at the cricondentherm. With a lower limit the trace still throws.

Hydrogen is not needed for this. With SRK the dew line also rises to 1,000 bara for 95 % methane with 5 % n-decane
(cricondentherm 470.5 K at 105 bara), and for a gas with 50 % nitrogen, 43 % methane, 4 % ethane, 2 % propane and 1 %
n-hexane (303.5 K at 66 bara). Methane with much hydrogen sulfide, and CO₂ with much nitrogen, do the same. Such a fluid
also has a bubble line at low temperature, which is given as far as it could be traced.

**Water, methanol and glycol.** These components condense as an aqueous liquid of their own. Its dew line usually rises
to the pressure limit and does not lead to the critical point of the gas, and 10 ppm of MEG is enough. The envelope is
then traced without `water`, `methanol`, `ethanol`, `MEG`, `DEG` and `TEG`: it shows where a hydrocarbon or CO2 liquid
forms beside the aqueous one. `isAqueousDewLineSeparated()` is true and `getSeparatedComponents()` names what was left
out. The other line is in `getAqueousDewLineTemperatures()` and `getAqueousDewLinePressures()`, or `get("aqueousDewT")`
and `get("aqueousDewP")`. It ends at the pressure limit, or where the gas itself condenses.

```java
ops.calcPTphaseEnvelope();
PTPhaseEnvelopeMichelsen envelope = (PTPhaseEnvelopeMichelsen) ops.getOperation();
double[] cricondentherm = envelope.getCricondenTherm(); // K and bara, of the gas without the aqueous components
if (envelope.isAqueousDewLineSeparated()) {
  double[] temperatures = envelope.getAqueousDewLineTemperatures(); // K, where the first aqueous liquid forms
  double[] pressures = envelope.getAqueousDewLinePressures(); // bara
}
```

For 90 % methane, 6 % ethane, 3 % propane and 1 % nitrogen with SRK, the cricondentherm is -43.6 °C and the cricondenbar
67.4 bara. The aqueous dew line at 40 bara is at 28.5 °C with 10 ppm MEG and at 75.8 °C with 1 % water. Liquid can
therefore form far outside the envelope. Use CPA for these components.

When the envelope of the whole fluid is complete, it is returned as before and nothing is left out, for example for CO2
with 0.5 % methanol. Methanol and ethanol dissolve in LPG. If the whole-fluid trace is not complete there, the envelope
without the alcohol can be some degrees off: 71 °C instead of 79 °C for ethane and propane with 5 % ethanol. A fluid with
ions, or with fewer than two other components, is not split.

The opposite-side restart is traced independently: its temperature can exceed
the last temperature on the failed branch without indicating that the branches
have met. The critical point is interpolated between accepted envelope points
and does not change their temperature, pressure, compositions or properties.

Branch getters refer to the physical dew and bubble curves regardless of
which side starts the trace. Remove any manual getter-swapping workaround.

Some aromatic UMR-PRU feeds and SRK mixtures with a large volatility contrast
reach the default 1,000 bara pressure limit before the trace closes. They then
have an open dew or bubble line with a complete cricondentherm. When the trace
throws, treat the partial segments as diagnostic data. A numerically closed trace
alone does not validate model parameters against experiments. For a dew
temperature at one pressure, use `dewPointTemperatureFlash()` directly.

### Hydrogen blend example

[Colab issue #839](https://github.com/EvenSol/NeqSim-Colab/issues/839) provides a synthetic base gas (mol%):
86 methane, 6 ethane, 2.5 propane, 0.7 i-butane, 0.7 n-butane, 0.4 n-pentane, 0.2 n-hexane, 2 nitrogen and 1.5 CO₂.
For a hydrogen mole fraction `x`, multiply every base-gas fraction by `1 − x` and add `x` hydrogen.
The figure uses SRK with the classic mixing rule, a dew-first trace starting from 288.15 K and 1.01325 bara,
and the default 1,000 bara tracing limit. Each plotted segment is drawn separately so a branch break does not
create an artificial connection.

![SRK pressure–temperature curves for four hydrogen blends. The 60 mol% blend terminates on the open dew branch at the pressure limit. Triangles locate the cricondentherms.](images/hydrogen-blend-phase-envelope.svg)

| Hydrogen (mol%) | Cricondentherm (°C) | Pressure at cricondentherm (bara) | Trace |
|---:|---:|---:|---|
| 0 | 5.24 | 48.23 | Closed |
| 10 | 4.27 | 52.60 | Open bubble branch |
| 30 | 1.72 | 63.25 | Open bubble branch |
| 60 | −5.10 | 86.06 | Open dew branch |

At the tabulated pressures, independent multiphase TP flashes gave two phases at 0.5 K below each
cricondentherm and one phase at 0.5 K above. At 60 mol% the marker near 1,000 bara is the end of the
computed trace. The run returns no cricondenbar for that blend. These temperatures and trace classifications
apply to this composition and model.

### Data Structure

The Michelsen continuation method traces the envelope as two logical branches separated by the critical point:

| Branch | Keys | Description |
|--------|------|-------------|
| Dew curve | `dewT`, `dewP` | Temperatures/pressures along the dew point curve |
| Bubble curve | `bubT`, `bubP` | Temperatures/pressures along the bubble point curve |
| Critical | `criticalPoint1` | `[T(K), P(bara)]` where K-values converge to 1; also the shared end point of the dew and bubble curves |
| Cricondenbar | `cricondenbar` | `[T(K), P(bara)]` at maximum pressure |
| Cricondentherm | `cricondentherm` | `[T(K), P(bara)]` at maximum temperature |

> **Branch-break sentinels.** The tracer runs up to two passes and may cross several critical points. At every branch transition it inserts a `NaN` value into the flat arrays (`dewT`, `dewP`, `dewH`, `dewDens`, `dewS`, `bubT`, `bubP`, `bubH`, `bubDens`, `bubS`). `matplotlib` renders `NaN` as a polyline gap, so the disjoint segments are drawn as separate lines instead of being stitched together with a spurious straight line across the two-phase region. The two segments on either side of a critical point both contain it, so the curves are continuous there. When you iterate the flat arrays yourself, skip `NaN` entries or use the structured segment API below.


---

## Quick Phase Envelope Calculation

### Java

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

// Create natural gas
SystemSrkEos fluid = new SystemSrkEos(273.15, 50.0);
fluid.addComponent("nitrogen", 0.02);
fluid.addComponent("CO2", 0.03);
fluid.addComponent("methane", 0.80);
fluid.addComponent("ethane", 0.08);
fluid.addComponent("propane", 0.04);
fluid.addComponent("i-butane", 0.015);
fluid.addComponent("n-butane", 0.015);
fluid.setMixingRule("classic");

ThermodynamicOperations ops = new ThermodynamicOperations(fluid);

// Calculate phase envelope (default: starts from dew point)
ops.calcPTphaseEnvelope();

// Get cricondenbar [T(K), P(bara)]
double[] cricondenbar = ops.get("cricondenbar");
double cricondenbarP = cricondenbar[1];    // Pressure (bara)
double cricondenbarT = cricondenbar[0];    // Temperature at cricondenbar (K)

// Get cricondentherm [T(K), P(bara)]
double[] cricondentherm = ops.get("cricondentherm");
double criconderthermT = cricondentherm[0];  // Temperature (K)
double criconderthermP = cricondentherm[1];  // Pressure at cricondentherm (bara)

// Get critical point [T(K), P(bara)]
double[] criticalPoint = ops.get("criticalPoint1");
double criticalT = criticalPoint[0];
double criticalP = criticalPoint[1];

System.out.println("=== Phase Envelope Results ===");
System.out.printf("Cricondenbar: %.2f bara at %.1f °C%n",
    cricondenbarP, cricondenbarT - 273.15);
System.out.printf("Cricondentherm: %.1f °C at %.2f bara%n",
    criconderthermT - 273.15, criconderthermP);
System.out.printf("Critical point: %.1f °C, %.2f bara%n",
    criticalT - 273.15, criticalP);

// Get all envelope data for plotting (2D array)
double[][] envelope = ops.getData();
// envelope contains multiple branches - see "Retrieving Envelope Data" section
```

### Python

```python
from neqsim import jneqsim

SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
ThermodynamicOperations = jneqsim.thermodynamicoperations.ThermodynamicOperations

# Create gas
fluid = SystemSrkEos(273.15 + 20.0, 50.0)
fluid.addComponent("nitrogen", 0.02)
fluid.addComponent("CO2", 0.03)
fluid.addComponent("methane", 0.80)
fluid.addComponent("ethane", 0.08)
fluid.addComponent("propane", 0.04)
fluid.addComponent("n-butane", 0.03)
fluid.setMixingRule("classic")

ops = ThermodynamicOperations(fluid)

# Calculate phase envelope
ops.calcPTphaseEnvelope()

# Get critical points using the get() method
cricondenbar = list(ops.get("cricondenbar"))      # [T(K), P(bara)]
cricondentherm = list(ops.get("cricondentherm"))  # [T(K), P(bara)]
critical = list(ops.get("criticalPoint1"))        # [T(K), P(bara)]

print(f"Cricondenbar: {cricondenbar[1]:.2f} bara at {cricondenbar[0] - 273.15:.1f} °C")
print(f"Cricondentherm: {cricondentherm[0] - 273.15:.1f} °C at {cricondentherm[1]:.2f} bara")
print(f"Critical Point: {critical[0] - 273.15:.1f} °C, {critical[1]:.2f} bara")
```

---

## Controlling the Starting Point

You can control whether the algorithm starts from the bubble point or dew point side:

```java
// Start from BUBBLE point (trace bubble curve first, then dew after critical)
ops.calcPTphaseEnvelope(true);  // bubblePointFirst = true

// Start from DEW point (default behavior)
ops.calcPTphaseEnvelope(false); // bubblePointFirst = false

// With custom low pressure starting point
ops.calcPTphaseEnvelope(true, 0.5);  // bubbleFirst=true, lowPres=0.5 bar

// With custom phase fraction (0 = bubble, 1 = dew)
ops.calcPTphaseEnvelope(1.0, 1e-10);  // lowPres=1 bar, phaseFraction≈0 (bubble)
```

**When to use each:**
- **Bubble first**: Better for oil-rich systems where bubble point is more important
- **Dew first** (default): Better for gas systems where dew point/HCDP is critical

---

## Retrieving Envelope Data

### Available Data Keys

Use `ops.get(key)` to retrieve specific envelope data:

| Key | Returns | Description |
|-----|---------|-------------|
| `"dewT"` | `double[]` | Dew point temperatures (K) |
| `"dewP"` | `double[]` | Dew point pressures (bara) |
| `"bubT"` | `double[]` | Bubble point temperatures (K) |
| `"bubP"` | `double[]` | Bubble point pressures (bara) |
| `"dewT2"` | `null` | Legacy key, returns `null` (Michelsen merges all dew data into `dewT`) |
| `"dewP2"` | `null` | Legacy key, returns `null` (Michelsen merges all dew data into `dewP`) |
| `"bubT2"` | `null` | Legacy key, returns `null` (Michelsen merges all bubble data into `bubT`) |
| `"bubP2"` | `null` | Legacy key, returns `null` (Michelsen merges all bubble data into `bubP`) |
| `"cricondenbar"` | `double[]` | [T(K), P(bara)] at maximum pressure |
| `"cricondentherm"` | `double[]` | [T(K), P(bara)] at maximum temperature |
| `"criticalPoint1"` | `double[]` | [Tc(K), Pc(bara)] critical point |
| `"dewH"` | `double[]` | Dew point enthalpies |
| `"bubH"` | `double[]` | Bubble point enthalpies |
| `"dewDens"` | `double[]` | Dew point densities |
| `"bubDens"` | `double[]` | Bubble point densities |
| `"dewS"` | `double[]` | Dew point entropies |
| `"bubS"` | `double[]` | Bubble point entropies |

### Getting All Data

```java
// Get all envelope points as 2D array
double[][] allData = ops.getData();

// allData structure depends on whether envelope completed or restarted:
// allData[0], allData[1] = First branch (T, P)
// allData[2], allData[3] = Second branch (T, P) after critical point
// allData[4], allData[5] = Third branch if restarted
// allData[6], allData[7] = Fourth branch if restarted
```

### Complete Example: Extracting Both Curves

```java
// Calculate envelope
ops.calcPTphaseEnvelope();

// Get temperatures and pressures for plotting
double[] dewT = ops.get("dewT");   // Dew branch temperatures
double[] dewP = ops.get("dewP");   // Dew branch pressures
double[] bubT = ops.get("bubT");   // Bubble branch temperatures
double[] bubP = ops.get("bubP");   // Bubble branch pressures

// Branch names retain their physical meaning for either starting direction.

// Critical point
double[] crit = ops.get("criticalPoint1");
System.out.printf("Critical: %.1f K, %.2f bar%n", crit[0], crit[1]);

// Combine for full envelope
System.out.println("Dew curve points: " + dewT.length);
System.out.println("Bubble curve points: " + bubT.length);
```

---

## Structured Segments API (Preferred for Plotting)

The flat `get("dewT")` / `get("bubT")` arrays use `NaN` values as branch-break sentinels. For plotting, machine-readable export, or any code that needs to reason about individual branches, use the structured segment API instead. Each segment is a polyline with uniform phase type (`DEW` or `BUBBLE`) and contains no `NaN`.

### Java

```java
import java.util.List;
import neqsim.thermodynamicoperations.phaseenvelopeops.multicomponentenvelopeops.EnvelopeSegment;

ops.calcPTphaseEnvelope();

List<EnvelopeSegment> segments = ops.getEnvelopeSegments();
for (EnvelopeSegment seg : segments) {
  double[] T = seg.getTemperatures();   // Kelvin
  double[] P = seg.getPressures();      // bara
  double[] H = seg.getEnthalpies();     // kJ/kg
  double[] D = seg.getDensities();      // kg/m3
  double[] S = seg.getEntropies();      // kJ/kg/K
  System.out.printf("%s segment: %d points%n", seg.getPhaseType(), seg.size());
}
```

### Python

```python
ops.calcPTphaseEnvelope()

for seg in ops.getEnvelopeSegments():
    T = list(seg.getTemperatures())
    P = list(seg.getPressures())
    phase = str(seg.getPhaseType())  # "DEW" or "BUBBLE"
    plt.plot([t - 273.15 for t in T], P, label=phase)
```

**Key guarantees:**
- Each segment contains ≥ 1 point and never contains `NaN`.
- `seg.getPhaseType()` returns `EnvelopeSegment.PhaseType.DEW` or `BUBBLE`.
- The sum of segment sizes (per phase type) equals the non-`NaN` count in the flat arrays.
- The list is empty for legacy envelope implementations (non-Michelsen).

---


## Plotting Phase Envelopes

### With Matplotlib (Python)

```python
import matplotlib.pyplot as plt
import numpy as np
from neqsim import jneqsim

# Create fluid
SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
ThermodynamicOperations = jneqsim.thermodynamicoperations.ThermodynamicOperations

fluid = SystemSrkEos(273.15 + 20.0, 50.0)
fluid.addComponent("methane", 0.80)
fluid.addComponent("ethane", 0.10)
fluid.addComponent("propane", 0.05)
fluid.addComponent("n-butane", 0.05)
fluid.setMixingRule("classic")

ops = ThermodynamicOperations(fluid)
ops.calcPTphaseEnvelope()

# Get envelope data. Flat arrays contain NaN sentinels at branch transitions;
# matplotlib renders NaN as a polyline gap, which is exactly what we want.
dewT = np.array(list(ops.get("dewT"))) - 273.15  # Convert to °C
dewP = np.array(list(ops.get("dewP")))
bubT = np.array(list(ops.get("bubT"))) - 273.15
bubP = np.array(list(ops.get("bubP")))

# Get critical points
cricondenbar = list(ops.get("cricondenbar"))
cricondentherm = list(ops.get("cricondentherm"))
critical = list(ops.get("criticalPoint1"))

# Plot
plt.figure(figsize=(10, 7))
plt.plot(dewT, dewP, 'b-', label='Dew Point', linewidth=2)
plt.plot(bubT, bubP, 'r-', label='Bubble Point', linewidth=2)

# Mark critical points
plt.plot(cricondenbar[0] - 273.15, cricondenbar[1], 'ko', markersize=10, label='Cricondenbar')
plt.plot(cricondentherm[0] - 273.15, cricondentherm[1], 'g^', markersize=10, label='Cricondentherm')
plt.plot(critical[0] - 273.15, critical[1], 'rs', markersize=10, label='Critical Point')

plt.xlabel('Temperature (°C)', fontsize=12)
plt.ylabel('Pressure (bara)', fontsize=12)
plt.title('Phase Envelope', fontsize=14)
plt.legend()
plt.grid(True, alpha=0.3)
plt.show()
```

### With JFreeChart (Java - built-in)

```java
// NeqSim has built-in JFreeChart display
ops.calcPTphaseEnvelope();
ops.displayResult();  // Opens a window with the phase envelope plot
```

---

## Hydrocarbon Dew Point (HCDP)

For gas pipeline specifications, the hydrocarbon dew point is critical:

```java
// Calculate hydrocarbon dew point at specific pressure
double pipelinePressure = 70.0;  // bara
fluid.setPressure(pipelinePressure);

ops.dewPointTemperatureFlash();
double hcdp = fluid.getTemperature("C");

System.out.printf("HCDP at %.0f bara: %.1f °C%n", pipelinePressure, hcdp);

// Check against spec (e.g., -2°C at delivery pressure)
double maxHCDP = -2.0;
if (hcdp > maxHCDP) {
    System.out.printf("⚠️ HCDP %.1f °C exceeds spec %.1f °C%n", hcdp, maxHCDP);
    System.out.println("   Need NGL extraction or C3+ removal");
} else {
    System.out.printf("✅ HCDP %.1f °C meets spec%n", hcdp);
}
```

---

## Water Dew Point

For pipeline water specifications:

```java
// Add water to gas
fluid.addComponent("water", 0.001);  // Small amount

// Calculate water dew point at pipeline pressure
fluid.setPressure(70.0);
ops.waterDewPointTemperatureFlash();
double waterDP = fluid.getTemperature("C");

System.out.printf("Water dew point at 70 bara: %.1f °C%n", waterDP);

// Pipeline spec typically requires water DP below minimum ground temp
double minGroundTemp = 5.0;
if (waterDP > minGroundTemp) {
    System.out.println("⚠️ Need dehydration (TEG)");
}
```

---

## Quality Lines (Iso-Vapor Fraction)

Quality lines show constant vapor/liquid fraction within the two-phase region. NeqSim calculates these by running phase envelope calculations at different phase fractions:

```java
// Calculate quality lines by varying phaseFraction parameter
// phaseFraction = 0 -> bubble point (0% vapor)
// phaseFraction = 1 -> dew point (100% vapor)

double[] qualities = {0.1, 0.25, 0.5, 0.75, 0.9};  // vapor fractions

for (double q : qualities) {
    ThermodynamicOperations opsQ = new ThermodynamicOperations(fluid.clone());
    // lowPres=1.0, phaseFraction=q
    opsQ.calcPTphaseEnvelope(1.0, q);

    double[][] qualityLine = opsQ.getData();
    System.out.printf("Quality %.0f%% vapor - %d points%n", q * 100, qualityLine[0].length);
}
```

**Note:** The `calcPTphaseEnvelope(double lowPres, double phaseFraction)` method allows specifying a phase fraction between 0 (bubble) and 1 (dew) to trace quality lines.

---

## Phase Envelope for Different Fluid Types

### Lean Gas (Dry Gas)

```java
SystemSrkEos leanGas = new SystemSrkEos(273.15, 50.0);
leanGas.addComponent("methane", 0.95);
leanGas.addComponent("ethane", 0.03);
leanGas.addComponent("propane", 0.01);
leanGas.addComponent("nitrogen", 0.01);
leanGas.setMixingRule("classic");

// Lean gas has small phase envelope, low cricondentherm
// Typically single-phase at pipeline conditions
```

### Rich Gas (Wet Gas / Condensate)

```java
SystemSrkEos richGas = new SystemSrkEos(273.15, 50.0);
richGas.addComponent("methane", 0.70);
richGas.addComponent("ethane", 0.10);
richGas.addComponent("propane", 0.08);
richGas.addComponent("i-butane", 0.03);
richGas.addComponent("n-butane", 0.04);
richGas.addComponent("n-pentane", 0.02);
richGas.addTBPfraction("C6+", 0.03, 90.0 / 1000.0, 0.70);
richGas.setMixingRule("classic");

// Rich gas has larger phase envelope
// May condense liquids in pipeline - flow assurance concern
```

### Black Oil

```java
SystemSrkEos oil = new SystemSrkEos(373.15, 200.0);
oil.addComponent("methane", 0.30);
oil.addComponent("ethane", 0.05);
oil.addComponent("propane", 0.04);
oil.addComponent("n-butane", 0.03);
oil.addComponent("n-pentane", 0.03);
oil.addTBPfraction("C7", 0.10, 100.0 / 1000.0, 0.74);
oil.addTBPfraction("C15", 0.20, 210.0 / 1000.0, 0.82);
oil.addTBPfraction("C30+", 0.25, 420.0 / 1000.0, 0.90);
oil.setMixingRule("classic");

// Oil systems: bubble point line is most important
// Critical point at high temperature (often > 400°C)
```

---

## Bubble Point Pressure

For oils, the bubble point at reservoir temperature is key:

```java
// Set reservoir temperature
double reservoirT = 100.0;  // °C
fluid.setTemperature(reservoirT + 273.15);

// Calculate bubble point pressure
ops.bubblePointPressureFlash();
double bubblePointP = fluid.getPressure("bara");

System.out.printf("Bubble point at %.0f°C: %.1f bara%n", reservoirT, bubblePointP);

// Compare to reservoir pressure for undersaturation check
double reservoirP = 300.0;
double undersaturation = reservoirP - bubblePointP;
System.out.printf("Undersaturation: %.1f bar%n", undersaturation);
```

---

## Effect of Composition on Phase Envelope

### Adding Heavy Components

```java
// Base case
SystemSrkEos gas1 = createBaseGas();
ThermodynamicOperations ops1 = new ThermodynamicOperations(gas1);
ops1.calcPTphaseEnvelope();
double[] cricoT1 = ops1.get("cricondentherm");
double cricondentherm1 = cricoT1[0] - 273.15;

// With added C6+
SystemSrkEos gas2 = createBaseGas();
gas2.addComponent("n-hexane", 0.02);
ThermodynamicOperations ops2 = new ThermodynamicOperations(gas2);
ops2.calcPTphaseEnvelope();
double[] cricoT2 = ops2.get("cricondentherm");
double cricondentherm2 = cricoT2[0] - 273.15;

System.out.printf("Cricondentherm without C6+: %.1f °C%n", cricondentherm1);
System.out.printf("Cricondentherm with C6+: %.1f °C%n", cricondentherm2);
System.out.println("Adding heavy components increases cricondentherm!");
```

### Adding CO2

```java
// CO2 typically reduces cricondentherm but increases cricondenbar
// Important for CCS applications
```

---

## Pipeline Operating Point Analysis

Check if pipeline conditions are in single-phase region:

```java
// Get cricondentherm from envelope calculation
double[] cricoTherm = ops.get("cricondentherm");
double cricondenthermC = cricoTherm[0] - 273.15;

// Pipeline operating conditions
double[] pipelineT = {10, 5, 0, -5};  // °C along pipeline
double pipelineP = 70.0;  // bara (constant pressure assumption)

System.out.println("Pipeline Operating Point Analysis:");
System.out.printf("Cricondentherm: %.1f °C%n", cricondenthermC);
System.out.printf("Operating pressure: %.0f bara%n%n", pipelineP);

for (double t : pipelineT) {
    fluid.setTemperature(t + 273.15);
    fluid.setPressure(pipelineP);
    ops.TPflash();

    int nPhases = fluid.getNumberOfPhases();
    String status = (nPhases == 1) ? "Single phase ✅" : "Two phase ⚠️";
    double liquidFrac = (nPhases > 1) ? fluid.getBeta(1) : 0.0;

    System.out.printf("T=%3.0f°C: %s (liquid frac: %.3f)%n", t, status, liquidFrac);
}
```

---

## Troubleshooting Phase Envelope Calculations

| Issue | Possible Cause | Solution |
|-------|----------------|----------|
| Envelope doesn't close | Algorithm failed before reaching critical point | Try starting from the other side with `calcPTphaseEnvelope(true)` |
| Missing branch | Algorithm failed before completing | Try starting from the other side with `calcPTphaseEnvelope(true)` or adjust starting pressure |
| Cricondentherm too high | Heavy components or characterization | Review plus fraction properties |
| No converged points | Initialization or continuation failed | Check composition and model inputs; dry multicomponent natural gas should have a phase envelope |
| Calculation fails | Near-critical region or bad initial guess | Try different starting pressure with `calcPTphaseEnvelope(true, 0.5)` |
| Paired NaN entries in flat arrays | Intentional segment separators | Plot as gaps or use the structured segment API; they are not equilibrium points |

### Understanding Algorithm Behavior

The Michelsen continuation method traces the envelope through the critical point, producing two branches:

```java
ops.calcPTphaseEnvelope();

// Check what data is available
double[] dewT = ops.get("dewT");
double[] bubT = ops.get("bubT");
double[] cricondenbar = ops.get("cricondenbar");
double[] criticalPoint = ops.get("criticalPoint1");

System.out.println("Dew curve: " + (dewT != null ? dewT.length : 0) + " points");
System.out.println("Bubble curve: " + (bubT != null ? bubT.length : 0) + " points");
System.out.println("Cricondenbar: " + cricondenbar[1] + " bara");
System.out.println("Critical point: " + criticalPoint[0] + " K, " + criticalPoint[1] + " bara");
```

### Quality Lines

For constant vapor fraction curves inside the two-phase region:

```java
// Calculate envelope with quality lines at specified vapor fractions
double[] betaValues = {0.1, 0.25, 0.5, 0.75, 0.9};
ops.calcPTphaseEnvelopeWithQualityLines(betaValues);

// Access quality line data
double[] qualT = ops.get("qualityT_0.5");      // Temperatures at 50% vapor
double[] qualP = ops.get("qualityP_0.5");      // Pressures at 50% vapor
double[] volFrac = ops.get("qualityVolFrac_0.5");   // Volume fractions
double[] massFrac = ops.get("qualityMassFrac_0.5"); // Mass fractions
```

---

## Direct Cricondenbar and Cricondentherm Refinement

For both maxima without supplying coordinates or selecting a branch, call
`new ThermodynamicOperations(fluid).calcEnvelopeExtrema()`. The feed stays unchanged.
Read `cricondenbar()` and `pressureAtCricondentherm()` in bara, and
`cricondentherm()` and `temperatureAtCricondenbar()` in K.
`usedEnvelopeTrace()` identifies a fallback to a shared trace. These are local maxima.
For mixtures with multiple disconnected envelopes, inspect the branches separately.

The tracer returns the largest sampled pressure and temperature. To refine either one, pass its
coordinates and the two compositions from the same trace to the corresponding operation. Use
a separate operations object if you need to read more data from the completed trace.

| Operation | Condition at the refined point |
|-----------|--------------------------------|
| `calcCricoP` | Maximum pressure along the local branch, with $dP/dT=0$ |
| `calcCricoT` | Maximum temperature along the local branch, with $dT/dP=0$ |
| `calcCricondenBar()` | Trace the mixture envelope, refine its pressure maximum and return the pressure in bara |

When a nearby operating point and the bulk phase are known, use
`calcCricoP(point, dew)` or `calcCricoT(point, dew)` without tracing. Supply a two-element
array in K and bara. Set `dew` to true for bulk vapor or false for bulk liquid. The two
maxima can lie on different branches. On success the operation updates the array and fluid.
These are local searches. Trace the envelope if the branch is unknown, the iteration fails,
or you need to compare multiple local maxima.

```java
ThermodynamicOperations trace = new ThermodynamicOperations(fluid.clone());
trace.calcPTphaseEnvelope();
double[] point = trace.get("cricondenbar").clone();
double[] x = trace.get("cricondenbarX").clone();
double[] y = trace.get("cricondenbarY").clone();
new ThermodynamicOperations(fluid).calcCricoP(point, x, y);
```

On success, `point[0]` is temperature in K, `point[1]` is pressure in bara and the two arrays
contain the refined compositions in trace order. Refinement requires distinct coexisting phases.
An invalid seed raises an argument error. An unsolved local maximum raises a calculation error.

For the full mathematical formulation, see the [Phase Envelope Algorithm](../thermodynamicoperations/phase_envelope_algorithm#11-direct-cricondenbar-and-cricondentherm-refinement) documentation.

---

## API Reference Summary

### calcPTphaseEnvelope Overloads

| Method | Description |
|--------|-------------|
| `calcPTphaseEnvelope()` | Default: dew first, lowPres=1.0 bar |
| `calcPTphaseEnvelope(boolean bubbleFirst)` | Control start side |
| `calcPTphaseEnvelope(double lowPres)` | Custom starting pressure |
| `calcPTphaseEnvelope(boolean bubbleFirst, double lowPres)` | Both options |
| `calcPTphaseEnvelope(double lowPres, double phaseFraction)` | Quality lines (0=bubble, 1=dew) |
| `calcPTphaseEnvelopeWithQualityLines(double[] betaValues)` | Envelope + quality lines at specified vapor fractions |
| `calcPTphaseEnvelopeWithQualityLines(boolean bubFirst, double[] betaValues)` | With start side control |
| `calcPTphaseEnvelope2()` | **Deprecated** — delegates to `calcPTphaseEnvelope()` |
| `calcPTphaseEnvelopeNew()` | **Deprecated** — delegates to `calcPTphaseEnvelope()` |

### Direct Refinement Methods

| Method | Description |
|--------|-------------|
| `calcCricoP(...)` | Refine cricondenbar at zero pressure slope |
| `calcCricoT(...)` | Refine cricondentherm at zero temperature slope |

---

## See Also

- [Flash Calculations Guide](../thermo/flash_calculations_guide) - TP/PH/PS flash
- [Thermodynamic Operations](../thermo/thermodynamic_operations) - All thermo operations
- [Flow Assurance Overview](flow_assurance_overview) - HCDP in context
- [Gas Quality Standards](../standards/index.md) - Pipeline specifications (ISO 6976, dew point, sales contracts)
