---
title: "Diagnosing Control-Valve Capacity Reserve"
description: "Use NeqSim's ValveCapacityReserveAssessment to compare measured and expected liquid control-valve capacity reserve from normal and saturated operating points."
keywords: "control valve, capacity reserve, Cv, IEC 60534-2-1, valve travel, actuator, positioner, fouled trim, process diagnostics"
---

A controller at its upper output clamp while the controlled variable continues in the wrong
direction can indicate that the valve is not delivering the capacity expected at full command.
\`ValveCapacityReserveAssessment\` turns normal and saturated operating observations into a
repeatable screening result. It estimates the implied flow coefficient at both points, compares
the observed reserve with the valve's inherent characteristic, and reports a verdict.

This assessment supports troubleshooting. The screening result is not valve sizing or design
certification.

## Calculation basis

For non-choked, non-flashing liquid flow, the class uses the IEC 60534-2-1 form

$$Q=N_1 C_v\sqrt{\frac{\Delta p_v}{SG}}$$

where \(Q\) is the liquid volume flow in m³/h, \(C_v\) is the US flow coefficient,
\(\Delta p_v\) is the valve pressure drop in bar, \(SG\) is liquid specific gravity relative to
water at flowing conditions, and \(N_1=0.865\).

When the valve pressure drop is not measured directly, \`assess(...)\` subtracts an upstream
train loss from the total available head:

$$\Delta p_v(Q)=H_{\mathrm{total}}-\Delta p_{\mathrm{up,ref}}\left(\frac{Q}{Q_{\mathrm{ref}}}\right)^2$$

The observed and expected reserve factors are

$$R_{\mathrm{observed}}=\frac{C_{v,\mathrm{saturated}}}{C_{v,\mathrm{normal}}}$$

$$R_{\mathrm{expected}}=\frac{C_v(1)}{C_v(x_{\mathrm{normal}})}$$

For a linear characteristic, \(C_v(x)=C_{v,\max}x\). For an equal-percentage characteristic,
\(C_v(x)=C_{v,\max}R^{x-1}\), where \(R\) is the rangeability and \(x\) is the opening fraction.

## Inputs and units

| Input | Meaning | Unit or range |
|---|---|---|
| \`cvMax\` | Rated maximum valve coefficient | US \(C_v\) |
| \`normalOpeningPercent\` | Controller output or valve opening at normal operation | \(0 < x \le 100\)% |
| \`normalFlowM3h\` | Normal liquid volume flow | m³/h |
| \`saturatedFlowM3h\` | Flow while the output is saturated at 100% | m³/h |
| \`totalHeadBar\` | Head available across the valve plus upstream train | bar |
| \`upstreamDropBar\` | Upstream-train drop at the reference flow | bar |
| \`upstreamReferenceFlowM3h\` | Reference flow for the upstream loss | m³/h |
| \`specificGravity\` | Liquid density relative to water | positive, dimensionless |
| \`characteristic\` | \`LINEAR\` or \`EQUAL_PERCENTAGE\` | enum |
| \`rangeability\` | Equal-percentage rangeability | greater than 1 |

Use operating points for the same valve, trim, fluid basis, and flow path. Prefer measured
pressure drop across the valve when it is available; the current API otherwise uses the
quadratic upstream-loss estimate shown above.

## Executable Java example

This example is exercised by
[\`ValveCapacityReserveAssessmentTest#saturatedValveWithoutReserveIsFlagged\`](../../neqsim-process/src/test/java/neqsim/process/diagnostics/ValveCapacityReserveAssessmentTest.java).

\`\`\`java
import neqsim.process.diagnostics.ValveCapacityReserveAssessment;
import neqsim.process.diagnostics.ValveCapacityReserveAssessment.Characteristic;
import neqsim.process.diagnostics.ValveCapacityReserveAssessment.Result;
import neqsim.process.diagnostics.ValveCapacityReserveAssessment.Verdict;

Result assessment = ValveCapacityReserveAssessment.assess(
    17.2,
    57.0,
    4.82,
    4.4,
    2.5,
    0.8,
    5.39,
    1.014,
    Characteristic.EQUAL_PERCENTAGE,
    50.0);

double observedReserve = assessment.getObservedReserveFactor();
double expectedReserve = assessment.getExpectedReserveFactor();
double fractionOfRatedCv = assessment.getFractionOfCvMax();
Verdict verdict = assessment.getVerdict();

if (verdict != Verdict.NO_RESERVE) {
  throw new IllegalStateException("Expected a no-reserve screening verdict");
}
\`\`\`

For these inputs, the normal and saturated valve drops are about 1.860 and 1.967 bar. The
calculated results are:

| Result | Value |
|---|---:|
| Implied normal \(C_v\) | 4.114 |
| Implied saturated \(C_v\) | 3.652 |
| Saturated fraction of rated \(C_v\) | 0.212 |
| Observed reserve factor | 0.888 |
| Expected reserve factor | 5.377 |
| Verdict | \`NO_RESERVE\` |

The valve passes slightly less flow at full command than at its normal point even though the
equal-percentage characteristic predicts substantially more capacity. That pattern is consistent
with limited travel, a restricted or fouled trim, or a positioner or actuator problem. It does
not by itself identify which cause is present.

## Interpreting verdicts

| Verdict | Class rule | Engineering use |
|---|---|---|
| \`NO_RESERVE\` | Observed reserve is below 1.25 while expected reserve is above 1.25 | Confirm actual stem travel, positioner feedback, actuator supply, trim condition, and pressure taps |
| \`REDUCED_RESERVE\` | Observed reserve is below 75% of expected reserve | Investigate degradation and measurement consistency before changing the design basis |
| \`ADEQUATE_RESERVE\` | Neither reduced-reserve rule is triggered | The two operating points do not show a clear reserve shortfall; continue process-side diagnosis |

These thresholds are screening rules implemented by the class, not IEC acceptance limits.

## Assumptions and limits

- The liquid equation applies to non-choked, non-flashing liquid service. It does not model
  flashing, cavitation, viscosity, or reducer effects.
- The upstream-train loss is assumed to scale with flow squared, and total available head is
  assumed unchanged between the two observations.
- \`assess(...)\` uses the liquid equation. \`twoPhaseMassCapacityFactor(...)\` is a separate
  homogeneous-mixture screening helper; it does not turn the assessment into a qualified
  two-phase valve-sizing method.
- The result depends on representative flow, pressure, density, opening, rated \(C_v\), and
  characteristic data. Validate instruments and valve data before diagnosing hardware.
- A low reserve identifies a capacity symptom, not the root cause. Confirm mechanical travel and
  process restrictions with independent evidence before maintenance or design decisions.

## Related documentation and source

- [Screening and sizing calculators](screening_calculators.md)
- [Valve equipment guide](equipment/valves.md)
- [\`ValveCapacityReserveAssessment\` source](../../neqsim-process/src/main/java/neqsim/process/diagnostics/ValveCapacityReserveAssessment.java)
