---
title: "Eclipse E300 Fluid File Format and Import into NeqSim"
description: "Guide to Eclipse 300 compositional fluid file format (.e300), supported keywords, and how to read, create, and export fluids using NeqSim's EclipseFluidReadWrite. Covers PVTsim integration, reservoir simulation coupling, and wellstream recombination workflows."
---

## Overview

Eclipse 300 (E300) is the compositional reservoir simulator from SLB (formerly Schlumberger). It uses a text-based file format to define fluid compositions and equation-of-state (EOS) parameters for compositional reservoir simulation.

NeqSim can **read** E300 fluid files to create thermodynamic `SystemInterface` fluids, and **write** NeqSim fluids back to E300 format. This enables exchange of the supported compositional fluid representation between reservoir simulators and NeqSim process/flow-assurance calculations. Active model parameters, reader modes and serialization precision must be checked before claiming fidelity.

The Java class that handles E300 files is `neqsim.thermo.util.readwrite.EclipseFluidReadWrite`.

## E300 File Format Reference

An E300 fluid file is a plain-text file (commonly with `.e300` or `.txt` extension) organized into **keyword blocks**. Each block starts with a keyword on its own line, followed by data values (one per line or space-separated), terminated by a `/` character or a `--` comment line.

### General Syntax Rules

- **Comments** start with `--` and run to the end of the line
- **Data termination** uses `/` at the end of the last data line or on its own line
- **Whitespace** is flexible — values can be separated by spaces or appear one per line
- **Units** follow the unit system declared with the `METRIC` or `FIELD` keyword, see [Unit Systems](#unit-systems)

### Supported Keywords

The table below lists all keywords supported by NeqSim's E300 reader:

| Keyword    | Description                                                      | Unit (METRIC) | Required |
| ---------- | ---------------------------------------------------------------- | ------------- | -------- |
| `METRIC` or `FIELD` | Unit system declaration; a deck without it is read as `METRIC` | —      | Recommended |
| `NCOMPS`   | Number of components                                             | —             | Optional |
| `EOS`      | Equation of state type (`SRK` or `PR`)                           | —             | Yes      |
| `PRCORR`   | Peng-Robinson volume correction (follows `EOS PR`)               | —             | If PR    |
| `RTEMP`    | Reservoir temperature                                            | °C            | Optional |
| `STCOND`   | Standard conditions (temperature and pressure)                   | °C, bara      | Optional |
| `CNAMES`   | Component names                                                  | —             | Yes      |
| `TCRIT`    | Critical temperatures                                            | K             | Yes      |
| `PCRIT`    | Critical pressures                                               | bar           | Yes      |
| `ACF`      | Acentric factors                                                 | —             | Yes      |
| `MW`       | Molecular weights                                                | g/mol         | Yes      |
| `TBOIL`    | Normal boiling points                                            | K             | Yes      |
| `VCRIT`    | Critical volumes                                                 | m³/kmol       | Yes      |
| `VCRITVIS` | Effective critical volumes used only by LBC viscosity             | m³/kmol       | Optional |
| `ZCRIT`    | Critical Z-factors                                               | —             | Optional |
| `SSHIFT`   | Volume translation (shift) parameters                            | —             | Optional      |
| `PARACHOR` | Parachor parameters for IFT calculation                          | dyn/cm        | Yes      |
| `ZI`       | Overall mole fractions (composition)                             | —             | Yes      |
| `BIC`      | Binary interaction coefficients (lower triangular)               | —             | Yes      |
| `BICS`     | Binary interaction coefficients at surface conditions            | —             | Optional |
| `SSHIFTS`  | Volume translation at surface conditions                         | —             | Optional |
| `LBCCOEF`  | Lorentz-Bray-Clark viscosity correlation coefficients (5 values) | —             | Optional |
| `PEDERSEN` | Flag to use Pedersen (PFCT) viscosity model                      | —             | Optional |
| `OMEGAA`   | EOS OmegaA parameter                                             | —             | Optional |
| `OMEGAB`   | EOS OmegaB parameter                                             | —             | Optional |

### Unit Systems

Every reader converts the deck to the metric units directly after parsing, so a
`METRIC` and a `FIELD` deck of the same fluid give the same result:

| Keywords | `METRIC` | `FIELD` | From `FIELD` to metric |
| --- | --- | --- | --- |
| `TCRIT`, `TBOIL` | K | °R | divide by 1.8 |
| `PCRIT` | bara | psia | multiply by 0.0689476 |
| `VCRIT`, `VCRITVIS` | m³/kmol | ft³/lb-mole | multiply by 0.0624280 |

- `LAB` and `PVT-M` decks are refused with an error. Export them in `METRIC` or `FIELD` units.
- A deck without a unit keyword is read as `METRIC`. A deck with both keywords is refused.
- After the conversion, the critical point of each component that NeqSim finds in its
  database is compared with the database value. The import stops when the critical
  temperature differs by more than a factor of 1.34 or the critical pressure by more
  than a factor of 3.8. These limits lie halfway between a correct value and one in
  the wrong unit, so tuned values pass and a wrong or missing unit keyword is found.
  A deck with only pseudo-components cannot be checked in this way.

### Volume translation

For PR and SRK imports, each `SSHIFT` is a dimensionless multiplier of the
component covolume. An explicit zero selects the untranslated EOS molar volume,
including for water and pseudo-components. Previously a zero selected a Rackett
estimate for hydrocarbons and retained database parameters for water. Supply both
arrays with one finite value per component when giving both `SSHIFT` and
`SSHIFTS`. In that case the reader applies `SSHIFTS`, including its zero entries.
Omitting both keywords retains the component defaults and logs the fallback.
The same rules apply to replicated named fluids. A slash terminates an array
whether it appears after the last value or on a separate line. Consecutive
keywords need no blank separator.

### Persistent PR `OMEGAB` coefficients

Use **`EclipseFluidReadWrite.readWithPrOmegaB(path)`** to opt into applying each
positive, finite `OMEGAB` value to the corresponding PR component in every
allocated phase. The overload with a `String[]` of fluid names applies the source
block to every replicated named fluid. Provide exactly one coefficient per source
component. A missing section leaves the model default active. The writer exports
active PR coefficients with round-trip decimal precision whenever at least one
component is explicitly tuned. This also preserves the exact defaults of the
remaining components. They survive initialization and flashes when imported
through this opt-in reader.

Ordinary `read(...)` methods preserve their established behavior of parsing and
ignoring `OMEGAB`, including forced-CPA imports. Untuned E300 output retains its
historical five-decimal coefficients. In particular, the exported `0.07780`
differs slightly from the internal untuned PR default **0.077803333**. Choosing
the opt-in reader for an old file deliberately makes its explicit coefficients
effective and can therefore change its numerical results. The two read modes
use distinct cache entries. SRK and CPA do not support the PR override API; the
opt-in reader must not be used as an association-parameter importer.

The coefficient does not
replace critical properties, binary interactions, volume shifts or viscosity
tuning. See the [PR tuning contract](../thermo/characterization/README#persistent-pr-covolume-tuning).

`PrOmegaBFluidRoundTripTest` covers custom/default coefficients, replicated
fluids, invalid values, cache-mode separation, forced-CPA compatibility and
post-import flashes.

### Critical-Volume Units and Older NeqSim Files

The writer exports `VCRIT` in m³/kmol and dimensionless `ZCRIT`. NeqSim stores
critical volume internally in cm³/mol: 0.0986 m³/kmol in a metric E300 file
therefore becomes 98.6 cm³/mol after import. Both the ordinary reader and the
reader that replicates components with fluid-name suffixes perform this conversion.

Older NeqSim writers exported cm³/mol values under the m³/kmol label and
overstated `ZCRIT` by a factor of 1000. For compatibility, the reader treats the
entire `VCRIT` block of a metric deck as legacy cm³/mol when its largest
absolute value is at least 20; otherwise it converts from m³/kmol. This magnitude-based detection
assumes ordinary fluid critical volumes and cannot distinguish a standard file
containing unusually large values from a legacy file. Mixed units within one
block are unsupported.

Regenerate files written by older NeqSim versions with the corrected writer
before importing them into PVTsim or Eclipse. Reading an old file in NeqSim
does not repair the file on disk.

### Example E300 File

Below is a complete example file for a 22-component oil with Peng-Robinson EOS:

```text
-- Example E300 Compositional Fluid File
--
-- Units
METRIC
-- Number of components:
NCOMPS
22 /
-- Equation of state
EOS
PR /
PRCORR

-- Reservoir temperature (C)
RTEMP
     90.00 /

-- Standard Conditions (C and bara)
STCOND
   15.00000    1.01325  /

-- Component names
CNAMES
N2
CO2
C1
C2
C3
iC4
C4
iC5
C5
C6
C7
C8
C9
C10-C12
C13-C14
C15-C17
C18-C21
C22-C28
C29-C36
C37-C45
C46-C58
C59-C80 /

-- Tc (K)
TCRIT
   126.200
   304.200
   190.600
   305.400
   369.800
   408.100
   425.200
   460.400
   469.600
   507.400
   548.083
   568.470
   592.686
   631.845
   680.299
   727.035
   774.284
   851.846
   943.373
  1038.592
  1152.236
  1317.304 /

-- Pc (Bar)
PCRIT
   33.9439
   73.7646
   46.0015
   48.8387
   42.4552
   36.4770
   37.9969
   33.8426
   33.7412
   29.6882
   29.4519
   27.6423
   25.5535
   22.7296
   20.0143
   18.1224
   16.7108
   15.1759
   14.0297
   13.2891
   12.7370
   12.2645 /

-- Omega (acentric factors)
ACF
   0.04000
   0.22500
   0.00800
   0.09800
   0.15200
   0.17600
   0.19300
   0.22700
   0.25100
   0.29600
   0.33744
   0.37547
   0.42325
   0.50535
   0.61393
   0.72473
   0.83712
   1.00708
   1.15740
   1.21951
   1.23925
   1.21155 /

-- Molecular Weight (g/mol)
MW
    28.0140
    44.0100
    16.0430
    30.0700
    44.0970
    58.1240
    58.1240
    72.1510
    72.1510
    86.1780
    96.0000
   107.0000
   121.0000
   148.0000
   190.0000
   237.0000
   291.0000
   384.0000
   510.0000
   656.0000
   849.0000
  1160.0000 /

-- Volume translation/co-volume
SSHIFT
 -0.175888
 -0.049181
 -0.194020
 -0.143142
 -0.112702
 -0.099214
 -0.089659
 -0.070455
 -0.056872
  0.012573
  0.074067
  0.085121
  0.081268
  0.069060
  0.048755
  0.018239
 -0.017443
 -0.077518
 -0.156174
 -0.235730
 -0.320950
 -0.420868 /

-- Parachors (dyn/cm)
PARACHOR
    41.000
    78.000
    77.300
   108.900
   151.900
   181.500
   191.700
   225.000
   233.900
   271.000
   283.940
   309.680
   342.440
   402.209
   485.824
   577.490
   679.641
   866.931
  1111.372
  1387.629
  1739.859
  2282.641 /

-- Overall mole fractions
ZI
  0.003912
  0.003010
  0.403275
  0.076341
  0.079752
  0.011938
  0.040929
  0.013944
  0.021568
  0.027988
  0.042936
  0.043237
  0.030898
  0.043939
  0.045143
  0.022571
  0.025180
  0.021188
  0.014111
  0.012845
  0.008955
  0.006340 /

-- Binary interaction coefficients (lower triangular)
BIC
 -0.0170
  0.0311  0.1200
  0.0515  0.1200  0.0000
  0.0852  0.1200  0.0000  0.0000
  ...
/

-- LBC viscosity coefficients
LBCCOEF
   0.1023000  0.0233640  0.0585330  -0.0407580  0.0093324 /
```

### Component Name Resolution

NeqSim resolves each `CNAMES` entry in this order:

1. Standard E300 shorthands are mapped to their canonical database components. Examples include `N2` → `nitrogen`, `C1` → `methane`, `iC4` → `i-butane`, and `H2O` → `water`.
2. Other known database spellings and aliases are resolved through `ComponentNameResolver`. Matching is tolerant of supported case, hyphen, and synonym variants; for example, `IC4`, `NC4`, `Nc5`, and `c1` resolve to the same database components as their standard E300 spellings.
3. Bare carbon-number names such as `C7` and `C10`, grouped cuts such as `C10-C12`, and other unresolved names are treated as characterized TBP pseudo-fractions.

Recognized database components retain NeqSim's database properties, including ideal-gas heat-capacity coefficients. Binary interaction parameters are then applied through the selected mixing rule or imported `BIC` data. This avoids replacing a known component with a generic pseudo-fraction merely because the E300 file uses an alias.

Pseudo-fractions are added with the E300 molecular weight converted from g/mol to kg/mol and a standard liquid density in kg/L (numerically equal to g/cm³) estimated from:

$
\rho_{std} = 0.5046 \times \frac{MW}{1000} + 0.668468
$

Here `MW` is the E300 value in g/mol; `MW / 1000` is the kg/mol value passed to the TBP-fraction API. Treat the density correlation as an initialization estimate and replace it with measured or characterized data when available.

### Binary Interaction Coefficients (BIC)

The `BIC` section stores the lower triangular matrix of binary interaction parameters ($k_{ij}$). For $N$ components, there are $N-1$ rows. Row $i$ contains $i$ values representing $k_{1,i+1}, k_{2,i+1}, \ldots, k_{i,i+1}$:

```text
BIC
  k(1,2)
  k(1,3)  k(2,3)
  k(1,4)  k(2,4)  k(3,4)
  ...
/
```

The matrix is symmetric: $k_{ij} = k_{ji}$ and $k_{ii} = 0$.

### Equation of State Selection

The `EOS` keyword determines which cubic equation of state NeqSim uses:

| EOS Value       | NeqSim Class      | Notes                                             |
| --------------- | ----------------- | ------------------------------------------------- |
| `SRK`           | `SystemSrkEos`    | Soave-Redlich-Kwong                               |
| `PR`            | `SystemPrEos`     | Original Peng-Robinson (1976)                     |
| `PR` + `PRCORR` | `SystemPrEos1978` | Peng-Robinson with 1978 alpha function correction |

### Viscosity Models

Two viscosity correlation options are supported:

- **LBC** (Lorentz-Bray-Clark): Specified via the `LBCCOEF` keyword with 5 coefficients for the dense-fluid contribution
- **Pedersen** (PFCT): Activated by the `PEDERSEN` keyword flag; uses the corresponding states principle

### Viscosity-only critical volumes (`VCRITVIS`)

The writer emits the **effective volume actually used by LBC** for each component
as `VCRITVIS`, in component order. This is distinct from thermodynamic `VCRIT`:
NeqSim's legacy TBP LBC route estimates a viscosity volume from molecular weight
and normal liquid density, which can differ from the component's stored critical
volume. Reconstructing the TBP density during import otherwise changes viscosity
even when the EOS and phase split agree.

The [ECLIPSE Reference Manual](https://www.ipt.ntnu.no/~kleppe/TPG4150/EclipseReferenceManual.pdf),
printed page 2370, defines `VCRITVIS` as the per-component viscosity-only critical
volume. Its METRIC unit is m³/kg-mole, equivalently m³/kmol. NeqSim converts these
values to cm³/mol by multiplying by exactly **1000**; `VCRIT` remains unchanged.
A `FIELD` deck gives `VCRITVIS` in ft³/lb-mole, which is converted first.
Arrays must contain one positive finite value per source
component. The replicated-fluid reader repeats that ordered source array for
all named fluid blocks and initializes every allocated phase.

Files without `VCRITVIS` but with `LBCCOEF` use the file's `VCRIT` values as the
LBC critical volumes, as Eclipse E300 does. This applies to files with
one positive finite `VCRIT` per source component; other files without `VCRITVIS`
retain the existing NeqSim LBC estimation behavior.
Explicit viscosity volumes take precedence over that estimate without changing
component EOS properties. For a qualified delivery, compare the effective array,
LBC coefficients and actual gas/oil viscosity over the declared replay grid;
file-read success alone does not establish prediction fidelity. Regression
coverage is in [LbcFluidRoundTripTest](../../neqsim-process/src/test/java/neqsim/thermo/util/readwrite/LbcFluidRoundTripTest.java).

## Reading E300 Files in NeqSim

### Java API

The following quick start is a complete Java 17 program. Pass one E300 file path as
its command-line argument. It reads the file, checks the automatic multiphase
setting for water-containing slates, performs a TP flash at 100 bara and 90 °C,
initializes physical properties, and fails if the first-phase density is not
finite and positive.

<!-- e300-import-example: java-quickstart -->
```java
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.readwrite.EclipseFluidReadWrite;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Executable Eclipse E300 import example. */
public final class EclipseE300ImportQuickStart {
  /** Utility class. */
  private EclipseE300ImportQuickStart() {}

  /**
   * Imports and flashes one E300 fluid.
   *
   * @param args one input E300 file path
   * @throws Exception if the input is invalid or the calculation fails
   */
  public static void main(String[] args) throws Exception {
    if (args.length != 1) {
      throw new IllegalArgumentException("Expected one E300 file path");
    }

    Path input = Paths.get(args[0]);
    if (!Files.isRegularFile(input)) {
      throw new IllegalArgumentException("E300 file does not exist: " + input);
    }

    SystemInterface fluid = EclipseFluidReadWrite.read(input.toString(), "");
    if (fluid.hasComponent("water") && !fluid.doMultiPhaseCheck()) {
      throw new IllegalStateException("Water-containing imports must enable multiphase checking");
    }

    fluid.setPressure(100.0, "bara");
    fluid.setTemperature(90.0, "C");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();

    if (fluid.getNumberOfPhases() < 1) {
      throw new IllegalStateException("The TP flash returned no phases");
    }
    double density = fluid.getPhase(0).getDensity("kg/m3");
    if (!Double.isFinite(density) || density <= 0.0) {
      throw new IllegalStateException("First-phase density is not finite and positive");
    }
  }
}
```

The reader overloads select additional import behavior:

| Purpose | Java call |
| --- | --- |
| Basic import | `EclipseFluidReadWrite.read(path)` |
| Add water with default interactions | `EclipseFluidReadWrite.read(path, true)` |
| Add water with a custom interaction value | `EclipseFluidReadWrite.read(path, true, 0.45)` |
| Add a pseudo-component suffix | `EclipseFluidReadWrite.read(path, "_well1")` |
| Replicate the slate for named fluids | `EclipseFluidReadWrite.read(path, fluidNames)` |
| Strict process import from a path | `EclipseFluidReadWrite.readForProcess(path)` |
| Strict process import from UTF-8 bytes | `EclipseFluidReadWrite.readForProcess(deckBytes)` |

### Portable process input without a host path

Use the byte-array overload when an uploaded, embedded, or previously saved E300
asset must be replayed without access to its original directory. Pass the UTF-8 deck bytes directly to
`EclipseFluidReadWrite.readForProcess(deckBytes)`.

The byte and path process overloads use the same parser and require `ZI` to be
finite, non-negative mole fractions summing to one within `1e-5`. Process
imports accept at most 256 components. The byte overload additionally requires
valid UTF-8 and accepts at most 2 MiB. It clones the supplied bytes before
parsing, does not create or open a host file, and does not add the result to the
path cache. These bounds belong to the untrusted process-input contract. The
legacy `read(...)` APIs retain their established composition and file behavior.

This overload preserves the same EOS selection, component order, pseudo-component
properties, BIPs, shifts and supported viscosity settings as
`readForProcess(path)`. It does not enable the opt-in PR `OMEGAB` behavior or
perform model conversion. Compare thermodynamic outputs at relevant conditions
before treating a transferred deck as independently qualified.

`JsonProcessBuilder` exposes this boundary as
`"e300":{"text":"...","sha256":"..."}` inside a `fluid` or named
`fluids` entry. The checksum is calculated over the decoded JSON string's UTF-8
bytes and is verified before parsing. See
[Process JSON Export and E300 Fluid Characterization](../process/process_json_export_and_e300_fluids.md#compact-embedded-e300-input).

### Python API (neqsim-python)

The simplest way to read an E300 file in Python is via the `readEclipseFluid` function from `neqsim.thermo.thermoTools`:

```python
from neqsim.thermo.thermoTools import readEclipseFluid, TPflash, printFrame, bubp

# Read E300 file
fluid = readEclipseFluid('path/to/fluid.e300')

# Optionally add water
fluid.addComponent('water')
fluid.setMixingRule('classic')

# Set reservoir conditions
fluid.setPressure(100.0, 'bara')
fluid.setTemperature(90.0, 'C')

# Calculate saturation pressure
saturation_pressure = bubp(fluid)
print(f'Saturation pressure: {saturation_pressure:.2f} bara')

# Run TP flash
TPflash(fluid)
printFrame(fluid)
```

You can also update an existing fluid's composition from an E300 file (useful when the same EOS model is shared across wells with different compositions):

```python
from neqsim.thermo.thermoTools import setEclipseComposition

# Read base fluid
fluid = readEclipseFluid('base_fluid.e300')

# Update composition from another E300 file (same component set)
setEclipseComposition(fluid, 'well2_composition.e300')
```

For multiple wells with distinct pseudo-component naming:

```python
# Read with well-name suffix to keep pseudo-components unique
fluid = readEclipseFluid('fluid.e300', wellName='_wellA')
```

### Direct Java Access from Python

For full control, use the `jneqsim` gateway directly:

```python
from neqsim import jneqsim

EclipseFluidReadWrite = jneqsim.thermo.util.readwrite.EclipseFluidReadWrite

# Read with water
fluid = EclipseFluidReadWrite.read('fluid.e300', True)

# Read with custom water kij
fluid = EclipseFluidReadWrite.read('fluid.e300', True, 0.45)
```

## Writing E300 Files from NeqSim

NeqSim can export any fluid to E300 format, enabling workflows where you build a fluid in NeqSim (or fit it to experimental data) and then export for reservoir simulation.

### Java API

Use the writer overload that matches the required output:

| Purpose | Java call |
| --- | --- |
| Write with the default reservoir temperature | `EclipseFluidReadWrite.write(fluid, "output.e300")` |
| Write with a 120 °C reservoir temperature | `EclipseFluidReadWrite.write(fluid, "output.e300", 120.0)` |
| Serialize without creating a file | `EclipseFluidReadWrite.toE300String(fluid)` |

### Python API

```python
from neqsim import jneqsim

EclipseFluidReadWrite = jneqsim.thermo.util.readwrite.EclipseFluidReadWrite

# Write fluid to file
EclipseFluidReadWrite.write(fluid, "exported_fluid.e300")

# Write with reservoir temperature
EclipseFluidReadWrite.write(fluid, "exported_fluid.e300", 120.0)

# Get as string
e300_string = EclipseFluidReadWrite.toE300String(fluid)
print(e300_string)
```

## Workflow: E300 Fluid to Reservoir + Process Simulation

A common field-development workflow uses E300 files to couple PVT tools, reservoir simulation, and process simulation:

```
┌─────────────┐     ┌──────────────┐     ┌─────────────────┐
│  PVTsim /   │     │  Eclipse 300 │     │    NeqSim        │
│  Multiflash  │────▶│  .e300 file  │────▶│  Process Sim     │
│  WinProp    │     │              │     │  Flow Assurance  │
└─────────────┘     └──────────────┘     └─────────────────┘
        │                                        │
        │          ┌──────────────┐              │
        └─────────▶│  Reservoir   │◀─────────────┘
                   │  Simulator   │   (export VFP tables,
                   └──────────────┘    updated compositions)
```

### Step-by-Step Example

Below is a condensed version of the workflow demonstrated in the [reference notebook](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/PVT/eclipseFluidCharNeqSim.ipynb):

#### 1. Read the E300 fluid and characterize at reservoir conditions

```python
from neqsim.thermo.thermoTools import readEclipseFluid, TPflash, printFrame, bubp

# Read Eclipse fluid
fluid = readEclipseFluid('reservoir_fluid.e300')
fluid.addComponent('water')
fluid.setMixingRule('classic')

# Set reservoir conditions
fluid.setPressure(100.0, 'bara')
fluid.setTemperature(90.0, 'C')

# Calculate bubble point
sat_pressure = bubp(fluid)
print(f'Bubble point at 90°C: {sat_pressure:.1f} bara')

# Flash at reservoir conditions
TPflash(fluid)
printFrame(fluid)
```

#### 2. Run reservoir depletion simulation

```python
from neqsim.process.processTools import simplereservoir, clearProcess

clearProcess()
resfluid = fluid.clone()

# Set up reservoir with gas cap and oil volumes
reservoir = simplereservoir(
    "Reservoir", resfluid,
    gasvolume=5.0e7,       # m³
    oilvolume=552.0e6,     # m³
    watervolume=10.0e3     # m³
)

# Add producers and injectors
oil_producer = reservoir.addOilProducer("OilWell")
oil_producer.setFlowRate(50000000.0, "kg/day")

gas_producer = reservoir.addGasProducer("GasWell")
gas_producer.setFlowRate(0.01, "MSm3/day")

# Run transient depletion over 10 years
reservoir.run()
timestep = 365 * 24 * 3600.0  # 1 year in seconds

production_snapshots = []
pressures = []
for year in range(10):
    production_snapshots.append(oil_producer.clone())
    pressures.append(reservoir.getReservoirFluid().getPressure('bara'))
    reservoir.runTransient(timestep)
```

#### 3. Measure test separator rates

```python
from neqsim.process import clearProcess, heater, separator, stream

gas_rates = []
oil_rates = []

for t in range(10):
    clearProcess()
    # Flash to test separator conditions (1 atm, 15°C)
    well_tp = heater('heater', production_snapshots[t])
    well_tp.setOutTemperature(15.0, 'C')
    well_tp.setOutPressure(1.01325, 'bara')
    well_tp.run()

    sep = separator('test_sep', well_tp.getOutStream())
    sep.run()

    gas_rates.append(sep.getGasOutStream().getFlowRate('MSm3/day'))
    oil_rates.append(sep.getLiquidOutStream().getFlowRate('m3/hr'))
```

#### 4. Recombine wellstream using FlowSetter

```python
from neqsim import jneqsim
from jpype.types import JDouble

for t in range(10):
    clearProcess()
    feed = stream('feed', fluid.clone())
    feed.run()

    flowset = jneqsim.process.equipment.util.FlowSetter("flowset", feed)
    flowset.setSeparationPT(
        JDouble[:]([1.01325]), "bara",
        JDouble[:]([15.0]), "C"
    )
    flowset.setGasFlowRate(gas_rates[t], "MSm3/day")
    flowset.setOilFlowRate(oil_rates[t], "m3/hr")
    flowset.run()
    # flowset.getOutStream() now has the recombined wellstream
```

#### 5. Improve results with CME correction

For better accuracy during depletion, flash the original fluid at the current reservoir pressure to get the equilibrium oil composition before recombining:

```python
for t in range(10):
    clearProcess()
    depleted_fluid = fluid.clone()
    depleted_fluid.setPressure(pressures[t])
    TPflash(depleted_fluid)

    # Use oil phase only (simulating reservoir oil production below bubble point)
    feed = stream('feed', depleted_fluid.phaseToSystem('oil'))
    feed.run()

    flowset = jneqsim.process.equipment.util.FlowSetter("flowset", feed)
    flowset.setSeparationPT(
        JDouble[:]([1.01325]), "bara",
        JDouble[:]([15.0]), "C"
    )
    flowset.setGasFlowRate(gas_rates[t], "MSm3/day")
    flowset.setOilFlowRate(oil_rates[t], "m3/hr")
    flowset.run()
```

This CME-corrected approach significantly reduces errors in gas molecular weight and composition predictions as reservoir pressure declines below the bubble point.

## Advanced Features

### Water Handling

E300 fluid files from PVTsim may or may not include water. NeqSim provides the `read(file, addWater)` overload that adds a water component with:

- Zero mole fraction (so it does not affect hydrocarbon equilibrium)
- Binary interaction parameter $k_{ij} = 0.5$ against all other components (configurable)
- Volume correction constant of 0.084004
- Parachor parameter of 10.0
- Multi-phase check enabled for aqueous phase detection

Use `EclipseFluidReadWrite.read("fluid.e300", true)` for the default water interactions, or `EclipseFluidReadWrite.read("fluid.e300", true, 0.45)` to supply a custom water interaction value.

When an imported E300 slate already contains `H2O` or `water`, both the ordinary
and repeated named-fluid readers enable the multiphase check automatically. This
allows subsequent TP flashes to search for a separate aqueous phase. Importing a
dry slate does not add water or enable this option implicitly.

### Multi-Fluid Models

When modeling multiple reservoir zones or wells with different compositions but the same EOS characterization, use the `fluidNames` array variant. Each component set gets a unique suffix so they can coexist in one `SystemInterface`:

For example, pass `new String[] {"zone1", "zone2"}` to `EclipseFluidReadWrite.read("fluid.e300", zones)`. The resulting names include `methane_zone1`, `methane_zone2`, `C7_zone1`, and `C7_zone2`.

Every labelled component block retains the original per-component EOS parameters,
including distinct `OMEGAA` overrides and binary interaction coefficients. Origin
labels do not represent different chemical species. The replicated import tests
compare each override explicitly and compare phase splits and recycled product
recoveries against the unlabelled fluid.

### Pseudo-Name Suffixes

When reading multiple E300 files into the same simulation (e.g., commingled production from different reservoirs), use pseudo-name suffixes to prevent name collisions:

```python
fluid_a = readEclipseFluid('reservoir_A.e300', wellName='_A')
fluid_b = readEclipseFluid('reservoir_B.e300', wellName='_B')
# Pseudo-components will be named C7_A, C7_B, etc.
```

### Round-Trip Verification

A basic round trip is an initial software check, not proof that all active
parameters or target-simulator interpretations are preserved. For sample-to-model
documentation, full parameter capture and fresh-process replay, use the guarded
[PVT fluid-study report workflow](pvt_fluid_study_report.md). PR OmegaB overrides
need the preserving reader route; never reapply missing source parameters after
reading and then claim export fidelity.

A basic software check reads the source, writes a temporary E300 file, reads that
file again, and compares the selected component properties that matter to the
workflow. The executable import quick start above validates the read and flash
path; use the dedicated round-trip tests linked in this guide for serializer
coverage. Do not treat a matching component count or a successful file read as
prediction-fidelity evidence.

## Troubleshooting

| Problem                                                       | Cause                           | Solution                                                     |
| ------------------------------------------------------------- | ------------------------------- | ------------------------------------------------------------ |
| `IllegalArgumentException: Eclipse fluid file does not exist` | Wrong file path                 | Verify the path is correct and the file exists               |
| `TCRIT of ... is ... when the deck is read in METRIC units` | The unit keyword does not match the numbers | Correct the `METRIC` or `FIELD` keyword, or export the deck again |
| `E300 unit system LAB is not supported` | The deck is in `LAB` or `PVT-M` units | Export the deck in `METRIC` or `FIELD` units |
| Wrong EOS used                                                | Missing `PRCORR` after `EOS PR` | Add `PRCORR` keyword on the line after `PR /`                |
| Negative densities or unrealistic properties                  | Missing `SSHIFT` or `PARACHOR`  | Ensure the E300 file includes volume shift and parachor data |
| Composition does not sum to 1.0                               | E300 file has unnormalized `ZI` | NeqSim normalizes internally, but check for typos            |
| Water phase not appearing | Water is absent, or multiphase checking was disabled after import | Add water when required and retain the imported multiphase-check setting |
| Name collision with multiple wells                            | Same pseudo-names               | Use `wellName` suffix or `fluidNames` array                  |
| Viscosity not matching PVTsim                                 | Missing `LBCCOEF` or `PEDERSEN` | Ensure viscosity keywords are in the E300 file               |

## Related Resources

- [PVT Workflow Guide](pvt_workflow.md) — overall PVT simulation methodology
- [Fluid Characterization Mathematics](fluid_characterization_mathematics.md) — TBP fraction correlations
- [Phase Envelope Guide](phase_envelope_guide.md) — calculating phase envelopes from E300 fluids
- [Reference Colab Notebook](https://colab.research.google.com/github/EvenSol/NeqSim-Colab/blob/master/notebooks/PVT/eclipseFluidCharNeqSim.ipynb) — interactive E300 fluid characterization example

## API Reference

### `EclipseFluidReadWrite` (Java)

| Method                                                                   | Description                                 |
| ------------------------------------------------------------------------ | ------------------------------------------- |
| `read(String inputFile)`                                                 | Read E300 file, return `SystemInterface`    |
| `read(String inputFile, boolean addWater)`                               | Read with optional water addition (kij=0.5) |
| `read(String inputFile, boolean addWater, double waterKij)`              | Read with custom water kij                  |
| `read(String inputFile, String pseudoNameIn)`                            | Read with pseudo-name suffix                |
| `read(String inputFile, String pseudoNameIn, boolean addWater)`          | Read with suffix and water                  |
| `read(String inputFile, String[] fluidNames)`                            | Read multi-fluid model                      |
| `readForProcess(String inputFile)`                                      | Strict process import from a file path      |
| `readForProcess(byte[] deckBytes)`                                      | Strict bounded import from UTF-8 bytes      |
| `setComposition(SystemInterface fluid, String inputFile)`                | Update composition from file                |
| `write(SystemInterface fluid, String outputFile)`                        | Write to E300 format                        |
| `write(SystemInterface fluid, String outputFile, double reservoirTempC)` | Write with reservoir temperature            |
| `toE300String(SystemInterface fluid)`                                    | Convert to E300 string                      |
| `addWaterToFluid(SystemInterface fluid, double waterKij)`                | Add water to existing fluid                 |

### `thermoTools` (Python)

| Function                                              | Description                             |
| ----------------------------------------------------- | --------------------------------------- |
| `readEclipseFluid(filename, wellName="")`             | Read E300 file, return fluid object     |
| `setEclipseComposition(fluid, filename, wellName="")` | Update fluid composition from E300 file |

## See Also

- [JSON Fluid Format](json_fluid_format.md) — equivalent JSON-based format with named BIC pairs, structured component definitions, and E300 interconversion support

