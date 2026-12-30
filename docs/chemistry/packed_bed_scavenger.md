---
title: "Packed-Bed H2S Scavenger Reactor"
description: "Reference guide to PackedBedScavengerReactor — exact 1D plug-flow solution for non-regenerable solid scavenger beds (iron-oxide / triazine-on-carrier) with bed capacity, breakthrough-time prediction, and bed utilization. Lab testing per NACE TM0169."
---

# Packed-Bed H2S Scavenger Reactor

`neqsim.process.chemistry.scavenger.PackedBedScavengerReactor` calculates how
long a solid H2S scavenger bed lasts. It uses 1D plug flow, a first-order
reaction and a finite capacity of the media. It predicts the breakthrough
time, the H2S removed and the bed utilization at breakthrough — the three
numbers needed to size a non-regenerable scavenger vessel.

## Bed capacity

$$
N = V\,\rho_b\,q_s\,\nu_s
$$

where $V$ is the bed volume, $\rho_b$ the bulk density, $q_s$ the loading (mol
active sites per kg media) and $\nu_s$ the stoichiometric ratio (mol H2S
consumed per mol active site).

- **Bulk density already includes the empty space** between the particles. Do
  not correct it for the voidage.
- **Loading and ratio must use the same definition of a site.** If the vendor
  gives mol H2S per kg media, enter that as loading and 1.0 as ratio. If the
  loading is mol Fe2O3 per kg media, the ratio is 3 (Fe2O3 + 3 H2S → Fe2S3 +
  3 H2O), and per mol Fe it is 1.5.

## Governing equations

Concentration $c(z,t)$ in the gas and the remaining fraction of the capacity
$\phi(z,t)$ in the solid follow

$$
u\,\frac{\partial c}{\partial z} = -k\,\varepsilon\,c\,\phi,\qquad
\frac{N}{V}\,\frac{\partial \phi}{\partial t} = -k\,\varepsilon\,c\,\phi
$$

where $\varepsilon$ is the voidage, $u = Q/A$ the superficial velocity and $k$
the rate constant per second of gas residence time in the voids. H2S held in
the gas between the particles is left out, because it is very small next to
the capacity of the media.

For constant feed the exact solution (Bohart and Adams, 1920) is

$$
\frac{c_{out}}{c_{in}} = \frac{1}{1 + (e^{A} - 1)\,e^{-Bt}},\qquad
A = \frac{k\,\varepsilon\,V}{Q},\qquad B = \frac{A\,Q\,c_{in}}{N}
$$

NeqSim evaluates this directly, so the result does not depend on a grid or a
time step.

## API

```java
PackedBedScavengerReactor bed = new PackedBedScavengerReactor()
    .setGeometry(0.5, 2.0, 0.4)            // d_m, h_m, voidage
    .setMedia(5.0, 1100.0, 1.0)            // mol sites/kg, bulk density kg/m3, mol H2S/mol site
    .setRateConstant(8.0)                  // k 1/s
    .setFeed(2.0, 0.005)                   // c_inlet mol/m3, Q m3/s
    .setSimulationTime(60.0 * 24 * 3600.0, // sim time s
                        0.05)              // breakthrough threshold (frac of inlet)
    .evaluate();

double tBreak  = bed.getBreakthroughTimeS();
double removed = bed.getH2sRemovedAtBreakthroughKg();
double util    = bed.getBedUtilisationAtBreakthrough();
```

## Inputs

| Setter | Units | Notes |
|--------|-------|-------|
| `setGeometry(d, h, voidage)` | m, m, – | Vessel ID, packing height, packed-bed voidage (typical 0.35–0.45); sets the gas residence time, not the capacity |
| `setMedia(loading, density, stoich)` | mol/kg, kg/m³, – | From vendor TDS — e.g. iron-sponge ≈ 5 mol/kg, bulk density ≈ 1100 kg/m³ |
| `setRateConstant(k)` | 1/s | Apparent first-order constant from vendor breakthrough curves, per second of residence time in the voids. Divide a constant based on the empty bed by the voidage |
| `setFeed(c, Q)` | mol/m³, m³/s | Inlet H2S concentration; volumetric gas rate at vessel conditions |
| `setSimulationTime(t, frac)` | s, – | Simulation horizon and the outlet/inlet ratio used to define breakthrough |

`setDiscretisation(nCells, nTimeSteps)` is optional. `nTimeSteps` is the number
of points on the breakthrough curve (0 gives 200). `nCells` is accepted for
compatibility. Neither changes the calculated numbers.

`evaluate()` throws `IllegalArgumentException` when an input is zero, negative
or not finite, or when voidage or breakthrough fraction is not between 0 and 1.

## Outputs

| Getter | Units | Meaning |
|--------|-------|---------|
| `getBreakthroughTimeS()` | s | Time at which outlet/inlet concentration first reaches the breakthrough fraction; infinite if later than the simulated time |
| `isBreakthroughReached()` | – | Whether breakthrough comes within the simulated time |
| `getH2sRemovedAtBreakthroughKg()` | kg | H2S removed until breakthrough; NaN without breakthrough |
| `getBedUtilisationAtBreakthrough()` | – | Used fraction of the capacity at breakthrough; NaN without breakthrough |
| `getBedCapacityH2sKg()` | kg | H2S that the fresh bed can take up in total |
| `getTimeToUseWholeBedS()` | s | Time in which the feed brings that amount |
| `getTotalH2sRemovedKg()` | kg | H2S removed until the **end of the simulated time** |
| `getFinalBedUtilisation()` | – | Used fraction at the **end of the simulated time**, close to 1 when the run is much longer than the bed life |
| `getOutletConcentrationProfile()`, `getTimeSeriesS()` | mol/m³, s | Breakthrough curve |
| `getWarnings()` | – | For example that the fresh bed is too short for the flow |

## Worked example

```java
PackedBedScavengerReactor bed = new PackedBedScavengerReactor()
    .setGeometry(0.5, 2.0, 0.4)
    .setMedia(5.0, 1100.0, 1.0)
    .setRateConstant(8.0)
    .setFeed(2.0, 0.005)
    .setSimulationTime(60.0 * 24 * 3600.0, 0.05)
    .evaluate();

System.out.printf("Bed capacity: %.1f kg H2S%n", bed.getBedCapacityH2sKg());
System.out.printf("Breakthrough at %.2f days%n",
    bed.getBreakthroughTimeS() / 86400.0);
System.out.printf("H2S removed at breakthrough: %.1f kg%n",
    bed.getH2sRemovedAtBreakthroughKg());
System.out.printf("Bed utilisation at breakthrough: %.0f %%%n",
    100 * bed.getBedUtilisationAtBreakthrough());
```

Output:

```
Bed capacity: 73.6 kg H2S
Breakthrough at 2.47 days
H2S removed at breakthrough: 72.7 kg
Bed utilisation at breakthrough: 99 %
```

By hand: 0.393 m³ × 1100 kg/m³ × 5 mol/kg = 2160 mol, or 73.6 kg H2S. The feed
brings 2.0 × 0.005 = 0.01 mol/s, which uses the whole bed in 2.5 days. The
front is very sharp here ($A$ = 251), so almost all the media is used at
breakthrough. The bed is efficient, but far too small for a change-out
interval of 30 days.

## Standards traceability

| Aspect | Standard |
|--------|----------|
| Sulfide-stress-cracking limits (sour service) | NACE MR0175 / ISO 15156 |
| Iron-sulfide / scavenger lab capacity tests | NACE TM0169 |
| Vessel mechanical design | ASME VIII Div. 1 |
| Spent-media disposal | local regulation (typically classified as hazardous if pyrophoric) |

## Sizing workflow

1. Read inlet H2S concentration and gas flow at vessel conditions.
2. Pick a media from vendor data (loading, bulk density, k).
3. Set vessel ID for a target superficial velocity (typically 0.05–0.20 m/s
   for triazine-on-carrier; 0.01–0.05 m/s for iron sponge).
4. Iterate bed height until breakthrough exceeds the required cycle time
   (often 30 or 60 days between change-outs) with utilization at breakthrough ≥ 0.6.
5. Validate against vendor breakthrough curves on the same gas analysis.

## Validation

[`PackedBedScavengerReactorTest`](../../neqsim-process/src/test/java/neqsim/process/chemistry/PackedBedScavengerReactorTest.java)
checks the capacity by hand calculation, the mass balance, the example above
and the breakthrough curve against a separate numerical integration of the two
balance equations. The model has not been compared with measured breakthrough
curves. Compare it with vendor data before it is used for design.

## Related

- [Mechanistic CO2 corrosion](mechanistic_corrosion.md)
- [Compatibility & RCA guide](chemical_compatibility_guide.md)
- [MCP `packedBedScavenger` schema](mcp.md#packedbedscavenger)
