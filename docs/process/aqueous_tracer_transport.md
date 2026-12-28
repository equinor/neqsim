---
title: Native conservative aqueous tracer transport
description: Passive salt and aqueous-tracer mass flow through native streams, mixing, entrainment, dry crude, rewetting and steady recycles, with explicit reporting and coverage limits.
---

# Native conservative aqueous tracer transport

This opt-in facility transports a named passive, nonvolatile material such as a salt tracer through a **steady molecular-EOS process**. The tracer is owned by the native fluid and transported by equipment; a notebook does not calculate missing product salt after the simulation. It addresses [Colab #583](https://github.com/EvenSol/NeqSim-Colab/issues/583) and [core #6174](https://github.com/equinor/neqsim/issues/6174).

The tracer does not become an EOS species. It does not change molecular composition, equilibrium, enthalpy, fluid mass or density. A tracer named `salt` therefore does not establish electrolyte chemistry, solubility, precipitation thermodynamics, crystallization kinetics or salinity-dependent density. A dry-liquid tracer amount is retained nonvolatile residue, not dissolved oil-phase salt predicted by the EOS.

Use an artifact containing these APIs and check the runtime version before deploying a script. Source implementation and draft-PR tests do not establish availability in an older released JAR. This is separate from component-fate reporting for EOS species and from dynamic vessel inventory/residence-time work in [Colab #581](https://github.com/EvenSol/NeqSim-Colab/issues/581).

## Executable native example

The following workflow is exercised by `AqueousTracerDocumentationTest`. Values are illustrative project inputs, not a brine property model.

```java
SystemInterface fluid = new SystemSrkCPAstatoil(333.15, 5.0);
fluid.addComponent("methane", 100.0, "kg/hr");
fluid.addComponent("n-heptane", 3000.0, "kg/hr");
fluid.addComponent("nC10", 7000.0, "kg/hr");
fluid.addComponent("water", 500.0, "kg/hr");
fluid.setMixingRule(10);
fluid.setMultiPhaseCheck(true);

Stream feed = new Stream("crude feed", fluid);
feed.setAqueousTracer("salt", 8.0, "kg/hr", "illustrative inlet laboratory result");
feed.run();
ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", feed);
separator.setEntrainment(0.02, "mass", "feed", "aqueous", "oil");

ProcessSystem process = new ProcessSystem("native salt study");
process.add(feed);
process.add(separator);
AqueousTracerProcessSupport.requireSupported(process);
process.run();

AqueousTracerReport crude = separator.getOilOutStream()
    .getAqueousTracerReport(288.15, 101325.0);
AqueousTracerBalance balance = separator.getAqueousTracerBalance();
double oilSaltKgPerHour = separator.getOilOutStream().getAqueousTracer("salt", "kg/hr");
Double oilPtb = crude.getPtb("salt");
double saltResidualKgPerSecond = balance.getTracerResidualKg("salt");
```

Imports are `neqsim.thermo.system.SystemInterface`, `SystemSrkCPAstatoil`, `neqsim.process.equipment.stream.Stream`, `AqueousTracerReport`, `neqsim.process.equipment.separator.ThreePhaseSeparator`, `neqsim.process.processmodel.ProcessSystem`, `neqsim.process.util.tracer.AqueousTracerProcessSupport`, and `neqsim.thermo.tracer.AqueousTracerBalance`.

The convenience call `feed.setAqueousTracer("salt", 8.0)` also means kg/hr and records an explicit-stream-input provenance label. The full form requires a nonblank source reference. Supported units are `kg/s`, `kg/sec`, `kg/h`, `kg/hr`, `g/s`, `g/hr`, `mg/s`, `mg/hr`, and `lb/hr`. Values must be finite and nonnegative. Molar and volumetric tracer units are rejected. Zero retains the identity and provenance; `removeAqueousTracer(name)` removes one identity and `clearAqueousTracers()` removes all.

## Material ownership and extensive basis

`SystemInterface.getAqueousTracerState()` returns immutable `AqueousTracerState`. The native amount is kg on the fluid's extensive material basis. In a process stream, whose native mole inventory represents mol/s, that amount represents kg/s. Stream-facing setters and getters perform the requested mass-flow conversion.

| Operation | Native tracer behavior |
| --- | --- |
| Fluid/stream clone or `cloneThermoOnly` | Retains complete immutable amount/provenance; later replacement in one copy does not change another |
| Stream wrapper | Views and changes the wrapped physical stream; its name is not a new material identity |
| `setFluid` or `setThermoSystem` | Adopts the replacement fluid's complete state, including an empty state |
| `replaceFluidPreservingAqueousTracers` | Clones the supplied replacement and retains the old extensive tracer amounts; does not scale amounts or mutate the supplied replacement |
| Scalar `setFlowRate`, `setTotalFlowRate`, `setTotalNumberOfMoles` | Scales tracer amounts with the actual native material inventory |
| `setEmptyFluid` or zero total flow | Sets amounts to zero while retaining supplied identities and provenance |
| `getEmptySystemClone` | Copies identity/provenance with zero tracer, even when the EOS uses a tiny numerical phase seed |
| EOS composition or component-flow-vector replacement | Changes EOS species only; preserves the separately specified extensive tracer amount |
| `addFluid` | Adds amounts by tracer name and unions original source references |
| Active phase extraction | Selects the equilibrium carrier share; inactive native phase templates carry zero tracer |
| Java serialization / native rollback snapshot | Retains amounts, provenance and applicable recalculation/residual evidence |

Raw component/phase mutations are not a complete physical transport operation. In particular, an arbitrary equipment implementation that constructs a new fluid or manually scales species must explicitly implement passive transport. The qualified `Splitter` does this for each actual branch fraction; simply cloning a feed into every product would duplicate the tracer.

Provenance is a finite set of original input references. Mixing and recycles union those references; they do not append iteration histories. Multiple labels are independent tracer identities and are not automatically combined into a total dissolved-solids species.

## Carrier phases and mechanical entrainment

Immediately after the separator's equilibrium calculation, tracer mass is allocated over the actual free aqueous phase masses. For total tracer amount $M_t$ and carrier phase masses $C_j$:

$$M_{t,j}=M_t\frac{C_j}{\sum_k C_k}.$$

If no positive free aqueous phase exists, the same rule uses actual liquid-phase masses and records `DRY_LIQUID_RESIDUE`. No salt is assigned to gas by a vapor-liquid equilibrium coefficient. If the entire molecular carrier is vapor, the fluid can retain explicitly unresolved nonvolatile residue, but separating that gas/solid residue has no qualified rule and throws an exception. It is not silently vaporized or discarded.

Entrainment uses the existing native mechanical phase transfer. A feed specification transfers the requested donor fraction. A product specification converts the requested final fraction $f$ using the actual receiving and donor quantities on the selected mole, mass or volume basis, capped by available donor material. The operation returns the **actual donor fraction moved**. Tracer and its originating carrier follow that fraction directly; a tiny transfer is not reconstructed by subtracting nearly equal phase totals.

All configured transfer directions execute in the separator's existing order. When a receiver later becomes a donor, the already entrained tracer moves with it. The phase split is captured before product reflashing. Each product owns its assigned tracer amount through subsequent initialization or flash; a second equilibrium partition must not erase entrainment. The existing native phase-transfer minimum fraction remains unchanged.

Drying and rewetting do not delete or create tracer. Dry liquid retains residue. Mixing it with a material that produces a free aqueous phase returns that conserved amount to the aqueous carrier at the next equilibrium separation. This is an instantaneous conservative distribution assumption; dissolution/precipitation rates are not modeled.

## Independent outlet balances

`separator.getAqueousTracerBalance()` is an immutable snapshot from the completed native operation. It is null if the latest operation had no tracer identities, or used the ordinary zero-flow bypass. The snapshot contains:

- The supplied tracer amount and original aqueous/dry carrier before entrainment.
- Each actual final outlet's native tracer state, read independently after initialization.
- The originating carrier transported to each product by actual donor fractions.
- Each actual product's total native **water-component** mass, independently including vapor and dissolved water.
- Outlet-sum-minus-inlet residuals for tracer, originating carrier and total water component.

No last product is defined as feed minus the other products. The originating carrier tracks pre-entrainment phase material; it is not the free aqueous mass remaining after a product reflash. The separate water-component balance is therefore an independent physical check. Read every outlet and the native phase state when interpreting a report.

All balance quantities use kg on the native fluid basis, hence kg/s for process streams. The tests compare independently sampled gas, oil, water and purge products, including tiny positive tracer and explicit zero inputs.

## Steady recycle convergence

Every tracer present in either the previous tear or current return is checked automatically. The raw comparison is measured **before bulk acceleration** and before inactive/zero-flow shortcuts:

$$r_t=\frac{|M_{t,\mathrm{return}}-M_{t,\mathrm{previous}}|}{\max(M_{t,\mathrm{return}},M_{t,\mathrm{previous}})}.$$

Both zero gives zero. A one-sided positive amount gives one, with no tracer-magnitude floor. The default relative tolerance is $10^{-6}$ and the absolute tolerance is zero. `recycle.setAqueousTracerTolerance(relative, absoluteKgPerHour)` makes an optional absolute acceptance criterion explicit. Either supplied criterion can establish tracer convergence; both the tracer and existing bulk criteria must be satisfied.

`getAqueousTracerResidual(name)`, `getAqueousTracerAbsoluteResidualKgPerHour(name)` and the immutable `getAqueousTracerResiduals()` expose the raw comparison. An unavailable individual comparison returns NaN. The controller's reported maximum error and accepted-state reuse check include the same normalized tracer residual. An immutable current-inlet fingerprint prevents a changed amount or source reference from reusing a stale zero residual. Explicitly locking or manually inactivating a recycle with a stale/unmeasured or unconverged tracer criterion fails clearly instead of reporting a skipped zero error; unlock/reactivate it and solve. Automatic low-flow deactivation remains valid after tracer convergence. Bulk Wegstein/Broyden behavior and process/SCC scheduling are unchanged; passive amounts use direct substitution. Native rollback retains the raw evidence as well as the transported material.

## Concentrations and PTB

`stream.getAqueousTracerReport()` captures current concentrations without flashing or modifying the source. The following denominators are explicit and exclude passive tracer mass:

- `getMgPerKgWholeCarrier`: mg tracer per kg of the whole molecular EOS stream.
- `getMgPerKgAqueousCarrier`: mg tracer per kg of actual free aqueous EOS carrier, an explicit aqueous-salinity reporting basis.
- `getMgPerKgNonAqueousLiquidCarrier`: mg tracer per kg of non-aqueous molecular liquid.

A zero denominator gives null, including aqueous salinity for dry residue. These values are not solution mass fractions with tracer added to the denominator, and they are not a prediction of electrolyte properties.

For PTB, supply reference K and Pa explicitly: `getAqueousTracerReport(referenceTemperatureK, referencePressurePa)`. A clone is flashed at those conditions, and the volume of its non-aqueous liquid is sampled from phase mass and density. PTB is lb tracer per 1000 US petroleum barrels of that reference liquid. It is null if no reference state was supplied or no reference liquid exists. The source stream is unchanged; this is a specified equilibrium reference state, not an automatic multistage stock-tank stabilization calculation.

The conversions use 0.45359237 kg/lb and 0.158987294928 m3 per US petroleum barrel. Primary references are [NIST Handbook 44, Appendix C, units of mass and volume](https://www.nist.gov/document/appc-16-hb44-finalpdf) and the [European Commission JRC ILCD reference unit group, petroleum barrel](https://eplca.jrc.ec.europa.eu/EF-node/datasetdetail/unitgroup.xhtml?lang=en&uuid=93a60a57-a3c8-12da-a746-0800200c9a66&version=03.00.003).

## Qualified scope and limitations

Call `AqueousTracerProcessSupport.requireSupported(process)` before running a tracer flowsheet. This read-only preflight accepts the concrete `Stream`, `Mixer`, legacy `StaticMixer`, `Separator`, `ThreePhaseSeparator`, `Splitter` and `Recycle` implementations. It checks every registered unit, even one currently receiving no tracer, and rejects arbitrary subclasses/other equipment. It supplies no external transport ledger and does not replace native balances. Unregistered custom equipment and manual component-only rewrites require separate qualification.

Dynamic separator initialization and dynamic vessel stepping reject tracer-bearing material before mutating inventories. Stream/mixer/recycle snapshots establish copy and rollback ownership; they do not establish a vessel tracer residence-time distribution. Salinity-density coupling, ionic/speciation chemistry, precipitation thermodynamics, solids transport, adsorption, reactions, arbitrary equipment and transient vessel tracer inventories remain outside this implementation.

Validation is recorded in the core PR with exact source/JDK/test counts, independent peer review, default-path controls, formatter/source checks and hosted CI status. Local bounded source-overlay tests do not substitute for full hosted reactor gates. Keep the tracking issues open for release verification and any remaining unqualified scope.
