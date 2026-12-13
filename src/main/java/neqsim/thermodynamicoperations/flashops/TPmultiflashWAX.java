package neqsim.thermodynamicoperations.flashops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.mathlib.linearalgebra.LinearAlgebraOperations;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Multiphase TP flash with wax-phase stability analysis and phase-fraction iteration. Direct callers must configure the
 * wax phase before running this operation.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class TPmultiflashWAX extends TPflash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(TPmultiflashWAX.class);
  private static final LinearAlgebraOperations ALGEBRA = new EjmlLinearAlgebra();

  // SystemInterface clonedSystem;
  boolean multiPhaseTest = false;
  double[] dQdbeta;
  double[][] Qmatrix;
  double[] E;
  double Q = 0;
  boolean doStabilityAnalysis = true;

  /**
   * Creates a multiphase TP flash for the supplied thermodynamic system.
   *
   * @param system thermodynamic system to flash
   */
  public TPmultiflashWAX(SystemInterface system) {
    super(system);
  }

  /**
   * Creates a multiphase TP flash with an explicit solid-phase check setting.
   *
   * @param system thermodynamic system to flash
   * @param checkForSolids {@code true} to enable solid-phase checks
   */
  public TPmultiflashWAX(SystemInterface system, boolean checkForSolids) {
    super(system, checkForSolids);
  }

  /**
   * Multiphase beta-calculation hook.
   *
   * <p>
   * This implementation is intentionally empty; phase fractions are updated by {@link #solveBeta(boolean)}.
   * </p>
   */
  public void calcMultiPhaseBeta() {
  }

  /**
   * Recalculates component mole fractions in each active phase from the current phase fugacity coefficients and phase
   * fractions.
   *
   * <p>
   * Here {@code x} is the component mole fraction stored by each phase; the method does not maintain a separate vapor
   * {@code y} array. Neutral components with a non-trace overall fraction are distributed using their overall
   * composition and phase fugacity coefficients using {@code x[k][i] = z[i] / (E[i] * phi[k][i])}. Ions are kept at
   * trace fractions outside aqueous phases and are assigned from their phase mole inventories in aqueous phases. Each
   * phase composition is normalized after the update.
   * </p>
   */
  public void setXY() {
    for (int k = 0; k < system.getNumberOfPhases(); k++) {
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        if (system.getPhase(0).getComponent(i).getz() > 1e-100) {
          system.getPhase(k).getComponent(i).setx(system.getPhase(0).getComponent(i).getz() / E[i]
              / system.getPhase(k).getComponent(i).getFugacityCoefficient());
        }
        if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
            || system.getPhase(0).getComponent(i).isIsIon() && system.getPhase(k).getType() != PhaseType.AQUEOUS) {
          system.getPhase(k).getComponent(i).setx(1e-50);
        }
        if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
            || system.getPhase(0).getComponent(i).isIsIon() && system.getPhase(k).getType() == PhaseType.AQUEOUS) {
          system.getPhase(k).getComponent(i).setx(
              system.getPhase(k).getComponent(i).getNumberOfmoles() / system.getPhase(k).getNumberOfMolesInPhase());
        }
      }
      system.getPhase(k).normalize();
    }
  }

  /**
   * Calculates the component distribution denominator used by {@link #setXY()} and {@link #calcQ()}.
   *
   * <p>
   * For component {@code i}, {@code E[i]} is the sum over active phases of the phase fraction divided by that phase's
   * fugacity coefficient.
   * </p>
   */
  public void calcE() {
    E = new double[system.getPhase(0).getNumberOfComponents()];

    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      for (int k = 0; k < system.getNumberOfPhases(); k++) {
        E[i] += system.getPhase(k).getBeta() / system.getPhase(k).getComponent(i).getFugacityCoefficient();
      }
    }
  }

  /**
   * Evaluates the phase-fraction objective and refreshes its gradient and approximate Hessian.
   *
   * <p>
   * The objective is the sum of phase fractions minus the overall-composition-weighted logarithm of {@code E[i]}. The
   * gradient and Hessian are stored in {@code dQdbeta} and {@code Qmatrix} for {@link #solveBeta(boolean)}.
   * </p>
   *
   * @return current phase-fraction objective value
   */
  public double calcQ() {
    Q = 0;
    double betaTotal = 0;
    dQdbeta = new double[system.getNumberOfPhases()];
    Qmatrix = new double[system.getNumberOfPhases()][system.getNumberOfPhases()];

    for (int k = 0; k < system.getNumberOfPhases(); k++) {
      betaTotal += system.getPhase(k).getBeta();
    }

    Q = betaTotal;
    this.calcE();

    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      Q -= Math.log(E[i]) * system.getPhase(0).getComponent(i).getz();
    }

    for (int k = 0; k < system.getNumberOfPhases(); k++) {
      dQdbeta[k] = 1.0;
      for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
        dQdbeta[k] -= system.getPhase(0).getComponent(i).getz() * 1.0 / E[i]
            / system.getPhase(k).getComponent(i).getFugacityCoefficient();
      }
    }

    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      for (int j = 0; j < system.getNumberOfPhases(); j++) {
        Qmatrix[i][j] = 0;
        for (int k = 0; k < system.getPhase(0).getNumberOfComponents(); k++) {
          Qmatrix[i][j] += system.getPhase(0).getComponent(k).getz()
              / (E[k] * E[k] * system.getPhase(j).getComponent(k).getFugacityCoefficient()
                  * system.getPhase(i).getComponent(k).getFugacityCoefficient());
        }
        if (i == j) {
          Qmatrix[i][j] += 1e-10;
        }
      }
    }
    return Q;
  }

  /**
   * Iteratively updates phase fractions by a damped Newton step on the phase-fraction objective.
   *
   * <p>
   * Each update is bounded away from zero and one. When requested, phase thermodynamic properties are reinitialized
   * after the phase compositions are updated.
   * </p>
   *
   * @param updateFugacities {@code true} to reinitialize thermodynamic properties during iteration
   */
  public void solveBeta(boolean updateFugacities) {
    double[] oldBeta = new double[system.getNumberOfPhases()];
    // double newBeta[] = new double[system.getNumberOfPhases()];

    double[] ans = new double[system.getNumberOfPhases() - 1];

    int iter = 1;
    double maxRelativeChange;
    do {
      iter++;
      for (int k = 0; k < system.getNumberOfPhases(); k++) {
        oldBeta[k] = system.getPhase(k).getBeta();
      }

      calcQ();

      try {
        ans = ALGEBRA.solve(Qmatrix, dQdbeta);
      } catch (Exception ex) {
        logger.debug("Wax-fraction solve failed; retaining the previous step", ex);
      }
      double[] betaMatrix = ALGEBRA.subtract(oldBeta, ALGEBRA.scale(ans, iter / (iter + 2.0)));
      // ans.print(10,2);
      // betaMatrix.print(10,2);

      for (int k = 0; k < system.getNumberOfPhases(); k++) {
        system.setBeta(k, betaMatrix[k]);
        if (betaMatrix[k] < 0) {
          system.setBeta(k, 1.0e-9);
        }
        if (betaMatrix[k] > 1) {
          system.setBeta(k, 1.0 - 1e-9);
        }
      }

      calcE();
      setXY();
      if (updateFugacities) {
        system.init(1);
      }
      maxRelativeChange = maxRelativeBetaChange(oldBeta);
    } while ((maxRelativeChange > 1e-6 && iter < 20) || iter < 3);
  }

  /**
   * Returns the largest relative change of any phase fraction from the given previous values.
   *
   * <p>
   * Convergence of the phase-fraction iteration is judged on this relative change. An absolute step norm is not a valid
   * test: a phase re-entering from a trace fraction (for example the gas phase after the liquid has frozen out as wax)
   * only grows geometrically under the Newton step, so its absolute change stays tiny while it is still far from its
   * solution (#5210). A phase pinned at its lower bound has zero change and does not delay convergence.
   * </p>
   *
   * @param previousBeta phase fractions before the latest update, one per active phase
   * @return the maximum of |beta_new - beta_old| / max(beta_new, beta_old) over the active phases
   */
  private double maxRelativeBetaChange(double[] previousBeta) {
    double maxChange = 0.0;
    for (int k = 0; k < system.getNumberOfPhases() && k < previousBeta.length; k++) {
      double current = system.getBeta(k);
      double scale = Math.max(Math.abs(current), Math.abs(previousBeta[k]));
      if (scale > 0.0) {
        maxChange = Math.max(maxChange, Math.abs(current - previousBeta[k]) / scale);
      }
    }
    return maxChange;
  }

  /**
   * Tests eligible components for an unstable wax phase and adds a wax phase when one is found.
   *
   * <p>
   * Each candidate is evaluated on a cloned system. Components with negligible overall composition and ions are not
   * used as wax-forming stability trials. A candidate is accepted when its tangent-plane distance is below the
   * instability threshold; its composition and a seed phase fraction are then copied to the system. If no candidate is
   * unstable, the existing phase fractions are normalized.
   * </p>
   */
  @Override
  public void stabilityAnalysis() {
    int count = system.getPhase(0).getNumberOfComponents();
    double[] logWi = new double[count];
    double[] weights = new double[count];
    double[] d = new double[count];
    tm = new double[count];
    int waxphasenumber = 5;
    lowestGibbsEnergyPhase = 0;
    PhaseInterface reference = system.getPhases()[lowestGibbsEnergyPhase];
    PhaseInterface feed = system.getPhase(0);
    for (int i = 0; i < count; i++) {
      if (feed.getComponent(i).getx() > 1e-100) {
        d[i] = Math.log(reference.getComponent(i).getx()) + reference.getComponent(i).getLogFugacityCoefficient();
      }
      logWi[i] = feed.getComponent(i).getz() > 1e-100 ? 1.0 : -10000.0;
    }

    int hydrocarbonTestCompNumb = 0;
    int lightTestCompNumb = 0;
    double Mmax = 0;
    double Mmin = 1e10;
    for (int i = 0; i < count; i++) {
      if (feed.getComponent(i).isHydrocarbon()) {
        if ((feed.getComponent(i).getMolarMass()) > Mmax) {
          Mmax = feed.getComponent(i).getMolarMass();
        }
        if ((feed.getComponent(i).getMolarMass()) < Mmin) {
          Mmin = feed.getComponent(i).getMolarMass();
        }
      }
    }
    for (int i = 0; i < count; i++) {
      if (feed.getComponent(i).isHydrocarbon()) {
        if (Math.abs((feed.getComponent(i).getMolarMass()) - Mmax) < 1e-5) {
          hydrocarbonTestCompNumb = i;
          // logger.info("CHECKING heavy component " + hydrocarbonTestCompNumb);
        }
      }

      if (feed.getComponent(i).isHydrocarbon()) {
        if (Math.abs((feed.getComponent(i).getMolarMass()) - Mmin) < 1e-5) {
          lightTestCompNumb = i;
          // logger.info("CHECKING light component " + lightTestCompNumb);
        }
      }
    }

    for (int j = count - 1; j >= 0; j--) {
      if (feed.getComponent(j).getx() < 1e-100 || feed.getComponent(j).getIonicCharge() != 0
          || (feed.getComponent(j).isHydrocarbon() && j != hydrocarbonTestCompNumb && j != lightTestCompNumb)) {
        continue;
      }
      // Only materialize trials that pass screening and are reached before the first instability.
      SystemInterface trial = system.clone();
      PhaseInterface wax = trial.getPhase(waxphasenumber);
      for (int i = 0; i < count; i++) {
        double seed = i == j ? 1.0 : 1.0e-12;
        wax.getComponent(i).setx(feed.getComponent(i).getz() < 1e-100 ? 0.0 : seed);
      }
      trial.init(1);
      if (feed.getComponent(j).getx() > 1e-100) {
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
          sum += wax.getComponent(i).getx();
        }
        for (int i = 0; i < count; i++) {
          wax.getComponent(i).setx(wax.getComponent(i).getx() / sum);
        }
      }

      double err;
      int iter = 0;
      do {
        iter++;
        err = 0;
        trial.init(1, waxphasenumber);
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
          double previous = logWi[i];
          if (!Double.isInfinite(Math.log(wax.getComponent(i).getLogFugacityCoefficient()))
              && feed.getComponent(i).getx() > 1e-100) {
            logWi[i] = d[i] - Math.log(wax.getComponent(i).getFugacityCoefficient());
            if (trial.getPhase(1).getComponent(i).getIonicCharge() != 0) {
              logWi[i] = -1000.0;
            }
          }
          err += Math.abs(logWi[i] - previous);
          weights[i] = safeExp(logWi[i]);
          sum += weights[i];
        }
        for (int i = 0; i < count; i++) {
          wax.getComponent(i).setx(weights[i] / sum);
        }
      } while (Math.abs(err) > 1e-9 && iter < 100);

      tm[j] = 1.0;
      for (int i = 0; i < count; i++) {
        tm[j] -= weights[i];
      }
      if (iter >= 99) {
        logger.info("iter > maxiter multiphase stability ");
        logger.info("error " + Math.abs(err));
        logger.info("tm: " + tm[j]);
      }
      if (tm[j] < -1e-8) {
        system.addPhase();
        system.setPhaseIndex(system.getNumberOfPhases() - 1, waxphasenumber);
        PhaseInterface added = system.getPhase(system.getNumberOfPhases() - 1);
        for (int i = 0; i < count; i++) {
          added.getComponent(i).setx(wax.getComponent(i).getx());
        }
        multiPhaseTest = true;
        system.setBeta(system.getNumberOfPhases() - 1, feed.getComponent(j).getz());
        system.init(1);
        system.normalizeBeta();
        return;
      }
    }

    system.normalizeBeta();
  }

  /**
   * Runs wax stability analysis, solves any resulting multiphase split, and finalizes the active phases.
   *
   * <p>
   * When stability analysis adds a phase, phase fractions and compositions are iterated unless the system is chemical.
   * Chemical equilibrium is then solved for each active phase in chemical systems. Phases with negligible fractions, or
   * adjacent phases with effectively equal densities, are removed and the flash is repeated. The remaining phases are
   * ordered by density.
   * </p>
   */
  @Override
  public void run() {
    // logger.info("Starting multiphase-flash....");

    // system.setNumberOfPhases(system.getNumberOfPhases()+1);
    // system.display();
    if (doStabilityAnalysis) {
      stabilityAnalysis();
    }
    doStabilityAnalysis = true;
    // system.init(1);
    // system.display();
    int iterations = 0;
    if (multiPhaseTest && !system.isChemicalSystem()) {
      double diff = 1.0;

      do {
        iterations++;
        double[] previousBeta = new double[system.getNumberOfPhases()];
        for (int k = 0; k < previousBeta.length; k++) {
          previousBeta[k] = system.getBeta(k);
        }
        this.solveBeta(true);
        // Every phase must have settled, not only the most recently added one (#5210).
        diff = maxRelativeBetaChange(previousBeta);
      } while (diff > 1e-5 && iterations < 50);
      // this.solveBeta(true);
      if (iterations >= 49) {
        logger.error("error in multiphase flash..did not solve in 50 iterations");
      }
    }

    double chemdev = 0;
    if (system.isChemicalSystem()) {
      for (int phaseNum = 0; phaseNum < system.getNumberOfPhases(); phaseNum++) {
        chemdev = 0.0;
        double[] xchem = new double[system.getPhase(phaseNum).getNumberOfComponents()];

        for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
          xchem[i] = system.getPhase(phaseNum).getComponent(i).getx();
        }

        system.init(1);
        system.getChemicalReactionOperations().solveChemEq(phaseNum, 1);

        for (i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
          chemdev += Math.abs(xchem[i] - system.getPhase(phaseNum).getComponent(i).getx());
        }
        logger.info("chemdev: " + chemdev);
      }
    }

    boolean hasRemovedPhase = false;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      if (system.getBeta(i) < 1.1e-9) {
        system.removePhaseKeepTotalComposition(i);
        doStabilityAnalysis = false;
        hasRemovedPhase = true;
      }
    }
    if (!hasRemovedPhase) {
      for (int i = 0; i < system.getNumberOfPhases() - 1; i++) {
        if (Math.abs(system.getPhase(i).getDensity() - system.getPhase(i + 1).getDensity()) < 1.1e-4) {
          system.removePhaseKeepTotalComposition(i + 1);
          doStabilityAnalysis = false;
          hasRemovedPhase = true;
        }
      }
    }
    /*
     * for (int i = 0; i < system.getNumberOfPhases()-1; i++) { if
     * (Math.abs(system.getPhase(i).getDensity()-system.getPhase(i+1).getDensity())< 1e-6 && !hasRemovedPhase) {
     * system.removePhase(i+1); doStabilityAnalysis=false; hasRemovedPhase = true; } }
     */
    if (hasRemovedPhase) {
      // Removing a slot preserves the feed but leaves the surviving fraction unchanged.
      if (system.getNumberOfPhases() == 1) {
        system.setBeta(0, 1.0);
        for (int component = 0; component < system.getPhase(0).getNumberOfComponents(); component++) {
          system.getPhase(0).getComponent(component).setx(system.getPhase(0).getComponent(component).getz());
        }
        system.init(1, 0);
      }
      run();
    }
    system.orderByDensity();
  }
}
