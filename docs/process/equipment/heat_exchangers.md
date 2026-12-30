---
title: Heat Exchanger Equipment
description: Source-anchored guide to heater, cooler, two-stream heat-exchanger, sizing, and dynamic heat-transfer APIs in NeqSim.
keywords: "heat exchanger, heater, cooler, UA, duty, effectiveness, LMTD, dynamic heat exchanger, auto sizing"
---

NeqSim provides single-stream temperature or duty equipment and a two-stream heat exchanger.
This guide separates their specifications and result APIs so that a model does not accidentally
mix heater, exchanger, column-condenser, or mechanical-design semantics.

## API ownership

| Equipment | Package | Primary use |
|---|---|---|
| `Heater` | `neqsim.process.equipment.heatexchanger` | Add heat, specify an outlet temperature, or connect a heat-duty stream |
| `Cooler` | `neqsim.process.equipment.heatexchanger` | The `Heater` calculation with cooler naming and typically a lower outlet temperature |
| `HeatExchanger` | `neqsim.process.equipment.heatexchanger` | Exchange heat between exactly two process streams |
| `MultiStreamHeatExchanger2` | `neqsim.process.equipment.heatexchanger` | Exchange heat among more than two streams; see the [multi-stream guide](multistream_heat_exchanger) |
| `ReBoiler` | `neqsim.process.equipment.heatexchanger` | Apply a specified reboiler duty to one stream |
| `Condenser` | `neqsim.process.equipment.distillation` | Model a distillation-column condenser and reflux split; it is not a two-stream exchanger |

`WaterCooler`, air-cooler, steam-heater, and detailed shell-and-tube calculations have dedicated
guides under [water cooler and reboiler](water_cooler_reboiler),
[air cooler](../../wiki/air_cooler), [steam heater](../../wiki/steam_heater), and
[thermal-hydraulic design](../mechanical_design/thermal_hydraulic_design).

## Runnable two-stream quick start

The following complete Java program creates independent hot and cold inlet streams, sets a UA in
W/K, solves the exchanger, and checks the energy-transfer direction, effectiveness, and minimum
approach without writing to standard output. `getDuty()` is reported in W; use `Math.abs(...)`
when the engineering question is the transferred-duty magnitude because the sign follows the
internally selected calculation side. The documentation regression compiles and executes this
exact marked program with Java 17 source and target compatibility.

<!-- heat-exchanger-example: two-stream-quick-start -->
```java
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class HeatExchangerGuideExample {
  private HeatExchangerGuideExample() {}

  public static void main(String[] args) {
    SystemInterface gas = new SystemSrkEos(303.15, 30.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.10);
    gas.setMixingRule("classic");

    Stream hot = new Stream("hot feed", gas);
    hot.setTemperature(100.0, "C");
    hot.setFlowRate(10000.0, "kg/hr");
    hot.run();

    Stream cold = new Stream("cold feed", gas.clone());
    cold.setTemperature(20.0, "C");
    cold.setFlowRate(8000.0, "kg/hr");
    cold.run();

    HeatExchanger exchanger = new HeatExchanger("E-100", hot, cold);
    exchanger.setUAvalue(5000.0);
    exchanger.setGuessOutTemperature(70.0, "C");
    exchanger.run();

    double hotOutletC = exchanger.getOutStream(0).getTemperature("C");
    double coldOutletC = exchanger.getOutStream(1).getTemperature("C");
    double dutyKW = Math.abs(exchanger.getDuty()) / 1000.0;
    double effectiveness = exchanger.getThermalEffectiveness();
    double minimumApproachK = exchanger.getApproachTemperature();

    if (!(hotOutletC < 100.0
        && coldOutletC > 20.0
        && dutyKW > 0.0
        && Double.isFinite(effectiveness)
        && effectiveness > 0.0
        && effectiveness <= 1.0
        && Double.isFinite(minimumApproachK)
        && minimumApproachK > 0.0)) {
      throw new IllegalStateException("Unexpected heat-exchanger result");
    }
  }
}
```

`setGuessOutTemperature(...)` supplies an initial estimate; it is not an outlet specification.
The two outlets retain side indices 0 and 1 from the constructor. `getOutletStream()` returns only
side 0, so use `getOutStream(int)` or `getOutletStreams()` when both sides matter.

## Single-stream heater and cooler specifications

Use `setOutletTemperature(value, unit)` for a unit-bearing heater or cooler temperature
specification. The legacy `setOutTemperature(double)` accepts kelvin only and is deprecated.
The inherited deprecated `setOutTemperature(double, String)` delegates to the preferred
unit-bearing method.

Use `setOutletPressure(value, unit)` to specify outlet pressure. The heater and cooler reject
nonfinite or negative absolute pressure before replacing the current specification. A negative
gauge pressure is valid when its absolute pressure is nonnegative.

Other supported modes are:

- `setdT(double)` for a temperature difference in kelvin; there is no unit-bearing overload.
- `setEnergyInput(double)` or `setDuty(double)` for a duty in W. Positive duty adds enthalpy and
  negative duty removes it.
- `setEnergyStream(EnergyStream)` to use a connected energy stream as the specification.

The most recently selected temperature, duty, or energy-stream mode controls the calculation.
After `run()`, read `getDuty()` in W or `getDuty(unit)` in a supported power unit such as `"kW"`.

### Check a cooler after solving

`ProcessValidator` and the MCP `runProcess` gate screen a standard `Cooler` that rejects heat.
The following findings are warnings. Neither changes the solved duty or assigns a utility.

* `COOLER_NEEDS_COLD_UTILITY` flags an outlet below 20 °C when the cooling supply
  temperature is unknown. To screen against a site reference in Java, call
  `validator.setCoolingSupplyReferenceK(298.15)` for 25 °C water or use 303.15 K for
  30 °C air. At an ethane condenser outlet of 8 °C, check that an actual sink below
  8 °C is available with sufficient approach margin. A cascade can provide that sink.
* `COOLER_CRITICAL_REGION` checks a pure fluid whose gas mass fraction drops by more
  than 0.001. A bubble-point calculation on a copy at outlet pressure detects
  saturation within 5 K of the critical temperature even if the outlet is subcooled.
  At or above critical pressure the warning instead identifies the absence of a
  saturation boundary. A failed flash or a mixture gives no saturation estimate.

The assumed-supply warning is suppressed for a specified supply temperature, a typed
utility bus with a supply temperature or an active dynamic cooling model. Dedicated
air and water coolers have their own models. A supplied temperature still needs a
terminal-approach check. The [thermal utility network](../thermal_utility_quality)
and the priced utility screen in `runOptimization` retain their own feasibility rules.

### Cooler control policy and utility loss

`Cooler.configureDynamicTemperatureControl(...)` configures the native dynamic NTU model,
actuator lag and thermal lag. Enable transient dispatch with `setCalculateSteadyState(false)`.
An attached controller requests the embedded cooling-utility opening; it does not create a
utility stream or an external valve in the material topology.

`getDynamicTemperatureControlConfiguration()` returns the complete versioned policy;
`applyDynamicTemperatureControlConfiguration(Map)` validates it atomically before applying it.
The policy carries design flow, NTU, cooling-medium temperature, design opening, both time
constants and utility availability. Applying it preserves actual opening, outlet temperature,
flow and calculation identifiers. Dispatch mode remains a separate equipment setting and must
be checked when crediting dynamic control.

`setCoolingUtilityAvailabilityFraction(value)` accepts a finite fraction from zero to one.
It scales the native heat-transfer NTU while the controller and actuator continue responding.
At zero availability the dynamic model removes no heat; it does not impose an outlet
temperature. `setDynamicCoolingUtilityAvailable(boolean)` provides the corresponding binary
fault input. Existing serialized coolers retain full utility availability. These inputs model
available heat-transfer capacity; they do not qualify a cooling-water hydraulic network.

### Repeated steady-state execution

For `Heater` and the inherited steady-state `Cooler` calculation, optimized execution tracks
local specification selection, temperature difference and temperature/pressure units as well as
the existing inlet and numeric setpoint checks. Changing 300 K to 300 C, or 40 bara to 40 barg,
requires recalculation even though the stored numeric value is unchanged. Repeating an unchanged
local specification can retain the accepted result.

Connected energy specifications (including `EnergyBus`) and the `"out stream"` specification are
conservatively recalculated: their mutable external inputs are not represented by the cached
result duty. Disconnecting an accepted energy specification also invalidates acceptance.
The local acceptance metadata is transient, so a deserialized or deep-copied unit must complete
a calculation before it can be considered clean. A failed calculation does not accept new inputs.

This is an input-invalidation correction, not a general fluid-state cache or a performance
qualification. It does not alter flash equations, unit conversion, duty signs, low-flow threshold
ownership, ProcessModel convergence, or transient cooler physics. In particular, it does not
authorize suppressing ProcessModel's automatic-threshold reset/reapply behavior.

## Recuperators and cold-separator feedback

A gas–gas exchanger whose cold inlet comes from a downstream chiller and separator forms a
feedback loop even though there is no material recycle to the feed. `ProcessSystem` detects
this cyclic material-stream topology when no explicit `Recycle` unit is present and iterates complete
sequential passes until outlet temperatures, pressures, enthalpies, and component flows stabilize.
The optimized, parallel, dataflow, hybrid, and sequential entry points use this convergence path.

This prevents a downstream cooler or separator retaining a construction-time feed flow after
its inlet has been updated. Check total and component balances across each unit and across the
whole flowsheet. Condensation changes phase flow rates, but cannot change the total mass or
component flows across a cooler. An implicit loop that fails to converge within 100 passes throws
an exception; use an explicit `Recycle` when configurable tolerances or acceleration are needed.
Single-step execution intentionally returns a partial iteration.

## Two-stream exchanger specifications

### UA mode

`setUAvalue(double)` stores UA in W/K. In this mode, give a reasonable initial outlet estimate
with `setGuessOutTemperature(value, unit)` and solve the exchanger. Read the retained setting with
`getUAvalue()`.

For a counter-current exchanger,

$$Q=UA\Delta T_{\mathrm{lm}}$$

with

$$\Delta T_{\mathrm{lm}}=\frac{\Delta T_1-\Delta T_2}{\ln(\Delta T_1/\Delta T_2)}$$

where $\Delta T_1=T_{h,in}-T_{c,out}$ and $\Delta T_2=T_{h,out}-T_{c,in}$. The public exchanger
API does not expose `getLMTD()` or `getNTU()`. `getSizingReport()` includes the calculated LMTD;
`getThermalEffectiveness()` returns the solved effectiveness. The array-valued `getEffectiveness()`
and `getNtu()` methods belong to `FoulingScreeningResult`, not to `HeatExchanger` itself.

### Condensation, evaporation and varying heat capacity

UA mode uses two methods and selects one in every steady run:

- **Effectiveness-NTU**, when both streams have a nearly constant heat capacity. Each stream then has one mean
  heat-capacity rate between its inlet temperature and the inlet temperature of the other stream.
- **Zones**, when a stream changes its amount of gas, or when its heat capacity at one of these two temperatures
  differs by more than 5 % from the mean.

The zone method first calculates the temperature of each stream as a function of transferred heat, with TP flashes at
the inlet pressure. It adds points where the curve bends, such as at a dew point. It then finds the duty where

$$UA=\sum_i \frac{\Delta Q_i}{\Delta T_{\mathrm{lm},i}}$$

over all zones $i$. UA is therefore the total over the whole exchanger, with the same overall coefficient U in the
desuperheating, condensing and subcooling parts. UA from the four terminal temperatures alone
(`getEndPointUA()`) is a different number for a condenser. The sum becomes infinite when the two curves touch, so the
streams cannot cross inside the exchanger, however large UA is.

`isZoneMethodUsed()` tells which method gave the last duty. `getTemperatureProfile()` returns the heat and both
temperatures along the exchanger, for example for a heat-curve figure, together with the smallest temperature
difference and its position. `getMinimumInternalTemperatureDifference()` gives only the smallest difference in K. Both
also work for a specified approach, outlet temperature or effectiveness. A specified outlet or effectiveness can make
the streams cross, and a negative difference then shows it. `toJson()` contains
`minimumInternalTemperatureDifference` when `isTemperatureProfileStored()` is true. That is so for zones and for a
specified approach or outlet.

If a heat curve cannot be calculated, the exchanger keeps the effectiveness-NTU duty, logs a warning and returns false
from `solved()`. MCP `runProcess` then lists it under `unsolvedUnits`.

Limits: pressure is constant at the inlet value along each stream. Every flow arrangement except
`"concentric tube paralellflow"` is treated as counter-current, as in the effectiveness-NTU method. `foulingScreening`
always assumes constant heat capacities.

### Estimating UA from measured temperatures

Four terminal temperatures determine the LMTD, but do not determine UA without the transferred
duty. Obtain duty from a known flow rate and the inlet-to-outlet specific enthalpy change on one
side; check agreement with the other side. For ideal counter-current flow, effective UA in W/K is
$UA=|Q|/\Delta T_{\mathrm{lm}}$ with $Q$ in W. For a shell-and-tube arrangement requiring an
LMTD correction factor $F$, use $UA=|Q|/(F\Delta T_{\mathrm{lm}})$.

Both terminal temperature differences must be positive. When they are equal, their common value
is the LMTD; avoid evaluating the logarithmic expression as zero divided by zero. For condensing
or evaporating mixtures, use enthalpy changes rather than a constant heat-capacity approximation,
and check the internal temperature profile for a pinch. This terminal-temperature estimate is an
effective UA; it does not separately determine U and area. In UA mode, `getUAvalue()` returns the
specified UA rather than a fit to independently measured temperatures.

### Approach temperature

`setDeltaT(value)` (`deltaT` in process JSON) specifies the smallest temperature difference between the streams, in K.
The exchanger calculates the duty, both outlets and UA:

1. Each outlet can at best come within the approach of the other inlet. The heat to this limit is calculated for both
   streams, and the smaller heat is the largest possible duty.
2. With condensation, evaporation or parallel flow the streams can be closest somewhere else. The duty is then reduced
   until the smallest difference anywhere is the approach.

For example, 40 t/h n-decane at 140 °C against 50 t/h n-heptane at 30 °C with an approach of 10 K gives outlets of 40
and 110 °C. A negative approach throws an `IllegalArgumentException`. If the inlets are closer to each other than the
approach, no heat is transferred and `solved()` is false. This is not an exception, because a recycle loop can start
with equal temperatures.

### Fixed outlet temperature

To pin one exchanger side, first call `setOutStreamSpecificationNumber(0)` or
`setOutStreamSpecificationNumber(1)`, then call `setOutTemperature(value, unit)`. The selected
side is flashed to that temperature at its inlet pressure and the other side is energy-balanced.
The pinned outlet's enthalpy and entropy are initialized after its TP flash, before its enthalpy
change is used to solve the opposite outlet. Published caloric properties therefore describe
the new outlet state, including on repeated runs with a changed temperature pin.
This unit-bearing overload exists on `HeatExchanger`; do not confuse it with the heater API.

`getDuty()` uses the same convention as UA mode: it reports stream 1's enthalpy-rate change
(`outStream[1] - inStream[1]`) in W. The result is non-zero after a successful fixed-outlet
solve. Its sign therefore depends on constructor ordering: positive when stream 1 gains enthalpy
and negative when stream 1 loses enthalpy. Use `Math.abs(getDuty())` only when the magnitude is
intended, and retain independent hot- and cold-side balance checks.
`HeatExchangerSpecifiedOutletDutyTest` pins both stream orderings. The approach specification uses the same sign.

### UA and impossible temperatures for a specified outlet or approach

After a run with a specified outlet or approach, `getUAvalue()` returns the UA that belongs to the result, as the sum
over zones described above. The mechanical design uses it for the area. A UA set by the caller is replaced.

A specified outlet can be impossible: colder than the cold inlet, hotter than the hot inlet, or with a cross inside.
No UA can give such a result, so `getUAvalue()` is then NaN, and `toJson()` leaves `UAvalue` out.
`getInfeasibilityReason()` explains the problem in one sentence and is empty when none is found.
`ProcessValidator` reports it as an error, and MCP `runProcess` fails the quality gate with `HX_TEMPERATURE_CROSS`.
With a specified effectiveness only the outlets are checked. Use `getMinimumInternalTemperatureDifference()` there.

### Results and checks

After a successful run, inspect:

- `getOutStream(0)` and `getOutStream(1)` for outlet states;
- `getDuty()` for transferred duty in W;
- `getThermalEffectiveness()` for the dimensionless solved effectiveness;
- `getInfeasibilityReason()` for streams that cross; it must be empty;
- `getApproachTemperature()` for the current minimum approach at the ends in K;
- `getMinimumInternalTemperatureDifference()` for the smallest difference anywhere in the exchanger in K;
- `getHotColdDutyBalance()` as the exchanger's internal balance diagnostic; and
- `getSizingReport()` or `toJson()` for reporting.

Always confirm hot- and cold-side energy changes independently when using results for design or
optimization. A converged process calculation is not a mechanical guarantee.

## Dynamic model

The dynamic wall model is opt-in. Configure `setDynamicModelEnabled(true)`, a positive wall mass
with `setWallMass(...)`, wall heat capacity with `setWallCp(...)`, heat-transfer area with
`setHeatTransferArea(...)`, and shell/tube heat-transfer coefficients with
`setShellSideHtc(...)` and `setTubeSideHtc(...)`. Advance it with
`runTransient(double dt, UUID id)`, where `dt` is seconds. The no-argument `runTransient()` call
shown in older examples is not a `HeatExchanger` API.

### Zero-flow utility isolation

An enabled dynamic exchanger accepts exactly zero inlet mass flow on one side only when that side
has a positive nominal fluid holdup. Set the connected inlet stream to `0.0 kg/sec` and run the
stream before advancing the exchanger. The corresponding outlet remains at zero mass flow, its
advective boundary-energy term is zero, and the retained fluid node continues exchanging heat
with the wall and the other side. With both sides isolated and both holdups positive, the implicit
model redistributes stored heat while conserving the combined fluid-plus-wall thermal inventory.

A negative or nonfinite flow is invalid. Zero flow with zero nominal holdup is also rejected before
the exchanger clock or thermal state is published because that combination has neither an
advective nor an inventory basis. Use `getLastThermalBalance()` to inspect boundary energy and the
first-law residual after every accepted interval, and retain snapshot/restart checks when utility
loss is credited in a dynamic study.

This zero-flow contract represents thermal isolation of a declared retained inventory. It does not
model utility-header pressure decay, draining or refill, natural circulation, boiling/condensation,
ambient heat loss, valve hydraulics, or vendor-specific geometry. Add those boundaries explicitly
when they affect the study.

Use a `ProcessSystem` transient workflow when the exchanger is coupled to upstream equipment,
controllers, or recycles; see [dynamic simulation](../dynamic-simulation).

## Auto-sizing and mechanical design

Call `autoSize(safetyFactor)` only after the exchanger has two connected streams and a solved
operating point. The safety factor multiplies the absolute calculated duty. Then inspect
`isAutoSized()` and `getSizingReport()`.

Detailed candidate geometry belongs to `HeatExchangerMechanicalDesign`:

1. Obtain it with `exchanger.getMechanicalDesign()`.
2. Call `calcDesign()` after the process-side duty and temperatures are available.
3. Iterate `getSizingResults()`.
4. Read `HeatExchangerSizingResult.getRequiredArea()`, `getRequiredUA()`,
   `getEstimatedPressureDrop()`, and the other typed result getters.

There is no `HeatExchangerSizingResult.getArea()` method. The calculations are screening and
sizing support; accountable TEMA, materials, vibration, relief, fabrication, and code compliance
remain engineering-review tasks. See the [mechanical-design guide](../../wiki/heat_exchanger_mechanical_design),
[two-phase heat-transfer guide](../mechanical_design/two_phase_heat_transfer), and
[design framework](../DESIGN_FRAMEWORK).

## Condenser and reboiler boundary

`neqsim.process.equipment.distillation.Condenser` is a column-tray component constructed with a
name and configured through condenser/reflux APIs such as `setTotalCondenser(...)` and
`setRefluxRatio(...)`. It does not accept a vapor stream in its constructor and does not provide
heater-style `setOutTemperature(...)`, `setDewPointTemperature(...)`, or `setSubCooling(...)`
methods. Use the owning distillation-column workflow rather than treating it as a stand-alone
cooler.

`ReBoiler` is a simpler two-port unit. `setReboilerDuty(double)` accepts W and adds that enthalpy
to its inlet during `run()`; it does not perform a full column-equilibrium reboiler design.

## Related documentation

- [Multi-stream heat exchanger](multistream_heat_exchanger)
- [Water cooler and reboiler](water_cooler_reboiler)
- [Thermal-hydraulic design](../mechanical_design/thermal_hydraulic_design)
- [Two-phase heat transfer](../mechanical_design/two_phase_heat_transfer)
- [Heat-exchanger mechanical design](../../wiki/heat_exchanger_mechanical_design)
- [Process package](../)

## Reference water and seawater utilities

Use the [reference cooling-water guide](reference_cooling_water) for IAPWS-IF97
fresh-water and fixed-salinity seawater streams, `WaterCooler` utility demand,
`CoolingWaterSystem` supply flow and property-validity limits. The utility-side
model does not replace the process-side EOS or transport package.
