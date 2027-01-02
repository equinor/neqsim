---
title: "Lessons Learned"
description: "Searchable database of practical engineering lessons extracted from 45+ solved tasks. Covers EOS selection gotchas, convergence failures, API quirks, and design insights."
---

# Lessons Learned

> **Purpose:** Practical lessons extracted from solved engineering tasks. Search this
> file before starting new work — many common mistakes and insights are documented here.
>
> **How to add:** After solving a task, append new lessons to the relevant category table.
> Keep entries concise and actionable.

---

## Thermodynamics & EOS

| Date | Lesson | Task Reference |
|------|--------|----------------|
| 2026-03-09 | SRK/PR give ~1000x lower water solubility in gas than reality (~0.02 vs ~125 mg/L at 5 bara, 20 C). **Use SRK-CPA** (`SystemSrkCPAstatoil`) for any system with water + hydrocarbon/CO2 — SRK ignores hydrogen bonding. | h2s_co2_distribution |
| 2026-03-09 | For produced water with TDS > 30,000 ppm, **Electrolyte-CPA** is essential. Salting-out reduces acid gas solubility by 20-60% at high salinity. | h2s_co2_distribution |
| 2026-03-09 | Water solubility in CO2 has a characteristic minimum at the CO2 saturation pressure (gas-liquid transition). CPA captures this but has ~30% mean error vs experimental data. | water_solubility_co2 |
| 2026-03-20 | NeqSim GERG-2008 matches REFPROP within 0.62% AARD for H2-containing mixtures. SRK performs surprisingly well for H2 density (AARD 2.0%). | h2_properties_data_comparison |
| 2026-03-23 | SRK and GERG-2008 give very different H2 K-values in CO2-rich systems: SRK predicts max 6.2 mol% H2 in gas; GERG-2008 predicts up to 21 mol%. **Always cross-validate with multiple EOS** for CO2+H2 systems. | smeaheia_co2_injection |
| 2026-03-27 | For H2 blending in export gas, **relative density** (not Wobbe index) is the binding EN 16726 constraint. Lean gas tolerates only ~8 mol% H2. Use `Standard_ISO6976` for gas quality calculations. | hydrogen_blending_export_gas |
| 2026-04-06 | Bug in electrolyte activity coefficient: `getActivityCoefficient(k)` (1-arg) retains counter-ions in reference phase, weakening Debye-Huckel by ~3x. **Use `getActivityCoefficient(k, waterIndex)`** with binary refPhase. Reduces MAE from 16.9% to 4.2%. | electrolyte_eos_development |
| 2026-04-09 | Standard SRK gives ~1000x lower methane solubility in water than SRK-CPA. For methane emission calculations from produced water degassing, **SRK-CPA is mandatory**. | mimee_code_review |
| 2026-04-13 | For sulfur deposition modeling, use SRK with **Huron-Vidal mixing rule** (mixing rule 2) — required for polar sulfur species. Standard "classic" mixing rule does not handle S8 polarity. | sulfur_heidrun_gt |
| 2026-04-16 | For CO2 water dew point analysis: use `SystemSrkCPAstatoil` with `waterDewPointTemperatureFlash()`. CO2 hydrates form at HIGHER temperature than water condensation — if dryers fail, hydrates form first. | co2_water_dew_point_snohvit |
| 2026-11-29 | A derivative that returns zero or an approximation with a comment such as "negligible for dilute solutions" must be checked against a finite difference before it is trusted. In CPA-MM the short-range term assumed a small packing fraction, but the packing fraction it uses sums all components and is 0.29 in liquid water. Its second volume derivative was 0 (finite difference -1.6e-3 at 1 mol/kg NaCl), its second temperature derivative had the wrong sign (-3.4e-4 against +1.5e-4) and its temperature-volume derivative was 0. Cp of 1 mol/kg NaCl changed from 69.2 to 62.8 J/(mol K) when the exact derivatives were used. | cpa_mm_volume_iteration |
| 2026-11-29 | Check `sum(n_i ln phi_i) = G_res/RT` (`ThermodynamicModelTest.checkFugacityCoefficients`) whenever a term is added to an equation of state. In CPA-MM the residual was 9.1 per mole of NaCl: the short-range `dF/dn_i` omitted the packing-fraction term and the ions omitted the CPA term although the radial distribution function depends on their co-volume. Mean ionic activity coefficients look right because the omission cancels against the infinite-dilution reference, while the water activity was above one and the osmotic coefficient -2.0 instead of 0.94. Completing the derivatives required refitting the ion-water energies (Na+, K+, Ca2+, Mg2+): parameters fitted to an inconsistent model compensate for its errors. | cpa_mm_volume_iteration |
| 2026-11-29 | State cached on a phase that depends on its volume (screening length, packing fraction) must be refreshed at every trial volume of the molar-volume iteration (`PhaseSrkCPA.updateVolumeDependentState()`), not after it. Refreshed afterwards, CPA-MM solved the pressure equation with the values of the previous call, returned one aqueous phase for methane and CO2 over brine at 20 bara, and gave results that depended on the previous flash. A result that changes when the same fluid object is reused is the symptom. | cpa_mm_volume_iteration |
| 2026-11-29 | `getMeanIonicActivity` returns the mean ionic activity coefficient on the mole-fraction scale; tabulated data (Robinson and Stokes, Pitzer) are on the molality scale. **Use `getMolalMeanIonicActivity`** for any comparison with data. The two differ by `x_water`: 3.6 % at 1 mol/kg and 11 % at 3 mol/kg NaCl. A test and a parameter refit compared the wrong scale; it was found because the osmotic coefficient integrated from the activity coefficients with the Gibbs-Duhem relation did not match the model's own osmotic coefficient (0.955 against 0.937 at 1 mol/kg). Run that cross-check whenever both properties are fitted. | ecpa_huron_vidal |
| 2026-11-29 | Before fitting parameters of a model term, print what the other terms actually use. In CPA-MM the constructor sets an ion co-volume from the ion diameter and a zero energy parameter, but `cpaon = 0` makes `calca()`/`calcb()` fall back to the SRK formulas with placeholder critical properties, so every ion has `b` = 17.8 cm3/mol and a large energy parameter. The effect of NaCl on density is underestimated by a factor of four. Implementing the published e-CPA form (ion-water interaction in the Huron-Vidal mixing rule, ions with `a` = 0 and `b` from the diameter) reproduced the published deviations with the published parameters and no refit, which is the strongest check of an implementation. | ecpa_huron_vidal |
| 2026-11-29 | When a phase subclass adds a term to the mixing rule by overriding `calcA`, `calcAi`, `calcAiT`, assemble `calcAT` as `0.5 * sum(n_i * calcAiT(i))` instead of adding the term to `super.calcAT`: the classic rule already builds its temperature derivative from the amount derivatives stored on the components, so the term is counted twice. `ThermodynamicModelTest.checkFugacityCoefficientsDT` catches it. | ecpa_huron_vidal |
| 2026-11-29 | Ion-specific electrolyte parameters fitted to one salt at a time do not transfer to mixtures. K+ fitted to KCl alone reproduced KCl to 0.5 % but gave up to 16 % in the activity coefficients of mixed NaCl-KCl at 3 mol/kg, because its fitted diameter (3.27 Å) differed strongly from that of Na+. **Put mixtures with a common ion in the objective** (the PHREEQC pitzer.dat catalogue in `PitzerParameterDatasets` gives the reference) and validate on brines that were not fitted. With mixtures included the same data gave 2.5 % for KCl and 2.2 % for the mixtures. The catalogue has no K-Mg mixing parameter, so it cannot serve as reference for brines holding both. | ecpa_huron_vidal |
| 2026-11-29 | A model that reproduces activity and osmotic coefficients can still have the wrong pure-solvent fugacity: both are ratios to the model's own pure water. CPA-MM used the Carnahan-Starling radial distribution function with CPA parameters fitted for the simplified one; water vapour pressure was 12-15 % low and every hydrate temperature 11 K low, while all activity tests passed. Check pure-component vapour pressure and a salt-free limit against the parent model for every derived equation of state. | cpa_mm_hydrate_application |
| 2026-11-29 | Ask whether a model works for the user's application by running that application against measurements, not by its unit tests. Running CPA-MM on gas/oil/brine, MEG and the 57 measured hydrate points in `pitzer_co2_hydrate_dissociation.csv` exposed three defects that 21 000 passing tests had not. | cpa_mm_hydrate_application |
| 2026-11-29 | After any multiphase flash with ions, compare the fugacity of each molecular component between phases. `TPmultiflash` returned unequal CO2 fugacities (40 against 70 bara) for brines with Ca2+ or Mg2+, because the reciprocal of an aqueous fugacity coefficient of 1e-305 overflowed in the phase-fraction Hessian and the refinement silently fell back. Scale quantities that span hundreds of orders of magnitude before squaring them. | cpa_mm_hydrate_application |
| 2026-11-29 | Two phase objects that converge to the same root make a fixed-topology flash singular: the split between identical phases is undetermined, the residual never settles and clipping the jittering fraction breaks the material balance (1e-7 in `TPHybridEosGeFlash` for a gas with ethane and no oil). Detect identical phases by composition and molar volume and merge them; do not loosen the acceptance tolerance. | cpa_mm_hydrate_application |
| 2026-11-29 | A stability analysis that stops at the first unstable trial depends on component order. `TPmultiflash` tried water before the heavy hydrocarbon, rejected the water trial as an aqueous duplicate and never evaluated the oil trial, so e-CPA returned gas and oil as one phase. After rejecting a trial, continue with the remaining ones. Test phase counts against the salt-free model on the same feed. | cpa_mm_hydrate_application |
| 2026-11-29 | Benchmark every flash change against the unchanged build (`target/neqsim-<version>.jar` from master on the classpath in place of `target/classes`), warm, with at least 30 repetitions and the result printed next to the time. First-call timings overstated the e-CPA/CPA-MM ratio eightfold. The comparison showed a 3.6 times slower three-phase brine hydrate calculation that no test reports, and led to two exact savings: fugacity coefficients do not depend on phase fractions (one `init(1)` per beta iteration is enough), and the damped beta step is unnecessary where the Newton step stays inside the bounds. | cpa_mm_hydrate_application |
| 2026-12-27 | Do not symmetrise a matrix that theory says is symmetric without looking at how asymmetric it is. `CriticalPointFlash` built its stability matrix through constant-pressure derivatives with a wrong conversion (off-diagonals -0.29 and -2.51, exact value -0.007 for both) and averaged the two. With the quartic term used in place of the cubic form as well, the critical point was wrong for every mixture (methane/propane 272.7 K and 32 bar instead of 323.0 K and 86.3 bar), while the only test checked that the pressure was positive. Compare a new solver with an independent route, here the phase envelope. | critical_point_solver |
| 2026-12-27 | Test equation-of-state derivatives also at specified temperature and volume (`setConstantPhaseVolume(true)`), with Euler's theorem `sum(n_j F_ij) + V F_iV = 0`. State that is only refreshed inside the molar volume iteration is stale there: `dFdNdV` was 1-2 % wrong for SRK-CPA and UMR-CPA, and PC-SAFT kept its state from an earlier volume (137 instead of 64 bara). The check costs one evaluation and also finds models that return zero for derivatives they do not have. | critical_point_solver |
| 2027-01-02 | Euler sums do not show an error that is distributed wrongly between the components. SAFT-VR Mie used the mean contact value of the mixture in the chain term of every component: `sum(n_i F_i) + V F_V = F` was exact, but nitrogen in n-hexane had a fugacity coefficient 24 % too high. Compare each `dFdN` with a difference of `F` at constant volume, for a mixture where all components have a different chain length. | EvenSol/NeqSim-Colab#920 |
| 2026-12-06 | When an electrolyte flash is slow for one gas mixture only, check the pure-component dielectric data before the solver. A 7-component natural gas with 3.5 wt% NaCl took 30-45 s per hydrate temperature (0.3 s without salt) because nitrogen, oxygen, n-butane and ammonia carried a corrupted copy of the water polynomial (relative permittivity 8e5 at 298 K) and ethylene, propene and the butenes carried values that were not dielectric data (5e6). A trace of n-butane in brine then had ln phi = -197 instead of +7.8, all of it moved into water on one Newton step and back on the next, the restored-ion refinement in `TPmultiflash` ran 50 x 50 iterations without converging, and the result was the silent unrefined fallback. Bisect by component, then print ln phi of each component in the aqueous phase at two trace concentrations; it must not depend on concentration. `NonPolarGasDielectricTest` bounds every correlation to 1-1000 at 298.15 K. | natural_gas_meg_salt_hydrate |

## Process Simulation

| Date | Lesson | Task Reference |
|------|--------|----------------|
| 2026-03-09 | Elemental sulfur (S8) deposition from JT cooling follows "5 C per 10 bar" heuristic — confirmed by NeqSim. S8 solubility drops 5 orders of magnitude from wellhead to downstream letdown. Use `TPSolidflash`. | draupner_sulfur |
| 2026-03-27 | 3-stage separation + recompression with 3 recycle loops converges for gas condensate (PR EOS). Mass balance achievable within 0.015%. **Key: use unique equipment names** in ProcessSystem. | kristin_process_model |
| 2026-04-07 | `getBeta()` returns the **first-phase** mole fraction — for water-bearing oil streams this is the AQUEOUS phase, not gas! **Use `hasPhaseType("gas")` and phase-specific getters.** | bacalhau_dry_gas_seal |
| 2026-04-09 | CO2 misattribution in vent gas: at 10% CO2, ~14% of reported "methane" is actually CO2. Use composition-specific emission factors, not blanket volumetric factors. | mimee_code_review |
| 2026-04-13 | FLNG LNG spec: N2 < 1 ppm requires a dedicated Nitrogen Rejection Unit (cryogenic distillation), not simple end-flash. Rich gas with benzene > 207 ppm needs a scrub column. | flng_feedgas |
| 2026-04-16 | Full platform model (62+ MW compression): scrubber liquid recycles (LP KO to 3rd sep, MP KO to 2nd sep, HP KO to inlet sep) are **essential** for mass balance closure. Single ProcessSystem with recycles works; mass balance within 0.013%. | asgard_a_process_model |

## Dynamic Simulation

| Date | Lesson | Task Reference |
|------|--------|----------------|
| 2026-03-07 | VU-flash CNG tank simulation requires **dt <= 10s** for stability; larger timesteps cause divergence in the VesselDepressurization energy balance. | cng_tank_filling |
| 2026-03-18 | Composite tank walls (k=0.6 W/mK, Biot ~2.0) need the transient wall model. Steel walls (k=45 W/mK, Bi=0.027) use lumped capacitance. The 75x conductivity difference dominates over orientation effects (only 0.3 C difference). | umoe_composites_cng |
| 2026-04-16 | NeqSim dynamic simulation scores 81% vs HYSYS Dynamics 88%. Best-in-class: VU-flash separator dynamics, HIPPS 2oo3 voting, DynamicRiskSimulator. Key gaps: implicit integration, adaptive timestep, rate-based absorber. | review_dynamic_control |

## API & Code Gotchas

| Date | Lesson | Task Reference |
|------|--------|----------------|
| 2026-03-07 | `initProperties()` **MUST** be called after TPflash before reading transport properties (viscosity, thermal conductivity). `init(3)` alone does NOT initialize transport properties — they return zero. | cng_tank_filling |
| 2026-04-08 | UniSim to NeqSim: C7+ acentric factors are NOT exported by UniSim COM API. Lee-Kesler correlation gives ~3.6% vapour fraction deviation. PR-LK alpha function (UniSim) vs standard PR (NeqSim) causes ~7% flow discrepancy that propagates through the gas train. | r510_unisim_neqsim |
| 2026-03-12 | Turboexpander isentropic efficiency cannot be extracted from UniSim COM — must be assumed (typically 82-85%). Calibration requires TEX outlet temperature tag, which is often missing. | turboexpander_modification |
| 2026-11-29 | A test that only logs a calculated value next to its literature value verifies nothing. `SystemElectrolyteCPAMMTest.testCompareToLiteratureNaCl` logged an osmotic coefficient of -2.0 against 0.936 and passed. Assert every value a test prints for comparison, with a stated tolerance; if the model is known to be off, assert the known deviation so that a change is noticed. | cpa_mm_volume_iteration |
| 2026-11-29 | Partial pivoting is not safe for the CPA association Hessian: row i scales with the moles of the component owning site i, so a trace component (mole fraction 1e-30) gives rows thirty orders of magnitude apart and the trace rows are lost to rounding. The Hessian is negative definite at converged site fractions; factorize it without pivoting (`PhaseSrkCPA.symmetricFactor`), which is scale-invariant and needs half the operations. | cpa_trace_association |

## Mechanical Design

| Date | Lesson | Task Reference |
|------|--------|----------------|
| 2026-04-07 | Dry gas seal condensation: isenthalpic expansion from 421 barg to 1.5 barg through 0.23mm seal clearance produces massive JT cooling and liquid condensation. Accumulated condensate flashes on restart generating 55-275 bar impact pressures. **Model with PH-flash sweep, not simple TP flash.** | bacalhau_dry_gas_seal |

## PVT & Characterization

| Date | Lesson | Task Reference |
|------|--------|----------------|
| 2026-04-10 | Crude oil blending with TBP pseudo-fractions: `addFluid()` handles fraction merging correctly for PR EOS. Viscosity mixing is log-weighted, not linear — pure API gravity interpolation underestimates blend viscosity. Flash at stock-tank conditions (15 C, 1.013 bara) for property reporting. | oseberg_grane_blending |

## Economics & Field Development

| Date | Lesson | Task Reference |
|------|--------|----------------|
| 2026-03-07 | Norwegian NCS tax from income year 2022: 22% corporate tax, and 71.8% petroleum tax on the cash flow **after** calculated corporate tax, without uplift. Before 2022: 56% on an independent base with uplift (corrected 2026-12-26). | npv_field_development |
| 2026-03-23 | FLNG at 3000m water depth: breakeven LNG price $27.1/MMBtu vs market $12/MMBtu — uneconomic. CAPEX $1772/tonne at upper end of FLNG benchmarks. Deepwater + fiscal regime can kill projects even with large reserves (3 Tcf). | flng_tanzania |
| 2026-03-24 | Gas price is the dominant NPV uncertainty (Spearman rho = +0.75), followed by CAPEX factor (rho = -0.50). Gas-in-place only ranks 3rd. **Market risk dominates subsurface risk** for field development economics. | snohvit_npv_monte_carlo |
| 2026-03-26 | H2 in CO2 injection streams: K_H2 reaches 11.9 at 50 bara/4 C. During shutdown when wellhead pressure drops below ~58 bara, two-phase forms and H2 enriches from 0.75% to 5-7% (exceeds 4% LFL). Manageable: re-dissolves when WHP raised above 60 bara on restart. | smeaheia_h2_wells |

---

## How to Add New Lessons

After completing a task, add entries to the relevant category table above:

```markdown
| YYYY-MM-DD | Concise lesson with **key point bolded**. Include the why and the fix. | task_folder_slug |
```

Keep lessons:
- **Actionable**: What should someone do differently?
- **Specific**: Include numbers, thresholds, class names
- **Cross-referenced**: Link to the task folder for full context
