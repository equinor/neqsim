---
title: "NRC-5953: NeqSim 4.0 Java 17 library and MCP distribution"
description: "Proposed ownership of reusable Java APIs and MCP runners, release files, compatibility checks and rollback for NeqSim 4.0."
---

# NRC-5953: NeqSim 4.0 Java 17 library and MCP distribution

- Status: PROPOSED
- Owners: @EvenSol (NeqSim and MCP), @fannemel (shared Java build)
- Created: 2026-12-21
- Target release: 4.0
- Related work: [Java 17 migration](https://github.com/equinor/neqsim/issues/5953) and [module architecture](https://github.com/equinor/neqsim/issues/5373)

## Context and problem

The intermediate `neqsim-agentic` module houses both MCP runners and reusable
engineering APIs. Consumers of validation and integration code must select a
module that also carries server-facing code. Changes to the runner inventory
span two source trees. Maintaining an additional Java 8 distribution also
requires separate POMs, CI jobs and release checks.

## Decision

Use two runtime boundaries. Place reusable Java APIs, fixtures and their tests
under `src`. Place MCP tool adapters, runners, schemas, evidence inventory and
protocol tests under `neqsim-mcp-server`. The server depends directly on the
process library. The library must compile, test and run independently of the
server. Preserve `neqsim-distribution` as packaging for the existing Maven
coordinate and standalone JAR. Retire the separate agentic module.

Compile library sources and executable documentation with `--release 17`.
Keep JDK 21 for the source build and the Quarkus server. A Java 17 runtime
must suffice for library consumers. Allow a separate decision on smaller
thermodynamic and Python distributions under issue #5373.

## Public contracts affected

| Consumer | Deliverable for 4.0 |
| --- | --- |
| Maven | `com.equinor.neqsim:neqsim` with its transitive dependencies |
| Standalone JVM or Python gateway | `neqsim-<version>-shaded.jar` |
| MCP client | `neqsim-mcp-server-<version>-runner.jar` over STDIO or HTTP |

Keep release checksums, the existing MCP tool names and wire schemas. Preserve
the package names of reusable Java classes. Consumers of the intermediate
artifact or a Java 8 build need migration. Verify published artifact history
and any deprecation obligations under the [API lifecycle](../development/api-lifecycle.md)
before the major release.

## Engineering and safety boundary

Ownership changes leave the thermodynamic methods, correlations, numerical
tolerances and model qualification levels unchanged. Protocol checks verify
transport and class availability. Engineering qualification remains specific
to each calculation and its operating range.

## Compatibility and migration

Applications using reusable integration, validation or benchmark classes
should depend on the public NeqSim library. Move runner calls to the MCP
protocol or use the Java simulation API directly. Pin legacy Java 8 clients
and the IKVM-based CAPE-OPEN installer to compatible historical builds until
their host supports the new runtime. Keep historical downloads available.

## Validation and qualification evidence

1. Build the library alone and the optional server against the same revision.
2. Check the slim and shaded JARs for Java 17 bytecode, the reusable APIs and
   the absence of server classes. Run a TP flash with the shaded JAR on Java 17.
3. Launch the packaged runner on Java 21. Verify its embedded library version,
   inventory, schemas and JSON-RPC behavior. Exercise moved tests in their new modules.
4. Confirm release names and checksums in staging. Require successful signing,
   source and Javadoc attachments and a verified Maven Central deployment path
   before enabling publication.

## Alternatives considered

Keeping the intermediate artifact preserves a third classpath for shared
APIs. Moving every class into the server would require downstream Java clients
to load server dependencies. Moving runners into the library would couple
protocol changes to library packaging and expose server code to ordinary clients.

## Rollback strategy

Before release, revert the source moves, POMs, workflows and inventory together.
Rebuild both distributions from the same revision and rerun the compatibility
checks. After publication, keep immutable release artifacts and advise affected
clients to pin the last compatible release until a corrective release is ready.

## Decision record

The proposal was merged in [#6212](https://github.com/equinor/neqsim/pull/6212)
under the prior process without recording acceptance. Java 8 support was removed
by [#6225](https://github.com/equinor/neqsim/pull/6225), and the agentic module
was consolidated into the MCP server by [#6224](https://github.com/equinor/neqsim/pull/6224).
Reusable validation and benchmark classes remain in the MCP server rather than
the core library, so the complete proposed boundary is not yet implemented.
Status remains PROPOSED; independent compatibility review and release
authorization are not inferred from the merged work.
