---
title: "Oil Pipeline and Terminal Operations"
description: "Pump edges, crude assays, parcels, tanks, thermodynamic blending, oil quality, and cargo scheduling for oil networks."
---

NeqSim separates steady oil-pipeline hydraulics from discrete tank, parcel, and
cargo scheduling. `LoopedPipeNetwork` handles pipes and pumps;
`OilNetworkSchedule` handles receipts, storage, blending, and loading windows.

The executed companion notebook is
[`norwegian_ncs_oil_network_optimization.ipynb`](https://github.com/equinor/neqsim/blob/master/examples/notebooks/process/norwegian_ncs_oil_network_optimization.ipynb).
It uses synthetic Sture/Mongstad-style data and synthetic quality limits. It
does not represent operator acceptance criteria.

## Liquid pump and booster edges

`NetworkElementType.PUMP` reuses NeqSim's process `Pump` model and participates
in the Newton-Raphson network solve.

```java
LoopedPipeNetwork.NetworkPipe booster =
    network.addPump(
        "suction", "delivery", "export booster",
        35.0,     // fixed outlet pressure, bara
        0.78);    // isentropic efficiency

booster.setPumpRatedPowerKW(4500.0);
booster.setPumpMinimumFlowKgS(25.0);
booster.setPumpReverseFlowPolicy(
    LoopedPipeNetwork.PumpReverseFlowPolicy.CHECK_VALVE);
```

Available modes:

| Mode | Factory | Governing input |
| --- | --- | --- |
| Fixed outlet pressure | `addPump(...)` | outlet pressure in bara |
| Differential pressure | `addPumpDifferentialPressure(...)` | rise [bar] |
| Head/flow curve | `addPumpWithCurve(...)` | `Pump` chart and speed |

The edge reports head, pressure rise, shaft power, efficiency, operating
status, rated-power residual, minimum-flow residual, and NPSH residual when
NPSHA/NPSHR data are available. Reverse-flow behavior is explicit:
`CHECK_VALVE` blocks a nonphysical pressure rise; `BYPASS` permits passive
reverse flow without pump work.

The minimum-flow setting above is a stable operating limit in kg/s, not a pump
shutdown or numerical bypass command. A converged network can still violate it;
inspect the residual and register the appropriate flow constraint for optimization.
The backing `Pump` separately owns its numerical bypass threshold in kg/hr. The
network preserves that threshold and rejects bypassed positive-flow results instead
of accepting zero-work pressure rise. See the [SURF integration guide](../fielddevelopment/SURF_NETWORK_INTEGRATION.md)
for the tested limit/bypass separation and qualification boundary.

For a liquid supplied at fixed suction pressure, including oil with a free aqueous phase, a curve pump with a
discharge check valve has two Newton equations. A delivering branch follows
its installed head curve. A shut-out branch has zero flow and reports
`CHECK_VALVE_CLOSED`. Its downstream **node** is on the header side of the
check valve. `getPumpDischargePressurePa()` gives the pump-side pressure and
`getCheckValveDifferentialPa()` gives the pressure held across the valve.

To place the check valve downstream of a discharge tapping, model the intervening
pipe and enable the non-return function on the simplified liquid Kv valve.

```java
network.addPipe("pump discharge", "riser top", "riser", 20.0, 0.2, 4.5e-5);
network.addChoke("riser top", "header", "discharge valve", 2000.0, 100.0).setCheckValve(true);
```

The declared valve direction is from the riser to the header. The open valve follows
the usual Kv relation. At closure it holds the reverse differential at zero flow,
including the elevation difference across the valve. In an unbranched discharge
pipe run from a fixed-suction curve pump, the solver moves the integral check to
this valve. A tapping on the pump side then reads the pump shutoff discharge
pressure less the hydrostatic lift to the tapping. The pump reports
`CHECK_VALVE_CLOSED` and its held differential refers to the physical valve.
A tee, fixed-pressure node or nonzero withdrawal terminates the series run. At zero rpm the branch is
isolated at the external valve and the pump develops zero head.
The check-valve option uses uncoupled liquid Newton hydraulics.
If a closed check valve disconnects a liquid section from every fixed-pressure
reference, the solve reports undetermined pressure rather than reporting the
initial pressure estimate as a gauge reading. A steady model needs an
independent, physically known pressure reference for that section.

A check-valved pump can only deliver forward flow in a converged solution, including
when its curve specifies constant efficiency or shaft power. At zero flow, a riser still carries its static head. The closed branch reports
zero hydraulic shaft demand and the configured minimum-flow violation.
Actual deadhead shaft power and heat-up require additional pump data. Just above
opening, a shaft-power curve with a finite shutoff power can imply very high
specific work at a trickle flow. If the outlet enthalpy flash fails, the edge
reports `INFEASIBLE` and the network reports `isConverged() == false`.

The solver evaluates the chart directly during pressure/flow iterations for
standard, uncoupled pumps with a fixed suction, then runs the equipment at
the accepted positive flow for power, outlet state and NPSH. Custom pump
models, viscosity-corrected charts, energy specifications and coupled thermal
calculations use the equipment evaluation path. Supply measured shutoff head
when available. The fan-law chart can estimate it from the fitted intercept.
A vendor curve whose declared range excludes zero gives
`SHUTOFF_HEAD_UNAVAILABLE` when its check valve must close. The network
requires a qualified shutoff head to accept that operating point.

Gas-free liquid chokes use $\Delta p = (\rho/1000)(Q/K_v)^2$ with pressure
drop in bar, actual flow in m³/h and density in kg/m³. The default opening
characteristic is linear. `setChokeOpeningCurve` accepts measured openings
in percent and Cv or Kv values normalized to the installed full-open coefficient.
This incompressible law applies to non-cavitating service. For Darcy-Weisbach
pipes use `addFitting(name, lengthOverDiameter)`, `addStandardFitting(type)`,
or `addFittingFromDatabase(name)`. The `getFittings()` result is an independent
snapshot of the installed fittings. `setLossCoefficient` adds a lumped K on the same bore.
`addFixedLoss` creates a separate edge that loses $K\rho v^2/2$ Pa.

Curve inputs must document flow unit, head unit, reference density, speed, and
efficiency basis. A chart-backed pump must be reattached after JSON restoration.

### Liquid hydraulic options

The Darcy pipe and simplified tubing use $64/Re$ below $Re=2300$, the
Haaland correlation above $Re=4000$, and a linear blend of the endpoint factors
in between. Pipe, simplified valve and pump edges include the signed static
head $\rho g(z_{to}-z_{from})$, with $g=9.80665$ m/s². Elevations belong to the
physical connection points. For IEC gas chokes, regulators and compressors,
place a change of elevation in an adjacent pipe. Oil and aqueous phases
without gas use bulk liquid properties under a homogeneous, no-slip assumption.

| Option | Configuration and interpretation |
| --- | --- |
| Valve opening table | The two-argument `setChokeOpeningCurve` uses monotone cubic interpolation. Pass `TabulatedValveCharacteristic.Interpolation.LINEAR` as the third argument for a piecewise-linear vendor table. |
| Pump line-up and range | Zero rpm isolates a check-valved curve pump in the Newton solver and reports `STOPPED`. Setting a positive speed restores the branch. Read `isPumpOutsideReferenceCurve()` on the edge after solving to check the final flowing point against the speed-scaled vendor limits. |
| Local liquid properties | `setLiquidPropertyTable(minBara, maxBara, points)` flashes equally spaced samples once per run at the template temperature and composition. For hydrostatic head, each elevation change uses the density at the mean of its two node pressures. This gives the same static head when a stopped or shut-out branch crosses zero flow during Newton iteration, with the valve on either side of the climb. Darcy friction and Kv losses use physical upstream properties in forward and reverse flow, and midpoint properties below $10^{-10}$ kg/s. Pumps retain the suction-state calculation. Choose a range covering the operating pressures and verify interpolation accuracy by refining the grid. Trial pressures can reach the endpoints, but a converged lookup pressure outside the table raises an error. `clearLiquidPropertyTable()` restores template properties. Use compositional hydraulics when source compositions differ. |
| Static pressure in a known bore | `setStaticPressureBoundaryBore(nodeName, diameterM)` specifies a static tapping at a fixed-pressure terminal connected to one Darcy pipe or one simplified Kv valve. In an uncoupled, liquid-only Newton network, ordinary nodal pressures then represent total pressure. The terminal balance adds $\rho v^2/2$ to the specified static pressure using the actual flow and tapping diameter. For oil with free water, the correction uses the homogeneous bulk density. Zero bore removes the correction. |
| Reading a pressure gauge | After a converged liquid solve, `getNodeStaticPressure(node, edge)` returns bara in the selected adjacent edge’s bore. It subtracts velocity head using that edge’s solved mass flow and hydraulic density, including the upstream table lookup for flowing liquid. Specify the actual bore with `setDiameter(m)` for an equipment edge created with a nominal diameter. A stagnant edge returns node pressure. A specified static terminal returns its imposed pressure. `getNodeStaticPressure(node)` uses the unique incoming edge in the actual flow direction. At a source, stagnant junction or mixing junction, name the edge explicitly. `getNodePressure(node)` continues to return the pressure used by the solver. |

## Crude assays and common component slates

`CrudeAssay` contains:

- a thermodynamic fluid;
- a declared common-slate identifier;
- source/effective-date metadata;
- measured quality attributes with explicit blending rules.

Before thermodynamic blending, every feed must use compatible component
identities and TBP/plus-fraction definitions. Unlike characterizations are
rejected with a re-cut diagnostic; components are never aligned by array
position.

```java
CrudeAssay assay = new CrudeAssay(
    "Synthetic Oseberg-like",
    "public-example-C10-C16",
    oil,
    "Synthetic representative data",
    "2026-01-01");

assay.addMeasuredAttribute(
    "sulfurMassPercent", 0.30, "mass%",
    "Synthetic assay", "mass-weighted");
```

Supported measured-attribute rules:

| Rule | Behavior |
| --- | --- |
| `mass-weighted` | weighted by parcel mass |
| `volume-weighted` | weighted by EOS-calculated parcel volume |
| `calculate-from-EOS` | calculate the typed EOS metric instead |
| `no-blend` | retain only for a single, unblended parcel |

Vapor pressure, density/API, viscosity, bubble point, and other nonlinear
thermodynamic properties are recalculated on the blended fluid. They are not
linearly averaged.

## Tanks, caverns, and parcels

`OilTerminalTank` enforces capacity, heel, receipt rate, withdrawal rate, and
availability. Two mixing modes are available:

- `PERFECT_MIXED`: every withdrawal has the calculated tank blend;
- `SEGREGATED`: FIFO parcel identity is retained and a withdrawal cannot cross
  a parcel boundary without an explicit blend.

```java
OilTerminalTank cavern = new OilTerminalTank(
    "Cavern A",
    500000.0,  // capacity, kg
    20000.0,   // heel, kg
    100.0,     // maximum receipt, kg/s
    100.0,     // maximum withdrawal, kg/s
    OilTerminalTank.MixingMode.PERFECT_MIXED);

cavern.addOpeningInventory(new CrudeParcel(
    "opening-A", 150000.0, assay, -1,
    "opening inventory", "Synthetic"));
```

Every `CrudeParcel` records identity, mass, assay, entry period, route, and
provenance. Period results expose opening/closing inventories and component
mass for audit.

## Cargo scheduling

`OilNetworkSchedule` uses explicit periods. It receives parcels into tanks and
loads nominated cargoes subject to preferred tanks, loading windows, berth
occupancy, loading rate, tank availability, heel, and quality.

```java
OilTerminalNode terminal = new OilTerminalNode("Synthetic terminal");
terminal.addTank(cavern);

OilNetworkSchedule schedule = new OilNetworkSchedule(terminal);
schedule.addHourlyPeriods("2026-01-01T00:00:00Z", 24);
schedule.addReceipt("Cavern A", receiptParcel);
schedule.addCargoNomination(new CargoNomination(
    "cargo-1", 50000.0, 4, 8, "berth-1", 50.0,
    cargoQualityProfile, Arrays.asList("Cavern A")));
schedule.setTankAvailability("Cavern A", 12, 16, false);
schedule.setHydraulicNetwork(oilPipelineNetwork);

OilNetworkScheduleResult result = schedule.optimize();
```

When a hydraulic network is attached, each period also checks network
convergence, configured edge constraints, pump power, pump minimum flow, and
NPSH residuals.

The v1 scheduler is deterministic and feasible-first. It is not a
mixed-integer global optimizer and does not model plug-flow pipeline batch
interfaces or transmix. Those can be added above the existing parcel object
without placing storage dynamics inside the steady hydraulic Jacobian.

## Oil quality profiles

Typed oil metrics include TVP, RVP/VPCR4, density, API gravity, dynamic and
kinematic viscosity, and bubble point. Sulfur, TAN, water/BS&W, sediment, salt,
H2S, and other assay-backed properties use governed measured attributes.

```java
NetworkQualityProfile cargoProfile =
    new NetworkQualityProfile("Synthetic cargo limits")
        .withProvenance(
            "Educational values; not operator criteria");
cargoProfile.addRange(
    OilQualityMetric.API_GRAVITY, 25.0, 45.0, "degAPI",
    QualityReference.atTemperature(15.0, "C"));
cargoProfile.addUpperLimit(
    OilQualityMetric.TRUE_VAPOR_PRESSURE, 1.2, "bara",
    QualityReference.atTemperature(37.8, "C"));
cargoProfile.addMeasuredAttributeLimit(
    "oil", "sulfurMassPercent", null, 1.0,
    "mass%", "Synthetic assay");
```

Use the same profile/report API for a pipeline handover, intermediate blend
tank, or delivered cargo. Missing assay data produce `NOT_CALCULABLE`, never an
implicit pass.

## Conservation and diagnostics

Accept a schedule only after checking:

```java
if (!result.isFeasible()
    || Math.abs(result.getMassBalanceResidualKg()) > 1.0e-6
    || result.getMaxComponentBalanceResidualKg() > 1.0e-6) {
  throw new IllegalStateException(
      result.getActiveConstraints().toString());
}
```

The result records period movements, loaded parcels, tank inventories, cargo
quality, total/component closure, active constraints, and a stable JSON
representation. Thermodynamic assay fluids are transient in result JSON;
reattach governed assay inputs before attempting to rerun a deserialized
schedule.

## Public context and limitations

- [Equinor: public crude oil assays](https://www.equinor.com/energy/crude-oil-assays)
- [Norsk Petroleum: the oil and gas pipeline system](https://www.norskpetroleum.no/en/production-and-exports/the-oil-and-gas-pipeline-system/)
- [Equinor: Sture and Kollsnes public context](https://www.equinor.com/energy/oygarden)
- [Equinor: Mongstad public context](https://www.equinor.com/energy/mongstad)

Public assay sheets are representative source material, not commercial
acceptance specifications. Use approved current assays, contracts, operating
envelopes, pump curves, tank data, and facility constraints for asset work.
