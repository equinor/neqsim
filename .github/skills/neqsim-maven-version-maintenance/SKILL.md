---
name: neqsim-maven-version-maintenance
description: "USE WHEN: updating or reviewing dependency or Maven plugin versions in NeqSim. Keeps the active root and module Maven configurations coordinated and verifies the supported Java targets."
last_verified: "2026-12-22"
---

# NeqSim Maven Version Maintenance

Use this workflow when changing a library dependency or Maven plugin version.
The root and module POMs share project configuration; inspect where each
dependency or plugin is declared instead of assuming every POM needs a copy.

## Workflow

1. Inspect the active root, process, distribution and MCP POMs as relevant.
   Identify the dependency or plugin coordinates, scope, and current version.
   Do not assume the declarations match or that a module owns a copied version.
2. Establish the intended version from the request or a trustworthy release
   source. For an update scan, query dependencies and plugins separately:

   ```bash
   ./mvnw versions:display-dependency-updates
   ./mvnw versions:display-plugin-updates
   ```

   Treat reported versions as candidates, not automatic recommendations. Check
   the artifact's runtime requirements and release notes.
3. Make the requested changes only in the POMs that own or intentionally
   override the configuration. Preserve dependency scopes and plugin settings.
   Do not modify unrelated plugin, dependency, or project versions as part of a
   narrow update.
4. Validate the affected Maven configuration and run the narrowest relevant
   tests. Core sources target Java 17 and require JDK 21 or newer to build;
   MCP server sources use Java 21.
5. Summarize the coordinates changed, the version chosen, exact validation
   commands and outcomes, and any unresolved runtime or compatibility risks.

## Scope

- Dependency version reports cover project dependencies; plugin version reports
  cover Maven build plugins. Review each category separately.
- Do not use `versions:use-latest-*` or bulk rewrite goals without reviewing
  every proposed change for project compatibility.
- The MCP artifact version is separately declared. Combined releases require
  the exact core version; independent MCP releases must keep the same
  major/minor and use either the identical version or a higher patch.
