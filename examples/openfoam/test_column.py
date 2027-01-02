"""Independent checks for the column diagnostics, without an OpenFOAM install."""

import contextlib
import io
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from balances import (
    check_end_rows,
    face_power,
    gravity_power,
    patch_heat,
    shifted_step,
    vertical_weights,
    work_step,
)
from check_fields import column_history, step_count


class ColumnTest(unittest.TestCase):
    def test_face_transport(self):
        with TemporaryDirectory() as directory:
            mesh = Path(directory)
            (mesh / "owner").write_text("5\n(\n0 0 3 2 0\n)")
            (mesh / "neighbour").write_text("4\n(\n1 2 1 3\n)")
            weights = vertical_weights(mesh, 2, 2)
            self.assertEqual(weights, [0, 1, -1, 0])
            # Two parallel 1 kg/s streams traverse both half cells and
            # the internal face. Reversing the flow reverses the power.
            for sign in (1, -1):
                rates = [4, sign, -sign, 6]
                power = face_power(weights, rates, -2 * sign, 2 * sign, 2)
                self.assertAlmostEqual(power, 19.62 * sign)
            (mesh / "neighbour").write_text("4\n(\n3 2 1 3\n)")
            with self.assertRaises(ValueError):
                vertical_weights(mesh, 2, 2)

    def test_gravity_power(self):
        # Equal counterflow speeds with unequal masses. Horizontal velocities
        # and a cell without this phase contribute no gravitational power.
        self.assertAlmostEqual(
            gravity_power([2, 3, 0], [5, 2, 6, 1, -2, 0, 0, 10, 0]), 19.62
        )
        with self.assertRaises(ValueError):
            gravity_power([1, 2], [1, 2, 3])

    def test_gravity_replacement(self):
        # A 2 kg parcel rises 0.25 m in half a second at 0.5 m/s.
        # Its mechanical energy loss equals the increase in potential.
        power = gravity_power([2], [0, 0.5, 0])
        self.assertAlmostEqual(work_step(0, 4.905, 0, power, 0.5), 0)
        # For steady throughflow of 1 kg/s up a 1 m column, account
        # for exported potential instead. Never add the two estimates.
        self.assertAlmostEqual(work_step(0, 0, 9.81, power, 0.5), 0)
        self.assertAlmostEqual(work_step(2, -1, 3, 4, 0.5), -0.5)

    def test_linear_temperature_profile(self):
        # dT/dy = 4 K/m with half a cell to each end and uniform k=2 W/(m K).
        # A phase covering 25% of 0.015 m² transports 0.03 W towards -y.
        for rows in (75, 150):
            for sign in (-1, 1):
                face = [300 + sign * 2 / rows] * 2
                power = patch_heat([300, 300], face, [0.1, 0.4], [2, 2], rows)
                self.assertAlmostEqual(power, sign * 0.03, places=12)
        self.assertEqual(patch_heat([301], [301], [1], [3], 75), 0)
        self.assertEqual(patch_heat([301], [300], [0], [3], 75), 0)

    def test_bad_patch(self):
        for alpha, kappa in ((1.1, 2), (0.1, -1), (0.1, float("nan"))):
            with self.assertRaises(ValueError):
                patch_heat([301], [300], [alpha], [kappa], 75)
        with self.assertRaises(ValueError):
            patch_heat([300, 301], [300], [1], [1], 75)

    def test_face_order(self):
        with TemporaryDirectory() as directory:
            case = Path(directory) / "column"
            mesh = case / "constant/polyMesh"
            mesh.mkdir(parents=True)
            (mesh / "boundary").write_text(
                "inlet { nFaces 25; startFace 0; } outlet { nFaces 25; startFace 25; }"
            )
            owners = [*range(25), *range(1850, 1875)]
            labels = "50\n(\n" + "\n".join(map(str, owners)) + "\n)"
            (mesh / "owner").write_text(labels)
            check_end_rows(case)
            (mesh / "owner").write_text(labels.replace("1850\n1851", "1851\n1850"))
            with self.assertRaises(ValueError):
                check_end_rows(case)

    def test_refined_step_count(self):
        self.assertEqual(step_count(Path("three-tight-15-fine-eighth")), 80)

    def test_signed_storage_and_export(self):
        # 0.5 s, 2 kg/s inflow, 1.25 kg gain, datum 40 J/kg.
        # Internal + kinetic change 18 J, gravity change 3 J, net export
        # -11 J. The remaining 10 J is exactly the datum times 0.25 kg.
        self.assertEqual(
            shifted_step((2, 50, 4), (3.25, 68, 7), (-2, -24, 2), 0.5, 40), 0
        )

    def test_invariant_under_enthalpy_shift(self):
        # Shift by +10 J/kg in storage, transported energy and datum alike.
        original = shifted_step((2, 40, 2), (1, 20, 1), (3, 45, 4), 0.5, 15)
        shifted = shifted_step((2, 60, 2), (1, 30, 1), (3, 75, 4), 0.5, 25)
        self.assertEqual(original, -4)
        self.assertEqual(shifted, original)

    def setUp(self):
        self.case = Path("three-tight-15-fine-quarter")
        self.phases = (".air", ".water", ".oil")
        self.log = "".join(
            f"Time = {step}\n"
            + "".join(
                f"PIMPLE: Iteration {i}\n"
                + "".join(
                    f"Solving for {name}, Initial residual = {1 / i}, "
                    "Final residual = 1e-10, No Iterations 2\n"
                    for name in ("p_rgh", "h.air", "h.water", "h.oil")
                )
                for i in range(1, 16)
            )
            for step in range(1, 41)
        )

    def test_last_pass_only(self):
        with contextlib.redirect_stdout(io.StringIO()):
            result = column_history(self.log, self.case, self.phases)
        self.assertEqual(result["h.oil"], [(1 / 15, 1e-10)] * 40)

    def test_pressure_tolerance_and_skipped_iterations(self):
        case = Path("three-tight-15-digits-pressure-fine-quarter")
        log = self.log.replace("1e-10", "1e-12")
        log = log.replace(
            "p_rgh, Initial residual = 1.0, Final residual = 1e-12, No Iterations 2",
            "p_rgh, Initial residual = 1e-12, Final residual = 1e-12, No Iterations 0",
        )
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            column_history(log, case, self.phases)
        self.assertIn("iterations=1120 zero iterations=40/600", output.getvalue())
        self.assertIn("last pass zero iterations=0/40", output.getvalue())
        for bad in (
            log.replace("1e-12", "nan", 1),
            log.replace("Final residual = 1e-12", "Final residual = 1e-10", 1),
            log.replace("p_rgh", "p", 1),
        ):
            with self.assertRaises(ValueError):
                column_history(bad, case, self.phases)

    def test_incomplete_or_corrupt_history(self):
        for old, new in (
            ("Iteration 15", "Iteration 14"),
            ("Time = 2\n", ""),
            ("h.oil, Initial residual = 0.066", "h.air, Initial residual = 0.066"),
            ("0.06666666666666667", "nan"),
        ):
            with self.subTest(old=old), self.assertRaises(ValueError):
                column_history(self.log.replace(old, new, 1), self.case, self.phases)


if __name__ == "__main__":
    unittest.main()
