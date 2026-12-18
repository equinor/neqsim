# Oil stabilization and recompression commissioning case

Run a synthetic 100 t/h wet wellstream through three pressure stages (26, 8 and
1.6 bara), a 78 °C stabilization heater and three stages of flash-gas
recompression to 60 bara. The steady model uses SRK equilibrium with water and
discrete hydrocarbons through C20. Six native Recycle units close the
scrubber/aftercooler condensate returns. At 55% feed, three additional native
recycles return cooled gas across the anti-surge valves to the corresponding
suction mixers. Only exported oil, gas and water cross the external balance.

## Run from the repository root

Use Java 17, the Maven wrapper, and Python with JPype1 and NumPy. Each script
uses the checkout's compiled Java classes. Run the commands in order.

```sh
./mvnw -DskipTests compile
python examples/stabilization-commissioning/steady.py
python examples/stabilization-commissioning/dynamic.py
python examples/stabilization-commissioning/matched_replay.py
python examples/stabilization-commissioning/hipps.py
python examples/stabilization-commissioning/flare.py
python examples/stabilization-commissioning/cold_start.py
python examples/stabilization-commissioning/procedures.py
python examples/stabilization-commissioning/sas.py
python examples/stabilization-commissioning/drawings.py
python examples/stabilization-commissioning/traceability.py
python examples/stabilization-commissioning/verify.py
```

Results go to `target/stabilization-commissioning/`. Open the PDF under
`<package_directory>/drawings/pid-drawing-set.pdf`; `drawing-intake.json`
gives the package directory for the latest export and any re-import losses.
Each export preserves the previous drawing revision in its own directory.
The package contains the DEXPI XML, vector sheets, cause/effect records,
instrument register, simulation bindings and drawing completeness report.
The evaluated 55% turndown drawing inserts a real zero-flow gas branch for
the closed `20-BDV-001` while preserving the live pressure-control path. A
real protective `20-PT-002` measures that zero-pressure-drop live branch at
V-101 pressure, and the design model explicitly identifies its physical
sensing location as the vessel. Their explicit bindings make the generated
`20-PSHH-001 -> 20-BDV-001` demand and the BDV
final-element identity re-importable without creating an ambiguous second
consumer of the vessel outlet. The complete package intentionally remains a
non-strict intake because other synthesized proposals still require
reconciliation with executable logic before they can be credited.

## What the commissioning results measure

| Case | Model and evidence |
| --- | --- |
| Normal, turndown and lower heater temperature | Native three-phase flowsheet with converged recycle streams. Check each tear, external mass and enthalpy balances, component residuals, compressor suction volumes and oil bubble pressure at 37.8 °C. |
| Feed step and anti-surge | Whole-train reduced gas/liquid inventories and PI pressure/level control. Three native anti-surge controllers operate finite-stroke valves using a synthetic single-speed characteristic. Compare turndown with the same disturbance and the anti-surge control disabled. |
| Trip and isolation | Three blocked outlets, single faulty pressure transmitter, scrubber liquid slug and three machinery signal injections. A native 2oo3 voter with a one-second persistence timer drives a latched, simulated shutdown. Test actual modeled positions and distinguish injected signals from physical process disturbances. |
| V-101 matched replay | Initialize a native constant-volume/energy separator and a frozen-phase comparator with the same phase masses and volumes. Both receive the same feed, condensate return and three phase withdrawals at every step. The native trip drives the common valve strokes. The return stays at its converged rate. CSV traces expose every boundary. |
| Flare handoff | Use the first sample with latched trip and inlet, transfer and export valve positions all zero. Initialize two native gas-cap depressurizations using the reduced train's HP/MP pressures and gas volumes at isolation. Preserve steady gas compositions and temperatures. Open both restrictions together; sum the time-dependent discharges into a fixed 1.5 bara header. |
| V-101 cold start | Execute operator authorization, finite-stroke `CHV-100` admission, native V-101 pressurization and measured liquid-inventory readiness from a 1.2 bara cold gas fill. Independently audit admitted mass, components and enthalpy against the native closing state at 0.50 and 0.25 s scans; exercise a stuck actuator and inhibited start. |
| Operating procedures | Execute turndown, controlled shutdown and operator-authorized restart against the closed native flowsheet. `CHV-100` uses a four-second rate-limited actuator and measured stem feedback. Stuck-shutdown and inhibited-restart cases must time out without falsely completing. A repeated shutdown uses the same deterministic physical-step identities. |
| SAS and virtual FAT | Feed one revisioned I/O map and identical conditioned scan frames to native HIPPS/ESD logic and an independent offline emulator. Compare vote/latch order, degraded policy, demanded and actual final positions, F&G demand, reset permissives, separate restart, partial-stroke interruption and failed final elements. |
| Revisioned traceability | Reconcile all ten SAS I/O points with exact canonical, DEXPI 2.0.1 and vector-sheet identities. Link each point to its logic endpoint, physical binding where applicable, executed scenario records and restart procedure. A controlled `20-XV-101A` stroke-time revision demonstrates dependency-scoped evidence invalidation. |

At a 0.25 s step, the native V-101 trip occurred **22.25 s after blockage**,
versus **21.00 s** with frozen phases. At 0.5 s the times were 22.50 and 21.00 s.
The largest paired total-mass difference was below 3 × 10⁻¹⁰ kg. Matched
forcing narrows the previously observed timing discrepancy while leaving
different pressure responses from the two thermodynamic models.

In the 12-case integrated run the minimum K-203 surge margin during turndown
was 9.60%. In the blocked HP case, all three isolation positions reached zero
at 49 s plant time. The simultaneous HP/MP gas-cap discharge peaked at
2.55 kg/s at 50 s. This is a screening load for the assumed restriction sizes,
gas inventories and header state. Header linepack and pressure feedback, liquid
flashing from the separator inventories, flare KO carryover, vendor compressor
maps, and independent SAS emulator testing require additional models and data.

## Native V-101 cold-fill procedure

`cold_start.py` uses the same public feed composition, `CHV-100` and `V-101`
engineering identities as the closed reference train. It initializes a native
45.0 m³ horizontal separator with a 1.2 bara gas inventory and zero measured
liquid level. A four-second finite-stroke inlet valve admits the 26 bara feed
through a declared pressure-dependent capacity. The revisioned procedure
requires explicit operator authorization and confirms the measured 20% crack
position before moving to the declared 55% synthetic fill position. It then waits
for 8.0 bara vessel pressure and 10% native liquid level before confirming the
55% turndown target. Loss of authorization or a stuck stem
fails without false completion and retains the close recovery.

The script independently integrates admitted component moles and inlet
enthalpy, compares them with the native separator closing state, and also
requires the built-in conservative transient-energy report. Control/procedure scans run
at 0.50 and 0.25 s; both advance the actuator and physical separator at 0.05 s
with stable child identities. A clipped linear ramp is integrated exactly when
the actuator reaches its target partway through a substep. The reviewed 0.50 s
scan from 12.5% to a 20% target ramps for 0.30 s, holds for 0.20 s and therefore
admits at the exact 17.75% mean opening rather than a 16.25% endpoint midpoint.
The native conservative
VU closure keeps the physical target fixed for two deterministic attempts. The first
retains the legacy fast solve; an out-of-limit state is rejected and the exact same
target is retried from an independent pre-flash inventory seed with an explicit solver
tolerance. Failure rolls the physical step back without relaxing the target or energy
limit. The 55% fill position replaces the demonstrated-inadequate 20% hold, which
admitted 491.66 kg in 90 s but reached only 3.4324 bara and 4.4556% level. A second
independently rebuilt 0.50 s case must produce byte-identical evidence. Failed cases
retain their traces before acceptance is evaluated. On the qualifying 0.50/0.25 s
runs, completion was 113.0/112.5 s, peak-pressure sensitivity was 0.0191 bar,
final-level sensitivity was 0.000214, and the worst native energy residual was
9.997e-6. Exact replay matched; stuck and unauthorized cases admitted zero mass.
The frozen limits are `1e-5` relative energy
and volume residual, `1e-8 kg` total-mass residual, `1e-8 mol` maximum
component residual, 0.50 s completion-time sensitivity, 0.25 bar peak-pressure
sensitivity and 0.01 final-level sensitivity.

This is a bounded cold-fill/readiness case. The pressure-dependent inlet
capacity is a declared synthetic characteristic rather than vendor valve data.
It does not establish the complete three-stage startup, downstream product
flows, heater or metal warm-up, compressor start, wet flare response, an
approved procedure, SIL/IPL/SRS, site FAT/SAT or operating approval.

## Executable operating procedures

`procedures.py` applies the revisioned `OperatingProcedure` contract to the
same closed 100 t/h reference train. It records command ownership, measured
`CHV-100` target and position, procedure events, admitted feed, product flows,
position IAE, completion time, and the external mass residual at every physical
scan. The healthy turndown, shutdown and authorized restart cases use the same
four-second full-stroke actuator. The stuck-shutdown case applies 150 percentage
points of stiction and must issue its recovery command; the inhibited restart
must fail before issuing an opening command.

The 0.50 s and 0.25 s turndown replays provide scan-size sensitivity, while a
second 0.50 s shutdown must reproduce the complete JSON record. These are
synthetic deterministic commissioning tests, not an approved operating
procedure or site acceptance test. Most equipment in this reference flowsheet
remains algebraic during `runTransient`; the reported external residual and its
time integral are therefore explicit model-closure diagnostics, not a physical
vessel-inventory calculation. Cold-start thermal inventory, trip recovery,
operator-display integration, and coupled flare-header feedback remain outside
that batch.

## SAS and offline-emulator comparison

`sas.py` executes native `HIPPSLogic`, two physical `HIPPSValve` stem models,
an `ESDLogic` inlet isolation and an independently coded scan-based emulator
against identical I/O frames. The public map binds three pressure channels,
the 2oo3 function, two solenoid commands and measured stem positions, the F&G
demand and the inlet ESD. Each pressure channel has a declared 0.50 s transport
delay and 0.25 s first-order filter. Invalid samples are marked faulty in the
native detectors and unavailable in the emulator; they are never counted as
normal votes.

The matrix covers blocked-outlet demand, one false-high channel, alarm-only and
trip-on-loss-of-quorum policies, one failed HIPPS final element, a pressure trip
that interrupts an active partial-stroke test, reset denial under demand,
permissive reset after restoring the outlet and observing a live clear indication, operator-authorized
separate restart and an independent F&G inlet-isolation demand. The 0.50 s
healthy case is repeated byte-for-byte and refined to 0.25 s. `sas.json`
contains every conditioned scan, native/emulator state, command, measured
position, alarm order and the executed restart procedure.

This is deterministic synthetic virtual-FAT evidence. The independent emulator
is not a certified PLC/DCS runtime. The normalized series-valve boundary is a
reduced hydraulic surrogate, and reset/restart restores the normal outlet
boundary rather than modeling project depressurization. These results
do not establish SIL, SRS, site FAT or operating approval. Coupled flare-header
feedback, vendor logic, operator displays and cold-start inventory remain open.

## Drawing, I/O and recorded-evidence traceability

`drawings.py` exports the active turndown model with three physical redundant
pressure transmitters, two finite-stroke HIPPS valves and the inlet ESD valve.
The ten virtual-FAT I/O points are retained as exact canonical and DEXPI 2.0.1
identities, including logical solenoid commands, position feedback and the F&G
demand. The physical transmitters and valves are explicit simulation bindings;
logical I/O points are deliberately not presented as separate process equipment.
The current professional renderer places all ten new I/O identities on its
vector HOLD-register sheets rather than on the V-101 process sheet. The index
reports that placement explicitly; it does not claim that physical-layout
coordination is complete.

`traceability.py` reads the real package manifest, DEXPI projection, simulation
bindings and vector sheets, then joins them to `sas.json` and the executed
restart procedure. It writes `traceability.json` plus a selectable
`traceability-index.html`. The retained revision test changes only the declared
stroke time for `20-XV-101A`; scenarios depending on that valve are marked
invalid while the independent F&G case remains current. This deterministic
dependency calculation supports change review but is not engineering approval
or multidisciplinary management of change.


## HIPPS pressure-protection replay

`hipps.py` takes three readings from the native V-101 vessel at each scan.
A synthetic 29 bara 2oo3 trip commands two independent stem models with 2 s
and 3 s stroke times. Every scan uses the canonical deterministic physical-step
identity derived from the case, scan interval and zero-based step index. Both act on the same feed. Each has linear Cv versus
travel and equal nominal resistance. The series-flow calculation is a
normalized resistance approximation for the wet feed. The condensate return
continues at its steady rate. Persistent pressure voting starts a separate
four-second inlet ESD stroke after a five-second escalation delay.

Inspect `hipps.json` and the five CSV traces for the healthy case at two scan
sizes, a single false-high channel under normal throughput, one stuck-open
valve, and two stuck-open valves. The traces separate trip demand, both actual
positions, feed flow, ESD travel, and protected pressure. Valve positions here
are simulated feedback; the case has no independent field switch, vendor
closure data, wave propagation or probabilistic SIL verification.
