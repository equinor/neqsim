package neqsim.process.equipment.diffpressure;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleUnaryOperator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.measurementdevice.ExpansibilityModel;
import neqsim.process.measurementdevice.NozzleFlowMeter;
import neqsim.process.measurementdevice.OrificeFlowMeter;
import neqsim.process.measurementdevice.OrificeFlowMeter.TappingArrangement;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Utility for calculating mass flow rates from differential pressure devices using NeqSim thermodynamic properties. The
 * implementation mirrors the calculation logic used in the tilstandomatic flow calculation tool.
 *
 * <p>
 * The orifice (D and D/2 tappings) and nozzle (ISA 1932) options use the ISO 5167 formulas of {@link OrificeFlowMeter}
 * and {@link NozzleFlowMeter}. The Annubar option uses the equations and sensor constants of the Rosemount 485 Annubar
 * Flow Handbook (00809-0100-1191, May 2006), Equations 2-3 and 2-6 to 2-8 and Tables 2-6 and 2-7.
 * </p>
 *
 * @author NeqSim Development Team
 * @version 1.1
 */
public final class DifferentialPressureFlowCalculator {
  private static final Logger logger = LogManager.getLogger(DifferentialPressureFlowCalculator.class);

  private static final double DEFAULT_STANDARD_PRESSURE_BARA = 1.0125;
  private static final double DEFAULT_STANDARD_TEMPERATURE_K = 273.15 + 15.0;
  private static final double BARG_TO_BARA_OFFSET = 1.0125;
  private static final double BAR_TO_PA = 1.0e5;
  private static final double CELSIUS_TO_KELVIN = 273.15;
  private static final int CONVERGING_MASS_COUNT_MAX = 100;
  /** Relative change of the mass flow at which the Reynolds-number iteration stops. */
  private static final double MASS_FLOW_TOLERANCE = 1.0e-10;
  /** Largest dp / p1 for which the ISO 5167 expansibility factors are valid. */
  private static final double MAX_PRESSURE_DROP_RATIO = 0.25;

  /** Annubar 485 constant C1 for sensor sizes 1, 2 and 3. */
  private static final double[] ANNUBAR_C1 = {-1.515, -1.492, -1.5856};
  /** Annubar 485 constant C2 for sensor sizes 1, 2 and 3. */
  private static final double[] ANNUBAR_C2 = {1.4229, 1.4179, 1.3318};
  /** Annubar 485 probe width in mm for sensor sizes 1, 2 and 3. */
  private static final double[] ANNUBAR_PROBE_WIDTH_MM = {14.986, 26.924, 49.15};
  /** Lowest rod Reynolds number for Annubar 485 sensor sizes 1, 2 and 3. */
  private static final double[] ANNUBAR_MIN_ROD_REYNOLDS = {6000.0, 12500.0, 25000.0};

  private static final Map<String, Double> DEFAULT_DISCHARGE_COEFFICIENTS;

  static {
    Map<String, Double> coefficients = new HashMap<>();
    coefficients.put("Venturi", 0.985);
    coefficients.put("V-Cone", 0.82);
    DEFAULT_DISCHARGE_COEFFICIENTS = Collections.unmodifiableMap(coefficients);
  }

  private static final String[] DEFAULT_COMPONENTS = {"H2O", "N2", "CO2", "C1", "C2", "C3", "iC4", "nC4", "iC5", "nC5",
      "C6"};

  private static final double[] DEFAULT_FRACTIONS = {0, 0, 0, 80, 10, 10, 0, 0, 0, 0, 0};

  private DifferentialPressureFlowCalculator() {
    // Utility class
  }

  /**
   * Result container for the differential pressure flow calculation.
   */
  public static final class FlowCalculationResult {
    private final double[] massFlowKgPerHour;
    private final double[] volumetricFlowM3PerHour;
    private final double[] standardFlowMSm3PerDay;
    private final double[] molecularWeightGPerMol;
    private final boolean validityChecked;
    private final List<List<String>> validityViolations;

    /**
     * Creates a result.
     *
     * @param massFlowKgPerHour mass flow in kg/h
     * @param volumetricFlowM3PerHour actual volumetric flow in m3/h
     * @param standardFlowMSm3PerDay standard volumetric flow in MSm3/day
     * @param molecularWeightGPerMol molecular weight in g/mol
     * @param validityChecked true when the limits of use were checked for this device type
     * @param validityViolations one list of messages for each point
     */
    FlowCalculationResult(double[] massFlowKgPerHour, double[] volumetricFlowM3PerHour, double[] standardFlowMSm3PerDay,
        double[] molecularWeightGPerMol, boolean validityChecked, List<List<String>> validityViolations) {
      this.massFlowKgPerHour = massFlowKgPerHour;
      this.volumetricFlowM3PerHour = volumetricFlowM3PerHour;
      this.standardFlowMSm3PerDay = standardFlowMSm3PerDay;
      this.molecularWeightGPerMol = molecularWeightGPerMol;
      this.validityChecked = validityChecked;
      this.validityViolations = Collections.unmodifiableList(validityViolations);
    }

    /**
     * Tells whether the limits of use were checked. They are checked for the types Orifice, Nozzle and Annubar.
     *
     * @return true when {@link #getValidityViolations()} covers the limits of use of the device type
     */
    public boolean isValidityChecked() {
      return validityChecked;
    }

    /**
     * Gets the limits of use that each point violates, such as Reynolds number, diameter and bore ratio. A point
     * without a result (NaN) also has a message. An empty list means that nothing was found, which only says something
     * when {@link #isValidityChecked()} is true.
     *
     * @return one unmodifiable list of messages for each point, in the order of the input
     */
    public List<List<String>> getValidityViolations() {
      return validityViolations;
    }

    /**
     * Gets the mass flow rate in kg/h.
     *
     * @return mass flow array
     */
    public double[] getMassFlowKgPerHour() {
      return Arrays.copyOf(massFlowKgPerHour, massFlowKgPerHour.length);
    }

    /**
     * Gets the actual volumetric flow rate in m3/h.
     *
     * @return volumetric flow array
     */
    public double[] getVolumetricFlowM3PerHour() {
      return Arrays.copyOf(volumetricFlowM3PerHour, volumetricFlowM3PerHour.length);
    }

    /**
     * Gets the standard volumetric flow rate in MSm3/day.
     *
     * @return standard volumetric flow array
     */
    public double[] getStandardFlowMSm3PerDay() {
      return Arrays.copyOf(standardFlowMSm3PerDay, standardFlowMSm3PerDay.length);
    }

    /**
     * Gets the molecular weight in g/mol.
     *
     * @return molecular weight array
     */
    public double[] getMolecularWeightGPerMol() {
      return Arrays.copyOf(molecularWeightGPerMol, molecularWeightGPerMol.length);
    }
  }

  /**
   * Calculates flow rates for the provided operating conditions.
   *
   * @param pressureBarg pressure values in barg
   * @param temperatureC temperature values in degrees Celsius
   * @param differentialPressureMbar differential pressure across restriction in mbar
   * @param flowType device type (Venturi, Orifice, ISA1932, V-Cone, DallTube, Annubar, Nozzle, Simplified,
   * Perrys-Orifice)
   * @param flowData geometry parameters: pipe diameter and bore, throat or cone diameter in mm, and optionally a
   * discharge coefficient (Venturi, V-Cone); for the Annubar pipe diameter in mm and sensor size 1, 2 or 3; for
   * Simplified the flow factor
   * @param components gas component names
   * @param fractions component fractions (mole basis)
   * @param normalizeFractions whether to normalise the composition fractions
   * @return flow calculation result
   */
  public static FlowCalculationResult calculate(double[] pressureBarg, double[] temperatureC,
      double[] differentialPressureMbar, String flowType, double[] flowData, List<String> components,
      double[] fractions, boolean normalizeFractions) {
    Objects.requireNonNull(pressureBarg, "pressureBarg");
    Objects.requireNonNull(temperatureC, "temperatureC");
    Objects.requireNonNull(differentialPressureMbar, "differentialPressureMbar");

    if (pressureBarg.length != temperatureC.length || pressureBarg.length != differentialPressureMbar.length) {
      throw new IllegalArgumentException("Pressure, temperature and dp arrays must have same length");
    }

    double[] validatedFlowData = flowData != null ? Arrays.copyOf(flowData, flowData.length)
        : new double[] {300.0, 200.0, 0.9};

    List<String> componentList = components != null && !components.isEmpty() ? components
        : Arrays.asList(DEFAULT_COMPONENTS.clone());
    double[] fractionArray = fractions != null && fractions.length > 0 ? Arrays.copyOf(fractions, fractions.length)
        : Arrays.copyOf(DEFAULT_FRACTIONS, DEFAULT_FRACTIONS.length);

    if (componentList.size() != fractionArray.length) {
      throw new IllegalArgumentException("Component and fraction list must have same length");
    }

    double[] massFlowKgPerHour = new double[pressureBarg.length];
    double[] volumetricFlowM3PerHour = new double[pressureBarg.length];
    double[] standardFlowMSm3PerDay = new double[pressureBarg.length];
    double[] molecularWeightGPerMol = new double[pressureBarg.length];

    SystemInterface baseSystem = createBaseSystem(componentList, fractionArray, normalizeFractions);
    double molecularWeight = baseSystem.getMolarMass() * 1000.0;

    SystemInterface actualSystem = baseSystem.clone();
    SystemInterface standardSystem = baseSystem.clone();
    SystemInterface zeroPressureSystem = baseSystem.clone();

    double standardDensity = calculateStandardDensity(standardSystem);

    double[] pressurePa = new double[pressureBarg.length];
    double[] density = new double[pressureBarg.length];
    double[] viscosity = new double[pressureBarg.length];
    double[] kappa = new double[pressureBarg.length];
    double[] dpPa = new double[pressureBarg.length];

    for (int i = 0; i < pressureBarg.length; i++) {
      double pressureAbar = pressureBarg[i] + BARG_TO_BARA_OFFSET;
      double temperatureKelvin = temperatureC[i] + CELSIUS_TO_KELVIN;
      double absolutePressurePa = pressureAbar * BAR_TO_PA;
      double differentialPressurePa = differentialPressureMbar[i] * 100.0;

      setState(actualSystem, temperatureKelvin, pressureAbar);
      density[i] = actualSystem.getDensity("kg/m3");
      viscosity[i] = actualSystem.getViscosity("kg/msec");

      setState(zeroPressureSystem, temperatureKelvin, DEFAULT_STANDARD_PRESSURE_BARA);
      kappa[i] = zeroPressureSystem.getGamma();

      pressurePa[i] = absolutePressurePa;
      dpPa[i] = differentialPressurePa;
      molecularWeightGPerMol[i] = molecularWeight;
    }

    List<List<String>> violations = new ArrayList<>(pressureBarg.length);
    for (int i = 0; i < pressureBarg.length; i++) {
      violations.add(new ArrayList<>());
    }
    double[] calculatedMassFlow = calculateMassFlow(flowType, validatedFlowData, pressurePa, density, viscosity, kappa,
        dpPa, violations);
    logViolations(flowType, violations);

    for (int i = 0; i < pressureBarg.length; i++) {
      massFlowKgPerHour[i] = calculatedMassFlow[i];
      volumetricFlowM3PerHour[i] = density[i] != 0.0 ? calculatedMassFlow[i] / density[i] : Double.NaN;
      standardFlowMSm3PerDay[i] = standardDensity != 0.0 ? calculatedMassFlow[i] / standardDensity * 24.0 / 1.0e6
          : Double.NaN;
    }

    return new FlowCalculationResult(massFlowKgPerHour, volumetricFlowM3PerHour, standardFlowMSm3PerDay,
        molecularWeightGPerMol, isValidityChecked(normaliseFlowType(flowType)), freeze(violations));
  }

  /**
   * Tells whether the limits of use are checked for a device type.
   *
   * @param flowType normalised device type
   * @return true for the types with a check
   */
  private static boolean isValidityChecked(String flowType) {
    return "Orifice".equals(flowType) || "Nozzle".equals(flowType) || "Annubar".equals(flowType);
  }

  /**
   * Makes the message list of each point unmodifiable.
   *
   * @param violations messages for each point
   * @return new list with unmodifiable lists
   */
  private static List<List<String>> freeze(List<List<String>> violations) {
    List<List<String>> frozen = new ArrayList<>(violations.size());
    for (List<String> pointViolations : violations) {
      frozen.add(Collections.unmodifiableList(pointViolations));
    }
    return frozen;
  }

  /**
   * Writes one warning for a calculation with points outside the limits of use. One line is enough, because a time
   * series can have many thousand points.
   *
   * @param flowType device type as given by the user
   * @param violations messages for each point
   */
  private static void logViolations(String flowType, List<List<String>> violations) {
    int affectedPoints = 0;
    String firstMessage = "";
    for (List<String> pointViolations : violations) {
      if (!pointViolations.isEmpty()) {
        if (affectedPoints == 0) {
          firstMessage = String.join("; ", pointViolations);
        }
        affectedPoints++;
      }
    }
    if (affectedPoints > 0) {
      logger.warn("{}: {} of {} points are outside the limits of use. First: {}", flowType, affectedPoints,
          violations.size(), firstMessage);
    }
  }

  /**
   * Convenience overload using default composition and normalisation.
   *
   * @param pressureBarg pressure values in barg
   * @param temperatureC temperature values in degrees Celsius
   * @param differentialPressureMbar differential pressure across restriction in mbar
   * @param flowType device type (Venturi, Orifice, ISA1932, V-Cone, DallTube, Annubar, Nozzle, Simplified,
   * Perrys-Orifice)
   * @param flowData geometry parameters: pipe diameter and bore, throat or cone diameter in mm, and optionally a
   * discharge coefficient (Venturi, V-Cone); for the Annubar pipe diameter in mm and sensor size 1, 2 or 3; for
   * Simplified the flow factor
   * @return flow calculation result
   */
  public static FlowCalculationResult calculate(double[] pressureBarg, double[] temperatureC,
      double[] differentialPressureMbar, String flowType, double[] flowData) {
    return calculate(pressureBarg, temperatureC, differentialPressureMbar, flowType, flowData, null, null, true);
  }

  /**
   * Convenience overload with default flow data and composition.
   *
   * @param pressureBarg pressure values in barg
   * @param temperatureC temperature values in degrees Celsius
   * @param differentialPressureMbar differential pressure across restriction in mbar
   * @param flowType device type (Venturi, Orifice, ISA1932, V-Cone, DallTube, Annubar, Nozzle, Simplified,
   * Perrys-Orifice)
   * @return flow calculation result
   */
  public static FlowCalculationResult calculate(double[] pressureBarg, double[] temperatureC,
      double[] differentialPressureMbar, String flowType) {
    return calculate(pressureBarg, temperatureC, differentialPressureMbar, flowType, null, null, null, true);
  }

  private static SystemInterface createBaseSystem(List<String> components, double[] fractions, boolean normalize) {
    double[] composition = Arrays.copyOf(fractions, fractions.length);
    if (normalize) {
      double sum = 0.0;
      for (double value : composition) {
        sum += value;
      }
      if (sum <= 0.0) {
        throw new IllegalArgumentException("Composition sum must be greater than zero");
      }
      for (int i = 0; i < composition.length; i++) {
        composition[i] = composition[i] / sum;
      }
    }

    SystemInterface system = new SystemSrkEos(DEFAULT_STANDARD_TEMPERATURE_K, DEFAULT_STANDARD_PRESSURE_BARA);
    for (int i = 0; i < components.size(); i++) {
      system.addComponent(components.get(i), composition[i]);
    }

    system.createDatabase(true);
    system.setMixingRule(2);
    system.init(0);
    system.init(1);
    system.initPhysicalProperties();

    return system;
  }

  private static double calculateStandardDensity(SystemInterface standardSystem) {
    setState(standardSystem, DEFAULT_STANDARD_TEMPERATURE_K, DEFAULT_STANDARD_PRESSURE_BARA);
    return standardSystem.getDensity("kg/m3");
  }

  private static void setState(SystemInterface system, double temperatureK, double pressureAbar) {
    system.setTemperature(temperatureK);
    system.setPressure(pressureAbar, "bara");
    system.init(0);
    system.init(1);
    system.initPhysicalProperties();
  }

  /**
   * Selects the equation for the device type and calculates the mass flow for all points.
   *
   * @param flowTypeRaw device type as given by the user
   * @param flowData geometry parameters
   * @param p upstream pressure in Pa
   * @param rho density in kg/m3
   * @param mu viscosity in kg/(m s)
   * @param kappa isentropic exponent
   * @param dp differential pressure in Pa
   * @param violations receives the messages for each point
   * @return mass flow in kg/h
   */
  private static double[] calculateMassFlow(String flowTypeRaw, double[] flowData, double[] p, double[] rho,
      double[] mu, double[] kappa, double[] dp, List<List<String>> violations) {
    String flowType = normaliseFlowType(flowTypeRaw);
    checkGeometry(flowType, flowData);
    double dischargeCoefficient = resolveDischargeCoefficient(flowType, flowData);

    double[] result;
    switch (flowType) {
    case "Venturi":
      result = calcVenturi(dp, p, rho, kappa, flowData[0] / 1000.0, flowData[1] / 1000.0, dischargeCoefficient);
      break;
    case "Orifice":
      result = calcOrifice(dp, p, rho, kappa, mu, flowData[0], flowData[1], violations);
      break;
    case "V-Cone":
      result = calcVCone(dp, p, rho, kappa, flowData[0] / 1000.0, flowData[1] / 1000.0, dischargeCoefficient);
      break;
    case "DallTube":
      result = calcDallTube(dp, p, rho, kappa, flowData[0] / 1000.0, flowData[1] / 1000.0);
      break;
    case "Annubar":
      result = calcAnnubar(dp, p, rho, kappa, mu, flowData[0], flowData[1], violations);
      break;
    case "Nozzle":
      result = calcNozzle(dp, p, rho, kappa, mu, flowData[0], flowData[1], violations);
      break;
    case "Simplified":
      result = calcSimplified(dp, rho, flowData);
      break;
    case "Perrys-Orifice":
      result = calcPerrysOrifice(p, dp, rho, flowData[0] / 1000.0, flowData[1] / 1000.0, kappa);
      break;
    case "ISA1932":
      throw new UnsupportedOperationException("ISA1932 calculation is not implemented in this calculator");
    default:
      throw new IllegalArgumentException("Unsupported flow type: " + flowTypeRaw);
    }

    return result;
  }

  /**
   * Stops when the diameters in flowData can not belong to a real meter.
   *
   * @param flowType normalised device type
   * @param flowData geometry parameters; pipe diameter and bore, throat or cone diameter in mm, or pipe diameter in mm
   * and sensor size for the Annubar
   */
  private static void checkGeometry(String flowType, double[] flowData) {
    if ("Simplified".equals(flowType)) {
      return;
    }
    if (flowData.length < 2) {
      throw new IllegalArgumentException("FlowData must have at least two values when FlowType=" + flowType);
    }
    if (!(flowData[0] > 0.0) || Double.isInfinite(flowData[0])) {
      throw new IllegalArgumentException("FlowData[0], the pipe diameter in mm, must be positive: " + flowData[0]);
    }
    if (!"Annubar".equals(flowType) && !(flowData[1] > 0.0 && flowData[1] < flowData[0])) {
      throw new IllegalArgumentException("FlowData[1], the smaller diameter in mm, must be between 0 and the pipe "
          + "diameter " + flowData[0] + ": " + flowData[1]);
    }
  }

  private static String normaliseFlowType(String flowTypeRaw) {
    if (flowTypeRaw == null) {
      return "Venturi";
    }
    String key = flowTypeRaw.trim();
    if (key.isEmpty()) {
      return "Venturi";
    }
    Map<String, String> lookup = new HashMap<>();
    lookup.put("VENTURI", "Venturi");
    lookup.put("ORIFICE", "Orifice");
    lookup.put("ISA1932", "ISA1932");
    lookup.put("V-CONE", "V-Cone");
    lookup.put("V CONE", "V-Cone");
    lookup.put("DALLTUBE", "DallTube");
    lookup.put("DALL TUBE", "DallTube");
    lookup.put("ANNUBAR", "Annubar");
    lookup.put("NOZZLE", "Nozzle");
    lookup.put("SIMPLIFIED", "Simplified");
    lookup.put("PERRYS-ORIFICE", "Perrys-Orifice");
    lookup.put("PERRYS ORIFICE", "Perrys-Orifice");
    String upperKey = key.toUpperCase(Locale.ROOT);
    return lookup.getOrDefault(upperKey, key);
  }

  private static double resolveDischargeCoefficient(String flowType, double[] flowData) {
    double candidate = flowData.length > 2 ? flowData[2] : Double.NaN;
    if (Double.isFinite(candidate) && candidate >= 0.4 && candidate <= 1.0) {
      return candidate;
    }
    return DEFAULT_DISCHARGE_COEFFICIENTS.getOrDefault(flowType, 0.985);
  }

  private static double[] calcVenturi(double[] dp, double[] p, double[] rho, double[] kappa, double D, double d,
      double C) {
    double beta = d / D;
    double beta4 = Math.pow(beta, 4.0);
    double betaTerm = Math.sqrt(Math.max(1.0 - beta4, 1e-30));
    double[] massFlow = new double[dp.length];
    for (int i = 0; i < dp.length; i++) {
      double tau = p[i] / (p[i] + dp[i]);
      double k = kappa[i];
      double tau2k = Math.pow(tau, 2.0 / k);
      double numerator = k * tau2k / (k - 1.0) * (1.0 - beta4) / (1.0 - beta4 * tau2k)
          * (1.0 - Math.pow(tau, (k - 1.0) / k)) / (1.0 - tau);
      double eps = Math.sqrt(Math.max(numerator, 0.0));
      double rootTerm = Math.sqrt(Math.max(dp[i] * rho[i] * 2.0, 0.0));
      double value = C / betaTerm * eps * Math.PI / 4.0 * d * d * rootTerm;
      massFlow[i] = tau == 1.0 ? 0.0 : value * 3600.0;
    }
    return massFlow;
  }

  /**
   * Calculates the flow through an orifice plate with D and D/2 tappings, ISO 5167-2.
   *
   * @param dp differential pressure in Pa
   * @param p upstream pressure in Pa
   * @param rho density in kg/m3
   * @param kappa isentropic exponent
   * @param mu viscosity in kg/(m s)
   * @param pipeDiameterMm pipe diameter in mm
   * @param boreDiameterMm bore diameter in mm
   * @param violations receives the messages for each point
   * @return mass flow in kg/h
   */
  private static double[] calcOrifice(double[] dp, double[] p, double[] rho, double[] kappa, double[] mu,
      double pipeDiameterMm, double boreDiameterMm, List<List<String>> violations) {
    TappingArrangement taps = TappingArrangement.D_AND_D_HALF;
    double beta = boreDiameterMm / pipeDiameterMm;
    DoubleUnaryOperator dischargeCoefficient = reynoldsD -> OrificeFlowMeter.calculateDischargeCoefficient(taps,
        pipeDiameterMm, beta, reynoldsD);
    double[] massFlow = new double[dp.length];
    for (int i = 0; i < dp.length; i++) {
      double epsilon = ExpansibilityModel.ORIFICE.calculate(dp[i], p[i], beta, kappa[i]);
      double kgPerSecond = solveMassFlow(dp[i], rho[i], mu[i], epsilon, pipeDiameterMm / 1000.0, beta,
          dischargeCoefficient, violations.get(i));
      double reynoldsD = pipeReynoldsNumber(kgPerSecond, mu[i], pipeDiameterMm / 1000.0);
      violations.get(i).addAll(OrificeFlowMeter.findLimitViolations(taps, pipeDiameterMm, boreDiameterMm, reynoldsD,
          dp[i] <= MAX_PRESSURE_DROP_RATIO * p[i]));
      massFlow[i] = kgPerSecond * 3600.0;
    }
    return massFlow;
  }

  /**
   * Solves the ISO 5167-1 flow equation for one point. The discharge coefficient depends on the Reynolds number, which
   * depends on the flow. The coefficient changes little with the flow, so putting the last flow back into the equation
   * converges in a few rounds. The stop criterion is relative, because a small meter can have a flow of a few grams per
   * second.
   *
   * @param dp differential pressure in Pa
   * @param rho density in kg/m3
   * @param mu viscosity in kg/(m s)
   * @param epsilon expansibility factor
   * @param pipeDiameter pipe diameter in m
   * @param beta diameter ratio
   * @param dischargeCoefficient discharge coefficient as a function of the pipe Reynolds number
   * @param violations receives a message when the point has no result or a negative differential pressure
   * @return mass flow in kg/s, 0.0 when the differential pressure is not positive, NaN when there is no solution
   */
  private static double solveMassFlow(double dp, double rho, double mu, double epsilon, double pipeDiameter,
      double beta, DoubleUnaryOperator dischargeCoefficient, List<String> violations) {
    if (dp <= 0.0) {
      if (dp < 0.0) {
        violations.add("dp = " + dp + " Pa is negative, flow set to zero");
      }
      return 0.0;
    }
    double boreDiameter = beta * pipeDiameter;
    double flowForUnitCoefficient = epsilon * Math.PI / 4.0 * boreDiameter * boreDiameter
        * Math.sqrt(2.0 * dp * rho / (1.0 - Math.pow(beta, 4.0)));
    double massFlow = flowForUnitCoefficient * dischargeCoefficient.applyAsDouble(1.0e6);
    for (int iteration = 0; iteration < CONVERGING_MASS_COUNT_MAX; iteration++) {
      double coefficient = dischargeCoefficient.applyAsDouble(pipeReynoldsNumber(massFlow, mu, pipeDiameter));
      double updatedMassFlow = flowForUnitCoefficient * coefficient;
      if (!(updatedMassFlow > 0.0) || Double.isInfinite(updatedMassFlow)) {
        break;
      }
      if (Math.abs(updatedMassFlow - massFlow) <= MASS_FLOW_TOLERANCE * updatedMassFlow) {
        return updatedMassFlow;
      }
      massFlow = updatedMassFlow;
    }
    violations.add("no flow found that satisfies the flow equation");
    return Double.NaN;
  }

  /**
   * Calculates the pipe Reynolds number.
   *
   * @param massFlow mass flow in kg/s
   * @param mu viscosity in kg/(m s)
   * @param pipeDiameter pipe diameter in m
   * @return Reynolds number, or NaN when there is no flow and hence nothing to check
   */
  private static double pipeReynoldsNumber(double massFlow, double mu, double pipeDiameter) {
    return massFlow > 0.0 ? 4.0 * massFlow / (Math.PI * mu * pipeDiameter) : Double.NaN;
  }

  private static double[] calcVCone(double[] dp, double[] p, double[] rho, double[] kappa, double D, double d,
      double C) {
    double[] massFlow = new double[dp.length];
    for (int i = 0; i < dp.length; i++) {
      double beta = Math.sqrt(1.0 - (d * d) / (D * D));
      double eps = 1.0 - (0.649 + 0.696 * Math.pow(beta, 4.0)) * dp[i] / (kappa[i] * p[i]);
      double rootTerm = Math.sqrt(Math.max(dp[i] * rho[i] * 2.0, 0.0));
      massFlow[i] = C / Math.sqrt(1.0 - Math.pow(beta, 4.0)) * eps * Math.PI / 4.0 * Math.pow(D * beta, 2.0) * rootTerm
          * 3600.0;
    }
    return massFlow;
  }

  private static double[] calcDallTube(double[] dp, double[] p, double[] rho, double[] kappa, double D, double d) {
    double[] massFlow = new double[dp.length];
    double beta = (d * 1000.0) / (D * 1000.0);
    double E = 1.0 / Math.sqrt(1.0 - Math.pow(beta, 4.0));
    double C1 = 1.046;
    double C2 = 1.094116;
    double C3 = 0.04518228;
    double C4 = 0.664843419;
    double C5 = 0.273529;
    double C = 0.5 * (C1 + Math.sqrt(C2 - 4.0 * (C3 * (Math.pow(beta * beta + 0.08, 2.0) / C4 - 1.0) + C5)));
    double N = 0.1264467;
    double Fa = 1.0;
    double A = N * Fa * C * E * beta * beta * Math.pow(D * 1000.0, 2.0);
    for (int i = 0; i < dp.length; i++) {
      double hw = dp[i] / 1000.0;
      double rootTerm = Math.sqrt(Math.max(hw * rho[i], 0.0));
      massFlow[i] = A * rootTerm;
    }
    return massFlow;
  }

  /**
   * Calculates the gas flow for an Annubar 485 averaging pitot tube.
   *
   * <p>
   * The probe blocks a part of the pipe area, B = 4 d / (pi D). The flow coefficient K follows from B and two constants
   * for each sensor size, and does not depend on the Reynolds number. The numerical constant 0.12645 converts to kg/h
   * from mm and kPa. The thermal expansion factor of the pipe is taken as one.
   * </p>
   *
   * @param dp differential pressure in Pa
   * @param p upstream pressure in Pa
   * @param rho density in kg/m3
   * @param kappa isentropic exponent
   * @param mu viscosity in kg/(m s)
   * @param pipeDiameterMm pipe diameter in mm
   * @param sensorSize sensor size 1, 2 or 3
   * @param violations receives the messages for each point
   * @return mass flow in kg/h
   */
  private static double[] calcAnnubar(double[] dp, double[] p, double[] rho, double[] kappa, double[] mu,
      double pipeDiameterMm, double sensorSize, List<List<String>> violations) {
    if (sensorSize != 1.0 && sensorSize != 2.0 && sensorSize != 3.0) {
      throw new IllegalArgumentException("FlowData[1] is the Annubar sensor size and must be 1, 2 or 3: " + sensorSize);
    }
    int size = (int) sensorSize - 1;
    double probeWidthMm = ANNUBAR_PROBE_WIDTH_MM[size];
    double blockage = 4.0 * probeWidthMm / (Math.PI * pipeDiameterMm);
    double openFraction = 1.0 - ANNUBAR_C2[size] * blockage;
    if (!(openFraction > 0.0)) {
      throw new IllegalArgumentException(
          "A pipe of " + pipeDiameterMm + " mm is too small for Annubar sensor size " + (size + 1));
    }
    double flowCoefficient = openFraction / Math.sqrt(1.0 - ANNUBAR_C1[size] * openFraction * openFraction);
    double expansionTerm = 0.31424 * (1.0 - blockage) * (1.0 - blockage) - 0.09484;
    double[] massFlow = new double[dp.length];
    for (int i = 0; i < dp.length; i++) {
      if (dp[i] < 0.0) {
        violations.get(i).add("dp = " + dp[i] + " Pa is negative, flow set to zero");
      }
      if (dp[i] <= 0.0) {
        continue;
      }
      double expansion = 1.0 - expansionTerm * dp[i] / (p[i] * kappa[i]);
      massFlow[i] = 0.12645 * flowCoefficient * pipeDiameterMm * pipeDiameterMm * expansion
          * Math.sqrt(rho[i] * dp[i] / 1000.0);
      // Reynolds number with the probe width as length and the mean velocity in the pipe.
      double rodReynolds = pipeReynoldsNumber(massFlow[i] / 3600.0, mu[i], pipeDiameterMm / 1000.0) * probeWidthMm
          / pipeDiameterMm;
      if (!(rodReynolds >= ANNUBAR_MIN_ROD_REYNOLDS[size])) {
        violations.get(i).add("rod Reynolds number = " + rodReynolds + " below " + ANNUBAR_MIN_ROD_REYNOLDS[size]);
      }
    }
    return massFlow;
  }

  /**
   * Calculates the flow through an ISA 1932 nozzle, ISO 5167-3.
   *
   * @param dp differential pressure in Pa
   * @param p upstream pressure in Pa
   * @param rho density in kg/m3
   * @param kappa isentropic exponent
   * @param mu viscosity in kg/(m s)
   * @param pipeDiameterMm pipe diameter in mm
   * @param throatDiameterMm throat diameter in mm
   * @param violations receives the messages for each point
   * @return mass flow in kg/h
   */
  private static double[] calcNozzle(double[] dp, double[] p, double[] rho, double[] kappa, double[] mu,
      double pipeDiameterMm, double throatDiameterMm, List<List<String>> violations) {
    double beta = throatDiameterMm / pipeDiameterMm;
    DoubleUnaryOperator dischargeCoefficient = reynoldsD -> NozzleFlowMeter.calculateIsa1932DischargeCoefficient(beta,
        reynoldsD);
    double[] massFlow = new double[dp.length];
    for (int i = 0; i < dp.length; i++) {
      double epsilon = ExpansibilityModel.ISENTROPIC.calculate(dp[i], p[i], beta, kappa[i]);
      double kgPerSecond = solveMassFlow(dp[i], rho[i], mu[i], epsilon, pipeDiameterMm / 1000.0, beta,
          dischargeCoefficient, violations.get(i));
      double reynoldsD = pipeReynoldsNumber(kgPerSecond, mu[i], pipeDiameterMm / 1000.0);
      violations.get(i).addAll(NozzleFlowMeter.findIsa1932LimitViolations(pipeDiameterMm, throatDiameterMm, reynoldsD,
          dp[i] <= MAX_PRESSURE_DROP_RATIO * p[i]));
      massFlow[i] = kgPerSecond * 3600.0;
    }
    return massFlow;
  }

  private static double[] calcSimplified(double[] dp, double[] rho, double[] flowData) {
    if (flowData.length == 0) {
      throw new IllegalArgumentException("FlowData must contain at least the Cv value");
    }
    double Cv = flowData[0];
    if (Cv <= 0.0) {
      throw new IllegalArgumentException("FlowData[0] must be greater than 0 when FlowType=Simplified");
    }
    double[] massFlow = new double[dp.length];
    for (int i = 0; i < dp.length; i++) {
      massFlow[i] = Cv * Math.sqrt(Math.max(dp[i] * rho[i], 0.0));
    }
    return massFlow;
  }

  private static double[] calcPerrysOrifice(double[] p1, double[] dp, double[] rho, double D, double d,
      double[] kappa) {
    double[] massFlow = new double[dp.length];
    double beta = d / D;
    double beta2 = beta * beta;
    double beta4 = beta2 * beta2;
    for (int i = 0; i < dp.length; i++) {
      double p1Bar = p1[i] / BAR_TO_PA;
      double p2Bar = p1Bar - dp[i] / BAR_TO_PA;
      double rp = p2Bar / p1Bar;
      double rc = Math.pow(2.0 / (kappa[i] + 1.0), kappa[i] / (kappa[i] - 1.0));
      double CdSub = 0.62;
      double YSub = 1.0 - ((1.0 - rp) / kappa[i]) * (0.41 + 0.35 * beta4);
      double flowSub = CdSub * YSub * Math.PI / 4.0 * d * d * Math.sqrt(2.0 * dp[i] * rho[i] / (1.0 - beta4));
      double CdCrit = 0.84 - (0.84 - 0.75) * rp / rc;
      double flowCrit = Math.PI / 4.0 * d * d * (CdCrit * p1Bar * BAR_TO_PA * Math.sqrt(kappa[i]
          * (rho[i] / (p1Bar * BAR_TO_PA)) * Math.pow(2.0 / (kappa[i] + 1.0), (kappa[i] + 1.0) / (kappa[i] - 1.0))));
      double flow = rp > rc ? flowSub : flowCrit;
      massFlow[i] = flow * 3600.0;
    }
    return massFlow;
  }

  /**
   * Calculates differential pressure from mass flow rate for a Venturi meter.
   *
   * <p>
   * This is the inverse of the flow calculation. Given the mass flow rate and fluid properties, it calculates the
   * differential pressure across the Venturi. Uses an iterative approach since the expansibility factor depends on the
   * pressure ratio.
   * </p>
   *
   * @param massFlowKgPerHour mass flow rate in kg/h
   * @param pressureBara upstream pressure in bara
   * @param density fluid density in kg/m³
   * @param kappa isentropic exponent (Cp/Cv)
   * @param pipeDiameterMm pipe diameter in mm
   * @param throatDiameterMm throat diameter in mm
   * @param dischargeCoefficient discharge coefficient (default 0.985 for Venturi)
   * @return differential pressure in mbar
   */
  public static double calculateDpFromFlowVenturi(double massFlowKgPerHour, double pressureBara, double density,
      double kappa, double pipeDiameterMm, double throatDiameterMm, double dischargeCoefficient) {
    double D = pipeDiameterMm / 1000.0;
    double d = throatDiameterMm / 1000.0;
    double C = dischargeCoefficient;
    double massFlowKgPerSec = massFlowKgPerHour / 3600.0;

    double beta = d / D;
    double beta4 = Math.pow(beta, 4.0);
    double betaTerm = Math.sqrt(Math.max(1.0 - beta4, 1e-30));

    // For incompressible flow (eps = 1), dp can be solved directly:
    // m = C/sqrt(1-beta^4) * pi/4 * d^2 * sqrt(2 * rho * dp)
    // Solving for dp: dp = (m * sqrt(1-beta^4) / (C * pi/4 * d^2))^2 / (2 * rho)
    double A = Math.PI / 4.0 * d * d;
    double dpInitial = Math.pow(massFlowKgPerSec * betaTerm / (C * A), 2) / (2.0 * density);

    // Iterate to account for expansibility factor
    double dpPa = dpInitial;
    double pPa = pressureBara * BAR_TO_PA;

    for (int iter = 0; iter < CONVERGING_MASS_COUNT_MAX; iter++) {
      double tau = pPa / (pPa + dpPa);
      double tau2k = Math.pow(tau, 2.0 / kappa);
      double numerator = kappa * tau2k / (kappa - 1.0) * (1.0 - beta4) / (1.0 - beta4 * tau2k)
          * (1.0 - Math.pow(tau, (kappa - 1.0) / kappa)) / (1.0 - tau);
      double eps = Math.sqrt(Math.max(numerator, 1e-30));

      // Recalculate dp with the expansibility factor
      double dpNew = Math.pow(massFlowKgPerSec * betaTerm / (C * eps * A), 2) / (2.0 * density);

      if (Math.abs(dpNew - dpPa) < 0.01) {
        dpPa = dpNew;
        break;
      }
      dpPa = dpNew;
    }

    // Convert Pa to mbar
    return dpPa / 100.0;
  }

  /**
   * Calculates differential pressure from mass flow rate for a Venturi meter using default discharge coefficient.
   *
   * @param massFlowKgPerHour mass flow rate in kg/h
   * @param pressureBara upstream pressure in bara
   * @param density fluid density in kg/m³
   * @param kappa isentropic exponent (Cp/Cv)
   * @param pipeDiameterMm pipe diameter in mm
   * @param throatDiameterMm throat diameter in mm
   * @return differential pressure in mbar
   */
  public static double calculateDpFromFlowVenturi(double massFlowKgPerHour, double pressureBara, double density,
      double kappa, double pipeDiameterMm, double throatDiameterMm) {
    return calculateDpFromFlowVenturi(massFlowKgPerHour, pressureBara, density, kappa, pipeDiameterMm, throatDiameterMm,
        0.985);
  }

  /**
   * Calculates differential pressure from mass flow rate using NeqSim thermodynamic properties.
   *
   * @param massFlowKgPerHour mass flow rate in kg/h
   * @param pressureBarg pressure in barg
   * @param temperatureC temperature in degrees Celsius
   * @param flowType device type (currently only "Venturi" supported)
   * @param flowData geometry parameters [pipeDiameterMm, throatDiameterMm, dischargeCoefficient]
   * @param components gas component names
   * @param fractions component fractions (mole basis)
   * @param normalizeFractions whether to normalise the composition fractions
   * @return differential pressure in mbar
   */
  public static double calculateDpFromFlow(double massFlowKgPerHour, double pressureBarg, double temperatureC,
      String flowType, double[] flowData, List<String> components, double[] fractions, boolean normalizeFractions) {
    Objects.requireNonNull(flowData, "flowData");

    double[] validatedFlowData = Arrays.copyOf(flowData, flowData.length);

    List<String> componentList = components != null && !components.isEmpty() ? components
        : Arrays.asList(DEFAULT_COMPONENTS.clone());
    double[] fractionArray = fractions != null && fractions.length > 0 ? Arrays.copyOf(fractions, fractions.length)
        : Arrays.copyOf(DEFAULT_FRACTIONS, DEFAULT_FRACTIONS.length);

    if (componentList.size() != fractionArray.length) {
      throw new IllegalArgumentException("Component and fraction list must have same length");
    }

    SystemInterface system = createBaseSystem(componentList, fractionArray, normalizeFractions);

    double pressureAbar = pressureBarg + BARG_TO_BARA_OFFSET;
    double temperatureKelvin = temperatureC + CELSIUS_TO_KELVIN;

    setState(system, temperatureKelvin, pressureAbar);
    double density = system.getDensity("kg/m3");

    SystemInterface zeroPressureSystem = system.clone();
    setState(zeroPressureSystem, temperatureKelvin, DEFAULT_STANDARD_PRESSURE_BARA);
    double kappa = zeroPressureSystem.getGamma();

    String normalizedFlowType = normaliseFlowType(flowType);
    double dischargeCoefficient = resolveDischargeCoefficient(normalizedFlowType, validatedFlowData);

    if ("Venturi".equals(normalizedFlowType)) {
      return calculateDpFromFlowVenturi(massFlowKgPerHour, pressureAbar, density, kappa, validatedFlowData[0],
          validatedFlowData[1], dischargeCoefficient);
    } else {
      throw new UnsupportedOperationException("Inverse dp calculation not yet implemented for flow type: " + flowType);
    }
  }
}
