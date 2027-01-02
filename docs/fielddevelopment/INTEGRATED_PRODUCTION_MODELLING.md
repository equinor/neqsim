---
title: "Integrated Production Modelling (Reservoir to Market)"
description: "State-of-the-art integrated production modelling in NeqSim: couples reservoir drives, well deliverability, gathering-network hydraulics, facilities and market to balance, forecast, and optimise a field from reservoir to export. Covers WellDeliverabilityCurve, NetworkNewtonSolver, reservoir drives, gas-lift allocation, well-test matching, artificial-lift pumps, and the ReservoirToMarketOptimizer."
keywords: "integrated production modelling, IPM, GAP, PROSPER, MBAL, Pipesim, network solver, deliverability curve, VFP, IPR, VLP, gas lift, well test, jet pump, sucker rod pump, reservoir to market, choke optimization, production network"
---

NeqSim provides an integrated production-modelling (IPM) stack that couples the four classic
production layers &mdash; **reservoir**, **wells**, **gathering network / flowlines**, and the
**facilities / market boundary** &mdash; into a single solvable system. It plays the same role as
the Petex IPM suite (MBAL + PROSPER + GAP) and Schlumberger Pipesim: it finds the steady-state
operating point of the whole field, marches it forward in time as the reservoir depletes, and
optimises operating decisions (choke openings, lift-gas split) against facility constraints.

All classes live in the package
[`neqsim.process.fielddevelopment.integrated`](API_GUIDE) (artificial-lift pumps live in
`neqsim.process.equipment.pump`).

---

## Why a Deliverability-Curve Architecture

Commercial network solvers do **not** re-run full inflow (IPR) and lift (VLP) thermodynamics inside
the network pressure-flow iteration &mdash; that would be far too slow and fragile. Instead they
precompute a **deliverability curve** (a VFP table reduced to *back pressure vs. surface rate*) for
each well, then balance the network against those cheap surrogates.

NeqSim follows the same design. The [`WellDeliverabilityCurve`](#welldeliverabilitycurve) is a
strictly decreasing, monotone surrogate of a well's combined IPR + VLP behaviour. Because the
network solver only evaluates curves and quadratic pressure-drop laws, **no thermodynamic flash runs
inside the Jacobian loop**, so the field-wide solve is fast and numerically robust.

```
┌──────────────────────────────────────────────────────────────────────┐
│             INTEGRATED PRODUCTION MODEL (reservoir → market)           │
├──────────────────────────────────────────────────────────────────────┤
│                                                                        │
│  RESERVOIR        WELLS            NETWORK           FACILITY/MARKET    │
│  ─────────        ─────            ───────           ───────────────    │
│                                                                        │
│  ReservoirDrive   WellBranch       FlowlineBranch    Export sink       │
│  (p = f(Np))   →  (deliverability) → (ΔP = a·q+b·q²) → (fixed pressure) │
│       │           curve surrogate        │                  │          │
│       └───────────────┬──────────────────┴──────────────────┘          │
│                       ▼                                                 │
│              NetworkNewtonSolver  (global pressure-flow balance)        │
│                       ▼                                                 │
│       IntegratedProductionModel.solve() / runProfile() / optimize()    │
│                                                                        │
└──────────────────────────────────────────────────────────────────────┘
```

---

## Class Map

| Class | Layer | Role |
|-------|-------|------|
| `ReservoirDrive` (interface) | Reservoir | Maps cumulative production to average reservoir pressure |
| `MaterialBalanceGasDrive` | Reservoir | Gas *p/z* material balance |
| `RealGasMaterialBalanceDrive` / `GasZFactor` | Reservoir | Pressure-dependent Z with a constant fractional influx support |
| `DranchukAbouKassemZ` | Reservoir | Lean-gas Z correlation from supplied pseudo-critical constants |
| `MaterialBalanceHistoryMatch` | Calibration | Static gas-column correction and sigma-clipped p/z history fit |
| `RawlinsSchellhardtFit` | Wells | Log-linear gas deliverability fit from pressure and rate observations |
| `SupplyCapacityBalance` | Facilities | Balance decreasing well supply against increasing pressure-dependent capacity |
| `AquiferDrive` | Reservoir | Gas drive with Fetkovich aquifer influx |
| `OilTankDrive` | Reservoir | Undersaturated oil compressibility tank |
| `WellDeliverabilityCurve` | Wells | Monotone IPR+VLP surrogate (back pressure vs. rate) |
| `WellTestMatcher` | Wells | Fits an IPR (PI or Vogel) to well-test points |
| `GasLiftResponse` | Wells | Gas-lift curve calculated from inflow and tubing models |
| `NetworkNode` / `NetworkBranch` | Network | Nodes and branch interface |
| `WellBranch` | Network | Reservoir-to-wellhead branch (curve + choke + lift) |
| `FlowlineBranch` | Network | Quadratic pressure-drop tie-in |
| `NetworkNewtonSolver` | Network | Global Newton pressure-flow solver |
| `IntegratedProductionModel` | Orchestrator | Builds + solves the field; runs profiles |
| `IntegratedSolveResult` / `ProductionProfile` | Results | Steady-state and time-marched results |
| `GasLiftPerformanceCurve` / `GasLiftNetworkOptimizer` | Optimisation | Equal-slope lift-gas allocation |
| `LinearProductionAllocator` | Optimisation | Lift gas and choke in one linear programme, with shadow prices |
| `ReservoirToMarketOptimizer` | Optimisation | Choke optimisation vs. facility capacity |
| `JetPump` / `SuckerRodPump` | Artificial lift | Hydraulic jet and beam-pump equipment |

---

## Reservoir Drives

A `ReservoirDrive` converts cumulative produced volume into an average reservoir pressure, providing
the coupling that lets the field march forward in time. The returned pressure is applied as the
boundary pressure of the reservoir nodes, so well deliverability falls naturally as the reservoir
depletes.

### Material-balance gas drive

For a volumetric gas reservoir the *p/z* material balance is

$$
\frac{p}{z} = \frac{p_i}{z_i}\left(1 - \frac{G_p}{G}\right)
$$

where $p_i$ is initial pressure, $z$ the compressibility factor, $G$ the gas initially in place
(GIIP), and $G_p$ cumulative production.

```java
// Initial 250 bara, GIIP 5e9 Sm3, average z = 0.90
MaterialBalanceGasDrive gasRes = new MaterialBalanceGasDrive(250.0, 5.0e9, 0.90);
double p = gasRes.getReservoirPressure();   // 250.0 bara initially
gasRes.produce(1.0e9, 365.0);               // produce 1e9 Sm3 over a year
double pAfter = gasRes.getReservoirPressure(); // depleted pressure
```

### Real-gas history match and facility capacity

`RealGasMaterialBalanceDrive` implements `ReservoirDrive` with a caller-supplied `GasZFactor`.
Its inputs are initial p/z in bara, gas initially in place (GIIP) in Sm3, reservoir temperature
in K and a constant support fraction between zero (depletion) and one (exclusive). Each
`produce` call adds the supplied volume in Sm3; `dtDays` does not multiply that volume.
The support fraction is a screening approximation rather than a dynamic aquifer model.

`MaterialBalanceHistoryMatch.staticBottomholePressure` takes wellhead pressure in **barg**, gas
molar mass in kg/mol, vertical depth in m and mean column temperature in K, and returns **bara**.
Use stabilised shut-in readings. `fitPzLine` accepts cumulative production and p/z arrays;
`PzFit.getGiip()` returns volume in the same units as the cumulative-production input. The fitted
intercept is initial p/z, not initial pressure. Check the fit against independent pressure history.

`RawlinsSchellhardtFit.fit` takes reservoir pressures in **bara**, flowing wellhead pressures in
**barg** and consistent surface rates. Use wide-open-choke observations and check the exponent
and a hold-out period. `rate` and `wellheadPressureFor` also use wellhead **barg**;
`WellDeliverabilityCurve.fromRawlinsSchellhardt` instead tabulates wellhead pressure in **bara**.
Supply rates in Sm3/day when constructing that curve.

`SupplyCapacityBalance.maximiseRate` accepts supply and capacity functions in the same rate
units over a facility-pressure window in **bara**. Supply must be non-increasing and capacity
non-decreasing with pressure. `PressureCapacityCurve` interpolates a capacity sweep and
extrapolates its end segments, so keep optimisation within the assessed pressure range.
At an interior crossing the result labels the binding side `FACILITY` even though both curves
meet. A surrogate result requires replay against the detailed process and its constraints.

`PlantCapacityRating` makes the capacity sweep from a sized `ProcessSystem`. It scales the feeds until
the first capacity constraint of each service reaches 100 %, and names that constraint:

```java
import neqsim.process.util.optimizer.PlantCapacityRating;

double[] pressures = {20.0, 30.0, 40.0};   // separator pressure in bara
List<Map<String, PlantCapacityRating.Capacity>> ratings = new PlantCapacityRating(plant).addFeed(feed)
    .addService("gas", () -> compressor.getOutletStream().getFlowRate("Sm3/day"), "gas compressor")
    .addService("oil", () -> pump.getOutletStream().getFlowRate("kg/hr"), "oil pump")
    .rate(inletValve::setOutletPressure, pressures);
double[] gasCapacity = new double[pressures.length];
for (int i = 0; i < pressures.length; i++) {
  gasCapacity[i] = ratings.get(i).get("gas").getFlow();
}
SupplyCapacityBalance.PressureCapacityCurve curve =
    new SupplyCapacityBalance.PressureCapacityCurve(pressures, gasCapacity);
```

- Size the equipment and check its enabled constraints first. List the equipment that carries each
  service; without a list, every unit in the plant can limit it.
- Check `getStatus()`. Only `LIMITED` is a capacity at 100 %. `ABOVE_RANGE` and `NOT_RESOLVED` are lower
  bounds, and `NO_CAPACITY` means that a constraint is above 100 % at every feed scale tried.
- The whole plant must solve, also the units outside the service.
- The feed composition is constant. Set new feeds and rate the plant again when the gas-oil ratio or
  water cut changes.
- Water or gas injection with its own feed is a separate service in a separate rating.

`GasValueChainSurrogatesTest` verifies synthetic history matching, pressure decline, pressure-unit
conversion, deliverability and the supply/capacity crossing. These are regression fixtures,
not field-data qualification.

### Aquifer drive

`AquiferDrive` adds Fetkovich aquifer influx $W_e$ to the gas material balance, supporting reservoir
pressure as water encroaches. Use `getCumulativeInflux()` to read $W_e$.

### Oil tank drive

`OilTankDrive` models an undersaturated oil tank whose pressure declines linearly with recovery and
is floored at an abandonment pressure:

```java
// 220 bara, STOIIP 8e6 Sm3, 120 bar depletion over the life, abandon at 90 bara
OilTankDrive oilRes = new OilTankDrive(220.0, 8.0e6, 120.0, 90.0);
```

---

## WellDeliverabilityCurve

The deliverability curve stores surface rate as a strictly decreasing function of wellhead (or
sandface) back pressure. Four factory methods are provided, including
`fromRawlinsSchellhardt` for a fitted gas-well law at the current reservoir pressure.

```java
// 1. From measured/sampled (pressure, rate) points (ascending pressure, non-increasing rate)
WellDeliverabilityCurve a = WellDeliverabilityCurve.fromArrays(
    new double[] {40.0, 90.0, 140.0}, new double[] {3000.0, 1500.0, 0.0});

// 2. From an absolute open-flow potential (AOFP) and shut-in pressure (Vogel shape)
WellDeliverabilityCurve b = WellDeliverabilityCurve.fromVogel(2.0e6, 250.0);

// 3. By sampling a fully configured WellSystem (captures full IPR+VLP physics once)
//    WellDeliverabilityCurve c =
//        WellDeliverabilityCurve.fromWellSystem(wellSystem, 40.0, 240.0, 11);

double rate  = b.rateAt(120.0);                 // Sm3/day at 120 bara back pressure
double slope = b.slopeAt(120.0);                // d(rate)/d(pressure) < 0
double aofp  = b.getAbsoluteOpenFlowPotential(); // Sm3/day at zero back pressure
double psi   = b.getShutInPressure();           // no-flow pressure
```

The Vogel inflow shape used by `fromVogel` is

$$
\frac{q}{q_{\max}} = 1 - 0.2\,\frac{p}{p_s} - 0.8\left(\frac{p}{p_s}\right)^2
$$

with $p_s$ the shut-in pressure and $q_{\max}$ the AOFP.

---

## The Network Solver

A network is a set of `NetworkNode` objects connected by `NetworkBranch` objects. Some node
pressures are fixed boundary conditions (reservoir datum, export header); the remaining free node
pressures are solved so that volumetric mass balance holds at every free node:

$$
R_n = Q_{\text{ext}} + \sum_{\text{in}} q - \sum_{\text{out}} q = 0
$$

`NetworkNewtonSolver` solves this with a damped global Newton&ndash;Raphson iteration using a
finite-difference Jacobian and self-contained Gaussian elimination with partial pivoting. If Newton
stalls it falls back to successive substitution.

```java
WellDeliverabilityCurve curve = WellDeliverabilityCurve.fromVogel(1.0e6, 200.0);

NetworkNewtonSolver solver = new NetworkNewtonSolver();
solver.addNode(NetworkNode.reservoir("RES", 200.0));   // fixed boundary
solver.addNode(NetworkNode.manifold("WH", 80.0));      // solved-for
solver.addNode(NetworkNode.sink("EXP", 40.0));         // fixed boundary
solver.addBranch(new WellBranch("well", "RES", "WH", curve, 200.0));
solver.addBranch(new FlowlineBranch("line", "WH", "EXP", 0.0, 1.0e-9, 0.0));
solver.setTolerance(10.0);                              // Sm3/day residual

NetworkNewtonSolver.NetworkSolutionResult r = solver.solve();
boolean ok = r.isConverged();
double q   = r.getBranchFlows().get("line");           // Sm3/day
double whp = r.getNodePressures().get("WH");           // bara
String how = r.getMethod();                            // "newton" or "successive-substitution"
```

### Branch pressure-drop law

A `FlowlineBranch` uses a quadratic pressure-drop model:

$$
\Delta P = \Delta P_{\text{static}} + a\,q + b\,q^2
$$

Build it from explicit coefficients, from a single reference operating point
(`FlowlineBranch.fromReferencePoint`), or from a Beggs&ndash;Brill sample
(`FlowlineBranch.fromBeggsBrillSample`).

A `WellBranch` scales its deliverability curve by a choke factor (0&ndash;1) and an optional lift
factor (&ge;1), and rescales for the current reservoir pressure relative to the pressure at which the
curve was built.

---

## IntegratedProductionModel

The orchestrator wires reservoir drives, well branches, flowlines, and an export sink into one
model, builds the solver, and exposes a steady-state `solve()` plus a time-marched `runProfile()`.

```java
IntegratedProductionModel model = new IntegratedProductionModel("DemoField");
model.setExportPressure(40.0);          // bara at the export boundary
model.setHydrocarbonPrice(0.5);         // currency per Sm3
model.setEnergyIntensity(0.05);         // kWh per Sm3
model.setEmissionIntensity(0.18);       // kg CO2 per Sm3

model.addWell("GAS-1", new MaterialBalanceGasDrive(250.0, 5.0e9, 0.90),
    WellDeliverabilityCurve.fromVogel(2.0e6, 250.0));
model.addWell("OIL-1", new OilTankDrive(220.0, 8.0e6, 120.0, 90.0),
    WellDeliverabilityCurve.fromVogel(4000.0, 220.0));

// Steady-state field balance
IntegratedSolveResult res = model.solve();
double fieldRate = res.getFieldRate();              // Sm3/day
double revenue   = res.getRevenue();                // /day
double co2       = res.getEmissionsKgPerDay();      // kg CO2/day
Map<String, Double> perWell = res.getWellRates();   // Sm3/day by well

// Multi-year profile (depletes each drive every step)
ProductionProfile profile = model.runProfile(10.0, 1.0);   // 10 years, 1-year steps
double peak = profile.getPeakRate();
double cum  = profile.getCumulativeProduction();
for (ProductionProfile.Point p : profile.getPoints()) {
  // p.getTimeYears(), p.getRateSm3PerDay(), p.getReservoirPressureBara() ...
}
```

`IntegratedProductionModel.toJson()` returns a compact JSON summary suitable for agent hand-off.

---

## Gas-Lift Allocation

When a fixed lift-gas budget must be shared across several gas-lifted wells, the optimum follows the
**equal-slope (Lagrangian) rule**: at the optimum every producing well has the same marginal oil
response per unit lift gas, $\partial q_o / \partial q_{\text{lift}} = \lambda$.

`GasLiftPerformanceCurve` models a single well's gas-lift performance curve (GLPC):

$$
q_o = q_{o,\text{base}} + a\sqrt{q_{\text{lift}}} - b\,q_{\text{lift}}
$$

with peak response at $q_{\text{lift}}^{*} = (a / 2b)^2$.

```java
GasLiftNetworkOptimizer lift = new GasLiftNetworkOptimizer();
lift.addWell("A", new GasLiftPerformanceCurve(800.0, 30.0, 0.02, 200000.0));
lift.addWell("B", new GasLiftPerformanceCurve(500.0, 45.0, 0.04, 200000.0));
lift.addWell("C", new GasLiftPerformanceCurve(1200.0, 20.0, 0.015, 200000.0));

GasLiftNetworkOptimizer.AllocationResult alloc = lift.allocate(150000.0); // Sm3/day budget
double totalOil  = alloc.getTotalOil();
double totalLift = alloc.getTotalLift();             // <= budget
Map<String, Double> split = alloc.getLiftRates();    // Sm3/day per well
```

### Curve from the inflow and tubing models

`GasLiftResponse` solves the operating point at each lift-gas rate, so no measured peak is needed. It
also finds the lift rate where a dead well starts to flow and adds it to the curve. An allocator then
does not credit oil to a lift rate that is too low.

```java
RecombinationFluidFactory wellStream = new RecombinationFluidFactory(template, gas, oil)
    .setRateBasis("OIL").setWaterRatioType("WCT").setGasRatioType("GOR");
TubingVlpProvider tubing = new TubingVlpProvider(wellStream, 2500.0, 0.1)   // depth and diameter in m
    .setCorrelation(TubingPerformance.CorrelationType.HASAN_KABIR).setTemperatures(80.0, 40.0)
    .setNumberOfSegments(5);

// Wellhead pressure 20 bara, water cut 0, GOR 30 Sm3/Sm3; productivity index on liquid rate
GasLiftResponse response = new GasLiftResponse(InflowPerformance.linear(10.0, 160.0), tubing, 20.0, 0.0,
    30.0, new double[] {0.0, 5.0e4, 1.0e5, 2.0e5, 4.0e5, 8.0e5});
double startOfFlow = response.getKickOffLiftRate();   // Sm3/day, NaN if the well never flows
lift.addWell("D", response.getCurve());
```

- The wellhead pressure is fixed. For wells that share a flowline, use
  `LoopedPipeNetwork.calculateGasLiftResponse`.
- `getKickOffLiftRate()` is the lowest calculated lift rate with a stable operating point. Starting a
  dead well can need more gas.
- The lift gas enters at the bottom of a `TubingVlpProvider`.
- Correlations differ at low rates, so compare two of them for a well close to its start of flow.
- Check `getFailedEvaluations()`. Rates where the tubing model has no solution count as not flowing.

`GasLiftPerformanceCurve.fromWellSystem` fits the square-root shape to a measured peak instead. Its base
rate is the stock-tank oil of the well stream. `WellSystem.getOperatingFlowRate("Sm3/day")` is the
standard gas volume of the whole stream and must not be used as an oil rate.

### Search for the marginal response

The optimiser brackets $\lambda$ and finds it by bisection so the total allocated gas matches the
budget; it never injects a well past its GLPC peak.

---

## Linear Allocation with Shadow Prices

`LinearProductionAllocator` decides lift gas and choke together under any number of linear
facility limits. It returns the **shadow price** of each limit: the extra objective per unit
of capacity, which ranks debottlenecking options. `ChokeAndGasLiftAllocationOptimizer` allocates
lift gas first and chokes afterwards, so it can fill the compressors with lift gas that would be
worth more as produced gas from another well.

```java
import neqsim.process.fielddevelopment.integrated.LinearProductionAllocator;

LinearProductionAllocator allocator = new LinearProductionAllocator();
// Tabulated points: lift gas, oil, total gas (lift gas included) and water in Sm3/day
allocator.addWell("A", new double[] {0.0, 5.0e4, 1.0e5}, new double[] {900.0, 1400.0, 1550.0},
    new double[] {1.1e5, 2.2e5, 2.9e5}, new double[] {225.0, 350.0, 390.0});
allocator.addWell("B", new double[] {0.0, 5.0e4}, new double[] {600.0, 900.0},
    new double[] {1.8e5, 3.2e5}, new double[] {600.0, 900.0});

// Weights of oil, water, total gas and lift gas, then the limit
allocator.addLimit("gas compression", 0, 0, 1, 0, 3.5e5);
allocator.addLimit("gas disposal", 0, 0, 1, -1, 3.0e5); // formation gas only
allocator.addLimit("liquid handling", 1, 1, 0, 0, 3000.0);

LinearProductionAllocator.Result result = allocator.solve();
double oil = result.getTotalOil();
double oilPerGas = result.getLimits().get("gas compression").getShadowPrice(); // Sm3 oil per Sm3 gas
```

A `ChokeableGasLiftWell` can be added directly. Its curve is tabulated, and its gas ceiling, choke
bound and forced shut-in are kept. `setObjective(oil, water, gas, liftGas)` changes the objective
from oil to a value per Sm3 of each rate.

Limits of the method:

- A shadow price holds until the set of binding limits changes. When more limits bind than
  needed, it is one of several valid values.
- `isTimeShared()` marks a well whose rate is an average of points that are not neighbours on its
  curve, for example a dead well below its kick-off lift rate. It is not a steady operating point.
- Wells do not affect each other. For wells that share a flowline, update the points at the new
  back-pressure and solve again, or check the result with `LoopedPipeNetwork`.

---

## Well-Test Matching

`WellTestMatcher` fits an IPR model to measured (rate, flowing-pressure) points and returns a
ready-to-use `WellDeliverabilityCurve`.

```java
WellTestMatcher matcher = new WellTestMatcher();
matcher.addTestPoint(1500.0, 180.0)
       .addTestPoint(2600.0, 150.0)
       .addTestPoint(3400.0, 120.0);

WellTestMatcher.MatchResult m = matcher.fitVogel();        // or fitProductivityIndex()
WellDeliverabilityCurve curve = m.getCurve();
double pr   = m.getReservoirPressure();      // fitted reservoir pressure (bara)
double parm = m.getDeliverabilityParameter();// AOFP (Vogel) or PI (linear)
double rms  = m.getRmsError();               // Sm3/day
String name = m.getModel();                  // "Vogel" or "PI"
```

For a linear productivity index the IPR is $q = J\,(p_r - p_{wf})$; `fitProductivityIndex()`
grid-searches the reservoir pressure $p_r$ and uses the closed-form least-squares $J$ at each
candidate.

---

## Reservoir-to-Market Optimisation

`ReservoirToMarketOptimizer` chooses per-well choke openings (0&ndash;1) to maximise revenue or
field rate subject to a facility throughput capacity. The capacity is enforced with a steep penalty
whose slope exceeds the marginal objective value, so the optimiser drives the field rate down onto
the capacity bound rather than overshooting it. `optimize()` **never throws** &mdash; on failure it
returns an infeasible result.

```java
ReservoirToMarketOptimizer optimizer = new ReservoirToMarketOptimizer(model)
    .setObjective(ReservoirToMarketOptimizer.Objective.REVENUE)
    .setFacilityCapacity(500000.0);          // Sm3/day

ReservoirToMarketOptimizer.OptimizationResult opt = optimizer.optimize();
boolean feasible = opt.isFeasible();
double objective = opt.getObjectiveValue();
double rate      = opt.getFieldRate();        // <= capacity
Map<String, Double> chokes = opt.getChokeSettings(); // 0..1 per well
String json      = opt.toJson();
```

---

## Artificial-Lift Pumps

Two downhole artificial-lift pumps extend the standard `Pump` equipment. The beam pump and the
legacy single-feed jet-pump screening mode delegate the thermodynamic boost to `Pump.run()`.

### Jet pump

`JetPump` implements the Cunningham / Gosline&ndash;O'Brien dimensionless head-ratio model. The head
ratio is

$$
H = \frac{p_d - p_s}{p_n - p_d}
$$

where $p_s$, $p_d$, $p_n$ are suction, discharge and nozzle (power-fluid) pressures, and the
discharge pressure follows $p_d = (p_s + H\,p_n)/(1 + H)$.

For steady-state material and energy accounting, connect a separate, already specified power-fluid
stream with `setPowerFluidStream(powerFluidStream)`. The two actual inlet volumetric flow rates
determine M (suction / motive), the motive stream supplies its own pressure and composition, and
the discharge is an adiabatic mixture of both streams at the calculated pressure, with no shaft
power added. Both feeds must have positive flow, a common thermodynamic model and consistent
mixing rules; the motive pressure must exceed suction pressure. This is a prescribed-flow
performance calculation, not a nozzle-capacity or cavitation solver. The estimated nozzle
volumetric rate (`getNozzleFlow()`, actual m3/s) and mass flow
(`getEstimatedPowerFluidMassFlow()`, kg/s) are diagnostics, not imposed feed rates.

The original one-feed interface below remains a pressure-only screening calculation: it does not
add any power fluid to the discharge or represent a complete jet-pump energy balance. The process
validator reports `JET_PUMP_MOTIVE_NOT_CONNECTED` for that mode. Do not use the suction-only outlet
for a complete process material balance.

```java
JetPump jp = new JetPump("JP-1", suctionStream);
jp.setAreaRatio(0.25);             // nozzle/throat area ratio R
jp.setPowerFluidPressure(220.0);   // bara
jp.setOperatingFlowRatio(0.8);     // M = q_suction / q_nozzle
jp.run(null);
double pd  = jp.getDischargePressure();   // bara
double eff = jp.getEfficiency();          // M * H
```

### Sucker-rod (beam) pump

`SuckerRodPump` models positive-displacement beam pumping. The theoretical displacement is

$$
q_{th} = A_{\text{plunger}}\,S\,N\,\eta_v
$$

with plunger area $A$, stroke length $S$, strokes per minute $N$, and volumetric efficiency
$\eta_v$. It also estimates the polished-rod load.

```java
SuckerRodPump sr = new SuckerRodPump("SR-1", suctionStream);
sr.setPlungerDiameter(0.0381);     // m
sr.setStrokeLength(1.5);           // m
sr.setStrokesPerMinute(8.0);
sr.setVolumetricEfficiency(0.80);
sr.setPumpDepth(1500.0);           // m
sr.setDischargePressure(60.0);     // bara
sr.run(null);
double qActual = sr.getActualDisplacement("m3/day");
double load    = sr.getPolishedRodLoad();   // N
```

---

## End-to-End Example

A complete runnable demonstration that wires reservoir drives &rarr; matched/Vogel wells &rarr;
flowline tie-ins &rarr; export, then runs a steady-state solve, a 10-year decline profile, gas-lift
allocation, and choke optimisation, is provided at
`examples/neqsim/process/fielddevelopment/ReservoirToMarketExample.java`.

```java
IntegratedProductionModel model = new IntegratedProductionModel("DemoField");
model.setExportPressure(40.0).setHydrocarbonPrice(0.5);
model.addWell("GAS-1", new MaterialBalanceGasDrive(250.0, 5.0e9, 0.90),
    WellDeliverabilityCurve.fromVogel(2.0e6, 250.0));
model.addWell("OIL-1", new OilTankDrive(220.0, 8.0e6, 120.0, 90.0),
    WellDeliverabilityCurve.fromVogel(4000.0, 220.0));

IntegratedSolveResult res = model.solve();
ProductionProfile profile = model.runProfile(10.0, 1.0);
ReservoirToMarketOptimizer.OptimizationResult opt =
    new ReservoirToMarketOptimizer(model).setFacilityCapacity(1.0e6).optimize();
```

---

## Validation

The stack is covered by JUnit tests asserting monotonic deliverability curves, network convergence
(Newton vs. successive substitution), reservoir depletion, budget-honouring gas-lift allocation,
well-test round-trip accuracy, profile decline, and capacity-constrained optimisation:

- `neqsim-process/src/test/java/neqsim/process/fielddevelopment/integrated/IntegratedProductionTest.java`
- `neqsim-process/src/test/java/neqsim/process/equipment/pump/ArtificialLiftPumpTest.java`

---

## Related Documentation

- [Field Development Framework](README) &mdash; lifecycle overview and digital field twin
- [API Guide](API_GUIDE) &mdash; detailed usage for every field-development class
- [Mathematical Reference](MATHEMATICAL_REFERENCE) &mdash; EoS, economics, and flow foundations
- [Host Tie-In Capacity](HOST_TIE_IN_CAPACITY) &mdash; brownfield capacity and debottlenecking
- [Multi-Scenario Production Optimization](MULTI_SCENARIO_PRODUCTION_OPTIMIZATION) &mdash; VFP and scenario sweeps
