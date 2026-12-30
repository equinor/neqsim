---
title: "ChlorideSCCAssessment — Chloride Stress Corrosion Cracking"
description: "API reference for ChlorideSCCAssessment — chloride stress corrosion cracking risk evaluation for austenitic and duplex stainless steels per NORSOK M-001, ISO 15156-3, EFC 17, and MTI Publication 15."
---

# ChlorideSCCAssessment

**Package:** `neqsim.process.corrosion`

**Standards:** NORSOK M-001 Rev 6, ISO 15156-3, EFC 17, MTI Publication 15

Evaluates whether an alloy is susceptible to chloride-induced stress corrosion cracking (Cl-SCC) based on temperature, chloride concentration, and material type. Each alloy family has a defined temperature–chloride envelope beyond which SCC risk is unacceptable.

## Supported Material Types

The name or UNS number gives the alloy family. Upper and lower case, spaces and hyphens do not matter.

| Family | Names that are known | Highest temperature without oxygen | With oxygen |
|--------|----------------------|------------------------------------|-------------|
| 304/316 type | 304, 316, 321, 347, austenitic | 100 to 40°C, see the table below | 25°C lower |
| 13Cr | 13Cr, S41000 | 150°C (up to 50,000 mg/L), 120°C (up to 100,000), 90°C | Same number, but the limit is for water without oxygen |
| Super 13Cr | Super 13Cr, S13Cr, supermartensitic, S41425, S41426 | As 13Cr | As 13Cr |
| 22Cr duplex | 22Cr, duplex, 2205, S31803, S32205 | 232°C (up to 50,000 mg/L), 200°C (up to 120,000), 150°C | At most 100°C |
| 25Cr super duplex | 25Cr, super duplex, 2507, S32750, S32760, Zeron 100 | 232°C (up to 120,000 mg/L), 200°C | At most 110°C |
| 6Mo | 6Mo, 254 SMO, S31254, AL-6XN, N08367, N08926, super austenitic | 120°C | 120°C |
| Nickel alloy | 625, C-276, C-22, Inconel, Hastelloy | 350°C | 350°C |
| Titanium | Titanium, R5xxxx | Not susceptible | Not susceptible |
| Carbon and low-alloy steel | Carbon, CS, C-Mn, low alloy, CrMo, API 5L, X42 to X80, A106, A333, A516 and similar | Not susceptible | Not susceptible |
| 904L, alloy 825 | 904L, N08904, 825, Incoloy | Not assessed | Not assessed |
| Any other name | | Not assessed | Not assessed |

**Sources.** The limits with oxygen for duplex and the limit for 6Mo are the safe limits for the worst conditions
offshore in Drugli and Rogne,
[Application limits for high alloy stainless steels with respect to chloride stress corrosion cracking](https://www.taylorfrancis.com/chapters/edit/10.1201/9780138748104-16/application-limits-high-alloy-stainless-steels-respect-chloride-stress-corrosion-cracking-drugli-rogne):
60°C for 316L, 100°C for 22Cr, 110°C for super duplex and 120°C for 6Mo.
[TWI](https://twi-global.com/technical-knowledge/faqs/faq-how-might-the-operating-temperature-limits-of-austenite-ferrite-grades-of-stainless-steel-be-increased)
gives 100°C and 110°C from NORSOK for duplex. These limits are for salt and air on the outside of equipment. Inside a
pipe they are an estimate. The other limits are the ones NeqSim used before. Check the final selection against the
project standard.

**Not assessed** means that NeqSim has no verified limit for the name. `isAssessed()` is then false,
`isSCCAcceptable()` is false and the limits are NaN. `runMaterialsReview` gives a warning. It never uses the limit of
another steel instead.

This check is only for cracking. Pitting and crevice corrosion in seawater with oxygen can start at a much lower
temperature, also for 25Cr, 6Mo and (above about 80°C) titanium.

`getRecommendedUpgrade()` gives the first stronger alloy that is below its own limit in the same service.

**Migration from 3.32.0.** "Super 13Cr" was read as super duplex, 6Mo, 904L, 825, titanium and unknown names as 316L,
and duplex had the same limit with and without oxygen. Repeat earlier reviews of these materials.

## Risk Classification

Risk is based on the **temperature margin** (operating temperature minus maximum allowable temperature):

| Margin | Risk Level |
|--------|-----------|
| < −30°C | Low |
| −30°C to −10°C | Medium |
| −10°C to 0°C | High |
| ≥ 0°C | Very High |

## Quick Start

### Java

```java
import neqsim.process.corrosion.ChlorideSCCAssessment;

ChlorideSCCAssessment scc = new ChlorideSCCAssessment();
scc.setMaterialType("316L");
scc.setTemperatureC(80.0);
scc.setChlorideConcentrationMgL(50000);
scc.setOxygenPresent(true);
scc.setStressRatio(0.8);
scc.evaluate();

System.out.println("SCC Acceptable: " + scc.isSCCAcceptable());
System.out.println("Risk Level: " + scc.getRiskLevel());
System.out.println("Max Allowable T: " + scc.getMaxAllowableTemperatureC() + " °C");
System.out.println("Temperature Margin: " + scc.getTemperatureMarginC() + " °C");
System.out.println("Recommended Upgrade: " + scc.getRecommendedUpgrade());
```

### Python

```python
from neqsim import jneqsim

ChlorideSCC = jneqsim.process.corrosion.ChlorideSCCAssessment

scc = ChlorideSCC()
scc.setMaterialType("316L")
scc.setTemperatureC(80.0)
scc.setChlorideConcentrationMgL(50000)
scc.setOxygenPresent(True)
scc.evaluate()

print(f"Acceptable: {scc.isSCCAcceptable()}")
print(f"Risk: {scc.getRiskLevel()}")
print(f"Upgrade to: {scc.getRecommendedUpgrade()}")
```

## Input Parameters

| Method | Type | Default | Description |
|--------|------|---------|-------------|
| `setTemperatureC(double)` | double | 60.0 | Operating temperature (°C) |
| `setChlorideConcentrationMgL(double)` | double | 0.0 | Chloride concentration (mg/L) |
| `setMaterialType(String)` | String | "316L" | Alloy type: "304L", "316L", "13Cr", "Super 13Cr", "6Mo", "22Cr", "25Cr", "Alloy 625", "Titanium" |
| `setStressRatio(double)` | double | 0.8 | Applied stress as fraction of yield (0–1) |
| `setOxygenPresent(boolean)` | boolean | false | Dissolved O2 present (> 10 ppb) — lowers the limit for 304/316, 22Cr and 25Cr |
| `setAqueousPH(double)` | double | 7.0 | pH of aqueous phase |

## Output Methods

| Method | Return Type | Description |
|--------|-------------|-------------|
| `isAssessed()` | boolean | False when no limit is available for the material |
| `isSCCAcceptable()` | boolean | Whether SCC risk is acceptable; false when not assessed |
| `getRiskLevel()` | String | "Low", "Medium", "High", "Very High", "Not susceptible" or "Not assessed" |
| `getMaxAllowableTemperatureC()` | double | Maximum allowable temperature for this material + chloride level |
| `getMaxAllowableChlorideMgL()` | double | Maximum allowable chloride for this material + temperature |
| `getTemperatureMarginC()` | double | Operating T minus max allowable T (negative = margin available) |
| `getRecommendedUpgrade()` | String | Suggested material upgrade if risk is unacceptable |
| `getNotes()` | List&lt;String&gt; | Assessment notes and warnings |
| `toMap()` | Map | All results as a LinkedHashMap |
| `toJson()` | String | Complete JSON report |

## Typical Temperature–Chloride Limits

These are approximate limits for austenitic stainless steels (316L):

| Chloride (mg/L) | Max T (°C) without O2 | Max T (°C) with O2 |
|------------------|------------------------|---------------------|
| up to 50 | 100 | 75 |
| 50 to 200 | 80 | 55 |
| 200 to 1,000 | 60 | 35 |
| 1,000 to 10,000 | 50 | 25 |
| > 10,000 | 40 | 15 |

The limits of the other alloys are in the first table.

## Related Documentation

- [NorsokM001MaterialSelection](norsok_m001_material_selection) — Full material selection framework
- [CO2CorrosionMaterialSelection](co2_corrosion_material_selection) — CRA selection hierarchy
- [SourServiceAssessment](sour_service_assessment) — Sour service evaluation per ISO 15156
