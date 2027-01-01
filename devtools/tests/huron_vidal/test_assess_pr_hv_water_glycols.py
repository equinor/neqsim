"""Independent arithmetic and source-basis controls for staged water-pair fitting."""

import csv
import importlib.util
import json
import math
import sys
import unittest
from decimal import Decimal
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import assess_pr_hv_water_glycols as screen

try:
    import pytest
except ImportError:
    pytest = None

if pytest is not None:
    pytestmark = pytest.mark.ci_unit


class WaterPairScreenTest(unittest.TestCase):
    """Keep the staged model and literal measurement basis independently checkable."""

    def test_source_counts_and_bounds(self):
        """Retain every printed row, including the repeated DEG coordinate."""
        for name, expected in [("TEG", 51), ("DEG", 54)]:
            count = 0
            for pressure, xs, temperatures in screen.LITERAL[name]:
                self.assertIn(pressure, [0.5, 0.7, 1.0])
                self.assertEqual(len(xs), len(temperatures))
                self.assertTrue(all(0 < x < 1 for x in xs))
                self.assertTrue(all(350 < t < 435 for t in temperatures))
                count += len(xs)
            self.assertEqual(count, expected)

    def test_baseline_admission_does_not_ignore_selected_sets(self):
        """A changed selection or unsupported tuple cannot silently reuse legacy values."""
        for name in ["TEG", "DEG"]:
            row = screen.PAIRS[name]
            screen.baseline_pair(row)
            for key, value in [
                ("HVTYPE_PR", "HV"),
                ("HVGIJ_PR", "123"),
                ("HVTYPE", "Classic"),
                ("HVGIJ", "NaN"),
                ("HVGIJT", "1"),
            ]:
                with self.subTest(name=name, key=key):
                    changed = dict(row)
                    changed[key] = value
                    with self.assertRaises(ValueError):
                        screen.baseline_pair(changed)

    def test_retained_roots_close_both_component_fugacities(self):
        """Retained errors are accompanied by independent numerical closure fields."""
        for name, expected in [("TEG", 102), ("DEG", 108)]:
            report = json.loads((screen.FIXTURE / (name + "-screen.json")).read_text())
            self.assertEqual(len(report["pointwise"]), expected)
            for point in report["pointwise"]:
                self.assertFalse(point.get("failure", False))
                residual = point["max_log_fugacity_residual"]
                self.assertTrue(math.isfinite(residual))
                self.assertLessEqual(residual, 1e-8)
                self.assertLessEqual(point["max_composition_sum_residual"], 1e-12)
                self.assertGreater(point["vapor_glycol_mole_fraction"], 0)
                self.assertLess(point["vapor_glycol_mole_fraction"], 1)

    def test_fugacity_against_retained_decimal_reference(self):
        """Compare complex-step attraction derivatives with 60-digit mole differences."""
        path = (
            screen.ROOT
            / "neqsim-process/src/test/resources/neqsim/thermo/mixingrule/hv-meg-methane/binary_solver.py"
        )
        spec = importlib.util.spec_from_file_location("decimal_hv_reference", path)
        reference = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(reference)
        for name in ["TEG", "DEG"]:
            pure = [screen.PURE[name], screen.PURE["water"]]
            pair = screen.PAIRS[name]
            params = [float(pair["HVGIJ"]), float(pair["HVGJI"])]
            alpha = float(pair["HVALPHA"])
            reference.PURE = [[str(v) for v in row] for row in pure]
            reference.TUPLE = [str(params[0]), "0", str(params[1]), "0", str(alpha)]
            for gas, composition in [(False, [0.4, 0.6]), (True, [0.001, 0.999])]:
                actual, z = screen.phi(composition, 380, 0.7, pure, params, alpha, gas)
                expected, reference_z, _ = reference.phi(
                    composition, 380, 0.7, gas, Decimal("1e-20")
                )
                self.assertLess(
                    max(abs(actual[i] - expected[i]) for i in range(2)), 1e-8
                )
                self.assertAlmostEqual(z, reference_z, places=10)

    def test_partition_diagnostic_preserves_both_reported_phases(self):
        """Expose the failed observable without fitting or replacing measured coordinates."""
        with TemporaryDirectory() as directory:
            output = Path(directory)
            with (
                patch.object(
                    screen,
                    "least_squares",
                    side_effect=AssertionError("No fit allowed"),
                ),
                patch.object(
                    sys,
                    "argv",
                    ["screen", "--partition-diagnostic", "--output", str(output)],
                ),
            ):
                screen.main()
            report = json.loads((output / "teg-partition-diagnostic.json").read_text())
            self.assertEqual(report["component_order"], ["TEG", "water"])
            self.assertIsNone(report["uncertainty"])
            self.assertIn("REPRODUCTION ONLY", report["qualification"])
            self.assertEqual(len(report["pointwise"]), 36)
            for point in report["pointwise"]:
                self.assertEqual(point["P_kPa"], 85)
                self.assertEqual(point["pressure_bara"], 0.85)
                expected = [
                    math.log(x / y) + liquid - vapor
                    for x, y, liquid, vapor in zip(
                        [1 - point["x_water"], point["x_water"]],
                        [1 - point["y_water"], point["y_water"]],
                        point["liquid_logphi"],
                        point["vapor_logphi"],
                    )
                ]
                for actual, value in zip(point["signed_log_fugacity_ratio"], expected):
                    self.assertAlmostEqual(actual, value, places=12)
            candidate = [p for p in report["pointwise"] if p["model"] == "staged_two_D"]
            self.assertEqual(len(candidate), 18)
            # The retained staged model misses the reported glycol partition.
            # This assertion freezes a model discrepancy, not an accuracy pass.
            self.assertTrue(
                all(p["signed_log_fugacity_ratio"][0] < -2 for p in candidate)
            )

    def test_partition_native_reference_replays(self):
        """Keep the native frozen inputs aligned with the independent diagnostic."""
        with TemporaryDirectory() as directory:
            screen.partition_diagnostic(Path(directory))
            with (Path(directory) / "teg-partition-native.csv").open() as source:
                actual = list(csv.reader(source))
            with (screen.FIXTURE / "teg-partition-native.csv").open() as source:
                expected = list(csv.reader(source))
            self.assertEqual(actual[0], expected[0])
            self.assertEqual(len(actual), 37)
            self.assertEqual(len(expected), len(actual))
            for actual_row, expected_row in zip(actual[1:], expected[1:]):
                self.assertEqual(actual_row[:2], expected_row[:2])
                for actual_value, expected_value in zip(
                    actual_row[2:], expected_row[2:]
                ):
                    self.assertAlmostEqual(
                        float(actual_value), float(expected_value), delta=1e-10
                    )

    def test_partition_basis_rejects_corrupt_coordinates(self):
        """Do not silently normalize malformed or differently based measurements."""
        source = (
            screen.FIXTURE.parent
            / "cpa-meg-water/mostafazadeh-2009-teg-water-85kPa.csv"
        ).read_text()
        for replacement in [
            "85,NaN,421.25,0.9829",
            "85,0,421.25,0.9829",
            "850,0.117,421.25,0.9829",
        ]:
            with TemporaryDirectory() as directory:
                path = Path(directory) / "bad.csv"
                path.write_text(source.replace("85,0.117,421.25,0.9829", replacement))
                with self.assertRaises(ValueError):
                    screen.partition_observations(path)

    def test_partition_diagnostic_requires_explicit_pure_rebaseline(self):
        """A new pure profile cannot silently reuse a frozen staged tuple."""
        changed = dict(screen.PURE)
        changed["TEG"] = (800.0, 40.0, 0.6)
        with (
            TemporaryDirectory() as directory,
            patch.object(screen, "PURE", changed),
            self.assertRaisesRegex(ValueError, "Pure inputs"),
        ):
            screen.partition_diagnostic(Path(directory))


if __name__ == "__main__":
    unittest.main()
