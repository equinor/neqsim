---
title: "NeqSim 4.0.0 release and migration notes (unreleased)"
description: "Pending major-release migration notes for NeqSim 4.0.0."
---

# NeqSim 4.0.0 release and migration notes

**Unreleased.** This is a running migration record for changes after the
published [4.0.0-alpha.2](release-notes-4.0.0-alpha.2.md) release.

## Removed APIs

- `SysNewtonRhapsonTPflashNew`: use `ThermodynamicOperations.TPflash()`.
  The production TP flash and Newton-Raphson calculation are unchanged.
  Direct callers must migrate and revalidate convergence on their fluids.
  Recreate serialized legacy solver instances from their original model inputs,
  because the old class is no longer available for deserialization. See
  [the migration guide](api-lifecycle.md#legacy-tp-flash-solver-migration)
  and [NRC-6836](../rfcs/6836-legacy-tpflash-removal.md).
