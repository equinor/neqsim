---
title: "Pure Component Parameters Database (COMP)"
description: "Reference to NeqSim's COMP database of pure-component parameters for thermodynamic model selection, diagnostics, and component extension."
---

This guide provides detailed documentation of the COMP database, which stores pure component parameters used by NeqSim's thermodynamic models. Understanding these parameters is essential for model selection, debugging, and extending NeqSim with new components.

## Table of Contents
- [Database Overview](#database-overview)
- [Database Location and Format](#database-location-and-format)
- [Parameter Categories](#parameter-categories)
  - [Basic Properties](#basic-properties)
  - [Critical Properties](#critical-properties)
  - [Vapor Pressure Parameters](#vapor-pressure-parameters)
  - [Ideal Gas Heat Capacity](#ideal-gas-heat-capacity)
  - [Liquid Phase Properties](#liquid-phase-properties)
  - [Transport Properties](#transport-properties)
  - [Equation of State Parameters](#equation-of-state-parameters)
  - [Association Parameters (CPA/SAFT)](#association-parameters-cpasaft)
  - [Hydrate Parameters](#hydrate-parameters)
  - [Thermodynamic Reference Data](#thermodynamic-reference-data)
- [Parameter Reference Table](#parameter-reference-table)
- [Link to Thermodynamic Models](#link-to-thermodynamic-models)
- [Component Types](#component-types)
- [Accessing Parameters in Code](#accessing-parameters-in-code)
- [Adding Custom Components](#adding-custom-components)
- [Related Database Tables](#related-database-tables)

---

## Database Overview

The component, blob, experiment, and fluid database wrappers share JDBC lifecycle
handling through `NeqSimDatabaseBase`. All four wrappers implement `AutoCloseable`
and should be closed with Java try-with-resources. Each instance owns its statement
and connection; repeated initialization reuses them. Closing attempts both resources,
even if statement cleanup fails, and preserves additional SQL errors as suppressed
exceptions. A subsequent query or execution can reopen a closed wrapper. Wrappers
are not thread-safe and should not be shared between concurrent operations.

Existing concrete APIs remain compatible: `NeqSimDataBase.execute(String)` returns
a boolean, while blob, experiment, and fluid `execute(String)` methods return void.
The fluid wrapper retains its legacy log-and-return error behavior and
`getResultSet(String database, String sqlString)` overload; the database label does
not change the active connection. Other wrappers propagate SQL failures with their
original cause. The inherited `FileSystemSettings` constants remain available for
existing callers. The blob wrapper loads the H2 driver for `H2` and `H2RT`, without
the removed JDBC-ODBC bridge.

The **COMP** table is the primary pure component property database in NeqSim. It contains over 150 parameters per component, organized into functional groups that support different thermodynamic models and property calculations.

Key characteristics:
- **390 unique component records** in the current standard database
- **Record coverage is not model qualification**: each model still requires its own parameters,
  applicability check, and validation evidence
- **CSV format** for easy maintenance and version control
- **Loaded at runtime** into an in-memory H2 database
- **Extensible** via temporary tables or database modification

The H2 loader indexes `NAME` when it loads the bundled extended component table.
Component existence checks and the property lookup used by `addComponent` stop at the first matching row.

For repeated cases with the same equation of state, component order, and interaction parameters,
configure one fluid and `clone()` it for each case. Set temperature and pressure on the clone and
use `setMolarFlowRates(...)` with amounts in the template's component order to avoid repeating the
database lookups.

---

## Database Location and Format

| Item | Value |
|------|-------|
| **File Path** | `neqsim-process/src/main/resources/data/COMP.csv` |
| **Runtime Path** | `data/COMP.csv` (in JAR) |
| **Format** | CSV with header row |
| **Encoding** | UTF-8 |
| **Primary Key** | ID (integer) |
| **Lookup Key** | NAME (string, case-sensitive) |

---

## Parameter Categories

### Basic Properties

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `ID` | Unique component identifier | - | Internal indexing |
| `NAME` | Component name for lookup | - | `addComponent("methane", ...)` |
| `CASnumber` | CAS Registry Number | - | Component identification |
| `InChIKey` | Structure-derived identifier | - | Identity checking, not used by any model |
| `COMPTYPE` | Component type classification | - | Model selection (see [Component Types](#component-types)) |
| `COMPINDEX` | Component index in database | - | Internal ordering |
| `FORMULA` | Chemical formula | - | Element calculations |
| `MOLARMASS` | Molar mass | g/mol | All models (stored internally as kg/mol) |

`InChIKey` is a hash of the molecular structure, so it is identical for a
substance no matter how it is named and differs whenever the structure differs.
Use it, not the name or the CAS number, to check whether two rows are the same
molecule: a CAS number may be missing, wrong, or registered separately for each
stereoisomer, and a row created by copying another keeps the original's values in
every column that was not edited. A repeated `InChIKey` is either an intentional
variant pair (a neutral and its ion, a `PVTsim` re-parameterisation, `ice` and
`water`) or a copy-paste defect.

Temporary TBP and wax pseudo-components have no defined molecular structure, so
their `InChIKey` is left unset. Their database insert names its physical-property
columns explicitly: optional identity columns must not shift or discard wax
flags, fusion enthalpies, or other characterization data. This also preserves
compatibility with component tables that have no `InChIKey` column.

When adding standard components, also update the case-insensitive canonical-name
index in `ComponentNameResolver`. Loading the extended database also imports any
standard component names and optional columns absent from `COMP_EXT.csv.gz`.
For names shared with the standard table, neutral components use `COMP.csv` as
the source of their common pure-component parameters. The extended table keeps
its own unique `ID` and `COMPINDEX`, and ion rows retain their electrolyte model
parameters. Newly imported standard names receive unique IDs. The stored
`COMP_EXT.csv.gz` is synchronized with the neutral rows by
`uv run --project devtools --locked devtools/repair_water_cp_placeholders.py --write`; the database loader
also reapplies the standard values on switching modes so future additions to
`COMP.csv` cannot silently revive stale extended values.
Read CSV names with a CSV parser because systematic names can contain commas.

### Critical Properties

These parameters are fundamental to all cubic equations of state (SRK, PR, etc.).

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `TC` | Critical temperature | °C | Converted to K internally: $T_c = T_{C,db} + 273.15$ |
| `PC` | Critical pressure | bara | SRK, PR, CPA EoS parameter a and b |
| `ACSFACT` | Acentric factor (ω) | - | Alpha function: $m = f(\omega)$ |
| `CRITVOL` | Critical molar volume | cm³/mol | Critical compressibility: $Z_c = \frac{P_c V_c}{R T_c}$ |
| `NORMBOIL` | Normal boiling point | °C | Stored as K internally |

**Model linkage:**
- **SRK EoS**: $a = 0.42748 \frac{R^2 T_c^2}{P_c}$, $b = 0.08664 \frac{R T_c}{P_c}$
- **PR EoS**: $a = 0.45724 \frac{R^2 T_c^2}{P_c}$, $b = 0.07780 \frac{R T_c}{P_c}$
- Alpha function: $\alpha(T) = [1 + m(1-\sqrt{T_r})]^2$ where $m = f(\omega)$

### Vapor Pressure Parameters

Parameters for Antoine-type vapor pressure correlations.

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `AntoineVapPresLiqType` | Equation type or availability marker | - | `pow10`, `pow10KPa`, `log`, `exp`, `loglog`; `none` means unavailable |
| `ANTOINEA` | Antoine A coefficient | - | Vapor pressure calculation |
| `ANTOINEB` | Antoine B coefficient | - | Vapor pressure calculation |
| `ANTOINEC` | Antoine C coefficient | - | Vapor pressure calculation |
| `ANTOINED` | Antoine D coefficient | - | Extended Antoine |
| `ANTOINEE` | Antoine E coefficient | - | Extended Antoine |
| `ANTOINESolidA` | Solid vapor pressure A | - | Sublimation pressure |
| `ANTOINESolidB` | Solid vapor pressure B | - | Sublimation pressure |
| `ANTOINESolidC` | Solid vapor pressure C | - | Sublimation pressure |

**Antoine equation forms:**
- `pow10`: $\log_{10}(P_{sat}) = A - \frac{B}{T + C - 273.15}$ (P in bar absolute, API temperature T in K)
- `pow10KPa`: $P_{sat} = 10^{A-B/(T+C)}/10^5$ in bar absolute, with T in K. The legacy label retains this existing scale; it does not select a kPa-to-bar conversion.
- For non-`pow10`/`pow10KPa` labels with $|E| > 10^{-12}$, DIPPR-101 gives $P_{sat} = \exp(A + B/T + C \ln(T) + DT^E)/10^5$ in bar, with T in K. This includes legacy `log` and `exp` labels.
- With zero exponent, `log` and `exp` use $P_{sat} = \exp(A - B/(T+C))$ in bar, with T in K.

`getAntoineVaporPressuredT(T)` returns the analytical derivative for `pow10`,
`pow10KPa`, DIPPR-101, and the three-parameter `log`/`exp` form, in bar/K.
For `pow10KPa`, $dP_{sat}/dT = P_{sat}\ln(10)B/(T+C)^2$; explicit base-ten
labels keep precedence even when `ANTOINEE` is nonzero. The pressure and
derivative therefore use the same correlation and scale during inverse-temperature
recovery. The Wagner fallback now also evaluates its analytical derivative. The
`ComponentWagnerNumericalTest` checks pressure, derivative, inverse and lifecycle
behavior against independent high-precision values for prescribed synthetic coefficients.
These numerical checks do not qualify real-fluid coefficients or a full fitted range.
Correlation availability alone does not establish physical accuracy or a fitted temperature range.

**Missing data and applicability:** `none` with zero `ANTOINEA`–`ANTOINEE`
means no liquid-vapor correlation is available; it does not mean zero vapor
pressure. The three repeated legacy tuples reported in issue #3771, copied
water coefficients on unrelated compounds, the `default` pseudo-component
template, and every charged species are marked this way. Repeated coefficients
have not been reinterpreted as measured Wagner fits or replaced with guessed data.
Water and seawater retain their existing correlation. Solid sublimation
coefficients and EOS parameters are separate and are unchanged.

If all five liquid-vapor coefficients are zero, NeqSim also reports the
correlation as unavailable, even if an imported row has a live type label.
It does not infer or store a fitted Antoine curve from a normal boiling point.
Supply a sourced fit when vapor pressure is required.

`ComponentInterface.hasAntoineVaporPressureCorrelation()` distinguishes missing
data from an available correlation. Availability alone does not certify the
accuracy or fitted range of older data. `getAntoineVaporPressure(T)` and its
temperature derivative return `Double.NaN` for missing data, ions, nonpositive or
nonfinite T, T above the component's critical temperature, nonfinite/nonpositive
evaluated pressure, or evaluated pressure above the component's finite critical
pressure. A missing or nonfinite critical pressure also makes the result unavailable. The inverse
`getAntoineVaporTemperature(P)` returns NaN for missing data, nonpositive or
nonfinite P, and P above the critical pressure. A fitted correlation may have a
narrower range; rejected results are not clipped to Pc and admitted results are not a general
quality guarantee. Below the melting point a liquid correlation can describe a
metastable liquid, not solid sublimation.

#### Handling an absent saturation pressure in Java or Python

Call `component.getSaturationPressureResult(temperatureK)` when the reason for an
absent value affects the caller's decision. `result.getForm()` identifies the
equation selected from the component record. `result.getStatus()` reports the
first applicable outcome in the order below. Java and JPype callers can read
`result.getPressureBar().getAsDouble()` after checking
`result.getPressureBar().isPresent()`. For acetone at 298.15 K, the status is
`VALUE` and the returned pressure is approximately 0.306 bara.

| Status | Meaning |
| --- | --- |
| `INVALID_TEMPERATURE` | Temperature is nonfinite or at most zero K. |
| `ION` | The component is charged or explicitly marked as an ion. |
| `MISSING_CORRELATION` | The component has no available fit, including a missing label or an all-zero tuple. |
| `UNKNOWN_FORM` | The record has an unrecognized label and no dispatchable DIPPR exponent. |
| `INVALID_CRITICAL_DATA` | The critical temperature or pressure is nonfinite or nonpositive. |
| `ABOVE_CRITICAL_TEMPERATURE` | The component has a correlation and the requested temperature exceeds its critical temperature. |
| `NUMERICAL_FAILURE` | Evaluation in the admitted domain produced a nonfinite or nonpositive pressure, or a pressure above the critical pressure. |
| `VALUE` | The optional contains a finite, positive absolute pressure at or below the component's critical pressure. |

The original scalar pressure, derivative and inverse methods retain the historical
Wagner fallback for custom labels with a zero exponent. Use `loglog` to identify
an intentional Wagner record to the typed API. The old extended-table spelling
`log10` with zero exponent also follows the scalar fallback. A nonzero exponent
above the documented threshold still selects DIPPR unless the record is marked
unavailable or explicitly selects a base-ten form. The database does not supply
per-row fitted temperature limits through this API.

EOS saturation calculations and adsorption estimates already recognize NaN and
use their own initial guesses or estimation paths. Activity models requiring a
pure-liquid reference need actual vapor-pressure data or an appropriate Henry
reference; the `none` marker does not supply either. Selecting the extended
database synchronizes common neutral pure-component properties from the
standard table, including unavailable-data markers and corrected acetone
coefficients. Ion-specific extended properties remain separate.

**Acetone provenance:** the [NIST Chemistry WebBook](https://webbook.nist.gov/cgi/cbook.cgi?ID=C67641&Mask=4&Type=ANTOINE)
reports A = 4.42448, B = 1312.253, C = -32.445 for T in K and P in bar,
valid from 259.16 to 507.60 K, based on Ambrose, Sprake and Townsend (1974),
[DOI: 10.1016/0021-9614(74)90119-0](https://doi.org/10.1016/0021-9614(74)90119-0).
The database stores C = 240.705 to match the existing `pow10` Celsius offset.
This gives approximately 0.306 bar at 298.15 K and 0.726 bar at 320 K; the
0.031 bar at 298.15 K quoted in issue #3771 is not the acetone reference value.
The three numerical coefficients are attributed reference data; no external
software or compiled database has been imported.

### Ideal Gas Heat Capacity

Polynomial coefficients for ideal gas heat capacity: $C_p^{ig} = A + BT + CT^2 + DT^3 + ET^4$

| Column | Description | Unit |
|--------|-------------|------|
| `CPA` | Coefficient A | J/(mol·K) |
| `CPB` | Coefficient B | J/(mol·K²) |
| `CPC` | Coefficient C | J/(mol·K³) |
| `CPD` | Coefficient D | J/(mol·K⁴) |
| `CPE` | Coefficient E | J/(mol·K⁵) |
| `CPsolid1-5` | Solid phase Cp coefficients | J/(mol·K) |
| `CPliquid1-5` | Liquid phase Cp coefficients | J/(mol·K) |

**Usage:** Enthalpy, entropy, and Gibbs energy departure functions for all EoS models.

#### High-temperature combustion gases

The standard database rows for nitrogen, oxygen, carbon dioxide and water use the
stored polynomial through 800 K. Above 800 K, `Component.getCp0(T)` uses the
gas-phase Shomate coefficients in the NIST Chemistry WebBook, SRD 69
(Chase, NIST-JANAF Thermochemical Tables, 1998).

| Species and source | Shomate switch (K) | Cp at 1500 K | Cp at 2000 K | Cp at 2500 K |
|---|---:|---:|---:|---:|
| [N₂](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7727379&Mask=1) | 2000 | 34.85 | 35.98 | 36.62 |
| [O₂](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7782447&Mask=1) | 2000 | 36.55 | 37.75 | 38.85 |
| [CO₂](https://webbook.nist.gov/cgi/cbook.cgi?ID=C124389&Mask=1) | 1200 | 58.40 | 60.34 | 61.47 |
| [H₂O](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7732185&Mask=1) | 1700 | 47.11 | 51.20 | 53.89 |

All Cp values are in J/(mol K). For t = T/1000, the reference function is
`A + B*t + C*t² + D*t³ + E/t²`. To keep Cp continuous, NeqSim adds the mismatch
at 800 K and reduces that correction linearly to zero at 1000 K. At the tabulated
switch it removes the small mismatch between the fits in the same way over 100 K.
The analytical integrals of Cp and Cp/T include both corrections. They preserve
the sensible enthalpy and entropy references and any formation enthalpy offset.

Changing any of the five Cp coefficients selects the supplied polynomial instead.
The raw coefficients alone do not describe the high-temperature branch. Above
6000 K the model holds Cp at its last value for numerical continuation only.
The fit describes intact ideal-gas molecules. It does not model dissociation or
validate a combustion process, flame temperature or turbine performance.

#### Copied ideal-gas heat capacities (issue #5313)

The [reference inventory](data/copied_cp_references.csv) identifies the 34 neutral
component rows corrected in both tables. Each row gives the CAS number, source,
fit interval in kelvin and three source values in J/(mol·K). The maximum relative
residual measures how closely the stored polynomial represents its source.
Experimental uncertainty and uncertainty in predictive methods are additional.

| Inventory source | Basis for the coefficients |
|---|---|
| TRC | Frenkel, Kabo, Marsh, Roganov and Wilhoit, *Thermodynamics of Organic Compounds in the Gas State* (1994). Evaluate the CAS-specific TRC correlation distributed in `chemicals` 1.5.2 within its stated temperature range. |
| NIST-JANAF Shomate | Gas-phase Shomate correlations from Chase (1998) for [sulfuric acid](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7664939&Mask=1) and [nitrous acid](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7782776&Mask=1). |
| Eisenbach EOS | Ideal part of the [propylene glycol EOS](https://doi.org/10.1063/5.0050021), evaluated as `CP0MOLAR` in CoolProp 8.1.0. The 250–1000 K fit follows the ideal-gas curve shown in the paper. Above 680 K it extends past the stated range of the full EOS. |
| Klippenstein NASA7 | Low-temperature `NH2OH` polynomial attributed to Klippenstein et al. (2011) in the [Alzueta thermodynamic data](https://github.com/Cantera/cantera-example-data/blob/main/ammonia-CO-H2-Alzueta-2023.yaml). Multiply the first five dimensionless coefficients by the molar gas constant. |
| Kuznetsov-Frolov | [Equation (5) and Table 1](https://doi.org/10.3390/en14092641). For carbon number *n*, add *(n − 5)* tabulated methylene increments to the pentane value at each of the eight temperatures, then convert cal to J using 4.184. These are homologous-series estimates for C21–C24, C28 and C29. |
| Joback-Reid | [Published group increments](https://doi.org/10.1080/00986448708960487) for three methyl, three ring CH and three ring CH₂ groups. This estimate represents 1,2,4-trimethylcyclohexane without resolving stereoisomers. |
| Irikura Table 3 | Six nonzero-temperature ideal-gas heat capacities of molecular ammonium nitrate in [Irikura (2010)](https://tsapps.nist.gov/publication/get_pdf.cfm?pub_id=905920). The quadratic is qualified from 100 to 500 K. |
| Elm RRHO | Calculated ideal-gas heat capacity of the intact neutral 1:1 ammonia–sulfuric acid cluster using the 27 harmonic wavenumbers from the [Clusteromics I DFT record](https://github.com/elmjonas/ACDB/blob/3fc700d0132009811f17a9616809733a28cbd6e2/Articles/clusteromics_I_sa_multibase/DFT/1sa1am/pre-database.pkl). Add the harmonic-oscillator mode contributions to 4R for translation and rigid rotation. This is a molecular estimate. Dissociation requires a separate equilibrium calculation. |

The fitted polynomials minimize squared relative error. Continuous reference
functions use 161 equally spaced temperatures including both endpoints, with
residuals checked at 1601 temperatures. Tabulated sources use their original
temperature points. The NASA7 and Joback coefficients are direct conversions.
The fit intervals apply to each polynomial individually. NeqSim evaluates the
stored coefficients without enforcing these limits.

#### Components that had no heat capacity (NeqSim-Colab issue 843)

**Five zeros mean "no data".** Only the residual part of the equation of state is then left, and all duties with the
component are too low. Up to 3.32.0, 38 neutral rows had zeros, among them MDEA, MEA, DEA, piperazine, COS and SF6, and
3-methylpentane (`3-m-C5`) had coefficients in calories. Heating 100 t/h of water with 50 weight % MDEA from 50 to
110 °C with CPA gave 4,461 kW, and now gives 5,769 kW.

| Components | Source | Range of the source (K) | Largest error of the fit |
|---|---|---|---:|
| COS, H2O2 | NIST-JANAF tables | COS 150-1500, H2O2 200-1500 | 2.6 % |
| SF6 | NIST-JANAF tables | 200-2000 | 3.1 % |
| `3-m-C5`, `3-M-C6`, `3-E-C6`, `11-DM-cy-C5`, `234-TM-C5`, `3-M-C8`, `2.2-DM-C7`, `2.6-DM-C7`, `o-E-toluene`, `nC5-Benzene` to `nC10-Benzene`, `nC10-cy-C5`, `nC12-cy-C5`, `nC14-cy-C5` | TRC tables (Frenkel et al., 1994) | 200-1500 (`11-DM-cy-C5` from 298) | 3.3 % |
| `nC17-cy-C5` | `nC14-cy-C5` plus three CH2 groups, from the difference between `nC14-cy-C5` and `nC12-cy-C5` | - | estimate |
| MEA, DEA | Ideal gas part of the REFPROP equations of state. Joback, scaled to meet them, above 674 K (MEA) and 739 K (DEA) | 284 and 302 to 1500 | 1.5 % |
| MDEA, `Piperazine`, `i-p-cy-C5`, `1.cis-2.trans-4-TMcyC5`, `1.1.3-TM-cy-C6`, `1.2.3-TMcyC6`, `cy-C9`, `2-E-p-xylene`, `3-M-4.4-DE-heptane` | Joback group contribution | - | **estimate** |
| `methanolPVTsim`, `ethanolPVTsim`, `propanePVTsim`, `nbutanePVTsim`, `MEGPVTsim18`, `MEGPVTsim19` | Same values as the component they copy | - | - |

The tables were read with the Python packages `chemicals` 1.5.2 and `thermo`. Joback is 3 to 7 % low at 25 °C for
cyclooctane and cycloheptane, so expect a similar error for `cy-C9`.

The ions of the four amines have the coefficients of the amine itself. An ion has no ideal gas, but the reaction then
keeps the same heat at all temperatures. With zero for the ion only, each mole of MDEA that takes up a proton at 110 °C
would lose 19 kJ of sensible heat. The other ions and the salts still have zeros.

The solid acid `NH2SO3H` has no value. `ProcessValidator` and the MCP tools `runFlash` and `runProcess` give a warning
(`MISSING_HEAT_CAPACITY`) for a neutral component without heat capacity. `IdealGasHeatCapacityDataTest` stops new
rows with five zeros. Calculated liquid heat capacity at 40 °C and 5 bara, in kJ/(kg K):

| Liquid | Model | Up to 3.32.0 | Now | Measured |
|---|---|---:|---:|---:|
| MDEA | CPA | 0.88 | 2.31 | 2.34 |
| MEA | CPA | 1.74 | 2.83 | 2.77 |
| DEA | SRK | 0.80 | 2.51 | 2.51 |
| DEA | CPA | error | 2.43 | 2.51 |
| Water/MDEA/piperazine 0.90/0.08/0.02 (mole), 30 °C | CPA | 2.77 | 3.32 | 3.46 |

The measured values are from Mundhwa and Henni (2007, MDEA), Zábranský et al. (MEA and DEA, as given by the
package `thermo`) and [NIST ThermoML](https://trc.nist.gov/ThermoML/10.1016/j.jct.2009.07.005.html) (the blend).

#### Repaired water Cp placeholders (issue #4049)

The 130 non-water hydrocarbon rows in `COMP.csv` that previously contained
water's exact five ideal-gas Cp coefficients now have component-specific
polynomials. The 121 corresponding rows present in `COMP_EXT.csv.gz` have the same
replacement. Other shared neutral pure-component fields have likewise been
aligned between the two stored tables; their row IDs remain independent.
Water's own coefficients are retained. The full list of Cp names,
CAS numbers, structure-group counts, method, and predicted values at 298.15 and
500 K is in [the Cp replacement inventory](data/water_cp_replacements.csv).
The migration can be checked with
`uv run --project devtools --locked devtools/repair_water_cp_placeholders.py --check`.

For 1,2,4-trimethylbenzene, `CPA`–`CPE` are a quartic least-squares fit to
[NIST Chemistry WebBook gas-phase Cp data for CAS 95-63-6](https://webbook.nist.gov/cgi/cbook.cgi?ID=C95636&Mask=1)
over 273.15–1000 K (maximum error at the ten tabulated points: 0.365
J/(mol K)). The remaining 129 estimates use the [Joback–Reid group-contribution
method](https://doi.org/10.1080/00986448708960487) for ideal-gas Cp:

$$C_p^{ig}(T)=(\sum n_i a_i-37.93)+(\sum n_i b_i+0.210)T+(\sum n_i c_i-3.91\times10^{-4})T^2+(\sum n_i d_i+2.06\times10^{-7})T^3$$

The Joback–Reid values are **estimates**, not measured component correlations;
isomers with the same first-order group counts receive the same estimate. The
structure decomposition checks each row's carbon/hydrogen count against its
formula, and the resulting Cp is positive at 250, 298.15, 500, 800, and
1000 K. Use 250–1000 K as the documented screening interval for these
estimates; validate individual compounds against experimental data for
engineering caloric work. The NIST fit has direct supporting data only over
273.15–1000 K.

Independent points illustrate the estimation error: the method gives
104.85 and 189.59 J/(mol K) for cyclohexane at 298.15 and 500 K, compared
with [NIST's 105.3 and 188.68](https://webbook.nist.gov/cgi/cbook.cgi?ID=C110827&Mask=1);
for trans-2-pentene it gives 105.91 and 162.54 against
[108.9 and 162.0](https://webbook.nist.gov/cgi/cbook.cgi?ID=C646048&Mask=1E9F).
These comparisons validate scale and trend, not a universal error bound for
all 129 hydrocarbons.

The extended database includes many other `GEN` rows absent from the standard
table. Their Cp provenance has not been established by this shared-component
repair; a matching water polynomial in such a row must not be interpreted as
measured data. Ion-specific extended properties are intentionally exempt from
the neutral-component synchronization.

### Liquid Phase Properties

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `LIQDENS` | Liquid density at standard conditions | g/cm³ | Density correlations |
| `RACKETZ` | Rackett compressibility factor | - | Rackett liquid density: $V = V_c Z_{RA}^{[1+(1-T_r)^{2/7}]}$ |
| `racketZCPA` | Rackett Z for CPA model | - | CPA volume correction |
| `volcorrSRK_T` | SRK volume translation | - | Péneloux correction: $V_{corr} = V_{EoS} - c$ |
| `volcorrCPA_T` | CPA volume translation | - | CPA Péneloux correction |
| `STDDENS` | Standard density | g/cm³ | Reference conditions |
| `LIQUIDDENSITYCOEFS1-5` | Liquid density correlation coefficients | - | Temperature-dependent density |

**Zero in `RACKETZ` means "calculate it".** The SRK and PR volume shifts then use
$Z_{RA} = 0.29056 - 0.08775\,\omega$. Never copy the value of another component. Up to 3.32.0, 130 branched,
cyclic and unsaturated hydrocarbons had the value of water, 0.2357. Their SRK liquid density was 5 to 30 % too high, on
average 15 %. With zero the average deviation is 3.7 %. In the extended database, rows with the value
of water are read as zero, together with their alpha function parameters.

### Transport Properties

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `DIPOLEMOMENT` | Dipole moment | Debye | Polar term in the Chung and friction theory methods |
| `VISCFACT` | Viscosity correction factor (Chung association factor, 0.076 for water) | - | Hydrogen bonding term in the same methods |
| `LIQVISCMODEL` | Liquid viscosity model type | - | Model selection (1-4) |
| `LIQVISC1-4` | Liquid viscosity parameters | - | Model 2 uses $A+B/T$ and model 3 uses $A+B/T+CT+DT^2$ for the natural log of viscosity in mPa·s, with $T$ in kelvin |
| `LIQUIDCONDUCTIVITY1-3` | Liquid thermal conductivity | - | $k = A + BT + CT^2$ |
| `PARACHOR` | Parachor | - | Surface tension: $\sigma^{1/4} = P[\rho_L - \rho_V]$ |
| `PARACHOR_CPA` | Parachor for CPA model | - | CPA surface tension |
| `criticalViscosity` | Critical viscosity | Pa·s | Transport correlations |

The conventional `PARACHOR` unit used by the Macleod–Sugden implementation is
`(mN/m)^(1/4)·cm³/mol` with molar densities in mol/cm³. The API returns N/m.
For the eight compounds below, the table values are rounded effective
parachors calculated as `(1000 σ)^(1/4) / (10⁻⁶ (ρL − ρV))`, with reference
surface tension σ in N/m and saturated molar densities in mol/m³ at
`T = 0.70 Tc` from CoolProp 8.1.0 (revision `4e19537788421`).
The surface-tension correlations are from Mulero, Cachadiña and Parra (2012),
[doi:10.1063/1.4768782](https://doi.org/10.1063/1.4768782).
The regression checks the SRK result at a separate point, `T = 0.75 Tc`.

| Database name | Reference fluid | Parachor |
|---|---|---:|
| hydrogen | Hydrogen | 34.07 |
| argon | Argon | 54.07 |
| oxygen | Oxygen | 53.66 |
| CO | CarbonMonoxide | 62.84 |
| ethylene | Ethylene | 100.22 |
| propene | Propylene | 140.43 |
| 1-butene | 1-Butene | 179.78 |
| toluene | Toluene | 243.15 |

These are single-temperature pure-fluid estimates. The density model affects
predicted surface tension, especially near the critical point. Mixture
accuracy, other component rows, and the separate CPA column require their
own qualification.

**Branched, cyclic and unsaturated hydrocarbons.** Up to 3.32.0, 130 of them, from
1-pentene to biphenyl, had the parachor of water (52.9), and their surface tension was 80 to
1,600 times too low. Both parachor columns now hold an estimate from the group contributions
of Quayle, as tabulated by Poling, Prausnitz and O'Connell, *The Properties of Gases and Liquids*:

`P = 9.0 C + 15.5 H + double bonds + triple bonds + rings`

| Group | Contribution |
|---|---:|
| Double bond at the end of the chain, or in a ring | 19.1 |
| Double bond in position 2 | 17.7 |
| Double bond in position 3 or higher | 16.3 |
| Triple bond | 40.6 |
| Ring with five / six carbon atoms | 3.0 / 0.8 |

Example: 1,2,4-trimethylbenzene, C9H12, with three double bonds and one ring of six gives
81 + 186 + 57.3 + 0.8 = 325.1. Branching is not corrected for. For 19 of the 130 with measured
surface tension at 25 °C, SRK gives from 30 % below to 43 % above the measured value, and
12 of the 19 are within 20 %. Most of the error comes from the calculated density, because the
surface tension goes with its fourth power. SRK-CPA has no volume shift for these
components, so its density and surface tension are lower.

**Zero in `DIPOLEMOMENT` means "not polar" or "no value known".** The polar term is
$0.059\,\mu_r^4$ with $\mu_r = 131.3\,\mu / \sqrt{V_c T_c}$. For hydrocarbons with six or more carbon atoms it is
below 0.3 % of the viscosity for a dipole moment up to 0.8 debye, so zero is safe for them. For a
small molecule with a low critical temperature the term is large: with the 1.8 debye of water,
helium got a thermal conductivity 1,100 times too high.

Never copy these two values from another component. Up to 3.32.0, 161 rows held the dipole
moment of water: helium, neon, para- and ortho-hydrogen, and hydrocarbons. They are now zero,
except m-xylene (0.30), o-xylene (0.63) and 2-ethyltoluene (0.56), which use the values that the extended
database has for them. `TransportParameterDatabaseTest` stops such copies. In the extended database, rows
that hold both values of water are read as zero. Hydrogen and 74 other rows of non-associating
components still have `VISCFACT` 0.076, which adds up to 8 % to these two methods.

| Component | Column | Up to 3.32.0 | Now | Source |
|---|---|---:|---:|---|
| Helium | `CRITVOL` | 65.0 | 57.5 | CoolProp |
| Neon | `CRITVOL` | 25.0 | 41.5 | CoolProp |
| Neon | `ACSFACT` | -0.376 | -0.0355 | CoolProp. SRK gave 3.3 bara at the normal boiling point, now 1.0 bara |
| Neon | `CPA` | 0 | 20.786 | 2.5 R for a monatomic gas. With zero, heating neon gas had no effect on the ideal-gas enthalpy |

### Equation of State Parameters

#### Attractive Term Parameters

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `PVMODEL` | PV model type | - | `Classic` for standard EoS |
| `MC1`, `MC2`, `MC3` | Mathias-Copeman parameters (SRK) | - | Enhanced alpha function |
| `MCPR1`, `MCPR2`, `MCPR3` | Mathias-Copeman parameters (PR) | - | PR alpha function |
| `TwuCoon1-3` | Twu-Coon alpha function parameters | - | Twu-Coon attractive term |
| `SCHWARTZENTRUBER1-3` | Schwartzentruber parameters | - | Schwartzentruber EoS |
| `MC1Solid-MC3Solid` | Solid phase Mathias-Copeman | - | Solid fugacity |

**Zero means "no fitted values".** With zero in `MC1-3` or `TwuCoon1-3`, `SystemSrkMathiasCopeman` and
`SystemSrkTwuCoonParamEos` use the ordinary SRK alpha function of the acentric factor. The 130 hydrocarbons
that held the values of water have zero now.

**Mathias-Copeman alpha function:**
$$\alpha = [1 + c_1(1-\sqrt{T_r}) + c_2(1-\sqrt{T_r})^2 + c_3(1-\sqrt{T_r})^3]^2$$

#### Lennard-Jones Parameters

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `LJDIAMETER` | LJ molecular diameter | Å | Gas viscosity, diffusion |
| `LJEPS` | LJ energy parameter | K | ε/k_B |
| `SphericalCoreRadius` | Hard-core radius | - | LJ potential |
| `LJDIAMETERHYDRATE` | LJ diameter for hydrates | Å | Hydrate equilibrium |
| `LJEPSHYDRATE` | LJ energy for hydrates | K | Hydrate cage interaction |

### Association Parameters (CPA/SAFT)

Parameters for Cubic-Plus-Association (CPA) and PC-SAFT models.

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `associationsites` | Number of association sites | - | 0, 1, 2, 3, or 4 |
| `associationscheme` | Association scheme | - | `0`, `1A`, `2A`, `2B`, `3B`, `4C`, `4P`, `4N` |
| `associationenergy` | Association energy (ε^AB) | J/mol | CPA association term |
| `associationboundingvolume_SRK` | Association volume (β) for SRK-CPA | - | SRK-CPA |
| `associationboundingvolume_PR` | Association volume (β) for PR-CPA | - | PR-CPA |
| `aCPA_SRK` | CPA a parameter (SRK base) | 10⁻⁵ Pa·m⁶/mol² | SRK-CPA |
| `bCPA_SRK` | CPA b parameter (SRK base) | 10⁻⁵ m³/mol | SRK-CPA |
| `mCPA_SRK` | CPA m parameter (SRK base) | - | SRK-CPA |
| `aCPA_PR` | CPA a parameter (PR base) | 10⁻⁵ Pa·m⁶/mol² | PR-CPA |
| `bCPA_PR` | CPA b parameter (PR base) | 10⁻⁵ m³/mol | PR-CPA |
| `mCPA_PR` | CPA m parameter (PR base) | - | PR-CPA |

**Zero means "use the ordinary cubic parameters".** When `aCPA_SRK` is zero, SRK-CPA
calculates a, b and m from the critical temperature, critical pressure and acentric factor,
as SRK does. PR-CPA does the same with `aCPA_PR`. This is right for a component that does
not form hydrogen bonds, and it is what methane, CO2 and nC20 use. Set `associationsites`
to zero too, or give the sites a scheme from the list below: sites without a scheme stop
the calculation.

Never copy CPA values from another component. Up to 3.32.0, 178 rows held the values of
water, propylbenzene, H2S, formic acid or acetic acid. The vapour pressure was from 14 times
too low to 720 times too high. `CpaParameterDatabaseTest` now stops such copies. In the
extended database, rows with the values of water are read as zero.

| Components | CPA parameters in the database |
|------------|--------------------------------|
| Water, methanol, ethanol, 1-propanol, i-propanol, MEG, DEG, TEG, PG, glycerol | Own values with association sites |
| H2S, benzene, toluene, m- and p-xylene | Own values, with sites for solvation in water |
| Propane to nC13 with i-butane, c-hexane, ethylbenzene, propylbenzene | Own values without sites |
| Ammonia | The row is a copy of methanol. `ComponentSrkCPAs` replaces it with a published set; PR-CPA does not |
| Acetone, MEA, DEA | Own values with association sites, fitted after 3.32.0, see below |
| Acetic and formic acid | Zero. The boiling point is right, but hydrogen bonding is left out: the liquid density is 30 to 55 % too low, and too much acid goes to a gas above water |
| NO, SO3, HCN, CS2, CH2O, N2H4, `C2H4O` (ethylene oxide), `C2H4` | Zero. Up to 3.32.0 these rows had the critical temperature and the CPA parameters of acetic acid, see below |
| N2O3, N2O5, HNO2, NH2OH, S, NH4NO3, NH4HSO4 | Not reliable with any equation of state. The rows still have the critical temperature of acetic acid, and no value was found that also gives the right boiling point |

In PR-CPA, the alcohols and ammonia share one set of values, and MEG and PG
another. Acetone, MEA and DEA use the ordinary PR parameters there, without hydrogen bonds. Use SRK-CPA for these components.

**Critical temperatures corrected after 3.32.0.** Eight small molecules had 592 K, the critical
temperature of acetic acid (NO had 631 K). The critical pressure and acentric factor in the same rows were right.
The table gives the new value and the calculated SRK vapour pressure at the normal boiling point, where 1.013 bara is
right. SRK-CPA now gives the same.

| Component | Tc, K | Vapour pressure before, bara | Now, bara |
|-----------|------:|-----------------------------:|----------:|
| NO | 180.0 | no solution | 1.02 |
| SO3 | 491.0 | 0.08 | 1.23 |
| HCN | 456.8 | 0.02 | 0.95 |
| CS2 | 552.0 | 0.43 | 0.96 |
| CH2O | 408.0 | 0.004 | 1.07 |
| N2H4 | 653.0 | 3.21 | 0.95 |
| C2H4O | 468.92 | 0.04 | 0.99 |
| C2H4 | 282.35 | 0.0001 | 1.00 |

The values are from Mathews (1972), [doi:10.1021/cr60275a004](https://doi.org/10.1021/cr60275a004) for NO, SO3, HCN, CS2
and N2H4, from the PSRK parameter table for CH2O, and from the reference equations of state in CoolProp for ethylene oxide
and ethylene. The liquid density of HCN and CH2O is 20 to 30 % too low with SRK, as is usual for strongly polar molecules.
MCP component lookup and validation now accept all eight corrected database names, including `NO`,
`HCN` and `C2H4`. Names with uncorrected placeholder critical data remain excluded.
Catalog availability is not a qualification of binary interaction parameters or other properties.

**Acetone, MEA and DEA corrected after 3.32.0.** Up to 3.32.0, acetone had the acentric factor of methanol and a CPA set
close to that of methanol, MEA had the CPA set of the much larger MDEA, and DEA had the critical data of ethanol. SRK gave
DEA a vapour pressure of 0.29 bara at 50 °C, where 0.000013 bara is right, and CPA with DEA stopped with an error.

| Component | Tc, K | Pc, bar | Acentric factor | a, b and m of SRK-CPA | Energy, J/mol, and volume | Sites |
|-----------|------:|--------:|----------------:|-----------------------|---------------------------|-------|
| Acetone | 508.1 | 46.92 | 0.3071 | 122744.5, 6.27053, 0.75098 | 8000, 0.1 | 2B |
| MEA | 638.0 (not changed) | 68.7 (not changed) | 0.7966 (not changed) | 51526.2, 5.36416, 2.33308 | 13290.8, 0.125344 | 4C |
| DEA | 736.6 | 42.7 | 0.953 | 47466.95, 8.424394, 3.230387 | 24892.28, 0.03644642 | 4C |

These CPA parameters were fitted for NeqSim. The acetone and MEA fits use reference EOS vapour pressure and
saturated liquid density from the Python package `thermo` at 260–460 K and 300–540 K respectively.
Acetone site energy and volume were fixed. Liquid heat capacity at 40 °C was excluded for both fluids.

For DEA, the SRK Mathias-Copeman coefficients (MC1–MC3) and the five 4C CPA parameters were fitted separately.
Both fits use reference pressures at 323.15, 400 and 541.23 K and liquid heat capacity at 313.15 K
(2.51 kJ/(kg K)). CPA also uses the three liquid densities in `CpaParameterDatabaseTest`.
The ideal gas polynomial is unchanged. The heat capacity check measures fit quality.
At six other temperatures from 470 to 570 K the largest absolute pressure deviations from the
[NIST Antoine correlation](https://webbook.nist.gov/cgi/cbook.cgi?ID=C111422&Mask=4) are 1.72% for SRK
and 2.12% for CPA. Aqueous caloric properties and extrapolation remain unqualified.

`INTER.csv` has these interaction parameters with water for SRK-CPA:

| Pair | Value | Adjusted to | Quality |
|------|------:|-------------|---------|
| MEA-water | -0.22 | Total pressures of [Belabbaci et al. (2009)](https://doi.org/10.1021/je800530u), 10 to 70 °C | Within 8 % up to 0.38 mole fraction MEA, 10 to 42 % too high above that |
| Acetone-water | -0.14 | Modified UNIFAC (Dortmund), not measurements | Pressure within 12 % at 25 to 100 °C |
| DEA-water | -0.12 | Modified UNIFAC (Dortmund), not measurements | **Estimate.** Pressure within 11 % up to 0.2 mole fraction DEA, up to 47 % off above that |

MEA in the gas above its solution in water was compared with 15 points of
[Kim et al. (2008)](https://doi.org/10.1021/je800290k) at 60 to 100 °C that were not used in the fit. It is 35 % too high on
average, and was 14 times too low before. The other pairs with DEA, such as DEA-CO2, still have a value of 1 in `INTER.csv`,
which removes the attraction between the two. SRK and PR have it for DEA-water too, so use SRK-CPA for that mixture.

#### PC-SAFT Parameters

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `mSAFT` | Number of segments | - | Chain length |
| `sigmaSAFT` | Segment diameter | Å | Hard-sphere term |
| `epsikSAFT` | Segment energy | K | ε/k_B |
| `associationboundingvolume_PCSAFT` | Association volume | - | PC-SAFT association |
| `associationenergy_PCSAFT` | Association energy | J/mol | PC-SAFT association (`SystemPCSAFTa`) |

Zero in `mSAFT`, `sigmaSAFT` and `epsikSAFT` means that the database has no PC-SAFT
parameters for the component. `SystemPCSAFT`, `SystemPCSAFTa` and `SystemSAFTVRMie`
(which uses these columns when it has no values of its own) then stop with an
`IllegalStateException` that names the component, also when it is only a small part of
a mixture. A component with zero moles is allowed. About 85 components have
parameters: n-alkanes to nC24 except nC21, common branched alkanes, naphthenes,
olefins and aromatics, light gases, CO2, water, alcohols, glycols and amines. Most
hydrocarbon and gas values are from Gross and Sadowski (2001). Components that exist
only in the extended database have none.

**Hydrogen bonding in PC-SAFT.** `associationsites` and `associationscheme` are shared with CPA. For water, CPA uses four
sites (4C), but the PC-SAFT parameters are made for two (2B), so `SystemPCSAFTa` uses two. The table shows the sets and the
vapour pressure they give:

| Component | Sites | Source of the association parameters | Calculated / measured vapour pressure |
|-----------|-------|--------------------------------------|---------------------------------------|
| Water | 2B | Gross and Sadowski (2002) | 1.04 at 300 K, and 1.00 to 1.01 from 350 to 453 K |
| Methanol | 2B | Gross and Sadowski (2002) | 0.97 at the normal boiling point |
| Ethanol | 2B | Gross and Sadowski (2002) | 0.99 at the normal boiling point |
| 1-propanol, `i-propanol` | 2B | Gross and Sadowski (2002) | 1.00 at the normal boiling points |
| Ammonia, MEG, TEG | 2B, 4C, 4C | not documented | 0.10 for ammonia at 300 K, 0.18 for MEG at 470 K. Do not use |
| MEA, DEA, acetone | 4C, 4C, none in effect | not documented | 0.51 for MEA at 400 K, 7.2 for DEA at 470 K, 2.4 for acetone at 329 K. Do not use, take SRK-CPA |

The liquid density of water is 8 % too low with this set (922 against 997 kg/m³ at 25 °C). That is a known weakness of it. Use CPA when the density
of water matters.

To use another component, set published values in every phase before the first
calculation. Give the diameter in metres:

```java
for (int i = 0; i < fluid.getMaxNumberOfPhases(); i++) {
  fluid.getPhase(i).getComponent("cumene").setmSAFTi(3.25816);
  fluid.getPhase(i).getComponent("cumene").setSigmaSAFTi(3.88643e-10);
  fluid.getPhase(i).getComponent("cumene").setEpsikSAFT(287.706);
}
```

These values for cumene are from Esper et al. (2023), *Ind. Eng. Chem. Res.* 62,
15300. `PcSaftParameterDatabaseTest` runs this case and gets a liquid density within
3 % of 858 kg/m³ at 25 °C.

**Association schemes:**
| Scheme | Sites | Example Molecules |
|--------|-------|-------------------|
| `0` | 0 | Non-associating (hydrocarbons) |
| `1A` | 1 | HCl, aromatic compounds |
| `2A` | 2 | CO₂ (electron donor/acceptor) |
| `2B` | 2 | Alcohols (1 proton donor, 1 acceptor) |
| `3B` | 3 | Amines |
| `4C` | 4 | Water, glycols (2 donors, 2 acceptors) |
| `4P` | 4 | Generic positive-selector topology; no standard COMP assignment |
| `4N` | 4 | Generic negative-selector topology; no standard COMP assignment |

The `4P` and `4N` labels are explicit association-site selector topologies.
Their P/N signs are not electrical charges: like signs do not associate and opposite
signs do. They are infrastructure only; no standard component row, parameter,
default, or model qualification is introduced by supporting the labels.

The generic topology has an independent, permissively licensed implementation basis:
[Clapeyron.jl at commit `c8b2b3f`](https://github.com/ClapeyronThermo/Clapeyron.jl/tree/c8b2b3f860c3f80b858d90416a043c55cd109185)
stores arbitrary association-site labels and integer multiplicities in
[`SiteParam.jl`](https://github.com/ClapeyronThermo/Clapeyron.jl/blob/c8b2b3f860c3f80b858d90416a043c55cd109185/src/database/params/SiteParam.jl).
Its MIT-licensed ePC-SAFT database also contains multi-site, single-polarity ion
examples. This evidence supports the generic representation only; it is not a source
for NeqSim KCl parameters or a KCl/hydrate qualification.

### Hydrate Parameters

Parameters for gas hydrate equilibrium calculations.

The cubic columns below describe sI and sII. For sH, the three-cage model uses dedicated
methane helper and large-cage promoter constants. Fitted values, component names,
independent pressure errors and the reproduction command are in the
[structure-H qualification guide](./structure_h_parameter_qualification.md).
The same guide records the separate halogenated-promoter system correlations.

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `HydrateFormer` | Hydrate-forming capability | - | `yes` or `no` |
| `HydrateA1Small`, `HydrateB1Small` | Type I small cage (512) | - | Langmuir constants |
| `HydrateA1Large`, `HydrateB1Large` | Type I large cage (51262) | - | Langmuir constants |
| `HydrateA2Small`, `HydrateB2Small` | Type II small cage (512) | - | Langmuir constants |
| `HydrateA2Large`, `HydrateB2Large` | Type II large cage (51264) | - | Langmuir constants |
| `A1_smallGF-B2_largeGF` | Graffis parameters | - | Alternative parameterization |
| `SphericalCoreRadiusHYDRATE` | Core radius for hydrates | - | Cavity occupation |

### Thermodynamic Reference Data

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `Href` | Separate legacy reference metadata | J/mol | Not the formation enthalpy used by `getHID` |
| `GIBBSENERGYOFFORMATION` | Gibbs energy of formation | J/mol | Chemical equilibrium |
| `ENTHALPYOFFORMATION` | Standard ideal-gas enthalpy of formation at 298.15 K for reviewed neutral species | J/mol | Reaction thermodynamics and optional formation-referenced stream enthalpy |
| `FORMATIONENTHALPYSOURCE` | Provenance of a reviewed gas-phase formation enthalpy; blank means unavailable | - | Enables explicit formation-reference calculations; zero values require provenance too |
| `ABSOLUTEENTROPY` | Absolute entropy | J/(mol·K) | Entropy calculations |
| `HEATOFFUSION` | Heat of fusion | J/mol | Solid-liquid equilibrium |
| `Hsub` | Heat of sublimation | J/mol | Solid-vapor equilibrium |
| `TRIPLEPOINTTEMPERATURE` | Triple point temperature | K | Phase boundaries |
| `TRIPLEPOINTPRESSURE` | Triple point pressure | bar | Phase boundaries |
| `TRIPLEPOINTDENSITY` | Triple point density | kg/m³ | Reference state |
| `MELTINGPOINTTEMPERATURE` | Melting point | K | Solid calculations |

### Formation enthalpy availability and sources

`getHID(T)` retains the default sensible-enthalpy convention, zero at 273.15 K.
Enable `fluid.setUseIdealGasEnthalpyOfFormation(true)` to include
`ENTHALPYOFFORMATION` and integrate Cp from **298.15 K**, where the tabulated
formation enthalpy applies. See the [reference-state guide](reading_fluid_properties.md#formation-enthalpy-reference).
This does not use `Href`, which is separate legacy metadata.

The following gas-phase values have explicit provenance. Values are stored in
J/mol; the table displays kJ/mol. Each link points to the NIST Chemistry WebBook
entry (SRD 69). Chase values use the displayed Shomate `H` reference constant;
Cp continues to use NeqSim's existing polynomial, not the Shomate correlation.

| Component | Formation enthalpy at 298.15 K (kJ/mol) | Source |
|---|---:|---|
| acetic acid | -433 | [NIST average of eight gas values](https://webbook.nist.gov/cgi/cbook.cgi?ID=C64197&Mask=1) |
| formic acid | -378.600 | [Guthrie 1974](https://webbook.nist.gov/cgi/cbook.cgi?ID=C64186&Mask=1) |
| methane | -74.87310 | [Chase 1998](https://webbook.nist.gov/cgi/cbook.cgi?ID=C74828&Mask=1) |
| CO2 | -393.5224 | [Chase 1998](https://webbook.nist.gov/cgi/cbook.cgi?ID=C124389&Mask=1) |
| water (ideal gas) | -241.8264 | [Chase 1998](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7732185&Mask=1) |
| CO | -110.5271 | [Chase 1998](https://webbook.nist.gov/cgi/cbook.cgi?ID=C630080&Mask=1) |
| ammonia | -45.89806 | [Chase 1998](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7664417&Mask=1) |
| H2S | -20.600 | [CODATA 1984](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7783064&Mask=1) |
| ethane | -83.800 | [Pittam and Pilcher 1972](https://webbook.nist.gov/cgi/cbook.cgi?ID=C74840&Mask=1) |
| propane | -104.700 | [Pittam and Pilcher 1972](https://webbook.nist.gov/cgi/cbook.cgi?ID=C74986&Mask=1) |
| hydrogen | 0 | [Element standard state](https://webbook.nist.gov/cgi/cbook.cgi?ID=C1333740&Mask=1) |
| nitrogen | 0 | [Element standard state](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7727379&Mask=1) |
| oxygen | 0 | [Element standard state](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7782447&Mask=1) |
| helium | 0 | [Element standard state](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7440597&Mask=1) |
| argon | 0 | [Element standard state](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7440371&Mask=1) |

In particular, helium no longer carries the old -242000 J/mol placeholder.
The extended-database loader copies these reviewed **value/source pairs** from
`COMP.csv` into the loaded extended table. Other extended entries remain
unreviewed. The optional column is also preserved when adding missing standard
components. Older custom databases without the column continue to work in
legacy mode; they cannot silently opt into formation-based enthalpy.

#### Formic acid and missing Gibbs energies

For HCOOH(g) at 298.15 K, the [WebBook gas data](https://webbook.nist.gov/cgi/cbook.cgi?ID=C64186&Mask=1)
include the Guthrie formation enthalpy above and Millikan's entropy of 248.70 J/(mol K).
The stored Gibbs energy is a **derived estimate**. For formation from one mole each of
[graphite](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7782425&Mask=2),
[H2](https://webbook.nist.gov/cgi/cbook.cgi?ID=C1333740&Mask=1) and
[O2](https://webbook.nist.gov/cgi/cbook.cgi?Name=O2&cTG=on),
use ΔfS° ≈ 248.70 − 5.6 − 130.680 − 205.152 J/(mol K).
Then ΔfG° = ΔfH° − TΔfS° ≈ −351 kJ/mol. The rounding reflects the spread in
reported enthalpies and the precision of the entropy inputs. This is a gas reference,
independent of liquid association parameters.

Check `Double.isFinite(component.getIdealGasGibbsEnergyOfFormation())` before using
the result. An unassigned zero now gives NaN. The recognized elemental gases H2, N2,
O2, Cl2, Ar, Ne and He return zero by definition. The legacy reaction-potential accessor
`getGibbsEnergyOfFormation()` continues to return the database field.

#### Acetic acid gas reference

For CH3COOH(g), use the [NIST WebBook gas-phase data for CAS 64-19-7](https://webbook.nist.gov/cgi/cbook.cgi?ID=C64197&Mask=1).
At 298.15 K the average formation enthalpy is −433 ± 3 kJ/mol (eight values).
With the WebBook entropy of 282.84 J/(mol K) from Weltner (1955) and the
elemental entropies linked above, the formation reaction is
2 C(graphite) + 2 H2(g) + O2(g) → CH3COOH(g). The entropy change is
282.84 − 2 × 5.6 − 2 × 130.680 − 205.152 = −194.872 J/(mol K).
The **derived** Gibbs energy is approximately −375 kJ/mol. The rounding allows for
the enthalpy uncertainty and variation among published third-law entropies.
The database stores the gas monomer reference. Liquid, associated vapor and
aqueous acetate calculations require their own phase and speciation models.

The previous zero Cp coefficients gave zero ideal-gas enthalpy change on heating.
Both sensible and formation-based enthalpies now integrate a cubic fitted to
Chao (1986) gas Cp data in the same WebBook entry. Use it over **273.15–1500 K**.
For reproducibility, set x = (T − 298.15 K) / 1000 K and fit Cp − 63.44 J/(mol K)
by unweighted least squares on x, x² and x³ at 273.15, 400, 600, 700, 800, 900,
1100, 1200, 1300 and 1500 K. This fixes Cp at 298.15 K by construction.
The expanded coefficients in `COMP.csv` take T in kelvin. The largest absolute
error is 0.31 J/(mol K) over all 15 points and below 0.04 J/(mol K) at the
four held-out temperatures (300, 500, 1000 and 1400 K). These checks measure
agreement with the tabulation, not experimental uncertainty. Heating the ideal
gas from 298.15 to 650 K adds 31.47 kJ/mol under either reference convention.
No CPA association parameters change.

#### Components without reviewed provenance

Blank provenance means the gas-phase reference is unreviewed. Supply
a finite value with `setIdealGasEnthalpyOfFormation(value)` on each phase's
component before enabling the system option, or add a sourced database entry.
The setter marks the value as `user-supplied`. Aqueous ionic formation properties
must not be interpreted as ideal-gas values and remain outside this option.
Generated TBP estimates and combined pseudo-component estimates retain their
legacy numeric values but have no reviewed provenance. Supply appropriate
formation data explicitly before using those fractions in this reference mode.

### Ionic and Electrolyte Parameters

| Column | Description | Unit | Model Usage |
|--------|-------------|------|-------------|
| `IONICCHARGE` | Ionic charge | - | Electrolyte models |
| `REFERENCESTATETYPE` | Reference state | - | `solvent` or `solute` |
| `DIELECTRICPARAMETER1-5` | Dielectric parameters | - | Electrolyte activity |
| `DeshMatIonicDiameter` | Debye-Hückel diameter | Å | Electrolyte models |
| `calcActivity` | Activity calculation flag | - | 0 or 1 |

#### Static relative permittivity of pure liquids

`Component.getDielectricConstant(T)` evaluates $A+B/T+CT+DT^2+ET^3$ with
temperature in kelvin. The six liquids below formerly shared a coefficient set
that gave 826,675 at 298.15 K. CRAFT-ε 1.0.0 with xTB 6.7.1 supplied a
structure-based check at that temperature. The database uses literature correlations so that the
existing property and its temperature derivatives follow the liquid data.
[CRAFT-ε paper](https://doi.org/10.1016/j.fluid.2026.114929) ·
[Reference implementation](https://github.com/simonmb/craft-epsilon)

| Component | Correlation range (K) | NeqSim at 298.15 K | CRAFT-ε at 298.15 K | Coefficient source |
|-----------|----------------------:|-------------------:|--------------------:|--------------------|
| acetone | 273–323 | 20.493 | 18.031 | CRC |
| 1-propanol | 193–493 | 20.524 | 17.116 | CRC |
| i-propanol | 193–493 | 19.264 | 16.951 | CRC |
| n-hexane | 223.15–298.15 | 1.8799 | 1.9373 | Mopsik, 1 atm |
| n-pentane | 223.15–303.15 | 1.8360 | 1.9040 | NBS Circular 514 |
| i-pentane | 143–293 | 1.8369 (extrapolated) | 1.8939 | CRC |

- For acetone, both propanols and i-pentane, the CRC polynomial in kelvin maps
  directly to NeqSim's constant, linear and quadratic terms. At 298.15 K, NPL
  reports 20.59 for acetone, 20.42 for propan-1-ol and 19.30 for propan-2-ol
  (double-Debye static limit). The i-pentane correlation gives 1.844 at
  293.15 K, compared with the NBS value of 1.843. The 298.15 K comparison is
  5.15 K above its published range.
  [CRC Handbook, 2014, tabulated coefficients and ranges](https://github.com/CalebBell/chemicals/blob/e79047588b30cfabc564c79fb26d760c746877d7/chemicals/Electrolytes/Permittivity%20(Dielectric%20Constant)%20of%20Liquids.tsv) ·
  [NPL Report MAT 23, sections 6–7](https://eprintspublications.npl.co.uk/4347/1/MAT23.pdf)
- For n-hexane, the straight line through Mopsik's 1 atm observations at
  223.15 K (1.9908) and 298.15 K (1.8799) reproduces the two intermediate
  measurements to within 0.001. For n-pentane, NBS gives 1.844 at 293.15 K
  with a slope of −0.00160 per kelvin over the tabulated range.
  [Mopsik, Table 1](https://doi.org/10.6028/jres.071A.035) ·
  [NBS Circular 514, section 2.5 and p. 16](https://nvlpubs.nist.gov/nistpubs/Legacy/circ/nbscircular514.pdf)

Both raw tables carry the same coefficients for shared names. In `COMP_EXT.csv.gz`,
`hexane`, `pentane`, `isopentane` and `isopropanol` follow their respective
isomers. The glycol names `MEGPVTsim18`, `MEGPVTsim19` and the extended-only
`ethylene glycol` use the existing `MEG` curve $-18.46+16744/T$.

The [liquid permittivity inventory](data/liquid_permittivity_references.csv)
lists the additional corrections by CAS number and by exact name in each raw
table. Each entry distinguishes a temperature correlation, a measured point,
a local temperature slope, an optical estimate for a saturated hydrocarbon, or
a reference to an existing NeqSim component.

| Component | Previous ε at 298.15 K | Updated ε at 298.15 K | Literature check |
|-----------|----------------------:|---------------------:|------------------|
| Benzene | 78.33 | 2.271 | CRC gives 2.2825 at 293.2 K |
| Toluene | 78.33 | 2.374 | CRC gives 2.379 at 296.35 K |
| Cyclohexane | 78.33 | 2.016 | NPL gives 2.015 at 298.15 K |
| Propylene glycol (`PG`) | 826,675 | 28.38 | CRC gives 27.5 at 303.2 K |
| Hydrogen peroxide (`H2O2`) | 0 | 70.79 | NBS gives 84.2 at 273.15 K, where the curve gives 84.35 |

A **point** entry stores the measured relative permittivity in the constant
term. An **optical estimate** stores $n_D^2$ for a nonpolar saturated hydrocarbon.
Both have a single reference temperature, `Tref_K`. NeqSim therefore returns
zero for both temperature derivatives of those records. Use a measured curve
for temperature-sensitive enthalpy, heat-capacity or electrolyte calculations.
A **local slope** applies at the stated temperature. A **curve** has a listed
temperature interval. NeqSim evaluates the stored expression at the temperature
requested by the caller, including outside those limits.

The source notes explain the selection rules, molecular checks and remaining
gaps. [Data sources, checks and attribution](data/liquid_permittivity_sources.md)

These pure-liquid correlations supply the neutral-component input to electrolyte
calculations. Gas and compressed-fluid permittivity depend on density, and
experimental gas solubility in brine requires separate validation.
[NeqSim issue #4334](https://github.com/equinor/neqsim/issues/4334)

TBP and plus fractions have no database value. `getDielectricConstant` estimates
theirs from the normal liquid density $\rho$ in g/cm³ with the Lorentz-Lorenz form
$(\varepsilon-1)/(\varepsilon+2) = 0.335\,\rho$, without temperature dependence. This
gives 1.97 at 0.73 g/cm³ and 2.36 at 0.93 g/cm³, and is within 4 % of the squared
refractive index for n-hexane, n-decane, cyclohexane and toluene. Polar heavy ends
such as asphaltenes have higher values that the estimate does not cover.

### Henry's Law Parameters

| Column | Description | Unit |
|--------|-------------|------|
| `HenryCoef1` | Henry constant A | - |
| `HenryCoef2` | Henry constant B | - |
| `HenryCoef3` | Henry constant C | - |
| `HenryCoef4` | Henry constant D | - |

**Henry's law correlation:**
$$\ln(H) = A + \frac{B}{T} + C\ln(T) + DT$$

### Solid Phase Parameters

| Column | Description | Unit |
|--------|-------------|------|
| `SOLIDDENSITYCOEFS1-5` | Solid density coefficients | - |
| `HEATOFVAPORIZATIONCOEFS1-5` | Heat of vaporization coefficients | - |
| `waxformer` | Wax-forming component | - |

---

## Parameter Reference Table

Complete parameter list with units and typical values:

| Parameter | Unit | Example (methane) | Example (water) |
|-----------|------|-------------------|-----------------|
| `MOLARMASS` | g/mol | 16.043 | 18.015 |
| `TC` | °C | -82.59 | 374.15 (legacy model parameter) |
| `PC` | bara | 45.99 | 220.89 (legacy model parameter) |
| `ACSFACT` | - | 0.0115 | 0.344 |
| `CRITVOL` | cm³/mol | 99.0 | 56.0 |
| `NORMBOIL` | °C | -161.55 | 100.0 |
| `LIQDENS` | g/cm³ | 0.422 | 0.999 |
| `RACKETZ` | - | 0.0 | 0.0 |
| `DIPOLEMOMENT` | Debye | 0.0 | 1.8 |
| `associationsites` | - | 0 | 4 |
| `HydrateFormer` | - | yes | no |

---

## Link to Thermodynamic Models

### How Parameters Feed into Models

```
┌─────────────────────────────────────────────────────────────────┐
│                      COMP Database                              │
├─────────────────────────────────────────────────────────────────┤
│  TC, PC, ACSFACT  ──────────────> Cubic EoS (SRK, PR)          │
│  MC1, MC2, MC3    ──────────────> Mathias-Copeman α(T)         │
│  TwuCoon1-3       ──────────────> Twu-Coon α(T)                │
│  aCPA, bCPA, mCPA ──────────────> CPA EoS                      │
│  associationsites ──────────────> CPA/SAFT Association         │
│  mSAFT, σSAFT, εSAFT ──────────> PC-SAFT                       │
│  UNIFAC groups    ──────────────> Activity models              │
│  LJDIAMETER, LJEPS ─────────────> Transport properties         │
│  HydrateA/B params ─────────────> Hydrate equilibrium          │
│  CPA, CPB, CPC... ──────────────> Enthalpy/Entropy             │
│  ANTOINEA-E       ──────────────> Vapor pressure               │
└─────────────────────────────────────────────────────────────────┘
```

### Model-Parameter Mapping

| Model Class | Key Parameters |
|-------------|----------------|
| `SystemSrkEos` | TC, PC, ACSFACT, MC1-3, RACKETZ |
| `SystemPrEos` | TC, PC, ACSFACT, MCPR1-3 |
| `SystemSrkCPA` | aCPA_SRK, bCPA_SRK, mCPA_SRK, associationsites, associationenergy, associationboundingvolume_SRK |
| `SystemPrCPA` | aCPA_PR, bCPA_PR, mCPA_PR, associationboundingvolume_PR |
| `SystemPCSAFT` | mSAFT, sigmaSAFT, epsikSAFT |
| `SystemPCSAFTa` | mSAFT, sigmaSAFT, epsikSAFT, associationsites (2 for water), associationboundingvolume_PCSAFT, associationenergy_PCSAFT |
| `SystemGERG2008Eos` | Uses internal GERG parameters, but TC/PC for initialization |
| `SystemUNIFAC` | TC, PC (for vapor), UNIFAC groups from UNIFACcomp table |

---

## Component Types

The `COMPTYPE` field classifies components for model selection:

| Type | Description | Examples |
|------|-------------|----------|
| `HC` | Hydrocarbon | methane, ethane, propane, benzene |
| `inert` | Inert gas | nitrogen, CO2, oxygen, argon, hydrogen, helium |
| `ion` | Ionic species | Na+, Cl-, HCO3-, Ca++ |
| `amine` | Amine compounds | MDEA, MEA, DEA |
| `alcohol` | Alcohols | methanol, ethanol |
| `glycol` | Glycol compounds | MEG, DEG, TEG |
| `ice` | Ice/solid water | ice |
| `TBP` | TBP pseudo-component | Generated from characterization |
| `plus` | Plus fraction | C7+, C10+, etc. |

`ComponentInterface.isHydrocarbon()` and `isInert()` read this stored type. `getComponentType()` reports
`TBP`, `plus`, `normal` or `ion` for the corresponding component kinds and does not change the stored type.
Until 2026-11-28 the getter overwrote the stored type with the reported one, so after any call of
`getComponentType()` a database hydrocarbon or inert gas answered `false` to both checks; and hydrogen,
ortho- and para-hydrogen and argon were stored as `HC`. Code that branches on `isHydrocarbon()` or
`isInert()` (the flash stability and phase-identification logic, the Pitzer catalog selection, the coupled
film model) now sees the database type consistently.

---

## Accessing Parameters in Code

### Reading Component Properties

```java
// Create a system and access component properties
SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
fluid.addComponent("methane", 1.0);
fluid.init(0);

// Access pure component parameters
ComponentInterface comp = fluid.getPhase(0).getComponent("methane");
double Tc = comp.getTC();           // Critical temperature [K]
double Pc = comp.getPC();           // Critical pressure [bara]
double omega = comp.getAcentricFactor();  // Acentric factor [-]
double Mw = comp.getMolarMass();    // Molar mass [kg/mol]
double Tb = comp.getNormalBoilingPoint(); // Normal boiling point [K]

System.out.println("Methane Tc = " + Tc + " K");
System.out.println("Methane Pc = " + Pc + " bara");
System.out.println("Methane ω = " + omega);
```

### Modifying Component Properties

```java
// Modify properties for sensitivity analysis
comp.setTC(190.6);  // Set new Tc in Kelvin
comp.setPC(46.0);   // Set new Pc in bara
comp.setAcentricFactor(0.012);

// Re-initialize to apply changes
fluid.init(0);
```

---

## Adding Custom Components

### Method 1: Database Modification

Add a new row to `COMP.csv` with all required parameters.

Register the canonical name in `ComponentNameResolver` so case-insensitive input remains
consistent with the catalog. Verify both standard and extended loading routes and run
`ComponentNameResolverTest`, `ComponentDatabaseIntegrityTest` and
`FormationEnthalpyDatabaseTest` alongside the model-specific regressions. The extended
loader already appends missing standard names; duplicating a new row in `COMP_EXT.csv.gz`
is unnecessary. `FORMATIONENTHALPYSOURCE` certifies a reviewed **gas-phase** formation
enthalpy. Leave it blank for aqueous-ion reference values and document their source
separately, as in [Pitzer parameter provenance](pitzer_parameter_provenance.md).

### Method 2: Runtime Addition

```java
// Add a pseudo-component with custom properties
SystemInterface fluid = new SystemSrkEos(298.15, 50.0);

// Add TBP fraction with molar mass and density
fluid.addTBPfraction("C7_custom", 0.1, 95.0 / 1000.0, 0.72);  // name, moles, MW [g/mol], SG

// Or add component and modify properties
fluid.addComponent("n-heptane", 1.0);
ComponentInterface comp = fluid.getPhase(0).getComponent("n-heptane");
comp.setTC(540.0);
comp.setPC(27.4);
comp.setAcentricFactor(0.35);

// Initialize database for binary parameters
fluid.createDatabase(true);
fluid.setMixingRule(2);
```

### Method 3: Temporary Tables

```java
// Enable temporary tables for session-specific components
NeqSimDataBase.setCreateTemporaryTables(true);

// Components added to "comptemp" table
fluid.getPhase(0).getComponent(0).insertComponentIntoDatabase("comptemp");

// Remember to disable after use
NeqSimDataBase.setCreateTemporaryTables(false);
```

---

## Related Database Tables

The COMP table works with several related tables:

| Table | Purpose | Key Columns |
|-------|---------|-------------|
| `INTER` | Binary interaction parameters (kij) | comp1, comp2, kij, model |
| `UNIFACcomp` | UNIFAC group assignments (original UNIFAC) | `Name`, `sub1`…`sub138` |
| `UNIFACcompUMRPRU` | UNIFAC group assignments (UMR-PRU) | `Name`, `sub1`…`sub140` |
| `UNIFACcompUMRPRUMC` | Group-assignment overrides for UMR-PRU-MC only | `Name`, `sub1`…`sub140` |
| `UNIFACGroupParam` | UNIFAC subgroup parameters | `Secondary`, `Main`, `VolumeR`, `SurfAreaQ` |
| `UNIFACInterParam*` | UNIFAC group interaction parameters | MainGroup, n1…n70 |
| `MBWR32param` | MBWR equation parameters | comp, coefficients |
| `AdsorptionParameters` | Adsorption isotherm parameters | comp, adsorbent, params |

The `subN` columns are indexed by the **standard UNIFAC secondary subgroup
number**, so `sub12` is ACCH2. A component row is found by exact match on
`Name` against the COMP.csv `NAME`, which means a name mismatch between the two
files silently leaves the component with no groups.

---

## UNIFAC Group Assignment Conventions

There are two group-assignment tables, and they are **not** interchangeable:

| Table | Read by | Maintained? |
|-------|---------|-------------|
| `UNIFACcomp.csv` | classic UNIFAC / UNIQUAC (`ComponentGEUnifac`) | No — frozen |
| `UNIFACcompUMRPRU.csv` | UMR-PRU (`ComponentGEUnifacUMRPRU`) | **Yes** |

UMR-PRU is the model in active use, so `UNIFACcompUMRPRU.csv` is the table that
is kept complete and correct. Where the two disagree, the UMR-PRU assignment
follows **NTUA/Voutsas**, which takes precedence over the DDBST original-UNIFAC
decomposition. `UNIFACcomp.csv` is left as published.

The subgroup number used in both tables is the **`Secondary`** column of
`UNIFACGroupParam.csv`, not `ID`. `UNIFACGroupParam.csv` also carries a
`Reference` column identifying where each subgroup comes from:

| Reference | Subgroups | Source |
|-----------|-----------|--------|
| `Hansen1991` | 1–64, 70 | Published original UNIFAC (DDBST) |
| `Holderbaum1991`, `Fisher1995` | 120–128, 134 | PSRK gas groups |
| `Voutsas2017`, `Voutsas`, `NTUA`, `Mentzelos` | 135–140 | UMR-PRU extensions |

### Aromatics

Main group 4 is **"aromatic carbon-alkane"**. When a ring carbon carries an
alkane substituent, the ring carbon and its attached carbon form a single
ACCH3 / ACCH2 / ACCH group:

```
toluene         5*ACH + 1*ACCH3
ethylbenzene    5*ACH + 1*ACCH2 + 1*CH3
pentylbenzene   5*ACH + 1*ACCH2 + 3*CH2 + 1*CH3
```

The bare `AC` group is reserved for a ring carbon whose substituent is **not**
an alkane group, for example styrene (`1*CH2=CH + 5*ACH + 1*AC`), a naphthalene
ring fusion, or one of the dedicated ACOH / ACCl / ACNO2 / ACNH2 groups.

### Rings

The UMR-PRU set adds cyclic clones `cCH2` (136), `cCH` (137) and `cC` (138).
They carry the **same R and Q** as CH2 / CH / C and sit in their own main groups
66–68 so that ring-specific interaction parameters can be regressed. Because R
and Q are identical, the combinatorial term is unaffected; only the residual
term changes. All cross terms between main group 1 and main groups 66–68 are
zero in the A, B and C matrices. In the `_UMRMC` tables main groups 66, 67 and 68
carry identical rows and columns (the Equinor UMR-PRU parameter set), so a ring
CH or C interacts with CO2, N2, CH4, C2H6, H2S, H2, MEG, methanol and TEG exactly
like a ring CH2.

**In `UNIFACcompUMRPRU.csv` every ring carbon uses the cyclic groups.** This
matches the DDBST *modified UNIFAC (Dortmund)* assignment set, which uses its
cyclic subgroups 78/79/80 (`CY-CH2`, `CY-CH`, `CY-C`) for the same molecules:

```
cyclohexane          6*cCH2
methylcyclohexane    1*CH3 + 5*cCH2 + 1*cCH
n-butylcyclohexane   1*CH3 + 3*CH2 + 5*cCH2 + 1*cCH
cyclopropane         3*cCH2
```

Original UNIFAC has no cyclic groups at all — main groups 66–68 have no rows in
`UNIFACInterParam.csv` — so `UNIFACcomp.csv` correctly uses the aliphatic groups
for rings. The same molecule therefore has two different, both correct,
assignments in the two tables.

Small rings (C3, C4) are outside the range the `Voutsas2017` parameters were
regressed on, since group contribution cannot represent ring strain. They are
assigned the cyclic groups anyway, because that is both the structurally correct
decomposition and what DDBST does.

### Gases

Light gases are carried as a single dedicated group rather than decomposed:
CH4 (122), O2 (123), Ar (124), N2 (125), H2S (126), H2 (127), CO (128),
C2H6 (134). Spin isomers share the parent group, so `ortho-hydrogen` and
`para-hydrogen` both use H2 (127) — UNIFAC has no way to distinguish them.

Argon's main group 59 has an interaction parameter only against water, so
against hydrocarbons argon reduces to the combinatorial term alone.

### Known gaps: ethylene and alkynes

`ethylene` has **no representable assignment**. Main group 2 (C=C) provides
only substituted subgroups — CH2=CH, CH=CH, CH2=C, CH=C, C=C — and none stands
for a bare CH2=CH2. DDBST has no assignment for it either, in any of its
original, modified or PSRK sets. Representing ethylene needs a dedicated fitted
group, the way `Voutsas` added C2H6 as group 134; it is not a data-entry fix and
must not be approximated with a substituted olefin group.

`5-methyl-3-heptyne` has the same problem for a different reason: DDBST assigns
the alkyne subgroup 66, which has no row in `UNIFACGroupParam.csv` and therefore
neither R and Q nor interaction parameters.

Both are listed in `HYDROCARBONS_WITHOUT_A_GROUP` in `UnifacDatabaseIntegrityTest`
so the "every hydrocarbon has an assignment" check does not demand a row that
cannot be written. They remain usable with the cubic equations of state.

### Missing groups fail loudly

A component with no group assignment gives R = Q = 0, which makes the
combinatorial term evaluate to NaN rather than raising an error.
`ComponentGEUnifac` and `ComponentGEUnifacUMRPRU` therefore throw when a
component ends up with no groups.

Note that a UMR-PRU or PSRK component does **not** need a row in
`UNIFACcomp.csv`. `PhaseGEUnifac` skips building the classic components when it
is constructing a subclass, which would otherwise discard them immediately while
forcing every UMR-PRU component to be duplicated into the classic table.

### UMR-PRU-MC parameter set (Equinor)

`SystemUMRPRUMCEos` and `SystemUMRPRUMCEosNew` use the Equinor UMR-PRU parameter
set (TDI Gas Processing Technology compound and UNIFAC parameter workbooks,
checked November 2026):

- **Group interactions.** The `UNIFACInterParam{A,B,C}_UMRMC` tables hold the
  Equinor A, B and C values for CO2, N2, CH4, C2H6, the paraffinic, aromatic and
  cyclic groups, H2O, H2S, Hg, MEG, methanol, H2 and TEG. The interaction function
  is $\Psi_{nm} = \exp\left[-\left(A_{nm} + B_{nm}(T-298.15) + C_{nm}(T-298.15)^2\right)/T\right]$.
  Two pairs keep the previous NeqSim values because the workbook values were not
  physically reasonable in screening: H2–H2S had a non-physical temperature
  dependence and the flash failed at 340 K, and H2–methanol rose to 10 times the
  SRK-CPA hydrogen solubility below 260 K. UMR-CPA reads its own `_UMRCPA` tables
  and is unchanged.
- **MEG and TEG are single molecular groups** (subgroups 139 and 140) in
  UMR-PRU-MC. The override table `UNIFACcompUMRPRUMC.csv` holds these assignments
  and `PhaseGEUnifacUMRPRU` applies it only for attractive terms 13 and 19 and not
  for UMR-CPA. `UNIFACcompUMRPRU.csv` still builds them from CH2, OH and CH2O, and
  UMR-CPA uses that decomposition.
- **Mathias-Copeman parameters** (`MCPR1`–`MCPR3` in `COMP.csv`) are taken from
  the workbook when PR with the NeqSim Tc and Pc reproduces the normal boiling
  point within 3.5 K. Workbook values that failed this check were not used:
  isopropylcyclopentane, isopropylcyclohexane, MDEA, nC29 and nC34. Components
  without an Equinor value have `MCPR1` = 0 and use the generalised PR alpha
  $m(\omega)$. Earlier, 130 hydrocarbons carried copies of the water parameters.
  24 of them now use Equinor values and 106 use the generalised alpha.

The same `MCPR` columns are read by `SystemPrMathiasCopeman` and by UMR-CPA for
non-associating components.

Tc, Pc and acentric factor were changed only where the NeqSim value broke the
homologous-series or isomer trend that the workbook follows: nC16, nC17,
nC19–nC25, nC30, nC39, 3- and 4-ethyltoluene, n-butylcyclohexane,
trans-1,2-dimethylcyclohexane (ω) and isopropylcyclohexane (ω). The workbook rows
for nC27 and nC29 are themselves out of trend and were not used.

---

## Vapor-pressure data audit (issue #3822)

The public vapor-pressure API returns `NaN` when a correlation is unavailable,
inapplicable or produces a nonfinite/nonpositive pressure. Its inverse must close
the requested pressure before returning a temperature. It does not expose overflow
as a usable pressure or report a failed inverse iteration as success.

The H2O2 row combined an incompatible coefficient set with DIPPR dispatch and
produced infinity. Its liquid-vapor correlation is now explicitly unavailable.
Unverified copied tuples for PG, SF6, R12, R134a, COS, 3-methyl-1-butene and eight
branched/cyclic hydrocarbons are also unavailable, as are the all-zero sulfuric
acid, nitric acid and NO2 tuples. The standard `COMP.csv` records the corrections. The existing extended-database
loader applies the same reviewed standard correlations when `COMP_EXT.csv.gz` is
selected, preserving unrelated extended data. This does not remove the components or their EOS parameters.
Species aliases and deliberate seawater/water or MEG variants are not automatically
rejected merely because their coefficients coincide.

### Refrigerant parameters

The ammonia ideal-gas heat capacity polynomial, the ammonia Mathias-Copeman parameters for SRK and
Peng-Robinson, and the R134a and R12 critical constants, heat capacities and Mathias-Copeman
parameters were corrected on 2026-11-26. The earlier ammonia `MC1..3` and the shared R12/R134a
`MC1..3` were the published PSRK constants of methanol and CO2. The values, their sources and the
measured accuracy are listed in
[refrigeration systems](../process/equipment/refrigeration#database-parameters-corrected-for-refrigerants).

Ammonia and H2S use sourced base-ten Antoine fits, with pressure in bar:

| Component | Source temperature range (K) | A | B | C for T in K |
|---|---:|---:|---:|---:|
| Ammonia | 239.6–371.5 | 4.86886 | 1113.928 | -10.409 |
| H2S | 212.8–349.5 | 4.52887 | 958.587 | -0.539 |

Sources: NIST Chemistry WebBook, Stull (1947),
[ammonia](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7664417&Mask=4) and
[hydrogen sulfide](https://webbook.nist.gov/cgi/cbook.cgi?ID=C7783064&Mask=4).
The database `pow10` convention uses Celsius in the denominator, so its stored
C adds 273.15 to the tabulated Kelvin C. The table has no per-fit range columns;
callers must respect these fit ranges. The API's generic positive-T/Tc check is
not a certification of validity throughout that larger interval.
`AntoineHazopRegressionTest` verifies these fits, their derivatives and inverses,
as well as rejection of the original H2O2 overflow from custom/legacy tables.

Ionic critical fields are pseudo-component model parameters, not measured
liquid-vapor critical points of isolated ions. CSV `TC` uses degrees Celsius,
whereas the Java getter uses kelvin. Replacing these model inputs with `NaN`
would invalidate electrolyte calculations; liquid-vapor applicability is instead
rejected explicitly for ions by the property API.

---

## Water reference constants and model compatibility

`neqsim.thermo.WaterReferenceConstants` exposes the IAPWS-95 critical point of ordinary
water: `CRITICAL_TEMPERATURE_K = 647.096`, `CRITICAL_PRESSURE_PA = 22064000`, and
`CRITICAL_PRESSURE_BARA = 220.64`. These are physical reference values from the
[IAPWS G5-01(2026) guideline, section 4.1](https://iapws.org/documents/release/fundam.download).
The Henry-law and humid-air IAPWS correlations use this shared reference.
These constants do not apply to isotopically substituted water.

The `COMP` water row retains the established simulation parameters `TC = 374.15 °C`
(`647.30 K`) and `PC = 220.89 bara`. `ComponentInterface.getTC()` and `getPC()` return
these model parameters, including explicit user overrides, rather than replacing them
with reference values. The legacy values are **not** the IAPWS physical critical point;
no claim of experimental fitting provenance is made for them.

Replacing the shared parameters changes cubic-EOS terms, CPA attraction functions,
transport correlations and flash initialization. The direct substitution in #4128
caused phase-count, chemical-closure, salt-saturation and hydrate-inventory regressions.
Migration of these model parameters remains unqualified and must include model-specific
assessment and physical validation, rather than changing expected test results alone.

The repeated `LIQVISC` tuple formerly assigned to unrelated components has been removed
from both `COMP.csv` and `COMP_EXT.csv.gz` pending component-specific provenance or fitting.
For aqueous brine, the default aqueous-property family selects the Laliberté correlation
only for NaCl, including a stoichiometrically balanced `Na+`/`Cl-` pair. Other active
solutes retain the general liquid-mixture calculation. This does not qualify isolated
ions, other salt correlations, or other dissociated electrolyte mixtures.

### Pure-liquid viscosity fits

The general liquid viscosity method reads the following fits from `COMP.csv`. Selecting
the extended database also loads these standard values for matching neutral component
names. The source CSV for the extended database can therefore differ from the active table.

| Component | Model | Fitted T (K) | Fit basis | Maximum deviation at verification points |
|---|---|---|---|---:|
| acetone | 2 | 273.15–323.15 | Saturated liquid, VDI PPDS9 | 0.88% |
| ethanol, ethanolPVTsim | 3 | 220–340 | 1 bar, Sotiriadou et al. | 1.40% |
| 1-propanol | 3 | 273.15–363.15 | Saturated liquid, VDI PPDS9 | 0.15% |
| i-propanol | 2 | 293.15–333.15 | 1 bar, Moreau et al. | 0.03% |
| ammonia | 3 | 200–360 | Saturated liquid, Monogenidou et al. | 0.94% |
| H2O2 | 2 | 273.15–293.15 | Anhydrous liquid, atmospheric pressure | 1.42% |
| n-heptane | 3 | 250–360 | Saturated liquid, Michailidou et al., Table 5 | 1.39% |

The deviations summarize the selected checks below. They are not uncertainty estimates
over the entire range. The database also uses the existing methanol coefficients for
`methanolPVTsim` (same CAS 67-56-1). It gives 0.5443 mPa·s at 298.15 K and atmospheric
pressure, compared with 0.549 mPa·s measured in [Table 1](https://doi.org/10.1007/s10765-011-1100-1).
The pure-liquid fits do not establish mixture interaction parameters or the accuracy
of pressure extrapolation. For example, the ammonia fit gives about 0.129 mPa·s at
300 K and 100 bar, compared with 0.13288 mPa·s in the reference.

To reproduce the coefficients, regress the natural log of the reference viscosity
in mPa·s divided by NeqSim's pressure factor, `(1 + getViscosityPressureCorrection(i)) / 2`,
at each reference temperature and absolute pressure. Use equal weights. Model 2 fits
the intercept and inverse-temperature term. For model 3 include the linear temperature
term, and include the quadratic term for ammonia and n-heptane.

- For n-heptane use all 12 saturated-liquid values at 10 K intervals in Table 5 of
  [Michailidou et al. (2014), Reference Correlation of the Viscosity of n-Heptane
  from the Triple Point to 600 K and up to 248 MPa](https://doi.org/10.1063/1.4875930).
  Divide µPa·s by 1000 for mPa·s. For the pressure factor use the existing n-heptane
  Antoine estimate in bar, $10^{5.040191-1678.1823/(T+251.953-273.15)}$.
  The resulting four coefficients are a NeqSim fit, not the authors' full correlation.
  The five checks in `PureLiquidViscosityDataTest` use separate Appendix 6
  measurements at 298.30 K (1, 25, 50 bara) and 350.10 K (1, 25 bara).
  The pressure correction is unchanged. At 350.10 K and 500 bara the prediction
  is about 22% low. Use an independently validated method for high pressures
  or outside the fitted temperature interval.

- For acetone and 1-propanol, evaluate saturated-liquid PPDS9 at 5 K intervals across
  the indicated range, including both ends. Evaluate pressure at the same temperatures
  with Perry's table 2-8 vapor-pressure correlation. Verification used atmospheric
  acetone at 298.15 K and 1-propanol at 293.15, 298.15 and 308.15 K at 98 kPa.
  [VDI Heat Atlas, 2nd ed.](https://doi.org/10.1007/978-3-540-77877-6),
  [coefficient tables](https://github.com/CalebBell/chemicals/tree/master/chemicals),
  [acetone measurements](https://doi.org/10.1021/je050010l),
  [1-propanol measurements](https://doi.org/10.1021/acs.jced.5c00274).
- For ethanol, use the 0.1 MPa column of table 7 at 220, 260, 300 and 340 K. Check
  the unused 240, 280 and 320 K entries and the separate measurements at 288.15 and
  298.15 K. [Reference correlation](https://doi.org/10.1007/s10765-022-03149-z),
  [experimental checks](https://doi.org/10.1021/je050010l).
- For i-propanol, use the three 0.1 MPa measurements in table 8 and check against
  the separate 298.15 K measurement of 2.089 mPa·s.
  [Moreau et al.](https://uvadoc.uva.es/handle/10324/49803),
  [experimental check](https://doi.org/10.1016/j.molliq.2005.09.003).
- For ammonia, use the liquid column and saturation pressures in table 6 at 200, 240,
  280, 320 and 360 K. The four intervening temperatures are withheld points from the
  same reference correlation. [Monogenidou et al.](https://doi.org/10.1063/1.5036724).
- For H2O2, use the 100 wt% endpoints of Phibbs and Giguère at 0 and 20 °C, with
  the book's 0.3% water-calibration adjustment. Check against the four Maass and
  Hatcher measurements at 0.04, 11.90, 12.20 and 19.60 °C. Use 1.01325 bar for
  the atmospheric pressure correction. [Schumb et al., chapter 5, table 11 and accompanying text](https://hydrogen-peroxide.us/chemical-properties/MIT-Schumb_etal-hydrogen_Peroxide_ch5_n_ch6-1954.pdf).

## Data Integrity Gates

Two JUnit tests guard these tables. Both compare the current findings against a
baseline of accepted, pre-existing issues, and both fail if a baseline entry has
been fixed, so the baselines can only shrink.

| Test | Guards | Baseline |
|------|--------|----------|
| `ComponentDatabaseIntegrityTest` | COMP.csv | `neqsim-process/src/test/resources/data/comp_known_issues.tsv` |
| `UnifacDatabaseIntegrityTest` | UNIFAC tables | `neqsim-process/src/test/resources/data/unifac_known_issues.tsv` |

`UnifacDatabaseIntegrityTest` checks subgroup R, Q and main group against the
DDBST published values, duplicate component names, subgroups with no parameter
row, components with no groups, molar mass implied by the assigned groups
against COMP.csv, and the aromatic and ring conventions above.

The baseline is a ratchet, not a requirement to preserve defects. A fixed finding
must be removed in the same change. Do not add newly introduced defects to make
a test pass. The screening commands below can help inspect a proposed data change:

```bash
uv run --project devtools --locked devtools/screen_unifac_tables.py --tsv > neqsim-process/src/test/resources/data/unifac_known_issues.tsv
uv run --project devtools --locked devtools/screen_component_database.py --tsv > neqsim-process/src/test/resources/data/comp_known_issues.tsv
```

Write these files as UTF-8 without a byte order mark. On Windows use Python
rather than PowerShell redirection, which adds a BOM.

> **The screening scripts and the tests do not report the same findings.** The
> checks are implemented twice: in Python in `devtools/`, and again in Java
> inside the tests. `screen_unifac_tables.py` emits no `missing_unifac_row`
> finding at all, so regenerating `unifac_known_issues.tsv` from it deletes
> every such entry and the test then reports them all as new. **Take the delta
> from the test failure output, which lists exactly what to add and remove, and
> edit the baseline rather than overwriting it.**

> **CI does not run these tests for a data-only change.** The `Detect Java/XML
> changes` job skips the whole test matrix when a pull request touches no
> `.java` or `.xml` file, so a change to `COMP.csv` or the UNIFAC tables alone
> goes green with these gates never executed. Run them locally:
>
> ```bash
> ./mvnw test -Dtest=ComponentDatabaseIntegrityTest,UnifacDatabaseIntegrityTest
> ```
>
> Note the comma: surefire treats `+` as a literal, and `-Dtest=A+B` matches
> nothing and fails with "No tests matching pattern".

---

## See Also

- [Fluid Creation Guide](fluid_creation_guide) - How to create fluids using these parameters
- [Mixing Rules Guide](mixing_rules_guide) - Binary interaction parameters (kij)
- [Mathematical Models](mathematical_models) - Model equations using these parameters

---

## References

1. Soave, G. (1972). Equilibrium constants from a modified Redlich-Kwong equation of state. Chemical Engineering Science, 27(6), 1197-1203.
2. Peng, D. Y., & Robinson, D. B. (1976). A new two-constant equation of state. Industrial & Engineering Chemistry Fundamentals, 15(1), 59-64.
3. Kontogeorgis, G. M., et al. (1999). An equation of state for associating fluids. Industrial & Engineering Chemistry Research, 38(10), 4073-4082.
4. Gross, J., & Sadowski, G. (2001). Perturbed-chain SAFT: An equation of state based on a perturbation theory for chain molecules. Industrial & Engineering Chemistry Research, 40(4), 1244-1260.
5. Hansen, H. K., Rasmussen, P., Fredenslund, A., Schiller, M., & Gmehling, J. (1991). Vapor-liquid equilibria by UNIFAC group contribution. 5. Revision and extension. Industrial & Engineering Chemistry Research, 30(10), 2352-2355.
6. Holderbaum, T., & Gmehling, J. (1991). PSRK: A group contribution equation of state based on UNIFAC. Fluid Phase Equilibria, 70(2-3), 251-265.
7. DDBST GmbH. Published parameters for original UNIFAC. https://www.ddbst.com/published-parameters-unifac.html

## DEA identity correction and remaining property qualification

Neutral DEA is diethanolamine, CAS 111-42-2, formula C4H11NO2, with molar
mass 105.1356 g/mol, following
the [NIST Chemistry WebBook](https://webbook.nist.gov/cgi/cbook.cgi?ID=C111422&Mask=4).
COMP and COMP_EXT carry the corrected identity; canonical neutral-component
synchronization also supplies it when loading the extended database.

The formulas for DEA+, DEACOO- and MDEA+ now agree with the elemental
inventories in `element.csv`; their molar masses are calculated from those
formulas. Their CAS fields use the unknown marker rather than methane's CAS
number, which had been copied into the raw extended records. This corrects
identity and mole/mass conversions, not the ion thermodynamic models.

The DEA row now uses the candidate critical constants listed above. Independent qualification of
the critical properties and aqueous mixtures remains open. Primary critical-property measurements are
[Bogatishcheva et al. (2025)](https://doi.org/10.1016/j.fluid.2025.114343),
but its numerical property tables were not accessible during this repair.
Correct identity and mole/mass conversions do not establish validated DEA
phase behavior; #4382 remains open pending qualification of the critical
properties.

## Glycerol identity and data reconstruction (#4069)

Until #4069 the `glycerol` row in `COMP.csv` and `COMP_EXT.csv.gz` was a copy of
`TEG`: CAS 112-27-6, formula C6H14O4, molar mass 150.175 g/mol and TEG's
vapour-pressure, caloric and transport correlations. Every mass-based result for
a fluid with glycerol was 63 % wrong. The row now describes glycerol
(propane-1,2,3-triol, CAS 56-81-5, C3H8O3, InChIKey
`PEDCQBHIVMGVHV-UHFFFAOYSA-N`). Both database files carry the same values, and
`GlycerolIdentityDataTest` checks the identity and mass bookkeeping in both
database modes. Each field was either sourced, derived from sourced data, or
disposed of as follows:

| Field(s) | Value | Provenance |
|---|---|---|
| `MOLARMASS`, `MWAVG` | 92.0938 g/mol | C3H8O3 with IUPAC conventional atomic weights |
| `TC`, `PC`, `CRITVOL`, `ACSFACT` | 850 K, 75.0 bar, 264 cm3/mol, 0.513 | Poling, Prausnitz & O'Connell, *Properties of Gases and Liquids* 5th ed., App. A |
| `NORMBOIL` | 290.0 °C | Stull (1947), Ind. Eng. Chem. 39, 517 |
| `ANTOINE*` (`exp`, bar, K) | A=11.62691, B=5160.667, C=-116.28 | Least-squares fit to Stull (1947), 1–760 mmHg (398–563 K); max deviation 6.7 % |
| `LIQDENS`, `STDDENS` | 1.2613 g/cm3 | Liquid density at 20 °C |
| `LIQUIDDENSITYCOEFS*` (DIPPR-105) | 0.92918, 0.2453, 850, 0.211 | Fitted so that C1/C2 = 1/Vc and the curve matches 1.2613 g/cm3 at 20 °C and a slope of -0.00064 g/cm3/K |
| `CPA..CPD` (ideal gas) | 14.352, 0.3967, -2.338e-4, 5.34e-8 | Joback group contribution (2 -CH2-, 1 >CH-, 3 -OH); 113.3 J/mol/K at 298 K |
| `ENTHALPYOFFORMATION` | -577.9 kJ/mol (gas) | NIST WebBook, Bastos et al. (1988); `FORMATIONENTHALPYSOURCE` = `NIST-Bastos-1988-C56815` |
| `ABSOLUTEENTROPY`, `GIBBSENERGYOFFORMATION` | 386.55 J/mol/K, -440.4 kJ/mol (gas) | Derived from S°(liq) 206.3 J/mol/K, ΔvapH(298 K) 91.7 kJ/mol and Psat(25 °C) 1.68e-4 mmHg, with CODATA element entropies |
| `HEATOFVAPORIZATIONCOEFS*` (DIPPR-106) | 1.0806e8 J/kmol, 0.38 | Watson exponent through ΔvapH(298 K) = 91.7 kJ/mol; agrees within 5 % with Clausius–Clapeyron on the Antoine fit at 450 K and Tb |
| `MELTINGPOINTTEMPERATURE`, `TRIPLEPOINTTEMPERATURE`, `HEATOFFUSION` | 291.33 K, 18.28 kJ/mol | NIST WebBook phase-change data |
| `TRIPLEPOINTPRESSURE` | 9.42e-8 bar | Clausius–Clapeyron from Psat(25 °C) with ΔvapH 91.7 kJ/mol |
| `LIQVISC*` (model 3) | -152.022356, 23660.034, 0.353498374, -2.91518669e-4 | Fit to Segur & Oberstar (1951), Ind. Eng. Chem. 43, 2117, 0–100 °C; max deviation 3 %. Do not extrapolate far above 100 °C |
| `PARACHOR`, `PARACHOR_CPA` | 206.03 | Sugden parachor from σ = 63.4 mN/m and ρ = 1.2613 g/cm3 at 20 °C |
| `DIELECTRICPARAMETER*` | 0, 12671.4 (ε = b/T) | ε = 42.5 at 25 °C (CRC Handbook); assumes ε ∝ 1/T. The previous row held an unphysical cubic |
| `LIQUIDCONDUCTIVITY*` | 0.287 W/m/K (constant) | CRC Handbook value near 25 °C; glycerol's conductivity depends only weakly on T |
| `RACKETZ` | 0.25769 | Rackett Z fitted to 1.2613 g/cm3 at 20 °C |
| `LJDIAMETER`, `LJEPS` | 5.19 Å, 675 K | Chung et al. estimate from Vc and Tc |
| `CPliquid*`, `CPsolid*` | 218.9 J/mol/K (constant) | NIST liquid Cp at 298 K; also used for the solid, as in other glycol rows |
| `SOLIDDENSITYCOEFS*` | 13.709 mol/L | Estimate: liquid molar density at the melting point |
| CPA SRK/PR `a0`, `b`, `c1`, `ε`, `β` | 200204.3, 7.06, 1.32642, 14036, 0.025 | Glycerol-specific CPA set kept. a0 and c1 were re-expressed for Tc = 850 K so that a(T) is identical to the previous fit made with Tc = 766.1 K. That fit reproduces Stull (1947) to within 9 % |
| `racketZCPA`, `volcorrCPA_T` | 0.288643, -0.00128033 | Peneloux shift fitted to liquid density at 0–100 °C; CPA density is within 0.05 % |
| `MC1..MC3`, `Href` | 0 | Removed the TEG-specific Mathias–Copeman terms; zero falls back to the classic `m(ω)`. `Href` is not read by any model |

`DIPOLEMOMENT`, `VISCFACT`, `TRIPLEPOINTDENSITY` and the hydrate Lennard-Jones
fields keep their earlier values. These are generic glycol placeholders that
are also shared by MEG, not TEG-specific data, and no reviewed glycerol source
replaces them yet. SAFT, UMR-CPA and PR Mathias–Copeman fields stay zero. In
the Henry-water audit, glycerol moves from the TEG identity-alias boundary to
the polyol solvent-role boundary, with empty Sander source-type codes pending a
re-audit of CAS 56-81-5.
