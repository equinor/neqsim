package neqsim.thermodynamicoperations.flashops.saturationops;

import neqsim.thermo.system.SystemInterface;

/**
 * HCdewPointPressureFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class HCdewPointPressureFlash extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for HCdewPointPressureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public HCdewPointPressureFlash(SystemInterface system) {
    super(system);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a non-SAFT pure component is at or above its critical temperature
   */
  @Override
  public void run() {
    if (system.getPhase(0).getNumberOfComponents() == 1
        && system.getTemperature() >= system.getPhase(0).getComponent(0).getTC()
        && (system.getModelName() == null || !system.getModelName().contains("SAFT"))) {
      throw new IllegalStateException(
          "No pure-component saturation pressure exists at or above the critical temperature");
    }
    double initialPressure = system.getPressure();
    DewPointPressureFlash dew = new DewPointPressureFlash(system);
    dew.run();
    if (dew.isSuperCritical() && system.getNumberOfComponents() > 1 && !system.isChemicalSystem()) {
      double estimate = WilsonSaturationEstimate.dewPressure(system);
      if (Double.isFinite(estimate) && estimate > 0.0) {
        system.setPressure(estimate);
        dew.run();
      }
    }
    setSuperCritical(dew.isSuperCritical());
    if (isSuperCritical()) {
      system.setPressure(initialPressure);
      system.init(0);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}
