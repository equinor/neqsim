---
title: "Automatic water and structure selection at hydrate onset"
description: "Calculation and validation of the stable incipient hydrate boundary for methane, mixed gas, MEG and brine."
---

For methane with water and one fitted promoter the standard onset temperature and pressure calls can select sH. Read `getHydrateStructureName()` and see the [sH example, parameters and accuracy](../thermo/structure_h_parameter_qualification.md).

## Check the feed behind an MCP hydrate map

For `run_flow_assurance` with `analysis=hydrateRiskMap`, specify the complete wet feed in `components` on one mole basis. For example, 891 mol methane, 99 mol water and 10 mol MEG give 0.01 mole fraction MEG in the whole feed. This differs from a mass fraction in the aqueous phase. Separate `inhibitor`, `tbpFractions`, `plusFraction` and nonempty `analysisConfig` inputs are rejected. A missing model defaults to SRK. An unknown model is an error.

Supply either one pair of `pressure_bara` and `temperature_C` or a nonempty `profilePoints` array. Each station contains exactly `km`, `pressure_bara` and `temperature_C` as finite JSON numbers. Absolute pressure must be positive and temperature must exceed −273.15 °C. The server rejects mixed forms, unsupported fields and invalid stations before solving the profile. For example, to compare 60 bara at 8 °C with 75 bara at 20 °C, put both points in the array. A single top-level point cannot serve as a default for the other stations.

Before comparing margins, check the component names and normalized amounts in `data.feed.components` against the intended feed, including trace components. For `model=CPA` with the default rule, expect `data.model` to be `CPAs-SRK-EOS-statoil`, `data.mixingRule` to be 10 and `data.mixingRuleName` to be `CLASSIC_TX_CPA`. Compare each station in order using distance in km, absolute pressure in bar and temperature in °C. Equal onset temperatures alone cannot establish equal feeds. Keep the original request for replay. Treat `partialData` on error as diagnostic information only.

## Calculate and read the result

For a calculation that returns its result directly, use `hydrateFormationTemperatureWithDiagnostics()` at fixed pressure or `hydrateFormationPressureWithDiagnostics()` at fixed temperature. Both update the fluid and return an immutable boundary result synchronously.

For existing code, set the pressure and call `hydrateFormationTemperature()` to find the onset temperature. Set the temperature and call `hydrateFormationPressure()` to find the onset pressure. After either call, `getHydrateEquilibriumDiagnostics()` returns the water reference and hydrate structure together. The operations update the fluid. A saved result is immutable.

This complete Java example reproduces the lowest-temperature methane case in [issue #5609](https://github.com/equinor/neqsim/issues/5609) and then inverts the calculated temperature.

```java
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateEquilibriumDiagnostics;

public class HydrateBoundaryExample {
  public static void main(String[] args) throws Exception {
    SystemSrkCPAstatoil fluid = new SystemSrkCPAstatoil(250.0, 9.71); // K, bara
    fluid.addComponent("methane", 5.0);          // mol
    fluid.addComponent("water", 1.0 / .01801528); // 1 kg, expressed in mol
    fluid.setMixingRule(10);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    HydrateEquilibriumDiagnostics onset = ops.hydrateFormationTemperatureWithDiagnostics();
    System.out.printf("%.2f K, %s, structure %d%n", onset.getTemperature(),
        onset.getWaterReference(), onset.getHydrateStructure()); // 244.41 K, ICE_IH, structure 1 (sI)

    fluid.setPressure(15.0); // starting guess at the calculated temperature
    HydrateEquilibriumDiagnostics inverse = ops.hydrateFormationPressureWithDiagnostics();
    System.out.printf("%.2f bara, %s, structure %d%n", inverse.getPressure(),
        inverse.getWaterReference(), inverse.getHydrateStructure()); // 9.71 bara, ICE_IH, structure 1 (sI)
  }
}
```

| `getWaterReference()` | Physical interpretation |
| --- | --- |
| `ICE_IH` | Pure ice Ih has the lower water chemical potential. |
| `AQUEOUS_WATER` | Water in the aqueous phase supplies the reference. This includes MEG solutions and brines. |
| `GAS_WATER` | Water vapor in the gas supplies the reference. Gas can be in equilibrium with hydrate without bulk water or ice. |
| `FLUID_WATER` | Another fluid phase, such as oil, supplies the water reference. |
| `UNRESOLVED` | No verified water reference is available. |

`getHydrateStructure()` returns 1 for sI, 2 for sII, or 0 if unresolved. `isConverged()` and `getHydrateResidual()` give numerical checks. `getPhaseTypes()` lists material fluid phases at onset. For a gas-only boundary it contains `GAS`; the incipient hydrate has zero amount. Save the result before running another operation. The getter throws when the current operation has no hydrate boundary result. See [gas in equilibrium with a finite hydrate phase](#gas-in-equilibrium-with-a-finite-hydrate-phase) for a fixed-temperature, fixed-pressure calculation.

### Examples of returned results

For the mixed natural gas examples, the dry gas is 90/7/3 mol% methane/ethane/propane. Mass fractions refer to the gas-free solution; e-CPA uses explicit charge-balanced ions. These are computed examples.

| Feed | Pressure (bara) | Temperature (K) | Water reference | Structure |
| --- | ---: | ---: | --- | --- |
| Methane + water (SRK-CPA) | 9.71 | 244.41 | Ice Ih | sI |
| Natural gas + water (SRK-CPA) | 6.00 | 269.46 | Ice Ih | sII |
| Natural gas + 20 wt% MEG (SRK-CPA) | 6.00 | 266.72 | Aqueous water | sII |
| Natural gas + 3.5 wt% NaCl (e-CPA) | 6.00 | 269.46 | Ice Ih | sII |
| Natural gas + 20 wt% MEG + 3.5 wt% NaCl (e-CPA) | 6.00 | 263.95 | Aqueous water | sII |
| Same inhibited feed (e-CPA) | 2.50 | 251.91 | Ice Ih | sII |

A gas-only fluid split can also return `ICE_IH`. At 5 bara, a 90/8/2 mol% methane/ethane/propane dry gas
with 500 mole ppm water in the total feed reaches sII onset at 262.01 K with `GAS_WATER`. At 600 mole ppm
the onset is 263.39 K and ice Ih supplies the lower water fugacity. The fluid split reports only `GAS` in
both cases. These are SRK-CPA model results. The inverse pressure calculation recovers 5.00 bara for each feed.

### Gas in equilibrium with a finite hydrate phase

A gas can supply both water vapor and the guest molecules that occupy hydrate cages. A water-free feed has no water inventory from which to form hydrate. Water content in this example is 50 **mole ppm** in the total feed, and 90/7/3 is the methane/ethane/propane composition of the dry gas.

```java
double w = 50.e-6;
SystemSrkCPAstatoil gas = new SystemSrkCPAstatoil(275.0, 100.0);
gas.addComponent("methane", (1.0 - w) * .90);
gas.addComponent("ethane", (1.0 - w) * .07);
gas.addComponent("propane", (1.0 - w) * .03);
gas.addComponent("water", w);
gas.setMixingRule(10);
ThermodynamicOperations ops = new ThermodynamicOperations(gas);
ops.hydrateFormationTemperature();
HydrateEquilibriumDiagnostics onset = ops.getHydrateEquilibriumDiagnostics();
System.out.println(onset.getWaterReference());  // GAS_WATER
System.out.println(onset.getHydrateStructure()); // 2 (sII)

gas.setTemperature(onset.getTemperature() - 2.0);
ops.gasHydrateTPflash();
System.out.println(gas.hasPhaseType("gas"));     // true
System.out.println(gas.hasHydratePhase());       // true
System.out.println(gas.hasPhaseType("aqueous")); // false
System.out.println(gas.getHydrateFraction());    // about 8.82e-6 mol/mol feed
```

At 100 bara, the standard onset is 267.59 K and the inverse pressure solve gives 100.00 bara. At 265.59 K the gas and hydrate coexist. The gas retains 42.47 mole ppm water. The host-water fugacity equals the water fugacity in gas (about 0.00256 bar). Each guest's loading follows its cage occupancy at the residual gas fugacities. Two kelvin **above** onset the TP flash finds gas only. The regression also checks a methane-only dry gas (sI) and a 100 mole ppm mixed gas case above 273.15 K (sII).

The finite TP calculation assumes ice is absent. It can retain an aqueous phase when the residual fluid flash finds one. It does not allocate material among gas, hydrate and ice. In these subzero regression cases the final gas water fugacity is independently checked against pure ice and is lower. To interpret hydrate fraction and obtain numerical residuals, see the [gas–hydrate TP flash guide](../thermodynamicoperations/hydrate_flash_operations.md#gas-hydrate-tpflash).

### What the solver compares

Each trial flashes the fluid, uses guest fugacities to fill cages, and selects the eligible lattice with the lowest host-water fugacity. It then solves $f_{w,H}=\min(f_{w,\mathrm{fluid}},f_{w,I})$. The fluid term is the actual water fugacity in the flashed solution or, in its absence, in the fluid reference phase. MEG and salts affect this term through the EOS. A subzero temperature and the mere presence of inhibitors are each insufficient to determine the branch. At the converged point an independent feed flash must reproduce the residual and the water reference (within numerical tolerance at a tie). Pressure uses the same residual in a Brent search bracketed from the starting pressure between 0.01 and 5000 bara.

For the CPA/GF hydrate family, pure ice fugacity is obtained from the sI empty-lattice fugacity divided by the exponential of the dimensionless empty-lattice/ice chemical potential difference in the [methane ice model](methane_ice_hydrate.md). This **one pure-ice reference** is shared by both structures and all gas compositions. Calibration with methane does not substitute dry methane for the actual guests. For the conventional SRK/PVTsim family, integrate fusion relative to the model's pure liquid fugacity. With $x=273.15/T$, the log ice/liquid fugacity ratio is $-6010(1/T-1/273.15)/R+37.29(x-1-\ln x)/R+\Delta v(P-P_0)/(RT)$, with $\Delta v=1.63\times10^{-6}$ m³/mol, $P_0=1$ bar, and pressure in Pa for the volume term.

An ice root below 240 K or above 2000 bar is rejected. The upper pressure bound excludes higher-pressure ice polymorphs and is not a validation range. The code avoids the ice calculation above 278.15 K; that numerical shortcut is above the model crossover. The actual crossover follows the fugacities. Near melting the independent CPA lattice, ice and fluid models can disagree with the physical phase assignment. One rich-gas point measured at 271.00 K and 7.11 bar is predicted at **273.26 K** on the GF ice branch, slightly above the normal melting point. Use measured boundaries near the crossover when phase identity is critical.

The returned boundary describes incipient hydrate with fluid guest fugacities. There is no bulk ice inventory or freeze-concentration mass balance, and the returned fluid split is the reference TP flash. Salt crystallization, ice polymorphs other than Ih, kinetics and all-solid Gibbs minimization are outside scope. The Pitzer implementation retains its existing above-freezing Henry-reference limits and liquid-water selection. Its results are available through the same getter. For a deliberately metastable fluid branch use `setFluidReferenceOnly(true)` on the underlying temperature or pressure flash before `run()`. The legacy integer temperature argument 0 remains the freezing-point operation.

## Measured-data validation

The following are point-weighted mean absolute temperature errors at the experimental pressures. The mixed-gas paper supplies final gas compositions point by point. The regression feed uses ten moles of dry gas with one kilogram of water, so the flashed gas is an approximation to those compositions. No guest parameters were fitted to these data.

| Reference dataset | Points | Model | Temperature error (K) | Other evidence |
| --- | ---: | --- | ---: | --- |
| Methane I-H-V from [#5606](https://github.com/equinor/neqsim/pull/5606) | 19 | SRK-CPA/GF | 0.345 | All returned ice. Fluid-only error 6.437 K. |
| Methane Lw-H-V from #5606 | 430 | SRK-CPA/GF | 0.210 | 428 fluid, 2 ice close to the quadruple point. |
| Methane + MEG from #5606 | 61 | SRK-CPA/GF | 0.442 | All returned fluid water. 0.719 K before the [binary-fitted water–MEG pair](../thermo/hydrate_models.md#srk-cpa-watermeg-pair-fitted-to-binary-water--meg-data). |
| [Yasuda, Ogawa & Ohmura (2010)](https://doi.org/10.1021/je900363n), Table 2, approximately 90/7/3 gas | 10 | SRK/PVTsim / SRK-CPA/GF | 0.903 / 2.759 | Mean absolute pressure error at measured temperatures 3.96% / 13.00%. |
| Same paper, Table 3, approximately 99.48/0.5/0.02 gas | 10 | SRK/PVTsim / SRK-CPA/GF | 1.516 / 0.941 | Pressure errors 5.85% / 4.55%. |
| [Methane + 5 wt% NaCl, Table 5](https://pmc.ncbi.nlm.nih.gov/articles/PMC7655815/) | 5 | electrolyte CPA/GF | 0.575 | All liquid, 6.78% mean absolute pressure error. |

All 20 mixed-gas measurements returned the ice reference in both families. The GF rich-gas predictions are systematically warm, with a maximum deviation of 3.49 K. The two methane measurements labelled liquid for which the automatic result selected ice are at 24.82 and 25.30 bar; the phase label is not an input to the solver. Round trips on the complete 510-point set recover input pressures within 0.001%. Round trips establish inversion consistency, separately from accuracy against measured pressures.

Tests additionally cover mixed gas with MEG/NaCl and added KCl or CaCl₂, on both sides of the transition. These combined-inhibitor cases check branch selection, material and charge balance, and round trips; they do not provide experimental accuracy bounds for those brines. The offline numerical and public-result regressions are in `HydrateAutomaticWaterReferenceTest`.


### Reproduce the five methane cases reported in #5609

All five SRK-CPA/GF calculations use the standard temperature operation with 5 mol methane and 1 kg water. Both directions select ice Ih and sI. The inverse pressure is evaluated at the calculated temperature. The old temperatures were reproduced with the previous fluid-only default.

| Pressure (bara) | Measured (K) | Previous default (K) | Automatic (K) | Calculated − measured (K) |
| ---: | ---: | ---: | ---: | ---: |
| 9.71 | 244.20 | 263.48 | 244.41 | +0.21 |
| 14.85 | 256.30 | 267.64 | 256.25 | −0.05 |
| 20.08 | 265.50 | 270.63 | 265.28 | −0.22 |
| 23.24 | 268.40 | 272.08 | 269.86 | +1.46 |
| 24.71 | 272.20 | 272.68 | 271.82 | −0.38 |

Run the offline regression suite from the repository root. It uses committed measurements and does not require either commercial simulator or a data download.

```sh
./mvnw -Dtest=HydrateAutomaticWaterReferenceTest,MethaneIceHydrateEquilibriumTest,TPHydrateFlashTest test
```

## Measured cost of the standard onset calls

The legacy temperature and pressure methods were run on a single Ubuntu runner with Temurin 21, a single application thread and PR-EOS. Each case resets the starting temperature and pressure, warms the JVM with 20 solves, and measures 31 further solves. The table gives milliseconds per call, averaged across the median of two independent JVMs. The second pass reverses revision order. The calculated boundaries agreed across revisions within 0.0001 K or bar.

| Lattice | Solve | Before sH, c6c6ddae | First sH, a0602068 | Optimized, 14b775a1 |
| --- | --- | ---: | ---: | ---: |
| sI | temperature | 7.73 | 7.86 | 7.09 |
| sI | pressure | 7.12 | 6.92 | 6.84 |
| sII | temperature | 9.83 | 10.08 | 9.47 |
| sII | pressure | 9.62 | 10.21 | 9.52 |
| sH | temperature | — | 9.89 | 9.08 |
| sH | pressure | — | 8.88 | 8.84 |

The sI case uses methane and water. The sII case adds ethane and propane. The sH case adds methylcyclohexane to methane and water. Absolute times depend on hardware, JVM and fluid. The bracketed pressure solve reuses endpoint residuals and only restores the fluid at the returned root when its pressure differs. The temperature search uses a safeguarded secant step as soon as two residuals are available. All cases still perform an independent verification flash. Differences below 1% are too small to distinguish from run-to-run variation. [Both forks, numerical boundaries and 90th percentiles](https://github.com/equinor/neqsim/actions/runs/47559480323/job/145797176836).

To repeat a case from the repository root on Linux or macOS, compile the driver against the revision under test. The first argument selects the feed (1, 2 or 3), the second selects `temperature` or `pressure`, and the last labels the output.

```sh
./mvnw -q -DskipTests compile dependency:build-classpath -Dmdep.outputFile=target/hydrate-classpath
cp_hydrate="neqsim-process/target/classes:neqsim-thermo/target/classes:$(cat target/hydrate-classpath)"
javac -cp "$cp_hydrate" -d target devtools/benchmarks/HydrateOnsetBenchmark.java
java -Xms256m -Xmx512m -cp "target:$cp_hydrate" HydrateOnsetBenchmark 3 pressure current
```
