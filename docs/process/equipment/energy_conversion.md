---
title: "Energy Conversion and Utility Equipment"
description: "Reference for NeqSim motors, generators, converters, energy-network solvers, thermal utility sources and consumers, and their typed energy-port contracts."
---

The `neqsim.process.equipment.energy` package supplies process units for conversion and allocation
of electrical power, shaft work, heat, and chemical energy. These units connect through typed
`EnergyPort` and `EnergyBus` objects and can be ordered explicitly in a `ProcessSystem` graph.

## Equipment selection

| Equipment | Primary role |
| --- | --- |
| `EnergyConverter` | Generic two-domain conversion with efficiency, capacity, idle loss, ramping, and trip state |
| `LoadMappedEnergyConverter` | Conversion with load-dependent efficiency |
| `ElectricMotor` | Electrical power to shaft work |
| `Generator` | Shaft work to electrical power |
| `Gearbox` | Shaft-work conversion with a speed ratio |
| `Inverter` | Electrical conversion with voltage and frequency quality |
| `Transformer` | Electrical conversion with a voltage ratio |
| `PrimeMover` | Chemical or fuel energy to shaft work |
| `CommittedEnergyGenerator` | Dispatchable generation with commitment constraints |
| `ThermalUtilitySource` | Typed heating or cooling utility supply |
| `ThermalUtilityConsumer` | Temperature-grade-aware thermal utility demand |
| `EnergyNetworkSolver` | Explicit `ProcessSystem` calculation node for one or more energy buses |

`MotorDriveTrain`, `MotorAssistedDriveTrain`, `CoupledProcessEnergySolver`, and the time-series
classes are orchestration services rather than equipment units. They coordinate the concrete
equipment above across shared buses, mechanical shafts, repeated process-energy iterations, or
time horizons.

## Electric motor driving compressors

Connect compressors directly to an `ElectricMotor` when a full energy network is not needed. The motor follows
their shaft power and reports electrical input, losses, `isOverloaded()` and capacity utilization.

```java
ElectricMotor motor = new ElectricMotor("export motor");
ElectricMotorDriver drive = new ElectricMotorDriver(12000.0, 1500.0, 0.96); // kW, rpm, efficiency
drive.setHasVFD(true);
motor.setPerformanceModel(drive);
motor.addPowerConsumer(compressor, 6.5);   // compressor speed / motor speed
motor.setTransmissionEfficiency(0.98);     // gear and coupling
process.add(motor);                        // after the compressors
process.run();
```

For a dynamic run, configure the shaft and switch off steady calculation. The compressors need a rotational
inertia, a performance chart and `setSolveSpeed(false)`.

```java
motor.configureShaft(1450.0, 300.0, 50.0, 2.0); // set point rpm, inertia kg m2, rpm/s, response s
motor.setCalculateSteadyState(false);
process.runTransient(0.1);
motor.setSpeedSetPoint(1350.0);
motor.setTripped(true);                     // power loss: the train coasts down
```

- The accelerating torque is motor torque minus load torque. Compressor inertia is referred to the motor shaft with
  the square of the gear ratio.
- Motor torque is limited by the performance model (constant torque below base speed, constant power above) and by
  the electrical supply when one is connected.
- A controller set with `motor.setController(controller)` changes the speed set point.
- The motor trips when the speed falls below its operating range. Reset with `setTripped(false)` and a new steady run.

The model has no electrical transients, regenerative braking, torsional vibration or start from standstill. Use a time
step well below the shaft time constant, and check that compressor points stay inside the chart during a coast-down.

## Common contract

Energy equipment uses W internally. Unit-aware public APIs accept the units documented by the
underlying energy stream or port. Each converter exposes a specification input, a calculated
useful output, and a calculated heat-loss output. The process graph uses port direction and mode
to order producers, network solvers, and consumers.

Before using an energy result for design or optimization, check:

- energy conservation across input, useful output, and heat loss;
- configured efficiency, idle loss, maximum power, and ramp limits;
- `ValidationResult` setup findings and trip state;
- energy quality such as utility temperature, electrical frequency, or shaft speed;
- unmet demand, curtailed supply, and balancing contributions in `EnergyNetworkReport`.

## Related documentation

- [Energy streams and equipment ports](../energy_streams) — connection patterns and energy balances
- [Energy dispatch](../energy_dispatch) — cost, emissions, and priority dispatch
- [Energy time series](../energy_time_series) — time-varying supply and demand
- [Power generation](power_generation) — turbines, fuel cells, renewables, and combined cycles
- [Battery storage](battery_storage) — state of charge and automatic balancing
- [Complete equipment catalog](equipment_catalog) — every concrete equipment implementation
