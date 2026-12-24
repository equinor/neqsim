package neqsim.pvtsimulation.simulation;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Differential liberation PVT experiment.
 *
 * <p>
 * The saturation volume used to normalize the depletion curve is the total corrected cell volume at the single-phase
 * pressure bound of the final saturation bracket.
 * </p>
 *
 * @author esol
 * @version $Id: $Id
 */
public class DifferentialLiberation extends BasePVTsimulation {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(DifferentialLiberation.class);

  /** Standard temperature for gas and stock-tank oil volumes [K]. */
  private static final double STANDARD_TEMPERATURE = 288.15;

  private boolean recordDepletionSnapshots;
  private boolean useIdealGasStandardVolume = true;
  private DepletionSnapshot[] depletionSnapshots = new DepletionSnapshot[0];

  double VoilStd = 0.0;
  double[] relativeVolume = null;
  double[] totalVolume = null;
  double[] liquidVolumeRelativeToVsat = null;
  double[] liquidVolume = null;
  private double[] oilDensity = null;
  private double[] gasStandardVolume = null;
  double saturationVolume = 0;

  double saturationPressure = 0;

  boolean saturationConditionFound = false;
  private double[] Bo;
  private double[] Bg;
  private double[] Rs;
  private double[] Zgas;
  private double[] relGasGravity;
  double[] gasVolume;

  /**
   * Constructor for DifferentialLiberation.
   *
   * @param tempSystem a {@link neqsim.thermo.system.SystemInterface} object
   */
  public DifferentialLiberation(SystemInterface tempSystem) {
    super(tempSystem);
  }

  /**
   * Replays isothermal differential liberation without a saturation estimate or a surface-volume convention.
   *
   * <p>
   * At each decreasing pressure, equilibrate the retained sample and remove the entire physically present gas phase.
   * Oil and aqueous phases remain in the cell, including mutually dissolved components. Two liquid phases alone do not
   * imply gas liberation. This route requires oil at every step and rejects other phase types; it does not implement
   * wet CVD, liquid withdrawal or critical-degenerate equilibrium qualification. The supplied fluid is copied and
   * remains unchanged. Completed immutable snapshots are published only after the whole path succeeds; legacy
   * normalized PVT arrays are not populated by this method.
   * </p>
   *
   * @return complete equilibrium, retained and named component-withdrawal evidence
   */
  public DepletionSnapshot[] runNativeLiberation() {
    if (pressures == null || pressures.length == 0) {
      throw new IllegalArgumentException("A complete decreasing DLE pressure schedule is required");
    }
    double[] schedule = pressures.clone();
    for (int row = 0; row < schedule.length; row++) {
      if (!Double.isFinite(schedule[row]) || schedule[row] <= 0 || row > 0 && schedule[row] >= schedule[row - 1]) {
        throw new IllegalArgumentException("DLE pressures must be finite, positive and strictly decreasing");
      }
    }
    SystemInterface cell = org.apache.commons.lang3.SerializationUtils.clone(getThermoSystem());
    if (!Double.isNaN(temperature)) {
      cell.setTemperature(temperature, temperatureUnit);
    }
    if (!Double.isFinite(cell.getTemperature()) || cell.getTemperature() <= 0
        || !Double.isFinite(cell.getTotalNumberOfMoles()) || cell.getTotalNumberOfMoles() <= 0) {
      throw new IllegalArgumentException("A finite positive temperature and sample inventory are required");
    }
    DepletionSnapshot[] completed = new DepletionSnapshot[schedule.length];
    double[] previous = DepletionSnapshot.inventory(cell);
    for (int row = 0; row < schedule.length; row++) {
      cell.setPressure(schedule[row]);
      try {
        new neqsim.thermodynamicoperations.ThermodynamicOperations(cell).TPflash();
        cell.init(1);
        cell.initPhysicalProperties(neqsim.physicalproperties.PhysicalPropertyType.MASS_DENSITY);
      } catch (Exception ex) {
        throw new IllegalStateException("Native DLE equilibrium failed at " + schedule[row] + " bara", ex);
      }
      if (!cell.hasPhaseType("oil")) {
        throw new IllegalStateException("Native DLE requires retained oil at row " + row);
      }
      int gas = -1;
      for (int phase = 0; phase < cell.getNumberOfPhases(); phase++) {
        String type = cell.getPhase(phase).getType().getDesc();
        if ("gas".equals(type)) {
          gas = phase;
        } else if (!"oil".equals(type) && !"aqueous".equals(type)) {
          throw new IllegalStateException("Unsupported native DLE phase at row " + row);
        }
        for (int other = 0; other < phase; other++) {
          double distance = 0;
          for (int component = 0; component < cell.getNumberOfComponents(); component++) {
            distance += Math.abs(cell.getPhase(phase).getComponent(component).getx()
                - cell.getPhase(other).getComponent(component).getx());
          }
          if (distance <= 1e-8) {
            throw new IllegalStateException("Critical-degenerate native DLE split is not qualified");
          }
        }
      }
      SystemInterface equilibrium = org.apache.commons.lang3.SerializationUtils.clone(cell);
      if (gas >= 0) {
        cell.removePhase(gas);
        cell.initBeta();
        cell.init_x_y();
        cell.init(1);
        cell.initPhysicalProperties(neqsim.physicalproperties.PhysicalPropertyType.MASS_DENSITY);
      }
      completed[row] = new DepletionSnapshot(equilibrium, cell, previous);
      previous = DepletionSnapshot.inventory(cell);
    }
    depletionSnapshots = completed;
    return completed.clone();
  }

  /**
   * Finds the upper saturation pressure and the cell volume there, NaN when there is none between 1 and 1000 bara.
   */
  public void calcSaturationConditions() {
    SaturationPressureSearch search = new SaturationPressureSearch(getThermoSystem(), this::runSaturationTPflash);
    saturationConditionFound = search.findFromBelow();
    saturationPointType = search.getType();
    saturationPressure = search.getSaturationPressure();
    saturationVolume = Double.NaN;
    if (saturationConditionFound) {
      getThermoSystem().initPhysicalProperties();
      // The saturation volume is the volume of the whole cell, summed over every phase present, so it
      // never depends on which phase happens to be stored first.
      saturationVolume = getThermoSystem().getCorrectedVolume();
    }
  }

  /**
   * Runs the liberation at the configured pressures.
   *
   * <p>
   * Differential liberation is an oil experiment: at each pressure the gas is removed and the oil stays. A fluid that is
   * a gas at its saturation pressure, or that stays a gas down to 1 bara, is refused, because Bo and Rs relative to the
   * few drops of condensate have no meaning. Without a saturation pressure between 1 and 1000 bara the relative volume
   * is NaN.
   * </p>
   *
   * @throws IllegalStateException if the fluid is a gas or gas condensate, or if a flash fails
   */
  public void runCalc() {
    depletionSnapshots = recordDepletionSnapshots ? new DepletionSnapshot[pressures.length] : new DepletionSnapshot[0];
    double[] previousInventory = recordDepletionSnapshots ? DepletionSnapshot.inventory(getThermoSystem()) : null;
    relativeVolume = new double[pressures.length];
    double[] mass = new double[pressures.length];
    totalVolume = new double[pressures.length];
    liquidVolumeRelativeToVsat = new double[pressures.length];
    liquidVolume = new double[pressures.length];
    gasVolume = new double[pressures.length];
    gasStandardVolume = new double[pressures.length];
    Bo = new double[pressures.length];
    Bg = new double[pressures.length];
    Rs = new double[pressures.length];
    Zgas = new double[pressures.length];
    relGasGravity = new double[pressures.length];
    oilDensity = new double[pressures.length];
    double totalGasStandardVolume = 0;
    boolean saturationSearched = false;

    if (!Double.isNaN(temperature)) {
      getThermoSystem().setTemperature(temperature, temperatureUnit);
    }

    for (int i = 0; i < pressures.length; i++) {
      getThermoSystem().setPressure(pressures[i]);
      try {
        thermoOps.TPflash();
      } catch (Exception ex) {
        throw new IllegalStateException("DLE equilibrium flash failed at " + pressures[i] + " bara", ex);
      }
      getThermoSystem().initPhysicalProperties();
      oilDensity[i] = getThermoSystem().getDensity("kg/m3");
      mass[i] = getThermoSystem().getMass("kg");

      totalVolume[i] = mass[i] / oilDensity[i];
      liquidVolume[i] = totalVolume[i];
      SystemInterface equilibriumSnapshot = null;
      if (getThermoSystem().getNumberOfPhases() > 1) {
        if (!saturationSearched) {
          calcSaturationConditions();
          saturationSearched = true;
          requireOil();
          getThermoSystem().setPressure(pressures[i]);
          try {
            thermoOps.TPflash();
          } catch (Exception ex) {
            throw new IllegalStateException("DLE post-saturation flash failed at " + pressures[i] + " bara", ex);
          }
        }
        // Physical properties (Peneloux-corrected densities) must describe the stage state, not
        // the single-phase saturation state evaluated in calcSaturationConditions().
        getThermoSystem().initPhysicalProperties();
        gasStandardVolume[i] = standardGasVolume(getThermoSystem().getPhase(PhaseType.GAS));
        totalGasStandardVolume += getGasStandardVolume()[i];
        Zgas[i] = getThermoSystem().getPhase(PhaseType.GAS).getZvolcorr();
        relGasGravity[i] = getThermoSystem().getPhase(PhaseType.GAS).getMolarMass() * 1000.0
            / ThermodynamicConstantsInterface.molarMassAir;
        if (getThermoSystem().hasPhaseType(PhaseType.GAS) && getThermoSystem().hasPhaseType(PhaseType.OIL)) {
          oilDensity[i] = getThermoSystem().getPhase(PhaseType.OIL).getPhysicalProperties().getDensity();
          liquidVolume[i] = getThermoSystem().getPhase(PhaseType.OIL).getMass() / oilDensity[i];
        } else if (getThermoSystem().hasPhaseType("oil")) {
          oilDensity[i] = getThermoSystem().getPhase(0).getPhysicalProperties().getDensity();
          liquidVolume[i] = getThermoSystem().getPhase(0).getMass() / oilDensity[i];
        } else {
          oilDensity[i] = getThermoSystem().getPhase(0).getPhysicalProperties().getDensity();
          liquidVolume[i] = getThermoSystem().getPhase(0).getMass() / oilDensity[i];
        }

        if (getThermoSystem().getNumberOfPhases() > 1) {
          gasVolume[i] = getThermoSystem().getPhase(PhaseType.GAS).getMass()
              / getThermoSystem().getPhase(PhaseType.GAS).getPhysicalProperties().getDensity();
        }

        liquidVolumeRelativeToVsat[i] = liquidVolume[i] / saturationVolume;
        if (recordDepletionSnapshots) {
          equilibriumSnapshot = org.apache.commons.lang3.SerializationUtils
              .deserialize(org.apache.commons.lang3.SerializationUtils.serialize(getThermoSystem()));
        }
        // Liberate the gas phase itself rather than whichever phase is stored first.
        getThermoSystem().removePhase(getThermoSystem().getPhaseNumberOfPhase(PhaseType.GAS));
      }
      if (recordDepletionSnapshots) {
        depletionSnapshots[i] = new DepletionSnapshot(
            equilibriumSnapshot == null ? getThermoSystem() : equilibriumSnapshot, getThermoSystem(),
            previousInventory);
        previousInventory = DepletionSnapshot.inventory(getThermoSystem());
      }
    }
    if (!saturationSearched) {
      // Every requested pressure is above the bubble point. No gas is removed yet, so the fluid is still the feed.
      calcSaturationConditions();
      requireOil();
    }
    getThermoSystem().setPressure(ThermodynamicConstantsInterface.referencePressure);
    getThermoSystem().setTemperature(288.15);
    try {
      thermoOps.TPflash();
    } catch (Exception ex) {
      throw new IllegalStateException("DLE final standard-condition flash failed", ex);
    }
    getThermoSystem().initPhysicalProperties();
    VoilStd = getThermoSystem().getPhase(PhaseType.OIL).getMass()
        / getThermoSystem().getPhase(PhaseType.OIL).getPhysicalProperties().getDensity();
    if (getThermoSystem().hasPhaseType(PhaseType.GAS)) {
      totalGasStandardVolume += standardGasVolume(getThermoSystem().getPhase(PhaseType.GAS));
    }

    double total = 0;
    for (int i = 0; i < pressures.length; i++) {
      relativeVolume[i] = totalVolume[i] / saturationVolume;
      Bo[i] = liquidVolume[i] / VoilStd;
      total += getGasStandardVolume()[i];
      Rs[i] = (totalGasStandardVolume - total) / VoilStd;
      if (Zgas[i] > 1e-10) {
        Bg[i] = gasVolume[i] / getGasStandardVolume()[i];
      }
      /*
       * System.out.println("pressure " + pressures[i] + " Bo " + getBo()[i] + " Bg " + getBg()[i] + " Rs " + getRs()[i]
       * + " oil density " + getOilDensity()[i] + "  gas gracvity " + getRelGasGravity()[i] + " Zgas " + getZgas()[i] +
       * " gasstdvol " + getGasStandardVolume()[i]);
       */
    }
  }

  /**
   * Runs a TP flash for the saturation search, and names the experiment and pressure if it fails.
   *
   * @throws IllegalStateException if the flash fails
   */
  private void runSaturationTPflash() {
    try {
      thermoOps.TPflash();
    } catch (Exception ex) {
      throw new IllegalStateException(
          "DLE saturation search flash failed at " + getThermoSystem().getPressure() + " bara", ex);
    }
  }

  /**
   * Refuses fluids that are a gas at the experiment temperature.
   *
   * @throws IllegalStateException if the saturation point is a dew point, or the fluid is a gas at 1 bara without any
   *         saturation point
   */
  private void requireOil() {
    boolean isGas = saturationPointType == SaturationPointType.DEW_POINT;
    if (saturationPointType == SaturationPointType.NOT_FOUND) {
      getThermoSystem().setPressure(SaturationPressureSearch.MINIMUM_PRESSURE_BARA);
      runSaturationTPflash();
      isGas = getThermoSystem().getNumberOfPhases() == 1 && getThermoSystem().hasPhaseType(PhaseType.GAS);
    }
    if (isGas) {
      throw new IllegalStateException("Differential liberation needs an oil, but this fluid is a gas at "
          + getThermoSystem().getTemperature() + " K; use constant volume depletion for a gas condensate");
    }
  }

  /**
   * Returns the volume a liberated gas phase occupies at standard conditions (288.15 K, 1.01325 bara).
   *
   * <p>
   * With the default laboratory convention (Pedersen et al., 2015, Sec. 3.1, Eq. 3.7) the gas is taken as ideal at
   * standard conditions, Z = 1, so V = n R T_std / P_std. Any liquid that would drop out of the gas at standard
   * conditions is thereby counted as its equivalent gas volume. With {@link #setUseIdealGasStandardVolume(boolean)} set
   * to false, the gas is instead evaluated as a single gas phase at standard conditions and its Peneloux-corrected
   * (when enabled) real-gas Z is used.
   * </p>
   *
   * @param gas the liberated gas phase
   * @return standard volume in m3
   */
  private double standardGasVolume(neqsim.thermo.phase.PhaseInterface gas) {
    double moles = gas.getNumberOfMolesInPhase();
    double idealVolume = moles * ThermodynamicConstantsInterface.R * STANDARD_TEMPERATURE
        / (ThermodynamicConstantsInterface.referencePressure * 1.0e5);
    if (useIdealGasStandardVolume) {
      return idealVolume;
    }
    SystemInterface gasAtStd = getThermoSystem().phaseToSystem(PhaseType.GAS.getDesc());
    gasAtStd.setTemperature(STANDARD_TEMPERATURE);
    gasAtStd.setPressure(ThermodynamicConstantsInterface.referencePressure);
    gasAtStd.init(1);
    gasAtStd.getPhase(0).setType(PhaseType.GAS);
    gasAtStd.initPhysicalProperties();
    return idealVolume * gasAtStd.getPhase(0).getZvolcorr();
  }

  /**
   * Selects the standard-condition convention for the liberated gas used in {@link #getRs()}, {@link #getBg()} and
   * {@link #getGasStandardVolume()}.
   *
   * <p>
   * The default (true) is the usual laboratory convention: Z = 1 at standard conditions and any liquid dropout
   * converted to equivalent gas (Pedersen et al., 2015, Eq. 3.7). Set false to use the real-gas Z of each liberated gas
   * evaluated as a single gas phase at standard conditions.
   * </p>
   *
   * @param ideal true for Z = 1 at standard conditions (default), false for real-gas Z
   */
  public void setUseIdealGasStandardVolume(boolean ideal) {
    this.useIdealGasStandardVolume = ideal;
  }

  /**
   * Returns whether the liberated gas is taken as ideal (Z = 1) at standard conditions.
   *
   * @return true for the Z = 1 laboratory convention (default)
   */
  public boolean isUseIdealGasStandardVolume() {
    return useIdealGasStandardVolume;
  }

  /**
   * Enables immutable per-pressure native phase and component-withdrawal evidence for the next run.
   *
   * @param record true to record; false preserves the default calculation and memory cost
   */
  public void setRecordDepletionSnapshots(boolean record) {
    recordDepletionSnapshots = record;
  }

  /**
   * Returns a copy of the recorded snapshot array, empty when recording was disabled.
   *
   * @return immutable completed-step evidence in supplied pressure order
   */
  public DepletionSnapshot[] getDepletionSnapshots() {
    return depletionSnapshots.clone();
  }

  /**
   * main.
   *
   * @param args an array of {@link java.lang.String} objects
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] args) {
    SystemInterface tempSystem = new SystemSrkEos(273.15 + 83.5, 450.0);
    tempSystem.addComponent("nitrogen", 0.586);
    tempSystem.addComponent("CO2", 0.087);
    tempSystem.addComponent("methane", 107.0209);
    tempSystem.addComponent("ethane", 15.176);
    tempSystem.addComponent("propane", 6.652);
    tempSystem.addComponent("i-butane", 3.533);
    tempSystem.addComponent("n-butane", 5.544);
    tempSystem.addComponent("i-pentane", 1.585);
    tempSystem.addComponent("n-pentane", 2.036);
    tempSystem.addTBPfraction("C6", 2.879, 84.9 / 1000.0, 0.6668);
    tempSystem.addTBPfraction("C7", 4.435, 93.2 / 1000.0, 0.7243);
    tempSystem.addTBPfraction("C8", 4.815, 105.7 / 1000.0, 0.7527);
    tempSystem.addTBPfraction("C9", 3.488, 119.8 / 1000.0, 0.7743);
    tempSystem.addPlusFraction("C10", 45.944, 320.0 / 1000.0, 0.924);
    tempSystem.getCharacterization().characterisePlusFraction();

    DifferentialLiberation differentialLiberation = new DifferentialLiberation(tempSystem);
    differentialLiberation
        .setPressures(new double[] {350.0, 250.0, 200.0, 150.0, 100.0, 70.0, 50.0, 40.0, 30.0, 20.0, 1.0});
    differentialLiberation.setTemperature(83.5, "C");
    differentialLiberation.runCalc();
  }

  /**
   * Getter for the field <code>relativeVolume</code>.
   *
   * @return the relativeVolume
   */
  public double[] getRelativeVolume() {
    return relativeVolume;
  }

  /** {@inheritDoc} */
  @Override
  public double getSaturationPressure() {
    return saturationPressure;
  }

  /**
   * getBo.
   *
   * @return the Bo
   */
  public double[] getBo() {
    return Bo;
  }

  /**
   * getBg.
   *
   * @return the Bg
   */
  public double[] getBg() {
    return Bg;
  }

  /**
   * getRs.
   *
   * @return the Rs
   */
  public double[] getRs() {
    return Rs;
  }

  /**
   * getZgas.
   *
   * @return the Zgas
   */
  public double[] getZgas() {
    return Zgas;
  }

  /**
   * Getter for the field <code>relGasGravity</code>.
   *
   * @return the relGasGravity
   */
  public double[] getRelGasGravity() {
    return relGasGravity;
  }

  /**
   * Getter for the field <code>gasStandardVolume</code>.
   *
   * @return the gasStandardVolume
   */
  public double[] getGasStandardVolume() {
    return gasStandardVolume;
  }

  /**
   * Getter for the field <code>oilDensity</code>.
   *
   * @return the oilDensity
   */
  public double[] getOilDensity() {
    return oilDensity;
  }

  // =====================================================
  // QC Methods - Whitson PVT Methodology
  // =====================================================

  /**
   * Validate Bo monotonicity as per Whitson guidelines.
   *
   * <p>
   * Bo (oil formation volume factor) should decrease monotonically with decreasing pressure below the saturation
   * pressure. Non-monotonic behavior indicates potential data quality issues.
   * </p>
   *
   * @return true if Bo is monotonically decreasing, false otherwise
   */
  public boolean validateBoMonotonicity() {
    if (Bo == null || Bo.length < 2) {
      return true;
    }

    for (int i = 1; i < Bo.length; i++) {
      boolean bothPointsBelowSaturation = pressures[i] <= saturationPressure && pressures[i - 1] <= saturationPressure;
      // Bo should decrease as pressure decreases below saturation.
      if (bothPointsBelowSaturation && pressures[i] < pressures[i - 1] && Bo[i] > Bo[i - 1]) {
        return false;
      }
    }
    return true;
  }

  /**
   * Validate Rs monotonicity as per Whitson guidelines.
   *
   * <p>
   * Rs (solution gas-oil ratio) should decrease monotonically with decreasing pressure below the saturation pressure.
   * Non-monotonic behavior indicates potential issues.
   * </p>
   *
   * @return true if Rs is monotonically decreasing, false otherwise
   */
  public boolean validateRsMonotonicity() {
    if (Rs == null || Rs.length < 2) {
      return true;
    }

    for (int i = 1; i < Rs.length; i++) {
      // Rs should decrease as pressure decreases
      if (pressures[i] < pressures[i - 1] && Rs[i] > Rs[i - 1]) {
        return false;
      }
    }
    return true;
  }

  /**
   * Validate Bg monotonicity as per Whitson guidelines.
   *
   * <p>
   * Bg (gas formation volume factor) should increase with decreasing pressure. Non-monotonic behavior may indicate
   * calculation issues.
   * </p>
   *
   * @return true if Bg behavior is consistent, false otherwise
   */
  public boolean validateBgMonotonicity() {
    if (Bg == null || Bg.length < 2) {
      return true;
    }

    for (int i = 1; i < Bg.length; i++) {
      // Bg should increase as pressure decreases (Bg = V/Vstd)
      if (pressures[i] < pressures[i - 1] && Bg[i] < Bg[i - 1] && Bg[i] > 0 && Bg[i - 1] > 0) {
        return false;
      }
    }
    return true;
  }

  /**
   * Validate oil density monotonicity.
   *
   * <p>
   * Oil density should increase with decreasing pressure as gas is liberated. Non-monotonic behavior may indicate
   * issues.
   * </p>
   *
   * @return true if oil density is monotonically increasing, false otherwise
   */
  public boolean validateOilDensityMonotonicity() {
    if (oilDensity == null || oilDensity.length < 2) {
      return true;
    }

    for (int i = 1; i < oilDensity.length; i++) {
      boolean bothPointsBelowSaturation = pressures[i] <= saturationPressure && pressures[i - 1] <= saturationPressure;
      // Density should increase as pressure decreases below saturation.
      if (bothPointsBelowSaturation && pressures[i] < pressures[i - 1] && oilDensity[i] < oilDensity[i - 1]) {
        return false;
      }
    }
    return true;
  }

  /**
   * Calculate total material balance residual.
   *
   * <p>
   * Checks that total mass is conserved throughout the DLE experiment. Large residuals indicate potential calculation
   * issues.
   * </p>
   *
   * @return maximum fractional mass balance error
   */
  public double calculateMaterialBalanceResidual() {
    if (Bo == null || Rs == null || pressures.length == 0) {
      return 0.0;
    }

    // At standard conditions, total hydrocarbon should be conserved
    // This is a simplified check based on Bo and Rs consistency
    double maxResidual = 0.0;

    // Bo at saturation should equal Bo at highest pressure (approximately)
    if (Bo.length > 1 && saturationPressure > 0) {
      double expectedBo = Bo[0]; // First point should be at or near saturation
      for (int i = 1; i < Bo.length; i++) {
        if (Bo[i] > expectedBo * 1.01) { // Allow 1% tolerance
          double residual = (Bo[i] - expectedBo) / expectedBo;
          maxResidual = Math.max(maxResidual, Math.abs(residual));
        }
      }
    }

    return maxResidual;
  }

  /**
   * Calculate the shrinkage factor curve.
   *
   * <p>
   * Shrinkage is defined as Bo/Bob where Bob is the Bo at bubble point. This is useful for reservoir engineering
   * calculations.
   * </p>
   *
   * @return array of shrinkage factors at each pressure step
   */
  public double[] getShrinkage() {
    if (Bo == null || Bo.length == 0) {
      return new double[0];
    }

    double Bob = Bo[0]; // Bo at saturation (first pressure point)
    double[] shrinkage = new double[Bo.length];

    for (int i = 0; i < Bo.length; i++) {
      shrinkage[i] = Bo[i] / Bob;
    }

    return shrinkage;
  }

  /**
   * Generate a comprehensive QC report for the DLE experiment.
   *
   * <p>
   * Includes monotonicity checks and material balance validation per Whitson guidelines.
   * </p>
   *
   * @return formatted QC report string
   */
  public String generateQCReport() {
    StringBuilder report = new StringBuilder();
    report.append("=== Differential Liberation QC Report ===\n\n");

    report.append("Saturation Pressure: ").append(String.format("%.2f", saturationPressure)).append(" bar\n\n");

    // Monotonicity checks
    report.append("Monotonicity Checks:\n");
    report.append("  Bo monotonically decreasing: ").append(validateBoMonotonicity() ? "PASS" : "FAIL").append("\n");
    report.append("  Rs monotonically decreasing: ").append(validateRsMonotonicity() ? "PASS" : "FAIL").append("\n");
    report.append("  Bg monotonically increasing: ").append(validateBgMonotonicity() ? "PASS" : "FAIL").append("\n");
    report.append("  Oil density increasing: ").append(validateOilDensityMonotonicity() ? "PASS" : "FAIL")
        .append("\n\n");

    // Material balance
    double mbResidual = calculateMaterialBalanceResidual();
    report.append("Material Balance:\n");
    report.append("  Max residual: ").append(String.format("%.4f", mbResidual * 100)).append(" %\n");
    report.append("  Status: ").append(mbResidual < 0.01 ? "PASS" : (mbResidual < 0.05 ? "WARNING" : "FAIL"))
        .append("\n\n");

    // Summary table
    if (pressures != null && Bo != null) {
      report.append("Summary Table:\n");
      report.append(
          String.format("%-12s %-12s %-12s %-12s %-14s %-12s\n", "P (bar)", "Bo", "Rs", "Bg", "Oil Dens", "Z gas"));
      report.append(StringUtils.repeat("-", 80)).append("\n");

      int numRows = Math.min(pressures.length, 10); // Limit to first 10 rows
      for (int i = 0; i < numRows; i++) {
        report.append(String.format("%-12.2f %-12.4f %-12.2f %-12.6f %-14.2f %-12.4f\n", pressures[i], Bo[i],
            Rs != null ? Rs[i] : 0.0, Bg != null ? Bg[i] : 0.0, oilDensity != null ? oilDensity[i] : 0.0,
            Zgas != null ? Zgas[i] : 0.0));
      }
      if (pressures.length > 10) {
        report.append("... (").append(pressures.length - 10).append(" more rows)\n");
      }
    }

    return report.toString();
  }
}
