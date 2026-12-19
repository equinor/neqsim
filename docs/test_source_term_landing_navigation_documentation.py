"""Contracts for source-term navigation and runtime guidance on documentation landing pages."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS_DIR = ROOT / "docs"
MAIN_LANDING = DOCS_DIR / "README.md"
SAFETY_LANDING = DOCS_DIR / "process/safety/README.md"
REFERENCE_INDEX = DOCS_DIR / "REFERENCE_MANUAL_INDEX.md"
RELEASE_GUIDE = DOCS_DIR / "process/safety/release-flow-models.md"
STATUS_GUIDE = DOCS_DIR / "process/safety/source-term-platform-status.md"
DECISION_SOURCE = (
    ROOT
    / "src/main/java/neqsim/process/safety/release/ReleaseQualificationDecision.java"
)
POM = ROOT / "pom-process.xml"
POM_JAVA8 = ROOT / "pom-processJava8.xml"
REPOSITORY_README = ROOT / "README.md"


def test_changed_landing_pages_keep_jekyll_structure() -> None:
    """Require searchable front matter without a duplicate page title."""
    for path, title in (
        (MAIN_LANDING, "title: NeqSim Documentation"),
        (SAFETY_LANDING, "title: Safety Systems Package"),
    ):
        text = path.read_text(encoding="utf-8")
        assert text.startswith("---\n")
        assert title in text.split("---", 2)[1]
        assert "description:" in text.split("---", 2)[1]
        assert not re.search(r"^# ", text, re.MULTILINE), path


def test_main_landing_states_the_two_java_artifacts() -> None:
    """Keep published runtime guidance aligned with both build descriptors."""
    landing = MAIN_LANDING.read_text(encoding="utf-8")
    pom = POM.read_text(encoding="utf-8")
    pom_java8 = POM_JAVA8.read_text(encoding="utf-8")
    repository_readme = REPOSITORY_README.read_text(encoding="utf-8")

    assert "<release>17</release>" in pom
    assert "<source>1.8</source>" in pom_java8
    assert "<target>1.8</target>" in pom_java8
    assert "| **NeqSim core library** | 17+ (default) |" in repository_readme
    assert "| **NeqSim core library (`-Java8`)** | 8+ |" in repository_readme

    assert "| Default Java artifact | Java 17+ |" in landing
    assert "| Java 8 compatibility artifact | Java 8+ |" in landing
    assert "Use the separate `-Java8` artifact built from `pomJava8.xml`." in landing
    assert "Java:** 8+ (builds on 8, 11, 17, 21)" not in landing


def test_landing_pages_route_the_source_term_workflow() -> None:
    """Require a discoverable path from the main index through safety qualification."""
    main = MAIN_LANDING.read_text(encoding="utf-8")
    safety = SAFETY_LANDING.read_text(encoding="utf-8")

    assert (
        "[process/safety/source-term-platform-status]"
        "(process/safety/source-term-platform-status)" in main
    )
    assert "[Model-explicit release source terms](release-flow-models)" in safety
    assert (
        "[Source-term platform implementation status]"
        "(source-term-platform-status)" in safety
    )
    assert "`ReleaseModelEvidence`" in safety
    assert "`ReleaseQualificationDecision`" in safety
    assert "does not establish reviewer authority or engineering adequacy" in safety


def test_source_term_routes_resolve_and_are_indexed() -> None:
    """Resolve extensionless published routes and retain reference-manual entries."""
    reference = REFERENCE_INDEX.read_text(encoding="utf-8")
    safety = SAFETY_LANDING.read_text(encoding="utf-8")

    expected = {
        "release-flow-models": RELEASE_GUIDE,
        "source-term-platform-status": STATUS_GUIDE,
    }
    for href, target in expected.items():
        assert f"]({href})" in safety
        assert target.is_file()
        text = target.read_text(encoding="utf-8")
        assert text.startswith("---\ntitle:")
        assert "description:" in text.split("---", 2)[1]

    assert (
        "[docs/process/safety/release-flow-models.md]"
        "(process/safety/release-flow-models.md)" in reference
    )
    assert (
        "[docs/process/safety/source-term-platform-status.md]"
        "(process/safety/source-term-platform-status.md)" in reference
    )


def test_accountable_decision_wording_matches_the_merged_source() -> None:
    """Anchor landing-page boundaries to the immutable qualification artifact."""
    source = DECISION_SOURCE.read_text(encoding="utf-8")
    status = STATUS_GUIDE.read_text(encoding="utf-8")

    assert "public final class ReleaseQualificationDecision" in source
    assert "enum Disposition" in source
    assert "UNQUALIFIED" in source
    assert "QUALIFIED_FOR_SCOPE" in source
    assert "REJECTED" in source
    assert "validates the attestation structure" in source
    assert (
        "current built-in models still have no accountable qualification decisions"
        in status
    )


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str,
) -> unittest.TestSuite:
    """Expose function-style checks to unittest discovery."""
    del loader, tests, pattern
    suite = unittest.TestSuite()
    for function in (
        test_changed_landing_pages_keep_jekyll_structure,
        test_main_landing_states_the_two_java_artifacts,
        test_landing_pages_route_the_source_term_workflow,
        test_source_term_routes_resolve_and_are_indexed,
        test_accountable_decision_wording_matches_the_merged_source,
    ):
        suite.addTest(unittest.FunctionTestCase(function))
    return suite


if __name__ == "__main__":
    unittest.main()
