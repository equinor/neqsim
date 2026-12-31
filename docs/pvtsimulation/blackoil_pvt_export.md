---
title: Black-Oil PVT Conversion and Export
description: Convert a compositional NeqSim fluid to black-oil PVT data and review Eclipse or CMG text export safely.
---

Use this guide when a tuned compositional equation-of-state (EOS) fluid must be
reduced to pressure-indexed black-oil PVT data. The conversion is an engineering
approximation: generated text is not a certified simulator deck, and it must be
checked against the fluid-study basis and in the target simulator.

For table construction, interpolation, and black-oil flash details, start with
the [black-oil package guide](../blackoil/README.md).

## Run the maintained conversion example

The maintained JUnit example builds a Peng-Robinson oil, converts it, checks
finite properties, and produces both Eclipse and CMG text. Run only that method
from the repository root:

```bash
./mvnw '-Dtest=neqsim.blackoil.BlackOilPackageDocumentationTest#compositionalConversionProducesExportableTables' test
```

The executable owner is
`neqsim-process/src/test/java/neqsim/blackoil/BlackOilPackageDocumentationTest.java`. Keep
documentation changes aligned with that test instead of copying an unowned Java
example into this page.

## Conversion contract

The current entry point is:

`BlackOilConverter.convert(SystemInterface eosFluid, double Tref, double[] pGrid, double Pstd, double Tstd)`

It returns `BlackOilConverter.Result`, not a `BlackOilPVTTable`. Supply at
least two pressure points. The converter sorts the pressure grid before
performing the EOS flashes.

| Input | Unit | Engineering meaning |
| --- | --- | --- |
| `eosFluid` | — | Tuned compositional fluid used as the source model |
| `Tref` | K | Temperature represented by the generated table |
| `pGrid` | bar | Pressures at which properties are evaluated |
| `Pstd` | bar | Standard-condition pressure used for surface volumes and densities |
| `Tstd` | K | Standard-condition temperature used for surface volumes and densities |

The result exposes the generated table and conversion context:

| Result field | Meaning |
| --- | --- |
| `pvt` | `BlackOilPVTTable` containing the pressure-indexed records |
| `blackOilSystem` | Configured `SystemBlackOil` backed by that table |
| `rho_o_sc`, `rho_g_sc`, `rho_w_sc` | Standard-condition phase densities in kg/m³ |
| `bubblePoint` | Bubble point for an oil, refined to within 0.05 bar between the bracketing grid nodes (a table record is added there, so `Rs` above it is the full solution GOR); do not interpret this field for a retrograde condensate |
| `saturationPressure` | Highest pressure with two hydrocarbon phases; bubble point for oil (equal to the refined `bubblePoint`) and dew point for a retrograde condensate (grid node) |
| `retrogradeCondensate` | Indicates that liquid drops out from a gas below the saturation pressure |

Table records use bar for pressure, Sm³/Sm³ for `Rs` and `Rv`,
Rm³/Sm³ for `Bo`, `Bg`, and `Bw`, and Pa·s for `mu_o`, `mu_g`,
and `mu_w`.

## Export paths

The maintained executable example uses the precomputed-table overloads. This
keeps conversion and serialization explicit and makes the density basis
reviewable.

| Target | Text API | File API |
| --- | --- | --- |
| Eclipse black-oil tables | `EclipseEOSExporter.toString(...)` | `EclipseEOSExporter.toFile(..., Path)` |
| CMG black-oil tables | `CMGEOSExporter.toString(...)` | `CMGEOSExporter.toFile(..., Path)` |

Both exporters also have configuration overloads for unit systems, pressure
grids, comments, and target-specific options. Use `java.nio.file.Paths.get`
when a Java 17 caller needs to construct a `Path`; `Path.of` requires a newer
Java runtime.

The text exporters can generate simulator keywords, but successful generation
does not establish compatibility with a particular simulator version, project
template, or license. Import and run the result in the intended simulator as a
separate acceptance step.

## Engineering review before use

- Cover the operating range with the pressure grid and add points around the
  saturation pressure.
- Confirm the reference temperature and standard-condition basis against the
  fluid study.
- Reject non-finite or non-positive formation-volume factors and viscosities
  wherever the corresponding phase exists.
- Compare `Rs`, `Rv`, `Bo`, `Bg`, densities, viscosities, and saturation
  pressure with laboratory data or the tuned compositional model.
- Review phase behavior before selecting a table form. A retrograde condensate
  needs vaporized-oil treatment; an ordinary PVTO/PVDG representation cannot
  reproduce liquid dropout.
- Validate keyword choices, units, interpolation, initialization, and a
  representative simulation case in the exact target-simulator version.
- Record the NeqSim revision, EOS tuning basis, pressure grid, standard
  conditions, exporter configuration, and target-simulator validation result.

## Black-oil export is not E300 export

This workflow reduces a compositional fluid to black-oil PVT tables. It does not
preserve the full compositional EOS model. For compositional import, export, and
round-trip checks, use the separate
[Eclipse E300 fluid guide](eclipse_e300_fluid_import.md).

## Related documentation

- [Black-oil package guide](../blackoil/README.md)
- [PVT workflow](pvt_workflow.md)
- [Eclipse E300 fluid import and export](eclipse_e300_fluid_import.md)

## Reservoir and lift inputs for MCP

For a 106 °C study the final arguments of `BlackOilConverter.convert`
are `379.15, pressureGridBara, 1.01325, 288.15` after the fluid. Reversing
the last pair requests a flash at 288.15 bara and 1.01325 K. Discard any
earlier table generated with those conditions.

In `runReservoir`, give the volume in place at standard conditions as
`gasInPlace_GSm3` or `oilInPlace_MSm3`, or the **reservoir phase volume in m³** as
`gasVolume_m3`, `oilVolume_m3` or `waterVolume_m3`. The old names `gasVolume_Sm3`,
`oilVolume_Sm3` and `waterVolume_Sm3` are also m³ in the reservoir, not standard m³,
and give a warning for gas and oil. Leave gas out when there is no gas cap. The
default of 1e9 m³ gas is only for an input without any volume. The reply shows
the volumes in the tank as initialPhaseVolumes_m3. A volume for a phase that
the fluid does not have at the start is not used, and gives a warning and the
quality gate `warning`. Use `volumeBasis` set to `corrected` (the default) for tank volumes
based on mass divided by density, or `eos` for the uncorrected equation of state.
Positive water volume requires water in components. Specify every well, including
injectors, in producers. Each entry in producers has a unique name
and a type of gas (default), oil, water, gasInjector or waterInjector.
A gasInjector uses the reservoir gas, or its own composition map. The map is
required when the reservoir has no gas phase.
Specify an explicit flowRate value and unit. For liquid wells, Sm3/day
uses the flashed stock-tank phase at 15 °C and 1.01325 bara to set the
initial mass rate. In Java use `Well.setStandardPhaseRate("oil", rate)`.
Reapply after composition changes for a constant stock-tank target.
The reported cut reflects the flashed well stream. It cannot predict
aquifer influx or breakthrough.

For a separate VFPPROD calculation, use the following JSON as reservoirJson.
The gas basis uses WGR and OGR. For oil use wellType oil, rates in stock
tank Sm³/day, water cut as a fraction and gas/oil ratio in Sm³/Sm³.
The equivalent Java constructor takes template, gas, stock-tank oil and
optional water in that order. Only the template needs every component.
The default Java ratio basis is GAS/WGR/OGR. For an oil table explicitly
set OIL/WCT/GOR. Flowline segments take length, signed elevation rise
and inside diameter, all in metres. Inspect getLastFailure() on either
provider when a point fails. Verify the complete pressure range and
datum before using any table in a reservoir simulation.

```json
{"action":"vfp","wellType":"gas","tableNumber":4,"datumDepth_m":2500,
 "unitSystem":"METRIC","model":"SRK","gasComposition":{"methane":0.90,
 "ethane":0.06,"propane":0.03,"n-butane":0.01},
 "liquidComposition":{"n-hexane":0.6,"n-octane":0.4},"includeWater":true,
 "survey":{"md_m":[0,1500,3200],"tvd_m":[0,1450,2500],"innerDiameter_m":[0.15,0.15]},
 "correlation":"GRAY","numberOfSegments":4,"bottomholeTemperature_C":95,
 "wellheadTemperature_C":40,"axes":{"rates_Sm3d":[300000,600000,900000],
 "outletPressures_bara":[40,60,80],"waterRatios":[1e-6,1e-4],"gasRatios":[1e-5,1e-4]}}
```

## Save the compositional process before reducing it to black oil

Keep the assay on one mole basis. This synthetic process is a compact
example of a TBP fraction and a C10+ Pedersen split with six PVT groups.
All fractions, including water, sum to one. The pair override is applied
after lumping. Use the final component names for pairs involving a lump.

```json
{
  "fluid": {
    "model": "CPA", "mixingRule": 10, "multiPhaseCheck": true,
    "temperature": 350, "pressure": 50,
    "components": {"methane": 0.55, "water": 0.10},
    "tbpFractions": [
      {"name": "C9", "moleFraction": 0.1, "molarMass_kg_mol": 0.128, "density_g_cm3": 0.75}
    ],
    "plusFraction": {
      "name": "C10+", "moleFraction": 0.25, "molarMass_kg_mol": 0.317,
      "density_g_cm3": 0.87, "groups": 6
    },
    "binaryInteractionParameters": [{"comp1": "methane", "comp2": "C9", "kij": 0.025}]
  },
  "process": [
    {"name": "feed", "type": "Stream", "properties": {"flowRate": [1000, "kg/hr"]}},
    {"name": "separator", "type": "ThreePhaseSeparator", "inlet": "feed"}
  ]
}
```

Save the complete request as UTF-8 JSON. Reload and compare component
names, mole fractions, interaction parameters and separator balances on
the same engine revision. A measured surface water cut must be recombined
on the specified gas and stock-tank basis before it can be used here.
For PR change model to PR and mixingRule to classic. A prepared E300 fluid
can use a host-accessible `e300FilePath` or an [embedded E300
deck](../process/process_json_export_and_e300_fluids.md#compact-embedded-e300-input).
For an embedded deck, set `e300.text` and `e300.sha256` on the default or
named fluid. Hash the exact UTF-8 bytes including line endings. Omit the
path and any placeholder component map. MCP preflight checks the envelope
and digest. The builder parses the deck when the process is built. Older
runners that report `MISSING_COMPONENTS` for this form need the path route
or an updated runner.
