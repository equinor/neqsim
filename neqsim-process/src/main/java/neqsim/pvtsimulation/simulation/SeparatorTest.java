package neqsim.pvtsimulation.simulation;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Sequential separator flashes with standard gas and density-based oil volumes.
 *
 * @author esol
 * @version $Id: $Id
 */
public class SeparatorTest extends BasePVTsimulation {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(SeparatorTest.class);

  double[] temperature = null;
  double[] pressure = null;
  double[] Sm3gas, m3oil;
  private double[] Bofactor;
  private double[] GOR = null;
  double oilVolumeStdCond = 0;
  private double[] gasGravity = null;
  private double stockTankOilDensity = Double.NaN;
  private double stockTankGasGravity = Double.NaN;
  private double stockTankGOR = Double.NaN;

  /**
   * Constructor for SeparatorTest.
   *
   * @param tempSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SeparatorTest(SystemInterface tempSystem) {
    super(tempSystem);
  }

  /**
   * setSeparatorConditions.
   *
   * @param temperature an array of type double
   * @param pressure an array of type double
   */
  public void setSeparatorConditions(double[] temperature, double[] pressure) {
    this.pressure = pressure;
    this.temperature = temperature;
  }

  /**
   * runCalc.
   */
  public void runCalc() {
    Sm3gas = new double[pressure.length];
    m3oil = new double[pressure.length];
    GOR = new double[pressure.length];
    Bofactor = new double[pressure.length];
    gasGravity = new double[pressure.length];
    java.util.Arrays.fill(gasGravity, Double.NaN);
    stockTankOilDensity = Double.NaN;
    stockTankGasGravity = Double.NaN;
    stockTankGOR = Double.NaN;
    for (int i = 0; i < pressure.length; i++) {
      thermoOps.setSystem(getThermoSystem());
      getThermoSystem().setPressure(pressure[i]);
      getThermoSystem().setTemperature(temperature[i]);
      thermoOps.TPflashForModel();
      if (getThermoSystem().hasPhaseType(PhaseType.OIL)) {
        PhaseInterface oil = getThermoSystem().getPhase(PhaseType.OIL);
        oil.initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
        m3oil[i] = oil.getCorrectedVolume();
      }
      if (getThermoSystem().getNumberOfPhases() > 1 && getThermoSystem().getPhase(0).getType() == PhaseType.GAS) {
        PhaseInterface gas = getThermoSystem().getPhase(0);
        gasGravity[i] = relativeGasDensity(gas);
        // Use the standard stream convention without changing the equilibrium stage state.
        Sm3gas[i] = gas.getFlowRate("Sm3/sec");
        setThermoSystem(getThermoSystem().phaseToSystem(1));
      }
    }
    getThermoSystem().setPressure(ThermodynamicConstantsInterface.referencePressure);
    getThermoSystem().setTemperature(288.15);
    // The last stage may have replaced the working fluid with its isolated liquid phase.
    thermoOps.setSystem(getThermoSystem());
    thermoOps.TPflashForModel();
    getThermoSystem().initPhysicalProperties();
    oilVolumeStdCond = getThermoSystem().getPhase("oil").getCorrectedVolume();
    stockTankOilDensity = getThermoSystem().getPhase("oil").getDensity("kg/m3");
    if (getThermoSystem().hasPhaseType(PhaseType.GAS)) {
      PhaseInterface tankGas = getThermoSystem().getPhase(PhaseType.GAS);
      stockTankGasGravity = relativeGasDensity(tankGas);
      stockTankGOR = tankGas.getFlowRate("Sm3/sec") / oilVolumeStdCond;
    } else {
      stockTankGOR = 0.0;
    }

    for (int i = 0; i < pressure.length; i++) {
      GOR[i] = Sm3gas[i] / oilVolumeStdCond;
      Bofactor[i] = m3oil[i] / oilVolumeStdCond;
      logger.info("GOR " + getGOR()[i] + " Bo " + Bofactor[i]);
    }
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface tempSystem = new SystemSrkEos(298.0, 300.0);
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

    SeparatorTest sepSim = new SeparatorTest(tempSystem);
    double[] temps = {313.15, 313.15, 313.15, 313.15, 313.15, 313.15, 313.15};
    double[] pres = {500, 400, 200, 100, 50.0, 5.0, ThermodynamicConstantsInterface.referencePressure};
    sepSim.setSeparatorConditions(temps, pres);
    sepSim.runCalc();
  }

  /**
   * Gas liberated at each specified stage per unit volume of final stock-tank oil. Gas uses 288.15 K, 1.01325 bara and
   * Z = 1. Oil volume follows the configured density correction.
   *
   * @return stage GOR in Sm3/m3, zero where no gas is separated
   */
  public double[] getGOR() {
    return GOR;
  }

  /**
   * Gas released when the liquid from the last stage is brought to the stock tank at 288.15 K and 1.01325 bara, per
   * unit volume of stock-tank oil. {@link #getGOR()} does not include this gas.
   *
   * @return stock-tank GOR in Sm3/m3, zero when the tank releases no gas; NaN before {@link #runCalc()}
   */
  public double getStockTankGOR() {
    return stockTankGOR;
  }

  /**
   * Gas from all stages and from the stock tank per unit volume of stock-tank oil.
   *
   * @return total GOR in Sm3/m3; NaN before {@link #runCalc()}
   */
  public double getTotalGOR() {
    double total = stockTankGOR;
    if (GOR != null) {
      for (double stageGOR : GOR) {
        total += stageGOR;
      }
    }
    return total;
  }

  /**
   * Volume of stock-tank oil from the fluid amount that entered the test.
   *
   * @return oil volume at 288.15 K and 1.01325 bara in m3
   */
  public double getStockTankOilVolume() {
    return oilVolumeStdCond;
  }

  /**
   * Stage oil volume divided by final stock-tank oil volume, including stages without gas release. Both volumes use
   * mass divided by density at the respective conditions.
   *
   * @return oil formation volume factors in m3/m3
   */
  public double[] getBofactor() {
    return Bofactor;
  }

  /**
   * Relative density (air = 1) of a gas phase from its molar mass and the molar mass of air, 28.96546 g/mol.
   *
   * @param gas gas phase
   * @return gas specific gravity relative to air
   */
  private static double relativeGasDensity(neqsim.thermo.phase.PhaseInterface gas) {
    return gas.getMolarMass() * 1000.0 / ThermodynamicConstantsInterface.molarMassAir;
  }

  /**
   * Returns the gas specific gravity (air = 1) of the gas separated at each stage.
   *
   * @return copy of the per-stage gas gravity, NaN where no gas is separated, null before runCalc()
   */
  public double[] getGasGravity() {
    return gasGravity == null ? null : gasGravity.clone();
  }

  /**
   * Returns the oil density after flashing the carried final-stage liquid at 288.15 K and 1.01325 bara.
   *
   * <p>
   * The density is Peneloux-corrected when the fluid uses volume correction.
   * </p>
   *
   * @return stock-tank oil density in kg/m3; NaN before {@link #runCalc()}
   */
  public double getStockTankOilDensity() {
    return stockTankOilDensity;
  }

  /**
   * Returns the API gravity of the stock-tank oil, 141.5 / SG - 131.5, with SG relative to water at 999.012 kg/m3 (60
   * degF).
   *
   * @return stock-tank oil API gravity; NaN before {@link #runCalc()}
   */
  public double getStockTankOilAPIGravity() {
    return 141.5 / (stockTankOilDensity / 999.012) - 131.5;
  }

  /**
   * Returns the specific gravity (air = 1) of gas released when the last-stage oil is brought to standard conditions.
   *
   * @return stock-tank gas gravity; NaN when no gas is released at standard conditions
   */
  public double getStockTankGasGravity() {
    return stockTankGasGravity;
  }
}
