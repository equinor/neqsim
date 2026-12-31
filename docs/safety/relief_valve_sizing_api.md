---
title: "Relief-Valve Sizing Screening"
description: "Static NeqSim screening APIs for gas, liquid, two-phase, and fire-case relief calculations, with explicit SI units and engineering limitations."
---

`ReliefValveSizing` is a static screening utility for preliminary pressure-relief calculations. It does not hold a
thermodynamic system or relief-valve state: the constructor is private, and callers supply the required relieving
properties directly to each static method.

The calculations support transparent comparisons and early design studies. They do not establish scenario
completeness, certified valve capacity, installation acceptability, conformity with a purchased standard edition, or
approval for design or construction. Confirm the governing edition, certified coefficients, applicable correction
factors, inlet and outlet hydraulics, reaction forces, disposal-system back pressure, and independent review before
using a result for an engineered relief system.

**Class:** `neqsim.process.util.fire.ReliefValveSizing`

## Unit contract

The public methods do not accept unit strings. Convert all inputs before calling them.

| Quantity | Required unit or basis |
| --- | --- |
| Mass flow | kg/s |
| Volumetric flow | m³/s at relieving conditions |
| Set and back pressure | Pa absolute |
| Temperature | K |
| Molecular weight | kg/mol |
| Density | kg/m³ at relieving conditions |
| Dynamic viscosity | Pa·s |
| Latent heat | J/kg |
| Heat capacity | J/(kg·K) |
| Orifice and wetted area | m² |
| Gas fraction, overpressure, $Z$, and $C_p/C_v$ | dimensionless |

## Current API

| Screening task | Static method | Result |
| --- | --- | --- |
| Gas or vapour required area | `calculateRequiredArea(...)` | `PSVSizingResult`, including required and selected areas |
| Gas or vapour back-pressure check | `backPressureWarnings(...)` | List of warnings, empty when there are none |
| Gas or vapour capacity | `calculateMassFlowCapacity(...)` | Capacity in kg/s |
| Liquid required area | `calculateLiquidReliefArea(...)` | `LiquidPSVSizingResult` |
| Two-phase nozzle flow, to check the area | `calculateTwoPhaseNozzle(...)` | `OmegaMethodNozzle` |
| Two-phase required area | `calculateTwoPhaseReliefArea(...)` | Area in m² |
| Standard orifice and number of valves | `selectOrifices(requiredAreaIn2)` | `OrificeSelection` |
| Check of a sizing result | `validateSizing(...)` | Text with findings, empty when there are none |
| Wetted-surface fire heat input | `calculateAPI521FireHeatInput(...)` | Heat input in W |
| Reseat pressure screening | `calculateBlowdownPressure(...)` | Pressure in Pa |
| Approximate valve coefficient | `calculateCv(...)` | Approximate $C_v$ |

## Complete Java 17 example

The documentation regression suite compiles and executes the exact source of this program. It exercises
the gas, liquid, two-phase, and fire helpers with explicit SI conversions.

<!-- relief-sizing-example: complete -->

```java
import java.util.Locale;
import java.util.logging.Logger;
import neqsim.process.util.fire.ReliefValveSizing;

public final class ReliefValveSizingExample {
  private static final Logger LOGGER =
      Logger.getLogger(ReliefValveSizingExample.class.getName());

  private ReliefValveSizingExample() {
  }

  public static void main(String[] args) {
    ReliefValveSizing.PSVSizingResult gasResult =
        ReliefValveSizing.calculateRequiredArea(
            5000.0 / 3600.0,
            110.0e5,
            0.10,
            1.013e5,
            333.15,
            0.018,
            0.95,
            1.30,
            false,
            false);

    ReliefValveSizing.LiquidPSVSizingResult liquidResult =
        ReliefValveSizing.calculateLiquidReliefArea(
            50.0 / 3600.0,
            850.0,
            25.0e5,
            0.10,
            1.013e5,
            0.004,
            false);

    double twoPhaseArea =
        ReliefValveSizing.calculateTwoPhaseReliefArea(
            30000.0 / 3600.0,
            80.0e5,
            0.10,
            5.0e5,
            373.15,
            0.30,
            50.0,
            700.0,
            250000.0,
            2500.0);

    double fireHeatInput =
        ReliefValveSizing.calculateAPI521FireHeatInput(80.0, true, true);

    if (gasResult.getRequiredArea() <= 0.0
        || liquidResult.getRequiredAreaM2() <= 0.0
        || twoPhaseArea <= 0.0
        || fireHeatInput <= 0.0) {
      throw new IllegalStateException("Relief screening produced a non-positive result");
    }

    LOGGER.info(
        String.format(
            Locale.ROOT,
            "gas=%.6g m2 (%s), liquid=%.6g m2 (%s), two-phase=%.6g m2, fire=%.1f kW",
            gasResult.getRequiredArea(),
            gasResult.getRecommendedOrifice(),
            liquidResult.getRequiredAreaM2(),
            liquidResult.getRecommendedOrifice(),
            twoPhaseArea,
            fireHeatInput / 1000.0));
  }
}
```

The current implementation gives approximately:

| Result | Screening value |
| --- | ---: |
| Gas required area and selected standard orifice | $6.74\times10^{-5}$ m²; D |
| Liquid required area and selected standard orifice | $2.71\times10^{-4}$ m²; G |
| Two-phase required area | $9.06\times10^{-4}$ m² |
| Fire heat input for 80 m² with adequate drainage and prompt firefighting | 1570 kW |

These values are regression examples for the stated inputs, not recommended design cases.

## Gas and vapour screening

`calculateRequiredArea(...)` uses the source implementation's gas/vapour screening equation and returns both the
required area and the first standard D-through-T area that is not smaller. The method uses $K_d=0.975$, $K_c=0.9$
when an upstream rupture disk is declared and $K_c=1.0$ otherwise, plus the back-pressure correction described
below. It does not obtain molecular weight, compressibility, or heat-capacity ratio from a NeqSim fluid; the
caller must supply properties that are consistent at the relieving state.

Use these explicit result getters:

- `getRequiredArea()` and `getRequiredAreaIn2()`;
- `getRecommendedOrifice()`, `getSelectedArea()`, and `getSelectedAreaIn2()`;
- `getMassFlowCapacity()` for one valve and `getTotalMassFlowCapacity()` for all valves, in kg/s;
- `getNumberOfValves()`, `isSingleOrificeAdequate()`, and `getOrificeSelection()`; and
- `getDischargeCoefficient()`, `getBackPressureCorrectionFactor()`, and
  `getCombinationCorrectionFactor()`.

### Back pressure

The back-pressure factor $K_b$ is the isentropic nozzle flow at the actual back pressure divided by the critical flow:

$$K_b=\frac{\psi(r)}{\psi(r_c)},\qquad \psi(r)=\sqrt{\frac{2k}{k-1}\left(r^{2/k}-r^{(k+1)/k}\right)},\qquad
r_c=\left(\frac{2}{k+1}\right)^{k/(k-1)}$$

where $r$ is the absolute back pressure divided by the absolute relieving pressure. $K_b$ is 1.0 while $r$ is at or
below the critical ratio $r_c$. The same equation is used in `calculateMassFlowCapacity`, so the required area passes
the required flow within 0.1% (without a rupture disk or a supplied factor).

For 10 kg/s, 50 bara set pressure, 10% overpressure, 320 K, 0.0185 kg/mol, $Z=0.88$ and $k=1.3$:

| Back pressure, bara | Required area, mm² | $K_b$ |
| ---: | ---: | ---: |
| 20 | 995 | 1.000 |
| 35 | 1015 | 0.980 |
| 40 | 1084 | 0.918 |
| 50 | 1659 | 0.600 |

Versions up to 3.32.0 used other corrections. They gave areas up to 3.4 times larger in this example, for instance
1833 mm² (conventional) and 1548 mm² (bellows) at 40 bara. Recalculate valves with subcritical flow, or with a back
pressure above half of the relieving pressure.

The equation assumes full valve lift:

- **Balanced bellows:** the valve loses lift at high back pressure. Give the factor from the valve supplier or from
  API 520 as the last argument, `suppliedKb`. It covers subcritical flow and reduced lift, and replaces the calculated
  $K_b$. It is never used above the nozzle value. A supplied factor for a conventional valve is refused.
- **Conventional:** the valve can chatter or lose lift when the back pressure built up by its own discharge is above
  the allowable overpressure.

`backPressureWarnings(...)` lists these conditions in plain words. Give the built-up part of the back pressure if it is
known. Otherwise the warning is given when the total gauge back pressure is above the allowable overpressure. The
warning for a bellows valve without a supplied factor starts at 30% of the gauge set pressure.

### Demands above the largest orifice

The largest standard orifice is T with 26 in². When the required area is larger, the demand is divided over the
smallest number of equal valves, and the orifice is selected for the share of each valve. The recommended orifice,
the selected area and `getMassFlowCapacity()` describe one valve. Always read `getNumberOfValves()` together with the
orifice letter, or use `getOrificeSelection().getArrangement()`, which gives a text such as `3 x T`.

| Case | Required area | Arrangement | Capacity of one valve | Total capacity |
| --- | ---: | --- | ---: | ---: |
| Gas, 200 kg/s at 20 bara set pressure | 73.8 in² | 3 x T | 70.5 kg/s | 211 kg/s |
| Gas, 13.9 kg/s at 50 bara set pressure | 2.04 in² | L | 19.4 kg/s | 19.4 kg/s |
| Liquid, 2 m³/s of 800 kg/m³ at 10 bara set pressure | 95.9 in² | 4 x T | 434 kg/s | 1736 kg/s |

The gas cases use 21% overpressure, 1 bara back pressure, 350 K, 0.020 kg/mol, $Z=0.95$ and $k=1.3$. The liquid case
uses 10% overpressure, 1 bara back pressure and 0.001 Pa·s.

The capacity is the flow the valve was sized for times the selected area divided by the required area, so it includes
the same correction factors as the area. In NeqSim 3.32.0 and earlier, `getMassFlowCapacity()` returned the flow from
the input, and one T orifice was recommended for every demand above 26 in². An area that is not finite and positive,
or that needs more than 1000 valves, gives an `IllegalArgumentException`.

The valve count assumes that all valves open at the same relieving pressure. Staggered set pressures, the
accumulation allowed for several devices, and losses in shared piping need their own check.

### Forward gas capacity

`calculateMassFlowCapacity` evaluates isentropic nozzle discharge using effective area in m², molecular
weight in kg/mol and absolute pressures in Pa. It uses the choked expression below the critical downstream
pressure ratio and the subcritical expression above it. Forward capacity is zero when back pressure
reaches or exceeds the relieving pressure.

For 100 mm², 50 bara relieving pressure, 300 K, 0.020 kg/mol, $Z=1$, $k=1.3$ and $K_d=0.975$, the
capacity is 0.92110 kg/s at 1 bara back pressure and 0.76684 kg/s at 40 bara. Earlier versions used a
kilomole gas constant with kg/mol inputs and understated forward capacity by approximately 31.6.
Recalculate historical results that used this method with the documented units.

## Liquid screening

`calculateLiquidReliefArea(...)` requires volumetric flow at relieving conditions, density, absolute pressures,
viscosity, and the balanced-bellows selection. The current implementation applies its simplified $K_d$, $K_w$,
$K_v$, and overpressure correction before selecting a standard orifice.

`LiquidPSVSizingResult` exposes `getRequiredAreaM2()`, `getRequiredAreaIn2()`, `getMassFlowRate()`,
`getVolumeFlowRate()`, `getRecommendedOrifice()`, `getSelectedAreaIn2()`, `getDischargeCoefficient()`,
`getBackPressureCorrectionFactor()`, and `getViscosityCorrectionFactor()`. It does not contain a $K_c$ field.
`getMassFlowRate()` is the required flow. The number of valves and the capacity getters are the same as for gas.

### Viscosity correction

The correction factor is

$$K_v=\left(0.9935+\frac{2.878}{Re^{0.5}}+\frac{342.75}{Re^{1.5}}\right)^{-1}$$

API 520 takes the Reynolds number from the **selected standard orifice**, not from the calculated area. The method does
this in three steps:

1. Calculate the required area without $K_v$.
2. Take the smallest standard orifice that covers it, and calculate $Re$ and $K_v$ for the flow in that orifice.
3. Divide the area from step 1 by $K_v$. If the result is larger than the orifice, repeat step 2 with the next size.

If no orifice is large enough, one more valve is added, and each valve gets an equal share of the flow.
`getViscosityCorrectionFactor()`, `getReynoldsNumber()`, `getSelectedAreaIn2()` and the required area belong together, so
the correction can be checked by hand. For several valves the required area is the sum for all valves.

Example: 0.012 m³/s of oil with 900 kg/m³, 10 bara set pressure, 10 % overpressure and 1.013 bara back pressure.

| Viscosity [Pa·s] | $K_v$ | Required area [mm²] | Orifice |
| --- | --- | --- | --- |
| 0.001 | 1.000 | 393.8 | H |
| 1 | 0.874 | 450.7 | H |
| 2 | 0.803 | 490.4 | H |
| 5 | 0.572 | 688.0 | J |

$K_v$ is not taken below 0.2 ($Re$ about 22). `isViscosityCorrectionAtLimit()` is then true and `validateSizing(...)`
says that the area can be too small. A viscosity of zero or less means no correction.

NeqSim 3.32.0 and earlier took the Reynolds number from the calculated area. This gave 592.7 mm² instead of 688.0 mm² for
the 5 Pa·s oil. Calculate areas for thick liquids again.

## Two-phase omega-method screening

The method is for gas and liquid together at boiling conditions at the valve inlet, or liquid exactly at its boiling
point ($x=0$). Liquid below its boiling point needs another form of the omega method, which is not implemented.

The inlet specific volume is

$$v_0=xv_g+(1-x)v_l$$

and the expansion parameter is

$$\omega=\frac{x(v_g-v_l)}{v_0}+\frac{c_{p,l}TP_0}{v_0}\left(\frac{v_g-v_l}{h_{fg}}\right)^2$$

where $x$ is inlet gas mass fraction, $v_g$ and $v_l$ are gas and liquid specific volumes, $c_{p,l}$ is liquid heat
capacity, $T$ is inlet temperature, $P_0$ is relieving pressure, and $h_{fg}$ is latent heat. The first term is the gas
already present, and the second is the gas that forms when liquid boils in the nozzle. $\omega$ is about 1 for gas and
higher when liquid boils.

The critical pressure ratio $\eta_c$ is the solution between 0 and 1 of

$$\eta_c^2+(\omega^2-2\omega)(1-\eta_c)^2+2\omega^2\ln\eta_c+2\omega^2(1-\eta_c)=0$$

It rises with $\omega$: 0.61 at 1, 0.69 at 2 and 0.85 at 10. With $\eta=\max(\eta_c,P_b/P_0)$ for back pressure $P_b$,
the mass flux and the area are

$$G=\frac{\sqrt{-2\left[\omega\ln\eta+(\omega-1)(1-\eta)\right]}}{\omega(1/\eta-1)+1}\sqrt{\frac{P_0}{v_0}},\qquad
A=\frac{W}{K_dG}$$

with mass flow $W$ and $K_d=0.85$. `calculateTwoPhaseNozzle(...)` takes the same inputs without the mass flow and gives
$\omega$, the critical and the actual pressure ratio, the mass flux and whether the flow is critical (choked).

Areas for 50 kg/s with $K_d=0.85$ and saturation properties from CoolProp. The last column is an independent check with
isentropic equilibrium flow in CoolProp:

| Fluid, relieving pressure | Gas, mass % | NeqSim, mm² | Isentropic flow, mm² |
| --- | ---: | ---: | ---: |
| Propane, 18 bara | 0.1 | 5972 | 5826 |
| Propane, 18 bara | 50 | 9820 | 9229 |
| n-Butane, 8 bara | 10 | 13435 | 13190 |
| Water, 10 bara | 1 | 10274 | 10341 |
| Water, 10 bara | 70 | 37078 | 34610 |
| CO2, 50 bara | 5 | 2336 | 2097 |

NeqSim 3.32.0 and earlier used a wrong critical ratio and the inlet density in the throat. The areas were 2 to 15 times
too small. Recalculate every two-phase relief area from those versions.

The linear expansion model is less accurate close to the critical point and for mixtures with a wide boiling range.

The method returns only required area. Pass that area in in² to `selectOrifices(...)` to get the orifice and the
number of valves. The method does not calculate fluid properties, establish the applicable two-phase scenario, or
qualify homogeneous-equilibrium assumptions.

## Wetted-surface fire heat input

Call `calculateAPI521FireHeatInput(wettedAreaM2, hasDrainage, hasFireFighting)` with all three arguments. The current
implementation uses a fixed environmental factor of 1.0 and gives approximately

$$Q=43192A_w^{0.82}\ \mathrm{W}$$

when adequate drainage and prompt firefighting are both credited, and

$$Q=70959A_w^{0.82}\ \mathrm{W}$$

when either credit is absent, for $A_w$ in m². At 80 m² this gives 1.570 MW and 2.580 MW respectively.
In previous versions the lower coefficient depended on drainage alone. Recalculate historical fire loads where
prompt firefighting was unavailable. New `FireCaseRelief` instances require explicit credit for both conditions.

## Relief load for each cause

The classes in `neqsim.process.safety.overpressure` find how much the valve must handle. The formula follows the phase
of the supplied fluid at the inlet:

| Class | Gas | Liquid | Gas and liquid, or dense gas ($Z<0.8$) |
| --- | --- | --- | --- |
| `TubeRuptureRelief`, `CheckValveLeakRelief`, `ControlValveFailureRelief` with an area | Isentropic nozzle, ideal gas | Homogeneous equilibrium model (HEM); orifice flow when the liquid does not boil | HEM |
| `ControlValveFailureRelief` with Cv | IEC 60534-2-1 with real density and $x_T$ | IEC 60534-2-1 with $F_L$ | Dense gas: as gas. Gas and liquid: HEM through an opening with the same liquid flow as the valve |
| `FireCaseRelief` | Fire heat divided by the heat of vaporisation | Same | Same |
| `BlockedOutletRelief` | The given inflow | The given inflow | The given inflow |

Always supply the fluid. Without it the leak and valve classes can only assume gas.

```java
SystemInterface propane = new SystemSrkEos(273.15 + 30.0, 40.0);
propane.addComponent("propane", 1.0);
propane.setMixingRule("classic");

ReliefScenario rupture = new TubeRuptureRelief().setTubeInnerDiameterMm(15.7).setHighPressureBara(40.0)
    .setHighTemperatureC(30.0).setLowPressureBara(6.0).setHighPressureFluid(propane).calculate();
rupture.getReliefRateKgPerS();   // 17.7 kg/s
rupture.getPhase();              // TWO_PHASE, after the rupture at 6 bara

ReliefScenario fire = new FireCaseRelief().setWettedAreaM2(50.0).setHasDrainage(true).setHasFireFighting(true)
    .setFluid(propane).setReliefPressureBara(20.0).calculate();
fire.getLatentHeatJPerKg();      // 266,500 J/kg
fire.getReliefRateKgPerS();      // 4.01 kg/s
```

- **After a restriction** the phase, temperature and densities are at the low-pressure side, from a flash with constant
  enthalpy. A gas with $Z$ of 0.8 or more keeps the properties of the inlet.
- **HEM** has gas and liquid at the same speed and in equilibrium. In a very short opening the liquid may not have time
  to boil, and the flow is then higher. The assumptions of the scenario give the highest possible flow. If the model
  fails, that value is used, with a text that starts with `WARNING`.
- **Fire:** a latent heat that you set is always used. Otherwise the vessel liquid is heated at the relief pressure
  until it boils. In a mixture the light components leave first, so check later stages of the fire with the remaining
  liquid. If the fluid does not boil (above the critical pressure, or a gas mixture was given), 115 kJ/kg is used with
  a warning. This low value gives a high load. For a liquid above the critical pressure no valve is selected.
- **Control valve:** the defaults $x_T=0.75$ and $F_L=0.90$ are typical for a globe valve. Use the values from the data
  sheet. They have no effect when an area is given.

## Sizing a valve shared by several relief cases

`OverpressureProtectionStudy.evaluate()` calculates the required area for each credible demand using its own phase,
rate and relieving properties. Access the per-case areas, assumptions, pressure checks and warnings through
`getScenarioResults()`. The original case register retains exclusions. The largest required area selects the valve.
Equal areas retain declaration order. A credible entry with a zero or invalid rate or missing required properties
leaves the overall size unresolved. Document an excluded case explicitly when no relief demand applies.

`getGoverningScenario()` on the evaluated result identifies the orifice-sizing case.
`getMaximumLoadScenario()` identifies the maximum mass rate for disposal. The legacy
`governingScenario()` on the study itself remains a mass-load lookup. Re-run historical serialized studies
to obtain per-case evidence. The disposal rate still needs a project concurrency basis and network hydraulics.

For two gases at 50 bara set pressure, 300 K, $Z=1$ and $k=1.3$, 2 kg/s at 0.032 kg/mol requires 0.242 in²,
while 1.5 kg/s at 0.008 kg/mol requires 0.363 in². These cases share 10% overpressure and atmospheric backpressure.
The second controls the orifice. The first supplies the maximum individual disposal load.

The set pressure and MAWP inputs are absolute. The screening methods apply percentage overpressure and accumulation
to gauge pressure relative to 1.01325 bara. For instance, a set pressure of 11.01325 bara and 10% overpressure
give 12.01325 bara relieving pressure. Earlier helper versions multiplied absolute pressure directly.
The accumulation check uses the assumed relieving pressure. An independent transient run is needed to establish the
actual peak. Check the governing construction code for low-pressure allowances and staggered device settings.

The installed-device section in the engineering calculation report checks each credible demand against the selected
area and project piping-loss limits. It uses scenario mass flow and a fixed Darcy friction factor of 0.02.
It records the gauge set-pressure denominator and relieving density. Rated-flow installation checks, certified
valve data and local header backpressure require separate substantiation.

## Engineering limits

- Select the relieving scenario and accumulation basis from the governing project requirements; do not reuse the
  example's 10% overpressure automatically.
- Obtain fluid properties at a consistent relieving state and document their source and uncertainty.
- Check certified capacity data and the actual valve, rupture-disk, inlet-line, tailpipe, header, and flare-system
  configuration independently.
- Treat the built-in standard-orifice selection as a screening convenience; it does not select a vendor valve or
  certify a purchased device.
- Use a dynamic pressure/inventory model when the transient source, heat input, phase change, disposal-system
  interaction, or valve dynamics control the case.

## Related documentation

- [Dynamic PSV sizing example](psv_dynamic_sizing_example.md)
- [Fire and blowdown capabilities](fire_blowdown_capabilities.md)
- [Blocked-in liquid thermal expansion](blocked_in_liquid_thermal_expansion.md)
- [Safety systems documentation](README.md)
