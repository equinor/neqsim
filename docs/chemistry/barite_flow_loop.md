---
title: "Barite wall deposition in a steel flow loop"
description: "Held-out wall-mass and axial-profile benchmark for electrolyte CPA and full Pitzer sulfate deposition."
---

# Barite wall deposition in a steel flow loop

Lu et al. dissolved the scale from individual steel coupons and measured the recovered barium by ICP-OES. This gives an axial wall-mass measurement independent of the outlet water analysis. The NeqSim benchmark uses run 4 to calibrate one direct wall-growth velocity per electrolyte model. Run 3 is held out in its entirety. Both models predict the total mass within the experimental mass-recovery discrepancy, but they miss the axial hot spot. The pipeline result reports `OUT_OF_DOMAIN` for predictive wall growth.

## Public observations and inputs

| Quantity | Run 4, calibration | Run 3, hold-out |
|---|---:|---:|
| 316 stainless steel tube length and inside diameter | 0.927 m, 5.334 mm | same |
| Mixed brine feed | 1 mol/kg water NaCl, 0.585 mmol/kg water each BaCl₂ and Na₂SO₄ | same |
| Reported pump flow | 240 mL/h | 720 mL/h |
| Nominal mean velocity, residence time | 0.002983 m/s, 311 s | 0.008950 m/s, 104 s |
| Injection duration | 44.5 h | 29.0 h |
| Integrated coupon mass | 0.5095 g | 0.4790 g |
| Axial center of captured mass | 0.3273 m | 0.4192 m |
| Terminal effluent Ba, mean of last three samples | 0.312 mmol/kg water | 0.409 mmol/kg water |
| Wall dissolution / time-integrated effluent depletion, reported recovery | 98.1% | 80.7% |

The reaction tube began downstream of the cooled mixing tee. It entered a 120 °C oil bath 0.10 m from the entrance. The benchmark assumes a linear brine warm-up from 4 to 120 °C over that distance, then isothermal flow. It uses 7.3 bara to represent the reported back pressure above 90 psig, the stated pump flow as local throughput, and an assumed constant 980 kg of solvent water per m³ of brine. Local fluid density, detailed entry temperature and wall roughness were not measured for each coupon. Crystal growth and changes in available wall area during startup are not resolved.

The run conditions and terminal samples come from Lu et al., *Industrial & Engineering Chemistry Research* 59 (2020), 7299–7309, Table 1 and Figures 2 and 4. The source of the digitized coupon rates is Lu’s open Rice dissertation, Figure 47, printed p. 85 (PDF p. 103). Thesis runs 3q and 6q have the same flow, geometry, duration, and sample recovery as journal runs 4 and 3, respectively. [Journal article](https://doi.org/10.1021/acs.iecr.0c00112) · [Rice dissertation](https://hdl.handle.net/1911/107927)

The [fixture](../../neqsim-process/src/test/resources/neqsim/process/chemistry/scale/lu_barite_wall_profiles.csv) stores the 18 coupon intervals from the steel inlet to outlet, including the 7.7 cm outlet coupon. Rates are time-averaged grams of barite per wetted m² per day. The values were read at the gold and grey marker centers on the lower panel of Figure 47, with the upper panel used at the overlapping 12.5 cm gold point. In its 661 × 428 pixel image, the vertical axis spans 50 g/(m² day) in 320 pixels. A two-pixel reading variation gives about 0.31 g/(m² day). Reading uncertainty alone is at most approximately 0.009 g and 0.006 g for the respective tube totals. The mass-recovery discrepancies above describe the larger experimental uncertainty. They are not confidence intervals. Powder dissolved in the outlet collection chelant can contribute to total effluent Ba.

## Holding out the 720 mL/h experiment

The [benchmark test](../../neqsim-process/src/test/java/neqsim/process/chemistry/scale/BariteFlowLoopBenchmarkTest.java) advances one fresh parcel through each actual coupon with the selected activity model. It evaluates the local saturation condition at the coupon midpoint temperature and carries the depleted brine to the next coupon. For this experiment the active route is direct growth on steel. Bulk particle formation and capture coefficients are fixed at zero. For each activity model a scalar root solve selects the direct surface velocity that reproduces 0.509473 g in run 4. The test stores those velocities so it can pick up changes in either the calibration or the untouched hold-out.

| Held-out result | Observed | Electrolyte CPA-MM | Full Pitzer |
|---|---:|---:|---:|
| Velocity fitted on run 4 (µm/s) | — | 3.17627 | 3.19016 |
| Wall mass (g) | 0.4790 | 0.4176 | 0.4178 |
| Relative wall-mass error | — | −12.8% | −12.8% |
| Axial wall-mass centroid (m) | 0.4192 | 0.4374 | 0.4380 |
| Coupon flux RMSE, 18 coupons (g/m²/day) | — | 8.16 | 8.09 |
| Axial maximum (m) | broad peak over roughly 0.15–0.40 | 0.025 | 0.025 |
| Total outlet Ba (mmol/kg water) | 0.409 terminal | 0.498 | 0.498 |

At the held-out rate, the center of deposited mass is within half of one ordinary coupon length (0.025 m) for both models. The maximum lies at the inlet in the model, well upstream of the measured band. The steady coefficients also overpredict terminal effluent Ba by 0.089 mmol/kg water for both models. The two models agree because their barium and sulfate activities agree in this brine. The barium and sulfate parameters of CPA-MM were refitted on 29 December 2026. The earlier parameters gave a wall mass 3.5% low, with a barite saturation far below Pitzer that the calibrated velocity compensated. The fit used wall mass integrated across the experiment including startup, whereas the terminal samples reflect the conditioned wall. These comparisons do not qualify the location of blockage, pressure-drop evolution or extrapolation to a different wall, velocity or brine.

## Formation and transport evidence from Rafiee et al.

Table 1 of Rafiee, Sorbie & Mackay (2023) specifies CFD cases (5 mm ID, 50 mm long, 1/4/8/50 mL/h, 50 tube volumes). Supplementary Table SA2 gives kinetic inputs. The physical mixing cell in Figure 9 was 120 mm long. Figure 10B images the cloudy precursor at 8 mL/h and Figure 13 images the wall region. Figure 14 compares barium consumption inferred from outlet ICP with simulations. The Table 1 inputs, computed concentration profiles and ramped-flow simulations are insufficient to identify both particle formation and particle attachment from the measured outlet alone. The Lu coupon measurements above independently assess wall deposition. [Rafiee et al., *Frontiers in Materials* 10 (2023)](https://doi.org/10.3389/fmats.2023.1198176)

There is a quantitative check on transferring the Rafiee precursor rate to this tube. Use the largest forward constant from their Figure 14 discussion, 0.002 m³/(mol s), neglect the reverse reaction and assume every precursor attaches immediately. For equimolar inlet concentration $C_0$ (mol/m³), irreversible second-order formation over residence time $t$ consumes at most $C_0 k C_0 t/(1+k C_0 t)$. This gives only 0.375 g at 240 mL/h and 0.297 g at 720 mL/h, below both measured wall inventories. The two studies have different thermal and surface conditions. Raising capture efficiency cannot repair that deficit. The comparison leaves independent bulk-formation and suspended-particle attachment measurements as requirements for qualifying the two-step route.
