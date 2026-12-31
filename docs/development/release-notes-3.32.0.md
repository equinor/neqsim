---
title: "NeqSim 3.32.0 release and migration notes"
description: "Changes since 3.31.0, saved-model migration, numerical corrections and planned Java and MCP distributions."
---

# NeqSim 3.32.0

**Release candidate, not yet published.** This minor release adds capabilities
to [v3.31.0](https://github.com/equinor/neqsim/releases/tag/v3.31.0). It includes
[231 commits through d1b27c82c4](https://github.com/equinor/neqsim/compare/v3.31.0...d1b27c82c484f301f45f406aa535c0c433690e9d)
plus the compatibility changes below.

## Highlights

- Dynamic simulations can coordinate override, feed-forward and split-range
  control with a shared physical-step identity. Registered MCP models can
  also run transient steps ([#5992](https://github.com/equinor/neqsim/pull/5992),
  [#6060](https://github.com/equinor/neqsim/pull/6060),
  [#6029](https://github.com/equinor/neqsim/pull/6029)).
- MCP supports ordered batch reads from one solve and compact process results
  ([#5975](https://github.com/equinor/neqsim/pull/5975),
  [#5976](https://github.com/equinor/neqsim/pull/5976)).
- Process models gain wet-oil gas-onset calculations, prescribed insulation
  contact resistance and well sand screening
  ([#6027](https://github.com/equinor/neqsim/pull/6027),
  [#5997](https://github.com/equinor/neqsim/pull/5997),
  [#6024](https://github.com/equinor/neqsim/pull/6024)).

## Compatibility and migration

Keep a copy of the original model. Load it with the matching Java distribution,
rerun the base case and compare phase splits, inventories, duties and controller
outputs before replacing a validated result.

- The public and protected NeqSim binary API was checked with japicmp against
  the published 3.31.0 JAR. Binary compatibility does not imply identical
  numerical results or guarantee source compatibility for every integration.
- The JAR no longer bundles the 32-bit Windows libraries `gerg2004.dll` and
  `test2.dll`. Legacy workflows that extracted them can retrieve them from
  Git history under `neqsim-process/src/main/resources/ext/`. The pure-Java GERG-2008 model needs neither library
  ([#6018](https://github.com/equinor/neqsim/issues/6018)).
- Historical Java streams retain class tokens for the adsorption, control
  structure, phase and system interfaces. If multiple interfaces expose
  `serialVersionUID`, qualify the field in downstream code.
- Java streams for previously unnamed control structures receive the name
  `Control Structure`. Assign distinct names when registering multiple
  restored structures. A safety valve saved open in 3.31.0 has no peak-lift
  history. It follows the previous opening law until full lift or reseating,
  then uses the new characteristic. Restart numerical searches rather than
  relying on intermediate solver iterations saved by an earlier version.
- The `.neqsim` reader now restricts the types it loads. Check archives with
  custom extensions before upgrading ([#6072](https://github.com/equinor/neqsim/pull/6072)).
  The [3.31.0 Java distribution caveat](release-notes-3.31.0.md#compatibility-and-migration)
  for serialized EJML matrices still applies. Historical tests cover selected
  models, not all persisted object graphs.
- Recheck ammonia viscosity, pure-fluid saturation roots, liquid valve sizing,
  separator liquid balances and exchanger duties. Corrections may shift
  operating limits or invalidate fitted parameters
  ([#6049](https://github.com/equinor/neqsim/pull/6049),
  [#6030](https://github.com/equinor/neqsim/pull/6030),
  [#6071](https://github.com/equinor/neqsim/pull/6071),
  [#6054](https://github.com/equinor/neqsim/pull/6054),
  [#6069](https://github.com/equinor/neqsim/pull/6069)).

## Planned distributions

| Maven coordinate or release asset | Runtime |
| --- | --- |
| `com.equinor.neqsim:neqsim:3.32.0` and `neqsim-3.32.0.jar` | Java 17+ |
| `com.equinor.neqsim:neqsim:3.32.0-Java8` and `neqsim-3.32.0-Java8.jar` | Java 8+ |
| `neqsim-mcp-server-3.32.0-runner.jar` and `.jar.sha256` | Java 21+ |

The MCP module retains its own `1.0.0-SNAPSHOT` version and embeds core
3.32.0. Python packages and plugins follow separate release schedules.

## Before publication

Run the final Java 8 and Java 21 suites, model specifications, code-health,
documentation and MCP protocol checks. Verify the runner checksum and both
Maven Central bundles, especially Java 8 metadata given the
[previous publishing issue](https://github.com/equinor/neqsim/pull/4318).
Obtain domain and release-owner review. Merging the revision change normally
creates a draft; publication is a separate decision.
