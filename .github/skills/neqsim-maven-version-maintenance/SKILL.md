---
name: neqsim-maven-version-maintenance
description: "USE WHEN: updating or reviewing dependency or Maven plugin versions in NeqSim. Check core Java 17 compatibility, the optional Java 21 MCP server and distribution packaging."
last_verified: "2026-12-21"
---

# NeqSim Maven Version Maintenance

1. Inspect the working tree and identify which POM owns the version. The
   parent `pom.xml` defines the reactor. Library dependencies belong in
   `pom-process.xml`, packaging in `neqsim-distribution/pom.xml` and Quarkus
   and MCP dependencies in `neqsim-mcp-server/pom.xml`.
2. Verify the proposed release and runtime requirements. With JDK 21+, use
   these reports to identify candidates for review.

   ```bash
   ./mvnw -Pserver versions:display-dependency-updates
   ./mvnw -Pserver versions:display-plugin-updates
   ```

3. Preserve existing scopes and plugin configuration unless the update calls
   for a documented change. Keep transport dependencies out of the core.
   Review dependencies and plugins individually. Avoid bulk upgrades and
   unrelated project version changes.
4. Run a focused test, then check both build paths.

   ```bash
   ./mvnw clean package
   ./mvnw -Pserver -pl :neqsim-mcp-server -am package
   ```

5. Exercise the packaged library on Java 17. The compiler release setting
   alone cannot prove that transitive dependencies run on that JVM. For
   server or shared changes, exercise the packaged MCP server on Java 21.
   Report coordinates, versions, commands, outcomes and any unverified checks.
