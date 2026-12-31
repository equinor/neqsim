---
title: "Gypsum precipitation from two synthetic brines"
description: "Compare Pitzer and electrolyte CPA predictions with measured dissolved calcium and the gypsum phase observed after mixing calcium chloride and sodium sulfate solutions."
---

# Gypsum precipitation from two synthetic brines

Ziegenheim et al. mixed equal volumes of calcium chloride solution and sodium sulfate solution and observed gypsum precipitation at 25.0 °C. Their Figure 2 supplies an independent check of how much calcium remains dissolved, and Figure 3 identifies the recovered solid by X-ray diffraction. [Primary paper, DOI 10.1007/s11144-020-01838-0](https://doi.org/10.1007/s11144-020-01838-0) · [Author repository PDF, Figures 2 and 3 on pages 80–81](https://publicatio.bibl.u-szeged.hu/19631/1/rkmc131202075.pdf)

## Experimental conditions

The authors combined 50 mL of each stock solution in a thermostated PTFE vessel with 300 rpm stirring. For Figure 2a the two stocks contain 0.120 mol/L CaCl₂ and 0.120 mol/L Na₂SO₄, respectively. Panel b uses 0.200 mol/L stocks. The mixed concentrations of each salt are thus 60 or 100 mmol/L. At selected times the authors filtered samples through a 0.45 μm syringe filter in approximately 5–10 s and diluted them 100-fold with an yttrium internal standard for ICP-OES. Conductivity and a calcium ion-selective electrode (ISE) provided continuous estimates. The authors describe a lag in the ISE response in the faster experiment.

The calculations use the reported 25.0 °C, atmospheric pressure (1.01325 bara), an assumed 1.000 kg solvent per litre of mixed feed, and zero added inorganic carbon and magnesium. The experiment does not report pH, solvent mass per litre, or an imposed proton buffer. The calculations fix proton activity at pH 7.0.

The comparison uses the closest reported observations to the end of each trace. Values are rounded from the plotted marker centres. The vertical half-heights of the open ICP-OES triangles correspond to about 0.7 mmol/L in panel a and 1.4 mmol/L in panel b. These are graphical reading bounds. The paper gives no instrument detection limits or analytical error bars for those points.

| Mixed Ca and SO₄ (mmol/L each) | Last filtered ICP-OES total Ca | Late-time in-situ total Ca estimates | Observation used for comparison |
|---:|---:|---|---|
| 60 | 24.0 mmol/L at 90 min | Conductivity and ISE both give approximately 23.8 mmol/L at 90 min | 24.0 mmol/L (ICP-OES) |
| 100 | 32.4 mmol/L at 10 min | Conductivity gives 29.9 and ISE gives 29.3 mmol/L at 14 min | 29.6 mmol/L (midpoint of final readings) |

## Coupled equilibrium calculations

The synthetic feeds contain calcium, sulfate, sodium and chloride in their analytical proportions. The calculation assumes 1.000 kg solvent per litre of mixed solution, additive stock volumes, 1.01325 bara, fixed pH 7, zero inorganic carbon, and initially dissolved salts. The paper supplies neither density nor pH. Net calcium removed from a litre of feed equals the moles of gypsum precipitated because gypsum was the sole solid observed by XRD. Dissolved calcium is compared on this original-volume basis, as in the sampled batch.

| Mixed Ca (mmol/L) | Backend | Equilibrium dissolved Ca (mmol/L) | Predicted gypsum (mmol/L) | Calculated Ca minus last ICP-OES (mmol/L) | Calculated Ca minus late-time observation (mmol/L) |
|---:|---|---:|---:|---:|---:|
| 60 | Pitzer | 23.75 | 36.25 | −0.25 | −0.25 |
| 60 | Electrolyte CPA | 21.44 | 38.56 | −2.56 | −2.56 |
| 100 | Pitzer | 27.28 | 72.72 | −5.12 | −2.32 |
| 100 | Electrolyte CPA | 25.57 | 74.43 | −6.83 | −4.03 |

Both backends predict gypsum as the only precipitate. In the 60 mmol/L mixture the Pitzer equilibrium calcium falls within the final ICP-OES marker's graphical reading interval. Electrolyte CPA predicts more calcium removal than the data indicate. In the 100 mmol/L mixture both backends predict lower concentrations than the final in-situ readings. Precipitation continued after the last ICP-OES measurement in that mixture. The authors used conductivity and ISE conversions to estimate total Ca. Neither trace directly verifies attainment of thermodynamic equilibrium or a measured free-ion activity.

The regression checks the XRD phase, element balance and complementarity. It also checks that the calculated equilibrium calcium stays below the last ICP-OES reading plus its graphical bound, consistent with the measured descending curve. The allowable differences from the late-time observations are 3 mmol/L for Pitzer and 5 mmol/L for electrolyte CPA, rounded up from the largest observed discrepancy for each backend. These bounds detect deterioration on these two cases. No interaction parameter, mineral constant, or kinetic law was fitted to the curves. [Executable experiment](../../neqsim-process/src/test/java/neqsim/pvtsimulation/flowassurance/GypsumBrineMixingExperimentTest.java)
