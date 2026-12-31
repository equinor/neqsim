package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Anderson-accelerated nested CPA phase solver with site symmetry reduction.
 *
 * <p>
 * Combines two orthogonal acceleration strategies:
 * </p>
 * <ol>
 * <li><b>Site symmetry reduction</b>: groups equivalent association sites (same bonding pattern on the same component)
 * into unique site types, reducing the inner loop dimension from n_s to p.</li>
 * <li><b>Anderson acceleration</b>: replaces successive substitution with Anderson mixing (depth m=3) on the reduced
 * p-dimensional site fraction vector, achieving superlinear convergence.</li>
 * </ol>
 *
 * <p>
 * The outer Halley iteration for molar volume and the volume derivative computation ({@code initCPAMatrix(1)}) also use
 * the reduced dimension p, reducing the Hessian linear system from O(n_s^3) to O(p^3).
 * </p>
 *
 * <table>
 * <caption>Dimension reduction for common CPA systems</caption>
 * <tr>
 * <th>System</th>
 * <th>n_s (full)</th>
 * <th>p (reduced)</th>
 * <th>Reduction</th>
 * </tr>
 * <tr>
 * <td>Pure water (4C)</td>
 * <td>4</td>
 * <td>2</td>
 * <td>50%</td>
 * </tr>
 * <tr>
 * <td>Water + methanol (4C+2B)</td>
 * <td>6</td>
 * <td>4</td>
 * <td>33%</td>
 * </tr>
 * <tr>
 * <td>Water + MEG (4C+4C)</td>
 * <td>8</td>
 * <td>4</td>
 * <td>50%</td>
 * </tr>
 * <tr>
 * <td>NG + water + TEG (4C+4C)</td>
 * <td>8</td>
 * <td>4</td>
 * <td>50%</td>
 * </tr>
 * </table>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PhaseSrkCPAandersonReduced extends PhaseSrkCPAs {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1003L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PhaseSrkCPAandersonReduced.class);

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
  /** Unique site types from the last reduced call ({@code -1} if none). */
  private static volatile int lastNumTypes = -1;

  /** Owned site-symmetry workspace. */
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
    lastNumTypes = -1;
  }

  /**
   * Get profiling summary string.
   *
   * @return a summary of profiling data
   */
  public static String getProfileSummary() {
    double avgOuter = callCount > 0 ? (double) totalOuterIters / callCount : 0;
    double avgInner = totalOuterIters > 0 ? (double) totalInnerIters / totalOuterIters : 0;
    return String.format(
        "Calls=%d  AvgOuterIters=%.1f  AvgInnerIters=%.1f  AndersonConverged=%d  "
            + "NewtonFallback=%d  NumTypes(last)=%d",
        callCount, avgOuter, avgInner, andersonConvergedCount, newtonFallbackCount, lastNumTypes);
  }

  /**
   * Get total call count.
   *
   * @return number of molarVolume calls
   */
  public static long getCallCount() {
    return callCount;
  }

  /**
   * Get total Anderson converged count.
   *
   * @return number of inner loops converged by Anderson
   */
  public static long getAndersonConvergedCount() {
    return andersonConvergedCount;
  }

  /**
   * Get total Newton fallback count.
   *
   * @return number of inner loops that fell back to Newton
   */
  public static long getNewtonFallbackCount() {
    return newtonFallbackCount;
  }

  /**
   * Constructor for PhaseSrkCPAandersonReduced.
   */
  public PhaseSrkCPAandersonReduced() {
    thermoPropertyModelName = "SRK-CPA-EoS-AndersonReduced";
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSrkCPAandersonReduced clone() {
    PhaseSrkCPAandersonReduced clonedPhase = null;
    try {
      clonedPhase = (PhaseSrkCPAandersonReduced) super.clone();
      clonedPhase.siteSpace = null;
      clonedPhase.andersonSolver = null;
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSrkCPAandersonReduced", ex);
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
   * Molar volume calculation using the Halley outer loop for volume and Anderson-accelerated successive substitution on
   * <b>reduced</b> site type fractions.
   * </p>
   */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    int ns = getTotalNumberOfAccociationSites();
    if (ns == 0 || pt == PhaseType.GAS) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    calcDelta();
    CpaSiteSpace space = siteSpace();
    int numTypes = space.prepareReduced(this, ns);

    if (numTypes == ns || numTypes < 1) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    callCount++;
    lastNumTypes = numTypes;

    double bTemp = getB();
    if (bTemp <= 0) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    CpaAndersonVolumeSolver solver = andersonSolver();
    boolean converged = solver.solve(this, space, pressure, temperature, bTemp, pt, false, true, true);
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
   * <p>
   * Override type 1 initialization to use reduced-dimension site type computation for volume derivatives (FCPA,
   * dFCPAdV, dFCPAdVdV, dFCPAdVdVdV).
   * </p>
   */
  @Override
  public void initCPAMatrix(int type) {
    if (!siteSpace().initReducedCPAMatrix(this, type)) {
      super.initCPAMatrix(type);
    }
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
