package neqsim.thermodynamicoperations.flashops.saturationops;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * dewPointTemperatureFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class DewPointTemperatureFlash extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Whether the answer for a mixture is checked with TP flashes. */
  private final boolean checkPhases;

  /**
   * Constructor for dewPointTemperatureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public DewPointTemperatureFlash(SystemInterface system) {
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
  public DewPointTemperatureFlash(SystemInterface system, boolean checkPhases) {
    super(system);
    this.checkPhases = checkPhases;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    if (checkPhases && SaturationTemperatureVerifier.appliesTo(system)) {
      SaturationTemperatureVerifier verifier = new SaturationTemperatureVerifier(system, false);
      setSuperCritical(!verifier.solve(system, () -> {
        run(false);
        return !isSuperCritical();
      }));
    } else {
      run(true);
    }
  }

  /**
   * Solve with bounded restarts after a trivial mixture root.
   *
   * @param allowRestart whether to retry from a Wilson estimate
   */
  private void run(boolean allowRestart) {
    setSuperCritical(false);
    if (system.getPhase(0).getNumberOfComponents() == 1) {
      if (system.getPressure() >= system.getPhase(0).getComponent(0).getPC()) {
        throw new IllegalStateException("System is supercritical");
      }
      // For single-component systems, dew point temperature equals bubble point
      // temperature, so we reuse the bubble point calculation to find the saturation
      // temperature.
      BubblePointTemperatureNoDer bubble = new BubblePointTemperatureNoDer(system);
      bubble.run();
      setSuperCritical(bubble.isSuperCritical());
      // BubblePointTemperatureNoDer sets phase fractions for bubble point (nearly all
      // liquid). For dew point, we need nearly all gas, so invert the phase fractions.
      system.setBeta(0, 1.0 - 1e-10);
      system.setBeta(1, 1e-10);
      return;
    }

    int iterations = 0;
    int maxNumberOfIterations = 1000;
    double xold = 0;
    double xtotal = 1;
    // System.out.println("starting");
    system.init(0);
    system.setBeta(0, 1.0 - 1e-15);
    system.setBeta(1, 1e-15);
    system.init(1);
    system.setNumberOfPhases(2);

    double oldTemp = 0;
    if (system.isChemicalSystem()) {
      system.getChemicalReactionOperations().solveChemEq(0);
      system.getChemicalReactionOperations().solveChemEq(1);
    }

    boolean aqueousSeed = hasSignificantWater(system);
    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      system.getPhases()[0].getComponent(i).setx(system.getPhases()[0].getComponent(i).getz());
      if (system.getPhases()[0].getComponent(i).getIonicCharge() != 0) {
        system.getPhases()[0].getComponent(i).setx(1e-40);
      } else {
        if (aqueousSeed && system.getPhases()[1].getComponent(i).getName().equals("water")) {
          system.getPhases()[1].getComponent(i).setx(1.0);
        } else if (aqueousSeed) {
          system.getPhases()[1].getComponent(i).setx(1.0e-10);
        } else {
          system.getPhases()[1].getComponent(i)
              .setx(1.0 / system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getz());
        }
      }
    }
    // system.setPressure(system.getPhases()[0].getAntoineVaporPressure(system.getTemperature()));
    xtotal = 0.0;
    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      xtotal += system.getPhases()[1].getComponent(i).getx();
    }
    double ktot = 0.0;
    double oldTemperature = 0.0;
    double fold = 0;
    do {
      for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
        system.getPhases()[1].getComponent(i).setx(system.getPhases()[1].getComponent(i).getx() / xtotal);
      }
      system.init(1);
      oldTemp = system.getTemperature();
      iterations++;
      ktot = 0.0;
      for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
        do {
          xold = system.getPhases()[1].getComponent(i).getx();
          if (system.getPhase(0).getComponent(i).getIonicCharge() != 0
              || system.getPhase(0).getComponent(i).isIsIon()) {
            system.getPhases()[0].getComponent(i).setK(1e-40);
          } else {
            system.getPhases()[0].getComponent(i)
                .setK(Math.exp(system.getPhases()[1].getComponent(i).getLogFugacityCoefficient()
                    - system.getPhases()[0].getComponent(i).getLogFugacityCoefficient()));
          }
          system.getPhases()[1].getComponent(i).setK(system.getPhases()[0].getComponent(i).getK());
          system.getPhases()[1].getComponent(i)
              .setx(1.0 / system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getz());
        } while (Math.abs(system.getPhases()[1].getComponent(i).getx() - xold) > 1e-6);
        ktot += Math.abs(system.getPhases()[1].getComponent(i).getK() - 1.0);
      }
      xtotal = 0.0;
      for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
        xtotal += system.getPhases()[1].getComponent(i).getx();
      }

      double f = xtotal - 1.0;
      double dfdT = (f - fold) / (system.getTemperature() - oldTemperature);
      fold = f;

      // System.out.println("x" + xtotal);
      // if(xtotal>1.2) xtotal=1.2;
      // if(xtotal<0.8) xtotal=0.8;
      oldTemperature = system.getTemperature();
      if (iterations < 3) {
        system.setTemperature(system.getTemperature()
            + iterations / (iterations + 100.0) * (xtotal * system.getTemperature() - system.getTemperature()));
      } else {
        system.setTemperature(system.getTemperature() - iterations / (iterations + 10.0) * f / dfdT);
      }
      // System.out.println("temperature " + system.getTemperature());
      // for (int i=0;i<system.getPhases()[1].getNumberOfComponents();i++){
      // system.getPhases()[1].getComponent(i).setx(system.getPhases()[1].getComponent(i).getx()+0.05*(1.0/system.getPhases()[0].getComponent(i).getK()*system.getPhases()[0].getComponent(i).getx()-system.getPhases()[1].getComponent(i).getx()));
      // }
    } while (((Math.abs(xtotal - 1.0) > 1e-10) || Math.abs(oldTemp - system.getTemperature()) / oldTemp > 1e-8)
        && (iterations < maxNumberOfIterations));
    if (Math.abs(xtotal - 1.0) > 1e-5
        || system.getPhase(0).getNumberOfComponents() > 1 && isTrivialSolution(system, ktot)) {
      setSuperCritical(true);
    }
    if (ktot < 1.0e-3 && system.getPhase(0).getNumberOfComponents() == 1) {
      ComponentInterface comp = system.getPhase(0).getComponent(0);
      if (system.getPressure() >= comp.getPC() || system.getTemperature() >= comp.getTC()) {
        setSuperCritical(true);
      }
    }
    if (isSuperCritical() && allowRestart && !system.isChemicalSystem() && !hasSignificantWater(system)) {
      double guess = WilsonSaturationEstimate.temperature(system, false);
      if (Double.isFinite(guess) && guess > 0.0) {
        // Wilson can overestimate dense-gas dew temperatures. Try a small, bounded
        // range below it; each attempt must pass the full EOS equilibrium checks.
        for (double factor : new double[] {1.0, 0.95, 0.9}) {
          system.setTemperature(factor * guess);
          run(false);
          if (!isSuperCritical() && Double.isFinite(system.getTemperature()) && system.getTemperature() > 0.0) {
            break;
          }
        }
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}
