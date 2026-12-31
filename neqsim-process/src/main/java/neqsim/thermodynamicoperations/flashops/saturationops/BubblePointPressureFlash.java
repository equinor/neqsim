package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.CubicPureSaturation;
import neqsim.thermo.phase.PhaseEos;
import neqsim.thermo.phase.PhasePrEos;
import neqsim.thermo.phase.PhaseSrkEos;
import neqsim.thermo.system.SystemInterface;

/**
 * bubblePointPressureFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class BubblePointPressureFlash extends ConstantDutyPressureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(BubblePointPressureFlash.class);
  /** Sum of the distances of the K-values from one below which the phases can be on their way to become equal. */
  private static final double NEARLY_EQUAL_PHASES = 0.05;
  /** Iteration limit from a Wilson estimate, where many more iterations rarely help. */
  private static final int MAXIMUM_ITERATIONS = 500;
  /** Iteration limit from a two-phase state. It converges steadily, but slowly near the critical point. */
  private static final int MAXIMUM_ITERATIONS_FROM_TWO_PHASES = 3000;

  /**
   * Constructor for bubblePointPressureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public BubblePointPressureFlash(SystemInterface system) {
    super(system);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Successive substitution is fast and is tried first. When it fails for a mixture without water, ions and reactions,
   * {@link BubblePressureSearch} locates the bubble point independently of the start pressure.
   * </p>
   */
  @Override
  public void run() {
    try {
      solve(true, null);
    } catch (RuntimeException ex) {
      if (!SaturationTemperatureVerifier.appliesTo(system)) {
        throw ex;
      }
      logger.debug("Bubble point iteration from the start pressure failed", ex);
      setSuperCritical(true);
    }
    if (isSuperCritical() && SaturationTemperatureVerifier.appliesTo(system)) {
      // Substitution depends on the start pressure close to the critical point. Locate the boundary with TP flashes.
      boolean found = new BubblePressureSearch(system).solve(system, this::solveFrom);
      setSuperCritical(!found);
    }
  }

  /**
   * Solve from the pressure and the phase compositions of a two-phase state.
   *
   * @param start two-phase state just below the bubble point
   * @return true when the solution converged to two different phases
   */
  private boolean solveFrom(SystemInterface start) {
    int gas = SaturationTemperatureVerifier.massDensity(start.getPhase(0)) < SaturationTemperatureVerifier
        .massDensity(start.getPhase(1)) ? 0 : 1;
    double[] startK = new double[start.getPhase(0).getNumberOfComponents()];
    for (int i = 0; i < startK.length; i++) {
      double liquidFraction = start.getPhase(1 - gas).getComponent(i).getx();
      startK[i] = liquidFraction > 0.0 ? start.getPhase(gas).getComponent(i).getx() / liquidFraction : 1.0;
    }
    system.setPressure(start.getPressure());
    try {
      solve(false, startK);
    } catch (RuntimeException ex) {
      logger.debug("Bubble point iteration from {} bara failed", start.getPressure(), ex);
      return false;
    }
    return !isSuperCritical();
  }

  /**
   * Solve by successive substitution, with one bounded restart after a trivial mixture root.
   *
   * @param allowRestart whether to retry from a sub-bubble Wilson estimate
   * @param startK first K-values of the components, or null for the Wilson estimate
   */
  private void solve(boolean allowRestart, double[] startK) {
    setSuperCritical(false);
    if (system.getPhase(0).getNumberOfComponents() == 1) {
      ComponentInterface comp = system.getPhase(0).getComponent(0);
      if (system.getTemperature() >= comp.getTC()) {
        // For SAFT-VR Mie, the model Tc differs from NIST Tc in the database.
        // Only throw if clearly supercritical (well above NIST Tc).
        String modelName = system.getModelName() == null ? "" : system.getModelName();
        if (!modelName.contains("SAFT")) {
          throw new IllegalStateException("System is supercritical");
        }
      }
      Class<?> phaseClass = system.getPhase(0).getClass();
      if (phaseClass != PhaseSrkEos.class && phaseClass != PhasePrEos.class) {
        solvePureComponent();
        return;
      }
      // The ordinary cubic equations have an exact solution for the two roots.
      system.init(0);
      system.init(1);
      system.setPressure(CubicPureSaturation.pressure((PhaseEos) system.getPhase(0)));
    }

    int iterations = 0;
    int maxNumberOfIterations = startK == null ? MAXIMUM_ITERATIONS : MAXIMUM_ITERATIONS_FROM_TWO_PHASES;
    double ytotal = 1;
    // double deriv = 0, funk = 0;
    boolean chemSolved = true;
    // logger.info("starting");
    // system.setPressure(1.0);
    system.init(0);
    system.setNumberOfPhases(2);
    system.setBeta(1, 1.0 - 1e-10);
    system.setBeta(0, 1e-10);

    double oldPres = 0;
    double oldChemPres = 1;
    if (system.isChemicalSystem()) {
      system.getChemicalReactionOperations().solveChemEq(1, 0);
      system.getChemicalReactionOperations().solveChemEq(1, 1);
    }

    if (startK != null) {
      for (int i = 0; i < startK.length; i++) {
        system.getPhase(0).getComponent(i).setK(startK[i]);
        system.getPhase(1).getComponent(i).setK(startK[i]);
      }
    }

    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      system.getPhases()[1].getComponent(i).setx(system.getPhases()[0].getComponent(i).getz());
      if (system.getPhases()[0].getComponent(i).getIonicCharge() != 0) {
        system.getPhases()[0].getComponent(i).setx(1e-40);
      } else {
        system.getPhases()[0].getComponent(i)
            .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getx());
      }
    }

    ytotal = 0.0;
    for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
      ytotal += system.getPhases()[0].getComponent(i).getx();
    }

    double ktot = 0.0;
    // The vapor sum can reach unity before each component is in fugacity equilibrium.
    double compositionChange = 0.0;
    int chemIter = 0;
    boolean cubic = !system.isChemicalSystem() && (system.getPhase(0).getClass() == neqsim.thermo.phase.PhasePrEos.class
        || system.getPhase(0).getClass() == neqsim.thermo.phase.PhaseSrkEos.class);

    chemLoop: do {
      chemIter++;
      oldChemPres = system.getPressure();
      iterations = 0;
      double previousPressure = Double.NaN;
      double previousSum = Double.NaN;
      do {
        iterations++;
        for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
          system.getPhases()[0].getComponent(i).setx(system.getPhases()[0].getComponent(i).getx() / ytotal);
        }
        // Successive substitution needs fugacities only. No composition derivatives enter the update.
        system.init(cubic ? 1 : 3);
        oldPres = system.getPressure();
        ktot = 0.0;
        compositionChange = 0.0;
        ytotal = 0.0;
        if (cubic) {
          for (int i = 0; i < system.getNumberOfComponents(); i++) {
            ComponentInterface liquid = system.getPhase(1).getComponent(i);
            ComponentInterface vapor = system.getPhase(0).getComponent(i);
            double k = vapor.getIonicCharge() != 0 || vapor.isIsIon() ? 1e-40
                : Math.exp(liquid.getLogFugacityCoefficient() - vapor.getLogFugacityCoefficient());
            if (!Double.isFinite(k) || k <= 0.0) {
              setSuperCritical(true);
              return;
            }
            if (vapor.getz() > 0.0 && !vapor.isIsIon()) {
              compositionChange = Math.max(compositionChange, Math.abs(k / vapor.getK() - 1.0));
            }
            vapor.setK(k);
            liquid.setK(k);
            double y = k * liquid.getx();
            vapor.setx(y);
            ytotal += y;
            ktot += Math.abs(k - 1.0);
          }
        } else {
          // Keep the established activity-coefficient and specialized-EOS iteration.
          double yold;
          for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
            int kIter = 0;
            int maxKIter = 100;
            do {
              yold = system.getPhases()[0].getComponent(i).getx();
              if (!Double.isNaN(Math.exp(Math.log(system.getPhases()[1].getComponent(i).getFugacityCoefficient())
                  - Math.log(system.getPhases()[0].getComponent(i).getFugacityCoefficient())))) {
                if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
                    || system.getPhase(0).getComponent(i).isIsIon()) {
                  system.getPhases()[0].getComponent(i).setK(1e-40);
                } else {
                  system.getPhases()[0].getComponent(i)
                      .setK(Math.exp(Math.log(system.getPhases()[1].getComponent(i).getFugacityCoefficient())
                          - Math.log(system.getPhases()[0].getComponent(i).getFugacityCoefficient())));
                }
              }
              system.getPhases()[1].getComponent(i).setK(system.getPhases()[0].getComponent(i).getK());
              system.getPhases()[0].getComponent(i)
                  .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getx());
              // logger.info("y err " +
              // Math.abs(system.getPhases()[0].getComponent(i).getx()-yold));
              kIter++;
            } while (Math.abs(system.getPhases()[0].getComponent(i).getx() - yold) / yold > 1e-8 && kIter < maxKIter);
            ktot += Math.abs(system.getPhases()[1].getComponent(i).getK() - 1.0);
          }
          for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
            if (!Double.isNaN(system.getPhases()[0].getComponent(i).getK())) {
              system.getPhases()[0].getComponent(i)
                  .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getx());
            } else {
              system.init(0);
              logger.error("k err. : nan");
            }
          }

          ytotal = 0.0;
          for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
            ytotal += system.getPhases()[0].getComponent(i).getx();
          }
        }

        if (ytotal > 1.5) {
          ytotal = 1.5;
        }
        if (ytotal < 0.5) {
          ytotal = 0.5;
        }
        // Add dampening to improve convergence, especially near critical point
        double dampingFactor = 0.7;
        double newPressure = system.getPressure() * (1.0 - dampingFactor + dampingFactor * ytotal);
        // Once the vapor sum and its composition are close, accelerate the scalar pressure correction.
        if (cubic && compositionChange < 0.05 && Math.abs(ytotal - 1.0) < 0.05) {
          double slope = (ytotal - previousSum) / (oldPres - previousPressure);
          double step = (1.0 - ytotal) / slope;
          if (slope < 0.0 && Math.abs(step) < 0.1 * oldPres) {
            newPressure = oldPres + step;
          }
        }
        previousPressure = oldPres;
        previousSum = ytotal;
        system.setPressure(newPressure);
        // + 0.5*(ytotal*system.getPressure()-system.getPressure()));
        if (system.getPressure() < 0) {
          system.setPressure(oldChemPres / 2.0);
          continue chemLoop;
        }
        if (system.getPressure() > 5 * oldChemPres) {
          system.setPressure(oldChemPres * 5);
          continue chemLoop;
        }
        // logger.info("iter in bub calc " + iterations + " pres " +
        // system.getPressure()+ " ytot " + ytotal + " chem iter " + chemIter);
      } while (((((Math.abs(ytotal - 1.0)) > 1e-7) || Math.abs(oldPres - system.getPressure()) / oldPres > 1e-6
          || compositionChange > 1e-8) && (iterations < maxNumberOfIterations)) || iterations < 5);

      if (cubic && iterations < maxNumberOfIterations || startK != null) {
        // More rounds do not help a start from a two-phase state. The search returns with a closer one instead.
        break;
      }
      if (system.isChemicalSystem()) { // && (iterations%3)==0 && iterations<50){
        chemSolved = system.getChemicalReactionOperations().solveChemEq(1, 1);
        system.setBeta(1, 1.0 - 1e-10);
        system.setBeta(0, 1e-10);
      }
      // logger.info("iter in bub calc " + iterations + " pres " +
      // system.getPressure()+ " chem iter " + chemIter);
    } while ((Math.abs(oldChemPres - system.getPressure()) / oldChemPres > 1e-6 || chemIter < 2 || !chemSolved
        || compositionChange > 1e-8) && chemIter < 20);
    // if(system.getPressure()>300) system.setPressure(300.0);
    // logger.info("iter in bub calc " + iterations + " pres " +
    // system.getPressure()+ " chem iter " + chemIter);
    // logger.info("iter " + iterations + " XTOT " +ytotal + " ktot " +ktot);
    system.init(1);
    if (!Double.isFinite(ytotal) || Math.abs(ytotal - 1.0) > 1e-4 || !(compositionChange <= 1e-7)
        || ktot < 1e-3 && system.getPhase(0).getNumberOfComponents() > 1 || isDriftingToEqualPhases(ktot)) {
      logger.info("ytot " + Math.abs(ytotal - 1.0));
      setSuperCritical(true);
    }
    if (isSuperCritical() && allowRestart && ktot < 1e-3 && system.getNumberOfComponents() > 1
        && !system.isChemicalSystem()) {
      // Start below the estimated bubble pressure to retain distinct vapor and liquid roots.
      double guess = WilsonSaturationEstimate.bubblePressure(system);
      if (Double.isFinite(guess) && guess > 0.0) {
        system.setPressure(0.5 * guess);
        solve(false, null);
        // Half the estimate can be below the two-root interval near a critical point.
        if (cubic && isSuperCritical()) {
          system.setPressure(guess);
          solve(false, null);
        }
      }
    }
  }

  /**
   * Detect an iteration that stopped on its way to two equal phases.
   *
   * <p>
   * The pressure stands still when all K-values approach one, so the vapor sum looks converged at any pressure. The
   * component fugacities are then not yet equal, which a real solution this close to the critical point has.
   * </p>
   *
   * @param ktot sum of the distances of the K-values from one
   * @return true for nearly equal phases that are not in equilibrium
   */
  private boolean isDriftingToEqualPhases(double ktot) {
    if (ktot > NEARLY_EQUAL_PHASES || system.getPhase(0).getNumberOfComponents() == 1 || system.isChemicalSystem()) {
      return false;
    }
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface vapor = system.getPhase(0).getComponent(i);
      ComponentInterface liquid = system.getPhase(1).getComponent(i);
      double equilibriumK = Math.exp(liquid.getLogFugacityCoefficient() - vapor.getLogFugacityCoefficient());
      if (vapor.getz() > 0.0 && !vapor.isIsIon() && !(Math.abs(equilibriumK / vapor.getK() - 1.0) < 1.0e-6)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Finds the saturation pressure of a pure component with a general equation of state.
   *
   * <p>
   * The substitution used for mixtures cannot be used here: where the model has only one density root, both phases are
   * equal, K is one and any starting pressure looks converged.
   * </p>
   */
  private void solvePureComponent() {
    system.init(0);
    system.setNumberOfPhases(2);
    system.setBeta(1, 1.0 - 1e-10);
    system.setBeta(0, 1e-10);
    for (int phase = 0; phase < 2; phase++) {
      system.getPhase(phase).getComponent(0).setx(1.0);
      system.getPhase(phase).getComponent(0).setK(1.0);
    }
    if (!new PureSaturationPressureSolver(system).solve()) {
      logger.info("no pressure with separate vapor and liquid roots at {} K", system.getTemperature());
      setSuperCritical(true);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}
