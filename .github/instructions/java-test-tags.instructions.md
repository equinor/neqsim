---
description: "Tag slow Java tests and tests that read documentation Markdown."
applyTo: "**/src/test/java/**/*.java,neqsim-process/src/test/java/**/*.java"
---

# Java test tags

Use `org.junit.jupiter.api.Tag`. Tag the test method, not the class, so the other
tests of the class stay in the default suite. Tag the class only when the rule
holds for every test in it.

## Slow tests

- A JUnit test that takes longer than 15 seconds shall be tagged `@Tag("slow")`.
  This applies to new tests and to existing tests that have grown past the limit.
- Measure with the per-test time in the Surefire report
  (`target/surefire-reports/TEST-*.xml`), preferably from the CI fast-test job
  (`fast-test-reports-<platform>` artifact). For a parameterized or repeated test
  use the total over all invocations of the method.
- The default build excludes `slow`; CI runs these tests in the slow-test shards.
  Run them locally with `-Dgroups=slow -DexcludedTestGroups=`.
- A workflow or script that selects a test class by name with `-Dtest=` skips its
  slow-tagged methods unless it also passes `-DexcludedTestGroups=`. Check such
  selectors when tagging a test.

## Documentation tests

- A JUnit test that reads Markdown files under `docs/`, including a test that
  verifies that the code examples in them work, shall be tagged
  `@Tag("documentation")`.
- Use `documentation` alone for such a test, also when it takes longer than
  15 seconds.
- Add the class to `.github/scripts/documentation-junit-tests.txt`. The core
  module excludes `documentation` from the default build, and the documentation
  CI job runs only the classes in that inventory.
- Run them locally with
  `./mvnw -pl :neqsim-process test -Dgroups=documentation -DexcludedTestGroups=`.
