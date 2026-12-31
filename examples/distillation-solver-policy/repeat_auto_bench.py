"""Run against a compiled checkout, with optional patched classes before neqsim-process/target/classes.

python repeat_auto_bench.py CHECKOUT [--overlay CLASSES] > results.csv
Supply --assert-reuse for a patched build (including a directly patched checkout).
"""
import argparse
import csv
import os
import sys
import time
from pathlib import Path

import jpype

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("checkout", type=Path)
p.add_argument("--overlay", type=Path)
p.add_argument("--assert-reuse", action="store_true")
p.add_argument("--jfr", type=Path, help="Optional separate profiling run; do not use for timing comparisons")
a = p.parse_args()
r = a.checkout.resolve()
cp = [str(r / "neqsim-process/target/classes")] + (r / "target/neqsim-dev-classpath.txt").read_text().strip().split(os.pathsep)
if a.overlay:
    cp.insert(0, str(a.overlay.resolve()))
jpype.startJVM(classpath=cp, convertStrings=True)
J = jpype.JClass
D = J("neqsim.process.equipment.distillation.DistillationColumn")
if a.jfr:
    recording = J("jdk.jfr.Recording")(J("jdk.jfr.Configuration").getConfiguration("profile"))
    recording.start()


def build(rate=1000., temperature=338.):
    f = J("neqsim.thermo.system.SystemSrkEos")(320., 10.)
    for comp in ("propane", "n-butane"):
        f.addComponent(comp, 0.5)
    f.setMixingRule("classic")
    f.setTotalFlowRate(rate, "kg/hr")
    s = J("neqsim.process.equipment.stream.Stream")("feed", f)
    s.run()
    d = D("split", 4, True, True)
    d.addFeedStream(s, 2)
    d.setTopPressure(10.)
    d.setBottomPressure(10.)
    d.setCondenserRefluxRatio(2.)
    d.setReboilerTemperature(temperature)
    d.setSolverType(D.SolverType.AUTO)
    return d, s


def once(d, s, case, rep):
    start = time.perf_counter()
    d.run()
    ms = 1000 * (time.perf_counter() - start)
    top, bottom = d.getGasOutStream(), d.getLiquidOutStream()
    f, g, b = [x.getFluid() for x in (s, top, bottom)]
    m = [x.getFlowRate("mol/hr") for x in (s, top, bottom)]
    err = max(abs(m[0]*x - m[1]*y - m[2]*z)/(m[0]*x) for x, y, z in
              zip(f.getMolarComposition(), g.getMolarComposition(), b.getMolarComposition()))
    heat = g.getEnthalpy() + b.getEnthalpy() - f.getEnthalpy() - d.getReboiler().getDuty() - d.getCondenser().getDuty()
    top_rate = top.getFlowRate("kg/hr")
    rec = m[1]*g.getMolarComposition()[0]/(m[0]*f.getMolarComposition()[0])
    writer.writerow((rep, case, ms, d.getLastSolverTypeUsed(), d.getLastIterationCount(), top_rate, rec,
                     err, heat, d.getLastMeshResidualNorm(), d.getLastNaphtaliJacobianBuildTimeSeconds(),
                     d.getLastNaphtaliLinearSolveTimeSeconds(), d.getLastAutoSolverSummary()))
    assert str(d.getLastSolveStatus()) == "RIGOROUS_CONVERGED" and not d.wasFeedFlashFallbackApplied()
    assert err < 1e-6 and abs(heat) < .1 and d.getLastMeshResidualNorm() < 1e-5, (case, err, heat)
    if a.assert_reuse and case == "unchanged":
        assert d.getLastIterationCount() == 0 and "reuse" in d.getLastSolveStatusReason().lower()
    return top_rate, rec


writer = csv.writer(sys.stdout, lineterminator="\n")
writer.writerow(("round", "case", "ms", "solver", "iterations", "top_kg_h", "propane_recovery",
                 "max_comp_rel_error", "heat_error_W", "mesh_norm", "jacobian_s", "linear_s", "auto_trace"))
for rep in range(6):
    d, s = build()
    cold = once(d, s, "cold", rep)
    same = once(d, s, "unchanged", rep)
    assert abs(same[0]-cold[0]) < 1e-4 and abs(same[1]-cold[1]) < 1e-6
    s.setFlowRate(1010., "kg/hr")
    s.run()
    warm = once(d, s, "feed+1%", rep)
    ref = once(*build(1010.), "fresh+1%", rep)
    assert abs(warm[0]-ref[0]) < 1e-4 and abs(warm[1]-ref[1]) < 1e-6
    d.setReboilerTemperature(339.)
    moved = once(d, s, "new_spec", rep)
    ref = once(*build(1010., 339.), "fresh_new_spec", rep)
    assert abs(moved[0]-ref[0]) < 1e-4 and abs(moved[1]-ref[1]) < 1e-6
if a.jfr:
    recording.stop()
    recording.dump(J("java.io.File")(str(a.jfr.resolve())).toPath())
    recording.close()
