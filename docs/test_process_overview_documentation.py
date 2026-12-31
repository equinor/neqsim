import re
import unittest
from pathlib import Path
from urllib.parse import unquote

DOCS_DIR = Path(__file__).resolve().parent
REPOSITORY_ROOT = DOCS_DIR.parent
PROCESS_OVERVIEW = DOCS_DIR / "process" / "README.md"
VALVE_CAPACITY_RESERVE = DOCS_DIR / "process" / "valve_capacity_reserve.md"
REFERENCE_MANUAL_INDEX = DOCS_DIR / "REFERENCE_MANUAL_INDEX.md"
EQUIPMENT_OVERVIEW = DOCS_DIR / "process" / "equipment" / "README.md"
EQUIPMENT_INDEX = DOCS_DIR / "process" / "equipment" / "index.md"
PROCESS_SYSTEM = (
    REPOSITORY_ROOT / "neqsim-process/src/main/java/neqsim/process/processmodel/ProcessSystem.java"
)
PROCESS_EQUIPMENT_INTERFACE = (
    REPOSITORY_ROOT
    / "neqsim-process/src/main/java/neqsim/process/equipment/ProcessEquipmentInterface.java"
)
PROCESS_EQUIPMENT_BASE = (
    REPOSITORY_ROOT
    / "neqsim-process/src/main/java/neqsim/process/equipment/ProcessEquipmentBaseClass.java"
)
TWO_PORT_INTERFACE = (
    REPOSITORY_ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/TwoPortInterface.java"
)
TWO_PORT_EQUIPMENT = (
    REPOSITORY_ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/TwoPortEquipment.java"
)
SEPARATOR = (
    REPOSITORY_ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/separator/Separator.java"
)
SAFETY_VALVE = (
    REPOSITORY_ROOT / "neqsim-process/src/main/java/neqsim/process/equipment/valve/SafetyValve.java"
)
VALVE_CAPACITY_RESERVE_SOURCE = (
    REPOSITORY_ROOT
    / "neqsim-process/src/main/java/neqsim/process/diagnostics/ValveCapacityReserveAssessment.java"
)
VALVE_CAPACITY_RESERVE_TEST = (
    REPOSITORY_ROOT
    / "neqsim-process/src/test/java/neqsim/process/diagnostics/ValveCapacityReserveAssessmentTest.java"
)


def heading_slugs(content):
    content_without_fences = re.sub(
        r"```.*?```",
        "",
        content,
        flags=re.DOTALL,
    )
    return {
        re.sub(r"[^a-z0-9 -]", "", heading.lower()).strip().replace(" ", "-")
        for heading in re.findall(
            r"^#{1,6}\s+(.+)$",
            content_without_fences,
            flags=re.MULTILINE,
        )
    }


def resolve_internal_target(source_path, destination):
    target, _, fragment = unquote(destination).partition("#")
    if not target:
        return source_path, fragment

    raw_target = source_path.parent / target
    candidates = [raw_target]
    if target.endswith("/"):
        candidates = [raw_target / "README.md", raw_target / "index.md"]
    elif not Path(target).suffix:
        candidates.extend(
            (
                Path(f"{raw_target}.md"),
                raw_target / "README.md",
                raw_target / "index.md",
            )
        )

    for candidate in candidates:
        if candidate.is_file():
            return candidate.resolve(), fragment
    raise AssertionError(f"Unresolved link from {source_path}: {destination}")


class ProcessOverviewDocumentationContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pages = {
            PROCESS_OVERVIEW: PROCESS_OVERVIEW.read_text(encoding="utf-8"),
            VALVE_CAPACITY_RESERVE: VALVE_CAPACITY_RESERVE.read_text(
                encoding="utf-8"
            ),
            EQUIPMENT_OVERVIEW: EQUIPMENT_OVERVIEW.read_text(encoding="utf-8"),
        }
        cls.overview = cls.pages[PROCESS_OVERVIEW]
        cls.valve_capacity_reserve = cls.pages[VALVE_CAPACITY_RESERVE]
        cls.reference_manual_index = REFERENCE_MANUAL_INDEX.read_text(
            encoding="utf-8"
        )
        cls.equipment_overview = cls.pages[EQUIPMENT_OVERVIEW]
        cls.equipment_index = EQUIPMENT_INDEX.read_text(encoding="utf-8")
        cls.process_system = PROCESS_SYSTEM.read_text(encoding="utf-8")
        cls.process_equipment_interface = PROCESS_EQUIPMENT_INTERFACE.read_text(
            encoding="utf-8"
        )
        cls.process_equipment_base = PROCESS_EQUIPMENT_BASE.read_text(encoding="utf-8")
        cls.two_port_interface = TWO_PORT_INTERFACE.read_text(encoding="utf-8")
        cls.two_port_equipment = TWO_PORT_EQUIPMENT.read_text(encoding="utf-8")
        cls.separator = SEPARATOR.read_text(encoding="utf-8")
        cls.safety_valve = SAFETY_VALVE.read_text(encoding="utf-8")
        cls.valve_capacity_reserve_source = VALVE_CAPACITY_RESERVE_SOURCE.read_text(
            encoding="utf-8"
        )
        cls.valve_capacity_reserve_test = VALVE_CAPACITY_RESERVE_TEST.read_text(
            encoding="utf-8"
        )

    def test_structure_and_internal_links_are_source_safe(self):
        markdown_links = re.compile(r"(?<!!)\[[^\]]+\]\(([^)]+)\)")

        for source_path, content in self.pages.items():
            with self.subTest(source_path=source_path):
                self.assertTrue(content.startswith("---\n"))
                self.assertEqual(content.count("```") % 2, 0)

                content_without_fences = re.sub(
                    r"```.*?```",
                    "",
                    content,
                    flags=re.DOTALL,
                )
                self.assertNotRegex(
                    content_without_fences,
                    re.compile(r"^# ", re.MULTILINE),
                )

            for destination in markdown_links.findall(content):
                if destination.startswith(("http://", "https://", "mailto:")):
                    continue

                _target, _, fragment = destination.partition("#")
                with self.subTest(
                    source_path=source_path,
                    destination=destination,
                ):
                    target_path, resolved_fragment = resolve_internal_target(
                        source_path,
                        destination,
                    )
                    self.assertTrue(target_path.is_file())
                    if fragment:
                        self.assertEqual(fragment, resolved_fragment)
                        self.assertIn(
                            resolved_fragment,
                            heading_slugs(target_path.read_text(encoding="utf-8")),
                        )


    def test_equipment_index_delegates_navigation_to_authoritative_readme(self):
        index_body = re.sub(
            r"\A---\n.*?\n---\n",
            "",
            self.equipment_index,
            flags=re.DOTALL,
        ).strip()
        self.assertEqual(index_body, "{%- include_relative README.md -%}")

        for route in (
            "dry_gas_seal_vent_study",
            "integrated_compression_power",
            "reference_cooling_water",
            "heat_exchanger_automation",
            "flare_header_network",
            "vfp_pipeline",
        ):
            with self.subTest(route=route):
                self.assertIn(f"]({route})", self.equipment_overview)

    def test_process_system_claims_match_current_source(self):
        for signature in (
            "public void runOptimized()",
            "public void runParallel() throws InterruptedException",
            "public synchronized void runHybrid(UUID id)",
            "public boolean hasRecycleLoops()",
            "public String getExecutionPartitionInfo()",
            "public String getStreamSummaryTable()",
            "public String getReport_json()",
            "public synchronized void runTransient(double dt, UUID id)",
        ):
            with self.subTest(signature=signature):
                self.assertIn(signature, self.process_system)

        for documented_call in (
            "process.run();",
            "process.hasRecycleLoops()",
            "process.getExecutionPartitionInfo()",
            "process.getReport_json()",
            "process.getStreamSummaryTable()",
        ):
            with self.subTest(documented_call=documented_call):
                self.assertIn(documented_call, self.overview)

    def test_equipment_api_ownership_matches_current_source(self):
        self.assertIn(
            "implements ProcessEquipmentInterface",
            self.process_equipment_base,
        )
        self.assertIn(
            "implements TwoPortInterface",
            self.two_port_equipment,
        )
        for signature in (
            "StreamInterface getInletStream();",
            "StreamInterface getOutletStream();",
        ):
            with self.subTest(signature=signature):
                self.assertIn(signature, self.two_port_interface)

        for signature in (
            "public StreamInterface getInletStream()",
            "public StreamInterface getOutletStream()",
        ):
            with self.subTest(signature=signature):
                self.assertIn(signature, self.two_port_equipment)

        for signature in (
            "public StreamInterface getGasOutStream()",
            "public StreamInterface getLiquidOutStream()",
            "public synchronized void addStream(StreamInterface newStream)",
        ):
            with self.subTest(signature=signature):
                self.assertIn(signature, self.separator)

        for signature in (
            "public SafetyValve(String name, StreamInterface inletStream)",
            "public void setPressureSpec(double pressureSpec)",
            "public void setBlowdown(double blowdownPercent)",
        ):
            with self.subTest(signature=signature):
                self.assertIn(signature, self.safety_valve)

        for claim in (
            "`ProcessEquipmentInterface`",
            "`ProcessEquipmentBaseClass`",
            "`TwoPortInterface`",
            "`TwoPortEquipment`",
            "`Separator`",
        ):
            with self.subTest(claim=claim):
                self.assertIn(claim, self.equipment_overview)

    def test_recent_equipment_sizing_guides_are_indexed(self):
        routes = (
            (
                "mechanical_design/equipment-sizing-coverage",
                "process/mechanical_design/equipment-sizing-coverage.md",
            ),
            (
                "mechanical_design/process_duty_sizing",
                "process/mechanical_design/process_duty_sizing.md",
            ),
            (
                "reactor_mechanical_sizing",
                "process/reactor_mechanical_sizing.md",
            ),
        )

        for process_route, reference_route in routes:
            with self.subTest(process_route=process_route):
                self.assertEqual(self.overview.count(f"]({process_route})"), 1)
                self.assertEqual(
                    self.reference_manual_index.count(f"]({reference_route})"),
                    1,
                )


    def test_energy_network_guides_are_indexed(self):
        routes = (
            (
                "converter_load_efficiency_curves",
                "process/converter_load_efficiency_curves.md",
            ),
            ("energy_dispatch", "process/energy_dispatch.md"),
            ("energy_time_series", "process/energy_time_series.md"),
            ("energy_unit_commitment", "process/energy_unit_commitment.md"),
            (
                "offshore_energy_reference_case",
                "process/offshore_energy_reference_case.md",
            ),
        )

        for process_route, reference_route in routes:
            with self.subTest(process_route=process_route):
                self.assertEqual(self.overview.count(f"]({process_route})"), 1)
                self.assertEqual(
                    self.reference_manual_index.count(f"]({reference_route})"),
                    1,
                )


    def test_thermal_utility_guides_are_indexed(self):
        routes = (
            (
                "thermal_utility_quality",
                "process/thermal_utility_quality.md",
            ),
            (
                "thermal_utility_hydraulics",
                "process/thermal_utility_hydraulics.md",
            ),
        )

        for process_route, reference_route in routes:
            with self.subTest(process_route=process_route):
                self.assertEqual(self.overview.count(f"]({process_route})"), 1)
                self.assertEqual(
                    self.reference_manual_index.count(f"]({reference_route})"),
                    1,
                )

    def test_valve_capacity_reserve_guide_matches_api_and_executable_evidence(self):
        self.assertIn("](valve_capacity_reserve)", self.overview)
        self.assertIn(
            "](process/valve_capacity_reserve.md)",
            self.reference_manual_index,
        )

        for signature in (
            "public enum Characteristic",
            "public enum Verdict",
            "public static double impliedCv(",
            "public static double characteristicCv(",
            "public static double twoPhaseMassCapacityFactor(",
            "public static Result assess(",
            "public double getObservedReserveFactor()",
            "public double getExpectedReserveFactor()",
            "public Verdict getVerdict()",
        ):
            with self.subTest(signature=signature):
                self.assertIn(signature, self.valve_capacity_reserve_source)

        for documented_call in (
            "ValveCapacityReserveAssessment.assess(",
            "Characteristic.EQUAL_PERCENTAGE",
            "assessment.getObservedReserveFactor()",
            "assessment.getExpectedReserveFactor()",
            "assessment.getFractionOfCvMax()",
            "assessment.getVerdict()",
            "Verdict.NO_RESERVE",
        ):
            with self.subTest(documented_call=documented_call):
                self.assertIn(documented_call, self.valve_capacity_reserve)

        for evidence in (
            "void saturatedValveWithoutReserveIsFlagged()",
            "ValveCapacityReserveAssessment.assess(17.2, 57.0, 4.82, 4.4, 2.5, 0.8, 5.39, 1.014,",
            "assertEquals(Verdict.NO_RESERVE, r.getVerdict());",
        ):
            with self.subTest(evidence=evidence):
                self.assertIn(evidence, self.valve_capacity_reserve_test)

        normalized_guide = " ".join(self.valve_capacity_reserve.split())
        for limitation in (
            "non-choked, non-flashing liquid flow",
            "does not model flashing, cavitation, viscosity, or reducer effects",
            "screening result is not valve sizing or design certification",
            "twoPhaseMassCapacityFactor",
        ):
            with self.subTest(limitation=limitation):
                self.assertIn(limitation, normalized_guide)


    def test_stale_fragments_and_pseudo_code_do_not_return(self):
        combined = self.overview + self.equipment_overview
        for stale_pattern in (
            "process.runHybrid();",
            "getUnitOperationsAsTable()",
            "process.reportResults()",
            "runTransient(time, dt)",
            "EquipmentType equipment =",
            "equipment.setParameter(value)",
            "System.out.println",
            "psv.setSetPressure(",
            'new SafetyValve("PSV-100", vessel)',
            "All equipment follows similar pattern",
        ):
            with self.subTest(stale_pattern=stale_pattern):
                self.assertNotIn(stale_pattern, combined)

        self.assertEqual(
            self.overview.count("public final class ProcessSystemQuickStart"),
            1,
        )
        self.assertIn(
            "public static void main(String[] args)",
            self.overview,
        )
        self.assertIn(
            "[process-package quick start](../README)",
            self.equipment_overview,
        )


if __name__ == "__main__":
    unittest.main()
