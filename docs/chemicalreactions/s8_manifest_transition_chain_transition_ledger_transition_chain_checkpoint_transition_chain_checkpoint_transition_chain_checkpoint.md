---
title: S8 checkpoint-transition-chain checkpoint-transition-chain checkpoints
description: Deterministic immutable checkpoints of qualified S8 checkpoint-transition-chain checkpoint-transition chains.
---

# S8 checkpoint-transition-chain checkpoint-transition-chain checkpoints

`S8QualifiedTransitionChainCheckpoint`
freezes one already-qualified checkpoint-transition-chain checkpoint-transition chain as an immutable checkpoint. The
caller owns the checkpoint identifier and a non-negative monotonically allocated sequence; this utility validates but
does not allocate either value.

## Checkpoint contract

For compact chain results, `createFromCompactChain(identifier, sequence, chain)`
requires a chain created by
`S8ManifestTransitionChainTransitionLedgerTransitionChainCheckpointTransitionChainCheckpointTransitionChain`.
The checkpoint preserves the chain identity, inherited checkpoint-series and transition-chain identities, ledger,
chain and manifest identities, first/final checkpoint sequences and raw checkpoint and upstream-chain digests,
endpoint digests, exact aggregate sequence delta, state counts and every checked aggregate count.

The versioned canonical SHA-256 checkpoint digest binds the caller-owned identifier and sequence to all preserved
metadata and the upstream raw chain digest. `verifyCompactChain(...)`
reconstructs the expected checkpoint, checks all metadata
and counts, and compares raw digests in constant time. All byte-array inputs are stored and exposed through defensive
copies, and the result is serializable.

```java
S8ManifestTransitionChainTransitionLedgerTransitionChainCheckpointTransitionChainCheckpointTransitionChain.Result chain = qualifiedCheckpointTransitionChain;
S8QualifiedTransitionChainCheckpoint.Result checkpoint = S8QualifiedTransitionChainCheckpoint.createFromCompactChain(
    "checkpoint-transition-chain-checkpoint-transition-chain-checkpoint-A",
    31L,
    chain);
boolean valid = S8QualifiedTransitionChainCheckpoint.verifyCompactChain(
    "checkpoint-transition-chain-checkpoint-transition-chain-checkpoint-A",
    31L,
    chain,
    checkpoint);
```

The published 3.30.0 `create(identifier, sequence, chain)` and `verify(...)` methods
remain available for the original long-named chain result. The compact-result
methods replace the unreleased overloads of those names, so an untyped `null`
continues to select the original methods.

Negative sequences, blank identifiers, null chains, unsupported upstream encodings, identity drift, malformed digest
lengths, negative counters and inconsistent count closures fail closed. Checked arithmetic protects aggregate
relationships from overflow.

## Evidence boundary

This capability checkpoints immutable evidence only. It does not replay or requalify checkpoint transitions,
transition chains, ledgers, manifests, reconciliations or stream evidence. It allocates no identifier or sequence and
provides no clock, persistence, database, digital signature, authentication, authorization, transaction,
compare-and-swap, atomic commit, replay store or exactly-once delivery guarantee.

The capability introduces no sulfur yield, reaction selectivity, oxidation rate, oxygen demand, solubility,
precipitation, deposition, corrosion, phase, hydraulic or transport assumption. It performs no flash calculation and
no stream, fluid, process, pipeline or injection mutation. The scientific and numerical boundary remains inherited
unchanged from the already-qualified #3318 evidence chain.
