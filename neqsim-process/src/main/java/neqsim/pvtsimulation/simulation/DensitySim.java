package neqsim.pvtsimulation.simulation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardt;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * DensitySim class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class DensitySim extends BasePVTsimulation {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(DensitySim.class);

  /** Temperatures of the density-simulation conditions in kelvin. */
  double[] temperature = null;

  /** Pressures of the density-simulation conditions in bara. */
  double[] pressure = null;
  /** Optional fitted PVT tuning parameters. */
  private PvtTuningResult tuningResult = null;
  /** Wax fractions corresponding to the simulation conditions. */
  private double[] waxFraction = null;
  /** Gas densities at the simulation conditions. */
  private double[] gasDensity;
  /** Oil densities at the simulation conditions. */
  private double[] oilDensity;
  /** Aqueous-phase densities at the simulation conditions. */
  private double[] aqueousDensity;

  /**
   * Constructor for DensitySim.
   *
   * @param tempSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public DensitySim(SystemInterface tempSystem) {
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
   * Fits the oil density to laboratory data and leaves the tuned model in the fluid.
   *
   * <p>
   * One parameter is fitted: a volume shift that is added to all hydrocarbons, as a fraction of their covolume. It does
   * not move the phase equilibrium. The gas density changes a little, because the gas holds the same hydrocarbons.
   * </p>
   *
   * <p>
   * Call {@link #setTemperaturesAndPressures(double[], double[])} first, and then {@code setExperimentalData} with one
   * row that holds the oil density of each point in kg/m3. Every point needs an oil phase. {@link #getTuningResult()}
   * gives the fitted parameter, and the deviation from the data before and after. A model that cannot be improved is
   * left as it was, and a warning is logged.
   * </p>
   *
   * @throws IllegalArgumentException if the laboratory data do not fit the points, or are not finite and positive
   * @throws IllegalStateException if a point has no oil phase, or the model does not react to the parameter
   * @throws UnsupportedOperationException if the fluid uses a model without a parameter that can be fitted
   */
  public void runTuning() {
    tuningResult = null;
    OilPropertyTuner tuner = new OilPropertyTuner(getThermoSystem(), temperature, pressure, experimentalData,
        (fluid, point) -> fluid.getPhase("oil").getPhysicalProperties().calcDensity());
    optimizer = new LevenbergMarquardt();
    optimizer.setMaxNumberOfIterations(20);
    tuningResult = tuner.tune(OilTuningParameter::forOilDensity, optimizer, () -> {
      runCalc();
      return oilDensity;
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
    gasDensity = new double[pressure.length];
    oilDensity = new double[pressure.length];
    aqueousDensity = new double[pressure.length];
    waxFraction = new double[pressure.length];

    for (int i = 0; i < pressure.length; i++) {
      // thermoOps.setSystem(getThermoSystem());
      getThermoSystem().setPressure(pressure[i]);
      getThermoSystem().setTemperature(temperature[i]);
      thermoOps.TPflashForModel();
      getThermoSystem().initPhysicalProperties();
      waxFraction[i] = 0.0;

      if (getThermoSystem().hasPhaseType("gas")) {
        gasDensity[i] = getThermoSystem().getPhase("gas").getPhysicalProperties().getDensity();
      }
      if (getThermoSystem().hasPhaseType("oil")) {
        oilDensity[i] = getThermoSystem().getPhase("oil").getPhysicalProperties().getDensity();
      }
      if (getThermoSystem().hasPhaseType("aqueous")) {
        aqueousDensity[i] = getThermoSystem().getPhase("aqueous").getPhysicalProperties().getDensity();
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

    DensitySim sepSim = new DensitySim(tempSystem);
    double[] temps = {300.15, 293.15, 283.15, 273.15, 264.15};
    double[] pres = {5, 5, 5, 5.0, 5.0};
    sepSim.setTemperaturesAndPressures(temps, pres);
    sepSim.runCalc();

    double[][] expData = {{2e-4, 3e-4, 4e-4, 5e-4, 6e-4},};
    sepSim.setExperimentalData(expData);
    // sepSim.runTuning();
    sepSim.runCalc();
    double a = sepSim.getGasDensity()[0];
    double a2 = sepSim.getOilDensity()[0];
    // sepSim.getThermoSystem().display();
    // sepSim.tuneModel(exptemperatures, exppressures, expwaxFrations);
  }

  /**
   * Getter for the field <code>waxFraction</code>.
   *
   * @return the waxFraction
   */
  public double[] getWaxFraction() {
    return waxFraction;
  }

  /**
   * Getter for the field <code>gasDensity</code>.
   *
   * @return the gasViscosity
   */
  public double[] getGasDensity() {
    return gasDensity;
  }

  /**
   * Getter for the field <code>oilDensity</code>.
   *
   * @return the oilViscosity
   */
  public double[] getOilDensity() {
    return oilDensity;
  }

  /**
   * Getter for the field <code>aqueousDensity</code>.
   *
   * @return the aqueousViscosity
   */
  public double[] getAqueousDensity() {
    return aqueousDensity;
  }
}
