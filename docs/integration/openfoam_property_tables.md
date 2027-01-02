---
title: OpenFOAM fluid property tables
description: Export fluid tables to OpenFOAM Foundation 13, and constant two-phase VOF properties to the OpenCFD and Foundation releases.
---

# OpenFOAM fluid property tables

Use `OpenFoamPropertyTable` for non-reacting, fixed-composition fluids in
**OpenFOAM Foundation 13**. NeqSim computes the properties offline. OpenFOAM
reads six pressure-temperature matrices per phase and uses native bilinear
interpolation in each cell. The CFD run needs no JVM or network connection.
The tables are qualified for no other OpenFOAM distribution. For
incompressible volume-of-fluid (VOF) cases with constant properties, in the
OpenCFD (v2xxx) or Foundation releases, see
[Constant properties for VOF cases](#constant-properties-for-vof-cases).

## Select a phase model

| Input | Java method | Files in the case constant directory |
| --- | --- | --- |
| One homogeneous fluid | `writeSingle(fluid, directory)` | `physicalProperties` |
| Independent phase fluids, e.g. separate feeds | `writePhase(fluid, directory, "vapour")` for each named phase | `physicalProperties.vapour`, etc. |
| One feed split at a reference state | `writeFrozenPhases(feed, directory)` | One file per reference phase, e.g. `physicalProperties.gas`, `physicalProperties.oil`, `physicalProperties.aqueous` |

The first two methods run a TP flash at each sampled state and reject detected
phase changes. The last method flashes once at the supplied feed pressure and
temperature, obtains each phase with `phaseToSystem` and holds its composition
and root type fixed. Enable multiphase checking on the feed for a three-phase
split. The exporter checks that each root reproduces its reference density to
one part per million. This catches a change of root during extraction.

The frozen model represents separately transported fluids over a local
operating window. It can follow metastable states. Verify phase continuity
and the phase envelope separately, especially near saturation or a critical
point. OpenFOAM takes a single molecular weight per pseudo-species. Flashing
the whole feed at every node would change the phase compositions and make
the enthalpy derivative inconsistent with fixed-composition heat capacity.
Use a separate transfer model for evaporation, dissolution or condensation.
Phase fractions, interfacial tension, drag, species transport, reaction and
phase-change closures remain case inputs.

## Generate the dictionaries

This example uses mole amounts, SRK with classical mixing, a 30 bara and
310 K reference state, and a uniform grid of 17 pressures by 33 temperatures.
Run in an empty output directory. Existing dictionaries are protected.

```java
import java.nio.file.Path;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.propertygenerator.OpenFoamPropertyTable;

class Example {
  public static void main(String[] args) throws Exception {
    var grid = new OpenFoamPropertyTable(2.8e6, 3.2e6, 17, 300, 320, 33);
    var gas = new SystemSrkEos(310, 30);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    var gasErrors = grid.writeSingle(gas, Path.of("single/constant"));

    var feed = new SystemSrkEos(310, 30);
    feed.addComponent("methane", 0.65);
    feed.addComponent("n-decane", 0.25);
    feed.addComponent("water", 0.10);
    feed.setMixingRule("classic");
    feed.setMultiPhaseCheck(true);
    var errors = grid.writeFrozenPhases(feed, Path.of("three/constant"));
    if (gasErrors.get("rho") > 0.001 || errors.get("oil").get("mu") > 0.001) {
      throw new IllegalStateException("Review table resolution for this example");
    }
  }
}
```

The 0.1% limits illustrate a user-selected check on two properties. Review
every property against case-specific tolerances before using the files.
To use an existing process stream, pass its fluid system to the method.
The calculation works on a clone. Check that the inlet composition and
reference state represent the CFD case.

## Connect to OpenFOAM

Use a case supporting `heRhoThermo`, `pureMixture`, `rhoTabulated`,
`hTabulated`, `tabulated` transport and `sensibleEnthalpy`.
The files include the complete thermoType and mixture dictionaries. Match
the suffix and FoamFile object to the phase identifiers in the case.
For the three-phase example use `gas`, `oil` and `aqueous`. Keep the
solver's phase model, initial fields, mesh and boundary conditions in place.

Rows increase in **absolute pressure (Pa)** and columns increase in
**temperature (K)**. Use thermodynamic pressure, including the hydrostatic
contribution where the solver advances p_rgh. Keep all states including
initialization, boundaries and temperature inversion iterates inside the
grid. Leave margin on both sides. The Foundation 13 reader can reject the
upper endpoint because interpolation requires the next row and column.

| Section | Quantity | Units |
| --- | --- | --- |
| specie | molWeight | kg/kmol |
| equationOfState | rho | kg/m³ |
| thermodynamics | hs | J/kg on the NeqSim enthalpy datum |
| thermodynamics | Cp, Cv | J/(kg K) |
| transport | mu | Pa s, dynamic viscosity |
| transport | kappa | W/(m K) |

The exporter sets hf and sf to zero. Do not mix incompatible enthalpy
references or infer heats of reaction. Consistency of the supplied EOS and
transport models with experiments must be assessed separately.

## Constant properties for VOF cases

`interFoam` and `incompressibleVoF` take one density, one viscosity and one
interfacial tension for the whole case. `OpenFoamConstantProperties` flashes
the feed once at its own pressure and temperature, as `writeFrozenPhases`
does, and writes two of the phases in one of these forms.

| Java method | OpenFOAM line and solver | Files in the case constant directory |
| --- | --- | --- |
| `writeOpenCfd(directory, first, second)` | OpenCFD (v2xxx), `interFoam` | `transportProperties` |
| `writeFoundation(directory, first, second)` | Foundation 13, `incompressibleVoF` | `phaseProperties`, `physicalProperties.<first>`, `physicalProperties.<second>` |

The solver transports the first phase, so its field is `alpha.<first>`.
Existing files are never overwritten.

```java
import java.nio.file.Path;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.propertygenerator.OpenFoamConstantProperties;

class VofExample {
  public static void main(String[] args) throws Exception {
    var feed = new SystemSrkEos(313.15, 45.0);
    feed.addComponent("methane", 0.70);
    feed.addComponent("ethane", 0.08);
    feed.addComponent("propane", 0.05);
    feed.addComponent("n-heptane", 0.10);
    feed.addComponent("nC10", 0.07);
    feed.setMixingRule("classic");

    var properties = OpenFoamConstantProperties.fromFeed(feed);
    // 44 to 46 bara and 35 to 45 C. Stop if a constant density is too coarse.
    var change = properties.largestChangeWithin(44e5, 46e5, 308.15, 318.15);
    if (change.get("gas").get("rho") > 0.06 || change.get("oil").get("rho") > 0.06) {
      throw new IllegalStateException("Density changes too much: " + change);
    }
    properties.writeOpenCfd(Path.of("vof/constant"), "oil", "gas");
  }
}
```

This synthetic gas condensate gives:

| Quantity | Gas | Oil |
| --- | ---: | ---: |
| Density `rho` (kg/m³) | 35.27 | 650.6 |
| Kinematic viscosity `nu` (m²/s) | 3.534e-7 | 4.894e-7 |
| Largest density change in the window | 4.8 % | 0.8 % |
| Largest viscosity change in the window | 1.3 % | 5.3 % |

The interfacial tension `sigma` is 0.01278 N/m.

- **Check the window.** Constants hold only when the change is small for your
  purpose. `largestChangeWithin` samples nine states with fixed phase
  compositions. It does not include the change in interfacial tension or any
  mass transfer.
- **Interfacial tension** comes from the model for the phase pair in NeqSim.
  Use `setInterfacialTension` for a measured value in N/m. When the model has
  no value, the export stops, since a zero would remove the capillary force.
  A warning in the log about a missing parachor means that the value is
  incomplete.
- **`volumeFraction()` is the no-slip fraction** of the flash. It is not the
  liquid holdup of a pipe where the gas moves faster than the liquid.
- **Three phases:** enable multiphase checking on the feed and name the two
  phases of the case. The third phase is left out.

The OpenCFD file was read by `interFoam` v2412 in the damBreak tutorial, and
the solver wrote the two densities above. The Foundation files have not been
run in a Foundation solver.

## Check interpolation and cost

Each table costs `Np * NT` node evaluations plus `(Np - 1) * (NT - 1)`
independent cell-centre evaluations. All six properties share one state
calculation. The returned maps give maximum absolute errors in J/kg for hs
and maximum relative errors as fractions for the other five properties.
Cell centres sample interpolation quality without proving worst-case bounds.
Double the interval count on one or both axes and compare errors. Focus on
the affected property and operating region if errors stop falling. Check
pressure derivatives and energy inversion in the target solver too.

For an initial read check run `foamDictionary constant/physicalProperties -entry thermoType`
or use the corresponding phase file. Then test the solver at a known
interior state, compare its density and energy against NeqSim, and verify
that all pressure and temperature excursions stay in bounds.

### OpenFOAM source references

- [Foundation 13 multiphase tutorial dictionary](https://github.com/OpenFOAM/OpenFOAM-13/blob/master/tutorials/multiphaseEuler/wallBoilingIATE/constant/physicalProperties.gas)
- [UniformTable2 constructor, bounds and interpolation](https://cpp.openfoam.org/v13/UniformTable2_8C_source.html)
- [hTabulatedThermo constructor](https://cpp.openfoam.org/v13/hTabulatedThermo_8C_source.html)

## Run the solver regression

With Foundation 13 sourced, JDK 21 or newer and a clean target directory,
run `bash examples/openfoam/run.sh` at the repository root on Linux.
The script copies the Foundation 13 fluid/cavity and
multiphaseEuler/bubbleColumnLaminar tutorials, generates dry air and water
tables with the current core, and runs blockMesh, checkMesh, setFields
for the column and foamRun. The air has 79 mol% nitrogen and 21 mol%
oxygen. The moving lid is held at 305 K to exercise heat transport from
the first step. Water starts at 310 K and air at 300 K. Both use SRK for an
interface test. The 50–500 kPa absolute and 280–325 K grid includes
hydrostatic and transient pressure changes. The initial gas fraction is
0.05 below the 0.701 m interface and 0.95 above it, so both phase
energies are defined throughout the starting mesh. The column uses sensible enthalpy for both phases.

Each baseline runs ten 0.1 ms steps. Inspect `target/openfoam13` for solver
logs, tables and fields. The check rejects linear solves hitting 1,000
iterations and requires finite internal fields, cavity heating, motion,
in-range pressure and temperature, and bounded phase fractions summing to
one within 1e-6. This short test covers solver integration. It cannot
establish flow convergence, model accuracy or steady holdup.

### Downloading solver evidence

In the OpenFOAM Actions run, start with `openfoam13-diagnostics`.
Each completed case has the full `log.foamRun`, mesh logs, `resources.txt`
and `log.balance`. Only the final 20 solver lines stream to the job log.
A failed case can have a partial set of files. Check the job result and
the solver's final `End` line before interpreting the balance.

For replay, extract `openfoam13-cavities`, `openfoam13-two-fluid` or
`openfoam13-three-fluid` into `target/openfoam13`. Each includes the
complete baseline and refinement cases for its family. Extract
`openfoam13-two-fluid-precision` and `openfoam13-three-fluid-precision`
alongside them for the pressure study. Older runs bundled all three
in `openfoam13-cases` and may require regenerating the balance output.

### Inventory, resolution and three-fluid checks

The same command runs two single-variable cavity comparisons at 1 ms.
Compare the baseline 20 by 20 mesh with `fine` (40 by 40) and compare
the baseline 0.1 ms step with `half` (0.05 ms on the original mesh).
Compare integrated energy gain and temperature extrema at the same time.
These pairs measure sensitivity only. The thermal boundary layer may
remain unresolved. Each `resources.txt` reports one Linux foamRun wall
time and peak RSS in KiB including field writes. Do not infer speedup
without repeated matched controls.

The `three` case adds independently tabulated SRK n-decane at 305 K.
Its volume fraction starts at 0.02 everywhere. Air and water start at
0.04 and 0.94 below the interface and 0.94 and 0.04 above. The inlet
fractions are 0.50 air, 0.48 water and 0.02 oil. The oil inherits the
stationary water inlet velocity. Diameter, surface tension, drag,
virtual mass and heat transfer settings are copied from the tutorial
to exercise the three pairings. They are synthetic numerical inputs
and have no experimental calibration for this mixture. All three
materials remain separate, with no equilibrium or mass transfer.

Run `python3 examples/openfoam/balances.py target/openfoam13/column`
to repeat the diagnostics. The script interpolates the exported density
and enthalpy matrices independently. On these uniform meshes each cell
contributes mass alpha times density times cell volume. Stored energy
uses sensible enthalpy minus pressure divided by density plus kinetic
energy per kg. The closed cavity checks density against the solver
within 10 ppm and mass drift within 1 ppm, loose numerical consistency
limits compared with the original 12-digit output. It gains energy
from the lid. Only the separate laminar cases reconstruct wall fluxes.

For the columns, keep every step. The mass residual is the inventory
change plus the time integral of signed outward alphaRhoPhi, normalized
by initial phase mass. The energy diagnostic adds the corresponding
advected sensible enthalpy and kinetic energy using patch values.
End-step samples approximate the flux history. They can differ from
the fluxes within phase subcycles and correctors. Compare the first step with
the full 1 ms interval to identify startup effects.

### Column refinement and energy reference

For both `column` and `three`, the script runs four variants independently.

| Suffix | Change from baseline | Held fixed |
| --- | --- | --- |
| `-fine` | 25 × 75 to 50 × 150 cells | Filled volume, timestep |
| `-half` | 100 to 50 microseconds | Mesh, duration |
| `-outer` | Three to six PIMPLE outer corrections | Mesh, timestep |
| `-single` | Two to one phase fraction subcycle | Mesh, timestep |

The original 0.701 m selection includes 53 of 75 cell rows. On the
fine mesh set the box edge at 53/75 m to include 106 of 150 rows.
The checker verifies the initial phase distribution, then checks
internal pressure, temperatures and phase closure at every saved time.

Keep both energy diagnostics. The second adds gravitational potential
energy (9.81 m/s² times height above the inlet, including outlet flux)
and subtracts each phase's initial specific enthalpy at 100 kPa times
its signed mass residual. This follows by shifting the enthalpy zero
in both the inventory and the transported energy by the same constant.
A conservative phase balance would make this shift immaterial. A smaller
shifted residual alone cannot demonstrate conservation. Viscous work,
native conductive fluxes and internal corrector histories remain
unverified. These comparisons are specific to the uniform, single-block
tutorial mesh and the original gravity direction.

### Separating coupling error from mesh and timestep sensitivity

Compare `-outer`, `-outer-fine`, `-outer-half` and `-outer-fine-half` as a
two-by-two study at six outer corrections. Repeat the 50 × 150 mesh and
50 µs step with nine corrections (`-tight-fine-half`). The checker
requires the complete iteration sequence at every step. Compare signed
mass residuals, both energy diagnostics and the peak air temperature
before interpreting a small pressure residual as evidence of convergence.

At every inlet face and saved step the script checks the outward mass
rate against −0.5 × 0.1 m/s × face area × density. The inlet area is
0.015 m² and both liquids are stationary there. It uses local absolute
pressure and 300 K for two predictions, the SRK table and an independent
ideal gas estimate for the dry mixture. The peak relative discrepancies
must stay below 0.1% and 0.5% respectively. These regression limits allow
for pressure correction lag (below 0.03% in the original ten column
runs) and dilute gas nonideality. The ideal check uses the same boundary
pressure and cannot validate the pressure solution or interphase models.

### Does the column imbalance originate at startup?

Run `bash examples/openfoam/run.sh` with Foundation 13 sourced. Compare
both column configurations at fixed 50 × 150 resolution and 1 ms duration.
At 50 µs use six, nine, twelve and fifteen passes (the last two suffixes
are `-tight-12-fine-half` and `-tight-15-fine-half`). Then change only
the step to 25 µs and 12.5 µs at fifteen passes (`-tight-15-fine-quarter`
and `-tight-15-fine-eighth`).
Replay an extracted case with
`python3 examples/openfoam/balances.py <case-directory>`.

The first step starts from uniform absolute pressure in gravity. For
each phase the first-step diagnostic adds changes in internal, kinetic
and gravitational energy to the outward energy transported during that
step, then subtracts the reference enthalpy times the signed mass
residual as above. Sum phases before interpreting the result. Subtract
this first step from the full shifted balance to expose cancellation.
Compare first steps only at equal duration. Use the full 1 ms balance
for timestep sensitivity.

In the [nine-pass archive](https://github.com/equinor/neqsim/actions/runs/53266285284)
the two-fluid first step contributed −0.079 mJ and the remaining 19
steps +1.673 mJ. For three fluids these values were −0.059 and +1.976 mJ.
Compare the incoming residual on the final outer pass of the first step
with its peak over subsequent steps for each enthalpy and for `p_rgh`.
The outgoing residual measures each linear solve. Neither residual
measures integrated conservation. Inspect raw energy and signed phase
mass errors alongside these diagnostics before interpreting a trend.

### Does saved precision or pressure tolerance affect the balance?

Use the following suffixes with both `column` and `three`. Each case
runs 80 steps of 12.5 µs on 50 × 150 cells with 15 PIMPLE passes per
step. The driver sets write precision after mesh generation and setFields
so the same rounded initial data enter foamRun.

| Suffix | ASCII significant digits | Absolute p_rgh tolerance |
| --- | ---: | ---: |
| `-tight-15-fine-eighth` | 12 | 1e-8 |
| `-tight-15-digits-fine-eighth` | 17 | 1e-8 |
| `-tight-15-digits-pressure-fine-eighth` | 17 | 1e-11 |

The first pair isolates rounding of recorded fields. Seventeen significant
digits allow binary64 round trips. In the second pair only the normalized
GAMG pressure tolerance changes by three orders of magnitude. The final
solver inherits that setting and both relative tolerances are zero.
The audit checks every pressure exit against the specified tolerance.
It counts total linear iterations and reports how many solves were already
within tolerance on entry, both overall and on the last pass of each step.

In the [12-digit baseline](https://github.com/equinor/neqsim/actions/runs/53291234286),
554 of 1,200 pressure solves in the two-fluid case and 560 in the
three-fluid case took zero iterations, including all 80 final passes
in each. Compare signed and absolute step errors after the Fourier
correction below, phase mass residuals and pressure iteration counts.
A zero-iteration exit alone does not establish energy convergence.
Output precision affects file size and wall time, so compare costs at
the same precision.

### Compare gravity terms at fixed output precision

For both `column` and `three`, compare `-tight-15-digits-fine-half`,
`-tight-15-digits-fine-quarter` and `-tight-15-digits-fine-eighth`.
These use 50, 25 and 12.5 µs respectively at 17 digits, 15 outer passes
and a pressure tolerance of 1e-8. Replay each with `balances.py`.
In the [12.5 µs comparison](https://github.com/equinor/neqsim/actions/runs/53293185262)
changing output from 12 to 17 digits reduced the absolute sum of the
two-fluid step errors from 401 to 17 µJ at the same pressure iteration
count. Rounding water temperature matters because of its large heat capacity.

The following local control-volume identity gives an independent estimate
of the gravity contribution. Multiply mass continuity by height times
9.81 m/s² and integrate over the fixed column. For conserved mass, the
rate of change of potential energy plus outward potential flux equals
the integral of density times 9.81 times upward velocity over phase volume.
Thus one can replace potential storage and export by **subtracting** the
work done by gravity, `dt * sum(-9.81 * m * Uy)`, from the internal plus
kinetic balance. Here `m = alpha * rho * V` in kg and `Uy` in m/s are
evaluated at the saved end of each step. Do not include both terms.

The audit retains both balances and reports the signed and absolute
sums of their stepwise differences. It uses identical datum shifts and
end heat estimates in both. A difference can reflect mass residuals,
face versus cell velocities or the timing of corrections. Saved states
cannot reproduce the exact source used during a linear solve. A smaller
residual in one form does not establish physical accuracy.

To separate continuity from the velocity reconstruction, multiply each
cell mass residual by 9.81 times its centre height and sum. For an
internal mass rate F (kg/s) from owner to neighbour the two outward
terms combine to `9.81 * F * (y_owner - y_neighbour)`. Equivalently,
subtract the potential gain along each face from storage plus export.
Use the saved `alphaRhoPhi` and mesh connectivity. The signed rise is
zero across horizontal motion and ±one row height across vertical motion.
Outward flow travels −half a row at the inlet and +half at the outlet.
The remaining difference is face transport minus the cell estimate.
Add signed contributions step by step before taking absolute values.

### Heat through the column ends

The fixed inlet temperature can remove heat even when advection carries
mass into the column. At each saved Euler step, estimate the inward
Fourier power per phase in W by summing
`alpha_face * kappa_face * A_face * (T_face - T_owner) / (dy/2)`.
This is a one-sided normal derivative on the uniform mesh. Use face
pressure and temperature for conductivity in W/(m K), end area 0.015 m²
divided by the face count and row height 1 m divided by the row count.
Check the face owners before pairing temperatures. Use the saved outlet
temperature so backflow can contribute. Side walls have zero gradient.
Multiply by the timestep in seconds and subtract this heat input from
the shifted balance. Retain the original diagnostics.

Replay the [Foundation 13 archive](https://github.com/equinor/neqsim/actions/runs/53277706817)
at 50 × 150 cells and 15 passes. All entries below are mJ over 1 ms.

| Phases | Step (µs) | Shifted | Heat input | Shifted minus heat | Sum of absolute corrected step errors |
| --- | ---: | ---: | ---: | ---: | ---: |
| Air/water | 50 | −2.615 | −0.596 | −2.019 | 2.184 |
| Air/water | 25 | −0.565 | −0.596 | +0.031 | 0.219 |
| Air/water/oil | 50 | −1.682 | −0.556 | −1.125 | 2.958 |
| Air/water/oil | 25 | −0.533 | −0.556 | +0.023 | 0.121 |

For `tight` column runs, sum phase contributions before taking the
absolute value at each step. Inspect the peak and its time alongside
the signed total to detect cancellation. Compare with 12.5 µs at fixed
mesh and pass count. The reconstructed heat uses final saved states.
It cannot verify the native diffusion operator at intermediate iterations
or resolve the thermal layer. The small signed totals alone do not
establish physical closure.

### Heat and work at the moving lid

The original turbulent cavity has 5 or 2.5 mm cells. At 1 ms, the
thermal penetration scale sqrt(k t / (rho Cp)) in the initial air
is only about 0.15 mm. Use the separate laminar cases to examine
startup. Compare each row at both timesteps, with three outer corrections
and a 1 m/s lid at 305 K above air initially at 300 K and 100 kPa.

| Wall-normal rows | 100 µs | 50 µs |
| --- | --- | --- |
| 80 | `lid` | `lid-half` |
| 160 | `lid-fine` | `lid-fine-half` |

The last row is 1% as thick as the first. The checker reads the mesh
points, verifies the single block and weights inventory by cell volume.
Repeat with `python3 examples/openfoam/balances.py target/openfoam13/lid-fine-half`.
For each lid face and Euler step, multiply the area and timestep by
the following inward fluxes, using wall properties and the distance
d from the cell centre to the wall.

- Heat flux in W/m² is k at the wall times (305 K − cell temperature) / d.
- Mechanical power per area is wall viscosity times lid speed times
  (lid speed − tangential cell speed) / d. The lid has no normal motion.

For a constant-property half-space, the diffusion equation with a step
B at the wall and zero initial disturbance has solution
B erfc(y / (2 sqrt(D t))) at depth y. Differentiating at zero and
integrating the resulting flux from zero to time t gives
2 A C B sqrt(t / (π D)). For heat use conductivity C = k,
B = 5 K and D = k / (rho Cp). For shear use dynamic viscosity C = mu,
B = 1 m/s and D = mu / rho, then multiply the impulse by lid speed.
Both use area A = 0.001 m² and properties at the initial state.

Compare the reported ratios and both storage residuals in joules.
The reference neglects compressibility, temperature dependence, return
flow and end walls. Reconstructed end-step fluxes can differ from the
solver's discrete energy equation, particularly its treatment of stress
work. Positive heat and work are regression requirements. Neither
agreement with the half-space scale nor a small residual alone proves
energy closure. The next matrix isolates horizontal mesh sensitivity.

On the 160-row mesh at 50 µs, compare `lid-fine-half` with
`lid-outer-fine-half` (six outer corrections). Then compare that case
with `lid-tight-fine-half` (six corrections and absolute linear
tolerances of 1e-9 instead of 1e-5 or 1e-6). This reduces the requested
absolute tolerances by at least three orders of magnitude. Relative
stopping criteria are unchanged.
Inspect achieved final residuals and iteration counts. A residual larger
than the estimated lid work prevents resolving that term by subtraction.

Keep six corrections, tight tolerances and 160 rows for all four cases.
Here `wide` doubles the number of cells along the lid at fixed width.

| Cells along lid | 50 µs | 25 µs |
| --- | --- | --- |
| 20 | `lid-tight-fine-half` | `lid-tight-fine-quarter` |
| 40 | `lid-tight-wide-fine-half` | `lid-tight-wide-fine-quarter` |

At 1 ms, average the two cells on either side of the vertical centreline
at each height. Compare (T − 300 K) / 5 K and horizontal speed divided by
1 m/s with the erfc profiles above using thermal and momentum diffusivity,
respectively. The reported maximum absolute differences over all rows
are fractions of the wall jumps. Depth is measured to each cell centre
from the moving wall. This avoids corner singularities in the comparison,
while the integrated heat and work still include every face.
Compare columns of the matrix for timestep sensitivity and rows for
horizontal sensitivity. Two resolutions cannot establish an order of
convergence. The analytical profiles neglect the pressure response and
return flow of the closed cavity.

### Native wall fluxes and the energy equation

The graded cases load Foundation 13 `wallHeatFlux` and `wallShearStress`
through `system/functions`. Replay with `python3 examples/openfoam/balances.py
<case-directory>`. Older archives without that dictionary report only the
gradient estimates. Instrumented runs require both fields at every step.

In [unityLewisFourier::q and divq](https://github.com/OpenFOAM/OpenFOAM-13/blob/18870c24d21c/src/ThermophysicalTransportModels/fluid/laminar/unityLewisFourier/unityLewisFourier.C),
the heat flux uses the normal sensible enthalpy gradient multiplied by
−k/Cp for this single-phase enthalpy case. The
[heat field](https://github.com/OpenFOAM/OpenFOAM-13/blob/18870c24d21c/src/functionObjects/field/wallHeatFlux/wallHeatFlux.C)
reports its negative, positive into the fluid. The
[stress field](https://github.com/OpenFOAM/OpenFOAM-13/blob/18870c24d21c/src/functionObjects/field/wallShearStress/wallShearStress.C)
reports −devTau. Multiply its x component in Pa by the imposed 1 m/s.
Sum both powers per area over equal lid faces and multiply by the Euler
step duration. Fixed walls do no work. Their heat flux must be within
1e-6 W/m² of zero on every face.

The [fluid energy predictor](https://github.com/OpenFOAM/OpenFOAM-13/blob/18870c24d21c/applications/modules/fluid/thermophysicalPredictor.C)
contains heat transport, kinetic energy and pressure work. It has no
explicit viscous stress power term. For this rigid sealed cavity compare
the change in internal plus kinetic energy with native heat alone, then
subtract the native lid work separately to assess the physical balance.
The fields sample the transport models after correction. They do not
capture the exact coefficients or intermediate states of the assembled
linear system. Neither residual alone establishes discrete closure.

### Separating coupling error from linear solver error

Use the six-pass cases `lid-tight-fine-half` (20 × 160, 50 µs) and
`lid-tight-wide-fine-quarter` (40 × 160, 25 µs) as separate baselines.
For each, insert `9-`, `12-` or `15-` immediately after `lid-tight-` to
select a longer PIMPLE loop. Within each series only the outer count
changes. The absolute tolerances remain 1e-9. Intermediate solves retain
the tutorial relative tolerances. Compare each series at 1 ms.

For every step the audit reads the last outer pass and reports the
maximum over steps for each normalized residual. The incoming values
are the initial residuals of the enthalpy solve and first pressure solve.
The outgoing values are the final residuals of the enthalpy solve and
second pressure solve. These maxima can occur at different times.
A small outgoing value only measures the linear solve. Check whether
incoming values and the storage minus native heat residual also decrease
as the number of passes increases. Compare the remaining discrepancy
with the lid work and check mass drift before interpreting the balance.
