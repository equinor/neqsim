---
title: "Pipeline decompression and bounded ductile-fracture screening"
description: "Isentropic equilibrium acoustics, actual endpoint candidate states, source-labelled Battelle two-curve inputs, and explicit fracture-model referrals."
---

# Pipeline decompression and bounded ductile-fracture screening

`PipelineDecompressionCurve` calculates a homogeneous equilibrium simple wave from
an initially stationary fluid. `DuctileFractureArrestScreening` compares that curve
with the SI Battelle fracture-velocity correlation over a deliberately bounded
low-strength, low-toughness hydrocarbon-gas scope. Both APIs return immutable
snapshots and run only when requested. They do not alter an existing pipe,
thermodynamic system, flash algorithm or process solver.

These are numerical screening tools. They do not establish a fracture-control
plan, code compliance, fracture-initiation resistance, brittle-fracture resistance,
arrest length or weld/defect acceptability. Model scope and input provenance remain
part of every reported result.

## Native API and a reproducible example

The following synthetic case uses SRK and an explicit classical mixing rule. The
material values are example inputs; they are not a recommendation for an asset.
The API classes and `Parameters`/`Service` are in
`neqsim.process.mechanicaldesign.pipeline`.

```java
SystemInterface fluid = new SystemSrkEos(315.0, 40.0);
fluid.addComponent("methane", 1.0);
fluid.setMixingRule(2);
PipelineDecompressionCurve curve = PipelineDecompressionCurve.calculate(fluid, 500000.0, 64);
Parameters inputs = new Parameters(0.6, 0.01, 359.0e6, 420.0e6, 207.0e9,
    40.0, 8.0e-5, 2.75e-4, 1.0, 101325.0, Service.HYDROCARBON_GAS,
    "Synthetic example; APGA 2021 section 3.4 soil-backfill coefficient", "Explicit uncorrected example");
DuctileFractureArrestScreening assessment = DuctileFractureArrestScreening.assess(curve, inputs);
Map<String, Object> report = assessment.toMap();
```

`PipelineFractureScreeningTest.nativeDocumentationExample` executes this snippet.
Java and JPype callers can supply any `SystemInterface` that satisfies the stated
fluid-model scope. The original system is cloned before initialization or flashing.
The curve supports 8–10,000 logarithmic pressure intervals. An overload accepts
the relative pressure perturbation for acoustic-derivative sensitivity, from
`1e-6` to `0.01`; the default is `1e-4`.

## Isentropic acoustics and wave speed

For the initial composition and specific entropy, the implementation follows
[Andreasen, Sousa and Agustsson (2022), equations 1–4](https://doi.org/10.11128/sne.32.tn.10622):

$$c^2=\left(\frac{\partial P}{\partial\rho}\right)_s,\qquad
u(P)=\int_P^{P_0}\frac{dP'}{\rho(P')c(P')},\qquad W(P)=c(P)-u(P).$$

Every pressure state uses a PS flash at the initial total entropy with unchanged
mass and composition. Independent pressure perturbations determine whole-fluid
equilibrium density, using mass divided by EOS volume. The derivative is central
where both perturbations retain the current phase count, and one-sided on the
matching side of a phase transition. A nonpositive derivative, excluded phase or
failed entropy check aborts the calculation. Transport-property densities and
volume-weighted phase sound speeds are not used.

This gives the equilibrium acoustic speed in both single-phase and multiphase
states under the chosen EOS. It assumes immediate thermal and phase equilibrium,
homogeneous velocity and no phase slip. Delayed nucleation, frozen acoustics,
friction, wall heat transfer, pipe compliance and reflected waves are outside
the model. Reactions, forced phases, solids and hydrates are rejected. A dense-CO2
curve is therefore a fluid-model diagnostic, not a qualified fracture result.

Outflow velocity uses trapezoidal quadrature on the pressure grid. The path stops
at its first nonpositive `W`, or at the requested pressure floor if reached first.
The final sample may have negative `W`; the fracture comparison interpolates the
zero crossing and excludes the negative branch. Refine both the pressure grid and
the derivative step to assess numerical sensitivity. The report includes the
PS-flash count, largest entropy deviation, EOS/mixing-rule names and the initial
composition. Each point contains pressure in Pa absolute, temperature in K,
density in kg/m³, equilibrium sound/outflow/wave speeds in m/s, active phase names
and their mole fractions.

The first appearance of two phases is returned as a sampled pressure **bracket**.
It is not declared to be a universal flat plateau pressure: mixtures can have a
changing two-phase acoustic curve, and the bracket depends on the pressure grid.

The existing `RealGasPipeDecompression` remains the gas-only finite-volume
mass/momentum/energy model for a finite pipe, optional upstream vessel and wall
heat exchange. Its UV-flash and gas-only contract differs from this PS simple
wave. It is not silently reused for equilibrium two-phase fracture calculations.

## Which initial state was screened

`calculate(fluid, ...)` reports `SUPPLIED_INITIAL_STATE`. It evaluates exactly one
supplied composition, pressure and temperature; the user must select and document
the candidate operating/design states.

`forPipeEndpoints(pipe, ...)` returns two candidates in inlet/outlet order. Each
uses that endpoint's own coexisting composition, pressure and temperature, and
records `ACTUAL_PIPE_INLET_STATE` or `ACTUAL_PIPE_OUTLET_STATE`. Assess both with
the same material basis and compare the supported minimum toughness requirements.
Pressure alone cannot establish the governing case. Internal profile extrema and
other operating cases must be supplied separately. A referred candidate prevents
a complete governing-state claim.

`forPipeEnvelope(pipe, ...)` is an **explicit request** for a synthetic design
case: maximum endpoint pressure, minimum endpoint temperature and inlet
composition. It records that combination in its provenance. The helper does not
claim that these extrema coexist physically or that the combined state necessarily
governs fracture. The normal endpoint helper never constructs this combination.

## Battelle equations and dimensional inputs

The fully SI form is taken from
[Aursand et al., TCCS-7 (2013), equations 1–2 and table 1](https://www.pvv.ntnu.no/~stm/research/TCCS-7_aursand-pipeline-integrity-coupled.pdf).
For $R=D_o/2$, fracture-area resistance $R_f=CV/A$, and differential arrest
pressure $p_a$,

$$p_a=\frac{2t\bar\sigma}{3.33\pi R}
\arccos\left[\exp\left(-\frac{\pi R_f E}{24\bar\sigma^2\sqrt{Rt}}\right)\right],$$

$$v_f(p)=\frac{C\bar\sigma}{\sqrt{R_f}}
\left(\frac{p}{p_a}-1\right)^{1/6}\quad(p>p_a),\qquad v_f=0\quad(p\le p_a).$$

Here $p=P_{absolute}-P_{external}$. All geometry is in metres, stresses and
pressures in Pa, energy in joules, specimen fracture area in m², and
$C$ in m²/kg$^{1/2}$. `outsideDiameterM` is the outside diameter, not the bore.
The effective structural wall must already reflect the applicable allowance and
thickness basis. Full-size Charpy ligament area must be supplied explicitly;
10 mm by 8 mm corresponds to `0.00008 m2`. Supply upper-shelf Charpy energy at
the assessment temperature and record its material/test basis.

The [APGA Fracture Control Code of Practice, second edition (December 2021),
section 3.4](https://apga.org.au/hubfs/fracture_control_code_of_practice_-_edition_2.pdf?hsLang=en)
gives $C=2.75\times10^{-4}$ for soil backfill and $3.79\times10^{-4}$ for no
backfill in these SI units. The no-backfill calibration concerns a pipe in a
trench; it is not automatically applicable to exposed pipe on flat ground.
The API requires a source-labelled coefficient and flow stress instead of
inferring either from a grade label or installing an unreviewed default.

The requested correction factor multiplies the calculated raw minimum energy.
The supplied energy is divided by the same factor when evaluating its fracture
curve, so demand and resistance use consistent bases. Factor `1.0` must also have
an explicit source/justification. No automatic Leis, Eiber or Wilkowski correction
is claimed. A project factor does not extend the empirical model's range.

The minimum is found by a bounded bisection in raw energy. Decompression speed is
piecewise linear between pressure samples. Within each interval the algorithm
evaluates both endpoints and the analytic stationary point of `W - v_f`, rather
than testing only the sampled pressures. That prevents a missed between-sample
intersection under this interpolation; it does not remove EOS, quadrature or
model uncertainty. The result retains the supplied-energy minimum velocity
margin and its absolute pressure, plus the corrected-energy demand/resistance
check.

## Referral rules and remaining engineering work

The result status is `NUMERICAL_SCREENING_ONLY` within the implemented scope.
A check's passing boolean is solely its numerical demand/resistance comparison.
The following trigger `REFERRAL_REQUIRED` with null minimum-toughness outputs and
an empty check list:

- Any service declared `CO2_RICH`, `HYDROGEN_SERVICE` or `OTHER`.
- Any positive hydrogen fraction, even if labelled hydrocarbon service.
- CO₂ at or above 0.5 mole fraction. This is a screening-policy guard; it is not
  evidence of a safe qualification limit for mixtures below that fraction.
- An initially liquid, dense or multiphase state rather than a single gas phase.
- Yield strength at or above X65's 65,000 psi equivalent. APGA section 3.4
  identifies difficulties in applying the basic model to high-strength materials.
- Supplied raw energy above 95 J, or no arrest solution within that raw-energy
  bracket. The cited APGA guidance identifies loss of accuracy at high toughness.
- A decompression path that stops at its pressure floor before reaching zero
  wave speed, or no positive initial differential driving pressure.

These guards do not certify every case that avoids them. A specialist must still
review material transition behaviour, manufacturing and test representativeness,
gas composition, dimensions, backfill, applicable standards and full-scale
validation. Unsupported cases require a separately qualified empirical or coupled
fluid/structure approach. No equivalent high-strength/CO₂/hydrogen toughness is
invented to fill a missing model.

## Bounded static JSON route

`PipelineFractureScreening.calculateDecompression(String json)` and
`calculateFractureArrest(String json)` delegate to the same native classes. The
generic MCP capability runner uses the String-returning wrappers
`calculateDecompressionJson(String json)` and `calculateFractureArrestJson(String json)`;
parse the returned string as JSON. These preserve explicit nulls and use the same
validation, computation budget and result status. The
complete executable small fixtures are
[`decompression-static.json`](https://github.com/equinor/neqsim/blob/master/neqsim-process/src/test/resources/pipeline/decompression-static.json)
and [`fracture-arrest-static.json`](https://github.com/equinor/neqsim/blob/master/neqsim-process/src/test/resources/pipeline/fracture-arrest-static.json).

The common input contains `fluid`, `minimumPressurePa`, `intervals`, and optional
`derivativeRelativeStep`. The fluid requires `eos`, `temperatureK`, `pressurePa`,
exactly one of `mixingRuleName`/`mixingRuleNumber`, and a `components` object whose
named mole fractions sum to one. `eos` is a `FluidBuilder.EOSType` name. The fracture
route additionally requires every `Parameters` field used in the native example,
including `service`, `parameterSource`, and `correctionSource`.

The adapter permits at most 16,384 characters, 32 named components and 8–96
pressure intervals. It rejects unknown fields, numeric strings, absent mixing
rules and malformed fractions. It does not parse process files, deserialize
arbitrary models, or characterize TBP/plus fractions. Its model scope is therefore
narrower than the native `SystemInterface` API. Every result records
`SUPPLIED_SINGLE_STATE_ONLY`; evaluate separately named physical candidates to
establish a governing case.

The generic MCP route has a five-second outer timeout. A four-second cooperative
budget is checked between flashes; an individual flash cannot be forcibly stopped
by that inner check. `COMPUTATION_BUDGET_EXCEEDED` returns a diagnostic without a
partial accepted curve. A phase/acoustic solver failure returns
`INVALID_MODEL_OR_STATE`, also without a partial numerical qualification. Larger
grids or complex fluids should be run through the native API with an explicit
convergence and elapsed-time budget.

## Verification and limits of the evidence

The regression suite includes the independent constant-gamma helium ideal-gas
limit, grid refinement, a two-phase CO₂ isentrope with independently reflashed
density derivatives, source ownership/serialization, actual endpoint composition
preservation, direct SI fracture-equation arithmetic, a separate dense-pressure
crossing check, consistent correction factors, external-pressure basis, all scope
referrals, strict JSON fixtures and the documentation example.

Those tests verify equations, numerical implementation, contracts and bounded
behaviour. They are not full-scale rupture-test validation, EOS qualification for
a particular composition, or a standard-table verification receipt.
