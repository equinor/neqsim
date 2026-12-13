# Reservoir and host screening

Use the [synthetic requests](../src/test/resources/reservoir) on a server advertising the corresponding action. Pressures are absolute bar, lengths in metres unless labelled otherwise, temperatures in Celsius and standard phases at 288.15 K and 1.01325 bara.

## Black oil and vertical flow performance

Pass metric-coupling.json to runReservoir. Check validation before using the METRIC DENSITY, PVTO, PVDG and PVTW include. Supply measured water properties. The final saturated oil row carries the undersaturated branch. Free gas data end at saturation. Verify coverage before simulation. The synthetic SRK case gives about 146.68 bara bubble pressure and 1.124 kg/Sm³ stock-tank gas. NeqSim readback cannot establish OPM acceptance or agreement with lab data.

Use producer.vfp with action=vfp for standalone generation. Supply separate stock-tank gas and oil mole compositions. For oil tables call createWellStream(oilSm3PerDay, waterCut, gasOilRatio, alq), then flowline.withTubing(tubing).bottomHolePressure(oilSm3PerDay, hostBara, waterCut, gasOilRatio, 0) for the inverse. Without the line the pressure argument is wellhead pressure. GOR is Sm³/Sm³ and cut is a fraction of liquid. Use increasing axes and check getLastFailure() on the providers after a nonfinite trial.

At 2500 Sm³/day, 10% water cut, GOR 170 and 60 bara delivery, expect about 201.5 bara bottom-hole pressure with tubing alone and 202.7 bara with the 8 km flowline. The surface fluids are independent illustrative inputs. Calibrate against separator data.

Place the PVT include in PROPS and VFP tables before the associated controls in SCHEDULE. Verify well names, datum, table numbers, rate bases and THP location. Avoid counting tieback losses twice. Run a separate matching Flow case and inspect convergence and material balance.

## Production and SURF

Pass forecast.json to runReservoir. Each row specifies field oil rate, reservoir pressure, water cut and GOR. The tieback carries total flow and tubing carries each equal share. Optional maxLiquid_Sm3d caps field liquids and liftHead_bar adds specified support. Review each row for unresolved hydraulics. Pressures are prescribed without aquifer prediction. Use subsea.json for a separate gas-equivalent rate and cost screen with constant inlet heat capacity. Structural loads require independent assessment.

On SimpleReservoir oil and water production and water injection streams, Sm3/day, Sm3/hr, Sm3/min and Sm3/sec refer to the corresponding stock-tank liquid phase. Supply a fluid yielding that phase. Mass rates describe total stream mass. Gas rates and prefixed gas units retain their previous meaning.

## Shutdown

Pass shutdown.json to runFlowAssurance. The short transient tests stage changes. Specify a project duration and sample interval for studies. Use depressurizeTo_bara for an imposed outlet pressure during shut-in. Omit hydrate_C for local flashes with an explicit wet feed and any inhibitor. Supply wax onset. Crossings depend on time resolution. Plot with `python devtools/flow_assurance_plots.py response.json history.png`.

TwoFluidPipe.calculateHydrateCooldownTime() is the inlet screen in hours. getHydrateCooldownTime("h") uses the coldest flowing section after a run and requires a configured threshold. Positive infinity means the target cannot be reached by that cooling model. Neither screen predicts plug growth.
