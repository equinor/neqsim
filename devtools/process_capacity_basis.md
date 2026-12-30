# Reading a runProcess response

Inspect validation, balance evidence and truncation.omitted even on success.
The response budget removes echoed definitions and generated scripts before a
report that can fit. Set includeFullReport to true **inside processJson** for
the offline ZIP. It shares the budget. Register a model and request individual
variables if a complete artifact is too large.

Check `warnings` for `MIXER_PRESSURE_MISMATCH`. A mixer without a specified
outlet pressure uses the lowest active inlet pressure. If the spread exceeds
the mixer tolerance (default 0.5 bar), the warning names the active streams
and their pressures in bara. For example, `MP scrubber.liquidOut (20.0 bara)`
identifies the upstream vessel even when several outlets share the same
internal stream name. Confirm upstream pressure targets or model
the letdown valves explicitly. This warning leaves the calculation unchanged.

For both single and multi-area runs the separator screening basis is enabled
design gas volume flow when available. For example, 89 actual m³/h against
100 design m³/h gives 89%. This checks the sizing margin only. Independently
enabled limits can still govern. Without a usable design flow the runner
enables the existing gas-load checks. Calling enableCapacityConstraints()
directly retains that separate gas-load assessment. Check orientation,
liquid level, densities and K before interpreting a difference.

Compressor power with unit % has design value 100. A reading of 86.96
means 86.96% of available power. Read getPower("kW") for shaft duty and
verify the driver or mechanical rating before interpreting the margin.

## Reproduce a bounded study

In the experimental desktop profile pass this object as studyJson to
runOptimization. Each point rebuilds a single-area flowsheet. Up to 256
Cartesian points are evaluated. The grid is deterministic and only ranks
sampled points. A failed flash, warning, failed balance or missing value
rejects the point. So does a valve that raises the pressure, or a column
with estimated products: the point gets `feasible: false`, the message from
runProcess in `error`, and counts in `invalidTrialCount`. When no point is
feasible, `reason` tells why. Inspect history, atBounds, contributions and slack.
Rerun the chosen settings with runProcess before sizing.

```json
{
  "model": {
    "fluid":{"model":"SRK","temperature":298.15,"pressure":20,"mixingRule":"classic","components":{"methane":0.95,"CO2":0.05}},
    "process":[
      {"type":"Stream","name":"feed","properties":{"flowRate":[1000,"kg/hr"]}},
      {"type":"Compressor","name":"K","inlet":"feed","properties":{"outletPressure":[40,"bara"]}}
    ]
  },
  "algorithm":"grid",
  "variables":[{"path":"K.outletPressure","min":30,"max":50,"points":3}],
  "constraints":[{"path":"feed","method":"CO2_molPct","max":5.1},{"path":"K","method":"dischargeC","max":180}],
  "objective":[{"path":"K","method":"shaftKW","priceKey":"power"}],
  "utilities":{"power":0.1,"currency":"USD","unit":"USD/kWh","status":"assumed"}
}
```

Bounds inherit the unit in each existing [value,unit] setting. For columns
supply reboilerTemperature in K as required by the builder. The example
minimizes USD/h assuming unity motor efficiency. Supply an effective price
per shaft kWh for a different efficiency. Add dutyKW (absolute heater or
cooler duty), reboilerKW or shaftKW with explicit weight or priceKey. Use
flowKgHr and a negative weight for maximum yield. Numeric prices apply a cost only.

### Check a heating or cooling utility

For a single-stream Heater or Cooler, point a dutyKW objective's priceKey
at a utility object instead of a numeric price. For example, a cooling-water
entry under utilities can have the following fields.

```json
{"service":"cooling","medium":"water","supplyC":10,"returnC":20,"minApproachK":5,"price":0.02}
```

Use heating or cooling to match the signed duty. Specify the price per
thermal kWh in the study currency. The study echoes the utility definitions
and their shared status (assumed by default, or confirmed). Use identical
supply and return temperatures for an isothermal utility.

The screen compares the utility supply with the process outlet and the
utility return with the process inlet. For the example, cooling a 25 °C
feed to 15 °C gives 5 K at both ends. A 10 °C target gives zero at the
supply end and fails the 5 K requirement. Inspect supplyApproachK,
returnApproachK and approachSlackK in each contribution. Negative slack
excludes the point from best. Zero duty requires no utility.

These countercurrent terminal checks do not establish an internal pinch,
available flow, exchanger area or utility capacity. Check these separately.
Keep numeric prices for column reboilers, shaft work and other equipment.

For checkProductSpecs omit variables and objective. Each constraints entry
selects a unit by path and optionally a zero-based outletIndex (default 0).
Give min, max or both as numbers. Use "readOnly": true instead to read a value
without a limit. A constraint with neither is refused. TVP37_8Bara is bubble pressure at 37.8 °C.
VPCR4_37_8Bara uses ASTM D6377 VPCR4, distinct from ASTM D323.
CCT_C and CCB_bara use the PT envelope. HCdew_C and waterDew_C require
pressureBara. ISO6976_WI_MJ_m3_0_15 is superior real-gas Wobbe at 0 °C
volume and 15 °C combustion. CO2_molPct uses the overall wet composition.
For automation readbacks use a variable path and unit instead of method.

The reply has onSpec (true or false) and specificationTable with one row for each limit: value, unit, limits,
margin and pass or fail. A product off specification is a successful calculation with onSpec false and quality
gate warning. The status is error only when the process, or every property, could not be calculated.

A property that can not be calculated gives a row with the result "not calculated" and a note, and a warning. The
other limits are still checked:

| Limits | onSpec | specificationResult |
| --- | --- | --- |
| All calculated and met | true | on specification |
| At least one broken | false | off specification |
| None broken, at least one not calculated | left out | not fully checked |

The usual cases are CCT_C when the phase envelope can not be completed, such as hydrogen with a trace of water, and
waterDew_C for a fluid without water. For CCT_C the row then has lowestPossibleValue, the highest hydrocarbon dew
point of those at 10 to 70 bara. The cricondentherm is not lower than this. If it is above the limit, the limit is
broken for certain and the row says fail. If it is below, the limit is not proven to be met. In runOptimization a
point is rejected when a limit can not be calculated.

Published limits can be selected by name with "specification": {"set": "easeeGasH", "path": "export scrubber"}.

| Set | Limits | Source |
| --- | --- | --- |
| easeeGasH | Gross Wobbe index 49.01 to 56.97 MJ/m3 (0/15 °C), CO2 at most 2.5 mol%, hydrocarbon dew point at most -2 °C at any pressure, water dew point at most -8 °C at 70 bara | EASEE-gas CBP 2005-001, in ISO 13686:2013 annex H |
| northDakotaCrude | VPCR4 at 37.8 °C at most 0.9446 bara (13.7 psi) | North Dakota Industrial Commission order 25417 (2014) |

Use "leaveOut": ["waterDew_C"] for a dry feed without water, and constraints for other limits. The limits
in the sales or transport agreement apply, not these.

Limits are in the unit of the method (bara, C, kW, kg/hr, mol%, MJ/m3) unless
the constraint has its own unit. {"method":"TVP37_8Bara","max":100,"unit":"kPa"}
is the same limit as max 1.0 bara. Pressure, temperature and power are converted,
and value, slack and unit in the reading then use the given unit. Any other unit
is refused. Weights and prices always apply to the unit of the method.

Unknown field names are refused before the first trial, in the study and in each
variable, constraint and objective term. For example, "maximum" gives an error
that suggests "max". Use name or description for notes. When no point is
feasible, constraintSummary shows for each constraint how many trials were
evaluated and failed, and the value closest to the limit.

## Equipment and cost

Append JsonProcessBuilder.compressionTrain("A","feed",3,79,3,30,0.2)
to a process array for three equal-ratio stages from 3 to 79 bara with
30 °C intercooling and 0.2 bar loss. Route A-V1.liquidOut and A-V2.liquidOut
to condensate handling. Read pressureRatio, shaftKW and dischargeC on
A-K1 through A-K3. Match the actual suction pressure to the builder input.
Supply compressor efficiencies explicitly for a design study.

Set includeFullReport and includeEquipmentList. Example equipmentListOptions
costBasis keys are cepci (index), year, locationFactor, location, currency,
perUSD (currency units per USD) and status (assumed or confirmed).
Connections are listed separately to avoid adding fictitious package cost.
Review flags screen for a column at minimum bore, a wall over 10% of ID,
a shell wider than its module, ratio over four or discharge over 180 °C.
These are prompts for hydraulic and vendor review, not acceptance criteria.
