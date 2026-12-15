"""Contracts for engineering, safety, risk, and field-development documentation."""

import re
import unittest
from pathlib import Path
from urllib.parse import unquote, urlsplit

DOCS = Path(__file__).resolve().parent
FIELD_DEVELOPMENT_OVERVIEW = DOCS / "fielddevelopment/README.md"
REFERENCE_MANUAL_INDEX = DOCS / "REFERENCE_MANUAL_INDEX.md"
HOST_TIE_IN_PAGE = DOCS / "fielddevelopment/HOST_TIE_IN_CAPACITY.md"
HOST_TIE_IN_TEST = (
    DOCS.parent
    / "src/test/java/neqsim/process/fielddevelopment/FieldDevelopmentOverviewDocumentationTest.java"
)
FIELD_LIFECYCLE_PAGE = DOCS / "fielddevelopment/FIELD_LIFECYCLE_SIMULATION.md"
FIELD_LIFECYCLE_CASE = DOCS.parent / (
    "src/main/java/neqsim/process/fielddevelopment/lifecycle/NorwegianOilFieldCase.java"
)
FIELD_LIFECYCLE_TEST = DOCS.parent / (
    "src/test/java/neqsim/process/fielddevelopment/lifecycle/NorwegianOilFieldLifecycleTest.java"
)
PRESSURE_MONITORING_PAGE = DOCS / "safety/PRESSURE_MONITORING_ESD.md"
ESD_BLOWDOWN_EXAMPLE = DOCS.parent / (
    "src/test/java/neqsim/process/util/example/ESDBlowdownSystemExample.java"
)
ESD_BLOWDOWN_TEST = DOCS.parent / (
    "src/test/java/neqsim/process/equipment/valve/BlowdownValveESDSystemTest.java"
)
SCOPE_PAGES = (
    DOCS / "examples/FieldDevelopmentWorkflow.md",
    DOCS / "fielddevelopment/API_GUIDE.md",
    DOCS / "fielddevelopment/DECISION_ENGINE_WORKFLOWS.md",
    DOCS / "fielddevelopment/DIGITAL_FIELD_TWIN.md",
    DOCS / "fielddevelopment/FIELD_DEVELOPMENT_STRATEGY.md",
    DOCS / "fielddevelopment/FIELD_LIFECYCLE_SIMULATION.md",
    DOCS / "fielddevelopment/HOST_TIE_IN_CAPACITY.md",
    DOCS / "fielddevelopment/INTEGRATED_FIELD_DEVELOPMENT_FRAMEWORK.md",
    DOCS / "fielddevelopment/INTEGRATED_PRODUCTION_MODELLING.md",
    DOCS / "fielddevelopment/LATE_LIFE_OPERATIONS.md",
    DOCS / "fielddevelopment/MATHEMATICAL_REFERENCE.md",
    DOCS / "fielddevelopment/MULTI_SCENARIO_PRODUCTION_OPTIMIZATION.md",
    DOCS / "fielddevelopment/PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE.md",
    DOCS / "fielddevelopment/SURF_LINE_DESIGN_OPTIMIZATION.md",
    DOCS / "fielddevelopment/README.md",
    DOCS / "process/DESIGN_FRAMEWORK.md",
    DOCS / "process/design/templates_guide.md",
    DOCS / "process/mechanical_design.md",
    DOCS / "process/mechanical_design/tema_standard_guide.md",
    DOCS / "process/mechanical_design/thermal_hydraulic_design.md",
    DOCS / "process/mechanical_design/two_phase_heat_transfer.md",
    DOCS / "process/mechanical_design_database.md",
    DOCS / "process/mechanical_design_standards.md",
    DOCS / "process/safety/README.md",
    DOCS / "process/safety/release-dispersion-scenarios.md",
    DOCS / "process/safety/scenario-generation.md",
    DOCS / "risk/PHYSICS_BASED_RISK_INTEGRATION.md",
    DOCS / "risk/README.md",
    DOCS / "risk/RELIABILITY_DATA_GUIDE.md",
    DOCS / "risk/api-reference.md",
    DOCS / "risk/bowtie-analysis.md",
    DOCS / "risk/condition-based.md",
    DOCS / "risk/degraded-operation.md",
    DOCS / "risk/dependency-analysis.md",
    DOCS / "risk/dynamic-simulation.md",
    DOCS / "risk/equipment-failure.md",
    DOCS / "risk/index.md",
    DOCS / "risk/mathematical-reference.md",
    DOCS / "risk/monte-carlo.md",
    DOCS / "risk/overview.md",
    DOCS / "risk/production-impact.md",
    DOCS / "risk/risk-matrix.md",
    DOCS / "risk/sis-integration.md",
    DOCS / "risk/stid-tagging.md",
    DOCS / "risk/topology.md",
    PRESSURE_MONITORING_PAGE,
)


def metadata_value(metadata, name):
    """Return a plain scalar, including folded YAML front-matter values."""
    prefix = name + ":"
    lines = metadata.splitlines()
    for index, line in enumerate(lines):
        if not line.startswith(prefix):
            continue
        value = line[len(prefix) :].strip()
        if value in {">", ">-", "|", "|-"}:
            parts = []
            for continuation in lines[index + 1 :]:
                if continuation and not continuation[0].isspace():
                    break
                if continuation.strip():
                    parts.append(continuation.strip())
            return " ".join(parts)
        return value.strip().strip("'\"")
    return ""


def parse_front_matter(source):
    """Return title, description, and body from one Markdown page."""
    match = re.match(
        r"\A---\n(?P<metadata>.*?)\n---\n(?P<body>.*)\Z", source, re.DOTALL
    )
    if match is None:
        raise AssertionError("Missing Jekyll front matter")
    metadata = match.group("metadata")
    return (
        metadata_value(metadata, "title"),
        metadata_value(metadata, "description"),
        match.group("body"),
    )


def remove_fenced_code(source):
    """Remove fenced examples and reject unmatched backtick or tilde fences."""
    rendered = []
    fence_character = None
    for line in source.splitlines():
        marker = re.match(r"^\s*(\x60{3,}|~{3,})", line)
        if marker is not None:
            character = marker.group(1)[0]
            if fence_character is None:
                fence_character = character
            elif character == fence_character:
                fence_character = None
            continue
        if fence_character is None:
            rendered.append(line)

    if fence_character is not None:
        raise AssertionError("Unclosed fenced code block")
    return "\n".join(rendered)


def target_candidates(source, target):
    """Return repository-source candidates for one documentation target."""
    parsed = urlsplit(target.strip().strip("<>"))
    if parsed.scheme or parsed.netloc or target.startswith("#"):
        return ()

    relative = unquote(parsed.path)
    if not relative:
        return ()
    if relative.startswith("/"):
        destination = (DOCS / relative.lstrip("/")).resolve()
    else:
        destination = (source.parent / relative).resolve()

    candidates = [destination]
    if destination.suffix == ".html":
        candidates.append(destination.with_suffix(".md"))
    if relative.endswith("/") or not destination.suffix:
        candidates.extend(
            (
                destination / "index.md",
                destination / "README.md",
                destination.with_suffix(".md"),
            )
        )
    return tuple(candidates)


class EngineeringSafetyFieldDocumentationContractTest(unittest.TestCase):
    """Protect the frozen rotation-scope-4 documentation surface."""

    def test_frozen_scope_exists(self):
        self.assertEqual(46, len(SCOPE_PAGES))
        for page in SCOPE_PAGES:
            with self.subTest(page=page):
                self.assertTrue(page.is_file())

    def test_pages_have_searchable_front_matter(self):
        for page in SCOPE_PAGES:
            with self.subTest(page=page):
                title, description, _body = parse_front_matter(
                    page.read_text(encoding="utf-8")
                )
                self.assertTrue(title)
                self.assertGreaterEqual(len(description.split()), 5)

    def test_front_matter_title_is_not_repeated_as_h1(self):
        for page in SCOPE_PAGES:
            with self.subTest(page=page):
                _title, _description, body = parse_front_matter(
                    page.read_text(encoding="utf-8")
                )
                rendered = remove_fenced_code(body)
                headings = re.findall(r"^#\s+(.+?)\s*$", rendered, re.MULTILINE)
                self.assertEqual([], headings)

    def test_pages_have_balanced_fenced_code(self):
        for page in SCOPE_PAGES:
            with self.subTest(page=page):
                _title, _description, body = parse_front_matter(
                    page.read_text(encoding="utf-8")
                )
                remove_fenced_code(body)

    def test_pages_use_supported_math_delimiters(self):
        unsupported = re.compile(r"\\\[|\\\]|\\\(|\\\)")
        for page in SCOPE_PAGES:
            with self.subTest(page=page):
                _title, _description, body = parse_front_matter(
                    page.read_text(encoding="utf-8")
                )
                self.assertIsNone(unsupported.search(remove_fenced_code(body)))

    def test_relative_source_links_resolve(self):
        markdown_link = re.compile(r"\[[^\]]*\]\(([^)\s]+)\)")
        html_link = re.compile(r"""href=["']([^"']+)["']""")
        for page in SCOPE_PAGES:
            _title, _description, body = parse_front_matter(
                page.read_text(encoding="utf-8")
            )
            rendered = remove_fenced_code(body)
            targets = markdown_link.findall(rendered)
            targets.extend(html_link.findall(rendered))
            for target in targets:
                candidates = target_candidates(page, target)
                if not candidates:
                    continue
                with self.subTest(page=page, target=target):
                    self.assertTrue(
                        any(candidate.exists() for candidate in candidates),
                        "Unresolved repository-relative target",
                    )

    def test_surf_thermal_design_guides_are_indexed(self):
        overview = FIELD_DEVELOPMENT_OVERVIEW.read_text(encoding="utf-8")
        reference_index = REFERENCE_MANUAL_INDEX.read_text(encoding="utf-8")
        routes = (
            (
                "SURF_LINE_DESIGN_OPTIMIZATION",
                "fielddevelopment/SURF_LINE_DESIGN_OPTIMIZATION.md",
            ),
            (
                "PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE",
                "fielddevelopment/PUBLISHED_ARRIVAL_TEMPERATURE_ACCEPTANCE.md",
            ),
        )

        for overview_route, reference_route in routes:
            with self.subTest(overview_route=overview_route):
                self.assertEqual(overview.count(f"]({overview_route})"), 1)
                self.assertEqual(reference_index.count(f"]({reference_route})"), 1)

    def test_host_tie_in_nameplate_quickstart_is_executable(self):
        page = HOST_TIE_IN_PAGE.read_text(encoding="utf-8")
        section = page.split("## Nameplate Ullage Example", 1)[1].split(
            "## Process-Equipment Capacity Layer", 1
        )[0]

        self.assertIn("public final class HostTieInCapacityQuickStart", section)
        self.assertIn(
            "LogManager.getLogger(HostTieInCapacityQuickStart.class)", section
        )
        self.assertIn('logger.info("{}", result.toMarkdownTable());', section)
        self.assertNotIn("System.out", section)

        regression = HOST_TIE_IN_TEST.read_text(encoding="utf-8")
        for source_contract in (
            "hostCapacityQuickStartReportsTheDocumentedHoldback",
            "gasCapacity(5.0)",
            "addPeriod(2028, 4.0, 0.0, 0.0, 0.0)",
            "addPeriod(2028, 3.0, 0.0, 0.0, 0.0)",
            "assertEquals(1.0, period.getAcceptedSatellite().getGasRateMSm3d()",
            "assertEquals(2.0, period.getHeldBackSatellite().getGasRateMSm3d()",
        ):
            with self.subTest(source_contract=source_contract):
                self.assertIn(source_contract, regression)

    def test_field_lifecycle_reference_case_has_executable_source_evidence(self):
        page = FIELD_LIFECYCLE_PAGE.read_text(encoding="utf-8")
        case = FIELD_LIFECYCLE_CASE.read_text(encoding="utf-8")
        regression = FIELD_LIFECYCLE_TEST.read_text(encoding="utf-8")

        for source_link in (
            "../../src/main/java/neqsim/process/fielddevelopment/lifecycle/"
            "NorwegianOilFieldCase.java",
            "../../src/test/java/neqsim/process/fielddevelopment/lifecycle/"
            "NorwegianOilFieldLifecycleTest.java",
        ):
            with self.subTest(source_link=source_link):
                self.assertIn(source_link, page)

        for source_contract in (
            "public static FieldLifecycleConcept createGasInjectionCase()",
            "public static FieldLifecycleConcept createNaturalDepletionCase()",
            "public static List<FieldLifecycleConcept> createDevelopmentPortfolio()",
        ):
            with self.subTest(source_contract=source_contract):
                self.assertIn(source_contract, case)

        for regression_contract in (
            "void gasInjectionCaseRunsFromReservoirToEconomics()",
            "assertTrue(result.getCumulativeOilSm3() > 0.0)",
            "assertTrue(result.getCumulativeGasInjectedSm3() > 0.0)",
            "assertTrue(Double.isFinite(result.getNpvMusd()))",
        ):
            with self.subTest(regression_contract=regression_contract):
                self.assertIn(regression_contract, regression)

    def test_pressure_monitoring_esd_has_executable_source_evidence(self):
        page = PRESSURE_MONITORING_PAGE.read_text(encoding="utf-8")
        example = ESD_BLOWDOWN_EXAMPLE.read_text(encoding="utf-8")
        regression = ESD_BLOWDOWN_TEST.read_text(encoding="utf-8")

        self.assertNotIn("System.out", page)
        self.assertNotIn("System.err", page)
        for source_link in (
            "../../src/test/java/neqsim/process/util/example/"
            "ESDBlowdownSystemExample.java",
            "../../src/test/java/neqsim/process/equipment/valve/"
            "BlowdownValveESDSystemTest.java",
        ):
            with self.subTest(source_link=source_link):
                self.assertIn(source_link, page)

        for source_contract in (
            "esdButton.push();",
            "gasSplitter.setSplitFactors(new double[] {0.0, 1.0});",
            "separator.setCalculateSteadyState(false);",
            "separator.runTransient(timeStep, java.util.UUID.randomUUID());",
            "flare.updateCumulative(timeStep);",
            'double currentPressure = separator.getGasOutStream().getPressure("bara");',
            "pressureAtEnd = currentPressure;",
        ):
            with self.subTest(source_contract=source_contract):
                self.assertIn(source_contract, example)

        for regression_contract in (
            "void testPressureReliefViaBlowdown()",
            "assertTrue(maxPressure > initialPressure,",
            "assertTrue(finalPressure < pressureAtEsdActivation,",
            "assertTrue(hpBdValve.isActivated(),",
            'assertTrue(hpFlare.getCumulativeGasBurned("kg") > 0,',
        ):
            with self.subTest(regression_contract=regression_contract):
                self.assertIn(regression_contract, regression)

        self.assertIn(
            "./mvnw test -Dtest=BlowdownValveESDSystemTest#testPressureReliefViaBlowdown",
            page,
        )


if __name__ == "__main__":
    unittest.main()
