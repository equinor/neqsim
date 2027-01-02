"""Exercise geometric weights and wall quadrature without a solver installation."""

import contextlib
import io
import math
import tempfile
import unittest
from pathlib import Path

from lid import (
    cell_volumes,
    coupling_residuals,
    native_inputs,
    profile_error,
    startup,
    wall_inputs,
)


class LidTest(unittest.TestCase):
    def test_last_pass(self):
        step = (
            "Time = 0.0001s\nPIMPLE: Iteration 1\n"
            "Solving for h, Initial residual = 1, Final residual = 0.01,\n"
            "PIMPLE: Iteration 2\n"
            "Solving for h, Initial residual = 0.2, Final residual = 1e-10,\n"
            "Solving for p, Initial residual = 0.3, Final residual = 0.02,\n"
            "Solving for p, Initial residual = 0.04, Final residual = 2e-10,\n"
        )
        second = step.replace("0.2,", "0.1,").replace("0.3,", "0.5,")
        self.assertEqual(
            coupling_residuals(step + second, 2, 2), [0.2, 1e-10, 0.5, 2e-10]
        )
        for bad in (
            step.replace("0.04", "nan"),
            step.replace("Iteration 2", "Iteration 3"),
            step.replace("for p", "for U"),
            "",
        ):
            with self.assertRaises(ValueError):
                coupling_residuals(bad, 1, 2)

    def test_step_integral(self):
        # Unit diffusivity, duration pi, unit jump and coefficient.
        self.assertAlmostEqual(startup(1, math.pi, 1, 1, 1), 2)

    def test_centreline(self):
        # Bottom to top, with centres 2 m and 0.5 m below the lid.
        # Unequal centre values average to the reference. Ignore end walls.
        bottom, top = math.erfc(1), math.erfc(0.25)
        values = [9, bottom, bottom, 9, 9, top - 0.1, top + 0.1, 9]
        self.assertAlmostEqual(profile_error(values, [2, 1], 4, 1), 0)
        values[1] += 0.4
        self.assertAlmostEqual(profile_error(values, [2, 1], 4, 1), 0.2)

    def test_native_powers(self):
        with tempfile.TemporaryDirectory() as root:
            folder = Path(root)
            flux = folder / "wallHeatFlux"
            data = (
                "movingWall { value nonuniform List<scalar> 2(-2 6); }"
                "fixedWalls { value uniform 0; }"
            )
            flux.write_text(data)
            stress = folder / "wallShearStress"
            stress.write_text(
                "movingWall { value nonuniform List<vector> 2((2 8 7) (4 9 6)); }"
            )
            # Mean heat 2 W/m², mean x traction 3 Pa, speed 2 m/s.
            self.assertEqual(native_inputs(folder, 2, 3, 2), (0.002, 0.006))
            flux.write_text(data.replace("uniform 0;", "uniform 0.1;"))
            with self.assertRaisesRegex(ValueError, "fixed wall"):
                native_inputs(folder, 2, 3, 2)
            stress.unlink()
            with self.assertRaises(FileNotFoundError):
                native_inputs(folder, 2, 3, 2)

    def test_wall_quadrature(self):
        with tempfile.TemporaryDirectory() as root:
            case = Path(root) / "lid"
            mesh = case / "constant/polyMesh"
            mesh.mkdir(parents=True)
            ratio = 0.01 ** (1 / 79)
            y = [0.1 * (1 - ratio**j) / (1 - ratio**80) for j in range(81)]
            points = mesh / "points"
            points.write_text(
                "".join(
                    f"({i / 200} {height:.12g} {z})\n"
                    for z in (0, 0.01)
                    for height in y
                    for i in range(21)
                )
            )
            volumes = cell_volumes(case)
            self.assertAlmostEqual(math.fsum(volumes), 0.0001)
            self.assertAlmostEqual(volumes[0] / volumes[-1], 100, places=5)
            (case / "log.foamRun").write_text(
                "Selecting turbulence model type laminar\nFourier\n"
                + "PIMPLE: Iteration 1\nPIMPLE: Iteration 2\nPIMPLE: Iteration 3\n" * 10
            )
            # Constant unit coefficients. Only the last row contributes.
            # Heat and shear driving differences decrease linearly with time.
            for i in range(1, 11):
                folder = case / f"{i * 0.0001:g}"
                folder.mkdir()
                (folder / "p").write_text("internalField uniform 100000;")
                top = [300 + 0.4 * i] * 20
                values = " ".join(map(str, [300] * 1580 + top))
                (folder / "T").write_text(
                    f"internalField nonuniform List<scalar> 1600({values});\n"
                    "movingWall { value uniform 305; }"
                )
                (folder / "U").write_text(
                    f"internalField uniform ({0.08 * i} 0 0);\n"
                    "movingWall { value uniform (1 0 0); }"
                )
            # Keep synthetic ratios out of the native solver report.
            with contextlib.redirect_stdout(io.StringIO()):
                heat, work, q, w = wall_inputs(case, lambda path, key: lambda p, t: 1.0)
                self.assertEqual((q, w), (None, None))
                (case / "system").mkdir()
                (case / "system/functions").touch()
                for i in range(1, 11):
                    folder = case / f"{i * 0.0001:g}"
                    (folder / "wallHeatFlux").write_text(
                        f"movingWall {{ value uniform {i}; }}"
                        "fixedWalls { value uniform 0; }"
                    )
                    (folder / "wallShearStress").write_text(
                        f"movingWall {{ value uniform ({2 * i} 0 0); }}"
                    )
                _, _, q, w = wall_inputs(case, lambda path, key: lambda p, t: 1.0)
                self.assertAlmostEqual(q, 5.5e-6, places=14)
                self.assertAlmostEqual(w, 11e-6, places=14)
                refined = case.rename(case.parent / "lid-outer-fine-half")
                with self.assertRaisesRegex(ValueError, "correction history"):
                    wall_inputs(refined, None)
                refined.rename(case)
            factor = 0.001 * 0.001 * 2 / (y[-1] - y[-2])
            self.assertAlmostEqual(heat, factor * 2.8, places=7)
            self.assertAlmostEqual(work, factor * 0.56, places=7)
            points.write_text(points.read_text().replace("(0.0 0 0)", "(0.0 1 0)"))
            with self.assertRaises(ValueError):
                cell_volumes(case)


if __name__ == "__main__":
    unittest.main()
