"""Check the documented MCP pipeline cooldown property routes."""

import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GUIDE = ROOT / (
    "docs/pvtsimulation/flowassurance/flow_assurance_screening_tools.md"
)


class PipelineCooldownInputBasisTest(unittest.TestCase):
    """Protect the two input routes and the documented composition example."""

    @classmethod
    def setUpClass(cls):
        source = GUIDE.read_text(encoding="utf-8")
        cls.section = source.split("## MCP pipeline cooldown input\n", 1)[1].split(
            "\n## ", 1
        )[0]

    def test_describes_both_property_routes(self):
        prose = re.sub(r"(?s)```json\n.*?```", "", self.section)
        for token in (
            "components",
            "pressure_bara",
            "fluidDensity_kg_m3",
            "fluidSpecificHeat_J_kgK",
            "initialFluidTemperature_C",
            "temperature_C",
            "data.fluidProperties",
        ):
            with self.subTest(token=token):
                self.assertIn(f"`{token}`", prose)
        self.assertIn("does not require a composition or pressure", prose)
        self.assertIn("still requires the composition route", prose)

    def test_composition_example_has_flat_supported_inputs(self):
        (payload,) = re.findall(r"(?s)```json\n(.*?)```", self.section)
        request = json.loads(payload)
        self.assertEqual(request["analysis"], "pipelineCooldown")
        self.assertGreater(request["pressure_bara"], 0)
        self.assertGreater(request["temperature_C"], -273.15)
        self.assertAlmostEqual(sum(request["components"].values()), 1.0)
        self.assertNotIn("analysisConfig", request)
        self.assertNotIn("fluid", request)


if __name__ == "__main__":
    unittest.main()
