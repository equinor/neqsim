"""Independent arithmetic and source-basis controls for staged water-pair fitting."""

import importlib.util
import json
import math
import unittest
from decimal import Decimal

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


if __name__ == "__main__":
    unittest.main()
