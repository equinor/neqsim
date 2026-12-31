package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Fully implicit CPA phase implementation based on Igben et al. (2026).
 *
 * <p>
 * Implements the algorithm from: "Fully implicit algorithm for Cubic Plus Association equation of state", Fluid Phase
 * Equilibria 608 (2026) 114734.
 * </p>
 *
 * <p>
 * Key differences from the standard nested approach in {@link PhaseSrkCPA}:
 * </p>
 * <ul>
 * <li>Solves molar volume and association site fractions simultaneously using coupled Newton-Raphson</li>
 * <li>Eliminates inner iterations for XA solving during volume calculation</li>
 * <li>Uses adaptive damping, stagnation SS recovery, and multi-restart before falling back to the nested solver</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class PhaseSrkCPAfullyImplicit extends PhaseSrkCPAs {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(PhaseSrkCPAfullyImplicit.class);

  /** Maximum relative step size per iteration to prevent divergence. */
  private static final double MAX_REL_STEP = 0.5;

  // --- Profiling counters ---
  /** Total molarVolume calls via implicit solver. */
  private static volatile long implicitCallCount = 0;
  /** Total coupled Newton iterations across all calls. */
  private static volatile long totalImplicitIters = 0;
  /** Total fallbacks to nested solver. */
  private static volatile long fallbackCount = 0;

  /** Owned full-space site workspace. */
  private transient CpaSiteSpace siteSpace;
  /** Owned coupled Newton solver workspace. */
  private transient CpaCoupledVolumeSolver coupledSolver;

  /**
   * Reset profiling counters.
   */
  public static void resetProfileCounters() {
    implicitCallCount = 0;
    totalImplicitIters = 0;
    fallbackCount = 0;
  }

  /**
   * Get profiling summary string.
   *
   * @return a summary of profiling data
   */
  public static String getProfileSummary() {
    double avgIters = implicitCallCount > 0 ? (double) totalImplicitIters / implicitCallCount : 0;
    return String.format("Calls=%d  AvgIters=%.1f  Fallbacks=%d", implicitCallCount, avgIters, fallbackCount);
  }

  /**
   * Constructor for PhaseSrkCPAfullyImplicit.
   */
  public PhaseSrkCPAfullyImplicit() {
    thermoPropertyModelName = "SRK-CPA-EoS-FullyImplicit";
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseSrkCPAfullyImplicit clone() {
    PhaseSrkCPAfullyImplicit clonedPhase = null;
    try {
      clonedPhase = (PhaseSrkCPAfullyImplicit) super.clone();
      clonedPhase.siteSpace = null;
      clonedPhase.coupledSolver = null;
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseSrkCPAfullyImplicit", ex);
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
   * Fully implicit molar volume calculation. Solves the normalized density zeta = b/v and association site fractions
   * X_k simultaneously using an adaptively damped coupled Newton-Raphson method.
   * </p>
   */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    int ns = getTotalNumberOfAccociationSites();
    if (ns == 0 || pt == PhaseType.GAS) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    implicitCallCount++;

    double bTemp = getB();
    if (bTemp <= 0) {
      logger.info("b negative in fully implicit volume calc");
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    calcDelta();
    CpaSiteSpace space = siteSpace();
    space.prepareFull(this, ns);

    CpaCoupledVolumeSolver solver = coupledSolver();
    boolean converged = solver.solve(this, space, pressure, temperature, bTemp, pt,
        CpaCoupledVolumeSolver.Mode.NEWTON_ADAPTIVE, MAX_REL_STEP);
    if (!converged) {
      fallbackCount++;
      logger.debug("Implicit non-convergence: ns={} pt={} iters={} zeta={} bestRes={} P={} T={}", ns, pt,
          solver.getLastIterations(), solver.getLastZeta(), solver.getLastBestMaxResidual(), pressure, temperature);
      return super.molarVolume(pressure, temperature, A, B, pt);
    }

    totalImplicitIters += solver.getLastIterations();
    logger.trace("Fully implicit converged in {} iterations (ns={})", solver.getLastIterations(), ns);
    return getMolarVolume();
  }

  /**
   * {@inheritDoc}
   *
   * @param type 1 for volume derivatives, 2+ for temperature/composition derivatives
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
