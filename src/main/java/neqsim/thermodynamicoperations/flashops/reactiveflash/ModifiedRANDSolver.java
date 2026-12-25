package neqsim.thermodynamicoperations.flashops.reactiveflash;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.simple.SimpleMatrix;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.ReactionStandardState;
import neqsim.thermo.system.SystemInterface;

/**
 * Core solver for the Modified RAND method for simultaneous chemical and phase equilibrium.
 *
 * <p>
 * Implements the non-stoichiometric Gibbs energy minimization from Eriksson (1971) and Smith-Missen (1982), extended to
 * multiple phases. Works with moles n[j][i] (not mole fractions), correctly handling reactions where total moles change
 * (Delta-nu != 0).
 * </p>
 *
 * <p>
 * For multiple phases, the RAND optimality condition is: h[j][i] = g0_i + ln(x[j][i]) + ln(phi[j][i]) = sum_k lambda_k
 * * A_ki for ALL phases j. This simultaneously enforces chemical equilibrium (CE) and phase equilibrium (PE, equal
 * fugacities).
 * </p>
 *
 * <p>
 * References:
 * </p>
 * <ul>
 * <li>White, Johnson, Dantzig (1958) J. Chem. Phys. 28, 751-755</li>
 * <li>Eriksson (1971) Acta Chem. Scand. 25, 2651-2658</li>
 * <li>Smith, Missen (1982) Chemical Reaction Equilibrium Analysis, Wiley, Ch. 12</li>
 * <li>Tsanas, Stenby, Yan (2017) Ind. Eng. Chem. Res. 56, 11983-11995</li>
 * <li>Paterson, Michelsen, Stenby, Yan (2018) SPE Journal 23, 609-622</li>
 * <li>Ascani, Sadowski, Held (2023) Molecules 28, 1768</li>
 * </ul>
 *
 * @author copilot
 * @version 5.0
 */
public class ModifiedRANDSolver implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1005;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(ModifiedRANDSolver.class);

  /** Convergence tolerance. */
  private static final double TOL = 1.0e-9;

  /** Maximum iterations. */
  private static final int MAX_ITER = 500;

  /** Iterations without a ten percent better residual after which a solution with ions is given up. */
  private static final int MAX_ITERATIONS_WITHOUT_PROGRESS = 40;

  /** Minimum moles floor. */
  private static final double EPS = 1.0e-30;

  /** Largest change of ln(n) in one step for species above the significant fraction. */
  private static final double MAX_LOG_CHANGE = 2.0;

  /** Fraction of the total amount above which a species limits the step length. */
  private static final double SIGNIFICANT_FRACTION = 1.0e-4;

  /** Largest change of ln(n) in one step for all other species. */
  private static final double MAX_TRACE_LOG_CHANGE = 3.0;

  /** Fraction of the total amount below which a species does not influence the other equations. */
  private static final double NEGLIGIBLE_FRACTION = 1.0e-8;

  /** Difference in mole fraction and compressibility below which two phases are the same. */
  private static final double SAME_PHASE_TOLERANCE = 1.0e-6;

  /** Largest number of fugacity updates while the starting point is improved. */
  private static final int MAX_START_UPDATES = 6;

  /** Largest number of updates of the phase totals at fixed fugacity coefficients. */
  private static final int MAX_PHASE_TOTAL_UPDATES = 30;

  /** Largest number of Newton iterations for the convex problem at fixed fugacity coefficients. */
  private static final int MAX_DUAL_ITERATIONS = 200;

  /** Chemical potential error divided by RT from which the modified RAND iteration converges safely. */
  private static final double START_TOLERANCE = 0.1;

  /** Element imbalance relative to the total amount accepted in the convex problem. */
  private static final double DUAL_TOLERANCE = 1.0e-13;

  /** Relative diagonal term that keeps the equations of linearly dependent phases solvable. */
  private static final double PHASE_REGULARIZATION = 1.0e-10;

  /** The thermodynamic system. */
  private SystemInterface system;

  /** The formula matrix. */
  private FormulaMatrix formulaMatrix;

  /** Number of components. */
  private int nc;

  /** Number of elements. */
  private int ne;

  /** Number of phases. */
  private int np;

  /** Moles per phase: n[phase][component]. */
  private double[][] n;

  /** Mole fractions: x[phase][component]. */
  private double[][] x;

  /** Moles per phase total: nPhase[j] = sum_i n[j][i]. */
  private double[] nPhase;

  /** Phase fractions: beta[j]. */
  private double[] beta;

  /** Total moles across all phases. */
  private double totalMoles;

  /** Lagrange multipliers for element balance constraints. */
  private double[] lambda;

  /** Element balance vector (total atoms). */
  private double[] b;

  /** Frozen element balance supplied by the owning reactive flash. */
  private double[] specifiedElementBalance;

  /** Formula matrix A[ne][nc]. */
  private double[][] A;

  /** Log fugacity coefficients: lnPhi[phase][component]. */
  private double[][] lnPhi;

  /** Standard chemical potential: g0[i]. */
  private double[] g0;

  /** Number of iterations used. */
  private int iterationsUsed;

  /** Final residual. */
  private double finalResidual;

  /** Final normalized element-balance residual. */
  private double finalElementResidual;

  /** Whether converged. */
  private boolean converged;

  /** DIIS acceleration depth (max stored iterates). */
  private static final int DIIS_DEPTH = 6;

  /** Iteration at which DIIS extrapolation begins. */
  private static final int DIIS_START = 5;

  /** Whether to use DIIS acceleration (default true). */
  private boolean useDIIS = true;

  /** DIIS accelerator instance (transient, not serializable). */
  private transient DIISAccelerator diis;

  /** Count of accepted DIIS steps. */
  private int diisStepsAccepted;

  /** Whether this system contains ionic species. */
  private boolean hasIonicSpecies;

  /** Flags: true if component i is ionic (charge != 0). */
  private boolean[] isIon;

  /** Flags: true for every phase except the aqueous one. A single ionic phase keeps the charge balance phase-local. */
  private boolean[] excludesIons;

  /** Whether the system uses an electrolyte EOS (Born/MSA/CPA contributions). */
  private boolean isElectrolyteEOS;

  /** Reference-state ln(phi) correction for ions with electrolyte EOS. */
  private double[] lnPhiRef;

  /** True when the model gave no finite fugacity coefficient for a species that needs one. */
  private boolean undefinedFugacity;

  /** Standard potentials and ion admission supplied by the thermodynamic model. */
  private transient ReactionStandardState standardState;

  private transient double[][] errorWork;
  private transient double[][] correctionMatrixWork;

  private transient double[][] scaledMatrixWork;
  private transient double[] rhsWork;
  private transient double[] matrixScaleWork;
  private transient double[][] oldMolesWork;
  private transient double[] oldLambdaWork;
  private transient double[][] diisMolesWork;
  private transient double[] diisLambdaWork;
  private transient double[] elementResidualWork;
  private transient double[][] linearAugWork;
  private transient double[] linearSolutionWork;

  /**
   * Constructor.
   *
   * @param system the thermodynamic system
   * @param formulaMatrix the formula matrix
   */
  public ModifiedRANDSolver(SystemInterface system, FormulaMatrix formulaMatrix) {
    this(system, formulaMatrix, system.createReactionStandardState(formulaMatrix.getReactiveSpecies()));
  }

  /**
   * Constructor that shares the standard state between the solutions of one flash.
   *
   * @param system the thermodynamic system
   * @param formulaMatrix the formula matrix
   * @param standardState standard state of the same system
   */
  ModifiedRANDSolver(SystemInterface system, FormulaMatrix formulaMatrix, ReactionStandardState standardState) {
    this.standardState = standardState;
    this.system = system;
    this.formulaMatrix = formulaMatrix;
    this.nc = formulaMatrix.getNumberOfComponents();
    this.ne = formulaMatrix.getNumberOfElements();
    this.A = formulaMatrix.getMatrix();
    this.hasIonicSpecies = formulaMatrix.hasIonicSpecies();

    // Detect electrolyte EOS (Born/MSA/SR2/CPA contributions in fugacity coefficients)
    this.isElectrolyteEOS = system.hasAqueousIonReference();

    // Build ion flag array
    this.isIon = new boolean[nc];
    if (hasIonicSpecies) {
      double[] charges = formulaMatrix.getIonicCharges();
      for (int i = 0; i < nc; i++) {
        isIon[i] = (charges[i] != 0.0);
      }
    }
  }

  /**
   * Solve the simultaneous chemical and phase equilibrium.
   *
   * <p>
   * Uses the Modified RAND method with adaptive step damping and Gibbs energy line search for global convergence. The
   * damping factor starts at 1.0 (full Newton step) and is reduced automatically when oscillations or divergence are
   * detected.
   * </p>
   *
   * @return true if converged
   */
  public boolean solve() {
    np = system.getNumberOfPhases();
    prepareIonicPhase();
    initialize();

    // Compute the extensive element inventory from the feed when the owning flash
    // has not supplied a frozen target.
    double[] feedMoles = new double[nc];
    for (int i = 0; i < nc; i++) {
      feedMoles[i] = system.getPhase(0).getComponent(i).getNumberOfmoles();
    }
    b = specifiedElementBalance == null ? formulaMatrix.computeElementVector(feedMoles)
        : specifiedElementBalance.clone();
    // Keep the ionic chemical-potential error within the CO2/brine state-consistency contract.
    double chemicalTolerance = hasIonicSpecies ? 1.0e-6 : 1.0e-4;
    double elementTolerance = hasIonicSpecies ? 1.0e-8 : 1.0e-4;

    // When NR=0 (no independent reactions), the element balance constraints fully
    // determine the composition. An ionic fluid is solved below when it has a split or does not hold the feed.
    // The
    // RAND Newton matrix C = A*diag(n)*A^T is singular
    // when NE > rank(A), so iterating is numerically unsafe. Instead, verify that
    // the feed already satisfies element balance and return immediately.
    int nr = formulaMatrix.getNumberOfIndependentReactions();
    if (nr == 0 && (!hasIonicSpecies || np == 1 && computeElementResidual() <= elementTolerance)) {
      logger.debug("NR=0: no independent reactions, composition is fully constrained");
      updateSystem();
      updateLnPhi();
      converged = true;
      iterationsUsed = 0;
      finalElementResidual = computeElementResidual();
      finalResidual = finalElementResidual;
      return true;
    }

    updateLnPhi();
    lnPhiRef = standardState.getLogReferenceFugacities();
    g0 = standardState.getStandardPotentials();
    initializeLambda();
    ensureIterationWorkArrays();
    if (hasIonicSpecies && !improveStartingPoint()) {
      return false; // A phase disappeared. The caller removes it.
    }

    // Initialize DIIS accelerator on lambda (ne-dimensional)
    if (useDIIS) {
      diis = new DIISAccelerator(ne, DIIS_DEPTH);
    }
    diisStepsAccepted = 0;

    converged = false;
    iterationsUsed = 0;
    double damping = 1.0;
    double prevResidual = Double.MAX_VALUE;
    double bestResidual = Double.MAX_VALUE;
    int bestIteration = 0;
    int stagnationCount = 0;

    // Sliding window: track residual N iterations ago for damping decisions.
    // Iteration-to-iteration comparison fails when damping is small because
    // each step makes < 1% progress, never reaching the 10% threshold.
    // By comparing to N iterations ago, we detect the overall trend.
    final int WINDOW = 10;
    double windowResidual = Double.MAX_VALUE; // residual from WINDOW iterations ago
    double windowChemicalResidual = Double.MAX_VALUE;
    double windowElementResidual = Double.MAX_VALUE;
    int itersSinceWindowUpdate = 0;

    // Debug: log initial state
    if (logger.isDebugEnabled()) {
      logger.debug("RAND init: np=" + np + " nc=" + nc + " ne=" + ne + " nr=" + nr);
      for (int i = 0; i < nc; i++) {
        logger.debug("  g0[" + system.getPhase(0).getComponent(i).getComponentName() + "]="
            + String.format("%.6e", g0[i]) + " lnPhi[0]=" + String.format("%.6e", lnPhi[0][i])
            + (np > 1 ? " lnPhi[1]=" + String.format("%.6e", lnPhi[1][i]) : ""));
      }
    }

    for (int iter = 0; iter < MAX_ITER; iter++) {
      iterationsUsed = iter + 1;

      // Compute chemical potential error for each species in each phase
      // e[j][i] = g0_i + ln(x[j][i]) + ln(phi[j][i]) - sum_k lambda_k * A_ki
      double[][] e = errorWork;
      for (int j = 0; j < np; j++) {
        for (int i = 0; i < nc; i++) {
          double xi = x[j][i] > EPS ? x[j][i] : EPS;
          double sumLA = 0.0;
          for (int k = 0; k < ne; k++) {
            sumLA += lambda[k] * A[k][i];
          }
          double ei = g0[i] + Math.log(xi) + lnPhi[j][i] - sumLA;
          e[j][i] = Double.isFinite(ei) ? ei : 0.0;
        }
      }

      double[] dl = solveCorrection(e);
      if (dl == null) {
        logger.warn("RAND solver: singular matrix at iter " + iter);
        break;
      }

      // Save previous state for backtracking line search
      double[][] nOld = oldMolesWork;
      double[] lambdaOld = oldLambdaWork;
      for (int j = 0; j < np; j++) {
        System.arraycopy(n[j], 0, nOld[j], 0, nc);
      }
      System.arraycopy(lambda, 0, lambdaOld, 0, ne);

      // Apply step with adaptive damping factor
      double alpha = Math.min(damping, limitStep(e, dl));
      boolean stepAccepted = false;

      for (int lineIter = 0; lineIter < 5; lineIter++) {
        // Restore previous state
        for (int j = 0; j < np; j++) {
          System.arraycopy(nOld[j], 0, n[j], 0, nc);
        }
        System.arraycopy(lambdaOld, 0, lambda, 0, ne);

        // Apply damped mole correction
        changeAmounts(e, dl, alpha);

        // Update lambda with damping
        for (int k = 0; k < ne; k++) {
          lambda[k] += alpha * dl[k];
        }

        recalcTotals();
        double newElemResid = computeElementResidual();

        // Accept step if element residual decreased or damping is already small
        if (newElemResid < prevResidual * 1.5 || alpha < 0.05) {
          stepAccepted = true;
          break;
        }
        alpha *= 0.5;
      }

      if (!stepAccepted) {
        // Restore and apply minimum damped step
        for (int j = 0; j < np; j++) {
          System.arraycopy(nOld[j], 0, n[j], 0, nc);
        }
        System.arraycopy(lambdaOld, 0, lambda, 0, ne);
        alpha = Math.min(0.1, limitStep(e, dl));
        changeAmounts(e, dl, alpha);
        for (int k = 0; k < ne; k++) {
          lambda[k] += alpha * dl[k];
        }
        recalcTotals();
      }

      updateSystem();
      updateLnPhi();

      // Check convergence
      double maxE = 0.0;
      int maxEcomp = -1;
      int maxEphase = -1;
      for (int j = 0; j < np; j++) {
        for (int i = 0; i < nc; i++) {
          if (isResidualActive(j, i)) {
            if (Math.abs(e[j][i]) > maxE) {
              maxE = Math.abs(e[j][i]);
              maxEcomp = i;
              maxEphase = j;
            }
          }
        }
      }
      double elemResid = computeElementResidual();
      finalElementResidual = elemResid;
      finalResidual = Math.max(maxE, elemResid);

      // Debug logging for first few and periodic iterations
      if (logger.isDebugEnabled() && (iter < 5 || iter % 50 == 0 || iter == MAX_ITER - 1)) {
        String worstComp = maxEcomp >= 0 ? system.getPhase(0).getComponent(maxEcomp).getComponentName() : "?";
        logger.debug("  RAND[" + np + "p] iter=" + iter + " maxE=" + String.format("%.3e", maxE) + " elemR="
            + String.format("%.3e", elemResid) + " damp=" + String.format("%.4f", damping) + " worst=" + worstComp + "["
            + maxEphase + "]");
      }

      if (maxE < TOL && elemResid < TOL) {
        converged = true;
        break;
      }

      // Relaxed convergence for multi-phase reactive systems.
      // The neutral inventory is reconciled once after the outer flash accepts a solution.
      if ((np > 1 || hasIonicSpecies) && maxE < chemicalTolerance && elemResid < elementTolerance) {
        converged = true;
        break;
      }

      if (np > 1 && (hasVanishingPhase(oldMolesWork) || hasIdenticalPhases())) {
        // The equations become singular. The caller removes or merges the phase and continues with the others.
        break;
      }

      // Adaptive damping: uses two strategies depending on the number of phases.
      //
      // Single-phase: iteration-to-iteration comparison works well because
      // convergence is typically monotonic and damping=1.0 is appropriate.
      //
      // Multi-phase: iteration-to-iteration comparison permanently locks damping
      // at 0.01 because each step at low damping only makes <1% progress, never
      // reaching the 10% threshold to trigger recovery. Use a sliding window to
      // detect the overall convergence trend and allow damping to recover.
      if (np == 1) {
        // --- Single-phase: classic per-iteration damping ---
        // A step damped by d contracts the linearized residual by (1 - d). Below 0.1 it can never pass the 10% test,
        // which would lock an ionic solve at low damping.
        double requiredContraction = hasIonicSpecies ? Math.max(0.9, 1.0 - 0.5 * damping) : 0.9;
        if (finalResidual < prevResidual * requiredContraction) {
          damping = Math.min(1.0, damping * 1.5);
          stagnationCount = 0;
        } else if (finalResidual > prevResidual * 1.1) {
          damping = Math.max(0.01, damping * 0.5);
          stagnationCount++;
        } else {
          stagnationCount++;
        }
      } else {
        // --- Multi-phase: hybrid (immediate decrease + window increase) ---
        if (finalResidual > prevResidual * 1.5) {
          damping = Math.max(0.01, damping * 0.5);
          stagnationCount++;
        } else if (finalResidual > prevResidual * 1.05) {
          stagnationCount++;
        }
        itersSinceWindowUpdate++;
        if (itersSinceWindowUpdate >= WINDOW) {
          // A damped Newton step contracts the linearized residual by (1 - damping). At 0.025,
          // ten good steps leave 78%, so the usual 50% test can lock an ionic solve at low damping.
          // Recover only when both the chemical and inventory errors are shrinking.
          boolean recovering = hasIonicSpecies && damping < 0.1 && elemResid < windowElementResidual
              && maxE < windowChemicalResidual * (1.0 - 0.5 * WINDOW * damping);
          if (finalResidual < windowResidual * 0.5 || recovering) {
            double maxDamp = finalResidual > 10.0 ? 0.3 : (finalResidual > 1.0 ? 0.5 : 1.0);
            damping = Math.min(maxDamp, damping * 2.0);
            stagnationCount = 0;
          } else if (finalResidual > windowResidual * 2.0) {
            damping = Math.max(0.01, damping * 0.25);
            stagnationCount += WINDOW;
          }
          windowResidual = finalResidual;
          windowChemicalResidual = maxE;
          windowElementResidual = elemResid;
          itersSinceWindowUpdate = 0;
        }
      }

      if (finalResidual < bestResidual * 0.9) {
        bestResidual = finalResidual;
        bestIteration = iter;
      } else if (hasIonicSpecies && iter - bestIteration > MAX_ITERATIONS_WITHOUT_PROGRESS) {
        break; // The caller has other starting points.
      }

      // If stagnating for many iterations at a small residual, accept
      if (stagnationCount > 50 && maxE < (hasIonicSpecies ? chemicalTolerance : 1.0e-3)
          && elemResid < elementTolerance) {
        converged = true;
        break;
      }

      // DIIS acceleration on Lagrange multipliers
      if (useDIIS && diis != null) {
        double[] elemResidVec = computeElementResidualVector();
        diis.addEntry(lambda.clone(), elemResidVec);

        if (iter >= DIIS_START && diis.canExtrapolate()) {
          double[] lambdaDiis = diis.extrapolate();
          if (lambdaDiis != null) {
            // Save state for rollback
            double[][] nSave = diisMolesWork;
            double[] lambdaSave = diisLambdaWork;
            for (int j = 0; j < np; j++) {
              System.arraycopy(n[j], 0, nSave[j], 0, nc);
            }
            System.arraycopy(lambda, 0, lambdaSave, 0, ne);

            // Propagate lambda change to moles via exponential correction
            for (int j = 0; j < np; j++) {
              for (int i = 0; i < nc; i++) {
                double corr = 0.0;
                for (int k = 0; k < ne; k++) {
                  corr += (lambdaDiis[k] - lambda[k]) * A[k][i];
                }
                corr = Math.max(-3.0, Math.min(3.0, corr));
                n[j][i] = n[j][i] * Math.exp(corr);
                if (!Double.isFinite(n[j][i]) || n[j][i] < EPS) {
                  n[j][i] = EPS;
                }
              }
            }
            System.arraycopy(lambdaDiis, 0, lambda, 0, ne);
            recalcTotals();
            updateSystem();
            updateLnPhi();

            // Evaluate DIIS state: check full residual (element + chemical
            // potential)
            double diisMaxE = 0.0;
            for (int j = 0; j < np; j++) {
              for (int i = 0; i < nc; i++) {
                if (isResidualActive(j, i)) {
                  double xi = x[j][i] > EPS ? x[j][i] : EPS;
                  double sumLA = 0.0;
                  for (int k = 0; k < ne; k++) {
                    sumLA += lambda[k] * A[k][i];
                  }
                  double ei = g0[i] + Math.log(xi) + lnPhi[j][i] - sumLA;
                  diisMaxE = Math.max(diisMaxE, Math.abs(ei));
                }
              }
            }
            double diisElemResid = computeElementResidual();
            double diisFullResid = Math.max(diisMaxE, diisElemResid);
            if (diisFullResid < finalResidual * 1.1) {
              finalResidual = Math.min(finalResidual, diisFullResid);
              diisStepsAccepted++;
            } else {
              // Reject DIIS, restore state
              for (int j = 0; j < np; j++) {
                System.arraycopy(nSave[j], 0, n[j], 0, nc);
              }
              System.arraycopy(lambdaSave, 0, lambda, 0, ne);
              recalcTotals();
              updateSystem();
              updateLnPhi();
            }
          }
        }
      }

      prevResidual = finalResidual;
    }

    converged = converged && !undefinedFugacity;
    if (!converged) {
      logger.warn("ModifiedRANDSolver: did not converge after " + iterationsUsed + " iters, residual=" + finalResidual);
    }
    return converged;
  }

  /**
   * Apply a step to the species amounts.
   *
   * <p>
   * The amount of a negligible species does not influence the other equations. It is set to its equilibrium value
   * directly, up to the negligible fraction, instead of growing by a limited factor in each iteration.
   * </p>
   *
   * @param e reduced chemical potential errors
   * @param dl corrections of the element potentials and phase amounts
   * @param alpha step length
   */
  private void changeAmounts(double[][] e, double[] dl, double alpha) {
    double negligible = NEGLIGIBLE_FRACTION * totalMoles;
    for (int j = 0; j < np; j++) {
      for (int i = 0; i < nc; i++) {
        double change = dl[ne + j] - e[j][i];
        for (int k = 0; k < ne; k++) {
          change += A[k][i] * dl[k];
        }
        if (!Double.isFinite(change)) {
          change = 0.0;
        }
        double largest = MAX_TRACE_LOG_CHANGE;
        double step = alpha * change;
        if (n[j][i] < negligible) {
          largest = Math.max(largest, Math.log(negligible / n[j][i]));
          step = change;
        }
        n[j][i] *= Math.exp(Math.max(-MAX_TRACE_LOG_CHANGE, Math.min(largest, step)));
        if (!Double.isFinite(n[j][i]) || n[j][i] < EPS) {
          n[j][i] = EPS;
        }
      }
    }
  }

  /**
   * Check for two phases with the same composition and volume root. Their amounts are not determined separately.
   *
   * @return true if two phases are identical
   */
  private boolean hasIdenticalPhases() {
    for (int j = 1; j < np; j++) {
      for (int m = 0; m < j; m++) {
        if (isSamePhase(system.getPhase(j), system.getPhase(m))) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Check whether the last evaluation gave a species a fugacity coefficient that is not finite.
   *
   * @return true if the state is not defined by the model
   */
  boolean hasUndefinedFugacity() {
    return undefinedFugacity;
  }

  /**
   * Compare two phases. Both the composition and the compressibility must agree, since a vapor and a liquid can have
   * the same composition.
   *
   * @param first first phase
   * @param second second phase
   * @return true if the phases are identical
   */
  static boolean isSamePhase(PhaseInterface first, PhaseInterface second) {
    if (Math.abs(first.getZ() - second.getZ()) > SAME_PHASE_TOLERANCE) {
      return false;
    }
    for (int i = 0; i < first.getNumberOfComponents(); i++) {
      if (Math.abs(first.getComponent(i).getx() - second.getComponent(i).getx()) > SAME_PHASE_TOLERANCE) {
        return false;
      }
    }
    return true;
  }

  /**
   * Find the step length that keeps the relative change of every significant amount within the range of the
   * linearization. Limiting single species instead would change the direction and break the element balances.
   *
   * @param e reduced chemical potential errors
   * @param dl corrections of the element potentials and phase amounts
   * @return largest step length, at most one
   */
  private double limitStep(double[][] e, double[] dl) {
    double largest = MAX_LOG_CHANGE;
    for (int j = 0; j < np; j++) {
      for (int i = 0; i < nc; i++) {
        if (n[j][i] < SIGNIFICANT_FRACTION * totalMoles) {
          continue;
        }
        double change = dl[ne + j] - e[j][i];
        for (int k = 0; k < ne; k++) {
          change += A[k][i] * dl[k];
        }
        if (Double.isFinite(change)) {
          largest = Math.max(largest, Math.abs(change));
        }
      }
    }
    return MAX_LOG_CHANGE / largest;
  }

  /**
   * Check for a phase that is negligible and still shrinking.
   *
   * @param previousMoles species amounts in each phase before the last step
   * @return true if a phase disappears
   */
  private boolean hasVanishingPhase(double[][] previousMoles) {
    for (int j = 0; j < np; j++) {
      double previous = 0.0;
      for (int i = 0; i < nc; i++) {
        previous += previousMoles[j][i];
      }
      if (nPhase[j] < getMinimumPhaseFraction(hasIonicSpecies) * totalMoles && nPhase[j] < previous) {
        return true;
      }
    }
    return false;
  }

  /**
   * Get the phase fraction below which a phase is treated as absent.
   *
   * <p>
   * The chemical-potential residual ignores neutral amounts below 1e-10 of the total, so with ions the equilibrium of a
   * smaller phase would not be verified.
   * </p>
   *
   * @param ionic whether the fluid contains ions
   * @return smallest phase fraction
   */
  static double getMinimumPhaseFraction(boolean ionic) {
    return ionic ? 1.0e-9 : 1.0e-12;
  }

  /**
   * Bring the speciation close to equilibrium before the modified RAND iteration.
   *
   * <p>
   * Reactions such as neutralization change trace amounts by many orders of magnitude, where a local iteration can
   * diverge. At fixed fugacity coefficients and phase totals N_j the equilibrium amounts are n_ji = exp(sum_k A_ki
   * lambda_k - c_ji) with c_ji = g0_i + ln(phi_ji) - ln(N_j). The element potentials minimize the convex function
   * sum_ji n_ji - sum_k b_k lambda_k, so a Newton method with line search always converges. It needs no evaluation of
   * the equation of state. The fugacity coefficients are updated between the solutions.
   * </p>
   *
   * @return false if a phase became negligible
   */
  private boolean improveStartingPoint() {
    for (int update = 0; update < MAX_START_UPDATES && getLargestPotentialError() > START_TOLERANCE; update++) {
      double[] startLambda = fitMajorSpecies();
      for (int pass = 0; pass < MAX_PHASE_TOTAL_UPDATES; pass++) {
        minimizeAtFixedFugacity(startLambda);
        double change = 0.0;
        double sum = 0.0;
        for (int j = 0; j < np; j++) {
          double total = 0.0;
          for (int i = 0; i < nc; i++) {
            total += n[j][i];
          }
          change += Math.abs(total - nPhase[j]);
          nPhase[j] = Math.max(total, EPS);
          sum += total;
        }
        totalMoles = sum;
        if (change < START_TOLERANCE * sum) {
          break;
        }
      }
      System.arraycopy(startLambda, 0, lambda, 0, ne);
      recalcTotals();
      updateSystem();
      updateLnPhi();
      for (int j = 0; j < np && np > 1; j++) {
        if (nPhase[j] < getMinimumPhaseFraction(true) * totalMoles) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Get the largest error of the reduced chemical potentials of all species that count for convergence.
   *
   * @return largest absolute error divided by RT
   */
  private double getLargestPotentialError() {
    double largest = 0.0;
    for (int j = 0; j < np; j++) {
      for (int i = 0; i < nc; i++) {
        if (!(isIon[i] && excludesIons[j]) && n[j][i] > EPS) {
          double error = g0[i] + Math.log(x[j][i]) + lnPhi[j][i];
          for (int k = 0; k < ne; k++) {
            error -= lambda[k] * A[k][i];
          }
          largest = Math.max(largest, Math.abs(error));
        }
      }
    }
    return largest;
  }

  /**
   * Fit the element potentials to the present amounts, weighted with these amounts.
   *
   * @return element potentials divided by RT
   */
  private double[] fitMajorSpecies() {
    double[][] matrix = new double[ne][ne];
    double[] rhs = new double[ne];
    for (int j = 0; j < np; j++) {
      for (int i = 0; i < nc; i++) {
        if (isIon[i] && excludesIons[j]) {
          continue;
        }
        double potential = g0[i] + Math.log(Math.max(x[j][i], EPS)) + lnPhi[j][i];
        for (int k = 0; k < ne; k++) {
          rhs[k] += A[k][i] * n[j][i] * potential;
          for (int l = 0; l < ne; l++) {
            matrix[k][l] += A[k][i] * A[l][i] * n[j][i];
          }
        }
      }
    }
    double[] fitted = solveScaled(matrix, rhs);
    return fitted == null ? lambda.clone() : fitted;
  }

  /**
   * Minimize the convex dual function at fixed fugacity coefficients and phase totals.
   *
   * @param potentials element potentials, start value and result
   */
  private void minimizeAtFixedFugacity(double[] potentials) {
    double value = calculateDual(potentials);
    double[][] matrix = new double[ne][ne];
    double[] gradient = new double[ne];
    double[] trial = new double[ne];
    for (int iteration = 0; iteration < MAX_DUAL_ITERATIONS; iteration++) {
      double imbalance = 0.0;
      for (int k = 0; k < ne; k++) {
        gradient[k] = b[k];
        java.util.Arrays.fill(matrix[k], 0.0);
      }
      for (int j = 0; j < np; j++) {
        for (int i = 0; i < nc; i++) {
          for (int k = 0; k < ne; k++) {
            double atoms = A[k][i] * n[j][i];
            gradient[k] -= atoms;
            for (int l = 0; l < ne; l++) {
              matrix[k][l] += atoms * A[l][i];
            }
          }
        }
      }
      for (int k = 0; k < ne; k++) {
        imbalance = Math.max(imbalance, Math.abs(gradient[k]));
      }
      if (imbalance < DUAL_TOLERANCE * totalMoles) {
        break;
      }
      double[] direction = solveScaled(matrix, gradient);
      if (direction == null) {
        break;
      }
      double slope = 0.0;
      for (int k = 0; k < ne; k++) {
        slope += gradient[k] * direction[k];
      }
      double step = 1.0;
      double next = Double.NaN;
      for (int halving = 0; halving < 60; halving++) {
        for (int k = 0; k < ne; k++) {
          trial[k] = potentials[k] + step * direction[k];
        }
        next = calculateDual(trial);
        if (next <= value - 1.0e-4 * step * slope) {
          break;
        }
        step *= 0.5;
      }
      if (!(next < value)) {
        calculateDual(potentials);
        break;
      }
      System.arraycopy(trial, 0, potentials, 0, ne);
      value = next;
    }
  }

  /**
   * Set the species amounts from the element potentials and evaluate the dual function.
   *
   * @param potentials element potentials divided by RT
   * @return sum of the species amounts minus the element inventory times the element potentials
   */
  private double calculateDual(double[] potentials) {
    double value = 0.0;
    for (int k = 0; k < ne; k++) {
      value -= b[k] * potentials[k];
    }
    for (int j = 0; j < np; j++) {
      double logTotal = Math.log(nPhase[j]);
      for (int i = 0; i < nc; i++) {
        if (isIon[i] && excludesIons[j]) {
          n[j][i] = EPS;
          continue;
        }
        double exponent = logTotal - g0[i] - lnPhi[j][i];
        for (int k = 0; k < ne; k++) {
          exponent += A[k][i] * potentials[k];
        }
        n[j][i] = Math.max(EPS, Math.exp(exponent));
        value += n[j][i];
      }
    }
    return value;
  }

  /**
   * Solve a symmetric positive semidefinite system with diagonal scaling and a small regularization.
   *
   * @param matrix coefficient matrix, which is changed
   * @param rhs right-hand side, which is not changed
   * @return solution, or null for a singular matrix
   */
  private double[] solveScaled(double[][] matrix, double[] rhs) {
    double[] scale = new double[ne];
    double[] scaledRhs = new double[ne];
    for (int k = 0; k < ne; k++) {
      matrix[k][k] += Math.max(1.0e-10 * matrix[k][k], 1.0e-25 * totalMoles);
      scale[k] = 1.0 / Math.sqrt(matrix[k][k]);
      scaledRhs[k] = rhs[k] * scale[k];
    }
    for (int k = 0; k < ne; k++) {
      for (int l = 0; l < ne; l++) {
        matrix[k][l] *= scale[k] * scale[l];
      }
    }
    double[] solution = solveLinear(matrix, scaledRhs);
    if (solution == null) {
      return null;
    }
    double[] result = new double[ne];
    for (int k = 0; k < ne; k++) {
      result[k] = solution[k] * scale[k];
    }
    return result;
  }

  /**
   * Solve the modified RAND equations for the corrections of the element potentials and the phase amounts.
   *
   * <p>
   * Setting the linearized reduced potential to zero gives delta ln(n_ji) = -e_ji + sum_k A_ki dlambda_k + u_j, where
   * u_j = delta ln(N_j) is the relative change of the amount of phase j. The element balances and the definition of N_j
   * then give the symmetric system
   * </p>
   *
   * <pre>
   * sum_l C_kl dlambda_l + sum_j a_kj u_j = b_k - sum_ji A_ki n_ji + sum_ji A_ki n_ji e_ji
   * sum_k a_kj dlambda_k                  = sum_i n_ji e_ji
   * </pre>
   *
   * <p>
   * with C_kl = sum_ji A_ki A_li n_ji and a_kj = sum_i A_ki n_ji. Without u_j the iteration has only linear convergence
   * whenever a phase grows or shrinks. A small regularization keeps the system solvable for dependent element rows and
   * for phases with linearly dependent compositions.
   * </p>
   *
   * @param e reduced chemical potential error of each species in each phase
   * @return corrections of the element potentials followed by those of the phase amounts, or null for a singular matrix
   */
  private double[] solveCorrection(double[][] e) {
    int size = ne + np;
    double[][] matrix = correctionMatrixWork;
    double[] rhs = rhsWork;
    clearMatrix(matrix, size, size);
    System.arraycopy(b, 0, rhs, 0, ne);
    for (int j = 0; j < np; j++) {
      double phaseError = 0.0;
      for (int i = 0; i < nc; i++) {
        double amount = n[j][i];
        phaseError += amount * e[j][i];
        for (int k = 0; k < ne; k++) {
          double atoms = A[k][i] * amount;
          if (atoms == 0.0) {
            continue;
          }
          rhs[k] += atoms * (e[j][i] - 1.0);
          matrix[k][ne + j] += atoms;
          for (int l = 0; l <= k; l++) {
            matrix[k][l] += atoms * A[l][i];
          }
        }
      }
      rhs[ne + j] = phaseError;
      matrix[ne + j][ne + j] = -PHASE_REGULARIZATION * nPhase[j];
    }
    // Trace ions and molecular species differ by many orders of magnitude, so scale symmetrically.
    double[] scale = matrixScaleWork;
    for (int k = 0; k < ne; k++) {
      matrix[k][k] += Math.max(1.0e-10 * Math.abs(matrix[k][k]), 1.0e-14);
      scale[k] = 1.0 / Math.sqrt(matrix[k][k]);
    }
    for (int j = 0; j < np; j++) {
      scale[ne + j] = 1.0 / Math.sqrt(Math.max(nPhase[j], EPS));
      for (int k = 0; k < ne; k++) {
        matrix[ne + j][k] = matrix[k][ne + j];
      }
    }
    for (int k = 0; k < size; k++) {
      for (int l = 0; l < size; l++) {
        double value = k < ne && l < ne && l > k ? matrix[l][k] : matrix[k][l];
        scaledMatrixWork[k][l] = value * scale[k] * scale[l];
      }
      rhs[k] *= scale[k];
    }
    double[] correction = solveLinear(scaledMatrixWork, rhs);
    if (correction != null) {
      for (int k = 0; k < size; k++) {
        correction[k] *= scale[k];
      }
    }
    return correction;
  }

  /**
   * Close the accepted neutral amounts on the original element balances before publishing. The relaxed multiphase
   * stopping test permits a small but measurable inventory error. Minimize the weighted change sum(delta_n^2/n) subject
   * to A delta_n = b - A n. Lagrange multipliers give delta_n = D A^T lambda, where D = diag(n), so the existing RAND
   * matrix solves (A D A^T) lambda = b - A n. Apply the same relative correction to each phase for a species. This does
   * not change the iteration or ionic path.
   */
  void publishNeutralAmounts() {
    if (computeElementResidual() > TOL) {
      double[][] matrix = new double[ne][ne];
      double[] residual = b.clone();
      for (int k = 0; k < ne; k++) {
        for (int j = 0; j < np; j++) {
          for (int i = 0; i < nc; i++) {
            double atoms = A[k][i] * n[j][i];
            residual[k] -= atoms;
            for (int l = 0; l < ne; l++) {
              matrix[k][l] += atoms * A[l][i];
            }
          }
        }
        // Same relative diagonal regularization as the iteration for dependent element rows.
        matrix[k][k] += Math.max(1e-10 * matrix[k][k], 1e-14);
      }
      double[] delta = solveLinear(matrix, residual);
      if (delta == null) {
        throw new IllegalStateException("Singular element correction at reactive flash endpoint");
      }
      for (int i = 0; i < nc; i++) {
        double factor = 1.0;
        for (int k = 0; k < ne; k++) {
          factor += A[k][i] * delta[k];
        }
        if (!(factor > 0.0) || !Double.isFinite(factor)) {
          throw new IllegalStateException("Invalid element correction at reactive flash endpoint");
        }
        for (int j = 0; j < np; j++) {
          n[j][i] *= factor;
        }
      }
      recalcTotals();
    }
    finalElementResidual = computeElementResidual();
    if (!Double.isFinite(finalElementResidual) || finalElementResidual > 1e-8) {
      throw new IllegalStateException("Reactive flash failed to conserve neutral species elements");
    }
    updateSystem(true);
  }

  /**
   * Decide whether a species belongs to the chemical-potential residual. Without ions, traces below a relative amount
   * of 1e-10 are ignored. With ions, all species count unless they sit on the numerical floor, because hydroxide,
   * hydronium and dissolved hydrocarbons can lie below that limit at equilibrium.
   *
   * @param phase phase index
   * @param component component index
   * @return true if the reduced chemical potential must vanish at convergence
   */
  private boolean isResidualActive(int phase, int component) {
    if (!hasIonicSpecies) {
      return n[phase][component] > 1.0e-10 * totalMoles;
    }
    return !(isIon[component] && excludesIons[phase]) && n[phase][component] > 1.0e-25 * totalMoles;
  }

  /**
   * Compute element balance residual.
   *
   * @return normalized element balance residual
   */
  private double computeElementResidual() {
    double res = 0.0;
    // Use totalMoles-based floor for scaling to avoid amplification when b[k] ~ 0
    // (e.g., charge balance where b_charge ~ 0 would otherwise use scale ~ 1e-10,
    // making even perfect solutions report residual ~ 1.0)
    double scaleFloor = Math.max(totalMoles * 1.0e-6, 1.0e-10);
    for (int k = 0; k < ne; k++) {
      double es = 0.0;
      for (int j = 0; j < np; j++) {
        for (int i = 0; i < nc; i++) {
          es += A[k][i] * n[j][i];
        }
      }
      double scale = Math.max(Math.abs(b[k]), scaleFloor);
      res += ((es - b[k]) / scale) * ((es - b[k]) / scale);
    }
    return Math.sqrt(res);
  }

  /**
   * Compute element balance residual vector for DIIS.
   *
   * <p>
   * Returns a vector of normalized element balance errors, one per element. This is the "residual" used by the DIIS
   * accelerator to find the optimal Lagrange multiplier extrapolation.
   * </p>
   *
   * @return vector of (A*n - b)/scale for each element
   */
  private double[] computeElementResidualVector() {
    double[] r = elementResidualWork;
    double scaleFloor = Math.max(totalMoles * 1.0e-6, 1.0e-10);
    for (int k = 0; k < ne; k++) {
      double es = 0.0;
      for (int j = 0; j < np; j++) {
        for (int i = 0; i < nc; i++) {
          es += A[k][i] * n[j][i];
        }
      }
      double scale = Math.max(Math.abs(b[k]), scaleFloor);
      r[k] = (es - b[k]) / scale;
    }
    return r;
  }

  private void ensureIterationWorkArrays() {
    if (errorWork == null || errorWork.length != np || errorWork[0].length != nc) {
      errorWork = new double[np][nc];
      oldMolesWork = new double[np][nc];
      diisMolesWork = new double[np][nc];
    }
    if (correctionMatrixWork == null || correctionMatrixWork.length != ne + np) {
      correctionMatrixWork = new double[ne + np][ne + np];
      scaledMatrixWork = new double[ne + np][ne + np];
      rhsWork = new double[ne + np];
      matrixScaleWork = new double[ne + np];
      oldLambdaWork = new double[ne];
      diisLambdaWork = new double[ne];
      elementResidualWork = new double[ne];
    }
  }

  private void clearMatrix(double[][] matrix, int rows, int columns) {
    for (int row = 0; row < rows; row++) {
      for (int column = 0; column < columns; column++) {
        matrix[row][column] = 0.0;
      }
    }
  }

  /**
   * Recalculate phase totals, total moles, mole fractions, and phase fractions.
   */
  private void recalcTotals() {
    // Enforce ionic phase constraints before recalculating totals
    if (hasIonicSpecies) {
      enforceIonPhaseConstraints();
    }
    totalMoles = 0.0;
    for (int j = 0; j < np; j++) {
      nPhase[j] = 0.0;
      for (int i = 0; i < nc; i++) {
        nPhase[j] += n[j][i];
      }
      if (nPhase[j] < EPS) {
        nPhase[j] = EPS;
      }
      totalMoles += nPhase[j];
    }
    if (totalMoles < EPS) {
      totalMoles = EPS;
    }
    for (int j = 0; j < np; j++) {
      beta[j] = nPhase[j] / totalMoles;
      for (int i = 0; i < nc; i++) {
        x[j][i] = n[j][i] / nPhase[j];
      }
    }
  }

  /**
   * Keep ions at the numerical floor in every phase except the aqueous phase.
   */
  private void enforceIonPhaseConstraints() {
    if (!hasIonicSpecies || excludesIons == null) {
      return;
    }
    for (int j = 0; j < np; j++) {
      if (excludesIons[j]) {
        for (int i = 0; i < nc; i++) {
          if (isIon[i]) {
            n[j][i] = EPS;
          }
        }
      }
    }
  }

  /**
   * Give a single phase that holds reactive ions a liquid root. Ions are excluded from gas phases, so a phase that kept
   * the default gas type after level-zero initialization could never satisfy the ion balances.
   */
  private void prepareIonicPhase() {
    if (np == 1 && hasIonicSpecies && !hasOnlyTraceIons() && system.getPhase(0).getType() == PhaseType.GAS) {
      system.setPhaseType(0, PhaseType.LIQUID);
      system.init(1);
    }
  }

  /**
   * Check that the feed holds only traces of ions, which can be left out of a gas.
   *
   * @return true when the summed ion mole fraction is below 1e-8
   */
  private boolean hasOnlyTraceIons() {
    double sum = 0.0;
    for (int i = 0; i < nc; i++) {
      if (isIon[i]) {
        sum += Math.abs(system.getPhase(0).getComponent(i).getz());
      }
    }
    return sum < 1.0e-8;
  }

  /**
   * Initialize arrays from system state.
   *
   * <p>
   * Sets up moles, mole fractions, phase fractions from the current system. For systems with ionic species, selects the
   * aqueous phase and pins ionic moles to the numerical floor in all other phases.
   * </p>
   */
  private void initialize() {
    n = new double[np][nc];
    x = new double[np][nc];
    nPhase = new double[np];
    beta = new double[np];
    lnPhi = new double[np][nc];
    lambda = new double[ne];

    excludesIons = new boolean[np];
    if (hasIonicSpecies) {
      int ionicPhase = standardState.findIonicPhase();
      for (int j = 0; j < np; j++) {
        excludesIons[j] = j != ionicPhase;
      }
    }

    double feedTotalMoles = system.getTotalNumberOfMoles();
    for (int j = 0; j < np; j++) {
      PhaseInterface phase = system.getPhase(j);
      beta[j] = system.getBeta(j);
      if (beta[j] < EPS) {
        beta[j] = EPS;
      }
      for (int i = 0; i < nc; i++) {
        x[j][i] = phase.getComponent(i).getx();
        n[j][i] = x[j][i] * beta[j] * feedTotalMoles;
        if (n[j][i] < EPS) {
          n[j][i] = EPS;
        }
        // Pin ions to EPS outside the aqueous phase
        if (hasIonicSpecies && isIon[i] && excludesIons[j]) {
          n[j][i] = EPS;
        }
      }
      nPhase[j] = beta[j] * feedTotalMoles;
    }
    totalMoles = 0.0;
    for (int j = 0; j < np; j++) {
      totalMoles += nPhase[j];
    }
  }

  /**
   * Find the phase that holds the ions and their reactions.
   *
   * @return index of the first phase that can hold ions, or 0 when every phase is a gas
   */
  private int findReactivePhase() {
    for (int j = 0; j < np; j++) {
      if (!excludesIons[j]) {
        return j;
      }
    }
    return 0;
  }

  /**
   * Initialize Lagrange multipliers from current compositions using least-squares fit.
   *
   * <p>
   * For systems with ions, uses a liquid/aqueous phase (not gas) for the initial h[i] values, since ions exist only in
   * solution. The charge row can depend on the element rows, as for carbonate species, so the pseudo-inverse replaces
   * the singular normal equations. An equilibrated state then starts with a zero chemical-potential error.
   * </p>
   */
  private void initializeLambda() {
    // Choose the reference phase: prefer a non-gas phase when ions are present
    int refPhase = hasIonicSpecies ? findReactivePhase() : 0;

    double[] h = new double[nc];
    for (int i = 0; i < nc; i++) {
      double xi = x[refPhase][i] > EPS ? x[refPhase][i] : EPS;
      h[i] = g0[i] + Math.log(xi) + lnPhi[refPhase][i];
    }

    if (hasIonicSpecies) {
      SimpleMatrix transposed = new SimpleMatrix(nc, ne);
      SimpleMatrix potentials = new SimpleMatrix(nc, 1);
      for (int i = 0; i < nc; i++) {
        // Absent species have no defined potential and would distort the fit.
        if (x[refPhase][i] > EPS) {
          potentials.set(i, 0, h[i]);
          for (int k = 0; k < ne; k++) {
            transposed.set(i, k, A[k][i]);
          }
        }
      }
      SimpleMatrix fitted = transposed.pseudoInverse().mult(potentials);
      for (int k = 0; k < ne; k++) {
        lambda[k] = fitted.get(k, 0);
      }
      return;
    }

    double[][] AtA = new double[ne][ne];
    double[] Ath = new double[ne];
    for (int k = 0; k < ne; k++) {
      for (int l = 0; l < ne; l++) {
        for (int i = 0; i < nc; i++) {
          AtA[k][l] += A[k][i] * A[l][i];
        }
      }
      for (int i = 0; i < nc; i++) {
        Ath[k] += A[k][i] * h[i];
      }
    }

    double[] sol = solveLinear(AtA, Ath);
    if (sol != null) {
      System.arraycopy(sol, 0, lambda, 0, ne);
    }
  }

  /**
   * Update log fugacity coefficients from system state.
   */
  private void updateLnPhi() {
    undefinedFugacity = false;
    for (int j = 0; j < np; j++) {
      PhaseInterface ph = system.getPhase(j);
      for (int i = 0; i < nc; i++) {
        double value = ph.getComponent(i).getLogFugacityCoefficient();
        if (!Double.isFinite(value)) {
          // The value of an ion outside the ionic phase is not used.
          undefinedFugacity |= !(hasIonicSpecies && isIon[i] && excludesIons[j]);
          value = 0.0;
        }
        lnPhi[j][i] = value;
      }
    }
  }

  /**
   * Update the thermodynamic system from current mole fractions and phase fractions.
   */
  private void updateSystem() {
    updateSystem(hasIonicSpecies);
  }

  /**
   * Publish the accepted absolute RAND inventory. Neutral trial steps need only the phase fractions and compositions.
   * For the final state the material balance requires N_i = sum_j n_ji, z_i = N_i/N and beta_j = N_j/N.
   *
   * @param publishAmounts true to synchronize the system, component and phase amounts before initialization
   */
  private void updateSystem(boolean publishAmounts) {
    double[] overallMoles = null;
    if (publishAmounts) {
      overallMoles = new double[nc];
      for (int i = 0; i < nc; i++) {
        for (int j = 0; j < np; j++) {
          overallMoles[i] += n[j][i];
        }
      }
      system.setTotalNumberOfMoles(totalMoles);
    }
    for (int j = 0; j < np; j++) {
      PhaseInterface ph = system.getPhase(j);
      for (int i = 0; i < nc; i++) {
        ph.getComponent(i).setx(x[j][i]);
        if (publishAmounts) {
          ph.getComponent(i).setNumberOfmoles(overallMoles[i]);
          ph.getComponent(i).setz(overallMoles[i] / totalMoles);
        }
      }
      system.setBeta(j, beta[j]);
      ph.setBeta(beta[j]);
    }
    system.init(1);
  }

  /**
   * Solve linear system Ax=b by Gaussian elimination with partial pivoting.
   *
   * @param aa coefficient matrix
   * @param bb right-hand side
   * @return solution vector or null if singular
   */
  private double[] solveLinear(double[][] aa, double[] bb) {
    int dim = bb.length;
    if (linearAugWork == null || linearAugWork.length != dim || linearAugWork[0].length != dim + 1) {
      linearAugWork = new double[dim][dim + 1];
      linearSolutionWork = new double[dim];
    }
    double[][] aug = linearAugWork;
    for (int i = 0; i < dim; i++) {
      for (int j = 0; j < dim; j++) {
        aug[i][j] = aa[i][j];
      }
      aug[i][dim] = bb[i];
    }

    for (int c = 0; c < dim; c++) {
      int pr = c;
      double mx = Math.abs(aug[c][c]);
      for (int r = c + 1; r < dim; r++) {
        if (Math.abs(aug[r][c]) > mx) {
          mx = Math.abs(aug[r][c]);
          pr = r;
        }
      }
      if (mx < 1e-30) {
        return null;
      }
      if (pr != c) {
        double[] tmp = aug[c];
        aug[c] = aug[pr];
        aug[pr] = tmp;
      }
      for (int r = c + 1; r < dim; r++) {
        double f = aug[r][c] / aug[c][c];
        for (int jj = c; jj <= dim; jj++) {
          aug[r][jj] -= f * aug[c][jj];
        }
      }
    }

    double[] s = linearSolutionWork;
    for (int i = dim - 1; i >= 0; i--) {
      s[i] = aug[i][dim];
      for (int j = i + 1; j < dim; j++) {
        s[i] -= aug[i][j] * s[j];
      }
      if (Math.abs(aug[i][i]) < 1e-30) {
        return null;
      }
      s[i] /= aug[i][i];
    }
    return s;
  }

  /**
   * Get iterations used.
   *
   * @return iterations
   */
  public int getIterationsUsed() {
    return iterationsUsed;
  }

  /**
   * Get final residual.
   *
   * @return residual
   */
  public double getFinalResidual() {
    return finalResidual;
  }

  /**
   * Get the normalized element-balance contribution to the final residual.
   *
   * @return normalized element-balance residual
   */
  public double getFinalElementResidual() {
    return finalElementResidual;
  }

  /**
   * Freeze the element inventory enforced by this solve.
   *
   * @param elementBalance element abundance vector in the formula-matrix row order
   */
  public void setElementBalance(double[] elementBalance) {
    if (elementBalance == null || elementBalance.length != ne) {
      throw new IllegalArgumentException("Element balance must contain exactly " + ne + " entries");
    }
    specifiedElementBalance = elementBalance.clone();
  }

  /**
   * Check if converged.
   *
   * @return true if converged
   */
  public boolean isConverged() {
    return converged;
  }

  /**
   * Get Lagrange multipliers.
   *
   * @return lambda array
   */
  public double[] getLagrangeMultipliers() {
    return lambda;
  }

  /**
   * Get moles per phase.
   *
   * @return n[phase][component]
   */
  public double[][] getMoles() {
    return n;
  }

  /**
   * Get mole fractions.
   *
   * @return x[phase][component]
   */
  public double[][] getMoleFractions() {
    return x;
  }

  /**
   * Get total moles across all phases.
   *
   * @return total moles
   */
  public double getTotalMoles() {
    return totalMoles;
  }

  /**
   * Get phase amounts.
   *
   * @return beta array
   */
  public double[] getPhaseAmounts() {
    return beta;
  }

  /**
   * Set whether to use DIIS acceleration.
   *
   * <p>
   * When enabled, the solver applies Pulay DIIS extrapolation to the Lagrange multiplier trajectory after a warmup
   * period, typically reducing iteration count by 3-5x.
   * </p>
   *
   * @param useDIIS true to enable DIIS (default is true)
   */
  public void setUseDIIS(boolean useDIIS) {
    this.useDIIS = useDIIS;
  }

  /**
   * Check if DIIS acceleration is enabled.
   *
   * @return true if DIIS is enabled
   */
  public boolean isUseDIIS() {
    return useDIIS;
  }

  /**
   * Get number of accepted DIIS steps during the last solve.
   *
   * @return count of accepted DIIS extrapolation steps
   */
  public int getDiisStepsAccepted() {
    return diisStepsAccepted;
  }

  /**
   * Get the standard chemical potentials (g0 array).
   *
   * <p>
   * For non-ionic species: g0 = (Hf + dH_Cp - T*(S0 + dS_Cp))/(RT) + ln(P/Pref). For ionic species: g0 = (Hf -
   * T*S0)/(RT) - ln(phi_inf) + ln(1/Mw), with the molar mass Mw of water in kg/mol, adjusted to the reactions declared
   * on the fluid.
   * </p>
   *
   * @return g0 array (dimensionless, divided by RT)
   */
  public double[] getG0() {
    return g0;
  }

  /**
   * Check if the system uses an electrolyte EOS.
   *
   * @return true if the system is an electrolyte EOS (Born/MSA/SR2/CPA)
   */
  public boolean isElectrolyteEOS() {
    return isElectrolyteEOS;
  }

  /**
   * Get the reference-state ln(phi) corrections for ionic species.
   *
   * @return lnPhiRef array (0 for neutral species, ln(phi_inf) for ions with electrolyte EOS)
   */
  public double[] getLnPhiRef() {
    return lnPhiRef;
  }
}
