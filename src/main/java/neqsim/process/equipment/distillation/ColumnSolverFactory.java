package neqsim.process.equipment.distillation;

import java.util.UUID;
import neqsim.util.validation.ValidationResult;

/**
 * Factory for the built-in distillation column solver strategies.
 *
 * <p>
 * This class keeps enum dispatch outside {@link DistillationColumn}. The first implementation is a thin adapter layer
 * around the existing numerical methods so that the public behavior remains unchanged while future rigorous solvers can
 * be added as separate strategies.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
final class ColumnSolverFactory {
  /** Direct substitution strategy. */
  private static final ColumnSolver DIRECT = new DirectSubstitutionSolver();
  /** Damped substitution strategy. */
  private static final ColumnSolver DAMPED = new DampedSubstitutionSolver();
  /** Inside-out strategy. */
  private static final ColumnSolver INSIDE_OUT = new InsideOutSolver();
  /** Matrix inside-out strategy. */
  private static final ColumnSolver MATRIX_INSIDE_OUT = new MatrixInsideOutSolver();
  /** Wegstein strategy. */
  private static final ColumnSolver WEGSTEIN = new WegsteinSolver();
  /** Sum-rates strategy. */
  private static final ColumnSolver SUM_RATES = new SumRatesSolver();
  /** Temperature Newton strategy. */
  private static final ColumnSolver NEWTON = new TemperatureNewtonSolver();
  /** Naphtali-Sandholm simultaneous MESH strategy. */
  private static final ColumnSolver NAPHTALI_SANDHOLM = new NaphtaliSandholmColumnSolver();
  /** MESH residual-monitored strategy. */
  private static final ColumnSolver MESH_RESIDUAL = new MeshResidualSolver();
  /** Automatic strategy selector. */
  private static final ColumnSolver AUTO = new AutoSolver();

  /**
   * Whether accelerated solvers (Wegstein, Sum-Rates, Naphtali-Sandholm, MESH residual) should run a
   * damped-substitution validation solve after a successful solve and roll back to the damped result if product splits
   * differ materially. Off by default because the validation solve is typically as expensive as the accelerator itself,
   * halving the wallclock speedup. The accelerators already fall back internally when
   * {@link DistillationColumn#solved()} is not satisfied, so this extra layer is only useful for regression auditing.
   */
  private static volatile boolean verifyAcceleratedResults = false;

  /**
   * Thread-local marker used while AUTO probes candidate solvers. Candidate probes should report their own state
   * without spending another full damped-substitution run inside each rejected candidate; AUTO applies the robust
   * fallback once after ranking the probes.
   */
  private static final ThreadLocal<Boolean> autoCandidateProbeMode = new ThreadLocal<Boolean>() {
    /** {@inheritDoc} */
    @Override
    protected Boolean initialValue() {
      return Boolean.FALSE;
    }
  };

  /** Utility class constructor. */
  private ColumnSolverFactory() {
  }

  /**
   * Enable or disable the damped-substitution verification step run after successful accelerated solves. Disabled by
   * default.
   *
   * @param enabled {@code true} to verify every accelerated result against a damped fallback
   */
  static void setVerifyAcceleratedResults(boolean enabled) {
    verifyAcceleratedResults = enabled;
  }

  /**
   * Check whether accelerated result verification is currently enabled.
   *
   * @return {@code true} if every accelerated solve is verified against a damped solve
   */
  static boolean isVerifyAcceleratedResults() {
    return verifyAcceleratedResults;
  }

  /**
   * Create the strategy for a solver type.
   *
   * @param solverType requested solver type
   * @return solver strategy for the requested type
   */
  static ColumnSolver create(DistillationColumn.SolverType solverType) {
    if (solverType == null) {
      return DIRECT;
    }
    switch (solverType) {
    case AUTO:
      return AUTO;
    case DAMPED_SUBSTITUTION:
      return DAMPED;
    case INSIDE_OUT:
      return INSIDE_OUT;
    case MATRIX_INSIDE_OUT:
      return MATRIX_INSIDE_OUT;
    case WEGSTEIN:
      return WEGSTEIN;
    case SUM_RATES:
      return SUM_RATES;
    case NEWTON:
      return NEWTON;
    case NAPHTALI_SANDHOLM:
      return NAPHTALI_SANDHOLM;
    case MESH_RESIDUAL:
      return MESH_RESIDUAL;
    case DIRECT_SUBSTITUTION:
    default:
      return DIRECT;
    }
  }

  /** Automatic solver selector. */
  private static final class AutoSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      DistillationColumn.SolverType[] candidates = selectCandidateSolvers(column);
      DistillationColumn bestCandidate = null;
      ColumnSolveResult bestResult = null;
      DistillationColumn.SolverType bestSolver = null;
      double bestScore = Double.POSITIVE_INFINITY;
      StringBuilder summary = new StringBuilder();

      ValidationResult feasibility = column.screenSpecificationFeasibility();
      String feasibilityReport = feasibility.getReport();
      column.setLastAutoFeasibilityReport(feasibilityReport);
      column.recordAutoSolverEvent(
          "feasibility pre-screen valid=" + feasibility.isValid() + ", warnings=" + feasibility.hasWarnings());
      appendAutoFeasibilitySummary(summary, feasibility);

      ColumnSolveResult preferredResult = runPreferredReboilerOnlySumRates(column, id, summary, feasibilityReport);
      if (preferredResult != null) {
        return preferredResult;
      }
      preferredResult = runPreferredSimultaneousCorrection(column, id, summary, feasibilityReport);
      if (preferredResult != null) {
        return preferredResult;
      }

      DistillationColumn candidateSource = createAutoCandidate(column);
      if (candidateSource == null) {
        appendAutoCandidateSummary(summary, DistillationColumn.SolverType.DAMPED_SUBSTITUTION, null,
            "pipeline seed copy failed; live damped fallback used");
        return runAutoFallbackOnLiveColumn(column, id, summary);
      }
      candidateSource.setLastAutoFeasibilityReport(feasibilityReport);
      boolean shortcutApplied = shouldUseAutomaticShortcutSeed(column)
          && candidateSource.tryAutomaticShortcutInitialization(summary);
      if (shortcutApplied) {
        column.recordAutoSolverEvent("shortcut seed applied");
        column.setLastInitializationReport(candidateSource.getLastInitializationReport());
      } else if (candidateSource.tryThermodynamicProfileInitialization(summary)) {
        column.recordAutoSolverEvent("thermodynamic profile seed applied");
        column.setLastInitializationReport(candidateSource.getLastInitializationReport());
      } else {
        column.setLastInitializationReport(candidateSource.getLastInitializationReport());
      }
      ColumnSolveResult warmBaseResult = runAutoWarmBase(candidateSource, id, summary);
      column.recordAutoSolverEvent(
          "relaxed base solve solved=" + warmBaseResult.isSolved() + ", used=" + warmBaseResult.getSolverType());
      double warmBaseScore = scoreResult(warmBaseResult, candidateSource);
      if (warmBaseScore < bestScore) {
        bestScore = warmBaseScore;
        bestCandidate = candidateSource;
        bestResult = warmBaseResult;
        bestSolver = warmBaseResult.getSolverType();
      }
      if (shouldAcceptWarmBaseResult(candidateSource, warmBaseResult)) {
        for (DistillationColumn.SolverType skippedSolver : candidates) {
          if (skippedSolver != warmBaseResult.getSolverType()) {
            appendAutoCandidateSummary(summary, skippedSolver, null,
                "probe skipped: warmed base satisfies all active convergence gates");
          }
        }
        column.acceptAutoSolverCandidate(candidateSource, warmBaseResult.getSolverType());
        column.setLastAutoFeasibilityReport(feasibilityReport);
        column.setLastAutoSolverSummary(summary.toString());
        column.recordAutoSolverEvent("selected relaxed base " + warmBaseResult.getSolverType());
        return ColumnSolveResult.from(column, warmBaseResult.getSolverType());
      }

      for (int index = 0; index < candidates.length; index++) {
        DistillationColumn.SolverType candidateSolver = candidates[index];
        DistillationColumn candidate = createAutoCandidate(candidateSource);
        if (candidate == null) {
          appendAutoCandidateSummary(summary, candidateSolver, null,
              "candidate copy failed; live damped fallback used");
          return runAutoFallbackOnLiveColumn(column, id, summary);
        }
        if (candidateSolver == DistillationColumn.SolverType.DAMPED_SUBSTITUTION) {
          appendAutoCandidateSummary(summary, candidateSolver, warmBaseResult,
              "relaxed base reused; duplicate damped probe skipped");
          continue;
        }
        prepareAutoCandidate(candidate, candidateSolver);
        try {
          ColumnSolveResult result = runAutoProbeCandidate(candidate, candidateSolver, id);
          appendAutoCandidateSummary(summary, candidateSolver, result,
              autoProbeNote(candidateSolver, candidate, result));
          double score = scoreResult(result, candidate);
          if (score < bestScore) {
            bestScore = score;
            bestCandidate = candidate;
            bestResult = result;
            bestSolver = result.getSolverType();
          }
          if (isAcceptableAutoCandidate(candidate, result)) {
            column.acceptAutoSolverCandidate(candidate, result.getSolverType());
            column.setLastAutoFeasibilityReport(feasibilityReport);
            column.setLastAutoSolverSummary(summary.toString());
            column.recordAutoSolverEvent("selected " + result.getSolverType());
            return ColumnSolveResult.from(column, result.getSolverType());
          }
        } catch (RuntimeException exception) {
          appendAutoCandidateSummary(summary, candidateSolver, null, "failed: " + exception.getMessage());
          DistillationColumn.logger.debug("AUTO distillation solver candidate {} failed for {}.", candidateSolver,
              column.getName(), exception);
        }
      }

      if (bestCandidate != null && bestResult != null && bestSolver != null
          && isAcceptableAutoCandidate(bestCandidate, bestResult)) {
        column.acceptAutoSolverCandidate(bestCandidate, bestSolver);
        column.setLastAutoFeasibilityReport(feasibilityReport);
        column.setLastAutoSolverSummary(summary.toString());
        column.recordAutoSolverEvent("selected best available " + bestSolver);
        return ColumnSolveResult.from(column, bestResult.getSolverType());
      }
      return runAutoFallbackOnLiveColumn(column, id, summary);
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.AUTO;
    }
  }

  /** Direct substitution adapter. */
  private static final class DirectSubstitutionSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      column.solveDirectSubstitution(id);
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.DIRECT_SUBSTITUTION;
    }
  }

  /** Damped substitution adapter. */
  private static final class DampedSubstitutionSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      column.solveDampedSubstitution(id);
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.DAMPED_SUBSTITUTION;
    }
  }

  /** Inside-out adapter. */
  private static final class InsideOutSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      boolean fallbackApplied = false;
      try {
        column.solveInsideOut(id);
      } catch (RuntimeException exception) {
        if (isAutoCandidateProbeMode()) {
          throw exception;
        }
        applyDampedFallback(column, null, id, "Inside-out failed", exception);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && column.wasFeedFlashFallbackApplied()) {
        applyDampedFallback(column, null, id, "Inside-out required guarded feed-flash product fallback", null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !column.solved()) {
        applyDampedFallback(column, null, id, "Inside-out did not satisfy convergence criteria", null);
      }
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.INSIDE_OUT;
    }
  }

  /** Matrix inside-out adapter. */
  private static final class MatrixInsideOutSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      boolean fallbackApplied = false;
      try {
        column.solveMatrixInsideOut(id);
      } catch (RuntimeException exception) {
        if (isAutoCandidateProbeMode()) {
          throw exception;
        }
        applyDampedFallback(column, null, id, "Matrix inside-out failed", exception);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && column.wasFeedFlashFallbackApplied()) {
        applyDampedFallback(column, null, id, "Matrix inside-out required guarded feed-flash product fallback", null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !column.solved()) {
        applyDampedFallback(column, null, id, "Matrix inside-out did not satisfy convergence criteria", null);
      }
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.MATRIX_INSIDE_OUT;
    }
  }

  /** Wegstein adapter. */
  private static final class WegsteinSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      DistillationColumn fallbackCandidate = shouldPrepareAcceleratedFallback() ? createDampedFallbackCandidate(column)
          : null;
      boolean fallbackApplied = false;
      try {
        column.solveWegstein(id);
      } catch (RuntimeException exception) {
        if (isAutoCandidateProbeMode()) {
          throw exception;
        }
        applyDampedFallback(column, fallbackCandidate, id, "Wegstein failed", exception);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && column.wasFeedFlashFallbackApplied()) {
        applyDampedFallback(column, fallbackCandidate, id, "Wegstein required guarded feed-flash product fallback",
            null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !column.solved()) {
        applyDampedFallback(column, fallbackCandidate, id, "Wegstein did not satisfy convergence criteria", null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && verifyAcceleratedResults) {
        validateAcceleratedProductSplit(column, fallbackCandidate, id, "Wegstein");
      }
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.WEGSTEIN;
    }
  }

  /** Sum-rates adapter. */
  private static final class SumRatesSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      DistillationColumn fallbackCandidate = shouldPrepareAcceleratedFallback() ? createDampedFallbackCandidate(column)
          : null;
      boolean fallbackApplied = false;
      try {
        column.solveSumRates(id);
      } catch (RuntimeException exception) {
        if (isAutoCandidateProbeMode()) {
          throw exception;
        }
        applyDampedFallback(column, fallbackCandidate, id, "Sum-rates failed", exception);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && column.wasFeedFlashFallbackApplied()) {
        applyDampedFallback(column, fallbackCandidate, id, "Sum-rates required guarded feed-flash product fallback",
            null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !column.solved()) {
        applyDampedFallback(column, fallbackCandidate, id, "Sum-rates did not satisfy convergence criteria", null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && verifyAcceleratedResults) {
        validateAcceleratedProductSplit(column, fallbackCandidate, id, "Sum-rates");
      }
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.SUM_RATES;
    }
  }

  /** Temperature-Newton adapter. */
  private static final class TemperatureNewtonSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      boolean fallbackApplied = false;
      try {
        column.solveNewton(id);
      } catch (RuntimeException exception) {
        if (isAutoCandidateProbeMode()) {
          throw exception;
        }
        applyDampedFallback(column, null, id, "Newton failed", exception);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && column.wasFeedFlashFallbackApplied()) {
        applyDampedFallback(column, null, id, "Newton required guarded feed-flash product fallback", null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !column.solved()) {
        applyDampedFallback(column, null, id, "Newton did not satisfy convergence criteria", null);
      }
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.NEWTON;
    }

  }

  /** Naphtali-Sandholm simultaneous MESH adapter. */
  private static final class NaphtaliSandholmColumnSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      // createDampedFallbackCandidate is a full serialization deep copy of every tray fluid. Skip
      // it when the exact warm-state cache is going to answer this call: the reuse path performs no
      // solver work, so neither the warm-start validation candidate nor the fallback candidate can
      // ever be consumed, and copying the column would dominate the cost of the whole invocation.
      boolean exactReuseExpected = !isAutoCandidateProbeMode() && column.willReuseNaphtaliSandholmWarmState();
      DistillationColumn warmStartCandidate = isAutoCandidateProbeMode() || exactReuseExpected ? null
          : createDampedFallbackCandidate(column);
      // The same untouched copy guards both validation and coordinated fallback. A rejected
      // simultaneous solve may have mutated live trays and product caches, so starting damped
      // substitution from the live column can duplicate retained feed inventory.
      DistillationColumn fallbackCandidate = warmStartCandidate;
      boolean accepted = false;
      boolean fallbackApplied = false;
      try {
        accepted = column.solveNaphtaliSandholm(id);
      } catch (RuntimeException exception) {
        if (isAutoCandidateProbeMode()) {
          throw exception;
        }
        applyDampedFallback(column, fallbackCandidate, id, "Naphtali-Sandholm failed", exception);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && column.wasFeedFlashFallbackApplied()) {
        applyDampedFallback(column, fallbackCandidate, id,
            "Naphtali-Sandholm required guarded feed-flash product fallback", null);
        fallbackApplied = true;
      }
      // Preserve the established no-side-draw direct-acceptance contract unless the applied
      // products specifically miss the active mass-balance gate.
      boolean massBalanceGateFailed = !Double.isFinite(column.getLastMassResidual())
          || column.getLastMassResidual() > column.getMassBalanceTolerance();
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !column.solved() && (!accepted || massBalanceGateFailed)) {
        applyDampedFallback(column, fallbackCandidate, id, "Naphtali-Sandholm did not satisfy convergence criteria",
            null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && accepted && !isAutoCandidateProbeMode() && column.getLastIterationCount() <= 0
          && !column.wasNaphtaliSandholmWarmStateReused() && !column.wasSequentialWarmStateReused()
          && validateNaphtaliWarmStartProductSplit(column, warmStartCandidate, id)) {
        fallbackApplied = true;
      }
      if (!fallbackApplied && verifyAcceleratedResults) {
        validateAcceleratedProductSplit(column, fallbackCandidate, id, "Naphtali-Sandholm");
      }
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.NAPHTALI_SANDHOLM;
    }
  }

  /** MESH residual-monitored adapter. */
  private static final class MeshResidualSolver implements ColumnSolver {
    /** {@inheritDoc} */
    @Override
    public ColumnSolveResult solve(DistillationColumn column, UUID id) {
      column.markSolverTypeUsed(getSolverType());
      boolean explicitMeshResidual = column.getSolverType() == getSolverType() && !isAutoCandidateProbeMode();
      DistillationColumn fallbackCandidate = shouldPrepareAcceleratedFallback() && !explicitMeshResidual
          ? createDampedFallbackCandidate(column)
          : null;
      boolean fallbackApplied = false;
      try {
        column.solveMeshResidual(id);
      } catch (RuntimeException exception) {
        if (isAutoCandidateProbeMode() || explicitMeshResidual) {
          throw exception;
        }
        applyDampedFallback(column, fallbackCandidate, id, "MESH residual solve failed", exception);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !explicitMeshResidual
          && column.wasFeedFlashFallbackApplied()) {
        applyDampedFallback(column, fallbackCandidate, id,
            "MESH residual solve required guarded feed-flash product fallback", null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && !isAutoCandidateProbeMode() && !explicitMeshResidual && !column.solved()) {
        applyDampedFallback(column, fallbackCandidate, id, "MESH residual solve did not satisfy convergence criteria",
            null);
        fallbackApplied = true;
      }
      if (!fallbackApplied && verifyAcceleratedResults) {
        validateAcceleratedProductSplit(column, fallbackCandidate, id, "MESH residual");
      }
      return ColumnSolveResult.from(column, column.getLastSolverTypeUsed());
    }

    /** {@inheritDoc} */
    @Override
    public DistillationColumn.SolverType getSolverType() {
      return DistillationColumn.SolverType.MESH_RESIDUAL;
    }
  }

  /**
   * Create a clean damped-substitution fallback candidate before an accelerator changes tray state.
   *
   * @param column column to copy
   * @return copied column, or {@code null} if the copy fails
   */
  private static DistillationColumn createDampedFallbackCandidate(DistillationColumn column) {
    try {
      return (DistillationColumn) column.copy();
    } catch (RuntimeException exception) {
      return null;
    } catch (StackOverflowError error) {
      return null;
    }
  }

  /**
   * Create a candidate copy for the automatic selector.
   *
   * @param column source column
   * @return copied column, or {@code null} if copying is unavailable
   */
  private static DistillationColumn createAutoCandidate(DistillationColumn column) {
    return createDampedFallbackCandidate(column);
  }

  /**
   * Prepare an automatic-solver candidate with robust defaults.
   *
   * @param candidate candidate column copy to prepare
   * @param candidateSolver solver to apply to the candidate
   */
  private static void prepareAutoCandidate(DistillationColumn candidate,
      DistillationColumn.SolverType candidateSolver) {
    candidate.setSolverType(candidateSolver);
    candidate.setDoInitializion(true);
  }

  /**
   * Select candidate solvers for automatic mode.
   *
   * @param column column being solved
   * @return ordered candidate solver types, excluding {@link DistillationColumn.SolverType#AUTO}
   */
  private static DistillationColumn.SolverType[] selectCandidateSolvers(DistillationColumn column) {
    if (column.isReactive()) {
      return new DistillationColumn.SolverType[] {DistillationColumn.SolverType.NAPHTALI_SANDHOLM,
          DistillationColumn.SolverType.MESH_RESIDUAL, DistillationColumn.SolverType.DAMPED_SUBSTITUTION};
    }
    if (hasAdjustableProductSpecification(column)) {
      if (column.numberOfTrays >= 12) {
        return new DistillationColumn.SolverType[] {DistillationColumn.SolverType.MATRIX_INSIDE_OUT,
            DistillationColumn.SolverType.NAPHTALI_SANDHOLM, DistillationColumn.SolverType.MESH_RESIDUAL,
            DistillationColumn.SolverType.DAMPED_SUBSTITUTION};
      }
      return new DistillationColumn.SolverType[] {DistillationColumn.SolverType.INSIDE_OUT,
          DistillationColumn.SolverType.NAPHTALI_SANDHOLM, DistillationColumn.SolverType.MESH_RESIDUAL,
          DistillationColumn.SolverType.DAMPED_SUBSTITUTION};
    }
    if (column.hasCondenser && column.hasReboiler) {
      if (column.numberOfTrays >= 12) {
        return new DistillationColumn.SolverType[] {DistillationColumn.SolverType.MATRIX_INSIDE_OUT,
            DistillationColumn.SolverType.INSIDE_OUT, DistillationColumn.SolverType.MESH_RESIDUAL,
            DistillationColumn.SolverType.DAMPED_SUBSTITUTION};
      }
      if (column.numberOfTrays >= 6) {
        return new DistillationColumn.SolverType[] {DistillationColumn.SolverType.INSIDE_OUT,
            DistillationColumn.SolverType.MESH_RESIDUAL, DistillationColumn.SolverType.DAMPED_SUBSTITUTION};
      }
    }
    if (!column.hasCondenser || !column.hasReboiler) {
      return new DistillationColumn.SolverType[] {DistillationColumn.SolverType.DAMPED_SUBSTITUTION,
          DistillationColumn.SolverType.SUM_RATES, DistillationColumn.SolverType.DIRECT_SUBSTITUTION};
    }
    return new DistillationColumn.SolverType[] {DistillationColumn.SolverType.DAMPED_SUBSTITUTION,
        DistillationColumn.SolverType.DIRECT_SUBSTITUTION};
  }

  /**
   * Run native sum-rates before the relaxed damped base for a fixed-specification reboiler-only column.
   *
   * <p>
   * A reboiler-only stripper is the native sum-rates use case. Paying first for a complete damped solve removes most of
   * the accelerator's cold-run benefit. The terminal product canonicalization in {@link DistillationColumn} gives the
   * sequential solvers the same trace-phase definition, so a rigorously converged sum-rates candidate can be accepted
   * directly. Any failure falls through to the unchanged damped/probe ladder.
   * </p>
   *
   * @param column live AUTO column
   * @param id calculation identifier
   * @param summary automatic solver summary builder
   * @param feasibilityReport feasibility report already produced for the live column
   * @return accepted sum-rates result, or {@code null} when AUTO should use the robust base ladder
   */
  private static ColumnSolveResult runPreferredReboilerOnlySumRates(DistillationColumn column, UUID id,
      StringBuilder summary, String feasibilityReport) {
    if (!column.hasReboiler || column.hasCondenser || column.isReactive()
        || hasAdjustableProductSpecification(column)) {
      return null;
    }

    DistillationColumn candidate = createAutoCandidate(column);
    if (candidate == null) {
      appendAutoCandidateSummary(summary, DistillationColumn.SolverType.SUM_RATES, null,
          "preferred candidate copy failed; robust base ladder retained");
      return null;
    }
    candidate.setLastAutoFeasibilityReport(feasibilityReport);
    if (candidate.tryThermodynamicProfileInitialization(summary)) {
      column.recordAutoSolverEvent("thermodynamic profile seed applied to preferred sum-rates candidate");
      column.setLastInitializationReport(candidate.getLastInitializationReport());
    } else {
      column.setLastInitializationReport(candidate.getLastInitializationReport());
    }
    prepareAutoCandidate(candidate, DistillationColumn.SolverType.SUM_RATES);
    try {
      ColumnSolveResult result = runAutoProbeCandidate(candidate, DistillationColumn.SolverType.SUM_RATES, id);
      appendAutoCandidateSummary(summary, DistillationColumn.SolverType.SUM_RATES, result,
          autoProbeNote(DistillationColumn.SolverType.SUM_RATES, candidate, result));
      if (!isAcceptableAutoCandidate(candidate, result)) {
        return null;
      }
      column.acceptAutoSolverCandidate(candidate, result.getSolverType());
      column.setLastAutoFeasibilityReport(feasibilityReport);
      column.setLastAutoSolverSummary(summary.toString());
      column.recordAutoSolverEvent("selected preferred " + result.getSolverType());
      return ColumnSolveResult.from(column, result.getSolverType());
    } catch (RuntimeException exception) {
      appendAutoCandidateSummary(summary, DistillationColumn.SolverType.SUM_RATES, null,
          "preferred candidate failed: " + exception.getMessage());
      DistillationColumn.logger.debug("Preferred reboiler-only SUM_RATES candidate failed for {}.", column.getName(),
          exception);
      return null;
    }
  }

  /**
   * Try the residual-driven solvers before the sequential AUTO ladder.
   *
   * <p>
   * For a column with a condenser, a reboiler and ideal stages the Naphtali-Sandholm solver with its analytic Jacobian
   * converges the full MESH system in a fraction of the time of the relaxed sequential base solve. When it does not
   * converge, the residual-gated inside-out solver is tried next, because the ladder would otherwise spend several
   * damped and inside-out probes before reaching it. Each candidate is a copy, runs without its own damped fallback,
   * and is accepted only when the requested solver itself finished with
   * {@link DistillationColumn.SolveStatus#RIGOROUS_CONVERGED}. Any other outcome leaves the live column untouched and
   * continues with the unchanged ladder.
   * </p>
   *
   * @param column live AUTO column
   * @param id calculation identifier
   * @param summary automatic solver summary builder
   * @param feasibilityReport feasibility report already produced for the live column
   * @return accepted residual-driven result, or {@code null} when AUTO should use the base ladder
   */
  private static ColumnSolveResult runPreferredSimultaneousCorrection(DistillationColumn column, UUID id,
      StringBuilder summary, String feasibilityReport) {
    if (!column.isPreferredSimultaneousCorrectionCandidate() || hasAdjustableProductSpecification(column)) {
      return null;
    }
    boolean meshFirst = column.prefersPreviousAutoMeshSolver();
    ColumnSolveResult result = runPreferredRigorousCandidate(column, id, summary, feasibilityReport,
        meshFirst ? DistillationColumn.SolverType.MESH_RESIDUAL : DistillationColumn.SolverType.NAPHTALI_SANDHOLM);
    if (result == null) {
      result = runPreferredRigorousCandidate(column, id, summary, feasibilityReport,
          meshFirst ? DistillationColumn.SolverType.NAPHTALI_SANDHOLM : DistillationColumn.SolverType.MESH_RESIDUAL);
    }
    return result;
  }

  /**
   * Probe one residual-driven solver on a copy and accept it only when it converged rigorously by itself.
   *
   * @param column live AUTO column
   * @param id calculation identifier
   * @param summary automatic solver summary builder
   * @param feasibilityReport feasibility report already produced for the live column
   * @param solverType residual-driven solver to probe
   * @return accepted result, or {@code null} when the candidate was rejected or failed
   */
  private static ColumnSolveResult runPreferredRigorousCandidate(DistillationColumn column, UUID id,
      StringBuilder summary, String feasibilityReport, DistillationColumn.SolverType solverType) {
    DistillationColumn candidate = createAutoCandidate(column);
    if (candidate == null) {
      appendAutoCandidateSummary(summary, solverType, null,
          "preferred candidate copy failed; robust base ladder retained");
      return null;
    }
    candidate.setLastAutoFeasibilityReport(feasibilityReport);
    prepareAutoCandidate(candidate, solverType);
    try {
      ColumnSolveResult result = runAutoProbeCandidate(candidate, solverType, id);
      appendAutoCandidateSummary(summary, solverType, result, autoProbeNote(solverType, candidate, result));
      if (!isAcceptableAutoCandidate(candidate, result) || result.getSolverType() != solverType
          || candidate.getLastSolveStatus() != DistillationColumn.SolveStatus.RIGOROUS_CONVERGED) {
        return null;
      }
      column.acceptPreferredAutoResidualCandidate(candidate, result.getSolverType());
      column.setLastAutoFeasibilityReport(feasibilityReport);
      column.setLastAutoSolverSummary(summary.toString());
      column.recordAutoSolverEvent("selected preferred " + result.getSolverType());
      return ColumnSolveResult.from(column, result.getSolverType());
    } catch (RuntimeException exception) {
      appendAutoCandidateSummary(summary, solverType, null, "preferred candidate failed: " + exception.getMessage());
      DistillationColumn.logger.debug("Preferred {} candidate failed for {}.", solverType, column.getName(), exception);
      return null;
    }
  }

  /**
   * Check whether the column has a product specification that benefits from continuation.
   *
   * @param column column to inspect
   * @return {@code true} when a purity, recovery, or product-flow specification is active
   */
  private static boolean hasAdjustableProductSpecification(DistillationColumn column) {
    return isAdjustableProductSpecification(column.getTopSpecification())
        || isAdjustableProductSpecification(column.getBottomSpecification());
  }

  /**
   * Check whether AUTO should pay for a shortcut-column rebuild before probing candidates.
   *
   * <p>
   * Fenske-Underwood-Gilliland seeding is valuable for product-specification continuation and larger full
   * fractionators, but small fixed-specification regression columns are usually solved faster from a
   * temperature-profile seed.
   * </p>
   *
   * @param column column being solved
   * @return {@code true} when shortcut initialization is expected to help
   */
  private static boolean shouldUseAutomaticShortcutSeed(DistillationColumn column) {
    if (hasAdjustableProductSpecification(column)) {
      return true;
    }
    return column.hasCondenser && column.hasReboiler && column.numberOfTrays > 8;
  }

  /**
   * Check whether one specification is adjusted through the outer temperature loop.
   *
   * @param specification specification to inspect
   * @return {@code true} for purity, recovery, or product-flow specifications
   */
  private static boolean isAdjustableProductSpecification(ColumnSpecification specification) {
    if (specification == null) {
      return false;
    }
    return specification.getType() != ColumnSpecification.SpecificationType.REFLUX_RATIO
        && specification.getType() != ColumnSpecification.SpecificationType.DUTY;
  }

  /**
   * Run the relaxed base stage used by automatic solver mode.
   *
   * @param candidateSource candidate source column to warm start
   * @param id calculation identifier
   * @param summary automatic solver summary builder
   * @return solve result from the relaxed base stage
   */
  private static ColumnSolveResult runAutoWarmBase(DistillationColumn candidateSource, UUID id, StringBuilder summary) {
    prepareAutoCandidate(candidateSource, DistillationColumn.SolverType.DAMPED_SUBSTITUTION);
    try {
      ColumnSolveResult result = DAMPED.solve(candidateSource, id);
      appendAutoCandidateSummary(summary, DistillationColumn.SolverType.DAMPED_SUBSTITUTION, result,
          "relaxed base solve");
      return result;
    } catch (RuntimeException exception) {
      appendAutoCandidateSummary(summary, DistillationColumn.SolverType.DAMPED_SUBSTITUTION, null,
          "relaxed base solve failed: " + exception.getMessage());
      DistillationColumn.logger.debug("AUTO relaxed base solve failed for {}.", candidateSource.getName(), exception);
      return ColumnSolveResult.from(candidateSource, DistillationColumn.SolverType.DAMPED_SUBSTITUTION);
    }
  }

  /**
   * Run one AUTO candidate probe without allowing the candidate wrapper to perform its own damped fallback solve.
   *
   * @param candidate candidate column copy
   * @param candidateSolver solver to probe
   * @param id calculation identifier
   * @return result reported by the probed solver before AUTO-level fallback
   */
  private static ColumnSolveResult runAutoProbeCandidate(DistillationColumn candidate,
      DistillationColumn.SolverType candidateSolver, UUID id) {
    Boolean previousMode = autoCandidateProbeMode.get();
    autoCandidateProbeMode.set(Boolean.TRUE);
    try {
      return ColumnSolverFactory.create(candidateSolver).solve(candidate, id);
    } finally {
      autoCandidateProbeMode.set(previousMode);
    }
  }

  /**
   * Check whether the current strategy call is an AUTO probe.
   *
   * @return {@code true} when damped fallback work should be deferred to AUTO
   */
  private static boolean isAutoCandidateProbeMode() {
    return autoCandidateProbeMode.get().booleanValue();
  }

  /**
   * Check whether an accelerator should prepare a damped validation/fallback copy.
   *
   * @return {@code true} when accelerated-result verification is enabled outside AUTO probing
   */
  private static boolean shouldPrepareAcceleratedFallback() {
    return verifyAcceleratedResults && !isAutoCandidateProbeMode();
  }

  /**
   * Build an explanatory note for an AUTO candidate probe.
   *
   * @param candidateSolver solver type being probed
   * @param candidate candidate column after the probe
   * @param result probe result
   * @return note for the AUTO summary, or {@code null} when no note is needed
   */
  private static String autoProbeNote(DistillationColumn.SolverType candidateSolver, DistillationColumn candidate,
      ColumnSolveResult result) {
    if (candidate.wasFeedFlashFallbackApplied()) {
      return "damped fallback deferred; candidate used guarded feed-flash products";
    }
    if (!result.isSolved()) {
      return "damped fallback deferred; candidate did not satisfy convergence criteria";
    }
    if (result.getSolverType() != candidateSolver
        && result.getSolverType() == DistillationColumn.SolverType.DAMPED_SUBSTITUTION) {
      return "damped fallback deferred; candidate reported guarded damped result";
    }
    return null;
  }

  /**
   * Check whether an AUTO candidate can be accepted without running the live fallback.
   *
   * @param candidate candidate column after the probe
   * @param result probe result
   * @return {@code true} when the candidate is solved and did not rely on fallback products
   */
  private static boolean isAcceptableAutoCandidate(DistillationColumn candidate, ColumnSolveResult result) {
    return result != null && result.isSolved() && !candidate.wasFeedFlashFallbackApplied();
  }

  /**
   * Check whether AUTO can stop after the relaxed base solve.
   *
   * <p>
   * A warmed result that satisfies every active convergence gate is already a qualified candidate, including at an
   * adjustable-specification continuation stage or in a larger column. Repeating other solvers cannot improve that
   * acceptance decision. A failed or fallback-only base still proceeds through the complete candidate ladder, and the
   * outer specification continuation retains all of its stages.
   * </p>
   *
   * @param candidate warmed candidate source
   * @param result warmed base result
   * @return {@code true} when the warmed base solve is a sufficient AUTO result
   */
  private static boolean shouldAcceptWarmBaseResult(DistillationColumn candidate, ColumnSolveResult result) {
    return isAcceptableAutoCandidate(candidate, result) && candidate.solved();
  }

  /**
   * Append feasibility pre-screen status to the automatic solver trace.
   *
   * @param summary summary builder receiving a one-line status
   * @param feasibility feasibility validation result
   */
  private static void appendAutoFeasibilitySummary(StringBuilder summary, ValidationResult feasibility) {
    if (summary.length() > 0) {
      summary.append("\n");
    }
    summary.append("    - FEASIBILITY_SCREEN: valid=").append(feasibility.isValid()).append(", warnings=")
        .append(feasibility.hasWarnings()).append(", issues=").append(feasibility.getIssues().size());
  }

  /**
   * Run the robust fallback directly on the live column when trial copies are unavailable.
   *
   * @param column live column
   * @param id calculation identifier
   * @param summary automatic solver summary builder
   * @return solve result from the fallback solver
   */
  private static ColumnSolveResult runAutoFallbackOnLiveColumn(DistillationColumn column, UUID id,
      StringBuilder summary) {
    ColumnSolveResult result = DAMPED.solve(column, id);
    appendAutoCandidateSummary(summary, DistillationColumn.SolverType.DAMPED_SUBSTITUTION, result, "live fallback");
    column.setLastAutoSolverSummary(summary.toString());
    column.recordAutoSolverEvent("selected live damped fallback");
    return ColumnSolveResult.from(column, result.getSolverType());
  }

  /**
   * Append one candidate attempt to the automatic solver trace.
   *
   * @param summary summary builder to append to
   * @param candidateSolver solver requested for the candidate
   * @param result candidate result, or {@code null} when no result is available
   * @param note optional explanatory note
   */
  private static void appendAutoCandidateSummary(StringBuilder summary, DistillationColumn.SolverType candidateSolver,
      ColumnSolveResult result, String note) {
    if (summary.length() > 0) {
      summary.append("\n");
    }
    summary.append("    - ").append(candidateSolver).append(": ");
    if (result == null) {
      summary.append(note == null ? "no result" : note);
      return;
    }
    summary.append("solved=").append(result.isSolved()).append(", used=").append(result.getSolverType())
        .append(", iterations=").append(result.getIterationCount()).append(", time=")
        .append(result.getSolveTimeSeconds()).append(" s, tempResidual=").append(result.getTemperatureResidual())
        .append(", massResidual=").append(result.getMassResidual()).append(", meshResidual=")
        .append(result.getMeshResidualNorm());
    if (note != null && !note.trim().isEmpty()) {
      summary.append(", note=").append(note);
    }
  }

  /**
   * Score a candidate result for best-effort automatic fallback.
   *
   * @param result candidate result
   * @param candidate candidate column, or {@code null} if only the result is available
   * @return finite scalar score where lower is better
   */
  private static double scoreResult(ColumnSolveResult result, DistillationColumn candidate) {
    // A simultaneous-correction solver reports NaN for the successive-substitution temperature
    // residual because it never performs a tray sweep. That is a "not applicable", not a diverged
    // residual, so it must not draw the 1e9 non-finite penalty and rank the candidate last.
    double score = optionalResidualScore(result.getTemperatureResidual()) + residualScore(result.getMassResidual())
        + optionalResidualScore(result.getEnergyResidual()) + residualScore(result.getProductDrawResidualNorm());
    if (Double.isFinite(result.getMeshResidualNorm())) {
      score += residualScore(result.getMeshResidualNorm());
    }
    if (!result.isSolved()) {
      score += 1.0e6;
    }
    if (candidate != null && candidate.wasFeedFlashFallbackApplied()) {
      score += 5.0e5;
    }
    return score;
  }

  /**
   * Convert a residual to a finite scoring contribution.
   *
   * @param residual candidate residual value
   * @return finite non-negative residual score
   */
  private static double residualScore(double residual) {
    if (!Double.isFinite(residual)) {
      return 1.0e9;
    }
    return Math.abs(residual);
  }

  /**
   * Convert a residual that a solver may legitimately not produce into a scoring contribution.
   *
   * <p>
   * {@code Double.NaN} means "this solver has no such residual" and contributes nothing, while an infinite value is a
   * diverged residual and keeps the full penalty.
   * </p>
   *
   * @param residual candidate residual value, possibly {@code Double.NaN}
   * @return finite non-negative residual score
   */
  private static double optionalResidualScore(double residual) {
    if (Double.isNaN(residual)) {
      return 0.0;
    }
    return residualScore(residual);
  }

  /**
   * Apply damped substitution from a clean candidate when an accelerator is rejected.
   *
   * @param column live column to update
   * @param fallbackCandidate clean fallback candidate, or {@code null} if unavailable
   * @param id calculation identifier
   * @param reason rejection reason
   * @param exception optional accelerator exception
   */
  private static void applyDampedFallback(DistillationColumn column, DistillationColumn fallbackCandidate, UUID id,
      String reason, RuntimeException exception) {
    if (fallbackCandidate != null) {
      try {
        fallbackCandidate.setDoInitializion(true);
        fallbackCandidate.markSolverTypeUsed(DistillationColumn.SolverType.DAMPED_SUBSTITUTION);
        fallbackCandidate.solveDampedSubstitution(id);
        column.acceptDampedFallbackCandidate(fallbackCandidate, reason);
        return;
      } catch (RuntimeException fallbackException) {
        column.solveDampedFallbackAfterAcceleratorFailure(id, fallbackException);
        return;
      }
    }
    if (exception != null) {
      column.solveDampedFallbackAfterAcceleratorFailure(id, exception);
    } else {
      column.solveDampedFallbackAfterRejectedAccelerator(id, reason);
    }
  }

  /**
   * Validate an accelerator result against a damped-substitution candidate.
   *
   * @param column accelerated result
   * @param fallbackCandidate clean damped candidate, or {@code null} if unavailable
   * @param id calculation identifier
   * @param solverName name of the accelerator being validated
   */
  private static void validateAcceleratedProductSplit(DistillationColumn column, DistillationColumn fallbackCandidate,
      UUID id, String solverName) {
    if (fallbackCandidate == null) {
      return;
    }
    try {
      fallbackCandidate.setDoInitializion(true);
      fallbackCandidate.markSolverTypeUsed(DistillationColumn.SolverType.DAMPED_SUBSTITUTION);
      fallbackCandidate.solveDampedSubstitution(id);
    } catch (RuntimeException exception) {
      return;
    }
    if (productSplitDiffers(column, fallbackCandidate)) {
      column.acceptDampedFallbackCandidate(fallbackCandidate,
          solverName + " product split differs from damped substitution validation candidate");
    }
  }

  /**
   * Keep the residual-monitored warm start when an initializer-only Naphtali-Sandholm candidate produces a materially
   * different product split.
   *
   * @param column live column containing the Naphtali-Sandholm candidate result
   * @param warmStartCandidate clean candidate used to compute the guarded warm-start state
   * @param id calculation identifier
   * @return {@code true} when the warm-start candidate was accepted on the live column
   */
  private static boolean validateNaphtaliWarmStartProductSplit(DistillationColumn column,
      DistillationColumn warmStartCandidate, UUID id) {
    if (warmStartCandidate == null) {
      return false;
    }
    try {
      warmStartCandidate.setDoInitializion(true);
      warmStartCandidate.setSolverType(DistillationColumn.SolverType.MESH_RESIDUAL);
      warmStartCandidate.markSolverTypeUsed(DistillationColumn.SolverType.MESH_RESIDUAL);
      warmStartCandidate.solveMeshResidual(id);
    } catch (RuntimeException exception) {
      return false;
    }
    if (!warmStartCandidate.solved() || warmStartCandidate.wasFeedFlashFallbackApplied()) {
      return false;
    }
    if (!productSplitDiffers(column, warmStartCandidate)) {
      return false;
    }
    column.acceptNaphtaliWarmStartCandidate(warmStartCandidate,
        "Naphtali-Sandholm initializer-only candidate was rejected because its product split "
            + "differs from the residual-monitored warm start");
    return true;
  }

  /**
   * Check whether two solved columns expose materially different product splits.
   *
   * @param accelerated accelerated result
   * @param reference reference damped-substitution result
   * @return {@code true} when gas or liquid product flows differ beyond tolerance
   */
  private static boolean productSplitDiffers(DistillationColumn accelerated, DistillationColumn reference) {
    double acceleratedGas = accelerated.getGasOutStream().getFlowRate("kg/hr");
    double referenceGas = reference.getGasOutStream().getFlowRate("kg/hr");
    double acceleratedLiquid = accelerated.getLiquidOutStream().getFlowRate("kg/hr");
    double referenceLiquid = reference.getLiquidOutStream().getFlowRate("kg/hr");
    return differsByMoreThanProductTolerance(acceleratedGas, referenceGas)
        || differsByMoreThanProductTolerance(acceleratedLiquid, referenceLiquid);
  }

  /**
   * Compare two product flow values with a relative tolerance.
   *
   * @param actual accelerated value
   * @param reference reference value
   * @return {@code true} when the values differ materially
   */
  private static boolean differsByMoreThanProductTolerance(double actual, double reference) {
    if (!Double.isFinite(actual) || !Double.isFinite(reference)) {
      return true;
    }
    double tolerance = Math.max(1.0e-8, Math.abs(reference) * 2.0e-2);
    return Math.abs(actual - reference) > tolerance;
  }
}
