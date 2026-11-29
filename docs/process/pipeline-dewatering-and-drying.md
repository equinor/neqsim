---
title: "Pipeline dewatering with a pig train and drying to a water specification"
description: "Dewatering a liquid-filled pipe with a gas-driven pig train that carries MEG batches, the liquid film the train leaves on the wall, and the time the drying gas needs before it leaves the pipe dry: PigTrainHydraulics, PigTrainDewatering and PipelineDryingStudy, with CPA for water and glycols."
---

# Pipeline dewatering with a pig train and drying

A new pipeline is filled with water for the pressure test. Before gas goes in, the water is pushed out by a
train of pigs driven by dry gas, with batches of monoethylene glycol (MEG) between the pigs. No pig seals
perfectly: the train leaves a liquid film on the wall. The gas behind the train takes water up from that film
until the film is gone, or so rich in MEG that it holds its water back.

Three classes in `neqsim.process.equipment.pipeline.drying` follow this sequence:

| Class | Question |
|-------|----------|
| `PigTrainHydraulics` | How does the train move along an elevation profile, and what gas pressure does it need? |
| `PigTrainDewatering` | What film is on the wall behind the last pig: how thick, how much water, how much MEG? |
| `PipelineDryingStudy` | What is the water content of the gas at the outlet against time, and when is it below a limit? |

They are screening models. No measured drying curve is compared (see [Limits](#limits)).

## Quick start

```java
String[] liquid = {"water", "MEG"};
int cells = 100;

// 1. Film left by four pigs with three batches of 98 wt% MEG, each pig leaving 0.1 mm.
PigTrainDewatering train = new PigTrainDewatering(5000.0, 0.3, cells, liquid, new double[] {1000.0, 1115.0});
train.addPig(1.0e-4);
for (int batch = 0; batch < 3; batch++) {
  train.addBatch(3.5, new double[] {0.02, 0.98});   // m3, mass fractions
  train.addPig(1.0e-4);
}
PigTrainDewatering.Result film = train.run();

// 2. Drying gas: nitrogen with 20 ppm water, CPA equation of state.
SystemInterface gas = new SystemSrkCPAstatoil(278.15, 10.0);
gas.addComponent("nitrogen", 1.0);
gas.addComponent("water", 20.0e-6);
gas.addComponent("MEG", 1.0e-10);
gas.setMixingRule(10);
gas.setMultiPhaseCheck(true);

// 3. Drying behind the train.
PipelineDryingStudy drying = new PipelineDryingStudy(gas, liquid, 5000.0, 0.3, cells);
drying.setInitialFilm(film.getFilmKgPerMetre());
drying.setGasMassFlow(0.86);                       // kg/s
drying.setPigVelocity(1.0);                        // m/s; the gas reaches a cell when the train has passed
PipelineDryingStudy.Result result = drying.run(20.0 * 86400.0, 900.0);

double limit = drying.waterMoleFractionAtDewPoint(253.15, 10.0e5);   // -20 C water dew point at 10 bara
double hours = result.getDryingTimeSeconds(limit) / 3600.0;          // after the train has arrived
double[] outletPpm = result.getOutletMoleFractions(0);               // water, per stored row
```

The inlet gas must hold every liquid component (in the small amounts the dry gas carries) and a carrier gas,
with its mixing rule set. Use CPA (`SystemSrkCPAstatoil`, mixing rule 10) for water and glycols.

## Pig-train hydraulics

`PigTrainHydraulics` moves the train from the inlet to the outlet of a pipe with an elevation profile. Gas is
injected at a constant mass rate behind the train. The gas pressure follows from the gas mass and the volume
behind the train. The train speed follows from a force balance on the liquid column ahead of it:

$$p_{gas} - p_{back} - \rho g\,(z_{outlet} - z_{train}) - \Delta p_{pigs} = f\,\frac{\rho v^2}{2D}\,(L - x)$$

- $p_{back}$ is the pressure the liquid is discharged against (the sea pressure at the receiver for a subsea
  discharge), $f$ the Haaland friction factor.
- Where the left side is negative the train stands still while the pressure builds.
- `setMaximumVelocity` is the speed the discharge control holds the train to. Without it the train runs away as
  the liquid column shortens or runs downhill.
- `getExposureTimesSeconds(cells)` gives the time the train has passed each cell, for `PipelineDryingStudy`.

Left out: inertia, the length of the train, the weight of the gas column, pressure waves and gas passing the
pigs. The gas has one pressure, the ambient temperature and a constant compressibility factor. Use a time step
of a second or less: the launcher volume is small and the pressure there changes fast.

## Film left by the train

`PigTrainDewatering` is a mass balance per cell:

1. Pig $k$ leaves a film of its film thickness, with the composition of the liquid in front of it.
2. The batch behind pig $k$ takes that film up at its front.
3. The next pig leaves a film of the liquid at the back of the batch.
4. A batch that is used up lets the film in front of it pass.

So water moves backwards through the train: from the fill into the first batch, from the first batch into the
second, and so on.

The film behind the last pig is the result, with the batches as they arrive at the outlet
(`getArrivingBatchMassFraction`), which can be compared with samples at the receiver.

- **The film thickness of a pig is an input.** It depends on the pig, its wear, the wall and the speed. No
  correlation is supplied. Values of 0.05 to 0.3 mm cover what is commonly assumed; run a range.
- Liquid volumes are additive. Liquid in fittings and branches, and liquid that passes a pig forwards, are
  not included.

### Mixing inside a batch

The film enters a batch at its front and the film it leaves comes from its back, so liquid moves through the
batch from front to back by the film volume per metre travelled. How fast the water reaches the back decides
what the next pig leaves on the wall.

| Setting | Batch | Effect |
|---------|-------|--------|
| default | one mixed volume | The water is at the back at once. Most water in the final film: the conservative bound. |
| `setBatchMixing(n, 0.0)` | `n` sections in series, no mixing between them | The water reaches the back only when the film volume passed exceeds the batch volume. Least water in the final film. |
| `setBatchMixing(n, lambda)` | sections with turbulent axial mixing | The batch mixes over a length $\sqrt{2\lambda x}$ while it travels $x$. |

- $\lambda = D_{ax}/u$ is the axial dispersion coefficient over the train speed.
  `PigTrainDewatering.taylorDispersionLength(D, f)` gives Taylor's value for turbulent pipe flow,
  $D_{ax} = 10.1\,R\,u^*$ with $u^* = u\sqrt{f/8}$: about 0.1 m for a 0.3 m pipe.
- Taylor's value is for an open pipe. A batch closed by two pigs also circulates between them, so it mixes at
  least this fast: run the default as the other bound.
- `getArrivingBatchProfile(batch, component)` gives the composition along each batch at the outlet, front to
  back, to compare with samples taken while a batch is received.
- Use 20 sections or more; sections in series add some numerical mixing of their own.

## Drying

Each cell of `PipelineDryingStudy` holds a film on the wall and a pool at the bottom of the pipe.

| Part | Model |
|------|-------|
| Gas | Plug flow, quasi-steady: marched from the inlet through the cells at every time step. In a cell it approaches the equilibrium composition over the liquid exponentially with the number of transfer units. Constant molar flow (dilute vapour). |
| Equilibrium at the liquid surface | Flash of the liquid with gas at the cell pressure and liquid temperature, with the equation of state of the supplied fluid. Held until the liquid composition has changed by 5 % or the temperature by 2 K. |
| Gas side | Chilton-Colburn on the Darcy friction factor (Haaland): $Sh = (f/8)\,Re\,Sc^{1/3}$; $Sh = 3.66$ below $Re = 2300$. Diffusion coefficients from the gas phase of the fluid. |
| Liquid side | A layer at rest, $k_L = 3.41\,D_L/\delta$, with $D_L = 1.2\times10^{-9}\,(1\ \mathrm{mPa\,s}/\mu)$ m²/s. |
| Wall film to pool | Laminar drainage (Jeffreys): $\mathrm{d}\delta/\mathrm{d}t = -k\,\delta^3$, $k = \tfrac{9}{2\pi^2}\rho g/(\mu D)$, down to a retained thickness (half the wall roughness by default). |
| Pool along the pipe | With `setElevationProfile`: the pool of the higher cell flows to its lower neighbour as a shallow layer (laminar, capped by a turbulent estimate), and collects in low points. |
| Heat | Off by default: the liquid is at the ambient temperature. `setAmbientHeatTransferCoefficient` adds a balance between the gas, the surroundings and the heat of evaporation, which comes from the temperature dependence of the equilibrium ratio. |
| Pressure | Isothermal compressible flow from the outlet pressure and wall friction. |

A film or pool can take a component up as well as give it off. A MEG-rich film downstream of a wet stretch
takes water out of the gas.

### What decides the drying time

The gas reaches equilibrium with the film within tens of metres (several transfer units per 50 m cell at
1 m/s in a 0.3 m pipe). Drying is therefore limited by **how much water the gas can carry**, not by the transfer
coefficient:

$$t \approx \frac{m_{water}}{\dot n_{gas}\,(y^*_{water} - y_{in})\,M_{water}}$$

- Over a water film the gas leaves saturated until the film is gone.
- Over a MEG film the gas leaves at the water content in equilibrium with the film, far below saturation, from
  the first moment. Whether the gas is "dry" then depends on the MEG content of the film, not on time.
- At the same gas velocity the pressure hardly changes the time: the gas carries the same water per volume.
  It changes the water content in ppm in inverse proportion.

### Results

`PipelineDryingStudy.Result` gives per stored row: the outlet mole fractions and the outlet water dew point
(`NaN` until the train has arrived), the liquid left and carried away, the coldest liquid temperature, and
profiles of the gas, the film and the pool along the pipe. `getDryingTimeSeconds(limit)` is the time from the
arrival of the train until the outlet stays below a water mole fraction. `getMassBalanceError` compares the
liquid at the start with what is left and what the gas took.

A water dew point below 0 °C refers to subcooled liquid water, not ice, and is limited to -60 °C.

## Settings of `PipelineDryingStudy`

| Setting | Default | Meaning |
|---------|---------|---------|
| `setInitialFilm`, `setInitialPool` | – | Liquid at the start, in kg per m of pipe per cell and component. |
| `setGasMassFlow(kg/s)` | – | Flow of drying gas. |
| `setOutletPressure(Pa)` | pressure of the inlet gas | Pressure at the outlet. |
| `setAmbientTemperature(K)` | temperature of the inlet gas | Temperature of the surroundings and of the liquid. |
| `setPigVelocity(m/s)`, `setExposureTimes(s)` | whole pipe at time zero | When the train has passed each cell. |
| `setElevationProfile(m)` | none | Elevation of the cell centres; pools run downhill. |
| `setDrainage(boolean)` | `true` | Wall film drains to the pool. `false` keeps it on the wall, which dries fastest. |
| `setRetainedFilmThickness(m)` | half the roughness | Film that does not drain. |
| `setAmbientHeatTransferCoefficient(W/m2K)` | `NaN` | Heat balance of the liquid; `NaN` is isothermal. |
| `setRoughness(m)` | 4.5e-5 | Wall roughness. |
| `setStepControl(s, share)` | 60 s, 0.1 | Largest step and largest relative change of a liquid inventory per step. |

## Verification

| Check | Test |
|-------|------|
| A single pig leaves a film of the fill liquid; one batch in one cell against a hand calculation; every component conserved over a train; batches diluted along the pipe; a used-up batch passes the film on | `PigTrainDewateringTest` |
| Without mixing the water stays at the front of a batch and the film behind it is the batch liquid; strong mixing gives the completely mixed batch; Taylor's estimate lies between | `PigTrainDewateringTest` |
| On a level pipe the train moves at the injected gas volume; the gas mass adds up; uphill needs the head of the column; the speed limit holds downhill | `PigTrainHydraulicsTest` |
| Saturation water content of nitrogen over water within 10 % of the vapour pressure of water over the pressure, and halved at twice the pressure | `PipelineDryingStudyTest` |
| A water film dries in the time given by the water on the wall over the carrying capacity of the gas, within 5 %; twice the gas flow halves the time | `PipelineDryingStudyTest` |
| 90 wt% MEG lowers the water content of the gas to 15 to 40 % of saturation; the gas carries MEG at ppm level | `PipelineDryingStudyTest` |
| A dry MEG film takes water up from wet gas | `PipelineDryingStudyTest` |
| Drained liquid dries more slowly; laminar drainage against the Jeffreys solution | `PipelineDryingStudyTest` |
| With a heat balance the film is colder than the surroundings and dries more slowly | `PipelineDryingStudyTest` |
| Liquid collects in a low point with every component conserved; exposure times reproduce a constant pig velocity | `PipelineDryingStudyTest` |

These are equation, limit and conservation checks.

## Measured effects

**5 km level pipe, 0.3 m bore, 5 °C, nitrogen with 20 ppm water at 10 bara and 1 m/s** (100 cells; each pig
leaves 0.1 mm; 3.5 m³ batches; 2026-11-29). The first film holds 471 kg of water. Time is counted from the
arrival of the train; the gas at 5 °C can hold 936 ppm of water.

| Train | Water in final film (kg) | MEG in final film (wt%) | First gas at outlet (ppm / dew point) | Hours to -20 °C | Hours to -30 °C |
|-------|--------------------------|-------------------------|---------------------------------------|-----------------|-----------------|
| One pig, no MEG | 471 | 0 | 936 / 5 °C | 279 | 284 |
| 1 batch 98 wt% | 40 | 87 | 296 / -11 °C | 71 | 111 |
| 2 batches 98 wt% | 12 | 97 | 78 / -27 °C | 0 | 45 |
| 3 batches 98 wt% | 11 | 98 | 60 / -30 °C | 0 | 0 |
| 3 batches 95 wt% | 26 | 95 | 136 / -21 °C | 0 | 110 |
| 3 batches 90 wt% | 52 | 90 | 240 / -14 °C | 102 | 143 |
| 3 batches 80 wt% | 103 | 80 | 396 / -7 °C | 146 | 172 |

- **The MEG content of the film decides the dew point.** With 98 wt% MEG in the film the gas is at -30 °C from
  the first moment; with 90 wt% it takes four days of purging to reach -20 °C.
- **The first batch does most of the work**, and arrives diluted: 87, 97 and 98 wt% MEG for the three batches.
- **Gas velocity:** 3 m/s instead of 1 m/s cut the time to -20 °C from 102 to 32 h (90 wt% MEG) and from 279
  to 94 h (no MEG).
- **Pressure at the same velocity:** 2, 10 and 30 bara gave 104, 102 and 101 h to -20 °C (90 wt% MEG). The
  first gas held 1,158, 240 and 88 ppm.
- **Film thickness:** 0.2 mm instead of 0.1 mm doubled the time (204 h, 90 wt% MEG).
- **Drainage** of the film to the bottom of the pipe: 102 h against 110 h without it to -20 °C, but a longer
  tail, 207 against 120 h to -40 °C (90 wt% MEG).
- **Heat balance** at 10 W/m²K: no visible change at 10 bara; 280 against 279 h at 2 bara without MEG.
- **Carrier gas:** methane instead of nitrogen gave the same result within 1 %.
- **Numerics:** 200 cells or a 15 s step limit changed the times by less than 0.5 %. A run takes 10 s to
  3 min.
- MEG stays in the pipe: the gas carried about 1.5 ppm, and 99 % of the MEG was still there after 20 days.

## Limits

| Missing | Effect |
|---------|--------|
| Comparison with a measured drying curve or with MEG samples at a receiver | Decides whether the film left by a train and the drying time can be trusted quantitatively. |
| A model for the film a pig leaves | The film thickness is the most uncertain input and the result is close to proportional to it. |
| Measured mixing in a batch between pigs | The mixing along a batch runs from none to complete with `setBatchMixing`; Taylor's estimate for an open pipe is not validated for a batch between pigs. |
| Liquid passing a pig forwards | MEG lost from a batch into the liquid ahead of it is not included. |
| Liquid moved along the pipe by the gas | Pools in low points are also pushed downstream by the gas; here only gravity moves them. |
| A pool that fills the pipe | The gas passes over a pool whatever its depth; a liquid plug in a deep low point is not represented. |
| Salt | Seawater is treated as water. Salt left behind by evaporated seawater is not tracked. |
| Hydrates and ice | Not modelled. Whether the film is safe against hydrates at start-up needs a separate check with the MEG content from this model. |
| Dispersed liquid | No droplets torn from the film or the pools. |

## Related

- [Pig motion](pig-motion.md): mechanics of a single pig under a prescribed pressure difference.
- [Non-equilibrium MEG/water film transfer in TwoFluidPipe](TwoFluidPipeFilmDrying.md): the two-fluid route with
  a moving liquid and user-supplied transfer coefficients.
- [Non-equilibrium two-phase pipe flow](non-equilibrium-two-phase-pipe-flow.md): multicomponent film transfer for
  condensate and aqueous phases in `TwoFluidPipe`.
