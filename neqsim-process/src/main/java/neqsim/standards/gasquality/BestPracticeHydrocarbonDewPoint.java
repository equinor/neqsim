package neqsim.standards.gasquality;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * BestPracticeHydrocarbonDewPoint class.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class BestPracticeHydrocarbonDewPoint extends neqsim.standards.Standard {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(BestPracticeHydrocarbonDewPoint.class);

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Unit used to report the hydrocarbon dew-point temperature. */
  String dewPointTemperatureUnit = "C";

  /** Pressure unit associated with the sales-contract pressure. */
  String pressureUnit = "bar";

  /** Calculated hydrocarbon dew-point temperature in the reporting unit. */
  double dewPointTemperature = 273.0;

  /** Hydrocarbon dew-point temperature specification in the reporting unit. */
  double dewPointTemperatureSpec = -12.0;

  /** Pressure at which the dew point is evaluated, in bar. */
  double specPressure = 50.0;

  /** Initial temperature used for the dew-point flash, in K. */
  double initTemperature = 273.15 - 20.0;

  /** Thermodynamic system used for the hydrocarbon dew-point calculation. */
  SystemInterface thermoSystem;

  /** Flash operations helper for the calculation system. */
  ThermodynamicOperations thermoOps;

  /**
   * Constructor for BestPracticeHydrocarbonDewPoint.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public BestPracticeHydrocarbonDewPoint(SystemInterface thermoSystem) {
    super("StatoilBestPracticeHydrocarbonDewPoint", "hydrocarbon dew point calculation method");

    // System.out.println("setting model GERG water...");
    this.thermoSystem = new SystemSrkEos(initTemperature, specPressure);
    for (int i = 0; i < thermoSystem.getPhase(0).getNumberOfComponents(); i++) {
      if (!thermoSystem.getPhase(0).getComponent(i).getName().equals("water")) {
        this.thermoSystem.addComponent(thermoSystem.getPhase(0).getComponent(i).getName(),
            thermoSystem.getPhase(0).getComponent(i).getNumberOfmoles());
      }
    }

    this.thermoSystem.setMixingRule(2);
    thermoSystem.init(0);
    thermoSystem.init(1);

    this.thermoOps = new ThermodynamicOperations(this.thermoSystem);
  }

  /** {@inheritDoc} */
  @Override
  public void calculate() {
    this.thermoSystem.setTemperature(initTemperature);
    this.thermoSystem.setPressure(specPressure);
    try {
      this.thermoOps.dewPointTemperatureFlash();
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
    dewPointTemperature = this.thermoSystem.getTemperature() - 273.15;
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter, String returnUnit) {
    if (returnParameter.equals("hydrocarbondewpointTemperature")) {
      return dewPointTemperature;
    } else {
      return dewPointTemperature;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter) {
    if (returnParameter.equals("hydrocarbondewpointTemperature")) {
      return dewPointTemperature;
    }
    if (returnParameter.equals("pressure")) {
      return this.thermoSystem.getPressure();
    } else {
      return dewPointTemperature;
    }
  }

  /** {@inheritDoc} */
  @Override
  public String getUnit(String returnParameter) {
    if (returnParameter.equals("hydrocarbondewpointTemperature")) {
      return dewPointTemperatureUnit;
    }
    if (returnParameter.equals("pressureUnit")) {
      return this.pressureUnit;
    } else {
      return dewPointTemperatureUnit;
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean isOnSpec() {
    return dewPointTemperature < getSalesContract().getWaterDewPointTemperature();
  }
}
