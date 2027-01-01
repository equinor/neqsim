---
title: Absorbers and Strippers
description: "Model selection, executable workflows, and hydraulic-capacity screening for rigorous tray, shortcut, and rate-based absorber and stripper models."
---

Documentation for gas-liquid mass-transfer equipment in NeqSim. Select the model from the
engineering question first; the classes do not represent interchangeable fidelity levels.

## Table of Contents

- [Overview](#overview)
- [Absorber](#absorber)
- [Stripper](#stripper)
- [Rigorous Tray Absorber](#rigorous-tray-absorber)
- [Rigorous Absorber Capacity Screening](#rigorous-absorber-capacity-screening)
- [Mechanical Design and Debottlenecking](#mechanical-design-and-debottlenecking)
- [Simple Absorber](#simple-absorber)
- [Simple TEG Absorber](#simple-teg-absorber)
- [Simple Amine Absorber](#simple-amine-absorber)
- [Rate-Based Packed Column](#rate-based-packed-column)
- [Legacy Rate-Based Absorber](#legacy-rate-based-absorber)
- [Examples](#examples)

---

## Overview

**Package:** `neqsim.process.equipment.absorber`

| Class | Use when | Important boundary |
| --- | --- | --- |
| `AbsorptionColumn` | Counter-current equilibrium trays with Murphree efficiencies | No tray hydraulics, reactions, entrainment, or flooding feed back into the MESH solver; native post-run Fs, Souders-Brown, wetting, and capacity-constraint results are screening-only |
| `StrippingColumn` | Counter-current equilibrium trays for stripping service | Fixed tray temperatures imply unreported heating or cooling; the column shares the mechanical-design rating |
| `PackedColumn` | Equilibrium-stage contactor with packing HETP and hydraulic rating | Use `RateBasedPackedColumn` when axial film-rate profiles or local transfer reversal matter |
| `RateBasedPackedColumn` | Packed-column films, hydraulics, profiles, or local transfer reversal | Requires packing and transport-property inputs |
| `SimpleTEGAbsorber` | Fast TEG dehydration screening and Fs-factor sizing | Shortcut rather than a rigorous tray or rate-based model |
| `SimpleAmineAbsorber` | User-specified CO2/H2S removal and preliminary amine sizing | Removal efficiencies are inputs, not reaction-rate predictions |
| `SimpleAbsorber` | Compatibility with the legacy single-feed MDEA/CO2 shortcut | Not a general two-stream absorber; do not use for new rigorous studies |
| `WaterStripperColumn` | Compatibility with the legacy water-specific shortcut (Kremser equation with the stripping factor S = K V/L) | Does not expose the rigorous tray MESH and residual contracts |
| `RateBasedAbsorber` | Compatibility with the earlier one-direction film model | Prefer `RateBasedPackedColumn` for new packed-column studies |
| `H2SScavenger` | H2S scavenger screening | Separate from staged or packed solvent columns |

Absorption means net transfer from gas to liquid; stripping means net transfer from liquid to
gas. The rigorous tray classes allow either direction for an individual component when the
thermodynamic driving force reverses.

---

## Absorber

Use `AbsorptionColumn` when a thermodynamic model can represent both gas and solvent phases and
the engineering question is tray count or Murphree-efficiency sensitivity. Use
`RateBasedPackedColumn` when packing hydraulics or film rates matter. Use the named TEG or amine
shortcut only when its documented screening assumptions are acceptable.

The rigorous absorber accepts the gas at tray 0 and the solvent at tray
`numberOfTrays - 1`. Tray numbering is bottom-up. Pressure setters use bara; stream
temperature, pressure, and flow calls remain unit-bearing.

---

## Stripper

`StrippingColumn` is the rigorous tray counterpart to `AbsorptionColumn`. Stripping gas enters
tray 0 and rich liquid enters tray `numberOfTrays - 1`. This complete methanol/water example is
grounded in `StrippingColumnTest` and uses the MESH-residual solver explicitly.

```java
import neqsim.process.equipment.absorber.StrippingColumn;
import neqsim.process.equipment.distillation.DistillationColumn;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkCPA;

SystemSrkCPA gasFluid = new SystemSrkCPA(333.15, 2.0);
gasFluid.addComponent("nitrogen", 0.999);
gasFluid.addComponent("methanol", 0.001);
gasFluid.addComponent("water", 0.0);
gasFluid.setMixingRule(10);
gasFluid.setMultiPhaseCheck(false);

Stream strippingGas = new Stream("methanol stripping gas", gasFluid);
strippingGas.setFlowRate(100.0, "kg/hr");
strippingGas.setTemperature(60.0, "C");
strippingGas.setPressure(2.0, "bara");

SystemSrkCPA liquidFluid = new SystemSrkCPA(333.15, 2.0);
liquidFluid.addComponent("nitrogen", 0.0);
liquidFluid.addComponent("methanol", 0.04);
liquidFluid.addComponent("water", 0.96);
liquidFluid.setMixingRule(10);
liquidFluid.setMultiPhaseCheck(false);

Stream richLiquid = new Stream("methanol rich water", liquidFluid);
richLiquid.setFlowRate(1000.0, "kg/hr");
richLiquid.setTemperature(60.0, "C");
richLiquid.setPressure(2.0, "bara");

StrippingColumn stripper = new StrippingColumn("methanol stripper", 4);
stripper.addStrippingGasStream(strippingGas);
stripper.addRichLiquidStream(richLiquid);
stripper.setTopPressure(2.0);
stripper.setBottomPressure(2.0);
stripper.setSolverType(DistillationColumn.SolverType.MESH_RESIDUAL);
stripper.setTemperatureTolerance(1.0e-2);
stripper.setMassBalanceTolerance(5.0e-2);
stripper.setEnthalpyBalanceTolerance(5.0e-2);
stripper.setMaxNumberOfIterations(80);
for (int trayNumber = 0; trayNumber < stripper.getNumberOfTrays(); trayNumber++) {
  stripper.getTray(trayNumber).setOutTemperature(333.15);
  stripper.setComponentMurphreeEfficiency(trayNumber, "methanol", 0.70);
}

ProcessSystem process = new ProcessSystem();
process.add(strippingGas);
process.add(richLiquid);
process.add(stripper);
process.run();

if (!stripper.solved()) {
  throw new IllegalStateException(stripper.getConvergenceDiagnostics());
}

StreamInterface overheadGas = stripper.getOverheadGasStream();
StreamInterface leanLiquid = stripper.getLeanLiquidStream();
double inletMass = strippingGas.getFlowRate("kg/hr") + richLiquid.getFlowRate("kg/hr");
double massBalanceError = Math.abs(stripper.getMassBalance("kg/hr"));
if (massBalanceError > 5.0e-3 * inletMass || leanLiquid.getFlowRate("kg/hr") <= 0.0) {
  throw new IllegalStateException("Stripper total mass balance did not close");
}

double inletGasMethanol =
    strippingGas.getFluid().getPhase(0).getComponent("methanol").getFlowRate("kg/hr");
double overheadMethanol =
    overheadGas.getFluid().getPhase(0).getComponent("methanol").getFlowRate("kg/hr");
if (!(overheadMethanol > inletGasMethanol)) {
  throw new IllegalStateException("The configured case did not strip methanol");
}
```

Always verify total and named-component closure, the active solver and MESH residuals, physical
product bounds, and sensitivity to tray count and efficiency. The focused repository regression
checks every named component and verifies that changing methanol efficiency changes transfer.

When tray temperatures are fixed, their required heating or cooling is implicit.
`getEnergyBalanceError()` is a convergence diagnostic, not an equipment-duty result. Use a
reboiled `DistillationColumn` when reboiler duty or boilup ratio is a process specification, and
use `RateBasedPackedColumn` for packed-column films and hydraulics.

---

## Rigorous Tray Absorber

`AbsorptionColumn` reuses the rigorous distillation-column solver without a condenser or
reboiler. This complete TEG example uses the same component set in both feeds, CPA with mixing
rule 10, fixed tray temperatures, explicit convergence tolerances, and component-specific
Murphree efficiencies.

```java
import neqsim.process.equipment.absorber.AbsorptionColumn;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkCPAstatoil;

SystemSrkCPAstatoil gasFluid = new SystemSrkCPAstatoil(303.15, 70.0);
gasFluid.addComponent("nitrogen", 0.01);
gasFluid.addComponent("CO2", 0.02);
gasFluid.addComponent("methane", 0.90);
gasFluid.addComponent("ethane", 0.05);
gasFluid.addComponent("propane", 0.0195);
gasFluid.addComponent("water", 0.0005);
gasFluid.addComponent("TEG", 0.0);
gasFluid.setMixingRule(10);
gasFluid.setMultiPhaseCheck(false);

Stream wetGas = new Stream("wet feed gas", gasFluid);
wetGas.setFlowRate(5000.0, "kg/hr");
wetGas.setTemperature(30.0, "C");
wetGas.setPressure(70.0, "bara");

SystemSrkCPAstatoil tegFluid = new SystemSrkCPAstatoil(308.15, 70.0);
tegFluid.addComponent("nitrogen", 0.0);
tegFluid.addComponent("CO2", 0.0);
tegFluid.addComponent("methane", 0.0);
tegFluid.addComponent("ethane", 0.0);
tegFluid.addComponent("propane", 0.0);
tegFluid.addComponent("water", 0.005);
tegFluid.addComponent("TEG", 0.995);
tegFluid.setMixingRule(10);
tegFluid.setMultiPhaseCheck(false);

Stream leanTeg = new Stream("lean TEG", tegFluid);
leanTeg.setFlowRate(500.0, "kg/hr");
leanTeg.setTemperature(35.0, "C");
leanTeg.setPressure(70.0, "bara");

AbsorptionColumn absorber = new AbsorptionColumn("TEG contactor", 4);
absorber.setInternalDiameter(1.2); // m; actual or candidate shell internal diameter
absorber.addGasInStream(wetGas);
absorber.addSolventInStream(leanTeg);
absorber.setTopPressure(70.0);
absorber.setBottomPressure(70.0);
absorber.setTemperatureTolerance(1.0e-2);
absorber.setMassBalanceTolerance(5.0e-2);
absorber.setEnthalpyBalanceTolerance(5.0e-2);
absorber.setMaxNumberOfIterations(80);
for (int trayNumber = 0; trayNumber < absorber.getNumberOfTrays(); trayNumber++) {
  absorber.getTray(trayNumber).setOutTemperature(303.15);
  absorber.setComponentMurphreeEfficiency(trayNumber, "water", 0.70);
}

ProcessSystem process = new ProcessSystem();
process.add(wetGas);
process.add(leanTeg);
process.add(absorber);
process.run();

if (!absorber.solved()) {
  throw new IllegalStateException(absorber.getConvergenceDiagnostics());
}

StreamInterface treatedGas = absorber.getGasOutStream();
StreamInterface richTeg = absorber.getLiquidOutStream();
double inletMass = wetGas.getFlowRate("kg/hr") + leanTeg.getFlowRate("kg/hr");
double massBalanceError = Math.abs(absorber.getMassBalance("kg/hr"));
if (massBalanceError > 5.0e-3 * inletMass || richTeg.getFlowRate("kg/hr") <= 0.0) {
  throw new IllegalStateException("Absorber total mass balance did not close");
}

double wetGasWater =
    wetGas.getFluid().getPhase(0).getComponent("water").getFlowRate("kg/hr");
double treatedGasWater =
    treatedGas.getFluid().getPhase(0).getComponent("water").getFlowRate("kg/hr");
if (!(treatedGasWater < wetGasWater)) {
  throw new IllegalStateException("The configured case did not remove water");
}
```

An efficiency of 1.0 gives an ideal equilibrium stage. A tray/component value has the highest
priority, followed by the column-wide component value, inherited tray value, and inherited
column-wide value. The correction normalizes the vapor composition and applies a complementary
liquid correction so the tray component inventory is preserved.

The process model is intended for staged physical absorption. It does not feed tray hydraulics,
entrainment, or flooding back into the MESH equations, but the shared column mechanical design can
rate those limits after convergence. It does not model rate-based packing or reactions. The repository regression covers TEG
dehydration, lean-oil hydrocarbon recovery, methanol water wash, convergence, total balance,
named-component balance, and efficiency sensitivity.

---

## Rigorous Absorber Capacity Screening

After the rigorous column has converged, `AbsorptionColumn` exposes two live gas-capacity
indicators plus a liquid wetting rate. These are post-process screens: they read the solved outlet
states and current internal diameter, but they do not change tray flows, efficiencies, convergence,
or pressure drop in the MESH solve.

The inherited Fs factor and the Souders-Brown gas load factor use different density corrections:

$$F_s=v_s\sqrt{\rho_g}$$

$$K_s=v_s\sqrt{\frac{\rho_g}{\rho_\ell-\rho_g}}$$

where $v_s=Q_g/A$ is superficial gas velocity in m/s, $A=\pi D^2/4$, and gas and liquid
densities are in kg/m³. `getFsFactor()` therefore returns m/s·sqrt(kg/m³), while
`getGasLoadFactor()` returns m/s. `getWettingRate()` returns liquid m³/h per m² of column
cross-section.

Continue from the complete TEG example above:

```java
import neqsim.process.equipment.capacity.CapacityConstraint;

absorber.setMaxAllowableFsFactor(3.0);
absorber.setMaxAllowableGasLoadFactor(0.15);

double superficialVelocity = absorber.getGasSuperficialVelocity();
double fsFactor = absorber.getFsFactor();
double gasLoadFactor = absorber.getGasLoadFactor();
double wettingRate = absorber.getWettingRate();

double minimumDiameterByFs = absorber.getMinimumDiameterForFsLimit();
double minimumDiameterByGasLoad = absorber.getMinimumDiameterForGasLoadLimit();

if (!Double.isFinite(superficialVelocity) || superficialVelocity <= 0.0
    || !Double.isFinite(fsFactor) || fsFactor <= 0.0
    || !Double.isFinite(gasLoadFactor) || gasLoadFactor <= 0.0
    || !Double.isFinite(wettingRate) || wettingRate <= 0.0
    || minimumDiameterByFs <= 0.0 || minimumDiameterByGasLoad <= 0.0) {
  throw new IllegalStateException("Absorber capacity inputs are unavailable");
}

double fsUtilization = absorber.getFsFactorUtilization();
double gasLoadUtilization = absorber.getGasLoadFactorUtilization();
boolean fsWithinLimit = absorber.isFsFactorWithinDesignLimit();
boolean gasLoadWithinLimit = absorber.isGasLoadFactorWithinDesignLimit();

CapacityConstraint fsConstraint =
    absorber.getCapacityConstraints().get("fsFactor");
CapacityConstraint gasLoadConstraint =
    absorber.getCapacityConstraints().get("gasLoadFactor");
if (fsConstraint == null || gasLoadConstraint == null) {
  throw new IllegalStateException("Absorber capacity constraints were not initialized");
}
```

The constructor defaults are 3.0 m/s·sqrt(kg/m³) for Fs and 0.15 m/s for
`K_s`. They are software screening defaults, not vendor guarantees or universal packing/tray
limits. Set project- and internals-specific values before using utilization in a bottleneck study.
Both setters update the corresponding live SOFT constraint immediately. The constraints are named
`fsFactor` and `gasLoadFactor`, have `dataSource = "equipment"`, and appear in ordinary
process utilization snapshots.

A utilization above 1.0 means the configured limit is exceeded. The two
`getMinimumDiameter...` methods calculate screening diameters at the current solved gas rate and
outlet densities; they do not resize the column or rerun the process.

### Fail-closed interpretation

A returned zero is an unavailable-result sentinel, not proof of spare capacity. It is returned
before outlet states exist, when the diameter is not positive, or when required density data are
invalid. Consequently, `isFsFactorWithinDesignLimit()` or
`isGasLoadFactorWithinDesignLimit()` can be `true` for an unavailable zero result; require
positive finite factors and diameters before accepting either boolean.

For near-dry liquid outlets, the current gas-load implementation substitutes 1000 kg/m³ when the
raw liquid-gas density difference is below 10 kg/m³. Record that fallback when it is triggered and
replace the screen with representative liquid-property and vendor hydraulic data for design work.
Use `DistillationColumnMechanicalDesign.calcDesign()` for the more detailed packing/tray flood,
demister, wetting, and pressure-drop rating described next.

---

## Mechanical Design and Debottlenecking

`DistillationColumnMechanicalDesign` provides a common hydraulic-capacity layer for
`PackedColumn`, `AbsorptionColumn`, `StrippingColumn`, and ordinary `DistillationColumn`
equipment. It combines the controlling packing or tray flood fraction, Fs factor, optional outlet
mist eliminator K-factor, minimum packing wetting, and total pressure drop. Calling `calcDesign()`
also registers normalized capacity constraints on the column, so process utilization snapshots and
bottleneck tools can see `column internals flooding`, `outlet demister`, and
`contactor pressure drop`.

For a brownfield study, set the actual shell diameter rather than allowing automatic sizing. The
following fragment is exercised by `PackedColumnTest` after the TEG contactor has been run:

```java
import neqsim.process.mechanicaldesign.distillation.ContactorCapacityComparison;
import neqsim.process.mechanicaldesign.distillation.ContactorCapacityResult;
import neqsim.process.mechanicaldesign.distillation.DistillationColumnMechanicalDesign;

DistillationColumnMechanicalDesign design =
    (DistillationColumnMechanicalDesign) contactor.getMechanicalDesign();
design.setColumnDiameterOverride(contactor.getInternalDiameter());
design.configureOutletDemister("wire_mesh", "Standard Knitted");
design.setMaxContactorPressureDropBar(0.5);
design.calcDesign();

ContactorCapacityResult operatingPoint = design.getContactorCapacityResult();
double utilization = operatingPoint.getOverallUtilization();
String bottleneck = operatingPoint.getBottleneck();
double fs = operatingPoint.getFsFactor();

ContactorCapacityComparison retrofit = design.comparePackedInternals(
    "Mellapak-250Y", true, 1.30, "wire_mesh", "Low Pressure Drop");
double estimatedUpliftPercent = retrofit.getEstimatedCapacityIncreasePercent();
String candidateBottleneck = retrofit.getCandidate().getBottleneck();
```

The `1.30` value is an explicit, relative hydraulic-capacity factor, not a property inferred from
the packing trade name. Keep it at `1.0` for the base GPDC correlation and use another value only
when vendor data supports it at the relevant gas density, liquid load, pressure, and solvent
service. Demister subtypes resolve through `designdata/SeparatorInternals.csv`; a glycol service
does not automatically change K-factor. Add or select the applicable vendor-tested mist-eliminator
record.

The reported maximum gas rate is a screening estimate. It assumes unchanged physical properties
and liquid rate, treats packing and demister headroom as approximately linear with gas rate, and
uses a square-root pressure-drop headroom. Re-run the process and mechanical design at candidate
rates, check solvent distribution and glycol carry-over, and obtain final guarantees from the
internals supplier. A stated 20–40% retrofit objective is therefore an input hypothesis to test;
the calculation can return a smaller gain or a new controlling bottleneck.

---

## Simple Absorber

`SimpleAbsorber` is a legacy single-feed MDEA/CO2 shortcut. Its public constructors accept only
a name or a name plus one inlet stream. It internally creates a second MDEA/water state from the
feed CO2 inventory; there is no three-argument gas-plus-solvent constructor.

Do not describe `setAproachToEquilibrium(double)` as a Murphree tray efficiency. In this class it
sets the legacy CO2 loading target. Likewise, `setNumberOfStages`,
`setNumberOfTheoreticalStages`, `setStageEfficiency`, `setHTU`, and `setNTU` store
shortcut/sizing metadata; the current `run()` method does not turn those values into a
counter-current tray calculation. Use `AbsorptionColumn` for tray efficiencies,
`RateBasedPackedColumn` for packed-column transfer, or `SimpleAmineAbsorber` for the supported
user-specified removal-efficiency shortcut.

---

## Simple TEG Absorber

`SimpleTEGAbsorber` extends the base absorber with TEG-specific sizing via the Kremser equation and Fs-factor capacity checking.

### Fs-Factor Sizing

The Fs-factor determines whether the contactor diameter is adequate for the gas load. Industry practice limits Fs to approximately 2.5-3.5 (Pa)^0.5 for structured packing:

```java
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;

SimpleTEGAbsorber tegAbsorber = new SimpleTEGAbsorber("TEG Contactor");
tegAbsorber.addGasInStream(wetGasStream);
tegAbsorber.addSolventInStream(leanTEGStream);
tegAbsorber.run();

// Fs-factor capacity check
double fs = tegAbsorber.getFsFactor();
double maxFs = tegAbsorber.getMaxAllowableFsFactor();  // default 3.0 (Pa)^0.5
boolean withinLimit = tegAbsorber.isFsFactorWithinDesignLimit();
double utilization = tegAbsorber.getFsFactorUtilization();  // fs / maxFs

// Minimum diameter needed
double minDiameter = tegAbsorber.getMinimumDiameterForFsLimit();

// Full validation report
String report = tegAbsorber.validateContactorDesign();
System.out.println(report);
```

Use the **gas phase** of the treated outlet for both the actual volume rate and gas
density. Oil routed to this outlet contributes to the material balance but is
excluded from the superficial gas velocity. For the Souders–Brown gas load,
the liquid density comes from the phase richest in TEG at the rich-solvent
outlet. That phase can follow an oil phase when condensate leaves with the solvent.

### Dense gas and solvent composition

The contactor needs separate gas and solvent inventories. If the fast pressure–enthalpy
flash returns only one phase, the absorber retries from the saved mixing state with
phase stability enabled. A persistent single phase is rejected before water transfer.
For two active phases, the Kremser fraction at absorption factor one is
$N/(N+1)$ for $N$ theoretical stages.

Check the solvent basis before comparing circulation rates. Adding 99 mol TEG and
1 mol water gives 99 mol% TEG, about 99.88 wt%. For 99 wt% use amounts proportional
to 99 divided by the molar mass of TEG and 1 divided by the molar mass of water.
Check water and TEG across both outlets. A closed inventory does not establish
the accuracy of predicted glycol solubility in dense CO₂.

### TEG Quality and Water Dew Point

Run the contactor after changing either feed. The equilibrium limit uses the Kremser
estimate of the gas water mole fraction in equilibrium with lean glycol, the
contactor's dry gas composition and its pressure. The water dew-point flash uses a
pure condensed water reference. This is a screening estimate. The actual treated
gas water content also depends on stage efficiency and circulation.

The getter returns `0.0` without a solvent stream and `NaN` when the equilibrium
state is unavailable or the flash fails. Both cases fail the quality-margin check.

```java
// Check equilibrium water dew point from lean TEG stream
double dewPointK = tegAbsorber.getLeanTEGEquilibriumWaterDewPoint();
if (Double.isFinite(dewPointK) && dewPointK > 0.0) {
    System.out.println("Lean TEG equilibrium water dew point = " + (dewPointK - 273.15) + " °C");
}

// Check if TEG quality margin is adequate (target dew point in °C, margin in °C)
boolean adequate = tegAbsorber.hasAdequateTEGQualityMargin(-18.0, 10.0);
```

### Key Methods

| Method | Description |
|--------|-------------|
| `getFsFactor()` | Fs-factor based on the outlet gas phase |
| `getGasLoadFactor()` | Souders–Brown gas load (m/s) using gas and rich glycol phase densities |
| `getMaxAllowableFsFactor()` | Design limit (default 3.0) |
| `isFsFactorWithinDesignLimit()` | Check if Fs is below limit |
| `getFsFactorUtilization()` | Fraction of capacity used (0-1) |
| `getMinimumDiameterForFsLimit()` | Minimum diameter at current gas load |
| `getLeanTEGEquilibriumWaterDewPoint()` | Equilibrium gas water dew point (K) for the last contactor run |
| `hasAdequateTEGQualityMargin(double, double)` | Check target dew point (°C) vs margin (°C) |
| `validateContactorDesign()` | Full text validation report |

---

## Simple Amine Absorber

`SimpleAmineAbsorber` models amine-based gas sweetening for CO2 and H2S removal. It calculates acid gas removal by applying user-specified removal efficiencies, and includes design calculations for column sizing, loading, and validation.

### Basic Usage

```java
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

// Create sour gas
SystemSrkEos sourGas = new SystemSrkEos(273.15 + 40.0, 70.0);
sourGas.addComponent("methane", 0.85);
sourGas.addComponent("CO2", 0.10);
sourGas.addComponent("H2S", 0.005);
sourGas.addComponent("ethane", 0.045);
sourGas.setMixingRule("classic");

Stream sourGasStream = new Stream("Sour Gas", sourGas);
sourGasStream.setFlowRate(50000.0, "kg/hr");

// Create amine absorber
SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("MDEA Absorber", sourGasStream);
absorber.setAmineType("MDEA");
absorber.setAmineConcentrationWtPct(50.0);
absorber.setCO2RemovalEfficiency(0.95);
absorber.setH2SRemovalEfficiency(0.99);

// Wire into process
ProcessSystem process = new ProcessSystem();
process.add(sourGasStream);
process.add(absorber);
process.run();

// Get treated gas
Stream sweetGas = (Stream) absorber.getSweetGasOutStream();
```

### With Lean Amine Stream

When a lean amine stream is provided, the absorber also calculates the rich amine outlet (acid gas picked up by the solvent):

```java
// Lean amine
SystemSrkEos amineFluid = new SystemSrkEos(273.15 + 42.0, 70.0);
amineFluid.addComponent("MDEA", 0.50);
amineFluid.addComponent("water", 0.50);
amineFluid.setMixingRule("classic");

Stream leanAmine = new Stream("Lean Amine", amineFluid);
leanAmine.setFlowRate(30000.0, "kg/hr");

absorber.setLeanAmineInStream(leanAmine);
process.add(leanAmine);
process.run();

// Rich amine with absorbed acid gas
Stream richAmine = (Stream) absorber.getRichAmineOutStream();
```

### Design Calculations

With a nonreacting lean stream containing the named amine, read `getRichAmineLoading()` immediately
after `run()`. This is the overall molar ratio (CO2 + H2S) / amine in the rich outlet, including
any gas released in the outlet flash. It is a material balance. Liquid speciation and the equilibrium
capacity require a separate model. Include each transferred gas in the lean component list, even
at zero initial flow.

For an all-liquid lean feed, `getRequiredCirculationRate()` sizes the solution flow in m³/h
from the net mol/s transferred, the lean density, the configured amine weight fraction and
the difference between the overall rich loading and the configured lean loading. Set both
design inputs consistently with the feed. Zero can also mean the sizing basis is unavailable,
for example when the working capacity is nonpositive.

For a separate design estimate, `calcRichAmineLoading` takes an **equilibrium loading in mol/mol**.
Passing a solvent rate in kg/h gives a meaningless result. This call replaces the rich loading,
so call `calcRequiredCirculationRate` afterwards to size for that estimate.

```java
// Acid gas loading
absorber.setLeanAmineLoading(0.01);
absorber.setApproachToEquilibrium(0.70);
double richLoading = absorber.calcRichAmineLoading(0.50);
// richLoading = 0.01 + (0.50 - 0.01) * 0.70 = 0.353 mol/mol

// Amine circulation rate
double rate = absorber.calcRequiredCirculationRate(
    10.0,     // mol/s acid gas to remove
    1050.0,   // kg/m3 amine density
    0.119     // kg/mol MDEA molar mass
);

// Packing height with redistribution sections
absorber.setMaxPackingHeightPerSection(5.5);
absorber.calcPackingHeight(1.0, 12.0);  // HTU=1.0m, NTU=12
int sections = absorber.getNumberOfPackingSections();  // 3

// Demister K-factor
double kFactor = absorber.calcDemisterKFactor(2.0, 50.0, 1050.0);
boolean withinLimit = absorber.isDemisterWithinLimit();  // K <= 0.08

// Temperature margin check
boolean tempOk = absorber.checkAmineTemperatureMargin(30.0, 37.0);  // need 6°C margin

// Foaming derating
double effectiveFlow = absorber.getEffectiveGasCapacityWithFoamingMargin(100.0);  // 120.0
```

### Design Validation

```java
// Run all design checks at once
Map<String, SimpleAmineAbsorber.DesignCheck> checks = absorber.validateDesign();
for (Map.Entry<String, SimpleAmineAbsorber.DesignCheck> entry : checks.entrySet()) {
    System.out.println(entry.getKey() + ": " +
        (entry.getValue().isPassed() ? "PASS" : "FAIL") +
        " - " + entry.getValue().getDetail());
}

// Get full design summary
System.out.println(absorber.getDesignSummary());
```

### Design Parameters

| Parameter | Default | Description |
|-----------|---------|-------------|
| Amine type | MDEA | Amine solvent (MDEA, DEA, MEA, AMDEA). Other names are refused |
| Concentration | 50 wt% | Amine weight percent in lean solvent |
| CO2 removal | 90% | Overall CO2 removal efficiency |
| H2S removal | 99% | Overall H2S removal efficiency |
| Foaming margin | 20% | Capacity derating for foaming |
| Max packing height | 5.5 m | Maximum per section before redistribution |
| Amine temperature margin | 6 °C | Lean amine T above gas feed T |
| Gas carry-under | 0.03 | Am3 gas per Am3 amine |
| Demister K-factor limit | 0.08 m/s | Wire mesh at gas outlet |
| Approach to equilibrium | 70% | Fraction of thermodynamic equilibrium loading |

### Heat of Absorption and Loading Check

The heat of absorption of CO2 and H2S warms the rich amine: temperature rise = heat / (mass flow x 3.8 kJ/kg K). The
gas keeps its temperature. Read the heat with `getHeatOfAbsorptionKW()`.

The removal efficiency is an input, so the unit gives the requested sweet gas also when the amine flow is too low.
After each run, read `getLoadingWarnings()`:

- The CO2 pressure over the rich amine is compared with the CO2 pressure in the sour gas, and the CO2 pressure over the
  lean amine with the sweet gas. If the amine has the higher pressure, that removal is not possible. The pressures come
  from the Kent-Eisenberg model for MEA and MDEA, typically within a factor of two of measured values.
- With H2S, or with DEA or AMDEA, the total loading is compared with 1 mol acid gas per mol amine. The CO2 pressure over
  DEA is not compared with measured data, so it does not give a warning.

`ProcessValidator` and the quality gate of `runProcess` report these texts as `AMINE_LOADING`.

An empty list means that this screening found no problem. It does not prove that the column reaches the removal.

### Regeneration

`SimpleAmineRegenerator` strips the rich amine and estimates the reboiler duty:

```java
SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("Regenerator", absorber.getRichAmineOutStream());
regenerator.setReboilerTemperatureC(120.0);
regenerator.setLeanLoadingTarget(0.01);
regenerator.run();

double dutyKW = regenerator.getReboilerDutyKW();
double specificDuty = regenerator.getSpecificReboilerDutyMJperKgAcidGas();
```

| Duty term | Calculation | Getter |
|-----------|-------------|--------|
| Desorption | Heat of absorption x stripped flow, for CO2 and H2S | `getDesorptionDutyKW()` |
| Heating | Rich amine flow x 3.8 kJ/kg K x (reboiler - inlet temperature) | `getSensibleDutyKW()` |
| Steam | 1.5 mol steam per mol CO2 and H2S stripped x 40.7 kJ/mol | `getStrippingDutyKW()` |

The heating term is there whenever amine flows, also when nothing is stripped. Without a heat exchanger between lean and
rich amine it is much larger than in a real plant. `getSpecificReboilerDutyMJperKgCO2()` is NaN when no CO2 is stripped.

A fluid model without the amine reactions flashes the bound CO2 out of the hot lean amine as free gas. A pump after the
regenerator then has two-phase suction. Call `fluid.setForceSinglePhase("AQUEOUS")` on the solvent after the mixing rule
is set to keep it liquid through the loop, or set `"forceSinglePhase": "aqueous"` in a JSON fluid. The acid gas outlet of
the regenerator is not held. The [JSON guide](../../integration/web_api_json_process_builder.md) lists the units that
flash freely again.

The model has no amine degradation, so loadings and duty look normal at any reboiler temperature. Above 125 °C the
regenerator logs a warning, and `getDesignSummary()` and `getDegradationFinding()` give it too. A reboiler that is colder
than the rich amine stops the run with an `IllegalStateException`. `ProcessValidator` reports the warning as
`SOLVENT_DEGRADATION`, also for amine and TEG in a `DistillationColumn`, a `Heater` or a glycol module. The limits are
the top of the normal reboiler range: 125 °C for MEA, DEA and MDEA, and 204.4 °C (400 °F) for TEG. They are screening
values and not degradation rates. Amines degrade slowly below the limit too.

Water that leaves with the acid gas is taken from the lean amine, 0.10 mol per mol acid gas by default. A closed solvent
loop therefore needs make-up water. Without make-up, call `setOverheadWaterMolRatio(0.0)`, which means that the overhead
condenser returns all water. Otherwise the loop loses water in each pass and the recycle does not converge.

---

## Examples

### Example 1: Amine Gas Treating

```java
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;

// Sour gas
SystemSrkCPAstatoil sourGas = new SystemSrkCPAstatoil(313.15, 70.0);
sourGas.addComponent("methane", 0.85);
sourGas.addComponent("CO2", 0.10);
sourGas.addComponent("H2S", 0.01);
sourGas.addComponent("water", 0.04);
sourGas.setMixingRule("classic");

Stream gasIn = new Stream("Sour Gas", sourGas);
gasIn.setFlowRate(100000.0, "Sm3/hr");
gasIn.run();

// Amine absorber
SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("MDEA Contactor", gasIn);
absorber.setAmineType("MDEA");
absorber.setAmineConcentrationWtPct(50.0);
absorber.setCO2RemovalEfficiency(0.95);
absorber.setH2SRemovalEfficiency(0.99);
absorber.run();

// Results
Stream sweetGas = (Stream) absorber.getSweetGasOutStream();
```

### Example 2: TEG Dehydration

```java
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;

// Wet natural gas
SystemSrkEos wetGas = new SystemSrkEos(303.15, 70.0);
wetGas.addComponent("methane", 0.90);
wetGas.addComponent("ethane", 0.05);
wetGas.addComponent("propane", 0.03);
wetGas.addComponent("water", 0.02);
wetGas.setMixingRule("classic");

Stream gasIn = new Stream("Wet Gas", wetGas);
gasIn.setFlowRate(5000000.0, "Sm3/day");
gasIn.run();

// Lean TEG
SystemSrkEos teg = new SystemSrkEos(313.15, 70.0);
teg.addComponent("TEG", 0.99);
teg.addComponent("water", 0.01);
teg.setMixingRule("classic");

Stream leanTEG = new Stream("Lean TEG", teg);
leanTEG.setFlowRate(1000.0, "kg/hr");
leanTEG.run();

// Contactor
SimpleTEGAbsorber contactor = new SimpleTEGAbsorber("TEG Contactor");
contactor.addGasInStream(gasIn);
contactor.addSolventInStream(leanTEG);
contactor.run();

// Results
Stream dryGas = (Stream) contactor.getGasOutStream();
double fs = contactor.getFsFactor();
System.out.println("Fs-factor: " + fs);
```

### Example 3: Water Wash Column

```java
// Gas with methanol
SystemSrkEos gas = new SystemSrkEos(280.0, 50.0);
gas.addComponent("methane", 0.95);
gas.addComponent("methanol", 0.03);
gas.addComponent("water", 0.02);
gas.setMixingRule("classic");

Stream gasIn = new Stream("Gas", gas);
gasIn.setFlowRate(10000.0, "kg/hr");
gasIn.run();

// Wash water
SystemSrkEos water = new SystemSrkEos(290.0, 50.0);
water.addComponent("water", 1.0);
water.setMixingRule("classic");

Stream washWater = new Stream("Wash Water", water);
washWater.setFlowRate(500.0, "kg/hr");
washWater.run();

// Simple absorber (constructor takes gas and solvent streams)
SimpleAbsorber waterWash = new SimpleAbsorber("Water Wash", gasIn, washWater);
waterWash.setAproachToEquilibrium(0.85);
waterWash.run();

Stream cleanGas = (Stream) waterWash.getGasOutStream();
```

---

## Rate-Based Packed Column

`RateBasedPackedColumn` is the recommended non-equilibrium packed-column model for physical absorption and stripping. The gas enters the bottom, the liquid enters the top, and the packed section is solved as counter-current axial segments.

The model combines existing NeqSim functionality:

- Thermodynamic flashes provide the segment equilibrium driving force.
- Physical-property models provide effective gas and liquid diffusivities at the temperature and pressure of the segment. A warning is logged if a default is used instead (1.5e-5 m²/s divided by the pressure in bara for gas, 1.5e-9 m²/s for liquid).
- `PackingHydraulicsCalculator` provides wetted area, pressure drop, flooding fraction, and volumetric film coefficients.
- A Maxwell-Stefan matrix film model can correct component film coefficients using NeqSim binary diffusivities and phase composition.
- A Chilton-Colburn analogy can calculate explicit interphase heat transfer from the same packed-bed film data.
- An optional simultaneous segment residual solver couples component fluxes, interface temperature, interface equilibrium, and segment enthalpy targets.
- An optional column-wide equation-oriented solver couples all segment fluxes, outlet temperatures, interface temperatures, component balances, and energy residuals in one damped Newton system.
- `PackingSpecificationLibrary` resolves built-in and CSV-backed packing data from `designdata/Packing.csv`.

Positive component transfer means gas-to-liquid absorption. Negative transfer means liquid-to-gas stripping.

### Model Scope and Solver

The packed section is discretized into axial segments. For each segment, the model estimates an interface temperature, runs a flash at that temperature to obtain the equilibrium ratios, applies gas- and liquid-film transport coefficients from the packing hydraulics model, and transfers the selected components between phases. A fixed-point counter-current iteration updates the liquid profile from top to bottom and the gas profile from bottom to top until the liquid profile change is below the configured tolerance.

The transfer of a component $i$ in a segment is

$$
N_i = G \, (y_i - K_i x_i) \, \frac{1 - e^{-N_{OG}(1-R)}}{1 - R \, e^{-N_{OG}(1-R)}}, \qquad
N_{OG} = \frac{V / G}{\frac{1}{k_G a \, c_G} + \frac{K_i}{k_L a \, c_L}}, \qquad
R = \frac{K_i G}{L}
$$

where $y_i$ and $x_i$ are the mole fractions in the entering gas and liquid, $G$ and $L$ the molar flows, $c_G$ and $c_L$ the molar densities and $V$ the segment volume. This is the Colburn equation for a counter-current column. The transfer in a segment can therefore not pass equilibrium, and the number of segments has little influence on the result: it mainly follows changes in temperature, flow and properties. In the glycol example below, 1, 5 and 40 segments give 62, 59 and 58 ppm water. `setMaxTransferFractionPerSegment(...)` (default 0.99) only guards against an empty component inventory. When set to 1.0, the numerical debit guard retains one millionth of the donor inventory and the same bound is applied to the receiver credit and reported transfer.

The model follows one gas and one liquid phase. A warning is logged if the gas feed contains liquid or the liquid feed contains free gas. Separate such feeds first.

The default film model is `MAXWELL_STEFAN_MATRIX`. It mirrors the structure of the Krishna-Standart film model used in the fluid-mechanics package: binary diffusion coefficients from NeqSim physical properties are assembled into a multicomponent resistance matrix and inverted to obtain component-specific film coefficients. If binary diffusion data are missing or the matrix is ill-conditioned, the model falls back to robust effective diffusivities.

The default heat-transfer model is `CHILTON_COLBURN_ANALOGY`. It converts gas- and liquid-side mass-transfer coefficients into volumetric heat-transfer coefficients using phase density, heat capacity, viscosity, diffusivity, and thermal conductivity. Segment heat transfer is explicit and rate-limited to avoid overshooting the thermal approach; final segment states are re-flashed after material and heat transfer.

The default segment solver is `SEQUENTIAL_EXPLICIT`, which keeps the established robust counter-current profile behaviour. For detailed studies, set `SegmentSolver.SIMULTANEOUS_RESIDUAL` to solve component transfer rates and interface temperature together. The simultaneous residual vector contains one Maxwell-Stefan flux residual per transferred component plus an interfacial heat-balance residual:

$$
r_i = N_i - N_{i,MS}
$$

$$
r_Q = h_g A_v V (T_g - T_i) + \sum_i N_i \bar{H}_{i,g}^{I} - h_l A_v V (T_i - T_l) - \sum_i N_i \bar{H}_{i,l}^{I}
$$

where $N_i$ is the segment molar transfer rate, $N_{i,MS}$ is the Maxwell-Stefan film prediction, $T_i$ is the interface temperature, $A_v V$ is the wetted interfacial area in the segment, and $\bar{H}_{i,g}^{I}$ and $\bar{H}_{i,l}^{I}$ are interface component molar enthalpies. After the material transfer is applied, the gas and liquid outlet states are driven toward their segment enthalpy targets using PH flash calculations. If a trial interface flash or PH flash enters an invalid thermodynamic state, the solver falls back to bulk-phase interface data or a bounded temperature initialization so the column solve remains stable.

### Column-Wide Equation-Oriented Solver

The fixed-point solver rejects a positive-height profile with `IllegalStateException` when the iteration limit is reached without a finite outlet component-flow residual at or below `getConvergenceTolerance()`. Inspect `getLastConvergenceResidual()` (mol/s) and `getLastIterationCount()` after failure. `solved()` is false; previously accepted outlets and segment results are retained but are stale. A zero-height no-transfer column remains a supported bypass. An intermediate fixed-point profile may still seed the equation-oriented solver without being published; its final result must pass the separate column residual tolerance.

The number of iterations grows with the number of segments, because the liquid profile moves one segment per iteration. The five-segment TEG dehydration regression verifies rejection with 3 iterations and convergence with a budget of 40. Increase the iteration budget only while checking the residual; a larger budget does not guarantee convergence.

The default column solver is `ColumnSolver.FIXED_POINT_PROFILE`. The experimental `ColumnSolver.EQUATION_ORIENTED` uses the fixed-point profile as a seed and then solves a column-wide residual system with homotopy continuation and damped Newton steps. The unknown vector contains, for every segment, the component molar fluxes, interface temperature, gas outlet temperature, and liquid outlet temperature. Gas and liquid segment compositions and molar flows are reconstructed from the full-column component balances at every residual evaluation.

The equation-oriented residual vector includes:

- one Maxwell-Stefan flux residual per transferred component and segment;
- one interfacial heat-balance residual per segment;
- gas and liquid energy residuals expressed as outlet temperature errors against enthalpy targets;
- gas and liquid component-balance residual diagnostics for every transferred component and segment.

The Jacobian is assembled in a sparse row/column structure from finite-difference perturbations and solved as a damped least-squares Newton step. Homotopy ramps the transport equations from a mild continuation factor to the full Maxwell-Stefan/heat-transfer residual system. The JSON report exposes `columnSolver`, `columnResidualNorm`, `columnResidualIterations`, gas and liquid component-balance residuals, and the column energy-balance residual.

```java
column.setColumnSolver(RateBasedPackedColumn.ColumnSolver.EQUATION_ORIENTED);
column.setColumnResidualTolerance(1.0e-5);
column.setMaxColumnResidualIterations(8);
column.setColumnHomotopySteps(3);
column.run();

double residual = column.getLastColumnResidualNorm();
double gasBalance = column.getLastGasComponentBalanceResidual();
double liquidBalance = column.getLastLiquidComponentBalanceResidual();
```

Keep the fixed-point solver for routine screening. The equation-oriented solver throws `IllegalStateException` if its final full-transfer residual is non-finite or exceeds the configured tolerance. On failure, `solved()` is false and residual diagnostics remain available, but the outlets are not updated; previous outlets must not be treated as current results. The CO2/water and TEG benchmark cases are not yet numerically qualified for this experimental solver (issues #4093 and #4094). The simultaneous segment solver also has an unresolved enthalpy-conservation regression tracked in #4094.

Use this model when these details matter:

- component transfer can be limited by film rates instead of equilibrium stages;
- absorption and stripping may both occur in different parts of the packed bed;
- packing type, wetted area, pressure drop, and flooding fraction are part of the engineering question;
- segment profiles are needed for diagnostics, scale-up, or model calibration.

For quick screening where only a stage efficiency or approach-to-equilibrium factor is available, `SimpleAbsorber`, `SimpleTEGAbsorber`, or `SimpleAmineAbsorber` remain faster and easier to parameterize.

### Basic Usage

```java
import neqsim.process.equipment.distillation.RateBasedPackedColumn;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

SystemInterface gasFluid = new SystemSrkEos(313.15, 50.0);
gasFluid.addComponent("methane", 0.90);
gasFluid.addComponent("CO2", 0.10);
gasFluid.setMixingRule("classic");

Stream gasIn = new Stream("gas in", gasFluid);
gasIn.setFlowRate(1000.0, "kg/hr");
gasIn.run();

SystemInterface liquidFluid = new SystemSrkEos(303.15, 50.0);
liquidFluid.addComponent("water", 1.0);
liquidFluid.addComponent("CO2", 0.0);
liquidFluid.setMixingRule("classic");

Stream liquidIn = new Stream("lean liquid", liquidFluid);
liquidIn.setFlowRate(2000.0, "kg/hr");
liquidIn.run();

RateBasedPackedColumn column = new RateBasedPackedColumn("CO2 packed absorber", gasIn, liquidIn);
column.setColumnDiameter(1.0);
column.setPackedHeight(6.0);
column.setNumberOfSegments(4);
column.setPackingType("Pall-Ring-50");
column.setTransferComponents("CO2");
column.run();

double co2Transfer = column.getComponentTransferTotals().get("CO2");
Stream treatedGas = (Stream) column.getGasOutStream();
Stream richLiquid = (Stream) column.getLiquidOutStream();
String reportJson = column.toJson();
```

The API used above is covered by `RateBasedPackedColumnTest`.

### TEG Dehydration Guidance

For natural gas dehydration with triethylene glycol, use a CPA-based thermodynamic system for both the wet gas and lean TEG streams so water-glycol interactions are represented consistently. The focused tests use `SystemSrkCPAstatoil`, call `createDatabase(true)`, and set CPA mixing rule `10` before running the streams.

```java
import neqsim.process.equipment.distillation.RateBasedPackedColumn;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

SystemInterface gasFluid = new SystemSrkCPAstatoil(303.15, 70.0);
gasFluid.addComponent("methane", 0.9993);
gasFluid.addComponent("water", 0.0007);
gasFluid.setMixingRule(10);
Stream wetGas = new Stream("wet gas", gasFluid);
wetGas.setFlowRate(50000.0, "kg/hr");
wetGas.run();

// 99 wt% TEG
SystemInterface glycolFluid = new SystemSrkCPAstatoil(303.15, 70.0);
glycolFluid.addComponent("water", 0.01 / 18.015);
glycolFluid.addComponent("TEG", 0.99 / 150.17);
glycolFluid.setMixingRule(10);
Stream leanTeg = new Stream("lean TEG", glycolFluid);
leanTeg.setFlowRate(3000.0, "kg/hr");
leanTeg.run();

RateBasedPackedColumn contactor = new RateBasedPackedColumn("TEG contactor", wetGas, leanTeg);
contactor.setColumnDiameter(1.2);
contactor.setPackedHeight(8.0);
contactor.setNumberOfSegments(5);
contactor.setMaxIterations(50);
contactor.setConvergenceTolerance(1.0e-6);
contactor.setTransferComponents("water");
contactor.run();

double waterPpm = 1.0e6 * contactor.getGasOutStream().getFluid().getPhase("gas").getComponent("water").getx();
```

The gas leaves with 59 ppm (mole) water. One equilibrium stage with the same feeds gives 78 ppm. The calculated diffusivities are 4.2e-7 m²/s in the gas and 6e-11 m²/s in the glycol. This example runs in `RateBasedPackedColumnDrivingForceTest`. The result is compared with flashes and a hand calculation, not with measured contactor data.

Recommended setup checks:

| Check | Guidance |
|-------|----------|
| Transfer components | Use `setTransferComponents("water")` for dehydration so methane, glycol, and heavier hydrocarbons do not move unless intentionally modelled. |
| Packing | Structured packing such as `Mellapak-250Y` is a good default for compact TEG contactors; random packing can be used for retrofit studies. |
| Packed height | Compare the outlet water with one equilibrium stage of the same feeds. More packing brings it closer to equilibrium with the lean glycol. Five to ten segments are normally enough. |
| Solvent circulation | Check the circulation ratio against typical TEG absorber practice, not only the outlet water content. |
| Mass-transfer correction | Treat `setMassTransferCorrectionFactor(...)` as a calibration or design-margin parameter until plant/vendor data are available. The default 1.0 needs no tuning to reach normal water removal. |
| Heat transfer | Leave `CHILTON_COLBURN_ANALOGY` enabled when gas and lean TEG temperatures differ; disable only for isothermal sensitivity studies. |

### TEG Circulation Ratio

The TEG dehydration regression test now checks that the model gives a typical water-removal efficiency for a synthetic packed contactor. The design metric is usually reported as liquid TEG circulation per water removed:

$$
R_{TEG} = \frac{\dot{m}_{TEG} / \rho_{TEG}}{\dot{m}_{H2O,removed}}
$$

where $R_{TEG}$ is in L TEG/kg H2O, $\dot{m}_{TEG}$ is the lean TEG circulation in kg/hr, $\rho_{TEG}$ is the lean TEG density in kg/L, and $\dot{m}_{H2O,removed}$ is the water removed from the gas in kg/hr.

Typical absorber practice is about 15-40 L TEG/kg H2O removed, as also noted in the [TEG dehydration tutorial](../../tutorials/teg_dehydration_tutorial.md). With a lean TEG density near 1.125 kg/L, that corresponds to approximately 0.02-0.07 kg water removed per kg TEG circulated. Values outside this band should prompt a review of wet-gas water loading, lean TEG rate, packing height, mass-transfer factor, and thermodynamic setup.

### Validation Coverage

`RateBasedPackedColumnTest` exercises the behaviours that are most important for a reusable non-equilibrium model:

| Test area | What is checked |
|-----------|-----------------|
| Absorption | CO2 decreases in gas and total CO2 transfer is positive. |
| Stripping | CO2 increases in gas and total CO2 transfer is negative. |
| TEG dehydration | Water moves from wet natural gas to lean TEG using CPA thermodynamics. |
| TEG circulation | Water removed per TEG circulation is within the typical 15-40 L/kg range, without a correction factor. |
| Driving force | `RateBasedPackedColumnDrivingForceTest`: drier gas than one equilibrium stage, K equal to a flash, agreement with the Colburn equation, and little influence of the number of segments. |
| Interface equilibrium | Segment results expose gas/liquid interface compositions and K-ratios. |
| Heat transfer | Segment results expose heat-transfer coefficients and heat-transfer rate. |
| Simultaneous residuals | Optional residual mode exposes flux residuals, heat-balance residuals, and enthalpy-balance diagnostics. |
| Column equation-oriented solve | Optional column-wide solver exposes residual norm, component-balance diagnostics, and structured-packing TEG benchmark bands. |
| Structured-packing distillation | Mellapak-style HETP, pressure drop, and flood fraction remain inside broad published design bands. |
| Packed height | Taller packing gives stronger absorption for the same inlet streams. |
| Zero height | A packed height of zero gives no molar transfer. |
| Material balance | Selected transferred components are conserved across gas and liquid outlets. |
| Reporting | Outlet stream introspection and JSON reports include segment transfer data. |

### Packing Data

The packing library supports aliases such as `pall ring 50`, `Pall-Ring-50`, `Mellapak250Y`, and `IMTP 70`.
Built-in engineering estimates are authoritative for these existing names; `designdata/Packing.csv`
adds entries without replacing them. Material-qualified aliases keep geometries distinct:
`Pall-Ring-50-metal` selects the same built-in metal estimate as `Pall-Ring-50` (area 120 m²/m³,
void fraction 0.96, packing factor 66 m⁻¹), while `Pall-Ring-50-plastic` selects the CSV plastic
row (111.1 m²/m³, 0.919, 180 m⁻¹). These are screening estimates; verify data against the selected
vendor packing for detailed design.

The four legacy CSV rows named `Mellapak250X`, `PallRingPacking`, `RachigRingPacking`, and
`BerlSaddlePacking` are marked `placeholder` and excluded from selectable specifications. They
are not qualified engineering data. Models that previously selected these registry names must
choose a supported packing from `PackingSpecificationLibrary.getPackingNames()` or provide a
validated `PackingSpecification`; no replacement for Mellapak250X is assumed.

Explicit packing selection in `RateBasedPackedColumn` and `PackingHydraulicsCalculator` throws
`IllegalArgumentException` for an unknown or placeholder name and retains the previous selection.
The library's `getOrDefault` remains an explicit opt-in fallback for compatibility; the equipment
setters do not use it for user requests.

The legacy fluid-mechanics geometry classes retain their class-name aliases but read actual
random-packing rows by family, material and nominal size. Their no-argument constructors now
select metal 50 mm Pall rings and ceramic 25 mm Raschig rings/Berl saddles, replacing the old
250 mm placeholder geometry. `PallRingPacking("metal", 50)` reads the CSV geometry (size 0.05 m,
area 112.6 m²/m³, void fraction 0.951); this geometry table is separate from the hydraulic
registry's built-in reference estimates. Unsupported combinations fail during construction,
and packing size setters require a finite positive value in metres.

| Random packing examples | Structured packing examples |
|-------------------------|-----------------------------|
| Pall-Ring-25, Pall-Ring-38, Pall-Ring-50 | Mellapak-125Y, Mellapak-250Y, Mellapak-350Y, Mellapak-500Y |
| Raschig-Ring-25, Raschig-Ring-50 | Flexipac-1Y, Flexipac-2Y, Flexipac-3Y |
| IMTP-25, IMTP-40, IMTP-50, IMTP-70 | Sulzer-BX, Sulzer-CY |
| Berl-Saddle-25, Berl-Saddle-38, Berl-Saddle-50 | |
| Intalox-Saddle-25 | |

### Segment Profiles

Per-segment results include temperature, pressure, diffusivities, wetted area, `kGa`, `kLa`, pressure drop, flooding fraction, component transfer, interface compositions, heat-transfer rate, and residual diagnostics when the simultaneous solver is used.

```java
for (RateBasedPackedColumn.SegmentResult segment : column.getSegmentResults()) {
    System.out.printf("Segment %d: kGa=%.4f  kLa=%.4f  CO2 transfer=%.6g mol/s%n",
        segment.getSegmentNumber(),
        segment.getKGa(),
        segment.getKLa(),
        segment.getComponentMoleTransfer().get("CO2"));
}
```

### Key Methods

| Method | Description |
|--------|-------------|
| `setGasInStream(StreamInterface)` / `addGasInStream(StreamInterface)` | Gas feed entering the bottom |
| `setLiquidInStream(StreamInterface)` / `addLiquidInStream(StreamInterface)` | Liquid feed entering the top |
| `setColumnDiameter(double)` | Column internal diameter in metres |
| `setPackedHeight(double)` | Packed bed height in metres |
| `setNumberOfSegments(int)` | Axial discretization |
| `setPackingType(String)` | Packing name or alias from the packing library |
| `setTransferComponents(String...)` | Optional component whitelist; empty means all components |
| `setMassTransferCorrelation(MassTransferCorrelation)` | `ONDA_1968` or `BILLET_SCHULTES_1999` |
| `setFilmModel(FilmModel)` | `MAXWELL_STEFAN_MATRIX` or `OVERALL_TWO_RESISTANCE` |
| `setColumnSolver(ColumnSolver)` | `FIXED_POINT_PROFILE` for the robust default or `EQUATION_ORIENTED` for the column-wide residual solve |
| `setColumnResidualTolerance(double)` | Normalized residual tolerance for the column-wide residual norm |
| `setMaxColumnResidualIterations(int)` | Maximum damped Newton iterations per homotopy step |
| `setColumnHomotopySteps(int)` | Number of continuation steps for the equation-oriented solve |
| `setSegmentSolver(SegmentSolver)` | `SEQUENTIAL_EXPLICIT` for robust default profile stepping or `SIMULTANEOUS_RESIDUAL` for coupled segment residuals |
| `setSegmentResidualTolerance(double)` | Convergence tolerance for the simultaneous residual norm |
| `setMaxSegmentResidualIterations(int)` | Maximum Newton iterations for each simultaneous segment solve |
| `setMassTransferCorrectionFactor(double)` | Multiplier for effective segment transfer, useful for calibration and sensitivity studies |
| `setHeatTransferModel(HeatTransferModel)` | `CHILTON_COLBURN_ANALOGY` or `NONE` |
| `setHeatTransferCorrectionFactor(double)` | Multiplier for interphase heat-transfer coefficients |
| `setMaxIterations(int)` | Maximum counter-current profile iterations |
| `setConvergenceTolerance(double)` | Liquid-profile convergence tolerance |
| `getGasOutStream()` / `getLiquidOutStream()` | Treated gas and rich liquid outlet streams |
| `getSegmentResults()` | Segment profile from bottom to top |
| `getComponentTransferTotals()` | Total component transfer, positive for absorption |
| `getTotalAbsoluteMolarTransfer()` | Sum of absolute transferred molar rates across all selected components |
| `toJson()` | Complete rate-based column report |

## Legacy Rate-Based Absorber

`RateBasedAbsorber` extends `SimpleAbsorber` with first-pass gas-to-liquid mass transfer calculations
using published correlations and optional reactive enhancement factors. For new packed absorber and stripper studies, prefer `RateBasedPackedColumn` because it uses the shared packing library, physical-property diffusivities, segment profiles, and bidirectional transfer.

### When to Use Rate-Based vs Equilibrium

| Factor | Equilibrium (`SimpleAbsorber`) | Packed non-equilibrium (`RateBasedPackedColumn`) | Legacy rate-based (`RateBasedAbsorber`) |
|--------|--------------------------------|--------------------------------------------------|-----------------------------------------|
| Speed | Fast | Moderate | Moderate |
| Input data | Stage efficiency or approach factor | Packing type, diameter, packed height, transfer components | Packing type, column diameter, packed height |
| Physical basis | Assumed HETP/efficiency | Counter-current film transfer with local flash driving forces | Film theory with correlations |
| Transfer direction | Usually gas-to-liquid by service assumption | Bidirectional by component and segment | Primarily gas-to-liquid |
| Diagnostics | Overall outlet streams | Segment profile, hydraulics, transfer totals, JSON report | Stage profile and enhancement factors |
| Use case | Screening, quick estimates | TEG, amine, water wash, and physical absorber/stripper studies where packing and profiles matter | Legacy studies using enhancement-factor APIs |

### Mass Transfer Models

Two correlations are available:

**Onda et al. (1968)** — Classic correlation for random packings. It is only a rough estimate for structured packing:

$$\frac{k_G}{a_p D_G} = C \left(\frac{G}{a_p \mu_G}\right)^{0.7} Sc_G^{1/3} (a_p D_p)^{-2.0}$$

with $k_G$ in m/s, $C = 5.23$ for packings above 15 mm and $C = 2.0$ for smaller ones.

$$k_L \left(\frac{\rho_L}{\mu_L g}\right)^{1/3} = 0.0051 \left(\frac{Re_L}{a_w}\right)^{2/3} Sc_L^{-1/2} (a_p D_p)^{0.4}$$

**Billet & Schultes (1999)** — Modern correlation with packing-specific constants ($C_l$, $C_v$):

$$k_L = C_l \left(\frac{D_L}{d_h}\right) \sqrt{\frac{u_{Ls}}{a_p \varepsilon_h}}$$

$$k_G = C_v \frac{1}{\varepsilon - h_L} \sqrt{\frac{a_p D_G}{u_{Gs}}}$$

### Enhancement Factor Models

For reactive absorption (e.g., CO2 into amine):

| Model | Use Case |
|-------|----------|
| `NONE` | Physical absorption only |
| `HATTA_PSEUDO_FIRST_ORDER` | Fast pseudo-first-order reaction (e.g., CO2 + MEA) |
| `VAN_KREVELEN_HOFTIJZER` | Second-order reaction with finite amine concentration |

The Hatta number characterises the ratio of reaction rate to diffusion rate:

$$Ha = \frac{\sqrt{k_1 D_L}}{k_L^0}$$

where $k_1$ is the pseudo-first-order rate constant and $D_L$ is liquid diffusivity.

### Basic Usage

```java
import neqsim.process.equipment.absorber.RateBasedAbsorber;
import neqsim.process.equipment.absorber.RateBasedAbsorber.MassTransferModel;
import neqsim.process.equipment.absorber.RateBasedAbsorber.EnhancementModel;

// Create streams (gas and solvent)
RateBasedAbsorber absorber = new RateBasedAbsorber("CO2 Absorber");
absorber.addGasInStream(sourGasStream);
absorber.addSolventInStream(amineSolventStream);

// Column geometry
absorber.setColumnDiameter(2.0);       // 2 m diameter
absorber.setPackedHeight(10.0);        // 10 m packed height
absorber.setNumberOfTheoreticalStages(10);

// Packing properties (e.g., Mellapak 250Y)
absorber.setPackingSpecificArea(250.0);  // m2/m3
absorber.setPackingVoidFraction(0.95);
absorber.setPackingNominalSize(0.025);   // 25 mm
absorber.setPackingCriticalSurfaceTension(0.075);  // N/m

// Mass transfer model
absorber.setMassTransferModel(MassTransferModel.ONDA_1968);

// Enhancement factor for reactive absorption
absorber.setEnhancementModel(EnhancementModel.HATTA_PSEUDO_FIRST_ORDER);
absorber.setReactionRateConstant(5000.0);  // 1/s for CO2 + amine

absorber.run();

// Results
double kGa = absorber.getOverallKGa();
double kLa = absorber.getOverallKLa();
double wettedArea = absorber.getWettedArea();
double htu = absorber.getHeightOfTransferUnit();
double ntu = absorber.getNumberOfTransferUnits();
```

### Stage Results

Per-stage detail is available for profiling the column:

```java
java.util.List<RateBasedAbsorber.StageResult> stages = absorber.getStageResults();
for (RateBasedAbsorber.StageResult stage : stages) {
    System.out.printf("Stage %d: T=%.1f K, kGa=%.4f, kLa=%.4f, E=%.2f%n",
        stage.getStageNumber(),
        stage.getTemperature(),
        stage.getKGa(),
        stage.getKLa(),
        stage.getEnhancementFactor());
}
```

### Billet-Schultes Model

When using Billet-Schultes, supply packing-specific constants from the literature:

```java
absorber.setMassTransferModel(MassTransferModel.BILLET_SCHULTES_1999);
absorber.setBilletSchultesConstants(1.2, 0.4);  // Cl, Cv for Mellapak 250Y
```

### Key Methods Reference

| Method | Description |
|--------|-------------|
| `setMassTransferModel(MassTransferModel)` | `ONDA_1968` or `BILLET_SCHULTES_1999` |
| `setEnhancementModel(EnhancementModel)` | `NONE`, `HATTA_PSEUDO_FIRST_ORDER`, `VAN_KREVELEN_HOFTIJZER` |
| `setColumnDiameter(double)` | Column ID in metres |
| `setPackedHeight(double)` | Height of packing in metres |
| `setPackingSpecificArea(double)` | Packing area per unit volume (m2/m3) |
| `setPackingVoidFraction(double)` | Void fraction (0-1) |
| `setPackingNominalSize(double)` | Nominal packing size (m) |
| `setPackingCriticalSurfaceTension(double)` | Surface tension of packing (N/m) |
| `setReactionRateConstant(double)` | Pseudo-1st-order rate constant (1/s) |
| `setStoichiometricRatio(double)` | Moles of amine per mole of CO2 |
| `setBilletSchultesConstants(double, double)` | Packing constants Cl, Cv |
| `getOverallKGa()` / `getOverallKLa()` | Overall volumetric coefficients (1/s) |
| `getWettedArea()` | Effective wetted area (m2/m3) |
| `getHeightOfTransferUnit()` | HTU based on gas-side (m) |
| `getNumberOfTransferUnits()` | NTU for the given packed height |
| `getStageResults()` | List of per-stage mass transfer results |

---

## Related Documentation

- [Equipment Index](index.md) - All equipment
- [Water Treatment](water_treatment) - Hydrocyclones and gas flotation units
- [Distillation](distillation) - Distillation columns
- [Separators](separators) - Phase separation
- [H2S Scavenger Guide](../H2S_scavenger_guide) - Chemical scavenging of H2S
- [Multiphase Flow Correlations](multiphase_flow_correlations) - Pipeline flow models
