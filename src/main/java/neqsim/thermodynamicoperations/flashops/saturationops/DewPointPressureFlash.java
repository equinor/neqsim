package neqsim.thermodynamicoperations.flashops.saturationops;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * dewPointPressureFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class DewPointPressureFlash extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for dewPointPressureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public DewPointPressureFlash(SystemInterface system) {
    super(system);
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    run(true);
  }

  /**
   * Solve the dew pressure, allowing one restart from a Wilson estimate on a trivial cubic root.
   *
   * @param allowRestart whether a restart is still available
   */
  private void run(boolean allowRestart) {
    setSuperCritical(false);
    if (system.getPhase(0).getNumberOfComponents() == 1) {
      ComponentInterface comp = system.getPhase(0).getComponent(0);
      if (system.getTemperature() >= comp.getTC()) {
        // throw new IllegalStateException("System is supercritical");
      }
      // For single-component systems, dew point pressure equals bubble point pressure,
      // so we reuse the bubble point calculation to find the saturation pressure.
      BubblePointPressureFlash bubble = new BubblePointPressureFlash(system);
      bubble.run();
      setSuperCritical(bubble.isSuperCritical());
      // BubblePointPressureFlash sets phase fractions for bubble point (nearly all
      // liquid). For dew point, we need nearly all gas, so invert the phase fractions.
      system.setBeta(0, 1.0 - 1e-10);
      system.setBeta(1, 1e-10);
      return;
    }

    int iterations = 0;
    int maxNumberOfIterations = 5000;
    double xtotal = 1;
    // System.out.println("starting");
    system.init(0);
    system.setBeta(0, 1.0 - 1e-10);
    system.setBeta(1, 1e-10);
    system.setNumberOfPhases(2);
    double oldPres = 0;
    if (system.isChemicalSystem()) {
      system.getChemicalReactionOperations().solveChemEq(0);
      system.getChemicalReactionOperations().solveChemEq(1);
    }

    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      system.getPhases()[0].getComponent(i).setx(system.getPhases()[0].getComponent(i).getz());
      if (system.getPhases()[0].getComponent(i).getIonicCharge() != 0) {
        system.getPhases()[0].getComponent(i).setx(1e-40);
      } else {
        system.getPhases()[1].getComponent(i)
            .setx(1.0 / system.getPhases()[0].getComponent(i).getK() * system.getPhases()[1].getComponent(i).getz());
      }
    }
    // system.setPressure(system.getPhases()[0].getAntoineVaporPressure(system.getTemperature()));
    xtotal = 0.0;
    for (int i = 0; i < system.getPhases()[1].getNumberOfComponents(); i++) {
      xtotal += system.getPhases()[1].getComponent(i).getx();
    }
    double ktot = 0.0;
    double compositionChange;
    boolean cubic = !system.isChemicalSystem() && (system.getPhase(0).getClass() == neqsim.thermo.phase.PhasePrEos.class
        || system.getPhase(0).getClass() == neqsim.thermo.phase.PhaseSrkEos.class);
    do {
      iterations++;
      if (!(xtotal > 0.0) || !Double.isFinite(xtotal)) {
        setSuperCritical(true);
        return;
      }
      system.getPhase(1).normalize();
      system.init(1);
      ktot = 0.0;
      xtotal = 0.0;
      compositionChange = 0.0;
      oldPres = system.getPressure();
      for (int i = 0; i < system.getNumberOfComponents(); i++) {
        ComponentInterface vapor = system.getPhase(0).getComponent(i);
        ComponentInterface liquid = system.getPhase(1).getComponent(i);
        double k = vapor.getIonicCharge() != 0 || vapor.isIsIon() ? 1e-40
            : Math.exp(liquid.getLogFugacityCoefficient() - vapor.getLogFugacityCoefficient());
        if (vapor.getz() > 0.0 && !vapor.isIsIon()) {
          compositionChange = Math.max(compositionChange, Math.abs(k / vapor.getK() - 1.0));
        }
        vapor.setK(k);
        liquid.setK(k);
        liquid.setx(liquid.getz() / k);
        xtotal += liquid.getx();
        ktot += Math.abs(k - 1.0);
      }
      if (!Double.isFinite(xtotal) || xtotal <= 0.0) {
        setSuperCritical(true);
        return;
      }
      // Keep the conservative approach to the selected branch. Near closure the full substitution
      // step avoids repeatedly evaluating the EOS for a tenth of an already-small pressure change.
      double damping = cubic && Math.abs(xtotal - 1.0) < 0.1 && compositionChange < 0.1 ? 1.0 : 0.1;
      double pressure = oldPres + damping * (oldPres / xtotal - oldPres);
      if (!Double.isFinite(pressure) || pressure <= 0.0) {
        setSuperCritical(true);
        return;
      }
      system.setPressure(pressure);
      // System.out.println("iter " + iterations + " pressure "
      // +system.getPressure());
    } while (((Math.abs(xtotal - 1.0) > 1e-10) || Math.abs(oldPres - system.getPressure()) / oldPres > 1e-9
        || compositionChange > 1e-8) && (iterations < maxNumberOfIterations));
    // System.out.println("iter " + iterations + " XTOT " +xtotal + " k "
    // +system.getPhases()[1].getComponent(0).getK());
    if (Math.abs(xtotal - 1.0) >= 1e-8 || !(compositionChange <= 1e-7) || !Double.isFinite(ktot)
        || ktot < 1e-3 && system.getPhase(0).getNumberOfComponents() > 1) {
      setSuperCritical(true);
    }
    if (allowRestart && cubic && isSuperCritical() && ktot < 1e-3) {
      double guess = WilsonSaturationEstimate.dewPressure(system);
      if (Double.isFinite(guess) && guess > 0.0) {
        system.setPressure(guess);
        run(false);
        return;
      }
    }
    if (!isSuperCritical()) {
      system.getPhase(1).normalize();
      system.init(1);
    }
  }
}
