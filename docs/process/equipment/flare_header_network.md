---
title: "Flare Header Network"
description: "Unit operation for the hydraulics of a gas relief and flare header network: back pressure of every relief valve and pressure, Mach number and rho v2 in every pipe, with tees, parallel headers, a knock-out drum and a flare tip, in steady-state and transient process models."
---

`FlareHeaderNetwork` calculates what happens in a flare header system when relief valves, blowdown valves and
control valves discharge into it at the same time: the back pressure at every valve and the pressure, temperature,
velocity, Mach number and $\rho v^2$ at both ends of every pipe.

**Package:** `neqsim.process.equipment.flare.network`

| Class | Role |
| --- | --- |
| `FlareHeaderNetwork` | The unit operation: holds the network, solves it, connects it to a process model |
| `FlareNetworkSource` | A relief source: fixed values, or connected to a process stream or a valve |
| `FlareNetworkPipe` | A pipe with its geometry, fittings, limits and solved state |
| `FlareNetworkNode` | A tee, a knock-out drum or the tip |
| `FlareFittingLosses` | Friction factor and loss coefficients |
| `FlareCompressibleFlow` | Pressure change of compressible gas in a pipe and in a size change |
| `FlareGasStream` | Gas properties along the isenthalp of a stream |

## When to use which class

| Question | Class |
| --- | --- |
| What is the back pressure, Mach number and $\rho v^2$ in a header system at given relief flows? | `FlareHeaderNetwork` |
| How much can a group of fixed-opening devices discharge into one header and tip? | `SteadyFlareGasNetwork` |
| What relief rate do AIV, Mach and back pressure allow, from solver results at a few rates? | [`PsvFlareRateLimit`](../../safety/psv_flare_rate_limit.md) |
| Does the solved network pass acoustic-induced vibration screening? | `Tr1951AivNetwork.fromFlareNetwork` |
| What are the heat release, radiation and emissions at the tip? | [`Flare`, `FlareStack`](flares.md) |

## Model

The mass flow of every source is given. The pressure is calculated from the tip backward to each source.

**Gas properties.** Flow through valves, pipes and fittings is isenthalpic. Each stream keeps the specific enthalpy
of its source at the conditions upstream of the valve; the temperature at a pressure is the temperature at which the
gas has that enthalpy, with the equation of state of the NeqSim fluid. Streams that meet are mixed in composition and
enthalpy. Properties are calculated at a set of pressures per stream and interpolated.

**Pipes.** The momentum balance is integrated from the pipe outlet to its inlet:

$$
\frac{dP}{dx} = -\frac{\left(\dfrac{f}{D} + \dfrac{K}{L}\right)\dfrac{G^2}{2\rho} + \rho g \dfrac{\Delta z}{L}}{1 - \dfrac{G^2}{\rho^2}\dfrac{d\rho}{dP}}
$$

$G$ is the mass flux, $f$ the Darcy friction factor from the Chen equation, $K = A + B f_T$ the fitting loss of the
pipe with $f_T$ the friction factor for fully rough flow, and $\Delta z$ the rise of the pipe. The denominator is the
acceleration of the expanding gas.

**Size changes.** A sudden enlargement follows the momentum balance of compressible flow, with $\sigma$ the ratio of
the smaller to the larger area and $m_1$ the mass flux in the smaller pipe:

$$
P_2 - P_1 = m_1^2 \sigma \left(\frac{1}{\rho_1} - \frac{\sigma}{\rho_2}\right)
$$

A sudden contraction is the frictionless acceleration to the vena contracta followed by the enlargement from the
vena contracta to the pipe. The contraction coefficient is $C_c = 1/\left(1 + \sqrt{0.41(1-\sigma)}\right)$.

**Tees.** The total pressure (static pressure plus $\rho v^2/2$) of an upstream leg is the total pressure of the
downstream leg plus a loss coefficient times the dynamic pressure in the common leg, the leg that carries the whole
flow. `TeeMethod` selects the coefficients:

| Method | Coefficients |
| --- | --- |
| `GARDEL` (default) | Gardel coefficients from the flow ratio, the area ratio and the branch angle |
| `SIMPLE` | Constant static-pressure coefficients (API RP 521 values: 1.37 branch and 0.38 run at 90 degrees) |
| `EQUAL_STATIC_PRESSURE` | No loss: the legs have the same static pressure |
| `SIZE_CHANGE` | Each inflowing leg sees a sudden size change to the outflowing leg |
| `USER` | Run and branch coefficients given with `setUserCoefficients` |

**Knock-out drum.** Each inlet pipe expands into the vapour space of the drum; the outlet pipe is a contraction from
the vapour space.

**Tip.** Three descriptions, from the most to the least certain:

- A vendor pressure-drop curve: mass flow against pressure drop, scaled with absolute gas temperature.
- An open pipe end with the inside diameter of the tip exit (`setExitDiameter`). Give it whenever the exit is narrower
  than the stack and there is no curve.
- An open pipe end without an exit diameter: the exit is as wide as the last pipe.

The last two can have a loss coefficient on the dynamic pressure of the last pipe.

With an exit diameter the calculation starts in the exit. The pressure there, `getTipExitPressure()`, is atmospheric, or
the pressure at which the gas reaches the speed of sound if that is higher. The pressure at the end of the stack follows
from the acceleration to the exit in a loss-free nozzle,

$$\frac{p}{p_e} = \left[1 + \frac{k-1}{2}\left(M_e^2 - \frac{v^2}{c_e^2}\right)\right]^{k/(k-1)}$$

with $p_e$, $M_e$ and $c_e$ the pressure, Mach number and speed of sound in the exit, $v$ the velocity in the stack and
$k$ the isentropic exponent of the real gas. The loss coefficient is added to that, so it must not include the
acceleration to the exit. A real tip has more loss than the nozzle. An exit wider than the stack gives no pressure
recovery.

`getTipExitMach()` is the Mach number in the exit; it is 1 with a warning if the exit is choked. A limit set with
`setExitMachLimit` is checked with the pipe limits. A vendor curve sets the pressure also when an exit diameter is given;
the network then warns if the curve gives a lower pressure than a sonic exit of that diameter needs.

Back pressure at a relief valve for an invented case, 50 kg/s through a 250 m header and a 70 m stack of 0.59 m:

| Tip exit diameter (m) | Pressure in the exit (bara) | Pressure at the end of the stack (bara) | Back pressure (bara) |
| --- | --- | --- | --- |
| 0.59 | 1.01 | 1.01 | 2.17 |
| 0.45 | 1.04 (sonic) | 1.77 | 2.54 |
| 0.35 | 1.72 (sonic) | 3.06 | 3.54 |
| 0.25 | 3.37 (sonic) | 6.10 | 6.36 |

**Choked flow.** The pressure at a pipe outlet is never below the pressure at which the gas reaches the speed of
sound. A choked pipe is flagged (`isChoked()`) and reported in `getWarnings()`.

**Parallel headers.** Where a header divides into two pipes that join again downstream, the split is solved (Newton
iteration) so that both routes give the same pressure at the dividing tee.

**Flow direction.** In a looped header the direction of the flow in a cross-link depends on which valves relieve.
Each pipe is given from one node to another, which is the direction the flow is expected to take, and the network
finds the actual direction:

1. If the directions given cannot carry the flow from every source to the tip (a node without inflow, a closed
   circuit, more than one outlet), they are replaced by an estimate: a flow balance of the whole network with
   constant gas density and the resistance $(fL/D + K + 1)/A^2$ of each pipe. The same estimate gives the starting
   point of the flow splits.
2. If the solution sends no flow down an outlet pipe of a dividing tee, that pipe is turned together with the pipes
   in line with it up to the next junction, and the network is solved again.
3. If a dividing tee receives no flow but its two outlet pipes end at different pressures, gas passes through the
   tee from one of them to the other; the pipe ending at the higher pressure is tried as the inlet first.
4. A line that gets no flow in either direction is held at no flow, with a warning. This happens when the pressure
   difference between its ends is smaller than the tee loss a flow would meet.

`getReversedPipes()` lists the pipes that flow against the direction given, `FlareNetworkPipe.isFlowReversed()`,
`getInletNode()` and `getOutletNode()` give the direction of one pipe, and inlet and outlet results always follow
the flow. `setAutomaticFlowDirection(false)` keeps every pipe in the direction given.

## Building and solving a network

Pipes are given in the direction the flow is expected to take; a pipe in a loop that turns out to flow the other way
is turned by the network (see Flow direction above). Nodes are created by naming them in the pipes. A node where
three pipes meet must be declared as a tee, and the node where the gas leaves must be declared as the tip.
`validate()` lists what is missing, with the action that removes each problem.

```java
SystemInterface gas = new SystemSrkEos(320.0, 30.0);
gas.addComponent("methane", 0.85);
gas.addComponent("ethane", 0.10);
gas.addComponent("propane", 0.05);
gas.setMixingRule("classic");

FlareHeaderNetwork network = new FlareHeaderNetwork("HP flare");
// source: name, node, fluid, relieving pressure (bara), relieving temperature (K), mass flow (kg/s)
network.addSource(new FlareNetworkSource("PSV-A", "outlet A", gas, 30.0, 320.0, 4.0).setAllowableBackPressure(6.0));
network.addSource(new FlareNetworkSource("PSV-B", "outlet B", gas, 30.0, 320.0, 4.0).setAllowableBackPressure(6.0));
// pipe: name, from node, to node, inside diameter (m), length (m)
network.addPipe(new FlareNetworkPipe("tail A", "outlet A", "tee", 0.20, 15.0).setFittingLoss(0.0, 60.0)
    .setWallThickness(0.0082).setMachLimit(0.7));
network.addPipe(new FlareNetworkPipe("tail B", "outlet B", "tee", 0.20, 15.0).setFittingLoss(0.0, 60.0)
    .setWallThickness(0.0082).setMachLimit(0.7));
network.addPipe(new FlareNetworkPipe("header", "tee", "drum", 0.30, 80.0).setWallThickness(0.0095)
    .setMachLimit(0.6).setRhoV2Limit(200000.0));
network.addPipe(new FlareNetworkPipe("stack", "drum", "tip", 0.30, 40.0).setElevationChange(40.0)
    .setWallThickness(0.0095).setMachLimit(0.6));
network.addNode(FlareNetworkNode.tee("tee", "tail B", 90.0)); // tail B is on the branch of the tee
network.addNode(FlareNetworkNode.horizontalKnockOutDrum("drum", 2.5, 0.5)); // diameter and liquid level, m
// open pipe end with a 0.25 m tip exit, which raises the pressure in the stack, checked against Mach 1
network.addNode(FlareNetworkNode.tip("tip").setExitDiameter(0.25).setExitMachLimit(1.0));

network.run();
double backPressure = network.getSource("PSV-A").getBackPressure(); // static pressure at the valve outlet, bara
double totalBackPressure = network.getSource("PSV-A").getTotalBackPressure(); // static plus dynamic pressure, bara
double mach = network.getPipe("stack").getOutletMach();
double tipExitMach = network.getTipExitMach();
double tipExitPressure = network.getTipExitPressure(); // bara, above atmospheric if the exit is sonic
List<String> reversed = network.getReversedPipes(); // pipes that flow against the direction given
double rhoV2 = network.getPipe("header").getMaxRhoV2(); // kg/(m s2)
List<String> violations = network.getLimitViolations(); // empty when all limits are met
List<String> warnings = network.getWarnings(); // choked pipes, liquid formation, approximations

// highest common flow of the two valves that meets the Mach, rho v2, tip exit and back-pressure limits, kg/s per valve
double maximum = network.findMaximumSourceFlow(Arrays.asList("PSV-A", "PSV-B"), 1.0, 12.0, 0.01);

// acoustic-induced vibration of the solved network (TR1951), relief case
double worstMarginDb = Tr1951AivNetwork.fromFlareNetwork(network, true).worstMarginDb(); // positive fails
```

`toJson()` returns the solution of all sources and pipes as JSON.

## Use in a process model

The network is a unit operation. A source connected to a valve reads the conditions upstream of the valve and the
flow through it every time the network runs. The outlet stream is the mixed gas at the tip.

```java
Stream relief = new Stream("relief gas", gas);
relief.setFlowRate(8.0, "kg/sec");
relief.setPressure(30.0, "bara");
relief.setTemperature(320.0, "K");
ThrottlingValve valve = new ThrottlingValve("blowdown valve", relief);
valve.setOutletPressure(2.0);

FlareHeaderNetwork header = new FlareHeaderNetwork("flare header");
header.addSource(FlareNetworkSource.fromValve("BDV", "outlet", valve));
header.addPipe(new FlareNetworkPipe("tail", "outlet", "tip", 0.3, 100.0).setMachLimit(0.7));
header.addNode(FlareNetworkNode.tip("tip"));
header.setUpdateValveOutletPressure(true); // legacy one-pass feedback to the valve
Flare flare = new Flare("flare", header.getOutletStream());

ProcessSystem process = new ProcessSystem();
process.add(relief);
process.add(valve);
process.add(header);
process.add(flare);
process.run();

double back = header.getSource("BDV").getBackPressure(); // bara
double heatRelease = flare.getHeatDuty("MW");
double utilisation = process.getCapacityUtilizationSummary().get("flare header"); // percent of the governing limit
```

- `FlareNetworkSource.fromStream` connects a source to the stream upstream of a relief device instead of a valve.
- Limits set on pipes (`setMachLimit`, `setRhoV2Limit`) and sources (`setAllowableBackPressure`) are reported as the
  capacity constraints `MACH_CONSTRAINT`, `RHO_V2_CONSTRAINT` and `BACK_PRESSURE_CONSTRAINT` of the unit, so the
  network appears in the capacity utilisation summary of the process.
- `validateSetup()` reports problems in the network definition in the standard NeqSim form.
- The process graph places the network after the valves it is connected to and before the units fed by its outlet
  stream.

### Same-step valve and header coupling

The default remains one network solution per call. `setUpdateValveOutletPressure(true)` writes the result to connected
valves, so the next process pass or time step can update their flow. To solve that pressure/flow feedback in the same
physical step, declare a bounded policy with explicit absolute and relative tolerances:

```java
header.setUpdateValveOutletPressure(true);
header.setValveCouplingIterationPolicy(
    12,     // maximum network solutions in this call
    1.0e-5, // absolute source back-pressure tolerance, bara
    1.0e-6, // absolute source mass-flow tolerance, kg/s
    1.0e-6  // relative tolerance for both quantities
);
header.runTransient(timeStepSeconds, physicalStepId);

boolean fixedPointReached = header.isValveCouplingConverged();
int solutions = header.getValveCouplingIterations();
double pressureResidualBara = header.getValveCouplingPressureResidual();
double flowResidualKgPerS = header.getValveCouplingFlowResidual();
```

After each network solution the sources are visited in their insertion order. The latest back pressure is applied to
each connected valve and its hydraulics are recalculated with zero elapsed time and the same physical-step UUID. This
uses the valve's current lift or actuator position without advancing lift, travel, latches, response clocks or the
network clock a second time. Convergence requires every source pressure and flow change to satisfy

$|x_k-x_{k-1}| \leq a + r\max(|x_k|,|x_{k-1}|)$

where $a$ is the declared absolute tolerance in bara or kg/s and $r$ is the dimensionless relative tolerance. If the
bound is exhausted, the final bounded result is retained, `isValveCouplingConverged()` is false and `getWarnings()`
contains the pressure and flow residuals. `toJson()` records the policy, iteration count, residuals and status under
`valveCoupling`. A source that reaches zero flow receives its finite solved atmospheric or header pressure, so a
connected valve does not retain stale back pressure from an earlier relieving step.

This option is a quasi-steady hydraulic fixed point. It does not add header linepack, wet-gas separation, valve sizing
certification or a physical time advance within the iteration.

## Transient calculations

`runTransient(dt, id)` solves the network for the source flows of the time step and keeps the highest values reached:
`getPeakBackPressure(source)`, `getPeakMach(pipe)`, `getPeakRhoV2(pipe)`, `getPeakTotalFlow()` and
`getTimeOfPeakTotalFlow()`. A `ProcessSystem` calls it in `runTransient()` like for other units.

The calculation is quasi-steady: no gas is accumulated in the headers. In the
[dynamic capability contract](../dynamic-capability-contract.md) the unit is therefore classified `ALGEBRAIC`: it
holds no stored physical state and is re-solved at each time step. `getResidenceTime()` is the gas inventory of
the pipes divided by the total flow. The quasi-steady result holds when the source flows change slowly compared with
that time; in the comparison case below it is 2 to 3 seconds, against minutes for a blowdown. `getGasInventory()`
and `getPipeVolume()` give the line pack that is neglected.

The flow split of the previous step is the starting point of the next, and gas properties are reused for sources
whose upstream state has not changed, so a time step costs little more than one pass through the pipes.

The unit implements `TransientStateParticipant`: `captureTransientState()` and `restoreTransientState(...)` checkpoint
and roll back its settings, source values, results, peak values and clock when a process model rejects a time step.

## Comparison with a commercial flare network solver

`FlareHeaderNetworkComparisonTest` solves a relief network with four pressure safety valves and two control valves,
61 pipes, 39 tees, a looped header (two dividing tees), a horizontal knock-out drum and a flare tip with a vendor
curve, and compares every pipe and source with the results of a commercial steady-state flare network solver (SRK,
isenthalpic flow). Four cases: the safety valves at 100, 75.8, 50 and 35 percent of their rated flow, with the
control valves unchanged. Total flow 294 to 615 t/h, back pressures 3.5 to 10 bara, Mach numbers up to 1.

Largest deviation over all pipes and sources (measured 1 December 2026):

| Quantity | 100 % | 75.8 % | 50 % | 35 % |
| --- | --- | --- | --- | --- |
| Flow in the parallel headers | 0.08 % | 0.06 % | 0.07 % | 0.18 % |
| Static pressure at pipe ends | 0.08 % | 0.09 % | 0.20 % | 0.52 % |
| Mach number | 0.004 | 0.005 | 0.006 | 0.004 |
| Temperature | 0.07 K | 0.08 K | 0.08 K | 0.08 K |
| $\rho v^2$ at pipe outlets | 0.12 % | 0.10 % | 0.15 % | 0.36 % |
| Back pressure of the sources | 0.32 % | 0.19 % | 0.27 % | 0.27 % |

The back pressure of the four safety valves agrees within 0.07 % in all cases. Each case solves in 0.4 to 1 second.

The same network was also solved with the loop pipes given as they are drawn in the reference model, where six of
them are drawn against the flow of these cases, and with every third pipe turned: the network found the six
directions and gave the same flows and pressures. With the safety valves closed and only the control valves
relieving, other loop pipes flow the other way; the network turned them and gave 1.1884 bara at the outlet of the
safety valves with 247 kg/h through each, against 1.1881 bara in the reference solver, and 5099 kg/h in the loop leg
against 5154 kg/h with the safety valves closed. In 100 solutions at random flows between zero and the rated flow,
started from the previous solution and from a new network, the back pressures agreed within 0.00004 bar (measured
1 December 2026).

Two differences were found:

- A small reducer (311 to 303 mm) at Mach 0.4 to 0.5 gives 0.2 to 0.5 % lower upstream pressure than the reference in
  the two cases with the lowest header pressure.
- In the last case a 0.075 m pipe behind a control valve is choked. Both solvers put Mach 1 at its outlet, but its
  inlet pressure differs by 13 %. The test does not compare the inlet of a pipe that the reference reports as choked.
  The pressures upstream and downstream of that pipe agree.

Three tees of the reference model pass the whole flow from a run leg into the branch and are treated there as size
changes; the comparison case uses `SIZE_CHANGE` for them. The Gardel method gives a higher loss for that flow
pattern. One tee uses constant coefficients in the reference model and `USER` coefficients (0.537 run, 1.0 branch)
in the comparison case.

## Limitations

- Single-phase gas. An equilibrium flash is run for each stream at its highest and lowest pressure and a warning is
  given if liquid is found, but the liquid is not accounted for in the pressure drop.
- Adiabatic pipes: no heat exchange with the surroundings.
- The energy balance has no kinetic-energy term, so the gas temperature does not fall as the gas accelerates. The
  pipe gradient is limited where the momentum balance of that model becomes singular (above Mach about 0.9); the
  inlet pressure of a choked pipe is approximate.
- For the same reason the pressure needed by a sonic tip exit is on the high (safe) side: 7 % above the perfect-gas
  relation for natural gas at 30 °C.
- The tip exit is a loss-free nozzle unless a loss coefficient or a vendor curve is given, so without them the back
  pressure is the lowest a tip with that exit can give.
- Size changes are sudden. A gradual reducer or expander is treated as a sudden one.
- The flow direction is found for networks where each tee joins three pipes with at most two outlets. If no set of
  directions converges, the solution is flagged as not converged with a warning that names the pipe; with
  `setAutomaticFlowDirection(false)` a wrong direction given by the user gives the same warning.
- A line held at no flow is a property of the tee loss model, which has a loss at zero branch flow; the real flow in
  such a line is small but not zero.
- Source flows are imposed by default. The opt-in same-step coupling recalculates connected valve hydraulics against
  the solved back pressure, but remains a bounded quasi-steady fixed point. Check its convergence diagnostics and
  compare the back pressure with the allowable back pressure of the valve.
- The transient calculation is quasi-steady (see above).
- A tee joins three pipes and has at most two outlets; a knock-out drum has one outlet; the network has one tip.
