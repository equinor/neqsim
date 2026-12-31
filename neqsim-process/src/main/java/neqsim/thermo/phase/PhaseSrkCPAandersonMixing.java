package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Anderson-accelerated nested CPA phase solver.
 *
 * <p>
 * Retains the outer Halley iteration for molar volume from Michelsen's nested approach but replaces the inner
 * successive substitution (SS) loop with Anderson acceleration (mixing depth m=3). For the site fraction equations X_k
 * = 1 / (1 + sum_j n_j Delta_kj X_j / V), Anderson mixing achieves superlinear convergence.
 * </p>
 *
 * <p>
 * References:
 * </p>
 * <ul>
 * <li>D.G.M. Anderson, Iterative procedures for nonlinear integral equations, J. ACM 12 (1965) 547-560.</li>
 * <li>H.F. Walker and P. Ni, Anderson acceleration for fixed-point iterations, SIAM J. Numer. Anal. 49 (2011)
 * 1715-1735.</li>
 * <li>M.L. Michelsen, Robust and efficient solution procedures for association models, Ind. Eng. Chem. Res. 45 (2006)
 * 8449-8453.</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PhaseSrkCPAandersonMixing extends PhaseSrkCPAs {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1002;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PhaseSrkCPAandersonMixing.class);

  // --- Profiling counters ---
  /** Total molarVolume calls. */
  private static volatile long callCount = 0;
  /** Total outer iterations across all calls. */
  private static volatile long totalOuterIters = 0;
  /** Total inner iterations across all calls. */
  private static volatile long totalInnerIters = 0;
  /** Calls where Anderson converged vs needed Newton fallback. */
  private static volatile long andersonConvergedCount = 0;
  /** Fallbacks to Newton in inner loop. */
  private static volatile long newtonFallbackCount = 0;

  /** Owned full-space site workspace. */
  private transient CpaSiteSpace siteSpace;
  /** Owned nested Halley/Anderson solver workspace. */
  private transient CpaAndersonVolumeSolver andersonSolver;

  /**
   * Reset profiling counters.
   */
  public static void resetProfileCounters() {
    callCount = 0;
    totalOuterIters = 0;
    totalInnerIters = 0;
    andersonConvergedCount = 0;
    newtonFallbackCount = 0;
  }

  /**
   * Get profiling summary string.
   *
   * @return a summary of profiling data
   */
  public static String getProfileSummary() {
    double avgOuter = callCount > 0 ? (double) totalOuterIters / callCount : 0;
    double avgInner = totalOuterIters > 0 ? (double) totalInnerIters / totalOuterIters : 0;
    return String.format("Calls=%d  AvgOuterIters=%.1f  AvgInnerIters=%.1f  AndersonConverged=%d  NewtonFallback=%d",
        callCount, avgOuter, avgInner, andersonConvergedCount, newtonFallbackCount);
  }

  /**
   * Constructor for PhaseSrkCPAandersonMixing.
   */
  public PhaseSrkCPAandersonMixing() {
    thermoPropertyModelName = "SRK-CPA-EoS-AndersonMixing";
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSrkCPAandersonMixing clone() {
    PhaseSrkCPAandersonMixing clonedPhase = null;
    try {
      clonedPhase = (PhaseSrkCPAandersonMixing) super.clone();
      clonedPhase.siteSpace = null;
      clonedPhase.andersonSolver = null;
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSrkCPAandersonMixing", ex);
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
   * Molar volume calculation using the Halley outer loop for volume and Anderson-accelerated successive substitution
   * for the site fraction inner loop.
   * </p>
   */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    int ns = getTotalNumberOfAccociationSites();
    if (ns == 0) {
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

    CpaAndersonVolumeSolver solver = andersonSolver();
    boolean converged = solver.solve(this, space, pressure, temperature, bTemp, pt, true, false, false);
    totalOuterIters += solver.getLastOuterIters();
    totalInnerIters += solver.getLastInnerIters();
    andersonConvergedCount += solver.getLastAndersonConverged();
    newtonFallbackCount += solver.getLastNewtonFallbacks();
    if (!converged) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }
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
   * Return the lazily created Anderson solver workspace for this phase instance.
   *
   * @return owned {@link CpaAndersonVolumeSolver}
   */
  private CpaAndersonVolumeSolver andersonSolver() {
    if (andersonSolver == null) {
      andersonSolver = new CpaAndersonVolumeSolver();
    }
    return andersonSolver;
  }
}
