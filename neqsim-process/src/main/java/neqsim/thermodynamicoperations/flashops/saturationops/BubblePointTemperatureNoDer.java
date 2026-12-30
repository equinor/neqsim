package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * bubblePointTemperatureNoDer class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class BubblePointTemperatureNoDer extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(BubblePointTemperatureNoDer.class);
  /** Whether the answer for a mixture is checked with TP flashes. */
  private final boolean checkPhases;

  /**
   * Constructor for bubblePointTemperatureNoDer.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public BubblePointTemperatureNoDer(SystemInterface system) {
    this(system, true);
  }

  /**
   * Constructor that can switch off the check of the answer with TP flashes.
   *
   * <p>
   * Without the check the answer can be a point where the fluid is not stable, for example a bubble point of an oil
   * that splits into two liquids. A phase envelope trace may start from such a point. Do not use it as a result.
   * </p>
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param checkPhases false to accept every solution with equal fugacities and two different phases
   */
  public BubblePointTemperatureNoDer(SystemInterface system, boolean checkPhases) {
    super(system);
    this.checkPhases = checkPhases;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a non-SAFT pure component is at or above its critical pressure
   */
  @Override
  public void run() {
    if (checkPhases && SaturationTemperatureVerifier.appliesTo(system)) {
      SaturationTemperatureVerifier verifier = new SaturationTemperatureVerifier(system, true);
      setSuperCritical(!verifier.solve(system, () -> {
        run(false);
        return !isSuperCritical();
      }));
    } else {
      run(true);
    }
  }

  /**
   * Solve, with one bounded restart if the trial converges to a single root.
   *
   * @param allowRestart whether to retry from a Wilson bubble-temperature estimate
   */
  private void run(boolean allowRestart) {
    setSuperCritical(false);
    if (system.getPhase(0).getNumberOfComponents() == 1
        && system.getPressure() >= system.getPhase(0).getComponent(0).getPC()
        && (system.getModelName() == null || !system.getModelName().contains("SAFT"))) {
      throw new IllegalStateException(
          "No pure-component saturation temperature exists at or above the critical pressure");
    }

    int iterations = 0;
    int maxNumberOfIterations = 1000;
    double yold = 0;
    double ytotal = 1;
    system.init(0);
    system.setNumberOfPhases(2);
    system.setBeta(1, 1.0 - 1e-10);
    system.setBeta(0, 1e-10);
    if (system.getPhase(0).getNumberOfComponents() == 1
        && system.getPressure() < system.getPhase(0).getComponent(0).getPC()) {
      double tGuess = system.getPhase(0).getComponent(0).getAntoineVaporTemperature(system.getPressure());
      ComponentInterface comp = system.getPhase(0).getComponent(0);
      if (!allowRestart || !Double.isFinite(tGuess) || tGuess < comp.getTriplePointTemperature()
          || tGuess >= comp.getTC()) {
        tGuess = comp.getTC()
            / (1.0 - Math.log(system.getPressure() / comp.getPC()) / (5.373 * (1.0 + comp.getAcentricFactor())));
      }
      system.setTemperature(tGuess);
    }

    if (system.isChemicalSystem()) {
      system.getChemicalReactionOperations().solveChemEq(0);
      system.getChemicalReactionOperations().solveChemEq(1);
    }

    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      system.getPhases()[1].getComponent(i).setx(system.getPhases()[0].getComponent(i).getz());
      if (system.getPhases()[0].getComponent(i).getIonicCharge() != 0) {
        system.getPhases()[0].getComponent(i).setx(1e-40);
      } else {
        system.getPhases()[0].getComponent(i)
            .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getz());
      }
    }
    ytotal = 0.0;
    for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
      ytotal += system.getPhases()[0].getComponent(i).getx();
    }
    double oldTemp = 10.0;

    double ktot = 0.0;
    // Preserve the pure-fluid temperature iteration used by the PS flash at saturation.
    boolean mixture = system.getPhase(0).getNumberOfComponents() > 1;
    do {
      iterations++;
      for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
        system.getPhases()[0].getComponent(i).setx(system.getPhases()[0].getComponent(i).getx() / ytotal);
      }
      if (system.isChemicalSystem() && (iterations % 2) == 0) {
        system.getChemicalReactionOperations().solveChemEq(1);
      }
      system.init(1);
      oldTemp = system.getTemperature();
      ktot = 0.0;
      for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
        do {
          yold = system.getPhases()[0].getComponent(i).getx();
          if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
              || system.getPhase(0).getComponent(i).isIsIon()) {
            system.getPhases()[0].getComponent(i).setK(1e-40);
          } else {
            system.getPhases()[0].getComponent(i)
                .setK(Math.exp(Math.log(system.getPhases()[1].getComponent(i).getFugacityCoefficient())
                    - Math.log(system.getPhases()[0].getComponent(i).getFugacityCoefficient())));
          }
          system.getPhases()[1].getComponent(i).setK(system.getPhases()[0].getComponent(i).getK());
          system.getPhases()[0].getComponent(i)
              .setx(system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getz());
          // logger.info("y err " +
          // Math.abs(system.getPhases()[0].getComponent(i).getx()-yold));
        } while (Math.abs(system.getPhases()[0].getComponent(i).getx() - yold) > 1e-4);

        ktot += Math.abs(system.getPhases()[1].getComponent(i).getK() - 1.0);
      }
      ytotal = 0.0;
      for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
        ytotal += system.getPhases()[0].getComponent(i).getx();
      }
      if (ytotal > 1.2) {
        ytotal = 1.2;
      }
      if (ytotal < 0.8) {
        ytotal = 0.8;
      }
      // logger.info("y tot " + ytotal);

      // system.setTemperature(system.getTemperature() +
      // 0.05*(1.0/ytotal*system.getTemperature()-system.getTemperature()));
      system.setTemperature(system.getTemperature() + 0.1 * system.getTemperature() * (1.0 - ytotal));
      // for (int i=0;i<system.getPhases()[1].getNumberOfComponents();i++){
      // system.getPhases()[0].getComponent(i).setx(system.getPhases()[0].getComponent(i).getx()
      // + 0.5 *
      // (system.getPhases()[0].getComponent(i).getK()*system.getPhases()[1].getComponent(i).getx()
      // * 1.0 / ytotal-system.getPhases()[0].getComponent(i).getx()));
      // }
      // logger.info("temperature " + system.getTemperature());
    } while ((((mixture ? Math.abs(ytotal - 1.0) : Math.abs(ytotal) - 1.0) > 1e-9)
        || Math.abs(oldTemp - system.getTemperature()) / oldTemp > 1e-8) && (iterations < maxNumberOfIterations));
    // logger.info("iter " + iterations + " ktot " + ktot);
    boolean trivial = system.getPhase(0).getNumberOfComponents() > 1 && isTrivialSolution(system, ktot);
    if (Math.abs(ytotal - 1.0) >= 1e-5 || trivial) {
      setSuperCritical(true);
    }
    if (system.getPhase(0).getNumberOfComponents() == 1) {
      ComponentInterface comp = system.getPhase(0).getComponent(0);
      if (system.getPressure() >= comp.getPC() || system.getTemperature() >= comp.getTC()) {
        setSuperCritical(true);
      }
    }
    if (!isSuperCritical() && system.getNumberOfComponents() == 1) {
      // The pure-component vapor composition is exactly its feed composition, including at the final temperature.
      for (int phaseIndex = 0; phaseIndex < 2; phaseIndex++) {
        ComponentInterface component = system.getPhase(phaseIndex).getComponent(0);
        component.setx(1.0);
        component.setK(1.0);
      }
      system.init(1);
      if (!hasPureEquilibrium()) {
        // A single EOS root gives K = 1 at any temperature. Retry once from Wilson instead of Antoine.
        if (allowRestart) {
          run(false);
          return;
        }
        setSuperCritical(true);
      }
    }
    if (isSuperCritical()) {
      if (allowRestart && trivial && !system.isChemicalSystem()) {
        double guess = WilsonSaturationEstimate.temperature(system, true);
        if (Double.isFinite(guess) && guess > 0.0) {
          system.setTemperature(guess);
          run(false);
        }
      }
    }
  }

  /**
   * Check both root separation and equilibrium at the temperature returned to the caller.
   *
   * @return true for distinct vapor and liquid roots with matching fugacities
   */
  private boolean hasPureEquilibrium() {
    double vapor = system.getPhase(0).getMolarVolume();
    double liquid = system.getPhase(1).getMolarVolume();
    double logRatio = Math.log(system.getPhase(0).getComponent(0).getFugacityCoefficient())
        - Math.log(system.getPhase(1).getComponent(0).getFugacityCoefficient());
    return Double.isFinite(vapor) && liquid > 0.0 && vapor > liquid * (1.0 + 1.0e-7) && Math.abs(logRatio) < 1.0e-6;
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}
