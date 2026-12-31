---
name: neqsim-production-optimization
description: "Production optimization, bottleneck analysis, decline curves and history matching (Arps, Duong), material-balance surveillance (OGIP/OOIP, drive indices, aquifer) and IOR/EOR screening with NeqSim. USE WHEN: optimizing rates, finding facility bottlenecks, forecasting profiles, fitting decline curves, estimating reserves, allocating gas lift, comparing production scenarios, or generating Eclipse/OPM VFPPROD lift-curve tables from a NeqSim pipe model."
last_verified: "2026-12-31"
---

# NeqSim Production Optimization Skill

Reference for production forecasting, optimization, bottleneck analysis, and
improved recovery using NeqSim's field development and process simulation tools.

---

## Production Profile Modeling

### Decline Curve Types

| Model | Formula | Use Case |
|-------|---------|----------|
| Exponential | $q(t) = q_i e^{-Dt}$ | Gas wells, constant decline |
| Hyperbolic | $q(t) = q_i (1 + bDt)^{-1/b}$ | Oil wells, b = 0.3-0.8 |
| Harmonic | $q(t) = q_i / (1 + Dt)$ | Hyperbolic with b = 1 |
| Plateau + exponential | Build-up → plateau → decline | Constrained by facility |

### Production Profile Generation

```java
ProductionProfile profile = new ProductionProfile();

// Method 1: Arps decline
profile.setDeclineModel(ProductionProfile.DeclineModel.EXPONENTIAL);
profile.setPeakRate(25000.0);         // boe/d
profile.setDeclineRate(0.15);         // 15% per year (Di)
profile.setPlateauDuration(3);        // years at peak
profile.setProjectLife(25);           // total years
double[] rates = profile.generateProfile();

// Method 2: Hyperbolic with b-factor
profile.setDeclineModel(ProductionProfile.DeclineModel.HYPERBOLIC);
profile.setHyperbolicB(0.5);

// Method 3: Resource-constrained
ProductionProfileGenerator gen = new ProductionProfileGenerator();
gen.setResourceVolume(100.0);         // MMboe recoverable
gen.setRecoveryFactor(0.55);
gen.setPeakRate(25000.0);
gen.setBuildUpYears(2);
gen.setPlateauYears(5);
gen.generate();
```

### Field Production Schedule

```java
// reservoir: a SimpleReservoir whose producers have their potential rate, for example
// StreamInterface well = reservoir.addGasProducer("G-1"); well.setFlowRate(10.0, "MSm3/day");
FieldProductionScheduler scheduler = new FieldProductionScheduler("Offshore field");
scheduler.addReservoir(reservoir);
scheduler.setFacility(facility);                 // optional, built on the producer streams
scheduler.setPlateauRate(5.0, "MSm3/day");       // gas
scheduler.setPlateauDuration(3.0, "years");      // without a duration the plateau is not used
scheduler.setMinimumRate(0.5, "MSm3/day");
scheduler.setLowPressureLimit(50.0);             // bara

FieldProductionScheduler.ProductionSchedule schedule =
    scheduler.generateSchedule(LocalDate.of(2027, 1, 1), 20.0, 91.25); // years, days per step
double gas = schedule.getCumulativeGas("GSm3");
String limit = schedule.getSteps().get(0).getLimitingFactor(); // Reservoir, Plateau, Facility: ...
String end = schedule.getEndReason();
```

The reported rates are the rates that leave the reservoir. When a unit in the facility is above its capacity, all
gas and oil producers are reduced by the same factor until the highest utilization is 1, and the unit is named in
`getLimitingFactor()`. The facility must receive the producer streams; otherwise `generateSchedule` throws. The
forecast changes the reservoir, so use a new `SimpleReservoir` for each case. The well potential does not fall with
the pressure. `getDiscountedOperatingCashFlow()` has no investment and no tax; use `CashFlowEngine` for NPV.

Plan new wells, shut-ins and workovers with `WellScheduler` and `scheduler.setWellScheduler(wells)`. See the
`neqsim-field-development` skill.

---

## Decline Curve Fitting & History Matching (`DeclineCurveAnalysis`)

The fit reports `bUpperBound` and `bAtUpperBound` (0 or 1). For an empirical
transient fit, pass an explicit ceiling up to 2.0, for example
`fitArps(t, q, 2.0)`. Independently qualify the decline model for reserve
extrapolation. `remainingReserves` returns zero at and after the economic cutoff.

`neqsim.pvtsimulation.util.DeclineCurveAnalysis` is a static, unit-agnostic
Arps **+ Duong** decline toolkit. Besides the forward `rate(...)`,
`cumulativeProduction(...)`, `eur(...)` and `forecast(...)` methods it now
**least-squares fits** decline parameters to a measured rate-time history — the
inverse (surveillance) direction used to estimate remaining reserves and EUR
directly from production data. Times are in days; rates keep whatever consistent
unit you supply.

```java
import java.util.Map;
import neqsim.pvtsimulation.util.DeclineCurveAnalysis;

// t[] in days, q[] in bbl/d (or Sm3/d, MMscf/d — unit-agnostic)
Map<String, Double> fit = DeclineCurveAnalysis.fitArps(t, q);
double qi = fit.get("qi");        // initial rate
double di = fit.get("di");        // nominal decline (1/day)
double b = fit.get("b");          // Arps exponent (grid-searched 0..1)
double r2 = fit.get("rSquared");  // goodness of fit

// EUR to an economic-limit rate straight from the fit
double eur = DeclineCurveAnalysis.eurFromFit(fit, 50.0);   // rate-unit * days

// Windowed fit — exclude early transient / cleanup points (indices 0..2 here)
Map<String, Double> fitW = DeclineCurveAnalysis.fitArps(t, q, 3, t.length - 1);
```

The default `fitArps` overloads grid-search `b` over `[0, 1]` (coarse then
fine), analytically solving `qi` and `di` for each candidate by linearising in
rate space (`ln q` vs `t` for `b≈0`; `q^-b` vs `t` otherwise). Use the windowed
overload to fit only the established boundary-dominated decline.

### Duong (2011) — tight / unconventional wells

For fracture-dominated tight-gas and shale wells the Arps model over-estimates
reserves. The **Duong (2011)** model is included:

```java
// Forward
double q = DeclineCurveAnalysis.rateDuong(q1, a, m, t);        // rate at time t
double gp = DeclineCurveAnalysis.cumulativeDuong(q1, a, m, t); // cumulative

// Fit q1, a, m to a rate history (log-log q/Gp vs t straight line)
Map<String, Double> duong = DeclineCurveAnalysis.fitDuong(t, q);
// keys: "q1", "a", "m", "rSquared"
```

**Model selection:** fit both `fitArps` and `fitDuong`, compare `rSquared`, and
prefer Duong when the well is in transient linear (fracture-dominated) flow.

---

## Reservoir Material Balance & Surveillance (inverse tank models)

`neqsim.pvtsimulation.reservoirproperties.materialbalance` regresses original
hydrocarbon in place, drive mechanism and aquifer support **directly from a
measured pressure-vs-cumulative-production history**. These "inverse" tank models
complement the forward depletion model (`SimpleReservoir`) — use them for
reserves surveillance and drive diagnosis. Pressures are in bara, temperatures in
Kelvin; cumulative volumes keep any consistent surface unit and the returned
in-place volume is in the same unit.

### Gas — P/Z line, Cole plot, Havlena-Odeh (`GasMaterialBalance`)

```java
import neqsim.pvtsimulation.reservoirproperties.materialbalance.GasMaterialBalance;

// P/Z straight line → OGIP (supply Z, or let it compute Z from Sutton + Hall-Yarborough)
GasMaterialBalance.Result r = GasMaterialBalance.fitVolumetric(pressure, z, gp);
double ogip = r.getOgip();          // x-intercept where p/Z = 0
double piZi = r.getPiOverZi();      // initial p/Z intercept (bara)
double r2 = r.getRSquared();

// Compute Z internally (Sutton pseudo-criticals + Hall-Yarborough)
GasMaterialBalance.Result r2fit = GasMaterialBalance.fitVolumetric(pressure, gp, tempK, gasGravity);

// Cole plot — aquifer diagnostic (flat = volumetric depletion, rising = water influx)
double[][] cole = GasMaterialBalance.colePlot(pressure, z, gp, tempK); // [0]=Gp, [1]=F/Eg

// Havlena-Odeh with a supplied cumulative water influx We
GasMaterialBalance.Result rHO = GasMaterialBalance.fitHavlenaOdeh(pressure, z, gp, we, tempK);
```

### Oil — Havlena-Odeh, gas-cap ratio, drive indices (`OilMaterialBalance`)

```java
import neqsim.pvtsimulation.reservoirproperties.materialbalance.OilMaterialBalance;

// Build the F / Eo / Eg / Efw terms from black-oil PVT, then regress:
OilMaterialBalance.Result dep = OilMaterialBalance.fitDepletionDrive(f, eo);        // OOIP (no gas cap / aquifer)
OilMaterialBalance.Result gc = OilMaterialBalance.fitGasCapDrive(f, eo, eg);        // OOIP + gas-cap ratio m
OilMaterialBalance.Result wd = OilMaterialBalance.fitWaterDrive(f, eo, we, bw);     // OOIP with known We

// Pirson fractional drive indices {DDI, SDI, WDI, EDI} (sum ≈ 1)
double[] di = OilMaterialBalance.driveIndices(n, m, eoTerm, egTerm, efwTerm, we, bw, fTerm);
```

### Aquifer influx — Van Everdingen-Hurst / Carter-Tracy (`VanEverdingenHurstAquifer`)

```java
import neqsim.pvtsimulation.reservoirproperties.materialbalance.VanEverdingenHurstAquifer;

double u = VanEverdingenHurstAquifer.aquiferConstant(porosity, ct, thickness, radius, angleDeg);
double[] we = VanEverdingenHurstAquifer.cumulativeInfluxCarterTracy(tD, deltaP, u, reD); // reservoir m3
String aqutab = VanEverdingenHurstAquifer.exportAqutab(tD, reD);  // ECLIPSE AQUTAB include table
```

The `We` array feeds the aquifer term of `GasMaterialBalance.fitHavlenaOdeh` /
`OilMaterialBalance.fitWaterDrive`. Use `reD = Double.POSITIVE_INFINITY` for an
infinite-acting aquifer or a finite `reD` (outer/inner radius ratio, 1.01 to 1e12)
for one with a sealed outer boundary. Up to NeqSim 4.0.0-alpha.1 a finite `reD`
gives too little influx at early time; pass a prepared
`FiniteRadialAquiferInfluence` (ratios 2 to 10) there instead.

**Workflow:** (1) diagnose drive with the Cole plot / drive indices, (2) if
water drive, build `We` with Carter-Tracy, (3) regress OGIP/OOIP with the
matching `fit*` method, (4) cross-check reserves against the `DeclineCurveAnalysis`
EUR.

---

## Facility Bottleneck Analysis

### Identifying Constraints

```java
BottleneckAnalyzer analyzer = new BottleneckAnalyzer(processSystem);
analyzer.setReservoirDecline(reservoirModel);
analyzer.setRateRange(10000, 60000, 5000);  // min, max, step (boe/d)

Map<String, Double> bottlenecks = analyzer.findBottlenecks();
// Returns: {"HP Separator": 35000, "Gas Compressor": 28000,
//           "Export Pump": 40000, "Water Treatment": 45000}
// Bottleneck = Gas Compressor at 28,000 boe/d
```

### Facility Capacity Over Time

```java
FacilityCapacity capacity = new FacilityCapacity();
capacity.setEquipment("HP Separator", 35000.0);    // boe/d
capacity.setEquipment("Gas Compressor", 28000.0);
capacity.setEquipment("Export Pump", 40000.0);
capacity.setEquipment("Water Treatment", 45000.0);

// Apply to production profile
double[] constrainedProfile = capacity.constrain(unconstrained);
String bottleneck = capacity.getActiveBottleneck(year);
```

---

## Production Allocation

### Multi-Field to Single Facility

```java
ProductionAllocator allocator = new ProductionAllocator();
allocator.addField("Field A", fieldAProfile, 0.60);  // priority weight
allocator.addField("Field B", fieldBProfile, 0.30);
allocator.addField("Field C", fieldCProfile, 0.10);
allocator.setFacilityCapacity(50000.0);               // boe/d

Map<String, double[]> allocation = allocator.allocate();
// Returns constrained profiles per field
```

---

## Network Optimization

### Multi-Well Gathering System

```java
NetworkSolver network = new NetworkSolver("Production Network");
network.addWell(well1, 3.0);    // well, flowline length (km)
network.addWell(well2, 5.5);
network.addWell(well3, 8.0);
network.addWell(well4, 4.2);

// Mode 1: Fixed manifold pressure → find well rates
network.setSolutionMode(SolutionMode.FIXED_MANIFOLD_PRESSURE);
network.setManifoldPressure(60.0);  // bara
NetworkResult result = network.solve();

for (String wellName : result.getWellNames()) {
    double rate = result.getWellRate(wellName);     // Sm3/d
    double whp = result.getWellheadPressure(wellName); // bara
}

// Mode 2: Fixed total rate → find required manifold pressure
network.setSolutionMode(SolutionMode.FIXED_TOTAL_RATE);
network.setTargetTotalRate(50000.0);  // Sm3/d
result = network.solve();
double requiredManifoldP = result.getManifoldPressure();
```

### LoopedPipeNetwork (Advanced)

Full NR-GGA production network solver with IPR, chokes, tubing VLP, Beggs-Brill
multiphase, compressors, artificial lift, water/sand/corrosion/emissions:

```java
LoopedPipeNetwork net = new LoopedPipeNetwork("Gathering");
net.setFluidTemplate(gas);
net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
net.setMaxIterations(500);
net.setTolerance(500.0);

// Wells with IPR
net.addSourceNode("R1", 230.0, 0.0);
net.addJunctionNode("MF1");
net.addWellIPR("R1", "MF1", "W1", 5e-13, true);

// Artificial lift
net.setGasLift("W1", 500.0);             // kg/hr
net.setESP("W2", 80.0, 0.55);            // kW, efficiency

// Water, sand, corrosion tracking
net.setWaterCut("W1", 0.15);
net.setSandRate("W1", 3.0);              // kg/hr
net.setCorrosiveGas("trunk", 0.035, 0.002);  // CO2, H2S mol frac
net.setCorrosionModel("trunk", "NORSOK");     // NORSOK M-506

// GHG emissions
net.setCO2EmissionFactor(2.75);
net.setMethaneSlipFactor(0.02);

net.run();

// Post-run analysis
Map<String, double[]> sand = net.calculateSandTransport();
Map<String, double[]> corr = net.calculateCorrosion();
Map<String, double[]> em = net.calculateEmissions();
double annualCO2 = net.getAnnualCO2EmissionsTonnes();
```

See [production_well_networks.md](docs/process/equipment/production_well_networks.md)
for full API documentation of all features.

### Lift curves / VFPPROD tables for Eclipse and OPM Flow

> Authoritative guide: `neqsim-vfp-lift-curves` (`VfpTableBuilder`, tubing/flowline/full-system providers, validation).
> The recipe below is the manual flowline-only route with `PipeBeggsAndBrills`; prefer the builder.

A reservoir simulator wants `VFPPROD`: a 5-D table `BHP[flow][THP][WFR][GFR][ALQ]`
in **standard surface volumes** (Sm3/d, METRIC) with explicit axis definitions.
NeqSim gives you the hydraulics (`PipeBeggsAndBrills`) and the validated keyword
writer (`EclipseVFPExporter`); the piece in between is a surface-rate
recombination loop that you write yourself (verified 2026-09-21, 216 points in
~100 s at 20 pipe increments):

```python
# 1. Wellstream at standard conditions -> separator gas/condensate basis.
#    read(file, True) adds a zero-mole water slot with kij 0.5 and VLLE on.
#    NEVER call setMixingRule() after read(): it wipes the E300 BIC block.
base = EclipseFluidReadWrite.read(e300_path, True)
std = base.clone(); std.setTemperature(288.15); std.setPressure(1.01325)
ThermodynamicOperations(std).TPflash(); std.initProperties()
names = [str(std.getComponent(i).getComponentName()) for i in range(std.getNumberOfComponents())]
def basis(kind):                       # composition + mol per standard m3
    ph = std.getPhase(kind)
    x = [float(ph.getComponent(i).getx()) for i in range(len(names))]
    return x, float(ph.getDensity("kg/m3")) / float(ph.getMolarMass())
y_gas, gas_mol_sm3 = basis("gas"); x_oil, oil_mol_sm3 = basis("oil")

# 2. Recombine one table point (gas basis: GAS / WGR / OGR).
def recombine(q_gas_sm3_d, ogr, wgr):
    n_gas, n_oil = q_gas_sm3_d * gas_mol_sm3, q_gas_sm3_d * ogr * oil_mol_sm3
    moles = [n_gas * y_gas[i] + n_oil * x_oil[i] for i in range(len(names))]
    moles[names.index("water")] += q_gas_sm3_d * wgr * 999.0 / 0.018015
    fluid = base.clone()
    fluid.setMolarComposition(jpype.JArray(jpype.JDouble)([m / sum(moles) for m in moles]))
    fluid.setTotalFlowRate(sum(moles) / 86400.0, "mol/sec")
    return fluid

# 3. Arrival pressure for a trial inlet pressure; None = march failed (P_in too low).
def p_out(fluid, p_in):
    feed = Stream("inlet", fluid.clone()); feed.setTemperature(40.0, "C"); feed.setPressure(p_in, "bara")
    pipe = PipeBeggsAndBrills("line", feed)
    pipe.setLength(25000.0); pipe.setElevation(350.0); pipe.setDiameter(0.254)
    pipe.setPipeWallRoughness(4.5e-5); pipe.setNumberOfIncrements(20)
    pipe.setConstantSurfaceTemperature(4.0, "C"); pipe.setHeatTransferCoefficient(2.0)  # W/m2K, SPECIFIED_U
    try:
        feed.run(); pipe.run()
        p = float(pipe.getOutletStream().getPressure("bara"))
        return p if p > 0 else None
    except Exception:
        return None

# 4. Secant on the residual p_out(P_in) - THP for every (rate, THP, WGR, OGR); dP is a
#    weak function of P_in so 3-6 pipe runs per point suffice. Fill BHP[f][t][w][g][0].

# 5. Validated keyword. Axis order [flow][THP][WFR][GFR][ALQ]; every value finite and > 0.
exp = EclipseVFPExporter(1)
exp.setDatumDepth(350.0); exp.setUnitSystem("METRIC"); exp.setInputUnits("Sm3/day", "bara")
exp.setFlowRateType("GAS"); exp.setWaterCutType("WGR"); exp.setGORType("OGR"); exp.setALQType("")
exp.setFlowRates(JD(gas_rates)); exp.setTHPs(JD(thps)); exp.setWaterCuts(JD(wgrs)); exp.setGORs(JD(ogrs))
exp.setBHPTable(jpype.JArray(jpype.JDouble, 5)(bhp))
Path("vfp_flowline.inc").write_text(str(exp.getVFPPRODString()))
```

Basis by fluid type: gas condensate → `'GAS' 'WGR' 'OGR'` (OGR ≈ 1/GOR, e.g.
GOR 2990 → 3.3e-4); oil → `'OIL' 'WCT' 'GOR'`. Supported definitions in the
exporter: FLO ∈ {OIL, LIQ, GAS}, WFR ∈ {WCT, WOR, WGR}, GFR ∈ {GOR, GLR, OGR},
ALQ ∈ {'' (singleton 0), GRAT}; METRIC or FIELD output.

| Trap | Effect | Fix |
|------|--------|-----|
| `LiftCurveGenerator` / `FlowRateOptimizer` / `ProcessSystem.generateLiftCurve` | Rates in kg/hr or actual volume — `EclipseVFPExporter` rejects them ("mass/actual volume is not VFP flow") | Recombine per point at standard conditions and run in Sm3/d as above |
| `RecombinationFlashGenerator` / `MultiScenarioVFPGenerator` on an E300 fluid | Calls `setMixingRule("classic")` on the recombined fluid → wipes the file's BIC block; output is diagnostic, not a deck keyword | Use the loop above on `read(file, True)`; feed the result to `EclipseVFPExporter` |
| Point does not reach the target THP inside the inlet-pressure cap | Exporter throws on NaN / non-positive BHP — no nearest-neighbour fill | Write the cap value and say so in a `--` comment, or trim the rate axis |
| Flowline table used as a well table | The "BHP" column is the flowline **inlet** pressure, not a bottomhole pressure | Use as a network branch (`NETWORK` + `BRANPROP 'A' 'B' <table> /`); for a well table set `datum_depth` to the well datum and replace the geometry by the tubing |
| Lift-curve minimum in P_in(Q) (riser liquid loading) | Rates below the minimum are hydraulically unstable; a THP-controlled well there oscillates or dies | Expected physics — keep the low-rate points so the simulator sees the turning point, note it in the report |
| `pipe.getFlowRegime()` next to `getSegmentLiquidHoldup(0)` | Compares outlet and inlet states | Use `getSegmentFlowRegime(i)` with the matching segment index |

The arrival temperature is not part of `VFPPROD`; keep it in a side JSON
(`arrival_temperature_C` per point) for the flow-assurance hand-off.

### Gas-lifted well lift curves with `TwoFluidPipe`

Verified on a deviated oil producer on 2026-09-24. The well had 4.7 km MD, 58 % water cut, and
gas lift. The two-fluid model gave BHP within 4.3 % of Beggs & Brill tubing ΔP at the operating point.

- **The default boundary conditions already give BHP.** The inlet is `STREAM_CONNECTED` and the
  outlet is `CONSTANT_PRESSURE` = WHP. The steady solve marches top-down, so `getInletPressure()`
  is the bottom-hole pressure and no shooting loop is needed. The inlet stream pressure is only
  an initial guess.
- **Use two legs with a `Mixer` at the gas-lift valve.** Upper leg: well fluid plus lift gas,
  with the outlet at WHP. Lower leg: well fluid only, with the outlet at the upper leg's inlet
  pressure. Run the lower leg once at a guessed pressure first, only to get the temperature
  arriving at the valve.
- **Fix the injection depth from data.** March a static lift-gas column down from the measured
  surface casing pressure (`ANNULUS_PRESS_BARG` in PDM). The operating valve is where casing
  pressure minus tubing pressure equals the valve differential.
- **Calibrate the heat-transfer coefficient on WHT.** Use a secant on U with a geothermal
  `setSurfaceTemperatureProfile` in K, one value per section.
- **The pip wheel may be too old.** `neqsim` 3.18.0 has no `setCellFaceElevationProfile` or
  `getSteadyStateConvergenceReport`, and there the same well did not converge. Load the source
  checkout with `neqsim_dev_setup.neqsim_init(project_root=..., recompile=False)`.
- `getPressureProfile()` returns cell-centre values, so the last cell sits one half-cell above
  the outlet BC. On a vertical liquid column that is 2–3 bar at 36 cells.
- **Parallel runs need care.** A `ProcessPoolExecutor` with one JVM per worker is fine, but CPU
  contention can push points past `setSteadyStateMaxWallClockTime`. Re-run non-converged points
  with a longer limit before marking them as failed.

---

## Gas Lift Optimization

### Single Well

```java
GasLiftCalculator glCalc = new GasLiftCalculator();
glCalc.setWellDepth(3000.0, "m");
glCalc.setTubingID(0.1, "m");
glCalc.setReservoirPressure(250.0, "bara");
glCalc.setWellheadPressure(20.0, "bara");
glCalc.setProductivityIndex(5.0);              // Sm3/d liquid per bar
glCalc.setFormationGOR(100.0);                 // Sm3/Sm3
glCalc.setInjectionPressure(150.0, "bara");

GasLiftCalculator.GasLiftResult result = glCalc.calculate();
double optimalGLR = result.getOptimalGLR();       // total GLR, Sm3/Sm3
double liquidRate = result.getOilRate();          // oil plus water, Sm3/d
double gasRate = result.getInjectionRate();       // MSm3/d
```

### Multi-Well Allocation

```java
GasLiftOptimizer optimizer = new GasLiftOptimizer();
optimizer.addWell("P1", well1, glCalc1);
optimizer.addWell("P2", well2, glCalc2);
optimizer.addWell("P3", well3, glCalc3);
optimizer.setTotalGasAvailable(500000.0);  // Sm3/d field gas supply

Map<String, Double> allocation = optimizer.optimize();
// Returns optimal gas injection rate per well
double totalOilGain = optimizer.getTotalOilGain();
```

### Choke + Lift-Gas Co-Optimization with Facility Constraints (strupe/øke lists)

When the decision is *which wells to choke back or open up* under **several** shared
facility ceilings at once (gas handling, produced-water/PWRI, and the lift-gas budget) —
the classic offshore "strupe/øke liste" — use the choke-and-gas-lift allocation stack in
`neqsim.process.fielddevelopment.integrated`. It co-optimizes choke opening **and**
lift-gas per well, honours discrete on/off locks (sand, lost comms, life extension) and
per-well gas ceilings, and emits an operator-ranked action list.

```java
// NIP-1: build a per-well GLPC anchored on a rigorous WellSystem nodal solve.
//        base oil rate (stock-tank oil, not the Sm3/day gas volume of WellSystem) comes from
//        NeqSim IPR-VLP; the lift response is fitted to a well-test peak (optimumLift, peakOil)
//        or a fractional uplift.
GasLiftPerformanceCurve curve =
    GasLiftPerformanceCurve.fromWellSystem(wellSystem, 60000.0, peakOil, 150000.0);
// or: GasLiftPerformanceCurve.fromWellSystemUplift(wellSystem, 0.25, 50000.0, 150000.0);
// No well test, or a well that is dead without lift: solve every lift rate from inflow and tubing.
// GasLiftResponse r = new GasLiftResponse(inflow, vlpProvider, whpBara, waterCut, gor, liftRates);
// curve = r.getCurve();   r.getKickOffLiftRate() is the lift rate where the well starts to flow

// NIP-2: a chokeable, gas-lifted well with bounds and operational locks.
ChokeableGasLiftWell w = new ChokeableGasLiftWell("S-24", curve)
    .setMaxChokeFraction(0.60)          // "0-60%"
    .setCurrentChokeFraction(0.0)       // current strupe setting
    .setGor(750.0).setWaterCut(0.35)    // for facility roll-up
    .setGasHandlingLimit(750_000.0);    // per-well "mye gass" ceiling
// .setForcedShut(true, "sand production");  // hard lock

// NIP-3: co-optimize choke + lift under multiple facility constraints (never throws).
ChokeAndGasLiftAllocationOptimizer opt = new ChokeAndGasLiftAllocationOptimizer()
    .addWell(w) /* ...add all wells... */
    .setLiftGasBudget(totalLiftGasSm3d)
    .setGasHandlingLimit(maxGasSm3d)     // shared compressor limit
    .setWaterHandlingLimit(maxWaterSm3d) // shared produced-water/PWRI limit
    .setObjective(ChokeAndGasLiftAllocationOptimizer.Objective.OIL);
ChokeAndGasLiftAllocationOptimizer.AllocationResult r = opt.optimize();
String json = r.toJson();                // schema-versioned

// NIP-4: turn the optimum into the ranked strupe/øke recommendation list.
StrupeOkeReport report = StrupeOkeReport.build(Arrays.asList(w /* ... */), r);
System.out.println(report.toTable());    // per well: OPEN / CHOKE_BACK / SHUT / NO_CHANGE + uplift
```

**Best oil and the value of capacity:** `LinearProductionAllocator` solves the same wells as one
linear programme. Use it when lift gas and produced gas share a compressor, when there are limits
other than gas, water and lift gas, or when the shadow price of a limit is needed:

```java
LinearProductionAllocator lp = new LinearProductionAllocator().addWell(w) /* ...all wells... */
    // weights of oil, water, total gas (lift gas included) and lift gas, then the limit
    .addLimit("gas", 0, 0, 1, 0, maxGasSm3d).addLimit("water", 0, 1, 0, 0, maxWaterSm3d)
    .addLimit("lift gas", 0, 0, 0, 1, totalLiftGasSm3d);
LinearProductionAllocator.Result best = lp.solve();
double oilPerGas = best.getLimits().get("gas").getShadowPrice();
```

Check `isTimeShared()` on each well: such a rate is a time average, not a steady point.

Screening-grade: choke is a linear deliverability scale, the facility relief is a greedy
"choke back the least valuable barrels first" search. Use `LoopedPipeNetwork` for a
rigorous coupled network solve. Distinct from `GasLiftOptimizer` (lift gas + compression
only) and `ReservoirToMarketOptimizer` (choke + one throughput cap only).

**Naturally flowing wells, gas-limited plant stop (verified Snorre A, Oct 2026).** For a
choke list with no lift gas (e.g. a gas-compression train out of service) use a flat
curve and the PDM GOR; it reproduced a two-constraint LP to 0.06 % in oil and the same shut set:

```python
I = jneqsim.process.fielddevelopment.integrated
curve = I.GasLiftPerformanceCurve([0.0, 1.0], [oil, oil])          # no lift response
w = I.ChokeableGasLiftWell(name, curve)
w.setMaxChokeFraction(1.0).setCurrentChokeFraction(1.0).setGor(gor).setWaterCut(wat / (oil + wat))
if pre_decided_shut:
    w.setForcedShut(True, "operator pre-decision")
opt = I.ChokeAndGasLiftAllocationOptimizer().addWell(w)            # add all wells first
opt.setGasHandlingLimit(gas_budget_sm3d)
res = opt.optimize()                                               # res.getWells()[name].getOilRate()
```

Gotchas: (1) the gas limit must be on the **same basis as the GOR x oil you pass** - a compressor
meter capacity (e.g. 2.75 MSm3/d) is not the PDM-allocated gas the wells report; measure the
ratio in the same operating regime first (Snorre A: PDM gas = 0.79 x WAG meter with the Vigdis
train off) or the list is ~30 % too generous; (2) the class has only gas, water and lift-gas
ceilings - a second stage limit such as a recompressor's 2nd-stage gas must be checked after
the solve or set as a limit in `LinearProductionAllocator`; (3) the allocator is greedy
by GOR, so a pre-decided low-GOR shut-in (swing wells) costs its full oil and is not re-ranked -
report that cost explicitly.

---

## Scenario Analysis

### Multi-Scenario Comparison

```java
ScenarioAnalyzer scenarios = new ScenarioAnalyzer();

// Base case
scenarios.addScenario("Base", baseEngine);

// High oil price
CashFlowEngine highPrice = baseEngine.clone();
highPrice.setOilPrice(90.0);
scenarios.addScenario("High Price", highPrice);

// Low recovery
CashFlowEngine lowRecovery = baseEngine.clone();
lowRecovery.setRecoveryFactor(0.45);
scenarios.addScenario("Low Recovery", lowRecovery);

// Accelerated drilling
CashFlowEngine accelerated = baseEngine.clone();
accelerated.setDrillingInterval(3);  // 3 months vs 6
scenarios.addScenario("Accelerated", accelerated);

Map<String, CashFlowResult> results = scenarios.runAll();
scenarios.generateComparisonTable();
```

---

## IOR/EOR Screening Considerations

### Water Injection (Voidage Replacement)

```java
InjectionStrategy waterInj = InjectionStrategy.waterInjection(1.0);  // VRR = 1.0
InjectionResult result = waterInj.calculateInjection(
    reservoir, oilRate, gasRate, waterRate
);
double requiredRate = result.waterInjectionRate;   // Sm3/d
double achievedVRR = result.achievedVRR;
```

### Gas Injection

```java
InjectionStrategy gasInj = InjectionStrategy.gasInjection(0.8);  // VRR = 0.8
// May also use produced gas reinjection
```

### Key IOR/EOR Methods (Screening Criteria)

| Method | Viscosity Limit | Depth Limit | API Gravity | Recovery Boost |
|--------|----------------|-------------|-------------|----------------|
| Water flood | < 150 cP | Any | > 15° | 5-30% OOIP |
| WAG | < 10 cP | > 1500 m | 25-50° | 5-15% OOIP |
| Polymer | 10-150 cP | < 3000 m | > 15° | 5-15% OOIP |
| Steam (SAGD) | > 200 cP | < 1500 m | 7-20° | 20-50% OOIP |
| CO2 flooding | < 12 cP | > 600 m | > 25° | 8-20% OOIP |
| Surfactant | < 35 cP | < 3000 m | > 20° | 5-15% OOIP |

---

## Emissions Tracking

Use `EmissionsTracker` (package `neqsim.process.fielddevelopment.screening`) to compare concepts:

```java
FieldConcept concept = FieldConcept.gasTieback("Gas tie-back", 25.0, 4, 1.0); // km, wells, MSm3/d per well
FacilityConfig facility = FacilityBuilder.forConcept(concept).build();
EmissionsTracker.EmissionsReport emissions = new EmissionsTracker().estimate(concept, facility);

double co2Tonnes = emissions.getTotalEmissionsTonnesPerYear();
double intensity = emissions.getIntensityKgCO2PerBoe(); // 1000 Sm3 gas = 1 Sm3 oil = 6.29 boe
```

### Detailed Emissions

```java
DetailedEmissionsCalculator detailedCalc = new DetailedEmissionsCalculator();
detailedCalc.addGasTurbine("GT-1", 25.0, "MW");
detailedCalc.setGasProduction(5.0, "MSm3/day");   // MSm3 and MMSm3 both mean million Sm3
detailedCalc.setFlaringRate(5000.0, "Sm3/day");   // an unknown unit is an error
detailedCalc.setFugitiveRate(0.01);               // percent of throughput

DetailedEmissionsCalculator.DetailedEmissionsReport report = detailedCalc.calculate();
double scope1Tonnes = report.getScope1Emissions();
double detailedIntensity = report.getIntensity(); // kg CO2e/boe
Map<String, Double> breakdown = report.getEmissionsBySource();
```

Vented CO2 and released methane are converted from Sm3 at 15 °C with `neqsim.util.constants.PureGasDensity`
(1.8719 and 0.67982 kg/Sm3). Do not use 1.98 or 0.717 kg/m3, which are for 0 °C.

---

## Energy Efficiency

```java
EnergyEfficiencyCalculator efficiency = new EnergyEfficiencyCalculator();
efficiency.setProcessSystem(processSystem);
efficiency.setExportRate(25000.0);  // boe/d

double specificPower = efficiency.getSpecificPower();  // kW/boe
double energyEfficiency = efficiency.getEfficiency();  // %
Map<String, Double> consumers = efficiency.getPowerBreakdown();
// {"Gas Compression": 15.2, "Water Injection": 8.5, "Utilities": 3.1}
```

---

## Late Life & Decommissioning

### Late Life Options

| Strategy | NeqSim Support | Key Considerations |
|----------|---------------|-------------------|
| Infill drilling | New `WellSystem` + network rebalance | Marginal well economics |
| Water shut-off | Adjust `WellSystem` water cut | Intervention cost vs benefit |
| Gas, oil and water capacity of a sized plant | `PlantCapacityRating` | Enabled constraints per service; status `LIMITED` |
| Gas lift optimization | `GasLiftOptimizer` | Declining reservoir pressure |
| Choke + lift under gas/water/lift limits (strupe/øke list) | `ChokeAndGasLiftAllocationOptimizer` + `StrupeOkeReport` | Multi-constraint fleet, on/off locks |
| Choke + lift with shadow prices for debottlenecking | `LinearProductionAllocator` | Any linear facility limit; wells independent |
| Tie-back satellite | `TiebackAnalyzer` | Host capacity utilization |
| EOR (CO2, polymer) | `InjectionStrategy` + EOS | Fluid compatibility |
| Cessation of production | `DecommissioningEstimator` | Regulatory requirements |

### Decommissioning

```java
DecommissioningEstimator decom = new DecommissioningEstimator();
decom.setNumberOfWells(6);
decom.setWellAbandonment(true);       // P&A wells
decom.setSubseaRemoval(true);         // Remove subsea equipment
decom.setPlatformRemoval(false);      // Subsea tieback — no platform
decom.setPipelineDecommissioning(true);
decom.setWaterDepth(350.0);
decom.setRegion("Norway");

double abex = decom.estimate();       // MUSD
Map<String, Double> breakdown = decom.getBreakdown();
```

---

## Common Optimization Pitfalls

| Pitfall | Impact | Prevention |
|---------|--------|------------|
| Optimizing wells independently | Sub-optimal network, back-pressure effects | Always use `NetworkSolver` for coupled optimization |
| Ignoring facility constraints | Unrealistic production profile | Apply `FacilityCapacity` constraints to profile |
| Static gas lift allocation | Missed oil as reservoir depletes | Re-optimize gas lift periodically as BHP declines |
| Ignoring water cut increase | Overstated revenue, understated OPEX | Model watercut trajectory, include water treatment costs |
| Over-producing from best wells | Premature water/gas coning | Balanced withdrawal per reservoir zone |
| Ignoring backpressure coupling | Wrong wellhead pressures | Network solver captures well-to-well interactions |
| Encoding minimum limits as design/max constraints | Safe NPSH, minimum-flow, or residence-time margins appear overloaded | Use `setMinValue(...)` without `setDesignValue(...)`; use a HARD constraint type for trip/infeasibility limits |
| Recomputing every engineering margin as `design - current` | Minimum limits show infinite or incorrectly signed spare capacity | Use the evaluator/throughput result's `minimumConstraint` direction; feasible margins are `current - minimum` for lower limits and `maximum - current` for upper limits |
| Dropping `dataSource` when exporting bottlenecks | Installed, calculated, and default limits become indistinguishable to Python or AI workflows | Set provenance on each `CapacityConstraint` and preserve the throughput row's `dataSource` in ranking, recommendations, and archives |
| Joining plant-wide bottlenecks by unit name alone | Duplicate names in separate process areas resolve to the wrong train or area | For `ProcessModel.getUtilizationSnapshotJson()`, preserve the bottleneck `area` and use `qualifiedName` (`area::unit`) as the stable join key |
| Treating every constraint as equally credible and universally applicable | AI or optimization recommendations can rely on a screening/default limit outside its evidence range | Set `confidence` and a validity range on `CapacityConstraint`; consume the propagated `ThroughputCaseRow` presence flags, bounds, and in-range state in Java/JSON/CSV; require review when absent/out of range, and never interpret confidence as a safety probability |
| Showing only the leading constraint | Near-active constraints and weak evidence remain hidden from debottleneck decisions | For a simulated case, retain `EvaluationResult.getRankedCapacityConstraints()` or `ThroughputCaseRow.getRankedCapacityConstraints()` so later runs cannot overwrite the snapshot. Use `rankCapacityConstraints(model)` only for direct live-model inspection. Preserve `getEvidenceApplicability()` beside each item, and keep confidence/applicability out of utilization order and feasibility. |
| Dividing a finite difference by a step removed by parameter clamping | Local production and margin sensitivities are understated near operating bounds | Use the bound-aware `ProcessModelSimulationEvaluator` gradient/Jacobian methods. Keep `FORWARD` for the historical one-run-per-parameter cost or select `CENTRAL` for smooth interior points, and always check step-size stability before interpreting a derivative as shadow-value evidence. |
| Ranking debottlenecking value from one unchecked finite-difference step | Truncation error, non-converged perturbations, or regime changes look like defensible sensitivity | Use `estimateSensitivitiesWithQuality(...)` before ranking. Retain the applied stencil/steps and every perturbation's convergence, feasibility, and error; require a justified `isNumericallyStable(tolerance)` result, inspect feasibility separately, and validate nearby operating points. |
| Joining archived sensitivity arrays back to mutable evaluator lists | Objective or constraint rows can be relabelled after definition changes or later runs | Archive `getParameterSnapshots()`, `getObjectiveSnapshot()`, and `getConstraintSnapshots()` from the same `SensitivityQualityResult`. Preserve indices, units, bounds, direction/type, base values/margins, and capacity origin. Do not rank unlike raw margins or derivatives without explicit engineering scaling. |
| Treating one globally stable sensitivity matrix as evidence that every bottleneck action is usable | A failed perturbation, infeasible sample, fixed control, one-sided stencil, or unstable row/column pair can be hidden by manual joins and ad hoc filtering | Call `assessConstraintSensitivities(SensitivityQualificationPolicy)` and retain evidence flags, rejection reasons, and diagnostics for every constraint/parameter pair. Use `getAcceptedConstraintSensitivities(...)` only after selecting and recording the policy. Acceptance is local numerical evidence, not scaling, active-set proof, a KKT multiplier, or engineering approval. |
| Comparing raw margins or declaring an active set without explicit engineering scales | Unlike units become numerically rankable by accident, stale limits are reused, and a near-boundary heuristic is mistaken for KKT evidence | Create one positive, provenance-bearing `ConstraintScale` from each immutable constraint snapshot and run `ConstraintActivityAnalyzer.assess(...)` with a recorded dimensionless tolerance and sensitivity policy. Missing, duplicate, unitless, or identity-stale scales must fail closed. Keep `VIOLATED` separate from `CANDIDATE_ACTIVE`, require each scaled derivative's `isUsable()`, and do not claim ranking, shadow price, or optimizer active-set proof. |
| Interpolating a discrete operating choice or mutating a candidate without a restoration token | A solver can invent an invalid line-up, target the wrong area, hide conversion resolution behind a false rejection, or leave a rejected point in the model | Define a provenance-bearing `ProcessModelOperatingAction` with an area-qualified address. Enumerate `getAllowedValues()` for discrete actions, capture the baseline before mutation, and restore the identity-matched state after candidate validation. Keep the strict default read-back comparison unless the exact automation conversion or control tag has a known resolution; then declare it with `withReadBackTolerance(absolute, relative, provenance)` and retain the numeric residual/tolerance diagnostics. Capability or read-back success is not process feasibility or operating approval. |
| Screening a well or gathering action from a live model without rerunning and restoring the baseline | A rejected candidate can leak into the next evaluation, an exact hydraulic limit can be missing, or evidence can be used outside its validity range | Configure a zero-parameter `ProcessModelSimulationEvaluator`, wrap one action with `ProcessModelOperatingActionEvaluator`, and bind every required hydraulic constraint by exact area/equipment/constraint identity and provenance. Require candidate convergence, finite utilization/margin, no violation, in-range evidence when a range is declared, and successful baseline restoration and reconvergence. Use separate model instances for parallel candidates. |
| Applying coupled well-allocation actions independently or simulating a partial vector | A later rejected write can leave earlier wells changed, shared limits can be evaluated at an impossible mixed state, and rollback evidence is lost | Use one provenance-bearing `ProcessModelOperatingActionSetEvaluator` with unique action IDs and addresses. Require exact per-well and shared constraints. Inspect every `ActionCandidateEvidence`, reject any partial application, and require reverse-order restoration plus baseline reconvergence before the next candidate. Validate total/component balance and nearby monotonic constraint response; the transaction does not choose or approve the allocation. |
| Routing a well by splitting its solved outlet downstream or writing independent HP/LP availabilities | Separator pressure does not feed back into well deliverability, both routes can be open or closed, and rejected candidates can leave an invalid line-up | Register the existing alternative edges with `FieldWellNetworkProcessUnit.registerExclusiveRouteSelector(...)` and use one discrete `route.<selector>.selection` action. The selector applies an exact one-hot line-up atomically; rerun the coupled model, require finite convergence and per-route constraints, and verify exact selection restoration. Zero availability is an exact closed edge in the Newton solve; fractional values remain deratings. |
| Reducing fixed-total allocation to a score-only callback or continuing after rollback failure | Constraint provenance and rejected-point evidence disappear, a shared total can drift, or later trials can start from a corrupted process state | For continuous common-unit actions, compose the atomic action set with `ProcessModelAllocationOptimizer`. Declare the fixed total, seed, objective row, budget, transfer tolerance and objective tolerance provenance. Require `isModelRecovered()`, retain the full candidate trace, and inspect utilization-ranked constraints at the best feasible and best sampled objective points. Treat the sampled opportunity gap and transfer convergence as local search diagnostics, not production loss, global optimality, a shadow price, or approval. |
| Labelling normalized installed-capacity utilization or margin with RPM, kW, or a flow unit | External solvers and AI agents can mistake a fraction for physical headroom, resample a mutable supplier, or join relief to only a selected hydraulic subset | Register capacities with `addEquipmentCapacityConstraints()` and retain `EvaluationResult.getInstalledEquipmentCapacityEvidence()`. Treat `getNormalizedUnit()` as `"1"`; use `getPhysicalUnit()` only for current, applicable limit, physical margin, and required relief. Preserve qualified identity, origin, evidence status, and validity applicability. |
| Joining an improving rejected allocation to mutable constraint definitions or calling one sampled gap causal debottleneck value | Archived rows can be relabelled, normalized capacity margins can be mistaken for engineering-unit relief, and coupled or weak evidence can look isolated | Retain `CandidateSetEvaluationResult.getObjectiveEvidence()` and `getConstraintEvidence()`, then call `ProcessModelAllocationBottleneckAnalyzer.analyze(search)`. Require complete recovery, inspect every hard violation and its evidence class, and keep unlike relief units separate. Treat results as sampled non-causal associations, not capacity sizing, production loss, shadow price, economics, or approval. |

