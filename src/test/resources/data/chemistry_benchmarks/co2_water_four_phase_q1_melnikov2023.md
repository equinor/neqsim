# CO2-water lower quadruple point: independent supercooled-domain holdout

`co2_water_four_phase_q1_melnikov2023.csv` transcribes the six direct
measurements in Table 1 of Melnikov et al. (2023), *Direct Measurement of the
Four-Phase Equilibrium Coexistence Vapor-Aqueous Solution-Ice-Gas Hydrate in
Water-Carbon Dioxide System*, *International Journal of Molecular Sciences*
**24**, 9321, [doi:10.3390/ijms24119321](https://doi.org/10.3390/ijms24119321).

The article is distributed under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Only the factual
temperature, pressure and within-run standard-deviation columns needed for this
assessment are retained. The article, figures and substantial text are not
redistributed.

## Source values and uncertainty

Six independent runs reached the same non-variant vapor-aqueous-ice-hydrate
state after different starting conditions and crystallization sequences.
Temperatures span 271.59-271.61 K and pressures span 1.040-1.047 MPa. The
source average is 271.60 K and 1.044 MPa. Table 2 reports combined standard
uncertainties of 0.023 K and 0.021 MPa and expanded 95% uncertainties of
0.045 K and 0.042 MPa.

The assessment computes the average from the six retained rows and checks it
against the published average. It does not convert the source uncertainty into
a model tolerance.

## Frozen role and model semantics

The source was selected before evaluating the current model. It is independent
of the Dholabhai KCl series and is a **pure-composition phase-regime holdout**,
not a calibration set for a CO2-ion parameter. The equilibrium contains vapor,
aqueous solution, ice and CO2 hydrate simultaneously. It therefore cannot be
used as if it were an ordinary vapor-liquid-water-hydrate point without ice.

`PitzerPureWaterFourPhaseReferenceAssessmentTest` evaluates the current
Pitzer hydrate operation at each measured pressure and at the source-average
pressure. It records:

- the source temperature, pressure and reported standard deviations;
- explicit IAPWS G7-04 qualification status at the measured temperature;
- the current calculated temperature when available;
- the terminal logarithmic water-fugacity residual; and
- the solver disposition.

The current IAPWS liquid-water equation begins at 273.15 K and its CO2 fitted
range begins at 274.19 K. The measured Q1 state is outside both. A no-bracket
result in the supported 274.19-323.15 K interval is therefore a retained model
boundary, not a failed experimental-accuracy assertion.

## Acceptance and stop boundary

This increment changes no production equation, Henry coefficient, electrolyte
interaction, hydrate parameter, empirical temperature offset, solver tolerance
or validity range. It does not extrapolate IAPWS G7-04.

A defensible implementation below 273.15 K requires, together:

1. an independently validated CO2 standard state in metastable supercooled
   liquid water;
2. an ice chemical-potential model consistent with the aqueous reference;
3. the existing hydrate-lattice chemical potential on the same reference
   basis; and
4. validation against independent supercooled vapor-aqueous-hydrate data,
   retaining this four-phase Q1 point as a holdout.

The Q1 point can reject an inconsistent combined formulation, but a single
non-variant state cannot identify a temperature law or a KCl interaction.
