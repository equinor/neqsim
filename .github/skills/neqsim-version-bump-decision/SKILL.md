---
name: neqsim-version-bump-decision
description: "USE WHEN: deciding whether a NeqSim project version request should be a patch or minor release. Classifies fixes, refactors, and additive features; checks Java serialization compatibility. Major-version decisions remain manual."
last_verified: "2026-12-21"
---

# NeqSim Version Bump Decision

## Scope

Use this skill for the NeqSim project's own release version, not dependency or
Maven plugin versions. For dependency/plugin upgrades, use
[`neqsim-maven-version-maintenance`](../neqsim-maven-version-maintenance/SKILL.md).
This skill recommends patch or minor. It does not decide or apply a major
version, create a GitHub release, or publish artifacts.

## Decision Rules

| Change | Recommendation | Conditions |
|---|---|---|
| Bug fix, refactor, or performance correction | Patch | No public API/capability addition or incompatible API change; serialization gate below passes. |
| New backward-compatible capability or public API | Minor | Existing APIs and serialized state remain compatible. |
| Removed or incompatible public API or incompatible serialized state | Manual major review | Do not recommend or apply a patch/minor bump as a workaround. A human decides the major version. |
| Compatibility is uncertain | Manual review required | Identify missing evidence; do not assume either compatibility or a breaking change. |

Classify the **whole release**, not just the PR prompting the question: compare
the candidate with the relevant published release on the target release line.
The highest-impact change governs: a compatible fix combined with a new public
capability is minor; a breaking change or unverified compatibility requires
manual review. Do not assume a minor bump just because recent releases used one.

Before classifying a removal as a public compatibility break, establish whether
the behavior or artifact was actually implemented and published. An accepted
issue, draft, or unreleased source change is not evidence of a shipped contract.
An unimplemented or unpublished contract with no external commitment does not
require a compatibility-version response solely because it was planned; assess
independent architecture, safety, and qualification concerns on their own merits.

Use SemVer increments from that published base. For example, from `3.30.0`,
compatible fixes alone can become `3.30.1`; an additive release becomes
`3.31.0`. From `3.30.1`, the next candidates are `3.30.2` and `3.31.0`.
For a maintenance release on an older line, confirm that line's published base
and support policy; do not include unrelated newer-line changes by accident or
reuse an existing version or tag. Do not infer or choose a major version; that
decision remains manual. A patch release does not satisfy the minor-or-major
deprecation period in the [API lifecycle policy](../../../docs/development/api-lifecycle.md).

Documentation, tests, build or dependency changes alone do not automatically
require a core release. If they are included in one, assess their actual impact
on supported runtimes, dependencies and public contracts rather than assuming
they are compatible. Numerical bug fixes can change results: explain and test
the correction, and review whether it breaks a documented behavior or contract.

## Serialization Compatibility Gate

Patch recommendations require evidence that serialized objects from supported
previous releases remain readable and retain their intended state after loading.
Apply this gate to every affected `Serializable` class and its serialized object
graph:

- Preserve an explicit `serialVersionUID`. If the class relies on a computed
  UID, compare it with the previous released version; do not assume a
  source-level refactor leaves it unchanged.
- Check serialized field names, types, and meanings, plus any custom
  `readObject`, `writeObject`, `readResolve`, `writeReplace`, or
  `Externalizable` behavior.
- A new serialized field is acceptable only when old streams load correctly,
  its default state is valid, and compatibility is verified. A renamed or
  retyped field, changed UID, or changed interpretation that prevents correct
  restoration fails the patch gate.
- Prefer a fixture serialized by a supported released version and test loading
  it with the candidate code. A same-version round trip alone does not prove
  cross-version compatibility. Test candidate-to-old-reader compatibility too
  when that is part of the persistence contract.

If there is no suitable prior-release fixture or other defensible compatibility
evidence, report the gate as **unverified** and do not recommend patch. Request
manual review; do not invent fixtures or claim compatibility from a matching
UID alone.

## Procedure

1. Identify the target release line and its last published release and tag;
   distinguish it from draft releases, local tags and the current POM revision.
   Review the full candidate diff and release history from that base, including
   merged changes beyond the requested PR. Check whether the candidate version
   already exists. Confirm the core revision in `pom.xml`, `pomJava8.xml`, and
   `neqsim-mcp-server/pom.xml`. The MCP server's own artifact version is
   separate; do not change it as part of a NeqSim core version bump. MCP CI
   checks that the MCP POM fallback revision matches the root core revision
   and that the MCP package resolves the matching `neqsim-process` revision while
   bundling its runner classes in the MCP distribution; there is no separate
   `neqsim-agentic` Maven artifact. Run
   `python neqsim-mcp-server/tests/protocol/test_artifact_version_contract.py`
   after packaging when validating this contract.
2. Classify all included changes by the decision table and choose the
   highest-impact classification. Give concrete examples of the changes and
   any potentially affected public APIs, behavior, supported runtimes, schemas,
   persisted models, or serialized state.
3. For a patch candidate, verify public API compatibility and complete the
   serialization compatibility gate. For a minor candidate, verify that
   existing APIs and previously serialized state remain usable.
4. If either compatibility check fails, or evidence is insufficient, stop at
   **manual review required**. Do not apply a patch or minor version to avoid
   confronting an incompatible change.
5. Report the published base and target line, recommendation, target version,
   included changes, API and serialization evidence, tests run, and unresolved
   risks. If the user asks to apply the recommended patch/minor version, update
   the coordinated project core revision in all three POMs and validate the
   core, Java 8, and MCP Maven configurations. A default-branch push triggers
   release asset builds only when the core POM revision changes; unrelated POM
   edits do not create a release. A version change normally creates a draft;
   `[publish-release]` in the head commit message requests publication. Do not
   merge or publish without authorization.

## Expected Result

Return one of:

- **PATCH** with the target patch version and passing compatibility evidence.
- **MINOR** with the target minor version and a backward-compatible additive
  change summary.
- **MANUAL REVIEW REQUIRED** with the incompatible or unverified contract and
  missing evidence. Actual breaking changes need major review; uncertainty alone
  does not establish that a major bump is necessary.