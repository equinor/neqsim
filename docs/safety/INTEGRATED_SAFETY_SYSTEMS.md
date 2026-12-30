---
title: Integrated Safety Systems Demonstration
description: Run and interpret NeqSim's test-source ESD, HIPPS, PSV, blowdown, flare, and monitoring demonstration without treating its labels as verified safety integrity.
---

# Integrated Safety Systems Demonstration

> **Screening boundary:** this test-source demonstration shows how NeqSim objects can be
> connected and sequenced. It does not verify a safety instrumented function (SIF), assign
> safety integrity level (SIL) credit, size a relief or blowdown system, qualify a flare, or
> establish a project design basis.

The maintained entry point is
[`IntegratedSafetySystemExample.java`](../../neqsim-process/src/test/java/neqsim/process/util/example/IntegratedSafetySystemExample.java).
It is under `neqsim-process/src/test`, so its controllers, setpoints, scenario resets, and printed SIL labels
are illustrative test software rather than production safety-system implementations.

## Run the maintained example

From the repository root, compile the test sources and run the exact class on the test
classpath:

```bash
./mvnw -q -DskipTests test-compile exec:java \
  -Dexec.classpathScope=test \
  -Dexec.mainClass=neqsim.process.util.example.IntegratedSafetySystemExample
```

Run the command from the exact repository revision used for a study and retain that revision
with the output. A successful process exit only demonstrates that the scenario executed; it
does not validate the engineering assumptions or confer safety credit.

## Model assembled by the source

| Element | Source configuration | Interpretation |
| --- | --- | --- |
| Feed | SRK gas mixture, 15,000 kg/h | Synthetic demonstration fluid and rate |
| HIPPS path | Two pressure transmitters and one throttling valve | Both readings must meet the configured threshold before the controller commands closure |
| ESD path | Pressure transmitter, temperature transmitter, manual push button, inlet valve, and blowdown valve | Simple OR trigger followed by valve commands |
| Vessel path | Separator with gas-out pressure and temperature measurements | Process object used by the scenarios |
| Relief path | `SafetyValve` connected to the separator gas outlet | Illustrates the NeqSim valve API; it is not a certified sizing case |
| Disposal path | Blowdown and PSV outlets mixed into a `Flare` | Demonstrates object connectivity, not flare-network hydraulics or radiation acceptance |

The example uses four sequential scenarios:

1. normal monitoring at a 55 bara feed condition;
2. a 70 bara feed-pressure case that invokes the HIPPS controller;
3. manual ESD activation with a transient separator and blowdown valve; and
4. a 75 bara feed-pressure case intended to exercise the PSV path.

The same object graph is reset and reused. Treat the results as a software demonstration, not
as four independent, validated process-safety cases.

## Setpoints and voting logic

The values below are constants in the maintained source. They are not recommendations.

| Function label in the source | Configured value | What the code actually establishes |
| --- | ---: | --- |
| High-pressure alarm | 55 bara | A reported threshold; no alarm reliability calculation is performed |
| High-high pressure / ESD | 58 bara | One pressure trigger in an OR expression |
| HIPPS activation | 60 bara | Both pressure-transmitter values must be at or above the threshold |
| PSV set pressure | 65 bara | Input to the demonstration `SafetyValve` |
| PSV full-open pressure | 67 bara | Demonstration valve input |
| Fire detection | 150 °C | Two of three temperature readings are required by the detector scaffold |

A 2oo2 vote means both channels must vote to trip. It does not, by itself, establish SIL 3.
SIL verification requires an agreed demand mode and architecture, device failure data,
diagnostic coverage, common-cause treatment, proof-test assumptions, independence,
systematic-capability evidence, and a documented PFDavg or PFH calculation. None of those
calculations is performed here.

The controller methods issue valve commands directly when their conditions are met. Constants
named as closure times and the loop time steps must not be read as demonstrated actuator
stroke-time performance. Likewise, the example's fire-detector scaffold is not driven through
a separate fire scenario.

## Engineering limits

Do not use the example output to claim any of the following:

- credited IPL, SIF, ESD, HIPPS, alarm, or operator risk reduction;
- relief-device capacity, certified set pressure, accumulation, backpressure, or disposal
  adequacy;
- blowdown duration, minimum metal temperature, fire-case adequacy, or flare radiation;
- sensor coverage, voting independence, final-element response, or cause-and-effect approval;
- proof-test interval, spurious-trip rate, PFDavg, PFH, SIL, or regulatory compliance.

For engineering work, define credible scenarios and boundary conditions, execute the process
transient with stable calculation identities, validate device and final-element models against
project data, and complete the applicable HAZOP/LOPA, SRS, relief, flare, and functional-safety
lifecycle outside this demonstration.

## Related documentation

- [Layered safety architecture](layered_safety_architecture.md)
- [HIPPS implementation boundaries](hipps_implementation.md)
- [PSV dynamic sizing example](psv_dynamic_sizing_example.md)
- [Relief-valve sizing screening](relief_valve_sizing_api.md)
- [API 521 depressurization workflow](depressurization_per_API_521.md)
