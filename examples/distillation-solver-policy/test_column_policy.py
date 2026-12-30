"""Runnable example and regression tests: python -B -m unittest -v test_column_policy

Run from this directory with an existing compiled checkout, cached dependency
classpath, JPype and JDK. Does not compile Java or use the NeqSim wheel.
Example: ``solve(binary, keys=KEYS, specs=(REFLUX, BOTTOM))`` after startup.
"""

import json
import os
import sys
import unittest
from pathlib import Path

from column_policy import Limits, Recovery, Spec, _boundary, solve

ROOT = Path(os.environ.get("NEQSIM_PROJECT_ROOT", Path(__file__).resolve().parents[2]))
BOTTOM = Spec("bottom T [K]", 338., .01, lambda c: c.getLiquidOutStream().getTemperature("K"))
TOP = Spec("top T [K]", 307., .01, lambda c: c.getGasOutStream().getTemperature("K"))
REFLUX = Spec("L/D [mol/mol]", 2., 1e-4, lambda c:
              c.getCondenser().getLiquidOutStream().getFlowRate("mol/sec")
              / c.getGasOutStream().getFlowRate("mol/sec"))
KEYS = (Recovery("top", "propane", .77, .79), Recovery("bottom", "n-butane", .92, .95))


def setUpModule():
    global Column, Stream, Fluid
    sys.dont_write_bytecode = True
    classes = ROOT / "neqsim-process" / "target" / "classes"
    if not ((classes / "neqsim/process/equipment/distillation/DistillationColumn.class").is_file()
            and (ROOT / "target/neqsim-dev-classpath.txt").is_file()
            and (ROOT / "pom.xml").is_file()):
        raise RuntimeError("requires compiled checkout and cached classpath: no builds permitted")
    sys.path.insert(0, str(ROOT / "devtools"))
    from neqsim_dev_setup import neqsim_init
    load = neqsim_init(project_root=ROOT, recompile=False, verbose=False).JClass
    Column = load("neqsim.process.equipment.distillation.DistillationColumn")
    Stream = load("neqsim.process.equipment.stream.Stream")
    Fluid = load("neqsim.thermo.system.SystemSrkEos")
    for typ in (Column, Stream, Fluid):
        uri = typ.class_.getProtectionDomain().getCodeSource().getLocation().toURI()
        origin = Path(str(load("java.io.File")(uri).getCanonicalPath()))
        if origin != classes.resolve():
            raise RuntimeError(f"wrong class origin for {typ}: {origin}")


def binary(mode="reflux"):
    """Fresh 1000 kg/h equimolar C3/nC4 feed, SRK at 320 K and 10 bar."""
    f = Fluid(320., 10.)
    for k in ("propane", "n-butane"):
        f.addComponent(k, .5)
    f.setMixingRule("classic")
    f.setTotalFlowRate(1000., "kg/hr")
    feed = Stream("feed", f)
    feed.run()
    c = Column("binary", 4, True, mode != "stripper")
    c.addFeedStream(feed, 2)
    c.setTopPressure(10.)
    c.setBottomPressure(10.)
    c.setReboilerTemperature(338.)
    if mode == "reflux":
        c.setCondenserRefluxRatio(2.)
    elif mode == "temps":
        c.setCondenserTemperature(307.)
    elif mode == "purity":
        c.setTopProductPurity("propane", .92)
    elif mode != "stripper":
        raise ValueError(mode)
    return c


class ColumnTests(unittest.TestCase):
    def test_reflux_and_independent_products(self):
        result = solve(binary, keys=KEYS, specs=(REFLUX, BOTTOM))
        c = result.column
        self.assertIsNotNone(c, result.attempts)
        self.assertEqual(["AUTO"], [a["requested"] for a in result.attempts])
        json.dumps(result.attempts, allow_nan=False)
        d, b = c.getGasOutStream(), c.getLiquidOutStream()
        self.assertAlmostEqual(d.getFlowRate("kg/hr"), 372.94, delta=.1)
        self.assertAlmostEqual(b.getFlowRate("kg/hr"), 627.06, delta=.1)
        # Independent mass-basis reconstruction: same-species mass recovery
        # equals mole recovery; do not use the production flow*z calculation.
        feed = c.getFeedStreams(2).get(0)
        for k, product, expected in [("propane", d, .7783), ("n-butane", b, .9346)]:
            def mass(s, k=k):
                return s.getFluid().getComponent(k).getNumberOfmoles() * s.getFluid().getComponent(k).getMolarMass()
            self.assertAlmostEqual(mass(product)/mass(feed), expected, delta=.001)
            self.assertAlmostEqual(mass(d)+mass(b), mass(feed), delta=1e-6)
        self.assertGreater(c.getReboiler().getDuty(), 0)
        self.assertLess(c.getCondenser().getDuty(), 0)
        net = c.getReboiler().getDuty() + c.getCondenser().getDuty()
        self.assertAlmostEqual(net, 39203., delta=3.)
        self.assertAlmostEqual(REFLUX.measure(c), 2., places=4)
        self.assertAlmostEqual(b.getTemperature("K"), 338., places=4)

    def test_two_temperature_and_stripper(self):
        for mode, specs in [("temps", (TOP, BOTTOM)), ("stripper", (BOTTOM,))]:
            with self.subTest(mode=mode):
                builds = []

                def factory(builds=builds, mode=mode):
                    builds.append(binary(mode))
                    return builds[-1]

                r = solve(factory, keys=[Recovery("top", "propane", .7)], specs=specs)
                self.assertEqual(r.attempts[0]["requested"], "NEWTON")
                self.assertEqual(len(builds), len(r.attempts))
                # Independent oracle: if either solver ever improves enough
                # to pass all gates, allow acceptance, but never over heat limit.
                for c, a in zip(builds, r.attempts):
                    def h(stream):
                        fluid = stream.getFluid().clone()
                        fluid.init(2)
                        return fluid.getEnthalpy()
                    qr = c.getReboiler().getDuty()
                    qc = c.getCondenser().getDuty() if c.hasCondenser() else 0.
                    hin = h(c.getFeedStreams(2).get(0))
                    hd, hb = h(c.getGasOutStream()), h(c.getLiquidOutStream())
                    residual = qr + qc - (hd + hb - hin)
                    self.assertAlmostEqual(residual, a["checks"]["Hin+Q-Hout W"]["value"], places=6)
                    limit = .1 + .0001 * max(map(abs, (qr, qc, hin, hd, hb)))
                    self.assertEqual(abs(residual) > limit, "Hin+Q-Hout W" in a["reasons"])
                    for s in specs:
                        self.assertAlmostEqual(s.measure(c), s.target, delta=s.tolerance)
                if r.attempts[0]["reasons"]:
                    self.assertEqual(len(builds), 2)
                    self.assertIsNot(builds[0], builds[1])
                    self.assertEqual("MESH_RESIDUAL", r.attempts[1]["requested"])
                self.assertIs(r.column, None if r.attempts[-1]["reasons"] else builds[-1])

    def test_bad_recovery_and_final_spec_reject_both(self):
        bad = Spec("required top T", 330., .01, TOP.measure)
        r = solve(binary, keys=[Recovery("top", "propane", .99)], specs=(REFLUX, BOTTOM, bad))
        self.assertIsNone(r.column)
        self.assertEqual([a["requested"] for a in r.attempts], ["AUTO", "MESH_RESIDUAL"])
        for a in r.attempts:
            self.assertIn("recovery:top:propane", a["reasons"])
            self.assertIn("spec:required top T", a["reasons"])

    def test_factory_cannot_reuse_column(self):
        c = binary()
        with self.assertRaisesRegex(ValueError, "rebuild"):
            solve(lambda: c, keys=[Recovery("top", "propane", .99)], specs=(REFLUX, BOTTOM))

    def test_transient_measurement_failure_recovers_on_fresh_mesh(self):
        observed = []

        def read(c):
            observed.append(c)
            return float("nan") if len(observed) == 1 else BOTTOM.measure(c)

        r = solve(binary, keys=KEYS, specs=(REFLUX, Spec("sensor K", 338., .01, read)))
        self.assertEqual([a["requested"] for a in r.attempts], ["AUTO", "MESH_RESIDUAL"])
        self.assertIn("nonfinite", r.attempts[0]["reasons"][0])
        self.assertIsNot(observed[0], observed[1])
        self.assertIs(r.column, observed[1])
        self.assertAlmostEqual(r.column.getGasOutStream().getFlowRate("kg/hr"), 372.94, delta=.1)

    def test_adjustable_final_purity_and_continuation(self):
        purity = Spec("top propane fraction", .92, .0002,
                      lambda c: c.getGasOutStream().getFluid().getMolarComposition()[0])
        r = solve(lambda: binary("purity"), keys=[Recovery("top", "propane", .7)],
                  specs=(purity, BOTTOM), homotopy_steps=3,
                  limits=Limits(mesh=.005, heat_rel=.001))
        a, = r.attempts
        self.assertEqual((a["requested"], a["homotopy_requested"], a["homotopy_used"]),
                         ("MESH_RESIDUAL", 3, 3))
        self.assertIsNotNone(r.column, a)
        self.assertAlmostEqual(purity.measure(r.column), .92, delta=.0002)
        self.assertEqual(r.column.getTopSpecification().getTargetValue(), .92)

    def test_nonideal_skips_auto_and_side_draw_rejected(self):
        def nonideal():
            c = binary()
            c.setMurphreeEfficiency(.9)
            return c
        r = solve(nonideal, keys=KEYS, specs=(REFLUX, BOTTOM))
        self.assertEqual(["MESH_RESIDUAL"], [a["requested"] for a in r.attempts])
        c = binary()
        c.setGasSideDrawFraction(1, .03)
        with self.assertRaisesRegex(ValueError, "two-product"):
            solve(lambda: c, keys=KEYS, specs=(REFLUX, BOTTOM))

    def test_closed_total_flow_masks_component_swap_and_wrong_heat_sign(self):
        # Two feeds, disjoint component sets; Hfeed=-10+20, Q=30-12,
        # Hproducts=11+17. Reverse condenser sign -> +24 W residual.
        feeds = [({"A": 6.}, -10.), ({"B": 4.}, 20.)]
        for swapped, wrong_sign in [(False, False), (True, False), (False, True)]:
            b = {"B": 2., "A": 2.} if swapped else {"B": 3., "A": 1.}
            products = {"top": ({"A": 5., "B": 1.}, 11.), "bottom": (b, 17.)}
            a = {"checks": {}, "reasons": []}
            _boundary(a, feeds, products, {"reb": 30., "cond": 12. if wrong_sign else -12.},
                      [Recovery("top", "A", .83, .84)], Limits())
            expected = (["feed-out mol/s:A", "feed-out mol/s:B"] if swapped else
                        ["Hin+Q-Hout W"] if wrong_sign else [])
            self.assertEqual(a["reasons"], expected)
            self.assertEqual(a["checks"]["Hin+Q-Hout W"]["value"], 24.*wrong_sign)

    def test_fail_closed_nonfinite_and_absent_key(self):
        for keys, spec, message in [
            (KEYS, Spec("sensor", 0., .01, lambda c: float("nan")), "nonfinite"),
            ([Recovery("top", "absent", 0.)], BOTTOM, "no feed of absent"),
        ]:
            r = solve(binary, keys=keys, specs=(spec,))
            self.assertIsNone(r.column)
            self.assertIn(message, ";".join(r.attempts[-1]["reasons"]))
        with self.assertRaises(ValueError):
            Limits(heat_abs=float("nan"))
        with self.assertRaises(ValueError):
            solve(binary, keys=KEYS, specs=(BOTTOM,), homotopy_steps=0)


if __name__ == "__main__":
    unittest.main(verbosity=2)
