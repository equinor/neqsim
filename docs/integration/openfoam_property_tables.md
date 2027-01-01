---
title: OpenFOAM fluid property tables
description: Export single fluids and fixed-composition gas, oil and aqueous phases to OpenFOAM Foundation 13.
---

# OpenFOAM fluid property tables

Use `OpenFoamPropertyTable` for non-reacting, fixed-composition fluids in
**OpenFOAM Foundation 13**. NeqSim computes the properties offline. OpenFOAM
reads six pressure-temperature matrices per phase and uses native bilinear
interpolation in each cell. The CFD run needs no JVM or network connection.
Other OpenFOAM distributions and solvers with constant-property transport
dictionaries require separate qualification.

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

Each case runs ten 0.1 ms steps. Inspect `target/openfoam13` for solver
logs, tables and fields. The check rejects linear solves hitting 1,000
iterations and requires finite internal fields, cavity heating, motion,
in-range pressure and temperature, and bounded phase fractions summing to
one within 1e-6. This short test covers solver integration. It cannot
establish flow convergence, model accuracy or steady holdup.
