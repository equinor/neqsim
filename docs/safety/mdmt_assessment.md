---
title: "MDMT Assessment per ASME UCS-66"
description: "Minimum design metal temperature screening with MDMTCalculator: UCS-66 curves A to D, UCS-66.1 reduction for low stress, limits of the method, and the check against an API 521 blowdown."
---

# MDMT Assessment per ASME UCS-66

`neqsim.process.safety.mdmt.MDMTCalculator` evaluates whether a vessel's
material selection is acceptable for the lowest temperature reached during
blowdown, autorefrigeration, or cold-vapour upset.

## Method

ASME BPVC Section VIII Div. 1, UCS-66 gives the coldest metal temperature at which
carbon and low-alloy steel may be used without impact testing. The calculator follows two steps.

1. **Base temperature.** Fig. UCS-66 gives a temperature for the governing thickness on one of
   four curves. The notes to the figure assign each material and heat treatment to a curve.
2. **Reduction for low stress.** Fig. UCS-66.1 allows a colder temperature when the stress is
   below the allowable stress. The stress ratio is
   $r = t_r E^{*} / (t_n - c)$, the required thickness over the thickness that is there.

$$
T_{MDMT} = \max\left(-48\,^{\circ}\mathrm{C},\; T_{UCS\text{-}66}(t) - \Delta T(r)\right)
$$

| Curve | Examples |
|---|---|
| A | Steel that is not listed for another curve, SA-105 flanges as forged |
| B | SA-516 Gr 65 and 70 not normalized, SA-106 Gr B pipe |
| C | SA-516 Gr 55 and 60 not normalized |
| D | SA-516 normalized (all grades), SA-537 |

Base temperature in °C from the calculator:

| Thickness, mm | A | B | C | D |
|---|---:|---:|---:|---:|
| 10 | -7.8 | -28.9 | -48.0 | -48.0 |
| 25.4 | 20.5 | -0.8 | -19.5 | -34.1 |
| 38.1 | 30.9 | 10.4 | -10.5 | -25.1 |
| 50.8 | 37.0 | 17.2 | -3.9 | -19.0 |
| 100 | 46.9 | 31.1 | 11.1 | -4.1 |

Reduction in °C:

| Stress ratio | 1.0 | 0.9 | 0.8 | 0.7 | 0.6 | 0.5 | 0.4 | 0.35 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Reduction, °C | 0 | 5.6 | 11.1 | 16.7 | 22.2 | 32.6 | 51.1 | 77.8 |

## Code pattern

```java
// SA-516 Gr 70, not normalized: curve B. Governing thickness in mm.
MDMTCalculator calc = new MDMTCalculator(MDMTCalculator.MaterialCurve.B, 38.0);
calc.setStressRatio(0.65);                // stress / allowable stress
double mdmtC = calc.getMDMT_C();          // about -9 °C

double coldestWallC = -20.0;              // from DepressurizationResult.minWallTemperatureK
double marginC = 5.0;                     // project margin
boolean ok = calc.isAcceptable(coldestWallC - marginC); // false
String report = calc.report(coldestWallC);
List<String> warnings = calc.getWarnings();
```

## Basis and limits

- The curves are published polynomial fits of Fig. UCS-66. The reduction is a table with linear
  interpolation. Both agree with points read from the figures and printed vessel calculations
  within about 1 °C. They were **not** checked against a licensed copy of the code. Confirm the value
  in the code edition of the project before you select a material.
- **Above 100 mm** the calculator returns 50 °C and a warning. Welded parts then need impact
  testing for a colder MDMT.
- **Stress ratio 0.35 and lower:** UCS-66(b)(3) has its own rule, which may allow colder metal.
  The calculator does not apply it. It gives a warning and stops at -48 °C.
- Not covered: PWHT credit, UG-20(f), impact tested steel, stainless steel (UHA-51), API 579 and
  EN 13445.
- NeqSim 3.32.0 and older give temperatures that are too cold, by up to about 30 °C. Do not use
  `MDMTCalculator` in those versions.

## Applicable standards

| Standard | Scope |
|----------|-------|
| ASME BPVC VIII Div. 1 UCS-66 | Carbon and low-alloy steel exemption curves |
| ASME BPVC VIII Div. 1 UCS-66.1 | Temperature reduction for low stress |
| API 579-1 / ASME FFS-1 | Fitness-for-service brittle-fracture assessment |
| EN 13445-2 | European pressure-vessel material rules |
| NORSOK M-001 | Material selection for petroleum installations |

## See also

- [Depressurization per API 521](depressurization_per_API_521.md)
- [Dispersion and Consequence Analysis](dispersion_and_consequence.md)
