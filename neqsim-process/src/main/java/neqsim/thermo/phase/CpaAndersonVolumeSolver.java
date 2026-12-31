package neqsim.thermo.phase;

import neqsim.util.exception.IsNaNException;

/**
 * Nested Halley-outer / Anderson-inner CPA molar-volume solver operating on a {@link CpaSiteSpace}.
 *
 * <p>
 * Converges the association site fractions at each volume step via Anderson acceleration (mixing depth {@code m = 3})
 * with fallback to Newton {@code solveX()}, then updates {@code B / (n * V)} using Halley's method with exact implicit
 * volume derivatives from {@code initCPAMatrix(1)}. Owned via a {@code private transient} field on each
 * Anderson-accelerated CPA phase.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class CpaAndersonVolumeSolver {
  /** Anderson mixing depth (number of history vectors). */
  static final int ANDERSON_M = 3;
  /** Maximum inner site-fraction iterations per outer volume step. */
  static final int MAX_INNER_ITERS = 30;
  /** Inner fixed-point residual tolerance. */
  static final double INNER_TOL = 1.0e-12;
  /** Maximum outer Halley volume iterations. */
  static final int MAX_OUTER_ITERS = 300;
  /** Outer relative step tolerance on {@code B / (n * V)}. */
  static final double OUTER_TOL = 1.0e-10;

  // --- Cached work arrays ---
  /** Cached dimension for which work arrays were allocated. */
  private int workP = 0;
  /** Outer-loop site-fraction buffer. */
  private double[] xOuter;
  /** Cached component moles per site unknown. */
  private double[] moles;
  /** Inner interaction kernel {@code mult_b * n_b * delta / V}. */
  private double[][] klk;
  /** Current inner iterate. */
  private double[] xCurr;
  /** Fixed-point evaluation {@code f(xCurr)}. */
  private double[] fX;
  /** Current inner fixed-point residual {@code f(x) - x}. */
  private double[] gCurr;
  /** Scratch buffer for Anderson-mixed candidate iterate. */
  private double[] xNewBuf;
  /** Previous inner residual. */
  private double[] gPrev;
  /** Previous inner iterate. */
  private double[] xPrev;
  /** Circular history of residual differences. */
  private double[][] gHist;
  /** Circular history of iterate differences. */
  private double[][] xHist;
  /** Scratch normal-equation matrix for Anderson least-squares. */
  private final double[][] gtg = new double[ANDERSON_M][ANDERSON_M];
  /** Scratch Anderson mixing coefficient vector. */
  private final double[] gamma = new double[ANDERSON_M];

  // --- Last-call profiling diagnostics ---
  /** Outer Halley iterations executed in the last solve. */
  private int lastOuterIters;
  /** Total inner iterations executed in the last solve. */
  private int lastInnerIters;
  /** Inner loops converged by Anderson mixing in the last solve. */
  private int lastAndersonConverged;
  /** Inner loops that fell back to Newton {@code solveX()} in the last solve. */
  private int lastNewtonFallbacks;

  /**
   * Create an Anderson-accelerated nested CPA volume solver workspace.
   */
  CpaAndersonVolumeSolver() {
  }

  /**
   * Get outer Halley iteration count of the most recent {@link #solve} call.
   *
   * @return outer iterations executed
   */
  int getLastOuterIters() {
    return lastOuterIters;
  }

  /**
   * Get total inner site-fraction iterations of the most recent {@link #solve} call.
   *
   * @return total inner iterations executed
   */
  int getLastInnerIters() {
    return lastInnerIters;
  }

  /**
   * Get inner-loop count converged directly by Anderson mixing during the most recent {@link #solve} call.
   *
   * @return Anderson-converged inner count
   */
  int getLastAndersonConverged() {
    return lastAndersonConverged;
  }

  /**
   * Get inner-loop count that fell back to Newton {@code solveX()} during the most recent {@link #solve} call.
   *
   * @return Newton fallback count
   */
  int getLastNewtonFallbacks() {
    return lastNewtonFallbacks;
  }

  /**
   * Solve for molar volume using Halley outer iterations and Anderson-accelerated inner site-fraction iterations.
   *
   * @param phase CPA phase whose {@code deltaNog} has already been computed via {@code calcDelta()}
   * @param space prepared site-space mapping (full or reduced)
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param bTemp positive extensive co-volume {@code B}
   * @param pt target phase type
   * @param alwaysWarmup {@code true} to run {@code solveX2(10)} unconditionally before the outer loop
   * @param clampInnerInitialX {@code true} to reset out-of-range initial inner site fractions to {@code 0.5}
   * @param skipDeltaInInitCPA {@code true} to skip redundant {@code updateDeltaWithG} inside reduced
   * {@code initCPAMatrix(1)}
   * @return {@code true} if converged and finalized; {@code false} if caller should fall back to parent solver
   * @throws IsNaNException if the finalized molar volume is NaN
   */
  boolean solve(PhaseSrkCPA phase, CpaSiteSpace space, double pressure, double temperature, double bTemp, PhaseType pt,
      boolean alwaysWarmup, boolean clampInnerInitialX, boolean skipDeltaInInitCPA) throws IsNaNException {
    int p = space.getNumTypes();
    int ns = phase.getTotalNumberOfAccociationSites();

    lastOuterIters = 0;
    lastInnerIters = 0;
    lastAndersonConverged = 0;
    lastNewtonFallbacks = 0;

    ensureWorkArrays(p);

    double bonV = pt == PhaseType.GAS ? pressure * bTemp / (phase.numberOfMolesInPhase * temperature * phase.R)
        : 2.0 / (2.0 + temperature / phase.getPseudoCriticalTemperature());
    bonV = Math.max(1.0e-10, Math.min(1.0 - 1.0e-10, bonV));

    phase.setMolarVolume(bTemp / (phase.numberOfMolesInPhase * bonV));
    phase.gcpa = phase.calc_g();
    phase.gcpav = phase.calc_lngV();
    CpaSiteSpace.updateDeltaWithG(phase, ns);

    space.initializeSiteFractions(phase, xOuter, p, ns, alwaysWarmup);
    if (!alwaysWarmup) {
      space.writeSiteFractions(phase, xOuter);
    }
    space.fillMoles(phase, moles, p);

    boolean converged = false;
    for (int outer = 0; outer < MAX_OUTER_ITERS; outer++) {
      lastOuterIters++;
      double bonVold = bonV;

      double molarVol = bTemp / (phase.numberOfMolesInPhase * bonV);
      phase.setMolarVolume(molarVol);
      phase.Z = pressure * molarVol / (phase.R * temperature);

      phase.gcpa = phase.calc_g();
      if (!(phase.gcpa > 0.0)) {
        bonV = 0.99;
        molarVol = bTemp / (phase.numberOfMolesInPhase * bonV);
        phase.setMolarVolume(molarVol);
        phase.gcpa = phase.calc_g();
        if (!(phase.gcpa > 0.0)) {
          break;
        }
        phase.Z = pressure * molarVol / (phase.R * temperature);
      }
      phase.gcpav = phase.calc_lngV();
      phase.gcpavv = phase.calc_lngVV();
      phase.gcpavvv = phase.calc_lngVVV();
      CpaSiteSpace.updateDeltaWithG(phase, ns);

      lastInnerIters += solveInnerAnderson(phase, space, p, ns, clampInnerInitialX);
      phase.hcpatot = phase.calc_hCPA();

      if (skipDeltaInInitCPA) {
        space.setSkipDeltaUpdateInInitCPA(true);
        try {
          phase.initCPAMatrix(1);
        } finally {
          space.setSkipDeltaUpdateInInitCPA(false);
        }
      } else {
        phase.initCPAMatrix(1);
      }

      double bonV2 = bonV * bonV;
      double bOverN = bTemp / phase.numberOfMolesInPhase;
      double b2 = bTemp * bTemp;
      double h = bonV - bOverN * phase.dFdV() - pressure * bOverN / (phase.R * temperature);
      double dh = 1.0 + bTemp * bOverN / bonV2 * phase.dFdVdV();
      double dhh = -2.0 * bTemp * bOverN / (bonV2 * bonV) * phase.dFdVdV()
          - b2 * bOverN / (bonV2 * bonV2) * phase.dFdVdVdV();

      double d1 = -h / dh;
      if (!Double.isFinite(d1)) {
        break;
      }
      double dBonV = d1;
      double halleyCorrection = 1.0 - 0.5 * dBonV * dhh / dh;
      if (Double.isFinite(halleyCorrection) && halleyCorrection > 0.5) {
        dBonV = dBonV / halleyCorrection;
      }
      if (!Double.isFinite(dBonV)) {
        break;
      }
      if (Math.abs(dBonV) > 0.1 * bonV) {
        dBonV = Math.signum(dBonV) * 0.1 * bonV;
      }

      bonV += dBonV;
      bonV = Math.max(1.0e-10, Math.min(1.0 - 1.0e-10, bonV));

      if (Math.abs((bonV - bonVold) / bonV) < OUTER_TOL
          && (Math.abs(h) <= 1.0e-12 || Math.abs(d1) <= 1.0e-13 * Math.abs(bonV)) && outer > 2) {
        converged = true;
        break;
      }
    }

    if (!converged) {
      return false;
    }

    CpaSiteSpace.finalizeVolume(phase, pressure, temperature, bTemp, bonV, null, null);
    return true;
  }

  /**
   * Solve the fixed-point association site-fraction equations using Anderson mixing with depth {@link #ANDERSON_M}.
   *
   * @param phase CPA phase
   * @param space site-space mapping
   * @param p number of active site unknowns
   * @param ns total number of individual association sites
   * @param clampInitialX whether to reset initial values outside {@code (1e-15, 1.0)} to {@code 0.5}
   * @return number of inner iterations executed
   */
  private int solveInnerAnderson(PhaseSrkCPA phase, CpaSiteSpace space, int p, int ns, boolean clampInitialX) {
    if (p == 0) {
      return 0;
    }

    double invV = 1.0 / phase.getTotalVolume();
    space.readSiteFractions(phase, xCurr, p, ns);
    if (clampInitialX) {
      for (int t = 0; t < p; t++) {
        if (!(xCurr[t] > 1.0e-15 && xCurr[t] < 1.0)) {
          xCurr[t] = 0.5;
        }
      }
    }

    int[] rep = space.getTypeRepSite();
    int[] mult = space.getTypeMult();
    double[][] delta = phase.delta;
    for (int a = 0; a < p; a++) {
      int repA = rep[a];
      double[] klkRow = klk[a];
      for (int b = 0; b < p; b++) {
        klkRow[b] = mult[b] * moles[b] * delta[repA][rep[b]] * invV;
      }
    }

    int histWrites = 0;
    int histLen = 0;
    boolean hasPrev = false;
    int iterations = 0;

    for (int iter = 0; iter < MAX_INNER_ITERS; iter++) {
      iterations++;

      double maxG = 0.0;
      for (int a = 0; a < p; a++) {
        double sumAB = 0.0;
        double[] klkRow = klk[a];
        for (int b = 0; b < p; b++) {
          sumAB += klkRow[b] * xCurr[b];
        }
        double fa = 1.0 / (1.0 + sumAB);
        fX[a] = fa;
        double ga = fa - xCurr[a];
        gCurr[a] = ga;
        maxG = Math.max(maxG, Math.abs(ga));
      }

      if (maxG < INNER_TOL) {
        lastAndersonConverged++;
        space.writeSiteFractions(phase, xCurr);
        return iterations;
      }

      double[] xNext;
      if (hasPrev) {
        int slot = histWrites % ANDERSON_M;
        double[] gSlot = gHist[slot];
        double[] xSlot = xHist[slot];
        for (int a = 0; a < p; a++) {
          gSlot[a] = gCurr[a] - gPrev[a];
          xSlot[a] = xCurr[a] - xPrev[a];
        }
        histWrites++;
        if (histLen < ANDERSON_M) {
          histLen++;
        }

        CpaSmallLinearAlgebra.solveAndersonLeastSquares(gHist, gCurr, p, histLen, gtg, gamma);

        for (int a = 0; a < p; a++) {
          double val = xCurr[a] + gCurr[a];
          for (int i = 0; i < histLen; i++) {
            val -= gamma[i] * (xHist[i][a] + gHist[i][a]);
          }
          if (!Double.isFinite(val)) {
            val = fX[a];
          }
          xNewBuf[a] = Math.max(1.0e-15, Math.min(1.0, val));
        }
        xNext = xNewBuf;
      } else {
        xNext = fX;
      }

      System.arraycopy(gCurr, 0, gPrev, 0, p);
      System.arraycopy(xCurr, 0, xPrev, 0, p);
      hasPrev = true;
      System.arraycopy(xNext, 0, xCurr, 0, p);
    }

    lastNewtonFallbacks++;
    space.writeSiteFractions(phase, xCurr);
    phase.solveX();
    return iterations;
  }

  /**
   * Ensure Anderson work arrays are allocated for {@code p} site unknowns.
   *
   * @param p number of active site unknowns
   */
  private void ensureWorkArrays(int p) {
    if (workP != p) {
      xOuter = new double[p];
      moles = new double[p];
      klk = new double[p][p];
      xCurr = new double[p];
      fX = new double[p];
      gCurr = new double[p];
      xNewBuf = new double[p];
      gPrev = new double[p];
      xPrev = new double[p];
      gHist = new double[ANDERSON_M][p];
      xHist = new double[ANDERSON_M][p];
      workP = p;
    }
  }
}
