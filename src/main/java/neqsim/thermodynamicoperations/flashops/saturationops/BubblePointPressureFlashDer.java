package neqsim.thermodynamicoperations.flashops.saturationops;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * bubblePointPressureFlashDer class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class BubblePointPressureFlashDer extends ConstantDutyPressureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for bubblePointPressureFlashDer.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public BubblePointPressureFlashDer(SystemInterface system) {
    super(system);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a non-SAFT pure component is at or above its critical temperature
   */
  @Override
  public void run() {
    setSuperCritical(false);
    double initialPressure = system.getPressure();
    if (system.getNumberOfComponents() == 1 && (system.getPhase(0).getClass() == neqsim.thermo.phase.PhaseSrkEos.class
        || system.getPhase(0).getClass() == neqsim.thermo.phase.PhasePrEos.class)) {
      runBaseFlash(initialPressure);
      return;
    }
    if (system.getPhase(0).getNumberOfComponents() == 1
        && system.getTemperature() >= system.getPhase(0).getComponent(0).getTC()
        && (system.getModelName() == null || !system.getModelName().contains("SAFT"))) {
      throw new IllegalStateException(
          "No pure-component saturation pressure exists at or above the critical temperature");
    }
    if (system.getNumberOfComponents() == 1) {
      // Newton steps from the caller's pressure can end where the model has a single root and K is one.
      runBaseFlash(initialPressure);
      return;
    }
    int iterations = 0;
    int maxNumberOfIterations = 500;
    double ytotal = 1;
    double deriv = 0;
    boolean chemSolved = true;
    system.init(0);
    system.setNumberOfPhases(2);
    system.setBeta(1, 1.0 - 1e-10);
    system.setBeta(0, 1e-10);

    double oldPres = 0;
    double oldChemPres = 1;
    if (system.isChemicalSystem()) {
      // (1,1) changed to (1,0) by Neeraj. Also change at line 125
      system.getChemicalReactionOperations().solveChemEq(1, 0);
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

    double ktot = 0.0;
    // The vapor sum can reach unity before each component is in fugacity equilibrium.
    double compositionChange = 0.0;
    int chemIter = 0;

    do {
      chemIter++;
      oldChemPres = system.getPressure();
      iterations = 0;
      do {
        iterations++;
        for (int i = 0; i < system.getPhases()[0].getNumberOfComponents(); i++) {
          system.getPhases()[0].getComponent(i).setx(system.getPhases()[0].getComponent(i).getx() / ytotal);
        }
        system.init(1);
        oldPres = system.getPressure();
        ktot = 0.0;
        compositionChange = 0.0;
        ytotal = 0.0;
        deriv = 0.0;
        for (int i = 0; i < system.getNumberOfComponents(); i++) {
          ComponentInterface liquid = system.getPhase(1).getComponent(i);
          ComponentInterface vapor = system.getPhase(0).getComponent(i);
          double k = vapor.getIonicCharge() != 0 || vapor.isIsIon() ? 1e-40
              : Math.exp(liquid.getLogFugacityCoefficient() - vapor.getLogFugacityCoefficient());
          if (vapor.getz() > 0.0 && !vapor.isIsIon()) {
            compositionChange = Math.max(compositionChange, Math.abs(k / vapor.getK() - 1.0));
          }
          vapor.setK(k);
          liquid.setK(k);
          double y = k * liquid.getx();
          vapor.setx(y);
          ytotal += y;
          ktot += Math.abs(k - 1.0);
          deriv += y * (liquid.logfugcoefdP(system.getPhase(1)) - vapor.logfugcoefdP(system.getPhase(0)));
        }
        double pressure = oldPres - (ytotal - 1.0) / deriv;
        if (!Double.isFinite(pressure) || pressure <= 0.0 || pressure > 5.0 * oldPres) {
          runBaseFlash(initialPressure);
          return;
        }
        system.setPressure(pressure);
      } while (((((Math.abs(ytotal - 1.0)) > 1e-7) || Math.abs(oldPres - system.getPressure()) / oldPres > 1e-6
          || compositionChange > 1e-8) && (iterations < maxNumberOfIterations)) || iterations < 5);

      if (!system.isChemicalSystem() && iterations < maxNumberOfIterations) {
        break;
      }
      if (system.isChemicalSystem()) { // && (iterations%3)==0 && iterations<50){
        // Should also change -- Neeraj
        chemSolved = system.getChemicalReactionOperations().solveChemEq(1, 0);
        system.setBeta(1, 1.0 - 1e-10);
        system.setBeta(0, 1e-10);
      }
    } while ((Math.abs(oldChemPres - system.getPressure()) / oldChemPres > 1e-6 || chemIter < 2 || !chemSolved
        || compositionChange > 1e-8) && chemIter < 20);
    system.init(1);
    if (!Double.isFinite(ytotal) || Math.abs(ytotal - 1.0) > 1e-7 || !chemSolved || !(compositionChange <= 1e-7)
        || (ktot < 1e-3 && system.getNumberOfComponents() > 1)) {
      runBaseFlash(initialPressure);
    }
  }

  /**
   * Retry the bounded successive-substitution solver from the caller's pressure.
   *
   * @param initialPressure initial pressure in bara
   */
  private void runBaseFlash(double initialPressure) {
    system.setPressure(initialPressure);
    BubblePointPressureFlash bubble = new BubblePointPressureFlash(system);
    bubble.run();
    setSuperCritical(bubble.isSuperCritical() || !Double.isFinite(system.getPressure()) || system.getPressure() <= 0.0);
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}
