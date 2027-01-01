package neqsim.pvtsimulation.simulation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardt;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * ViscosityWaxOilSim class.
 *
 * @author esol
 * @version $Id: $Id
 */
public class ViscosityWaxOilSim extends BasePVTsimulation {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ViscosityWaxOilSim.class);

  double[] temperature = null;

  double[] pressure = null;
  private PvtTuningResult tuningResult = null;
  private double[] waxFraction = null;
  private double[] gasViscosity;
  private double[] oilViscosity;

  private double[] oilwaxDispersionViscosity;

  private double[] aqueousViscosity;
  private double[] shareRate;

  /**
   * Constructor for ViscosityWaxOilSim.
   *
   * @param tempSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public ViscosityWaxOilSim(SystemInterface tempSystem) {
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
   * Fits the viscosity of oil with wax to laboratory data and leaves the tuned model in the fluid.
   *
   * <p>
   * One parameter is fitted. With a PFCT viscosity model, which is the default, it is the third CSP correction factor,
   * and with LBC a common multiplier of the five coefficients. Only the oil viscosity changes. A later call of
   * {@code setMixingRule} or a new choice of viscosity model resets the parameter. The effect of the wax particles on
   * the viscosity is not fitted.
   * </p>
   *
   * <p>
   * Call {@link #setTemperaturesAndPressures(double[], double[])} first, and then {@code setExperimentalData} with one
   * row that holds the viscosity of each point in Pa s. This is the viscosity of the wax dispersion where the model has
   * wax, and otherwise the oil viscosity. Every point needs an oil phase, and a point with wax needs a shear rate.
   * {@link #getTuningResult()} gives the fitted parameter, and the deviation from the data before and after. A model
   * that cannot be improved is left as it was, and a warning is logged.
   * </p>
   *
   * <p>
   * The default model uses a fixed formula without the CSP factors for heavy or cold oil. Such an oil needs the PFCT or
   * LBC model, selected with {@code setViscosityModel}, and is otherwise refused.
   * </p>
   *
   * @throws IllegalArgumentException if the laboratory data do not fit the points, or are not finite and positive
   * @throws IllegalStateException if a point has no oil phase, a point with wax has no positive shear rate, or the
   * model does not react to the parameter
   * @throws UnsupportedOperationException if the fluid uses a model without a parameter that can be fitted
   */
  public void runTuning() {
    tuningResult = null;
    OilPropertyTuner tuner = new OilPropertyTuner(getThermoSystem(), temperature, pressure, experimentalData,
        this::calculateOilOrDispersionViscosity);
    optimizer = new LevenbergMarquardt();
    optimizer.setMaxNumberOfIterations(20);
    tuningResult = tuner.tune(OilTuningParameter::forOilViscosity, optimizer, () -> {
      runCalc();
      double[] modelValues = oilViscosity.clone();
      for (int i = 0; i < modelValues.length; i++) {
        if (waxFraction[i] > 0.0) {
          modelValues[i] = oilwaxDispersionViscosity[i];
        }
      }
      return modelValues;
    });
  }

  /**
   * Calculates the viscosity that a laboratory would measure at one point.
   *
   * @param fluid fluid that is flashed at the temperature and pressure of the point
   * @param point index of the point
   * @return viscosity of the wax dispersion when wax is present, and otherwise of the oil, in Pa s
   * @throws IllegalStateException if wax is present and the point has no positive shear rate
   */
  private double calculateOilOrDispersionViscosity(SystemInterface fluid, int point) {
    fluid.getPhase("oil").initPhysicalProperties();
    PhysicalProperties oil = fluid.getPhase("oil").getPhysicalProperties();
    if (!fluid.hasPhaseType("wax")) {
      return oil.getViscosity();
    }
    if (shareRate == null || point >= shareRate.length || !(shareRate[point] > 0.0)) {
      throw new IllegalStateException("The model has wax at " + temperature[point] + " K and " + pressure[point]
          + " bara, so point " + point + " needs a positive shear rate. Set it with setShareRate.");
    }
    return oil.getViscosityOfWaxyOil(fluid.getWtFraction(fluid.getPhaseNumberOfPhase("wax")), shareRate[point]);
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
    waxFraction = new double[pressure.length];
    oilwaxDispersionViscosity = new double[pressure.length];

    for (int i = 0; i < pressure.length; i++) {
      // thermoOps.setSystem(getThermoSystem());
      getThermoSystem().setPressure(pressure[i]);
      getThermoSystem().setTemperature(temperature[i]);
      thermoOps.TPflash();
      getThermoSystem().initPhysicalProperties();
      waxFraction[i] = 0.0;
      if (getThermoSystem().hasPhaseType("wax") && getThermoSystem().hasPhaseType("oil")) {
        waxFraction[i] = getThermoSystem().getWtFraction(getThermoSystem().getPhaseNumberOfPhase("wax"));
        oilwaxDispersionViscosity[i] = getThermoSystem().getPhase("oil").getPhysicalProperties()
            .getViscosityOfWaxyOil(waxFraction[i], getShareRate()[i]);
      }
      if (getThermoSystem().hasPhaseType("gas")) {
        gasViscosity[i] = getThermoSystem().getPhase("gas").getPhysicalProperties().getViscosity();
      }
      if (getThermoSystem().hasPhaseType("oil")) {
        oilViscosity[i] = getThermoSystem().getPhase("oil").getPhysicalProperties().getViscosity();
      }
      if (getThermoSystem().hasPhaseType("aqueous")) {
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

    tempSystem.addTBPfraction("C19", 10.13, 270.0 / 1000.0, 0.814);
    tempSystem.addPlusFraction("C20", 10.62, 330.0 / 1000.0, 0.83);

    tempSystem.getCharacterization().characterisePlusFraction();
    tempSystem.getWaxModel().addTBPWax();
    tempSystem.createDatabase(true);
    tempSystem.setMixingRule(2);
    // tempSystem.addSolidComplexPhase("wax");
    // tempSystem.setMultiphaseWaxCheck(true);
    // tempSystem.setMultiPhaseCheck(true);
    tempSystem.init(0);
    tempSystem.init(1);

    ViscosityWaxOilSim sepSim = new ViscosityWaxOilSim(tempSystem);
    double[] temps = {300.15, 293.15, 283.15, 273.15, 264.15};
    double[] pres = {5, 5, 5, 5.0, 5.0};
    sepSim.setTemperaturesAndPressures(temps, pres);
    sepSim.setShareRate(new double[] {0, 0, 0, 100, 100});
    sepSim.runCalc();

    double[][] expData = {{2e-4, 3e-4, 4e-4, 5e-4, 6e-4},};
    sepSim.setExperimentalData(expData);
    sepSim.runTuning();
    // sepSim.runCalc();
    double a = sepSim.getGasViscosity()[0];
    double a2 = sepSim.getOilViscosity()[0];
    sepSim.getThermoSystem().display();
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
   * Getter for the field <code>shareRate</code>.
   *
   * @return the shareRate
   */
  public double[] getShareRate() {
    return shareRate;
  }

  /**
   * Setter for the field <code>shareRate</code>.
   *
   * @param shareRate the shareRate to set
   */
  public void setShareRate(double[] shareRate) {
    this.shareRate = shareRate;
  }

  /**
   * Getter for the field <code>oilwaxDispersionViscosity</code>.
   *
   * @return the oilwaxDispersionViscosity
   */
  public double[] getOilwaxDispersionViscosity() {
    return oilwaxDispersionViscosity;
  }
}
