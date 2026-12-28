package neqsim.pvtsimulation.simulation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * SaturationPressure class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class SaturationPressure extends BasePVTsimulation {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(SaturationPressure.class);

  /**
   * Constructor for SaturationPressure.
   *
   * @param tempSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SaturationPressure(SystemInterface tempSystem) {
    super(tempSystem);
  }

  /**
   * Finds the uppermost saturation pressure at the configured temperature.
   *
   * <p>
   * The returned value alone does not show a failed search: without a phase boundary it is the search limit, 1000 bara,
   * which keeps parameter fitting numerically defined. Check {@link #isSaturationPointFound()} before using it.
   * </p>
   *
   * @return saturation pressure in bara, or 1000 bara when no boundary exists between 1 and 1000 bara
   */
  public double calcSaturationPressure() {
    if (!Double.isNaN(temperature)) {
      getThermoSystem().setTemperature(temperature, temperatureUnit);
    }

    boolean isMultiPhaseCheckChanged = false;
    if (!getThermoSystem().doMultiPhaseCheck()) {
      isMultiPhaseCheckChanged = true;
      getThermoSystem().setMultiPhaseCheck(true);
    }

    try {
      SaturationPressureSearch search = new SaturationPressureSearch(getThermoSystem(), thermoOps::TPflashForModel);
      boolean found = search.findUppermost();
      saturationPointType = search.getType();
      if (!found) {
        logger.warn("No saturation pressure between 1 and 1000 bara at {} K; 1000 bara is only the search limit",
            getThermoSystem().getTemperature());
        getThermoSystem().setPressure(SaturationPressureSearch.MAXIMUM_PRESSURE_BARA);
        thermoOps.TPflashForModel();
      }
      return getThermoSystem().getPressure();
    } finally {
      if (isMultiPhaseCheckChanged) {
        getThermoSystem().setMultiPhaseCheck(false);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    super.run();
    saturationPressure = calcSaturationPressure();
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    // SystemInterface tempSystem = new SystemSrkCPAstatoil(273.15 + 120, 100.0);
    SystemInterface tempSystem = new SystemSrkEos(273.15 + 120, 100.0);
    tempSystem.addComponent("nitrogen", 0.34);
    tempSystem.addComponent("CO2", 3.59);
    tempSystem.addComponent("methane", 67.42);
    tempSystem.addComponent("ethane", 9.02);
    tempSystem.addComponent("propane", 4.31);
    tempSystem.addComponent("i-butane", 0.93);
    tempSystem.addComponent("n-butane", 1.71);
    tempSystem.addComponent("i-pentane", 0.74);
    tempSystem.addComponent("n-pentane", 0.85);
    tempSystem.addComponent("n-hexane", 1.38);
    tempSystem.addTBPfraction("C7", 1.5, 109.00 / 1000.0, 0.6912);
    tempSystem.addTBPfraction("C8", 1.69, 120.20 / 1000.0, 0.7255);
    tempSystem.addTBPfraction("C9", 1.14, 129.5 / 1000.0, 0.7454);
    tempSystem.addTBPfraction("C10", 0.8, 135.3 / 1000.0, 0.7864);
    tempSystem.addPlusFraction("C11", 4.58, 256.2 / 1000.0, 0.8398);
    tempSystem.getCharacterization().characterisePlusFraction();
    tempSystem.createDatabase(true);
    tempSystem.setMixingRule(9); // "HV", "UNIFAC_UMRPRU");
    tempSystem.init(0);
    tempSystem.init(1);
    // tempSystem.saveFluid(928);

    SimulationInterface satPresSim = new SaturationPressure(tempSystem);
    satPresSim.run();
    // satPresSim.getThermoSystem().display();
    /*
     * double saturationPressure = 350.0; double saturationTemperature = 273.15 + 80;
     *
     * TuningInterface tuning = new TuneToSaturation(satPresSim); tuning.setSaturationConditions(saturationTemperature,
     * saturationPressure); tuning.run(); tuning.getSimulation().getThermoSystem().display();
     */
  }

  /** {@inheritDoc} */
  @Override
  public double getSaturationPressure() {
    return saturationPressure;
  }
}
