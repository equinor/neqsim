---
name: neqsim-well-sand-erosion
version: "1.0.0"
description: "Sand og erosjon fra brønn, sandproduksjon, erosjonsvurdering, sandrate og strupeventil. Trace sand from a producing well through choke, flowline and shared header to separator; rank erosion and derive well-equivalent sand limits with NeqSim."
last_verified: "2026-12-14"
requires:
  java_packages: [neqsim.process.sandmanagement]
---

# Well sand and erosion screening

Use with [@well-sand-erosion](../../agents/well-sand-erosion.agent.md) and
[neqsim-sand-management](../neqsim-sand-management/SKILL.md).
Assess produced solids, not formation failure, sanding onset or critical drawdown.

## Establish the source and route

- Record well, timestamp/time zone, producing hours, source, units, quality and
  sampling location. Align sand data with phase rates, pressure, temperature,
  choke position and routing. Separate steady production, restart and clean-up.
- Convert g/s to kg/producing day by multiplying by 86.4. For mass ppm use
  declared carrier mass rate times ppm / 1e6 (dilute basis); for volume ppm
  require the volume reference and particle density. Never use standard gas
  volume as local volume. Distinguish sand from scale and other solids.
- Require calibrated acoustic data with background, velocity correction and
  detection limit. Treat below-detection as censored, not zero. A separator
  sample alone cannot allocate sand to one well. Check recovered mass against
  integrated inflow, carryover and inventory change; flag unexplained imbalance.
- List actual tags in order: tree, choke, downstream fittings, flowline, riser,
  manifold and separator inlet as applicable. For each case express local sand
  kg/day as **f × well rate + b**, where f is the fraction reaching the tag and
  b is independently supported background sand kg/day. Series elements carry
  the same mass absent removal; conserve mass across branches and merges.
  Do not infer sand splits from fluid splits. Account for retention and
  remobilisation separately or mark downstream attribution unresolved.

## Calculate and compare

1. For each tag and case create a fresh `DnvO501ErosionModel`. Use `setFromFluid`
   with the locally flashed flowing fluid and actual ID (m), or documented local
   phase properties per the companion skill. Recompute downstream of pressure
   changes and after mixing. Set particle diameter (d50 in m), density, material,
   geometry factor and local `setSandRateGramPerS` explicitly. Evaluate only
   matching geometries. `chokeGallery` needs gallery radius, gap, effective
   height and actual volumetric throughput; it does not predict trim life.
2. Retain `ErosionResult.getWarnings()`, bulk velocity, `getRelativeLossMmPerTon()`
   and `getAnnualLossMmPerYear()` (continuous exposure). For each interval,
   multiply mm/tonne by local kg/day times producing hours divided by 24000.
   Sum losses over time **per tag**, never across tags. Compare with repeat
   thickness measurements at the same location, accounting for measurement
   uncertainty and other damage mechanisms.
3. Require an approved remaining erosion budget in mm and a positive horizon.
   Do not reuse total wall thickness or double-count corrosion allowance.
   For constant continuous service use `maxTolerableSandRateKgPerDay` and
   convert local capacity L to well capacity **(L - b) / f** for f > 0.
   If b exceeds L, even shutting out this contribution cannot satisfy the budget.
   For f = 0 check background only. Never divide by zero.
4. For a fixed schedule and a common well rate, sum interval losses separately
   for background and for one kg/day of well contribution. Divide remaining
   budget after background by the positive unit-rate loss. For variable rates
   report cumulative loss instead of assuming a common rate. Recalculate for
   changed hydraulics. Rank valid well capacities by minimum; test sensitivity
   to supported sand, particle size, flow and geometry ranges.

## Deliver

- Source table: case, period, well, measured or assumed sand rate, basis,
  uncertainty, evidence and routing.
- Component table: tag, case, ID, velocity, f, b, local sand, mm/tonne,
  mm/year, interval loss, remaining budget, well capacity and warnings.
- Report the controlling assessed component and the next measurement or
  inspection that would resolve uncertainty. Missing sand permits normalized
  loss only unless an explicit scenario is given. Missing geometry, invalid
  loss, unsupported model ranges or unknown allocations block a route-wide
  limit. Report exclusions. This is screening, not a safe operating envelope.

Balance check: with 10 kg/day from the well, a verified 60/40 sand split
gives 6 and 4 kg/day. Adding 2 kg/day from another well on the first branch
gives 8 kg/day there. A local capacity of 5 kg/day then permits only
(5 - 2) / 0.6 = 5 kg/day from the assessed well in this example.
