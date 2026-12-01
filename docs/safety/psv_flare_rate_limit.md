---
title: "PSV Flare Rate Limit (AIV, Mach, Back Pressure)"
description: "Maximum relief rate of a PSV group into a flare network from TR1951 acoustic-induced vibration along each route, Mach number and back pressure, plus PSV inlet pressure and vendor control-valve Cg."
---

`PsvFlareRateLimit` finds the largest relief rate a group of pressure safety valves (PSVs) can send into a flare
network before one of three limits is reached:

- **Acoustic-induced vibration (AIV):** TR1951 v7.03 section 7, evaluated in every pipe on the route from each
  source to the flare tip.
- **Mach number:** maximum Mach on the flow path divided by its limit (for example 0.7 in tail pipes and 0.6 in
  sub-headers and headers).
- **Back pressure:** largest back pressure divided by the allowable back pressure of the PSV.

**Class:** `neqsim.process.safety.overpressure.PsvFlareRateLimit`

The class does not solve the flare hydraulics. Back pressure and Mach number come from a flare network solver, for
example [`FlareHeaderNetwork`](../process/equipment/flare_header_network.md), at a few PSV rates, expressed as a
factor on a base rate per PSV. The class
then evaluates the limits between and beyond those points. This matters in practice because flare network solvers
often do not converge at low rates, while the AIV limit can sit below the converged range.

## AIV method

For each relieving source the sound power level is TR1951 equation (a), with the mass flow equal to the rate factor
times the base rate and the back pressure from a quadratic fit of the supplied data:

$$
PWL = 10\log_{10}\left[\left(\frac{P_1-P_2}{P_1}\right)^{3.6}\left(\frac{W}{3600}\right)^2\left(\frac{T_1}{M}\right)^{1.2}\right] + 126.1
$$

with $W$ in kg/h, $T_1$ in K, $P_1$ and $P_2$ in bara. Along each route the level is reduced by $0.06\,L/D_i$
(equation b, $L$ and $D_i$ in mm). Where several routes share a pipe the levels are added by energy (equation d).
Each pipe is compared with the acceptance level $173.6 - 0.125\,D_i/t$ (equation e), with an optional +5 dB credit
for a PSV that operates at most 12 hours in plant life when the section 7.4 design improvements are applied.

Fixed sources, for example control valves that relieve at a constant rate in the same scenario, add a constant
sound power level to the pipes on their route. Pipes shared by several routes must be the same `RouteSegment` object.

## Example

```java
RouteSegment tail = new RouteSegment("tail", 202.7, 8.18, 3.0);
RouteSegment header = new RouteSegment("header", 441.4, 7.92, 10.0);
List<RouteSegment> route = Arrays.asList(tail, header);

PsvFlareRateLimit study = new PsvFlareRateLimit("PSV group", 100000.0); // base rate per PSV, kg/h
double[] factors = {0.5, 0.8, 1.0};
study.addRelievingSource("PSV-A", 32.28, 324.9, 20.21, route)
    .setBackPressureData(factors, new double[] {6.4, 9.0, 10.5}); // PSV outlet back pressure, bara
study.setMachData(factors, new double[] {0.86, 1.02, 1.12}); // Mach / limit
study.setBackPressureData(factors, new double[] {0.43, 0.68, 0.85}); // back pressure / allowable

Map<String, Object> result = study.evaluate(false, 0.05, 2.0); // no +5 dB PSV credit
String governing = (String) result.get("governing"); // "aiv", "mach" or "backPressure"
double maxRate = (Double) result.get("governing_rate_kgPerH");
double pInlet = PsvFlareRateLimit.psvInletPressure(32.28, 0.054, maxRate, 100000.0);
```

`aivBySegment(factor, credit)` lists the sound power level, acceptance level and margin of every pipe, worst first,
and `worstAivSegment` names the limiting pipe.

## AIV per the TR1951 calculation spreadsheet

Project AIV checks are often done in the TR1951 calculation spreadsheet ("Acoustic fatigue evaluation acc. to TR1951
(sonic velocity included)", Rev. 2.00). `neqsim.process.safety.vibration.Tr1951AivNetwork` reproduces that sheet row
by row, so the check can be repeated for every flare trial without Excel. Each row of the sheet is a segment between
two numbered locations:

- **Source.** A segment whose Start is not the End of another segment is a source and gets equation (a). The sheet
  adds $2.45\times10^{-12}$ inside the logarithm so that a zero pressure drop stays finite.
- **Downstream segments.** A segment downstream of one or more others takes the energy sum of their End levels,
  after any local attenuation.
- **Level along the segment.** The level falls by $0.06\,L/D_i$ along the segment, plus 6 dB at the End if the flow
  there is sonic.
- **Limits.** The level at the Start (sheet column W) is checked against the limit X, and the level at the End
  (column Y) against the limit Z. Both limits are $173.6 - 0.125\,D_i/t$, plus:
  - 5 dB where design improvements apply on a short-term (relief valve) segment. At the Start this applies to every
    source segment. At a junction NeqSim grants the downstream Start credit only when every incoming End declares
    improvements. Mixed declarations receive zero Start credit regardless of how the segments are ordered.
  - a short-duration margin for an event duration $d$ below 12 h (`shortDurationMarginDb`). It comes from a two-slope
    S-N curve (slopes 3 and 5, knee $N_0 = 5\times10^7$, 2000 Hz) and uses
    $10\log_{10}$ of the squared stress-range ratio between $d$ and 12 h. For 60 min this is 6.56 dB.

```java
Tr1951AivNetwork net = new Tr1951AivNetwork();
net.addSegment("PSV-A n/s expander", "101", "102", 323.9, 6.35, 1814) // OD, wall, length in mm
    .setSource(32.28, 10.87, 51.77, 135000.0, 20.2135) // P1, P2 bara, T1 C, kg/h, g/mol
    .setShortTerm(true).setDurationMinutes(60);
net.addSegment("weldolet", "102", "1", 323.9, 6.35, 2475).setShortTerm(true).setDurationMinutes(60);
for (Map<String, Object> row : net.evaluate()) {
  boolean ok = (Boolean) row.get("pass"); // pwlStart <= limitStart and pwlEnd <= limitEnd
}
double worst = net.worstMarginDb(); // largest level minus limit, positive fails
```

`Tr1951AivNetworkTest` rebuilds a sheet with four PSVs, 12 inch tail pipes, an 18 inch sub-header and a 20 inch
header, and reproduces all 13 rows of the cached spreadsheet values to 0.001 dB. In a flare study (2026-12-01), 31
trial flows checked in the spreadsheet and in NeqSim agreed to 0.0000 dB.

`Tr1951AivNetwork.fromFlareNetwork(network, true)` builds the segments from a solved
[`FlareHeaderNetwork`](../process/equipment/flare_header_network.md): one segment per pipe with flow, the source
data from the relieving valves and their solved back pressure, and sonic ends from choked pipes. Set design
improvements and durations on the returned segments before `evaluate()`.

With a fixed segment list and back pressures from another solver, call `updateSource(flow, p2)` on each source
segment for every trial. Add the worst margin as a criterion with
`PsvFlareRateLimit.addUtilisationLimit("AIV sheet", factors, 10^(margin/20))`.

The sheet's credits change the answer. In that study they raised the AIV limit from 207 t/h (TR1951 section 7
without the credits) to above the model file rate, and Mach in the main header then governed at 375 t/h. Record the
duration and design-improvement basis for every row. A row without a duration gets no credit; in the study that row
was the worst AIV location.

## All criteria simultaneously

A flare study usually has more acceptance criteria than AIV, Mach and back pressure: for example Mach limits per pipe
class (tail pipe 0.7, sub-header and main header 0.6, flare tip 1.0), $\rho v^2 \le 200\,000$ kg/(m s²) in every
pipe and a built-up back pressure of at most 12 barg. Add each one as a utilisation curve (value divided by its limit)
at the solved rate factors:

```java
study.addUtilisationLimit("rhoV2", factors, new double[] {0.60, 0.82, 0.91});   // max rho v^2 / 200000
study.addUtilisationLimit("machTip", factors, new double[] {0.53, 0.74, 0.87});  // tip exit Mach / 1.0

Map<String, Object> result = study.evaluate(false, 0.05, 2.0);
double accepted = (Double) result.get("accepted_factor"); // highest factor where every criterion passes
List<String> failing = study.failingCriteria(1.1 * accepted, false); // the criteria rejecting the next trial
Map<String, Double> utilisation = study.utilisation(accepted, false); // all criteria at the accepted rate
```

For a finite utilisation, values at or below 1 pass. AIV utilisation is $10^{\text{margin}/20}$, so 1 corresponds
to a margin of 0 dB. Supply finite data and strictly increasing factors for interpolated curves. Each additional
criterion needs a unique name. The names `aiv`, `mach`, `backPressure`, `governing`, `accepted` and `none` are reserved.

`evaluate` finds the **first exceedance within the requested interval** for each criterion. The search checks every
linear interpolation knot, extrapolates from the end segments, and checks the turning point of the fitted
back-pressure curve. The quadratic fits use centred, scaled rate factors so that closely spaced solver points
retain their pressure variation. Fitting requires three independent rate factors. For AIV it bounds each source by the highest rate and lowest fitted outlet pressure in an
interval, then subdivides intervals where the combined bound could exceed a pipe's limit. The first failing
criterion defines both the governing factor and the accepted factor at its passing boundary. A criterion that
recovers at a higher rate cannot extend that boundary. If the AIV bound cannot be resolved within the numerical
search budget, the calculation raises an error.

If the lower bound already fails, `accepted_factor` is `NaN`. If the interval passes throughout, the accepted
factor is the upper bound and `governing` is `none`. A curve that only touches its limit still passes. A rate from
extrapolated data should be identified as such in the study report.

## PSV inlet pressure

`psvInletPressure` returns the relieving pressure at the protected equipment minus the inlet-line loss scaled with
the square of the flow from a reference value, for example the inlet loss reported by the flare solver at the base
rate.

When the relieving pressure is specified at the PSV inlet flange instead, `requiredUpstreamPressure` works backward
and adds the inlet loss. For a real inlet line, calculate the loss from the isometrics (friction, fittings, elevation
and acceleration, each path with its own flow) and use the path that needs the highest pressure.

## Control-valve Cg

`ValveInterface.getCg()` returns $C_v \times 1360$, the constant of the ISA-75.01 US-unit gas equation. It is not
the vendor gas coefficient. Use `getCg(c1)` for the vendor coefficient $C_g = C_v \times C_1$.

When no vendor $C_1$ is known, `ControlValveSizing.c1FromXt(xT)` estimates it as $C_1 = 39.76\sqrt{x_T}$. This
follows from equating the choked flow of the Fisher universal gas equation with the choked flow of the ISA-75.01
equation ($Y = 2/3$ at $x = x_T$). `calcValveSize` reports both values (`C1_from_xT` and `Cg_vendor`).

## Validation

- The single-source AIV limit matches the closed-form inversion `maxMassFlowTr1951`.
- Four equal sources on a shared pipe give exactly half the rate per source (+6.02 dB).
- The back-pressure fit is exact for quadratic data.
- The tests are in `PsvFlareRateLimitTest`.
- For a scenario with four PSVs and two control-valve sources the TR1951 equation (a) level agrees with the source
  sound power level of a commercial flare network solver to 0.01 dB.

## Limitations

- The hydraulics are only as good as the supplied solver data. The quadratic back-pressure fit is an extrapolation
  outside the supplied rates.
- The method is single-phase gas screening. It does not cover branch-connection geometry or weld detail.
