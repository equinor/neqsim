---
name: neqsim-acid-gas-treating
description: "Guides NeqSim agents through acid-gas and contaminant removal with SimpleAmineAbsorber, SimpleAmineRegenerator, SystemKentEisenberg, SystemDesmukhMather, RateBasedAbsorber, MembraneSeparator, and PressureSwingAdsorptionBed. USE WHEN: screening CO2/H2S sweetening, setting up amine absorption and regeneration, comparing reactive amine thermodynamics, estimating H2S scavenger demand, or comparing membrane, adsorption, and staged-column alternatives."
last_verified: "2027-01-01"
---

# Acid-Gas Treating with NeqSim

## When to use this

- Build a screening acid-gas absorber/regenerator using the `SimpleAmine*` equipment.
- Evaluate CO2/H2S phase equilibrium with Kent-Eisenberg or Desmukh-Mather systems.
- Compare packed-column transfer calculations, equilibrium-stage columns, and shortcut absorbers.
- Screen an H2S scavenger injection rate or a membrane/PSA component-removal alternative.
- Inspect an adsorption bed, PSA cascade, or cyclic adsorption controller.
- Verify component balances, acid-gas loading, H2 purity/recovery, and absorber/regenerator outputs.

For CO2 in dry natural gas with aqueous MEA or MDEA, use
[`AmineSystem.getPitzerEquilibrium()`](../../../docs/thermo/amine_co2_solubility.md#pitzer-equilibrium-for-mea-and-mdea)
for speciation and CO2 fugacity. For one isothermal contact enable
`SimpleAmineAbsorber.setUsePitzerEquilibrium(true)`. Feed the same pressure on both inlets
and hold the apparent solvent aqueous. For hot regeneration set full water reflux with
`setOverheadWaterMolRatio(0.0)` and set the boundary using
`SimpleAmineRegenerator.setPitzerEquilibrium(pressureBar, co2FugacityBar)`.
Only CO2 transfers. Keep the gas EOS for fugacity and state that duty is estimated.
The 31 December 2026 tests include 14 low-pressure comparisons and two examples at
60 bara. At 70.3 bara in methane, 50 wt% MDEA predicted 0.782 mol/mol versus 0.886
measured. Avoid relying on this model for rich solvent design without site data.

By default the simple units apply specified removal efficiencies and simplified duty balances. `RateBasedAbsorber` has Onda and Billet-Schultes transfer correlations, but requires
credible packing, fluid, and calibration inputs. `MembraneSeparator` and `PressureSwingAdsorptionBed`
are simplified separation models. Use `AbsorptionColumn`/`StrippingColumn` or reactive thermo systems
when their different physical basis fits the question, and state remaining validation gaps.

Through MCP, use `runChemistry` with `analysis: "amineCO2Solubility"` for the CO2 pressure or the loading of a solvent.
For CO2 removal, loadings and MJ/kg CO2, use `runProcess` with the two `SimpleAmine*` units and
`includeOperatingReport: true`, and read `operatingReport.equipment`. Examples:
[amine solubility guide](../../../docs/thermo/amine_co2_solubility.md#co2-removal-and-reboiler-duty-in-mcp).
`RateBasedAbsorber` does not work in process JSON (the solvent inlet is not connected), and it uses the fugacities of the
fluid and not the amine equilibrium.

## Class map

| Class | Package | What it does | Verified key setters/getters |
|---|---|---|---|
| `SimpleAmineAbsorber` | `neqsim.process.equipment.absorber` | Fixed removal or a Pitzer CO2 contact | `setLeanAmineInStream(StreamInterface)`, `setCO2RemovalEfficiency(double)`, `getSweetGasOutStream()`, `getRichAmineLoading()`, `getHeatOfAbsorptionKW()`, `getLoadingWarnings()` |
| `SimpleAmineRegenerator` | same | Fixed target or CO2 fugacity boundary and estimated duty | `setRichAmineInStream(StreamInterface)`, `setLeanLoadingTarget(double)`, `setOverheadWaterMolRatio(double)`, `getLeanLoading()`, `getReboilerDutyKW()`, `getSpecificReboilerDutyMJperKgAcidGas()` |
| `AbsorptionColumn` | same | Tray/stage absorber based on `DistillationColumn` | `AbsorptionColumn(String,int)`, `addGasInStream(StreamInterface)`, `addSolventInStream(StreamInterface)`, `getGasLoadFactor()` |
| `StrippingColumn` | same | Staged stripping column | `StrippingColumn(String,int)`, `addStrippingGasStream(StreamInterface)`, `addRichLiquidStream(StreamInterface)`, `getOverheadGasStream()` |
| `RateBasedAbsorber` | same | Packed-column rate-transfer model | `setColumnDiameter(double)`, `setPackedHeight(double)`, `setMassTransferModel(MassTransferModel)`, `getHeightOfTransferUnit()` |
| `H2SScavenger` | same | Empirical scavenger performance/injection screen | `setScavengerType(ScavengerType)`, `setScavengerInjectionRate(double,String)`, `calculateRequiredInjectionRate()` (throws `IllegalStateException` when no dose reaches the target), `getLowestReachableH2SConcentration()` |
| `SimpleTEGAbsorber` | same | Gas dehydration contactor | `addGasInStream(StreamInterface)`, `addSolventInStream(StreamInterface)`, `getGasOutStream()`, `getSolventOutStream()` |
| `WaterStripperColumn` | same | Water-stripping contactor/column | `addGasInStream(StreamInterface)`, `addSolventInStream(StreamInterface)`, `getGasOutStream()`, `getWaterDewPointTemperature()` |
| `SimpleAbsorber` | same | Shortcut absorber base with convergence diagnostics | `setNumberOfTheoreticalStages(double)`, `getLastRunExitReason()`, `getOutletStream(int)` |
| `SystemKentEisenberg` | `neqsim.thermo.system` | SRK gas/oil plus Kent-Eisenberg aqueous amine/electrolyte phase | `SystemKentEisenberg(double,double)`, `setMixingRule(4)`, `chemicalReactionInit()` |
| `SystemDesmukhMather` | same | SRK gas/oil plus Desmukh-Mather aqueous amine/electrolyte phase | `SystemDesmukhMather(double,double)`, `chemicalReactionInit()`, `createDatabase(true)` |
| `MembraneSeparator` | `neqsim.process.equipment.membrane` | Per-component permeate split or simplified permeability calculation | `setPermeateFraction(String,double)`, `setPermeability(String,double,String)`, `setPermeatePressure(double,String)`, `getStageCut()`, `getPermeateRecovery(String)`, permeate/retentate getters |
| `PressureSwingAdsorptionBed` | `neqsim.process.equipment.adsorber` | Equilibrium-NTU adsorption with H2 recovery target | `setSorbent(SorbentType)`, `setRecoveryTarget(double)`, `getH2Purity()`, `getH2Recovery()` |
| `PSACascade` | same | PSA cascade with configurable equalisation/recovery uplift | `setConfiguration(CascadeConfiguration)`, `setCycleTime(double)`, `getH2Purity()`, `getTailGasStream()` |
| `AdsorptionBed` | same | Isotherm/LDF adsorption bed with spatial and transient state | geometry/material setters, `getAverageLoading(int)`, `getBedUtilization(int)`, `validateSetup()` |
| `SimpleAdsorber` | same | Shortcut stage-efficiency absorber/adsorber base | `setAproachToEquilibrium(double)`, `setNumberOfStages(int)`, `getOutletStream(int)` |
| `AdsorptionCycleController` | same | Schedules adsorption-bed cycle phases | `AdsorptionCycleController(AdsorptionBed)`, `addStep(PhaseStep)`, `setAutoLoop(boolean)`, `getCurrentPhase()` |

The test suite did not demonstrate an amine setup using `SystemElectrolyteCPAstatoil`; do not
describe that system as the validated amine route based on these sources. The verified amine thermo
paths are `SystemKentEisenberg` and `SystemDesmukhMather`.

## Build pattern

This minimal case follows the amine absorber/regenerator test pattern. It runs the equipment
sequentially; it does not close a lean-solvent circulation loop.

```java
import neqsim.process.equipment.absorber.SimpleAmineAbsorber;
import neqsim.process.equipment.absorber.SimpleAmineRegenerator;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

SystemInterface gasFluid = new SystemSrkEos(313.15, 2.0);
gasFluid.addComponent("methane", 0.90);
gasFluid.addComponent("CO2", 0.08);
gasFluid.addComponent("H2S", 0.02);
gasFluid.setMixingRule("classic");
Stream sourGas = new Stream("sour gas", gasFluid);
sourGas.setFlowRate(10000.0, "kg/hr");
sourGas.run();

SystemInterface amineFluid = new SystemSrkEos(318.15, 2.0);
amineFluid.addComponent("CO2", 0.009);
amineFluid.addComponent("H2S", 0.001);
amineFluid.addComponent("water", 0.80);
amineFluid.addComponent("MDEA", 0.19);
amineFluid.setMixingRule("classic");
Stream leanAmine = new Stream("lean amine", amineFluid);
leanAmine.setFlowRate(60000.0, "kg/hr");
leanAmine.run();

SimpleAmineAbsorber absorber = new SimpleAmineAbsorber("amine absorber", sourGas);
absorber.setLeanAmineInStream(leanAmine);
absorber.setAmineType("MDEA");
absorber.setCO2RemovalEfficiency(0.90);
absorber.setH2SRemovalEfficiency(0.99);
absorber.run();

SimpleAmineRegenerator regenerator = new SimpleAmineRegenerator("amine regenerator",
    absorber.getRichAmineOutStream());
regenerator.setAmineType("MDEA");
regenerator.setReboilerTemperatureC(120.0);
regenerator.setLeanLoadingTarget(0.01);
regenerator.setRegenerationEfficiency(0.95);
regenerator.run();
double reboilerDutyKW = regenerator.getReboilerDutyKW();
```

Equivalent Python class lookup pattern:

```python
from neqsim import jneqsim

SystemSrkEos = jneqsim.thermo.system.SystemSrkEos
Stream = jneqsim.process.equipment.stream.Stream
SimpleAmineAbsorber = jneqsim.process.equipment.absorber.SimpleAmineAbsorber
SimpleAmineRegenerator = jneqsim.process.equipment.absorber.SimpleAmineRegenerator

gas = SystemSrkEos(313.15, 2.0)
for component, amount in (("methane", 0.90), ("CO2", 0.08), ("H2S", 0.02)):
    gas.addComponent(component, amount)
gas.setMixingRule("classic")
sour_gas = Stream("sour gas", gas)
sour_gas.setFlowRate(10000.0, "kg/hr")
sour_gas.run()

solvent = SystemSrkEos(318.15, 2.0)
for component, amount in (("CO2", 0.009), ("H2S", 0.001), ("water", 0.80), ("MDEA", 0.19)):
    solvent.addComponent(component, amount)
solvent.setMixingRule("classic")
lean = Stream("lean amine", solvent)
lean.setFlowRate(60000.0, "kg/hr")
lean.run()

absorber = SimpleAmineAbsorber("amine absorber", sour_gas)
absorber.setLeanAmineInStream(lean)
absorber.setAmineType("MDEA")
absorber.setCO2RemovalEfficiency(0.90)
absorber.setH2SRemovalEfficiency(0.99)
absorber.run()
regenerator = SimpleAmineRegenerator("amine regenerator", absorber.getRichAmineOutStream())
regenerator.setAmineType("MDEA")
regenerator.setReboilerTemperatureC(120.0)
regenerator.setLeanLoadingTarget(0.01)
regenerator.setRegenerationEfficiency(0.95)
regenerator.run()
reboiler_duty_kw = regenerator.getReboilerDutyKW()
```

For a reactive thermodynamic flash, use the tested system-specific setup rather than the shortcut
absorber. Kent-Eisenberg test setup uses numeric mixing rule `4`; the reactive Desmukh-Mather test
calls `chemicalReactionInit()`, `createDatabase(true)`, then `setMixingRule("classic")` before TP flash.
`SystemElectrolyteCPAstatoil` examples in this test area concern electrolyte/CPA cases, not an
amine-sweetening validation case.

Membrane and PSA starting points:

```java
MembraneSeparator membrane = new MembraneSeparator("CO2 membrane", sourGas);
membrane.setPermeateFraction("CO2", 0.5);
membrane.setDefaultPermeateFraction(0.1);
membrane.run();

PressureSwingAdsorptionBed psa = new PressureSwingAdsorptionBed("H2 PSA", shiftedSyngas);
psa.setRecoveryTarget(0.85);
psa.run();
```

## Result extraction

| Result | Exact getter | Units / interpretation |
|---|---|---|
| Sweet gas / rich solvent | `getSweetGasOutStream()` / `getRichAmineOutStream()` | Stream objects; inspect per-component rates and compositions |
| Absorber rich loading | `getRichAmineLoading()` | mol acid gas/mol amine; loading calculation is simplified |
| Required solvent flow | `getRequiredCirculationRate()` | m3/h |
| Required packed height | `getRequiredPackingHeight()` | m |
| Design checks | `validateDesign()` | Map of check keys to `DesignCheck`; not an external code certification |
| Regenerator loading | `getRichLoading()` / `getLeanLoading()` | mol CO2/mol amine |
| Regenerator duty | `getReboilerDutyKW()` | kW; components also available by desorption/sensible/steam contribution |
| Specific duty | `getSpecificReboilerDutyMJperKgCO2()` | MJ/kg CO2 stripped |
| Rate-based transfer | `getOverallKGa()`, `getOverallKLa()` | 1/s; `getHeightOfTransferUnit()` is m and NTU is dimensionless |
| Scavenger | `getH2SRemovalEfficiency()`, `getH2SRemoved("kg/hr")` | Fraction and kg/h; injection getter accepts supported unit strings |
| Membrane | `getPermeateStream()`, `getRetentateStream()` | Streams; compare component molar rates and total feed/outlet flow |
| PSA | `getH2Purity()`, `getH2Recovery()` | Mole fraction and dimensionless fraction; tail-gas vector in mol/s |
| Adsorption bed | `getAverageLoading(int)`, `getBedUtilization(int)`, `getMassTransferZoneLength(int)` | Component-indexed bed outputs; check class docs for each output basis |

## Gotchas

- The default absorber uses efficiency-based removal. Enable Pitzer explicitly to calculate transfer.
  In Pitzer mode the solvent feed supplies the concentration and loading and can start free of CO2.
- In fixed-removal mode the simple absorber adds captured CO2/H2S to the lean-solvent clone only if that component already
  exists in the solvent system. Include the acid-gas components (trace if needed) in the lean solvent
  or the absorber-side material balance will not include those captured moles. The absorber now logs
  a warning when removed CO2/H2S has no matching component in the lean solvent.
- In fixed-removal mode read `SimpleAmineAbsorber.getLoadingWarnings()` after each run (MCP: gate code
  `AMINE_LOADING`). The removal is an input, so a solvent rate that is far too low still gives the requested sweet
  gas. The warnings compare the CO2 pressure over the rich and lean amine (Kent-Eisenberg, within about a factor of
  two) with the gas. H2S is only checked against 1 mol acid gas per mol amine.
- `SystemElectrolyteCPAstatoil` has no reactions for MEA and piperazine and no carbamate for DEA. Its CO2 pressure over
  MEA is 1,000 to 100,000 times too high. `chemicalReactionInit()` logs a warning, and
  `getChemicalReactionOperations().getMissingAmineReactions()` lists what is missing. For MEA use
  `AmineSystem.getCO2PartialPressure()` or `AmineKentEisenberg`; `getCO2PartialPressureRigorous()` returns NaN.
- The default models in both units accept `MEA`, `DEA`, `MDEA` and `AMDEA`. Other names throw `IllegalArgumentException`.
- A fluid model without the amine reactions sees the bound CO2 as free gas and flashes it out of the hot lean
  amine. Hold such a solvent as liquid with `fluid.setForceSinglePhase("AQUEOUS")` after `setMixingRule` (JSON fluid:
  `"forceSinglePhase": "aqueous"`). It then stays liquid through the loop, except in a mixer or separator with an inlet
  that is not held, on a column tray and in the acid gas of the regenerator. Do not hold it into a flash drum, which
  would give no gas. A held liquid has no bubble point, so NPSHa is NaN; `setForcePhaseTypes(false)` releases it.
- In fixed-target mode `SimpleAmineRegenerator` counts CO2 and H2S together in loadings and duty. `setLeanLoadingTarget`
  limits CO2 stripping only; H2S is stripped with the regeneration efficiency. The heating term is
  present whenever solvent flows. `getSpecificReboilerDutyMJperKgCO2()` is NaN when no CO2 is stripped;
  use the value per kg acid gas for H2S service.
- The amine models have no degradation. Above 125 degC the regenerator still gives normal loadings and duty, with a
  warning in the log, in `getDesignSummary()` and in `getDegradationFinding()`. `ProcessValidator` and the MCP quality
  gate report `SOLVENT_DEGRADATION`, also for TEG above 204.4 degC. A reboiler colder than the rich amine throws
  `IllegalStateException`.
- The absorber puts all heat of absorption in the rich amine, so the rich amine is warmer than the
  lean amine. Put a lean/rich exchanger before the regenerator, otherwise the heating term is much
  higher than in a real plant.
- Water that leaves with the acid gas (0.10 mol per mol acid gas by default) comes from the lean
  amine. A closed loop therefore needs make-up water. Without it the loop slowly loses water and the
  recycle does not converge. Use `setOverheadWaterMolRatio(0.0)` when the condenser returns all water.
- For a real lean/rich recycle, use a pressure let-down, cooler, pump, and `Recycle`/converged
  flowsheet. Check recycle convergence and make a component-wise balance; a sequential example is
  not a closed-loop process model.
- Flash exceptions in the simple amine equipment are logged and caught. A populated output stream
  can therefore exist after a failed flash; check phase/composition results and finite properties.
- `RateBasedAbsorberTest` allows KGa, KLa, wetted area, and HTU to be zero. Treat zero, NaN, or
  non-finite transfer metrics as an unusable calculation, not a successful separation.
- `MembraneSeparator` defaults component permeate fractions to zero. Its permeability option is a cross-flow
  calculation with `setMembraneArea`, `setPermeatePressure(value, unit)` and `setPermeability` in mol/(m2 s Pa) or GPU.
  With fractions, set the permeate pressure too: without it the permeate leaves at feed pressure and recompression
  power is zero. In NeqSim 3.32.0 and older the permeabilities were 100,000 times too small for the documented unit and
  there was no permeate pressure.
- `PressureSwingAdsorptionBed` recovery target is enforced by venting excess product hydrogen to
  tail gas; it is not the result of simulating industrial cycle sequencing. Use `PSACascade` or
  `AdsorptionCycleController` for the corresponding simplified cycle abstractions.
- Use K and bara in thermo constructors. `SimpleAmineRegenerator.setReboilerTemperatureC(double)`
  takes Celsius; column geometry uses m; scavenger contact time uses seconds; PSA tail flows are
  mol/s. Use explicit stream flow units.
- Set the mixing rule before a flash. The tested `SystemSrkEos` workflows use `"classic"`; the
  Kent-Eisenberg test uses numeric `4`. The tested reactive Desmukh-Mather workflow order is
  `chemicalReactionInit()`, `createDatabase(true)`, then `setMixingRule("classic")`, TP flash, and
  `initProperties()` before transport-property reads. Numeric CPA rule `10` belongs to CPA model
  workflows; no amine validation test here uses `SystemElectrolyteCPAstatoil`.
- For transient `AdsorptionBed` studies, use `setAdsorbentParticleDensity` with particle envelope
  density. Divide a packed-bed density by one minus the interparticle void fraction first.
  Choose `EXTENDED_LANGMUIR` for competition. Integrate the step-average outlet rates and
  include void gas and solids when [checking component closure](../../../docs/process/equipment/adsorption_bed.md#37-outlet-composition).
- `AdsorptionBed.validateSetup()` reports required geometry/material errors with remediation, e.g.
  “Bed diameter must be positive” / “Set bed diameter: setBedDiameter(value)” and
  “Adsorbent material not specified” / “Set adsorbent material: setAdsorbentMaterial(name)”.
  Call it and fix errors before running the bed.
- `SimpleAbsorber` exposes the legacy spelling `setAproachToEquilibrium(double)`; the amine-specific
  class instead exposes `setApproachToEquilibrium(double)`.

## Validation / benchmarks

- For dense CO₂ dehydration with `SimpleTEGAbsorber`, distinguish mass and mole fractions
  when preparing lean glycol. Verify a glycol-rich phase and close water and TEG across
  both outlets. Check Fs using gas-phase volume only and the gas load using rich
  glycol density even when condensate shares either outlet. After each run, use
  only positive finite equilibrium dew points for quality checks. See the
  [TEG contactor guide](../../../docs/process/equipment/absorbers.md#simple-teg-absorber).


- Require sweet-gas acid-gas component fractions/rates below their sour-feed values and verify the
  captured material appears in rich solvent or the selected removal stream.
- For a regenerator, require rich loading at least lean loading, positive CO2 in acid-gas overhead,
  and positive finite duty when CO2 is stripped. Use the duty model as an estimate, not a vendor
  energy guarantee.
- Amine loading is mol acid gas/mol amine. Rich loading must exceed lean loading; numeric targets
  vary with solvent, circulation, pressure, temperature, and feed composition. Compare against
  measured PVT/plant data or a documented design basis. Reference: Kohl & Nielsen, *Gas Purification*.
- The PSA unit documents a typical industrial H2 recovery target range of 0.75-0.90 depending on
  equalisation steps. Its test uses a 0.85 target, checks purity above 0.85, recovery in 0.80-0.85,
  and total feed = product + tail gas within 1%. These are model regression checks, not proof of a
  specific vendor skid rating.
- For a membrane, verify total molar balance and the intended permeate/retentate enrichment; a
  set fraction is the assumed selectivity, not evidence of measured membrane performance.
- `AbsorptionColumnTest` checks convergence, component balance, and effect of reduced Murphree
  efficiency. `RateBasedAbsorberTest` only requires non-negative transfer metrics; add positive,
  finite-value checks and independent validation for engineering use.
- References for process context: GPSA Engineering Data Book, *Gas Purification* (Kohl & Nielsen),
  and the relevant solvent, packing, membrane, or adsorbent vendor data. No clause-level compliance
  claim is made here.

## Related skills

- `neqsim-process-modeling` — connect treating equipment, utilities, recycle, and downstream units.
- `neqsim-teg-dehydration-modeling` — validated TEG dehydration flowsheet and regeneration loop.
- `neqsim-hydrogen-production` — PSA purification and hydrogen-chain context.
- `neqsim-reaction-engineering` — reaction and equilibrium-model selection.
- `neqsim-api-patterns` — fluid setup, mixing rules, units, and property initialization.
- `neqsim-input-validation` — component, phase, and operating-condition screening.
- `neqsim-troubleshooting` — flash, column, and recycle diagnosis.
- `neqsim-standards-lookup` — standards identification and clause-to-method traceability.
- `neqsim-professional-reporting` — report assumptions, evidence, and limitations.
- `neqsim-sulfur-recovery` — route recovered Claus acid gas to sulfur recovery and tail-gas handling.
