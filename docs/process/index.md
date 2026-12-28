---
title: "Process Simulation Documentation"
description: "Documentation for NeqSim's process simulation capabilities including equipment, pipelines, and system modeling."
---

{% include_relative README.md %}

## Component accounting

- [Component fate across a process boundary](component_fate_report.md): automatic feed/product discovery, independently measured component and phase mass rates, and trace-species closure reporting.

## Onshore pipeline engineering

- [Typed B31.4/B31.8 screening](onshore_pipeline_design.md): explicit factors, signed stress checks, stock walls and referrals.
- [Class-location and development studies](pipeline_class_location_study.md): exact building-count events, explicit boundary rules and segmented wall quantities.
- [Buried-pipe restraint](buried_pipe_restraint_analysis.md): signed anchor force, friction bounds, end movement and independent load cases.
- [Native hydrotest planning](pipeline_hydrotest_planning.md): both-sided transition constraints, minimum section counts and sealed-hold pressure response.
- [Decompression and fracture screening](pipeline_decompression_fracture_screening.md): equilibrium isentropes, sound/wave speeds and bounded arrest applicability.
- [Gas permeation in lined pipe](lined_pipe_annulus_permeation.md): annulus pressure behind thermoplastic liners, depressurisation rate limits and liner collapse screening.
- [Crossing, buoyancy and upheaval checks](mechanical_design/onshore_route_screening.md): sourced project factors and separate route checks.

## Flowline operation models

- [Safety Shutdown acoustic valve travel](../wiki/water_hammer_implementation.md#safety-shutdown-with-prescribed-actual-valve-travel): absolute liquid capacity, prescribed actual travel, conservative cell inventory and analytical evidence limits.

- [Two-fluid pipeline model](TWOFLUIDPIPE_MODEL.md): steady closures, transient qualification and configuration.
- [Compositional line-pack pipe](compositional-linepack-pipe.md): retrograde condensation, depressurisation and dew-point-guarded restart of long gas/condensate lines.
- [Non-equilibrium two-phase pipe flow](non-equilibrium-two-phase-pipe-flow.md): film-model heat and mass transfer rates in the `TwoFluidPipe` transient instead of a relaxation time.
- [Experimental pressure-driven pig mechanics](pig-motion): prescribed-pressure mechanics with explicit coupling limits.

## Sand management

- [Sand management](sand_management.md): DNV-RP-O501 erosion models for pipe, bends, tees, welds, reducers, probes, flexible pipe and chokes, sand transport screening and acoustic sand detector calibration.

## Residual film after pigging

- [Pipeline dewatering with a pig train and drying](pipeline-dewatering-and-drying.md): film left by a MEG pig train, train hydraulics on an elevation profile and time until the gas is dry.
- [Non-equilibrium MEG/water film transfer](TwoFluidPipeFilmDrying.md): experimental isothermal two-fluid component transfer and initial low-point inventories.

## Native aqueous tracers

- [Conservative aqueous tracer transport](aqueous_tracer_transport.md): native mass-flow ownership, actual entrainment, dry residue and rewetting, independent outlet balances, concentration bases and steady recycle residuals.
