package neqsim.thermodynamicoperations.flashops;

import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.CommonOps_DDRM;
import org.ejml.dense.row.factory.LinearSolverFactory_DDRM;
import org.ejml.interfaces.linsol.LinearSolverDense;
import neqsim.thermo.system.SystemInterface;

/**
 * Newton-Raphson solver for two-phase TP flash using Michelsen's u-variable formulation.
 *
 * <p>
 * Variables: u[i] = beta * y[i] (Michelsen 1982b). Residual: g[i] = ln(f_gas_i) - ln(f_liq_i). Jacobian: Hessian of the
 * reduced Gibbs energy Q(u). Uses Armijo backtracking line search on Q for global convergence (Michelsen &amp; Mollerup
 * 2007, Ch. 12).
 * </p>
 *
 * <p>
 * Performance optimizations vs standard implementation:
 * </p>
 * <ul>
 * <li>EJML dense solver instead of JAMA (~2x faster linear solve for n&gt;=10)</li>
 * <li>Pre-allocated solver and work buffers (zero allocation in solve loop)</li>
 * </ul>
 *
 * @author asmund
 * @version $Id: $Id
 */
public class SysNewtonRhapsonTPflash implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Number of equations (= number of components). */
  int neq = 0;

  /** Newton iteration counter. */
  int iter = 0;

  /** Reference to the thermodynamic system being solved. */
  SystemInterface system;

  /** Number of components in the system. */
  int numberOfComponents;

  /** Cached feed compositions (constant during flash). */
  private double[] z;

  /** True for neutral SRK or PR feeds with a positive trace at or below one mole ppm. */
  private boolean scaleTraceAmounts;

  // Pre-allocated EJML matrices for zero-allocation Newton steps
  /** True when the current Jacobian constrains one or more zero-inventory components. */
  private transient boolean hasAbsentComponent;

  /** Jacobian matrix (Hessian of Q). */
  private DMatrixRMaj jacMatrix;

  /** Residual vector (gradient of Q). */
  private DMatrixRMaj fvecVector;

  /** Newton step vector. */
  private DMatrixRMaj dxVector;

  /** Work copy of Jacobian for LU decomposition. */
  private DMatrixRMaj jacWork;

  /** u-variable array: u[i] = beta * y[i]. */
  private double[] uVector;

  /** Trial u-vector used by the Armijo line search. */
  private double[] uTrialVector;

  /** Pre-allocated EJML LU solver. */
  private transient LinearSolverDense<DMatrixRMaj> linearSolver;

  /** True when the last step was discarded and the caller must supply a new iterate. */
  private boolean lastStepDiscarded = false;

  /** True when the last step was discarded because the linear solve gave a NaN or infinite correction. */
  private boolean lastStepNonFinite = false;

  /**
   * Constructor for sysNewtonRhapsonTPflash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param numberOfPhases a int
   * @param numberOfComponents a int
   */
  public SysNewtonRhapsonTPflash(SystemInterface system, int numberOfPhases, int numberOfComponents) {
    this.system = system;
    this.numberOfComponents = numberOfComponents;
    neq = numberOfComponents;

    // Pre-allocate EJML matrices
    jacMatrix = new DMatrixRMaj(neq, neq);
    fvecVector = new DMatrixRMaj(neq, 1);
    dxVector = new DMatrixRMaj(neq, 1);
    jacWork = new DMatrixRMaj(neq, neq);
    uVector = new double[neq];
    uTrialVector = new double[neq];
    linearSolver = LinearSolverFactory_DDRM.lu(neq);

    z = new double[numberOfComponents];
    refreshFeed();
  }

  /**
   * Number of components this solver was sized for. Used by the caller to detect when the cached instance is stale
   * (e.g. after solid precipitation removed a component).
   *
   * @return number of components
   */
  public int getNumberOfComponents() {
    return numberOfComponents;
  }

  /**
   * Re-bind this solver to a (possibly updated) system reference and refresh the cached feed composition, without
   * re-allocating the EJML matrices. The component count must match — call {@link #getNumberOfComponents()} first.
   *
   * @param system system to solve
   */
  public void setSystem(SystemInterface system) {
    this.system = system;
    if (z == null || z.length != numberOfComponents) {
      z = new double[numberOfComponents];
    }
    refreshFeed();
  }

  /**
   * Refreshes the scaling decision with the feed, including when the same solver is reused.
   */
  private void refreshFeed() {
    boolean hasTrace = false;
    boolean changed = false;
    for (int i = 0; i < numberOfComponents; i++) {
      double feed = system.getPhase(0).getComponent(i).getz();
      changed |= z[i] != feed;
      z[i] = feed;
      hasTrace |= z[i] > 0.0 && z[i] <= 1e-6;
    }
    if (changed) {
      // Rebuild amounts when a component enters or leaves the feed of a reused solver.
      setu();
    }
    boolean cubic = system.getClass() == neqsim.thermo.system.SystemSrkEos.class
        || system.getClass() == neqsim.thermo.system.SystemPrEos.class;
    scaleTraceAmounts = hasTrace && cubic && !system.isChemicalSystem() && !system.hasIons();
  }

  /**
   * Setter for the field <code>fvec</code>.
   */
  public void setfvec() {
    for (int i = 0; i < numberOfComponents; i++) {
      if (z[i] == 0.0) {
        fvecVector.set(i, 0, 0.0);
        continue;
      }
      fvecVector.set(i, 0, Math
          .log(system.getPhase(0).getComponent(i).getFugacityCoefficient() * system.getPhase(0).getComponent(i).getx())
          - Math.log(
              system.getPhase(1).getComponent(i).getFugacityCoefficient() * system.getPhase(1).getComponent(i).getx()));
    }
  }

  /**
   * setJac.
   */
  public void setJac() {
    double dij;
    double tempJ;
    hasAbsentComponent = false;
    double invBeta = 1.0 / system.getBeta();
    double invOneMinusBeta = 1.0 / (1.0 - system.getBeta());
    for (int i = 0; i < numberOfComponents; i++) {
      if (z[i] == 0.0) {
        hasAbsentComponent = true;
        continue;
      }
      double invYi = 1.0 / system.getPhase(0).getComponent(i).getx();
      double invXi = 1.0 / system.getPhase(1).getComponent(i).getx();
      for (int j = 0; j < numberOfComponents; j++) {
        dij = i == j ? 1.0 : 0.0;
        tempJ = invBeta * (dij * invYi - 1.0 + system.getPhase(0).getComponent(i).getdfugdx(j))
            + invOneMinusBeta * (dij * invXi - 1.0 + system.getPhase(1).getComponent(i).getdfugdx(j));
        jacMatrix.set(i, j, tempJ);
      }
    }
    if (hasAbsentComponent) {
      // z_i = 0 implies u_i = 0. The unit equation fixes its increment at zero and
      // decouples the active block without resizing the linear solver.
      for (int i = 0; i < numberOfComponents; i++) {
        if (z[i] == 0.0) {
          for (int j = 0; j < numberOfComponents; j++) {
            jacMatrix.set(i, j, 0.0);
            jacMatrix.set(j, i, 0.0);
          }
          jacMatrix.set(i, i, 1.0);
        }
      }
    }
  }

  /**
   * Setter for the field <code>u</code>.
   */
  public void setu() {
    for (int i = 0; i < numberOfComponents; i++) {
      uVector[i] = z[i] == 0.0 ? 0.0 : system.getBeta() * system.getPhase(0).getComponent(i).getx();
    }
  }

  /**
   * Initialize both phase compositions and their fugacity derivatives from the current Newton amounts.
   *
   * @throws IllegalStateException if the feed has no positive inventory
   */
  public void init() {
    initWithLevel(3);
  }

  /**
   * Synchronizes the converged phase amounts and computes the fugacities and Gibbs energy for seed validation.
   */
  void initForSeedValidation() {
    initWithLevel(1);
  }

  /**
   * Computes the denominator for the second phase from the same component amounts used in its numerators.
   *
   * <p>
   * In Michelsen's formulation, beta = sum(u_i) and the second phase contains z_i - u_i per mole of feed. When beta
   * approaches one, rounding in its sum produces a relative error of order nComponents * machineEpsilon / (1 - beta) in
   * the complement. Below a second-phase fraction of 0.0001 the amplification exceeds ten thousand. There we sum the
   * small differences directly for both Newton and line-search compositions. Ordinary splits keep the constant-cost
   * subtraction. This switch does not discard a phase or change the convergence tolerance.
   * </p>
   *
   * @param beta first-phase mole fraction
   * @param amounts first-phase component amounts per mole of feed
   * @return second-phase mole fraction for composition normalization
   */
  private double secondPhaseFraction(double beta, double[] amounts) {
    if (beta < 1.0 - 1.0e-4 || beta >= 1.0) {
      return 1.0 - beta;
    }
    double second = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      second += z[i] - amounts[i];
    }
    return second;
  }

  /**
   * Synchronizes the phase compositions and K-values with the current Newton iterate before initializing the system.
   *
   * @param initLevel thermodynamic system initialization level
   * @throws IllegalStateException if the feed has no positive inventory
   */
  private void initWithLevel(int initLevel) {
    double betaSum = 0;
    for (int i = 0; i < numberOfComponents; i++) {
      betaSum += uVector[i];
    }
    // An intermediate Newton trial can cross a phase boundary. Its signed phase
    // amount is not a measure of feed inventory. Check the conserved amount instead.
    if (!(system.getTotalNumberOfMoles() > 0.0)) {
      throw new IllegalStateException("Two-phase Newton iteration requires a positive feed inventory");
    }
    system.setBeta(betaSum);
    double secondBeta = secondPhaseFraction(betaSum, uVector);

    for (int i = 0; i < numberOfComponents; i++) {
      system.getPhase(0).getComponent(i).setx(uVector[i] / betaSum);
      system.getPhase(1).getComponent(i).setx((z[i] - uVector[i]) / secondBeta);
      system.getPhase(0).getComponent(i).setK(
          z[i] == 0.0 ? 1.0 : system.getPhase(0).getComponent(i).getx() / system.getPhase(1).getComponent(i).getx());
      system.getPhase(1).getComponent(i).setK(system.getPhase(0).getComponent(i).getK());
    }

    system.init(initLevel);
  }

  /**
   * Compute Michelsen's reduced Gibbs energy Q(u). Q = sum[u_i * ln(y_i * phi_gas_i) + (z_i - u_i) * ln(x_i *
   * phi_liq_i)]. Gradient of Q equals fvec; Hessian of Q equals Jac.
   *
   * @param amounts first-phase component amounts used to weight the chemical potentials
   * @return Q value
   */
  private double computeQ(double[] amounts) {
    double q = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      // The limiting contribution of an absent component to n ln(x) is zero.
      if (z[i] == 0.0) {
        continue;
      }
      double yi = system.getPhase(0).getComponent(i).getx();
      double xi = system.getPhase(1).getComponent(i).getx();
      double lnFugGas = Math.log(yi * system.getPhase(0).getComponent(i).getFugacityCoefficient());
      double lnFugLiq = Math.log(xi * system.getPhase(1).getComponent(i).getFugacityCoefficient());
      q += amounts[i] * lnFugGas + (z[i] - amounts[i]) * lnFugLiq;
    }
    return q;
  }

  /**
   * Check physical feasibility of trial u values.
   *
   * @param uTrial trial u vector
   * @return true if all compositions and beta are in valid range
   */
  private boolean isFeasible(double[] uTrial) {
    double betaTrial = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (z[i] == 0.0) {
        if (uTrial[i] != 0.0) {
          return false;
        }
        continue;
      }
      // A fixed absolute margin can exclude every feasible split of a trace component.
      double margin = scaleTraceAmounts ? 1e-15 * z[i] : 1e-15;
      if (uTrial[i] < margin || uTrial[i] > z[i] - margin) {
        return false;
      }
      betaTrial += uTrial[i];
    }
    return betaTrial > 1e-12 && betaTrial < 1.0 - 1e-12;
  }

  /**
   * Check whether the current Newton direction, scaled by the step length, is longer than the feasible interval. Each
   * component amount in the first phase lies between zero and its feed amount, and the phase fraction between zero and
   * one, so a longer step leaves the physical domain from any starting point.
   *
   * @param alpha step length applied to the Newton direction
   * @return true if the step moves a component by more than its feed amount or the phase fraction by more than one
   */
  private boolean exceedsFeasibleInterval(double alpha) {
    double betaStep = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      double step = alpha * dxVector.get(i, 0);
      if (z[i] > 0.0 && Math.abs(step) > z[i]) {
        return true;
      }
      betaStep += step;
    }
    return Math.abs(betaStep) > 1.0;
  }

  /**
   * Check whether a step crosses a component amount bound while both phases remain present.
   *
   * <p>
   * The composition update clips such a mole fraction to a numerical floor. The split then violates the material
   * balance, the next Newton step can be negligibly small, and the iteration stops as if it had converged. Reject a
   * newly crossed bound, not an already infeasible iterate: restoring the latter cannot recover feasibility and can
   * repeatedly restart the same substitution step (observed in electrolyte CPA). The existing recovery path still
   * handles an already infeasible component or a phase fraction outside its interval.
   * </p>
   *
   * @param alpha step length applied to the Newton direction
   * @return true if the phase fraction stays between zero and one and a component crosses either feed bound
   */
  private boolean crossesComponentBoundInsideSplit(double alpha) {
    double betaTrial = 0.0;
    boolean crossedBound = false;
    for (int i = 0; i < numberOfComponents; i++) {
      double amount = uVector[i] - alpha * dxVector.get(i, 0);
      crossedBound |= z[i] > 0.0 && ((amount < 0.0 && uVector[i] >= 0.0) || (amount > z[i] && uVector[i] <= z[i]));
      betaTrial += amount;
    }
    return crossedBound && betaTrial > 0.0 && betaTrial < 1.0;
  }

  /**
   * Reports whether the line search restored the previous iterate. Direct VLE seeds and constrained active sets require
   * an accepted trial. The ordinary path discards an unaccepted step if it is longer than the feasible composition
   * interval, if it newly crosses a component amount bound while both phases remain present, or if it is not finite.
   * After a discard the caller should take a successive substitution step, or stop if {@link #wasLastStepNonFinite()}
   * is true.
   *
   * @return true if the last Newton step was discarded
   */
  public boolean wasLastStepDiscarded() {
    return lastStepDiscarded;
  }

  /**
   * Reports whether the last step was discarded because it was NaN or infinite.
   *
   * <p>
   * The system then holds the last finite split, and further Newton steps would fail in the same way. The usual reason
   * is a component whose fugacity coefficient underflows to zero, such as Ca++ or Mg++ in a brine.
   * </p>
   *
   * @return true if the last Newton step was not finite
   */
  boolean wasLastStepNonFinite() {
    return lastStepNonFinite;
  }

  /**
   * Check whether the Newton direction and its directional derivative are ordinary numbers.
   *
   * @param slope directional derivative of the reduced Gibbs energy along the Newton direction
   * @return true if neither the slope nor any component of the direction is NaN or infinite
   */
  private boolean isFiniteStep(double slope) {
    if (!Double.isFinite(slope)) {
      return false;
    }
    for (int i = 0; i < neq; i++) {
      if (!Double.isFinite(dxVector.get(i, 0))) {
        return false;
      }
    }
    return true;
  }

  /**
   * Set compositions from trial u vector and compute fugacities only (init level 1). Used for line search Q evaluation
   * at trial points.
   *
   * @param uTrial trial u vector
   */
  private void setTrialAndComputeFugacities(double[] uTrial) {
    double betaTrial = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      betaTrial += uTrial[i];
    }
    system.setBeta(betaTrial);
    double secondBeta = secondPhaseFraction(betaTrial, uTrial);
    for (int i = 0; i < numberOfComponents; i++) {
      system.getPhase(0).getComponent(i).setx(uTrial[i] / betaTrial);
      system.getPhase(1).getComponent(i).setx((z[i] - uTrial[i]) / secondBeta);
    }
    system.init(1, 0);
    system.init(1, 1);
  }

  /**
   * Lazily initializes the EJML solver after deserialization.
   */
  private void ensureSolverInitialized() {
    if (linearSolver == null) {
      linearSolver = LinearSolverFactory_DDRM.lu(neq);
    }
    if (uTrialVector == null || uTrialVector.length != numberOfComponents) {
      uTrialVector = new double[numberOfComponents];
    }
  }

  /**
   * Advances the Newton iteration, requiring a feasible descent step for a constrained active set.
   *
   * @return relative change in phase amounts, or one on rejection
   */
  public double solve() {
    return solve(false, false);
  }

  /**
   * Takes a Newton step for a stability seed, using residual improvement to resolve Gibbs line-search comparisons near
   * floating-point precision.
   *
   * @return relative change in phase amounts, or zero if no step is accepted
   */
  double solveWithResidualFallback() {
    return solve(true, false);
  }

  /**
   * Advances a split established by negative normalized tangent-plane distance and an interior Rachford-Rice root.
   * Require a feasible descent step, retaining the last physical split on rejection.
   *
   * @return relative change in phase amounts, bounded below by the residual near convergence
   */
  double solveDirectVleStep() {
    return solve(false, true);
  }

  /**
   * Takes one Newton step with a feasibility-preserving line search.
   *
   * @param useResidualFallback whether to resolve indistinguishable Gibbs changes using the fugacity residual
   * @param directVle true for a split initialized by the direct tangent-plane trial
   * @return relative change in phase amounts
   */
  private double solve(boolean useResidualFallback, boolean directVle) {
    ensureSolverInitialized();
    iter++;
    if (lastStepDiscarded) {
      // The caller replaced the discarded step with its own update, so restart from the system state.
      setu();
      lastStepDiscarded = false;
    }
    lastStepNonFinite = false;
    init();

    double qCurrent = computeQ(uVector);
    setfvec();
    boolean compareResidualAtRoundoff = useResidualFallback || directVle;
    double currentResidual = compareResidualAtRoundoff ? CommonOps_DDRM.elementMaxAbs(fvecVector) : 0.0;
    setJac();

    if (scaleTraceAmounts) {
      // An inverse trace amount can dominate the mean and stall all bulk updates.
      for (int i = 0; i < neq; i++) {
        double diagonal = jacMatrix.get(i, i);
        jacMatrix.set(i, i, diagonal + 1e-8 * Math.max(1.0, Math.abs(diagonal)));
      }
    } else {
      // Scale the regularization by the active Hessian alone. Adding an absent
      // component must not alter the damping of the original mixture.
      double jacTrace = 0.0;
      int activeComponents = 0;
      for (int i = 0; i < neq; i++) {
        if (z[i] != 0.0) {
          jacTrace += Math.abs(jacMatrix.get(i, i));
          activeComponents++;
        }
      }
      // At the edge of a phase envelope the trace is dominated by the vanishing phase. Its
      // stiff modes must not suppress the soft phase-fraction correction near convergence.
      // NeqSim adaptation: scale with the squared log-fugacity residual, like the local Gibbs
      // error, between the original 1e-8 and a 1e-12 floor for nearly singular systems. The
      // line search still checks the direction and the trial, including when the damping falls.
      double damping = directVle ? Math.max(1.0e-12, Math.min(1.0e-8, currentResidual * currentResidual)) : 1.0e-8;
      double lambda = damping * jacTrace / activeComponents;
      for (int i = 0; i < neq; i++) {
        jacMatrix.set(i, i, jacMatrix.get(i, i) + lambda);
      }
    }

    // Solve J * dx = fvec using EJML (pre-allocated work buffer)
    jacWork.setTo(jacMatrix);
    linearSolver.setA(jacWork);
    linearSolver.solve(fvecVector, dxVector);

    // The directional derivative of Q along the proposed step -dx is -grad(Q)^T dx.
    double slope = 0.0;
    for (int i = 0; i < neq; i++) {
      slope += fvecVector.get(i, 0) * dxVector.get(i, 0);
    }

    // Every bound check below compares numbers, and a comparison with NaN is false. A NaN step
    // would therefore pass them all, enter the saved phase amounts and read as converged. The
    // saved amounts outlive this flash when the operation is reused, for example by a PH flash.
    if (!useResidualFallback && !isFiniteStep(slope)) {
      lastStepNonFinite = true;
      lastStepDiscarded = true;
      initWithLevel(1);
      return 1.0;
    }

    // Near a critical point the Hessian can be indefinite. Reverse an uphill direction
    // before backtracking so that the Armijo bound still demands a decrease in Q.
    boolean requireDescent = directVle || (hasAbsentComponent && !useResidualFallback);
    if (requireDescent && slope < 0.0) {
      slope = -slope;
      CommonOps_DDRM.changeSign(dxVector);
    }

    // Armijo backtracking line search on Michelsen Q function
    double alpha = 1.0;
    double c1 = 1e-4;
    int maxBacktrack = 8;
    double gibbsRoundoff = compareResidualAtRoundoff ? 8.0 * Math.ulp(qCurrent) : 0.0;
    boolean accepted = false;
    for (int bt = 0; bt < maxBacktrack; bt++) {
      for (int i = 0; i < numberOfComponents; i++) {
        uTrialVector[i] = uVector[i] - alpha * dxVector.get(i, 0);
      }

      if (isFeasible(uTrialVector)) {
        try {
          setTrialAndComputeFugacities(uTrialVector);
          // Evaluate Q on the trial amounts for an interior TPD seed or a constrained active set.
          // A fixed weight on the old split can hide a change in the active species near equilibrium.
          // Other iterations retain the fixed-weight comparison used by their endpoint recovery.
          double qTrial = computeQ(requireDescent ? uTrialVector : uVector);
          double requiredDecrease = c1 * alpha * slope;
          accepted = qTrial <= qCurrent - requiredDecrease;
          // Near equilibrium Q changes quadratically, while fugacity residuals change linearly.
          // For direct seeds, break an eight-ulp Gibbs tie using the same residual test as the
          // endpoint solver. A rejected step still returns to substitution, never convergence.
          if (compareResidualAtRoundoff && slope > 0.0 && requiredDecrease <= gibbsRoundoff
              && Math.abs(qTrial - qCurrent) <= gibbsRoundoff) {
            setfvec();
            accepted = CommonOps_DDRM.elementMaxAbs(fvecVector) < currentResidual;
          }
          if (accepted) {
            break;
          }
        } catch (Exception ex) {
          // Cubic solver failed at trial point — try shorter step
        }
      }

      alpha *= 0.5;
    }
    if (useResidualFallback && !accepted) {
      init();
      return 0.0;
    }
    if (!accepted && (requireDescent || exceedsFeasibleInterval(alpha) || crossesComponentBoundInsideSplit(alpha))) {
      // Preserve the previous split instead of taking the untested next half-step.
      // Restore its K-values and fugacities before the caller continues by successive substitution.
      lastStepDiscarded = true;
      initWithLevel(1);
      return 1.0;
    }

    // Update u with accepted step
    double stepNormSq = 0.0;
    double uNormSq = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      double step = alpha * dxVector.get(i, 0);
      uVector[i] -= step;
      stepNormSq += step * step;
      uNormSq += uVector[i] * uVector[i];
    }
    double change = Math.sqrt(stepNormSq) / Math.max(Math.sqrt(uNormSq), 1e-10);
    if (requireDescent && change <= 1.0e-10) {
      // A small damped step alone cannot certify equilibrium. The accepted trial already
      // has fresh fugacities, so this check needs no additional EOS initialization.
      setfvec();
      return Math.max(change, CommonOps_DDRM.elementMaxAbs(fvecVector));
    }
    return change;
  }
}
