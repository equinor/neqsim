"""Tests for documentation test selection and CI path routing."""

import contextlib
import fnmatch
import io
import re
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import documentation_junit_tests as selection

WORKFLOW = selection.ROOT / ".github/workflows/core-run-build-test-and-javadoc.yml"
DOC_WORKFLOW = selection.ROOT / ".github/workflows/docs-junit-consistency.yml"


def workflow_filters() -> dict[str, list[str]]:
    """Read the path filters from the workflow rather than duplicate them."""
    text = WORKFLOW.read_text(encoding="utf-8")
    if "predicate-quantifier: some-with-excludes" not in text:
        raise ValueError("Path filter must use some-with-excludes")
    block = text.split("          filters: |\n", 1)[1].split("      - name:", 1)[0]
    filters = {}
    current = None
    for line in block.splitlines():
        match = re.fullmatch(r"            (\w+):", line)
        if match:
            current = match.group(1)
            filters[current] = []
            continue
        match = re.fullmatch(r"              - '([^']+)'", line)
        if match and current:
            filters[current].append(match.group(1))
        elif line.strip():
            raise ValueError(f"Unexpected workflow filter line: {line}")
    return filters


def matches_filter(files: list[str], patterns: list[str]) -> bool:
    """Model the workflow's some-with-excludes filters for routing examples."""

    def matches(path: str, pattern: str) -> bool:
        return fnmatch.fnmatchcase(path, pattern) or (
            pattern.startswith("**/") and fnmatch.fnmatchcase(path, pattern[3:])
        )

    included = [pattern for pattern in patterns if not pattern.startswith("!")]
    excluded = [pattern[1:] for pattern in patterns if pattern.startswith("!")]
    return any(
        any(matches(path, pattern) for pattern in included)
        and not any(matches(path, pattern) for pattern in excluded)
        for path in files
    )


class RoutingTest(unittest.TestCase):
    """Exercise documentation-only, code-only and mixed changes."""

    @classmethod
    def setUpClass(cls):
        cls.filters = workflow_filters()

    def routes(self, files):
        tests = matches_filter(files, self.filters["java_sources"]) or matches_filter(
            files, self.filters["other_test_inputs"]
        )
        return tests, matches_filter(files, self.filters["documentation"])

    def test_documentation_alone_does_not_run_full_suites(self):
        for path in (
            "README.md",
            "docs/development/BUILD.md",
            "docs/examples/Example.java",
            "docs/examples/pom.xml",
            "docs/image.svg",
        ):
            with self.subTest(path=path):
                self.assertEqual((False, True), self.routes([path]))
                self.assertFalse(matches_filter([path], self.filters["run_javadoc"]))

    def test_code_and_mixed_changes_run_expected_suites(self):
        for path in (
            "neqsim-process/src/main/java/Example.java",
            "pom.xml",
            "neqsim-process/src/test/resources/input.csv",
        ):
            with self.subTest(path=path):
                self.assertEqual((True, False), self.routes([path]))
                self.assertEqual((True, True), self.routes([path, "docs/guide.md"]))

    def test_markdown_test_fixture_still_runs_full_suites(self):
        self.assertEqual(
            (True, True), self.routes(["neqsim-process/src/test/resources/example.md"])
        )

    def test_inventory_and_workflow_changes_run_documentation_tests(self):
        for path in (
            ".github/scripts/documentation-junit-tests.txt",
            ".github/scripts/documentation_junit_tests.py",
            ".github/scripts/test_documentation_junit_tests.py",
            ".github/workflows/core-run-build-test-and-javadoc.yml",
        ):
            with self.subTest(path=path):
                self.assertTrue(self.routes([path])[1])

    def test_documentation_job_installs_core_before_running_mcp_tests(self):
        workflow = WORKFLOW.read_text(encoding="utf-8")
        job = workflow.split("  test_documentation:\n", 1)[1].split(
            "\n  test_javadoc:", 1
        )[0]
        install = job.index("-pl :neqsim-process -am install")
        core = job.index(
            '-pl :neqsim-process test \\\n            "-Dtest=$core_tests"'
        )
        mcp = job.index(
            '-f neqsim-mcp-server/pom.xml test \\\n            "-Dtest=$mcp_tests"'
        )
        self.assertLess(install, core)
        self.assertLess(core, mcp)
        self.assertIn("-Dsurefire.failIfNoSpecifiedTests=true", job[core:mcp])
        self.assertIn("-Dsurefire.failIfNoSpecifiedTests=true", job[mcp:])

    def test_documentation_only_workflow_runs_on_all_pull_requests_and_pushes(self):
        workflow = DOC_WORKFLOW.read_text(encoding="utf-8")
        self.assertIn("  pull_request:\n    branches: [master]", workflow)
        self.assertIn("  push:\n    branches: [master]", workflow)
        self.assertNotIn("    paths:", workflow)
        self.assertIn("-DtestWorkingDirectory=$GITHUB_WORKSPACE", workflow)
        self.assertIn("-Dgroups=documentation", workflow)


class SelectionTest(unittest.TestCase):
    """Fail closed on stale, duplicate or empty inventories."""

    def test_report_verification_uses_the_owning_module_output(self):
        for module, report_root in (
            ("core", selection.ROOT / "neqsim-process/target/surefire-reports"),
            ("mcp", selection.ROOT / "neqsim-mcp-server/target/surefire-reports"),
        ):
            with self.subTest(module=module):
                with (
                    patch(
                        "sys.argv",
                        ["documentation_junit_tests.py", module, "--verify-reports"],
                    ),
                    patch.object(selection, "verify_reports") as verify_reports,
                ):
                    selection.main()
                self.assertEqual(verify_reports.call_args.args[1], report_root)

    def test_repository_inventory_selects_both_modules(self):
        self.assertIn(
            "neqsim.documentation.JavaGettingStartedGuideDocumentationTest",
            selection.select_tests("core"),
        )
        self.assertIn(
            "neqsim.mcp.runners.RootCauseMassBalanceTest", selection.select_tests("mcp")
        )

    def test_documentation_tagged_tests_are_in_inventory(self):
        tagged = []
        for module, root in selection.TEST_ROOTS.items():
            inventory = set(selection.select_tests(module))
            for path in root.rglob("*.java"):
                source = path.read_text(encoding="utf-8")
                if '@Tag("documentation")' not in source:
                    continue
                name = ".".join(path.relative_to(root).with_suffix("").parts)
                tagged.append(name)
                self.assertIn(name, inventory)
        self.assertIn(
            "neqsim.thermodynamicoperations.flashops.saturationops.HydrateModelsGuideDocumentationTest",
            tagged,
        )
        self.assertIn("neqsim.mcp.runners.RootCauseMassBalanceTest", tagged)

    def test_invalid_or_missing_entries_fail(self):
        with tempfile.TemporaryDirectory() as directory:
            base = Path(directory)
            core, mcp = base / "core", base / "mcp"
            for root in (core, mcp):
                (root / "pkg").mkdir(parents=True)
            (core / "pkg/ExampleTest.java").touch()
            (mcp / "pkg/ServerTest.java").touch()
            inventory = base / "inventory.txt"
            with patch.dict(selection.TEST_ROOTS, {"core": core, "mcp": mcp}):
                inventory.write_text(
                    "pkg.ExampleTest\npkg.ServerTest\n", encoding="utf-8"
                )
                self.assertEqual(
                    ["pkg.ExampleTest"], selection.select_tests("core", inventory)
                )
                for content in (
                    "pkg.ExampleTest\npkg.ExampleTest\n",
                    "pkg.MissingTest\n",
                    "not-a-class\n",
                    "pkg.ServerTest\n",
                ):
                    with self.subTest(content=content):
                        inventory.write_text(content, encoding="utf-8")
                        with self.assertRaises(ValueError):
                            selection.select_tests("core", inventory)

    def test_reports_require_an_executed_test_for_every_class(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            report = root / "TEST-pkg.ExampleTest.xml"
            for content in (
                None,
                '<testsuite tests="1" skipped="1"/>',
                '<testsuite tests="0" skipped="0"/>',
            ):
                with self.subTest(content=content):
                    if content is not None:
                        report.write_text(content, encoding="utf-8")
                    with self.assertRaises(ValueError):
                        selection.verify_reports(["pkg.ExampleTest"], root)
            report.write_text('<testsuite tests="2" skipped="1"/>', encoding="utf-8")
            selection.verify_reports(["pkg.ExampleTest"], root)

    def test_report_verification_reads_each_module_build_directory(self):
        for module, test_root in selection.TEST_ROOTS.items():
            with (
                self.subTest(module=module),
                patch.object(sys, "argv", ["selection", module, "--verify-reports"]),
                patch.object(selection, "verify_reports") as verify,
                contextlib.redirect_stdout(io.StringIO()),
            ):
                selection.main()
                module_root = test_root.parents[2]
                self.assertTrue((module_root / "pom.xml").is_file())
                self.assertEqual(
                    module_root / "target/surefire-reports", verify.call_args.args[1]
                )


if __name__ == "__main__":
    unittest.main()
