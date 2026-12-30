---
title: "Differential-Pressure Devices"
description: "Source-verified NeqSim Orifice process-equipment and DifferentialPressureFlowCalculator guidance with units, transient-step ownership, and an executable Java 17 example."
keywords: "NeqSim, differential pressure, Orifice, ISO 5167, flow restriction, transient simulation, flow measurement"
---

NeqSim exposes two related differential-pressure APIs with different ownership. Use
`Orifice` when a restriction belongs in a `ProcessSystem`. Use the static
`DifferentialPressureFlowCalculator` utility for array-based flow calculations that do not need a
material-stream topology.

## API selection

| API | Role | Primary result |
| --- | --- | --- |
| `neqsim.process.equipment.diffpressure.Orifice` | Two-port process equipment for a steady pressure loss or a quasi-steady pressure-driven transient restriction | Outlet stream, calculated transient flow, equipment time |
| `DifferentialPressureFlowCalculator.calculate(...)` | Static batch utility for Venturi, orifice, nozzle, and related differential-pressure devices | `FlowCalculationResult` arrays |
| `Orifice.calculateMassFlowRate(...)` | Static SI correlation for one orifice point | Mass flow in kg/s |

`DifferentialPressureFlowCalculator` has a private constructor. Call its static `calculate`
method; do not instantiate it or look for mutable geometry setters.

## Units and geometry

| Quantity | `Orifice` equipment | Static batch calculator |
| --- | --- | --- |
| Pipe and bore diameter | m | mm in `flowData` |
| Pressure | bara on streams and constructor boundaries | upstream barg |
| Differential pressure | derived from bara and converted to Pa | mbar |
| Temperature | K on the thermodynamic system | °C |
| Mass flow | kg/s internally; any supported stream unit at the boundary | kg/h |
| Actual volume | stream unit conversion | m3/h |
| Standard volume | stream unit conversion | MSm3/day |

For `flowType = "Orifice"`, `flowData[0]` is the pipe diameter in mm and
`flowData[1]` is the bore diameter in mm. The calculator builds the requested gas composition,
evaluates density, viscosity, and isentropic exponent, and returns defensive result arrays for mass
flow, actual volume, standard volume, and molecular weight.

### Device types in the batch calculator

`flowData` has a different meaning for each `flowType`:

| `flowType` | Basis | `flowData` | Limits of use checked |
| --- | --- | --- | --- |
| `Orifice` | ISO 5167-2, D and D/2 tappings | pipe and bore diameter in mm | D 50 to 1000 mm, d from 12.5 mm, d/D 0.1 to 0.75, Reynolds number from 5000 (from 16000 (d/D)² when d/D is above 0.56), p2/p1 from 0.75 |
| `Nozzle` | ISO 5167-3, ISA 1932 nozzle | pipe and throat diameter in mm | D 50 to 500 mm, d/D 0.3 to 0.8, Reynolds number from 70000 (from 20000 when d/D is 0.44 or more) to 10 million, p2/p1 from 0.75 |
| `Annubar` | Rosemount 485 Annubar Flow Handbook (00809-0100-1191, 2006), gas | pipe diameter in mm and **sensor size 1, 2 or 3**, not a diameter | Rod Reynolds number from 6000, 12500 or 25000 for sensor size 1, 2 or 3 |
| `Venturi` | Isentropic expansion, fixed coefficient | pipe and throat diameter in mm, coefficient (0.985) | none |
| `V-Cone` | Cone meter equation, fixed coefficient | pipe and cone diameter in mm, coefficient (0.82) | none |
| `DallTube`, `Perrys-Orifice` | Empirical coefficients | pipe and bore diameter in mm | none |
| `Simplified` | $\dot m = C_v\sqrt{\Delta P\,\rho}$ with $\Delta P$ in Pa | flow factor $C_v$ | none |

`FlowCalculationResult.getValidityViolations()` gives a list of messages for each point, for example a
Reynolds number below the range of the standard. `isValidityChecked()` tells whether the type has such
a check. An orifice or nozzle point without a solution is NaN and has a message. Diameters that are
impossible, or an unknown sensor size, stop with an error.

For a meter in a flowsheet, or for other tappings, nozzle types and wet gas, use `OrificeFlowMeter`,
`NozzleFlowMeter`, `VenturiFlowMeter`, `ConeFlowMeter` and `WedgeFlowMeter` in
[measurement devices](measurement_devices). The batch calculator uses the same orifice and nozzle
formulas as these classes.

### Equation

The pressure-driven relation used by the transient equipment is

$$\dot m=A_o C\epsilon\sqrt{\frac{2\rho\Delta P}{1-\beta^4}},\qquad\beta=\frac{d}{D}.$$

This is a quasi-steady algebraic restriction. It owns no vessel inventory and does not integrate a
blowdown mass balance.

## Steady and transient equipment behavior

The full constructor is
`Orifice(name, pipeDiameterM, boreDiameterM, referenceUpstreamBara, downstreamBara, dischargeCoefficient)`.

- `run()` applies the permanent pressure-loss calculation to the current inlet stream.
- `runTransient(dt, calculationId)` reads the current inlet pressure, uses the stored downstream
  pressure, calculates the pressure-driven flow, and updates the inlet and outlet stream states.
- Repeated refinement calls with the same non-null calculation identifier recompute the algebraic
  relation but advance equipment time only once. A new identifier advances the next physical step.
- A negligible inlet flow follows the low-flow path. Seed a positive inlet flow when the
  pressure-driven relation should be evaluated.

## Complete Java 17 transient example

<!-- differential-pressure-example: transient-orifice-uuid -->

The repository regression
[`DifferentialPressureDocumentationTest`](../../../neqsim-process/src/test/java/neqsim/documentation/DifferentialPressureDocumentationTest.java)
extracts this exact fence, compiles it with Java 17 source/target settings, enables assertions, and
runs `main`. Run it with:

`./mvnw -Dtest=DifferentialPressureDocumentationTest test`

```java
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.diffpressure.Orifice;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Runs a pressure-driven transient orifice with physical-step identifiers.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class DifferentialPressureQuickStart {
  private static final Logger logger =
      LogManager.getLogger(DifferentialPressureQuickStart.class);

  /** Utility class. */
  private DifferentialPressureQuickStart() {}

  /**
   * Build, run, and verify two physical restriction steps.
   *
   * @param args command-line arguments; unused
   */
  public static void main(String[] args) {
    SystemInterface gas = new SystemSrkEos(298.15, 50.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");

    Stream inlet = new Stream("orifice inlet", gas);
    inlet.setFlowRate(1000.0, "kg/hr");
    inlet.run();

    Orifice restriction =
        new Orifice("RO-101", 0.10, 0.05, 50.0, 20.0, 0.61);
    restriction.setInletStream(inlet);

    UUID stepA = UUID.randomUUID();
    UUID stepB = UUID.randomUUID();

    restriction.runTransient(2.0, stepA);
    double flowKgPerSecond = inlet.getFlowRate("kg/sec");
    double outletPressureBara =
        restriction.getOutletStream().getPressure("bara");

    assert Double.isFinite(flowKgPerSecond);
    assert flowKgPerSecond > 0.0;
    assert Math.abs(outletPressureBara - 20.0) < 1.0e-12;
    assert Math.abs(restriction.getTime() - 2.0) < 1.0e-12;
    assert stepA.equals(restriction.getCalculationIdentifier());

    restriction.runTransient(2.0, stepA);
    assert Math.abs(restriction.getTime() - 2.0) < 1.0e-12;

    restriction.runTransient(2.0, stepB);
    assert Math.abs(restriction.getTime() - 4.0) < 1.0e-12;
    assert stepB.equals(restriction.getCalculationIdentifier());

    logger.info(
        "flow={} kg/s, outlet={} bara, equipment time={} s",
        flowKgPerSecond,
        outletPressureBara,
        restriction.getTime());
  }
}
```

## Engineering boundaries

- The full constructor's upstream pressure is the reference used by the steady permanent-loss
  calculation. The transient method instead reads the current inlet-stream pressure.
- Geometry, tap configuration, discharge coefficient, and installation limits require controlled
  project or standard evidence. The implementation is a calculation kernel, not an ISO 5167
  conformity assessment.
- `Orifice` does not remove mass from a tank or vessel. Couple the restriction to a qualified
  inventory/depressurization model when accumulation, heat transfer, fire exposure, or changing
  composition matters.
- Check diameter ratio, Reynolds number, pressure ratio, phase state, and fluid-property validity
  before using a result for engineering decisions.

## Related documentation

- [Process screening calculators](../screening_calculators)
- [Vessel depressurization equipment](vessel_depressurization)
- [Flow-meter models](../../wiki/flow_meter_models)
- [ProcessSystem execution](../processmodel/process_system)
