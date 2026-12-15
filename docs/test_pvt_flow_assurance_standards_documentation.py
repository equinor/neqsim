"""Contracts for PVT, flow-assurance, and standards documentation."""

import re
import unittest
from pathlib import Path
from urllib.parse import unquote, urlsplit

DOCS = Path(__file__).resolve().parent
SCOPE_PAGES = (
    DOCS / "pvtsimulation/CO2ElectrolyzerExample.md",
    DOCS / "pvtsimulation/README.md",
    DOCS / "pvtsimulation/SolutionGasWaterRatio.md",
    DOCS / "pvtsimulation/blackoil_pvt_export.md",
    DOCS / "pvtsimulation/eclipse_e300_fluid_import.md",
    DOCS / "pvtsimulation/flow_assurance_overview.md",
    DOCS / "pvtsimulation/flowassurance/README.md",
    DOCS / "pvtsimulation/flowassurance/asphaltene_cpa_calculations.md",
    DOCS / "pvtsimulation/flowassurance/asphaltene_deboer_screening.md",
    DOCS / "pvtsimulation/flowassurance/asphaltene_method_comparison.md",
    DOCS / "pvtsimulation/flowassurance/asphaltene_modeling.md",
    DOCS / "pvtsimulation/flowassurance/asphaltene_parameter_fitting.md",
    DOCS / "pvtsimulation/flowassurance/asphaltene_validation.md",
    DOCS / "pvtsimulation/flowassurance/emulsion_viscosity_calculator.md",
    DOCS / "pvtsimulation/flowassurance/erosion_prediction.md",
    DOCS / "pvtsimulation/flowassurance/flow_assurance_screening_tools.md",
    DOCS / "pvtsimulation/fluid_characterization_mathematics.md",
    DOCS / "pvtsimulation/gas_pseudopressure_pseudocritical.md",
    DOCS / "pvtsimulation/json_fluid_format.md",
    DOCS / "pvtsimulation/mineral_scale_chemical_treatment_validation.md",
    DOCS / "pvtsimulation/mineral_scale_formation.md",
    DOCS / "pvtsimulation/ph_stabilization_corrosion.md",
    DOCS / "pvtsimulation/phase_envelope_guide.md",
    DOCS / "pvtsimulation/pvt_lab_tests.md",
    DOCS / "pvtsimulation/pvt_workflow.md",
    DOCS / "pvtsimulation/relative_permeability.md",
    DOCS / "pvtsimulation/reservoir_material_balance.md",
    DOCS / "pvtsimulation/scale_prediction_api.md",
    DOCS / "pvtsimulation/whitson_pvt_reader.md",
    DOCS / "standards/README.md",
    DOCS / "standards/astm_d6377_rvp.md",
    DOCS / "standards/dew_point_standards.md",
    DOCS / "standards/iec81346-reference-designations.md",
    DOCS / "standards/iso15403_cng_quality.md",
    DOCS / "standards/iso6578_lng_density.md",
    DOCS / "standards/iso6976_calorific_values.md",
    DOCS / "standards/oil_quality_standards.md",
    DOCS / "standards/sales_contracts.md",
)

PVT_LANDING_PAGE = DOCS / "pvtsimulation/README.md"
PVT_INDEX_PAGE = DOCS / "pvtsimulation/index.md"
REFERENCE_MANUAL_INDEX = DOCS / "REFERENCE_MANUAL_INDEX.md"
STANDARDS_LANDING_PAGE = DOCS / "standards/README.md"
PVT_SEPARATOR_TEST = (
    DOCS.parent
    / "src/test/java/neqsim/pvtsimulation/PvtSimulationDocumentationTest.java"
)
E300_IMPORT_PAGE = DOCS / "pvtsimulation/eclipse_e300_fluid_import.md"
E300_READER = (
    DOCS.parent
    / "src/main/java/neqsim/thermo/util/readwrite/EclipseFluidReadWrite.java"
)
E300_READER_TEST = (
    DOCS.parent / "src/test/java/neqsim/thermo/util/readwrite/"
    "EclipseFluidReadWriteTest.java"
)
EROSION_GUIDE = DOCS / "pvtsimulation/flowassurance/erosion_prediction.md"
EROSION_SOURCE = (
    DOCS.parent / "src/main/java/neqsim/pvtsimulation/flowassurance/"
    "ErosionPredictionCalculator.java"
)
EROSION_TEST = (
    DOCS.parent / "src/test/java/neqsim/pvtsimulation/flowassurance/"
    "ErosionPredictionCalculatorTest.java"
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


def heading_slug(heading):
    """Return the source heading fragment used by the documentation site."""
    normalized = re.sub(r"[^a-z0-9 _-]", "", heading.lower())
    return normalized.strip().replace(" ", "-")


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


def section_after_heading(source, heading):
    """Return the Markdown section that starts at an exact level-two heading."""
    match = re.search(
        rf"^{re.escape(heading)}\n(?P<section>.*?)(?=^## |\Z)",
        source,
        re.MULTILINE | re.DOTALL,
    )
    if match is None:
        raise AssertionError(f"Missing section: {heading}")
    return match.group("section")


class PvtFlowAssuranceStandardsDocumentationContractTest(unittest.TestCase):
    """Protect the frozen rotation-scope-5 documentation surface."""

    def test_pvt_separator_quickstart_matches_executable_regression(self):
        page = PVT_LANDING_PAGE.read_text(encoding="utf-8")
        java_test = PVT_SEPARATOR_TEST.read_text(encoding="utf-8")
        section = section_after_heading(
            page, "## Runnable multi-stage separator example"
        )

        self.assertNotIn("System.out", section)
        self.assertIn("LogManager.getLogger(PvtSeparatorQuickStart.class)", section)
        self.assertIn("logger.info(", section)
        self.assertIn("PvtSimulationDocumentationTest", section)

        workflow_markers = (
            "new SystemSrkEos(373.15, 300.0)",
            "setReservoirConditions(300.0, 100.0)",
            'addSeparatorStage(50.0, 40.0, "HP separator")',
            'addSeparatorStage(10.0, 30.0, "LP separator")',
            "addStockTankStage()",
            "separatorTest.run()",
        )
        for marker in workflow_markers:
            with self.subTest(marker=marker):
                self.assertIn(marker, section)
                # The exact-source gate embeds these markers in Java string literals.
                self.assertIn(marker.replace('"', r"\""), java_test)

        regression_markers = (
            "assertEquals(3, stages.size())",
            'assertEquals("LP separator", stages.get(1).getStageName())',
            "Double.isFinite(separatorTest.getTotalGOR())",
            "separatorTest.getBo() > 1.0",
            "Double.isFinite(separatorTest.getStockTankOilDensity())",
            "separatorTest.getStockTankOilDensity() > 500.0",
            "separatorTest.getStockTankOilDensity() < 1200.0",
        )
        for marker in regression_markers:
            with self.subTest(regression_marker=marker):
                self.assertIn(marker, java_test)

    def test_pvt_landing_page_owns_reservoir_navigation(self):
        landing = PVT_LANDING_PAGE.read_text(encoding="utf-8")
        index = PVT_INDEX_PAGE.read_text(encoding="utf-8")
        _title, _description, index_body = parse_front_matter(index)

        self.assertEqual("{% include_relative README.md %}", index_body.strip())
        expected_targets = (
            "pedersen_method_qualification",
            "pvt_fluid_study_report",
            "dle_mass_audit",
            "separator_mass_audit",
            "reservoir_history_intake",
            "pvt_forward_proxy",
            "reservoir_material_balance",
            "reservoir_aquifer_uncertainty",
            "depletion_pvt_generation",
            "reservoir_phase_production",
            "laboratory_gas_density_consistency",
            "laboratory_cvd_material_balance",
        )
        for target in expected_targets:
            with self.subTest(target=target):
                self.assertIn(f"]({target})", landing)

    def test_e300_component_name_resolution_matches_implementation(self):
        guide = E300_IMPORT_PAGE.read_text(encoding="utf-8")
        reader = E300_READER.read_text(encoding="utf-8")
        java_test = E300_READER_TEST.read_text(encoding="utf-8")

        guide_markers = (
            "### Component Name Resolution",
            "known database spellings and aliases",
            "`ComponentNameResolver`",
            "`C7` and `C10`",
            "grouped cuts such as `C10-C12`",
            "ideal-gas heat-capacity coefficients",
            "from g/mol to kg/mol",
            "standard liquid density in kg/L",
        )
        for marker in guide_markers:
            with self.subTest(guide_marker=marker):
                self.assertIn(marker, guide)

        source_markers = (
            'if (!normalized.matches("C\\\\d+")',
            "ComponentNameResolver.isKnownName(trimmedName)",
            "ComponentNameResolver.resolve(trimmedName)",
            "fluid.addTBPfraction("
            "name, ZI.get(counter), MW.get(counter) / 1000.0, stddensity)",
        )
        for marker in source_markers:
            with self.subTest(source_marker=marker):
                self.assertIn(marker, reader)

        regression_markers = (
            "testE300ShortNamesKeepDatabaseCpAndBinaryParameters",
            "testE300NameCaseVariantsMapToDatabaseComponents",
            "imported.getPhase(0).getComponent(i).getCpA()",
            "imported.getPhase(0).getComponent(i).getComponentName()",
        )
        for marker in regression_markers:
            with self.subTest(regression_marker=marker):
                self.assertIn(marker, java_test)

    def test_mineral_scale_and_corrosion_guides_are_indexed(self):
        landing_page = PVT_LANDING_PAGE.read_text(encoding="utf-8")
        reference_index = REFERENCE_MANUAL_INDEX.read_text(encoding="utf-8")
        routes = (
            (
                "mineral_scale_formation",
                "pvtsimulation/mineral_scale_formation.md",
            ),
            (
                "scale_prediction_api",
                "pvtsimulation/scale_prediction_api.md",
            ),
            (
                "mineral_scale_chemical_treatment_validation",
                "pvtsimulation/mineral_scale_chemical_treatment_validation.md",
            ),
            (
                "ph_stabilization_corrosion",
                "pvtsimulation/ph_stabilization_corrosion.md",
            ),
        )

        for landing_route, reference_route in routes:
            with self.subTest(landing_route=landing_route):
                self.assertEqual(landing_page.count(f"]({landing_route})"), 1)
                self.assertEqual(reference_index.count(f"]({reference_route})"), 1)

    def test_erosion_prediction_guide_matches_source_and_regression(self):
        guide = EROSION_GUIDE.read_text(encoding="utf-8")
        source = EROSION_SOURCE.read_text(encoding="utf-8")
        java_test = EROSION_TEST.read_text(encoding="utf-8")

        for forbidden in (
            "System.out",
            "System.err",
            "straight_pipe",
            'applySandLoadDefaults("cased_perforated")',
            "getDescription()",
        ):
            with self.subTest(forbidden=forbidden):
                self.assertNotIn(forbidden, guide)

        guide_markers = (
            "LogManager.getLogger(ErosionScreeningExample.class)",
            "logger.info(",
            'calc.applySandLoadDefaults("ohgp_complete", 1200.0, 0.0, 850.0)',
            'ErosionPredictionCalculator.getSandLoadDefaults("ohgp_complete")',
            "defaults.getLiquidPpmWt()",
            "defaults.getGasPpmWt()",
            "defaults.getParticleSizeMicrons()",
            "calc.calcMaxVelocityForCorrosionProtection(true, true)",
            "./mvnw -Dtest=ErosionPredictionCalculatorTest test",
            "screening implementation, not a standards-conformance certificate",
        )
        for marker in guide_markers:
            with self.subTest(guide_marker=marker):
                self.assertIn(marker, guide)

        source_markers = (
            'case "straight":',
            "public static SandLoadDefaults getSandLoadDefaults(String completionType)",
            "public void applySandLoadDefaults(String completionType",
            "public double calcMaxVelocityForCorrosionProtection("
            "boolean corrosionInhibited, boolean sandPresent)",
            'return new String[] {"natural", "natural_failure", "sas", '
            '"ohgp_incomplete", "ohgp_complete"}',
            'inputs.put("sandRate_kgday", sandRate)',
            'result.put("riskLevel", riskLevel)',
        )
        for marker in source_markers:
            with self.subTest(source_marker=marker):
                self.assertIn(marker, source)

        regression_markers = (
            "testApiRP14E_erosionalVelocity",
            "testDNV_sandErosion_elbow",
            "testGeometryFactors",
            "testToJsonNotNull",
            "testRemainingWallThickness",
        )
        for marker in regression_markers:
            with self.subTest(regression_marker=marker):
                self.assertIn(marker, java_test)

    def test_frozen_scope_exists(self):
        self.assertEqual(38, len(SCOPE_PAGES))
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

    def test_standards_landing_page_uses_extensionless_published_routes(self):
        _title, _description, body = parse_front_matter(
            STANDARDS_LANDING_PAGE.read_text(encoding="utf-8")
        )
        rendered = remove_fenced_code(body)
        destinations = re.findall(r"\[[^\]]*\]\(([^)\s]+)\)", rendered)
        internal_targets = []
        for target in destinations:
            parsed = urlsplit(target.strip().strip("<>"))
            if parsed.scheme or parsed.netloc or target.startswith("#"):
                continue
            internal_targets.append(target)

        self.assertEqual(9, len(internal_targets))
        for target in internal_targets:
            parsed = urlsplit(target.strip().strip("<>"))
            candidates = target_candidates(STANDARDS_LANDING_PAGE, target)
            destination = next(
                (candidate for candidate in candidates if candidate.is_file()), None
            )
            with self.subTest(target=target):
                self.assertEqual("", Path(unquote(parsed.path)).suffix)
                self.assertIsNotNone(destination)
                if parsed.fragment and destination is not None:
                    target_source = remove_fenced_code(
                        destination.read_text(encoding="utf-8")
                    )
                    headings = re.findall(
                        r"^#{1,6}\s+(.+?)\s*$", target_source, re.MULTILINE
                    )
                    self.assertIn(
                        unquote(parsed.fragment),
                        {heading_slug(heading) for heading in headings},
                    )

    def test_relative_source_links_resolve(self):
        markdown_link = re.compile(r"\[[^\]]*\]\(([^)\s]+)\)")
        html_link = re.compile(r"""(?:href|src)=["']([^"']+)["']""")
        for page in SCOPE_PAGES:
            _title, _description, body = parse_front_matter(
                page.read_text(encoding="utf-8")
            )
            rendered = remove_fenced_code(body)
            with self.subTest(page=page, check="single-line destinations"):
                self.assertNotRegex(rendered, r"\]\([^\n)]*\n")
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


if __name__ == "__main__":
    unittest.main()
