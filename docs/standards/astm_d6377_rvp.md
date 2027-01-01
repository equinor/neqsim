---
title: "ASTM D6377 Vapor-Pressure Screening"
description: "Source-accurate NeqSim workflow for VPCR4, RVP-equivalent correlations, water-free variants, and EOS bubble-point pressure."
---

NeqSim's `Standard_ASTM_D6377` provides an equation-of-state screening calculation for
vapor-pressure quantities associated with crude oil and condensate. The class name and method
labels follow ASTM D6377 and historical ASTM D323 terminology, but the implementation is not the
prescribed laboratory apparatus or compliance evidence. Use a qualified laboratory result and the
applicable contract, regulation, and current controlled standard for custody transfer or product
acceptance.

## Quantities and Method Boundaries

The stream JSON report lists the vapor pressure basis under `properties.oil`.
`RVP` is raw VPCR4 and `TVP` is the bubble pressure, both at 37.8 C. A stream without a bubble point,
such as a gas with some liquid, gets `TVP status` and `RVP status` with the reason, and no value.
Despite the location of these fields, the calculations use the overall stream
composition. When the stream has gas, `vapor pressure note` says that the values include that gas. They
can then be tens of bar for an oil that is stable after separation, and must not be compared with a
product limit. For a liquid-product comparison, use the separated liquid stream
and keep the EOS, mixing rule, heavy fractions, water content and pressure units
identical. Rebuilding the oil phase with another EOS is not a like-for-like test.

The class calculates several distinct quantities at one configured reference temperature.

| NeqSim result | Current calculation | Interpretation |
|---|---|---|
| `TVP` | EOS bubble-point pressure | Thermodynamic screening value for the supplied fluid model |
| `VPCR4` | Pressure where gas has 80 % of the volume. A flash result without that ratio is replaced by a search with halved intervals | Raw vapor/liquid volume ratio 4:1 result, not an 80% molar vapor fraction |
| `RVP_ASTM_D6377` | `0.834 * VPCR4` | NeqSim D6377-labelled RVP-equivalent correlation |
| `RVP_ASTM_D323_82` | `0.752 * VPCR4 + 0.0607` with pressures in bara | NeqSim historical D323-labelled correlation |
| `VPCR4_no_water` | VPCR4 calculation on a water-free clone (see below) | Water-free comparison, calculated lazily |
| `RVP_ASTM_D323_73_79` | Water-free VPCR4 result | Implementation equivalence, not endorsement as a laboratory D323 procedure |
| `RVP_ASTM_D6377_add_water_saturated` | `0.834 * (VPCR4_dry + psat_water,IF97)`, always at 37.8 °C | Declared water-saturated storage basis; NaN when the dry VPCR4 is not found |

These are model outputs, not interchangeable measurements. Report the selected method, reference
temperature, pressure unit, fluid characterization, equation of state, and mixing rule with every
result.

The labels in the first column are the only accepted text labels, together with the enum names, for example
`VPCR4_NO_WATER`. `setMethodRVP(String)` and `Stream.getRVP(...)` throw an `IllegalArgumentException` with the
list for any other label, such as `D6377` or `ASTM`. Versions up to 3.32.0 answer an unknown label with raw
VPCR4 without a warning, which is 20 % above `RVP_ASTM_D6377`. They do the same for the enum name `VPCR4_NO_WATER`
given as text.

The default method is `VPCR4`. Select a method with the type-safe
`Standard_ASTM_D6377.RvpMethod` enum and read it through `getRvpResult()`. The structured result
contains the value in bara, method label, reference temperature in degrees Celsius, and a validity
flag. Use `getValue("RVP", unit)` only for the currently selected method and
`getValue("TVP", unit)` for the EOS bubble-point result. Do not call
`getValue("VPCR4", unit)`; that return-parameter name is not supported by the unit-aware legacy
getter.

## Oil with a separate water phase

`TVP`, `Standard_TVP` and `Stream.getTVP(...)` find the pressure where gas forms beside oil and water, so
the amount of free water does not change the result. Versions up to 3.32.0 treat all water as dissolved in
the oil, which gives a far too high pressure (6.6 instead of 0.47 bara for a condensate with 10 mol% water).
`bubblePointPressureFlash(false)` itself still sees one liquid. With much free water and a CPA model it can end
at an impossible pressure, such as 3e12 bara. Pressures above 10000 bara are not used. The search then
starts from the bubble point of the oil without water.

A bubble point from that flash is used only when TP flashes 0.01 % below and above it show that the gas ends there.
Otherwise the pressure is found with TP flashes. Without the check above, 0.07 mol water in 0.668 mol of a live oil
gives 172.29 instead of 177.50 bara at 37.8 °C with CPA. Beside free water, the model can also call a dense liquid
gas. The change of that name is not a bubble point: the density does not jump there. A gas condensate with free water
has no bubble point and gives `NaN`. For nearly pure CO2 with free water, the TP flash can miss the last gas up
to about 2 % below the bubble point, and the result is then that much too low, or `NaN`.

To set the pressure interval yourself, call `calculateFreeWaterTVP(lowerBara, upperBara)` at the selected
reference temperature. First locate a narrow pressure interval with one gas
transition. At the lower pressure expect gas, oil and aqueous phases. At the
upper pressure expect only oil and aqueous phases. Both liquids must persist
throughout. The method bisects this interval using fresh multiphase TP flashes
and returns the midpoint in bara once the interval is at most 0.000001 bar wide.
The interval width measures numerical resolution. Physical accuracy depends on
the EOS, composition, interaction parameters and gas detection near onset.

This separate screening result leaves the feed and cached results unchanged.
It does not replace VPCR4 or the laboratory measurement. A missing bracket or
loss of the aqueous phase raises an exception. For the SRK regression in
`FreeWaterTvpTest`, adding 0.005, 0.010 or 0.020 mol of water to the same oil
gives gas onset near 1.8293 bara at 37.8 °C using 1.7 to 2.0 bara. For the
smallest water addition, the aqueous phase disappears at 1.0 bara. Using
that lower bound would put the trial outside the free-water regime.

## State Ownership and Model Selection

`calculate()` sets temperature and pressure and performs flashes on the `SystemInterface`
supplied to the constructor. Pass a clone when the caller must preserve the original fluid state.
This does not guarantee independence of every model parameter: binary interaction arrays can be
shared across clones in some versions. Do not mutate BIPs through a clone. Use separately loaded
or constructed fluids for parameter studies and verify that the source remains unchanged.

The standard does not force SRK or any other equation of state. It uses the supplied system's
thermodynamic model, composition, characterization, and mixing rule. Vapor-pressure predictions
can be sensitive to light-end loss, heavy-end characterization, water handling, and binary
interaction parameters. Validate the chosen fluid model against representative laboratory data.

The default reference temperature is 37.8 degrees Celsius. Changing it is supported by the API,
but the result must then be reported at that configured temperature rather than presented as a
37.8 degrees Celsius standard result. The current `isOnSpec()` implementation always returns
`true`; apply project or contract limits explicitly instead of using it as a compliance check.

## Executable Java 17 Workflow

The program below preserves the source fluid, selects the D6377-labelled correlation, checks the
structured result, reads the EOS bubble-point pressure, compares VPCR4 and its water-free variant,
and converts the selected RVP value to kPa.

```java
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.standards.oilquality.Standard_ASTM_D6377;
import neqsim.standards.oilquality.Standard_ASTM_D6377.RvpMethod;
import neqsim.standards.oilquality.Standard_ASTM_D6377.RvpResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

public final class AstmD6377Example {
  private static final Logger logger = LogManager.getLogger(AstmD6377Example.class);

  private AstmD6377Example() {}

  public static void main(String[] args) {
    SystemInterface sourceOil = new SystemSrkEos(275.15, 1.0);
    sourceOil.addComponent("methane", 0.0006538);
    sourceOil.addComponent("ethane", 0.006538);
    sourceOil.addComponent("propane", 0.065380);
    sourceOil.addComponent("n-pentane", 0.154500);
    sourceOil.addComponent("nC10", 0.545000);
    sourceOil.setMixingRule(2);
    sourceOil.init(0);

    SystemInterface workingFluid = sourceOil.clone();
    Standard_ASTM_D6377 vaporPressure = new Standard_ASTM_D6377(workingFluid);
    vaporPressure.setReferenceTemperature(37.8, "C");
    vaporPressure.setMethodRVP(RvpMethod.RVP_ASTM_D6377);
    vaporPressure.calculate();

    RvpResult selected = vaporPressure.getRvpResult();
    RvpResult vpcr4 = vaporPressure.getRvpResult(RvpMethod.VPCR4);
    RvpResult dryVpcr4 = vaporPressure.getRvpResult(RvpMethod.VPCR4_NO_WATER);
    RvpResult waterSaturated =
        vaporPressure.getRvpResult(RvpMethod.RVP_ASTM_D6377_ADD_WATER_SATURATED);
    double tvpBara = vaporPressure.getValue("TVP", "bara");
    double selectedRvpKPa = vaporPressure.getValue("RVP", "kPa");
    double waterPsatBara =
        Standard_ASTM_D6377.getWaterSaturationPressure(310.95);
    double manualWaterSaturatedBara =
        0.834 * (dryVpcr4.getValue() + waterPsatBara);

    StreamInterface sourceStream =
        new Stream("source oil", sourceOil.clone());
    double streamWaterSaturatedBara = sourceStream.getRVP(
        37.8, "C", "bara", "RVP_ASTM_D6377_add_water_saturated");

    requireFinitePositive("selected RVP", selected.getValue());
    requireFinitePositive("VPCR4", vpcr4.getValue());
    requireFinitePositive("water-free VPCR4", dryVpcr4.getValue());
    requireFinitePositive("water-saturated RVP", waterSaturated.getValue());
    requireFinitePositive("TVP", tvpBara);
    requireFinitePositive("selected RVP", selectedRvpKPa);

    assert selected.isValid();
    assert vpcr4.isValid();
    assert dryVpcr4.isValid();
    assert waterSaturated.isValid();
    assert Math.abs(
        waterSaturated.getValue() - manualWaterSaturatedBara) < 1.0e-10;
    assert Math.abs(
        streamWaterSaturatedBara - waterSaturated.getValue()) < 1.0e-10;
    assert Math.abs(sourceOil.getTemperature() - 275.15) < 1.0e-12;
    assert Math.abs(sourceOil.getPressure() - 1.0) < 1.0e-12;

    logger.info("Selected result {}", selected.toJson());
    logger.info(
        "TVP {} bara; VPCR4 {} bara; dry VPCR4 {} bara; water-saturated RVP {} bara",
        tvpBara,
        vpcr4.getValue(),
        dryVpcr4.getValue(),
        waterSaturated.getValue());
  }

  private static void requireFinitePositive(String name, double value) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalStateException(
          name + " calculation failed: " + value);
    }
  }
}
```

When adding water or another component to an already configured fluid, reapply
`setMixingRule(...)` after the addition so the binary interaction matrices include
the new component, then call `init(0)`.

For a fluid without water, `VPCR4` and `VPCR4_NO_WATER` should agree within numerical
tolerance. For a water-bearing fluid, the difference is a model sensitivity; it is not permission
to discard measured water or emulsion effects.

## Water-Contact Storage: A Declared Engineering Basis

Oil stored in a water-contact cavern can be assessed on an **assumed water-saturated storage
basis**. This is a stated storage condition, not a universal property of oil or of every sample.
The entrained droplet amount captured in a laboratory sample can be incidental to sampling. A
reproducible engineering comparison can therefore separate the characterized dry hydrocarbon EOS
from an independently validated pure-water saturation pressure, rather than let arbitrary input
droplet water determine the reporting basis.

An E300 model tuned to hydrocarbon properties is not automatically validated for water vapor
pressure. Validate the particular model; do not infer that all water-bearing EOS calculations
are inaccurate. Computational water removal is **not** advice to dry a laboratory sample and
does not restore light ends already lost during sampling or handling.

### Preserve the Characterized Hydrocarbon Model

The dry basis must retain the relative hydrocarbon molar amounts, renormalized after water is
excluded. Preserve the EOS class, alpha model and parameters, heavy-component properties, mixing
rule, named-component BIPs and volume shifts in **every allocated phase**, not just phase 0.
Preserve non-water nonhydrocarbons as well unless their exclusion is separately justified.

Do not replace a characterized E300 fluid with an unrelated PR/SRK reconstruction. In particular,
`addTBPfraction(...)` followed by critical-property overrides only through `fluid.getComponent(...)`
does not update every phase and can invalidate the density/volume-shift characterization. Do not
reapply a database mixing rule to a tuned fluid simply to repair component indexing: that can
discard fitted BIPs.

**Component removal and the dry basis.** Standard SRK and PR phases with classic mixing remap the
interaction matrix when a component is removed. In the synthetic SRK regression, removing water
between pentane and methane preserves their fitted BIP of 0.0123 and reproduces the dry VPCR4.
For consistent treatment across fluid models, the water-free working copy used by
`VPCR4_NO_WATER`, `RVP_ASTM_D323_73_79` and `RVP_ASTM_D6377_add_water_saturated` follows these steps.

1. clones the fluid and resets it to its unflashed state (`init(0)`), so phase bookkeeping left by
   an earlier, possibly unconverged, wet flash cannot break the removal;
2. removes water only when it is the **last** component, where no retained index shifts;
3. otherwise keeps water as a trace of mole fraction `1e-15`, which leaves every BIP on its pair and
   reproduces the truly water-free VPCR4 to about 13 significant digits.

This protects the BIP alignment only. It does not audit other characterization changes; for a
tuned E300 or TBP fluid, still check the dry basis against a separately audited water-free version
of the same characterization when the result supports a decision.

### Partial-Pressure Addition and Correlation Order

For the declared D6377-labelled engineering convention at 37.8 °C:

$$
\mathrm{RVPE}_{\mathrm{water\,sat}}
=0.834\left[\mathrm{VPCR4}_{\mathrm{dry}}+p^{\mathrm{sat}}_{\mathrm{water}}(37.8\,^{\circ}\mathrm{C})\right]
=\mathrm{RVPE}_{\mathrm{dry}}+0.834\,p^{\mathrm{sat}}_{\mathrm{water}}(37.8\,^{\circ}\mathrm{C}).
$$

The second equality requires $\mathrm{RVPE}_{\mathrm{dry}}=0.834\,\mathrm{VPCR4}_{\mathrm{dry}}$.
**Do not add the full water saturation pressure after conversion to RVPE.** Dry-basis selection
and output correlation are separate choices: `VPCR4_NO_WATER` returns raw dry VPCR4, not dry RVPE.
The historical D323-82 offset is 0.0607 bar (6.07 kPa); all terms in any correlation must use
consistent pressure units.

For an EOS bubble-point TVP at the specified temperature $T$, the analogous approximation is:

$$
\mathrm{TVP}_{\mathrm{water\,sat}}(T)
=\mathrm{TVP}_{\mathrm{dry}}(T)+p^{\mathrm{sat}}_{\mathrm{water}}(T).
$$

| Reference temperature | IAPWS-IF97 pure-water saturation pressure | Added contribution |
|----------|----------|----------|
| 37.8 °C | 6.561 kPa = 0.06561 bar | RVPE: 0.834 × 0.06561 = 0.05472 bar |
| 30 °C | 4.247 kPa = 0.04247 bar | TVP at 30 °C: 0.04247 bar |

`Standard_ASTM_D6377.getWaterSaturationPressure(temperatureK)` returns this pressure in bara from
the IAPWS-IF97 Region 4 equation, valid from 273.15 K to 647.096 K; it throws outside that range.
The implementation reproduces the IF97 verification values (Table 35 of the release).

### Built-in Method: `RVP_ASTM_D6377_ADD_WATER_SATURATED`

`RvpMethod.RVP_ASTM_D6377_ADD_WATER_SATURATED` evaluates the RVPE equation above in one call:

1. build the water-free clone described in the component-removal section;
2. calculate VPCR4 of that clone at **37.8 °C**, the temperature at which RVP is defined. The
   value set with `setReferenceTemperature(...)` does not apply to this method, and the structured
   result always reports 37.8 °C;
3. give NaN, with `RvpResult.isValid()` false, when no pressure gives V/L = 4 (within 1e-4 of a gas volume
   fraction of 0.8);
4. return `0.834 * (VPCR4_dry + psat_water,IF97(37.8 °C))` in bara.

The water term is always added, whether or not the fluid contains water: the method declares a
water-saturated storage basis instead of letting the EOS predict the water contribution. Because
the EOS only evaluates the hydrocarbons, the result does not depend on the amount of water in the
fluid, nor on how well a hydrocarbon-tuned EOS represents water.

The complete Java workflow above evaluates this method through
`getRvpResult(RvpMethod.RVP_ASTM_D6377_ADD_WATER_SATURATED)`, checks
`RvpResult.isValid()`, and compares the result with both the explicit IF97 correlation and the
four-argument `Stream.getRVP(...)` route. Keep the exact method label and 37.8 °C reference
temperature with the reported value.

The regression tests are in
[RvpAddWaterSaturatedTest](../../neqsim-process/src/test/java/neqsim/standards/oilquality/RvpAddWaterSaturatedTest.java).

### Manual Route on an Audited Dry Fluid

The manual route is useful when the dry basis is supplied separately or when an approved
water-property source differs from the built-in IF97 calculation. It is equivalent to the built-in
method only when it uses the same water-free characterization and correlation order.

The complete workflow uses the already water-free `sourceOil` as the audited dry
characterization, obtains `VPCR4_NO_WATER`, calls
`Standard_ASTM_D6377.getWaterSaturationPressure(310.95)`, and checks the manual
`0.834 * (VPCR4_dry + psat_water)` calculation against the built-in structured result. In a
project calculation, substitute a separately audited water-free version of the same characterized
fluid; do not reconstruct or retune the fluid merely for this comparison.

For a TVP comparison at 30 °C, calculate `getTVP(30.0, "C", "bara")` on that audited dry fluid
and add the approved water saturation pressure on the same absolute-pressure basis. Keep this TVP
calculation separate from the 37.8 °C RVP-equivalent result.

`Stream.getRVP(T, temperatureUnit, pressureUnit)` defaults to **raw VPCR4**, not `0.834 * VPCR4`.
Select `"RVP_ASTM_D6377"` explicitly in its four-argument overload for that correlation on the
stream's supplied composition. `getTVP(...)` is a bubble-point calculation on the supplied fluid;
it does not remove water or add an independent saturation correction. TVP at 30 °C and RVPE at
37.8 °C are different quantities at different temperatures; there is no general ordering rule
between them.

### Numerical Checks and Reporting Limits

VPCR4 is checked against the volume ratio before it is returned: gas has 80 % of the volume of gas and all
liquids, with corrected volumes. A result that can not be found is NaN, and `isValid()` is false. Versions up
to 3.32.0 can return 0.9 times TVP when the volume flash does not converge, which happens for propane, butane,
pentane and other narrow products. For your own check, use `initPhysicalProperties("density")` before
`getCorrectedVolumeFraction(...)`, not raw `phase.getVolume()` ratios. These are numerical checks, not
validation of the aqueous phase or of the equation of state.

The additive convention assumes ideal partial-pressure addition, pure-water activity near one
and sufficient water/contact to establish saturation in storage. Salts and glycols change water
activity. Finite vapor/liquid ratio, water dissolution, nonideal coupling and emulsion effects
cannot be inferred from this addition. It is neither an ASTM apparatus simulation nor proof of
laboratory equivalence, legal compliance or universally superior accuracy. Compare with relevant
measurements before adopting it for a decision.

Report dry and water-saturated estimates separately, including the quantity (raw VPCR4, correlated
RVPE or bubble-point TVP), reference temperature, absolute pressure unit, water basis, complete
EOS provenance, water-property source, convergence evidence and assumptions. Compare a product
limit only on the same quantity, temperature and water basis. `isOnSpec()` does not perform this
assessment.

The synthetic API and preservation checks are in
[OilVapourPressureWaterBasisTest](../../neqsim-process/src/test/java/neqsim/standards/oilquality/OilVapourPressureWaterBasisTest.java);
the original workflow is exercised by
[AstmD6377DocumentationTest](../../neqsim-process/src/test/java/neqsim/standards/oilquality/AstmD6377DocumentationTest.java).
These are software regressions, not fabricated laboratory validation data.

## API Contract

| Operation | Supported use |
|---|---|
| `setReferenceTemperature(value, unit)` | Converts the supplied temperature to the internal Celsius reference |
| `setMethodRVP(RvpMethod)` | Selects the result returned as `RVP` |
| `setMethodRVP(String)` | The same with a label or enum name; an unknown label throws |
| `calculate()` | Populates TVP, VPCR4, and the two direct correlations |
| `getRvpResult()` | Returns the selected structured result |
| `getRvpResult(method)` | Returns a named structured result; water-free variants are evaluated lazily |
| `getWaterSaturationPressure(temperatureK)` | IAPWS-IF97 pure-water saturation pressure in bara (273.15–647.096 K) |
| `getValue("RVP", pressureUnit)` | Converts the selected method result from bara |
| `getValue("TVP", pressureUnit)` | Converts the EOS bubble-point result from bara |
| `getMethodRVP()` | Returns the selected legacy method label |

The legacy string setter rejects unknown labels, like the enum. A structured result is valid only
when its value is finite and positive. It does not establish laboratory repeatability, regulatory acceptance, or fitness for a
specific product specification.

## Engineering Validation Checklist

Before using a calculated vapor pressure:

1. Preserve a characterized source fluid and run the standard on a clone.
2. Confirm light ends were not lost during sampling or fluid preparation.
3. Document heavy-end characterization, equation of state, mixing rule, and water treatment.
4. Record the exact method label, reference temperature, and absolute pressure unit.
5. Compare against representative laboratory vapor-pressure data over the operating envelope.
6. Apply the actual product or custody-transfer limit outside `isOnSpec()`.
7. Treat discrepancies as model or characterization evidence, not as a reason to tune silently.

## Related Documentation

- [Oil quality standards overview](oil_quality_standards.md)
- [Standards package overview](README.md)
- [TVP and RVP study](../examples/TVP_RVP_Study.md)
