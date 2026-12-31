package neqsim.pvtsimulation.simulation;

import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Solution gas-oil ratio and oil formation volume factor of the oil at given pressures and temperatures.
 *
 * <p>
 * Each point is independent. The fluid is flashed at the point, and the oil phase alone is then taken to the stock tank
 * at 288.15 K and 1.01325 bara in <b>one</b> separation step:
 * </p>
 * <ul>
 * <li>GOR is the gas that this oil gives off, per volume of the stock-tank oil it leaves. Free gas at the point is not
 * counted. GOR is therefore constant above the bubble point and falls with falling pressure below it.</li>
 * <li>Bo is the oil volume at the point per volume of the same stock-tank oil.</li>
 * </ul>
 *
 * <p>
 * Gas volumes use Z = 1 at standard conditions, and oil volumes are mass divided by the volume-corrected density, as in
 * {@link SeparatorTest}. Use {@link SeparatorTest} or {@link MultiStageSeparatorTest} for several separator stages, and
 * {@link DifferentialLiberation} when the liberated gas is removed at each pressure.
 * </p>
 *
 * @author esol
 * @version $Id: $Id
 */
public class GOR extends BasePVTsimulation {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(GOR.class);

  /** Temperature of the stock tank [K]. */
  private static final double STANDARD_TEMPERATURE = 288.15;

  private double[] pointTemperatures;
  private double[] Bofactor = null;
  private double[] GOR = null;

  /**
   * Constructor for GOR. Without {@link #setTemperaturesAndPressures(double[], double[])} the only point is the
   * temperature and pressure of the fluid.
   *
   * @param tempSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public GOR(SystemInterface tempSystem) {
    super(tempSystem);
    pointTemperatures = new double[] {tempSystem.getTemperature()};
    // The base class starts with a list of default pressures. The report reads it, so it must hold the real points.
    pressures = new double[] {tempSystem.getPressure()};
  }

  /**
   * Sets the points to calculate.
   *
   * @param temperature temperatures in K
   * @param pressure pressures in bara, one for each temperature; also returned by {@link #getPressures()}
   */
  public void setTemperaturesAndPressures(double[] temperature, double[] pressure) {
    this.pressures = pressure;
    this.pointTemperatures = temperature;
  }

  /**
   * Calculates GOR and Bo for every point. The fluid given to the constructor is not changed.
   *
   * <p>
   * A point without an oil phase, or where the oil leaves no liquid in the stock tank, has no GOR and no Bo. Both are
   * then NaN.
   * </p>
   *
   * @throws IllegalArgumentException if the points are missing, differ in number, or are not finite and positive
   */
  public void runCalc() {
    // Results of an earlier run do not belong to the new points, also not when this run fails.
    GOR = null;
    Bofactor = null;
    requireValidPoints();
    double[] calculatedGor = new double[pressures.length];
    double[] calculatedBo = new double[pressures.length];
    Arrays.fill(calculatedGor, Double.NaN);
    Arrays.fill(calculatedBo, Double.NaN);

    SystemInterface cell = getThermoSystem().clone();
    for (int i = 0; i < pressures.length; i++) {
      flash(cell, pointTemperatures[i], pressures[i]);
      if (!cell.hasPhaseType(PhaseType.OIL)) {
        logger.warn("No oil phase at {} K and {} bara, so GOR and Bo are NaN", pointTemperatures[i], pressures[i]);
        continue;
      }
      double oilVolume = correctedVolume(cell.getPhase(PhaseType.OIL));

      // Only the oil goes on to the tank. The gas it gives off there is the gas that was dissolved at the point.
      SystemInterface tank = cell.phaseToSystem(cell.getPhaseNumberOfPhase(PhaseType.OIL));
      flash(tank, STANDARD_TEMPERATURE, ThermodynamicConstantsInterface.referencePressure);
      if (!tank.hasPhaseType(PhaseType.OIL)) {
        logger.warn("The liquid at {} K and {} bara leaves no stock-tank oil, so GOR and Bo are NaN",
            pointTemperatures[i], pressures[i]);
        continue;
      }
      double tankOilVolume = correctedVolume(tank.getPhase(PhaseType.OIL));
      double tankGasVolume = tank.hasPhaseType(PhaseType.GAS) ? tank.getPhase(PhaseType.GAS).getFlowRate("Sm3/sec")
          : 0.0;
      calculatedGor[i] = tankGasVolume / tankOilVolume;
      calculatedBo[i] = oilVolume / tankOilVolume;
    }
    GOR = calculatedGor;
    Bofactor = calculatedBo;
  }

  /**
   * Checks the points before any flash, so that a wrong input can not give a partly filled result.
   */
  private void requireValidPoints() {
    if (pointTemperatures == null || pressures == null || pointTemperatures.length != pressures.length) {
      throw new IllegalArgumentException("GOR needs one temperature for each pressure");
    }
    for (int i = 0; i < pressures.length; i++) {
      if (!isFinitePositive(pointTemperatures[i]) || !isFinitePositive(pressures[i])) {
        throw new IllegalArgumentException(
            "GOR needs finite, positive temperatures in K and pressures in bara, but point " + (i + 1) + " is "
                + pointTemperatures[i] + " K and " + pressures[i] + " bara");
      }
    }
  }

  /**
   * Tells whether a value can be an absolute temperature or pressure.
   *
   * @param value value to check
   * @return true if the value is finite and above zero
   */
  private static boolean isFinitePositive(double value) {
    return value > 0.0 && !Double.isInfinite(value);
  }

  /**
   * Flashes a fluid at new conditions.
   *
   * @param fluid fluid to flash
   * @param temperatureK temperature in K
   * @param pressureBara pressure in bara
   */
  private static void flash(SystemInterface fluid, double temperatureK, double pressureBara) {
    fluid.setTemperature(temperatureK);
    fluid.setPressure(pressureBara);
    new ThermodynamicOperations(fluid).TPflashForModel();
  }

  /**
   * Volume of a flashed phase from its mass and density, with the volume correction of the fluid.
   *
   * @param phase flashed phase
   * @return volume in m3
   */
  private static double correctedVolume(PhaseInterface phase) {
    // Only the density is needed, so viscosity and the other transport properties are not calculated.
    phase.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    return phase.getCorrectedVolume();
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface tempSystem = new SystemSrkEos(298.0, 1.0);
    tempSystem.addComponent("nitrogen", 0.64);
    tempSystem.addComponent("CO2", 3.53);
    tempSystem.addComponent("methane", 70.78);
    tempSystem.addComponent("ethane", 8.94);
    tempSystem.addComponent("propane", 5.05);
    tempSystem.addComponent("i-butane", 0.85);
    tempSystem.addComponent("n-butane", 1.68);
    tempSystem.addComponent("i-pentane", 0.62);
    tempSystem.addComponent("n-pentane", 0.79);
    tempSystem.addComponent("n-hexane", 0.83);
    tempSystem.addTBPfraction("C7", 1.06, 92.2 / 1000.0, 0.7324);
    tempSystem.addTBPfraction("C8", 1.06, 104.6 / 1000.0, 0.7602);
    tempSystem.addTBPfraction("C9", 0.79, 119.1 / 1000.0, 0.7677);
    tempSystem.addTBPfraction("C10", 0.57, 133.0 / 1000.0, 0.79);
    tempSystem.addTBPfraction("C11", 0.38, 155.0 / 1000.0, 0.795);
    tempSystem.addTBPfraction("C12", 0.37, 162.0 / 1000.0, 0.806);
    tempSystem.addTBPfraction("C13", 0.32, 177.0 / 1000.0, 0.824);
    tempSystem.addTBPfraction("C14", 0.27, 198.0 / 1000.0, 0.835);
    tempSystem.addTBPfraction("C15", 0.23, 202.0 / 1000.0, 0.84);
    tempSystem.addTBPfraction("C16", 0.19, 215.0 / 1000.0, 0.846);
    tempSystem.addTBPfraction("C17", 0.17, 234.0 / 1000.0, 0.84);
    tempSystem.addTBPfraction("C18", 0.13, 251.0 / 1000.0, 0.844);
    tempSystem.addTBPfraction("C19", 0.13, 270.0 / 1000.0, 0.854);
    tempSystem.addPlusFraction("C20", 10.62, 381.0 / 1000.0, 0.88);
    tempSystem.getCharacterization().characterisePlusFraction();
    tempSystem.createDatabase(true);
    tempSystem.setMixingRule(2);

    GOR sepSim = new GOR(tempSystem);
    double[] temps = {313.15, 313.15, 313.15, 313.15, 313.15, 313.15, 313.15};
    double[] pres = {500, 400, 200, 100, 50.0, 5.0, ThermodynamicConstantsInterface.referencePressure};
    sepSim.setTemperaturesAndPressures(temps, pres);
    sepSim.runCalc();
  }

  /**
   * Gas released when the oil at each point is taken to 288.15 K and 1.01325 bara in one step, per volume of stock-tank
   * oil. Free gas at the point is not included.
   *
   * @return solution GOR in Sm3/m3; NaN for a point without oil; null before {@link #runCalc()}
   */
  public double[] getGOR() {
    return GOR;
  }

  /**
   * Oil volume at each point per volume of the stock-tank oil it leaves.
   *
   * @return oil formation volume factor in m3/m3; NaN for a point without oil; null before {@link #runCalc()}
   */
  public double[] getBofactor() {
    return Bofactor;
  }
}
