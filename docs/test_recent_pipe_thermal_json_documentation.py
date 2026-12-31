"""Contracts for PipeBeggsAndBrills JSON thermal-unit documentation."""

import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GUIDE = ROOT / "docs/process/process_json_export_and_e300_fluids.md"
BUILDER = ROOT / "neqsim-process/src/main/java/neqsim/process/processmodel/JsonProcessBuilder.java"
REGRESSION = (
    ROOT
    / "neqsim-process/src/test/java/neqsim/process/processmodel/PipeThermalUnitsTest.java"
)
EXAMPLE = re.compile(
    r"<!-- pipe-thermal-json-example:start -->\s*"
    r"```json\n(?P<payload>.*?)\n```\s*"
    r"<!-- pipe-thermal-json-example:end -->",
    re.DOTALL,
)


class RecentPipeThermalJsonDocumentationContractTest(unittest.TestCase):
    """Tie the documented unit contract to the parser and executable regression."""

    @classmethod
    def setUpClass(cls):
        cls.guide = GUIDE.read_text(encoding="utf-8")
        cls.builder = BUILDER.read_text(encoding="utf-8")
        cls.regression = REGRESSION.read_text(encoding="utf-8")
        cls.guide_text = " ".join(cls.guide.split())
        cls.builder_text = " ".join(cls.builder.split())
        cls.regression_text = " ".join(cls.regression.split())

    def test_example_is_valid_json_and_uses_supported_units(self):
        match = EXAMPLE.search(self.guide)
        self.assertIsNotNone(match)
        payload = json.loads(match.group("payload"))
        self.assertEqual("SRK", payload["fluid"]["model"])
        self.assertEqual({"methane": 1.0}, payload["fluid"]["components"])

        feed, pipe = payload["process"]
        self.assertEqual("Stream", feed["type"])
        self.assertEqual([80.0, "C"], feed["properties"]["temperature"])
        self.assertEqual([60.0, "bara"], feed["properties"]["pressure"])
        self.assertEqual([20000.0, "kg/hr"], feed["properties"]["flowRate"])
        self.assertEqual("PipeBeggsAndBrills", pipe["type"])
        self.assertEqual("feed", pipe["inlet"])

        properties = pipe["properties"]
        self.assertEqual(5000.0, properties["length"])
        self.assertEqual(0.3, properties["diameter"])
        self.assertEqual(10, properties["numberOfIncrements"])
        self.assertEqual("SPECIFIED_U", properties["heatTransferMode"])
        self.assertEqual([4.0, "C"], properties["ambientTemperature"])
        self.assertEqual(
            [3.0, "W/m2K"],
            properties["heatTransferCoefficient"],
        )

    def test_documented_units_match_executable_regression(self):
        for token in (
            "`ambientTemperature` | Kelvin",
            '`[value, "K"]`',
            '`[value, "C"]`',
            '`[value, "°C"]`',
            "`heatTransferCoefficient` | W/m²/K",
            '`[value, "W/m2K"]`',
            '`heatTransferMode: "SPECIFIED_U"`',
            "`SimulationResult.getWarnings()`",
        ):
            self.assertIn(token, self.guide_text)

        for token in (
            r'outlet("[4,\"C\"]", "[3,\"W/m2K\"]")',
            r'outlet("[277.15,\"K\"]", "[50,\"W/m2K\"]")',
            "assertTrue(result.getWarnings()",
            'message.contains("heatTransferCoefficient")',
            'message.contains("outTemperature")',
        ):
            self.assertIn(token, self.regression_text)

    def test_outlet_temperature_is_calculated_and_warned(self):
        for token in (
            "Do not set `outTemperature` or `outletTemperature`",
            "calculates its outlet temperature",
            "Unsupported thermal units",
        ):
            self.assertIn(token, self.guide_text)

        for token in (
            '"outTemperature".equals(propName)',
            '"outletTemperature".equals(propName)',
            "was not applied",
            "Set ambientTemperature and",
            '+ "heatTransferCoefficient to specify heat loss."',
            "applyBeggsAndBrillsHeatTransfer",
        ):
            self.assertIn(token, self.builder_text)


if __name__ == "__main__":
    unittest.main()
