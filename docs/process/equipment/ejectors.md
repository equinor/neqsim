---
title: Ejector Equipment
description: Source-backed ejector setup, results, sizing diagnostics, and engineering limits.
---

NeqSim's `Ejector` mixes a high-pressure motive stream with a lower-pressure suction
stream and flashes the combined stream to a specified discharge pressure. Use it for
screening and process integration, then qualify the selected geometry and operating
envelope against vendor data and accountable engineering review.

## Model and input contract

The current implementation performs one quasi-one-dimensional energy, momentum, and
diffuser-recovery calculation. Although ejector literature distinguishes
constant-pressure mixing (CPM) and constant-area mixing (CAM), the public `Ejector` API
does not expose a CPM/CAM model selector. Do not describe a run as a selected CPM or CAM
calculation.

Use these input conventions:

- temperature in K when constructing the fluid, or an explicit temperature unit on a
  stream setter;
- absolute pressure in bara;
- mass flow in `kg/sec` or another explicit supported mass-flow unit;
- efficiencies as fractions from zero to one; and
- connection lengths and design velocities in m and m/s.

The motive and suction fluids must use compatible component definitions and mixing
rules. The discharge pressure is a required operating target. A manually supplied
mixing pressure is limited to the suction pressure by the implementation.

## Executable gas-ejector example

The following complete Java 17 program is compiled and executed by the documentation
test. Run with assertions enabled, for example `java -ea EjectorProcessExample`.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.ejector.EjectorMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class EjectorProcessExample {
  private static final Logger logger = LogManager.getLogger(EjectorProcessExample.class);

  private EjectorProcessExample() {}

  public static void main(String[] args) {
    SystemInterface motiveFluid = new SystemSrkEos(293.15, 10.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);

    Stream motive = new Stream("motive gas", motiveFluid);
    motive.setFlowRate(0.50, "kg/sec");

    SystemInterface suctionFluid = new SystemSrkEos(293.15, 1.0);
    suctionFluid.addComponent("methane", 1.0);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);

    Stream suction = new Stream("suction gas", suctionFluid);
    suction.setFlowRate(0.15, "kg/sec");

    Ejector ejector = new Ejector("gas booster", motive, suction);
    ejector.setDischargePressure(1.4);
    ejector.setEfficiencyIsentropic(0.75);
    ejector.setSuctionNozzleEfficiency(0.90);
    ejector.setMixingEfficiency(0.85);
    ejector.setDiffuserEfficiency(0.80);

    ProcessSystem process = new ProcessSystem();
    process.add(motive);
    process.add(suction);
    process.add(ejector);
    process.run();

    StreamInterface discharge = ejector.getMixedStream();
    EjectorMechanicalDesign design = ejector.getMechanicalDesign();
    double entrainmentRatio = ejector.getEntrainmentRatio();
    double compressionRatio = ejector.getCompressionRatio();
    double expansionRatio = ejector.getExpansionRatio();

    assert Math.abs(discharge.getPressure("bara") - 1.4) < 1.0e-4;
    assert Math.abs(ejector.getMassBalance("kg/sec")) < 1.0e-6;
    assert Math.abs(entrainmentRatio - 0.30) < 1.0e-10;
    assert Math.abs(compressionRatio - 1.4) < 1.0e-2;
    assert Math.abs(expansionRatio - 10.0 / 1.4) < 1.0e-2;
    assert !ejector.isInBreakdown();
    assert design.getMotiveNozzleThroatArea() > 0.0;
    assert design.getMotiveNozzleExitArea() >= design.getMotiveNozzleThroatArea();
    assert design.getMixingChamberArea() > 0.0;
    assert design.getDiffuserOutletArea() > 0.0;

    logger.info(
        "Pd={} bara, ER={}, CR={}, expansion ratio={}",
        discharge.getPressure("bara"),
        entrainmentRatio,
        compressionRatio,
        expansionRatio);
  }
}
```

The example uses prescribed inlet mass flows. Therefore the entrainment ratio is the
identity

$$ER=\frac{\dot m_{suction}}{\dot m_{motive}}$$

and is not solved from ejector geometry or a vendor capacity curve.

## Ejector in process JSON

Give the motive stream first and the suction stream second in `inlets`:

```json
{"type": "Ejector", "name": "E1", "inlets": ["hp gas", "lp gas"],
 "properties": {"dischargePressure": [14.0, "bara"], "efficiencyIsentropic": 0.75}}
```

The other efficiencies are `suctionNozzleEfficiency`, `mixingEfficiency` and `diffuserEfficiency`. The outlet is
`E1.outlet`. The fixed geometry can not be given in JSON. When the discharge pressure is higher than the motive gas can
give, `runProcess` reports `EJECTOR_BREAKDOWN` and fails the quality gate.

## Results and mechanical design

After `run()`, inspect:

| Quantity | Method | Interpretation |
|---|---|---|
| Discharge stream | `getMixedStream()` | Combined stream at the specified discharge pressure |
| Entrainment ratio | `getEntrainmentRatio()` | Prescribed suction mass flow divided by prescribed motive mass flow |
| Compression ratio | `getCompressionRatio()` | Discharge absolute pressure divided by suction absolute pressure |
| Expansion ratio | `getExpansionRatio()` | Motive absolute pressure divided by discharge absolute pressure |
| Critical back pressure | `getCriticalBackPressure()` | Highest discharge pressure the diffuser can recover, in bara (screening estimate) |
| Area ratio | `getAreaRatio()` | Calculated mixing area divided by motive-nozzle throat area |
| Nozzle throat | `getMechanicalDesign().getMotiveNozzleThroatArea()`, `getMotiveNozzleDiameter()` | Smallest flow area of the motive nozzle, sonic when the nozzle is choked |
| Nozzle exit | `getMechanicalDesign().getMotiveNozzleExitArea()`, `getMotiveNozzleExitDiameter()` | Flow area where the motive gas has expanded to the mixing pressure |
| Mach diagnostics | `getMotiveNozzleMach()`, `getSuctionMach()`, `getMixingMach()` | Calculated local velocity divided by estimated speed of sound |
| Breakdown flag | `isInBreakdown()` | True when the specified discharge exceeds the calculated critical back pressure |

The outlet temperature follows from the energy balance: an ejector has no heat loss and no shaft, so the enthalpy of the
two streams leaves with the mixed stream, less its velocity at the outlet. A lower efficiency lowers the pressure that
can be reached, not the energy. `setDesignSuctionVelocity` only changes the size of the suction inlet.

`getMechanicalDesign()` exposes calculated areas, velocities, characteristic lengths,
and volumes. These values are preliminary process-model sizing outputs. They are not a
fabrication drawing, materials assessment, code check, nozzle-stress analysis, or vendor
guarantee.

### Nozzle throat and exit

The throat is where the mass flux (density times velocity) is highest on the way from the
motive pressure to the mixing pressure. When the flow chokes, the nozzle widens after the
throat and the exit is larger. When it does not choke, throat and exit are the same. The
expansion uses `setEfficiencyIsentropic`, also upstream of the throat, as in the
fixed-geometry mode. `setFixedGeometry` with the reported throat area therefore takes the
same motive flow.

A lower nozzle efficiency gives a larger throat. For 20 000 kg/h natural gas at 120 bara and
40 °C, which expands to 23.9 bara, the throat is 2.77 cm² with the default efficiency of 0.75
and 2.30 cm² without losses. The exit is 4.26 cm² and 3.37 cm². If most of the loss is
downstream of the throat, the real throat is closer to the lossless value.

If a flash fails during the throat calculation, the throat area and the area ratio are `NaN`
and a warning is logged.

NeqSim versions before this correction returned the exit area as the throat area, also in
`getAreaRatio()`. A nozzle built with that throat takes too much motive gas. Recheck earlier
throat areas, nozzle diameters and area ratios from the default mode.

### Critical back pressure

The mixed stream is compressed at constant entropy until its enthalpy rise equals the
kinetic energy recovered by the diffuser. The default mode and the fixed-geometry mode use
the same recovery model. The outlet stream is still flashed at the specified discharge
pressure when `isInBreakdown()` is true, so check the flag before using the result.

NeqSim versions before this correction could return a critical back pressure close to the
motive pressure, because the search accepted states with lower entropy than the mixed
stream. Recheck earlier results that relied on `getCriticalBackPressure()` or
`isInBreakdown()` in the default mode. Outlet conditions and sizing are unchanged.

## Performance-curve semantics

`generatePerformanceCurve(minPd, maxPd, points)` reruns the same ejector object at a
series of discharge pressures. Each returned row is
`[dischargePressureBara, entrainmentRatio, compressionRatio]`.

Because the inlet stream flow rates remain fixed in the default flow-input mode, the
reported entrainment ratio also remains fixed unless the caller changes an inlet flow.
In that mode the method does not solve the suction capacity available at each back
pressure and must not be presented as a predictive vendor performance map. In
fixed-geometry mode (previous section) the entrainment ratio is calculated at every
point. Failed pressure points are logged and omitted, so
callers must check the returned row count. The original discharge pressure is restored
and the ejector is rerun before the method returns; do not operate the same mutable
ejector concurrently.

## Fixed-geometry (off-design) mode

The default mode above takes both flow rates as inputs. When the nozzle and mixing
section are already built, call `setFixedGeometry(throatAreaM2, mixingAreaM2)` (or
`setFixedGeometryAreaRatio(throatAreaM2, areaRatio)`) to run the ejector off-design.
Only the pressure, temperature and composition of the motive and suction streams are
then used; the flows are results:

1. the motive flow is the choked flow of the nozzle throat at the motive state;
2. the entrained (suction vapour) flow follows from the one-dimensional constant-pressure
   mixing model with the nozzle, suction, mixing, and diffuser efficiencies of the
   `Ejector` (Keenan et al. 1950, ESDU 86030), maximised over the mixing pressure;
3. the discharge pressure that the mixed stream can recover follows from the momentum
   and energy balances. For a back pressure above that critical value the entrainment
   falls (`Regime.SUBCRITICAL`) and finally collapses (`Regime.BREAKDOWN`,
   `isInBreakdown()` is true).

`getOperatingPoint()` returns an `EjectorOperatingPoint` with motive demand,
entrainment capacity and ratio, compression and expansion ratios, mixing pressure,
critical back pressure, `getBreakdownMargin()` (critical back pressure divided by
discharge pressure minus one) and warnings. `getOperatingWindowReport()` adds the
supply utilisation of the suction stream and the margin to a maximum discharge
pressure set with `setMaxDischargePressureLimit`. `generatePerformanceCurve` returns a
variable entrainment ratio in this mode, and `generateFixedGeometryCurve` and
`generateSuctionPressureCurve` return full operating points without changing the
streams. `autoSizeFixedGeometry(designSuctionFlow, margin)` sizes the area ratio for a
critical back pressure of at least `(1 + margin)` times the discharge pressure.
It throws an `IllegalStateException` when no area ratio reaches that pressure for the
given streams. The message gives the highest possible discharge pressure, and the
geometry is not changed. Close to that pressure the entrainment ratio goes to zero and
the motive flow becomes very large; a warning is logged when the motive stream has less
flow than the geometry needs.
Only the vapour phase of a two-phase stream is used, and the suction flow of the stream
is ignored unless `setLimitEntrainmentToSuctionSupply(true)` is set. The model is a
screening calculation and is not a replacement for vendor performance curves.

The following complete Java 17 program is compiled and executed by the documentation
test.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ejector.Ejector;
import neqsim.process.equipment.ejector.EjectorOperatingPoint;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class FixedGeometryEjectorExample {
  private static final Logger logger = LogManager.getLogger(FixedGeometryEjectorExample.class);

  private FixedGeometryEjectorExample() {}

  public static void main(String[] args) {
    SystemInterface motiveFluid = new SystemSrkEos(353.15, 60.0);
    motiveFluid.addComponent("methane", 1.0);
    motiveFluid.createDatabase(true);
    motiveFluid.setMixingRule(2);
    Stream motive = new Stream("motive gas", motiveFluid);
    motive.setFlowRate(1.0, "kg/sec");

    SystemInterface suctionFluid = new SystemSrkEos(303.15, 2.0);
    suctionFluid.addComponent("methane", 0.8);
    suctionFluid.addComponent("ethane", 0.2);
    suctionFluid.createDatabase(true);
    suctionFluid.setMixingRule(2);
    Stream suction = new Stream("suction gas", suctionFluid);
    suction.setFlowRate(1.0, "kg/sec");

    Ejector ejector = new Ejector("fixed ejector", motive, suction);
    ejector.setDischargePressure(3.0);
    ejector.setFixedGeometryAreaRatio(1.0e-4, 15.0);

    ProcessSystem process = new ProcessSystem();
    process.add(motive);
    process.add(suction);
    process.add(ejector);
    process.run();

    EjectorOperatingPoint point = ejector.getOperatingPoint();
    assert point.getMotiveFlow() > 0.0;
    assert point.getSuctionFlow() > 0.0;
    assert point.getRegime() == EjectorOperatingPoint.Regime.CRITICAL;
    assert ejector.getBreakdownMargin() > 0.0;
    assert Math.abs(ejector.getMassBalance("kg/sec")) < 1.0e-6;
    logger.info("entrainment ratio {}, critical back pressure {} bara", point.getEntrainmentRatio(),
        point.getCriticalBackPressure());

    ejector.setDischargePressure(40.0);
    process.run();
    assert ejector.isInBreakdown();
    assert ejector.getEntrainmentCapacity() == 0.0;
  }
}
```

## Engineering limits

- Efficiency defaults and suggested ranges are modelling assumptions, not universal
  equipment constants.
- The calculated critical back pressure is a screening estimate based on isentropic
  recovery of the mixed-flow kinetic energy and the diffuser efficiency. Validate it against vendor or
  experimental curves.
- Choking flags and Mach numbers are diagnostics from the quasi-one-dimensional model;
  they do not replace nozzle-profile, shock, condensation, or multiphase analysis.
- Steam ejectors, condensing service, liquid entrainment, fouling, erosion, acoustic
  limits, turndown, start-up, and off-design stability need service-specific evidence.
- Final selection requires vendor confirmation and independent process and mechanical
  review over the full operating envelope.

## Related documentation

- [Compressors](compressors) — rotating-equipment compression alternatives
- [Streams](streams) — stream construction and units
- [Process equipment](./) — equipment guide index
