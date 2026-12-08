"""Opt-in helpers for steady-state studies; no implicit cache or solver settings."""

import math
import sys
from collections.abc import Callable
from typing import Generic, Protocol, Self, TypeVar


class _Fluid(Protocol):
    """Subset of the NeqSim SystemInterface used by the workflow helpers."""

    def clone(self) -> Self: ...
    def getFlowRate(self, unit: str) -> float: ...
    def setTotalFlowRate(self, flow: float, unit: str) -> None: ...


FluidT = TypeVar("FluidT", bound=_Fluid)


class FluidSnapshot(Generic[FluidT]):
    """Capture a solved fluid at a one-way process boundary, not a flowsheet.

    Create a new snapshot after any upstream change. Cloning isolates case
    fluid state; it does not isolate library globals or make a JVM thread-safe.
    """

    def __init__(self, fluid: FluidT) -> None:
        self._state = fluid.clone()

    def new_fluid(self) -> FluidT:
        """Return a working clone, never the source fluid or the stored state."""
        return self._state.clone()


def bracketed_specification(
    residual: Callable[[float], float],
    lower: float,
    upper: float,
    *,
    xtol: float,
    rtol: float,
    residual_tol: float,
    maxiter: int,
) -> float:
    """Solve a continuous scalar specification and independently check its residual.

    Bounds and xtol are in the decision variable's units. residual_tol is
    absolute, in the residual's own units. The callback must evaluate the same
    physical branch from independent state on every call. Failures propagate;
    there is no last-iterate fallback or automatic bracket expansion.
    """
    if not (math.isfinite(lower) and math.isfinite(upper) and lower < upper):
        raise ValueError("expected finite increasing bounds")
    if not (
        math.isfinite(xtol)
        and xtol > 0
        and math.isfinite(rtol)
        and rtol >= 4 * sys.float_info.epsilon
        and math.isfinite(residual_tol)
        and residual_tol >= 0
    ):
        raise ValueError("invalid position or residual tolerance")
    if type(maxiter) is not int or maxiter < 1:
        raise ValueError("maxiter must be a positive integer")
    # Only this helper requires the devtools optimization-docs dependency group.
    from scipy.optimize import brentq

    def evaluate(value):
        result = float(residual(value))
        if not math.isfinite(result):
            raise ValueError(f"non-finite residual at {value}")
        return result

    root = brentq(evaluate, lower, upper, xtol=xtol, rtol=rtol, maxiter=maxiter)
    final = evaluate(root)
    if abs(final) > residual_tol:
        raise ValueError(f"residual {final} exceeds tolerance {residual_tol} at {root}")
    return root


def nonselective_recycle_seed(fresh_fluid: FluidT, return_fraction: float) -> FluidT:
    """Seed a simple mixer + nonselective splitter return, without changing the feed.

    Caller declares a single homogeneous split of the mixed stream, with no
    losses, reactions, other feeds, or selective separation. This is an initial
    guess, not a solved recycle. Zero return is a once-through case, not a loop.
    """
    if not (0 < return_fraction < 1):
        raise ValueError(
            "a recycle requires a return fraction strictly between 0 and 1"
        )
    fresh = fresh_fluid.getFlowRate("kg/hr")
    flow = fresh * return_fraction / (1 - return_fraction)
    if not (math.isfinite(flow) and flow > 0):
        raise ValueError("return flow must be finite and positive")
    seed = fresh_fluid.clone()
    seed.setTotalFlowRate(flow, "kg/hr")
    return seed
