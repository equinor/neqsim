"""Audited steady-state solves for nonreacting, two-product NeqSim columns.

Start a checkout JVM first (see test_column_policy.py). ``factory()`` must
rebuild the same unsolved column *and feeds* from immutable process inputs.
Register every external feed with addFeedStream. Interior stages must be
adiabatic: no auxiliary duties, phase-specific feeds, side products, recycles
crossing the balance boundary, or unregistered streams. No assumptions about
component ordering or feed enthalpy sign. No JVM startup or file I/O on import.

Example, with a partial condenser, R=2 and a 338 K reboiler::

    result = solve(factory, keys=[Recovery("top", "propane", .75, .82)],
        specs=[Spec("L/D", 2., .001, lambda c:
            c.getCondenser().getLiquidOutStream().getFlowRate("mol/sec")
            / c.getGasOutStream().getFlowRate("mol/sec")),
               Spec("bottom K", 338., .01,
                    lambda c: c.getLiquidOutStream().getTemperature("K"))])
    if result.column is None:
        raise RuntimeError(result.attempts)

Supply independent, read-only measurement functions for ALL required final
specifications; never return a setpoint getter. Set homotopy_steps=N for
Java's adjustable outer-loop specs (e.g. purity); native solver chooses the
path, not Python. ``attempts`` contains plain Python data (JSON serializable).
Defaults are screening tolerances, not universal design guarantees.
"""

from collections import defaultdict
from collections.abc import Callable, Iterable
from dataclasses import asdict, dataclass
from math import fsum, isfinite
from typing import Any


@dataclass(frozen=True)
class Limits:
    mesh: float = 1e-4             # Java's scaled infinity norm
    tray_energy: float = 1e-4      # Java's relative energy balance diagnostic
    component_abs: float = 1e-9    # mol/s; plus component_rel * feed of species
    component_rel: float = 1e-5
    heat_abs: float = 0.1          # W; plus heat_rel * largest boundary term
    heat_rel: float = 1e-4

    def __post_init__(self):
        if any(not isfinite(x) or x < 0 for x in asdict(self).values()):
            raise ValueError("limits must be finite and nonnegative")


@dataclass(frozen=True)
class Spec:
    name: str
    target: float
    tolerance: float               # absolute, in measurement units
    measure: Callable[[Any], float]

    def __post_init__(self):
        if not (self.name and callable(self.measure) and isfinite(self.target)
                and isfinite(self.tolerance) and self.tolerance >= 0):
            raise ValueError("invalid specification")


@dataclass(frozen=True)
class Recovery:
    product: str
    component: str
    low: float
    high: float = 1.

    def __post_init__(self):
        if (self.product not in ("top", "bottom") or not self.component
                or not 0 <= self.low <= self.high <= 1):
            raise ValueError("invalid product, component or recovery interval")


@dataclass
class Result:
    column: Any  # None on rejection; never publish failed products
    attempts: list[dict]


def _feeds(c):
    return [s for group in c.getFeedStreams().values() for s in group]


def _route(c, feeds):
    if (not feeds or c.getPumparounds()
            or c.getSideDrawSpecifications() or c.isDynamicColumnEnabled()
            or (c.hasCondenser() and c.getCondenser().isSeparation_with_liquid_reflux())):
        raise ValueError("not a supported steady two-product control volume")
    for i in range(c.getNumberOfTrays()):
        tray = c.getTray(i)
        if tray.getGasSideDrawFraction() or tray.getLiquidSideDrawFraction():
            raise ValueError("side draws are outside the two-product boundary")
        if tray.isSetEnergyStream():
            raise ValueError("connected stage energy streams are not supported")
    active = [s for s in (c.getTopSpecification(), c.getBottomSpecification()) if s is not None]
    adjustable = any(str(s.getType()) not in ("REFLUX_RATIO", "DUTY") for s in active)
    ideal = (all(c.getMurphreeEfficiency(i) == 1 for i in range(c.getNumberOfTrays()))
             and not c.isHydraulicPressureDropCouplingEnabled())
    cond = c.getCondenser() if c.hasCondenser() else None
    reb = c.getReboiler() if c.hasReboiler() else None
    if ideal and not adjustable and reb is not None and len(feeds) == 1:
        if cond is None:
            return "NEWTON", "stripper", adjustable
        if not cond.isTotalCondenser() and not reb.isRefluxSet() and reb.isSetOutTemperature():
            if cond.isRefluxSet() and not cond.isSetOutTemperature():
                return "AUTO", "ideal partial condenser with reflux and bottom T", adjustable
            if cond.isSetOutTemperature() and not cond.isRefluxSet():
                return "NEWTON", "two end temperatures", adjustable
    return "MESH_RESIDUAL", "outside preferred routes", adjustable


def _finite(x, name):
    x = float(x)
    if not isfinite(x):
        raise ValueError(f"nonfinite {name}: {x}")
    return x


def _stream(s):
    fluid = s.getFluid().clone()
    n = _finite(s.getFlowRate("mol/sec"), "molar flow")
    names = list(map(str, fluid.getComponentNames()))
    z = list(fluid.getMolarComposition())
    if (n < 0 or len(names) != len(set(names)) or not names or len(names) != len(z)
            or not all(isfinite(v) and 0 <= v <= 1 for v in z)
            or abs(fsum(z) - 1.) > 1e-8):
        raise ValueError("invalid stream flow or composition")
    # Phase-extracted streams can have stale enthalpy caches. Initialize
    # derivatives/properties, NOT a new equilibrium flash, on a private clone.
    fluid.init(2)
    return {k: n*v for k, v in zip(names, z)}, _finite(fluid.getEnthalpy(), "H (W)")


def _band(a, name, x, low, high):
    x, low, high = (_finite(v, name) for v in (x, low, high))
    a["checks"][name] = {"value": x, "min": low, "max": high}
    if not low <= x <= high:
        a["reasons"].append(name)


def _boundary(a, feeds, products, duties, keys, limits):
    inlet = defaultdict(float)
    for rates, _ in feeds:
        for name, n in rates.items():
            inlet[name] += n
    if not any(inlet.values()):
        raise ValueError("no positive feed flow")
    a["feed_mol_s"] = dict(inlet)
    a["product_mol_s"] = {p: rates for p, (rates, _) in products.items()}
    for name in sorted(set(inlet).union(*(rates for rates, _ in products.values()))):
        out = fsum(rates.get(name, 0.) for rates, _ in products.values())
        tol = limits.component_abs + limits.component_rel * inlet.get(name, 0.)
        _band(a, f"feed-out mol/s:{name}", inlet.get(name, 0.) - out, -tol, tol)
    h_in = [h for _, h in feeds]
    h_out = [h for _, h in products.values()]
    a["enthalpy_W"] = {"feeds": h_in, "products": {p: h for p, (_, h) in products.items()},
                       "duties_into_column": duties}
    terms = [*h_in, *duties.values(), *(-h for h in h_out)]
    tol = limits.heat_abs + limits.heat_rel * max(map(abs, terms))
    _band(a, "Hin+Q-Hout W", fsum(terms), -tol, tol)
    for key in keys:
        n = inlet.get(key.component, 0.)
        if n <= 0:
            raise ValueError(f"undefined recovery: no feed of {key.component}")
        r = products[key.product][0].get(key.component, 0.) / n
        _band(a, f"recovery:{key.product}:{key.component}", r, key.low, key.high)


def solve(factory: Callable, *, keys: Iterable[Recovery], specs: Iterable[Spec],
          limits: Limits = Limits(), homotopy_steps: int = 1) -> Result:
    """Try the scoped primary solver; on rejection try fresh MESH_RESIDUAL once.

    An unclassified, otherwise supported column starts with MESH_RESIDUAL;
    it is never retried with the identical solver. Configuration/factory
    errors propagate; numerical, JVM run and measurement failures are audited.
    A final target is checked even when Java declares rigorous convergence.
    """
    from jpype import JException

    specs, keys = tuple(specs), tuple(keys)
    if type(homotopy_steps) is not int or homotopy_steps < 1:
        raise ValueError("homotopy_steps must be a positive integer")
    if not specs or not keys:
        raise ValueError("declare final specification and key recovery checks")
    if (len({s.name for s in specs}) != len(specs)
            or len({(k.product, k.component) for k in keys}) != len(keys)):
        raise ValueError("duplicate specification or recovery check")
    attempts = []
    from jpype import JClass
    seen = JClass("java.util.IdentityHashMap")()
    for retry in (False, True):
        c = factory()
        feeds = _feeds(c)
        if (str(c.getLastSolveStatus()) != "NOT_RUN"
                or any(seen.containsKey(obj) for obj in (c, *feeds))):
            raise ValueError("factory must rebuild the unsolved column and feeds")
        for obj in (c, *feeds):
            seen.put(obj, obj)
        route, reason, adjustable = _route(c, feeds)
        method = "MESH_RESIDUAL" if retry else route
        a = {"requested": method, "route": reason, "fresh_retry": retry,
             "checks": {}, "reasons": [], "limits": asdict(limits),
             "homotopy_requested": homotopy_steps if adjustable else None}
        attempts.append(a)
        c.setSolverType(c.SolverType.valueOf(method))
        if adjustable:
            c.setSpecificationHomotopySteps(homotopy_steps)
        try:
            inputs = [_stream(s) for s in feeds]  # immutable pre-run reference
            c.run()
            a.update(used=str(c.getLastSolverTypeUsed()), status=str(c.getLastSolveStatus()),
                     solved=bool(c.solved()), feed_fallback=bool(c.wasFeedFlashFallbackApplied()),
                     iterations=int(c.getLastIterationCount()),
                     homotopy_used=int(c.getLastSpecificationHomotopyStepCount()))
            if not a["solved"] or a["status"] != "RIGOROUS_CONVERGED" or a["feed_fallback"]:
                a["reasons"].append("nonrigorous solve or feed fallback")
            _band(a, "MESH norm", c.getLastMeshResidualNorm(), 0, limits.mesh)
            _band(a, "tray/column energy", c.getEnergyBalanceError(), 0, limits.tray_energy)
            products = {"top": _stream(c.getGasOutStream()), "bottom": _stream(c.getLiquidOutStream())}
            duties = {"reboiler": c.getReboiler().getDuty() if c.hasReboiler() else 0.,
                      "condenser": c.getCondenser().getDuty() if c.hasCondenser() else 0.}
            _boundary(a, inputs, products, duties, keys, limits)
            for s in specs:
                _band(a, "spec:" + s.name, s.measure(c), s.target-s.tolerance, s.target+s.tolerance)
        except (ArithmeticError, ValueError, JException) as exc:
            a["reasons"].append(f"{type(exc).__name__}: {exc}")
        if not a["reasons"]:
            return Result(c, attempts)
        if method == "MESH_RESIDUAL":
            break
    return Result(None, attempts)
