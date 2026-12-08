"""Regression contracts for the safety documentation hubs."""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SAFETY_HUB = ROOT / "docs" / "safety" / "README.md"
SAFETY_INDEX = ROOT / "docs" / "safety" / "index.md"
PROCESS_SAFETY_HUB = ROOT / "docs" / "process" / "safety" / "README.md"
REFERENCE_INDEX = ROOT / "docs" / "REFERENCE_MANUAL_INDEX.md"


class SafetyHubNavigationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.hubs = {
            SAFETY_HUB: SAFETY_HUB.read_text(encoding="utf-8"),
            PROCESS_SAFETY_HUB: PROCESS_SAFETY_HUB.read_text(encoding="utf-8"),
        }
        cls.reference_index = REFERENCE_INDEX.read_text(encoding="utf-8")
        cls.safety_index = SAFETY_INDEX.read_text(encoding="utf-8")

    def test_hubs_have_front_matter_without_duplicate_body_h1(self):
        for path, content in self.hubs.items():
            with self.subTest(path=path):
                self.assertTrue(content.startswith("---\ntitle:"))
                body = content.split("---", 2)[2]
                body_without_fences = re.sub(r"```.*?```", "", body, flags=re.DOTALL)
                self.assertNotRegex(body_without_fences, r"(?m)^# ")

    def test_included_hubs_use_extensionless_published_targets(self):
        for path, content in self.hubs.items():
            for target in re.findall(r"\[[^\]]+\]\(([^)]+)\)", content):
                target_path = target.split("#", 1)[0]
                if "://" in target_path or target_path.startswith("#"):
                    continue
                with self.subTest(path=path, target=target):
                    self.assertFalse(target_path.endswith(".md"))

    def test_every_local_target_resolves(self):
        for path, content in self.hubs.items():
            for target in re.findall(r"\[[^\]]+\]\(([^)]+)\)", content):
                target_path = target.split("#", 1)[0]
                if "://" in target_path or target_path.startswith("#"):
                    continue
                resolved = (path.parent / (target_path + ".md")).resolve()
                with self.subTest(path=path, target=target):
                    self.assertTrue(resolved.is_file(), resolved)

    def test_link_labels_are_human_readable(self):
        for path, content in self.hubs.items():
            with self.subTest(path=path):
                self.assertIsNone(re.search(r"\[[^\]]+\.md\]\(", content))

    def test_safety_hub_exposes_core_risk_and_consequence_guides(self):
        safety_hub = self.hubs[SAFETY_HUB]
        for target in (
            "HAZOP",
            "FMEA",
            "event_fault_trees",
            "depressurization_per_API_521",
            "mdmt_assessment",
            "dispersion_and_consequence",
            "../process/safety/scenario-generation",
            "../process/safety/release-dispersion-scenarios",
        ):
            with self.subTest(target=target):
                self.assertIn(f"]({target})", safety_hub)


    def test_rendered_index_delegates_navigation_to_authoritative_hub(self):
        index_body = re.sub(
            r"\A---\n.*?\n---\n",
            "",
            self.safety_index,
            flags=re.DOTALL,
        ).strip()
        self.assertEqual(index_body, "{% include_relative README.md %}")

        safety_hub = self.hubs[SAFETY_HUB]
        for target in (
            "../process/safety/psv-pid-verification",
            "psv_flare_rate_limit",
            "../process/equipment/flare_header_network",
        ):
            with self.subTest(target=target):
                self.assertIn(f"]({target})", safety_hub)

    def test_hubs_cross_link_and_remain_indexed(self):
        self.assertIn("](../process/safety/README)", self.hubs[SAFETY_HUB])
        self.assertIn("](../../safety/README)", self.hubs[PROCESS_SAFETY_HUB])
        self.assertIn("[docs/safety/README.md](safety/README.md)", self.reference_index)
        self.assertIn(
            "[docs/process/safety/README.md](process/safety/README.md)",
            self.reference_index,
        )


if __name__ == "__main__":
    unittest.main()
