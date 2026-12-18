# Reusable model-registry contract evidence

This note records the bounded Phase 0 evidence and classification for the existing
`manageModel` software contract used by the NeqSim MCP server. The contract is
implemented by the core `ModelRegistry`; registered handles resolve back to the
same canonical NeqSim process definition and are consumed by normal
`ProcessSystem` / `ProcessModel` runners. There is no MCP-only process simulator
or second flowsheet representation.

## Foundation and engineering value

Merged PR #2875 introduced reusable model handles after a real converted plant
model showed that repeatedly resending, parsing, and solving the same flowsheet
made interactive troubleshooting impractical. Current `ModelRegistry` keeps
definitions in a bounded in-memory working set, issues stable content-derived
`model_*` handles, scopes records to the authenticated principal and tenant,
tracks revisions, reuses solved `ProcessSystem` instances for read-only routes,
and invalidates cached solves on revision or deletion.

The existing `ModelRegistryTest` is the source-level contract. It covers:

- handle registration and resolution;
- idempotent content-addressed registration and distinct-content separation;
- stable-handle revisioning;
- structure inspection and documented response fields;
- owner/tenant isolation and unknown-handle failure;
- nested-object and escaped-string definitions;
- cached-solve reuse plus revision/delete invalidation;
- inline-JSON compatibility;
- handle use through process and automation runner paths; and
- usage accounting and bounded registry behavior.

This evidence reuses #2875 rather than adding a competing model/session layer.

## Packaged MCP qualification

Merged PR #3325 added `test_model_registry_protocol.py`, which starts the exact
packaged server over STDIO and obtains the canonical
`process/simple-separation` fixture through MCP. The original test covers seven bounded
protocol scenarios:

1. registration plus idempotent repeated registration;
2. `get`, caller-visible `list`, and structure-only `inspect`;
3. use of the issued handle through canonical `runProcess` and
   `listSimulationUnits`;
4. stable model identity with monotonic revision and retained updated
   definition;
5. fail-closed invalid definitions, unknown actions, and unknown handles;
6. deletion plus rejection of the deleted handle through both registry and
   process-execution paths; and
7. atomic Phase 0 classification: inventory 1.19 reports
   **20 `EXPLICIT_TRUST` + 17 `CONTRACT_TESTED` + 34 `CONFIRMED_GAP`**, with
   `manageModel` classified `CONTRACT_TESTED` from its direct source and
   packaged-protocol evidence.

The `MCP protocol qualification` workflow runs the focused `ModelRegistryTest`
under Java 21, this packaged transport harness, and the authoritative
comprehensive MCP protocol regression. The primary protocol accounting also
includes `manageModel`, so machine-readable inventory and protocol expectations
move together.

## Incremental operating-point edits

The eighth STDIO scenario previews a feed change from 1000 to 1250 kg/hr,
checks the before/after receipt, commits once, rejects a stale retry and checks
the flow reported by runProcess. It then compares with revision 1, solves a
clone at 1000 kg/hr and checks that the original still reports the committed
change. The Java tests additionally exercise
concurrent writers, failed batches, scoped area selection, unit preservation,
solved-state invalidation, owner isolation, clone quotas and whole-batch
history eviction by edit count, byte size and revision count. These are registry checks. Run the focused
protocol harness against the newly built server before claiming packaged
qualification for this extension.

Use `tests/protocol/benchmark_model_patch.py` after packaging to measure warm
editing time and compact JSON request bytes for 1000 and 10000 independent
streams. It times comparison with the preceding revision separately.
It also records one complete paged export, including client verification,
with byte and page counts. These timings exclude the process solve. It does not establish full facility simulation performance.

## Reopening a saved definition

The ninth STDIO scenario exports a definition too large for a normal
response, compares UTF-8 SHA-256 independently in Python, stops the source
JVM and starts an empty destination. It checks that the original handle
is unknown there and that removing trailing whitespace fails verification.
It sends the original in pages of 4096 Python characters with each serialized
`modelJson` under 16 KiB for this fixture. It verifies the re-exported text,
repeats verified registration to check idempotence and checks the feed against
1250 kg/hr with absolute tolerance 1e-6 kg/hr. The Java tests cover page
boundaries, invalid Unicode, stale revisions, foreign owners and multi-area
E300 references. They also exercise simultaneous last pages, fixed expiry,
three levels of quotas, cancellation, corruption and reimport after a
revision restores the exact original text. The benchmark records the
largest serialized import argument and complete import time, excluding
JSON-RPC framing from the byte count. This exercises explicit client transfer. It does not
qualify an external asset bundle, durable service, dynamic restart or
specific chat host.

## Opt-in project revisions

The tenth STDIO scenario runs two sequential servers on a temporary private
directory. The first saves a 1000 kg/hr feed and appends an edit to 1250 kg/hr.
The second must reject the old handle, list revision 2, reopen both saved
definitions, match their digests and solve each feed within 1e-6 kg/hr.
Java tests additionally cover credential prefixes, identity issuers, stale
writes, concurrent appends, quotas, altered checksums and external E300
references. Trusted native archive tests round-trip the reconstituted
single system and a two-area model through the Java .neqsim APIs.

Run `python tests/protocol/benchmark_model_projects.py` from the packaged
server module for first and warm save/open timings at 1000 and 10000 streams.
The harness checks both revision endpoints byte for byte after restart.
Timings include transport and storage and exclude startup and solving.

## Qualification boundary

Inventory 1.19 promotes only the bounded software-contract classification of
`manageModel`. It does not add a numerical benchmark or scientific-validation
claim. `CONTRACT_TESTED` means the published lifecycle/routing contract has
direct evidence; it does not mean results produced by an arbitrary registered
model are validated for an engineering purpose.

The bounded evidence supports registry/lifecycle/transport behavior only. It
does **not** establish:

- thermodynamic or process-model numerical accuracy;
- convergence adequacy, mass/energy closure, or facility fidelity;
- validity of engineering conclusions obtained from a registered model;
- survival of working handles, crash recovery or distributed storage guarantees;
- correctness of an external identity provider or authorization policy;
- multi-process or distributed cache coherence;
- protection against every deployment-specific memory-pressure condition;
- plant authority, control-system write permission, design certification, or
  accountable engineering approval.

The source-level tests exercise principal/tenant isolation, but the focused
STDIO harness intentionally runs as one local caller. Production deployment
identity and tenant enforcement remain governed by the security foundation from
#2874 and deployment configuration.

`ModelRegistry` stores a working set, not an engineering document archive.
Revision labels and model handles are traceability aids; they do not replace
project document control or provenance for source facility data.

## Compatibility and documentation impact

No public MCP tool name, argument schema, response envelope, process JSON
grammar, model solver, numerical tolerance, security default, or agent/skill
handoff changes. Existing inline `processJson` callers remain supported. No
companion agent/skill repository update is required.

Owner boundaries remain unchanged: DEXPI/P&ID semantics belong to #2899,
dynamics to #2911, TP-flash/stability/performance to #2937, and production
optimization #2941 is complete. This classification does not import or
duplicate those implementations.

## Next dependency

After inventory 1.19 is merged and current `master` is re-audited, Phase 0
continues from the remaining **34 `CONFIRMED_GAP`** tool contracts. The next
promotion must again be evidence-led and atomic across machine-readable
coverage and authoritative protocol accounting. Component-wise, energy, and
facility-wide conservation evidence remain separate engineering-validation
dependencies and are not implied by this registry classification.
