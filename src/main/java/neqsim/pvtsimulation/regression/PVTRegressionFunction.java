package neqsim.pvtsimulation.regression;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import org.apache.commons.lang3.SerializationUtils;
import neqsim.pvtsimulation.simulation.ConstantMassExpansion;
import neqsim.pvtsimulation.simulation.ConstantVolumeDepletion;
import neqsim.pvtsimulation.simulation.DifferentialLiberation;
import neqsim.statistics.parameterfitting.nonlinearparameterfitting.LevenbergMarquardtFunction;
import neqsim.thermo.system.SystemInterface;

/**
 * Objective function for PVT regression using Levenberg-Marquardt optimization.
 *
 * <p>
 * This function computes the calculated value for a given experimental data point using the current parameter values.
 * The Levenberg-Marquardt algorithm minimizes the sum of squared residuals between calculated and experimental values.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public class PVTRegressionFunction extends LevenbergMarquardtFunction {
  private SystemInterface baseFluid;
  private List<RegressionParameterConfig> parameterConfigs;
  private EnumMap<ExperimentType, Double> experimentWeights;
  private List<DepletionExperiment> depletionExperiments = new ArrayList<>();

  /**
   * Create a PVT regression function.
   *
   * @param baseFluid the base fluid to tune
   * @param parameterConfigs list of parameter configurations
   * @param experimentWeights weights for each experiment type
   */
  public PVTRegressionFunction(SystemInterface baseFluid, List<RegressionParameterConfig> parameterConfigs,
      EnumMap<ExperimentType, Double> experimentWeights) {
    this.baseFluid = SerializationUtils.clone(baseFluid);
    this.parameterConfigs = new ArrayList<>(parameterConfigs);
    this.experimentWeights = experimentWeights;
    this.params = new double[parameterConfigs.size()];
  }

  /**
   * Set parameter bounds.
   *
   * @param bounds 2D array [nParams][2] with [lower, upper] bounds
   */
  @Override
  public void setBounds(double[][] bounds) {
    this.bounds = bounds;
  }

  /** {@inheritDoc} */
  @Override
  public PVTRegressionFunction clone() {
    PVTRegressionFunction cloned = (PVTRegressionFunction) super.clone();
    cloned.parameterConfigs = new ArrayList<>(parameterConfigs);
    cloned.experimentWeights = new EnumMap<>(experimentWeights);
    // Protocols own immutable model snapshots and synchronized caches; observation clones share their results.
    cloned.depletionExperiments = new ArrayList<>(depletionExperiments);
    if (this.params != null) {
      cloned.params = new double[this.params.length];
      System.arraycopy(this.params, 0, cloned.params, 0, this.params.length);
    }
    if (this.bounds != null) {
      cloned.bounds = new double[this.bounds.length][2];
      for (int i = 0; i < this.bounds.length; i++) {
        cloned.bounds[i][0] = this.bounds[i][0];
        cloned.bounds[i][1] = this.bounds[i][1];
      }
    }
    return cloned;
  }

  /**
   * Register one complete isothermal CVD or DLE experiment before cloning its observation functions.
   *
   * <p>
   * Each registration has its own model snapshot and ordered schedule. DLE retains its common final residual oil
   * reference at 288.15 K and 1.01325 bara. Successful full-experiment results are shared across cloned observations
   * for the same exact fitting-parameter vector, with at most eight cached vectors per experiment.
   * </p>
   *
   * @param type CVD or DLE
   * @param pressures complete ordered pressure schedule in bara
   * @param temperature isothermal experiment temperature in K
   * @return experiment index for dependentValues[4], with the original row index in dependentValues[5]
   * @throws IllegalArgumentException if the protocol is malformed
   */
  public int registerDepletionExperiment(ExperimentType type, double[] pressures, double temperature) {
    DepletionExperiment experiment = new DepletionExperiment(type, pressures, temperature, baseFluid, parameterConfigs);
    depletionExperiments.add(experiment);
    return depletionExperiments.size() - 1;
  }

  /**
   * Calculate the value for a given experimental data point.
   *
   * <p>
   * The dependentValues array contains:
   * <ul>
   * <li>[0] = pressure (bar)</li>
   * <li>[1] = temperature (K)</li>
   * <li>[2] = experiment type ordinal</li>
   * <li>[3] = property index (0=primary, 1=secondary, etc.)</li>
   * <li>[4] = registered depletion experiment index, or reservoir temperature for separator tests</li>
   * <li>[5] = original depletion row index</li>
   * </ul>
   * Four-entry CVD/DLE arrays explicitly describe independent single-pressure experiments for compatibility; use a
   * registered six-entry observation for a full depletion history. Five-entry depletion observations are invalid.
   *
   * @param dependentValues array of dependent values for this data point
   * @return calculated value for a supported regression target
   * @throws IllegalArgumentException if the array is incomplete or the experiment ordinal is not a valid integer
   * @throws UnsupportedOperationException if the experiment protocol is not implemented for regression
   */
  @Override
  public double calcValue(double[] dependentValues) {
    ExperimentType experimentType = validateExperimentType(dependentValues);
    if ((experimentType == ExperimentType.CVD || experimentType == ExperimentType.DLE) && dependentValues.length != 4) {
      if (dependentValues.length != 6) {
        throw new IllegalArgumentException("Depletion observations require four singleton or six protocol entries");
      }
      int experiment = exactIndex(dependentValues[4], "experiment");
      int row = exactIndex(dependentValues[5], "row");
      int property = exactIndex(dependentValues[3], "property");
      if (experiment >= depletionExperiments.size()) {
        throw new IllegalArgumentException("Unknown depletion experiment index: " + experiment);
      }
      return depletionExperiments.get(experiment).value(experimentType, dependentValues[0], dependentValues[1], row,
          property, params);
    }

    // Apply current parameters to a cloned fluid
    SystemInterface tunedFluid = SerializationUtils.clone(baseFluid);
    for (int i = 0; i < parameterConfigs.size(); i++) {
      RegressionParameter param = parameterConfigs.get(i).getParameter();
      param.applyToFluid(tunedFluid, params[i]);
    }
    tunedFluid.init(0);
    tunedFluid.init(1);

    // Parse dependent values
    double pressure = dependentValues[0];
    double temperature = dependentValues[1];
    int propertyIndex = (int) dependentValues[3];

    // Calculate appropriate property based on experiment type
    switch (experimentType) {
    case CCE:
      return calculateCCEValue(tunedFluid, pressure, temperature, propertyIndex);
    case CVD:
      return calculateCVDValue(tunedFluid, pressure, temperature, propertyIndex);
    case DLE:
      return calculateDLEValue(tunedFluid, pressure, temperature, propertyIndex);
    case SEPARATOR:
      double reservoirTemperature = dependentValues.length > 4 ? dependentValues[4] : temperature;
      return calculateSeparatorValue(tunedFluid, pressure, temperature, propertyIndex, reservoirTemperature);
    case VISCOSITY:
      return calculateViscosityValue(tunedFluid, pressure, temperature, propertyIndex);
    default:
      throw new IllegalStateException("No calculation dispatch for supported PVT regression target " + experimentType);
    }
  }

  /**
   * Decode a nonnegative integer identity without truncation.
   *
   * @param value public observation value
   * @param name identity name for diagnostics
   * @return exact integer index
   * @throws IllegalArgumentException if the value is not an integer index
   */
  private static int exactIndex(double value, String name) {
    if (!Double.isFinite(value) || value < 0.0 || value != Math.rint(value) || value > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("Invalid depletion " + name + " index: " + value);
    }
    return (int) value;
  }

  /**
   * Validates the target before cloning fluids, applying fitting parameters or starting calculations.
   *
   * @param dependentValues public dependent-variable array
   * @return implemented regression experiment type
   * @throws IllegalArgumentException if the array or ordinal is malformed
   * @throws UnsupportedOperationException if the target has no implemented regression protocol
   */
  private ExperimentType validateExperimentType(double[] dependentValues) {
    if (dependentValues == null || dependentValues.length < 4) {
      throw new IllegalArgumentException(
          "PVT regression requires pressure, temperature, experiment ordinal and property index");
    }
    double ordinal = dependentValues[2];
    ExperimentType[] types = ExperimentType.values();
    if (!Double.isFinite(ordinal) || ordinal != Math.rint(ordinal) || ordinal < 0.0 || ordinal >= types.length) {
      throw new IllegalArgumentException("Invalid PVT regression experiment ordinal: " + ordinal);
    }
    ExperimentType type = types[(int) ordinal];
    switch (type) {
    case CCE:
    case CVD:
    case DLE:
    case SEPARATOR:
    case VISCOSITY:
      return type;
    default:
      throw new UnsupportedOperationException("PVT regression target " + type
          + " is not implemented; supported targets are CCE, CVD, DLE, SEPARATOR and VISCOSITY");
    }
  }

  /**
   * Calculate CCE property value.
   */
  private double calculateCCEValue(SystemInterface fluid, double pressure, double temperature, int propertyIndex) {
    ConstantMassExpansion cme = new ConstantMassExpansion(fluid);
    cme.setPressures(new double[] {pressure});
    cme.setTemperature(temperature, "K");
    cme.runCalc();
    if (!cme.isSaturationPointFound()) {
      throw new IllegalStateException(
          "PVT regression needs a CCE saturation pressure, but the trial fluid has none between 1 and 1000 bara at "
              + temperature + " K");
    }

    switch (propertyIndex) {
    case 0: // Relative volume
      double[] relVol = cme.getRelativeVolume();
      return relVol != null && relVol.length > 0 ? relVol[0] : 1.0;
    case 1: // Y-factor
      double[] yFactor = cme.getYfactor();
      return yFactor != null && yFactor.length > 0 ? yFactor[0] : 1.0;
    default:
      return 1.0;
    }
  }

  /**
   * Calculate CVD property value.
   */
  private double calculateCVDValue(SystemInterface fluid, double pressure, double temperature, int propertyIndex) {
    ConstantVolumeDepletion cvd = new ConstantVolumeDepletion(fluid);
    cvd.setPressures(new double[] {pressure});
    cvd.setTemperature(temperature, "K");
    cvd.runCalc();

    switch (propertyIndex) {
    case 0: // Liquid dropout
      double[] liquidVol = cvd.getLiquidRelativeVolume();
      return liquidVol != null && liquidVol.length > 0 ? liquidVol[0] : 0.0;
    case 1: // Z-factor
      double[] zGas = cvd.getZgas();
      return zGas != null && zGas.length > 0 ? zGas[0] : 1.0;
    default:
      return 0.0;
    }
  }

  /**
   * Calculate DLE property value.
   *
   * @param fluid the thermodynamic system to use for calculation
   * @param pressure the pressure in bara
   * @param temperature the temperature in Kelvin
   * @param propertyIndex the property index (0=Rs, 1=Bo, 2=Oil density)
   * @return the calculated DLE property value
   */
  private double calculateDLEValue(SystemInterface fluid, double pressure, double temperature, int propertyIndex) {
    DifferentialLiberation dle = new DifferentialLiberation(fluid);
    dle.setPressures(new double[] {pressure});
    dle.setTemperature(temperature, "K");
    dle.runCalc();

    switch (propertyIndex) {
    case 0: // Rs
      double[] rs = dle.getRs();
      return rs != null && rs.length > 0 ? rs[0] : 0.0;
    case 1: // Bo
      double[] bo = dle.getBo();
      return bo != null && bo.length > 0 ? bo[0] : 1.0;
    case 2: // Oil density
      double[] density = dle.getOilDensity();
      return density != null && density.length > 0 ? density[0] : 800.0;
    default:
      return 0.0;
    }
  }

  /**
   * Calculate separator test property value.
   *
   * @param fluid the thermodynamic system to use for calculation
   * @param separatorPressure the separator pressure in bara
   * @param separatorTemperature the separator temperature in Kelvin
   * @param propertyIndex the property index (0=GOR, etc.)
   * @param reservoirTemperature the reservoir temperature in Kelvin
   * @return the calculated separator property value
   */
  private double calculateSeparatorValue(SystemInterface fluid, double separatorPressure, double separatorTemperature,
      int propertyIndex, double reservoirTemperature) {
    // Clone fluid and set reservoir conditions first
    SystemInterface reservoirFluid = fluid.clone();
    reservoirFluid.setTemperature(reservoirTemperature);
    reservoirFluid.setPressure(500); // High pressure for reservoir
    reservoirFluid.init(0);
    reservoirFluid.init(1);

    // Flash to separator conditions
    SystemInterface sepFluid = reservoirFluid.clone();
    sepFluid.setTemperature(separatorTemperature);
    sepFluid.setPressure(separatorPressure);
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations thermoOps = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          sepFluid);
      thermoOps.TPflash();
    } catch (Exception e) {
      return 0.0;
    }

    sepFluid.initPhysicalProperties();

    switch (propertyIndex) {
    case 0: // GOR
      if (sepFluid.getNumberOfPhases() > 1) {
        double gasVol = sepFluid.getPhase(0).getVolume(); // Gas phase
        double oilVol = sepFluid.getPhase(1).getVolume(); // Oil phase
        return gasVol / oilVol;
      }
      return 0.0;
    case 1: // Bo
      if (sepFluid.getNumberOfPhases() > 1) {
        double oilVolRes = reservoirFluid.getPhase(1).getVolume();
        double oilVolStd = sepFluid.getPhase(1).getVolume();
        return oilVolRes / oilVolStd;
      }
      return 1.0;
    default:
      return 0.0;
    }
  }

  /**
   * Calculate viscosity property value.
   *
   * @param fluid the thermodynamic system to use for calculation
   * @param pressure the pressure in bara
   * @param temperature the temperature in Kelvin
   * @param propertyIndex phase index mapping, 0=gas, 1=oil/liquid, 2=aqueous/water, 3=phase zero
   * @return calculated dynamic viscosity in Pa s
   */
  private double calculateViscosityValue(SystemInterface fluid, double pressure, double temperature,
      int propertyIndex) {
    fluid.setTemperature(temperature);
    fluid.setPressure(pressure);
    try {
      neqsim.thermodynamicoperations.ThermodynamicOperations thermoOps = new neqsim.thermodynamicoperations.ThermodynamicOperations(
          fluid);
      thermoOps.TPflash();
      fluid.initProperties();
    } catch (Exception e) {
      return 0.0;
    }

    switch (propertyIndex) {
    case 0:
      return fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getPhysicalProperties().getViscosity() : 0.0;
    case 1:
      if (fluid.hasPhaseType("oil")) {
        return fluid.getPhase("oil").getPhysicalProperties().getViscosity();
      }
      return fluid.hasPhaseType("liquid") ? fluid.getPhase("liquid").getPhysicalProperties().getViscosity() : 0.0;
    case 2:
      if (fluid.hasPhaseType("aqueous")) {
        return fluid.getPhase("aqueous").getPhysicalProperties().getViscosity();
      }
      return fluid.hasPhaseType("water") ? fluid.getPhase("water").getPhysicalProperties().getViscosity() : 0.0;
    default:
      return fluid.getPhase(0).getPhysicalProperties().getViscosity();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setFittingParams(int i, double value) {
    // Apply bounds
    if (bounds != null && i < bounds.length) {
      value = Math.max(bounds[i][0], Math.min(bounds[i][1], value));
    }
    params[i] = value;
  }
}
