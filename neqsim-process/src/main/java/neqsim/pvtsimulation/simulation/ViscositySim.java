package neqsim.pvtsimulation.simulation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardt;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * ViscositySim class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class ViscositySim extends BasePVTsimulation {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ViscositySim.class);

  double[] temperature = null;

  double[] pressure = null;
  private PvtTuningResult tuningResult = null;
  private double[] gasViscosity;
  private double[] oilViscosity;
  private double[] aqueousViscosity;
  private boolean[] gasPhaseAvailable;
  private boolean[] oilPhaseAvailable;
  private boolean[] aqueousPhaseAvailable;

  /**
   * Constructor for ViscositySim.
   *
   * @param tempSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public ViscositySim(SystemInterface tempSystem) {
    super(tempSystem);
    temperature = new double[1];
    pressure = new double[1];
    temperature[0] = tempSystem.getTemperature();
    pressure[0] = tempSystem.getPressure();
  }

  /**
   * setTemperaturesAndPressures.
   *
   * @param temperature an array of type double
   * @param pressure an array of type double
   */
  public void setTemperaturesAndPressures(double[] temperature, double[] pressure) {
    this.pressure = pressure;
    this.temperature = temperature;
    experimentalData = new double[temperature.length][1];
  }

  /**
   * Fits the oil viscosity to laboratory data and leaves the tuned model in the fluid.
   *
   * <p>
   * One parameter is fitted. With a PFCT viscosity model, which is the default, it is the third CSP correction factor,
   * and with LBC a common multiplier of the five coefficients. Only the oil viscosity changes. A later call of
   * {@code setMixingRule} or a new choice of viscosity model resets the parameter.
   * </p>
   *
   * <p>
   * Call {@link #setTemperaturesAndPressures(double[], double[])} first, and then {@code setExperimentalData} with one
   * row that holds the oil viscosity of each point in Pa s. Every point needs an oil phase. {@link #getTuningResult()}
   * gives the fitted parameter, and the deviation from the data before and after. A model that cannot be improved is
   * left as it was, and a warning is logged.
   * </p>
   *
   * <p>
   * The default model uses a fixed formula without the CSP factors for heavy or cold oil. Such an oil needs the PFCT or
   * LBC model, selected with {@code setViscosityModel}, and is otherwise refused.
   * </p>
   *
   * @throws IllegalArgumentException if the laboratory data do not fit the points, or are not finite and positive
   * @throws IllegalStateException if a point has no oil phase, or the model does not react to the parameter
   * @throws UnsupportedOperationException if the fluid uses a model without a parameter that can be fitted
   */
  public void runTuning() {
    tuningResult = null;
    OilPropertyTuner tuner = new OilPropertyTuner(getThermoSystem(), temperature, pressure, experimentalData,
        (fluid, point) -> {
          fluid.getPhase("oil").initPhysicalProperties();
          return fluid.getPhase("oil").getPhysicalProperties().getViscosity();
        });
    optimizer = new LevenbergMarquardt();
    optimizer.setMaxNumberOfIterations(20);
    tuningResult = tuner.tune(OilTuningParameter::forOilViscosity, optimizer, () -> {
      runCalc();
      return oilViscosity;
    });
  }

  /**
   * Returns the outcome of the last {@link #runTuning()}.
   *
   * @return fitted parameter and deviations, or null before tuning and after a tuning that failed
   */
  public PvtTuningResult getTuningResult() {
    return tuningResult;
  }

  /**
   * runCalc.
   */
  public void runCalc() {
    gasViscosity = new double[pressure.length];
    oilViscosity = new double[pressure.length];
    aqueousViscosity = new double[pressure.length];
    gasPhaseAvailable = new boolean[pressure.length];
    oilPhaseAvailable = new boolean[pressure.length];
    aqueousPhaseAvailable = new boolean[pressure.length];

    for (int i = 0; i < pressure.length; i++) {
      // thermoOps.setSystem(getThermoSystem());
      getThermoSystem().setPressure(pressure[i]);
      getThermoSystem().setTemperature(temperature[i]);
      thermoOps.TPflash();
      getThermoSystem().initPhysicalProperties();

      gasPhaseAvailable[i] = getThermoSystem().hasPhaseType("gas");
      oilPhaseAvailable[i] = getThermoSystem().hasPhaseType("oil");
      aqueousPhaseAvailable[i] = getThermoSystem().hasPhaseType("aqueous");
      if (gasPhaseAvailable[i]) {
        gasViscosity[i] = getThermoSystem().getPhase("gas").getPhysicalProperties().getViscosity();
      }
      if (oilPhaseAvailable[i]) {
        oilViscosity[i] = getThermoSystem().getPhase("oil").getPhysicalProperties().getViscosity();
      }
      if (aqueousPhaseAvailable[i]) {
        aqueousViscosity[i] = getThermoSystem().getPhase("aqueous").getPhysicalProperties().getViscosity();
      }
    }
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @SuppressWarnings("unused")
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface tempSystem = new SystemSrkEos(298.0, 10.0);
    // tempSystem.addComponent("n-heptane", 6.78);

    // tempSystem.addComponent("methane", 6.78);
    tempSystem.addComponent("n-heptane", 6.78);
    // tempSystem.addTBPfraction("C19", 10.13, 270.0 / 1000.0, 0.814);
    tempSystem.addPlusFraction("C20", 10.62, 100.0 / 1000.0, 0.73);

    // tempSystem.getCharacterization().characterisePlusFraction();
    // tempSystem.getWaxModel().addTBPWax();
    tempSystem.createDatabase(true);
    tempSystem.setMixingRule(2);
    // tempSystem.addSolidComplexPhase("wax");
    // tempSystem.setMultiphaseWaxCheck(true);
    // tempSystem.setMultiPhaseCheck(true);
    tempSystem.init(0);
    tempSystem.init(1);

    ViscositySim sepSim = new ViscositySim(tempSystem);
    double[] temps = {300.15, 293.15, 283.15, 273.15, 264.15};
    double[] pres = {5, 5, 5, 5.0, 5.0};
    sepSim.setTemperaturesAndPressures(temps, pres);
    sepSim.runCalc();

    double[][] expData = {{2e-4, 3e-4, 4e-4, 5e-4, 6e-4},};
    sepSim.setExperimentalData(expData);
    // sepSim.runTuning();
    sepSim.runCalc();
    double a = sepSim.getGasViscosity()[0];
    double a2 = sepSim.getOilViscosity()[0];
    // sepSim.getThermoSystem().display();
    // sepSim.tuneModel(exptemperatures, exppressures, expwaxFrations);
  }

  /**
   * Getter for the field <code>gasViscosity</code>.
   *
   * @return the gasViscosity
   */
  public double[] getGasViscosity() {
    return gasViscosity;
  }

  /**
   * Getter for the field <code>oilViscosity</code>.
   *
   * @return the oilViscosity
   */
  public double[] getOilViscosity() {
    return oilViscosity;
  }

  /**
   * Getter for the field <code>aqueousViscosity</code>.
   *
   * @return the aqueousViscosity
   */
  public double[] getAqueousViscosity() {
    return aqueousViscosity;
  }

  /**
   * Get gas-phase presence from each flashed state in the last calculation.
   *
   * @return presence flags aligned with the viscosity arrays, or null before calculation
   */
  public boolean[] getGasPhaseAvailable() {
    return gasPhaseAvailable;
  }

  /**
   * Get oil-phase presence from each flashed state in the last calculation.
   *
   * @return presence flags aligned with the viscosity arrays, or null before calculation
   */
  public boolean[] getOilPhaseAvailable() {
    return oilPhaseAvailable;
  }

  /**
   * Get aqueous-phase presence from each flashed state in the last calculation.
   *
   * @return presence flags aligned with the viscosity arrays, or null before calculation
   */
  public boolean[] getAqueousPhaseAvailable() {
    return aqueousPhaseAvailable;
  }
}
