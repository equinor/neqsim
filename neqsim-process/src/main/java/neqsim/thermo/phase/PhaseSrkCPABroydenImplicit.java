package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Broyden quasi-Newton implicit CPA phase solver.
 *
 * <p>
 * Improves on the fully implicit coupled Newton-Raphson approach of Igben et al. (2026) by using Broyden's rank-1
 * update of the inverse Jacobian after initial full Newton steps, reducing per-iteration cost from O(n_s^3) to O(n_s^2)
 * while maintaining superlinear convergence.
 * </p>
 *
 * <p>
 * References:
 * </p>
 * <ul>
 * <li>C.G. Broyden, A class of methods for solving nonlinear simultaneous equations, Math. Comput. 19 (1965)
 * 577-593.</li>
 * <li>O.N. Igben et al., Fully implicit algorithm for CPA EOS, Fluid Phase Equilib. 608 (2026) 114734.</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PhaseSrkCPABroydenImplicit extends PhaseSrkCPAs {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1001;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PhaseSrkCPABroydenImplicit.class);

  /** Maximum relative step size per iteration. */
  private static final double MAX_REL_STEP = 0.5;

  // --- Profiling counters ---
  /** Total molarVolume calls. */
  private static volatile long callCount = 0;
  /** Total iterations across all calls. */
  private static volatile long totalIters = 0;
  /** Total Jacobian evaluations (full Newton steps). */
  private static volatile long jacobianEvals = 0;
  /** Total Broyden updates (quasi-Newton steps). */
  private static volatile long broydenUpdates = 0;
  /** Total fallbacks to nested solver. */
  private static volatile long fallbackCount = 0;

  /** Owned full-space site workspace. */
  private transient CpaSiteSpace siteSpace;
  /** Owned coupled Newton/Broyden solver workspace. */
  private transient CpaCoupledVolumeSolver coupledSolver;

  /**
   * Reset profiling counters.
   */
  public static void resetProfileCounters() {
    callCount = 0;
    totalIters = 0;
    jacobianEvals = 0;
    broydenUpdates = 0;
    fallbackCount = 0;
  }

  /**
   * Get profiling summary string.
   *
   * @return a summary of profiling data
   */
  public static String getProfileSummary() {
    double avgIters = callCount > 0 ? (double) totalIters / callCount : 0;
    double broydenFrac = (jacobianEvals + broydenUpdates) > 0
        ? (double) broydenUpdates / (jacobianEvals + broydenUpdates) * 100
        : 0;
    return String.format("Calls=%d  AvgIters=%.1f  JacobianEvals=%d  BroydenUpdates=%d (%.0f%%)  Fallbacks=%d",
        callCount, avgIters, jacobianEvals, broydenUpdates, broydenFrac, fallbackCount);
  }

  /**
   * Constructor for PhaseSrkCPABroydenImplicit.
   */
  public PhaseSrkCPABroydenImplicit() {
    thermoPropertyModelName = "SRK-CPA-EoS-BroydenImplicit";
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSrkCPABroydenImplicit clone() {
    PhaseSrkCPABroydenImplicit clonedPhase = null;
    try {
      clonedPhase = (PhaseSrkCPABroydenImplicit) super.clone();
      clonedPhase.siteSpace = null;
      clonedPhase.coupledSolver = null;
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSrkCPABroydenImplicit", ex);
    }
    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, moles, molesInPhase, compNumber);
    if (siteSpace != null) {
      siteSpace.invalidate();
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Broyden quasi-Newton implicit molar volume calculation on the coupled (n_s+1)-dimensional system.
   * </p>
   */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    int ns = getTotalNumberOfAccociationSites();
    if (ns == 0 || pt == PhaseType.GAS) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    callCount++;

    double bTemp = getB();
    if (bTemp <= 0) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    calcDelta();
    CpaSiteSpace space = siteSpace();
    space.prepareFull(this, ns);

    CpaCoupledVolumeSolver solver = coupledSolver();
    boolean converged = solver.solve(this, space, pressure, temperature, bTemp, pt, CpaCoupledVolumeSolver.Mode.BROYDEN,
        MAX_REL_STEP);
    jacobianEvals += solver.getLastJacobianEvals();
    broydenUpdates += solver.getLastBroydenUpdates();
    if (!converged) {
      fallbackCount++;
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    totalIters += solver.getLastIterations();
    return getMolarVolume();
  }

  /**
   * {@inheritDoc}
   *
   * @param type 1 for volume derivatives, 2+ for temperature/composition
   */
  @Override
  public void initCPAMatrix(int type) {
    if (getTotalNumberOfAccociationSites() == 0) {
      CpaSiteSpace.zeroCpaDerivatives(this);
      return;
    }
    solveX();
    super.initCPAMatrix(type);
  }

  /**
   * Return the lazily created site-space workspace for this phase instance.
   *
   * @return owned {@link CpaSiteSpace}
   */
  private CpaSiteSpace siteSpace() {
    if (siteSpace == null) {
      siteSpace = new CpaSiteSpace();
    }
    return siteSpace;
  }

  /**
   * Return the lazily created coupled solver workspace for this phase instance.
   *
   * @return owned {@link CpaCoupledVolumeSolver}
   */
  private CpaCoupledVolumeSolver coupledSolver() {
    if (coupledSolver == null) {
      coupledSolver = new CpaCoupledVolumeSolver();
    }
    return coupledSolver;
  }
}
