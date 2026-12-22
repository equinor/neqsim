import re
import unittest
from pathlib import Path
from urllib.parse import unquote

DOCS_DIR = Path(__file__).resolve().parent
LANDING_PAGE = DOCS_DIR / "index.md"
PACKAGE_INDEX = DOCS_DIR / "README.md"
WIKI_INDEX = DOCS_DIR / "wiki" / "index.md"
FAQ = DOCS_DIR / "wiki" / "faq.md"
GITHUB_GUIDE = DOCS_DIR / "wiki" / "Getting-started-with-NeqSim-and-Github.md"
GETTING_STARTED = DOCS_DIR / "wiki" / "getting_started.md"
USAGE_EXAMPLES = DOCS_DIR / "wiki" / "usage_examples.md"
PIPELINE_INDEX = DOCS_DIR / "wiki" / "pipeline_index.md"
JAVA_QUICKSTART = DOCS_DIR / "quickstart" / "java-quickstart.md"


def extract_fence(content, language):
    match = re.search(rf"```{language}\n(.*?)```", content, flags=re.DOTALL)
    if match is None:
        raise AssertionError(f"Missing {language} example")
    return match.group(1)


def heading_slugs(content):
    content_without_fences = re.sub(r"```.*?```", "", content, flags=re.DOTALL)
    return {
        re.sub(r"[^a-z0-9 -]", "", heading.lower()).strip().replace(" ", "-")
        for heading in re.findall(
            r"^#{1,6}\s+(.+)$",
            content_without_fences,
            flags=re.MULTILINE,
        )
    }


def declared_permalink(path):
    content = path.read_text(encoding="utf-8")
    front_matter = re.match(r"\A---\n(.*?)\n---(?:\n|\Z)", content, flags=re.DOTALL)
    if front_matter is None:
        return None
    match = re.search(
        r"^permalink:\s*[\"']?([^\"'\s]+)[\"']?\s*$",
        front_matter.group(1),
        flags=re.MULTILINE,
    )
    return match.group(1) if match else None


def resolve_internal_target(source_path, destination):
    target, _, fragment = unquote(destination).partition("#")
    if not target:
        return source_path, fragment

    raw_target = source_path.parent / target
    candidates = []
    if target.endswith(".html"):
        candidates.append(raw_target.with_suffix(".md"))
    elif target.endswith("/"):
        candidates.extend((raw_target / "README.md", raw_target / "index.md"))
    elif raw_target.suffix:
        candidates.append(raw_target)
    else:
        candidates.extend((raw_target, raw_target.with_suffix(".md")))

    for candidate in candidates:
        if candidate.is_file():
            return candidate.resolve(), fragment

    try:
        route = "/" + raw_target.resolve().relative_to(DOCS_DIR.resolve()).as_posix()
    except ValueError:
        route = ""
    if target.endswith("/") and route and not route.endswith("/"):
        route += "/"
    for candidate in DOCS_DIR.rglob("*.md"):
        if declared_permalink(candidate) == route:
            return candidate.resolve(), fragment

    raise AssertionError(f"Unresolved link from {source_path}: {destination}")


class LandingPageDocumentationContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.documents = {
            LANDING_PAGE: LANDING_PAGE.read_text(encoding="utf-8"),
            PACKAGE_INDEX: PACKAGE_INDEX.read_text(encoding="utf-8"),
            WIKI_INDEX: WIKI_INDEX.read_text(encoding="utf-8"),
            FAQ: FAQ.read_text(encoding="utf-8"),
            GITHUB_GUIDE: GITHUB_GUIDE.read_text(encoding="utf-8"),
            GETTING_STARTED: GETTING_STARTED.read_text(encoding="utf-8"),
            USAGE_EXAMPLES: USAGE_EXAMPLES.read_text(encoding="utf-8"),
            PIPELINE_INDEX: PIPELINE_INDEX.read_text(encoding="utf-8"),
        }

    def test_front_matter_title_structure_and_fences(self):
        for source_path, content in self.documents.items():
            content_without_fences = re.sub(
                r"```.*?```",
                "",
                content,
                flags=re.DOTALL,
            )
            with self.subTest(source=source_path.name):
                self.assertTrue(content.startswith("---\n"))
                self.assertEqual(content.count("```") % 2, 0)
                self.assertNotRegex(
                    content_without_fences,
                    re.compile(r"^# ", re.MULTILINE),
                )

    def test_internal_links_and_fragments_resolve(self):
        markdown_links = re.compile(r"(?<!!)\[[^\]]+\]\(([^)]+)\)")
        html_links = re.compile(r'href="([^"]+)"')
        for source_path, content in self.documents.items():
            destinations = markdown_links.findall(content) + html_links.findall(content)
            for destination in destinations:
                if destination.startswith(("http://", "https://", "mailto:")):
                    continue
                target_path, fragment = resolve_internal_target(
                    source_path, destination
                )
                if fragment:
                    with self.subTest(source=source_path.name, destination=destination):
                        self.assertIn(
                            fragment,
                            heading_slugs(target_path.read_text(encoding="utf-8")),
                        )

    def test_package_index_support_destinations_are_actionable(self):
        content = self.documents[PACKAGE_INDEX]
        required_links = (
            "[GitHub Issues](https://github.com/equinor/neqsim/issues)",
            "[Discussions](https://github.com/equinor/neqsim/discussions)",
            ("[API JavaDoc]" "(https://equinor.github.io/neqsim/javadoc/index.html)"),
            "[Examples](examples/index.md)",
        )
        for link in required_links:
            with self.subTest(link=link):
                self.assertIn(link, content)

        for stale_label in (
            "- **GitHub Issues:**",
            "- **Discussions:**",
            "- **API JavaDoc:**",
            "- **Examples:**",
        ):
            with self.subTest(stale_label=stale_label):
                self.assertNotIn(stale_label, content)

    def test_pipeline_hub_routes_current_capabilities(self):
        content = self.documents[PIPELINE_INDEX]
        required_destinations = (
            "../process/equipment/pipeline_simulation.md",
            "../cookbook/pipeline-recipes.md",
            "pipeline_model_recommendations.md",
            "pipeline_flow_equations.md",
            "../process/equipment/multiphase_flow_correlations.md",
            "multiphase_transient_model.md",
            "transient_multiphase_pipe.md",
            "water_hammer_implementation.md",
            "../fluidmechanics/README.md",
            "../fluidmechanics/TwoPhasePipeFlowModel.md",
            "../process/pipeline_network_optimization.md",
            "../fielddevelopment/SURF_NETWORK_INTEGRATION.md",
            "../process/pipeline_mechanical_design.md",
        )
        for destination in required_destinations:
            with self.subTest(destination=destination):
                self.assertIn(f"]({destination})", content)

        for stale_route in (
            "](two_fluid_model)",
            "](two_fluid_reporting_and_validation)",
            "](friction_factor_models)",
        ):
            with self.subTest(stale_route=stale_route):
                self.assertNotIn(stale_route, content)

        self.assertNotIn("## Validation Summary", content)
        self.assertNotIn("## Version History", content)
        self.assertNotIn("```", content)
        self.assertIn("do not treat it as a drift-flux alias", content)

    def test_wiki_uses_current_release_and_api_destinations(self):
        stable_version = re.search(
            r"<artifactId>neqsim</artifactId>\s*"
            r"<version>(\d+\.\d+\.\d+)</version>",
            JAVA_QUICKSTART.read_text(encoding="utf-8"),
        )
        self.assertIsNotNone(stable_version)
        version = stable_version.group(1)

        for source_path in (WIKI_INDEX, FAQ, GITHUB_GUIDE, GETTING_STARTED):
            content = self.documents[source_path]
            with self.subTest(source=source_path.name):
                self.assertIn(f"<version>{version}</version>", content)
                self.assertIn(
                    "https://github.com/equinor/neqsim/releases",
                    content,
                )
                self.assertNotIn("equinor/neqsimsource", content)
                self.assertNotIn("htmlpreview.github.io", content)
                self.assertNotIn("equinor/neqsimhome/blob", content)

        self.assertIn(
            f"com.equinor.neqsim:neqsim:{version}",
            self.documents[FAQ],
        )
        for source_path in (WIKI_INDEX, FAQ, GITHUB_GUIDE):
            self.assertIn(
                "https://equinor.github.io/neqsim/javadoc/index.html",
                self.documents[source_path],
            )

    def test_shared_java_example_is_complete_and_repository_safe(self):
        landing_example = extract_fence(self.documents[LANDING_PAGE], "java")
        package_example = extract_fence(self.documents[PACKAGE_INDEX], "java")
        wiki_example = extract_fence(self.documents[WIKI_INDEX], "java")
        getting_started_example = extract_fence(
            self.documents[GETTING_STARTED],
            "java",
        )
        self.assertEqual(landing_example, package_example)
        self.assertEqual(landing_example, wiki_example)
        self.assertEqual(landing_example, getting_started_example)
        self.assertIn("public final class NeqSimQuickStart", landing_example)
        self.assertIn("public static void main(String[] args)", landing_example)
        self.assertIn("LogManager.getLogger", landing_example)
        self.assertNotIn("System.out", landing_example)
        self.assertNotIn("System.err", landing_example)

    def test_wiki_tutorials_are_curated_and_repository_safe(self):
        for source_path in (GETTING_STARTED, USAGE_EXAMPLES):
            content = self.documents[source_path]
            with self.subTest(source=source_path.name):
                self.assertNotIn("System.out", content)
                self.assertNotIn("System.err", content)
                self.assertNotIn("equinor/neqsimsource", content)
                self.assertNotIn("htmlpreview.github.io", content)
                self.assertNotIn("50+", content)
                self.assertNotRegex(content, re.compile(r"\b\d{2}-\d{2}%\b"))

        usage = self.documents[USAGE_EXAMPLES]
        self.assertNotIn("```java", usage)
        for destination in (
            "../cookbook/thermodynamics-recipes.md",
            "../cookbook/process-recipes.md",
            "../process/processmodel/process_system.md",
            "../process/equipment/absorbers.md",
            "pipeline_index.md",
            "../examples/index.md",
            "../troubleshooting/index.md",
        ):
            with self.subTest(destination=destination):
                self.assertIn(f"]({destination})", usage)

    def test_python_example_uses_public_gateway(self):
        example = extract_fence(self.documents[LANDING_PAGE], "python")
        self.assertIn("from neqsim import jneqsim", example)
        self.assertIn("jneqsim.thermo.system.SystemSrkEos", example)
        self.assertIn(
            "jneqsim.thermodynamicoperations.ThermodynamicOperations",
            example,
        )
        self.assertNotIn("from neqsim.thermo", example)
        self.assertNotIn("jpype", example)


if __name__ == "__main__":
    unittest.main()
