---
name: neqsim-code-health
description: "Assess NeqSim maintainability, technical debt, dependency boundaries, complexity hotspots, duplication and new static-analysis findings. Use for code-health triage, a maintenance backlog, or planning a bounded refactoring with evidence."
last_verified: "2026-12-20"
---

# Assess code health

Read `docs/development/CODE_HEALTH.md` for native checks, report scope and limitations.
Run the modern Maven build and code-health checks on JDK 21 or newer.
Prepare the combined process and agentic class archive before either SpotBugs check;
the PMD reactor invocation includes `compile` to resolve the process dependency.
Use current source and the exact base/head revisions. Discover existing implementations
with `devtools/capability_search.py` before proposing new APIs.
In connector-only sessions, inspect current GitHub source and CI artifacts; mark
local checks unrun instead of assuming that a checkout or build tool is available.

1. Run the native Checkstyle, PMD and SpotBugs checks documented in the guide.
   Inspect the full reports as well as the blocking checks. Use both base and
   candidate reports when assessing the effect of a refactor.
2. Verify analyzer completion for a static-analysis assessment.
   Missing reports or analysis errors are failures. Distinguish unmeasured coverage
   and unavailable history from measured zero values.
   Use the workflow-pinned JDKs locally; a different runtime yields
   a preliminary comparison and can introduce runtime-dependent differences in findings.
   The workflow-pinned GitHub Actions result is the authoritative gate. For clone warnings,
   inspect parent and owned-state copies,
   preserve normal copy behavior and propagate failures with their cause.
   For `CT_CONSTRUCTOR_THROW`, preserve constructor validation and prevent finalizer access to
   partially initialized objects. New implementations without an inheritance contract can be
   final; retain the interface as the extension point and document that choice. Do not suppress
   the detector or remove validation to pass the gate.
3. Rank candidates using branch counts, size, import dependencies, duplicate-window
   candidates, bounded history and relevant regression evidence. Size/branch counts
   are proxies; overlapping duplicate windows are not a percentage of duplicated code.
4. Check open work before selecting a change. Keep one coherent maintenance PR and
   coordinate overlapping files with existing campaigns.
5. State the problem, extension point, public contracts, numerical/performance risk,
   test commands and acceptance criteria. Prefer one responsibility with known callers.
6. Hand implementation to `@refactor` with `neqsim-safe-refactoring`, then request
   independent `@code-review` using `neqsim-code-review`. Reuse `@neqsim-test`
   and `@documentation` for distinct test and documentation work.

Return a ranked, source-linked backlog and a bounded first task. Record exact checks,
exit results and unresolved evidence. Do not suppress a new finding to make a check
pass; document the evidence and scope of any reviewed false-positive suppression.
Do not call discovery coverage or a maintenance metric numerical qualification.
