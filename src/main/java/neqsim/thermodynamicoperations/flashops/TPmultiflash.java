/*
 * TPmultiflash.java
 *
 * Created on 2. oktober 2000, 22:26
 */

package neqsim.thermodynamicoperations.flashops;

import static neqsim.thermo.ThermodynamicModelSettings.phaseFractionMinimumLimit;
import java.util.ArrayList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.data.DMatrixRMaj;
import org.ejml.dense.row.CommonOps_DDRM;
import org.ejml.dense.row.MatrixFeatures_DDRM;
import org.ejml.dense.row.NormOps_DDRM;
import org.ejml.simple.SimpleMatrix;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemFurstElectrolyteEos;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemUMRPRUMCEos;

/**
 * Multiphase stability analysis and phase-fraction refinement.
 *
 * <p>
 * For general TP equilibrium use {@link neqsim.thermodynamicoperations.ThermodynamicOperations#TPflash()}. Direct
 * {@link #run()} accepts initialized phases (including a fresh feed after init(0) and init(1)). It refines the supplied
 * phase map and removes identical neutral fluid feed slots. Stability analysis alone only searches for additional
 * phases and does not finalize the phase map.
 * </p>
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class TPmultiflash extends TPflash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(TPmultiflash.class);

  // SystemInterface clonedSystem;
  boolean multiPhaseTest = false;
  double[][] dQdbeta;
  double[][] Qmatrix;
  private double[][] fugacityCoefficients;
  double[] Erow;
  double Q = 0;
  boolean doStabilityAnalysis = true;
  boolean removePhase = false;
  boolean checkOneRemove = false;
  boolean secondTime = false;
  boolean aqueousPhaseSeedAttempted = false;
  /** Guards the water-rich vapour-appearance seed so it is attempted at most once per flash. */
  private boolean vapourPhaseSeedAttempted = false;
  boolean postFlashStabilityChecked = false;
  boolean enhancedStabilityChecked = false;
  /** True when the beta loop exited above its own tolerance, i.e. the three-phase solve really stalled. */
  private boolean betaSolveStalled = false;
  private int rerunDepth = 0;
  /** Maximum recursive multiphase solves, including post-solve aqueous trials. */
  private static final int MAX_RERUN_DEPTH = 4;
  /** Maximum number of phase-fraction solves for a gas and aqueous split after a failed oil trial. */
  private static final int MAX_SOLVES_WITHOUT_OIL_TRIAL = 10;
  /** Exact reaction-adjusted overall species inventory during coupled phase/chemical equilibrium. */
  private transient double[] reactiveOverallMoles;
  /** Keep the entry decision fixed while stability trials change the active phases and strip ions. */
  private transient volatile boolean standardBrineInventory;
  /** Normalized reaction-adjusted species fractions used by the multiphase beta equations. */
  private transient double[] reactiveOverallFractions;
  /** True only while refining an existing split on the restored non-reactive ionic inventory. */
  private transient volatile boolean refiningRestoredNonReactiveIons;

  /** Use inhibitor-specific phase discovery and beta acceleration only for non-reactive brines with MEG or methanol. */
  private transient boolean inhibitorBrine;
  /** Positive floor for reaction products introduced at trace level. */
  private static final double MINIMUM_REACTIVE_COMPONENT_MOLES = 1.0e-45;
  /** Margin by which both Rachford-Rice sums must exceed unity before a vapour phase is sought. */
  private static final double WILSON_TWO_PHASE_SCREEN_TOLERANCE = 1.0e-3;
  /** Common beta-Newton step cap when the proposed ionic phase change is large. */
  private static final double NON_REACTIVE_IONIC_BETA_STEP_SCALE = 0.1;
  /** Largest accepted inventory residual, as overall mole fraction, of a fluid with salt. */
  private static final double MAXIMUM_IONIC_INVENTORY_RESIDUAL = 1.0e-8;
  /** Consecutive phase-fraction solves without a halved residual that end a refinement. */
  private static final int MAXIMUM_STALLED_BETA_SOLVES = 10;
  /** Extra aqueous phase-fraction capacity retained above the conserved ionic inventory. */
  private static final double NON_REACTIVE_ION_CAPACITY_MARGIN = 100.0 * phaseFractionMinimumLimit;
  /** Largest difference between the feed and the sum of the phases in an accepted split, as a mole fraction. */
  private static final double MAXIMUM_INVENTORY_RESIDUAL = 1.0e-8;
  /** Largest number of substitutions in the search for a gas that leaves the oil. */
  private static final int MAXIMUM_GAS_TRIAL_ITERATIONS = 100;
  /** The oil gives off gas when the sum of the trial gas amounts exceeds one by more than this. */
  private static final double GAS_TRIAL_STABILITY_TOLERANCE = 1.0e-7;
  /**
   * Blocks nested vapour-appearance restarts. The restart runs a new {@link TPmultiflash} instance, whose own one-shot
   * flag starts unset, so without a guard shared across instances the restart could recurse indefinitely.
   */
  private static final ThreadLocal<Boolean> VAPOUR_RESTART_ACTIVE = new ThreadLocal<Boolean>() {
    @Override
    protected Boolean initialValue() {
      return Boolean.FALSE;
    }
  };

  double[] multTerm;
  double[] multTerm2;

  /**
   * Constructor for TPmultiflash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public TPmultiflash(SystemInterface system) {
    super(system);
    Erow = new double[system.getPhase(0).getNumberOfComponents()];
  }

  /**
   * Constructor for TPmultiflash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param checkForSolids Set true to do solid phase check and calculations
   */
  public TPmultiflash(SystemInterface system, boolean checkForSolids) {
    super(system, checkForSolids);
    Erow = new double[system.getPhase(0).getNumberOfComponents()];
    multTerm = new double[system.getPhase(0).getNumberOfComponents()];
    multTerm2 = new double[system.getPhase(0).getNumberOfComponents()];
  }

  /**
   * calcMultiPhaseBeta.
   */
  public void calcMultiPhaseBeta() {
  }

  /**
   * setDoubleArrays.
   */
  public void setDoubleArrays() {
    dQdbeta = new double[system.getNumberOfPhases()][1];
    Qmatrix = new double[system.getNumberOfPhases()][system.getNumberOfPhases()];
    fugacityCoefficients = new double[system.getNumberOfPhases()][system.getPhase(0).getNumberOfComponents()];
  }

  /**
   * setXY.
   */
  public void setXY() {
    boolean confineIonsToAqueousPhase = shouldConfineIonsToAqueousPhase();
    for (int k = 0; k < system.getNumberOfPhases(); k++) {
      boolean isAqueous = system.getPhase(k).getType() == PhaseType.AQUEOUS;
      double ionFractionSum = 0.0;
      double neutralFractionSum = 0.0;

      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        double overallFraction = getFlashOverallFraction(i);
        // Stability trials can activate stored phases containing ions stripped from the feed.
        // Clear them on every molecular-basis update, before normalization dilutes the molecules.
        if (isIon(i) && overallFraction <= 1.0e-100) {
          system.getPhase(k).getComponent(i).setx(overallFraction == 0.0 ? 0.0 : 1.0e-50);
          continue;
        }
        if (overallFraction > 1e-100) {
          // Check for ions - ions can only exist in aqueous phases
          // This check must happen regardless of isChemicalSystem() status
          if (isIon(i)) {
            // Ions only exist in aqueous phases, near-zero in gas/oil
            if (isAqueous && confineIonsToAqueousPhase) {
              system.getPhase(k).getComponent(i)
                  .setx(overallFraction / Math.max(system.getBeta(k), phaseFractionMinimumLimit));
            } else if (isAqueous) {
              // In aqueous phase, calculate ion x from moles
              double totalMoles = system.getPhase(k).getNumberOfMolesInPhase();
              if (totalMoles > 1e-100) {
                system.getPhase(k).getComponent(i)
                    .setx(system.getPhase(k).getComponent(i).getNumberOfmoles() / totalMoles);
              } else {
                system.getPhase(k).getComponent(i).setx(system.getPhase(0).getComponent(i).getz());
              }
            } else {
              // No ions in gas or oil phases
              system.getPhase(k).getComponent(i).setx(1e-50);
            }
          } else {
            // Non-ionic components: normal flash calculation
            double newX = overallFraction / Erow[i] / system.getPhase(k).getComponent(i).getFugacityCoefficient();
            if (!Double.isFinite(newX) || newX <= 0.0) {
              newX = Math.max(overallFraction, 1.0e-30);
            }
            system.getPhase(k).getComponent(i).setx(newX);
          }
          if (isIon(i)) {
            ionFractionSum += system.getPhase(k).getComponent(i).getx();
          } else {
            neutralFractionSum += system.getPhase(k).getComponent(i).getx();
          }
        }
      }

      if (confineIonsToAqueousPhase && isAqueous) {
        if (!(ionFractionSum < 1.0) || !(neutralFractionSum > 0.0)) {
          throw new IllegalStateException(
              "Reactive aqueous composition cannot accommodate the ionic inventory: " + "ionFraction=" + ionFractionSum
                  + ", neutralFraction=" + neutralFractionSum + ", beta=" + system.getBeta(k));
        }
        double neutralScale = (1.0 - ionFractionSum) / neutralFractionSum;
        for (int component = 0; component < system.getPhase(k).getNumberOfComponents(); component++) {
          if (!isIon(component)) {
            ComponentInterface phaseComponent = system.getPhase(k).getComponent(component);
            phaseComponent.setx(phaseComponent.getx() * neutralScale);
          }
        }
      } else {
        system.getPhase(k).normalize();
      }
    }
  }

  /**
   * calcE.
   */
  public void calcE() {
    boolean confineIonsToAqueousPhase = shouldConfineIonsToAqueousPhase();
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      Erow[i] = 0.0;
      boolean confinedIon = confineIonsToAqueousPhase && isIon(i);
      for (int k = 0; k < system.getNumberOfPhases(); k++) {
        Erow[i] += system.getPhase(k).getBeta() * inverseFugacityCoefficient(k, i, confinedIon);
      }
      if (Erow[i] < 1e-100) {
        Erow[i] = 1e-100;
      }
      if (Double.isNaN(Erow[i])) {
        logger.error("Erow is NaN for component " + system.getPhase(0).getComponent(i).getName());
        Erow[i] = 1e-100;
      }
    }
  }

  /**
   * calcQ.
   *
   * @return a double
   */
  public double calcQ() {
    /*
     * double betaTotal = 0; for (int k = 0; k < system.getNumberOfPhases(); k++) { betaTotal +=
     * system.getPhase(k).getBeta(); } Q = betaTotal;
     */
    calcEAndCacheFugacityCoefficients();
    /*
     * for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) { Q -= Math.log(E[i]) *
     * system.getPhase(0).getComponent(i).getz(); }
     */

    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      double overallFraction = getFlashOverallFraction(i);
      if (isIon(i) && overallFraction <= 1.0e-100) {
        overallFraction = 0.0;
      }
      multTerm[i] = overallFraction / Erow[i];
      multTerm2[i] = overallFraction / (Erow[i] * Erow[i]);
    }

    for (int k = 0; k < system.getNumberOfPhases(); k++) {
      dQdbeta[k][0] = 1.0;
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        dQdbeta[k][0] -= multTerm[i] / fugacityCoefficients[k][i];
      }
    }

    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      for (int j = 0; j < system.getNumberOfPhases(); j++) {
        Qmatrix[i][j] = 0.0;
        for (int k = 0; k < system.getPhase(0).getNumberOfComponents(); k++) {
          Qmatrix[i][j] += multTerm2[k] / (fugacityCoefficients[j][k] * fugacityCoefficients[i][k]);
        }
        if (i == j) {
          double reg = 1.0e-3;
          if (shouldApplyEnhancedMultiPhaseCheck()) {
            double absDiag = Math.abs(Qmatrix[i][j]);
            double beta = Math.abs(system.getPhase(i).getBeta());
            // Keep strong regularization for near-singular small-beta phases,
            // but reduce bias in well-conditioned enhanced-mode cases.
            if (beta > 1.0e-8 && absDiag > 1.0e-8) {
              reg = Math.max(1.0e-12, absDiag * 1.0e-8);
            }
          }
          Qmatrix[i][j] += reg;
        }
      }
    }
    return Q;
  }

  /**
   * Calculate the phase-split denominator and cache fugacity coefficients for the gradient and Hessian.
   *
   * <p>
   * Retaining the original division sequence is intentional. Algebraically equivalent reciprocal multiplication changes
   * rounding in repeated reservoir flashes and can alter accepted system-level trajectories.
   * </p>
   */
  private void calcEAndCacheFugacityCoefficients() {
    boolean confineIonsToAqueousPhase = shouldConfineIonsToAqueousPhase();
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      // Removed ions must not enter the molecular beta equations. In particular, the
      // divalent-ion coefficient can underflow on the ion-free trial and make its
      // nominally negligible Hessian contribution evaluate as 0 / 0.
      boolean ionicComponent = isIon(component);
      if (ionicComponent && getFlashOverallFraction(component) <= 1.0e-100) {
        Erow[component] = 1.0;
        for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
          fugacityCoefficients[phase][component] = 1.0;
        }
        continue;
      }
      Erow[component] = 0.0;
      boolean confinedIon = confineIonsToAqueousPhase && ionicComponent;
      double confinedIonReference = confinedIon ? confinedIonReferenceFugacityCoefficient(component) : 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        double fugacityCoefficient = confinedIon
            ? confinedIonRelativeFugacityCoefficient(phase, component, confinedIonReference)
            : system.getPhase(phase).getComponent(component).getFugacityCoefficient();
        fugacityCoefficients[phase][component] = fugacityCoefficient;
        Erow[component] += system.getPhase(phase).getBeta() / fugacityCoefficient;
      }
      if (Erow[component] < 1e-100) {
        Erow[component] = 1e-100;
      }
      if (Double.isNaN(Erow[component])) {
        logger.error("Erow is NaN for component " + system.getPhase(0).getComponent(component).getName());
        Erow[component] = 1e-100;
      }
    }
  }

  /**
   * Return the current overall species fraction used by the phase-equilibrium equations.
   *
   * @param component component index
   * @return reaction-adjusted fraction for a coupled reactive flash, otherwise the system fraction
   */
  private double getFlashOverallFraction(int component) {
    if (reactiveOverallFractions != null && component >= 0 && component < reactiveOverallFractions.length) {
      return reactiveOverallFractions[component];
    }
    return system.getPhase(0).getComponent(component).getz();
  }

  /**
   * Return an allowed inverse fugacity coefficient.
   *
   * <p>
   * Confined ions have a zero inverse coefficient in each non-aqueous phase.
   * </p>
   *
   * @param phase phase index
   * @param component component index
   * @param confinedIon whether the component is an ion confined to aqueous phases
   * @return inverse fugacity coefficient, or zero when an ion is excluded from the phase
   */
  private double inverseFugacityCoefficient(int phase, int component, boolean confinedIon) {
    if (confinedIon) {
      return 1.0 / confinedIonRelativeFugacityCoefficient(phase, component,
          confinedIonReferenceFugacityCoefficient(component));
    }
    double fugacityCoefficient = system.getPhase(phase).getComponent(component).getFugacityCoefficient();
    return 1.0 / fugacityCoefficient;
  }

  /**
   * Return the smallest aqueous fugacity coefficient of a confined ion.
   *
   * <p>
   * The phase-split equations depend on a confined ion only through ratios of its aqueous fugacity coefficients, so
   * they can be divided by this reference. The coefficient of a divalent ion is 1e-200 to 1e-305, or underflows to
   * zero. Its reciprocal squared in the beta Hessian overflows unless it is scaled first.
   * </p>
   *
   * @param component component index of the ion
   * @return smallest fugacity coefficient among the aqueous phases; zero when it underflows or no phase is aqueous
   */
  private double confinedIonReferenceFugacityCoefficient(int component) {
    double reference = Double.POSITIVE_INFINITY;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (system.getPhase(phase).getType() == PhaseType.AQUEOUS) {
        double fugacityCoefficient = system.getPhase(phase).getComponent(component).getFugacityCoefficient();
        if (fugacityCoefficient >= 0.0 && fugacityCoefficient < reference) {
          reference = fugacityCoefficient;
        }
      }
    }
    return Double.isInfinite(reference) ? 0.0 : reference;
  }

  /**
   * Return the fugacity coefficient of a confined ion relative to its aqueous reference.
   *
   * <p>
   * The value is one in the aqueous phase that holds the ion most readily and larger in any other aqueous phase. It is
   * infinite in a non-aqueous phase, which excludes the ion from that phase. When the reference has underflowed to
   * zero, the aqueous phases whose coefficient also underflowed share the ion and the others are excluded.
   * </p>
   *
   * @param phase phase index
   * @param component component index of the ion
   * @param reference value from {@link #confinedIonReferenceFugacityCoefficient(int)}
   * @return relative fugacity coefficient, at least one
   */
  private double confinedIonRelativeFugacityCoefficient(int phase, int component, double reference) {
    if (system.getPhase(phase).getType() != PhaseType.AQUEOUS) {
      return Double.POSITIVE_INFINITY;
    }
    double fugacityCoefficient = system.getPhase(phase).getComponent(component).getFugacityCoefficient();
    if (reference > 0.0) {
      return fugacityCoefficient / reference;
    }
    return fugacityCoefficient > 0.0 ? Double.POSITIVE_INFINITY : 1.0;
  }

  /**
   * solveBeta.
   *
   * @return a double
   */
  public double solveBeta() {
    boolean refineRestoredIons = refiningRestoredNonReactiveIons;
    int numberOfPhases = system.getNumberOfPhases();
    DMatrixRMaj betaGradient = new DMatrixRMaj(numberOfPhases, 1);
    DMatrixRMaj betaHessian = new DMatrixRMaj(numberOfPhases, numberOfPhases);
    DMatrixRMaj betaCorrection = new DMatrixRMaj(numberOfPhases, 1);
    double err = 1.0;
    double gradResidual = 1.0;
    int iter = 1;
    do {
      iter++;
      calcQ();
      copyBetaSolverInputs(betaGradient, betaHessian);
      gradResidual = NormOps_DDRM.normF(betaGradient);
      boolean solved = false;
      Exception solveException = null;
      try {
        solved = solveBetaCorrection(betaHessian, betaGradient, betaCorrection);
      } catch (Exception ex) {
        solveException = ex;
      }
      if (!solved) {
        if (shouldApplyEnhancedMultiPhaseCheck()) {
          for (int kk = 0; kk < system.getNumberOfPhases(); kk++) {
            Qmatrix[kk][kk] += 1.0e-2;
          }
          copyBetaSolverInputs(betaGradient, betaHessian);
          try {
            solved = solveBetaCorrection(betaHessian, betaGradient, betaCorrection);
          } catch (Exception ex2) {
            solveException = ex2;
          }
        }
        if (!solved) {
          logger.error(solveException == null ? "Beta Hessian solve failed" : solveException.getMessage());
          break;
        }
      }

      // The linear solve already returns a column vector. Apply it directly to avoid allocating
      // transposed, scaled, and subtracted temporary matrices in every beta iteration.
      double proposedScale = iter / (iter + 3.0);
      double ionicFraction = getNonReactiveIonicFraction();
      // Refining a restored ionic split, or solving the ion-free feed before it: take the full Newton step whenever it
      // keeps both phases well inside the feasible range. The phase-fraction objective is convex, so the undamped step
      // converges quadratically there.
      double betaStepScale = (refineRestoredIons ? ionicFraction > 0.0 : inhibitorBrine && !(ionicFraction > 0.0))
          && isSmallIonicBetaStep(1.0, betaCorrection, ionicFraction) ? 1.0 : limitBetaStepScale(proposedScale);
      removePhase = false;
      for (int k = 0; k < system.getNumberOfPhases(); k++) {
        double currBeta = system.getPhase(k).getBeta() - betaCorrection.get(k, 0) * betaStepScale;
        if (currBeta < phaseFractionMinimumLimit) {
          system.setBeta(k, phaseFractionMinimumLimit);
          if (checkOneRemove) {
            if (system.getPhase(k).getType() == PhaseType.GAS) {
              system.setPhaseType(k, PhaseType.LIQUID);
            }
            checkOneRemove = false;
            removePhase = true;
          }
          checkOneRemove = true;
        } else if (currBeta > (1.0 - phaseFractionMinimumLimit)) {
          system.setBeta(k, 1.0 - phaseFractionMinimumLimit);
        } else {
          system.setBeta(k, currBeta);
        }
      }
      system.normalizeBeta();
      if (ionicFraction > 0.0) {
        enforceNonReactiveIonicAqueousCapacity(ionicFraction);
      }
      // System beta updates do not necessarily update Phase.getBeta() or the phase mole inventories.
      // Refresh these before calcE() and setXY() consume the phase state, including for restored ionic splits.
      if (inhibitorBrine) {
        // calcE() and setXY() read the phase fractions and the intensive fugacity coefficients only. These do not
        // change with the amount of a phase, so the volume solve at the old composition is left out.
        for (int k = 0; k < system.getNumberOfPhases(); k++) {
          system.getPhase(k).setBeta(system.getBeta(k));
        }
      } else {
        system.init(1);
      }
      calcE();
      setXY();
      system.init(1);
      err = NormOps_DDRM.normF(betaCorrection);
    } while (((err > 1e-12 || gradResidual > 1e-10) && iter < 50) || iter < 3);
    // logger.info("iterations " + iter);
    return err;
  }

  /**
   * Allow a specialized fixed-topology solver to damp the common beta Newton step.
   *
   * <p>
   * The default leaves the existing multiphase correction unchanged. Subclasses must return one common scale so the
   * phase-fraction correction continues to preserve its simplex direction before normalization.
   * </p>
   *
   * @param proposedScale iteration-dependent scale selected by the general solver
   * @return scale applied to every phase-fraction correction
   */
  protected double limitBetaStepScale(double proposedScale) {
    if (!system.isChemicalSystem() && hasPositiveIonicOverallFraction()) {
      return Math.min(proposedScale, NON_REACTIVE_IONIC_BETA_STEP_SCALE);
    }
    return proposedScale;
  }

  /**
   * Allows the ordinary Newton scale when both fluid phases have room for the proposed correction.
   *
   * <p>
   * Keep at least half the available fraction in each phase in one step. The aqueous phase reserves the complete ionic
   * inventory before computing this allowance. Large corrections and splits with two aqueous phases retain the damped
   * step.
   * </p>
   *
   * @param scale proposed common beta step scale
   * @param correction proposed unscaled beta correction
   * @param ionicFraction conserved ionic overall mole fraction
   * @return true when every phase is comfortably inside the feasible split after the proposed correction
   */
  private boolean isSmallIonicBetaStep(double scale, DMatrixRMaj correction, double ionicFraction) {
    int aqueousPhase = findPreferredAqueousPhase();
    if (aqueousPhase < 0) {
      return false;
    }
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      double available;
      if (phase == aqueousPhase) {
        available = system.getPhase(phase).getBeta() - ionicFraction - NON_REACTIVE_ION_CAPACITY_MARGIN;
      } else if (system.getPhase(phase).getType() == PhaseType.AQUEOUS) {
        return false;
      } else {
        available = system.getPhase(phase).getBeta() - phaseFractionMinimumLimit;
      }
      if (!(2.0 * Math.abs(scale * correction.get(phase, 0)) < available)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Solve one beta Newton system and reject non-finite corrections.
   *
   * <p>
   * EJML's raw common-operations solve can report success for a singular matrix while writing NaN values to the
   * correction vector. The former {@code SimpleMatrix.solve(...)} path raised a singular-matrix exception in that case,
   * allowing enhanced mode to regularize the Hessian and ordinary mode to stop without corrupting phase fractions.
   * </p>
   *
   * @param betaHessian beta-Hessian matrix
   * @param betaGradient beta-gradient column vector
   * @param betaCorrection destination for the Newton correction
   * @return true only when EJML reports success and every correction entry is finite
   */
  static boolean solveBetaCorrection(DMatrixRMaj betaHessian, DMatrixRMaj betaGradient, DMatrixRMaj betaCorrection) {
    return CommonOps_DDRM.solve(betaHessian, betaGradient, betaCorrection)
        && !MatrixFeatures_DDRM.hasUncountable(betaCorrection);
  }

  /**
   * Copy the current beta gradient and Hessian into reusable EJML work matrices. Every attempt is refreshed so a
   * regularized retry uses the updated Hessian without allocating new wrappers.
   *
   * @param betaGradient reusable beta-gradient column vector
   * @param betaHessian reusable beta-Hessian matrix
   */
  private void copyBetaSolverInputs(DMatrixRMaj betaGradient, DMatrixRMaj betaHessian) {
    int numberOfPhases = system.getNumberOfPhases();
    for (int row = 0; row < numberOfPhases; row++) {
      betaGradient.set(row, 0, dQdbeta[row][0]);
      for (int column = 0; column < numberOfPhases; column++) {
        betaHessian.set(row, column, Qmatrix[row][column]);
      }
    }
  }

  /**
   * Execute a bounded recursive rerun request to avoid unbounded recursion in difficult cases.
   */
  private void requestBoundedRerun() {
    if (rerunDepth >= MAX_RERUN_DEPTH) {
      logger.warn("TPmultiflash rerun depth limit reached, skipping additional rerun");
      return;
    }
    rerunDepth++;
    try {
      run();
    } finally {
      rerunDepth--;
    }
  }

  /**
   * Remove a duplicate phase while conserving its mass by merging its phase fraction into the surviving
   * (near-identical) phase before removal. Two phases flagged as numerical duplicates have essentially identical
   * mole-fraction vectors, so the merged phase fraction is simply the sum of the two betas. Without this merge the
   * removed phase's mass leaks into the remaining phases through {@code normalizeBeta()}, which halves trace liquid
   * dropout (see UMR-PRU trace oil regression).
   *
   * @param keepPhase index of the phase to keep
   * @param removePhase2 index of the duplicate phase to remove
   */
  private void mergeAndRemoveDuplicatePhase(int keepPhase, int removePhase2) {
    double mergedBeta = system.getBeta(keepPhase) + system.getBeta(removePhase2);
    system.removePhaseKeepTotalComposition(removePhase2);
    // After removing removePhase2, indices above it shift down by one.
    int newKeepIndex = keepPhase > removePhase2 ? keepPhase - 1 : keepPhase;
    system.setBeta(newKeepIndex, mergedBeta);
    system.normalizeBeta();
  }

  /** {@inheritDoc} */
  @Override
  public void stabilityAnalysis() {
    double[] logWi = new double[system.getPhase(0).getNumberOfComponents()];
    double[][] Wi = new double[system.getPhase(0).getNumberOfComponents()][system.getPhase(0).getNumberOfComponents()];

    double[] deltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double err = 0;
    double[] oldlogw = new double[system.getPhase(0).getNumberOfComponents()];
    double[] oldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] d = new double[system.getPhase(0).getNumberOfComponents()];
    double[][] x = new double[system.getPhase(0).getNumberOfComponents()][system.getPhase(0).getNumberOfComponents()];
    tm = new double[system.getPhase(0).getNumberOfComponents()];

    double[] alpha = null;
    // SystemInterface minimumGibbsEnergySystem;
    ArrayList<SystemInterface> clonedSystem = new ArrayList<SystemInterface>(1);
    // if (minimumGibbsEnergySystem == null) {
    // minimumGibbsEnergySystem = system.clone();
    // }
    minimumGibbsEnergySystem = system;
    clonedSystem.add(system.cloneThermoOnly());
    SystemInterface trialSystem = clonedSystem.get(0);
    /*
     * for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) { if
     * (system.getPhase(0).getComponent(i).getx() < 1e-100) { clonedSystem.add(null); continue; } double numb = 0;
     * clonedSystem.add(system.clone());
     *
     * // (clonedSystem.get(i)).init(0); commented out sept 2005, Even S. for (int j = 0; j <
     * system.getPhase(0).getNumberOfComponents(); j++) { numb = i == j ? 1.0 : 1.0e-12; // set to 0 by Even Solbraa
     * 23.01.2013 - chaged back to 1.0e-12 27.04.13 if (system.getPhase(0).getComponent(j).getz() < 1e-100) { numb = 0;
     * } ( clonedSystem.get(i)).getPhase(1).getComponent(j).setx(numb); } if
     * (system.getPhase(0).getComponent(i).getIonicCharge() == 0) { ( clonedSystem.get(i)).init(1); } }
     */

    lowestGibbsEnergyPhase = 0;
    /*
     * // logger.info("low gibbs phase " + lowestGibbsEnergyPhase); for (int k = 0; k <
     * minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) { for (int i = 0; i <
     * minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) { if (!(( clonedSystem.get(k)) == null)) {
     * sumw[k] += ( clonedSystem.get(k)).getPhase(1).getComponent(i).getx(); } } }
     *
     * for (int k = 0; k < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) { for (int i = 0; i <
     * minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) { if (!(( clonedSystem.get(k)) == null) &&
     * system.getPhase(0).getComponent(k).getx() > 1e-100) { ( clonedSystem.get(k)).getPhase(1).getComponent(i).setx((
     * clonedSystem.get(k)).getPhase(1).getComponent(i).getx() / sumw[k]); } logger.info("x: " + (
     * clonedSystem.get(k)).getPhase(0).getComponent(i).getx()); } if (system.getPhase(0).getComponent(k).getx() >
     * 1e-100) { d[k] = Math.log(system.getPhase(0).getComponent(k).getx()) +
     * system.getPhase(0).getComponent(k).getLogFugacityCoefficient();
     * if(minimumGibbsEnergySystem.getPhases()[lowestGibbsEnergyPhase].getComponents ()[k].getIonicCharge()!=0) d[k]=0;
     * } //logger.info("dk: " + d[k]); }
     */

    // Calculate reference fugacities d[k] = ln(x_k) + ln(phi_k) for feed phase
    for (int k = 0; k < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) {
      if (system.getPhase(0).getComponent(k).getx() > 1e-100) {
        d[k] = Math.log(system.getPhase(0).getComponent(k).getx())
            + system.getPhase(0).getComponent(k).getLogFugacityCoefficient();
        // if(minimumGibbsEnergySystem.getPhases()[lowestGibbsEnergyPhase].getComponent(k).getIonicCharge()!=0)
        // d[k]=0;
      }
    }

    // Initialize logWi array (will be overwritten for each trial)
    for (int j = 0; j < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); j++) {
      if (system.getPhase(0).getComponent(j).getz() > 1e-100) {
        logWi[j] = 0.0;
      } else {
        logWi[j] = -10000.0;
      }
    }

    // --- O2: Wilson K early exit + O3: K-value based trial phases ---
    int numComp = system.getPhase(0).getNumberOfComponents();
    double tempK = system.getTemperature();
    double presBar = system.getPressure();
    double[] wilsonK = new double[numComp];
    double maxAbsLogK = 0.0;
    boolean[] validComp = new boolean[numComp];

    for (int i = 0; i < numComp; i++) {
      double z = system.getPhase(0).getComponent(i).getz();
      boolean isIon = system.getPhase(0).getComponent(i).getIonicCharge() != 0
          || system.getPhase(0).getComponent(i).isIsIon();
      validComp[i] = z > 1e-100 && !isIon;
      if (validComp[i]) {
        double tc = system.getPhase(0).getComponent(i).getTC();
        double pc = system.getPhase(0).getComponent(i).getPC();
        double omega = system.getPhase(0).getComponent(i).getAcentricFactor();
        double kVal = (pc / presBar) * Math.exp(5.373 * (1.0 + omega) * (1.0 - tc / tempK));
        wilsonK[i] = Math.max(kVal, 1e-20);
        double absLogK = Math.abs(Math.log(wilsonK[i]));
        if (absLogK > maxAbsLogK) {
          maxAbsLogK = absLogK;
        }
      } else {
        wilsonK[i] = 1.0;
      }
    }

    // O2: Early exit — if all K ≈ 1.0 the system is near/above critical.
    // Only skip Wilson K-based trials; still fall through to pure-component trials
    // which use independent initial guesses not affected by K ≈ 1.
    // Furst-electrolyte and UMR-PRU-MC systems retain their established local
    // pure-component stability path unless enhanced checking is explicitly requested.
    // Other model families still require Wilson trials for water-rich and vapor-like splits.
    boolean preserveLocalStabilityPath = !system.doEnhancedMultiPhaseCheck()
        && (system instanceof SystemFurstElectrolyteEos || system instanceof SystemUMRPRUMCEos);
    boolean skipWilsonKTrials = preserveLocalStabilityPath || maxAbsLogK < 0.01;

    // O3: Wilson K-based trial phases — liquid-like (z/K) first, then vapor-like (K·z)
    // Liquid-like trial runs first because most multi-phase systems have liquid-driven
    // instability (water dropout, heavy end fallout). Heavy components have K << 1,
    // so z/K heavily enriches them, creating a trial similar to pure-component heavy trials.
    // Skip when all Wilson K ≈ 1 (near-critical) — these trials produce trivial initial
    // guesses. The pure-component trials below still run and provide independent checks.
    for (int trial = 0; !skipWilsonKTrials && trial < 2; trial++) {
      // Initialize trial composition from Wilson K
      for (int i = 0; i < numComp; i++) {
        if (validComp[i]) {
          double z = system.getPhase(0).getComponent(i).getz();
          // trial 0 = liquid-like (z/K), trial 1 = vapor-like (K*z)
          double wVal = (trial == 0) ? z / wilsonK[i] : wilsonK[i] * z;
          logWi[i] = Math.log(Math.max(wVal, 1e-100));
        } else {
          logWi[i] = -10000.0;
        }
      }
      // Set trial phase composition (unnormalized, same as pure-component trials)
      for (int i = 0; i < numComp; i++) {
        if (clonedSystem.get(0).isPhase(1)) {
          clonedSystem.get(0).getPhase(1).getComponent(i).setx(validComp[i] ? safeExp(logWi[i]) : 1e-50);
        }
      }

      // Successive substitution with Wegstein acceleration (same as pure-component trials)
      int iter = 0;
      err = 1.0e10;
      double errOld = 1.0e100;
      boolean useAccel = true;
      boolean trialInitFailed = false;
      int maxiter = 50;
      do {
        errOld = err;
        iter++;
        err = 0;

        for (int i = 0; i < numComp; i++) {
          oldoldoldlogw[i] = oldoldlogw[i];
          oldoldlogw[i] = oldlogw[i];
          oldlogw[i] = logWi[i];
          oldoldDeltalogWi[i] = oldoldlogw[i] - oldoldoldlogw[i];
          oldDeltalogWi[i] = oldlogw[i] - oldoldlogw[i];
        }
        try {
          trialSystem.init(1, 1);
        } catch (Exception ex) {
          trialInitFailed = true;
          break;
        }
        // Refresh the phase reference after initialization, which may change phase indexing.
        PhaseInterface trialPhase = trialSystem.getPhase(1);
        for (int i = 0; i < numComp; i++) {
          ComponentInterface trialComponent = trialPhase.getComponent(i);
          if (validComp[i]) {
            double logFugacityCoefficient = trialComponent.getLogFugacityCoefficient();
            if (!Double.isFinite(logFugacityCoefficient)) {
              // Skipping this update would leave a stale weight and can falsely report zero error.
              trialInitFailed = true;
              break;
            }
            logWi[i] = d[i] - logFugacityCoefficient;
          }
          deltalogWi[i] = logWi[i] - oldlogw[i];
          err += Math.abs(deltalogWi[i]);
        }

        if (trialInitFailed) {
          break;
        }
        // Wegstein acceleration every 7th iteration
        if (iter % 7 == 0 && iter > 7 && useAccel && err < errOld) {
          double prod1 = 0.0;
          double prod2 = 0.0;
          for (int i = 0; i < numComp; i++) {
            if (validComp[i]) {
              prod1 += deltalogWi[i] * oldDeltalogWi[i];
              prod2 += oldDeltalogWi[i] * oldDeltalogWi[i];
            }
          }
          if (prod2 > 1e-20) {
            double lambda = prod1 / prod2;
            if (lambda > 0.0 && lambda < 1.0) {
              double accelFactor = lambda / (1.0 - lambda);
              for (int i = 0; i < numComp; i++) {
                if (validComp[i]) {
                  logWi[i] += accelFactor * deltalogWi[i];
                }
              }
            }
          }
        }
        if (iter > 2 && err > errOld) {
          useAccel = false;
        }

        // Update trial phase composition
        for (int i = 0; i < numComp; i++) {
          trialPhase.getComponent(i).setx(validComp[i] ? safeExp(logWi[i]) : 1e-50);
        }
      } while (!trialInitFailed && (Math.abs(err) > 1e-9 || err > errOld) && iter < maxiter);

      if (trialInitFailed || !Double.isFinite(err)) {
        continue;
      }

      // Calculate tangent plane distance and check for instability
      double tmVal = 1.0;
      double xTrivialCheck0 = 0.0;
      double xTrivialCheck1 = 0.0;
      double[] xTrial = new double[numComp];
      for (int i = 0; i < numComp; i++) {
        if (validComp[i]) {
          tmVal -= safeExp(logWi[i]);
        }
        xTrial[i] = clonedSystem.get(0).getPhase(1).getComponent(i).getx();
        xTrivialCheck0 += Math.abs(xTrial[i] - system.getPhase(0).getComponent(i).getx());
        xTrivialCheck1 += Math.abs(xTrial[i] - system.getPhase(1).getComponent(i).getx());
      }

      boolean isTrivial = Math.abs(xTrivialCheck0) < 1e-4 || Math.abs(xTrivialCheck1) < 1e-4;

      if (!isTrivial && tmVal < -1e-8 && iter < maxiter) {
        // Unstable — add new phase and return
        system.addPhase();
        int newPhaseIdx = system.getNumberOfPhases() - 1;
        for (int i = 0; i < numComp; i++) {
          system.getPhase(newPhaseIdx).getComponent(i).setx(xTrial[i]);
        }
        system.getPhase(newPhaseIdx).normalize();
        multiPhaseTest = true;
        int dominantComp = 0;
        double maxX = 0;
        for (int i = 0; i < numComp; i++) {
          if (xTrial[i] > maxX) {
            maxX = xTrial[i];
            dominantComp = i;
          }
        }
        system.setBeta(newPhaseIdx, getWilsonPhaseSeedFraction(dominantComp));
        try {
          system.init(1);
        } catch (Exception ex) {
          logger.warn("K-value trial addPhase init failed: " + ex.getMessage());
          system.removePhaseKeepTotalComposition(newPhaseIdx);
          multiPhaseTest = false;
          return;
        }
        system.normalizeBeta();
        return;
      }
    }

    // Wilson K trial phases can report a comfortable positive TPD while pure-component
    // trial phases still find hydrocarbon liquid-liquid splits. Always keep the
    // pure-component fallback in TPmultiflash so ordinary multiphase scans retain the
    // same LLE coverage as the 3.7.x flash implementation.

    // --- Fallback: Pure-component trials for cases Wilson K trials miss ---
    // (e.g., LLE detection where K-values don't capture polarity-driven splits)
    int hydrocarbonTestCompNumb = 0;
    int lightTestCompNumb = 0;
    double Mmax = 0;
    double Mmin = 1e10;
    for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()) {
        if ((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) > Mmax) {
          Mmax = minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass();
        }
        if ((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) < Mmin) {
          Mmin = minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass();
        }
      }
    }
    for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()
          && minimumGibbsEnergySystem.getPhase(0).getComponent(i).getz() > 1e-50) {
        if (Math.abs((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) - Mmax) < 1e-5) {
          hydrocarbonTestCompNumb = i;
          // logger.info("CHECKING heavy component " + hydrocarbonTestCompNumb);
        }
      }

      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()
          && minimumGibbsEnergySystem.getPhase(0).getComponent(i).getz() > 1e-50) {
        if (Math.abs((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) - Mmin) < 1e-5) {
          lightTestCompNumb = i;
          // logger.info("CHECKING light component " + lightTestCompNumb);
        }
      }
    }
    // boolean checkdForHCmix = false;
    PhaseInterface referencePhase = minimumGibbsEnergySystem.getPhase(0);
    boolean screenAqueousTrials = system.getNumberOfPhases() == 2 && !system.isChemicalSystem()
        && hydrocarbonTestCompNumb != lightTestCompNumb && referencePhase.hasComponent("water")
        && referencePhase.getComponent(hydrocarbonTestCompNumb).isHydrocarbon()
        && referencePhase.getComponent(lightTestCompNumb).isHydrocarbon() && system.hasIons();
    for (int j = system.getPhase(0).getNumberOfComponents() - 1; j >= 0; j--) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getx() < 1e-100
          || (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getIonicCharge() != 0)
          || (minimumGibbsEnergySystem.getPhase(0).getComponent(j).isHydrocarbon() && j != hydrocarbonTestCompNumb
              && j != lightTestCompNumb)) {
        continue;
      }
      double nomb = 0.0;
      for (int cc = 0; cc < system.getPhase(0).getNumberOfComponents(); cc++) {
        // Pure component trial phase: component j = 1.0, others = trace
        nomb = cc == j ? 1.0 : 1.0e-12;
        if (system.getPhase(0).getComponent(cc).getz() < 1e-100) {
          nomb = 0.0;
        }

        // Initialize logWi to match pure component trial phase (Michelsen's algorithm)
        // For pure component j trial: Wi[j] = 1.0, Wi[others] = trace
        // So logWi[j] = 0, logWi[others] = log(1e-12) ≈ -27.6
        if (system.getPhase(0).getComponent(cc).getz() > 1e-100) {
          logWi[cc] = Math.log(Math.max(nomb, 1e-100));
        } else {
          logWi[cc] = -10000.0;
        }

        if (clonedSystem.get(0).isPhase(1)) {
          try {
            clonedSystem.get(0).getPhase(1).getComponent(cc).setx(nomb);
            /*
             * if (system.getPhase(1).getType() == PhaseType.AQUEOUS && !checkdForHCmix) {
             * clonedSystem.get(0).getPhase(1).getComponent(cc)
             * .setx(clonedSystem.get(0).getPhase(0).getComponent(cc).getK() /
             * clonedSystem.get(0).getPhase(0).getComponent(cc).getx()); } else {
             * clonedSystem.get(0).getPhase(1).getComponent(cc).setx(nomb); }
             */
          } catch (Exception ex) {
            logger.warn(ex.getMessage());
          }
        }
      }

      // if (system.getPhase(1).getType() == PhaseType.AQUEOUS && !checkdForHCmix) {
      // checkdForHCmix = true;
      // }

      // if(minimumGibbsEnergySystem.getPhase(0).getComponent(j).getName().equals("water")
      // && minimumGibbsEnergySystem.isChemicalSystem()) continue;
      // logger.info("STAB CHECK COMP " +
      // system.getPhase(0).getComponent(j).getComponentName());
      // if(minimumGibbsEnergySystem.getPhase(0).getComponent(j).isInert()) break;
      int iter = 0;
      double errOld = 1.0e100;
      boolean useaccsubst = true;
      boolean pureTrialInitFailed = false;
      int maxsucssubiter = 150;
      int maxiter = 200;

      // Pre-allocate Newton matrices outside the iteration loop to avoid GC pressure
      int nc = system.getPhase(0).getNumberOfComponents();
      DMatrixRMaj newtonF = new DMatrixRMaj(nc, 1);
      DMatrixRMaj newtonJ = new DMatrixRMaj(nc, nc);
      DMatrixRMaj newtonDx = new DMatrixRMaj(nc, 1);

      do {
        errOld = err;
        iter++;
        err = 0;

        boolean successiveSubstitution = iter <= maxsucssubiter
            || !system.isImplementedCompositionDeriativesofFugacity();
        if (successiveSubstitution) {
          // DEM acceleration every 5th iteration (Michelsen 1982b, Risnes et al. 1981)
          // Uses dominant eigenvalue estimate: λ = (Δg_n · Δg_{n-1}) / (Δg_{n-1} ·
          // Δg_{n-1})
          if (iter % 5 == 0 && iter > 5 && useaccsubst) {
            double prod1 = 0.0;
            double prod2 = 0.0;
            for (int i = 0; i < nc; i++) {
              // Correct DEM formula: λ = Σ(Δg_n · Δg_{n-1}) / Σ(Δg_{n-1}²)
              prod1 += deltalogWi[i] * oldDeltalogWi[i];
              prod2 += oldDeltalogWi[i] * oldDeltalogWi[i];
            }

            if (prod2 > 1e-20) {
              double lambda = prod1 / prod2;
              // Only accelerate if 0 < λ < 1 (convergent regime)
              if (lambda > 0.0 && lambda < 1.0) {
                double accelFactor = lambda / (1.0 - lambda);
                for (int i = 0; i < nc; i++) {
                  logWi[i] += accelFactor * deltalogWi[i];
                  Wi[j][i] = safeExp(logWi[i]);
                }
              }
            }
            // Must still update compositions after acceleration
            for (int i = 0; i < nc; i++) {
              err += Math.abs(logWi[i] - oldlogw[i]);
            }
          } else {
            for (int i = 0; i < nc; i++) {
              oldoldoldlogw[i] = oldoldlogw[i];
              oldoldlogw[i] = oldlogw[i];
              oldlogw[i] = logWi[i];
              oldoldDeltalogWi[i] = oldoldlogw[i] - oldoldoldlogw[i];
              oldDeltalogWi[i] = oldlogw[i] - oldoldlogw[i];
            }
            try {
              trialSystem.init(1, 1);
            } catch (Exception ex) {
              pureTrialInitFailed = true;
              break;
            }
            PhaseInterface trialPhase = trialSystem.getPhase(1);
            PhaseInterface feedPhase = system.getPhase(0);
            for (int i = 0; i < nc; i++) {
              ComponentInterface trialComponent = trialPhase.getComponent(i);
              if (!Double.isInfinite(trialComponent.getLogFugacityCoefficient())
                  && feedPhase.getComponent(i).getz() > 1e-100) {
                logWi[i] = d[i] - trialComponent.getLogFugacityCoefficient();
                if (trialComponent.getIonicCharge() != 0) {
                  logWi[i] = -1000.0;
                }
              }
              deltalogWi[i] = logWi[i] - oldlogw[i];
              err += Math.abs(logWi[i] - oldlogw[i]);
              Wi[j][i] = safeExp(logWi[i]);
            }
            if (iter > 2 && err > errOld) {
              useaccsubst = false;
            }
          }
        } else {
          // Second-order (Newton) method using Michelsen's α-substitution
          // α_i = 2√(W_i), which ensures W_i ≥ 0 (Michelsen 1982a)
          for (int i = 0; i < nc; i++) {
            oldoldoldlogw[i] = oldoldlogw[i];
            oldoldlogw[i] = oldlogw[i];
            oldlogw[i] = logWi[i];
          }
          // Newton needs fugcoef + composition derivatives
          try {
            trialSystem.init(3, 1);
          } catch (Exception ex) {
            pureTrialInitFailed = true;
            break;
          }
          alpha = new double[nc];

          for (int i = 0; i < nc; i++) {
            alpha[i] = 2.0 * Math.sqrt(Wi[j][i]);
          }

          // Build gradient and Jacobian using raw EJML (no SimpleMatrix allocation)
          PhaseInterface derivativePhase = trialSystem.getPhases()[1];
          PhaseInterface feedPhase = system.getPhase(0);
          for (int i = 0; i < nc; i++) {
            ComponentInterface feedComponent = feedPhase.getComponent(i);
            ComponentInterface derivativeComponent = derivativePhase.getComponent(i);
            if (feedComponent.getz() > 1e-100) {
              newtonF.set(i, 0,
                  Math.sqrt(Wi[j][i]) * (Math.log(Wi[j][i]) + derivativeComponent.getLogFugacityCoefficient() - d[i]));
            } else {
              newtonF.set(i, 0, 0.0);
            }
            for (int k = 0; k < nc; k++) {
              double kronDelt = (i == k) ? 1.0 : 0.0;
              if (feedComponent.getz() > 1e-100) {
                newtonJ.set(i, k, kronDelt + Math.sqrt(Wi[j][k] * Wi[j][i]) * derivativeComponent.getdfugdn(k));
              } else {
                newtonJ.set(i, k, 0.0);
              }
            }
          }

          // Solve J·dx = -f using raw EJML
          boolean solved = CommonOps_DDRM.solve(newtonJ, newtonF, newtonDx);
          if (!solved) {
            // Regularize: add small diagonal and retry
            for (int i = 0; i < nc; i++) {
              newtonJ.add(i, i, 0.1);
            }
            solved = CommonOps_DDRM.solve(newtonJ, newtonF, newtonDx);
          }

          if (solved) {
            for (int i = 0; i < nc; i++) {
              double alphaNew = alpha[i] - newtonDx.get(i, 0);
              Wi[j][i] = Math.pow(alphaNew / 2.0, 2.0);
              if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
                logWi[i] = Math.log(Wi[j][i]);
              }
              if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
                  || system.getPhase(0).getComponent(i).isIsIon()) {
                logWi[i] = -1000.0;
              }
              err += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
            }
          }
        }
        // logger.info("err: " + err);

        PhaseInterface feedPhase = system.getPhase(0);
        PhaseInterface trialPhase = trialSystem.getPhase(1);
        for (int i = 0; i < feedPhase.getNumberOfComponents(); i++) {
          ComponentInterface feedComponent = feedPhase.getComponent(i);
          ComponentInterface trialComponent = trialPhase.getComponent(i);
          if (feedComponent.getz() > 1e-100) {
            // Substitution already evaluated this exact logWi into Wi; accepted DEM updates
            // both, and rejected DEM leaves both unchanged. Newton instead forms Wi by squaring,
            // so retain its original exp(log(Wi)) rounding and ionic log-weight handling.
            trialComponent.setx(successiveSubstitution ? Wi[j][i] : safeExp(logWi[i]));
          }
          if (feedComponent.getIonicCharge() != 0 || feedComponent.isIsIon()) {
            trialComponent.setx(1e-50);
          }
        }
      } while (!pureTrialInitFailed && (Math.abs(err) > 1e-9 || err > errOld) && iter < maxiter);

      if (pureTrialInitFailed) {
        tm[j] = 10.0;
        continue;
      }

      // logger.info("err: " + err + " ITER " + iter);
      double xTrivialCheck0 = 0.0;
      double xTrivialCheck1 = 0.0;

      tm[j] = 1.0;

      for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
        // Use getz() so heavy HCs (with near-zero x in gas phase 0) still contribute to tm
        if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
          tm[j] -= safeExp(logWi[i]);
        }
        x[j][i] = clonedSystem.get(0).getPhase(1).getComponent(i).getx();
        // logger.info("txji: " + x[j][i]);

        xTrivialCheck0 += Math.abs(x[j][i] - system.getPhase(0).getComponent(i).getx());
        xTrivialCheck1 += Math.abs(x[j][i] - system.getPhase(1).getComponent(i).getx());
      }
      if (iter >= maxiter) {
        // logger.info("iter > maxiter multiphase stability ");
        // logger.info("error " + Math.abs(err));
        // logger.info("tm: " + tm[j]);
      }

      if (Math.abs(xTrivialCheck0) < 1e-4 || Math.abs(xTrivialCheck1) < 1e-4) {
        tm[j] = 10.0;
      }

      if (tm[j] < -1e-8) {
        if (!screenAqueousTrials || !isWaterRichDuplicate(x[j], system.getNumberOfPhases())) {
          break;
        }
        // Keep looking for a hydrocarbon liquid trial without adding the redundant aqueous phase.
        tm[j] = 10.0;
      }
    }

    int unstabcomp = 0;
    for (int k = system.getPhase(0).getNumberOfComponents() - 1; k >= 0; k--) {
      if (tm[k] < -1e-8 && !(Double.isNaN(tm[k]))) {
        system.addPhase();
        unstabcomp = k;
        for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
          system.getPhase(system.getNumberOfPhases() - 1).getComponent(i).setx(x[k][i]);
        }
        system.getPhase(system.getNumberOfPhases() - 1).normalize();
        multiPhaseTest = true;
        system.setBeta(system.getNumberOfPhases() - 1, system.getPhase(0).getComponent(unstabcomp).getz());
        try {
          system.init(1);
        } catch (Exception ex) {
          logger.warn("stabilityAnalysis addPhase init failed: " + ex.getMessage());
          system.removePhaseKeepTotalComposition(system.getNumberOfPhases() - 1);
          multiPhaseTest = false;
          return;
        }
        system.normalizeBeta();

        // logger.info("STABILITY ANALYSIS: ");
        // logger.info("tm1: " + k + " "+ tm[k]);
        // system.display();
        return;
      }
    }

    system.normalizeBeta();
    // logger.info("STABILITY ANALYSIS: ");
    // logger.info("tm1: " + tm[0] + " tm2: " + tm[1]);
    // system.display();
  }

  /**
   * Enhanced stability analysis that uses Wilson K-values for initial guesses and tests multiple trial phase
   * compositions. This method is more robust for detecting liquid-liquid equilibria and three-phase systems (e.g.,
   * CO2/H2S/hydrocarbon mixtures).
   *
   * <p>
   * Key improvements over basic stabilityAnalysis():
   * </p>
   * <ul>
   * <li>Uses Wilson K-value correlation for vapor-liquid equilibrium (VLE) detection</li>
   * <li>Tests vapor-like trial (K), liquid-like trial (1/K), and LLE-specific trial phases</li>
   * <li>LLE trial uses acentric factor-based perturbation (polarity proxy) since Wilson K-values are derived from vapor
   * pressure correlations and may not capture activity coefficient-driven liquid-liquid splits</li>
   * <li>Does not skip non-hydrocarbon components (important for CO2, H2S systems)</li>
   * <li>Tests stability against all existing phases, not just phase 0</li>
   * <li>Includes Wegstein acceleration for faster convergence</li>
   * </ul>
   */
  public void stabilityAnalysisEnhanced() {
    int numComponents = system.getPhase(0).getNumberOfComponents();
    double[] logWi = new double[numComponents];
    double[] Wi = new double[numComponents];
    double[] oldlogw = new double[numComponents];
    double[] oldoldlogw = new double[numComponents];
    double[] deltalogWi = new double[numComponents];
    double[] oldDeltalogWi = new double[numComponents];
    double[] x = new double[numComponents];
    tm = new double[numComponents];

    // Initialize all tm values to stable (positive)
    for (int i = 0; i < numComponents; i++) {
      tm[i] = 10.0;
    }

    // Clone system once - reuse for all tests
    SystemInterface clonedSystem = system.cloneThermoOnly();

    // Calculate Wilson K-values for each component once
    // K = (Pc/P) * exp(5.373 * (1 + omega) * (1 - Tc/T))
    double[] wilsonK = new double[numComponents];
    double[] logWilsonK = new double[numComponents];
    double tempK = system.getTemperature();
    double presBar = system.getPressure();

    // Pre-calculate which components are valid (z > threshold and not ionic)
    boolean[] validComponent = new boolean[numComponents];
    int validCount = 0;
    for (int j = 0; j < numComponents; j++) {
      double z = system.getPhase(0).getComponent(j).getz();
      boolean isIon = system.getPhase(0).getComponent(j).getIonicCharge() != 0;
      validComponent[j] = z > 1e-100 && !isIon;
      if (validComponent[j]) {
        validCount++;
        double tc = system.getPhase(0).getComponent(j).getTC();
        double pc = system.getPhase(0).getComponent(j).getPC();
        double omega = system.getPhase(0).getComponent(j).getAcentricFactor();
        double kVal = (pc / presBar) * Math.exp(5.373 * (1.0 + omega) * (1.0 - tc / tempK));
        wilsonK[j] = Math.max(kVal, 1e-20);
        logWilsonK[j] = Math.log(wilsonK[j]);
      } else {
        wilsonK[j] = 1.0;
        logWilsonK[j] = 0.0;
      }
    }

    // Early exit if no valid components
    if (validCount == 0) {
      system.normalizeBeta();
      return;
    }

    int numPhases = system.getNumberOfPhases();

    // Pre-calculate reference fugacities for all phases
    double[][] dRef = new double[numPhases][numComponents];
    for (int refPhase = 0; refPhase < numPhases; refPhase++) {
      for (int k = 0; k < numComponents; k++) {
        double xk = system.getPhase(refPhase).getComponent(k).getx();
        if (xk > 1e-100) {
          dRef[refPhase][k] = Math.log(xk) + system.getPhase(refPhase).getComponent(k).getLogFugacityCoefficient();
        }
      }
    }

    // Test stability for EACH existing phase as reference phase
    for (int refPhase = 0; refPhase < numPhases; refPhase++) {
      double[] d = dRef[refPhase];

      // Test with three different initial guesses:
      // trialType = 1: Vapor-like trial phase (use Wilson K directly) - for VLE gas detection
      // trialType = -1: Liquid-like trial phase (use 1/Wilson K) - for VLE liquid detection
      // trialType = 0: LLE trial (composition perturbation) - for liquid-liquid equilibrium
      // Wilson K-values are based on vapor pressure and work well for VLE,
      // but LLE is driven by activity coefficient differences (polarity, H-bonding),
      // so we use a different initialization strategy for LLE detection.
      for (int trialType = 1; trialType >= -1; trialType--) {
        // Initialize logWi based on trial type
        for (int j = 0; j < numComponents; j++) {
          if (!validComponent[j]) {
            logWi[j] = -10000.0;
            Wi[j] = 0.0;
          } else if (trialType == 1) {
            // Vapor-like: use Wilson K (volatile components enriched)
            logWi[j] = logWilsonK[j];
            Wi[j] = Math.exp(logWi[j]);
          } else if (trialType == -1) {
            // Liquid-like: use 1/K (heavy components enriched)
            logWi[j] = -logWilsonK[j];
            Wi[j] = Math.exp(logWi[j]);
          } else {
            // LLE trial (trialType == 0): perturb based on hydrocarbon vs non-HC
            // nature
            // Non-HCs (water, CO2, H2S, MEG) are enriched; HCs are depleted in the
            // polar-rich trial phase — physically correct for aqueous LLE
            // detection.
            double z = system.getPhase(0).getComponent(j).getz();
            double perturbFactor = system.getPhase(0).getComponent(j).isHydrocarbon() ? 0.5 : 2.0;
            Wi[j] = z * perturbFactor;
            logWi[j] = Math.log(Math.max(Wi[j], 1e-100));
          }
          oldlogw[j] = logWi[j];
          oldoldlogw[j] = logWi[j];
          deltalogWi[j] = 0.0;
          oldDeltalogWi[j] = 0.0;
        }

        // Force correct EOS root for the trial phase type before evaluating fugacities.
        // Without this, a clone inheriting a GAS phase type would pick the vapor root
        // even for liquid-like and LLE trials, giving wrong fugacity coefficients.
        if (clonedSystem.isPhase(1)) {
          PhaseType trialPhaseType = (trialType == 1) ? PhaseType.GAS : PhaseType.LIQUID;
          clonedSystem.setPhaseType(1, trialPhaseType);
        }

        // Set initial trial phase composition
        for (int cc = 0; cc < numComponents; cc++) {
          if (clonedSystem.isPhase(1)) {
            clonedSystem.getPhase(1).getComponent(cc).setx(validComponent[cc] ? Wi[cc] : 1e-50);
          }
        }

        // Successive substitution iterations with acceleration
        int iter = 0;
        double err = 1.0e10;
        double errOld = 1.0e100;
        int maxiter = 150; // Reduced from 200 - Wilson init converges faster
        boolean useAcceleration = true;
        boolean trialInitFailed = false;

        do {
          errOld = err;
          iter++;
          err = 0;

          // Store old values for acceleration
          for (int i = 0; i < numComponents; i++) {
            oldoldlogw[i] = oldlogw[i];
            oldlogw[i] = logWi[i];
            oldDeltalogWi[i] = deltalogWi[i];
          }

          try {
            clonedSystem.init(1, 1);
          } catch (RuntimeException ex) {
            // Molar volume calculation failed for this trial phase composition
            // Skip this trial - it's not a physically meaningful phase
            logger.debug("Enhanced stability trial init failed: " + ex.getMessage());
            trialInitFailed = true;
            break;
          }

          // Update logWi from fugacity coefficients
          for (int i = 0; i < numComponents; i++) {
            if (validComponent[i]) {
              double logFugCoeff = clonedSystem.getPhase(1).getComponent(i).getLogFugacityCoefficient();
              if (!Double.isFinite(logFugCoeff)) {
                trialInitFailed = true;
                break;
              }
              logWi[i] = d[i] - logFugCoeff;
            }
            deltalogWi[i] = logWi[i] - oldlogw[i];
            err += Math.abs(deltalogWi[i]);
            Wi[i] = safeExp(logWi[i]);
          }

          if (trialInitFailed) {
            break;
          }
          // Wegstein/GDEM acceleration every 7th iteration
          if (iter % 7 == 0 && iter > 7 && useAcceleration && err < errOld) {
            double prod1 = 0.0;
            double prod2 = 0.0;
            for (int i = 0; i < numComponents; i++) {
              if (validComponent[i]) {
                double vec1 = deltalogWi[i] * oldDeltalogWi[i];
                double vec2 = oldDeltalogWi[i] * oldDeltalogWi[i];
                prod1 += vec1;
                prod2 += vec2;
              }
            }
            if (prod2 > 1e-20) {
              double lambda = prod1 / prod2;
              if (lambda > 0.0 && lambda < 1.0) {
                double accelFactor = lambda / (1.0 - lambda);
                for (int i = 0; i < numComponents; i++) {
                  if (validComponent[i]) {
                    logWi[i] += accelFactor * deltalogWi[i];
                    Wi[i] = safeExp(logWi[i]);
                  }
                }
              }
            }
          }

          // Disable acceleration if error is increasing
          if (iter > 2 && err > errOld) {
            useAcceleration = false;
          }

          // Update trial phase compositions
          for (int i = 0; i < numComponents; i++) {
            clonedSystem.getPhase(1).getComponent(i).setx(validComponent[i] ? Wi[i] : 1e-50);
          }
        } while ((Math.abs(err) > 1e-9 || err > errOld) && iter < maxiter);

        if (trialInitFailed || !Double.isFinite(err)) {
          continue;
        }
        // Calculate tangent plane distance
        double tmVal = 1.0;
        for (int i = 0; i < numComponents; i++) {
          if (validComponent[i]) {
            tmVal -= Wi[i];
          }
          x[i] = clonedSystem.getPhase(1).getComponent(i).getx();
        }

        // Check for trivial solution (trial phase same as any existing phase)
        boolean isTrivial = false;
        for (int existingPhase = 0; existingPhase < numPhases; existingPhase++) {
          double xTrivialCheck = 0.0;
          for (int i = 0; i < numComponents; i++) {
            xTrivialCheck += Math.abs(x[i] - system.getPhase(existingPhase).getComponent(i).getx());
          }
          if (xTrivialCheck < 1e-4) {
            isTrivial = true;
            break;
          }
        }

        // If unstable and non-trivial, add new phase and return
        if (!isTrivial && tmVal < -1e-8) {
          system.addPhase();
          int newPhaseIdx = system.getNumberOfPhases() - 1;
          for (int i = 0; i < numComponents; i++) {
            system.getPhase(newPhaseIdx).getComponent(i).setx(x[i]);
          }
          system.getPhase(newPhaseIdx).normalize();
          multiPhaseTest = true;

          // Set initial beta based on dominant component
          int dominantComp = 0;
          double maxX = 0;
          for (int i = 0; i < numComponents; i++) {
            if (x[i] > maxX) {
              maxX = x[i];
              dominantComp = i;
            }
          }
          system.setBeta(newPhaseIdx, getWilsonPhaseSeedFraction(dominantComp));
          try {
            system.init(1);
          } catch (Exception ex) {
            logger.warn("Enhanced K-value trial addPhase init failed: " + ex.getMessage());
            system.removePhaseKeepTotalComposition(newPhaseIdx);
            multiPhaseTest = false;
            return;
          }
          system.normalizeBeta();
          return;
        }
      }
    }

    system.normalizeBeta();
  }

  /**
   * Returns the initial fraction for a phase admitted by a Wilson-K stability trial.
   *
   * <p>
   * GERG stability trials are seeded at the beta solver's regularization scale. The direct GERG flash can already hold
   * a closed vapour/liquid split before the multiphase search; admitting another trial at the dominant component's
   * order-one feed fraction can displace that closed split before the beta solver establishes whether the trial is
   * material. Other model families retain their established composition-based seed because a global incipient seed
   * changes qualified UMR-PRU and reservoir-fluid phase selection.
   * </p>
   *
   * @param dominantComponent index of the largest component in the trial composition
   * @return initial phase fraction
   */
  private double getWilsonPhaseSeedFraction(int dominantComponent) {
    double componentFraction = system.getPhase(0).getComponent(dominantComponent).getz();
    if (!(system instanceof SystemGERG2008Eos)) {
      return componentFraction;
    }
    double numericalSeed = Math.max(1.0e-3, 100.0 * phaseFractionMinimumLimit);
    return Math.min(componentFraction, numericalSeed);
  }

  /**
   * stabilityAnalysis3.
   */
  public void stabilityAnalysis3() {
    double[] logWi = new double[system.getPhase(0).getNumberOfComponents()];
    double[][] Wi = new double[system.getPhase(0).getNumberOfComponents()][system.getPhase(0).getNumberOfComponents()];

    double[] deltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] sumw = new double[system.getPhase(0).getNumberOfComponents()];
    double err = 0;
    double[] oldlogw = new double[system.getPhase(0).getNumberOfComponents()];
    double[] oldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] d = new double[system.getPhase(0).getNumberOfComponents()];
    double[][] x = new double[system.getPhase(0).getNumberOfComponents()][system.getPhase(0).getNumberOfComponents()];
    tm = new double[system.getPhase(0).getNumberOfComponents()];

    double[] alpha = null;
    // SystemInterface minimumGibbsEnergySystem;
    ArrayList<SystemInterface> clonedSystem = new ArrayList<SystemInterface>(1);
    // if (minimumGibbsEnergySystem == null) {
    // minimumGibbsEnergySystem = system.clone();
    // }
    minimumGibbsEnergySystem = system;
    clonedSystem.add(system.cloneThermoOnly());
    /*
     * for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) { if
     * (system.getPhase(0).getComponent(i).getx() < 1e-100) { clonedSystem.add(null); continue; } double numb = 0;
     * clonedSystem.add(system.clone());
     *
     * // (clonedSystem.get(i)).init(0); commented out sept 2005, Even S. for (int j = 0; j <
     * system.getPhase(0).getNumberOfComponents(); j++) { numb = i == j ? 1.0 : 1.0e-12; // set to 0 by Even Solbraa
     * 23.01.2013 - chaged back to 1.0e-12 27.04.13 if (system.getPhase(0).getComponent(j).getz() < 1e-100) { numb = 0;
     * } ( clonedSystem.get(i)).getPhase(1).getComponent(j).setx(numb); } if
     * (system.getPhase(0).getComponent(i).getIonicCharge() == 0) { ( clonedSystem.get(i)).init(1); } }
     */

    lowestGibbsEnergyPhase = 0;
    /*
     * // logger.info("low gibbs phase " + lowestGibbsEnergyPhase); for (int k = 0; k <
     * minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) { for (int i = 0; i <
     * minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) { if (!(( clonedSystem.get(k)) == null)) {
     * sumw[k] += ( clonedSystem.get(k)).getPhase(1).getComponent(i).getx(); } } }
     *
     * for (int k = 0; k < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) { for (int i = 0; i <
     * minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) { if (!(( clonedSystem.get(k)) == null) &&
     * system.getPhase(0).getComponent(k).getx() > 1e-100) { ( clonedSystem.get(k)).getPhase(1).getComponent(i).setx((
     * clonedSystem.get(k)).getPhase(1).getComponent(i).getx() / sumw[k]); } logger.info("x: " + (
     * clonedSystem.get(k)).getPhase(0).getComponent(i).getx()); } if (system.getPhase(0).getComponent(k).getx() >
     * 1e-100) { d[k] = Math.log(system.getPhase(0).getComponent(k).getx()) +
     * system.getPhase(0).getComponent(k).getLogFugacityCoefficient();
     * if(minimumGibbsEnergySystem.getPhases()[lowestGibbsEnergyPhase].getComponents ()[k].getIonicCharge()!=0) d[k]=0;
     * } //logger.info("dk: " + d[k]); }
     */
    for (int k = 0; k < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) {
      if (system.getPhase(0).getComponent(k).getx() > 1e-100) {
        d[k] = Math.log(system.getPhase(0).getComponent(k).getx())
            + system.getPhase(0).getComponent(k).getLogFugacityCoefficient();
        // if(minimumGibbsEnergySystem.getPhases()[lowestGibbsEnergyPhase].getComponent(k).getIonicCharge()!=0)
        // d[k]=0;
      }
    }

    for (int j = 0; j < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); j++) {
      if (system.getPhase(0).getComponent(j).getz() > 1e-100) {
        logWi[j] = 1.0;
      } else {
        logWi[j] = -10000.0;
      }
    }

    int hydrocarbonTestCompNumb = 0;
    int lightTestCompNumb = 0;
    double Mmax = 0;
    double Mmin = 1e10;
    for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()) {
        if ((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) > Mmax) {
          Mmax = minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass();
        }
        if ((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) < Mmin) {
          Mmin = minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass();
        }
      }
    }

    for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()
          && minimumGibbsEnergySystem.getPhase(0).getComponent(i).getz() > 1e-50) {
        if (Math.abs((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) - Mmax) < 1e-5) {
          hydrocarbonTestCompNumb = i;
          // logger.info("CHECKING heavy component " + hydrocarbonTestCompNumb);
        }
      }

      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()
          && minimumGibbsEnergySystem.getPhase(0).getComponent(i).getz() > 1e-50) {
        if (Math.abs((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) - Mmin) < 1e-5) {
          lightTestCompNumb = i;
          // logger.info("CHECKING light component " + lightTestCompNumb);
        }
      }
    }

    for (int j = 0; j < system.getNumberOfComponents(); j++) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getx() < 1e-100
          || (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getIonicCharge() != 0)
          || (minimumGibbsEnergySystem.getPhase(0).getComponent(j).isHydrocarbon() && j != hydrocarbonTestCompNumb
              && j != lightTestCompNumb)) {
        continue;
      }

      double nomb = 0.0;
      for (int cc = 0; cc < system.getPhase(0).getNumberOfComponents(); cc++) {
        nomb = cc == j ? 1.0 : 1.0e-12;
        if (system.getPhase(0).getComponent(cc).getz() < 1e-100) {
          nomb = 0.0;
        }

        if (clonedSystem.get(0).isPhase(1)) {
          try {
            clonedSystem.get(0).getPhase(1).getComponent(cc).setx(nomb);
          } catch (Exception ex) {
            logger.warn(ex.getMessage());
          }
        }
      }
      // if(minimumGibbsEnergySystem.getPhase(0).getComponent(j).getName().equals("water")
      // && minimumGibbsEnergySystem.isChemicalSystem()) continue;
      // logger.info("STAB CHECK COMP " +
      // system.getPhase(0).getComponent(j).getComponentName());
      // if(minimumGibbsEnergySystem.getPhase(0).getComponent(j).isInert()) break;
      int iter = 0;
      double errOld = 1.0e100;
      boolean useaccsubst = true;
      boolean enhancedTrialInitFailed = false;
      int maxsucssubiter = 150;
      int maxiter = 200;
      do {
        errOld = err;
        iter++;
        err = 0;

        if (iter <= maxsucssubiter || !system.isImplementedCompositionDeriativesofFugacity()) {
          if (iter % 7 == 0 && useaccsubst) {
            double vec1 = 0.0;

            double vec2 = 0.0;
            double prod1 = 0.0;
            double prod2 = 0.0;
            for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              vec1 = oldDeltalogWi[i] * oldoldDeltalogWi[i];
              vec2 = Math.pow(oldoldDeltalogWi[i], 2.0);
              prod1 += vec1 * vec2;
              prod2 += vec2 * vec2;
            }

            double lambda = prod1 / prod2;
            // logger.info("lambda " + lambda);
            for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              logWi[i] += lambda / (1.0 - lambda) * deltalogWi[i];
              err += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
              Wi[j][i] = safeExp(logWi[i]);
            }
          } else {
            for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              oldoldoldlogw[i] = oldoldlogw[i];
              oldoldlogw[i] = oldlogw[i];
              oldlogw[i] = logWi[i];
              oldoldDeltalogWi[i] = oldoldlogw[i] - oldoldoldlogw[i];
              oldDeltalogWi[i] = oldlogw[i] - oldoldlogw[i];
            }
            try {
              clonedSystem.get(0).init(1, 1);
            } catch (Exception ex) {
              enhancedTrialInitFailed = true;
              break;
            }
            for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              // oldlogw[i] = logWi[i];
              if (!Double.isInfinite(clonedSystem.get(0).getPhase(1).getComponent(i).getLogFugacityCoefficient())
                  && system.getPhase(0).getComponent(i).getx() > 1e-100) {
                logWi[i] = d[i] - clonedSystem.get(0).getPhase(1).getComponent(i).getLogFugacityCoefficient();
                if (clonedSystem.get(0).getPhase(1).getComponent(i).getIonicCharge() != 0) {
                  logWi[i] = -1000.0;
                }
              }
              deltalogWi[i] = logWi[i] - oldlogw[i];
              err += Math.abs(logWi[i] - oldlogw[i]);
              Wi[j][i] = safeExp(logWi[i]);
              useaccsubst = true;
            }
            if (iter > 2 && err > errOld) {
              useaccsubst = false;
            }
          }
        } else {
          SimpleMatrix f = new SimpleMatrix(system.getPhases()[0].getNumberOfComponents(), 1);
          SimpleMatrix df = null;
          SimpleMatrix identitytimesConst = null;
          // if (!secondOrderStabilityAnalysis) {
          for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
            oldoldoldlogw[i] = oldoldlogw[i];
            oldoldlogw[i] = oldlogw[i];
            oldlogw[i] = logWi[i];
            oldoldDeltalogWi[i] = oldoldlogw[i] - oldoldoldlogw[i];
            oldDeltalogWi[i] = oldlogw[i] - oldoldlogw[i];
          }
          try {
            clonedSystem.get(0).init(3, 1);
          } catch (Exception ex) {
            enhancedTrialInitFailed = true;
            break;
          }
          alpha = new double[clonedSystem.get(0).getPhases()[0].getNumberOfComponents()];
          df = new SimpleMatrix(system.getPhases()[0].getNumberOfComponents(),
              system.getPhases()[0].getNumberOfComponents());
          identitytimesConst = SimpleMatrix.identity(system.getPhases()[0].getNumberOfComponents());

          for (int i = 0; i < clonedSystem.get(0).getPhases()[0].getNumberOfComponents(); i++) {
            alpha[i] = 2.0 * Math.sqrt(Wi[j][i]);
          }

          for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
            if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
              f.set(i, 0, Math.sqrt(Wi[j][i]) * (Math.log(Wi[j][i])
                  + clonedSystem.get(0).getPhases()[1].getComponent(i).getLogFugacityCoefficient() - d[i]));
            }
            for (int k = 0; k < clonedSystem.get(0).getPhases()[0].getNumberOfComponents(); k++) {
              double kronDelt = (i == k) ? 1.0 : 0.0;
              if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
                df.set(i, k, kronDelt
                    + Math.sqrt(Wi[j][k] * Wi[j][i]) * clonedSystem.get(0).getPhases()[1].getComponent(i).getdfugdn(k));
              } else {
                df.set(i, k, 0);
              }
            }
          }

          SimpleMatrix dx = null;
          try {
            // Check if the determinant is close to zero
            double determinant = df.determinant();
            if (Math.abs(determinant) < 1e-10) {
              logger.warn("Matrix is nearly singular. Determinant: " + determinant);
              // Add a small regularization term to stabilize the solution
              dx = df.plus(identitytimesConst.scale(1e-6)).solve(f).negative();
            } else {
              dx = df.plus(identitytimesConst).solve(f).negative();
            }
          } catch (Exception e) {
            logger.error("Error solving matrix equation: " + e.getMessage());
            logger.debug("Attempting fallback with scaled regularization...");
            try {
              // Fallback: Add a larger regularization term and retry
              dx = df.plus(identitytimesConst.scale(0.5)).solve(f).negative();
            } catch (Exception ex) {
              logger.error("Fallback matrix solve failed: " + ex.getMessage());
              logger.debug("Attempting pseudo-inverse fallback...");
              try {
                DMatrixRMaj pinv = new DMatrixRMaj(df.getDDRM().getNumCols(), df.getDDRM().getNumRows());
                CommonOps_DDRM.pinv(df.getDDRM(), pinv);
                DMatrixRMaj result = new DMatrixRMaj(df.getDDRM().getNumCols(), 1);
                CommonOps_DDRM.mult(pinv, f.getDDRM(), result);
                dx = SimpleMatrix.wrap(result).negative();
                logger.warn("Used pseudo-inverse matrix solve.");
              } catch (Exception ex2) {
                logger.error("Pseudo-inverse fallback failed: " + ex2.getMessage());
                logger.warn("Setting dx to zero matrix as a last resort.");
                dx = new SimpleMatrix(f.getDDRM().getNumRows(), f.getDDRM().getNumCols());
              }
            }
          }

          for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
            double alphaNew = alpha[i] + dx.get(i, 0);
            Wi[j][i] = Math.pow(alphaNew / 2.0, 2.0);
            if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
              logWi[i] = Math.log(Wi[j][i]);
            }
            if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
                || system.getPhase(0).getComponent(i).isIsIon()) {
              logWi[i] = -1000.0;
            }
            err += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
          }
        }
        // logger.info("err: " + err);
        sumw[j] = 0;

        for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
          sumw[j] += safeExp(logWi[i]);
        }

        for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
          if (system.getPhase(0).getComponent(i).getx() > 1e-100) {
            clonedSystem.get(0).getPhase(1).getComponent(i).setx(safeExp(logWi[i]) / sumw[j]);
          }
          if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
              || system.getPhase(0).getComponent(i).isIsIon()) {
            clonedSystem.get(0).getPhase(1).getComponent(i).setx(1e-50);
          }
        }
      } while (!enhancedTrialInitFailed && (Math.abs(err) > 1e-9 || err > errOld) && iter < maxiter);

      if (enhancedTrialInitFailed) {
        tm[j] = 10.0;
        continue;
      }

      // logger.info("err: " + err + " ITER " + iter);
      double xTrivialCheck0 = 0.0;
      double xTrivialCheck1 = 0.0;

      tm[j] = 1.0;

      for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
        if (system.getPhase(0).getComponent(i).getx() > 1e-100) {
          tm[j] -= safeExp(logWi[i]);
        }
        x[j][i] = clonedSystem.get(0).getPhase(1).getComponent(i).getx();
        // logger.info("txji: " + x[j][i]);

        xTrivialCheck0 += Math.abs(x[j][i] - system.getPhase(0).getComponent(i).getx());
        xTrivialCheck1 += Math.abs(x[j][i] - system.getPhase(1).getComponent(i).getx());
      }
      if (iter >= maxiter - 1) {
        // logger.info("iter > maxiter multiphase stability ");
        // logger.info("error " + Math.abs(err));
        // logger.info("tm: " + tm[j]);
      }

      if (Math.abs(xTrivialCheck0) < 1e-4 || Math.abs(xTrivialCheck1) < 1e-4) {
        tm[j] = 10.0;
      }

      if (tm[j] < -1e-8) {
        break;
      }
    }

    int unstabcomp = 0;
    for (int k = system.getPhase(0).getNumberOfComponents() - 1; k >= 0; k--) {
      if (tm[k] < -1e-8 && !(Double.isNaN(tm[k]))) {
        system.addPhase();
        unstabcomp = k;
        for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
          system.getPhase(system.getNumberOfPhases() - 1).getComponent(i).setx(x[k][i]);
        }
        system.getPhase(system.getNumberOfPhases() - 1).normalize();
        multiPhaseTest = true;
        system.setBeta(system.getNumberOfPhases() - 1, system.getPhase(0).getComponent(unstabcomp).getz());
        try {
          system.init(1);
        } catch (Exception ex) {
          logger.warn("stabilityAnalysisEnhanced pure-comp addPhase init failed: " + ex.getMessage());
          system.removePhaseKeepTotalComposition(system.getNumberOfPhases() - 1);
          multiPhaseTest = false;
          return;
        }
        system.normalizeBeta();

        // logger.info("STABILITY ANALYSIS: ");
        // logger.info("tm1: " + k + " "+ tm[k]);
        // system.display();
        return;
      }
    }

    system.normalizeBeta();
    // logger.info("STABILITY ANALYSIS: ");
    // logger.info("tm1: " + tm[0] + " tm2: " + tm[1]);
    // system.display();
  }

  /**
   * stabilityAnalysis2.
   */
  public void stabilityAnalysis2() {
    double[] logWi = new double[system.getPhase(0).getNumberOfComponents()];
    double[][] Wi = new double[system.getPhase(0).getNumberOfComponents()][system.getPhase(0).getNumberOfComponents()];

    double[] deltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldDeltalogWi = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] sumw = new double[system.getPhase(0).getNumberOfComponents()];
    double err = 0;
    double[] oldlogw = new double[system.getPhase(0).getNumberOfComponents()];
    double[] oldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] oldoldoldlogw = new double[system.getPhases()[0].getNumberOfComponents()];
    double[] d = new double[system.getPhase(0).getNumberOfComponents()];
    double[][] x = new double[system.getPhase(0).getNumberOfComponents()][system.getPhase(0).getNumberOfComponents()];
    tm = new double[system.getPhase(0).getNumberOfComponents()];

    double[] alpha = null;
    // SystemInterface minimumGibbsEnergySystem;
    ArrayList<SystemInterface> clonedSystem = new ArrayList<SystemInterface>(1);
    // if (minimumGibbsEnergySystem == null) {
    // minimumGibbsEnergySystem = system.clone();
    // }
    minimumGibbsEnergySystem = system;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      if (system.getPhase(0).getComponent(i).getx() < 1e-100) {
        clonedSystem.add(null);
        continue;
      }
      double numb = 0;
      clonedSystem.add(system.clone());
      // (clonedSystem.get(i)).init(0); commented out sept 2005, Even
      // S.
      for (int j = 0; j < system.getPhase(0).getNumberOfComponents(); j++) {
        numb = i == j ? 1.0 : 1.0e-12;
        if (system.getPhase(0).getComponent(j).getz() < 1e-100) {
          numb = 0;
        }
        (clonedSystem.get(i)).getPhase(1).getComponent(j).setx(numb);
      }
      if (system.getPhase(0).getComponent(i).getIonicCharge() == 0) {
        (clonedSystem.get(i)).init(1);
      }
    }

    lowestGibbsEnergyPhase = 0;

    // logger.info("low gibbs phase " + lowestGibbsEnergyPhase);
    for (int k = 0; k < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) {
      for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
        if (!((clonedSystem.get(k)) == null)) {
          sumw[k] += (clonedSystem.get(k)).getPhase(1).getComponent(i).getx();
        }
      }
    }

    for (int k = 0; k < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); k++) {
      for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
        if (!((clonedSystem.get(k)) == null) && system.getPhase(0).getComponent(k).getx() > 1e-100) {
          (clonedSystem.get(k)).getPhase(1).getComponent(i)
              .setx((clonedSystem.get(k)).getPhase(1).getComponent(i).getx() / sumw[k]);
        }
        // logger.info("x: " + (
        // clonedSystem.get(k)).getPhase(0).getComponent(i).getx());
      }
      if (system.getPhase(0).getComponent(k).getx() > 1e-100) {
        d[k] = Math.log(system.getPhase(0).getComponent(k).getx())
            + system.getPhase(0).getComponent(k).getLogFugacityCoefficient();
        // if(minimumGibbsEnergySystem.getPhases()[lowestGibbsEnergyPhase].getComponent(k).getIonicCharge()!=0)
        // d[k]=0;
      }
      // logger.info("dk: " + d[k]);
    }

    for (int j = 0; j < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); j++) {
      if (system.getPhase(0).getComponent(j).getz() > 1e-100) {
        logWi[j] = 1.0;
      } else {
        logWi[j] = -10000.0;
      }
    }

    int hydrocarbonTestCompNumb = 0;
    int lightTestCompNumb = 0;
    double Mmax = 0;
    double Mmin = 1e10;
    for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()) {
        if ((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) > Mmax) {
          Mmax = minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass();
        }
        if ((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) < Mmin) {
          Mmin = minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass();
        }
      }
    }
    for (int i = 0; i < minimumGibbsEnergySystem.getPhase(0).getNumberOfComponents(); i++) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()
          && minimumGibbsEnergySystem.getPhase(0).getComponent(i).getz() > 1e-50) {
        if (Math.abs((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) - Mmax) < 1e-5) {
          hydrocarbonTestCompNumb = i;
          // logger.info("CHECKING heavy component " + hydrocarbonTestCompNumb);
        }
      }

      if (minimumGibbsEnergySystem.getPhase(0).getComponent(i).isHydrocarbon()
          && minimumGibbsEnergySystem.getPhase(0).getComponent(i).getz() > 1e-50) {
        if (Math.abs((minimumGibbsEnergySystem.getPhase(0).getComponent(i).getMolarMass()) - Mmin) < 1e-5) {
          lightTestCompNumb = i;
          // logger.info("CHECKING light component " + lightTestCompNumb);
        }
      }
    }

    for (int j = system.getPhase(0).getNumberOfComponents() - 1; j >= 0; j--) {
      if (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getx() < 1e-100
          || (minimumGibbsEnergySystem.getPhase(0).getComponent(j).getIonicCharge() != 0)
          || (minimumGibbsEnergySystem.getPhase(0).getComponent(j).isHydrocarbon() && j != hydrocarbonTestCompNumb
              && j != lightTestCompNumb)) {
        continue;
      }
      // if(minimumGibbsEnergySystem.getPhase(0).getComponent(j).getName().equals("water")
      // && minimumGibbsEnergySystem.isChemicalSystem()) continue;
      // logger.info("STAB CHECK COMP " +
      // system.getPhase(0).getComponent(j).getComponentName());
      // if(minimumGibbsEnergySystem.getPhase(0).getComponent(j).isInert()) break;
      int iter = 0;
      double errOld = 1.0e100;
      do {
        errOld = err;
        iter++;
        err = 0;

        if (iter <= 150 || !system.isImplementedCompositionDeriativesofFugacity()) {
          if (iter % 7 == 0) {
            double vec1 = 0.0;

            double vec2 = 0.0;
            double prod1 = 0.0;
            double prod2 = 0.0;
            for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              vec1 = oldDeltalogWi[i] * oldoldDeltalogWi[i];
              vec2 = Math.pow(oldoldDeltalogWi[i], 2.0);
              prod1 += vec1 * vec2;
              prod2 += vec2 * vec2;
            }

            double lambda = prod1 / prod2;
            // logger.info("lambda " + lambda);
            for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              logWi[i] += lambda / (1.0 - lambda) * deltalogWi[i];
              err += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
              Wi[j][i] = safeExp(logWi[i]);
            }
          } else {
            for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              oldoldoldlogw[i] = oldoldlogw[i];
              oldoldlogw[i] = oldlogw[i];
              oldlogw[i] = logWi[i];
              oldoldDeltalogWi[i] = oldoldlogw[i] - oldoldoldlogw[i];
              oldDeltalogWi[i] = oldlogw[i] - oldoldlogw[i];
            }
            (clonedSystem.get(j)).init(1, 1);
            for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
              // oldlogw[i] = logWi[i];
              if (!Double.isInfinite((clonedSystem.get(j)).getPhase(1).getComponent(i).getLogFugacityCoefficient())
                  && system.getPhase(0).getComponent(i).getx() > 1e-100) {
                logWi[i] = d[i] - (clonedSystem.get(j)).getPhase(1).getComponent(i).getLogFugacityCoefficient();
                if ((clonedSystem.get(j)).getPhase(1).getComponent(i).getIonicCharge() != 0) {
                  logWi[i] = -1000.0;
                }
              }
              deltalogWi[i] = logWi[i] - oldlogw[i];
              err += Math.abs(logWi[i] - oldlogw[i]);
              Wi[j][i] = safeExp(logWi[i]);
            }
          }
        } else {
          SimpleMatrix f = new SimpleMatrix(system.getPhases()[0].getNumberOfComponents(), 1);
          SimpleMatrix df = null;
          SimpleMatrix identitytimesConst = null;
          // if (!secondOrderStabilityAnalysis) {
          for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
            oldoldoldlogw[i] = oldoldlogw[i];
            oldoldlogw[i] = oldlogw[i];
            oldlogw[i] = logWi[i];
            oldoldDeltalogWi[i] = oldoldlogw[i] - oldoldoldlogw[i];
            oldDeltalogWi[i] = oldlogw[i] - oldoldlogw[i];
          }
          (clonedSystem.get(j)).init(3, 1);
          alpha = new double[(clonedSystem.get(j)).getPhases()[0].getNumberOfComponents()];
          df = new SimpleMatrix(system.getPhases()[0].getNumberOfComponents(),
              system.getPhases()[0].getNumberOfComponents());
          identitytimesConst = SimpleMatrix.identity(system.getPhases()[0].getNumberOfComponents());
          // , system.getPhases()[0].getNumberOfComponents());
          // secondOrderStabilityAnalysis = true;
          // }

          for (int i = 0; i < (clonedSystem.get(j)).getPhases()[0].getNumberOfComponents(); i++) {
            alpha[i] = 2.0 * Math.sqrt(Wi[j][i]);
          }

          for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
            if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
              f.set(i, 0, Math.sqrt(Wi[j][i]) * (Math.log(Wi[j][i])
                  + (clonedSystem.get(j)).getPhases()[1].getComponent(i).getLogFugacityCoefficient() - d[i]));
            }
            for (int k = 0; k < (clonedSystem.get(j)).getPhases()[0].getNumberOfComponents(); k++) {
              double kronDelt = (i == k) ? 1.0 : 0.0;
              if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
                df.set(i, k, kronDelt + Math.sqrt(Wi[j][k] * Wi[j][i])
                    * (clonedSystem.get(j)).getPhases()[1].getComponent(i).getdfugdn(k));
                // *
                // clonedSystem.getPhases()[j].getNumberOfMolesInPhase());
              } else {
                df.set(i, k, 0);
                // *
                // clonedSystem.getPhases()[j].getNumberOfMolesInPhase());
              }
            }
          }
          // f.print(10, 10);
          // df.print(10, 10);
          SimpleMatrix dx = null;
          try {
            // Check if the determinant is close to zero
            double determinant = df.determinant();
            if (Math.abs(determinant) < 1e-10) {
              logger.warn("Matrix is nearly singular. Determinant: " + determinant);
              // Add a small regularization term to stabilize the solution
              dx = df.plus(identitytimesConst.scale(1e-6)).solve(f).negative();
            } else {
              dx = df.plus(identitytimesConst).solve(f).negative();
            }
          } catch (Exception e) {
            logger.error("Error solving matrix equation: " + e.getMessage());
            logger.debug("Attempting fallback with scaled regularization...");
            try {
              // Fallback: Add a larger regularization term and retry
              dx = df.plus(identitytimesConst.scale(0.5)).solve(f).negative();
            } catch (Exception ex) {
              logger.error("Fallback matrix solve failed: " + ex.getMessage());
              throw new RuntimeException("Matrix solve failed after fallback attempts", ex);
            }
          }

          // dx.print(10, 10);

          for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
            double alphaNew = alpha[i] + dx.get(i, 0);
            Wi[j][i] = Math.pow(alphaNew / 2.0, 2.0);
            if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
              logWi[i] = Math.log(Wi[j][i]);
            }
            if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
                || system.getPhase(0).getComponent(i).isIsIon()) {
              logWi[i] = -1000.0;
            }
            err += Math.abs((logWi[i] - oldlogw[i]) / oldlogw[i]);
          }

          // logger.info("err newton " + err);
        }
        // logger.info("err: " + err);
        sumw[j] = 0;

        for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
          sumw[j] += safeExp(logWi[i]);
        }

        for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
          if (system.getPhase(0).getComponent(i).getx() > 1e-100) {
            (clonedSystem.get(j)).getPhase(1).getComponent(i).setx(safeExp(logWi[i]) / sumw[j]);
          }
          if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
              || system.getPhase(0).getComponent(i).isIsIon()) {
            (clonedSystem.get(j)).getPhase(1).getComponent(i).setx(1e-50);
          }
        }
      } while ((Math.abs(err) > 1e-9 || err > errOld) && iter < 200);
      if (iter > 198) {
        // System.out.println("too many iterations....." + err + " temperature "
        // + system.getTemperature("C") + " C " + system.getPressure("bara") + " bara");
        throw new RuntimeException(
            new neqsim.util.exception.TooManyIterationsException(this, "stabilityAnalysis2", 200));
      }
      // logger.info("err: " + err + " ITER " + iter);
      double xTrivialCheck0 = 0.0;
      double xTrivialCheck1 = 0.0;

      tm[j] = 1.0;

      for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
        if (system.getPhase(0).getComponent(i).getx() > 1e-100) {
          tm[j] -= safeExp(logWi[i]);
        }
        x[j][i] = (clonedSystem.get(j)).getPhase(1).getComponent(i).getx();
        // logger.info("txji: " + x[j][i]);

        xTrivialCheck0 += Math.abs(x[j][i] - system.getPhase(0).getComponent(i).getx());
        xTrivialCheck1 += Math.abs(x[j][i] - system.getPhase(1).getComponent(i).getx());
      }
      if (iter >= 199) {
        logger.info("iter > maxiter multiphase stability ");
        logger.info("error " + Math.abs(err));
        logger.info("tm: " + tm[j]);
      }

      if (Math.abs(xTrivialCheck0) < 1e-6 || Math.abs(xTrivialCheck1) < 1e-6) {
        tm[j] = 10.0;
      }

      if (tm[j] < -1e-8) {
        break;
      }
    }

    int unstabcomp = 0;
    for (int k = system.getPhase(0).getNumberOfComponents() - 1; k >= 0; k--) {
      if (tm[k] < -1e-8 && !(Double.isNaN(tm[k]))) {
        system.addPhase();
        unstabcomp = k;
        for (int i = 0; i < system.getPhase(1).getNumberOfComponents(); i++) {
          system.getPhase(system.getNumberOfPhases() - 1).getComponent(i).setx(x[k][i]);
        }
        system.getPhase(system.getNumberOfPhases() - 1).normalize();
        multiPhaseTest = true;
        system.setBeta(system.getNumberOfPhases() - 1, system.getPhase(0).getComponent(unstabcomp).getz());
        try {
          system.init(1);
        } catch (Exception ex) {
          logger.warn("stabilityAnalysis3 addPhase init failed: " + ex.getMessage());
          system.removePhaseKeepTotalComposition(system.getNumberOfPhases() - 1);
          multiPhaseTest = false;
          return;
        }
        system.normalizeBeta();

        // logger.info("STABILITY ANALYSIS: ");
        // logger.info("tm1: " + k + " "+ tm[k]);
        // system.display();
        return;
      }
    }
    system.normalizeBeta();
    // logger.info("STABILITY ANALYSIS: ");
    // logger.info("tm1: " + tm[0] + " tm2: " + tm[1]);
    // system.display();
  }

  /**
   * Adds a bounded vapor-like trial when an aqueous/hydrocarbon endpoint contains no gas phase.
   *
   * <p>
   * The trial uses {@code x_i proportional to z_i K_i^Wilson} in log space. Wilson K-values are only an initial guess;
   * the existing multiphase beta solve, material-balance checks, and fugacity-equality checks determine the accepted
   * equilibrium. Bounding {@code ln(K_i)} avoids overflow for component sets with large volatility contrasts.
   * </p>
   *
   * @return {@code true} when a gas trial was added and initialized
   */
  private boolean seedAdditionalPhaseFromFeed() {
    if (!system.doMultiPhaseCheck()) {
      return false;
    }
    if (system.getNumberOfPhases() >= 3) {
      return false;
    }
    boolean hasAqueous = false;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      PhaseType type = system.getPhase(phase).getType();
      if (type == PhaseType.GAS && system.getPhase(phase).getBeta() > 1.0e-6) {
        return false;
      }
      if (type == PhaseType.AQUEOUS) {
        hasAqueous = true;
      }
    }
    if (!hasAqueous) {
      return false;
    }
    double waterZ = 0.0;
    try {
      waterZ = system.getComponent("water").getz();
    } catch (Exception ex) {
      for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
        if ("water".equals(system.getPhase(0).getComponent(comp).getComponentName())) {
          waterZ = system.getPhase(0).getComponent(comp).getz();
          break;
        }
      }
    }
    if (waterZ < 1.0e-4) {
      return false;
    }
    boolean hasHydrocarbon = false;
    for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
      if (system.getPhase(0).getComponent(comp).isHydrocarbon()
          && system.getPhase(0).getComponent(comp).getz() > 1.0e-4) {
        hasHydrocarbon = true;
        break;
      }
    }
    if (!hasHydrocarbon) {
      return false;
    }
    system.addPhase();
    int phaseIndex = system.getNumberOfPhases() - 1;
    system.setPhaseType(phaseIndex, PhaseType.GAS);
    double[] logTrialComposition = new double[system.getPhase(0).getNumberOfComponents()];
    double maximumLogTrialComposition = Double.NEGATIVE_INFINITY;
    for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
      ComponentInterface component = system.getPhase(0).getComponent(comp);
      double z = component.getz();
      double logTrial = Math.log(Math.max(z, 1.0e-100));
      double criticalTemperature = component.getTC();
      double criticalPressure = component.getPC();
      if (z > 0.0 && criticalTemperature > 0.0 && criticalPressure > 0.0) {
        double logWilsonK = Math.log(criticalPressure / system.getPressure())
            + 5.373 * (1.0 + component.getAcentricFactor()) * (1.0 - criticalTemperature / system.getTemperature());
        if (Double.isFinite(logWilsonK)) {
          logTrial += Math.max(-50.0, Math.min(50.0, logWilsonK));
        }
      }
      logTrialComposition[comp] = logTrial;
      maximumLogTrialComposition = Math.max(maximumLogTrialComposition, logTrial);
    }
    for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
      double x = Math.exp(logTrialComposition[comp] - maximumLogTrialComposition);
      system.getPhase(phaseIndex).getComponent(comp).setx(Math.max(x, 1.0e-16));
    }
    system.getPhase(phaseIndex).normalize();
    double initialBeta = Math.max(1.0e-3, 1000.0 * phaseFractionMinimumLimit);
    system.setBeta(phaseIndex, initialBeta);
    system.normalizeBeta();
    try {
      system.init(1);
    } catch (Exception ex) {
      logger.warn("seedGasPhase init failed: " + ex.getMessage());
      return false;
    }
    return true;
  }

  /**
   * Ensures only one aqueous phase exists in the system. The aqueous phase is the one with the highest aqueous
   * component content (water, MEG, TEG, DEG, methanol, ethanol, and ions). Other liquid phases are reclassified as OIL
   * by moving their aqueous components (water, glycols, ions) to the true aqueous phase and keeping hydrocarbons in the
   * oil phase. This method applies to systems with ions (where ions must be confined to the aqueous phase) or chemical
   * systems.
   */
  private void ensureSingleAqueousPhase() {
    // Only needed for systems with ions or chemical systems - skip for simple molecular systems
    if ((!system.isChemicalSystem() && !system.hasIons()) || system.getNumberOfPhases() < 2) {
      return;
    }

    // Count how many non-gas phases are classified as AQUEOUS
    int aqueousCount = 0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (system.getPhase(phase).getType() == PhaseType.AQUEOUS) {
        aqueousCount++;
      }
    }

    if (aqueousCount <= 1) {
      return; // Already have at most one aqueous phase
    }

    // Hydrate and non-reactive electrolyte flashes select the aqueous phase containing the largest material amount of
    // aqueous components. Weighting by beta prevents a salt-free numerical phase at the phase-fraction floor from
    // replacing the material brine. Other reactive operations retain their established composition-only selection.
    boolean useMaterialAqueousInventory = !system.isChemicalSystem() || isCoupledReactiveInventoryFlash();
    int bestAqueousPhase = -1;
    double maxAqueousInventory = -1.0;

    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if ((useMaterialAqueousInventory && system.getPhase(phase).getType() != PhaseType.AQUEOUS)
          || (!useMaterialAqueousInventory && system.getPhase(phase).getType() == PhaseType.GAS)) {
        continue;
      }

      double aqueousContent = 0.0;
      for (int comp = 0; comp < system.getPhase(phase).getNumberOfComponents(); comp++) {
        ComponentInterface component = system.getPhase(phase).getComponent(comp);
        String name = component.getComponentName().toLowerCase();
        // Count water, glycols, alcohols, and ions as aqueous components
        if (name.equals("water") || name.equals("meg") || name.equals("teg") || name.equals("deg")
            || name.equals("methanol") || name.equals("ethanol") || component.getIonicCharge() != 0
            || component.isIsIon()) {
          aqueousContent += component.getx();
        }
      }

      double aqueousInventory = useMaterialAqueousInventory ? system.getBeta(phase) * aqueousContent : aqueousContent;
      if (aqueousInventory > maxAqueousInventory) {
        maxAqueousInventory = aqueousInventory;
        bestAqueousPhase = phase;
      }
    }

    if (bestAqueousPhase < 0) {
      return;
    }

    // For phases that are AQUEOUS but not the best aqueous phase:
    // Move hydrocarbons to dominate, set aqueous components and ions to trace
    // This will cause init() to reclassify them as OIL
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (phase == bestAqueousPhase || system.getPhase(phase).getType() == PhaseType.GAS) {
        continue;
      }

      if (system.getPhase(phase).getType() == PhaseType.AQUEOUS) {
        // This phase should become OIL - adjust compositions
        // Set ions and most aqueous components to trace amounts
        for (int comp = 0; comp < system.getPhase(phase).getNumberOfComponents(); comp++) {
          ComponentInterface component = system.getPhase(phase).getComponent(comp);
          String name = component.getComponentName().toLowerCase();

          if (component.getIonicCharge() != 0 || component.isIsIon()) {
            // Ions only in aqueous phase
            component.setx(1e-50);
          } else if (name.equals("water")) {
            // Reduce water significantly but keep trace for solubility
            component.setx(Math.min(component.getx() * 0.01, 1e-4));
          } else if (name.equals("meg") || name.equals("teg") || name.equals("deg") || name.equals("methanol")
              || name.equals("ethanol")) {
            // Reduce glycols/alcohols
            component.setx(Math.min(component.getx() * 0.1, 1e-3));
          }
          // Hydrocarbons keep their current x values
        }
        system.getPhase(phase).normalize();
      }
    }

    // Reinitialize - phase types will be recalculated based on new compositions
    try {
      system.init(1);
    } catch (Exception ex) {
      logger.warn("ensureSingleAqueousPhase init failed: " + ex.getMessage());
    }
  }

  private boolean seedHydrocarbonLiquidFromFeed() {
    if (!system.doMultiPhaseCheck()) {
      return false;
    }
    if (system.getNumberOfPhases() >= 3 || system.hasPhaseType(PhaseType.OIL)
        || !system.hasPhaseType(PhaseType.AQUEOUS)) {
      return false;
    }

    double waterZ = 0.0;
    try {
      waterZ = system.getComponent("water").getz();
    } catch (Exception ex) {
      for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
        if ("water".equals(system.getPhase(0).getComponent(comp).getComponentName())) {
          waterZ = system.getPhase(0).getComponent(comp).getz();
          break;
        }
      }
    }

    if (waterZ < 1.0e-6) {
      return false;
    }

    double heavyHydrocarbonTotal = 0.0;
    for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
      ComponentInterface component = system.getPhase(0).getComponent(comp);
      if (component.isHydrocarbon() && component.getz() > 1.0e-6 && component.getMolarMass() > 0.045) {
        heavyHydrocarbonTotal += component.getz();
      }
    }
    // Seed oil phase if there's significant heavy hydrocarbon content
    // For electrolyte/chemical systems, allow seeding even when water > hydrocarbons
    // because oil-water separation is physically expected
    boolean shouldSeedOil = heavyHydrocarbonTotal >= 5.0e-3;
    if (!system.isChemicalSystem()) {
      // For non-chemical systems, also require hydrocarbons > water
      shouldSeedOil = shouldSeedOil && heavyHydrocarbonTotal > waterZ;
    }
    if (!shouldSeedOil) {
      return false;
    }

    system.addPhase();
    int phaseIndex = system.getNumberOfPhases() - 1;
    system.setPhaseType(phaseIndex, PhaseType.OIL);

    for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
      ComponentInterface component = system.getPhase(0).getComponent(comp);
      double z = component.getz();
      double x = 1.0e-16;
      if (component.getIonicCharge() != 0 || component.isIsIon()) {
        x = 1.0e-16;
      } else if (component.isHydrocarbon()) {
        if (component.getMolarMass() > 0.045) {
          x = Math.max(z, 1.0e-12);
        } else {
          x = Math.min(z * 1.0e-2, 1.0e-8);
        }
      } else if ("water".equalsIgnoreCase(component.getComponentName())) {
        x = Math.min(z * 1.0e-2, 1.0e-8);
      }
      system.getPhase(phaseIndex).getComponent(comp).setx(x);
    }

    system.getPhase(phaseIndex).normalize();
    double initialBeta = Math.max(1.0e-5, 10.0 * phaseFractionMinimumLimit);
    system.setBeta(phaseIndex, initialBeta);
    system.normalizeBeta();
    try {
      system.init(1);
    } catch (Exception ex) {
      logger.warn("seedAqueousPhase init failed: " + ex.getMessage());
      return false;
    }
    return true;
  }

  /**
   * Evaluates the Wilson correlation for the vapour-liquid distribution coefficient of one component.
   *
   * @param component component whose critical constants are used
   * @param temperature system temperature in K, must be positive
   * @param pressure system pressure in bara, must be positive
   * @return Wilson K-value, or {@code 1.0} when the critical constants are unusable
   */
  private static double wilsonKValue(ComponentInterface component, double temperature, double pressure) {
    double criticalTemperature = component.getTC();
    double criticalPressure = component.getPC();
    if (criticalTemperature <= 0.0 || criticalPressure <= 0.0 || temperature <= 0.0 || pressure <= 0.0) {
      return 1.0;
    }
    double acentricFactor = component.getAcentricFactor();
    double kValue = (criticalPressure / pressure)
        * Math.exp(5.373 * (1.0 + acentricFactor) * (1.0 - criticalTemperature / temperature));
    return Math.max(kValue, 1.0e-20);
  }

  /**
   * Decides whether a component belongs to the volatile sub-mixture used by the vapour-appearance screen.
   *
   * <p>
   * Water, ions, glycols and alcohols are excluded so that the screen sees the hydrocarbon and inert-gas fraction that
   * actually decides whether a vapour phase can form. Carbon dioxide, nitrogen and hydrogen sulphide are retained
   * because they are genuine light constituents of the volatile sub-mixture.
   * </p>
   *
   * @param component component to classify
   * @return {@code true} when the component takes part in the volatile screen
   */
  private static boolean isVolatileScreeningComponent(ComponentInterface component) {
    if (component.getIonicCharge() != 0 || component.isIsIon()) {
      return false;
    }
    String name = component.getComponentName().toLowerCase();
    return !("water".equals(name) || "meg".equals(name) || "deg".equals(name) || "teg".equals(name)
        || "methanol".equals(name) || "ethanol".equals(name));
  }

  /**
   * Screens whether a converged OIL + AQUEOUS endpoint is missing a hydrocarbon vapour phase.
   *
   * <p>
   * The multiphase stability analysis builds its trial compositions from the overall feed. When the feed is
   * water-dominated the hydrocarbons are a small minority of that feed, the vapour stationary point is missed, and the
   * hydrocarbon-liquid trial that is found instead is later merged away as a duplicate liquid root. The flash then
   * returns OIL + AQUEOUS even though the water-free hydrocarbon sub-mixture is unambiguously two-phase at the flash
   * temperature and pressure, and that endpoint has a higher extensive Gibbs energy than the correct GAS + OIL +
   * AQUEOUS split. In practice the gas phase disappears from an ordinary wellstream once the water cut becomes high
   * enough.
   * </p>
   *
   * <p>
   * The screen is a Rachford-Rice bracketing test evaluated on the water-free, ion-free sub-composition rather than on
   * the overall feed: {@code sum(K_i z_i) > 1} together with {@code sum(z_i / K_i) > 1} places the volatile sub-mixture
   * between its bubble and dew point, so a vapour phase must coexist with the aqueous phase. Applying the same test to
   * the overall feed fails, because dilution by water drives {@code sum(K_i z_i)} below unity. Only Wilson K-values are
   * used, so no equation-of-state evaluation is added. The guards are ordered cheapest-first: two field reads reject
   * every single-phase and three-phase result and the aqueous test rejects every dry system, so the component loops are
   * reached only for the rare water-rich liquid-only endpoint this repairs.
   * </p>
   *
   * @return {@code true} when a vapour phase must exist alongside the converged liquid phases
   */
  private boolean hydrocarbonVapourShouldAppear() {
    // Cheapest-first: two field reads reject every single-phase and three-phase result, and the
    // aqueous test rejects every dry system, before any phase type or component loop is entered.
    if (!system.doMultiPhaseCheck() || system.getNumberOfPhases() != 2 || !system.hasPhaseType(PhaseType.AQUEOUS)
        || system.hasPhaseType(PhaseType.GAS) || !system.hasPhaseType(PhaseType.OIL) || system.isChemicalSystem()) {
      return false;
    }

    int numberOfComponents = system.getPhase(0).getNumberOfComponents();
    double temperature = system.getTemperature();
    double pressure = system.getPressure();
    double volatileTotal = 0.0;
    for (int comp = 0; comp < numberOfComponents; comp++) {
      ComponentInterface component = system.getPhase(0).getComponent(comp);
      if (isVolatileScreeningComponent(component)) {
        volatileTotal += Math.max(component.getz(), 0.0);
      }
    }
    if (volatileTotal < 1.0e-6) {
      return false;
    }

    double vapourSum = 0.0;
    double liquidSum = 0.0;
    for (int comp = 0; comp < numberOfComponents; comp++) {
      ComponentInterface component = system.getPhase(0).getComponent(comp);
      if (!isVolatileScreeningComponent(component)) {
        continue;
      }
      double kValue = wilsonKValue(component, temperature, pressure);
      double scaledZ = Math.max(component.getz(), 0.0) / volatileTotal;
      vapourSum += scaledZ * kValue;
      liquidSum += scaledZ / kValue;
    }
    return vapourSum > 1.0 + WILSON_TWO_PHASE_SCREEN_TOLERANCE && liquidSum > 1.0 + WILSON_TWO_PHASE_SCREEN_TOLERANCE;
  }

  /** Converged phase split retained so an unsuccessful multiphase restart can be undone. */
  private static final class PhaseSplitSnapshot {
    private final int numberOfPhases;
    private final PhaseType[] phaseTypes;
    /** Physical phase-array slot backing each logical phase, so a restore cannot re-map the phases. */
    private final int[] phaseIndices;
    private final double[] betas;
    private final double[][] compositions;
    private final double[] kValues;

    private PhaseSplitSnapshot(SystemInterface source) {
      numberOfPhases = source.getNumberOfPhases();
      int numberOfComponents = source.getPhase(0).getNumberOfComponents();
      phaseTypes = new PhaseType[numberOfPhases];
      phaseIndices = new int[numberOfPhases];
      betas = new double[numberOfPhases];
      compositions = new double[numberOfPhases][numberOfComponents];
      kValues = new double[numberOfComponents];
      for (int phase = 0; phase < numberOfPhases; phase++) {
        phaseTypes[phase] = source.getPhase(phase).getType();
        phaseIndices[phase] = source.getPhaseIndex(phase);
        betas[phase] = source.getBeta(phase);
        for (int comp = 0; comp < numberOfComponents; comp++) {
          compositions[phase][comp] = source.getPhase(phase).getComponent(comp).getx();
        }
      }
      for (int comp = 0; comp < numberOfComponents; comp++) {
        kValues[comp] = source.getPhase(0).getComponent(comp).getK();
      }
    }
  }

  /**
   * Reinstates a retained phase split after a rejected multiphase restart.
   *
   * <p>
   * The recorded phase-array slots are reinstated as well. Forcing the logical phases onto slots {@code 0..n-1} instead
   * would move each phase onto a different physical phase object, and {@link SystemInterface#setPhaseType} is silently
   * ignored when {@link SystemInterface#allowPhaseShift()} is false, so the compositions and the phase types could end
   * up describing different phases.
   * </p>
   *
   * @param snapshot converged split captured before the restart
   */
  private void restorePhaseSplit(PhaseSplitSnapshot snapshot) {
    system.setNumberOfPhases(snapshot.numberOfPhases);
    for (int phase = 0; phase < snapshot.numberOfPhases; phase++) {
      system.setPhaseIndex(phase, snapshot.phaseIndices[phase]);
      system.setPhaseType(phase, snapshot.phaseTypes[phase]);
      system.setBeta(phase, snapshot.betas[phase]);
      for (int comp = 0; comp < snapshot.compositions[phase].length; comp++) {
        system.getPhase(phase).getComponent(comp).setx(snapshot.compositions[phase][comp]);
        system.getPhase(phase).getComponent(comp).setK(snapshot.kValues[comp]);
      }
    }
    system.normalizeBeta();
    system.init(1);
  }

  /**
   * Checks whether the phase-fraction solve has emptied the oil trial, which is always the last of three phases.
   *
   * @return true when the oil trial is at the lower limit of the phase fraction
   */
  private boolean isOilTrialEmpty() {
    return system.getNumberOfPhases() == 3 && system.getBeta(2) < 1.1 * phaseFractionMinimumLimit;
  }

  /**
   * Solves the gas and aqueous split again without the oil trial that emptied it.
   *
   * <p>
   * Close to the water dew point the aqueous phase holds only some 1e-5 of the fluid. When the gas has enough heavy
   * hydrocarbons, an oil trial is added as a third phase. If no oil exists there, every Newton step pulls the oil
   * fraction below zero, and it is clipped to the lower limit. The step for the aqueous fraction is calculated together
   * with the oil step, so clipping only the oil leaves the aqueous fraction wrong. It is then clipped too, or stops at
   * a value that does not close the material balance. In both cases the aqueous phase was removed later, although the
   * gas is supersaturated with water. The enthalpy then jumps at the dew point, and a PH flash finds no solution.
   * </p>
   *
   * <p>
   * The stability analysis has already shown that the gas alone is unstable. The split that it found is therefore
   * solved alone, from its own starting point. The later check for a third phase still runs, so a real oil phase is not
   * lost. If the split does not converge to a feasible equilibrium, the result of the three-phase solve is kept.
   * </p>
   *
   * @param splitBeforeOilTrial gas and aqueous phase from the stability analysis
   */
  private void recoverSplitBeforeOilTrial(PhaseSplitSnapshot splitBeforeOilTrial) {
    PhaseSplitSnapshot collapsedSplit = new PhaseSplitSnapshot(system);
    try {
      restorePhaseSplit(splitBeforeOilTrial);
      checkOneRemove = false;
      setDoubleArrays();
      double correction = Double.POSITIVE_INFINITY;
      for (int solve = 0; solve < MAX_SOLVES_WITHOUT_OIL_TRIAL && !(correction < 1.0e-12); solve++) {
        correction = solveBeta();
      }
      if (isFeasiblePhaseEquilibrium(system)) {
        betaSolveStalled = false;
        return;
      }
    } catch (RuntimeException ex) {
      logger.debug("Gas and aqueous split without the oil trial failed: {}", ex.getMessage());
    }
    restorePhaseSplit(collapsedSplit);
    setDoubleArrays();
  }

  /**
   * Checks that an adopted restart endpoint is at least as good as the split it replaced.
   *
   * @param referenceGibbs extensive Gibbs energy of the converged endpoint before the restart, in J
   * @return {@code true} when the adopted split still holds a gas phase and a finite, not worse Gibbs energy
   */
  private boolean adoptedSplitIsUsable(double referenceGibbs) {
    try {
      if (!system.hasPhaseType(PhaseType.GAS)) {
        return false;
      }
      double gibbs = system.getGibbsEnergy();
      return !Double.isNaN(gibbs) && !Double.isInfinite(gibbs) && gibbs <= referenceGibbs;
    } catch (Exception ex) {
      logger.debug("Vapour-appearance restart verification failed: {}", ex.getMessage());
      return false;
    }
  }

  /**
   * Repeats the multiphase calculation from a fresh initial estimate and keeps the better endpoint.
   *
   * <p>
   * The stability analysis is started from whatever split the ordinary two-phase flash converged to, and its trial
   * compositions are built from the overall feed. For a water-rich feed that combination is what loses the vapour
   * phase, so the repair is to discard the biased starting point rather than to inject a phase into it: seeding cannot
   * be relied upon here because {@link SystemInterface#addPhase()} only exposes a stale phase slot and the requested
   * phase type is not guaranteed to survive initialization. Recomputing the initial estimate with {@code init(0)}
   * restores the unbiased Wilson start that finds the correct three-phase split.
   * </p>
   *
   * <p>
   * The restart is accepted only when it keeps every phase type the converged endpoint already had, adds a gas phase,
   * and lowers the extensive Gibbs energy. The restart runs on a clone, so a rejected restart leaves the converged
   * split untouched rather than rewriting it. The repair can therefore only ever add the missing vapour, never trade an
   * existing liquid phase for it, and the endpoint can never become worse than the one already converged. Recursion is
   * blocked on two levels: the caller sets the one-shot {@code vapourPhaseSeedAttempted} flag before entry, and
   * {@link #VAPOUR_RESTART_ACTIVE} stops the nested {@link TPmultiflash} instance created below from starting a restart
   * of its own.
   * </p>
   */
  private void restartMultiphaseFromFreshEstimate() {
    // Adoption re-types phases, which setPhaseType silently refuses to do when phase shifts are
    // disallowed; the repair would then leave compositions and phase types describing different phases.
    if (!system.allowPhaseShift()) {
      return;
    }
    double referenceGibbs;
    PhaseSplitSnapshot snapshot;
    try {
      referenceGibbs = system.getGibbsEnergy();
      snapshot = new PhaseSplitSnapshot(system);
    } catch (Exception ex) {
      logger.debug("Vapour-appearance restart snapshot failed: {}", ex.getMessage());
      return;
    }
    boolean convergedSplitReplaced = false;
    try {
      SystemInterface trial = system.clone();
      trial.setNumberOfPhases(2);
      trial.setPhaseIndex(0, 0);
      trial.setPhaseIndex(1, 1);
      trial.setPhaseType(0, PhaseType.GAS);
      trial.setPhaseType(1, snapshot.phaseTypes[snapshot.numberOfPhases - 1]);
      trial.init(0);
      trial.init(1);
      VAPOUR_RESTART_ACTIVE.set(Boolean.TRUE);
      try {
        new TPmultiflash(trial, solidCheck).run();
      } finally {
        VAPOUR_RESTART_ACTIVE.set(Boolean.FALSE);
      }
      trial.init(1);
      if (trial.getNumberOfPhases() > snapshot.numberOfPhases && !trial.hasPhaseType(PhaseType.GAS)) {
        // The recovered vapour can occupy a storage slot that still carries a liquid label.
        // TPflash corrects such labels only after this method, so apply the same ordering here.
        trial.orderByDensity();
        trial.init(1);
      }
      boolean retainsOriginalPhases = true;
      for (int phase = 0; phase < snapshot.numberOfPhases; phase++) {
        if (!trial.hasPhaseType(snapshot.phaseTypes[phase])) {
          retainsOriginalPhases = false;
          break;
        }
      }
      if (retainsOriginalPhases && trial.hasPhaseType(PhaseType.GAS) && trial.getGibbsEnergy() < referenceGibbs
          && trial.getNumberOfPhases() <= system.getMaxNumberOfPhases()) {
        if (logger.isDebugEnabled()) {
          logger.debug("Vapour-appearance restart recovered a gas phase: G {} -> {} J", referenceGibbs,
              trial.getGibbsEnergy());
        }
        convergedSplitReplaced = true;
        restorePhaseSplit(new PhaseSplitSnapshot(trial));
        if (!adoptedSplitIsUsable(referenceGibbs)) {
          logger.debug("Vapour-appearance restart did not survive adoption; keeping the converged endpoint");
          restorePhaseSplit(snapshot);
        }
      }
    } catch (Exception ex) {
      logger.debug("Vapour-appearance restart failed: {}", ex.getMessage());
      if (convergedSplitReplaced) {
        restorePhaseSplit(snapshot);
      }
    }
  }

  /**
   * Restores ions after phase stability has been evaluated on the ion-free molecular fluid.
   *
   * <p>
   * The ion-free flash returns phase fractions on a molecular-feed basis. Adding the conserved ion inventory to the
   * aqueous phase therefore requires both a phase-fraction transformation and a composition transformation. Assigning
   * an ion mole fraction directly from its overall composition violates {@code z_i = beta_aqueous x_i} and dilutes the
   * brine whenever the aqueous phase occupies less than the complete feed. The transformation below preserves every
   * molecular component, confines ions to one aqueous phase, and keeps both phase fractions and compositions
   * normalized.
   * </p>
   *
   * @param overallZ overall mole fractions captured before the ion-free flash calculation
   * @return index of the aqueous phase that received the ion inventory, or {@code -1} when no aqueous phase exists
   */
  private int restoreIonsToAqueousPhase(double[] overallZ) {
    // Also when no aqueous phase was found: a later flash of the same fluid must start from the complete feed.
    restoreOverallInventoryInAllPhaseSlots(overallZ);
    int aqueousPhase = findPreferredAqueousPhase();
    if (aqueousPhase < 0) {
      logger.warn("Cannot restore ionic inventory because the flash has no aqueous phase");
      return -1;
    }

    double ionicFraction = 0.0;
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      if (isIon(component)) {
        ionicFraction += Math.max(overallZ[component], 0.0);
      }
    }
    if (ionicFraction <= 0.0) {
      return aqueousPhase;
    }
    if (ionicFraction >= 1.0) {
      throw new IllegalStateException("Overall ionic mole fraction must be smaller than one");
    }

    double molecularFraction = 1.0 - ionicFraction;
    double ionFreeAqueousBeta = system.getBeta(aqueousPhase);
    double aqueousBeta = ionFreeAqueousBeta * molecularFraction + ionicFraction;
    double aqueousMolecularScale = ionFreeAqueousBeta * molecularFraction / aqueousBeta;

    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      double phaseBeta = system.getBeta(phase);
      system.setBeta(phase, phase == aqueousPhase ? aqueousBeta : phaseBeta * molecularFraction);

      for (int component = 0; component < system.getPhase(phase).getNumberOfComponents(); component++) {
        ComponentInterface phaseComponent = system.getPhase(phase).getComponent(component);
        phaseComponent.setz(overallZ[component]);
        if (isIon(component)) {
          phaseComponent.setx(phase == aqueousPhase ? overallZ[component] / aqueousBeta : 1.0e-50);
        } else if (phase == aqueousPhase) {
          phaseComponent.setx(phaseComponent.getx() * aqueousMolecularScale);
        }
      }
    }

    system.normalizeBeta();
    try {
      system.init(1);
    } catch (Exception ex) {
      throw new IllegalStateException("Failed to initialize the ion-restored phase inventory", ex);
    }
    return aqueousPhase;
  }

  /**
   * Writes the overall composition back to every allocated phase slot, active or not.
   *
   * <p>
   * The ion-free flash sets the ions to a numerical trace in the slots that are active when it starts. A slot can be
   * merged or removed before the ions are restored. It is then no longer reachable through {@code system.getPhase(i)},
   * but the next flash activates it again and reads the feed from it. A trace left there would replace the salt of the
   * brine, so the slots are visited directly.
   * </p>
   *
   * @param overallZ overall mole fractions captured before the ion-free flash calculation
   */
  private void restoreOverallInventoryInAllPhaseSlots(double[] overallZ) {
    double totalMoles = system.getTotalNumberOfMoles();
    for (PhaseInterface slot : system.getPhases()) {
      if (slot == null || slot.getNumberOfComponents() != overallZ.length) {
        continue;
      }
      for (int component = 0; component < overallZ.length; component++) {
        ComponentInterface slotComponent = slot.getComponent(component);
        slotComponent.setz(overallZ[component]);
        slotComponent.setNumberOfmoles(overallZ[component] * totalMoles);
      }
    }
  }

  /**
   * Project the reaction-adjusted overall inventory onto the current material phase topology.
   *
   * <p>
   * Reactions are confined to the aqueous phase. The non-aqueous phase compositions and phase fractions therefore
   * retain the converged phase-equilibrium state, while the aqueous amount of every species is obtained from the exact
   * balance {@code z_i = sum(beta_p x_i,p)}. This projection keeps fixed salts and generated ions out of gas and oil,
   * closes every final species balance, and provides the next aqueous-activity state for chemical equilibrium.
   * </p>
   *
   * @return maximum absolute species-balance residual
   */
  private double projectReactiveInventoryOntoCurrentPhases() {
    int aqueousPhase = findPreferredAqueousPhase();
    if (aqueousPhase < 0) {
      throw new IllegalStateException("Reactive multiphase equilibrium requires an aqueous phase");
    }
    system.normalizeBeta();
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (phase != aqueousPhase) {
        system.getPhase(phase).normalize();
      }
    }

    double aqueousBeta = system.getBeta(aqueousPhase);
    if (!(aqueousBeta > phaseFractionMinimumLimit)) {
      throw new IllegalStateException("Reactive aqueous phase has an invalid phase fraction: " + aqueousBeta);
    }
    for (int component = 0; component < reactiveOverallFractions.length; component++) {
      double nonAqueousContribution = 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        ComponentInterface phaseComponent = system.getPhase(phase).getComponent(component);
        if (phase == aqueousPhase) {
          continue;
        }
        if (isIon(component)) {
          phaseComponent.setx(1.0e-50);
        }
        nonAqueousContribution += system.getBeta(phase) * phaseComponent.getx();
      }
      double aqueousFraction = (reactiveOverallFractions[component] - nonAqueousContribution) / aqueousBeta;
      if (!Double.isFinite(aqueousFraction) || aqueousFraction < -1.0e-10) {
        throw new IllegalStateException("Reactive phase projection produced an invalid aqueous amount for "
            + system.getPhase(0).getComponent(component).getComponentName() + ": " + aqueousFraction);
      }
      system.getPhase(aqueousPhase).getComponent(component).setx(Math.max(aqueousFraction, 1.0e-50));
    }

    double aqueousSum = 0.0;
    for (int component = 0; component < reactiveOverallFractions.length; component++) {
      aqueousSum += system.getPhase(aqueousPhase).getComponent(component).getx();
    }
    if (Math.abs(aqueousSum - 1.0) > 1.0e-8) {
      throw new IllegalStateException("Reactive aqueous composition is not normalized after projection: " + aqueousSum);
    }
    system.getPhase(aqueousPhase).normalize();
    system.init(1);

    double maximumResidual = 0.0;
    for (int component = 0; component < reactiveOverallFractions.length; component++) {
      double recoveredFraction = 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        recoveredFraction += system.getBeta(phase) * system.getPhase(phase).getComponent(component).getx();
      }
      maximumResidual = Math.max(maximumResidual, Math.abs(reactiveOverallFractions[component] - recoveredFraction));
    }
    return maximumResidual;
  }

  /**
   * Finds the active aqueous phase containing the largest material amount of water.
   *
   * <p>
   * Multiplying water composition by phase fraction prevents a salt-free numerical phase at the beta floor from being
   * selected ahead of the material brine.
   * </p>
   *
   * @return active aqueous phase index, or {@code -1} when none exists
   */
  private int findPreferredAqueousPhase() {
    int aqueousPhase = -1;
    double highestWaterInventory = -1.0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (system.getPhase(phase).getType() != PhaseType.AQUEOUS) {
        continue;
      }
      double waterFraction = system.getPhase(phase).hasComponent("water")
          ? system.getPhase(phase).getComponent("water").getx()
          : 0.0;
      double waterInventory = system.getBeta(phase) * waterFraction;
      if (waterInventory > highestWaterInventory) {
        highestWaterInventory = waterInventory;
        aqueousPhase = phase;
      }
    }
    return aqueousPhase;
  }

  /**
   * Removes phases left at the numerical beta floor before ions are restored.
   *
   * <p>
   * Ion-free stability analysis can leave a third gas, oil, or duplicate aqueous phase with a fraction of only a few
   * times {@link neqsim.thermo.ThermodynamicModelSettings#phaseFractionMinimumLimit}. Such a phase is below the
   * incipient-phase seed used by this flash and can make generic aqueous-phase lookup select the wrong liquid. The
   * material aqueous phase is always retained. Material gas-oil-aqueous topology is preserved, while two aqueous phases
   * can collapse to one when the second phase is only numerical storage. A second aqueous phase with the molecular
   * composition of the first is merged into it at any phase fraction.
   * </p>
   *
   * @return {@code true} when a numerical phase was removed
   */
  private boolean removeNumericalTracePhasesForIonicFlash() {
    if (!system.hasIons() || system.getNumberOfPhases() <= 1) {
      return false;
    }

    int preferredAqueousPhase = findPreferredAqueousPhase();
    boolean removedPhase = false;
    for (int phase = system.getNumberOfPhases() - 1; phase >= 0 && system.getNumberOfPhases() > 1; phase--) {
      boolean duplicateAqueousPhase = phase != preferredAqueousPhase
          && system.getPhase(phase).getType() == PhaseType.AQUEOUS;
      if (duplicateAqueousPhase && hasSameMolecularComposition(phase, preferredAqueousPhase)) {
        // A vapour or liquid trial that converged to the aqueous phase. On the ion-free inventory the two are one
        // phase whose split is undetermined; kept apart, only one of them receives the ions and the other remains as
        // a salt-free water phase out of equilibrium with the brine.
        mergeAndRemoveDuplicatePhase(preferredAqueousPhase, phase);
        removedPhase = true;
        if (phase < preferredAqueousPhase) {
          preferredAqueousPhase--;
        }
        continue;
      }
      if ((!duplicateAqueousPhase && system.getNumberOfPhases() <= 2) || phase == preferredAqueousPhase
          || system.getBeta(phase) >= 100.0 * phaseFractionMinimumLimit) {
        continue;
      }
      system.removePhaseKeepTotalComposition(phase);
      removedPhase = true;
      if (phase < preferredAqueousPhase) {
        preferredAqueousPhase--;
      }
    }

    if (removedPhase) {
      system.normalizeBeta();
      system.init(1);
    }
    return removedPhase;
  }

  /**
   * Compare the non-ionic mole fractions of two phases.
   *
   * @param firstPhase index of the first phase
   * @param secondPhase index of the second phase
   * @return {@code true} when no non-ionic mole fraction differs by more than 1e-5
   */
  private boolean hasSameMolecularComposition(int firstPhase, int secondPhase) {
    if (firstPhase < 0 || secondPhase < 0) {
      return false;
    }
    for (int component = 0; component < system.getPhase(firstPhase).getNumberOfComponents(); component++) {
      if (isIon(component)) {
        continue;
      }
      double difference = system.getPhase(firstPhase).getComponent(component).getx()
          - system.getPhase(secondPhase).getComponent(component).getx();
      if (!(Math.abs(difference) <= 1.0e-5)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Re-equilibrates molecular partitioning after the complete non-reactive ionic inventory is restored.
   *
   * <p>
   * The ion-free stability and split calculation determines the material phase set efficiently, but adding salt changes
   * aqueous molecular fugacities. Refine that same phase set with ions confined to the aqueous role. Hydrate checks are
   * refined as well: the unrefined split holds the salt-free amount of dissolved gas in the brine, which lowers the
   * water fugacity and the calculated hydrate temperature. A failed bounded refinement restores the prior conservative
   * endpoint.
   * </p>
   *
   * @return {@code false} when the refinement failed; {@code true} when it converged or there was nothing to refine
   */
  private boolean refineRestoredNonReactiveIonicEquilibrium() {
    if (system.isChemicalSystem() || system.getNumberOfPhases() < 2 || !hasPositiveIonicOverallFraction()) {
      return true;
    }
    PhaseSplitSnapshot restoredState = new PhaseSplitSnapshot(system);
    if (convergeRestoredNonReactiveIonicEquilibrium(2)) {
      return true;
    }
    restorePhaseSplit(restoredState);
    return false;
  }

  /**
   * Solves the active phase set on the complete non-reactive inventory, with the ions confined to the aqueous phase.
   *
   * @param maximumDriedOutSolves number of consecutive phase-fraction solves without water left in the brine that ends
   * the calculation. Use 1 for a start with much water and 2 for a start where the brine can still grow.
   * @return {@code true} when the phase equilibrium and the material balance converged; otherwise the system holds the
   * last iterate and the caller has to restore or repair it
   */
  private boolean convergeRestoredNonReactiveIonicEquilibrium(int maximumDriedOutSolves) {
    refiningRestoredNonReactiveIons = true;
    try {
      double residual = Double.POSITIVE_INFINITY;
      double bestResidual = Double.POSITIVE_INFINITY;
      int stalledSolves = 0;
      int driedOutSolves = 0;
      setDoubleArrays();
      for (int refinement = 0; refinement < 50; refinement++) {
        residual = solveBeta();
        if (Double.isFinite(residual) && residual <= 1.0e-10
            && applyConservativeNonReactiveIonicCompositions() <= 1.0e-10) {
          return true;
        }
        if (residual < 0.5 * bestResidual) {
          bestResidual = residual;
          stalledSolves = 0;
        } else if (inhibitorBrine && residual > 1.0e-10 && ++stalledSolves >= MAXIMUM_STALLED_BETA_SOLVES) {
          logger.debug("Restored non-reactive ionic phase split stalled at residual {}", bestResidual);
          return false;
        }
        driedOutSolves = isBrineAtIonicCapacity() ? driedOutSolves + 1 : 0;
        if (driedOutSolves == maximumDriedOutSolves) {
          logger.debug("All water has left the brine; the salt has no liquid to dissolve in");
          return false;
        }
      }
      logger.debug("Restored non-reactive ionic phase split did not converge");
    } catch (Exception ex) {
      logger.debug("Restored non-reactive ionic phase refinement failed: {}", ex.getMessage());
    } finally {
      refiningRestoredNonReactiveIons = false;
    }
    return false;
  }

  /**
   * Removes empty and duplicate phases from the split of the ion-free feed and converges it.
   */
  private void solveIonFreeSplit() {
    removeNumericalTracePhasesForIonicFlash();
    // A dense hydrocarbon phase can be found twice, once from the vapour and once from the liquid trial.
    if (inhibitorBrine) {
      mergeEqualNonAqueousPhases();
    }
    if (system.getNumberOfPhases() > 1) {
      refineIonFreeSplit();
    }
    if (removeNumericalTracePhasesForIonicFlash() && system.getNumberOfPhases() > 1) {
      refineIonFreeSplit();
    }
  }

  /**
   * Converges the phase split of the ion-free feed, and stops when repeated solves no longer reduce the residual.
   *
   * <p>
   * One solve is up to 50 iterations. A split that jumps between two states never converges, and used to cost 50 solves
   * for every flash.
   * </p>
   */
  private void refineIonFreeSplit() {
    setDoubleArrays();
    double bestResidual = Double.POSITIVE_INFINITY;
    int stalledSolves = 0;
    for (int refinement = 0; refinement < 50; refinement++) {
      double residual = solveBeta();
      if (residual < 1.0e-10) {
        return;
      }
      if (residual < 0.5 * bestResidual) {
        bestResidual = residual;
        stalledSolves = 0;
      } else if (inhibitorBrine && ++stalledSolves >= MAXIMUM_STALLED_BETA_SOLVES) {
        logger.debug("Ion-free phase split stalled at residual {}", bestResidual);
        return;
      }
    }
  }

  /**
   * Checks whether the aqueous phase has shrunk to the amount of its ions, so that no water is left in it.
   *
   * @return {@code true} when the aqueous phase fraction is at the limit that
   * {@link #enforceNonReactiveIonicAqueousCapacity(double)} keeps
   */
  private boolean isBrineAtIonicCapacity() {
    int aqueousPhase = findPreferredAqueousPhase();
    return aqueousPhase >= 0
        && system.getBeta(aqueousPhase) <= getNonReactiveIonicFraction() + 10.0 * NON_REACTIVE_ION_CAPACITY_MARGIN;
  }

  /**
   * Solves a fluid with salt from a start with enough water in the brine.
   *
   * <p>
   * The ion-free calculation can stop at a gas and oil split that holds far more water than its saturation amount. For
   * a fluid without ions, {@link #rescueMetastableOilMissingAqueous()} repairs that endpoint. A fluid with ions needs
   * the aqueous phase at this point, because no other phase can hold them. The calculation can also find so little
   * liquid water that the brine is mostly salt after the ions are restored, and the refinement then fails.
   * </p>
   *
   * <p>
   * In both cases, half of the water in the other phases is moved to the aqueous phase, all ions are put there, and the
   * complete fluid is solved. The start is material balanced and contains the salt, so it also finds a small brine that
   * exists only because salt lowers the water fugacity. A gas or oil phase that shrinks to the numerical minimum is
   * removed, and the remaining phases are solved again. Only a converged and material-balanced solution is kept. The
   * ion-free calculation can hold one gas or oil phase twice, so equal phases are merged before and after the solve.
   * </p>
   *
   * @param overallZ overall mole fractions captured before the ion-free flash calculation
   * @return {@code true} when the brine was found; otherwise the phase split is the same as before the call, except
   * that equal phases are merged
   */
  private boolean recoverBrineFromWaterInventory(double[] overallZ) {
    mergeEqualNonAqueousPhases();
    boolean missingAqueousPhase = findPreferredAqueousPhase() < 0;
    int phasesNeeded = system.getNumberOfPhases() + (missingAqueousPhase ? 1 : 0);
    if (!system.allowPhaseShift() || !hasMaterialWaterInventoryForAqueousRecovery(system)) {
      return false;
    }
    if (phasesNeeded > 3 || phasesNeeded > system.getMaxNumberOfPhases()) {
      if (!missingAqueousPhase) {
        return false;
      }
      if (replaceOnePhaseWithBrine(overallZ)) {
        return true;
      }
      replaceUnbalancedSplitWithoutBrine();
      return false;
    }
    PhaseSplitSnapshot original = new PhaseSplitSnapshot(system);
    try {
      if (missingAqueousPhase) {
        addEmptyAqueousPhase();
      }
      moveHalfOfWaterToAqueousPhase();
      if (missingAqueousPhase) {
        restoreIonsToAqueousPhase(overallZ);
      }
      while (system.getNumberOfPhases() > 1) {
        if (convergeRestoredNonReactiveIonicEquilibrium(1)) {
          mergeEqualNonAqueousPhases();
          return true;
        }
        if (!removeVanishingNonAqueousPhase()) {
          break;
        }
      }
    } catch (RuntimeException ex) {
      logger.debug("Brine recovery failed: {}", ex.getMessage());
    }
    restorePhaseSplit(original);
    return false;
  }

  /**
   * Solves the brine with a single other phase when the split with two other phases has no material balance.
   *
   * <p>
   * The ion-free feed can have a liquid of hydrocarbon and inhibitor that does not exist beside the brine. If it has
   * not converged, its phase fraction and composition belong to different iterations and the phases hold more or less
   * than the feed. Each of the two other phases is tried alone with the brine, and the converged result with the lower
   * Gibbs energy is kept.
   * </p>
   *
   * @return {@code true} when a converged and material-balanced split was found; otherwise the split is unchanged
   */
  private boolean solveBrineWithOneOtherPhase() {
    if (system.getNumberOfPhases() != 3) {
      return false;
    }
    PhaseSplitSnapshot original = new PhaseSplitSnapshot(system);
    PhaseSplitSnapshot best = null;
    double bestGibbsEnergy = Double.POSITIVE_INFINITY;
    int aqueousPhase = findPreferredAqueousPhase();
    for (int phase = 0; phase < 3; phase++) {
      if (phase == aqueousPhase) {
        continue;
      }
      try {
        system.removePhaseKeepTotalComposition(phase);
        system.normalizeBeta();
        system.init(1);
        if (convergeRestoredNonReactiveIonicEquilibrium(2) && system.getGibbsEnergy() < bestGibbsEnergy) {
          bestGibbsEnergy = system.getGibbsEnergy();
          best = new PhaseSplitSnapshot(system);
        }
      } catch (RuntimeException ex) {
        logger.debug("Brine with one other phase failed: {}", ex.getMessage());
      }
      restorePhaseSplit(original);
    }
    if (best == null) {
      return false;
    }
    restorePhaseSplit(best);
    return true;
  }

  /**
   * Largest difference between the feed and the sum over the phases, as overall mole fraction of a component.
   *
   * @return largest absolute inventory residual
   */
  private double getNonReactiveInventoryResidual() {
    double maximum = 0.0;
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        recovered += system.getBeta(phase) * system.getPhase(phase).getComponent(component).getx();
      }
      maximum = Math.max(maximum, Math.abs(recovered - getFlashOverallFraction(component)));
    }
    return maximum;
  }

  /**
   * Merges two non-aqueous phases that have the same composition and the same molar volume, since they are one phase.
   *
   * @return {@code true} when phases were merged
   */
  private boolean mergeEqualNonAqueousPhases() {
    boolean merged = false;
    for (int first = 0; first < system.getNumberOfPhases(); first++) {
      for (int second = system.getNumberOfPhases() - 1; second > first; second--) {
        PhaseInterface firstPhase = system.getPhase(first);
        PhaseInterface secondPhase = system.getPhase(second);
        double volume = firstPhase.getMolarVolume();
        if (firstPhase.getType() != PhaseType.AQUEOUS && secondPhase.getType() != PhaseType.AQUEOUS
            && hasSameMolecularComposition(first, second)
            && Math.abs(secondPhase.getMolarVolume() - volume) <= 1.0e-4 * volume) {
          mergeAndRemoveDuplicatePhase(first, second);
          system.init(1);
          merged = true;
        }
      }
    }
    return merged;
  }

  /**
   * Activates an unused phase slot as an aqueous phase of pure water with zero phase fraction.
   */
  private void addEmptyAqueousPhase() {
    int aqueousPhase = system.getNumberOfPhases();
    int water = system.getComponent("water").getComponentNumber();
    // A removed phase can leave the next logical index on a slot that is in use.
    system.setPhaseIndex(aqueousPhase, findUnusedPhaseSlot());
    system.addPhase();
    system.setPhaseType(aqueousPhase, PhaseType.AQUEOUS);
    system.getPhase(aqueousPhase).setType(PhaseType.AQUEOUS);
    for (int component = 0; component < system.getNumberOfComponents(); component++) {
      ComponentInterface aqueousComponent = system.getPhase(aqueousPhase).getComponent(component);
      aqueousComponent.setx(component == water ? 1.0 : 0.0);
      aqueousComponent.setz(system.getPhase(0).getComponent(component).getz());
    }
    system.setBeta(aqueousPhase, 0.0);
  }

  /**
   * Moves half of the water in every other phase to the aqueous phase, with phase fractions and compositions updated so
   * that the amount of each component is unchanged.
   */
  private void moveHalfOfWaterToAqueousPhase() {
    int aqueousPhase = findPreferredAqueousPhase();
    int water = system.getComponent("water").getComponentNumber();
    double movedWater = 0.0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (phase != aqueousPhase) {
        double waterFromPhase = 0.5 * system.getBeta(phase) * system.getPhase(phase).getComponent(water).getx();
        addWaterToPhase(phase, water, -waterFromPhase);
        movedWater += waterFromPhase;
      }
    }
    if (!(movedWater > 0.0) || !Double.isFinite(movedWater)) {
      throw new IllegalStateException("No water to move to the aqueous phase: " + movedWater);
    }
    addWaterToPhase(aqueousPhase, water, movedWater);
    system.normalizeBeta();
    system.init(1);
  }

  /**
   * Changes the amount of water in one phase and keeps the amounts of all other components.
   *
   * @param phase phase index
   * @param water component index of water
   * @param addedWater water to add per mole of feed, negative to remove water
   */
  private void addWaterToPhase(int phase, int water, double addedWater) {
    double oldBeta = system.getBeta(phase);
    double newBeta = oldBeta + addedWater;
    for (int component = 0; component < system.getNumberOfComponents(); component++) {
      ComponentInterface phaseComponent = system.getPhase(phase).getComponent(component);
      double amount = oldBeta * phaseComponent.getx() + (component == water ? addedWater : 0.0);
      // A component that is absent starts as a trace, because the fugacity calculation takes its logarithm.
      phaseComponent.setx(Math.max(amount / newBeta, 1.0e-16));
    }
    system.setBeta(phase, newBeta);
  }

  /**
   * Finds a phase slot that no active phase uses.
   *
   * @return index of the first unused slot
   */
  private int findUnusedPhaseSlot() {
    int slot = 0;
    while (isPhaseSlotInUse(slot)) {
      slot++;
    }
    return slot;
  }

  /**
   * Checks whether an active phase is stored in a phase slot.
   *
   * @param slot index of the phase slot
   * @return {@code true} when the slot is in use
   */
  private boolean isPhaseSlotInUse(int slot) {
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (system.getPhaseIndex(phase) == slot) {
        return true;
      }
    }
    return false;
  }

  /**
   * Finds the brine when gas and two hydrocarbon liquids already use every phase slot.
   *
   * <p>
   * The ion-free calculation can stop with a second liquid that is no phase at all: a mixture of oil and water that
   * never converged, while the free water is reported nowhere. There is then no room to add a brine. Each phase is
   * therefore left out in turn and a brine with all salt is started in its place. The solve corrects the start, which
   * is not material balanced. Only converged and material-balanced splits are accepted, and the one with the lowest
   * Gibbs energy is kept.
   * </p>
   *
   * @param overallZ overall mole fractions captured before the ion-free flash calculation
   * @return {@code true} when a split with a brine was found; otherwise the phase split is unchanged
   */
  private boolean replaceOnePhaseWithBrine(double[] overallZ) {
    double[] ionFreeZ = new double[system.getNumberOfComponents()];
    for (int component = 0; component < ionFreeZ.length; component++) {
      ionFreeZ[component] = getFlashOverallFraction(component);
    }
    PhaseSplitSnapshot original = new PhaseSplitSnapshot(system);
    PhaseSplitSnapshot best = null;
    double lowestGibbsEnergy = Double.POSITIVE_INFINITY;
    int numberOfCandidates = system.getNumberOfPhases();
    for (int replacedPhase = 0; replacedPhase < numberOfCandidates; replacedPhase++) {
      try {
        system.removePhaseKeepTotalComposition(replacedPhase);
        addEmptyAqueousPhase();
        startBrineWithHalfOfFeedWater(overallZ);
        restoreIonsToAqueousPhase(overallZ);
        if (convergeRestoredNonReactiveIonicEquilibrium(1)) {
          double gibbsEnergy = system.getGibbsEnergy();
          if (gibbsEnergy < lowestGibbsEnergy) {
            lowestGibbsEnergy = gibbsEnergy;
            best = new PhaseSplitSnapshot(system);
          }
        }
      } catch (RuntimeException ex) {
        logger.debug("Brine in place of phase {} failed: {}", replacedPhase, ex.getMessage());
      }
      restorePhaseSplit(original);
    }
    if (best == null) {
      restoreOverallInventoryInAllPhaseSlots(ionFreeZ);
      return false;
    }
    restorePhaseSplit(best);
    mergeEqualNonAqueousPhases();
    return true;
  }

  /**
   * Solves gas and oil again when no brine was found and the split does not hold the feed.
   *
   * <p>
   * The water of this feed has evaporated, so the phase that never converged does not exist. An ordinary two-phase
   * flash of the ion-free feed starts from Wilson equilibrium ratios and does not depend on the failed split. The salt
   * is still in no phase, but the amounts and compositions of the gas and the oil are then right. The flash runs on a
   * clone, so a failure leaves the split unchanged.
   * </p>
   */
  private void replaceUnbalancedSplitWithoutBrine() {
    if (getLargestInventoryResidual(system) <= MAXIMUM_INVENTORY_RESIDUAL) {
      return;
    }
    try {
      SystemInterface trial = system.clone();
      trial.setMultiPhaseCheck(false);
      trial.setNumberOfPhases(2);
      trial.setPhaseIndex(0, 0);
      trial.setPhaseIndex(1, 1);
      trial.setPhaseType(0, PhaseType.GAS);
      trial.setPhaseType(1, PhaseType.OIL);
      new TPflash(trial).run();
      if (getLargestInventoryResidual(trial) <= MAXIMUM_INVENTORY_RESIDUAL) {
        restorePhaseSplit(new PhaseSplitSnapshot(trial));
      }
    } catch (RuntimeException ex) {
      logger.debug("Two-phase flash of the ion-free feed failed: {}", ex.getMessage());
    }
  }

  /**
   * Finds the largest difference between the feed and the sum of the phases.
   *
   * @param fluid flashed fluid without chemical reactions
   * @return largest absolute difference for a component, as a mole fraction of the feed
   */
  private static double getLargestInventoryResidual(SystemInterface fluid) {
    double largest = 0.0;
    for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
      double recovered = 0.0;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        recovered += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(component).getx();
      }
      largest = Math.max(largest, Math.abs(recovered - fluid.getPhase(0).getComponent(component).getz()));
    }
    return largest;
  }

  /**
   * Gives the empty aqueous phase half of the water in the feed, and scales the other phase fractions to the rest.
   *
   * @param overallZ overall mole fractions of the complete feed
   */
  private void startBrineWithHalfOfFeedWater(double[] overallZ) {
    int aqueousPhase = findPreferredAqueousPhase();
    double brineFraction = 0.5 * overallZ[system.getComponent("water").getComponentNumber()];
    double otherFraction = 0.0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      otherFraction += phase == aqueousPhase ? 0.0 : system.getBeta(phase);
    }
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      system.setBeta(phase,
          phase == aqueousPhase ? brineFraction : system.getBeta(phase) * (1.0 - brineFraction) / otherFraction);
    }
    // The fugacity calculation takes the logarithm of the composition, so no component may be exactly zero.
    for (int component = 0; component < system.getNumberOfComponents(); component++) {
      ComponentInterface aqueousComponent = system.getPhase(aqueousPhase).getComponent(component);
      aqueousComponent.setx(Math.max(aqueousComponent.getx(), 1.0e-16));
    }
    system.init(1);
  }

  /**
   * Removes the smallest non-aqueous phase when its fraction is only the numerical minimum.
   *
   * @return {@code true} when a phase was removed
   */
  private boolean removeVanishingNonAqueousPhase() {
    int smallestPhase = -1;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (system.getPhase(phase).getType() != PhaseType.AQUEOUS
          && (smallestPhase < 0 || system.getBeta(phase) < system.getBeta(smallestPhase))) {
        smallestPhase = phase;
      }
    }
    if (smallestPhase < 0 || system.getBeta(smallestPhase) >= 100.0 * phaseFractionMinimumLimit) {
      return false;
    }
    system.removePhaseKeepTotalComposition(smallestPhase);
    system.normalizeBeta();
    system.init(1);
    return true;
  }

  /**
   * Adds the gas phase when oil and brine were found, but the oil gives off gas.
   *
   * <p>
   * The searches above start from the feed. In a feed with much water, the light hydrocarbons are a small part of it,
   * and the gas can be missed. The result is then an oil that is supersaturated with gas. This check uses the converged
   * oil instead of the feed. Every component has the same fugacity in the oil and the brine, so a gas that is stable
   * against the oil is stable against both, and the salt is taken into account.
   * </p>
   *
   * <p>
   * The gas trial gives equilibrium ratios between gas and oil. They split the oil into gas and oil with the same total
   * amounts, and the three phases are then solved together. If the oil or the gas disappears in that solve, the phase
   * is removed and the other two are solved again. The new split is kept only when it is converged, holds the feed, has
   * a gas phase and does not have a higher Gibbs energy.
   * </p>
   */
  private void addMissingGasBesideOilAndBrine() {
    if (system.hasPhaseType(PhaseType.GAS) || !system.hasPhaseType(PhaseType.OIL)
        || !system.hasPhaseType(PhaseType.AQUEOUS) || system.getMaxNumberOfPhases() < 3 || !system.allowPhaseShift()
        || !hasPositiveIonicOverallFraction() || getNonReactiveInventoryResidual() > MAXIMUM_IONIC_INVENTORY_RESIDUAL) {
      return;
    }
    // The oil can be stored twice, the second time with a phase fraction close to zero.
    mergeEqualNonAqueousPhases();
    if (system.getNumberOfPhases() != 2) {
      return;
    }
    int oilPhase = system.getPhase(0).getType() == PhaseType.OIL ? 0 : 1;
    PhaseSplitSnapshot original = new PhaseSplitSnapshot(system);
    try {
      double[] equilibriumRatios = findUnstableGasTrial(oilPhase);
      if (equilibriumRatios == null) {
        return;
      }
      double originalGibbsEnergy = system.getGibbsEnergy();
      splitOilIntoGasAndOil(oilPhase, equilibriumRatios);
      boolean solved = convergeRestoredNonReactiveIonicEquilibrium(2);
      if (!solved && removeVanishingNonAqueousPhase()) {
        solved = convergeRestoredNonReactiveIonicEquilibrium(2);
      }
      mergeEqualNonAqueousPhases();
      if (solved && system.hasPhaseType(PhaseType.GAS)
          && system.getGibbsEnergy() <= originalGibbsEnergy + 1.0e-10 * Math.abs(originalGibbsEnergy)) {
        return;
      }
      logger.debug("Gas beside oil and brine did not converge at {} K and {} bara", system.getTemperature(),
          system.getPressure());
    } catch (RuntimeException ex) {
      logger.debug("Gas beside oil and brine failed: {}", ex.getMessage());
    }
    restorePhaseSplit(original);
  }

  /**
   * Searches for a gas that lowers the Gibbs energy of the oil, with the tangent plane criterion of Michelsen.
   *
   * <p>
   * The unnormalized gas amounts are {@code Y_i = f_i / (phi_i P)}, with the fugacity {@code f_i} of the oil and the
   * fugacity coefficient {@code phi_i} of the trial gas. The iteration starts from an ideal gas. When it has converged,
   * the oil is unstable if the sum of {@code Y_i} is larger than one. A trial that ends at the oil composition is the
   * oil itself and has a sum of one. Only the hydrocarbon side is calculated, so the check is cheap compared with a
   * flash.
   * </p>
   *
   * @param oilPhase index of the converged oil phase
   * @return equilibrium ratio gas/oil of each component, zero for ions, or {@code null} when the oil is stable
   */
  private double[] findUnstableGasTrial(int oilPhase) {
    PhaseInterface oil = system.getPhase(oilPhase);
    int numberOfComponents = system.getNumberOfComponents();
    double[] oilFugacityRatio = new double[numberOfComponents];
    double[] gasAmount = new double[numberOfComponents];
    for (int component = 0; component < numberOfComponents; component++) {
      if (!isIon(component)) {
        ComponentInterface oilComponent = oil.getComponent(component);
        oilFugacityRatio[component] = oilComponent.getx() * oilComponent.getFugacityCoefficient();
        gasAmount[component] = oilFugacityRatio[component];
      }
    }

    SystemInterface trial = system.clone();
    trial.setNumberOfPhases(1);
    trial.setPhaseIndex(0, 0);
    trial.setBeta(0, 1.0);
    trial.setPhaseType(0, PhaseType.GAS);
    double sum = 0.0;
    for (int iteration = 0; iteration < MAXIMUM_GAS_TRIAL_ITERATIONS; iteration++) {
      sum = 0.0;
      for (double amount : gasAmount) {
        sum += amount;
      }
      if (!(sum > 0.0) || !Double.isFinite(sum)) {
        return null;
      }
      for (int component = 0; component < numberOfComponents; component++) {
        trial.getPhase(0).getComponent(component).setx(Math.max(gasAmount[component] / sum, 1.0e-50));
      }
      trial.init(1);
      double change = 0.0;
      for (int component = 0; component < numberOfComponents; component++) {
        if (oilFugacityRatio[component] > 0.0) {
          double newAmount = oilFugacityRatio[component]
              / trial.getPhase(0).getComponent(component).getFugacityCoefficient();
          change += Math.abs(newAmount - gasAmount[component]);
          gasAmount[component] = newAmount;
        }
      }
      if (change < 1.0e-9) {
        break;
      }
    }

    double[] equilibriumRatios = new double[numberOfComponents];
    double largestDifference = 0.0;
    for (int component = 0; component < numberOfComponents; component++) {
      double oilFraction = oil.getComponent(component).getx();
      if (!isIon(component) && oilFraction > 0.0) {
        equilibriumRatios[component] = gasAmount[component] / oilFraction;
        largestDifference = Math.max(largestDifference, Math.abs(gasAmount[component] / sum - oilFraction));
      }
    }
    boolean unstable = sum > 1.0 + GAS_TRIAL_STABILITY_TOLERANCE && largestDifference > 1.0e-4;
    return unstable ? equilibriumRatios : null;
  }

  /**
   * Splits the oil into gas and oil with the Rachford-Rice equation. The amount of every component is unchanged.
   *
   * @param oilPhase index of the oil phase
   * @param equilibriumRatios equilibrium ratio gas/oil of each component
   */
  private void splitOilIntoGasAndOil(int oilPhase, double[] equilibriumRatios) {
    int numberOfComponents = system.getNumberOfComponents();
    double[] oilFractions = new double[numberOfComponents];
    for (int component = 0; component < numberOfComponents; component++) {
      oilFractions[component] = system.getPhase(oilPhase).getComponent(component).getx();
    }
    double gasFraction = solveGasFraction(oilFractions, equilibriumRatios);

    int gasPhase = system.getNumberOfPhases();
    // A removed phase can leave the next logical index on a slot that is in use.
    system.setPhaseIndex(gasPhase, findUnusedPhaseSlot());
    system.addPhase();
    system.setPhaseType(gasPhase, PhaseType.GAS);
    for (int component = 0; component < numberOfComponents; component++) {
      double newOilFraction = oilFractions[component] / (1.0 + gasFraction * (equilibriumRatios[component] - 1.0));
      ComponentInterface gasComponent = system.getPhase(gasPhase).getComponent(component);
      gasComponent.setz(system.getPhase(oilPhase).getComponent(component).getz());
      gasComponent.setx(isIon(component) ? 1.0e-50 : Math.max(equilibriumRatios[component] * newOilFraction, 1.0e-50));
      system.getPhase(oilPhase).getComponent(component)
          .setx(isIon(component) ? 1.0e-50 : Math.max(newOilFraction, 1.0e-50));
    }
    double oilBeta = system.getBeta(oilPhase);
    system.setBeta(gasPhase, gasFraction * oilBeta);
    system.setBeta(oilPhase, (1.0 - gasFraction) * oilBeta);
    system.normalizeBeta();
    makeFirstPhase(gasPhase);
    system.init(1);
  }

  /**
   * Moves a phase to the first place, and the phases before it one place back.
   *
   * <p>
   * The initialization accepts a gas as the first phase only, and calls a gas in any other place an oil. Phase
   * fractions and phase types are stored with the phase slot, so changing the order of the slots moves them too.
   * </p>
   *
   * @param phase index of the phase to move
   */
  private void makeFirstPhase(int phase) {
    int slot = system.getPhaseIndex(phase);
    for (int position = phase; position > 0; position--) {
      system.setPhaseIndex(position, system.getPhaseIndex(position - 1));
    }
    system.setPhaseIndex(0, slot);
  }

  /**
   * Solves the Rachford-Rice equation by bisection. The function falls with the gas fraction, so there is one solution.
   *
   * @param feed mole fractions of the phase to split
   * @param equilibriumRatios equilibrium ratio gas/liquid of each component
   * @return gas fraction, kept between 1e-6 and 0.99 so that both phases can grow in the phase equilibrium solve
   */
  static double solveGasFraction(double[] feed, double[] equilibriumRatios) {
    double lower = 1.0e-6;
    double upper = 0.99;
    for (int iteration = 0; iteration < 50; iteration++) {
      double middle = 0.5 * (lower + upper);
      double value = 0.0;
      for (int component = 0; component < feed.length; component++) {
        double excess = equilibriumRatios[component] - 1.0;
        value += feed[component] * excess / (1.0 + middle * excess);
      }
      if (value > 0.0) {
        lower = middle;
      } else {
        upper = middle;
      }
    }
    return 0.5 * (lower + upper);
  }

  /**
   * Applies the converged full-inventory compositions without renormalizing individual phases.
   *
   * <p>
   * The beta equations define every species amount as {@code z_i / (E_i phi_i,p)}. For ions, the inverse fugacity
   * coefficient is exactly zero outside the aqueous phase, so the same expression conserves their inventory while
   * confining them to water. Applying a second aqueous-neutral scale would break that identity. The beta-gradient
   * closure ensures each resulting phase composition is normalized at convergence.
   * </p>
   *
   * @return maximum phase-normalization or component-inventory residual
   */
  private double applyConservativeNonReactiveIonicCompositions() {
    calcE();
    boolean confineIonsToAqueousPhase = shouldConfineIonsToAqueousPhase();
    double maximumPhaseResidual = 0.0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      double phaseSum = 0.0;
      for (int component = 0; component < system.getPhase(phase).getNumberOfComponents(); component++) {
        double overallFraction = getFlashOverallFraction(component);
        boolean confinedIon = confineIonsToAqueousPhase && isIon(component);
        double phaseFraction = overallFraction * inverseFugacityCoefficient(phase, component, confinedIon)
            / Erow[component];
        if (!Double.isFinite(phaseFraction) || phaseFraction < -1.0e-12) {
          throw new IllegalStateException("Invalid full-inventory phase fraction for "
              + system.getPhase(phase).getComponent(component).getComponentName() + ": " + phaseFraction);
        }
        phaseFraction = Math.max(phaseFraction, 1.0e-50);
        system.getPhase(phase).getComponent(component).setx(phaseFraction);
        phaseSum += phaseFraction;
      }
      maximumPhaseResidual = Math.max(maximumPhaseResidual, Math.abs(phaseSum - 1.0));
    }
    if (maximumPhaseResidual > 1.0e-8) {
      throw new IllegalStateException("Full-inventory phase compositions are not normalized: " + maximumPhaseResidual);
    }

    system.init(1);
    double maximumInventoryResidual = 0.0;
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      double recoveredFraction = 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        recoveredFraction += system.getBeta(phase) * system.getPhase(phase).getComponent(component).getx();
      }
      maximumInventoryResidual = Math.max(maximumInventoryResidual,
          Math.abs(recoveredFraction - getFlashOverallFraction(component)));
    }
    return Math.max(maximumPhaseResidual, maximumInventoryResidual);
  }

  /**
   * Checks whether a component is ionic in the active thermodynamic model.
   *
   * @param component component index
   * @return {@code true} for charged or explicitly tagged ion components
   */
  private boolean isIon(int component) {
    ComponentInterface feedComponent = system.getPhase(0).getComponent(component);
    return feedComponent.getIonicCharge() != 0 || feedComponent.isIsIon();
  }

  /**
   * Checks whether the active full-species inventory contains a material ion.
   *
   * @return {@code true} when a positive ionic overall fraction is present
   */
  private boolean hasPositiveIonicOverallFraction() {
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      if (isIon(component) && getFlashOverallFraction(component) > 1.0e-30) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks whether the current phase solve must confine ions to the aqueous role.
   *
   * @return {@code true} for coupled reactive hydrate inventory or restored non-reactive electrolyte inventory
   */
  private boolean shouldConfineIonsToAqueousPhase() {
    return isCoupledReactiveInventoryFlash() && reactiveOverallFractions != null
        || !system.isChemicalSystem() && hasPositiveIonicOverallFraction();
  }

  /**
   * Sums the ionic inventory used for beta damping and aqueous capacity in the current iteration.
   *
   * @return the total ionic overall mole fraction, or zero for a reactive or ion-free inventory
   */
  private double getNonReactiveIonicFraction() {
    if (system.isChemicalSystem()) {
      return 0.0;
    }
    double ionicFraction = 0.0;
    boolean hasMaterialIon = false;
    for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
      if (isIon(component)) {
        double fraction = getFlashOverallFraction(component);
        ionicFraction += Math.max(fraction, 0.0);
        hasMaterialIon |= fraction > 1.0e-30;
      }
    }
    return hasMaterialIon ? ionicFraction : 0.0;
  }

  /**
   * Keeps the aqueous phase fraction large enough to hold the conserved non-reactive ionic inventory.
   *
   * <p>
   * Stability analysis runs on a normalized molecular basis. After the complete salt inventory is restored, an
   * unconstrained beta-Newton proposal can briefly make the aqueous fraction smaller than the total ionic fraction.
   * Projecting that proposal back onto the admissible simplex preserves the Newton direction among non-aqueous phases
   * and prevents invalid aqueous compositions without changing an already feasible iterate.
   * </p>
   *
   * @param ionicFraction the conserved ionic overall mole fraction
   */
  private void enforceNonReactiveIonicAqueousCapacity(double ionicFraction) {
    if (system.getNumberOfPhases() < 2) {
      return;
    }
    int aqueousPhase = findPreferredAqueousPhase();
    if (aqueousPhase < 0) {
      return;
    }

    double maximumAqueousFraction = 1.0 - (system.getNumberOfPhases() - 1.0) * phaseFractionMinimumLimit;
    double minimumAqueousFraction = Math.min(maximumAqueousFraction, ionicFraction + NON_REACTIVE_ION_CAPACITY_MARGIN);
    double currentAqueousFraction = system.getBeta(aqueousPhase);
    if (currentAqueousFraction >= minimumAqueousFraction) {
      return;
    }

    double requiredTransfer = minimumAqueousFraction - currentAqueousFraction;
    double adjustableFraction = 0.0;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (phase != aqueousPhase) {
        adjustableFraction += Math.max(system.getBeta(phase) - phaseFractionMinimumLimit, 0.0);
      }
    }
    if (adjustableFraction + phaseFractionMinimumLimit < requiredTransfer) {
      throw new IllegalStateException("Non-reactive electrolyte phase fractions cannot contain the ionic inventory");
    }

    double remainingTransfer = requiredTransfer;
    int lastAdjustedPhase = -1;
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      if (phase == aqueousPhase) {
        continue;
      }
      double available = Math.max(system.getBeta(phase) - phaseFractionMinimumLimit, 0.0);
      if (available <= 0.0) {
        continue;
      }
      lastAdjustedPhase = phase;
      double transfer = Math.min(remainingTransfer, requiredTransfer * available / adjustableFraction);
      system.setBeta(phase, system.getBeta(phase) - transfer);
      remainingTransfer -= transfer;
    }
    if (remainingTransfer > 0.0 && lastAdjustedPhase >= 0) {
      system.setBeta(lastAdjustedPhase, system.getBeta(lastAdjustedPhase) - remainingTransfer);
    }
    system.setBeta(aqueousPhase, minimumAqueousFraction);
    for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
      system.getPhase(phase).setBeta(system.getBeta(phase));
    }
  }

  /**
   * Return whether this flash owns the coupled phase and chemical inventory.
   *
   * @return true for a coupled reactive route
   */
  private boolean isCoupledReactiveInventoryFlash() {
    return system.isChemicalSystem()
        && (standardBrineInventory || system.getHydrateCheck() || supportsCoupledCarbonateFlash(system));
  }

  /**
   * Identify the electrolyte CPA brines covered by the coupled molality carbonate solve.
   *
   * @param fluid fluid with an initialized chemical topology
   * @return true for the reactive electrolyte CPA carbonate route
   */
  static boolean supportsCoupledCarbonateFlash(SystemInterface fluid) {
    if (fluid.getClass() != neqsim.thermo.system.SystemElectrolyteCPAstatoil.class
        || fluid.getChemicalReactionDataSource() != ChemicalReactionDataSource.MOLAL_CARBONATE
        || !fluid.isChemicalSystem() || fluid.getHydrateCheck() || !fluid.hasComponent("HCO3-")) {
      return false;
    }
    // Reaction initialization also generates trace ions in fluids with no dissolved salt.
    // Require an ion outside the carbonate reactions before committing to the aqueous brine topology.
    ComponentInterface[] reactiveSpecies = fluid.getChemicalReactionOperations().getComponents();
    PhaseInterface feedPhase = fluid.getPhase(0);
    for (int i = 0; i < feedPhase.getNumberOfComponents(); i++) {
      ComponentInterface component = feedPhase.getComponent(i);
      if (component.isIsIon() && component.getz() > 1.0e-30 && !inReactionBasis(reactiveSpecies, i)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Check if a species participates in the active reaction basis.
   *
   * @param reactiveSpecies components in the active reaction basis
   * @param componentNumber index of the species in the fluid
   * @return true if the reaction solver can change the species
   */
  private static boolean inReactionBasis(ComponentInterface[] reactiveSpecies, int componentNumber) {
    for (ComponentInterface reactiveComponent : reactiveSpecies) {
      if (reactiveComponent.getComponentNumber() == componentNumber) {
        return true;
      }
    }
    return false;
  }

  /**
   * Capture the exact overall species inventory before coupled phase and chemical equilibrium.
   */
  private void initializeReactiveOverallInventory() {
    int numberOfComponents = system.getPhase(0).getNumberOfComponents();
    if (reactiveOverallMoles != null && reactiveOverallMoles.length == numberOfComponents) {
      return;
    }
    reactiveOverallMoles = new double[numberOfComponents];
    reactiveOverallFractions = new double[numberOfComponents];
    double systemTotalMoles = system.getNumberOfMoles();
    double totalMoles = 0.0;
    for (int component = 0; component < numberOfComponents; component++) {
      double moles = systemTotalMoles * system.getPhase(0).getComponent(component).getz();
      if (!Double.isFinite(moles) || moles < 0.0) {
        throw new IllegalStateException("Invalid reactive feed amount for "
            + system.getPhase(0).getComponent(component).getComponentName() + ": " + moles);
      }
      reactiveOverallMoles[component] = moles;
      totalMoles += moles;
    }
    if (!(totalMoles > 0.0) || !Double.isFinite(totalMoles)) {
      throw new IllegalStateException("Reactive flash requires a finite, positive species inventory");
    }
    for (int component = 0; component < numberOfComponents; component++) {
      reactiveOverallFractions[component] = reactiveOverallMoles[component] / totalMoles;
    }
  }

  /**
   * Solve aqueous chemical equilibrium and propagate its conservative species changes to the overall flash inventory.
   *
   * @param aqueousPhase active aqueous phase index
   * @param initialise whether to request the chemical solver's initial-estimate stage
   * @return sum of absolute aqueous mole-fraction changes
   */
  private double solveReactiveAqueousEquilibrium(int aqueousPhase, boolean initialise) {
    if (aqueousPhase < 0 || aqueousPhase >= system.getNumberOfPhases()) {
      return 0.0;
    }
    initializeReactiveOverallInventory();
    int numberOfComponents = system.getPhase(aqueousPhase).getNumberOfComponents();
    double[] oldComposition = new double[numberOfComponents];
    double[] oldAqueousMoles = new double[numberOfComponents];
    for (int component = 0; component < numberOfComponents; component++) {
      ComponentInterface phaseComponent = system.getPhase(aqueousPhase).getComponent(component);
      oldComposition[component] = phaseComponent.getx();
      oldAqueousMoles[component] = phaseComponent.getNumberOfMolesInPhase();
    }

    if (initialise) {
      system.getChemicalReactionOperations().solveChemEq(aqueousPhase, 0);
    }
    system.getChemicalReactionOperations().solveChemEq(aqueousPhase, 1);

    double[] reactionDeltas = getConservativeReactionDeltas(aqueousPhase, oldAqueousMoles);
    double[] updatedOverallMoles = new double[numberOfComponents];
    for (int component = 0; component < numberOfComponents; component++) {
      updatedOverallMoles[component] = reactiveOverallMoles[component] + reactionDeltas[component];
      if (!Double.isFinite(updatedOverallMoles[component]) || updatedOverallMoles[component] < -1.0e-9) {
        throw new IllegalStateException("Aqueous chemical equilibrium produced an invalid overall amount for "
            + system.getPhase(0).getComponent(component).getComponentName() + ": " + updatedOverallMoles[component]);
      }
      updatedOverallMoles[component] = Math.max(MINIMUM_REACTIVE_COMPONENT_MOLES, updatedOverallMoles[component]);
    }
    for (int component = 0; component < numberOfComponents; component++) {
      double appliedDelta = updatedOverallMoles[component] - reactiveOverallMoles[component];
      double projectedAqueousMoles = oldAqueousMoles[component] + appliedDelta;
      ComponentInterface phaseComponent = system.getPhase(aqueousPhase).getComponent(component);
      system.getPhase(aqueousPhase).addMoles(component,
          projectedAqueousMoles - phaseComponent.getNumberOfMolesInPhase());
      reactiveOverallMoles[component] = updatedOverallMoles[component];
    }
    synchronizeReactiveOverallComposition();

    double chemicalDeviation = 0.0;
    for (int component = 0; component < numberOfComponents; component++) {
      double moleFraction = system.getPhase(aqueousPhase).getComponent(component).getx();
      if (!Double.isFinite(moleFraction) || moleFraction < 0.0) {
        return Double.POSITIVE_INFINITY;
      }
      chemicalDeviation += Math.abs(oldComposition[component] - moleFraction);
    }
    return chemicalDeviation;
  }

  /**
   * Preserve the established chemical-equilibrium iteration for reaction sets outside the coupled inventory solve.
   *
   * @param aqueousPhase active aqueous phase index
   * @param initialise whether to request the chemical solver's initial-estimate stage
   * @return sum of absolute aqueous mole-fraction changes
   */
  private double solveLegacyAqueousEquilibrium(int aqueousPhase, boolean initialise) {
    if (aqueousPhase < 0 || aqueousPhase >= system.getNumberOfPhases()) {
      return 0.0;
    }
    int numberOfComponents = system.getPhase(aqueousPhase).getNumberOfComponents();
    double[] oldComposition = new double[numberOfComponents];
    for (int component = 0; component < numberOfComponents; component++) {
      oldComposition[component] = system.getPhase(aqueousPhase).getComponent(component).getx();
    }
    if (initialise) {
      system.getChemicalReactionOperations().solveChemEq(aqueousPhase, 0);
    }
    system.getChemicalReactionOperations().solveChemEq(aqueousPhase, 1);

    double chemicalDeviation = 0.0;
    for (int component = 0; component < numberOfComponents; component++) {
      chemicalDeviation += Math
          .abs(oldComposition[component] - system.getPhase(aqueousPhase).getComponent(component).getx());
    }
    return chemicalDeviation;
  }

  /**
   * Project a chemical-solver update onto the element-and-charge conservation null space.
   *
   * @param aqueousPhase active aqueous phase index
   * @param oldAqueousMoles aqueous species amounts before chemical equilibrium
   * @return conservative overall species changes
   */
  private double[] getConservativeReactionDeltas(int aqueousPhase, double[] oldAqueousMoles) {
    ComponentInterface[] reactiveComponents = system.getChemicalReactionOperations().getComponents();
    double[][] conservationArray = system.getChemicalReactionOperations().getAmatrix();
    double[] reactionDeltas = new double[system.getPhase(0).getNumberOfComponents()];
    if (reactiveComponents == null || reactiveComponents.length == 0 || conservationArray == null
        || conservationArray.length == 0) {
      return reactionDeltas;
    }

    SimpleMatrix rawDelta = new SimpleMatrix(reactiveComponents.length, 1);
    for (int reactiveIndex = 0; reactiveIndex < reactiveComponents.length; reactiveIndex++) {
      int component = reactiveComponents[reactiveIndex].getComponentNumber();
      double newMoles = system.getPhase(aqueousPhase).getComponent(component).getNumberOfMolesInPhase();
      rawDelta.set(reactiveIndex, 0, newMoles - oldAqueousMoles[component]);
    }
    SimpleMatrix conservationMatrix = new SimpleMatrix(conservationArray);
    SimpleMatrix conservativeDelta = rawDelta
        .minus(conservationMatrix.pseudoInverse().mult(conservationMatrix).mult(rawDelta));
    SimpleMatrix conservationPseudoInverse = conservationMatrix.pseudoInverse();
    for (int iteration = 0; iteration < 100; iteration++) {
      boolean satisfiesLowerBounds = true;
      for (int reactiveIndex = 0; reactiveIndex < reactiveComponents.length; reactiveIndex++) {
        int component = reactiveComponents[reactiveIndex].getComponentNumber();
        double lowerBound = MINIMUM_REACTIVE_COMPONENT_MOLES - reactiveOverallMoles[component];
        if (conservativeDelta.get(reactiveIndex, 0) < lowerBound) {
          conservativeDelta.set(reactiveIndex, 0, lowerBound);
          satisfiesLowerBounds = false;
        }
      }
      SimpleMatrix conservationResidual = conservationMatrix.mult(conservativeDelta);
      if (satisfiesLowerBounds && conservationResidual.normF() <= 1.0e-12) {
        break;
      }
      conservativeDelta = conservativeDelta.minus(conservationPseudoInverse.mult(conservationResidual));
    }

    boolean feasible = conservationMatrix.mult(conservativeDelta).normF() <= 1.0e-10;
    for (int reactiveIndex = 0; reactiveIndex < reactiveComponents.length; reactiveIndex++) {
      int component = reactiveComponents[reactiveIndex].getComponentNumber();
      feasible = feasible && reactiveOverallMoles[component] + conservativeDelta.get(reactiveIndex, 0) >= -1.0e-12;
    }
    if (!feasible) {
      logger.warn("Discarding an infeasible reactive species update after element-and-charge projection");
      conservativeDelta = new SimpleMatrix(reactiveComponents.length, 1);
    }
    for (int reactiveIndex = 0; reactiveIndex < reactiveComponents.length; reactiveIndex++) {
      reactionDeltas[reactiveComponents[reactiveIndex].getComponentNumber()] = conservativeDelta.get(reactiveIndex, 0);
    }
    return reactionDeltas;
  }

  /**
   * Synchronize exact reaction-adjusted species amounts and normalized fractions across all allocated phase objects.
   */
  private void synchronizeReactiveOverallComposition() {
    reactiveOverallFractions = new double[reactiveOverallMoles.length];
    double totalMoles = 0.0;
    for (double componentMoles : reactiveOverallMoles) {
      totalMoles += componentMoles;
    }
    if (!(totalMoles > 0.0) || !Double.isFinite(totalMoles)) {
      throw new IllegalStateException("Reactive species inventory has an invalid total amount: " + totalMoles);
    }

    system.setTotalNumberOfMoles(totalMoles);
    for (int component = 0; component < reactiveOverallMoles.length; component++) {
      reactiveOverallFractions[component] = reactiveOverallMoles[component] / totalMoles;
    }
    for (int phase = 0; phase < system.getMaxNumberOfPhases(); phase++) {
      if (!system.isPhase(phase)) {
        continue;
      }
      for (int component = 0; component < reactiveOverallMoles.length; component++) {
        ComponentInterface phaseComponent = system.getPhase(phase).getComponent(component);
        phaseComponent.setNumberOfmoles(reactiveOverallMoles[component]);
        phaseComponent.setz(reactiveOverallFractions[component]);
      }
    }
    system.initBeta();
    system.normalizeBeta();
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    int aqueousPhaseNumber = 0;
    enhancedStabilityChecked = false;
    betaSolveStalled = false;
    // Standard brines retain TPflash's final chemical refinement on the conserved phase split.
    standardBrineInventory = system.getClass() == SystemElectrolyteCPAstatoil.class
        && ((SystemElectrolyteCPAstatoil) system).supportsStandardBrineInventory();
    if (isCoupledReactiveInventoryFlash()) {
      initializeReactiveOverallInventory();
    }
    // logger.info("Starting multiphase-flash....");

    // For systems with ions, temporarily remove ions before stability analysis.
    // Non-reactive electrolyte systems remain on a normalized molecular-feed basis until the complete multiphase
    // calculation has converged. Reactive systems restore the ions after phase discovery and then couple the
    // reaction-adjusted species inventory to the phase-fraction solve.
    double[] ionFreeOverallZ = null;
    double[] legacyIonicZ = null;
    // Stripping replaces ionic fractions with numerical seeds. With no ionic inventory
    // there is nothing to restore, and those seeds would become part of the feed.
    boolean hasIons = system.isChemicalSystem() ? system.hasIons() : system.hasIonicInventory();
    inhibitorBrine = false;
    boolean useIonFreeFlash = hasIons && (!system.isChemicalSystem() || isCoupledReactiveInventoryFlash());

    // Coupled and non-reactive electrolyte flashes stay on a normalized molecular basis until conservative
    // ion restoration. Other reaction sets use the legacy phase/reaction iteration.
    if (useIonFreeFlash) {
      ionFreeOverallZ = new double[system.getPhase(0).getNumberOfComponents()];
      double ionicFraction = 0.0;
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        ionFreeOverallZ[i] = getFlashOverallFraction(i);
        if (!system.isChemicalSystem() && ionFreeOverallZ[i] > 0.0) {
          String name = system.getPhase(0).getComponent(i).getComponentName();
          inhibitorBrine |= "MEG".equalsIgnoreCase(name) || "methanol".equalsIgnoreCase(name);
        }
        if (system.getPhase(0).getComponent(i).getIonicCharge() != 0 || system.getPhase(0).getComponent(i).isIsIon()) {
          ionicFraction += Math.max(ionFreeOverallZ[i], 0.0);
          // Temporarily set ion z to near-zero for stability analysis
          for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
            system.getPhase(phase).getComponent(i).setz(1e-100);
            system.getPhase(phase).getComponent(i).setx(1e-50);
          }
        }
      }
      if (ionicFraction >= 1.0) {
        throw new IllegalStateException("Overall ionic mole fraction must be smaller than one");
      }
      double molecularFraction = 1.0 - ionicFraction;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        for (int component = 0; component < system.getPhase(phase).getNumberOfComponents(); component++) {
          if (!isIon(component)) {
            system.getPhase(phase).getComponent(component).setz(ionFreeOverallZ[component] / molecularFraction);
          }
        }
        system.getPhase(phase).normalize();
      }
      try {
        system.init(1);
      } catch (Exception ex) {
        logger.warn("Ion-stripping init failed: " + ex.getMessage());
      }
    } else if (hasIons) {
      legacyIonicZ = new double[system.getPhase(0).getNumberOfComponents()];
      for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
        if (isIon(component)) {
          legacyIonicZ[component] = system.getPhase(0).getComponent(component).getz();
          for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
            system.getPhase(phase).getComponent(component).setz(1.0e-100);
          }
        }
      }
      try {
        system.init(1);
      } catch (Exception ex) {
        logger.warn("Ion-stripping init failed: " + ex.getMessage());
      }
    }

    // system.setNumberOfPhases(system.getNumberOfPhases()+1);
    if (doStabilityAnalysis) {
      stabilityAnalysis();
      // If enhanced stability check is enabled and standard analysis didn't find additional
      // phases, try enhanced version which uses Wilson K-value initial guesses and tests both
      // vapor-like and liquid-like trial phases for more robust detection of liquid-liquid
      // equilibria (e.g., sour gas, CO2 systems)
      if (shouldApplyEnhancedMultiPhaseCheck() && !multiPhaseTest && system.getNumberOfPhases() < 3) {
        enhancedStabilityChecked = true;
        stabilityAnalysisEnhanced();
      }
    }

    // For ionic systems: stability analysis ran on the ion-free system and may have
    // introduced a spurious third phase that is essentially a duplicate of an existing
    // aqueous phase. Stripping ions removes the Debye-Hückel / Born / short-range
    // stabilisation that keeps the aqueous phase distinct, so the algorithm finds a
    // near-identical water-rich trial phase that passes the trivial-solution check
    // (threshold 1e-4). This leads to two nearly-identical aqueous phases that cause
    // solveBeta to diverge, destroying mass balance.
    // Fix: reject the new phase if its non-ionic composition is very similar to an
    // existing water-rich phase — this means it's a spurious duplicate caused by ion
    // stripping, not a genuine new phase. We compare only non-ionic component mole
    // fractions and reject if max |Δx| < 0.05 (true duplicates differ by < 0.01).
    if (hasIons && multiPhaseTest && system.getNumberOfPhases() > 2 && rejectSpuriousAqueousDuplicate()) {
      multiPhaseTest = false;
    }
    if (!multiPhaseTest && seedAdditionalPhaseFromFeed()) {
      multiPhaseTest = true;
      doStabilityAnalysis = false;
    }
    // The oil trial below is a guess, not a result of the stability analysis. Keep the split that the analysis
    // found, so that a failed oil trial cannot take the aqueous phase with it.
    PhaseSplitSnapshot splitBeforeOilTrial = null;
    if (multiPhaseTest && !hasIons && !system.isChemicalSystem() && system.getNumberOfPhases() == 2
        && system.hasPhaseType(PhaseType.GAS) && system.hasPhaseType(PhaseType.AQUEOUS)) {
      splitBeforeOilTrial = new PhaseSplitSnapshot(system);
    }
    if (seedHydrocarbonLiquidFromFeed()) {
      multiPhaseTest = true;
      doStabilityAnalysis = false;
    } else {
      splitBeforeOilTrial = null;
    }
    // system.orderByDensity();
    doStabilityAnalysis = true;

    // Debug: Check phases after stability analysis (before ion restoration)
    if (hasIons) {
      logger.debug("After stability analysis (ions removed): {} phases", system.getNumberOfPhases());
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        logger.debug("  Phase {} type: {}", phase, system.getPhase(phase).getType());
      }
    }

    if (hasIons && !useIonFreeFlash && legacyIonicZ != null) {
      for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
        if (!isIon(component) || legacyIonicZ[component] <= 1.0e-100) {
          continue;
        }
        for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
          ComponentInterface phaseComponent = system.getPhase(phase).getComponent(component);
          phaseComponent.setz(legacyIonicZ[component]);
          phaseComponent
              .setx(system.getPhase(phase).getType() == PhaseType.AQUEOUS ? legacyIonicZ[component] : 1.0e-50);
        }
      }
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        system.getPhase(phase).normalize();
      }
      try {
        system.init(1);
      } catch (Exception ex) {
        logger.warn("Ion-restore init failed: " + ex.getMessage());
      }
    }

    // Coupled reactive systems require the complete ionic inventory before chemical equilibrium is solved. The
    // conservative restore transforms the ion-free phase fractions back to the full species basis.
    if (system.isChemicalSystem() && useIonFreeFlash && ionFreeOverallZ != null) {
      aqueousPhaseNumber = restoreIonsToAqueousPhase(ionFreeOverallZ);
      if (isCoupledReactiveInventoryFlash()) {
        synchronizeReactiveOverallComposition();
      }
    }

    // system.init(1);
    // system.display();
    aqueousPhaseNumber = system.hasPhaseType(PhaseType.AQUEOUS) ? system.getPhaseNumberOfPhase("aqueous") : -1;
    if (system.isChemicalSystem() && aqueousPhaseNumber >= 0) {
      if (isCoupledReactiveInventoryFlash()) {
        solveReactiveAqueousEquilibrium(aqueousPhaseNumber, true);
      } else {
        solveLegacyAqueousEquilibrium(aqueousPhaseNumber, true);
      }
    }

    int iterations = 0;
    if (multiPhaseTest) { // && !system.isChemicalSystem()) {
      double diff = 1.0e10;

      double oldDiff = 1.0e10;
      double chemdev = 0;
      int iterOut = 0;
      double maxerr = 1e-12;

      do {
        iterOut++;
        if (system.isChemicalSystem() && system.hasPhaseType(PhaseType.AQUEOUS)) {
          int currentAqueousPhase = system.getPhaseNumberOfPhase("aqueous");
          boolean initialiseChemistry = false;
          if (currentAqueousPhase != aqueousPhaseNumber) {
            aqueousPhaseNumber = currentAqueousPhase;
            initialiseChemistry = true;
          }

          if (aqueousPhaseNumber >= 0 && aqueousPhaseNumber < system.getNumberOfPhases()) {
            try {
              system.init(1);
              if (isCoupledReactiveInventoryFlash()) {
                chemdev = solveReactiveAqueousEquilibrium(aqueousPhaseNumber, initialiseChemistry);
              } else {
                chemdev = solveLegacyAqueousEquilibrium(aqueousPhaseNumber, initialiseChemistry);
              }
            } catch (Exception ex) {
              logger.warn("Chemical equilibrium init failed: {}", ex.getMessage());
              chemdev = 0.0;
            }
          }
        }
        setDoubleArrays();
        iterations = 0;
        double bestDiff = Double.POSITIVE_INFINITY;
        int stalledSolves = 0;
        do {
          iterations++;
          // oldBeta = system.getBeta(system.getNumberOfPhases() - 1);
          // system.init(1);
          oldDiff = diff;
          diff = this.solveBeta();
          // diff = Math.abs((system.getBeta(system.getNumberOfPhases() - 1) - oldBeta) /
          // oldBeta);
          // System.out.println("diff multiphase " + diff);
          if (iterations % 50 == 0) {
            maxerr *= 100.0;
          }
          if (diff < 0.5 * bestDiff) {
            bestDiff = diff;
            stalledSolves = 0;
          } else if (inhibitorBrine && ++stalledSolves >= MAXIMUM_STALLED_BETA_SOLVES) {
            break;
          }
        } while (diff > maxerr && !removePhase && (diff < oldDiff || iterations < 50) && iterations < 200);
        // this.solveBeta(true);
        if (iterations >= 199) {
          logger.error("error in multiphase flash..did not solve in 200 iterations");
          logger.error(
              "diff " + diff + " temperaure " + system.getTemperature("C") + " pressure " + system.getPressure("bara"));
          diff = this.solveBeta();
        }
        if (isCoupledReactiveInventoryFlash()) {
          diff = Math.max(diff, projectReactiveInventoryOntoCurrentPhases());
        }
      } while ((Math.abs(chemdev) > 1e-10 && iterOut < 100)
          || (iterOut < 3 && system.isChemicalSystem() && system.hasPhaseType(PhaseType.AQUEOUS)));

      betaSolveStalled = diff > maxerr;
      if (betaSolveStalled && splitBeforeOilTrial != null && isOilTrialEmpty()) {
        recoverSplitBeforeOilTrial(splitBeforeOilTrial);
      }

      // After flash converges, check for additional phases (three-phase detection)
      // This is particularly important for systems like CO2/H2S/hydrocarbon mixtures
      // that may exhibit vapor-liquid-liquid equilibrium
      if (system.doMultiPhaseCheck() && system.getNumberOfPhases() >= 2 && system.getNumberOfPhases() < 3
          && !postFlashStabilityChecked && !enhancedStabilityChecked) {
        postFlashStabilityChecked = true;
        int oldNumPhases = system.getNumberOfPhases();
        enhancedStabilityChecked = true;
        stabilityAnalysisEnhanced();
        if (system.getNumberOfPhases() > oldNumPhases) {
          // Found a third phase - re-run the flash calculation
          multiPhaseTest = true;
          doStabilityAnalysis = false;
          requestBoundedRerun();
        }
      }

      // Check if water is present and if an aqueous phase should be seeded
      // Only try to seed aqueous phase once per flash operation (not on recursive calls)
      if (system.hasComponent("water") && !aqueousPhaseSeedAttempted && system.doMultiPhaseCheck()
          && !system.hasPhaseType(PhaseType.AQUEOUS)) {
        aqueousPhaseSeedAttempted = true;
        double waterZ = 0.0;
        int waterComponentIndex = -1;
        try {
          waterZ = system.getComponent("water").getz();
          waterComponentIndex = system.getComponent("water").getComponentNumber();
        } catch (Exception ex) {
          for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
            if ("water".equals(system.getPhase(0).getComponent(comp).getComponentName())) {
              waterZ = system.getPhase(0).getComponent(comp).getz();
              waterComponentIndex = comp;
              break;
            }
          }
        }

        // If water content is significant (> 1e-6), seed an aqueous phase.
        // Limit total active phases to a maximum of 3 (e.g. gas, liquid, aqueous) to avoid
        // indexing beyond what downstream algorithms expect. Do not create a new aqueous
        // phase if one already exists.
        if (waterZ > 1.0e-6 && waterComponentIndex >= 0 && system.getNumberOfPhases() < 3
            && rerunDepth < MAX_RERUN_DEPTH && !system.hasPhaseType(PhaseType.AQUEOUS)) {
          system.addPhase();
          int aquPhaseIndex = system.getNumberOfPhases() - 1;
          system.setPhaseType(aquPhaseIndex, PhaseType.AQUEOUS);

          // Initialize aqueous phase with water and trace amounts of other components
          for (int comp = 0; comp < system.getPhase(0).getNumberOfComponents(); comp++) {
            double x = 1.0e-16;
            if (comp == waterComponentIndex) {
              // Concentrate water in aqueous phase
              x = Math.max(waterZ, 1.0e-12);
            } else if (!system.getPhase(0).getComponent(comp).isHydrocarbon()
                && !system.getPhase(0).getComponent(comp).isInert()) {
              // Other aqueous components get trace amounts
              x = Math.min(system.getPhase(0).getComponent(comp).getz() * 1.0e-2, 1.0e-8);
            }
            system.getPhase(aquPhaseIndex).getComponent(comp).setx(x);
          }

          system.getPhase(aquPhaseIndex).normalize();
          double initialBeta = Math.max(1.0e-5, 10.0 * phaseFractionMinimumLimit);
          system.setBeta(aquPhaseIndex, initialBeta);
          system.normalizeBeta();
          try {
            system.init(1);
          } catch (Exception ex) {
            logger.warn("Aqueous phase seeding init failed, removing phase: " + ex.getMessage());
            system.removePhaseKeepTotalComposition(aquPhaseIndex);
          }
          multiPhaseTest = true;
          doStabilityAnalysis = false;
          // The beta loop above ran before this aqueous seed existed. Solve the new
          // active set before returning it to callers; the seed is not an equilibrium.
          requestBoundedRerun();
        }
      }

      rescueStalledThreePhaseEndpoint();

      // For electrolyte systems: ensure only one aqueous phase - the one with most aqueous content
      // Other phases classified as AQUEOUS should be reclassified as OIL with ions removed
      // Also applies to systems with ions even without chemical reactions
      ensureSingleAqueousPhase();

      boolean hasRemovedPhase = false;
      for (int i = 0; i < system.getNumberOfPhases(); i++) {
        if (system.getBeta(i) < 1.1 * phaseFractionMinimumLimit) {
          // For systems with ions, never remove the only AQUEOUS phase — ions can only
          // exist in aqueous phases. Removing it causes mass balance violations because
          // setXY() forces ion x = 1e-50 in all non-aqueous phases.
          if (hasIons && system.getPhase(i).getType() == PhaseType.AQUEOUS) {
            logger.debug("Protecting aqueous phase {} from removal (beta={}) — ions require aqueous phase", i,
                system.getBeta(i));
            continue;
          }
          system.removePhaseKeepTotalComposition(i);
          doStabilityAnalysis = false;
          hasRemovedPhase = true;
          i--; // indices shift after removal — re-check the (new) phase at i
        }
      }

      // For ionic systems: if the aqueous phase survived with near-zero beta but a
      // non-aqueous phase was introduced by stability analysis (done on the ion-free
      // system) and is also marginal, that third phase is likely spurious. Remove it
      // to let the system settle back to the 2-phase result (gas + aqueous) that the
      // initial TPflash found correctly.
      if (hasIons && !hasRemovedPhase && system.getNumberOfPhases() > 2) {
        int aqIdx = system.hasPhaseType(PhaseType.AQUEOUS) ? system.getPhaseNumberOfPhase("aqueous") : -1;
        if (aqIdx >= 0 && system.getBeta(aqIdx) < 10.0 * phaseFractionMinimumLimit) {
          // Aqueous phase beta is very low — the 3-phase result is not converging
          // properly. Remove the non-aqueous phase with the smallest beta instead.
          int removeIdx = -1;
          double minBeta = Double.MAX_VALUE;
          for (int i = 0; i < system.getNumberOfPhases(); i++) {
            if (i != aqIdx && system.getBeta(i) < minBeta) {
              minBeta = system.getBeta(i);
              removeIdx = i;
            }
          }
          if (removeIdx >= 0) {
            logger.debug("Removing spurious non-aqueous phase {} (beta={}) to preserve ionic aqueous phase", removeIdx,
                minBeta);
            system.removePhaseKeepTotalComposition(removeIdx);
            doStabilityAnalysis = false;
            hasRemovedPhase = true;
            // Re-run beta solver with the 2-phase system to ensure convergence
            setDoubleArrays();
            for (int iter2 = 0; iter2 < 50; iter2++) {
              double d = this.solveBeta();
              if (d < 1e-10) {
                break;
              }
            }
          }
        }
      }

      boolean trivialSolution = false;
      for (int i = 0; i < system.getNumberOfPhases(); i++) {
        for (int j = i + 1; j < system.getNumberOfPhases(); j++) {
          if (Math.abs(system.getPhase(i).getDensity() - system.getPhase(j).getDensity()) < 1.1e-5) {
            trivialSolution = true;
            break;
          }
        }
        if (trivialSolution) {
          break;
        }
      }

      if (trivialSolution && !hasRemovedPhase) {
        for (int i = 0; i < system.getNumberOfPhases() - 1; i++) {
          for (int j = i + 1; j < system.getNumberOfPhases(); j++) {
            if (Math.abs(system.getPhase(i).getDensity() - system.getPhase(j).getDensity()) < 1.1e-5) {
              // Determine whether the two near-equal-density phases are
              // genuine numerical
              // duplicates (identical composition) or a legitimate
              // near-critical V/L pair that
              // merely shares a similar density. Only genuine duplicates may
              // have their phase
              // fractions merged; merging a real V/L pair would collapse the
              // flash to a single
              // phase (e.g. TPFlashTest.testRun5).
              double maxCompDiffDup = 0.0;
              for (int k = 0; k < system.getPhase(0).getNumberOfComponents(); k++) {
                maxCompDiffDup = Math.max(maxCompDiffDup,
                    Math.abs(system.getPhase(i).getComponent(k).getx() - system.getPhase(j).getComponent(k).getx()));
              }
              // A trace liquid beside a real vapour must retain its inventory (UMR-PR-UMC).
              // Without gas, keep the bounded rerun for collapsed trials such as TPFlashTest.testRun5.
              boolean systemHasGasPhase = false;
              for (int p = 0; p < system.getNumberOfPhases(); p++) {
                if (system.getPhase(p).getType() == PhaseType.GAS) {
                  systemHasGasPhase = true;
                  break;
                }
              }
              // The composition pass below also merges duplicate oil roots in neutral oil/water
              // flashes. Do not discard either oil inventory here just because the gas is gone.
              boolean duplicateOil = maxCompDiffDup < 1.0e-6 && system.getNumberOfPhases() == 3
                  && system.getPhase(i).getType() == PhaseType.OIL && system.getPhase(j).getType() == PhaseType.OIL
                  && system.hasPhaseType(PhaseType.AQUEOUS) && !hasIons && !system.isChemicalSystem();
              boolean genuineDuplicate = (maxCompDiffDup < 1.0e-4 && systemHasGasPhase) || duplicateOil;
              // Protect aqueous phase in ionic systems from trivial-solution
              // removal
              if (hasIons && system.getPhase(j).getType() == PhaseType.AQUEOUS) {
                if (genuineDuplicate) {
                  // Remove the non-aqueous duplicate, merging its
                  // mass into the aqueous phase
                  mergeAndRemoveDuplicatePhase(j, i);
                } else {
                  system.removePhaseKeepTotalComposition(i);
                }
              } else if (genuineDuplicate) {
                mergeAndRemoveDuplicatePhase(i, j);
              } else {
                system.removePhaseKeepTotalComposition(j);
              }
              doStabilityAnalysis = false;
              hasRemovedPhase = true;
            }
          }
        }
      }

      // Composition-based trivial solution detection: two phases of the SAME
      // PhaseType with essentially identical mole-fraction vectors are
      // non-converged numerical duplicates. Restricting to same PhaseType
      // avoids removing legitimate near-critical V/L pairs (issue #1980).
      //
      // CPA-family models may produce duplicate phases at material phase fractions
      // (issue #2117). A neutral cubic-EOS aqueous trial can also converge two
      // material liquid fractions to the same hydrocarbon root. Such a three-phase
      // state is a two-phase equilibrium with duplicated phase storage. Chemical and
      // ionic models keep the prior conservative trace-phase restriction.
      String modelName = system.getModelName();
      boolean isCpaModel = modelName != null && modelName.contains("CPA");
      boolean hasTracePhase = false;
      for (int phaseIndex = 0; phaseIndex < system.getNumberOfPhases(); phaseIndex++) {
        if (system.getBeta(phaseIndex) < 10.0 * phaseFractionMinimumLimit) {
          hasTracePhase = true;
          break;
        }
      }
      boolean neutralAqueousThreePhaseDuplicate = system.getNumberOfPhases() == 3
          && system.hasPhaseType(PhaseType.AQUEOUS) && !system.isChemicalSystem() && !hasIons;
      if (isCpaModel || hasTracePhase || neutralAqueousThreePhaseDuplicate) {
        for (int i = 0; i < system.getNumberOfPhases() - 1; i++) {
          for (int j = i + 1; j < system.getNumberOfPhases(); j++) {
            if (system.getPhase(i).getType() != system.getPhase(j).getType()) {
              continue;
            }
            double maxCompDiff = 0.0;
            for (int k = 0; k < system.getPhase(0).getNumberOfComponents(); k++) {
              maxCompDiff = Math.max(maxCompDiff,
                  Math.abs(system.getPhase(i).getComponent(k).getx() - system.getPhase(j).getComponent(k).getx()));
            }
            boolean traceDuplicatePair = Math.min(system.getBeta(i), system.getBeta(j)) < 10.0
                * phaseFractionMinimumLimit;
            if (maxCompDiff < 1.0e-6 && (isCpaModel || traceDuplicatePair || neutralAqueousThreePhaseDuplicate)) {
              mergeAndRemoveDuplicatePhase(i, j);
              doStabilityAnalysis = false;
              hasRemovedPhase = true;
              j--; // adjust index after removal
            }
          }
        }
      }
      /*
       * for (int i = 0; i < system.getNumberOfPhases()-1; i++) { if
       * (Math.abs(system.getPhase(i).getDensity()-system.getPhase(i+1).getDensity())< 1e-6 && !hasRemovedPhase) {
       * system.removePhase(i+1); doStabilityAnalysis=false; hasRemovedPhase = true; } }
       */
      if (hasRemovedPhase && !secondTime) {
        secondTime = true;
        stabilityAnalysis3();
        requestBoundedRerun();
      }

      // A water-rich feed can settle on OIL+AQUEOUS even though the hydrocarbon sub-mixture is
      // two-phase: the stability trials are built from a water-dominated overall composition, so
      // the vapour stationary point is missed and the duplicate-liquid trial is merged away above.
      if (!vapourPhaseSeedAttempted && hydrocarbonVapourShouldAppear() && !VAPOUR_RESTART_ACTIVE.get().booleanValue()) {
        vapourPhaseSeedAttempted = true;
        restartMultiphaseFromFreshEstimate();
      }

      /*
       * if (!secondTime) { secondTime = true; doStabilityAnalysis = false; run(); }
       */
    }

    // A warm-started reactive flash can retain the existing phase topology, leaving multiPhaseTest false. Chemistry
    // still changes the overall species inventory, so couple it to the beta equations even when no new phase was found.
    if (isCoupledReactiveInventoryFlash() && !multiPhaseTest && system.getNumberOfPhases() > 1
        && system.hasPhaseType(PhaseType.AQUEOUS)) {
      aqueousPhaseNumber = system.getPhaseNumberOfPhase("aqueous");
      for (int outerIteration = 0; outerIteration < 100; outerIteration++) {
        double chemicalDeviation = solveReactiveAqueousEquilibrium(aqueousPhaseNumber, false);
        setDoubleArrays();
        double phaseEquilibriumResidual = solveBeta();
        double betaResidual = projectReactiveInventoryOntoCurrentPhases();
        if (outerIteration >= 2 && chemicalDeviation <= 1.0e-10 && phaseEquilibriumResidual <= 1.0e-10
            && betaResidual <= 1.0e-10) {
          break;
        }
      }
    }

    // Always leave a reactive multiphase flash on the phase-equilibrium projection of its final reaction-adjusted
    // species inventory. This is required after phase removal or bounded reruns, whose last operation can be chemistry.
    if (isCoupledReactiveInventoryFlash() && system.getNumberOfPhases() > 1) {
      projectReactiveInventoryOntoCurrentPhases();
    }

    if (useIonFreeFlash && !system.isChemicalSystem() && ionFreeOverallZ != null) {
      solveIonFreeSplit();
      // The check above is reached only when the stability analysis added a phase. A brine with gas and oil can also
      // arrive here as one unstable hydrocarbon liquid, depending on the start of the two-phase flash.
      if (inhibitorBrine && !vapourPhaseSeedAttempted && hydrocarbonVapourShouldAppear()
          && !VAPOUR_RESTART_ACTIVE.get().booleanValue()) {
        vapourPhaseSeedAttempted = true;
        restartMultiphaseFromFreshEstimate();
        solveIonFreeSplit();
      }
      boolean brineSolved = false;
      if (findPreferredAqueousPhase() >= 0) {
        restoreIonsToAqueousPhase(ionFreeOverallZ);
        brineSolved = refineRestoredNonReactiveIonicEquilibrium();
        // Salting out can turn a hydrocarbon-inhibitor liquid of the ion-free feed into the gas phase.
        if (inhibitorBrine && brineSolved && mergeEqualNonAqueousPhases()) {
          brineSolved = refineRestoredNonReactiveIonicEquilibrium();
        }
      }
      if (!brineSolved && !recoverBrineFromWaterInventory(ionFreeOverallZ)) {
        if (findPreferredAqueousPhase() < 0) {
          restoreIonsToAqueousPhase(ionFreeOverallZ);
        } else if (inhibitorBrine && getNonReactiveInventoryResidual() > MAXIMUM_IONIC_INVENTORY_RESIDUAL
            && !solveBrineWithOneOtherPhase()) {
          logger.warn("No material-balanced phase split found for the fluid with salt at {} K and {} bara",
              system.getTemperature(), system.getPressure());
        }
      }
      addMissingGasBesideOilAndBrine();
    }
    if (!hasIons && system.getNumberOfPhases() == 2) {
      collapseDuplicateFeedPhases();
    }
  }

  /**
   * Fresh slots can describe one root even when no new phase was found and the beta solve was skipped. Require matching
   * molar volumes as well as feed compositions since distinct roots can share a composition.
   */
  private void collapseDuplicateFeedPhases() {
    PhaseInterface first = system.getPhase(0);
    PhaseInterface second = system.getPhase(1);
    PhaseType type = first.getType();
    if (type != second.getType() || (type != PhaseType.OIL && type != PhaseType.GAS && type != PhaseType.AQUEOUS)
        || system.isChemicalSystem() || solidCheck || system.doSolidPhaseCheck() || system.isMultiphaseWaxCheck()) {
      return;
    }
    double volume = first.getMolarVolume();
    if (!Double.isFinite(volume) || volume <= 0.0
        || !(Math.abs(volume - second.getMolarVolume()) <= 1.0e-12 * volume)) {
      return;
    }
    for (int i = 0; i < first.getNumberOfComponents(); i++) {
      ComponentInterface component = first.getComponent(i);
      double x = component.getx();
      if (!Double.isFinite(x) || x != second.getComponent(i).getx()
          || !(Math.abs(x - component.getz()) <= 1.0e-12 * x)) {
        return;
      }
    }
    system.removePhaseKeepTotalComposition(1);
    system.setBeta(0, 1.0);
    system.init(1, 0);
  }

  /**
   * Remove the newest phase when it duplicates an existing water-rich phase.
   *
   * <p>
   * The stability analysis of an ionic fluid runs on the ion-free system. Stripping the ions removes the electrostatic
   * terms that keep the aqueous phase distinct, so a water-rich trial can pass the trivial-solution check although it
   * is the existing aqueous phase. Two such phases make {@link #solveBeta()} diverge. Only non-ionic mole fractions are
   * compared; a largest difference below 0.05 marks a duplicate.
   * </p>
   *
   * @return {@code true} when the newest phase was removed
   */
  private boolean rejectSpuriousAqueousDuplicate() {
    int newestPhase = system.getNumberOfPhases() - 1;
    PhaseInterface phase = system.getPhase(newestPhase);
    if (!phase.hasComponent("water")) {
      return false;
    }
    double[] composition = new double[phase.getNumberOfComponents()];
    for (int component = 0; component < composition.length; component++) {
      composition[component] = phase.getComponent(component).getx();
    }
    if (!isWaterRichDuplicate(composition, newestPhase)) {
      return false;
    }
    logger.debug("Rejecting spurious aqueous duplicate phase from ion-stripped stability analysis");
    system.removePhaseKeepTotalComposition(newestPhase);
    system.normalizeBeta();
    try {
      system.init(1);
    } catch (Exception ex) {
      logger.warn("init after spurious phase rejection failed: " + ex.getMessage());
    }
    return true;
  }

  /**
   * Compares a water-rich trial against the existing phases on the molecular basis.
   *
   * @param composition trial mole fractions
   * @param existingPhases number of active phases that precede the trial
   * @return true if the trial duplicates an existing water-rich phase
   */
  private boolean isWaterRichDuplicate(double[] composition, int existingPhases) {
    int waterIndex = system.getPhase(0).getComponent("water").getComponentNumber();
    if (!(composition[waterIndex] > 0.5)) {
      return false;
    }
    for (int index = 0; index < existingPhases; index++) {
      PhaseInterface phase = system.getPhase(index);
      if (!(phase.getComponent(waterIndex).getx() > 0.5)) {
        continue;
      }
      double maxDifference = 0.0;
      for (int component = 0; component < composition.length; component++) {
        if (!isIon(component)) {
          maxDifference = Math.max(maxDifference,
              Math.abs(composition[component] - phase.getComponent(component).getx()));
        }
      }
      if (maxDifference < 0.05) {
        return true;
      }
    }
    return false;
  }

  /**
   * Tests a wet OIL or GAS/OIL endpoint against a seeded aqueous active set at the same T and P.
   *
   * <p>
   * Stability trials or phase cleanup can lose the water-rich minimum after the hydrocarbon split has converged,
   * including collapse to a single oil phase near the bubble point. The incumbent may satisfy gas/oil fugacity equality
   * yet have a much higher Gibbs energy than OIL/AQUEOUS. Start a material-balanced oil/aqueous active set on a clone
   * and replace the incumbent only after solving equilibrium and checking component conservation and fugacities. A
   * supersaturated GAS/OIL endpoint first tries adding aqueous water without replacing either hydrocarbon phase. Never
   * accept the raw aqueous seed itself.
   * </p>
   */
  void rescueMetastableOilMissingAqueous() {
    boolean singleOil = system.getNumberOfPhases() == 1 && system.hasPhaseType(PhaseType.OIL);
    boolean gasOil = system.getNumberOfPhases() == 2 && system.hasPhaseType(PhaseType.GAS)
        && system.hasPhaseType(PhaseType.OIL);
    if (gasOil && rescueSupersaturatedGasOilMissingAqueous()) {
      return;
    }
    if (!system.doMultiPhaseCheck() || (!singleOil && !gasOil) || system.getMaxNumberOfPhases() < 3
        || !system.allowPhaseShift() || system.isChemicalSystem() || system.hasIons() || system.doSolidPhaseCheck()
        || system.isMultiphaseWaxCheck() || !system.hasComponent("water")
        || system.getComponent("water").getz() <= 0.0) {
      return;
    }
    boolean validReference = isFeasiblePhaseEquilibrium(system);
    double referenceGibbs = system.getGibbsEnergy();
    double gibbsTolerance = Math.max(1.0e-6, Math.abs(referenceGibbs) * 1.0e-8);
    try {
      SystemInterface candidate = system.clone();
      int oil = candidate.getPhaseNumberOfPhase("oil");
      if (singleOil) {
        // Phase removal can leave inactive logical indices pointing to an active physical slot.
        // Rebuild unused indices before adding a trial, preserving the existing oil phase object.
        int oilSlot = candidate.getPhaseIndex(oil);
        int freeSlot = 0;
        for (int phase = 1; phase < candidate.getMaxNumberOfPhases(); phase++) {
          if (freeSlot == oilSlot) {
            freeSlot++;
          }
          candidate.setPhaseIndex(phase, freeSlot++);
        }
        candidate.addPhase();
      }
      int aqueous = singleOil ? candidate.getNumberOfPhases() - 1 : candidate.getPhaseNumberOfPhase("gas");
      candidate.setPhaseType(aqueous, PhaseType.AQUEOUS);
      for (int component = 0; component < candidate.getNumberOfComponents(); component++) {
        candidate.getPhase(aqueous).getComponent(component).setx(
            "water".equals(candidate.getPhase(aqueous).getComponent(component).getComponentName()) ? 1.0 : 1.0e-16);
      }
      candidate.getPhase(aqueous).normalize();
      double aqueousSeed = Math.min(0.05, 0.5 * candidate.getComponent("water").getz());
      candidate.setBeta(aqueous, aqueousSeed);
      candidate.setBeta(oil, 1.0 - aqueousSeed);
      for (int component = 0; component < candidate.getNumberOfComponents(); component++) {
        double feed = candidate.getPhase(oil).getComponent(component).getz();
        double waterPhase = candidate.getPhase(aqueous).getComponent(component).getx();
        candidate.getPhase(oil).getComponent(component)
            .setx(Math.max(0.0, (feed - aqueousSeed * waterPhase) / (1.0 - aqueousSeed)));
      }
      candidate.getPhase(oil).normalize();
      candidate.normalizeBeta();
      candidate.init(1);

      TPmultiflash solver = new TPmultiflash(candidate, false);
      solver.doStabilityAnalysis = false;
      solver.multiPhaseTest = true;
      solver.run();
      candidate.init(1);
      if (!candidate.hasPhaseType(PhaseType.AQUEOUS) || !isFeasiblePhaseEquilibrium(candidate)
          || (validReference && !(candidate.getGibbsEnergy() < referenceGibbs - gibbsTolerance))) {
        return;
      }

      PhaseSplitSnapshot original = new PhaseSplitSnapshot(system);
      try {
        restorePhaseSplit(new PhaseSplitSnapshot(candidate));
        if (!isFeasiblePhaseEquilibrium(system)
            || (validReference && system.getGibbsEnergy() >= referenceGibbs - gibbsTolerance)) {
          restorePhaseSplit(original);
        }
      } catch (Exception ex) {
        restorePhaseSplit(original);
        logger.debug("Aqueous active-set adoption failed: {}", ex.getMessage());
      }
    } catch (Exception ex) {
      logger.debug("Aqueous active-set trial failed: {}", ex.getMessage());
    }
  }

  /**
   * Checks whether the overall water inventory can exceed the material phase-seed floor.
   *
   * <p>
   * This is a material-feasibility guard only. Exact EOS fugacity, equilibrium, closure and Gibbs checks still decide
   * whether an aqueous phase is absent or must be recovered.
   * </p>
   *
   * @param candidate flash system
   * @return true when water exceeds the material phase-seed floor
   */
  static boolean hasMaterialWaterInventoryForAqueousRecovery(SystemInterface candidate) {
    return candidate.hasComponent("water") && candidate.getComponent("water").getz() > 20.0 * phaseFractionMinimumLimit;
  }

  /**
   * Recover a missing aqueous phase while retaining the existing gas and condensate as the initial active set.
   *
   * <p>
   * Replacing gas with an aqueous seed can lose the vapour stationary point and return the original supersaturated
   * gas/oil endpoint. Instead, test liquid-water fugacity on one unused phase. Usually undersaturated feeds need only a
   * detached phase; likely supersaturated feeds reuse the eventual full candidate clone. Only EOS supersaturation
   * admits a third-phase solve, Gibbs evaluation and equilibrium-residual scan. Withdraw seed water proportionally from
   * the existing phase inventories, preserving every component and both hydrocarbon phases before solving. Accept only
   * a feasible aqueous equilibrium with a lower molar Gibbs energy; using an intensive acceptance tolerance avoids
   * dependence on total flow.
   * </p>
   *
   * @return true when a qualified aqueous equilibrium was adopted or the EOS water-fugacity screen rejects the trial
   */
  private boolean rescueSupersaturatedGasOilMissingAqueous() {
    if (!system.doMultiPhaseCheck() || system.getNumberOfPhases() != 2 || !system.hasPhaseType(PhaseType.GAS)
        || !system.hasPhaseType(PhaseType.OIL) || system.getMaxNumberOfPhases() < 3 || !system.allowPhaseShift()
        || system.isChemicalSystem() || system.hasIons() || system.doSolidPhaseCheck() || system.isMultiphaseWaxCheck()
        || !hasMaterialWaterInventoryForAqueousRecovery(system)) {
      return false;
    }
    double totalMoles = system.getTotalNumberOfMoles();
    if (!(totalMoles > 0.0) || !Double.isFinite(totalMoles)) {
      return false;
    }
    try {
      int water = system.getComponent("water").getComponentNumber();
      ComponentInterface gasWater = system.getPhase("gas").getComponent(water);
      double gasWaterLogFugacity = Math.log(gasWater.getx()) + gasWater.getLogFugacityCoefficient();
      if (!Double.isFinite(gasWaterLogFugacity)) {
        return false;
      }
      int freeSlot = 0;
      while (freeSlot == system.getPhaseIndex(0) || freeSlot == system.getPhaseIndex(1)) {
        freeSlot++;
      }
      // Prefer the eventual full clone when condensation is likely; otherwise screen on one phase.
      // This selects allocation strategy only. The exact EOS fugacity screen below always decides.
      SystemInterface candidate = preferFullSystemAqueousTrial(gasWater) ? system.clone() : null;
      PhaseInterface liquidWaterTrial = candidate == null ? system.getPhases()[freeSlot].clone()
          : candidate.getPhases()[freeSlot];
      liquidWaterTrial.setTemperature(system.getTemperature());
      liquidWaterTrial.setPressure(system.getPressure());
      for (int component = 0; component < system.getNumberOfComponents(); component++) {
        liquidWaterTrial.getComponent(component).setx(component == water ? 1.0 : 0.0);
      }
      liquidWaterTrial.init(totalMoles, system.getNumberOfComponents(), 1, PhaseType.AQUEOUS, 1.0e-3);
      // Phase.init prepares all component derivatives; the screen consumes only water's coefficient.
      liquidWaterTrial.getComponent(water).fugcoef(liquidWaterTrial);
      double liquidWaterLogFugacity = liquidWaterTrial.getComponent(water).getLogFugacityCoefficient();
      if (!Double.isFinite(liquidWaterLogFugacity)) {
        return false;
      }
      if (gasWaterLogFugacity <= liquidWaterLogFugacity + 1.0e-8) {
        // The negative screen has handled this endpoint. Do not fall through to a full oil/aqueous trial.
        return true;
      }

      double waterInventory = 0.0;
      for (int phase = 0; phase < system.getNumberOfPhases(); phase++) {
        waterInventory += system.getBeta(phase) * system.getPhase(phase).getComponent(water).getx();
      }
      if (!(waterInventory > 0.0) || !Double.isFinite(waterInventory)) {
        return false;
      }
      final double referenceMolarGibbs = system.getGibbsEnergy() / totalMoles;
      final boolean validReference = isFeasiblePhaseEquilibrium(system);
      if (candidate == null) {
        candidate = system.clone();
      }
      int aqueous = candidate.getNumberOfPhases();
      // A removed phase can leave an inactive logical index pointing at either active phase.
      candidate.setPhaseIndex(aqueous, freeSlot);
      candidate.addPhase();
      candidate.setPhaseType(aqueous, PhaseType.AQUEOUS);
      candidate.getPhases()[freeSlot] = liquidWaterTrial;
      double aqueousSeed = Math.min(0.05, 0.5 * Math.min(waterInventory, system.getComponent(water).getz()));
      for (int phase = 0; phase < aqueous; phase++) {
        double oldBeta = system.getBeta(phase);
        double removedWater = aqueousSeed * oldBeta * system.getPhase(phase).getComponent(water).getx()
            / waterInventory;
        double newBeta = oldBeta - removedWater;
        candidate.setBeta(phase, newBeta);
        for (int component = 0; component < candidate.getNumberOfComponents(); component++) {
          double inventory = oldBeta * system.getPhase(phase).getComponent(component).getx();
          candidate.getPhase(phase).getComponent(component)
              .setx((inventory - (component == water ? removedWater : 0.0)) / newBeta);
        }
      }
      candidate.setBeta(aqueous, aqueousSeed);
      candidate.init(1);

      TPmultiflash solver = new TPmultiflash(candidate, false);
      solver.doStabilityAnalysis = false;
      solver.multiPhaseTest = true;
      solver.aqueousPhaseSeedAttempted = true;
      solver.postFlashStabilityChecked = true;
      solver.secondTime = true;
      solver.run();
      candidate.init(1);
      double gibbsTolerance = Math.max(1.0e-8, Math.abs(referenceMolarGibbs) * 1.0e-10);
      if (!candidate.hasPhaseType(PhaseType.AQUEOUS) || !isFeasiblePhaseEquilibrium(candidate)
          || (validReference && !(candidate.getGibbsEnergy() / totalMoles < referenceMolarGibbs - gibbsTolerance))) {
        return false;
      }

      PhaseSplitSnapshot original = new PhaseSplitSnapshot(system);
      try {
        restorePhaseSplit(new PhaseSplitSnapshot(candidate));
        if (system.hasPhaseType(PhaseType.AQUEOUS) && isFeasiblePhaseEquilibrium(system)
            && (!validReference || system.getGibbsEnergy() / totalMoles < referenceMolarGibbs - gibbsTolerance)) {
          return true;
        }
        restorePhaseSplit(original);
      } catch (Exception ex) {
        restorePhaseSplit(original);
        logger.debug("Gas/oil aqueous active-set adoption failed: {}", ex.getMessage());
      }
    } catch (Exception ex) {
      logger.debug("Gas/oil aqueous active-set trial failed: {}", ex.getMessage());
    }
    return false;
  }

  /**
   * Choose allocation strategy without changing the exact water-fugacity acceptance test.
   *
   * <p>
   * A conservative vapour-pressure predictor avoids cloning one phase and then immediately cloning the whole system for
   * a likely supersaturated endpoint. Clearly undersaturated feeds typically use only a detached phase. Invalid or
   * unavailable vapour pressures retain the detached-phase route; the predictor never rejects or accepts a phase split.
   * </p>
   *
   * @param gasWater water component in the incumbent gas phase
   * @return true when a full candidate clone is likely to be needed
   */
  private boolean preferFullSystemAqueousTrial(ComponentInterface gasWater) {
    try {
      double saturationPressure = gasWater.getAntoineVaporPressure(system.getTemperature());
      double waterFugacity = gasWater.getx() * gasWater.getFugacityCoefficient() * system.getPressure();
      return Double.isFinite(saturationPressure) && saturationPressure > 0.0
          && waterFugacity >= 0.8 * saturationPressure;
    } catch (Exception ex) {
      return false;
    }
  }

  /**
   * Removes a non-persistent phase when a neutral three-phase beta solve stalls above the equilibrium tolerances.
   *
   * <p>
   * The bounded active-set fallback tests each possible phase removal on a clone, accepts only a normalized,
   * material-balanced, fugacity-equal candidate, and selects the lowest-Gibbs candidate. The live system changes only
   * when that candidate also lowers Gibbs energy relative to the stalled three-phase state. Chemical, electrolyte,
   * active solid, wax, and already-converged three-phase systems retain their existing paths. A pending solid check
   * does not disable fluid-phase recovery: the enclosing TPflash checks the selected solids after the fluid solve.
   * </p>
   */
  private void rescueStalledThreePhaseEndpoint() {
    if (!betaSolveStalled || system.getNumberOfPhases() != 3 || system.isChemicalSystem() || system.hasIons()
        || system.isMultiphaseWaxCheck() || isFeasiblePhaseEquilibrium(system)) {
      return;
    }
    for (int phaseIndex = 0; phaseIndex < system.getNumberOfPhases(); phaseIndex++) {
      PhaseType type = system.getPhase(phaseIndex).getType();
      if (type != PhaseType.GAS && type != PhaseType.LIQUID && type != PhaseType.OIL && type != PhaseType.AQUEOUS) {
        return;
      }
    }

    system.init(1);
    double stalledGibbsEnergy = system.getGibbsEnergy();
    if (!Double.isFinite(stalledGibbsEnergy)) {
      return;
    }

    int phaseToRemove = -1;
    double lowestGibbsEnergy = Double.POSITIVE_INFINITY;
    for (int phaseIndex = 0; phaseIndex < 3; phaseIndex++) {
      SystemInterface candidate = system.clone();
      candidate.removePhaseKeepTotalComposition(phaseIndex);
      candidate.normalizeBeta();
      candidate.init(1);

      TPmultiflash candidateSolver = new TPmultiflash(candidate, false);
      candidateSolver.setDoubleArrays();
      for (int refinement = 0; refinement < 3 && !isFeasiblePhaseEquilibrium(candidate); refinement++) {
        candidateSolver.solveBeta();
      }
      if (!isFeasiblePhaseEquilibrium(candidate)) {
        continue;
      }

      double candidateGibbsEnergy = candidate.getGibbsEnergy();
      if (Double.isFinite(candidateGibbsEnergy) && candidateGibbsEnergy < lowestGibbsEnergy) {
        lowestGibbsEnergy = candidateGibbsEnergy;
        phaseToRemove = phaseIndex;
      }
    }

    double gibbsTolerance = Math.max(1.0e-6, Math.abs(stalledGibbsEnergy) * 1.0e-8);
    if (phaseToRemove < 0 || lowestGibbsEnergy >= stalledGibbsEnergy - gibbsTolerance) {
      return;
    }

    system.removePhaseKeepTotalComposition(phaseToRemove);
    system.normalizeBeta();
    system.init(1);
    setDoubleArrays();
    for (int refinement = 0; refinement < 3 && !isFeasiblePhaseEquilibrium(system); refinement++) {
      solveBeta();
    }
  }

  private boolean isFeasiblePhaseEquilibrium(SystemInterface candidate) {
    double betaTotal = 0.0;
    int numberOfPhases = candidate.getNumberOfPhases();
    for (int phaseIndex = 0; phaseIndex < numberOfPhases; phaseIndex++) {
      double beta = candidate.getBeta(phaseIndex);
      if (!Double.isFinite(beta) || beta <= 10.0 * phaseFractionMinimumLimit || beta > 1.0) {
        return false;
      }
      betaTotal += beta;

      double compositionTotal = 0.0;
      for (int componentIndex = 0; componentIndex < candidate.getPhase(phaseIndex)
          .getNumberOfComponents(); componentIndex++) {
        double composition = candidate.getPhase(phaseIndex).getComponent(componentIndex).getx();
        if (!Double.isFinite(composition) || composition < 0.0 || composition > 1.0) {
          return false;
        }
        compositionTotal += composition;
      }
      if (Math.abs(compositionTotal - 1.0) > 1.0e-8) {
        return false;
      }
    }
    if (Math.abs(betaTotal - 1.0) > 1.0e-8) {
      return false;
    }

    int numberOfComponents = candidate.getPhase(0).getNumberOfComponents();
    for (int componentIndex = 0; componentIndex < numberOfComponents; componentIndex++) {
      double feedComposition = candidate.getPhase(0).getComponent(componentIndex).getz();
      double recoveredComposition = 0.0;
      double referenceLogFugacity = Double.NaN;
      for (int phaseIndex = 0; phaseIndex < numberOfPhases; phaseIndex++) {
        double composition = candidate.getPhase(phaseIndex).getComponent(componentIndex).getx();
        recoveredComposition += candidate.getBeta(phaseIndex) * composition;
        double fugacityCoefficient = candidate.getPhase(phaseIndex).getComponent(componentIndex)
            .getFugacityCoefficient();
        double logFugacity = Math.log(Math.max(composition, Double.MIN_NORMAL)) + Math.log(fugacityCoefficient);
        if (!Double.isFinite(logFugacity)) {
          return false;
        }
        if (phaseIndex == 0) {
          referenceLogFugacity = logFugacity;
        } else if (Math.abs(referenceLogFugacity - logFugacity) > 1.0e-8) {
          return false;
        }
      }
      if (!Double.isFinite(recoveredComposition) || Math.abs(feedComposition - recoveredComposition) > 1.0e-8) {
        return false;
      }
    }
    return true;
  }
}
