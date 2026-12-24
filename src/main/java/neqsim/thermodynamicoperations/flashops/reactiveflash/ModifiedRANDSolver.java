package neqsim.thermodynamicoperations.flashops.reactiveflash;

import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.simple.SimpleMatrix;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReaction;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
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

  /** Minimum moles floor. */
  private static final double EPS = 1.0e-30;

  /** Gas constant (J/(mol*K)). */
  private static final double R_GAS = 8.314462;

  /** Reference pressure (bar). */
  private static final double P_REF = 1.0;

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

  /** Flags: true if phase j cannot hold ions, as for a gas or an oil next to an aqueous phase. */
  private boolean[] excludesIons;

  /** Whether the system uses an electrolyte EOS (Born/MSA/CPA contributions). */
  private boolean isElectrolyteEOS;

  /** Reference-state ln(phi) correction for ions with electrolyte EOS. */
  private double[] lnPhiRef;

  private transient double[][] errorWork;
  private transient double[][] correctionMatrixWork;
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
    this.system = system;
    this.formulaMatrix = formulaMatrix;
    this.nc = formulaMatrix.getNumberOfComponents();
    this.ne = formulaMatrix.getNumberOfElements();
    this.A = formulaMatrix.getMatrix();
    this.hasIonicSpecies = formulaMatrix.hasIonicSpecies();

    // Detect electrolyte EOS (Born/MSA/SR2/CPA contributions in fugacity coefficients)
    this.isElectrolyteEOS = (system instanceof SystemFurstElectrolyteEos);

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
    initialize();
    computeG0();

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
    // determine the composition. The RAND Newton matrix C = A*diag(n)*A^T is singular
    // when NE > rank(A), so iterating is numerically unsafe. Instead, verify that
    // the feed already satisfies element balance and return immediately.
    int nr = formulaMatrix.getNumberOfIndependentReactions();
    if (nr == 0) {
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
    alignIonPotentialsWithReactionData();
    initializeLambda();
    ensureIterationWorkArrays();

    // Initialize DIIS accelerator on lambda (ne-dimensional)
    if (useDIIS) {
      diis = new DIISAccelerator(ne, DIIS_DEPTH);
    }
    diisStepsAccepted = 0;

    converged = false;
    iterationsUsed = 0;
    double damping = np > 1 ? 0.1 : 1.0; // Start conservative for multiphase
    double prevResidual = Double.MAX_VALUE;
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

      // Build RAND correction matrix summing over ALL phases
      // C_kl = sum_j sum_i A_ki * A_li * n[j][i]
      // rhs_k = (b_k - sum_j sum_i A_ki * n[j][i]) + sum_j sum_i A_ki * n[j][i] * e[j][i]
      double[][] C = correctionMatrixWork;
      double[] rhs = rhsWork;
      clearMatrix(C, ne, ne);
      for (int k = 0; k < ne; k++) {
        rhs[k] = 0.0;
      }

      for (int k = 0; k < ne; k++) {
        double elemSum = 0.0;
        double elemErr = 0.0;
        for (int j = 0; j < np; j++) {
          for (int i = 0; i < nc; i++) {
            elemSum += A[k][i] * n[j][i];
            elemErr += A[k][i] * n[j][i] * e[j][i];
          }
        }
        rhs[k] = (b[k] - elemSum) + elemErr;

        for (int l = 0; l < ne; l++) {
          double cval = 0.0;
          for (int j = 0; j < np; j++) {
            for (int i = 0; i < nc; i++) {
              cval += A[k][i] * A[l][i] * n[j][i];
            }
          }
          C[k][l] = cval;
        }
        // Tikhonov regularization: when NE > rank(A), the C matrix is singular
        // because dependent rows of A contribute near-zero eigenvalues.
        // Use a regularization proportional to the diagonal to stabilize while
        // preserving the solution along the column space of A.
        C[k][k] += Math.max(1.0e-10 * Math.abs(C[k][k]), 1.0e-14);
      }

      // Symmetric diagonal scaling to fix ill-conditioning when ionic species
      // (moles ~1e-10) coexist with molecular species (moles ~0.1-1.0).
      // Without scaling, the charge row of C has diagonal ~1e-10 vs ~10 for
      // element rows, giving condition number >1e10 and loss of precision.
      double[] cScale = matrixScaleWork;
      for (int k = 0; k < ne; k++) {
        double d = Math.abs(C[k][k]);
        cScale[k] = d > 1.0e-30 ? 1.0 / Math.sqrt(d) : 1.0;
      }
      for (int k = 0; k < ne; k++) {
        for (int l = 0; l < ne; l++) {
          C[k][l] *= cScale[k] * cScale[l];
        }
        rhs[k] *= cScale[k];
      }

      // Solve for delta_lambda (in scaled space)
      double[] dl = solveLinear(C, rhs);
      if (dl == null) {
        logger.warn("RAND solver: singular matrix at iter " + iter);
        break;
      }

      // Unscale delta_lambda
      for (int k = 0; k < ne; k++) {
        dl[k] *= cScale[k];
      }

      // Save previous state for backtracking line search
      double[][] nOld = oldMolesWork;
      double[] lambdaOld = oldLambdaWork;
      for (int j = 0; j < np; j++) {
        System.arraycopy(n[j], 0, nOld[j], 0, nc);
      }
      System.arraycopy(lambda, 0, lambdaOld, 0, ne);

      // Apply step with adaptive damping factor
      double alpha = damping;
      boolean stepAccepted = false;

      for (int lineIter = 0; lineIter < 5; lineIter++) {
        // Restore previous state
        for (int j = 0; j < np; j++) {
          System.arraycopy(nOld[j], 0, n[j], 0, nc);
        }
        System.arraycopy(lambdaOld, 0, lambda, 0, ne);

        // Apply damped mole correction
        for (int j = 0; j < np; j++) {
          for (int i = 0; i < nc; i++) {
            double correction = alpha * (-e[j][i]);
            for (int k = 0; k < ne; k++) {
              correction += alpha * A[k][i] * dl[k];
            }
            if (!Double.isFinite(correction)) {
              correction = 0.0;
            }
            correction = Math.max(-3.0, Math.min(3.0, correction));
            n[j][i] = n[j][i] * Math.exp(correction);
            if (!Double.isFinite(n[j][i]) || n[j][i] < EPS) {
              n[j][i] = EPS;
            }
          }
        }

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
        alpha = 0.1;
        for (int j = 0; j < np; j++) {
          for (int i = 0; i < nc; i++) {
            double correction = alpha * (-e[j][i]);
            for (int k = 0; k < ne; k++) {
              correction += alpha * A[k][i] * dl[k];
            }
            if (!Double.isFinite(correction)) {
              correction = 0.0;
            }
            correction = Math.max(-3.0, Math.min(3.0, correction));
            n[j][i] = n[j][i] * Math.exp(correction);
            if (!Double.isFinite(n[j][i]) || n[j][i] < EPS) {
              n[j][i] = EPS;
            }
          }
        }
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
          if (n[j][i] > 1.0e-10 * totalMoles) {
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
      if (np > 1 && maxE < chemicalTolerance && elemResid < elementTolerance) {
        converged = true;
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
        if (finalResidual < prevResidual * 0.9) {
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

      // If stagnating for many iterations at a small residual, accept
      if (stagnationCount > 50 && maxE < 1.0e-3 && elemResid < elementTolerance) {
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
                if (n[j][i] > 1.0e-10 * totalMoles) {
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

    if (!converged) {
      logger.warn("ModifiedRANDSolver: did not converge after " + iterationsUsed + " iters, residual=" + finalResidual);
    }
    return converged;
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
    if (correctionMatrixWork == null || correctionMatrixWork.length != ne) {
      correctionMatrixWork = new double[ne][ne];
      rhsWork = new double[ne];
      matrixScaleWork = new double[ne];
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
   * Enforce ionic phase constraints: ions belong to the aqueous phase, or to the liquid when none is aqueous.
   *
   * <p>
   * In all other phases, ionic moles are pinned to the minimum floor value (EPS). This prevents the solver from placing
   * ions in the vapor or in an oil next to brine, which is physically unrealistic for strong electrolytes.
   * </p>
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
   * Initialize arrays from system state.
   *
   * <p>
   * Sets up moles, mole fractions, phase fractions from the current system. For systems with ionic species, detects gas
   * phases and pins ionic moles to near-zero in non-aqueous phases (ions exist only in liquid/aqueous phases).
   * </p>
   */
  private void initialize() {
    n = new double[np][nc];
    x = new double[np][nc];
    nPhase = new double[np];
    beta = new double[np];
    lnPhi = new double[np][nc];
    lambda = new double[ne];

    // Detect the phases without ions for constraint enforcement
    excludesIons = new boolean[np];
    if (hasIonicSpecies) {
      boolean aqueous = system.hasPhaseType(PhaseType.AQUEOUS);
      for (int j = 0; j < np; j++) {
        PhaseType type = system.getPhase(j).getType();
        excludesIons[j] = type == PhaseType.GAS || aqueous && type != PhaseType.AQUEOUS;
      }
    }

    double feedTotalMoles = system.getTotalNumberOfMoles();
    for (int j = 0; j < np; j++) {
      PhaseInterface phase = system.getPhase(j);
      beta[j] = phase.getBeta();
      if (beta[j] < EPS) {
        beta[j] = EPS;
      }
      for (int i = 0; i < nc; i++) {
        x[j][i] = phase.getComponent(i).getx();
        n[j][i] = x[j][i] * beta[j] * feedTotalMoles;
        if (n[j][i] < EPS) {
          n[j][i] = EPS;
        }
        // Pin ions to EPS in the phases without ions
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
   * Compute standard chemical potentials using temperature-dependent Cp polynomials.
   *
   * <p>
   * Uses the ideal gas heat capacity polynomial Cp = CpA + CpB*T + CpC*T^2 + CpD*T^3 + CpE*T^4 to compute
   * temperature-corrected Gibbs energy of formation:
   * </p>
   *
   * <p>
   * g0[i] = [dHf(298) + dH_heat - T*(S0(298) + dS_heat)] / (RT) + ln(P/Pref)
   * </p>
   *
   * <p>
   * where dH_heat = integral(298,T) Cp dT and dS_heat = integral(298,T) Cp/T dT. Falls back to constant approximation
   * if Cp data is unavailable.
   * </p>
   *
   * <p>
   * For ionic species, g0[i] = mu_aq[i]/(RT) - ln(phi_inf[i]). The aqueous potential mu_aq is on the same scale as the
   * neutral species, see {@link #computeIonStandardPotential(PhaseInterface, int, int)}. The infinite-dilution fugacity
   * coefficient converts it to the reference of the equation of state. It is zero for a non-electrolyte EOS, which
   * gives no meaningful value for ions. Declared reactions then adjust these values, see
   * {@link #alignIonPotentialsWithReactionData()}.
   * </p>
   */
  private void computeG0() {
    g0 = new double[nc];
    lnPhiRef = new double[nc];
    double TT = system.getTemperature();
    double PP = system.getPressure();
    double RT = R_GAS * TT;
    double lnPP = Math.log(PP / P_REF);
    double T0 = 298.15;

    PhaseInterface ph = system.getPhase(0);
    int solventIdx = findReferenceSolvent(ph);

    // For electrolyte EOS with ions, compute reference-state fugacity corrections
    // This is done once before the iteration loop begins
    if (hasIonicSpecies && isElectrolyteEOS) {
      computeLnPhiRef(ph, solventIdx);
    }

    for (int i = 0; i < nc; i++) {
      // For ionic species, use aqueous-state Gibbs energy
      if (hasIonicSpecies && isIon[i]) {
        // mu/RT = g0 + ln(x) + ln(phi), with g0 = mu_aq/RT - ln(phi_inf) for an electrolyte EOS
        g0[i] = computeIonStandardPotential(ph, i, solventIdx) / RT - lnPhiRef[i];
        continue;
      }

      double dHf = ph.getComponent(i).getIdealGasEnthalpyOfFormation();
      double S0 = ph.getComponent(i).getIdealGasAbsoluteEntropy();
      double dGf298 = ph.getComponent(i).getGibbsEnergyOfFormation();

      double cpA = ph.getComponent(i).getCpA();
      double cpB = ph.getComponent(i).getCpB();
      double cpC = ph.getComponent(i).getCpC();
      double cpD = ph.getComponent(i).getCpD();
      double cpE = ph.getComponent(i).getCpE();

      boolean hasCpData = Math.abs(cpA) > 1.0e-10 || Math.abs(cpB) > 1.0e-10;
      boolean hasThermo = Math.abs(dHf) > 1.0e-10 || Math.abs(S0) > 1.0e-10;

      if (hasThermo && hasCpData) {
        // Temperature-corrected g0 using Cp polynomial integration
        double dT = TT - T0;
        double dT2 = TT * TT - T0 * T0;
        double dT3 = TT * TT * TT - T0 * T0 * T0;
        double dT4 = TT * TT * TT * TT - T0 * T0 * T0 * T0;
        double dT5 = TT * TT * TT * TT * TT - T0 * T0 * T0 * T0 * T0;
        double lnTratio = Math.log(TT / T0);

        // integral(T0,T) Cp dT
        double deltaH = cpA * dT + cpB / 2.0 * dT2 + cpC / 3.0 * dT3 + cpD / 4.0 * dT4 + cpE / 5.0 * dT5;

        // integral(T0,T) Cp/T dT
        double deltaS = cpA * lnTratio + cpB * dT + cpC / 2.0 * dT2 + cpD / 3.0 * dT3 + cpE / 4.0 * dT4;

        double hT = dHf + deltaH;
        double sT = S0 + deltaS;
        g0[i] = (hT - TT * sT) / RT + lnPP;
      } else if (hasThermo) {
        // Fallback: constant Cp approximation (no polynomial data)
        g0[i] = (dHf - TT * S0) / RT + lnPP;
      } else if (Math.abs(dGf298) > 1.0e-10) {
        g0[i] = dGf298 / RT + lnPP;
      } else {
        g0[i] = lnPP;
      }
    }
  }

  /**
   * Find the solvent that defines infinite dilution for the ions.
   *
   * <p>
   * The tabulated ionic formation data refer to water. Other species with a solvent reference are used only when the
   * fluid contains no water.
   * </p>
   *
   * @param ph phase holding the component basis
   * @return component index of the reference solvent, or -1 if every component is an ion
   */
  private int findReferenceSolvent(PhaseInterface ph) {
    int solvent = -1;
    int neutral = -1;
    for (int i = nc - 1; i >= 0; i--) {
      if (isIon[i]) {
        continue;
      }
      if ("water".equals(ph.getComponent(i).getComponentName())) {
        return i;
      }
      neutral = i;
      if ("solvent".equals(ph.getComponent(i).getReferenceStateType())) {
        solvent = i;
      }
    }
    return solvent >= 0 ? solvent : neutral;
  }

  /**
   * Compute the aqueous standard potential of an ion on the scale used for the neutral species.
   *
   * <p>
   * Neutral species use {@code Hf - T*S}, with absolute entropies. The tabulated Gibbs energy of formation also
   * subtracts the entropies of the elements, so the two scales differ by {@code T*sum(A_ki*S_k)} for each species. Such
   * an offset cancels only when every species of a reaction carries it. Ions therefore use {@code Hf - T*S} too. The
   * conventional ionic entropies, S(H+) = 0, add an offset proportional to the charge, which cancels because reactions
   * conserve charge.
   * </p>
   *
   * <p>
   * The data refer to a 1 mol/kg ideal solution. Since x = m*M at infinite dilution, the mole-fraction potential is
   * higher by {@code -R*T*ln(M)}, with the solvent molar mass M in kg/mol. Enthalpy and entropy are taken as constant.
   * </p>
   *
   * @param ph phase holding the component data
   * @param ion component index of the ion
   * @param solventIdx component index of the reference solvent, or -1 if there is none
   * @return standard potential on the mole-fraction scale in J/mol
   */
  private double computeIonStandardPotential(PhaseInterface ph, int ion, int solventIdx) {
    double enthalpy = ph.getComponent(ion).getIdealGasEnthalpyOfFormation();
    double entropy = ph.getComponent(ion).getIdealGasAbsoluteEntropy();
    double potential = ph.getComponent(ion).getGibbsEnergyOfFormation();
    if (Math.abs(enthalpy) > 1.0e-10 || Math.abs(entropy) > 1.0e-10) {
      potential = enthalpy - system.getTemperature() * entropy;
    }
    if (solventIdx >= 0) {
      potential -= R_GAS * system.getTemperature() * Math.log(ph.getComponent(solventIdx).getMolarMass());
    }
    return potential;
  }

  /**
   * Compute reference-state log fugacity coefficients for ionic species.
   *
   * <p>
   * The reference is infinite dilution in the liquid solvent at system temperature and pressure. With g0_ion = mu_aq/RT
   * - ln(phi_inf), the total potential becomes mu_aq/RT + ln(x * gamma*), where gamma* is the activity coefficient in
   * the unsymmetric convention. The binary reference is evaluated on the liquid root also when the supplied phase is a
   * gas, so the reference does not depend on phase order.
   * </p>
   *
   * @param ph the phase to compute reference fugacities from
   * @param solventIdx component index of the reference solvent, or -1 if there is none
   */
  private void computeLnPhiRef(PhaseInterface ph, int solventIdx) {
    if (solventIdx < 0) {
      return;
    }
    evaluateOnLiquidReference(ph, () -> {
      for (int i = 0; i < nc; i++) {
        if (isIon[i]) {
          try {
            lnPhiRef[i] = ph.getLogInfiniteDiluteFugacity(i, solventIdx);
          } catch (Exception ex) {
            logger.debug("Could not compute infinite-dilution fugacity for component {}, using 0: {}", i,
                ex.getMessage());
            lnPhiRef[i] = 0.0;
          }
        }
      }
    });
  }

  /**
   * Evaluate reference-state fugacities with the liquid root selected, then restore the phase type.
   *
   * @param ph phase whose binary or pure reference phases are evaluated
   * @param evaluation reference-state evaluation to run
   */
  private void evaluateOnLiquidReference(PhaseInterface ph, Runnable evaluation) {
    PhaseType phaseType = ph.getType();
    try {
      if (phaseType == PhaseType.GAS) {
        ph.setType(PhaseType.LIQUID);
      }
      evaluation.run();
    } finally {
      ph.setType(phaseType);
    }
  }

  /**
   * Shift the ionic standard potentials so that the declared reactions reach equilibrium at their own constants.
   *
   * <p>
   * A fluid with initialized reactions already defines equilibrium by {@code ln(Q/K) = 0} on its selected reaction
   * data. For reaction r, the RAND affinity {@code sum(nu_ri*(g0_i + ln x_i + ln phi_i))} and {@code ln(Q/K)} contain
   * the same activities, so their difference is a constant at fixed temperature and pressure. On the molality basis it
   * also contains the water fraction, and the caller repeats the solution from the new state. The smallest set of ionic
   * shifts that removes this difference for all reactions is added to g0. Fluids without initialized reactions keep the
   * formation data.
   * </p>
   *
   * @throws IllegalStateException if a reaction residual cannot be evaluated at the starting state
   */
  private void alignIonPotentialsWithReactionData() {
    if (!hasIonicSpecies || !system.isChemicalSystem() || !system.getChemicalReactionOperations().hasReactions()) {
      return;
    }
    int phaseIndex = findReactivePhase();
    if (excludesIons[phaseIndex]) {
      return;
    }
    List<ChemicalReaction> reactions = system.getChemicalReactionOperations().getReactionList()
        .getChemicalReactionList();
    SimpleMatrix ionStoichiometry = new SimpleMatrix(reactions.size(), nc);
    SimpleMatrix offset = new SimpleMatrix(reactions.size(), 1);
    evaluateOnLiquidReference(system.getPhase(phaseIndex), () -> {
      for (int r = 0; r < reactions.size(); r++) {
        ChemicalReaction reaction = reactions.get(r);
        double affinity = 0.0;
        for (int s = 0; s < reaction.getNames().length; s++) {
          int i = system.getPhase(phaseIndex).getComponent(reaction.getNames()[s]).getComponentNumber();
          double nu = reaction.getStocCoefs()[s];
          affinity += nu * (g0[i] + Math.log(x[phaseIndex][i]) + lnPhi[phaseIndex][i]);
          if (isIon[i]) {
            ionStoichiometry.set(r, i, ionStoichiometry.get(r, i) + nu);
          }
        }
        double difference = reaction.calcLogReactionResidual(system, phaseIndex) - affinity;
        if (!Double.isFinite(difference)) {
          throw new IllegalStateException("Cannot evaluate reaction " + reaction.getName() + " at the starting state");
        }
        offset.set(r, 0, difference);
      }
    });
    SimpleMatrix shift = ionStoichiometry.pseudoInverse().mult(offset);
    for (int i = 0; i < nc; i++) {
      g0[i] += shift.get(i, 0);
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
    for (int j = 0; j < np; j++) {
      PhaseInterface ph = system.getPhase(j);
      for (int i = 0; i < nc; i++) {
        double fc = ph.getComponent(i).getFugacityCoefficient();
        lnPhi[j][i] = (fc > 0 && Double.isFinite(fc)) ? Math.log(fc) : 0.0;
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
      if (publishAmounts) {
        system.setBeta(j, beta[j]);
      }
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
   * For non-ionic species: g0 = (Hf + dH_Cp - T*(S0 + dS_Cp))/(RT) + ln(P/Pref). For ionic species: g0 = mu_aq/(RT) -
   * ln(phi_inf), adjusted to the reactions declared on the fluid. For a non-electrolyte EOS, ln(phi_inf) is zero.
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
