---
title: "Mixing Rules Package"
description: "Source-verified NeqSim mixing-rule selection, binary-interaction parameters, CPA defaults, and executable SRK usage."
keywords: "NeqSim, mixing rule, EosMixingRuleType, binary interaction parameter, kij, Huron-Vidal, Wong-Sandler, CPA"
---

Mixing rules define how pure-component equation-of-state parameters combine in a mixture. Select
the rule before initialization or a flash, then reapply any custom interaction parameters. Prefer
the named `EosMixingRuleType` constants because they make model intent explicit and avoid ambiguous
legacy integers.

## Selection contract

`EosMixingRuleType` is the source of truth for cubic-EOS mixing-rule identifiers:

| Named rule | Legacy value |
| --- | ---: |
| `NO` | 1 |
| `CLASSIC` | 2 |
| `CLASSIC_HV` | 3 |
| `HV` | 4 |
| `WS` | 5 |
| `CPA_MIX` | 7 |
| `CLASSIC_T` | 8 |
| `CLASSIC_T_CPA` | 9 |
| `CLASSIC_TX_CPA` | 10 |
| `SOREIDE_WHITSON` | 11 |
| `CLASSIC_T2` | 12 |

Legacy value 5 selects Wong-Sandler; values 7, 9, and 10 are CPA-family rules with different
interaction-parameter dependencies. They are not interchangeable aliases. Use the
[detailed mixing-rule guide](../mixing_rules_guide) and
[INTER-table guide](../inter_table_guide) to verify the parameter family, provenance, and
qualification required by a model.

For model-name-driven builders, `EosMixingRuleType.defaultForModel(...)` currently selects
`CLASSIC_TX_CPA` for names containing `CPA`, `HV` for names containing `UMR`, and
`CLASSIC` otherwise. This is a routing default, not evidence that the selected parameter set is
qualified for a particular fluid or operating range.

## Classical one-fluid rule

The classical rule with database binary-interaction parameters is:

$$a_m=sum_isum_j x_i x_jsqrt{a_i a_j}(1-k_{ij}),qquad b_m=sum_i x_i b_i.$$

`NO` uses the same form with all binary-interaction parameters set to zero. `CLASSIC` loads
the applicable database values. A custom pair value is set through
`SystemInterface.setBinaryInteractionParameter(...)` after selecting the rule.

## Complete Java 17 example

<!-- mixing-rule-package-example: classic-custom-kij -->

The repository regression
[`MixingRulePackageDocumentationTest`](../../../neqsim-process/src/test/java/neqsim/documentation/MixingRulePackageDocumentationTest.java)
extracts this exact fence, compiles it with Java 17 source/target settings, enables assertions, and
runs `main`. Run it with:

`./mvnw -Dtest=MixingRulePackageDocumentationTest test`

```java
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.phase.PhaseEos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Runs a source-verified classical SRK mixing-rule example.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
public final class MixingRulePackageQuickStart {
  /** Utility class. */
  private MixingRulePackageQuickStart() {}

  /**
   * Build, flash, and verify a methane/CO2 mixture with a custom binary parameter.
   *
   * @param args command-line arguments; unused
   */
  public static void main(String[] args) {
    SystemInterface fluid = new SystemSrkEos(298.15, 50.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("CO2", 0.10);
    fluid.setMixingRule(EosMixingRuleType.CLASSIC);
    fluid.setBinaryInteractionParameter("methane", "CO2", 0.12);

    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();

    PhaseEos phase = (PhaseEos) fluid.getPhase(0);
    double appliedKij =
        phase.getMixingRule().getBinaryInteractionParameter(0, 1);
    double densityKgPerM3 = phase.getDensity("kg/m3");

    assert Math.abs(appliedKij - 0.12) < 1.0e-12;
    assert Double.isFinite(densityKgPerM3);
    assert densityKgPerM3 > 0.0;
  }
}
```

The example verifies API selection and propagation of one synthetic parameter. The value `0.12`
is not a fitted recommendation for methane/CO2 and must not be reused without independent
parameter provenance and validation.

## CPA and activity-coefficient rules

CPA systems require a CPA-family rule consistent with the owning system and parameter model.
`CLASSIC_TX_CPA` is the current model-name default for CPA-family builders, while lower-numbered
CPA rules expose narrower parameter dependencies. Do not infer a CPA rule from a generic label or
copy an integer from another EOS.

`CLASSIC_HV`, `HV`, and `WS` select distinct activity-coefficient coupling routes. They rely
on different parameter columns and conventions; the enum selection alone does not qualify those
parameters. See the [mathematical-model selection guide](../mathematical_models) for bounded model
selection and the [INTER-table guide](../inter_table_guide) for stored coefficients.

## Binary-interaction parameters

Use the system-wide setters so the selected pair value is propagated consistently to all current
EOS phases:

Use the name overload `fluid.setBinaryInteractionParameter("methane", "CO2", 0.12)` or the equivalent index overload `fluid.setBinaryInteractionParameter(0, 1, 0.12)`. The name and index overloads represent the same operation. Apply them only after components and
the intended mixing rule are present. A component that is added later gets its parameters at the next
flash, and the other pairs keep theirs ([details](../mixing_rules_guide#25-component-changes-after-configuration)).
Re-selecting a mixing rule reloads its parameter family, so
reapply custom values afterward.

## Related documentation

- [Detailed mixing-rule guide](../mixing_rules_guide)
- [INTER binary-parameter table](../inter_table_guide)
- [Mathematical-model selection](../mathematical_models)
- [Thermodynamics package](../README)
