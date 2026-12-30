---
title: Equipment sizing coverage
description: Mechanical design entry points, separate sizing methods and the scope of each registered process model.
---

# Equipment sizing coverage

The [equipment-by-equipment inventory](equipment-sizing-coverage.csv) identifies the
design entry point for every concrete, named, top-level Java implementation of
`ProcessEquipmentInterface` in `neqsim-process/src/main/java`. It includes units outside
`neqsim.process.equipment`, Java API types needing additional constructor arguments
and the canonical names offered by the name-only equipment factory and MCP schema.

Use the fully qualified class name when looking up a unit. There are two different
`Hydrocyclone` classes, for example. The name-only factory selects the separator-package
class. It and the Java water-treatment implementation share the liner and housing
design; the legacy separator model requires a liner rating basis. `Pipeline` as a factory input constructs
`AdiabaticPipe`. A blank factory name means the class has no canonical name-only
factory route; specialized constructors may still exist.

| CSV column | How to use it |
|---|---|
| `scope` | Identify physical candidates, assemblies, individual column internals, calculation blocks and alternative representations. Assemblies require an explicit physical boundary before combining quantities. |
| `design_owner`, `design_type` | Locate the implementation behind `getMechanicalDesign()`, including inherited getters and specialized initializers. |
| `additional_route` | Inspect a separately exposed calculation or rating such as `sizeForWorkingCapacity`, `getExpanderMechanicalDesign` or `autoSize`. Review what it actually returns. |
| `coverage`, `scope_note` | Distinguish an equipment-specific design dispatch, an alternate engineering calculation, an inherited method with a different equipment duty and a missing route. |

## Interpreting results

The base `MechanicalDesign` reads design specifications. Its availability alone establishes
no equipment-specific geometry, mass or price. A non-generic implementation is a source
binding. Qualification for a real item also requires running it on a bounded design case,
checking the actual dimensions and units, and recording unresolved duties. For example,
a thermal area, a power rating, or a vendor curve is partial engineering evidence; it
cannot establish pressure containment, construction weight and a procurement price by itself.

For individual cases, use the calculation's own inputs and coverage. The expander has a
dedicated expander design path in addition to its compressor ancestry. An ejector
populates nozzle and diffuser geometry during its equipment calculation. The shortcut
distillation model reports stage and reflux requirements. The lube-oil console estimates
pump rating, working reservoir volume and cooler duty. Interstage trayed-column mixer
models represent internals and can share a single installed tower. The trayed-column
`Condenser` and `Reboiler` objects report internal heat duties. For a nonzero duty the
parent column's `EquipmentList` creates a separate utility exchanger using its utility
heat-transfer coefficient and mean temperature difference. The heat-duty model itself
does not represent a second physical exchanger.

For package equipment sold as parallel modules, an explicit supplier or project rating can
close an equipment-list gap. Configure the unit's `VendorModuleMechanicalDesign` with
the rating source, capacity unit, module rating, dimensions and mass; set the required
duty in that same capacity unit and specify standby modules. Attach this reference to
the unit with `setVendorModuleDesign`. This separate procurement basis applies to
interchangeable modules. Its availability does not change the native routing counts
or qualify geology-dependent excavations, bespoke process internals or vessel design.

## Regeneration and checks

Run these commands from the repository root.

```sh
python devtools/equipment_sizing_coverage.py
python devtools/equipment_sizing_coverage.py --check
```

The generator walks superclass and interface declarations, checks the source of the design
getter and initializer, resolves public String constructors and the explicit factory
switches, and emits the sorted CSV. The companion runtime resource
`neqsim-process/src/main/resources/neqsim/process/mechanicaldesign/nonphysical-equipment.txt` contains
only reviewed calculation-only types with generic design dispatch and no separate sizing
route. A missing or unfamiliar physical type stays visible for review.

When adding equipment, check its generated row against the built class and
`EquipmentFactory.getSupportedEquipmentTypes()`. Add a regression for its sizing physics,
including invalid or missing inputs, and record a limited duty when a class inherits a
design for a different service. A newly discovered class is never counted as verified
hardware sizing solely because it can be constructed.
