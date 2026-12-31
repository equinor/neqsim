package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Fully implicit CPA phase with site type reduction.
 *
 * <p>
 * Combines two acceleration strategies:
 * </p>
 * <ul>
 * <li><b>Fully implicit coupled Newton-Raphson</b> from Igben et al. (2026): simultaneous solution of molar volume and
 * association site fractions, eliminating inner iterations.</li>
 * <li><b>Site type reduction</b>: groups equivalent association sites (same deltaNog row on same component) into types
 * with multiplicities, reducing the system dimension from (n_s + 1) to (p + 1).</li>
 * </ul>
 *
 * <table>
 * <caption>Dimension reduction for common CPA systems</caption>
 * <tr>
 * <th>System</th>
 * <th>n_s (full)</th>
 * <th>p (reduced)</th>
 * <th>Jacobian speedup</th>
 * </tr>
 * <tr>
 * <td>Pure water (4C)</td>
 * <td>4</td>
 * <td>2</td>
 * <td>4.6x</td>
 * </tr>
 * <tr>
 * <td>Water + methanol (4C+2B)</td>
 * <td>6</td>
 * <td>4</td>
 * <td>2.7x</td>
 * </tr>
 * <tr>
 * <td>Water + MEG (4C+4C)</td>
 * <td>8</td>
 * <td>4</td>
 * <td>5.8x</td>
 * </tr>
 * <tr>
 * <td>NG + water + TEG</td>
 * <td>8</td>
 * <td>4</td>
 * <td>5.8x</td>
 * </tr>
 * </table>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PhaseSrkCPAfullyImplicitReduced extends PhaseSrkCPAs {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1003L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PhaseSrkCPAfullyImplicitReduced.class);

  // --- Solver constants ---
  /** Maximum iterations for the coupled Newton solver. */
  static final int MAX_ITERATIONS = CpaCoupledVolumeSolver.MAX_ITERATIONS;
  /** Convergence tolerance for the max residual. */
  static final double CONVERGENCE_TOL = CpaCoupledVolumeSolver.CONVERGENCE_TOL;
  /** Maximum relative step size per iteration to prevent divergence. */
  static final double MAX_REL_STEP = 0.5;
  /** Restart threshold parameter alpha (supercritical detection). */
  static final double RESTART_ALPHA = 0.1;

  // --- Profiling counters ---
  /** Number of molarVolume calls. */
  long callCount = 0;
  /** Total iterations across all calls. */
  long totalIters = 0;
  /** Number of Jacobian evaluations (full Newton, no Broyden). */
  long jacobianEvals = 0;
  /** Number of solver fallbacks to the base class. */
  long fallbackCount = 0;
  /** Number of site types (last call). */
  int lastNumTypes = 0;
  /** Number of full sites (last call). */
  int lastFullSites = 0;

  /** Owned site-symmetry workspace (recreated lazily after clone or deserialization). */
  private transient CpaSiteSpace siteSpace;
  /** Owned coupled Newton solver workspace. */
  private transient CpaCoupledVolumeSolver coupledSolver;

  /**
   * Construct a PhaseSrkCPAfullyImplicitReduced phase.
   */
  public PhaseSrkCPAfullyImplicitReduced() {
    super();
    thermoPropertyModelName = "SRK-CPA-EoS-FullyImplicit-Reduced";
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSrkCPAfullyImplicitReduced clone() {
    PhaseSrkCPAfullyImplicitReduced clonedPhase = null;
    try {
      clonedPhase = (PhaseSrkCPAfullyImplicitReduced) super.clone();
      clonedPhase.siteSpace = null;
      clonedPhase.coupledSolver = null;
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSrkCPAfullyImplicitReduced", ex);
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
   * Fully implicit + reduced molar volume solver. Operates on the reduced (p+1)-dimensional system where p is the
   * number of unique association site types, solving the analytic Newton Jacobian at every iteration.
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

    callCount++;

    double bTemp = getB();
    if (bTemp <= 0) {
      logger.info("b negative in fully implicit reduced volume calc");
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    if (numTypes == ns) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    lastNumTypes = numTypes;
    lastFullSites = ns;

    CpaCoupledVolumeSolver solver = coupledSolver();
    boolean converged = solver.solve(this, space, pressure, temperature, bTemp, pt,
        CpaCoupledVolumeSolver.Mode.NEWTON_SIMPLE, MAX_REL_STEP);
    jacobianEvals += solver.getLastJacobianEvals();
    if (!converged) {
      fallbackCount++;
      logger.debug("Implicit-reduced non-convergence: ns={} p={} pt={} iters={} zeta={} P={} T={}", ns, numTypes, pt,
          solver.getLastIterations(), solver.getLastZeta(), pressure, temperature);
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    totalIters += solver.getLastIterations();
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

  // ===========================================================================
  // Profiling accessors
  // ===========================================================================

  /**
   * Get the total number of molarVolume calls.
   *
   * @return call count
   */
  public long getCallCount() {
    return callCount;
  }

  /**
   * Get the total Newton iterations across all calls.
   *
   * @return total iteration count
   */
  public long getTotalIters() {
    return totalIters;
  }

  /**
   * Get the number of Jacobian evaluations.
   *
   * @return Jacobian evaluation count
   */
  public long getJacobianEvals() {
    return jacobianEvals;
  }

  /**
   * Get the number of solver fallbacks to the base class.
   *
   * @return fallback count
   */
  public long getFallbackCount() {
    return fallbackCount;
  }

  /**
   * Get the number of unique site types from the last call.
   *
   * @return last number of unique types
   */
  public int getLastNumTypes() {
    return lastNumTypes;
  }

  /**
   * Get the number of full sites from the last call.
   *
   * @return last full site count
   */
  public int getLastFullSites() {
    return lastFullSites;
  }
}
