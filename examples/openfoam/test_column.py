"""Independent checks for the column diagnostics, without an OpenFOAM install."""

import contextlib
import io
import unittest
from pathlib import Path

from balances import shifted_step
from check_fields import column_history


class ColumnTest(unittest.TestCase):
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
