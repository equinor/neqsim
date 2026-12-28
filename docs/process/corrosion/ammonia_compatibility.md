---
title: "AmmoniaCompatibility — Ammonia Service Material Assessment"
description: "API reference for AmmoniaCompatibility — material compatibility assessment for ammonia service per CGA G-2.1, ASME B31.3, and API 660. Covers SCC of carbon steel in anhydrous NH3, water and oxygen limits, copper alloy restrictions, and temperature limits."
---

# AmmoniaCompatibility

**Package:** `neqsim.process.corrosion`

**Standards:** CGA G-2 / G-2.1, ASME B31.3, IGC Code, 49 CFR 173.315, API 660

Evaluates material suitability for anhydrous ammonia, aqueous ammonia, and ammonia-as-hydrogen-carrier service. Key concern is stress corrosion cracking (SCC) of carbon steel in anhydrous NH3. Oxygen from air causes it, and a little water inhibits it.

## Key Failure Mechanisms

| Mechanism | Material | Conditions |
|-----------|----------|------------|
| **NH3 SCC** | Carbon steel | Anhydrous NH3 with too little water (< 0.2 wt%) or with oxygen (> 2.5 ppm) |
| **Dissolution/SCC** | Copper alloys | Any ammonia concentration — copper alloys are incompatible |
| **Nitridation** | Carbon steel, low-alloy | Temperature > 300°C |
| **Caustic embrittlement** | Carbon steel | Concentrated aqueous NH3 at high temperature |

## Water and Oxygen Limits

For carbon steel in anhydrous ammonia, water is the inhibitor. Oxygen is not: it is the agent that causes the cracking.

| Condition | Limit in the class | Source |
|-----------|--------------------|--------|
| Water | at least 0.2 wt% (`setRequiredWaterWtPct`) | 49 CFR 173.315, for quenched and tempered steel. The IGC Code, 17.12, uses 0.1 wt% as one of its measures |
| Dissolved oxygen | at most 2.5 ppm by weight | Advice in the IGC Code, 17.12 |

- Purge air before filling. Do not add oxygen.
- Water protects the steel in contact with the liquid. It may not protect the vapor space.
- When water or oxygen is not given, `getMissingInputs()` names it. The materials review then gives a warning, not a pass.
- Aqueous ammonia and stainless steel do not need these limits.

This is screening. Use the governing code for the tank, vessel or pipe.

## Quick Start

### Java

```java
import neqsim.process.corrosion.AmmoniaCompatibility;

AmmoniaCompatibility nh3 = new AmmoniaCompatibility();
nh3.setTemperatureC(25.0);
nh3.setPressureBara(10.0);
nh3.setNh3ConcentrationWtPct(99.5);
nh3.setAnhydrous(true);
nh3.setMaterialType("Carbon steel");
nh3.setWaterContentWtPct(0.2);
nh3.setDissolvedO2Ppm(1.0);
nh3.setStressRatio(0.7);
nh3.setHardnessHRC(20.0);
nh3.setPwhtApplied(true);
nh3.evaluate();

System.out.println("Compatible: " + nh3.isCompatible());
System.out.println("Risk Level: " + nh3.getRiskLevel());
System.out.println("Mechanism: " + nh3.getPrimaryMechanism());
System.out.println("Water Adequate: " + nh3.isWaterInhibitorAdequate());
System.out.println("Max Temp: " + nh3.getMaxAllowableTempC() + " °C");
System.out.println("Recommended Material: " + nh3.getRecommendedMaterial());
```

### Python

```python
from neqsim import jneqsim

AmmoniaCompat = jneqsim.process.corrosion.AmmoniaCompatibility

nh3 = AmmoniaCompat()
nh3.setTemperatureC(25.0)
nh3.setPressureBara(10.0)
nh3.setNh3ConcentrationWtPct(99.5)
nh3.setAnhydrous(True)
nh3.setMaterialType("Carbon steel")
nh3.setWaterContentWtPct(0.2)
nh3.setDissolvedO2Ppm(1.0)
nh3.evaluate()

print(f"Compatible: {nh3.isCompatible()}")
print(f"Risk: {nh3.getRiskLevel()}")
print(f"Mechanism: {nh3.getPrimaryMechanism()}")
```

## Input Parameters

| Method | Type | Default | Description |
|--------|------|---------|-------------|
| `setTemperatureC(double)` | double | 25.0 | Temperature (°C) |
| `setPressureBara(double)` | double | 10.0 | Pressure (bara) |
| `setNh3ConcentrationWtPct(double)` | double | 99.5 | NH3 concentration (wt%) |
| `setAnhydrous(boolean)` | boolean | true | Anhydrous (true) or aqueous (false) |
| `setWaterContentWtPct(double)` | double | not given | Water content (wt%) |
| `setDissolvedO2Ppm(double)` | double | not given | Dissolved oxygen (ppm by weight) |
| `setRequiredWaterWtPct(double)` | double | 0.2 | Lowest accepted water content (wt%) |
| `setMaterialType(String)` | String | "Carbon steel" | Material: "Carbon steel", "316L", "Copper alloy", etc. |
| `setStressRatio(double)` | double | 0.8 | Applied stress / yield stress (0–1). Not used in the rating |
| `setPwhtApplied(boolean)` | boolean | false | Post-weld heat treatment applied |
| `setHardnessHRC(double)` | double | 22.0 | Maximum hardness (HRC) |

## Output Methods

| Method | Return Type | Description |
|--------|-------------|-------------|
| `isCompatible()` | boolean | Whether the material is compatible |
| `getRiskLevel()` | String | "Low", "Medium", "High", "Very High" |
| `getPrimaryMechanism()` | String | Dominant failure mechanism (e.g., "NH3 SCC", "Copper dissolution") |
| `isWaterInhibitorAdequate()` | boolean | Whether there is enough water |
| `isOxygenAcceptable()` | boolean | Whether the dissolved oxygen is low enough |
| `getMissingInputs()` | List&lt;String&gt; | Needed inputs that are not given |
| `getMaxAllowableTempC()` | double | Maximum allowable temperature (°C) |
| `getMaxAllowableHRC()` | double | Maximum allowable hardness (HRC) |
| `getRecommendedMaterial()` | String | Recommended material for the conditions |
| `getNotes()` | List&lt;String&gt; | Assessment notes |
| `toMap()` | Map | All results as a LinkedHashMap |
| `toJson()` | String | Complete JSON report |

## Ammonia as Hydrogen Carrier

For ammonia cracking / hydrogen production applications, consider:

- Cracking temperatures (400–900°C) require heat-resistant alloys
- Downstream H2-rich streams need `HydrogenMaterialAssessment` evaluation *(API 941 / ASME B31.12)*
- Residual NH3 in product H2 affects downstream material selection

## Related Documentation

- [SourServiceAssessment](sour_service_assessment) — H2S/sour service assessment
- [DensePhaseCO2Corrosion](dense_phase_co2_corrosion) — CCS pipeline corrosion
