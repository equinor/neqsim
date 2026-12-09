---
title: S8 reconciliation checkpoint manifest transitions
description: Deterministic exact-prefix transition receipts for ordered S8 reconciliation checkpoint manifests.
---

# S8 reconciliation checkpoint manifest transitions

`S8ManifestTransition`
links two qualified reconciliation-checkpoint manifests without mutating either manifest, a stream, or a fluid.
The candidate must have the same manifest identifier and must preserve every prior reconciliation identifier and
checkpoint digest in the same order. A valid candidate is therefore either unchanged or a strict append.

## Integrity contract

`create(prior, candidate)` fails closed for truncation, reordering, replacement, or manifest-identity drift. For a
valid transition it reports exact non-negative deltas for:

- named reconciliation checkpoints;
- represented stream-application entries;
- represented strict-append entries; and
- represented unchanged entries.

The strict-append and unchanged deltas must close exactly to the represented-entry delta. The receipt links the
prior and candidate manifest fingerprints in a versioned canonical SHA-256 transition digest. `verify` rebuilds
the receipt and compares all metadata plus the raw digest with `MessageDigest.isEqual`. Result objects are
serializable, and raw digest access returns a defensive copy.

## Evidence boundary

The transition is an evidence-integrity receipt. It is not a durable store, digital signature, authentication or
authorization mechanism, transaction coordinator, compare-and-swap operation, atomic commit, or exactly-once
delivery guarantee. It does not infer sulfur yield, reaction selectivity, oxidation kinetics, oxygen demand,
solubility, precipitation, deposition, corrosion, or transport behavior. It performs no flash calculation and no
stream, fluid, process, or pipeline mutation.

The linked checkpoints retain the scientific and numerical contracts of their source reconciliations. This class
only proves exact ordered continuity between two manifest states; caller-owned persistence and concurrency control
remain outside NeqSim's chemistry evidence layer.



## Java API compatibility

The short `S8ManifestTransition…` names are the preferred imports. Both Maven builds also ship the original
`AqueousHydrogenSulfideOxidationS8StreamApplicationBatchReconciliationCheckpointManifestTransition…` classes
in the same reactor package. Existing compiled clients and Java-serialized receipts retain their original class
descriptors. Continue a receipt chain with its original naming family. The terminal checkpoint accepts either family's
typed result. When explicitly testing rejection of a null chain, pass a typed null variable so Java can select the overload.
