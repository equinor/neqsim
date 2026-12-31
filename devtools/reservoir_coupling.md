# Reservoir and host screening

Use the [synthetic requests](../neqsim-process/src/test/resources/reservoir) on a server advertising the corresponding action. Pressures are absolute bar, lengths in metres unless labelled otherwise, temperatures in Celsius and standard phases at 288.15 K and 1.01325 bara.

## Black oil and vertical flow performance

Pass metric-coupling.json to runReservoir. Check validation before using the METRIC DENSITY, PVTO, PVDG and PVTW include. Supply measured water properties. The final saturated oil row carries the undersaturated branch. Free gas data end at saturation. Verify coverage before simulation. The synthetic SRK case gives about 146.68 bara bubble pressure and 1.124 kg/Sm³ stock-tank gas. NeqSim readback cannot establish OPM acceptance or agreement with lab data.

Use producer.vfp with action=vfp for standalone generation. Supply separate stock-tank gas and oil mole compositions. For oil tables call createWellStream(oilSm3PerDay, waterCut, gasOilRatio, alq), then flowline.withTubing(tubing).bottomHolePressure(oilSm3PerDay, hostBara, waterCut, gasOilRatio, 0) for the inverse. Without the line the pressure argument is wellhead pressure. GOR is Sm³/Sm³ and cut is a fraction of liquid. Use increasing axes and check getLastFailure() on the providers after a nonfinite trial.

At 2500 Sm³/day, 10% water cut, GOR 170 and 60 bara delivery, expect about 208.9 bara bottom-hole pressure with tubing alone and 210.0 bara with the 8 km flowline. The fluid cools linearly with depth from the bottom-hole to the wellhead temperature. The surface fluids are independent illustrative inputs. Calibrate against separator data.

Place the PVT include in PROPS and VFP tables before the associated controls in SCHEDULE. Verify well names, datum, table numbers, rate bases and THP location. Avoid counting tieback losses twice. Run a separate matching Flow case and inspect convergence and material balance.

## Production and SURF

Pass forecast.json to runReservoir. Each row specifies field oil rate, reservoir pressure, water cut and GOR. The tieback carries total flow and tubing carries each equal share. Optional maxLiquid_Sm3d caps field liquids and liftHead_bar adds specified support. Review each row for unresolved hydraulics. Pressures are prescribed without aquifer prediction. Use subsea.json for a separate gas-equivalent rate and cost screen with constant inlet heat capacity. Structural loads require independent assessment.

On SimpleReservoir oil and water production and water injection streams, Sm3/day, Sm3/hr, Sm3/min and Sm3/sec refer to the corresponding stock-tank liquid phase. Supply a fluid yielding that phase. Mass rates describe total stream mass. Gas rates and prefixed gas units retain their previous meaning.

## Shutdown

Pass shutdown.json to runFlowAssurance. The short transient tests stage changes. Specify a project duration and sample interval for studies. Use depressurizeTo_bara for an imposed outlet pressure during shut-in. Omit hydrate_C for local flashes with an explicit wet feed and any inhibitor. Supply wax onset. Crossings depend on time resolution. Plot with `python devtools/flow_assurance_plots.py response.json history.png`.

TwoFluidPipe.calculateHydrateCooldownTime() is the inlet screen in hours. getHydrateCooldownTime("h") uses the coldest flowing section after a run and requires a configured threshold. Positive infinity means the target cannot be reached by that cooling model. Neither screen predicts plug growth.

## Produced water and recompression

Set includeOperatingReport to true on runProcess. For a three-phase separator compare liquidQuality with separatorQuality on the liquid ports. Values in ppm by mass describe carried phases and exclude dissolved material. An ideal split with zero carryover cannot predict discharge compliance. Inspect retention in minutes against the screening minima. Set maxDischargeTemperature_C to the project limit (screening default 150 °C). Inspect dischargeCheck, suctionCheck and operatingReport.warnings. The pump margin subtracts factored required NPSH from available NPSH. Verify the vendor curve before use.

## Long well networks

Pass the saved nodes/elements definition under network with action=startWellNetwork to streamSimulation. Retain operationId and call pollResults on the same server and identity, starting at lastIndex=0. Use nextPollIndex on subsequent calls. iterationChecks counts hydraulic and composition iteration boundaries. The single final record in newResults has its own status, iterations (last hydraulic pass), totalHydraulicIterations, computationTime_ms and msPerIteration (wall time divided by total hydraulic iterations across all passes). Use it only when converged. cancelOperation requests a stop between iterations. A running flash can finish first. Estimate cost on the actual geometry and fluids because thermal iterations and phase changes preclude a fixed time per node.

For chokes, kv is the full-open flow coefficient and opening_percent ranges from 0 to 100 (default 100). The default characteristic scales the coefficient linearly. Supply settings.thermal explicitly for reproducible temperature studies. A temperature_C on a source node enables thermal calculation if the flag is omitted.

Use template, manifold and plem nodes as hydraulic junctions. Define header routing explicitly with edges. Close an individual well by setting its choke opening_percent to zero. With thermal calculation enabled, optional hydrate_C and wax_C on each element produce margins at the colder endpoint. These do not bound the minimum inside the pipe. Use a distributed study for local risk and cooldown.

For a converged, positive-flow thermal sink on one shared fluid basis set exportArrivals to true. Read nodes[].arrivalProcess on that sink, append the topside train referencing Arrival, and submit to runProcess. Preserve both JSON inputs to replay the handoff. Review the new arrival after changing downstream pressure. The handoff is one-way.

## Replaying and checking results

For a live oil with the standard conditions above, use
`BlackOilConverter.convertLiveOil(fluid, 379.15, pressuresBara)`. This uses the
same checks as MCP and rejects unsuitable tables. For custom conditions use
`BlackOilConverter.convert(fluid, temperatureK, pressuresBara, pressureStdBara, temperatureStdK)`
and inspect `liveOilValidation` before export. The general converter also
serves fluids outside the live-oil export domain.

After changing network settings or connections, rerun before reading the
endpoint. Check `solved()` and the reported pressure and mass residuals.
When replaying annual rows, only use arrival results from the current solve.
A shut-in or capacity-limited row has no calculated delivery temperature.

For shutdown studies, inspect `history[].sections[].liquidHoldup` as a volume
fraction. Each entry in `sectionCrossings` identifies a zero-based section.
`hydrateTime_s` and `waxTime_s` are the first sampled nonpositive margins
since the initial flowing state. The corresponding stage is recorded.
An omitted time means no crossing was sampled. Holdup alone cannot establish
the peak restart slug volume.
