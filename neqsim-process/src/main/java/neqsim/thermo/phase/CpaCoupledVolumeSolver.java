package neqsim.thermo.phase;

import neqsim.util.exception.IsNaNException;

/**
 * Coupled implicit CPA molar-volume and association-site solver operating on a {@link CpaSiteSpace}.
 *
 * <p>
 * Solves the simultaneous {@code (p + 1)}-dimensional nonlinear system {@code [X_0, ..., X_{p-1}, zeta]} where
 * {@code zeta = B / (n * V)} using full analytic Newton-Raphson (simple or adaptively damped with stagnation recovery)
 * or Broyden rank-1 inverse-Jacobian updates. Owned via a {@code private transient} field on each coupled CPA phase.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class CpaCoupledVolumeSolver {
  /** Maximum coupled iterations before signaling fallback to the nested solver. */
  static final int MAX_ITERATIONS = 100;
  /** Convergence tolerance for the infinity norm of the coupled residual. */
  static final double CONVERGENCE_TOL = 1.0e-12;
  /** Minimum full Newton steps before activating Broyden updates. */
  static final int MIN_NEWTON_STEPS = 2;
  /** Max residual below which Broyden updates are activated. */
  static final double BROYDEN_SWITCH_TOL = 1.0e-4;
  /** Ratio threshold for detecting Broyden stalling. */
  static final double STALL_RATIO = 0.3;

  /**
   * Step and recovery strategy for the coupled implicit solver.
   */
  enum Mode {
    /** Full analytic Newton with Broyden rank-1 inverse-Jacobian updates and single restart. */
    BROYDEN,
    /** Full analytic Newton every iteration with single supercritical restart. */
    NEWTON_SIMPLE,
    /** Full analytic Newton with adaptive damping, SS stagnation recovery, and multi-restart. */
    NEWTON_ADAPTIVE
  }

  // --- Cached work arrays ---
  /** Site-unknown dimension for which work arrays are allocated. */
  private int workP = 0;
  /** Whether Broyden scratch arrays are allocated for {@link #workP}. */
  private boolean workHasBroyden = false;
  /** Current site-fraction iterate vector. */
  private double[] xVec;
  /** Component moles per site unknown. */
  private double[] moles;
  /** Cached association sum per unknown for reuse between residual and Jacobian. */
  private double[] redSum;
  /** Coupled residual vector {@code [R_0, ..., R_{p-1}, h]}. */
  private double[] residual;
  /** Coupled analytic Jacobian matrix. */
  private double[][] jacobian;
  /** Coupled Newton/Broyden step vector. */
  private double[] dx;
  /** Previous residual vector for Broyden updates. */
  private double[] residualOld;
  /** Inverse Jacobian approximation {@code H} for Broyden mode. */
  private double[][] invJac;
  /** Scratch matrix for Gauss-Jordan inversion. */
  private double[][] invWork;
  /** Previous iterate {@code [X, zeta]} for Broyden updates. */
  private double[] xOld;
  /** Residual difference {@code R_new - R_old} for Broyden updates. */
  private double[] df;
  /** Iterate difference {@code x_new - x_old} for Broyden updates. */
  private double[] dxPrev;
  /** Scratch product {@code H * df} for Broyden updates. */
  private double[] hdf;
  /** Scratch product {@code dx^T * H} for Broyden updates. */
  private double[] dxH;

  // --- Last-call profiling diagnostics ---
  /** Iterations executed in the last solve. */
  private int lastIterations;
  /** Full Jacobian evaluations in the last solve. */
  private int lastJacobianEvals;
  /** Broyden rank-1 updates in the last solve. */
  private int lastBroydenUpdates;
  /** Smallest infinity-norm residual seen in the last solve. */
  private double lastBestMaxResidual;
  /** Final {@code zeta = B / (n * V)} at exit of the last solve. */
  private double lastZeta;

  /**
   * Create a coupled CPA volume solver workspace.
   */
  CpaCoupledVolumeSolver() {
  }

  /**
   * Get iteration count of the most recent {@link #solve} call.
   *
   * @return iterations executed
   */
  int getLastIterations() {
    return lastIterations;
  }

  /**
   * Get full Jacobian evaluations of the most recent {@link #solve} call.
   *
   * @return Jacobian evaluation count
   */
  int getLastJacobianEvals() {
    return lastJacobianEvals;
  }

  /**
   * Get Broyden rank-1 updates of the most recent {@link #solve} call.
   *
   * @return Broyden update count
   */
  int getLastBroydenUpdates() {
    return lastBroydenUpdates;
  }

  /**
   * Get best infinity-norm residual seen in the most recent {@link #solve} call.
   *
   * @return best max residual
   */
  double getLastBestMaxResidual() {
    return lastBestMaxResidual;
  }

  /**
   * Get final {@code zeta = B / (n * V)} from the most recent {@link #solve} call.
   *
   * @return final {@code zeta}
   */
  double getLastZeta() {
    return lastZeta;
  }

  /**
   * Solve the coupled volume and association site-fraction system and finalize phase state on convergence.
   *
   * @param phase CPA phase whose {@code deltaNog} has already been computed via {@code calcDelta()}
   * @param space prepared site-space mapping (full or reduced)
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param bTemp positive extensive co-volume {@code B}
   * @param pt target phase type
   * @param mode Newton/Broyden step and recovery strategy
   * @param maxRelStep maximum relative reduction factor for positive variables per step
   * @return {@code true} if converged and finalized; {@code false} if caller should fall back to nested solver
   * @throws IsNaNException if the finalized molar volume is NaN
   */
  boolean solve(PhaseSrkCPA phase, CpaSiteSpace space, double pressure, double temperature, double bTemp, PhaseType pt,
      Mode mode, double maxRelStep) throws IsNaNException {
    int p = space.getNumTypes();
    int ns = phase.getTotalNumberOfAccociationSites();
    int dim = p + 1;

    lastIterations = 0;
    lastJacobianEvals = 0;
    lastBroydenUpdates = 0;
    lastBestMaxResidual = Double.MAX_VALUE;

    ensureWorkArrays(p, mode == Mode.BROYDEN);

    // Initial guess for zeta = B / (n * V)
    double zeta = initialZeta(phase, pressure, temperature, bTemp, pt);
    phase.setMolarVolume(bTemp / (phase.numberOfMolesInPhase * zeta));

    // Initialize site fractions and moles
    phase.gcpa = phase.calc_g();
    phase.gcpav = phase.calc_lngV();
    CpaSiteSpace.updateDeltaWithG(phase, ns);
    space.initializeSiteFractions(phase, xVec, p, ns, false);
    space.fillMoles(phase, moles, p);

    int iterations = 0;
    boolean converged = false;
    boolean restartTriggered = false;
    boolean useBroyden = false;
    int stallCount = 0;
    int restartCount = 0;
    int ssRecoveryCount = 0;
    double damping = 1.0;
    double prevResNorm = Double.MAX_VALUE;

    do {
      iterations++;

      double molarVol = bTemp / (phase.numberOfMolesInPhase * zeta);
      phase.setMolarVolume(molarVol);
      double totalVol = molarVol * phase.numberOfMolesInPhase;
      phase.Z = pressure * molarVol / (phase.R * temperature);

      phase.gcpa = phase.calc_g();
      if (!(phase.gcpa > 0.0)) {
        zeta = 0.99;
        molarVol = bTemp / (phase.numberOfMolesInPhase * zeta);
        phase.setMolarVolume(molarVol);
        phase.gcpa = phase.calc_g();
        if (!(phase.gcpa > 0.0)) {
          break;
        }
        totalVol = molarVol * phase.numberOfMolesInPhase;
        phase.Z = pressure * molarVol / (phase.R * temperature);
      }
      phase.gcpav = phase.calc_lngV();
      phase.gcpavv = phase.calc_lngVV();
      phase.gcpavvv = phase.calc_lngVVV();
      CpaSiteSpace.updateDeltaWithG(phase, ns);

      double gdv1 = phase.gcpav - 1.0 / totalVol;
      double maxResidual = evaluateResidual(phase, space, pressure, temperature, bTemp, zeta, totalVol, gdv1, p);
      if (!Double.isFinite(maxResidual)) {
        break;
      }

      if (maxResidual < CONVERGENCE_TOL && iterations > 1) {
        converged = true;
        break;
      }

      if (maxResidual < lastBestMaxResidual) {
        lastBestMaxResidual = maxResidual;
      }

      if (mode == Mode.NEWTON_ADAPTIVE) {
        if (maxResidual > prevResNorm * 0.999 && iterations > 2) {
          stallCount++;
          damping = Math.max(0.1, damping * 0.5);
        } else {
          stallCount = 0;
          damping = Math.min(1.0, damping * 1.5);
        }
        prevResNorm = maxResidual;

        if (stallCount >= 4 && ssRecoveryCount < 3) {
          ssRecoveryCount++;
          stallCount = 0;
          damping = 1.0;
          space.writeSiteFractions(phase, xVec);
          phase.solveX2(5);
          space.readSiteFractions(phase, xVec, p, ns);
          continue;
        }

        if (stallCount >= 6 && restartCount < 2) {
          restartCount++;
          stallCount = 0;
          damping = 1.0;
          prevResNorm = Double.MAX_VALUE;
          zeta = restartCount == 1 ? oppositePhaseZeta(phase, pressure, temperature, bTemp, pt) : 0.3;
          zeta = Math.max(1.0e-8, Math.min(1.0 - 1.0e-8, zeta));
          for (int t = 0; t < p; t++) {
            xVec[t] = 0.5;
          }
          phase.setMolarVolume(bTemp / (phase.numberOfMolesInPhase * zeta));
          phase.gcpa = phase.calc_g();
          CpaSiteSpace.updateDeltaWithG(phase, ns);
          space.writeSiteFractions(phase, xVec);
          phase.solveX2(10);
          space.readSiteFractions(phase, xVec, p, ns);
          continue;
        }

        buildJacobian(phase, space, totalVol, gdv1, zeta, bTemp, p);
        lastJacobianEvals++;
        for (int i = 0; i < dim; i++) {
          dx[i] = -residual[i];
        }
        if (!CpaSmallLinearAlgebra.solveLinearSystem(jacobian, dx, dim)) {
          if (ssRecoveryCount < 3) {
            ssRecoveryCount++;
            space.writeSiteFractions(phase, xVec);
            phase.solveX2(10);
            space.readSiteFractions(phase, xVec, p, ns);
            continue;
          }
          break;
        }
        zeta = limitAndApplyStep(xVec, zeta, dx, p, damping, maxRelStep);
      } else if (mode == Mode.NEWTON_SIMPLE) {
        buildJacobian(phase, space, totalVol, gdv1, zeta, bTemp, p);
        lastJacobianEvals++;
        for (int i = 0; i < dim; i++) {
          dx[i] = -residual[i];
        }
        if (!CpaSmallLinearAlgebra.solveLinearSystem(jacobian, dx, dim)) {
          break;
        }
        zeta = limitAndApplyStep(xVec, zeta, dx, p, 1.0, maxRelStep);

        if (iterations > 20 && maxResidual > 0.1 && !restartTriggered) {
          restartTriggered = true;
          zeta = oppositePhaseZeta(phase, pressure, temperature, bTemp, pt);
          for (int t = 0; t < p; t++) {
            xVec[t] = 0.5;
          }
        }
      } else {
        // BROYDEN mode
        if (!useBroyden || iterations <= MIN_NEWTON_STEPS || maxResidual > BROYDEN_SWITCH_TOL) {
          if (!refreshInverseJacobian(phase, space, totalVol, gdv1, zeta, bTemp, p, dim)) {
            break;
          }
          if (maxResidual <= BROYDEN_SWITCH_TOL && iterations > MIN_NEWTON_STEPS) {
            useBroyden = true;
          }
          stallCount = 0;
        } else {
          for (int i = 0; i < dim; i++) {
            df[i] = residual[i] - residualOld[i];
          }
          for (int t = 0; t < p; t++) {
            dxPrev[t] = xVec[t] - xOld[t];
          }
          dxPrev[p] = zeta - xOld[p];

          CpaSmallLinearAlgebra.broydenUpdate(invJac, dxPrev, df, hdf, dxH, dim);
          lastBroydenUpdates++;

          if (maxResidual > prevResNorm) {
            if (!refreshInverseJacobian(phase, space, totalVol, gdv1, zeta, bTemp, p, dim)) {
              break;
            }
            stallCount = 0;
          } else if (maxResidual > prevResNorm * STALL_RATIO) {
            stallCount++;
            if (stallCount >= 2) {
              if (!refreshInverseJacobian(phase, space, totalVol, gdv1, zeta, bTemp, p, dim)) {
                break;
              }
              stallCount = 0;
            }
          } else {
            stallCount = 0;
          }
        }

        prevResNorm = maxResidual;
        System.arraycopy(xVec, 0, xOld, 0, p);
        xOld[p] = zeta;
        System.arraycopy(residual, 0, residualOld, 0, dim);

        boolean finiteStep = true;
        for (int i = 0; i < dim; i++) {
          double s = 0.0;
          double[] row = invJac[i];
          for (int j = 0; j < dim; j++) {
            s += row[j] * residual[j];
          }
          double step = -s;
          if (!Double.isFinite(step)) {
            finiteStep = false;
            break;
          }
          dx[i] = step;
        }
        if (!finiteStep) {
          break;
        }

        zeta = limitAndApplyStep(xVec, zeta, dx, p, 1.0, maxRelStep);

        if (iterations > 20 && maxResidual > 0.1 && !restartTriggered) {
          restartTriggered = true;
          useBroyden = false;
          zeta = oppositePhaseZeta(phase, pressure, temperature, bTemp, pt);
          for (int t = 0; t < p; t++) {
            xVec[t] = 0.5;
          }
        }
      }
    } while (iterations < MAX_ITERATIONS);

    lastIterations = iterations;
    lastZeta = zeta;

    if (!converged) {
      return false;
    }

    CpaSiteSpace.finalizeVolume(phase, pressure, temperature, bTemp, zeta, xVec, space);
    return true;
  }

  /**
   * Compute fixed-{@code X} CPA volume derivatives ({@code dFCPAdV}, {@code dFCPAdVdV}) and populate the coupled
   * residual vector {@code residual[0..p]}.
   *
   * @param phase CPA phase
   * @param space site-space mapping
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param bTemp co-volume {@code B}
   * @param zeta current {@code B / (n * V)}
   * @param totalVol total volume {@code V}
   * @param gdv1 {@code g'(V) - 1 / V}
   * @param p number of site unknowns
   * @return infinity norm of the coupled residual vector
   */
  private double evaluateResidual(PhaseSrkCPA phase, CpaSiteSpace space, double pressure, double temperature,
      double bTemp, double zeta, double totalVol, double gdv1, int p) {
    int[] rep = space.getTypeRepSite();
    int[] mult = space.getTypeMult();
    double[][] delta = phase.delta;
    double invV = 1.0 / totalVol;
    double fvvFactor = gdv1 * gdv1 + phase.gcpavv + invV * invV;

    double sumFV = 0.0;
    double sumFVV = 0.0;
    for (int a = 0; a < p; a++) {
      int repA = rep[a];
      double ma = mult[a] * moles[a] * invV;
      double xa = xVec[a];
      for (int b = a; b < p; b++) {
        double kRed = ma * mult[b] * moles[b] * delta[repA][rep[b]];
        double kx = kRed * xa * xVec[b];
        double sym = (a == b) ? 1.0 : 2.0;
        sumFV += sym * kx * gdv1;
        sumFVV += sym * kx * fvvFactor;
      }
    }
    phase.dFCPAdV = -0.5 * sumFV;
    phase.dFCPAdVdV = -0.5 * sumFVV;

    double maxResidual = 0.0;
    for (int a = 0; a < p; a++) {
      int repA = rep[a];
      double s = 0.0;
      for (int b = 0; b < p; b++) {
        s += mult[b] * moles[b] * delta[repA][rep[b]] * xVec[b];
      }
      redSum[a] = s;
      double ra = xVec[a] - 1.0 / (1.0 + s * invV);
      residual[a] = ra;
      maxResidual = Math.max(maxResidual, Math.abs(ra));
    }

    double h = zeta - bTemp / phase.numberOfMolesInPhase * phase.dFdV()
        - pressure * bTemp / (phase.numberOfMolesInPhase * phase.R * temperature);
    residual[p] = h;
    return Math.max(maxResidual, Math.abs(h));
  }

  /**
   * Populate the exact analytic Jacobian of the coupled {@code (p + 1)}-dimensional residual with respect to
   * {@code [X_0, ..., X_{p-1}, zeta]}.
   *
   * @param phase CPA phase
   * @param space site-space mapping
   * @param totalVol total volume {@code V = B / zeta}
   * @param gdv1 {@code g'(V) - 1 / V}
   * @param zeta current {@code B / (n * V)}
   * @param bTemp extensive co-volume {@code B}
   * @param p number of site unknowns
   */
  private void buildJacobian(PhaseSrkCPA phase, CpaSiteSpace space, double totalVol, double gdv1, double zeta,
      double bTemp, int p) {
    int[] rep = space.getTypeRepSite();
    int[] mult = space.getTypeMult();
    double[][] delta = phase.delta;
    double invV = 1.0 / totalVol;
    double totalVol2 = totalVol * totalVol;

    // dV_total / d(zeta) = -B / zeta^2 because V_total = B / zeta
    double dVdZeta = -bTemp / (zeta * zeta);
    double gcpav = phase.gcpav;

    // Row-scaled Michelsen Jacobian: using X_a^2 keeps J_XX nonsingular everywhere on X > 0
    // (avoiding the singular surface of X - f(X)) while matching the exact Jacobian at X = f(X).
    for (int a = 0; a < p; a++) {
      int repA = rep[a];
      double xa2 = xVec[a] * xVec[a];
      double[] jacRow = jacobian[a];
      double sumDeriv = 0.0;
      for (int b = 0; b < p; b++) {
        double dlt = delta[repA][rep[b]];
        double mbnb = mult[b] * moles[b];
        double dab = (a == b) ? 1.0 : 0.0;
        jacRow[b] = dab + xa2 * mbnb * dlt * invV;
        sumDeriv += mbnb * xVec[b] * (dlt * gcpav * totalVol - dlt) / totalVol2;
      }
      jacRow[p] = xa2 * sumDeriv * dVdZeta;
    }

    double bOverN = bTemp / phase.numberOfMolesInPhase;
    double cpaScale = bOverN * phase.cpaon * invV * gdv1;
    double[] jacLast = jacobian[p];
    for (int a = 0; a < p; a++) {
      jacLast[a] = cpaScale * mult[a] * moles[a] * redSum[a];
    }
    jacLast[p] = 1.0 + bTemp * bOverN / (zeta * zeta) * phase.dFdVdV();
  }

  /**
   * Build the analytic Jacobian and invert it into {@code invJac}, incrementing {@code lastJacobianEvals} on success.
   *
   * @param phase CPA phase
   * @param space site-space mapping
   * @param totalVol total volume {@code V}
   * @param gdv1 {@code g'(V) - 1 / V}
   * @param zeta current {@code B / (n * V)}
   * @param bTemp co-volume {@code B}
   * @param p number of site unknowns
   * @param dim coupled dimension {@code p + 1}
   * @return {@code true} if inversion succeeded
   */
  private boolean refreshInverseJacobian(PhaseSrkCPA phase, CpaSiteSpace space, double totalVol, double gdv1,
      double zeta, double bTemp, int p, int dim) {
    buildJacobian(phase, space, totalVol, gdv1, zeta, bTemp, p);
    if (!CpaSmallLinearAlgebra.invertMatrix(jacobian, invJac, invWork, dim)) {
      return false;
    }
    lastJacobianEvals++;
    return true;
  }

  /**
   * Limit the coupled Newton/Broyden step to preserve admissible site fractions and {@code zeta}, then apply it.
   *
   * @param x site-fraction vector (updated in-place)
   * @param zeta current {@code B / (n * V)}
   * @param step proposed step vector of length {@code p + 1}
   * @param p number of site unknowns
   * @param initialMaxStep starting step scale (1.0 or adaptive damping)
   * @param maxRelStep maximum relative decrease factor per variable
   * @return updated, clamped {@code zeta}
   */
  private static double limitAndApplyStep(double[] x, double zeta, double[] step, int p, double initialMaxStep,
      double maxRelStep) {
    double maxStep = initialMaxStep;
    for (int t = 0; t < p; t++) {
      double proposed = x[t] + maxStep * step[t];
      if (proposed < 1.0e-15) {
        double limit = maxRelStep * x[t] / Math.abs(step[t]);
        maxStep = Math.min(maxStep, limit);
      }
      if (proposed > 1.0) {
        double limit = (1.0 - x[t]) / step[t];
        maxStep = Math.min(maxStep, Math.max(0.1, limit));
      }
    }
    double dZeta = step[p];
    double proposedZeta = zeta + maxStep * dZeta;
    if (proposedZeta < 1.0e-10) {
      double limit = maxRelStep * zeta / Math.abs(dZeta);
      maxStep = Math.min(maxStep, limit);
    }
    if (proposedZeta > 1.0 - 1.0e-10) {
      double limit = (1.0 - 1.0e-10 - zeta) / dZeta;
      maxStep = Math.min(maxStep, Math.max(0.1, limit));
    }
    if (Math.abs(dZeta) / Math.max(zeta, 1.0e-10) > 0.3) {
      maxStep = Math.min(maxStep, 0.3 * zeta / Math.abs(dZeta));
    }

    for (int t = 0; t < p; t++) {
      x[t] = Math.max(1.0e-15, Math.min(1.0, x[t] + maxStep * step[t]));
    }
    return Math.max(1.0e-10, Math.min(1.0 - 1.0e-10, zeta + maxStep * dZeta));
  }

  /**
   * Compute initial {@code zeta = B / (n * V)} guess for the requested phase type.
   *
   * @param phase CPA phase
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param bTemp co-volume {@code B}
   * @param pt target phase type
   * @return clamped initial {@code zeta}
   */
  private static double initialZeta(PhaseSrkCPA phase, double pressure, double temperature, double bTemp,
      PhaseType pt) {
    double zeta = pt == PhaseType.GAS ? pressure * bTemp / (phase.numberOfMolesInPhase * temperature * phase.R)
        : 2.0 / (2.0 + temperature / phase.getPseudoCriticalTemperature());
    return Math.max(1.0e-8, Math.min(1.0 - 1.0e-8, zeta));
  }

  /**
   * Compute the opposite-phase restart guess for {@code zeta}.
   *
   * @param phase CPA phase
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param bTemp co-volume {@code B}
   * @param pt requested phase type
   * @return clamped restart {@code zeta}
   */
  private static double oppositePhaseZeta(PhaseSrkCPA phase, double pressure, double temperature, double bTemp,
      PhaseType pt) {
    double zeta = pt == PhaseType.GAS ? 2.0 / (2.0 + temperature / phase.getPseudoCriticalTemperature())
        : pressure * bTemp / (phase.numberOfMolesInPhase * temperature * phase.R);
    return Math.max(1.0e-8, Math.min(1.0 - 1.0e-8, zeta));
  }

  /**
   * Ensure solver work arrays are allocated for {@code p} site unknowns.
   *
   * @param p number of site unknowns
   * @param needBroyden whether Broyden history/inverse arrays are needed
   */
  private void ensureWorkArrays(int p, boolean needBroyden) {
    int dim = p + 1;
    if (workP != p) {
      xVec = new double[p];
      moles = new double[p];
      redSum = new double[p];
      residual = new double[dim];
      jacobian = new double[dim][dim];
      dx = new double[dim];
      workP = p;
      workHasBroyden = false;
    }
    if (needBroyden && !workHasBroyden) {
      residualOld = new double[dim];
      invJac = new double[dim][dim];
      invWork = new double[dim][dim];
      xOld = new double[dim];
      df = new double[dim];
      dxPrev = new double[dim];
      hdf = new double[dim];
      dxH = new double[dim];
      workHasBroyden = true;
    }
  }
}
