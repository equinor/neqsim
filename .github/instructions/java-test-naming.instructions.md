---
description: "Use singular Test suffixes for Java test classes."
applyTo: "**/src/test/java/**/*.java,neqsim-process/src/test/java/**/*.java"
---

# Java test naming

- Name Java test files and their top-level classes `*Test`, not `*Tests`.
- When changing an existing `*Tests.java` file, rename the file and class to
  `*Test.java` and update test selectors, evidence references, and documentation.
- This is a repository convention; Maven Surefire also recognizes other patterns.
