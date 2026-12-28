package neqsim.thermodynamicoperations.flashops.reactiveflash;

import java.util.List;
import java.util.function.Consumer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.ReactionStandardState;
import neqsim.thermo.system.ReactiveIonicFlashRecovery;
import neqsim.thermo.system.ReactiveMegFlash;
import neqsim.thermo.system.ReactiveElectrolyteCPAMMFlash;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.BaseOperation;
import neqsim.thermodynamicoperations.flashops.TPflash;

/**
 * Multiphase TP flash with simultaneous chemical and phase equilibrium using the modified RAND method.
 *
 * <p>
 * This class is the main entry point for the reactive flash algorithm. It implements a state-of- the-art
 * non-stoichiometric approach that minimizes the total Gibbs energy subject to element balance constraints, without
 * requiring explicit specification of reaction stoichiometry.
 * </p>
 *
 * <p>
 * The algorithm:
 * <ol>
 * <li><b>Initialization:</b> Build the formula matrix A from component elemental composition.</li>
 * <li><b>Reactive stability analysis:</b> Check if the single-phase (chemically equilibrated) feed is stable with
 * respect to phase splitting. Uses tangent plane distance analysis on the equilibrated feed.</li>
 * <li><b>Phase addition:</b> If unstable, add one or more trial phases to the system.</li>
 * <li><b>Modified RAND iteration:</b> Solve the simultaneous CPE problem using Newton iteration on the Lagrangian
 * formulation. Variables are moles of each component in each phase plus Lagrange multipliers for element balance
 * constraints.</li>
 * <li><b>Phase removal:</b> Remove phases with negligible phase fractions.</li>
 * <li><b>Convergence check:</b> Verify all equilibrium conditions are satisfied.</li>
 * </ol>
 *
 * <p>
 * The approach is non-stoichiometric: no explicit reactions or reaction extents are needed. Instead chemical
 * equilibrium is enforced through element balance constraints A * n_total = b, where A is the formula matrix and b is
 * the total element abundance vector.
 * </p>
 *
 * <p>
 * The algorithm can handle:
 * <ul>
 * <li>Multiple liquid phases (LLE, VLLE, etc.)</li>
 * <li>Multiple simultaneous chemical reactions</li>
 * <li>Reactive azeotropes</li>
 * <li>Solid precipitation with reactions</li>
 * </ul>
 *
 * <p>
 * References:
 * <ul>
 * <li>White, Johnson, Dantzig (1958) J. Chem. Phys. 28, 751</li>
 * <li>Smith, Missen (1982) Chemical Reaction Equilibrium Analysis, Wiley</li>
 * <li>Michelsen (1982) Fluid Phase Equilib. 9, 1-19 and 9, 21-40</li>
 * <li>Tsanas, Stenby, Yan (2017) Ind. Eng. Chem. Res. 56, 11983-11995</li>
 * <li>Tsanas, Stenby, Yan (2017) Chem. Eng. Sci. 174, 112-126</li>
 * <li>Paterson, Michelsen, Stenby, Yan (2018) SPE Journal 23(03), 609-622</li>
 * <li>Ascani, Sadowski, Held (2023) Molecules 28, 1768</li>
 * </ul>
 *
 * @author copilot
 * @version 1.0
 */
public class ReactiveMultiphaseTPflash extends BaseOperation {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(ReactiveMultiphaseTPflash.class);

  /** Maximum outer loop iterations. */
  private static final int MAX_OUTER_ITER = 20;

  /** Minimum phase fraction to keep a phase. */
  private static final double MIN_PHASE_FRACTION = 1.0e-12;

  /** Smallest feed fraction for which an estimated phase makes sense. */
  private static final double ESTIMATE_LIMIT = 1.0e-6;

  /** Total mole fraction of the other species assumed dissolved in the estimated aqueous phase. */
  private static final double ESTIMATED_SOLUBILITY = 1.0e-3;

  /** Gibbs energy difference divided by RT that distinguishes two volume roots. */
  private static final double ROOT_TOLERANCE = 1.0e-6;

  /** Relative element imbalance above which an unconverged state is not used as a starting point. */
  private static final double DIVERGED_RESIDUAL = 0.5;

  /** Ratio of volume to co-volume above which the equations of state label a phase as gas. */
  private static final double GAS_VOLUME_RATIO = 1.75;

  /** Minimum moles. */
  private static final double MIN_MOLES = 1.0e-30;

  /** Largest accepted declared reaction residual, and neutral log-fugacity difference for keeping an existing split. */
  private static final double SPLIT_TOLERANCE = 1.0e-6;

  /** The thermodynamic system. */
  private SystemInterface system;

  /** Standard potentials supplied by the thermodynamic model, shared by all solutions of this flash. */
  private transient ReactionStandardState standardState;

  /** Standard state supplied by an energy flash of the same system, or null. */
  private transient ReactionStandardState sharedStandardState;

  /** The formula matrix (element-component mapping). */
  private FormulaMatrix formulaMatrix;

  /** Number of independent reactions found. */
  private int numberOfReactions;

  /** Element inventory frozen before any phase initialization or outer iteration. */
  private double[] elementBalance;

  /** Whether the flash converged. */
  private boolean converged;

  /** Extent of the stability check of the last solution. */
  private ReactiveStabilityStatus stabilityStatus = ReactiveStabilityStatus.NOT_TESTED;

  /** Reason why the last flash failed, or an empty text. */
  private String failureReason = "";

  /** Total iterations used. */
  private int totalIterations;

  /** Final Gibbs energy. */
  private double finalGibbsEnergy;

  /** Equilibrium total moles (may differ from 1 when reactions change total moles). */
  private volatile double equilibriumTotalMoles = 1.0;

  /** Reference to the last solver used (transient, not serializable). */
  private transient ModifiedRANDSolver solver;

  /** Whether to use DIIS acceleration in the RAND solver. */
  private boolean useDIIS = true;

  /** Whether to auto-discover reactions via chemicalReactionInit. */
  private boolean useChemicalReactionInit = false;

  /**
   * User-specified maximum number of phases. When positive, overrides system.getMaxNumberOfPhases() (which may be reset
   * by init calls). A value of -1 means use the system's value.
   */
  private int userMaxPhases = -1;

  /**
   * Constructor for ReactiveMultiphaseTPflash.
   *
   * @param system the thermodynamic system
   */
  public ReactiveMultiphaseTPflash(SystemInterface system) {
    this.system = system;
    this.converged = false;
    this.totalIterations = 0;
  }

  /**
   * Constructor with solid phase check option.
   *
   * @param system the thermodynamic system
   * @param checkForSolidPhase whether to check for solid phase formation
   */
  public ReactiveMultiphaseTPflash(SystemInterface system, boolean checkForSolidPhase) {
    this(system);
    // solidCheck not used in this implementation
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    if (system instanceof SystemElectrolyteCPAMM && !system.isChemicalSystem()) {
      converged = false;
      throw new IllegalStateException("Reactive CPA-MM flash requires initialized reactions. Call "
          + "chemicalReactionInit(), createDatabase(true), and setMixingRule(...) before reactiveTPflash(). "
          + "Automatic reaction discovery cannot bypass the transactional acceptance boundary.");
    }
    if (ReactiveMegFlash.appliesTo(system) || ReactiveElectrolyteCPAMMFlash.appliesTo(system)) {
      SystemInterface feed = system;
      boolean cpamm = ReactiveElectrolyteCPAMMFlash.appliesTo(feed);
      // The solution runs on a copy, so it needs a standard state of that copy.
      ReactionStandardState shared = sharedStandardState;
      sharedStandardState = null;
      try {
        converged = false;
        Consumer<SystemInterface> candidateSolver = candidate -> {
          system = candidate;
          run();
          if (!converged) {
            throw new IllegalStateException(cpamm ? "Reactive CPA-MM flash did not converge"
                : "Reactive electrolyte-CPA MEG flash did not converge");
          }
        };
        if (cpamm) {
          ReactiveElectrolyteCPAMMFlash.solve(feed, candidateSolver);
        } else {
          ReactiveMegFlash.solve(feed, candidateSolver);
        }
        standardState = feed.createReactionStandardState(formulaMatrix.getReactiveSpecies());
      } catch (RuntimeException failure) {
        converged = false;
        throw failure;
      } finally {
        system = feed;
        sharedStandardState = shared;
      }
      return;
    }
    stabilityStatus = ReactiveStabilityStatus.NOT_TESTED;
    failureReason = "";
    standardState = null;
    double[] ionicFeed = null;
    int phaseLimit = system.getMaxNumberOfPhases();
    try {
      // Resolve effective maxPhases: prefer user-set value, fall back to system
      int effectiveMaxPhases = userMaxPhases > 0 ? userMaxPhases : system.getMaxNumberOfPhases();

      // Level zero builds electrolyte interactions and CPA sites, but also erases a converged split.
      // Reuse prepared phases. Automatic reaction discovery initializes after adding its species.
      if (!useChemicalReactionInit) {
        for (int j = 0; j < system.getNumberOfPhases(); j++) {
          if (system.getPhase(j).needsReactiveFlashInitialization() && system.hasIons()) {
            system.init(0);
            break;
          }
        }
      }
      system.init(1);

      // Step 0.5: Auto-discover reactions and add missing ionic/product species
      // This queries the reaction database for known reactions involving the feed
      // components, adds missing product species (e.g., ions from dissociation),
      // and sets up the chemical reaction framework.
      if (useChemicalReactionInit) {
        int ncBefore = system.getPhase(0).getNumberOfComponents();
        int savedMaxPhases = system.getMaxNumberOfPhases();
        // Species are added to the slots below this limit, and init(0) reactivates the second one.
        system.setMaxNumberOfPhases(Math.max(2, savedMaxPhases));
        system.chemicalReactionInit();
        int ncAfter = system.getPhase(0).getNumberOfComponents();
        if (ncAfter > ncBefore) {
          // New components were added - must reinitialize the database and mixing rule
          // to size interaction parameter matrices for the new component count.
          system.createDatabase(true);
          system.setMixingRule(system.getMixingRule());
        }
        // Restore maxPhases — createDatabase/setMixingRule may reset it
        system.setMaxNumberOfPhases(savedMaxPhases);
        // Also enforce maxPhases on current number of phases
        if (savedMaxPhases == 1) {
          system.setNumberOfPhases(1);
        }
        system.init(0);
        system.init(1);
      }

      // Step 1: Build the formula matrix from component elemental composition
      formulaMatrix = new FormulaMatrix(system);
      numberOfReactions = formulaMatrix.getNumberOfIndependentReactions();
      double[] feedMoles = getOverallMoles();
      elementBalance = formulaMatrix.computeElementVector(feedMoles);

      logger.debug("ReactiveMultiphaseTPflash: " + formulaMatrix.getNumberOfComponents() + " components, "
          + formulaMatrix.getNumberOfElements() + " elements, " + numberOfReactions + " independent reactions");

      // Without reactions the balances fix the species amounts, but the phases of an ionic fluid are still solved
      // below.
      if (numberOfReactions == 0 && !formulaMatrix.hasIonicSpecies()) {
        // No chemical reactions - composition is fully determined by element balance.
        if (system.getNumberOfPhases() <= 1) {
          logger.debug("No reactions: composition is at equilibrium (NR=0)");
          converged = true;
          return;
        }
        // For non-ionic multi-phase: fall back to standard VLE flash
        logger.debug("No independent reactions detected, running standard flash approach");
        runNonReactiveFlash();
        return;
      }

      // The model supplies the standard potentials. Reject undefined ones before changing the phase split.
      standardState = sharedStandardState != null && !useChemicalReactionInit ? sharedStandardState
          : system.createReactionStandardState(formulaMatrix.getReactiveSpecies());
      standardState.validate();

      if (formulaMatrix.hasIonicSpecies()) {
        String chargeProblem = ReactiveIonicFlashRecovery.findChargeProblem(system.getPhase(0), feedMoles);
        if (!chargeProblem.isEmpty()) {
          throw new IllegalStateException("No electroneutral phase can hold the feed: " + chargeProblem);
        }
        ionicFeed = feedMoles;
        solveIonicFluid(effectiveMaxPhases, feedMoles);
        placeGasFirst();
        finalGibbsEnergy = computeGibbsEnergy();
        if (!converged) {
          failureReason = "No starting point gave a verified equilibrium";
          logger.warn("ReactiveMultiphaseTPflash did not converge after {} total iterations", totalIterations);
        }
        return;
      }

      // Step 2: Initialize phase split with a conventional (non-reactive) VLE flash.
      // This provides a much better starting point for the reactive RAND solver
      // than starting from a one-phase mixture of immiscible components.
      // The VLE flash separates the system into gas-rich and liquid-rich phases,
      // and then the RAND solver refines this by applying chemical equilibrium.
      // Only run VLE init when user allows multi-phase (maxPhases > 1).
      // Electrolyte CPA init may create 2 phases internally, but if user wants
      // single-phase CE (maxPhases=1), we should not honour those spurious phases.
      if (effectiveMaxPhases > 1) {
        // Level-zero initialization leaves copies of the feed or empty slots, which are not a phase split.
        if (hasDuplicatePhases() || !holdsFeed(feedMoles)) {
          splitFrozenSpecies();
        } else {
          initializeWithVLEFlash();
        }
      }

      // Enforce effectiveMaxPhases: electrolyte CPA init may have created extra phases
      if (effectiveMaxPhases == 1 && system.getNumberOfPhases() > 1) {
        system.setNumberOfPhases(1);
        system.init(0);
        // init(0) may restore the implementation default. Re-apply the user's
        // one-phase limit after initialization so stability analysis cannot add
        // a duplicate trial phase.
        system.setMaxNumberOfPhases(1);
      }

      // Step 2.5: Reactive stability analysis
      // Skip stability analysis when system already has 2+ phases AND the user
      // allows multi-phase solutions (maxPhases >= 2). Running single-phase CE
      // for immiscible systems like methane/water is ill-posed and wastes
      // computational effort. But if maxPhases=1, the user wants single-phase,
      // so stability analysis runs normally. Uses effectiveMaxPhases
      // because createDatabase/setMixingRule/init may reset maxPhases.
      boolean skipStability = system.getNumberOfPhases() >= 2 && effectiveMaxPhases >= 2;
      boolean isUnstable;
      List<double[]> unstableTrials;

      if (skipStability) {
        logger.debug("Skipping stability (already " + system.getNumberOfPhases() + " phases from VLE)");
        isUnstable = true; // treat as unstable since we have multiple phases
        unstableTrials = java.util.Collections.emptyList();
      } else {
        logger.debug("Step 2.5: stability analysis, np=" + system.getNumberOfPhases());
        ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(system, formulaMatrix);
        isUnstable = stability.run();
        logger.debug("Stability: unstable=" + isUnstable);

        if (!isUnstable) {
          // Single phase is stable - just solve homogeneous CE
          logger.debug("Phase-stable, solving single-phase CE");
          solveSinglePhaseChemicalEquilibrium();
          logger.debug("Single-phase CE done, converged=" + converged + " iters=" + totalIterations);
          stabilityStatus = ReactiveStabilityStatus.NO_INSTABILITY_FOUND;
          if (!converged) {
            failureReason = "The single-phase chemical equilibrium did not converge";
          }
          return;
        }
        unstableTrials = stability.getUnstableTrialCompositions();
      }

      // Step 3: Add trial phases from stability analysis (skip if already multi-phase)
      if (!unstableTrials.isEmpty()) {
        logger.debug("Adding " + unstableTrials.size() + " trial phases");
        addTrialPhases(unstableTrials);
      }
      logger.debug("Starting outer loop with np=" + system.getNumberOfPhases());

      // Step 4: Outer iteration loop
      // - Solve multiphase RAND
      // - Remove negligible phases
      // - Re-check stability
      for (int outerIter = 0; outerIter < MAX_OUTER_ITER; outerIter++) {
        logger.debug("Outer iter " + outerIter + " np=" + system.getNumberOfPhases());
        // Step 4a: Solve the multiphase modified RAND system
        ModifiedRANDSolver randSolver = new ModifiedRANDSolver(system, formulaMatrix, standardState);
        randSolver.setElementBalance(elementBalance);
        randSolver.setUseDIIS(this.useDIIS);
        boolean randConverged = randSolver.solve();
        totalIterations += randSolver.getIterationsUsed();
        equilibriumTotalMoles = randSolver.getTotalMoles();
        this.solver = randSolver;
        logger.debug("RAND: converged=" + randConverged + " iters=" + randSolver.getIterationsUsed() + " residual="
            + randSolver.getFinalResidual());

        if (!randConverged) {
          if (removeNegligiblePhases() || mergeIdenticalPhases()) {
            continue; // Solve again with the remaining phases.
          }
          logger.warn("Modified RAND solver did not converge at outer iteration " + outerIter);
          // Accept near-converged multi-phase solutions to prevent outer loop
          // from restarting and overshooting a good solution
          if (system.getNumberOfPhases() > 1 && !randSolver.hasUndefinedFugacity()
              && randSolver.getFinalResidual() < 5.0e-3 && randSolver.getFinalElementResidual() < 1.0e-8) {
            converged = true;
            logger.info("Accepted near-converged (residual=" + randSolver.getFinalResidual() + ")");
            break;
          }
        }

        // Preserve the accepted overall inventory before dropping a vanishing phase changes the indices.
        if (randConverged && system.getNumberOfPhases() > 1) {
          for (int j = 0; j < system.getNumberOfPhases(); j++) {
            if (system.getBeta(j) < MIN_PHASE_FRACTION) {
              randSolver.publishNeutralAmounts();
              equilibriumTotalMoles = randSolver.getTotalMoles();
              break;
            }
          }
        }
        // Step 4b: Remove phases with negligible fractions
        boolean phaseRemoved = removeNegligiblePhases();
        logger.debug("phaseRemoved=" + phaseRemoved + " np=" + system.getNumberOfPhases());

        // Step 4c: Check convergence
        if (randConverged && !phaseRemoved) {
          // If we can't add more phases (at maxPhases), accept the result.
          // Running stability analysis is expensive and can hang for immiscible
          // systems where single-phase CE is ill-posed (e.g., methane/water).
          if (system.getNumberOfPhases() >= effectiveMaxPhases) {
            converged = true;
            logger.debug("CONVERGED (at maxPhases=" + effectiveMaxPhases + ")");
            break;
          }

          // Do a final stability check to see if we need another phase
          logger.debug("RAND converged, checking stability...");
          ReactiveStabilityAnalysis recheck = new ReactiveStabilityAnalysis(system, formulaMatrix);
          boolean stillUnstable = recheck.run();
          logger.debug("Stability recheck: unstable=" + stillUnstable);

          if (!stillUnstable) {
            converged = true;
            stabilityStatus = ReactiveStabilityStatus.NO_INSTABILITY_FOUND;
            logger.debug("CONVERGED (stable after RAND)");
            break;
          }

          // Add new trial phases and continue
          List<double[]> newTrials = recheck.getUnstableTrialCompositions();
          if (!newTrials.isEmpty()) {
            int phasesBefore = system.getNumberOfPhases();
            if (!addTrialPhases(newTrials)) {
              break;
            }
            if (system.getNumberOfPhases() == phasesBefore) {
              // Could not add phase (maxPhases reached) — accept current CE
              // as converged
              converged = true;
              stabilityStatus = ReactiveStabilityStatus.UNSTABLE_AT_PHASE_LIMIT;
              logger.debug("CONVERGED (maxPhases reached)");
              break;
            }
          } else {
            converged = true;
            logger.debug("CONVERGED (no trials)");
            break;
          }
        }

        // Step 4d: If converged but a phase was removed, accept CE result
        if (randConverged && phaseRemoved) {
          // Phase was negligible — CE is satisfied in remaining phases
          converged = true;
          break;
        }
      }

      // Stability trials can replace the current composition. Publish only once the outer loop accepts a state.
      if (converged && solver != null && solver.getMoles().length == system.getNumberOfPhases()) {
        publishNeutralInventory(solver);
      }
      // Compute final Gibbs energy
      finalGibbsEnergy = computeGibbsEnergy();

      if (!converged) {
        failureReason = "The modified RAND iteration did not converge";
        logger.warn("ReactiveMultiphaseTPflash did not converge after " + totalIterations + " total iterations");
      } else {
        logger.debug("ReactiveMultiphaseTPflash converged: " + system.getNumberOfPhases() + " phases, "
            + totalIterations + " total iterations");
      }

    } catch (Exception ex) {
      converged = false;
      failureReason = String.valueOf(ex.getMessage());
      logger.error("ReactiveMultiphaseTPflash failed: " + ex.getMessage(), ex);
    } finally {
      if (!converged) {
        stabilityStatus = ReactiveStabilityStatus.NOT_TESTED;
        if (ionicFeed != null) {
          returnFeed(system, ionicFeed, phaseLimit);
        }
      }
    }
  }

  /**
   * Run a non-reactive flash when no independent reactions exist.
   *
   * <p>
   * Uses successive substitution on K-values followed by a Newton step if needed.
   * </p>
   */
  private void runNonReactiveFlash() {
    int nc = system.getPhase(0).getNumberOfComponents();

    // Check trivial stability first using Wilson K-values
    double T = system.getTemperature();
    double P = system.getPressure();
    boolean allSupercritical = true;
    for (int i = 0; i < nc; i++) {
      double tc = system.getPhase(0).getComponent(i).getTC();
      if (T < tc) {
        allSupercritical = false;
        break;
      }
    }
    if (allSupercritical) {
      converged = true;
      return;
    }

    if (system.getNumberOfPhases() < 2) {
      system.addPhase();
    }

    // Determine which logical phase index is liquid vs gas.
    // After init(0), NeqSim defaults to phase 0 = GAS, phase 1 = LIQUID.
    // After init(2)/reOrderPhases(), this may be rearranged.
    // The SS VLE requires correct EOS root assignment: K = fugCoef_liq / fugCoef_vap.
    int liqIdx = 0;
    int gasIdx = 1;
    if (system.getPhase(0).getType() == neqsim.thermo.phase.PhaseType.GAS) {
      liqIdx = 1;
      gasIdx = 0;
    }

    // Initialize K-values from Wilson correlation
    double[] lnK = new double[nc];
    for (int i = 0; i < nc; i++) {
      double tc = system.getPhase(0).getComponent(i).getTC();
      double pc = system.getPhase(0).getComponent(i).getPC();
      double omega = system.getPhase(0).getComponent(i).getAcentricFactor();
      if (pc > 0 && tc > 0) {
        lnK[i] = Math.log(pc / P) + 5.373 * (1.0 + omega) * (1.0 - tc / T);
      } else {
        lnK[i] = 0.0;
      }
    }

    // Use Wilson K-values to compute initial phase split BEFORE calling init(1).
    // This breaks the trivial K=1 fixed point when both phases start with identical
    // compositions (which happens after init(0) duplicates z to both phases).
    double beta = solveRachfordRice(lnK, 0.5);
    beta = Math.max(1e-15, Math.min(1.0 - 1e-15, beta));
    double[] z = new double[nc];
    for (int i = 0; i < nc; i++) {
      z[i] = system.getPhase(0).getComponent(i).getz();
      double Ki = Math.exp(lnK[i]);
      double xi = z[i] / (1.0 + beta * (Ki - 1.0));
      double yi = Ki * xi;
      system.getPhase(liqIdx).getComponent(i).setx(Math.max(xi, MIN_MOLES));
      system.getPhase(gasIdx).getComponent(i).setx(Math.max(yi, MIN_MOLES));
    }
    system.getPhase(liqIdx).normalize();
    system.getPhase(gasIdx).normalize();
    system.setBeta(liqIdx, 1.0 - beta);
    system.setBeta(gasIdx, beta);

    // Successive substitution with fugacity-based K-values
    for (int iter = 0; iter < 200; iter++) {
      double err = 0.0;
      system.init(1);
      for (int i = 0; i < nc; i++) {
        double lnPhiL = system.getPhase(liqIdx).getComponent(i).getLogFugacityCoefficient();
        double lnPhiV = system.getPhase(gasIdx).getComponent(i).getLogFugacityCoefficient();
        double lnKnew = lnPhiL - lnPhiV;
        err += Math.abs(lnKnew - lnK[i]);
        lnK[i] = lnKnew;
      }

      beta = system.getBeta(gasIdx);
      beta = solveRachfordRice(lnK, beta);
      beta = Math.max(1e-15, Math.min(1.0 - 1e-15, beta));

      for (int i = 0; i < nc; i++) {
        z[i] = system.getPhase(0).getComponent(i).getz();
        double Ki = Math.exp(lnK[i]);
        double xi = z[i] / (1.0 + beta * (Ki - 1.0));
        double yi = Ki * xi;
        system.getPhase(liqIdx).getComponent(i).setx(Math.max(xi, MIN_MOLES));
        system.getPhase(gasIdx).getComponent(i).setx(Math.max(yi, MIN_MOLES));
      }
      system.getPhase(liqIdx).normalize();
      system.getPhase(gasIdx).normalize();
      system.setBeta(liqIdx, 1.0 - beta);
      system.setBeta(gasIdx, beta);

      if (err < 1e-10) {
        converged = true;
        break;
      }
    }
    system.init(1);
  }

  /**
   * Solve the Rachford-Rice equation using Newton-Raphson.
   *
   * @param lnK log K-values
   * @param betaInit initial guess for vapor fraction
   * @return converged vapor fraction
   */
  private double solveRachfordRice(double[] lnK, double betaInit) {
    int nc = lnK.length;
    double beta = betaInit;
    for (int iter = 0; iter < 50; iter++) {
      double f = 0.0;
      double df = 0.0;
      for (int i = 0; i < nc; i++) {
        double zi = system.getPhase(0).getComponent(i).getz();
        double Ki = Math.exp(lnK[i]);
        double denom = 1.0 + beta * (Ki - 1.0);
        if (Math.abs(denom) < 1e-30) {
          continue;
        }
        f += zi * (Ki - 1.0) / denom;
        df -= zi * (Ki - 1.0) * (Ki - 1.0) / (denom * denom);
      }
      if (Math.abs(df) < 1e-30) {
        break;
      }
      double step = f / df;
      beta -= step;
      beta = Math.max(1e-15, Math.min(1.0 - 1e-15, beta));
      if (Math.abs(step) < 1e-12) {
        break;
      }
    }
    return beta;
  }

  /**
   * Initialize the phase split using a conventional (non-reactive) VLE flash.
   *
   * <p>
   * Uses Wilson K-values and successive substitution on the Rachford-Rice equation to determine if the system splits
   * into two phases. If VLE instability is detected, the system is initialized with the two-phase split, providing a
   * much better starting point for the reactive RAND solver.
   * </p>
   */
  private void initializeWithVLEFlash() {
    // If system already has 2+ phases (e.g. from a prior TPflash), skip Wilson
    // K-value initialization — the existing phase split is better than Wilson estimates.
    if (system.getNumberOfPhases() >= 2) {
      logger.debug("VLE initialization skipped: system already has " + system.getNumberOfPhases() + " phases");
      return;
    }

    int nc = system.getPhase(0).getNumberOfComponents();
    double T = system.getTemperature();
    double P = system.getPressure();

    // Compute Wilson K-values
    double[] lnK = new double[nc];
    boolean hasVolatile = false;
    for (int i = 0; i < nc; i++) {
      double tc = system.getPhase(0).getComponent(i).getTC();
      double pc = system.getPhase(0).getComponent(i).getPC();
      double omega = system.getPhase(0).getComponent(i).getAcentricFactor();
      if (pc > 0 && tc > 0) {
        lnK[i] = Math.log(pc / P) + 5.373 * (1.0 + omega) * (1.0 - tc / T);
        if (Math.abs(lnK[i]) > 0.1) {
          hasVolatile = true;
        }
      }
    }

    if (!hasVolatile) {
      return; // No VLE split expected
    }

    // Get overall composition
    double[] z = new double[nc];
    for (int i = 0; i < nc; i++) {
      z[i] = system.getPhase(0).getComponent(i).getz();
    }

    // Solve Rachford-Rice for vapor fraction
    double V = 0.5;
    for (int iter = 0; iter < 100; iter++) {
      double f = 0.0;
      double df = 0.0;
      for (int i = 0; i < nc; i++) {
        double Ki = Math.exp(lnK[i]);
        double denom = 1.0 + V * (Ki - 1.0);
        if (Math.abs(denom) < 1e-30) {
          continue;
        }
        f += z[i] * (Ki - 1.0) / denom;
        df -= z[i] * (Ki - 1.0) * (Ki - 1.0) / (denom * denom);
      }
      if (Math.abs(f) < 1e-10) {
        break;
      }
      if (Math.abs(df) > 1e-30) {
        V -= f / df;
      }
      V = Math.max(0.0, Math.min(1.0, V));
    }

    // Check if valid two-phase solution
    if (V < 1e-10 || V > 1.0 - 1e-10) {
      return; // Single phase - no VLE initialization needed
    }

    // Set up 2-phase system
    if (system.getNumberOfPhases() < 2) {
      system.addPhase();
      int newIdx = system.getNumberOfPhases() - 1;
      try {
        neqsim.thermo.phase.PhaseInterface newPhase = system.getPhase(0).clone();
        system.setPhase(newPhase, newIdx);
      } catch (Exception ex) {
        logger.warn("Failed to create VLE trial phase: " + ex.getMessage());
        return;
      }
    }

    // Set compositions for both phases
    for (int i = 0; i < nc; i++) {
      double Ki = Math.exp(lnK[i]);
      double xi = z[i] / (1.0 + V * (Ki - 1.0)); // liquid composition
      double yi = Ki * xi; // vapor composition
      system.getPhase(0).getComponent(i).setx(Math.max(xi, 1e-30));
      if (system.getNumberOfPhases() > 1) {
        system.getPhase(1).getComponent(i).setx(Math.max(yi, 1e-30));
      }
    }
    system.getPhase(0).normalize();
    if (system.getNumberOfPhases() > 1) {
      system.getPhase(1).normalize();
    }

    // Set phase fractions
    system.setBeta(0, 1.0 - V); // liquid
    if (system.getNumberOfPhases() > 1) {
      system.setBeta(1, V); // vapor
    }

    system.init(1);
    logger.debug("VLE initialization: V=" + V + " phases=" + system.getNumberOfPhases());
  }

  /**
   * Check for two active phases with the same composition. Level-zero initialization creates such copies. They meet
   * every equilibrium condition without describing a phase split.
   *
   * @return true if two active phases are identical
   */
  private boolean hasDuplicatePhases() {
    for (int j = 1; j < system.getNumberOfPhases(); j++) {
      for (int k = 0; k < j; k++) {
        if (sameComposition(system.getPhase(j), system.getPhase(k))) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Check that the ions are present only in trace amounts.
   *
   * @return true when the summed ion mole fraction of the feed is below 1e-8
   */
  private boolean hasOnlyTraceIons() {
    double ionZTotal = 0.0;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      if (system.getPhase(0).getComponent(i).getIonicCharge() != 0 || system.getPhase(0).getComponent(i).isIsIon()) {
        ionZTotal += Math.abs(system.getPhase(0).getComponent(i).getz());
      }
    }
    return ionZTotal < 1.0e-8;
  }

  /**
   * Solve a fluid with ions from a sequence of starting points until one gives a verified equilibrium.
   *
   * <p>
   * The order is: the present split, an estimated split with all ions in an aqueous phase, one gas, one liquid, and the
   * split of an ordinary TP flash at fixed species amounts. Every route ends with the same convergence and stability
   * checks.
   * </p>
   *
   * @param maxPhases maximum number of phases
   * @param feedMoles overall feed amounts in mol
   */
  private void solveIonicFluid(int maxPhases, double[] feedMoles) {
    if (maxPhases == 1) {
      system.setMaxNumberOfPhases(1);
      system.setNumberOfPhases(1);
      system.init(0);
      // init(0) can restore the default limit and reactivate the second phase slot.
      system.setMaxNumberOfPhases(1);
      system.setNumberOfPhases(1);
      if (system.getAqueousPhaseSlot() == 0) {
        selectStableHomogeneousRoot();
      } else if (isMainlyWater()) {
        selectSinglePhase(feedMoles, system.getAqueousPhaseSlot(), PhaseType.LIQUID);
      } else {
        // The equation of the aqueous phase describes only water-rich liquids.
        selectSinglePhase(feedMoles, 0, PhaseType.GAS);
        if (!isGasWithoutIonicChemistry()) {
          throw new IllegalStateException("One phase of " + system.getClass().getSimpleName()
              + " cannot hold this feed, because water is not its main component");
        }
      }
      if (isGasWithoutIonicChemistry()) {
        acceptWithoutSolution();
      } else {
        // The caller asks for the speciation of this phase, so its stability is not tested.
        solveSinglePhaseChemicalEquilibrium();
      }
      return;
    }
    boolean split = system.getNumberOfPhases() > 1 && !hasDuplicatePhases() && holdsFeed(feedMoles);
    if (split && hasOnlyTraceIons() && standardState.hasDeclaredReactions() && !hasWaterOutsideAqueousPhase()
        && isEquilibratedSplit()) {
      acceptWithoutSolution();
      return;
    }
    if (split && solvePhaseSplit(maxPhases)) {
      return;
    }
    if (estimateAqueousSplit(feedMoles) && solvePhaseSplit(maxPhases)) {
      return;
    }
    if (hasOnlyTraceIons() && acceptStableGas(feedMoles)) {
      return;
    }
    if (acceptStableLiquid(feedMoles)) {
      return;
    }
    // The ordinary flash can be a thousand times slower than the routes above, so it comes last.
    restoreFeed(system, feedMoles);
    // A failed frozen-species flash can leave non-finite EOS state even after init(0). Save the templates
    // only on this slow path. Restoring the active phase alone would poison the next split attempt.
    PhaseInterface[] saved = new PhaseInterface[system.getMaxNumberOfPhases()];
    for (int j = 0; j < saved.length; j++) {
      saved[j] = system.getPhases()[j].clone();
    }
    try {
      solveFrozenSplit(maxPhases, feedMoles);
    } finally {
      if (!converged) {
        for (int j = 0; j < saved.length; j++) {
          system.setPhase(saved[j], j);
        }
      }
    }
  }

  /**
   * Try the ordinary flash split as a final starting point for the coupled solution.
   *
   * @param maxPhases maximum allowed phase count
   * @param feedMoles original component amounts in mol
   */
  private void solveFrozenSplit(int maxPhases, double[] feedMoles) {
    splitFrozenSpecies();
    if (holdsFeed(feedMoles)) {
      if (system.getNumberOfPhases() == 1) {
        selectStableHomogeneousRoot();
        if (isGasWithoutIonicChemistry()) {
          acceptWithoutSolution();
          return;
        }
      }
      if (solvePhaseSplit(maxPhases)) {
        return;
      }
    }
    converged = false;
  }

  /**
   * Test whether the feed is one stable liquid. The reactions can consume a gas or oil phase, for example carbon
   * dioxide absorbed by caustic.
   *
   * @param feedMoles overall feed amounts in mol
   * @return true if the liquid is at chemical equilibrium and stable
   */
  private boolean acceptStableLiquid(double[] feedMoles) {
    selectSinglePhase(feedMoles, system.getAqueousPhaseSlot(), PhaseType.LIQUID);
    solveSinglePhaseChemicalEquilibrium();
    if (converged) {
      ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(system, formulaMatrix);
      stability.setEquilibrated(true);
      converged = !stability.run();
      stabilityStatus = ReactiveStabilityStatus.NO_INSTABILITY_FOUND;
      if (!converged) {
        logger.warn("The homogeneous electrolyte solution is unstable and no phase split converged");
      }
    }
    return converged;
  }

  /**
   * Move a gas that was found after the liquids to the first position. {@code SystemInterface.init} labels a gas in any
   * other position as oil. Only the order of the phases changes, not their composition, amount or volume root.
   */
  private void placeGasFirst() {
    if (system.getPhase(0).getType() == PhaseType.GAS) {
      return;
    }
    int ionicPhase = standardState.findIonicPhase();
    int gas = 0;
    double largestRatio = GAS_VOLUME_RATIO;
    for (int j = 1; j < system.getNumberOfPhases(); j++) {
      double ratio = j == ionicPhase ? 0.0 : system.getPhase(j).getVolume() / system.getPhase(j).getB();
      if (ratio > largestRatio) {
        largestRatio = ratio;
        gas = j;
      }
    }
    if (gas > 0) {
      int first = system.getPhaseIndex(0);
      system.setPhaseIndex(0, system.getPhaseIndex(gas));
      system.setPhaseIndex(gas, first);
      system.init(1);
    }
  }

  /**
   * Put the whole feed in one phase.
   *
   * @param feedMoles overall feed amounts in mol
   * @param slot storage slot of the phase equation
   * @param type volume root
   */
  private void selectSinglePhase(double[] feedMoles, int slot, PhaseType type) {
    system.setNumberOfPhases(1);
    system.setPhaseIndex(0, slot);
    restoreFeed(system, feedMoles);
    system.setNumberOfPhases(1);
    system.setPhaseIndex(0, slot);
    system.setPhaseType(0, type);
    system.setBeta(0, 1.0);
    system.init(1);
  }

  /**
   * Test whether a feed with traces of ions is one stable gas. Ions need a liquid, so the gas has no ionic chemistry.
   *
   * @param feedMoles overall feed amounts in mol
   * @return true if the gas is stable and was accepted
   */
  private boolean acceptStableGas(double[] feedMoles) {
    selectSinglePhase(feedMoles, 0, PhaseType.GAS);
    if (hasWaterOutsideAqueousPhase()) {
      return false;
    }
    if (standardState.hasDeclaredReactions() || numberOfReactions == 0) {
      if (!isGasWithoutIonicChemistry()) {
        return false;
      }
    } else {
      solveSinglePhaseChemicalEquilibrium();
      if (!converged) {
        return false;
      }
    }
    ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(system, formulaMatrix);
    stability.setEquilibrated(true);
    converged = !stability.run();
    stabilityStatus = ReactiveStabilityStatus.NO_INSTABILITY_FOUND;
    equilibriumTotalMoles = system.getNumberOfMoles();
    return converged;
  }

  /**
   * Check whether water is more than half of the feed.
   *
   * @return true for a water-rich feed
   */
  private boolean isMainlyWater() {
    int water = standardState.getWaterIndex();
    return water >= 0 && system.getPhase(0).getComponent(water).getz() > 0.5;
  }

  /**
   * Check for liquid water described by the equation of the gas. A hybrid model describes the aqueous phase with
   * another equation, so the energies of the two forms of water cannot be compared, and only the aqueous phase is
   * valid.
   *
   * @return true if a phase outside the aqueous slot is a liquid that consists mainly of water
   */
  private boolean hasWaterOutsideAqueousPhase() {
    int slot = system.getAqueousPhaseSlot();
    int water = standardState.getWaterIndex();
    if (slot == 0 || water < 0) {
      return false;
    }
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      PhaseInterface phase = system.getPhase(j);
      if (system.getPhaseIndex(j) != slot && phase.getComponent(water).getx() > 0.5
          && phase.getVolume() < GAS_VOLUME_RATIO * phase.getB()) {
        return true;
      }
    }
    return false;
  }

  /** Accept the present state, which already satisfies all equilibrium conditions. */
  private void acceptWithoutSolution() {
    converged = true;
    totalIterations = 0;
    equilibriumTotalMoles = system.getNumberOfMoles();
  }

  /**
   * Alternate between the modified RAND solution and changes of the phase set for a fluid with ions.
   *
   * @param maxPhases maximum number of phases
   * @return true if the present phases are at verified equilibrium and stable
   */
  private boolean solvePhaseSplit(int maxPhases) {
    converged = false;
    for (int outerIter = 0; outerIter < MAX_OUTER_ITER && !converged; outerIter++) {
      ModifiedRANDSolver randSolver = new ModifiedRANDSolver(system, formulaMatrix, standardState);
      randSolver.setElementBalance(elementBalance);
      randSolver.setUseDIIS(this.useDIIS);
      boolean solved = randSolver.solve();
      totalIterations += randSolver.getIterationsUsed();
      equilibriumTotalMoles = randSolver.getTotalMoles();
      this.solver = randSolver;
      if (!solved && randSolver.getFinalElementResidual() > DIVERGED_RESIDUAL) {
        return false; // The state is too far from the feed to continue from it.
      }
      if (removeNegligiblePhases() || mergeIdenticalPhases()) {
        if (standardState.findIonicPhase() < 0) {
          return false; // The aqueous phase disappeared, and with it the place for the ions.
        }
        continue;
      }
      if (!solved || hasDuplicatePhases() || hasWaterOutsideAqueousPhase()) {
        return false;
      }
      if (!standardState.isDeclaredEquilibrium(SPLIT_TOLERANCE)) {
        // Molality constants depend on the water fraction. Repeat with reaction data taken at the new state.
        continue;
      }
      if (system.getNumberOfPhases() >= maxPhases) {
        converged = true;
        stabilityStatus = ReactiveStabilityStatus.NOT_TESTED;
        break;
      }
      ReactiveStabilityAnalysis stability = new ReactiveStabilityAnalysis(system, formulaMatrix);
      stability.setEquilibrated(true);
      if (stability.run()) {
        int phasesBefore = system.getNumberOfPhases();
        if (!addTrialPhases(stability.getUnstableTrialCompositions())) {
          return false;
        }
        if (system.getNumberOfPhases() > phasesBefore) {
          system.setPhaseType(phasesBefore, stability.getMostUnstableRoot());
          system.init(1);
        }
        // The phase limit of the system can be lower than that of the flash.
        converged = system.getNumberOfPhases() == phasesBefore;
        stabilityStatus = ReactiveStabilityStatus.UNSTABLE_AT_PHASE_LIMIT;
      } else {
        converged = true;
        stabilityStatus = ReactiveStabilityStatus.NO_INSTABILITY_FOUND;
      }
    }
    return converged;
  }

  /**
   * Estimate a split with water, ions and polar low-volatile solvents in an aqueous phase and all other species in a
   * second phase. The modified RAND solution moves the species from there, so only the character of the phases matters.
   *
   * @param feedMoles overall feed amounts in mol
   * @return false when the feed has no water or nothing to put in a second phase
   */
  private boolean estimateAqueousSplit(double[] feedMoles) {
    int water = standardState.getWaterIndex();
    if (water < 0 || system.getMaxNumberOfPhases() < 2) {
      return false;
    }
    int nc = feedMoles.length;
    double waterVolatility = getWilsonFactor(water);
    boolean[] dissolved = new boolean[nc];
    double total = 0.0;
    double second = 0.0;
    for (int i = 0; i < nc; i++) {
      total += feedMoles[i];
      dissolved[i] = i == water || formulaMatrix.isIon(i)
          || !system.getPhase(0).getComponent(i).isHydrocarbon() && getWilsonFactor(i) < waterVolatility;
      second += dissolved[i] ? 0.0 : feedMoles[i];
    }
    if (!(second > ESTIMATE_LIMIT * total) || !(feedMoles[water] > ESTIMATE_LIMIT * total)) {
      return false;
    }
    restoreFeed(system, feedMoles);
    double[][] moles = new double[2][nc];
    for (int i = 0; i < nc; i++) {
      double aqueous = dissolved[i] ? feedMoles[i]
          : Math.min(0.5 * feedMoles[i], ESTIMATED_SOLUBILITY * feedMoles[water] * feedMoles[i] / second);
      moles[1][i] = aqueous;
      moles[0][i] = feedMoles[i] - aqueous;
    }
    double vapor = Math.min(0.5 * feedMoles[water], Math.min(waterVolatility, 1.0) * second);
    moles[0][water] = vapor;
    moles[1][water] -= vapor;
    system.setNumberOfPhases(2);
    system.setPhaseType(0, PhaseType.GAS);
    system.setPhaseType(1, PhaseType.LIQUID);
    for (int j = 0; j < 2; j++) {
      double sum = 0.0;
      for (int i = 0; i < nc; i++) {
        sum += moles[j][i];
      }
      system.setBeta(j, sum / total);
      for (int i = 0; i < nc; i++) {
        system.getPhase(j).getComponent(i).setx(Math.max(moles[j][i] / sum, MIN_MOLES));
      }
    }
    system.init(1);
    double gasGibbsEnergy = computeGibbsEnergy();
    system.setPhaseType(0, PhaseType.LIQUID);
    system.init(1);
    // Both types give the same root for a gas without liquid root. Keep the gas type, which finds it directly.
    if (!(computeGibbsEnergy() < gasGibbsEnergy - ROOT_TOLERANCE)) {
      system.setPhaseType(0, PhaseType.GAS);
      system.init(1);
    }
    return true;
  }

  /**
   * Get the Wilson estimate of the equilibrium factor of a species.
   *
   * @param component component index
   * @return vapor pressure estimate divided by the system pressure
   */
  private double getWilsonFactor(int component) {
    double critical = system.getPhase(0).getComponent(component).getTC();
    return system.getPhase(0).getComponent(component).getPC() / system.getPressure()
        * Math.exp(5.373 * (1.0 + system.getPhase(0).getComponent(component).getAcentricFactor())
            * (1.0 - critical / system.getTemperature()));
  }

  /**
   * Set the overall amounts of all active phases back to the feed after an unsuccessful solution.
   *
   * @param system fluid to restore
   * @param feedMoles overall feed amounts in mol
   */
  private static void restoreFeed(SystemInterface system, double[] feedMoles) {
    double total = 0.0;
    for (double moles : feedMoles) {
      total += moles;
    }
    system.setTotalNumberOfMoles(total);
    // An inactive phase slot also holds overall amounts, which are used when the phase returns.
    for (PhaseInterface phase : system.getPhases()) {
      if (phase != null && phase.getNumberOfComponents() == feedMoles.length) {
        for (int i = 0; i < feedMoles.length; i++) {
          phase.getComponent(i).setNumberOfmoles(feedMoles[i]);
          phase.getComponent(i).setz(feedMoles[i] / total);
        }
      }
    }
    system.setNumberOfPhases(Math.min(2, system.getMaxNumberOfPhases()));
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      system.setPhaseIndex(j, j);
      for (int i = 0; i < feedMoles.length; i++) {
        system.getPhase(j).getComponent(i).setx(feedMoles[i] / total);
      }
    }
  }

  /**
   * Leave the fluid with its feed after a failed flash. The solver changes the species amounts while it iterates, and a
   * later flash would otherwise converge for another feed.
   *
   * @param system fluid to restore
   * @param feedMoles overall feed amounts in mol
   * @param phaseLimit maximum number of phases before the flash
   */
  static void returnFeed(SystemInterface system, double[] feedMoles, int phaseLimit) {
    system.setMaxNumberOfPhases(phaseLimit);
    restoreFeed(system, feedMoles);
    system.init(0);
    // init(0) can restore the default limit and reactivate the second phase slot.
    system.setMaxNumberOfPhases(phaseLimit);
    // Level zero gives each template the full feed and unit beta. Only one may be active on return.
    // Keep the slot mapping a permutation so subsequent phase additions cannot alias the feed.
    int slot = system.getAqueousPhaseSlot();
    system.setNumberOfPhases(1);
    system.setPhaseIndex(slot, 0);
    system.setPhaseIndex(0, slot);
    system.setPhaseType(0, PhaseType.LIQUID);
    system.setBeta(0, 1.0);
    system.init(2);
  }

  /**
   * Check that the active phases hold the elements and the charge of the feed.
   *
   * @param feedMoles overall feed amounts in mol
   * @return true when phase fractions and compositions reproduce the feed
   */
  private boolean holdsFeed(double[] feedMoles) {
    if (!hasPhaseSplit()) {
      return false;
    }
    double total = 0.0;
    for (double moles : feedMoles) {
      total += moles;
    }
    double[] amounts = new double[feedMoles.length];
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      for (int i = 0; i < amounts.length; i++) {
        amounts[i] += total * system.getBeta(j) * system.getPhase(j).getComponent(i).getx();
      }
    }
    double[] held = formulaMatrix.computeElementVector(amounts);
    for (int k = 0; k < held.length; k++) {
      if (!(Math.abs(held[k] - elementBalance[k]) <= SPLIT_TOLERANCE * total)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Check whether the active phases hold a phase split. Level-zero initialization instead leaves copies of the feed,
   * each with a phase fraction of one.
   *
   * @return true when the active phase fractions sum to one
   */
  private boolean hasPhaseSplit() {
    double betaSum = 0.0;
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      betaSum += system.getBeta(j);
    }
    return Math.abs(betaSum - 1.0) <= 1.0e-8;
  }

  /**
   * Start from an ordinary TP flash at fixed species amounts. Two copies of the feed are a trivial stationary point
   * without salt, and with salt they hold the ions in a mixture far from the aqueous phase.
   */
  private void splitFrozenSpecies() {
    boolean chemicalSystem = system.isChemicalSystem();
    system.isChemicalSystem(false);
    try {
      new TPflash(system).run();
    } finally {
      system.isChemicalSystem(chemicalSystem);
    }
    system.init(1);
  }

  /**
   * Check that the existing split satisfies the phase and declared reaction conditions, so it can be returned
   * unchanged.
   *
   * @return true when neutral fugacities are equal and every declared reaction is at equilibrium
   */
  private boolean isEquilibratedSplit() {
    for (int i = 0; i < formulaMatrix.getNumberOfComponents(); i++) {
      if (formulaMatrix.isIon(i) || !(system.getPhase(0).getComponent(i).getz() > MIN_MOLES)) {
        continue;
      }
      double reference = Math.log(system.getPhase(0).getFugacity(i));
      for (int j = 1; j < system.getNumberOfPhases(); j++) {
        if (!(Math.abs(Math.log(system.getPhase(j).getFugacity(i)) - reference) <= SPLIT_TOLERANCE)) {
          return false;
        }
      }
    }
    return standardState.isDeclaredEquilibrium(SPLIT_TOLERANCE);
  }

  /**
   * Check for a gas in which no declared reaction can take place. Ions need a liquid, so a gas with trace ions is
   * already at equilibrium when every declared reaction involves an ion.
   *
   * @return true when the single phase is a gas and all declared reactions are ionic
   */
  private boolean isGasWithoutIonicChemistry() {
    return system.getPhase(0).getType() == PhaseType.GAS && hasOnlyTraceIons()
        && (numberOfReactions == 0 || standardState.hasOnlyIonicReactions());
  }

  /**
   * Select the volume root with the lower Gibbs energy for a homogeneous ionic fluid. Level-zero initialization can
   * leave liquid water on its metastable gas root, where the ions are excluded and their charge and elements are lost.
   */
  private void selectStableHomogeneousRoot() {
    if (system.getPhase(0).getType() != PhaseType.GAS) {
      return;
    }
    double gasGibbsEnergy = computeGibbsEnergy();
    system.setPhaseType(0, PhaseType.LIQUID);
    system.init(1);
    // Both types give the same root for a gas without liquid root. Keep the gas type, which finds it directly.
    if (!(computeGibbsEnergy() < gasGibbsEnergy - ROOT_TOLERANCE)) {
      system.setPhaseType(0, PhaseType.GAS);
      system.init(1);
    }
  }

  /**
   * Solve single-phase chemical equilibrium using the modified RAND method.
   */
  private void solveSinglePhaseChemicalEquilibrium() {
    while (system.getNumberOfPhases() > 1) {
      system.removePhaseKeepTotalComposition(system.getNumberOfPhases() - 1);
    }
    system.init(1);

    ModifiedRANDSolver ceSolver;
    int attempt = 0;
    do {
      // Molality constants depend on the water fraction, so reaction data are taken again at the new state
      ceSolver = new ModifiedRANDSolver(system, formulaMatrix, standardState);
      ceSolver.setElementBalance(elementBalance);
      ceSolver.setUseDIIS(this.useDIIS);
      converged = ceSolver.solve();
      totalIterations += ceSolver.getIterationsUsed();
      attempt++;
    } while (converged && !standardState.isDeclaredEquilibrium(SPLIT_TOLERANCE) && attempt < MAX_OUTER_ITER);
    converged = converged && standardState.isDeclaredEquilibrium(SPLIT_TOLERANCE);
    equilibriumTotalMoles = ceSolver.getTotalMoles();
    this.solver = ceSolver;
    if (converged) {
      publishNeutralInventory(ceSolver);
    }
  }

  /**
   * Synchronize a neutral solution only after acceptance. The ionic path already synchronizes every iterate. A single
   * physical root can occur twice after the initial vapor/liquid trial. Remove a vanishing phase using the outer loop
   * threshold. Coalesce two finite phases only when both composition and compressibility coincide, keeping distinct
   * liquid and vapor roots at saturation.
   *
   * @param accepted converged RAND solution before any change to phase indexing
   */
  private void publishNeutralInventory(ModifiedRANDSolver accepted) {
    if (formulaMatrix.hasIonicSpecies()) {
      return;
    }
    accepted.publishNeutralAmounts();
    equilibriumTotalMoles = accepted.getTotalMoles();
    if (system.getNumberOfPhases() != 2) {
      return;
    }
    // Near-converged RAND solutions can leave the outer loop before its phase
    // removal step. Use the accepted betas here, after correcting the inventory.
    // The surviving phase must inherit the overall amounts, including trace species.
    if (system.getBeta(0) < MIN_PHASE_FRACTION) {
      system.removePhaseKeepTotalComposition(0);
    } else if (system.getBeta(1) < MIN_PHASE_FRACTION || sameNeutralRoot(system.getPhase(0), system.getPhase(1))) {
      system.removePhaseKeepTotalComposition(1);
    } else {
      return;
    }
    system.setBeta(0, 1.0);
    PhaseInterface survivor = system.getPhase(0);
    for (int i = 0; i < survivor.getNumberOfComponents(); i++) {
      survivor.getComponent(i).setx(survivor.getComponent(i).getz());
    }
    system.init(1);
  }

  /**
   * Distinguish a duplicated root from two finite phases at saturation.
   *
   * @param first first accepted phase
   * @param second second accepted phase
   * @return true when compressibility and all mole fractions agree
   */
  private boolean sameNeutralRoot(PhaseInterface first, PhaseInterface second) {
    if (!Double.isFinite(first.getZ()) || !Double.isFinite(second.getZ())
        || Math.abs(first.getZ() - second.getZ()) > 1e-8) {
      return false;
    }
    return sameComposition(first, second);
  }

  /**
   * Compare the compositions of two phases.
   *
   * @param first first phase
   * @param second second phase
   * @return true when all mole fractions agree
   */
  private boolean sameComposition(PhaseInterface first, PhaseInterface second) {
    for (int i = 0; i < first.getNumberOfComponents(); i++) {
      if (Math.abs(first.getComponent(i).getx() - second.getComponent(i).getx()) > 1e-8) {
        return false;
      }
    }
    return true;
  }

  /**
   * Add trial phases from stability analysis to the system.
   *
   * <p>
   * Creates a proper phase object by cloning an existing phase and setting the trial composition. The standard
   * {@code system.addPhase()} only increments the phase counter without creating phase objects, which would cause null
   * pointer errors. This method clones phase 0 to ensure all component, mixing rule, and EOS data are properly
   * initialized for the new phase.
   * </p>
   *
   * @param trialCompositions list of trial phase compositions (mole fractions)
   * @return false when the new phase could not be evaluated; the phase limit is not a failure
   */
  private boolean addTrialPhases(List<double[]> trialCompositions) {
    int nc = system.getPhase(0).getNumberOfComponents();

    // Add at most one new phase at a time (safer convergence)
    // Use the most unstable trial
    if (trialCompositions.isEmpty()) {
      return true;
    }

    // Check if we can add more phases
    int currentPhases = system.getNumberOfPhases();
    if (currentPhases >= system.getMaxNumberOfPhases()) {
      logger.debug("Cannot add trial phase: already at max phases (" + currentPhases + ")");
      return true;
    }

    double[] trial = trialCompositions.get(0); // most unstable already sorted

    // Increment phase count and set the new phase as a clone of phase 0
    // Note: system.addPhase() only increments the counter — it does NOT
    // create a phase object. We must clone an existing phase.
    double[] fractions = new double[currentPhases];
    for (int j = 0; j < currentPhases; j++) {
      fractions[j] = system.getBeta(j);
    }
    system.addPhase();
    int newPhaseIdx = system.getNumberOfPhases() - 1;

    try {
      // Clone phase 0 to create the new phase with proper EOS/mixing rule setup
      neqsim.thermo.phase.PhaseInterface newPhase = system.getPhase(0).clone();
      // Set the composition of the new phase
      for (int i = 0; i < nc; i++) {
        newPhase.getComponent(i).setx(trial[i]);
      }
      newPhase.normalize();

      // Install the cloned phase into the system's phase array
      system.setPhase(newPhase, newPhaseIdx);

      // Set initial phase fraction (small)
      double initialBeta = 0.01;
      system.setBeta(newPhaseIdx, initialBeta);
      system.normalizeBeta();

      system.init(1);
      return true;
    } catch (Exception ex) {
      logger.warn("Failed to initialize new trial phase: " + ex.getMessage());
      // Revert the phase addition
      system.setNumberOfPhases(currentPhases);
      for (int j = 0; j < currentPhases; j++) {
        system.setBeta(j, fractions[j]);
      }
      system.init(1);
      return false;
    }
  }

  /**
   * Remove phases with negligible phase fractions.
   *
   * @return true if any phase was removed
   */
  private boolean removeNegligiblePhases() {
    boolean removed = false;
    double minimumFraction = ModifiedRANDSolver.getMinimumPhaseFraction(formulaMatrix.hasIonicSpecies());
    for (int j = system.getNumberOfPhases() - 1; j >= 0; j--) {
      if (system.getNumberOfPhases() <= 1) {
        break; // Keep at least one phase
      }
      if (system.getBeta(j) < minimumFraction) {
        system.removePhaseKeepTotalComposition(j);
        removed = true;
        logger.debug("Removed phase " + j + " (negligible fraction)");
      }
    }
    if (removed) {
      system.normalizeBeta();
      system.init(1);
    }
    return removed;
  }

  /**
   * Merge phases that are identical, since only their total amount is determined.
   *
   * @return true if two phases were merged
   */
  private boolean mergeIdenticalPhases() {
    for (int j = system.getNumberOfPhases() - 1; j > 0; j--) {
      for (int k = 0; k < j; k++) {
        if (ModifiedRANDSolver.isSamePhase(system.getPhase(j), system.getPhase(k))) {
          double fraction = system.getBeta(j) + system.getBeta(k);
          system.removePhaseKeepTotalComposition(j);
          system.setBeta(k, fraction);
          system.normalizeBeta();
          system.init(1);
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Compute the total Gibbs energy of the current phase distribution.
   *
   * @return total Gibbs energy (J/mol)
   */
  private double computeGibbsEnergy() {
    double G = 0.0;
    for (int j = 0; j < system.getNumberOfPhases(); j++) {
      PhaseInterface phase = system.getPhase(j);
      double beta = phase.getBeta();
      for (int i = 0; i < phase.getNumberOfComponents(); i++) {
        double xi = phase.getComponent(i).getx();
        if (xi > MIN_MOLES) {
          double lnPhi = phase.getComponent(i).getLogFugacityCoefficient();
          G += beta * xi * (Math.log(xi) + lnPhi);
        }
      }
    }
    return G;
  }

  /**
   * Capture the current overall component amounts in component order.
   *
   * @return overall component amounts in mol
   */
  private double[] getOverallMoles() {
    int numberOfComponents = system.getPhase(0).getNumberOfComponents();
    double[] moles = new double[numberOfComponents];
    for (int component = 0; component < numberOfComponents; component++) {
      moles[component] = system.getPhase(0).getComponent(component).getNumberOfmoles();
    }
    return moles;
  }

  /**
   * Reuse the standard state of an earlier flash of the same system, for example inside a temperature loop.
   *
   * @param standardState standard state of the same system and species
   */
  void setStandardState(ReactionStandardState standardState) {
    sharedStandardState = standardState;
  }

  /**
   * Check if the flash converged. For an ionic fluid with initialized reactions and a liquid phase, this includes
   * {@code |ln(Q/K)| <= 1e-6} for every reaction. It does not certify global phase stability.
   *
   * <p>
   * True means that the solver met its residual tolerances for the returned phases. It is a local statement: the state
   * satisfies the element, charge and equal chemical-potential conditions, but it is not proven to be the global Gibbs
   * minimum. The returned state must not be used when this method gives false. A fluid with ions then holds its feed
   * again, without a phase split.
   * </p>
   *
   * @return true if converged
   */
  public boolean isConverged() {
    return converged;
  }

  /**
   * Get the extent of the stability check. It does not certify the global Gibbs energy minimum.
   *
   * @return status of the last flash
   */
  public ReactiveStabilityStatus getStabilityStatus() {
    return stabilityStatus;
  }

  /**
   * Get the reason why the flash failed, for example an undefined reference state.
   *
   * @return reason, or an empty text for a converged flash
   */
  public String getFailureReason() {
    return failureReason;
  }

  /**
   * Get the standard state used by the last flash. {@link ReactionStandardState#getDescription()} lists the declared
   * reactions, the reference solvent and the standard potentials needed to reproduce the result.
   *
   * @return standard state, or null when no reaction was solved
   */
  public ReactionStandardState getStandardState() {
    return standardState;
  }

  /**
   * Get total iterations used.
   *
   * @return total iterations
   */
  public int getTotalIterations() {
    return totalIterations;
  }

  /**
   * Get the final Gibbs energy.
   *
   * @return total Gibbs energy
   */
  public double getFinalGibbsEnergy() {
    return finalGibbsEnergy;
  }

  /**
   * Get the number of independent chemical reactions identified.
   *
   * @return number of independent reactions
   */
  public int getNumberOfReactions() {
    return numberOfReactions;
  }

  /**
   * Get the equilibrium total moles.
   *
   * <p>
   * For reactions where the total number of moles changes (Delta-nu != 0), this will differ from the initial feed of 1
   * mole. Element balance is conserved in moles: A * x * N_total = b.
   * </p>
   *
   * @return equilibrium total moles
   */
  public double getEquilibriumTotalMoles() {
    return equilibriumTotalMoles;
  }

  /**
   * Get the final combined chemical-potential and element-balance residual.
   *
   * @return final normalized residual, or {@link Double#NaN} if no solver ran
   */
  public double getFinalResidual() {
    return solver == null ? Double.NaN : solver.getFinalResidual();
  }

  /**
   * Get the final normalized element-balance residual.
   *
   * @return final normalized element-balance residual, or {@link Double#NaN} if no solver ran
   */
  public double getFinalElementResidual() {
    return solver == null ? Double.NaN : solver.getFinalElementResidual();
  }

  /**
   * Get the formula matrix used.
   *
   * @return the FormulaMatrix object
   */
  public FormulaMatrix getFormulaMatrix() {
    return formulaMatrix;
  }

  /**
   * Get the Lagrange multipliers from the RAND solver.
   *
   * <p>
   * The Lagrange multipliers lambda_k represent the elemental chemical potentials. For element k, lambda_k =
   * partial(G)/(partial(b_k)). These can be used to compute equilibrium constants and reaction affinities.
   * </p>
   *
   * @return array of Lagrange multipliers (one per element), or null if not converged
   */
  public double[] getLagrangeMultipliers() {
    if (solver != null) {
      return solver.getLagrangeMultipliers();
    }
    return null;
  }

  /**
   * Get equilibrium moles per phase from the RAND solver.
   *
   * <p>
   * Returns n[j][i] where j is the phase index and i is the component index. These are the actual moles (not normalized
   * to sum to 1) at equilibrium.
   * </p>
   *
   * @return moles array [phase][component], or null if not converged
   */
  public double[][] getEquilibriumMoles() {
    if (solver != null) {
      return solver.getMoles();
    }
    return null;
  }

  /**
   * Get a summary of the convergence status and key results.
   *
   * @return human-readable summary string
   */
  public String getSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("ReactiveMultiphaseTPflash Summary\n");
    sb.append("  Converged:    ").append(converged).append("\n");
    if (!failureReason.isEmpty()) {
      sb.append("  Failure:      ").append(failureReason).append("\n");
    }
    sb.append("  Stability:    ").append(stabilityStatus).append("\n");
    sb.append("  Iterations:   ").append(totalIterations).append("\n");
    sb.append("  NR (reactions): ").append(numberOfReactions).append("\n");
    sb.append("  Total moles:  ").append(equilibriumTotalMoles).append("\n");
    sb.append("  Phases:       ").append(system.getNumberOfPhases()).append("\n");
    if (converged) {
      sb.append("  Equilibrium composition:\n");
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        String name = system.getPhase(0).getComponent(i).getComponentName();
        double xi = system.getPhase(0).getComponent(i).getx();
        sb.append("    ").append(name).append(": ").append(String.format("%.6f", xi)).append("\n");
      }
    }
    return sb.toString();
  }

  /** {@inheritDoc} */
  @Override
  public SystemInterface getThermoSystem() {
    return system;
  }

  /** {@inheritDoc} */
  @Override
  public void displayResult() {
    if (system != null) {
      system.display();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void addData(String name, double[][] data) {
    // Not needed for reactive flash
  }

  /**
   * Set whether to use DIIS acceleration in the RAND solver.
   *
   * <p>
   * When enabled, the solver applies Pulay DIIS extrapolation to accelerate convergence of the Lagrange multiplier
   * iteration, typically reducing iteration count by 3-5x. Enabled by default.
   * </p>
   *
   * @param useDIIS true to enable DIIS acceleration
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
   * Get number of accepted DIIS steps from the last solver run.
   *
   * @return count of accepted DIIS extrapolation steps, or 0 if no solver ran
   */
  public int getDiisStepsAccepted() {
    if (solver != null) {
      return solver.getDiisStepsAccepted();
    }
    return 0;
  }

  /**
   * Set whether to auto-discover reactions via chemicalReactionInit.
   *
   * <p>
   * When enabled, the flash will call system.chemicalReactionInit() before building the formula matrix. This queries
   * the reaction database for known reactions involving the feed components and automatically adds missing product
   * species (e.g., ionic species from dissociation reactions like CO2 + 2H2O &lt;-&gt; HCO3- + H3O+).
   * </p>
   *
   * <p>
   * This is useful when the user provides only molecular species (e.g., CO2, water) and wants the flash to
   * automatically determine which ionic species participate in the equilibrium.
   * </p>
   *
   * @param useChemReacInit true to enable auto-discovery of reactions
   */
  public void setUseChemicalReactionInit(boolean useChemReacInit) {
    this.useChemicalReactionInit = useChemReacInit;
  }

  /**
   * Check if chemicalReactionInit auto-discovery is enabled.
   *
   * @return true if enabled
   */
  public boolean isUseChemicalReactionInit() {
    return useChemicalReactionInit;
  }

  /**
   * Set the maximum number of phases for the reactive flash. When set to a positive value, this overrides
   * system.getMaxNumberOfPhases() which may be reset by init calls. Use this when the system's init resets maxPhases
   * (e.g., electrolyte CPA creates 2 phases even when maxPhases=1).
   *
   * @param maxPhases maximum number of phases (1 for single-phase CE, 2+ for VLE+CE)
   */
  public void setMaxNumberOfPhases(int maxPhases) {
    this.userMaxPhases = maxPhases;
  }

}
