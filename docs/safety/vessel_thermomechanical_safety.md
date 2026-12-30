---
title: "Vessel Thermomechanical Safety: Blowdown, Filling, Boil-Off and Rupture"
description: "Transient thermomechanical safety models for pressurized vessels in NeqSim — non-equilibrium (two-temperature) blowdown, dynamic PSV sizing, fast filling of Type IV hydrogen cylinders, cryogenic boil-off, composite-wall conduction, and fire/blowdown wall-rupture screening. Validated against the application cases in Andreasen (2026)."
---

# Vessel Thermomechanical Safety

This page documents the vessel thermomechanical safety models in
`neqsim.process.safety.depressurization`, `neqsim.process.safety.rupture`, and
`neqsim.process.util.heattransfer`. They cover the transient pressure and
temperature behavior of a pressurized vessel during emergency depressurization,
fast filling, fire exposure, and cryogenic storage — the cases that govern relief
device sizing, low-metal-temperature material selection, and wall rupture.

These models complement the steady-state blowdown / MDMT workflow in the
`neqsim-depressurization-mdmt` skill and the relief and flare network classes.
They resolve
effects that a single-temperature lumped model misses: the gas–liquid temperature
bifurcation in a fire, the conservatism of steady-state PSV sizing, the
compression heating of a fast-filled cylinder, and the through-wall thermal lag
of a composite wall.

---

## Background and Validation

The models reproduce the headline application results of:

> Andreasen, A. (2026). *Thermomechanical safety analysis of pressurized
> equipment.* Journal of Loss Prevention in the Process Industries, 103, 106088.

The committed JUnit regression tests assert the robust, model-independent
findings of that study (trends, governing-limit flagging, conservatism
direction) rather than brittle absolute values:

| Case | Application | Validated finding |
|------|-------------|-------------------|
| §4.1 | Dynamic PSV sizing (fire case) | Steady-state API 521 sizing is conservative; the dynamically required orifice is smaller (oversizing ratio &gt; 1) |
| §4.2 | Type IV hydrogen cylinder fast fill | Compression heating raises the gas temperature; the liner upper-temperature limit governs a safe fill rate |
| §4.3 | CO₂ storage boil-off | Boil-off load falls sharply with insulation thickness; the effective heat-transfer coefficient is conduction-limited |
| §4.4 | LPG vessel in a fire | A bare vessel ruptures within minutes; passive fire protection keeps the wall stress below the derated strength |

---

## Standards

- **API STD 521** 7th ed. — pressure-relieving and depressuring systems (§4.3 fire, §4.4/§5.15 relief)
- **API STD 520** — PSV sizing (orifice area)
- **ISO 21013** / BoilFAST methodology — cryogenic relief and boil-off
- **SAE J2601 / ISO 19880-1** — hydrogen fueling and fast-fill liner limits
- **ASME UCS-66 / API 579 / EN 13445** — minimum design metal temperature (see the MDMT skill)
- **BS EN ISO 23251** — petroleum and natural gas industries, pressure-relieving systems

---

## Non-Equilibrium (Two-Temperature) Blowdown

`NonEquilibriumBlowdownModel` carries two temperature zones — vapour and liquid —
at a shared, vapour-controlled pressure. During depressurizing fire exposure the
vapour space can superheat by several hundred kelvin while the boiling liquid
stays pinned near its saturation temperature. This gas–liquid temperature
bifurcation is the governing input for low-metal-temperature and wall-rupture
assessments and is missed by single-temperature models.

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.process.safety.depressurization.NonEquilibriumBlowdownModel;
import neqsim.process.safety.depressurization.NonEquilibriumBlowdownModel.NemResult;

SystemInterface fluid = new SystemSrkEos(273.15 + 20.0, 50.0);
fluid.addComponent("methane", 0.40);
fluid.addComponent("propane", 0.30);
fluid.addComponent("n-butane", 0.30);
fluid.setMixingRule("classic");

NonEquilibriumBlowdownModel model =
    new NonEquilibriumBlowdownModel(fluid, 10.0, 0.025, 0.72, 1.0e5);
model.setFireExposure(0.9, 1100.0, 30.0, 25.0); // emissivity, flame T [K], h [W/m2K], area [m2]
model.setWall(8000.0, 470.0);                   // wall mass [kg], cp [J/kgK]
model.setLatentHeat(350000.0);
model.setTimeStep(1.0).setMaxTime(600.0).setStopPressure(1.5e5);

NemResult res = model.run();
double bifurcationK = res.maxTemperatureBifurcationK; // peak (T_gas - T_liquid)
double finalGasT = res.finalGasTemperatureK;
double finalLiqT = res.finalLiquidTemperatureK;
```

The vapour-controlled pressure is found with an EOS-consistent constant-volume
flash each step; boil-off transfers moles from the liquid zone to the vapour
zone; and the vapour discharges through a choked / subsonic orifice. This is a
screening-grade non-equilibrium method (NEM): all flashes are guarded, so a
transient property failure degrades a single step rather than aborting the run.
Set the wall mass and specific heat before either a cold or fire-exposed run.
The model requires an explicit finite, positive wall heat capacity.

The `NemResult` exposes time-series lists (`timeS`, `pressureBara`,
`gasTemperatureK`, `liquidTemperatureK`, `wallTemperatureK`, `gasMassKg`,
`liquidMassKg`) and scalar summaries (`initialPressureBara`,
`finalGasTemperatureK`, `finalLiquidTemperatureK`,
`maxTemperatureBifurcationK`, `flashFallbackCount`, `temperatureFloorStepCount`,
`wallUpperLimitStepCount`). For the metal it adds `minimumMetalTemperatureK`,
`dryWallInnerTemperatureK`, `wettedWallInnerTemperatureK` and the basis of these numbers:
`insideGasCoefficient`, `insideGasCoefficientCalculated`, `filmCoefficientFallbackCount` and
`wallThicknessM`. `wallTemperatureK` is only the mean of all metal. Nonzero temperature limit counts identify a
trajectory in which the model clipped an integrated temperature. Review the
wall inputs and confirm timestep convergence before using its temperature extrema.

**Cold blowdown and expansion cooling.** The vapour energy balance includes the flow work of the discharged gas,
$m c_v \, dT = Q - (h - u)\, dm_{out}$ with $h - u = Z R T / M$, so the vapour now cools on depressurization
(isentropic in the adiabatic limit). Before this term was added the vapour temperature changed only by heat
exchange, so a no-fire blowdown kept the gas at its initial temperature. In a fire case the vapour first dips below
the liquid and is then superheated by the wall. The fire is applied by default (also when `setFireExposure` is not
called). For an MDMT check without fire, call `model.setFireEnabled(false)`: the wall then exchanges heat only with
the contents and the outside is adiabatic. Each step also flashes the liquid zone at the new pressure, with $dH = dQ + V\,dP$, and moves the vapour it forms to the vapour zone. The latent heat comes from the liquid, which cools (`setFlashBoilOffEnabled(false)` restores the earlier wall-heat-only boil-off); without it a cold blowdown emptied the vapour zone and stopped early. Only the first liquid phase (oil, else aqueous) forms the liquid zone, so
an oil/water inventory should be lumped into one liquid phase before use. `NonEquilibriumBlowdownModelTest` covers
both cases.

**Wall model and coldest metal.** The metal behind the vapour and the metal behind the liquid are separate zones with
conduction through the thickness. The thickness is wall mass / (density × wall area); `setWallMaterial(k, density)`
replaces the carbon steel defaults of 45 W/(m·K) and 7850 kg/m³. The vapour-side film coefficient is calculated in
every step from natural convection (Churchill-Chu) at the vapour state. `setInsideGasCoefficient(h)` replaces it with a
constant. The liquid side uses the larger of nucleate boiling and natural convection.

```java
SystemInterface condensate = new SystemSrkEos(293.15, 100.0);
String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-heptane", "nC10"};
double[] fractions = {0.72, 0.08, 0.05, 0.04, 0.03, 0.05, 0.03};
for (int i = 0; i < names.length; i++) {
  condensate.addComponent(names[i], fractions[i]);
}
condensate.setMixingRule("classic");

// 50 m3, 50 mm orifice, Cd 0.85. Back pressure and stop pressure are in Pa.
NemResult cold = new NonEquilibriumBlowdownModel(condensate, 50.0, 0.050, 0.85, 1.013e5)
    .setFireEnabled(false).setWall(12000.0, 480.0)
    .setTimeStep(0.5).setMaxTime(900.0).setStopPressure(5.0e5).run();
double coldestMetalC = cold.minimumMetalTemperatureK - 273.15; // 7.3 °C, wall 28.2 mm thick
```

In this case the vapour-side coefficient rises to 155 W/(m²·K) near 70 bara and falls to 23 W/(m²·K) at 5 bara. The
coldest vapour is −54.0 °C and the liquid ends at −5.0 °C. The coldest metal depends strongly on the coefficient, so
run a range as well:

| Vapour-side coefficient | Coldest dry wall | Coldest wetted wall |
| --- | --- | --- |
| calculated | 7.3 °C | 8.9 °C |
| 30 W/(m²·K) | 12.8 °C | 8.7 °C |
| 100 W/(m²·K) | 2.1 °C | 8.8 °C |
| 300 W/(m²·K) | −10.4 °C | 9.3 °C |
| 1000 W/(m²·K) | −20.6 °C | 9.7 °C |

`minimumMetalTemperatureK` is a screening value, not a qualified minimum design metal temperature. The model has one
temperature along the height of each zone and no local effects at nozzles, supports or the blowdown line, where jets
and condensate can make the metal colder. The vapour balance uses constant heat capacities within a step and leaves out
the heat of condensation in the cold vapour. The model has not been compared with blowdown experiments. The
coldest fluid temperature of the same run is a lower bound for the metal of the vessel wall.

---

## Dynamic PSV Sizing (Fire Case)

`DynamicPsvSizingStudy` quantifies the conservatism of steady-state API 521 fire
PSV sizing. A spring-loaded PSV on a gas system cycles (pops at the set pressure,
reseats at the blowdown pressure), and a transient simulation that resolves this
cycling typically shows a smaller orifice keeps the peak accumulated pressure
within the allowable limit than the steady-state equation requires.

```java
import neqsim.process.safety.depressurization.DynamicPsvSizingStudy;
import neqsim.process.safety.depressurization.DynamicPsvSizingStudy.SizingComparison;

// gas fluid with mixing rule already set, e.g. SystemSrkEos methane
DynamicPsvSizingStudy study =
    new DynamicPsvSizingStudy(gas, 1.0, 150000.0, 11.0e5, 0.21, 1.0e5);
// vesselVolume [m3], fireHeatInput [W], setPressure [Pa], overpressureFraction (0.21 fire), backPressure [Pa]
study.setBlowdownFraction(0.1).setDischargeCoefficient(0.975);

SizingComparison cmp = study.run();
if (cmp.status != DynamicPsvSizingStudy.SizingStatus.FEASIBLE) {
  throw new IllegalStateException(cmp.status + " at " + cmp.elapsedSeconds + " s: " + cmp.terminationReason);
}
double ratio = cmp.oversizingRatio;          // steady / dynamic required area (> 1 => conservative)
double steadyArea = cmp.steadyRequiredAreaM2;
double dynamicArea = cmp.dynamicRequiredAreaM2;
double peakP = cmp.peakDynamicPressurePa;
```

The underlying `PsvValveModel` requires finite gas properties at every lift, including zero.
Pressure (Pa absolute), temperature (K), molar mass (kg/mol) and compressibility must be
positive, and the heat-capacity ratio must exceed one. The stateless partial-lift method
clamps finite lift commands to [0, 1]. Invalid inputs raise `IllegalArgumentException`.

The literal program below is compiled and executed by
[`PsvFiniteInputDocumentationTest`](../../neqsim-process/src/test/java/neqsim/documentation/PsvFiniteInputDocumentationTest.java).
Run it directly with `./mvnw -Dtest=PsvFiniteInputDocumentationTest test`.

<!-- psv-example: finite-input-contract -->
```java
import neqsim.process.safety.depressurization.PsvValveModel;

public final class PsvFiniteInputExample {
  private PsvFiniteInputExample() {}

  public static void main(String[] args) {
    PsvValveModel psv = new PsvValveModel(50.0e5, 0.1, 0.975, 1.0e-3, 1.0e5);
    double fullOpen = psv.fullOpenMassFlowKgPerS(55.0e5, 350.0, 0.018, 1.3, 0.95);
    double partial = psv.massFlowKgPerS(55.0e5, 350.0, 0.018, 1.3, 0.95, 0.4);

    if (!Double.isFinite(fullOpen) || fullOpen <= 0.0) {
      throw new AssertionError("Full-open relieving capacity must be finite and positive");
    }
    if (Math.abs(partial - 0.4 * fullOpen) > 1.0e-12 * fullOpen) {
      throw new AssertionError("Partial lift must scale the full-open capacity");
    }

    boolean rejected = false;
    try {
      psv.massFlowKgPerS(55.0e5, Double.NaN, 0.018, 1.3, 0.95, 0.0);
    } catch (IllegalArgumentException expected) {
      rejected = true;
    }
    if (!rejected) {
      throw new AssertionError("Non-finite properties must fail even at zero lift");
    }
  }
}
```

Both calculations apply the overpressure fraction to gauge set pressure relative to 1.01325 bara.
At 50 bara set pressure, 21% gives an absolute limit of 60.2872175 bara.

The search samples areas from 0.001 to 10 times the steady area, then refines a
passing interval by bisection. A feasible result identifies a tested area whose
trajectory reached the requested horizon within the pressure limit, including
the last partial step. The answer depends on the timestep and search bounds.
`NO_FEASIBLE_AREA_IN_SEARCH` means every sampled candidate exceeded the limit.
`INCOMPLETE` identifies an unresolved trajectory or invalid search basis.
For either outcome, the required dynamic area and oversizing ratio are NaN.
Inspect `attemptedAreaM2`, `peakDynamicPressurePa`, `elapsedSeconds`,
`timeStepSeconds` and `terminationReason`. Historical serialized results
without an outcome require a rerun. Earlier versions could return the last
attempted area after an unsuccessful search or early integration exit.

The steady reference comes from
`ReliefValveSizing.calculateRequiredArea`. The cycling dynamics use ideal-gas
energy bookkeeping seeded from a single NeqSim flash for molar mass, heat-capacity
ratio, and compressibility.

---

## Fast Filling (Type IV Hydrogen Cylinders)

`VesselFillingSimulator` solves the coupled mass and energy balance for a vessel
being charged with gas. Because enthalpy (not internal energy) crosses the
boundary, the flow work of the incoming stream is captured automatically, which
reproduces the gas-temperature rise during fast filling. Liner temperature limits
relevant for Type III / Type IV composite hydrogen cylinders are checked against
configurable minimum and maximum temperatures.

```java
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.process.safety.depressurization.VesselFillingSimulator;
import neqsim.process.safety.depressurization.VesselFillingSimulator.VesselFillingResult;

SystemInterface h2 = new SystemSrkEos(273.15 + 10.0, 51.0); // residual gas at 51 bara
h2.addComponent("hydrogen", 1.0);
h2.setMixingRule("classic");
new ThermodynamicOperations(h2).TPflash();
h2.initProperties();

VesselFillingSimulator sim = new VesselFillingSimulator(h2, 0.06); // 60 L cylinder
sim.setInletConditions(283.15, 360.0, 0.015); // supply T [K], supply P [bara], mass flow [kg/s]
sim.setTargetPressure(351.0);                 // stop pressure [bara]
sim.setLinerTemperatureLimits(233.15, 338.15); // -40 C / +65 C liner limits
sim.setTimeStep(1.0).setMaxTime(4000.0);

VesselFillingResult res = sim.run();
double peakGasT = res.maxFluidTemperatureK;
boolean linerOk = res.linerLimitsMet;
boolean tooHot = res.linerOverTemperature;
```

The internal gas-to-wall film coefficient may be a fixed value (via `setWall`)
or computed each step from the Woodfield mixed-convection charging correlation
(via `setWoodfieldHeatTransfer`). The `VesselFillingResult` exposes time-series
lists (`time`, `pressureBara`, `temperatureK`, `massKg`, `wallTempK`) and the
scalar flags `maxFluidTemperatureK`, `minFluidTemperatureK`, `maxPressureBara`,
`linerOverTemperature`, `linerUnderTemperature`, and `linerLimitsMet`.

### When the filling stops

The inflow is constant until the vessel reaches the target pressure or the supply
pressure, whichever is lower. Nothing can flow in above the supply pressure. The
last time step is shortened to end at that pressure. `stopReason` is
`TARGET_PRESSURE`, `SUPPLY_PRESSURE`, `MAX_TIME` or `NOT_SOLVED`. With
`NOT_SOLVED` (`isCompleted()` is false) the result is only valid up to the last
recorded time. The start fluid is not changed by `run()`.

In reality the flow falls as the pressure difference gets smaller. The time to
reach the supply pressure is therefore too short, which is on the safe side for
overpressure.

### Vessels with liquid

The vessel may hold gas, liquid or both. `initialLiquidVolumeFraction` and
`finalLiquidVolumeFraction` show how much of the volume is liquid. When the last
gas is gone, the pressure rises very fast. `warnings` then tells that the pressure
changed by more than 20 % in one time step; use a shorter step to see the rise.

Start pressure and pressure after 10 s of a small inflow at the vessel temperature
(Peng-Robinson), compared with a mass and energy balance with CoolProp:

| Vessel | Inflow | Start, bara | After 10 s, bara | CoolProp, bara |
|--------|--------|-------------|------------------|----------------|
| 5 m³ liquid CO₂, 5 °C | 0.01 kg/s from 100 bara | 60.0 | 60.04 | 60.06 |
| 5 m³ liquid propane, 20 °C | 0.01 kg/s from 25 bara | 15.0 | 15.07 | 15.12 |

The mass in the vessel follows the volume of the equation of state, without the
volume correction. For a light oil this mass was 3 % (Peng-Robinson) and 16 %
(SRK) lower than vessel volume times the corrected density. For a liquid-filled
vessel, check how much the time to the set pressure depends on the equation of
state.

### Blocked outlet

`BlockedOutletOverpressureAnalyzer` uses the same calculation. Give it the highest
pressure that the feed can deliver. If this is below the relief set pressure,
`supplyCanReachSetPressure` and `reliefDemand` are false. That answer is only for
this feed. Fire and heating of trapped liquid need their own check. For a 20 m³ gas
vessel at 30 bara, with 5 kg/s in and a relief valve set at 80 bara:

| Supply pressure | Answer |
|-----------------|--------|
| 90 bara | reaches 80 bara in 130 s, relief demand |
| 40 bara | stops at 40 bara, no relief demand from this source |

---

## Cryogenic Boil-Off

`BoilOffCalculator` is a steady-state heat-ingress model for insulated cryogenic
or refrigerated vessels. The series thermal resistance of the outer film and the
insulation layer gives an effective heat-transfer coefficient

$$ h_{eff} = \left( \frac{1}{h_o} + \frac{t_{ins}}{k_{ins}} \right)^{-1} $$

from which the heat ingress $Q = h_{eff} A (T_{amb} - T_{fluid})$ and the
latent-heat boil-off rate $\dot{m} = Q / L$ follow. Sweeping the insulation
thickness reproduces the BoilFAST-style trade-off between insulation thickness
and relief load.

```java
import neqsim.process.util.heattransfer.BoilOffCalculator;

BoilOffCalculator calc = new BoilOffCalculator()
    .setSurfaceArea(150.0)             // m2
    .setOuterFilmCoefficient(10.0)     // W/(m2.K)
    .setInsulationConductivity(0.025)  // W/(m.K)
    .setAmbientTemperatureK(288.15)
    .setFluidTemperatureK(253.15)      // refrigerated CO2
    .setLatentHeat(320000.0);          // J/kg

double thinBoilOff = calc.boilOffRateKgPerH(0.05); // 5 cm insulation
double thickBoilOff = calc.boilOffRateKgPerH(0.30); // 30 cm insulation
double hEff = calc.effectiveHeatTransferCoefficient(0.30);
double qIngress = calc.heatIngressW(0.30);
```

For a conduction-limited wall the effective coefficient approaches
$k_{ins}/t_{ins}$, so thicker insulation strongly reduces both the heat ingress
and the boil-off relief load.

---

## Composite-Wall Conduction

`CompositeWallConduction` is a one-dimensional transient heat-conduction solver
for a multi-layer vessel wall (for example an inner polymer liner, a composite
overwrap, and an outer steel shell). The non-uniform grid is integrated with the
unconditionally stable Crank-Nicolson scheme and a Thomas-algorithm tridiagonal
solve. The outer face receives a prescribed absorbed fire flux (Neumann boundary)
and the inner face exchanges heat with the contained fluid through a convective
film coefficient (Robin boundary).

Because the solver resolves the temperature gradient across the wall thickness,
it captures the through-wall thermal lag that the lumped-capacitance model misses
once the Biot number is no longer small. The static
`CompositeWallConduction.biotNumber(...)` helper supports that screening: the
lumped model is adequate for $Bi < 0.1$, and this distributed solver should be
preferred above it. Wetted and unwetted zones of a partially filled vessel are
represented by two independent instances driven with the same outer fire flux but
different inner film coefficients and fluid temperatures.

---

## Vessel Rupture in Fire / Blowdown

`VesselRuptureAnalyzer` tracks the von Mises wall stress against the
temperature-derated allowable tensile strength of the material throughout a fire
or blowdown transient. Rupture is predicted at the first crossover where the
stress reaches the allowable strength; the crossover time is found by linear
interpolation. The temperature derating is supplied by `MaterialStrengthCurve`.

The default `carbonSteel()` and `forApi5LPipeGrade()` paths apply the same
legacy retained-strength factors to ambient yield and tensile strength. The
factors are **0.52 at 400 °C** and **0.32 at 500 °C**, relative to their 20 °C
inputs. API 5L grade lookup only supplies ambient SMYS and SMTS. The
elevated-temperature factors have unverified provenance, which the result's
`dataSource` now exposes.

`PipeFireRuptureMaterial.spreadsheetCarbonSteel360Api5lX52()` supplies a
different workbook benchmark. It uses absolute UTS of 480 MPa at 400 °C
and 400 MPa at 500 °C with separate strain-rate and rupture-strain inputs.
Relative to the workbook's **0 °C** point of 545 MPa, those are about 0.881
and 0.734. Use the appropriate reference temperature when comparing factors.
This contrast does not establish an equivalent curve for every X52 pipe
or for LPG vessels. See the [Scandpower fire guidelines, Appendix B](https://www.iomosaic.com/diersweb/docs/Scandpower%20Fire%20Guidelines%20Version%202.pdf)
for the role and uncertainty of temperature-dependent material data in pipe
rupture analysis. The code identifies the implementation's workbook source
separately. The existing factors remain the default. For qualification, select a
traceable curve for the actual material, failure model and temperature range.

```java
import neqsim.process.safety.rupture.VesselRuptureAnalyzer;
import neqsim.process.safety.rupture.VesselRuptureAnalyzer.VesselRuptureResult;
import neqsim.process.safety.rupture.MaterialStrengthCurve;

MaterialStrengthCurve steel = MaterialStrengthCurve.carbonSteel("CS", 245.0e6, 415.0e6);
VesselRuptureAnalyzer analyzer = new VesselRuptureAnalyzer(0.5, 0.012, steel); // radius [m], thickness [m]

// transient history (e.g. from a fire model) — time [s], pressure [Pa], metal temperature [K]
double[] timeS = {0.0, 60.0, 120.0, 180.0, 240.0, 300.0};
double[] pressurePa = {18e5, 20e5, 22e5, 24e5, 25e5, 26e5};
double[] metalTempK = {300.0, 420.0, 540.0, 660.0, 780.0, 900.0};

VesselRuptureResult res = analyzer.analyze(timeS, pressurePa, metalTempK);
boolean ruptured = res.ruptured;
double ruptureTime = res.ruptureTimeS;       // NaN if no rupture
double minMargin = res.minMarginPa;          // closest approach to rupture
```

A bare vessel exposed to a full fire ramps quickly to wall temperatures where the
derated strength falls below the hoop stress and ruptures within minutes. With
passive fire protection (a much slower wall heat-up and lower peak pressure) the
margin stays positive throughout and rupture is prevented — the §4.4 LPG
validation case.

---

## Choosing the Right Model

| Question | Model |
|----------|-------|
| Does the gas superheat while the liquid stays cold during a fire blowdown? | `NonEquilibriumBlowdownModel` |
| Is the steady-state fire PSV oversized? | `DynamicPsvSizingStudy` |
| How hot does a fast-filled H₂ cylinder get, and is the liner limit exceeded? | `VesselFillingSimulator` |
| What relief / vent rate must a cryogenic vessel handle, and how much insulation? | `BoilOffCalculator` |
| Does the through-wall thermal lag matter for a composite wall? | `CompositeWallConduction` (check `biotNumber`) |
| Will the vessel wall rupture in a fire, and is PFP sufficient? | `VesselRuptureAnalyzer` + `MaterialStrengthCurve` |
| What is the blocked-outlet overpressure with a relief device? | `BlockedOutletOverpressureAnalyzer` |

For steady-state blowdown sizing and the MDMT material check, use the
`neqsim-depressurization-mdmt` skill.

---

## Related Documentation

- [Safety Systems Documentation](README.md)
- [Fire Blowdown Capabilities](fire_blowdown_capabilities.md)
- [Fire Heat Transfer Enhancements](fire_heat_transfer_enhancements.md)
- [PSV Dynamic Sizing Example](psv_dynamic_sizing_example.md)
- [Trapped Liquid Fire Rupture](trapped_liquid_fire_rupture.md)
- [Trapped Inventory Calculator](trapped_inventory_calculator.md)
