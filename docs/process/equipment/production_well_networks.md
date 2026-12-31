---
title: "Production Well Networks"
description: "Modeling production well networks with IPR, chokes, tubing VLP, and multiphase pipe flow using LoopedPipeNetwork. Covers Newton-Raphson Global Gradient Algorithm with generalized resistance elements for oil and gas gathering systems."
---

Model complete production well networks — from reservoir sandface through tubing,
chokes, flowlines, and manifolds to delivery — using the `LoopedPipeNetwork`
Newton-Raphson Global Gradient Algorithm (NR-GGA) solver.

## Table of Contents

- [Overview](#overview)
- [Network Element Types](#network-element-types)
- [IPR Models](#ipr-models)
- [Choke Model](#choke-model)
- [Tubing VLP Model](#tubing-vlp-model)
- [Multiphase Pipe Flow](#multiphase-pipe-flow)
- [Building a Production Network](#building-a-production-network)
- [Transmission and Terminal Extensions](#transmission-and-terminal-extensions)
- [Solver Details](#solver-details)
- [Usage Examples](#usage-examples)
- [Results and Inspection](#results-and-inspection)
- [Artificial Lift](#artificial-lift)
- [Water Handling](#water-handling)
- [Sand and Solids Tracking](#sand-and-solids-tracking)
- [Corrosion and Integrity](#corrosion-and-integrity)
- [GHG Emissions Tracking](#ghg-emissions-tracking)
- [Large-Scale Networks](#large-scale-networks)
- [Troubleshooting](#troubleshooting)
- [Related Documentation](#related-documentation)

---

## Overview

**Location:** `neqsim.process.equipment.network`

The `LoopedPipeNetwork` class extends the basic pipeline network solver with
production-specific resistance elements. Instead of modeling every element as a
pipe segment, you can now represent each component of the production system with
its own physics:

| Element | Physics | Typical Use |
|---------|---------|-------------|
| **PIPE** | Darcy-Weisbach friction | Flowlines, export lines, risers |
| **WELL_IPR** | Inflow Performance Relationship | Reservoir-to-wellbore inflow |
| **CHOKE** | Valve flow equation (IEC 60534-style) | Wellhead/surface chokes |
| **TUBING** | Gravity + friction (VLP) | Vertical tubing strings |
| **MULTIPHASE_PIPE** | Segmented multiphase correlations | Subsea flowlines |
| **COMPRESSOR** | Gas pressure rise, power, and chart constraints | Gas compression stations |
| **PUMP** | Liquid pressure rise, pump curve, power, and NPSH | Oil export boosters |
| **REGULATOR** | Downstream pressure control | Delivery pressure control |

All element types participate in the same Newton-Raphson global gradient
solver. The Schur complement reduction handles any mix of elements in a single
network.

---

## Network Element Types

### Enum: `NetworkElementType`

```java
public enum NetworkElementType {
    PIPE,             // Standard Darcy-Weisbach pipe
    WELL_IPR,         // Inflow Performance Relationship
    CHOKE,            // Valve / choke with Kv rating
    TUBING,           // Vertical tubing with gravity + friction
    MULTIPHASE_PIPE,  // Segmented multiphase pipe flow
    COMPRESSOR,       // Gas pressure-rise edge
    PUMP,             // Liquid pressure-rise edge
    REGULATOR         // Pressure-control edge
}
```

Each element type has its own head-loss and derivative calculation, allowing
the NR-GGA solver to converge efficiently even when mixing very different
resistance characteristics (e.g., a low-resistance IPR next to a high-resistance
choke).

---

## IPR Models

The Inflow Performance Relationship describes how much fluid flows from the
reservoir into the wellbore as a function of drawdown
$\Delta P = P_{res} - P_{wf}$.

### Enum: `IPRType`

```java
public enum IPRType {
    PRODUCTIVITY_INDEX,  // Linear PI (oil or gas)
    VOGEL,               // Vogel's equation for solution-gas drive
    FETKOVICH            // Fetkovich empirical model
}
```

### Productivity Index (PI)

For oil (incompressible), the flow rate is:

$$Q = PI \times (P_{res} - P_{wf})$$

For gas (compressible), the flow is proportional to the pressure-squared
difference:

$$Q = PI_{gas} \times (P_{res}^2 - P_{wf}^2)$$

**Parameters:**

| Parameter | Method | Unit | Description |
|-----------|--------|------|-------------|
| Reservoir boundary pressure | `network.setReservoirPressure(sourceNodeName, pressure)` | bara | Updates the source node and all connected IPR elements |
| IPR stored pressure | `NetworkPipe.setReservoirPressure(double)` | Pa | Low-level element parameter; does not update the source-node boundary |
| Productivity index (oil) | `setProductivityIndex(double)` | kg/s/Pa | Oil PI |
| Gas IPR flag | `setGasIPR(boolean)` | — | Use pressure-squared formulation |
| Productivity index (gas) | `setProductivityIndex(double)` | kg/s/Pa² | Gas PI |

**Convenience method:**

```java
network.addSourceNode("reservoir", 350.0, 0.0); // pressure [bara], supply [kg/h]
network.addJunctionNode("wellhead");
network.addWellIPR("reservoir", "wellhead", "ipr1", 5e-7, false);
```

The IPR inherits its reservoir pressure from the source. Use the network-level
setter for depletion and the [sensitivity API](looped_networks#sensitivity-analysis)
for sweeps; changing only the stored IPR pressure leaves the source boundary unchanged.

### Vogel's Equation

For solution-gas-drive reservoirs below the bubble point:

$$\frac{Q}{Q_{max}} = 1 - 0.2 \left(\frac{P_{wf}}{P_{res}}\right) - 0.8 \left(\frac{P_{wf}}{P_{res}}\right)^2$$

The absolute open-flow potential $Q_{max}$ is specified instead of PI.

**Convenience method:**

```java
network.addWellIPRVogel("reservoir", "wellhead", "vogel1",
    50.0);           // Qmax [kg/s]
```

### Fetkovich Empirical Model

A generalized IPR with empirical exponent $n$ (0.5 to 1.0):

$$Q = C \times (P_{res}^2 - P_{wf}^2)^n$$

**Convenience method:**

```java
network.addWellIPRFetkovich("reservoir", "wellhead", "fetk1",
    1e-12,           // C coefficient
    0.8);            // n exponent (0.5–1.0)
```

---

## Choke Model

Two choke modes are available. Select the model before solving and check
`isProductionOptimizationApplicable()` before using its result in optimization.

| Mode | Supported use | Critical-flow behavior |
|------|---------------|------------------------|
| Default simplified equation | Subcritical screening at the template fluid density | Reports `UNSUPPORTED_CRITICAL_FLOW`; optimization rejects the point |
| `setChokeUseValveModel(true)` | Newton-Raphson, steady single-phase gas, linear opening, no attached-fitting correction | Solves the forward IEC 60534 gas capacity relation, retaining Kv/opening sensitivity |

The legacy screening equation is
$$\Delta P_{bar} = \left(\frac{3600\dot m}{\rho K_v\theta}\right)^2$$
where $\dot m$ is kg/s, $\rho$ is kg/m³, and $\theta$ is opening/100. This
historical relation omits the liquid specific-gravity factor and gas expansion;
its coefficient must not be interpreted as a qualified installed valve Kv.
Its pressure-drop cap is retained for compatibility, but a capped solution
cannot establish valid production or an optimum. A closed screening choke is
also unsupported; use the forward gas mode for shutoff.

### Gas Capacity and Critical Flow

The opt-in mode uses the same forward relation as `ThrottlingValve` with the
IEC 60534 sizing method. It flashes the physical upstream composition at the
node pressure and temperature, then converts actual volumetric flow to kg/s.
Set the upstream node temperature explicitly for the intended case.

Define the pressure-drop fraction $x=(P_1-P_2)/P_1$, with absolute pressures,
and $x_c=(\gamma/1.4)x_T$. The sizing relation uses
$$x_s=\min(x,x_c),\qquad Y=1-\frac{x_s}{3x_c}$$
so $Y=2/3$ at and beyond critical flow. At fixed upstream conditions, reducing
downstream pressure further leaves capacity unchanged; increasing effective
Kv increases capacity. The solver enforces this **flow** limit and includes
its pressure derivatives in the nodal mass-balance equations. It does not
cap the physical pressure difference across the choke.

This formulation follows [Emerson's Control Valve Handbook, chapter 5,
sections 5.9.1–5.9.4](https://www.emerson.com/is/content/emerson/es/final-control/isolation-valves/documents/control-valve-handbook-en-3661206.pdf).
The network regression compares a synthetic IPR → choke → arrival fixture
against a separately configured `ThrottlingValve`. This qualifies the network
coupling to the existing valve model; it is not an independent experimental
qualification of a production well or a multiphase choke.

| Parameter | Method | Value convention |
|-----------|--------|------------------|
| Kv | `setChokeKv(double)` | Finite, nonnegative m³/h/√bar coefficient |
| Opening | `setChokeOpening(double)` | **Percent, 0–100**, with linear characterization |
| Critical ratio | `setChokeCriticalPressureRatio(double)` | Default **0.5**; screening drop fraction or gas-mode IEC $x_T$, strictly between 0 and 1 |
| Applicability | `getChokeModelStatus()` | Last evaluated model/regime status |
| Gas capacity | `getChokeCapacityKgS()` | Signed kg/s at the last evaluated pressure pair |

```java
network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
network.getNode("wellhead").setTemperature(313.15); // K
LoopedPipeNetwork.NetworkPipe choke =
    network.addChoke("wellhead", "arrival", "choke", 10.0, 60.0);
choke.setChokeCriticalPressureRatio(0.5);
choke.setChokeUseValveModel(true);
network.run();
if (!network.isProductionOptimizationApplicable()) {
  throw new IllegalStateException(choke.getChokeModelStatus());
}
```

The gas mode supports zero/full opening and reverse flow, using the physical
upstream node. A liquid or multiphase inlet, invalid pressure, or a solver other
than Newton-Raphson raises an explicit error. It does not silently fall back to
screening. Set actual trim Kv and $x_T$ from applicable valve data; constant
$x_T$ and linear travel are assumptions, not universal valve characteristics.
Availability scales effective Kv; zero availability closes the gas choke.
Apply artificial lift to a separate network element.

`optimizeFullField()` returns `chokeModelApplicable` and a per-choke
`chokeModelStatus` map. An unsupported screening point has `converged = 0`
and NaN objective/revenue even if `isConverged()` reports an algebraic solution.
Start choke searches from an applicable point. Topside limits and other
user-defined constraints must still be checked separately.

---

## Tubing VLP Model

The tubing element models vertical lift performance (VLP), the pressure drop
in the production tubing. Together with an IPR element it forms a well model:
the Newton-Raphson solver finds the well operating point at the same time as
the rest of the gathering network, which is the nodal-analysis approach used by
commercial network tools.

### Choosing the VLP model

The model is set per tubing element with `TubingModel`:

| `TubingModel` | Method | Typical use |
|---------------|--------|-------------|
| `SIMPLIFIED` (default) | Gravity plus Darcy friction in segments, no slip between gas and liquid | Single-phase wells, fast screening |
| `BEGGS_BRILL` | `PipeBeggsAndBrills` | General multiphase, deviated wells |
| `HAGEDORN_BROWN` | `PipeHagedornBrown` | Vertical oil wells |
| `GRAY` | `PipeGray` | Gas and condensate wells |
| `MUKHERJEE_BRILL` | `PipeMukherjeeAndBrill` | Inclined multiphase wells |
| `VFP_TABLE` | `VfpTable` (Eclipse VFPPROD) | Lift curves prepared in another tool or matched to well tests |

The correlation models run the NeqSim multiphase pipe class along the tubing
from the bottomhole node pressure and temperature, flashing the fluid in each
segment, so liquid holdup and slip are included. If a correlation fails at a
trial point, the element falls back to the simplified model for that
evaluation. When the pressure runs out in a tubing or a Beggs and Brill pipe, the
trial flow is too high. No other model is used then: the head loss is
extended from the largest flow that the selected model can pass, so the solver
goes back to a lower flow. `NetworkPipe.getTubingModelStatus()` records the model
actually used:

- `TUBING_HAGEDORN_BROWN` or `TUBING_BEGGS_BRILL_GASLIFT`: the selected correlation ran.
- `TUBING_GRAY_FALLBACK_SIMPLIFIED`: the correlation failed and the simplified model was used.
  `runProcess` then has the quality gate `warning`.
- `TUBING_GRAY_FLOW_ABOVE_CAPACITY`: the pressure ran out at the last trial flow. This is not a solution.
- `TUBING_VFP_TABLE_EXTRAPOLATED`: the VFP lookup extrapolated outside the table.

The status names the model, so the other correlations give the same forms.

Methane from 250 bara with 1 kg/s/bar, 2500 m vertical tubing of 0.1 m and a 3 km line of 0.2 m, at
60 °C. The hand values are stepwise with CoolProp density and viscosity:

| Sink, bara | Hand, kg/s | `SIMPLIFIED` | `BEGGS_BRILL` |
|-----------:|-----------:|-------------:|--------------:|
| 60 | 19.55 | 19.44 | 19.91 |
| 30 | 20.20 | 20.14 | 20.75 |
| 10 | 20.39 | 20.36 | 21.05 |
| 5 | 20.41 | 20.38 | 21.09 |

```java
// Vertical oil well: reservoir -> IPR -> bottomhole -> Hagedorn-Brown tubing -> wellhead
network.addSourceNode("reservoir", 220.0, 0.0);
network.addJunctionNode("BH");
network.addFixedPressureSinkNode("WH", 20.0);
network.addWellIPR("reservoir", "BH", "ipr", 2.0e-6, false);
network.addTubing("BH", "WH", "tubing",
    2500.0,          // measured length [m]
    0.1,             // tubing ID [m]
    90.0,            // inclination [degrees from horizontal]
    LoopedPipeNetwork.TubingModel.HAGEDORN_BROWN);
network.run();
String evidence = network.getPipe("tubing").getTubingModelStatus();
```

The test `LoopedPipeNetworkTubingModelTest` checks the solved operating point
against a stand-alone `PipeHagedornBrown` run at the same rate and bottomhole
pressure.

### VFP table wells

`addTubingVfp` uses an Eclipse VFPPROD table (`'GAS' 'WGR' 'GOR'|'OGR' 'THP'`,
METRIC) as the well lift curve. The trial mass rate is converted to standard gas
rate, water-gas ratio and GOR/OGR from the network fluid flashed at 15 °C and
1.01325 bara. The table is then read at the tubing-head node pressure.

Inside the table the interpolation is multilinear. Outside the rate and THP
axes the edge segment is extrapolated linearly, so the solver still gets a
useful derivative; WGR and gas ratio are held at the nearest axis value. Both
cases set `TUBING_VFP_TABLE_EXTRAPOLATED`.

```java
VfpTable table = VfpTable.fromFile("well_A.vfp");
network.addWellIPR("reservoir", "BH", "ipr", 3.0e-14, true);
network.addTubingVfp("BH", "WH", "tubing", table);
```

### Simplified model

$$\Delta P = \rho g L \sin\alpha + f \frac{L}{D} \frac{\rho v^2}{2}$$

Where:
- $\alpha$ = inclination from horizontal (90° = vertical)
- $L$ = measured depth of tubing
- $f$ = Darcy friction factor
- $D$ = tubing internal diameter

The fluid density is taken at the upstream node, so the model does not account
for gas liberation along the tubing. Use a correlation model for oil wells
producing below the bubble point.

**Parameters:**

| Parameter | Setter on `NetworkPipe` | Unit | Description |
|-----------|------------------------|------|-------------|
| Inclination | `setTubingInclination(double)` | degrees | From horizontal |
| Segments | `setTubingSegments(int)` | — | Correlation integration segments |
| VLP model | `setTubingModel(TubingModel)` | — | See table above |
| VFP table | `setTubingVfpTable(VfpTable)` | — | Also selects `VFP_TABLE` |
| Gas-lift depth | `setGasLiftInjectionDepth(double)` | m | Below tubing top; NaN = tubing bottom |

---

## Multiphase Pipe Flow

Multiphase pipe elements use a segmented approach similar to tubing but
oriented horizontally (or at any angle). Each segment evaluates local
friction and gravity based on bulk fluid properties.

**Convenience method:**

```java
network.addMultiphasePipe("manifold", "platform", "mp1",
    15000.0,         // length [m]
    0.3);            // ID [m]
```

Pipe roughness is specified in metres throughout the network and
`PipeBeggsAndBrills` APIs. For example, commercial-steel roughness can be set
with `network.getPipe("mp1").setRoughness(4.5e-5)`.

To use Beggs–Brill for ordinary pipes added afterwards, configure the
network-wide default before calling `addPipe`:

```java
network.setPipeModelType(LoopedPipeNetwork.PipeModelType.BEGGS_BRILL);
network.addPipe("manifold", "platform", "mp1", 15000.0, 0.3);
```

The setting applies only to later `addPipe` calls. It does not change existing
pipes or elements created with specialized methods such as `addChoke` and
`addTubing`. `addMultiphasePipe` always selects Beggs–Brill explicitly.

---

## Per-edge hydraulic fidelity

Use `NetworkPipe.setHydraulicModelType` to select `BEGGS_BRILL`, `TWO_FLUID`
or `DARCY_WEISBACH` on an individual pipe without rebuilding topology.
Explicit overrides require `NEWTON_RAPHSON`. Inspect `getHydraulicModelStatus`
and the two-fluid steady convergence report before accepting results.
The tubing VLP element and dedicated transient network keep their own contracts.
See [Well and SURF Network Integration](../../fielddevelopment/SURF_NETWORK_INTEGRATION.md)
for the tested mixed-fidelity example, current-functionality audit and limitations.

## Building a Production Network

### Step-by-Step Pattern

```java
// 1. Create network and set fluid template
LoopedPipeNetwork net = new LoopedPipeNetwork("Gathering System");
SystemSrkEos gas = new SystemSrkEos(288.15, 100.0);
gas.addComponent("methane", 0.85);
gas.addComponent("ethane", 0.10);
gas.addComponent("propane", 0.05);
gas.setMixingRule("classic");
net.setFluidTemplate(gas);

// 2. Add reservoir nodes (SOURCE, fixed pressure)
net.addSourceNode("res1", 350.0, 0.0);  // P=350 bara, demand=0

// 3. Add delivery node (SINK, fixed pressure)
net.addFixedPressureSinkNode("separator", 50.0);

// 4. Add intermediate junction nodes
net.addJunctionNode("wellhead");
net.addJunctionNode("downstream_choke");

// 5. Add production elements
net.addWellIPR("ipr", "res1", "wellhead", 350.0, 5e-7, false);
net.addChoke("choke", "wellhead", "downstream_choke", 150.0, 0.8, 0.7);
net.addPipe("downstream_choke", "separator", "flowline", 5000.0, 0.2);

// 6. Configure solver
net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
net.setTolerance(500.0);       // Pa
net.setMaxIterations(500);

// 7. Solve
net.run();

// 8. Inspect results
System.out.println("Converged: " + net.isConverged());
System.out.println("Well rate: " + net.getPipeFlowRate("ipr") + " kg/hr");
System.out.println("WHP: " + net.getNodePressure("wellhead") + " bara");
```

### Multi-Well Gathering Network

```
     [Res 1]            [Res 2]
        │                   │
    (IPR 1)             (IPR 2)
        │                   │
     [WH 1]             [WH 2]
        │                   │
    (Choke 1)           (Choke 2)
        │                   │
     [DS 1]             [DS 2]
        │                   │
    (Pipe 1)            (Pipe 2)
        │                   │
        └───────┬───────────┘
                │
           [Manifold]
                │
           (Export Pipe)
                │
          [Separator]
```

```java
LoopedPipeNetwork net = new LoopedPipeNetwork("Multi-Well");
net.setFluidTemplate(gas);

// Well 1: high-pressure, high-PI
net.addSourceNode("res1", 350.0, 0.0);
net.addJunctionNode("wh1");
net.addJunctionNode("ds1");
net.addWellIPR("ipr1", "res1", "wh1", 350.0, 8e-13, true);   // gas IPR
net.addChoke("choke1", "wh1", "ds1", 150.0, 0.8, 0.7);
net.addPipe("ds1", "manifold", "pipe1", 5000.0, 0.2);

// Well 2: lower-pressure, lower-PI
net.addSourceNode("res2", 280.0, 0.0);
net.addJunctionNode("wh2");
net.addJunctionNode("ds2");
net.addWellIPR("ipr2", "res2", "wh2", 280.0, 5e-13, true);
net.addChoke("choke2", "wh2", "ds2", 150.0, 0.6, 0.7);
net.addPipe("ds2", "manifold", "pipe2", 8000.0, 0.2);

// Gathering
net.addJunctionNode("manifold");
net.addFixedPressureSinkNode("separator", 50.0);
net.addPipe("manifold", "separator", "export", 10000.0, 0.3);

// Solve
net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
net.setTolerance(500.0);
net.setMaxIterations(500);
net.run();
```

---

## Transmission and Terminal Extensions

The production-network solver also supports heterogeneous transmission and
terminal studies:

- conservative component-molar-flow mixing by component identity;
- optional edge-local composition and thermal/hydraulic coupling;
- distance/elevation, ambient-temperature, and heat-transfer profiles;
- typed gas/oil quality profiles at any named node;
- bounded whole-network decisions and hard/soft constraints;
- multi-period gas linepack and nominations;
- first-class liquid pump/booster edges;
- crude assays, parcels, tanks, blends, and cargo schedules.

For liquid pump shut-out, pressure-driven parallel trains, liquid choke
characteristics, and Darcy pipe fittings, see [Oil pipeline and terminal
operations](../oil_network_operations.md#liquid-pump-and-booster-edges).

Legacy hydraulics use one `fluidTemplate` for all edges. Enable coupled mode
only when source composition, condensation, compression temperature, or heat
transfer can materially change allocation:

```java
network.setCompositionalHydraulicsEnabled(true);
network.setThermalHydraulicsEnabled(true);
network.setCouplingMaxIterations(20);
network.setCouplingTolerances(1.0e-5, 100.0);
network.run();

NetworkCouplingReport report =
    network.getNetworkCouplingReport();
```

At a mixing node, component molar flows are conserved and aligned by component
name. The mixed fluid is pressure/enthalpy flashed and initialized. Loops use a
synchronous fixed-point iteration. Incompatible EOS classes, mixing rules, or
pseudo-component definitions fail explicitly.

Use the dedicated guides for units, assumptions, API examples, JSON behavior,
and limitations:

- [Gas Network Operations and Optimization](../gas_network_operations)
- [Oil Pipeline and Terminal Operations](../oil_network_operations)
- [Pipeline Network Optimization](../pipeline_network_optimization)

The NCS-style examples use synthetic compositions, capacities, quality limits,
and nominations. Current operator data, approved assays, commercial
agreements, and validated asset models remain controlling.

---

## Solver Details

### Newton-Raphson Global Gradient Algorithm

The production network solver uses the NR-GGA (Todini & Pilati, 1988)
extended for generalized resistance elements. The system is formulated as:

$$\begin{bmatrix} D & -A^T \\ A & 0 \end{bmatrix} \begin{bmatrix} \delta Q \\ \delta H \end{bmatrix} = \begin{bmatrix} -f_1 \\ -f_2 \end{bmatrix}$$

Where:
- $D$ = diagonal matrix of $dh/dQ$ derivatives
- $A$ = node-pipe incidence matrix
- $f_1$ = head-loss residuals per element
- $f_2$ = mass-balance residuals at nodes

For **pipe** elements, $f_1$ uses the Darcy-Weisbach resistance inline:

$$f_1 = D_i Q_i + (H_{from} - H_{to})$$

For **production** elements (IPR, choke, tubing), $f_1$ compares the
element-specific head loss to the available pressure difference:

$$f_1 = h_{element}(Q_i) - (P_{from} - P_{to})$$

The Schur complement reduces the $(np + nn) \times (np + nn)$ system to
an $nn \times nn$ system for node heads, then back-substitutes for flows.

### Element slope, dead wells and shut-in wells

The diagonal $D$ holds the slope $dh/dQ$ of each element. For tubing, risers and other elements with a static
head the slope is taken from a one-sided finite difference of the element pressure loss. The static head is then
not part of the slope. The earlier secant estimate $2h/Q$ included the static head, which made the slope one to
two orders of magnitude too large for a well tubing and unbounded at zero flow. Networks with wells then needed
several hundred iterations, and an element could not pass through zero flow.

Three consequences for a gathering network:

- **A well below its lift limit converges with a negative inflow rate.** The inflow relations are symmetric, so a
  reservoir pressure below the flowing bottomhole pressure gives cross-flow into that reservoir. Read a negative
  rate on a `WELL_IPR` element as a well that cannot lift against the network back pressure.
- **A fully closed choke shuts the well in.** `setChokeOpening(0.0)` removes the choke from the Newton system in
  the same way as zero availability. The status is `CLOSED`, the well rate is zero, the bottomhole node sits at
  reservoir pressure and the wellhead node at the shut-in wellhead pressure. If the closed choke isolates
  a section from every fixed-pressure node, its absolute pressure is undetermined. The Newton solver raises an
  exception naming the node and choke, and the JSON solver reports `CALCULATION_FAILED`.
- **Hardy Cross and the sequential solver reject well networks.** They only distribute prescribed rates through
  passive pipes. With a `WELL_IPR`, `TUBING` or `CHOKE` element, or with a fixed-pressure sink, `run()` throws an
  `IllegalStateException` that names `SolverType.NEWTON_RAPHSON`. `HARDY_CROSS` is still the default solver type,
  so select Newton-Raphson explicitly.

Set the tolerance to what the element models can resolve. The default is $10^{-6}$ Pa. Multiphase correlations
level out near 10–100 Pa, so use `setTolerance(100.0)` with Beggs-Brill pipes or lift correlations and check
`isConverged()` after every run. `run()` logs a failed convergence; it does not throw.

Newton relaxation uses the pressure and continuity residuals of the current iterate, including the
initial guess. In the two-well regression at 260/255 bara reservoir pressure and 30 bara host pressure,
Hagedorn–Brown tubing and Beggs–Brill lines retain the reference rates of 28.764 and 18.486 kg/s
at a 10 Pa tolerance. Check the reported correlation status as well as convergence.

### Temperature from reservoir to host

By default the network is isothermal: multiphase elements use each node's own temperature, 15 °C unless set, and
a source temperature is not carried downstream. `setThermalHydraulicsEnabled(true)` alone adds heat transfer along
the pipes but still starts every edge from its upstream node temperature. For a well-to-host temperature profile:

```java
network.setCompositionalHydraulicsEnabled(true);
network.setThermalHydraulicsEnabled(true);
SystemInterface reservoirFluid = fluid.clone();
reservoirFluid.setTemperature(353.15);
network.setNodeFluid("W1_res", reservoirFluid);   // one per source node
```

The node mixing pass starts from the fluids assigned to the source nodes. A Beggs–Brill pipe uses the mixed
fluid temperature at its hydraulic inlet, including when flow reverses through an edge. Read that temperature
from `getNodeFluid(name).getTemperature()`. The node accessor `NetworkNode.getTemperature()` returns the configured
input temperature. Uniform pipes and pipes with a route profile use this configured upstream temperature when no
mixed state is available. The coupled solve is much slower than the isothermal one.

### JSON entry point

Node names must be unique within `nodes`, and element names within `elements`. A duplicate returns
`INVALID_DEFINITION` before solving.

Numerical inputs must be finite. Use a positive `tolerance_Pa` and positive 32-bit integer values for
`maxIterations` and pipe `segments`. Invalid values return `INVALID_DEFINITION` before the solve.

`WellNetworkJsonSolver.solve(String)` builds and solves a network from one JSON definition and returns JSON. It
uses the builder methods on this page and Newton-Raphson. An MCP client can call it through the generic capability
tool: `runCapability` with `action: "invoke"`, `className:
"neqsim.process.equipment.network.WellNetworkJsonSolver"`, `methodName: "solve"` and the definition as the single
argument. That tool stops a calculation after 5 seconds and accepts a definition of up to 16 384 characters, so use
the simplified tubing model and `DARCY_WEISBACH` pipes there and run correlation models from Java or Python.

```json
{
  "fluid": {"model": "SRK", "temperature_C": 80.0, "pressure_bara": 250.0,
            "components": {"methane": 0.45, "propane": 0.10, "n-heptane": 0.20, "nC10": 0.25}},
  "settings": {"tolerance_Pa": 100.0, "maxIterations": 100, "thermal": false},
  "nodes": [
    {"name": "W1_res", "type": "source", "pressure_bara": 260.0, "temperature_C": 80.0, "elevation_m": -2850.0},
    {"name": "W1_bh", "type": "junction", "elevation_m": -2850.0},
    {"name": "W1_wh", "type": "junction", "elevation_m": -350.0},
    {"name": "template", "type": "junction", "elevation_m": -350.0},
    {"name": "host", "type": "sink", "pressure_bara": 30.0, "elevation_m": 25.0}],
  "elements": [
    {"name": "W1_ipr", "type": "wellIPR", "from": "W1_res", "to": "W1_bh", "productivityIndex_kg_s_bar": 1.2},
    {"name": "W1_tubing", "type": "tubing", "from": "W1_bh", "to": "W1_wh", "length_m": 2800.0,
     "diameter_m": 0.124, "inclination_deg": 63.0, "model": "HAGEDORN_BROWN"},
    {"name": "W1_choke", "type": "choke", "from": "W1_wh", "to": "template", "kv": 120.0, "opening_percent": 100.0},
    {"name": "flowline", "type": "pipe", "from": "template", "to": "host", "length_m": 8000.0,
     "diameter_m": 0.2032, "hydraulicModel": "BEGGS_BRILL"}]
}
```

| Field | Meaning |
|-------|---------|
| node `type` | `source` (fixed pressure), `junction`, or `sink` with `pressure_bara` (fixed pressure) or `rate_kg_hr` |
| fluid `tbpFractions` | petroleum cuts, see below |
| node `fluid` | name of an entry under top-level `fluids`; turns on composition mixing |
| `wellIPR` | `productivityIndex_kg_s_bar` for liquid inflow, `productivityIndex_kg_s_bar2` for gas |
| `tubing` `model` | `SIMPLIFIED`, `BEGGS_BRILL`, `HAGEDORN_BROWN`, `GRAY`, `MUKHERJEE_BRILL`, `VFP_TABLE` |
| `tubing` `vfpTable` | VFPPROD text for `VFP_TABLE`. `length_m` and `diameter_m` are then not needed |
| `tubing` gas lift | `gasLiftRate_kg_hr` or `gasLiftRate_Sm3_day`, and `gasLiftDepth_m` (default: tubing bottom) |
| `liftGas` | top-level fluid with the lift-gas composition. The default is the produced gas |
| `pipe` `hydraulicModel` | `BEGGS_BRILL` (default), `DARCY_WEISBACH`, `TWO_FLUID` |
| pipe thermal fields | `heatTransferCoefficient_W_m2K`, `ambientTemperature_C`, `wallThickness_m` |
| `settings.thermal` | carries source temperature downstream and applies pipe heat transfer |
| `settings.couplingFlowTolerance_kg_s` | largest accepted change of any element rate between two outer iterations, default 1e-6 kg/s |
| `settings.couplingPressureTolerance_Pa` | largest accepted change of any node pressure between two outer iterations, default 10 Pa |
| `settings.couplingMaxIterations` | limit of the outer loop, default 20 |
| `settings.timeout_ms` | optional positive integer solve budget, checked cooperatively between iterations and thermal edges, not during a flash |

#### Coupling tolerances for thermal and multi-fluid networks

A network with `thermal`, `compositional` or a fluid per well has two loops. The inner loop solves the hydraulics to
`tolerance_Pa`. The outer loop repeats it with updated fluid properties until rates and pressures stop changing. The
default outer tolerances are tight, and Beggs-Brill with multiphase flashes can have more numerical noise than that, so a
large network can return `not_converged` with an inner residual below `tolerance_Pa`.

The reply then shows which loop stopped the calculation. `coupling` holds `outerIterations`, `flowResidual_kg_s`,
`pressureResidual_Pa`, `temperatureResidual_K`, the tolerances in use, and `unmetCriteria` with any of `hydraulic`,
`compositionAndTemperature`, `couplingFlow` and `couplingPressure`. If only the last two are listed, choose tolerances
that suit the study, for example:

```json
"settings": {"tolerance_Pa": 200.0, "thermal": true, "couplingFlowTolerance_kg_s": 0.02,
             "couplingPressureTolerance_Pa": 2000.0, "couplingMaxIterations": 20}
```

Compare the reported residuals with the accuracy you need before you use the result.

Set `fluid.temperature_C` explicitly even with `thermal: false`. An uncoupled run is
isothermal at this temperature, reports it as `fluidTemplateTemperature_C`, and uses it for
every node that has no `temperature_C` of its own. 15 °C is used, with a warning, when the
field is missing. Two methane sources at 80 bara that deliver through 1 km and 3 km of 0.2 m
Beggs–Brill pipe to 70 bara give:

| `fluid.temperature_C` | Rate per source, kg/s | Upstream density, kg/m³ | Upstream velocity, m/s |
| --- | --- | --- | --- |
| 5 | 11.503 | 65.99 | 5.55 |
| 15 | 11.159 | 62.03 | 5.73 |
| 30 | 10.715 | 57.12 | 5.97 |
| 90 | 9.451 | 44.35 | 6.78 |

NeqSim 3.32.0 and earlier solve Beggs–Brill pipes and tubing at 15 °C here, whatever the
fluid declares, unless the node has a `temperature_C`. A node temperature that differs from the
fluid in an uncoupled run gives a warning, because Darcy–Weisbach pipes and chokes do not use it.

`flowRegime` is `BB-SinglePhase` when a Beggs–Brill pipe carries only gas or only liquid in
every increment, and `BB-Multiphase` otherwise. `status` names the selected correlation.

For large thermal cases use `streamSimulation` with `action: startWellNetwork`
and the definition under `network`, then `pollResults` with the returned
`operationId`. Preflight warns about repeated flashes; it cannot certify
field-scale runtime or convergence. Leave headroom below the client timeout:
a transport disconnect cannot be diagnosed by the solver. `NETWORK_TIMEOUT`
identifies an exhausted solve budget, `NETWORK_FLASH_FAILED` reports the local
element and node for hydraulic state failures, and `NETWORK_NOT_CONVERGED`
identifies the largest head and mass residual locations when available.
These locations describe the last iterate, not necessarily the root cause.

#### Petroleum cuts in network fluids

`fluid` and each entry under `fluids` accept `tbpFractions`, in the format of the `runProcess` fluid block:

```json
"fluid": {"model": "SRK", "temperature_C": 80.0, "pressure_bara": 150.0,
          "components": {"methane": 0.45, "propane": 0.10},
          "tbpFractions": [
            {"name": "C7", "moleFraction": 0.20, "molarMass_kg_mol": 0.100, "density_g_cm3": 0.74},
            {"name": "C15", "moleFraction": 0.25, "molarMass_kg_mol": 0.210, "density_g_cm3": 0.83}]}
```

The Pedersen correlations give the critical properties. Wells that mix need the same cuts, with the same molar mass and
density, in each fluid; only the amounts may differ. `arrivalProcess` returns the cuts in the same format. Versions up to
3.32.0 ignored `tbpFractions` without a message. `plusFraction`, `characterizedComponents` and E300 input are refused, so
split a plus fraction first.

The result has `status` (`success`, `not_converged` or `error`), `iterations`, `maxResidual_Pa`,
`massBalanceError`, a pressure and temperature per node, and rate, pressure drop and model status per element. A
well reports `FLOWING`, `NO_FLOW` or `CROSS_FLOW`. A `not_converged` result holds the last iterate and is not an
operating point. `toJson()` and `fromJson()` on `LoopedPipeNetwork` now also carry the inflow parameters and the
tubing inclination, model and segment count, so a replayed well network gives the same solution. A VFP lift table
is runtime data and must be bound again with `addTubingVfp`.

#### Gas lift and VFP tables in JSON

```json
"liftGas": {"temperature_C": 80.0, "pressure_bara": 100.0, "components": {"methane": 0.9, "ethane": 0.1}},
"elements": [
  {"name": "W1_tubing", "type": "tubing", "from": "W1_bh", "to": "W1_wh", "length_m": 2500.0, "diameter_m": 0.1,
   "model": "BEGGS_BRILL", "gasLiftRate_Sm3_day": 50000.0, "gasLiftDepth_m": 2000.0}]
```

`gasLiftDepth_m` is the measured depth below the tubing top. Gas lift needs a correlation model. The lift gas changes the
pressure loss of the tubing only: the reported rates and the downstream pipes exclude it, and the reply has a warning.
Add a gas source at the wellhead if the flowline must carry the gas. A VFP table has one fixed lift quantity, so a
gas-lift rate together with `VFP_TABLE` is refused. The text of `vfpTable` follows the same rules as
`VfpTable.fromString`: gas rate, WGR and OGR or GOR axes. The reply warns when the solution is outside the table axes and
gives no velocity for the element. Versions up to 3.32.0 ignored the gas-lift fields without a message.

### Adaptive Relaxation

The solver uses adaptive under-relaxation for stability:

| Iteration Range | Residual Condition | Relaxation Factor |
|----------------|-------------------|-------------------|
| 1–5 | $> 10^6$ Pa | 0.3 |
| 6–15 | $> 10^4$ Pa | 0.6 |
| After 15 | Any | 1.0 (full Newton) |

### Flow Initialization

Production elements get physics-based initial flow estimates:

- **IPR**: $Q_0 = PI \times (P_{res} - P_{sink})/2$
- **Choke**: $Q_0 = K_v \times \theta \times \sqrt{\Delta P_{est} \times \rho}$
- **Pipe**: $Q_0$ from Darcy-Weisbach with estimated velocity

Pressures at free nodes are initialized by BFS propagation from
fixed-pressure nodes (sources and sinks).

---

## Usage Examples

### Example 1: Single Well with PI

```java
LoopedPipeNetwork net = new LoopedPipeNetwork("Single Well PI");
net.setFluidTemplate(gas);

net.addSourceNode("reservoir", 350.0, 0.0);
net.addJunctionNode("wellhead");
net.addFixedPressureSinkNode("separator", 40.0);

net.addWellIPR("ipr", "reservoir", "wellhead", 350.0, 5e-7, false);
net.addPipe("wellhead", "separator", "flowline", 5000.0, 0.2);

net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
net.setTolerance(100.0);
net.setMaxIterations(200);
net.run();

double wellRate = net.getPipeFlowRate("ipr");     // kg/hr
double whp = net.getNodePressure("wellhead");      // bara
```

### Example 2: Vogel IPR

```java
net.addWellIPRVogel("vogel", "reservoir", "wellhead", 350.0, 50.0);
```

### Example 3: Complete Well System

IPR + tubing + choke + flowline in series:

```java
LoopedPipeNetwork net = new LoopedPipeNetwork("Complete Well");
net.setFluidTemplate(gas);

net.addSourceNode("reservoir", 400.0, 0.0);
net.addJunctionNode("bottomhole");
net.addJunctionNode("wellhead");
net.addJunctionNode("ds_choke");
net.addFixedPressureSinkNode("separator", 40.0);

net.addWellIPR("ipr", "reservoir", "bottomhole", 400.0, 5e-7, false);
net.addTubing("tubing", "bottomhole", "wellhead", 3000.0, 0.1, 90.0, 10);
net.addChoke("choke", "wellhead", "ds_choke", 150.0, 0.7, 0.7);
net.addPipe("ds_choke", "separator", "flowline", 5000.0, 0.2);

net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
net.setTolerance(500.0);
net.setMaxIterations(500);
net.run();
```

### Example 4: Choke Sensitivity Study

Sweep choke opening from 10% to 100% and observe how production rate
and wellhead pressure respond:

```java
double[] openings = {0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0};
for (double opening : openings) {
    net.getNetworkPipe("choke").setChokeOpening(opening);
    net.run();
    System.out.printf("Opening=%.0f%%  Q=%.0f kg/hr  WHP=%.1f bara%n",
        opening * 100,
        net.getPipeFlowRate("ipr"),
        net.getNodePressure("wellhead"));
}
```

---

## Results and Inspection

### Solution Summary

```java
// JSON-like summary of the network solution
String summary = net.getSolutionSummary();
```

Returns a map with keys:
- `converged` (boolean)
- `iterations` (int)
- `maxResidual_Pa` (double)
- `tolerance_Pa` (double)
- `nodePressures_bara` (map of node name to pressure)
- `pipeFlowRates_kghr` (map of pipe name to flow rate)
- `massBalanceError_kgs` (double)

### Element Inspection

```java
// Inspect each element's type and calculated values
for (String pipeName : net.getPipeNames()) {
    NetworkPipe pipe = net.getNetworkPipe(pipeName);
    System.out.printf("%-12s type=%-18s flow=%10.0f kg/hr%n",
        pipeName,
        pipe.getElementType(),
        net.getPipeFlowRate(pipeName));
}
```

### Hydraulic Report

```java
// Detailed pipe-by-pipe hydraulic report
String report = net.getHydraulicReport();
```

### Mass Balance

```java
// Verify mass balance at every node
String massBalance = net.getMassBalanceReport();
```

---

## Artificial Lift

The `LoopedPipeNetwork` supports four artificial lift methods that inject
additional energy into wells to increase production. Each method applies a
pressure boost in the NR-GGA solver's `calculateHeadLoss()` step.

### Lift Types

| Type | Enum Value | Method | Typical Application |
|------|-----------|--------|---------------------|
| Gas lift | `GAS_LIFT` | `setGasLift()` | High GOR wells, offshore |
| ESP | `ESP` | `setESP()` | High-rate wells, deepwater |
| Jet pump | `JET_PUMP` | `setJetPump()` | Low-rate, deviated wells |
| Rod pump | `ROD_PUMP` | `setRodPump()` | Onshore, low-rate stripper wells |

### API

```java
// Gas lift: inject gas to reduce hydrostatic gradient
net.setGasLift("W3", 500.0);              // 500 kg/hr gas lift rate

// ESP: electrical submersible pump
net.setESP("W4", 80.0, 0.55);             // 80 kW power, 55% efficiency

// Jet pump: Venturi-based downhole pump
net.setJetPump("W5", 600.0, 0.40);        // 600 kW nozzle power, 40% efficiency

// Rod pump: sucker-rod beam pump
net.setRodPump("W6", 30.0, 0.35);         // 30 kW motor, 35% efficiency

// Query totals
double totalGL = net.getTotalGasLiftRate();   // kg/hr
double totalESP = net.getTotalESPPower();     // kW
```

### Effect on Solver

Each artificial lift type converts its input energy (gas injection rate or
electrical power) to a pressure boost $\Delta P_{lift}$ that is subtracted from
the well element's head loss. For example, gas lift reduces the effective
hydrostatic gradient, while ESP/jet/rod pump add a direct pressure rise to the
well's IPR resistance.

The gas-lift boost is a screening factor (up to 50 % head-loss reduction). On a
tubing element with a correlation `TubingModel` it is not used. Instead the lift
gas is mixed into the tubing at the injection depth, and the upper tubing
section is calculated with the reservoir fluid plus lift gas, so the optimum and
the decline at excess lift gas follow from the correlation:

```java
SystemInterface liftGas = new SystemSrkEos(353.15, 100.0);
liftGas.addComponent("methane", 0.9);
liftGas.addComponent("ethane", 0.1);
liftGas.setMixingRule("classic");
network.setLiftGasFluid(liftGas);   // default: produced gas phase at the valve

NetworkPipe tubing = network.getPipe("tubing");   // BEGGS_BRILL tubing
tubing.setArtificialLiftType(LoopedPipeNetwork.ArtificialLiftType.GAS_LIFT);
tubing.setGasLiftRate(1.0);                  // kg/s
tubing.setGasLiftInjectionDepth(2000.0);     // m below tubing top
network.run();

// Gas-lift performance curve with network back-pressure, for GasLiftNetworkOptimizer
double[] lift = {0.0, 50000.0, 100000.0};    // Sm3/day
double[] oil = network.calculateGasLiftResponse("tubing", "ipr", lift);   // Sm3/day
GasLiftPerformanceCurve curve = new GasLiftPerformanceCurve(lift, oil);
```

The lift gas is not added to downstream network elements. If the flowline must
carry it, add it as a separate source at the wellhead.

---

## Water Handling

Track produced water, water injection, and water breakthrough per well.

### API

```java
// Set water cut on a well (fraction, 0-1)
net.setWaterCut("W1", 0.15);       // 15% water cut
net.setWaterCut("W2", 0.40);       // 40% water cut

// Add water injection support
// addWaterInjection(sourceNode, reservoirNode, elementName, rateKgHr)
net.addWaterInjection("WI_supply", "R2", "WI-W2", 2000.0);

// Water breakthrough tracking
// setWaterBreakthrough(elementName, breakthroughWC, finalWC, currentWC)
net.setWaterBreakthrough("W1", 0.10, 0.65, 0.10);

// Calculate water balance (after run)
Map<String, double[]> wb = net.calculateWaterBalance();
// Per node: [0] = water production (kg/hr), [1] = injection (kg/hr), [2] = net

double totalProd = net.getTotalWaterProduction();   // kg/hr
double totalInj  = net.getTotalWaterInjection();    // kg/hr
```

---

## Sand and Solids Tracking

Per-element sand production, erosion rate (DNV RP O501), and deposition
tracking with configurable limits and violation reporting.

### API

```java
net.setSandRate("W1", 3.0);             // 3 kg/hr sand production
net.setSandRate("W2", 12.0);            // 12 kg/hr

net.setMaxAllowableSandRate(10.0);      // kg/hr limit
net.setMaxAllowableErosionRate(5.0);    // mm/yr limit

net.run();
Map<String, double[]> sand = net.calculateSandTransport();
// Per element: [0] = sand rate (kg/hr), [1] = concentration (kg/m3),
//              [2] = erosion rate (mm/yr), [3] = deposition rate (mm/yr)

List<String> violations = net.getSandViolations();
```

### Erosion Model (DNV RP O501)

$$
E = K \cdot C_{sand} \cdot v^{2.6} \cdot d_p^{0.2} \cdot 3600 \cdot 8760
$$

where $E$ is erosion rate (mm/yr), $K$ is the material factor, $C_{sand}$ is
sand concentration (kg/m3), $v$ is flow velocity (m/s), and $d_p$ is particle
diameter (m). Deposition is flagged when velocity falls below 1 m/s.

---

## Corrosion and Integrity

Inline CO2/H2S corrosion rate estimation with two industry-standard models
and remaining wall life calculation.

### API

```java
// Set corrosive gas composition on a pipe or well
net.setCorrosiveGas("trunk", 0.035, 0.002);  // 3.5 mol% CO2, 0.2 mol% H2S
net.setCorrosionModel("trunk", "NORSOK");     // "DEWAARD" (default) or "NORSOK"

net.setMinAllowableWallLife(20.0);  // years

net.run();
Map<String, double[]> corr = net.calculateCorrosion();
// Per element: [0] = corrosion rate (mm/yr), [1] = pCO2 (bar),
//              [2] = remaining wall life (yr)

List<String> violations = net.getCorrosionViolations();
```

### de Waard-Milliams Model

$$
\log_{10}(V_{corr}) = 5.8 - \frac{1710}{T} + 0.67 \cdot \log_{10}(p_{CO_2})
$$

where $T$ is temperature (K) and $p_{CO_2}$ is CO2 partial pressure (bar).
An H2S multiplier $(1 + 2 \cdot y_{H_2S}/y_{CO_2})$ is applied when H2S is present.

### NORSOK M-506 Model

$$
V_{corr} = K_t \cdot f_{CO_2}^{0.62} \cdot \left(\frac{S}{19}\right)^{0.146}
$$

where $K_t$ is a temperature-dependent factor, $f_{CO_2}$ is CO2 fugacity,
and $S$ is the wall shear stress (Pa). The NORSOK model generally predicts
lower rates than de Waard-Milliams and accounts for protective scale formation.

---

## GHG Emissions Tracking

Calculate CO2 and methane emissions per compressor station with field-level
totals, annual figures, and emissions intensity.

### API

```java
net.setCO2EmissionFactor(2.75);     // kg CO2 per kg fuel gas (default)
net.setMethaneSlipFactor(0.02);     // 2% methane slip (default)

net.run();

// Set compressor power (if not computed by the solver)
net.getPipe("booster").setCompressorPower(1500.0);  // kW

Map<String, double[]> em = net.calculateEmissions();
// Per compressor: [0] = CO2 (kg/hr), [1] = CH4 slip (kg/hr),
//                 [2] = CO2-eq (kg/hr), [3] = power (kW), [4] = fuel gas (kg/hr)

double totalCO2eq = net.getTotalCO2Emissions();        // kg/hr
double annual     = net.getAnnualCO2EmissionsTonnes();  // tonnes/yr
double intensity  = net.getEmissionsIntensity();        // kgCO2-eq/tonne product
```

### Emission Factors

| Parameter | Default | Units | Source |
|-----------|---------|-------|--------|
| CO2 emission factor | 2.75 | kgCO2/kg fuel | Natural gas combustion |
| Methane slip | 2% | fraction | Gas turbine typical |
| Methane GWP | 28 | - | IPCC AR5 (100-yr) |
| Fuel gas heat rate | 10,000 | kJ/kWh | Gas turbine typical |
| LHV natural gas | 48,000 | kJ/kg | - |

### Calculations

$$
\dot{m}_{fuel} = \frac{P \cdot HR}{LHV \cdot 3600}
$$

$$
CO_{2,eq} = \dot{m}_{fuel} \cdot EF_{CO_2} + \dot{m}_{fuel} \cdot f_{slip} \cdot GWP_{CH_4}
$$

where $P$ is compressor power (kW), $HR$ is heat rate (kJ/kWh),
$LHV$ is LHV (kJ/kg), $EF_{CO_2}$ is the CO2 emission factor,
$f_{slip}$ is methane slip fraction, and $GWP_{CH_4}$ is the methane global
warming potential.

---

## Large-Scale Networks

The NR-GGA solver handles networks with 100+ wells efficiently. The Schur
complement reduction keeps the system matrix size proportional to the number
of independent loops, not the total number of elements.

### Scaling Example

```java
LoopedPipeNetwork net = new LoopedPipeNetwork("large");
net.setFluidTemplate(gas);
net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
net.setMaxIterations(500);
net.setTolerance(500.0);

// 6 manifolds, 20 wells each = 120 wells
for (int m = 0; m < 6; m++) {
    net.addJunctionNode("MF" + (m + 1));
    for (int w = 0; w < 20; w++) {
        double resP = 230.0 + random(-30, 30);
        double pi = 5e-13 * random(0.5, 2.0);
        net.addSourceNode("R" + m + "_" + w, resP, 0.0);
        net.addWellIPR("R" + m + "_" + w, "MF" + (m + 1),
                        "W" + m + "_" + w, pi, true);
    }
}

// Star topology: manifolds to hub to export
net.addJunctionNode("hub");
for (int m = 0; m < 6; m++) {
    net.addPipe("MF" + (m + 1), "hub", "trunk" + (m + 1),
                5000.0 + m * 3000.0, 0.3);
}
net.addFixedPressureSinkNode("export", 70.0);
net.addPipe("hub", "export", "export_line", 30000.0, 0.4);

net.run();
// Typically converges in 15-20 iterations, < 0.1 s
```

### Performance Benchmarks

| Network Size | Wells | Elements | Iterations | Time |
|-------------|-------|----------|-----------|------|
| Small | 4 | 10 | 8-12 | < 0.01 s |
| Medium | 20 | 50 | 12-15 | < 0.03 s |
| Large | 120 | 300+ | 15-20 | < 0.1 s |

---

## Troubleshooting

### Common Issues

| Symptom | Likely Cause | Fix |
|---------|-------------|-----|
| Non-convergence with choke | Kv too small for the flow | Increase Kv or reduce flow rate |
| Unsupported critical screening point | Legacy pressure-drop cap has no flow-capacity relation | Use the supported single-phase gas valve mode or retain a subcritical screening case |
| Zero flow from IPR | Separator pressure > reservoir pressure | Check node pressures |
| Negative flow in tubing | Wrong node ordering | Ensure from-node is bottomhole |
| Slow convergence | Large pressure span in network | Increase maxIterations to 500 |

### Choosing Tolerances

For **pipe-only** networks (water distribution, gas transmission):
- Tolerance: 0.001–1.0 Pa
- MaxIterations: 50–200

For **production networks** with chokes and IPR elements:
- Tolerance: 100–500 Pa
- MaxIterations: 200–500

The larger tolerance is needed because choke elements have steep
resistance curves that amplify small flow changes into large
pressure residuals.

---

## Related Documentation

- [Looped Pipeline Networks](looped_networks) — Hardy Cross and NR-GGA solver fundamentals
- [Pipeline Networks (Basic)](networks) — PipeFlowNetwork and WellFlowlineNetwork
- [Pipelines](pipelines) — Individual pipeline modeling with Beggs-Brill, OLGA
- [Production Network Notebook](https://github.com/equinor/neqsim/blob/master/examples/notebooks/production_well_network.ipynb) — 8 worked examples with plots
- [Looped Network Notebook](https://github.com/equinor/neqsim/blob/master/examples/notebooks/looped_pipe_network.ipynb) — 6 examples of pipe-only networks

---

## API Reference

### Convenience Methods on LoopedPipeNetwork

```java
// Default model for ordinary pipes added afterwards
void setPipeModelType(PipeModelType type)

// Ordinary pipe using the configured default model
NetworkPipe addPipe(String fromNode, String toNode, String pipeName,
    double length_m, double diameter_m)

// Well IPR (oil or gas PI model)
void addWellIPR(String name, String fromNode, String toNode,
    double reservoirPressure_bara, double pi, boolean gasIPR)

// Vogel IPR (solution-gas drive)
void addWellIPRVogel(String name, String fromNode, String toNode,
    double reservoirPressure_bara, double qmax_kgs)

// Fetkovich empirical IPR
void addWellIPRFetkovich(String name, String fromNode, String toNode,
    double reservoirPressure_bara, double C, double n)

// Choke / valve
void addChoke(String name, String fromNode, String toNode,
    double kv, double opening, double criticalPressureRatio)

// Tubing (vertical lift performance)
NetworkPipe addTubing(String bottomNode, String topNode, String name,
    double length_m, double diameter_m, double inclination_deg)
NetworkPipe addTubing(String bottomNode, String topNode, String name,
    double length_m, double diameter_m, double inclination_deg,
    TubingModel model)
NetworkPipe addTubingVfp(String bottomNode, String topNode, String name,
    VfpTable table)

// Gas lift with rigorous tubing models (the lift-gas fluid is stored and returned as a copy)
void setLiftGasFluid(SystemInterface liftGas)
SystemInterface getLiftGasFluid()
double[] calculateGasLiftResponse(String tubingName,
    String productionElementName, double[] liftRates_Sm3d)

// Multiphase pipe using Beggs-Brill explicitly
NetworkPipe addMultiphasePipe(String fromNode, String toNode,
    String elementName, double length_m, double diameter_m)

// Liquid pump / booster
NetworkPipe addPump(String fromNode, String toNode, String name,
    double outletPressure_bara, double efficiency)
NetworkPipe addPumpDifferentialPressure(
    String fromNode, String toNode, String name,
    double differentialPressure_bar, double efficiency)
NetworkPipe addPumpWithCurve(
    String fromNode, String toNode, String name, Pump pump)

// Fixed-pressure sink (separator, platform)
void addFixedPressureSinkNode(String name, double pressure_bara)
```

### NetworkPipe Production Fields

```java
// Element type
NetworkElementType getElementType()
void setElementType(NetworkElementType type)

// IPR fields
IPRType getIprType()
void setIprType(IPRType type)
double getReservoirPressure()
void setReservoirPressure(double p)
double getProductivityIndex()
void setProductivityIndex(double pi)
boolean isGasIPR()
void setGasIPR(boolean gas)
double getVogelQmax()
void setVogelQmax(double qmax)
double getFetkovichC()
void setFetkovichC(double c)
double getFetkovichN()
void setFetkovichN(double n)

// Choke fields
double getChokeKv()
void setChokeKv(double kv)
double getChokeOpening()
void setChokeOpening(double opening)
double getChokeCriticalPressureRatio()
void setChokeCriticalPressureRatio(double ratio)

// Tubing / multiphase fields
double getTubingInclination()
void setTubingInclination(double degrees)
int getTubingSegments()
void setTubingSegments(int n)
int getMultiphaseSegments()
void setMultiphaseSegments(int n)

// Pump fields and constraint residuals
PumpOperatingMode getPumpOperatingMode()
void setPumpOperatingMode(PumpOperatingMode mode)
double getPumpSpeed()
void setPumpSpeed(double rpm)
double getPumpPowerKW()
double getPumpHeadM()
double getPumpPowerResidualKW()
double getPumpMinimumFlowResidualKgS()
double getPumpNpshResidualM()
String getPumpOperatingStatus()
```

### NetworkElementType Enum

```java
public enum NetworkElementType {
    PIPE,
    WELL_IPR,
    CHOKE,
    TUBING,
    MULTIPHASE_PIPE,
    COMPRESSOR,
    PUMP,
    REGULATOR
}
```

### IPRType Enum

```java
public enum IPRType {
    PRODUCTIVITY_INDEX,
    VOGEL,
    FETKOVICH
}
```

---

## References

1. Todini, E. & Pilati, S. (1988). "A gradient algorithm for the analysis of pipe networks." *Computer Applications in Water Supply*, Vol. 1, pp. 1–20.
2. Vogel, J.V. (1968). "Inflow Performance Relationships for Solution-Gas Drive Wells." *JPT*, 83–92.
3. Fetkovich, M.J. (1973). "The Isochronal Testing of Oil Wells." *SPE 4529*.
4. IEC 60534-2-1. "Industrial-process control valves — Flow capacity."
