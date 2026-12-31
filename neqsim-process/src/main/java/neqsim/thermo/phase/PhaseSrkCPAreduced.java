package neqsim.thermo.phase;

/**
 * CPA phase class with site symmetry reduction and Broyden quasi-Newton acceleration.
 *
 * <p>
 * Reduces the coupled (n_s + 1)-dimensional Newton system to (p + 1) dimensions, where p is the number of unique
 * association site types. Sites on the same component with identical bonding patterns (same delta row in the
 * association matrix) are grouped into a single "type" with a multiplicity factor. Combined with Broyden rank-1 updates
 * of the inverse Jacobian after initial convergence, this yields compounded speedup from both dimension reduction and
 * reduced per-iteration cost.
 * </p>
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
public class PhaseSrkCPAreduced extends PhaseSrkCPAs {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1002L;

  // --- Solver constants ---
  /** Maximum iterations for the coupled Newton/Broyden solver. */
  static final int MAX_ITERATIONS = CpaCoupledVolumeSolver.MAX_ITERATIONS;
  /** Convergence tolerance for the max residual. */
  static final double CONVERGENCE_TOL = CpaCoupledVolumeSolver.CONVERGENCE_TOL;
  /** Minimum full Newton steps before switching to Broyden. */
  static final int MIN_NEWTON_STEPS = CpaCoupledVolumeSolver.MIN_NEWTON_STEPS;
  /** Max residual below which Broyden updates are activated. */
  static final double BROYDEN_SWITCH_TOL = CpaCoupledVolumeSolver.BROYDEN_SWITCH_TOL;
  /** Ratio threshold for detecting stalling. */
  static final double STALL_RATIO = CpaCoupledVolumeSolver.STALL_RATIO;
  /** Maximum relative step. */
  static final double MAX_REL_STEP = 0.9;

  // --- Profiling counters ---
  /** Number of molarVolume calls. */
  long callCount = 0;
  /** Total iterations across all calls. */
  long totalIters = 0;
  /** Number of full Jacobian evaluations. */
  long jacobianEvals = 0;
  /** Number of Broyden rank-1 updates. */
  long broydenUpdates = 0;
  /** Number of solver fallbacks to the base class. */
  long fallbackCount = 0;
  /** Number of site types (last call). */
  int lastNumTypes = 0;
  /** Number of full sites (last call). */
  int lastFullSites = 0;

  /** Owned site-symmetry workspace (recreated lazily after clone or deserialization). */
  private transient CpaSiteSpace siteSpace;
  /** Owned coupled Newton/Broyden solver workspace. */
  private transient CpaCoupledVolumeSolver coupledSolver;

  /**
   * Construct a PhaseSrkCPAreduced phase.
   */
  public PhaseSrkCPAreduced() {
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSrkCPAreduced clone() {
    PhaseSrkCPAreduced clonedPhase = null;
    try {
      clonedPhase = (PhaseSrkCPAreduced) super.clone();
      clonedPhase.siteSpace = null;
      clonedPhase.coupledSolver = null;
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSrkCPAreduced", ex);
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
   * Reduced-dimension coupled Newton/Broyden molar volume solver. Exploits association site symmetry to work in (p+1)
   * dimensions where p is the number of unique site types, combined with Broyden rank-1 inverse-Jacobian updates after
   * the initial Newton phase.
   * </p>
   */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    int ns = getTotalNumberOfAccociationSites();
    if (ns == 0) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    // Build site type map early so reduced initCPAMatrix(1) is active even for gas-phase fallback.
    calcDelta();
    CpaSiteSpace space = siteSpace();
    int numTypes = space.prepareReduced(this, ns);

    if (pt == PhaseType.GAS) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    callCount++;

    double bTemp = getB();
    if (bTemp <= 0 || numTypes == ns) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    lastNumTypes = numTypes;
    lastFullSites = ns;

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
   * Get the total Newton/Broyden iterations across all calls.
   *
   * @return total iterations
   */
  public long getTotalIters() {
    return totalIters;
  }

  /**
   * Get the total number of full Jacobian evaluations.
   *
   * @return Jacobian evaluation count
   */
  public long getJacobianEvals() {
    return jacobianEvals;
  }

  /**
   * Get the total number of Broyden rank-1 updates.
   *
   * @return Broyden update count
   */
  public long getBroydenUpdates() {
    return broydenUpdates;
  }

  /**
   * Get the number of fallbacks to the base class solver.
   *
   * @return fallback count
   */
  public long getFallbackCount() {
    return fallbackCount;
  }

  /**
   * Get the number of unique site types from the last molarVolume call.
   *
   * @return number of unique types (p)
   */
  public int getLastNumTypes() {
    return lastNumTypes;
  }

  /**
   * Get the total number of individual sites from the last molarVolume call.
   *
   * @return number of full sites (n_s)
   */
  public int getLastFullSites() {
    return lastFullSites;
  }

  /**
   * Reset all profiling counters to zero.
   */
  public void resetProfiling() {
    callCount = 0;
    totalIters = 0;
    jacobianEvals = 0;
    broydenUpdates = 0;
    fallbackCount = 0;
  }
}
