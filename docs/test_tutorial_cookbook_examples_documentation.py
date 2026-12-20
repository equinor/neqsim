"""Contracts for tutorials, cookbook, troubleshooting, and examples."""

import ast
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest
from urllib.parse import unquote

DOCS = Path(__file__).resolve().parent
SCOPE_PAGES = (
    DOCS / "cookbook/adsorption-recipes.md",
    DOCS / "cookbook/index.md",
    DOCS / "cookbook/pipeline-recipes.md",
    DOCS / "cookbook/process-recipes.md",
    DOCS / "cookbook/thermodynamics-recipes.md",
    DOCS / "cookbook/unit-conversion-recipes.md",
    DOCS / "examples/AIPlatformIntegration.md",
    DOCS / "examples/AdvancedRiskFramework_Tutorial.md",
    DOCS / "examples/BeerBrewing_BioProcess_Simulation.md",
    DOCS / "examples/ESP_Pump_Tutorial.md",
    DOCS / "examples/FieldDevelopmentWorkflow.md",
    DOCS / "examples/GERG2008_NH3_Ammonia_Properties.md",
    DOCS / "examples/GraphBasedProcessSimulation.md",
    DOCS / "examples/H2S_Distribution_Modeling.md",
    DOCS / "examples/IntegratedProductionRiskAnalysis.md",
    DOCS / "examples/LoopedPipelineNetworkExample.md",
    DOCS / "examples/MPC_Integration_Tutorial.md",
    DOCS / "examples/MercuryRemoval_LNG_Pretreatment.md",
    DOCS / "examples/MultiScenarioVFP_Tutorial.md",
    DOCS / "examples/MultiphaseFlowPipelineRiser_Interactive.md",
    DOCS / "examples/NeqSim_Python_Optimization.md",
    DOCS / "examples/NetworkSolverTutorial.md",
    DOCS / "examples/NorwegianEmissionMethods_Comparison.md",
    DOCS / "examples/PRODUCTION_OPTIMIZATION_GUIDE.md",
    DOCS / "examples/PVT_Simulation_and_Tuning.md",
    DOCS / "examples/ProducedWaterEmissions_Tutorial.md",
    DOCS / "examples/ProductionOptimizer_Tutorial.md",
    DOCS / "examples/ProductionSystem_BottleneckAnalysis.md",
    DOCS / "examples/ReadingFluidProperties.md",
    DOCS / "examples/ReservoirToMarket_DebottleneckPortfolio.md",
    DOCS / "examples/SeparatorEfficiency_GasScrubber_ThreePhase.md",
    DOCS / "examples/TVP_RVP_Study.md",
    DOCS / "examples/TwoFluidPipe_Tutorial.md",
    DOCS / "examples/autosize_and_optimize_workflows.md",
    DOCS / "examples/comparesimulations_quickstart.md",
    DOCS / "examples/index.md",
    DOCS / "examples/oilgas_production_energy_optimization.md",
    DOCS / "examples/process equipmentutl.md",
    DOCS / "examples/processmodel_plant_optimization.md",
    DOCS / "examples/reservoir_to_market_optimization.md",
    DOCS / "examples/selective-logic-execution.md",
    DOCS / "examples/transient_slug_separator_control_example.md",
    DOCS / "troubleshooting/index.md",
    DOCS / "tutorials/gosp_tutorial.md",
    DOCS / "tutorials/index.md",
    DOCS / "tutorials/learning-paths.md",
    DOCS / "tutorials/solve-engineering-task.md",
    DOCS / "tutorials/teg_dehydration_tutorial.md",
)

COOKBOOK_INDEX = DOCS / "cookbook/index.md"

INDEX_PAGES = (
    DOCS / "REFERENCE_MANUAL_INDEX.md",
    COOKBOOK_INDEX,
    DOCS / "examples/index.md",
    DOCS / "troubleshooting/index.md",
    DOCS / "tutorials/index.md",
)


CO2_KINETICS_ASSETS = (
    DOCS / "tutorials/CO2_CSTR_Experiment_Tutorial.ipynb",
    DOCS / "tutorials/CO2_Impurity_Kinetics_Tutorial.ipynb",
    DOCS / "tutorials/neqsim_co2_kinetics.py",
    DOCS / "tutorials/run_master_long_experiment_960h.py",
    DOCS / "tutorials/run_stepwise_10ppm_every100h.py",
    DOCS / "tutorials/run_user_20bar_minus24C_experiment.py",
)
CO2_KINETICS_NOTEBOOKS = CO2_KINETICS_ASSETS[:2]
PROCESS_EQUIPMENT_GUIDE = DOCS / "examples/process equipmentutl.md"
PROCESS_EQUIPMENT_NOTEBOOK = DOCS / "examples/process equipmentutl.ipynb"
EXAMPLES_INDEX = DOCS / "examples/index.md"
CO2_KINETICS_LINK_TARGETS = {
    CO2_KINETICS_ASSETS[0]: (
        "https://github.com/equinor/neqsim/blob/master/docs/tutorials/"
        "CO2_CSTR_Experiment_Tutorial.ipynb"
    ),
    CO2_KINETICS_ASSETS[1]: (
        "https://github.com/equinor/neqsim/blob/master/docs/tutorials/"
        "CO2_Impurity_Kinetics_Tutorial.ipynb"
    ),
    **{asset: asset.name for asset in CO2_KINETICS_ASSETS[2:]},
}
TUTORIAL_INDEX = DOCS / "tutorials/index.md"

TROUBLESHOOTING_GUIDE = DOCS / "troubleshooting/index.md"
TROUBLESHOOTING_RUNTIME_TEST = (
    DOCS.parent
    / "src/test/java/neqsim/troubleshooting/TroubleshootingDocumentationTest.java"
)
TROUBLESHOOTING_EXAMPLES = (
    (
        "<!-- troubleshooting-example: diagnostic-fluid -->",
        (
            "SystemSrkEos = jneqsim.thermo.system.SystemSrkEos",
            "operations.TPflash()",
            "fluid.initProperties()",
            'fluid.getDensity("kg/m3")',
        ),
    ),
    (
        "<!-- troubleshooting-example: process-equipment -->",
        (
            "ProcessSystem = jneqsim.process.processmodel.ProcessSystem",
            "process.run()",
            'compressor.getPower("kW")',
        ),
    ),
    (
        "<!-- troubleshooting-example: recycle-configuration -->",
        (
            "Recycle = jneqsim.process.equipment.util.Recycle",
            "recycle.setMaxIterations(50)",
            "AccelerationMethod.WEGSTEIN",
        ),
    ),
    (
        "<!-- troubleshooting-example: phase-envelope -->",
        (
            "operations.calcPTphaseEnvelope()",
            'operations.get("dewT")',
            'operations.get("bubT")',
        ),
    ),
)

TASK_SOLVING_TUTORIAL = DOCS / "tutorials/solve-engineering-task.md"
PYTHON_QUICKSTART = DOCS / "quickstart/python-quickstart.md"
DEVTOOLS_PYPROJECT = DOCS.parent / "devtools/pyproject.toml"
NEQSIM_CLI = DOCS.parent / "devtools/neqsim_cli.py"
PROCESS_COMPARISON_PAGE = DOCS / "examples/comparesimulations_quickstart.md"
COMBINED_MODELS_TEST = (
    DOCS.parent / "src/test/java/neqsim/process/processmodel/CombinedModelsTest.java"
)

NORWEGIAN_COMPARISON_PAGE = DOCS / "examples/NorwegianEmissionMethods_Comparison.md"
PRODUCED_WATER_GUIDE = DOCS / "process/equipment/util/produced_water_degassing.md"
EMISSIONS_SOURCE = (
    DOCS.parent / "src/main/java/neqsim/process/equipment/util/EmissionsCalculator.java"
)
PRODUCED_WATER_SOURCE = (
    DOCS.parent
    / "src/main/java/neqsim/process/equipment/util/ProducedWaterDegassingSystem.java"
)
EMISSIONS_TEST = (
    DOCS.parent
    / "src/test/java/neqsim/process/equipment/util/EmissionsCalculatorTest.java"
)
PRODUCED_WATER_DOC_TEST = (
    DOCS.parent
    / "src/test/java/neqsim/process/equipment/util/ProducedWaterDegassingDocumentationTest.java"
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
    """Remove backtick and tilde code fences before inspecting rendered Markdown."""
    rendered = []
    marker = None
    for line in source.splitlines():
        stripped = line.lstrip()
        if marker is None and (stripped.startswith(("\x60\x60\x60", "~~~"))):
            marker = stripped[:3]
            continue
        if marker is not None:
            if stripped.startswith(marker):
                marker = None
            continue
        rendered.append(line)
    return "\n".join(rendered)


def link_candidates(page, raw_target):
    """Return repository-source candidates for one relative documentation link."""
    target = unquote(raw_target.split("#", 1)[0].split("?", 1)[0].strip().strip("<>"))
    if target.startswith("/"):
        candidate = DOCS / target.lstrip("/")
    else:
        candidate = page.parent / target
    if candidate.suffix:
        stem = candidate.with_suffix("")
        return (
            candidate,
            stem / "README.md",
            stem / "index.md",
        )
    return (
        candidate.with_suffix(".md"),
        candidate / "README.md",
        candidate / "index.md",
    )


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


def markdown_heading_fragment(heading):
    """Return the fragment used by the cookbook's current ASCII headings."""
    without_markup = re.sub(r"[\x60*_~]", "", heading)
    alphanumeric = re.sub(r"[^a-z0-9 -]", "", without_markup.lower())
    return re.sub(r"-+", "-", re.sub(r"\s+", "-", alphanumeric)).strip("-")


class TutorialCookbookExamplesDocumentationContractTest(unittest.TestCase):
    """Protect the frozen rotation-scope-6 documentation surface."""

    def test_cookbook_popular_tasks_resolve_current_fragments(self):
        index = COOKBOOK_INDEX.read_text(encoding="utf-8")
        section = section_after_heading(index, "## Most Popular Recipes")

        self.assertIn("### 🔥 Popular Quick Tasks", section)
        self.assertNotRegex(section, r"### .*Top \d+ Quick Tasks")
        popular_links = re.findall(
            r"^\| [^|\n]+ \| \[[^\n]+\]\(([^)\n]+#[^)\n]+)\) \|$",
            section,
            re.MULTILINE,
        )
        self.assertEqual(12, len(popular_links))
        self.assertEqual(len(popular_links), len(set(popular_links)))

        for target in popular_links:
            with self.subTest(target=target):
                relative, fragment = target.split("#", 1)
                page = (COOKBOOK_INDEX.parent / unquote(relative)).resolve()
                self.assertTrue(page.is_file())
                rendered = remove_fenced_code(page.read_text(encoding="utf-8"))
                headings = re.findall(r"^#{1,6}\s+(.+?)\s*$", rendered, re.MULTILINE)
                self.assertIn(
                    fragment,
                    {markdown_heading_fragment(heading) for heading in headings},
                )

    def test_task_solving_pull_request_example_keeps_further_reading_rendered(self):
        page = TASK_SOLVING_TUTORIAL.read_text(encoding="utf-8")
        rendered = remove_fenced_code(page)
        contribution = section_after_heading(
            page, "## After the Task: Contributing Back"
        )
        command = (
            'gh pr create --title "Add hydrate formation analysis" '
            '--body "From task-solving workflow"'
        )

        self.assertIn(command, contribution)
        self.assertNotIn(command, rendered)
        self.assertIn("## Further Reading", rendered)
        self.assertIn(
            "[Agentic Workflow Examples](../integration/ai_workflow_examples)",
            rendered,
        )

    def test_task_solving_runtime_and_report_commands_match_current_sources(self):
        page = TASK_SOLVING_TUTORIAL.read_text(encoding="utf-8")
        quickstart = PYTHON_QUICKSTART.read_text(encoding="utf-8")
        pyproject = DEVTOOLS_PYPROJECT.read_text(encoding="utf-8")
        prerequisites = section_after_heading(page, "## Prerequisites")
        report = section_after_heading(page, "### Step 3: Generate Reports")

        for marker in (
            "| Python 3.11+ |",
            "| Java JDK 21+ |",
            "Source compatibility is not the same as the runtime prerequisite.",
        ):
            with self.subTest(prerequisite=marker):
                self.assertIn(marker, prerequisites)

        self.assertIn('requires-python = ">=3.11"', pyproject)
        self.assertIn("requires Java 17 or newer", quickstart)
        self.assertIn("neqsim report .", report)
        self.assertIn(
            "Install JDK 21+ for source builds and set `JAVA_HOME`", page
        )
        self.assertIn(
            "neqsim_init(project_root=project_root, recompile=False)", page
        )
        self.assertIn("ns = neqsim_classes(ns)", page)
        self.assertIn("fluid = ns.SystemSrkEos(", page)
        self.assertIn("process = ns.ProcessSystem()", page)
        self.assertIn("Run `neqsim doctor --verbose`", page)
        self.assertIn("Launcher for the canonical report generator", page)
        with tempfile.TemporaryDirectory() as empty_task:
            usage = subprocess.run(
                [sys.executable, str(NEQSIM_CLI), "report", "."],
                cwd=empty_task,
                capture_output=True,
                text=True,
                check=False,
            )
        self.assertEqual(2, usage.returncode, usage.stderr)
        self.assertIn("Usage: neqsim report [TASK_DIR]", usage.stdout)

        for stale in (
            "Python 3.8+",
            "Java JDK 8+",
            "Install JDK 8+",
            "python step3_report/generate_report.py",
            "python -m pip install python-docx matplotlib",
            "from neqsim import jneqsim",
            "jneqsim.",
            "subprocess.check_call",
            '"pip", "install"',
            "all 16 agents and 14 skills",
            "360+ documentation pages",
            r"models.\nYou still validate",
        ):
            with self.subTest(stale=stale):
                self.assertNotIn(stale, page)

    def test_troubleshooting_python_examples_are_current_literal_source(self):
        page = TROUBLESHOOTING_GUIDE.read_text(encoding="utf-8")
        java_test = TROUBLESHOOTING_RUNTIME_TEST.read_text(encoding="utf-8")
        python_fence = re.compile(r"```python\n(?P<source>.*?)\n```", re.DOTALL)

        self.assertEqual(4, len(python_fence.findall(page)))
        for marker, required_tokens in TROUBLESHOOTING_EXAMPLES:
            with self.subTest(marker=marker):
                self.assertEqual(1, page.count(marker))
                marked_fence = re.search(
                    re.escape(marker) + r"\n```python\n(?P<source>.*?)\n```",
                    page,
                    re.DOTALL,
                )
                self.assertIsNotNone(marked_fence)
                source = marked_fence.group("source")
                ast.parse(source)
                self.assertIn("from neqsim import jneqsim", source)
                for forbidden in ("jNeqSim", "JClass(", "jpype"):
                    self.assertNotIn(forbidden, source)
                for token in required_tokens:
                    self.assertIn(token, source)

        for runtime_marker in (
            "diagnosesFluidCompositionAndDensity",
            "runsDocumentedProcessDiagnosis",
            "configuresRecycleAndRunsPhaseEnvelope",
            "operations.TPflash()",
            "process.run()",
            "AccelerationMethod.WEGSTEIN",
            "envelopeOperations.calcPTphaseEnvelope()",
        ):
            with self.subTest(runtime_marker=runtime_marker):
                self.assertIn(runtime_marker, java_test)

    def test_process_comparison_quickstart_matches_executable_regression(self):
        page = PROCESS_COMPARISON_PAGE.read_text(encoding="utf-8")
        java_test = COMBINED_MODELS_TEST.read_text(encoding="utf-8")
        section = section_after_heading(page, "## Step-by-step Java example")

        self.assertNotIn("System.out", section)
        self.assertIn("ProcessComparisonQuickStart", section)
        self.assertIn(
            "LogManager.getLogger(ProcessComparisonQuickStart.class)", section
        )
        self.assertIn("logger.info(", section)
        self.assertIn("testProcessComparisonQuickStart", java_test)

        workflow_markers = (
            "new SystemSrkEos(310.0, 50.0)",
            'setFlowRate(10.0, "MSm3/day")',
            'new ThreePhaseSeparator("1st stage separator", wellStreamHP)',
            "firstStageSeparator.getGasOutStream()",
            'setOutletPressure(100.0, "bara")',
            "combinedProcess.setRunStep(true)",
            "combinedProcess.run()",
            "reporter.generateJsonReport()",
        )
        for marker in workflow_markers:
            with self.subTest(marker=marker):
                self.assertIn(marker, section)
                self.assertIn(marker, java_test)

        regression_markers = (
            "Double.isFinite(gasFlow)",
            "gasFlow > 0.0",
            "gasFlow <= 10.0",
            "Double.isFinite(outletTemperature)",
            "outletTemperature > 36.85",
            "outletTemperature < 300.0",
            "Assertions.assertFalse(jsonReport.isEmpty())",
            "Assertions.assertEquals(combinedProcess.getReport_json(), jsonReport)",
        )
        for marker in regression_markers:
            with self.subTest(regression_marker=marker):
                self.assertIn(marker, java_test)

    def test_norwegian_comparison_reuses_executable_supported_example(self):
        page = NORWEGIAN_COMPARISON_PAGE.read_text(encoding="utf-8")
        supported_guide = PRODUCED_WATER_GUIDE.read_text(encoding="utf-8")
        java_test = PRODUCED_WATER_DOC_TEST.read_text(encoding="utf-8")
        section = section_after_heading(page, "## Thermodynamic screening calculation")
        supported_section = section_after_heading(
            supported_guide, "## Executable Java example"
        )
        fence = re.compile(r"```java\n(?P<source>.*?)```", re.DOTALL)
        page_example = fence.search(section)
        supported_example = fence.search(supported_section)

        self.assertIsNotNone(page_example)
        self.assertIsNotNone(supported_example)
        self.assertEqual(
            supported_example.group("source"), page_example.group("source")
        )
        self.assertNotIn("System.out", section)
        self.assertNotIn("System.err", section)
        self.assertIn("supportedGuideExampleCompilesAndRuns", java_test)
        self.assertIn(
            'Paths.get("docs/process/equipment/util/produced_water_degassing.md")',
            java_test,
        )
        self.assertIn('example.getMethod("runExample").invoke(null)', java_test)

    def test_norwegian_comparison_matches_current_source_and_tests(self):
        page = NORWEGIAN_COMPARISON_PAGE.read_text(encoding="utf-8")
        emissions_source = EMISSIONS_SOURCE.read_text(encoding="utf-8")
        produced_water_source = PRODUCED_WATER_SOURCE.read_text(encoding="utf-8")
        emissions_test = EMISSIONS_TEST.read_text(encoding="utf-8")

        emissions_markers = (
            "HANDBOOK_F_CH4 = 14.0",
            "HANDBOOK_F_NMVOC = 3.5",
            "GWP_METHANE = 28.0",
            "GWP_NMVOC = 2.2",
            "calculateConventionalCH4(double producedWaterVolume_m3, double pressureDrop_bar)",
            "calculateConventionalNMVOC(double producedWaterVolume_m3, double pressureDrop_bar)",
            "calculateConventionalEmissions(double producedWaterVolume_m3,",
        )
        for marker in emissions_markers:
            with self.subTest(emissions_marker=marker):
                self.assertIn(marker, page)
                self.assertIn(marker, emissions_source)

        produced_water_markers = (
            "mixing rule 10",
            "Salinity is reporting metadata only",
            "public String getMethodComparisonReport()",
            "public Map<String, Object> getValidationResults()",
            "public Map<String, Object> toMap()",
        )
        for marker in produced_water_markers:
            with self.subTest(produced_water_marker=marker):
                self.assertIn(marker, produced_water_source)

        for marker in (
            "testConventionalHandbookMethods",
            "testMethodComparisonReport",
            'report.contains("Aktivitetsforskriften")',
        ):
            with self.subTest(test_marker=marker):
                self.assertIn(marker, emissions_test)

    def test_norwegian_comparison_has_safe_claims_and_provenance(self):
        page = NORWEGIAN_COMPARISON_PAGE.read_text(encoding="utf-8")
        for marker in (
            "screening and software-integration guide",
            "does not establish field accuracy",
            "not a regulatory decision",
            "must not be transferred to this convenience builder",
            "`setSalinity` stores metadata only",
            "representative pressurized-water sampling",
        ):
            with self.subTest(required_boundary=marker):
                self.assertIn(marker, page)

        for marker in (
            "System.out",
            "System.err",
            "TEGAbsorber",
            "TEGRegeneration",
            "±3.6%",
            "±7.4%",
            "11,000 tonnes",
            "4,700 tonnes",
            "✅ More accurate",
            "jNeqSim",
        ):
            with self.subTest(forbidden_claim=marker):
                self.assertNotIn(marker, page)

        link_markers = (
            "(ProducedWaterEmissions_Tutorial.md)",
            "(index.md)",
            "(../REFERENCE_MANUAL_INDEX.md#chapter-43-sustainability--emissions)",
            "(../process/equipment/util/produced_water_degassing.md)",
        )
        for marker in link_markers:
            with self.subTest(link_marker=marker):
                self.assertIn(marker, page)

    def test_co2_kinetics_tutorial_assets_are_discoverable_and_executed(self):
        index = TUTORIAL_INDEX.read_text(encoding="utf-8")
        section = section_after_heading(index, "## CO2 Impurity Kinetics Tutorials")

        self.assertIn("experimental screening", section)
        self.assertIn("uncalibrated", section)
        self.assertIn("not a current-`master` rerun", section)
        for asset in CO2_KINETICS_ASSETS:
            with self.subTest(asset=asset.name):
                self.assertTrue(asset.is_file())
                self.assertEqual(
                    1, section.count(f"({CO2_KINETICS_LINK_TARGETS[asset]})")
                )

        for notebook_path in CO2_KINETICS_NOTEBOOKS:
            with self.subTest(notebook=notebook_path.name):
                notebook = json.loads(notebook_path.read_text(encoding="utf-8"))
                code_cells = [
                    cell for cell in notebook["cells"] if cell["cell_type"] == "code"
                ]
                self.assertTrue(code_cells)
                self.assertTrue(
                    all(cell.get("execution_count") is not None for cell in code_cells)
                )
                outputs = [
                    output for cell in code_cells for output in cell.get("outputs", [])
                ]
                self.assertFalse(
                    any(output.get("output_type") == "error" for output in outputs)
                )
                self.assertFalse(
                    any(output.get("name") == "stderr" for output in outputs)
                )

    def test_process_equipment_notebook_keeps_partial_execution_boundary(self):
        guide = PROCESS_EQUIPMENT_GUIDE.read_text(encoding="utf-8")
        index = EXAMPLES_INDEX.read_text(encoding="utf-8")
        notebook = json.loads(
            PROCESS_EQUIPMENT_NOTEBOOK.read_text(encoding="utf-8")
        )
        code_cells = [
            cell for cell in notebook["cells"] if cell["cell_type"] == "code"
        ]
        executed_cells = [
            cell for cell in code_cells if cell.get("execution_count") is not None
        ]
        pending_cells = [
            cell for cell in code_cells if cell.get("execution_count") is None
        ]
        outputs = [
            output for cell in code_cells for output in cell.get("outputs", [])
        ]

        self.assertEqual(22, len(code_cells))
        self.assertEqual(18, len(executed_cells))
        self.assertEqual(4, len(pending_cells))
        self.assertFalse(
            any(output.get("output_type") == "error" for output in outputs)
        )
        self.assertFalse(any(output.get("name") == "stderr" for output in outputs))
        self.assertIn(
            "Partially executed reservoir-to-market process-equipment", guide
        )
        self.assertIn(
            "Rerun all cells against current `master` before relying on the results.",
            guide,
        )
        self.assertNotIn(
            "Executed reservoir-to-market process-equipment workflow", guide
        )
        matching_rows = [
            row
            for row in index.splitlines()
            if "process%20equipmentutl.md" in row
        ]
        self.assertEqual(1, len(matching_rows))
        self.assertTrue(matching_rows[0].startswith("| **Partial** |"))
        self.assertIn(
            "Partially executed reservoir-to-market process-equipment",
            matching_rows[0],
        )
        self.assertNotIn(
            "Executed reservoir-to-market process-equipment workflow",
            matching_rows[0],
        )

    def test_frozen_scope_exists(self):
        self.assertEqual(48, len(SCOPE_PAGES))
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
                title, _description, body = parse_front_matter(
                    page.read_text(encoding="utf-8")
                )
                rendered = remove_fenced_code(body)
                headings = re.findall(r"^#\s+(.+?)\s*$", rendered, re.MULTILINE)
                self.assertNotIn(title, headings)

    def test_pages_are_discoverable_from_repository_indexes(self):
        link_pattern = re.compile(r"(?<!!)\[[^\]\n]+\]\(([^)\n]+)\)")
        scheme = re.compile(r"^[a-z][a-z0-9+.-]*:", re.IGNORECASE)
        discovered = set()
        for index_page in INDEX_PAGES:
            rendered = remove_fenced_code(index_page.read_text(encoding="utf-8"))
            for match in link_pattern.finditer(rendered):
                raw_target = match.group(1).strip().split()[0]
                if raw_target.startswith("#") or scheme.match(raw_target):
                    continue
                for candidate in link_candidates(index_page, raw_target):
                    if candidate.is_file():
                        discovered.add(candidate.resolve())

        for page in SCOPE_PAGES:
            with self.subTest(page=page):
                self.assertIn(page.resolve(), discovered)

    def test_pages_use_supported_math_delimiters(self):
        unsupported = re.compile(r"\\\[|\\\]|\\\(|\\\)")
        for page in SCOPE_PAGES:
            with self.subTest(page=page):
                _title, _description, body = parse_front_matter(
                    page.read_text(encoding="utf-8")
                )
                self.assertIsNone(unsupported.search(remove_fenced_code(body)))

    def test_relative_source_links_resolve(self):
        link_pattern = re.compile(r"(?<!!)\[[^\]\n]+\]\(([^)\n]+)\)")
        scheme = re.compile(r"^[a-z][a-z0-9+.-]*:", re.IGNORECASE)
        for page in SCOPE_PAGES:
            rendered = remove_fenced_code(page.read_text(encoding="utf-8"))
            with self.subTest(page=page, check="single-line destinations"):
                self.assertNotRegex(rendered, r"\]\([^\n)]*\n")
            for match in link_pattern.finditer(rendered):
                raw_target = match.group(1).strip().split()[0]
                if raw_target.startswith("#") or scheme.match(raw_target):
                    continue
                candidates = link_candidates(page, raw_target)
                with self.subTest(page=page, target=raw_target):
                    self.assertTrue(
                        any(candidate.is_file() for candidate in candidates),
                        msg="Missing target; tried: "
                        + ", ".join(str(candidate) for candidate in candidates),
                    )


if __name__ == "__main__":
    unittest.main()
