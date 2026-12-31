---
title: Pumps
description: Simulate liquid pumps, vendor curves, NPSH, and API 610 mechanical-design screening.
---

NeqSim's `Pump` models a liquid pump from a process inlet stream. Use either a specified
discharge pressure and isentropic efficiency, a vendor head/efficiency curve, or a specified
discharge temperature. `PumpMechanicalDesign` adds preliminary mechanical-design calculations
and an auditable API 610 screening result.

## Packages

| Class | Package | Purpose |
| --- | --- | --- |
| `Pump` | `neqsim.process.equipment.pump` | Steady-state and transient process calculation |
| `PumpChartInterface` | `neqsim.process.equipment.pump` | Vendor head, efficiency, and NPSHr curves |
| `PumpMechanicalDesign` | `neqsim.process.mechanicaldesign.pump` | Preliminary sizing and design outputs |
| `PumpApi610DesignCalculator` | `neqsim.process.mechanicaldesign.pump` | Structured API 610 screening checks |

## Calculation modes

### Specified discharge pressure

Set the discharge pressure and isentropic efficiency before calling `run()`:

```java
pump.setOutletPressure(15.0, "bara");
pump.setIsentropicEfficiency(0.78);
pump.run();
```

The absorbed shaft power is the isentropic work divided by the specified efficiency:

$$
P = \frac{\dot m\left[\left(h_{2s}-h_1\right)-\left(v_{EOS}-v\right)\left(P_2-P_1\right)\right]}{\eta_s}
$$

Here $P$ is shaft power, $\dot m$ is mass flow, $h_1$ is inlet specific enthalpy,
$h_{2s}$ is the isentropic discharge enthalpy, and $\eta_s$ is isentropic efficiency.
$P_1$ and $P_2$ are the inlet and outlet pressures. $v$ is the specific volume behind the
reported inlet density, and $v_{EOS}$ is the volume of the equation of state before the
volume correction.

The last term is needed because the enthalpy contains the uncorrected volume. SRK gives water a
volume that is 32 % too large, and without the term the power would be 32 % too high. The term is zero
for models without a volume correction. The compressibility of the fluid is included, which
matters for light liquids such as ethane and CO2.

Power for 50 t/h with efficiency 0.75. The reference is CoolProp:

| Liquid | Pressure (bara) | Inlet (°C) | Reference (kW) | SRK (kW) | PR (kW) | SRK-CPA (kW) |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Water | 5 to 100 | 25 | 176.0 | 175.5 | 178.5 | 176.5 |
| n-Decane | 5 to 100 | 25 | 241.0 | 233.6 | 241.3 | 246.8 |
| n-Heptane | 5 to 100 | 25 | 257.4 | 251.6 | 260.1 | 257.6 |
| Propane | 15 to 100 | 25 | 314.0 | 319.6 | 321.3 | 307.7 |
| CO2 | 60 to 200 | 5 | 276.4 | 293.0 | 288.6 | 312.6 |
| Ethane | 40 to 200 | 10 | 734.0 | 782.0 | 777.3 | 808.3 |

The power can not be better than the reported density. Compare `getDensity("kg/m3")` with a
known value first. For example, SRK gives methanol 961 kg/m³ and not 787 kg/m³, so its pump power is
18 % too low. SRK-CPA is within 1 %.

`pump.setCalculateAsCompressor(false)` selects the simpler
$P = \dot m\,v\,(P_2-P_1)/\eta_s$ with the inlet volume. It gives almost the same power for water and
oil, but is 9 % higher for ethane in the case above.

The outlet enthalpy is the inlet enthalpy plus the shaft power, so the energy balance closes.
Because the enthalpy contains the uncorrected volume, the calculated outlet temperature is too low
when that volume is far from the reported one. For the cases above with SRK it is 0.4 °C too low for water,
1.8 °C for n-decane and 2.5 °C for methanol. With an efficiency near 1 the outlet can become slightly colder than
the inlet. Use SRK-CPA when the temperature rise matters.

The efficiency is a fraction, above 0 and at most 1. Any other value stops the run with an error,
so 75 % must be given as 0.75. `ESPPump` accepts the existing fraction or percent convention for pump efficiency.
Its **gas separator efficiency** is always a finite fraction from 0 to 1.

For an ESP, the pressure-rise screening relation is $\Delta p=\rho_L g H_{\mathrm{degraded}}$.
For coexisting oil and aqueous liquids, $\rho_L=\sum_i m_i/\sum_i(m_i/\rho_i)$ (mass over corrected
liquid volume, using reported phase densities). Gas is excluded from this density because the existing
GVF degradation model accounts for free gas separately. A gas-only inlet cannot lift liquid, even
with an idealized separator. `getLiquidDensityForHead()` and the optional pump result field
`liquidDensityForHead` expose the actual density used in kg/m³; no value is reported when stalled.
This is a homogeneous-liquid head model, not a vendor-qualified multiphase ESP map.

The model is for liquid. In process JSON, a pump with more than 1 vol% gas at the inlet gives a warning.
`getInletGasVolumeFraction()` returns the value.

When the shaft power is given instead of the outlet pressure, the same work equation is solved for the
pressure. Two pumps with the same duty therefore agree, whichever of the two is specified.

### Vendor performance curves

Supply one row per speed to `PumpChartInterface.setCurves(...)`. Flow is in m³/h,
efficiency is supplied in percent, and the head unit is set separately. The NPSHr array must
have the same speed/flow layout.

```java
double[] speed = new double[] { 1000.0 };
double[][] flow = new double[][] { { 50.0, 75.0, 100.0, 125.0, 150.0 } };
double[][] head = new double[][] { { 120.0, 115.0, 105.0, 90.0, 70.0 } };
double[][] efficiency = new double[][] { { 65.0, 75.0, 82.0, 78.0, 68.0 } };
double[][] npshRequired = new double[][] { { 2.0, 2.4, 3.0, 4.0, 5.5 } };

pump.getPumpChart().setCurves(new double[] {}, speed, flow, head, efficiency);
pump.getPumpChart().setHeadUnit("meter");
pump.getPumpChart().setNPSHCurve(npshRequired);
pump.setSpeed(1000.0);
pump.run();
```

Do not use `setHeadCurve`, `setEfficiencyCurve`, or `setNPSHRequiredCurve`; those convenience
methods are not part of the current `Pump` API.

For a manufacturer polynomial, pass a `PumpReferenceCurve.polynomial(...)` to
`pump.getPumpChart().setReferenceCurve(...)` on the default fan-law chart. Coefficients
are ordered **constant term first** in actual reference flow (m³/h). Enter head in the
configured chart unit, exactly one of efficiency (%) or shaft power (W), and optional
NPSHr (m). For a single tabulated speed line, `PumpReferenceCurve.table(...)` preserves the
knots and linearly interpolates between them. Both representations warn and use the nearest
endpoint outside the reference-flow range by default. To continue head above the maximum
flow, install the curve returned by `withHighFlowTangent()`. It uses the polynomial
derivative or the slope of the last table segment at reference speed. The remaining
series retain their endpoint values before affinity scaling. A negative extrapolated head
acts as an isenthalpic flow resistance with zero shaft power. This extrapolation is a
screening assumption outside the vendor data. A network edge exposes the final range
check with `isPumpOutsideReferenceCurve()`. Low efficiency below the best-efficiency
flow reports `LOW_EFFICIENCY` when the head curve has a stable slope.

For a fixed impeller and speed ratio $r=N/N_0$, evaluate the reference curves at $Q/r$.
Multiply head and NPSHr by $r^2$. Efficiency at the equivalent flow is independent of speed.
Shaft power scales as $r^3\rho/\rho_0$. The density supplied with a power curve is the test
liquid density in kg/m³. It determines efficiency from the measured head and power.
The chart's optional head-density and viscosity corrections are separate settings.
Supply a separate curve for each impeller diameter or trim.

For example, the synthetic coefficient array `{200, -0.010, 2e-5, -3e-8, 5e-12}`
describes a fourth-degree head curve at 1500 rpm. A flow of 1066.4 m³/h at 1200 rpm
uses the 1333 m³/h reference point and 0.64 of its head. The chart also accepts a
final integer degree argument to `setCurves(..., degree)` for a least-squares fit of
head, efficiency, and subsequently supplied NPSHr. The default degree is two.
At least $d+1$ distinct reduced flows are required for degree $d$. With
fitted input, the speed array selects the leading rows and each flow row selects
the corresponding head and efficiency points. Larger manufacturer tables can
therefore be reused for a subset of speeds.
`getShutoffHead(rpm)` returns head in the configured unit before fluid corrections.
For explicit vendor data it returns NaN when zero flow is outside the stated domain.
For a fitted chart it evaluates the zero-flow intercept. Below the first measured positive
flow, the curve joins that intercept to the fitted first-point head with a quadratic in
flow, bounded by the two endpoint heads. The chart warns on first use of this estimated
region. A measured zero-flow point removes the need for the extension. A positive-flow
pump run requires positive finite operating efficiency before the energy balance can be solved.

The default `PumpChart` evaluates operating status in the same reduced-flow coordinate
($Q/N$) as its head and efficiency curves. The positive-head-slope check, high-flow
boundary and best-efficiency-point comparison therefore follow the requested speed,
not the reference-speed absolute flow. `checkSurge1(flow, head)` retains its legacy
reference-speed interpretation; use `checkSurge2(flow, speed)` for a speed-specific check.
These are curve-based diagnostics: the `SURGE` and `STONEWALL` labels are heuristics,
not measured stability limits or an OEM-approved operating envelope. They neither
prohibit speed extrapolation nor replace minimum stable flow, NPSH or driver constraints.
This reduced-curve behavior does not change the alternative spline-map implementation.
`PumpOperatingStatusTest` checks synthetic speed similarity, and
`NetworkPumpOperatingStatusTest` exercises migration and restoration on one canonical
network with mass balance, head, power and host-power checks.

The alternative `PumpChartAlternativeMapLookupExtrapolate` uses a different formalism:
efficiency is interpolated between speed curves at the **same absolute flow**, and outside
the supplied speed range it uses the nearest curve's efficiency without flow scaling.
Its speed-aware BEP and `OPTIMAL` diagnostic therefore scan that requested-speed efficiency
surface, not an affinity-scaled first-curve BEP. The no-speed BEP remains the first supplied
curve's reference diagnostic. Both use the existing bounded 51-point scan over the global
tabulated flow range; the result is approximate and can include extrapolation from individual
curves with narrower ranges. It is not an exact maximum or a qualified operating boundary.
The scan is recomputed so replacing curves, adding curves or editing the existing mutable
curve data cannot reuse a stale BEP. Head/efficiency interpolation, viscosity/NPSH formulas
and the existing global-flow `SURGE`/`STONEWALL` heuristics are unchanged.
`PumpChartAlternativeMapLookupExtrapolateTest` covers non-affine speed slices and curve
updates; `NetworkPumpOperatingStatusTest` checks same-graph migration and restoration for
both chart formalisms. Neither test establishes vendor-map or speed-range qualification.

The alternative-map network regression uses pure water (SRK, classic mixing, 298.15 K,
5 bara suction) and two synthetic speed curves with linear head and non-affine efficiency
peaks. These asserted points retain the same pump and host; returning to the first point
restores pressure and shaft power. Head is in metres and flow is actual inlet volume.

| Speed (rpm) | Flow (m3/hr) | Head (m) | Diagnostic |
| --- | --- | --- | --- |
| 1000 | 40 | 160 | OPTIMAL |
| 2000 | 40 | 360 | NORMAL |
| 2000 | 60 | 340 | OPTIMAL |
| 1500 | 50 | 250 | OPTIMAL |

The test also checks mass balance, positive pressure/work, finite outlet temperature,
hydraulic work divided by efficiency, and equality of edge demand and host shaft power.
These are analytical/same-model consistency checks, not independent pump performance data.

### Specified discharge temperature

Calling `setOutletTemperature(...)` selects the fixed-temperature mode. NeqSim performs a TP
flash at the specified discharge temperature and pressure and back-calculates power from the
inlet/outlet enthalpy difference. This mode represents a measured or externally specified
discharge state; it does not evaluate a vendor performance curve.

```java
pump.setOutletPressure(15.0, "bara");
pump.setOutletTemperature(35.0, "C");
pump.run();
```

`setOutTemperature(double)` is deprecated. Use `setOutletTemperature(double)` for kelvin or
`setOutletTemperature(double, String)` for an explicit unit.

## Numerical bypass versus stable operating flow

`Pump.setMinimumFlow(double)` sets a numerical low-flow bypass threshold in **kg/hr**,
consistent with the process-equipment base contract. Below that threshold the standalone
pump is inactive and reports zero shaft work; this is not a physical operating point or
a minimum-flow recirculation model. The explicit-unit overload inherited from the base
class may be used when configuring the threshold in another supported mass-flow unit.

In a canonical `LoopedPipeNetwork`, `NetworkPipe.setPumpMinimumFlowKgS` is a separate
minimum stable operating limit in **kg/s**. It produces an operating-limit residual,
not a bypass command. Network evaluation preserves the backing pump's numerical
threshold and rejects bypassed positive-flow results rather than accepting zero-power
pressure rise. A stable-limit violation requires an explicit operating constraint even
when the network converges. See the [SURF network guide](../../fielddevelopment/SURF_NETWORK_INTEGRATION.md)
and `NetworkPumpMinimumFlowTest` for tested limit, bypass and recovery behavior.

## NPSH screening

`getNPSHAvailable()` returns metres of liquid head. It clones the inlet fluid, calculates its
bubble-point pressure at the inlet temperature, and evaluates the pressure head. The current
implementation assumes zero velocity-head contribution and expects static elevation effects to
already be represented in the suction system:

$$
NPSH_A = \frac{P_s-P_v}{\rho g}
$$

where $P_s$ is absolute suction pressure, $P_v$ is bubble-point pressure, $\rho$ is inlet-fluid
density, and $g$ is gravitational acceleration. A failed bubble-point calculation returns
`Double.NaN`; it is not interpreted as a large safe margin.

`getNPSHRequired()` returns the interpolated vendor NPSHr when a chart is present. Without a
vendor NPSHr curve it returns a coarse flow-based screening estimate. Treat that fallback as a
data gap, not as vendor qualification.

```java
double npshAvailableM = pump.getNPSHAvailable();
double npshRequiredM = pump.getNPSHRequired();
pump.setCheckNPSH(true);
pump.setNPSHMargin(1.15);
boolean cavitationRisk = pump.isCavitating();
```

The getter methods do not accept unit strings; both values are returned in metres.

The suction pressure is that of the inlet stream. `setSuctionLiquidHeight(height)` adds the height of the liquid level
above the pump in metres, and `setSuctionLinePressureDrop(drop)` subtracts the loss in the suction line in bar. Both are
zero by default. Avoid counting elevation or losses twice when modelling a suction pipe. These inputs can affect power when the optional cavitation curve is active.

`getSuctionMarginMessage()` describes a margin that is negative or unknown, also when `setCheckNPSH` is off, and returns
`null` when the suction head is sufficient. `ProcessValidator` uses it for all pumps with liquid at the inlet, and
`runProcess` shows it in `warnings` and in the quality gate. The numbers are also in
`operatingReport.equipment.<pump>.suctionCheck` when `includeOperatingReport` is `true`.

## Cavitation effects on delivered head and efficiency

By default the NPSH check only reports risk. To model degradation, supply an NPSH3 curve
on the pump chart and relative performance data on the pump. Each row gives NPSHa/NPSH3,
the fraction of unaffected head and the fraction of unaffected efficiency at the same duty.
The numbers below are illustrative. Replace them with measured values for your pump.

```java
pump.setCavitationCurve(new double[][] {
    {0.4, 0.50, 0.60}, {0.8, 0.85, 0.90}, {1.0, 0.97, 0.98}, {1.2, 1.0, 1.0}
});
pump.run();
```

The example gives 3% head loss at NPSH3. The efficiency loss is a separate input.
The model interpolates linearly between rows and holds the endpoint values outside the table.
Below the measured range this cannot predict loss of prime. Use strictly increasing ratios,
positive nondecreasing factors and a final pair of unit factors. Pass `null` to disable.

For positive chart head, the correction scales pressure rise and changes shaft power by
the head factor divided by the efficiency factor. Missing NPSH3 or unavailable suction head
raises an error. The alarm margin has no effect on the correction. In a transient run the
pump evaluates the curve at the current shaft speed and suction conditions each step.
This assumes instantaneous recovery and does not resolve vapour dynamics or pipe inertia.
See `PumpCavitationTest` for steady delivery against backpressure and a flow-controlled drawdown.

## API 610 mechanical-design screening

`PumpMechanicalDesign` combines the simulated duty with purchaser inputs and vendor curve data.
Its `PumpApi610DesignCalculator` reports each check as `PASS`, `WARNING`, `FAIL`, or
`NOT_EVALUATED`, and combines them into `PASS`, `PASS_WITH_WARNINGS`, `FAIL`, or
`NOT_EVALUATED`.

The screen covers:

- rated flow relative to vendor BEP, rated-point region, POR, and AOR;
- NPSHa/NPSHr head and ratio margins;
- maximum suction pressure, shutoff head, furnished casing MAWP, and preliminary hydrotest pressure;
- absorbed power, driver margin, and selection from configured driver ratings;
- head rise to shutoff when vendor or purchaser evidence is available;
- ISO 281 basic rating life when rolling-element bearing loads are supplied; and
- optional shaft-deflection, critical-speed, nozzle-load, and vibration evidence.

Missing purchaser or vendor values remain `NOT_EVALUATED`. NeqSim does not certify casing,
rotor, bearing, nozzle, seal, baseplate, material, inspection, or test compliance. Use the
purchased standard edition, project specification, and vendor documentation for final design.

## Complete Java example

This Java 17 example runs a single-phase liquid pump with a vendor curve, checks NPSH, performs
the API 610 screen, and exports the structured mechanical-design response. The inlet uses
n-hexane so the actual-volume flow conversion is based on one stable liquid phase at the stated
temperature and pressure. The example is silent and returns four finite, positive operating
metrics so the published source can be executed as a documentation contract.

<!-- pump-example: api-610-screen -->
```java
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.pump.PumpApi610DesignCalculator;
import neqsim.process.mechanicaldesign.pump.PumpMechanicalDesign;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class PumpDesignExample {
  private PumpDesignExample() {}

  public static double[] run() {
    SystemInterface fluid = new SystemSrkEos(298.15, 5.0);
    fluid.addComponent("n-hexane", 1.0);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("pump feed", fluid);
    feed.setFlowRate(100.0, "m3/hr");
    feed.run();

    Pump pump = new Pump("P-100", feed);
    double[] speed = new double[] { 1000.0 };
    double[][] flow = new double[][] { { 50.0, 75.0, 100.0, 125.0, 150.0 } };
    double[][] head = new double[][] { { 120.0, 115.0, 105.0, 90.0, 70.0 } };
    double[][] efficiency = new double[][] { { 65.0, 75.0, 82.0, 78.0, 68.0 } };
    double[][] npshRequired = new double[][] { { 2.0, 2.4, 3.0, 4.0, 5.5 } };

    pump.getPumpChart().setCurves(new double[] {}, speed, flow, head, efficiency);
    pump.getPumpChart().setHeadUnit("meter");
    pump.getPumpChart().setNPSHCurve(npshRequired);
    pump.setSpeed(1000.0);
    pump.setCheckNPSH(true);
    pump.setNPSHMargin(1.15);
    pump.run();

    double powerKw = pump.getPower("kW");
    double vendorHeadM = pump.getPumpChart().getHead(feed.getFlowRate("m3/hr"), pump.getSpeed());
    double npshAvailableM = pump.getNPSHAvailable();
    double npshRequiredM = pump.getNPSHRequired();

    PumpMechanicalDesign design = pump.getMechanicalDesign();
    design.setApi610PumpType(PumpApi610DesignCalculator.Api610PumpType.OH2);
    design.setMaximumSuctionPressure(8.0);
    design.setFurnishedCasingMawp(25.0);
    design.calcDesign();

    PumpApi610DesignCalculator assessment = design.getApi610Assessment();
    PumpApi610DesignCalculator.AssessmentStatus status = assessment.getAssessmentStatus();
    String responseJson = design.getResponse().toJson();

    double[] metrics = {powerKw, vendorHeadM, npshAvailableM, npshRequiredM};
    for (double value : metrics) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalStateException("Pump metric is not finite and positive");
      }
    }
    if (status == null || responseJson == null || responseJson.trim().isEmpty()) {
      throw new IllegalStateException("API 610 screening result is incomplete");
    }
    return metrics;
  }

  public static void main(String[] args) {
    run();
  }
}
```

## Interpreting results

| Result | Interpretation |
| --- | --- |
| `pump.getPower("kW")` | Absorbed shaft power calculated by the process model |
| `pump.getPumpChart().getHead(flow, speed)` | Vendor-curve head in the configured head unit |
| `pump.getNPSHAvailable()` | Process-side NPSHa in metres, or `NaN` if unavailable |
| `pump.getNPSHRequired()` | Fitted vendor-curve value or coarse fallback estimate in metres |
| `assessment.getOperatingRegion()` | Rated-point classification relative to vendor BEP |
| `assessment.getSelectedDriverPowerKw()` | First configured rating meeting the required driver power |
| `assessment.getRequiredCasingPressureBara()` | Screening casing-pressure requirement in bara |
| `assessment.getChecks()` | Immutable list of individual checks and missing-evidence findings |

## Limitations

- The process model is a one-dimensional steady-state equipment calculation; it does not resolve
  internal impeller or volute CFD.
- Vendor curves govern realistic head, efficiency, NPSHr, runout, and shutoff behaviour.
- Set actual-volume flow only for a fluid with an established phase state. A multiphase or
  unflashed fluid can change density after the flow conversion and move the operating point.
- `setCurves` and `setNPSHCurve` fit reduced polynomial curves; evaluated values can differ
  slightly from individual tabulated points.
- The fallback NPSHr correlation is only a preliminary screen.
- The mechanical-design calculation provides screening dimensions and evidence status, not a
  certificate of conformity or accountable design approval.
- Positive-displacement pumps require equipment and standards models appropriate to their type;
  this page describes the centrifugal `Pump` implementation.

## Related documentation

- [Equipment index](index.md)
- [Mechanical design](../mechanical_design.md)
- [Compressors](compressors.md)
- [Separators](separators.md)
