"""Contract tests for the differential-pressure documentation example."""

from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GUIDE = ROOT / "docs/process/equipment/differential_pressure.md"
ORIFICE = (
    ROOT
    / "src/main/java/neqsim/process/equipment/diffpressure/Orifice.java"
)
CALCULATOR = (
    ROOT
    / "src/main/java/neqsim/process/equipment/diffpressure/"
    "DifferentialPressureFlowCalculator.java"
)
JAVA_REGRESSION = (
    ROOT
    / "src/test/java/neqsim/documentation/"
    "DifferentialPressureDocumentationTest.java"
)
MARKER = "<!-- differential-pressure-example: transient-orifice-uuid -->"
OWNER_LINK = (
    "[`DifferentialPressureDocumentationTest`]"
    "(../../../src/test/java/neqsim/documentation/"
    "DifferentialPressureDocumentationTest.java)"
)
FOCUSED_COMMAND = (
    "./mvnw -Dtest=DifferentialPressureDocumentationTest test"
)


class DifferentialPressureDocumentationContractTest(unittest.TestCase):
    """Keep the guide aligned with source APIs and its executable owner."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.guide = GUIDE.read_text(encoding="utf-8")
        cls.orifice = ORIFICE.read_text(encoding="utf-8")
        cls.calculator = CALCULATOR.read_text(encoding="utf-8")
        cls.java_regression = JAVA_REGRESSION.read_text(encoding="utf-8")

    def test_front_matter_math_and_links_are_present(self) -> None:
        """Require the repository documentation conventions used by the guide."""
        self.assertTrue(self.guide.startswith("---\n"))
        self.assertIn("title:", self.guide)
        self.assertIn("description:", self.guide)
        self.assertIn("keywords:", self.guide)
        self.assertIn("$$", self.guide)
        for link in (
            "../screening_calculators",
            "vessel_depressurization",
            "../../wiki/flow_meter_models",
            "../processmodel/process_system",
        ):
            self.assertIn(link, self.guide)

    def test_documented_orifice_api_exists_in_source(self) -> None:
        """Anchor the equipment guidance to the current source signatures."""
        for signature in (
            r"public\\s+Orifice\\s*\\(\\s*String\\s+name\\s*,"
            r"\\s*double\\s+diameter\\s*,"
            r"\\s*double\\s+orificeDiameter\\s*,"
            r"\\s*double\\s+pressureUpstream\\s*,"
            r"\\s*double\\s+pressureDownstream\\s*,"
            r"\\s*double\\s+dischargeCoefficient\\s*\\)",
            r"public\\s+void\\s+runTransient\\s*"
            r"\\(\\s*double\\s+dt\\s*,\\s*UUID\\s+id\\s*\\)",
            r"public\\s+static\\s+double\\s+calculateMassFlowRate\\s*\\(",
        ):
            self.assertRegex(self.orifice, signature)

    def test_documented_calculator_api_exists_in_source(self) -> None:
        """Anchor the array calculator guidance to its static-only API."""
        self.assertRegex(
            self.calculator,
            r"private\s+DifferentialPressureFlowCalculator\s*\(\s*\)",
        )
        self.assertRegex(
            self.calculator,
            r"public\s+static\s+FlowCalculationResult\s+calculate\s*\(",
        )

    def test_units_and_behavioral_boundaries_are_explicit(self) -> None:
        """Retain the unit conversions and modeling limits users need."""
        for token in (
            "pipe diameter in mm",
            "upstream barg",
            "Differential pressure",
            "MSm3/day",
            "quasi-steady algebraic restriction",
            "Repeated refinement calls",
            "does not remove mass from a tank or vessel",
        ):
            self.assertIn(token, self.guide)

    def test_stale_nonexistent_calls_do_not_return(self) -> None:
        """Reject APIs and unsafe example fragments removed by this repair."""
        for token in (
            "new DifferentialPressureFlowCalculator()",
            ".setPipeDiameter(",
            ".setOrificeDiameter(",
            ".setDifferentialPressure(",
            ".calculateMassFlow(fluid)",
            ".setDiameter(",
            ".getDp(",
            "new Tank(\"",
            ".removeMass(",
            "System.out",
        ):
            self.assertNotIn(token, self.guide)

    def test_example_has_one_owner_and_one_java_fence(self) -> None:
        """Bind one literal fence to the Java 8 compile-and-run regression."""
        self.assertEqual(1, self.guide.count(MARKER))
        example_region = self.guide.split(MARKER, 1)[1]
        self.assertEqual(1, len(re.findall(r"```java\n", example_region)))
        self.assertEqual(1, self.guide.count(OWNER_LINK))
        self.assertEqual(1, self.guide.count(FOCUSED_COMMAND))
        self.assertTrue(JAVA_REGRESSION.is_file())

    def test_example_exercises_physical_step_ownership(self) -> None:
        """Require the complete Java 8 example and its executable assertions."""
        match = re.search(
            re.escape(MARKER) + r".*?```java\n(.*?)\n```",
            self.guide,
            flags=re.DOTALL,
        )
        self.assertIsNotNone(match)
        source = match.group(1)
        for token in (
            "new SystemSrkEos(298.15, 50.0)",
            "new Orifice(\"RO-101\", 0.10, 0.05, 50.0, 20.0, 0.61)",
            "restriction.runTransient(2.0, stepA)",
            "restriction.runTransient(2.0, stepB)",
            "assert Double.isFinite(flowKgPerSecond)",
            "assert flowKgPerSecond > 0.0",
            "assert Math.abs(outletPressureBara - 20.0)",
            "assert Math.abs(restriction.getTime() - 4.0)",
            "LogManager.getLogger",
        ):
            self.assertIn(token, source)
        self.assertNotIn("var ", source)
        self.assertNotIn("System.out", source)


def load_tests(
    loader: unittest.TestLoader,
    tests: unittest.TestSuite,
    pattern: str | None,
) -> unittest.TestSuite:
    """Expose the contract to unittest discovery from the documentation tree."""
    del tests, pattern
    return loader.loadTestsFromTestCase(
        DifferentialPressureDocumentationContractTest
    )
