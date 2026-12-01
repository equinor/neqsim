"""Continuous task solving for NeqSim task folders (living tasks).

Public, plant-agnostic foundation: stop rules for "solve until the goal is met or the
improvement becomes marginal", an append-only improvement ledger, watermarks, and a
plugin registry through which source adapters, stages and notifiers are supplied by
this package, by community skills, or by private (enterprise) packages.

Everything here is additive: a task folder without a ``continuous/`` directory is
untouched, and no existing command changes behaviour.
"""

from .adapters import FileDropAdapter
from .backtest import run_backtest, tune_drift
from .contracts import SourceResult, StageResult, available, register, resolve
from .cycle import run_cycle
from .drift import DriftMonitor
from .evidence import (
    EvidenceSchemaError,
)
from .evidence import (
    analyze as analyze_evidence,
)
from .evidence import (
    inventory as evidence_inventory,
)
from .final_report import (
    FINAL_REPORT_SCHEMA_VERSION,
    FinalReportError,
)
from .final_report import (
    finalize as finalize_report,
)
from .final_report import (
    status as final_report_status,
)
from .inference import (
    candidate_from_samples,
    ensemble_update,
    identifiability,
    innovation_gate,
    mda_std,
    noise_std_from_series,
    replenish,
    sparse_precision,
    value_of_information,
)
from .ledger import Ledger, LedgerError
from .living import make_living, promote, resume, status
from .loop import run_loop
from .production import demonstrated_limit, evaluate_constraints
from .solve import solve
from .state import STATE_SCHEMA_VERSION, StateSchemaError
from .stop_rules import StopDecision, evaluate, should_reopen
from .user_input import lever_limits
from .watermarks import Watermarks

SCHEMA_VERSION = "1.0"

__all__ = [
    "FINAL_REPORT_SCHEMA_VERSION",
    "SCHEMA_VERSION",
    "STATE_SCHEMA_VERSION",
    "DriftMonitor",
    "EvidenceSchemaError",
    "FileDropAdapter",
    "FinalReportError",
    "Ledger",
    "LedgerError",
    "SourceResult",
    "StageResult",
    "StateSchemaError",
    "StopDecision",
    "Watermarks",
    "analyze_evidence",
    "available",
    "candidate_from_samples",
    "demonstrated_limit",
    "ensemble_update",
    "evaluate",
    "evaluate_constraints",
    "evidence_inventory",
    "final_report_status",
    "finalize_report",
    "identifiability",
    "innovation_gate",
    "lever_limits",
    "make_living",
    "mda_std",
    "noise_std_from_series",
    "promote",
    "register",
    "replenish",
    "resolve",
    "resume",
    "run_backtest",
    "run_cycle",
    "run_loop",
    "should_reopen",
    "solve",
    "sparse_precision",
    "status",
    "tune_drift",
    "value_of_information",
]
