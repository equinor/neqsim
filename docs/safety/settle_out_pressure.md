---
title: "Compressor settle-out pressure and temperature"
description: "Common pressure and temperature after a compressor trip with SettleOutPressureAnalyzer: energy balance, effect of the steel, which volumes to include, and which result to use for pressure rating and for minimum temperature."
---

# Compressor settle-out pressure and temperature

When a compressor stops, the gas on the high-pressure side flows back to the low-pressure side until the pressure is
the same everywhere. This common pressure is the settle-out pressure. It can be higher than the low-pressure side is
designed for. The gas can also become cold, because it expands.

`neqsim.process.safety.settleout.SettleOutPressureAnalyzer` calculates both. It is a screening tool: all volumes are
connected, have the same gas composition and reach one common state.

## Two results, two uses

| Result | Meaning | Use it for |
|---|---|---|
| `getSettleOutPressureBara()`, `getSettleOutTemperatureK()` | Right after the trip, before the steel has heated the gas | Low temperature: steel, hydrates and liquid |
| `getRatingCheckPressureBara()`, `getRatingCheckTemperatureK()` | After the steel and the surroundings have heated the gas | Pressure rating, relief and start-up pressure |

The verdict and the margin use the rating check pressure.

## Method

The amount of gas $n_i$ in each volume $V_i$ comes from its pressure and temperature. With no heat from the steel, the
total volume and the total internal energy do not change:

$$
V = \sum_i V_i, \qquad n = \sum_i n_i, \qquad U = \sum_i n_i\, u(T_i, p_i)
$$

A flash at constant volume and internal energy then gives the common temperature and pressure, also when liquid is
formed.

An average of the start temperatures is right only for an ideal gas. In a real gas the molecules attract each other, so
the gas gets colder when it expands. The error is small for a small pressure ratio and large for a large one. Results with
the Peng-Robinson equation:

| Low side | High side | Average temperature | Energy balance |
|---|---|---|---|
| Methane, 20 m³, 60 bara, 30 °C | 10 m³, 120 bara, 90 °C | 79.8 bara, 56.8 °C | 79.5 bara, 56.1 °C |
| Methane, 30 m³, 10 bara, 30 °C | 10 m³, 200 bara, 60 °C | 59.5 bara, 56.1 °C | 50.3 bara, 15.5 °C |
| Methane, 50 m³, 30 bara, 5 °C | 20 m³, 250 bara, 40 °C | 90.3 bara, 31.6 °C | 74.4 bara, -4.1 °C |

CoolProp gives 56.1, 16.2 and -5.0 °C for the same energy balances.

The steel then gives heat back to the gas, and the pressure rises. The rating check therefore uses the pressure at the
average of the start temperatures. If the gas can become warmer than that, for example from hot casings or sun, give the
temperature with `setWarmUpTemperature`. A lower value has no effect.

Without `setGas`, the gas is ideal and the average temperature is used for both results. Do not use that temperature as
the lowest temperature.

## Example

```java
SystemInterface gas = new SystemPrEos(293.15, 50.0);
gas.addComponent("methane", 0.88);
gas.addComponent("ethane", 0.08);
gas.addComponent("CO2", 0.04);
gas.setMixingRule("classic");

SettleOutPressureResult result = new SettleOutPressureAnalyzer().setGas(gas)
    .addVolume("suction", 30.0, "m3", 20.0, "bara", 30.0, "C")
    .addVolume("discharge", 12.0, "m3", 180.0, "bara", 40.0, "C")
    .setProtectedPressureRating(65.0, "bara")
    .analyze();

double coldest = result.getSettleOutTemperatureK() - 273.15; // 0.8 °C, at 57.1 bara
double highestPressure = result.getRatingCheckPressureBara(); // 68.9 bara, at 38.1 °C
SettleOutVerdict verdict = result.getVerdict();              // EXCEEDS_RATING
```

The pressure right after the trip is below the rating of 65 bara. When the gas is warm again, it is above.

## Which volumes to include

Include all gas between the valves that close at the trip:

- suction side: scrubber above the liquid level, suction piping and casing;
- discharge side: casing, discharge piping, cooler and discharge scrubber up to the check valve or shutdown valve;
- recycle and anti-surge piping, and all stages that are connected through open valves.

Leave out the volume of liquid. A check valve that leaks connects more volume than planned. Test that case too.

## Limits

- The gas can locally be much colder than the settle-out temperature, for example after an anti-surge valve that opens
  against a large pressure difference.
- The composition is the same in all volumes. Side streams between stages are not included.
- The time to settle out and the heat flow from the steel are not calculated.
- The result has a warning when there is liquid at settle-out, or when the energy balance could not be solved. In the last
  case `getTemperatureBasis()` is `MOLE_WEIGHTED_AVERAGE`, and the temperature is not a lowest temperature.

## Related documentation

- [MDMT Assessment](mdmt_assessment.md): check of the steel at the lowest temperature
- [Trapped inventory calculator](trapped_inventory_calculator.md)
- [Depressurization per API 521](depressurization_per_API_521.md)
