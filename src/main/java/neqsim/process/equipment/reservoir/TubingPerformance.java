package neqsim.process.equipment.reservoir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.DoubleUnaryOperator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.unit.LengthUnit;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;
import neqsim.util.unit.TimeUnit;

/**
 * TubingPerformance class - Vertical Lift Performance (VLP) model for wellbore tubing.
 *
 * <p>
 * This class calculates the pressure drop through wellbore tubing using various multiphase flow correlations. It can
 * generate VLP curves (also known as Tubing Performance Curves or Outflow Performance Relationships) for use in nodal
 * analysis and reservoir simulation.
 * </p>
 *
 * <h2>Supported Pressure-Drop Correlations</h2>
 * <ul>
 * <li><b>BEGGS_BRILL</b> - General purpose, all inclinations (default)</li>
 * <li><b>HAGEDORN_BROWN</b> - Vertical/near-vertical oil wells</li>
 * <li><b>GRAY</b> - Gas wells with condensate</li>
 * <li><b>HASAN_KABIR</b> - Mechanistic model for all well types</li>
 * <li><b>DUNS_ROS</b> - Gas wells</li>
 * </ul>
 *
 * <h2>Temperature Models</h2>
 * <ul>
 * <li><b>ISOTHERMAL</b> - Constant temperature throughout tubing</li>
 * <li><b>LINEAR_GRADIENT</b> - Linear temperature profile from BH to WH</li>
 * <li><b>RAMEY</b> - Ramey (1962) steady-state geothermal model</li>
 * <li>{@link TemperatureModel#HASAN_KABIR_ENERGY} - Uses the Ramey temperature calculation</li>
 * </ul>
 *
 * <h2>Usage Example - VLP Curve Generation</h2>
 *
 * <pre>{@code
 * // Create reservoir fluid
 * SystemInterface fluid = new SystemSrkEos(373.15, 250.0);
 * fluid.addComponent("methane", 85.0);
 * fluid.addComponent("n-heptane", 15.0);
 * fluid.setMixingRule("classic");
 * fluid.setMultiPhaseCheck(true);
 *
 * // Create wellhead stream
 * Stream wellStream = new Stream("well stream", fluid);
 * wellStream.setFlowRate(5000, "Sm3/day");
 * wellStream.run();
 *
 * // Create tubing performance model
 * TubingPerformance tubing = new TubingPerformance("producer tubing", wellStream);
 * tubing.setTubingLength(2500.0, "m"); // True vertical depth
 * tubing.setTubingDiameter(0.1016, "m"); // 4-inch tubing
 * tubing.setWallRoughness(2.5e-5, "m");
 * tubing.setInclination(85.0); // 85 degrees from horizontal
 *
 * // Set temperature model
 * tubing.setTemperatureModel(TubingPerformance.TemperatureModel.RAMEY);
 * tubing.setBottomHoleTemperature(100.0, "C");
 * tubing.setWellheadTemperature(40.0, "C");
 * tubing.setGeothermalGradient(0.03, "K/m");
 *
 * // Generate VLP curve
 * double[] flowRates = {1000, 2000, 3000, 5000, 7000, 10000}; // Sm3/day
 * double[][] vlpCurve = tubing.generateVLPCurve(flowRates, "Sm3/day", "bara");
 *
 * // vlpCurve[0] = flow rates
 * // vlpCurve[1] = bottom-hole pressures required
 * }</pre>
 *
 * <h2>Integration with WellFlow (IPR-VLP Nodal Analysis)</h2>
 *
 * <pre>{@code
 * // Reservoir gas at 250 bara and 90 C: 93 % methane, 5 % ethane and 2 % propane (SRK)
 * WellFlow ipr = new WellFlow("well IPR");
 * ipr.setInletStream(reservoirStream);
 * ipr.setVogelParameters(1.5, 180, 250); // qTest in MSm3/day, pwfTest and pRes in bara
 *
 * // Create TubingPerformance for VLP
 * TubingPerformance vlp = new TubingPerformance("tubing VLP", ipr.getOutletStream());
 * vlp.setTubingLength(2500, "m");
 * vlp.setTubingDiameter(0.12, "m");
 * vlp.setTemperatureModel(TubingPerformance.TemperatureModel.ISOTHERMAL);
 *
 * // Find operating point
 * double[] operatingPoint = vlp.findOperatingPoint(ipr, 120.0, "bara"); // WHP = 120 bara
 * // operatingPoint[0] = operating flow rate: 1.70e6 Sm3/day
 * // operatingPoint[1] = bottom-hole flowing pressure: 168.8 bara
 * }</pre>
 *
 * @author Even Solbraa
 * @version 1.0
 * @see WellFlow
 * @see WellSystem
 */
public class TubingPerformance extends TwoPortEquipment {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(TubingPerformance.class);
  /** Number of pressure steps from reservoir pressure to wellhead pressure in the search for the operating point. */
  private static final int OPERATING_POINT_INTERVALS = 20;

  /**
   * Available multiphase pressure-drop correlations.
   */
  public enum PressureDropCorrelation {
    /**
     * Beggs and Brill (1973) - General purpose correlation for all pipe inclinations. Recommended for horizontal to
     * vertical flow. Includes flow pattern correction.
     */
    BEGGS_BRILL,

    /**
     * Hagedorn and Brown (1965) - Empirical correlation for vertical oil wells. Best for liquid-dominated vertical
     * flow.
     */
    HAGEDORN_BROWN,

    /**
     * Gray (1974) - Correlation for gas wells with some liquid (condensate). Optimized for high GOR wells.
     */
    GRAY,

    /**
     * Hasan and Kabir (2002) - Mechanistic two-phase flow model. Physically-based model valid for all well types.
     */
    HASAN_KABIR,

    /**
     * Duns and Ros (1963) - Early correlation for gas wells. Often used for gas lift optimization.
     */
    DUNS_ROS
  }

  /**
   * Temperature profile models for wellbore heat transfer.
   */
  public enum TemperatureModel {
    /**
     * Isothermal - Constant temperature throughout tubing. Simplest assumption, use for quick calculations.
     */
    ISOTHERMAL,

    /**
     * Linear gradient - Linear interpolation between BHP and WHP temperatures. Good approximation for steady-state
     * production.
     */
    LINEAR_GRADIENT,

    /**
     * Ramey (1962) - Steady-state heat transfer with formation. Accounts for geothermal gradient, wellbore heat
     * transfer coefficient, and time-dependent behavior. Most rigorous for production wells.
     */
    RAMEY,

    /**
     * Reserved for a coupled Hasan-Kabir energy balance. Currently uses the same temperature calculation as
     * {@link #RAMEY}, without Joule-Thomson or friction-heating terms.
     */
    HASAN_KABIR_ENERGY
  }

  // Tubing geometry
  private double tubingLength = 2500.0; // m (TVD)
  private double tubingDiameter = 0.1016; // m (4 inch default)
  private double wallRoughness = 2.5e-5; // m
  private double inclination = 90.0; // degrees from horizontal (90 = vertical)
  private int numberOfSegments = 50;

  // Correlation selection
  private PressureDropCorrelation pressureDropCorrelation = PressureDropCorrelation.BEGGS_BRILL;
  private TemperatureModel temperatureModel = TemperatureModel.LINEAR_GRADIENT;

  // Temperature parameters
  /** Bottom-hole temperature in K, or NaN to use the temperature of the inlet stream. */
  private double bottomHoleTemperature = Double.NaN;
  private double wellheadTemperature = 313.15; // K
  private double geothermalGradient = 0.03; // K/m
  private double overallHeatTransferCoeff = 25.0; // W/(m²·K)
  private double formationThermalConductivity = 2.0; // W/(m·K)
  private double productionTime = 30.0 * 24.0 * 3600.0; // seconds (default 30 days)

  // Calculated results
  private double bottomHolePressure = Double.NaN;
  private double wellheadPressure = Double.NaN;
  private double[] pressureProfile;
  private double[] temperatureProfile;
  private double[] depthProfile;
  private double[] holdupProfile;
  private double totalPressureDrop = Double.NaN;

  // VLP curve data
  private double[] vlpFlowRates;
  private double[] vlpBottomHolePressures;
  private double[] vlpWellheadPressures;

  // Table-based VLP (loaded from file or set programmatically)
  private boolean useTableVLP = false;
  private double[] tableVLPFlowRates = new double[0];
  private double[] tableVLPBHP = new double[0];
  private double tableVLPWellheadPressure = Double.NaN;

  /**
   * Constructor for TubingPerformance.
   *
   * @param name equipment name
   */
  public TubingPerformance(String name) {
    super(name);
  }

  /**
   * Constructor for TubingPerformance with inlet stream.
   *
   * @param name equipment name
   * @param inletStream inlet stream (typically from reservoir or WellFlow)
   */
  public TubingPerformance(String name, StreamInterface inletStream) {
    super(name);
    setInletStream(inletStream);
  }

  /**
   * Set tubing measured depth (along wellbore).
   *
   * @param length tubing length
   * @param unit length unit ("m", "ft")
   */
  public void setTubingLength(double length, String unit) {
    this.tubingLength = LengthUnit.convert(length, unit, "m");
  }

  /**
   * Set tubing inner diameter.
   *
   * @param diameter inner diameter
   * @param unit diameter unit ("m", "in", "mm")
   */
  public void setTubingDiameter(double diameter, String unit) {
    this.tubingDiameter = LengthUnit.convert(diameter, unit, "m");
  }

  /**
   * Set pipe wall roughness.
   *
   * @param roughness wall roughness
   * @param unit roughness unit ("m", "mm", "in")
   */
  public void setWallRoughness(double roughness, String unit) {
    this.wallRoughness = LengthUnit.convert(roughness, unit, "m");
  }

  /**
   * Set well inclination from horizontal.
   *
   * @param angleDegrees inclination angle (90 = vertical, 0 = horizontal)
   */
  public void setInclination(double angleDegrees) {
    this.inclination = angleDegrees;
  }

  /**
   * Set number of calculation segments.
   *
   * @param segments number of segments for pressure integration
   */
  public void setNumberOfSegments(int segments) {
    this.numberOfSegments = segments;
  }

  /**
   * Set the pressure-drop correlation to use.
   *
   * @param correlation pressure-drop correlation
   */
  public void setPressureDropCorrelation(PressureDropCorrelation correlation) {
    this.pressureDropCorrelation = correlation;
  }

  /**
   * Set the temperature model to use.
   *
   * @param model temperature model
   */
  public void setTemperatureModel(TemperatureModel model) {
    this.temperatureModel = model;
  }

  /**
   * Set bottom-hole temperature (reservoir temperature). When it is not set, the temperature of the inlet stream is
   * used.
   *
   * @param temperature bottom-hole temperature
   * @param unit temperature unit ("K", "C", "F")
   */
  public void setBottomHoleTemperature(double temperature, String unit) {
    this.bottomHoleTemperature = TemperatureUnit.convert(temperature, unit, "K");
  }

  /**
   * Set wellhead temperature.
   *
   * @param temperature wellhead temperature
   * @param unit temperature unit ("K", "C", "F")
   */
  public void setWellheadTemperature(double temperature, String unit) {
    this.wellheadTemperature = TemperatureUnit.convert(temperature, unit, "K");
  }

  /**
   * Set geothermal gradient for Ramey model.
   *
   * @param gradient temperature gradient
   * @param unit gradient unit ("K/m", "C/100m", "F/100ft")
   */
  public void setGeothermalGradient(double gradient, String unit) {
    switch (unit.toLowerCase()) {
    case "c/100m":
      this.geothermalGradient = gradient / 100.0;
      break;
    case "f/100ft":
      this.geothermalGradient = (gradient / 1.8) / (100.0 * 0.3048);
      break;
    default:
      this.geothermalGradient = gradient;
    }
  }

  /**
   * Set overall heat transfer coefficient for wellbore.
   *
   * @param coefficient heat transfer coefficient in W/(m²·K)
   */
  public void setOverallHeatTransferCoefficient(double coefficient) {
    this.overallHeatTransferCoeff = coefficient;
  }

  /**
   * Set production time for transient Ramey model.
   *
   * @param time production time
   * @param unit time unit ("s", "hr", "day")
   */
  public void setProductionTime(double time, String unit) {
    this.productionTime = TimeUnit.convert(time, unit, "s");
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Calculates wellhead conditions from bottom-hole conditions by integrating the pressure-drop correlation up the
   * tubing.
   * </p>
   */
  @Override
  public void run(UUID id) {
    SystemInterface fluid = getInletStream().getThermoSystem().clone();
    bottomHolePressure = fluid.getPressure("bara");
    double bhTemp = fluid.getTemperature("K");

    // Override BH temperature if explicitly set
    if (!Double.isNaN(bottomHoleTemperature) && bottomHoleTemperature > 0) {
      bhTemp = bottomHoleTemperature;
      fluid.setTemperature(bhTemp, "K");
    }

    // Initialize profiles
    pressureProfile = new double[numberOfSegments + 1];
    temperatureProfile = new double[numberOfSegments + 1];
    depthProfile = new double[numberOfSegments + 1];
    holdupProfile = new double[numberOfSegments + 1];

    wellheadPressure = march(fluid, bhTemp, true);
    totalPressureDrop = bottomHolePressure - wellheadPressure;

    // Set outlet stream conditions
    SystemInterface outFluid = getInletStream().getThermoSystem().clone();
    outFluid.setPressure(wellheadPressure, "bara");
    outFluid.setTemperature(temperatureProfile[numberOfSegments], "K");
    ThermodynamicOperations outOps = new ThermodynamicOperations(outFluid);
    outOps.TPflash();
    outFluid.initProperties();
    outStream.setThermoSystem(outFluid);
    outStream.run(id);

    setCalculationIdentifier(id);
  }

  /**
   * Use the same segment integration for forward runs and inverse pressure trials.
   *
   * @param fluid independent bottom-hole sample
   * @param bhTemp bottom-hole temperature in K
   * @param record whether to update forward profiles and log pressure clipping
   * @return predicted wellhead pressure in bara
   */
  private double march(SystemInterface fluid, double bhTemp, boolean record) {
    double segmentLength = tubingLength / numberOfSegments;
    double currentPressure = fluid.getPressure("bara");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    double currentTemp = bhTemp;
    double heatCapacityRate = 0.0;
    if (temperatureModel == TemperatureModel.RAMEY || temperatureModel == TemperatureModel.HASAN_KABIR_ENERGY) {
      // The Ramey relaxation length belongs to this rate and inlet state, not to a different curve point.
      fluid.initThermoProperties();
      heatCapacityRate = fluid.getFlowRate("kg/sec") * fluid.getCp("J/kgK");
    }

    if (record) {
      pressureProfile[0] = currentPressure;
      temperatureProfile[0] = currentTemp;
      depthProfile[0] = tubingLength;
    }

    // Integrate from bottom to top
    for (int i = 1; i <= numberOfSegments; i++) {
      double depth = tubingLength - i * segmentLength;

      // Calculate temperature at this depth
      currentTemp = calculateTemperatureAtDepth(depth, bhTemp, heatCapacityRate);

      // Update fluid conditions
      fluid.setTemperature(currentTemp, "K");
      fluid.setPressure(currentPressure, "bara");
      ops.TPflash();

      // Calculate pressure drop for this segment
      double dP = calculateSegmentPressureDrop(fluid, segmentLength);
      currentPressure -= dP;

      if (currentPressure < 1.0) {
        currentPressure = 1.0; // Minimum pressure limit
        if (record) {
          logger.warn("Pressure dropped below 1 bara at depth {} m", depth);
        }
      }

      if (!record) {
        continue;
      }
      depthProfile[i] = depth;
      temperatureProfile[i] = currentTemp;
      pressureProfile[i] = currentPressure;

      // Store holdup if available
      if (fluid.hasPhaseType("gas") && fluid.hasPhaseType("oil")) {
        holdupProfile[i] = fluid.getPhase("oil").getBeta();
      } else if (fluid.hasPhaseType("oil")) {
        holdupProfile[i] = 1.0;
      } else {
        holdupProfile[i] = 0.0;
      }
    }
    return currentPressure;
  }

  /**
   * Calculate temperature at a given depth using the selected temperature model.
   *
   * @param depth current depth (m from surface, 0 = surface)
   * @param bhTemp bottom-hole temperature (K)
   * @param heatCapacityRate inlet mass flow times specific heat in W/K for the Ramey model
   * @return temperature at depth (K)
   */
  private double calculateTemperatureAtDepth(double depth, double bhTemp, double heatCapacityRate) {
    switch (temperatureModel) {
    case ISOTHERMAL:
      return bhTemp;

    case LINEAR_GRADIENT:
      // Linear interpolation between BH and WH temperatures
      double fraction = depth / tubingLength;
      return wellheadTemperature + fraction * (bhTemp - wellheadTemperature);

    case RAMEY:
      return calculateRameyTemperature(depth, bhTemp, heatCapacityRate);

    case HASAN_KABIR_ENERGY:
      // Simplified energy balance (full implementation requires coupling with flow)
      return calculateRameyTemperature(depth, bhTemp, heatCapacityRate);

    default:
      return bhTemp;
    }
  }

  /**
   * Calculate temperature using Ramey (1962) steady-state model.
   *
   * <p>
   * The Ramey model accounts for:
   * <ul>
   * <li>Geothermal gradient of the formation</li>
   * <li>Heat transfer between wellbore and formation</li>
   * <li>Time-dependent behavior (transient heat conduction)</li>
   * </ul>
   *
   * @param depth depth from surface (m)
   * @param bhTemp bottom-hole temperature (K)
   * @param heatCapacityRate inlet mass flow times specific heat in W/K for the Ramey model
   * @return temperature at depth (K)
   */
  private double calculateRameyTemperature(double depth, double bhTemp, double heatCapacityRate) {
    // Surface temperature
    double Ts = wellheadTemperature;

    // Formation temperature at depth
    double Tf = Ts + geothermalGradient * depth;

    // Relaxation distance parameter
    // A = (mass flow rate * Cp) / (2 * pi * r * U)
    // Simplified: use empirical value based on typical well parameters
    double wellRadius = tubingDiameter / 2.0 + 0.02; // tubing + cement
    double A = heatCapacityRate / (2.0 * Math.PI * wellRadius * overallHeatTransferCoeff);

    if (A < 1.0) {
      A = 100.0; // Default relaxation distance for low flow
    }

    // Ramey temperature profile for upward flow, z = depth from surface:
    // T(z) = Tf(z) + gG*A + [Tbh - Tf(L) - gG*A] * exp(-(L-z)/A)
    // High-rate limit (A -> infinity): T(z) -> Tbh, i.e. no heat loss.
    double gG = geothermalGradient;
    double L = tubingLength;
    double TfL = Ts + gG * L; // Formation temp at BH

    double T = Tf + gG * A + (bhTemp - TfL - gG * A) * Math.exp(-(L - depth) / A);

    return T;
  }

  /**
   * Calculate pressure drop for a single segment using the selected correlation.
   *
   * @param fluid fluid at segment conditions
   * @param segmentLength length of segment (m)
   * @return pressure drop (bar)
   */
  private double calculateSegmentPressureDrop(SystemInterface fluid, double segmentLength) {
    fluid.initProperties();
    // Slip correlations need two phases. A dense single phase may be labelled oil, leaving Gray
    // with zero gas Reynolds number. Use its actual properties regardless of the phase label.
    if (fluid.getNumberOfPhases() == 1) {
      double density = fluid.getPhase(0).getDensity("kg/m3");
      double velocity = fluid.getPhase(0).getVolume("m3") / (Math.PI * tubingDiameter * tubingDiameter / 4.0);
      double reynolds = density * velocity * tubingDiameter / fluid.getPhase(0).getViscosity("kg/msec");
      double friction = velocity > 0.0
          ? calculateFrictionFactor(reynolds) * velocity * velocity / (2.0 * tubingDiameter)
          : 0.0;
      return density * segmentLength * (9.81 * Math.sin(Math.toRadians(inclination)) + friction) / 1.0e5;
    }
    switch (pressureDropCorrelation) {
    case HAGEDORN_BROWN:
      return calculateHagedornBrownPressureDrop(fluid, segmentLength);
    case GRAY:
      return calculateGrayPressureDrop(fluid, segmentLength);
    case HASAN_KABIR:
      return calculateHasanKabirPressureDrop(fluid, segmentLength);
    case DUNS_ROS:
      return calculateDunsRosPressureDrop(fluid, segmentLength);
    case BEGGS_BRILL:
    default:
      return calculateBeggsBrillPressureDrop(fluid, segmentLength);
    }
  }

  /**
   * Beggs and Brill (1973) pressure drop calculation.
   *
   * @param fluid the fluid system
   * @param segmentLength the segment length in meters
   * @return pressure drop in bar
   */
  private double calculateBeggsBrillPressureDrop(SystemInterface fluid, double segmentLength) {
    double area = Math.PI * Math.pow(tubingDiameter / 2.0, 2);
    double inclinationRad = Math.toRadians(inclination);

    // Get fluid properties
    double rhoL = 800.0; // default liquid density
    double rhoG = 50.0; // default gas density
    double muL = 0.001; // default liquid viscosity
    double muG = 0.00002; // default gas viscosity

    if (fluid.hasPhaseType("oil")) {
      rhoL = fluid.getPhase("oil").getDensity("kg/m3");
      muL = fluid.getPhase("oil").getViscosity("kg/msec");
    } else if (fluid.hasPhaseType("aqueous")) {
      rhoL = fluid.getPhase("aqueous").getDensity("kg/m3");
      muL = fluid.getPhase("aqueous").getViscosity("kg/msec");
    }

    if (fluid.hasPhaseType("gas")) {
      rhoG = fluid.getPhase("gas").getDensity("kg/m3");
      muG = fluid.getPhase("gas").getViscosity("kg/msec");
    }

    // Superficial velocities
    double qL = 0.0;
    double qG = 0.0;
    if (fluid.hasPhaseType("oil")) {
      qL += fluid.getPhase("oil").getVolume("m3") / 1.0; // per second
    }
    if (fluid.hasPhaseType("aqueous")) {
      qL += fluid.getPhase("aqueous").getVolume("m3") / 1.0;
    }
    if (fluid.hasPhaseType("gas")) {
      qG = fluid.getPhase("gas").getVolume("m3") / 1.0;
    }

    double vSL = qL / area;
    double vSG = qG / area;
    double vM = vSL + vSG;

    if (vM < 0.01) {
      vM = 0.01; // Minimum velocity
    }

    // No-slip holdup
    double lambdaL = vSL / vM;

    // Froude number
    double NFr = Math.pow(vM, 2) / (9.81 * tubingDiameter);

    // Liquid holdup (simplified Beggs-Brill)
    double HL;
    if (lambdaL < 0.01) {
      HL = 0.01;
    } else {
      double a = 0.98;
      double b = 0.4846;
      double c = 0.0868;
      HL = a * Math.pow(lambdaL, b) / Math.pow(NFr, c);
      if (HL > 1.0) {
        HL = 1.0;
      }
      if (HL < lambdaL) {
        HL = lambdaL;
      }
    }

    // Mixture density
    double rhoM = rhoL * HL + rhoG * (1.0 - HL);

    // Hydrostatic pressure drop
    double dPhydro = rhoM * 9.81 * segmentLength * Math.sin(inclinationRad) / 1.0e5; // bar

    // Friction pressure drop
    double rhoNS = rhoL * lambdaL + rhoG * (1.0 - lambdaL);
    double muNS = muL * lambdaL + muG * (1.0 - lambdaL);
    double Re = rhoNS * vM * tubingDiameter / muNS;
    double f = calculateFrictionFactor(Re);
    double dPfric = f * rhoNS * Math.pow(vM, 2) * segmentLength / (2.0 * tubingDiameter) / 1.0e5;

    return dPhydro + dPfric;
  }

  /**
   * Hagedorn and Brown (1965) pressure drop - optimized for vertical oil wells.
   *
   * @param fluid the fluid system
   * @param segmentLength the segment length in meters
   * @return pressure drop in bar
   */
  private double calculateHagedornBrownPressureDrop(SystemInterface fluid, double segmentLength) {
    // Similar structure to Beggs-Brill but with H-B holdup correlation
    double area = Math.PI * Math.pow(tubingDiameter / 2.0, 2);

    double rhoL = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getDensity("kg/m3") : 800.0;
    double rhoG = fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getDensity("kg/m3") : 50.0;
    double muL = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getViscosity("kg/msec") : 0.001;

    double qL = 0.0;
    double qG = 0.0;
    if (fluid.hasPhaseType("oil")) {
      qL = fluid.getPhase("oil").getVolume("m3");
    }
    if (fluid.hasPhaseType("gas")) {
      qG = fluid.getPhase("gas").getVolume("m3");
    }

    double vSL = qL / area;
    double vSG = qG / area;
    double vM = vSL + vSG;
    if (vM < 0.01) {
      vM = 0.01;
    }

    // Hagedorn-Brown holdup correlation (simplified)
    // Uses liquid velocity number and dimensionless groups

    // Empirical holdup (simplified)
    double HL = 0.1 + 0.6 * Math.exp(-0.5 * vSG / (vSL + 0.01));
    if (HL > 1.0) {
      HL = 1.0;
    }

    double rhoM = rhoL * HL + rhoG * (1.0 - HL);

    // Hydrostatic
    double dPhydro = rhoM * 9.81 * segmentLength * Math.sin(Math.toRadians(inclination)) / 1.0e5;

    // Friction
    double lambdaL = vSL / vM;
    double rhoNS = rhoL * lambdaL + rhoG * (1.0 - lambdaL);
    double Re = rhoNS * vM * tubingDiameter / muL;
    double f = calculateFrictionFactor(Re);
    double dPfric = f * rhoNS * Math.pow(vM, 2) * segmentLength / (2.0 * tubingDiameter) / 1.0e5;

    return dPhydro + dPfric;
  }

  /**
   * Gray (1974) pressure drop - optimized for gas wells with condensate.
   *
   * @param fluid the fluid system
   * @param segmentLength the segment length in meters
   * @return pressure drop in bar
   */
  private double calculateGrayPressureDrop(SystemInterface fluid, double segmentLength) {
    double area = Math.PI * Math.pow(tubingDiameter / 2.0, 2);

    double rhoG = fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getDensity("kg/m3") : 50.0;
    double rhoL = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getDensity("kg/m3") : 800.0;
    double muG = fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getViscosity("kg/msec") : 2e-5;

    double qG = fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getVolume("m3") : 0.0;
    double qL = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getVolume("m3") : 0.0;

    double vSG = qG / area;
    double vSL = qL / area;
    double vM = vSG + vSL;
    if (vM < 0.01) {
      vM = vSG > 0 ? vSG : 0.01;
    }

    // Gray's correlation for gas wells (simplified)
    // Low liquid loading assumed
    double lambdaL = vSL / vM;
    double HL = 1.5 * lambdaL; // Gray's simplified holdup for gas wells
    if (HL > 0.5) {
      HL = 0.5;
    }

    double rhoM = rhoL * HL + rhoG * (1.0 - HL);

    // Hydrostatic
    double dPhydro = rhoM * 9.81 * segmentLength / 1.0e5;

    // Friction (gas-dominated)
    double Re = rhoG * vSG * tubingDiameter / muG;
    double f = calculateFrictionFactor(Re);
    double dPfric = f * rhoM * Math.pow(vM, 2) * segmentLength / (2.0 * tubingDiameter) / 1.0e5;

    return dPhydro + dPfric;
  }

  /**
   * Hasan and Kabir (2002) mechanistic model.
   *
   * @param fluid the fluid system
   * @param segmentLength the segment length in meters
   * @return pressure drop in bar
   */
  private double calculateHasanKabirPressureDrop(SystemInterface fluid, double segmentLength) {
    double area = Math.PI * Math.pow(tubingDiameter / 2.0, 2);
    double inclinationRad = Math.toRadians(inclination);

    double rhoL = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getDensity("kg/m3") : 800.0;
    double rhoG = fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getDensity("kg/m3") : 50.0;
    double muL = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getViscosity("kg/msec") : 0.001;

    double qL = fluid.hasPhaseType("oil") ? fluid.getPhase("oil").getVolume("m3") : 0.0;
    double qG = fluid.hasPhaseType("gas") ? fluid.getPhase("gas").getVolume("m3") : 0.0;

    double vSL = qL / area;
    double vSG = qG / area;
    double vM = vSL + vSG;
    if (vM < 0.01) {
      vM = 0.01;
    }

    // Drift-flux model parameters (Hasan-Kabir)
    double C0 = 1.2; // Distribution coefficient for bubbly/slug
    double vD = 0.35 * Math.sqrt(9.81 * tubingDiameter * (rhoL - rhoG) / rhoL); // Drift velocity

    // Void fraction from drift-flux
    double alpha = vSG / (C0 * vM + vD);
    if (alpha > 0.95) {
      alpha = 0.95;
    }
    if (alpha < 0.0) {
      alpha = 0.0;
    }

    double HL = 1.0 - alpha;
    double rhoM = rhoL * HL + rhoG * alpha;

    // Hydrostatic
    double dPhydro = rhoM * 9.81 * segmentLength * Math.sin(inclinationRad) / 1.0e5;

    // Friction
    double lambdaL = vSL / vM;
    double rhoNS = rhoL * lambdaL + rhoG * (1.0 - lambdaL);
    double muNS = muL * lambdaL + 2e-5 * (1.0 - lambdaL);
    double Re = rhoNS * vM * tubingDiameter / muNS;
    double f = calculateFrictionFactor(Re);
    double dPfric = f * rhoNS * Math.pow(vM, 2) * segmentLength / (2.0 * tubingDiameter) / 1.0e5;

    return dPhydro + dPfric;
  }

  /**
   * Duns and Ros (1963) pressure drop - for gas wells.
   *
   * @param fluid the fluid system
   * @param segmentLength the segment length in meters
   * @return pressure drop in bar
   */
  private double calculateDunsRosPressureDrop(SystemInterface fluid, double segmentLength) {
    // Similar to Gray but with different empirical coefficients
    return calculateGrayPressureDrop(fluid, segmentLength) * 1.05; // Simplified approximation
  }

  /**
   * Calculate Darcy friction factor using Colebrook-White equation.
   *
   * @param Re Reynolds number
   * @return Darcy friction factor
   */
  private double calculateFrictionFactor(double Re) {
    if (Re < 2300) {
      return 64.0 / Re; // Laminar
    }
    // Colebrook-White (solved iteratively)
    double relRough = wallRoughness / tubingDiameter;
    double f = 0.02; // Initial guess
    for (int i = 0; i < 10; i++) {
      double rhs = -2.0 * Math.log10(relRough / 3.7 + 2.51 / (Re * Math.sqrt(f)));
      f = 1.0 / (rhs * rhs);
    }
    return f;
  }

  /**
   * Generate a VLP curve (Tubing Performance Curve).
   *
   * <p>
   * Calculates the required bottom-hole pressure for each flow rate to achieve a specified wellhead pressure. This is
   * essential for nodal analysis and reservoir simulation coupling.
   * </p>
   *
   * @param flowRates array of flow rates to evaluate
   * @param flowUnit flow rate unit ("Sm3/day", "bbl/day", "kg/sec", etc.)
   * @param pressureUnit pressure unit for output ("bara", "psia", etc.)
   * @return 2D array: [0]=flow rates, [1]=bottom-hole pressures, [2]=wellhead pressures
   */
  public double[][] generateVLPCurve(double[] flowRates, String flowUnit, String pressureUnit) {
    return generateVLPCurve(flowRates, flowUnit, pressureUnit, wellheadPressure);
  }

  /**
   * Generate a VLP curve for a specified wellhead pressure. Unresolved bottom-hole pressures are NaN. The target must
   * exceed the 1 bara forward pressure floor. The search stops at 1000 bara.
   *
   * @param flowRates array of flow rates to evaluate
   * @param flowUnit flow rate unit
   * @param pressureUnit pressure unit for output
   * @param targetWHP target wellhead pressure (bara)
   * @return 2D array: [0]=flow rates, [1]=bottom-hole pressures, [2]=wellhead pressures
   */
  public double[][] generateVLPCurve(double[] flowRates, String flowUnit, String pressureUnit, double targetWHP) {
    vlpFlowRates = new double[flowRates.length];
    vlpBottomHolePressures = new double[flowRates.length];
    vlpWellheadPressures = new double[flowRates.length];

    SystemInterface baseFluid = getInletStream().getThermoSystem().clone();

    for (int i = 0; i < flowRates.length; i++) {
      double rate = standardGasRate(flowRates[i], flowUnit);
      double requiredBhp = requiredPressure(baseFluid, rate, targetWHP);
      vlpFlowRates[i] = flowRates[i];
      vlpBottomHolePressures[i] = PressureUnit.convert(requiredBhp, "bara", pressureUnit);
      vlpWellheadPressures[i] = PressureUnit.convert(targetWHP, "bara", pressureUnit);
    }

    return new double[][] {vlpFlowRates, vlpBottomHolePressures, vlpWellheadPressures};
  }

  /**
   * Bracket the forward pressure residual and safeguard the secant step by bisection. A pressure interval collapsing at
   * a phase transition is not proof that the target has been reached.
   *
   * @param inlet inlet template, unchanged by the trials
   * @param rate standard flow in Sm3/day
   * @param target requested wellhead pressure in bara
   * @return verified bottom-hole pressure in bara, or NaN when unresolved
   */
  private double requiredPressure(SystemInterface inlet, double rate, double target) {
    if (!Double.isFinite(rate) || rate < 0.0 || !(target > 1.0 && target <= 1000.0) || numberOfSegments < 1) {
      return Double.NaN;
    }
    SystemInterface sample = inlet.clone();
    // Approach shut-in from the flowing side to retain fluid composition and hydrostatic head.
    sample.setTotalFlowRate(Math.max(rate, 1e-6) / 86400.0, "Sm3/sec");
    double low = inclination >= 0.0 ? target : 1.0;
    double high = Math.min(1000.0, target + 50.0);
    double tolerance = Math.min(0.01, (target - 1.0) / 2.0);
    double lower = trialPressure(sample, low) - target;
    if (Math.abs(lower) < tolerance) {
      return low;
    }
    double upper = trialPressure(sample, high) - target;
    while (upper < 0.0 && high < 1000.0) {
      low = high;
      lower = upper;
      high = Math.min(1000.0, high * 1.5);
      upper = trialPressure(sample, high) - target;
    }
    if (!Double.isFinite(lower) || !Double.isFinite(upper) || lower > 0.0 || upper < 0.0) {
      return Double.NaN;
    }
    return solveBracket(pressure -> trialPressure(sample, pressure) - target, low, lower, high, upper, tolerance);
  }

  /**
   * Close a bracket with a secant step that is safeguarded by bisection. An interval that collapses without a small
   * residual, for example at a phase transition, is not accepted as a solution.
   *
   * @param function pressure residual in bar as a function of bottom-hole pressure in bara
   * @param lowPressure pressure with a negative residual in bara
   * @param lowResidual residual at the low pressure in bar
   * @param highPressure pressure with a residual of zero or more in bara
   * @param highResidual residual at the high pressure in bar
   * @param tolerance accepted residual in bar
   * @return pressure in bara, or NaN when unresolved
   */
  private static double solveBracket(DoubleUnaryOperator function, double lowPressure, double lowResidual,
      double highPressure, double highResidual, double tolerance) {
    double low = lowPressure;
    double lower = lowResidual;
    double high = highPressure;
    double upper = highResidual;
    if (Math.abs(upper) < tolerance) {
      return high;
    }
    for (int i = 0; i < 40; i++) {
      double fraction = -lower / (upper - lower);
      if (i % 4 == 3) {
        fraction = 0.5;
      }
      double trial = low + fraction * (high - low);
      double residual = function.applyAsDouble(trial);
      if (!Double.isFinite(residual)) {
        return Double.NaN;
      }
      if (Math.abs(residual) < tolerance) {
        return trial;
      }
      if (residual < 0.0) {
        lower = residual;
        low = trial;
      } else {
        upper = residual;
        high = trial;
      }
    }
    return Double.NaN;
  }

  /**
   * Start each inverse trial from an independent copy so a previous phase split cannot bias the next trial.
   *
   * @param template rate-scaled inlet
   * @param pressure trial bottom-hole pressure in bara
   * @return calculated wellhead pressure in bara
   */
  private double trialPressure(SystemInterface template, double pressure) {
    SystemInterface fluid = template.clone();
    fluid.setPressure(pressure, "bara");
    double temperature = bottomHoleTemperature > 0.0 ? bottomHoleTemperature : fluid.getTemperature("K");
    fluid.setTemperature(temperature, "K");
    new ThermodynamicOperations(fluid).TPflash();
    return march(fluid, temperature, false);
  }

  /**
   * Generate VLP curves for multiple wellhead pressures.
   *
   * <p>
   * This produces a family of VLP curves useful for sensitivity analysis and reservoir simulator table generation.
   * </p>
   *
   * @param flowRates array of flow rates
   * @param flowUnit flow rate unit
   * @param whPressures array of wellhead pressures
   * @param pressureUnit pressure unit
   * @return List of VLP curves, one per WHP
   */
  public List<double[][]> generateVLPFamily(double[] flowRates, String flowUnit, double[] whPressures,
      String pressureUnit) {
    List<double[][]> curves = new ArrayList<>();
    for (double whp : whPressures) {
      curves.add(generateVLPCurve(flowRates, flowUnit, pressureUnit, whp));
    }
    return curves;
  }

  /**
   * Find the operating point: the rate where the inflow from the reservoir meets the lift of the tubing.
   *
   * <p>
   * The search is done on the bottom-hole pressure, because its limits are known for every well: the reservoir
   * pressure, where the inflow stops, and the wellhead pressure. At each pressure the inflow model gives the rate, and
   * one calculation up the tubing gives the wellhead pressure for that rate. The surplus is this pressure minus the
   * requested one. The search starts at the reservoir pressure and goes down. The first change from surplus to deficit
   * is the stable operating point: a small increase in rate then gives too little pressure, which brings the rate back.
   * </p>
   *
   * <p>
   * All inflow models of {@link WellFlow} work, see {@link WellFlow#calculateInflowRate(double, String)}. The tubing is
   * calculated with the selected correlation, not with a loaded lift table. {@link WellSystem} solves the same problem
   * as a process unit.
   * </p>
   *
   * @param iprModel WellFlow object representing the IPR
   * @param wellheadPressure target wellhead pressure, above 1 bara and not more than 1000 bara
   * @param pressureUnit pressure unit
   * @return double[2]: [0]=operating flow rate of the well stream (Sm3/day), [1]=BHP (bara). The rate is zero, with the
   *     reservoir pressure, only when the well can not flow. Both are NaN when no solution was found for a numerical
   *     reason.
   * @throws IllegalArgumentException if the inflow model is missing or the wellhead pressure is outside the range
   * @throws IllegalStateException if the inflow model can not give a rate
   */
  public double[] findOperatingPoint(WellFlow iprModel, double wellheadPressure, String pressureUnit) {
    double target = PressureUnit.convert(wellheadPressure, pressureUnit, "bara");
    if (iprModel == null || !(target > 1.0 && target <= 1000.0)) {
      throw new IllegalArgumentException("findOperatingPoint needs an inflow model and a wellhead pressure above 1 and"
          + " up to 1000 bara, but the pressure is " + target + " bara");
    }
    double reservoirPressure = iprModel.getShutInBottomHolePressure();
    double lowestPressure = inclination >= 0.0 ? target : 1.0;
    if (reservoirPressure <= lowestPressure) {
      logger.warn("{}: the well can not flow. Reservoir pressure {} bara, wellhead pressure {} bara", getName(),
          reservoirPressure, target);
      return new double[] {0.0, reservoirPressure};
    }

    SystemInterface inlet = getInletStream().getThermoSystem().clone();
    DoubleUnaryOperator surplus = bottomHole -> {
      double rate = iprModel.calculateInflowRate(bottomHole, "bara");
      // Approach shut-in from the flowing side, so that the weight of the column is kept
      inlet.setTotalFlowRate(Math.max(rate, 1.0e-6) / 86400.0, "Sm3/sec");
      return trialPressure(inlet, bottomHole) - target;
    };

    // Go down from the reservoir pressure until the surplus changes to a deficit
    double[] pressures = new double[OPERATING_POINT_INTERVALS + 1];
    double[] surpluses = new double[OPERATING_POINT_INTERVALS + 1];
    int best = 0;
    int low = -1;
    for (int i = 0; i <= OPERATING_POINT_INTERVALS && low < 0; i++) {
      pressures[i] = reservoirPressure - (reservoirPressure - lowestPressure) * i / OPERATING_POINT_INTERVALS;
      surpluses[i] = surplus.applyAsDouble(pressures[i]);
      if (!Double.isFinite(surpluses[i])) {
        return unresolvedOperatingPoint(target);
      }
      if (i > 0 && surpluses[i - 1] >= 0.0 && surpluses[i] < 0.0) {
        low = i;
      } else if (surpluses[i] > surpluses[best]) {
        best = i;
      }
    }

    double highPressure;
    double highSurplus;
    if (low > 0) {
      highPressure = pressures[low - 1];
      highSurplus = surpluses[low - 1];
    } else if (surpluses[best] >= 0.0) {
      return unresolvedOperatingPoint(target); // surplus down to the lowest pressure, only possible in downward flow
    } else {
      // All points have a deficit. Look for a narrow window with surplus between the points beside the best one.
      low = Math.min(best + 1, OPERATING_POINT_INTERVALS);
      highPressure = findSurplusBetween(surplus, pressures[low], pressures[Math.max(best - 1, 0)]);
      if (Double.isNaN(highPressure)) {
        logger.warn("{}: the well can not flow at a wellhead pressure of {} bara", getName(), target);
        return new double[] {0.0, reservoirPressure};
      }
      highSurplus = surplus.applyAsDouble(highPressure);
    }

    double tolerance = Math.min(0.01, (target - 1.0) / 2.0);
    double bottomHole = solveBracket(surplus, pressures[low], surpluses[low], highPressure, highSurplus, tolerance);
    if (Double.isNaN(bottomHole)) {
      return unresolvedOperatingPoint(target);
    }
    if (surpluses[0] < 0.0) {
      logger.warn("{}: the well can flow at a wellhead pressure of {} bara, but it needs help to start: at rest the "
          + "fluid column is too heavy.", getName(), target);
    }
    return new double[] {iprModel.calculateInflowRate(bottomHole, "bara"), bottomHole};
  }

  /**
   * Report that the search failed for a numerical reason. It must not look like a well that can not flow.
   *
   * @param target requested wellhead pressure in bara
   * @return NaN for rate and pressure
   */
  private double[] unresolvedOperatingPoint(double target) {
    logger.warn("{}: no operating point was found at a wellhead pressure of {} bara for a numerical reason. "
        + "The result is NaN; it does not mean that the well can not flow.", getName(), target);
    return new double[] {Double.NaN, Double.NaN};
  }

  /**
   * Look for a pressure with surplus by golden-section search for the highest surplus.
   *
   * @param surplus wellhead pressure surplus in bar as a function of bottom-hole pressure in bara
   * @param lowPressure lower end of the interval in bara
   * @param highPressure upper end of the interval in bara
   * @return first pressure found with surplus in bara, or NaN when there is none
   */
  private static double findSurplusBetween(DoubleUnaryOperator surplus, double lowPressure, double highPressure) {
    double ratio = (Math.sqrt(5.0) - 1.0) / 2.0;
    double low = lowPressure;
    double high = highPressure;
    double left = high - ratio * (high - low);
    double right = low + ratio * (high - low);
    double atLeft = surplus.applyAsDouble(left);
    double atRight = surplus.applyAsDouble(right);
    for (int i = 0; i < 10; i++) {
      if (atLeft >= 0.0) {
        return left;
      }
      if (atRight >= 0.0) {
        return right;
      }
      if (atLeft > atRight) {
        high = right;
        right = left;
        atRight = atLeft;
        left = high - ratio * (high - low);
        atLeft = surplus.applyAsDouble(left);
      } else {
        low = left;
        left = right;
        atLeft = atRight;
        right = low + ratio * (high - low);
        atRight = surplus.applyAsDouble(right);
      }
    }
    return Double.NaN;
  }

  /**
   * Convert a curve input to the standard gas rate used to scale a trial fluid.
   *
   * @param value requested rate
   * @param unit input rate unit
   * @return standard gas rate in Sm3/day
   */
  private double standardGasRate(double value, String unit) {
    switch (unit.toLowerCase(java.util.Locale.ROOT)) {
    case "bbl/day":
      return value * 0.158987;
    case "kg/sec":
      return neqsim.util.unit.RateUnit.convert(value, "kg/sec", "Sm3/day",
          getInletStream().getThermoSystem().getMolarMass(), 0.0, 0.0);
    case "mscf/day":
      return value * 28.3168;
    case "msm3/day":
      return value * 1.0e6;
    default:
      return value;
    }
  }

  // Getters for results

  /**
   * Get calculated bottom-hole pressure.
   *
   * @param unit pressure unit
   * @return bottom-hole pressure
   */
  public double getBottomHolePressure(String unit) {
    return PressureUnit.convert(bottomHolePressure, "bara", unit);
  }

  /**
   * Get calculated wellhead pressure.
   *
   * @param unit pressure unit
   * @return wellhead pressure
   */
  public double getWellheadPressure(String unit) {
    return PressureUnit.convert(wellheadPressure, "bara", unit);
  }

  /**
   * Get total pressure drop through tubing.
   *
   * @param unit pressure unit
   * @return total pressure drop
   */
  public double getTotalPressureDrop(String unit) {
    return PressureUnit.convertDifference(totalPressureDrop, "bar", unit);
  }

  /**
   * Get pressure profile along tubing.
   *
   * @return pressure profile array (bara)
   */
  public double[] getPressureProfile() {
    return pressureProfile;
  }

  /**
   * Get temperature profile along tubing.
   *
   * @return temperature profile array (K)
   */
  public double[] getTemperatureProfile() {
    return temperatureProfile;
  }

  /**
   * Get depth profile (from surface).
   *
   * @return depth profile array (m)
   */
  public double[] getDepthProfile() {
    return depthProfile;
  }

  /**
   * Get liquid holdup profile.
   *
   * @return holdup profile array (fraction)
   */
  public double[] getHoldupProfile() {
    return holdupProfile;
  }

  /**
   * Get the most recent VLP curve data.
   *
   * @return VLP curve: [0]=flow rates, [1]=BHP, [2]=WHP
   */
  public double[][] getVLPCurve() {
    return new double[][] {vlpFlowRates, vlpBottomHolePressures, vlpWellheadPressures};
  }

  /**
   * Set VLP table data for table-based pressure drop calculation.
   *
   * <p>
   * When using table VLP, the pressure drop is interpolated from the provided curve instead of being calculated from
   * correlations. This is useful when you have measured or pre-calculated VLP data.
   * </p>
   *
   * @param flowRates flow rates (same unit as stream flow rate)
   * @param bottomHolePressures corresponding bottom-hole pressures (bara)
   * @param wellheadPressure wellhead pressure that the curve was generated for (bara)
   */
  public void setTableVLP(double[] flowRates, double[] bottomHolePressures, double wellheadPressure) {
    if (flowRates == null || bottomHolePressures == null || flowRates.length != bottomHolePressures.length
        || flowRates.length < 2) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("TubingPerformance", "setTableVLP",
          "table", "- Provide matching flow/pressure arrays with at least two entries"));
    }

    this.tableVLPFlowRates = java.util.Arrays.copyOf(flowRates, flowRates.length);
    this.tableVLPBHP = java.util.Arrays.copyOf(bottomHolePressures, bottomHolePressures.length);
    this.tableVLPWellheadPressure = wellheadPressure;
    this.useTableVLP = true;

    // Sort by flow rate for interpolation
    sortVLPTableByFlowRate();

    logger.info("Set table VLP with {} points at WHP = {} bara", flowRates.length, wellheadPressure);
  }

  /**
   * Load VLP curve from a CSV file.
   *
   * <p>
   * The CSV file should have two columns: flow rate and bottom-hole pressure. The wellhead pressure must be specified
   * separately. The first row can be a header (will be skipped if non-numeric).
   * </p>
   *
   * <p>
   * Example CSV format:
   * </p>
   *
   * <pre>
   * FlowRate(MSm3/day),BHP(bara)
   * 0.5,85
   * 1.0,92
   * 2.0,115
   * 3.0,145
   * 4.0,182
   * 5.0,225
   * </pre>
   *
   * @param filePath path to the CSV file
   * @param wellheadPressure wellhead pressure the curve was generated for (bara)
   * @throws IOException if file cannot be read
   */
  public void loadVLPFromFile(String filePath, double wellheadPressure) throws IOException {
    loadVLPFromFile(java.nio.file.Paths.get(filePath), wellheadPressure);
  }

  /**
   * Load VLP curve from a CSV file.
   *
   * @param filePath path to the CSV file
   * @param wellheadPressure wellhead pressure the curve was generated for (bara)
   * @throws IOException if file cannot be read
   * @see #loadVLPFromFile(String, double)
   */
  public void loadVLPFromFile(Path filePath, double wellheadPressure) throws IOException {
    List<Double> flowRates = new ArrayList<>();
    List<Double> bhpValues = new ArrayList<>();

    List<String> lines = Files.readAllLines(filePath);
    boolean firstLine = true;

    for (String line : lines) {
      line = line.trim();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }

      String[] parts = line.split("[,;\t]+");
      if (parts.length < 2) {
        continue;
      }

      try {
        double flowRate = Double.parseDouble(parts[0].trim());
        double bhp = Double.parseDouble(parts[1].trim());
        flowRates.add(flowRate);
        bhpValues.add(bhp);
      } catch (NumberFormatException e) {
        if (firstLine) {
          firstLine = false;
          continue;
        }
        logger.warn("Skipping invalid line in VLP file: {}", line);
      }
      firstLine = false;
    }

    if (flowRates.size() < 2) {
      throw new IOException("VLP file must contain at least 2 valid data points: " + filePath);
    }

    double[] flowArray = flowRates.stream().mapToDouble(Double::doubleValue).toArray();
    double[] bhpArray = bhpValues.stream().mapToDouble(Double::doubleValue).toArray();
    setTableVLP(flowArray, bhpArray, wellheadPressure);

    logger.info("Loaded VLP curve with {} points from {}", flowRates.size(), filePath);
  }

  /**
   * Check if using table-based VLP.
   *
   * @return true if using table VLP, false if using correlation-based
   */
  public boolean isUsingTableVLP() {
    return useTableVLP;
  }

  /**
   * Disable table-based VLP and use correlation-based calculations.
   */
  public void disableTableVLP() {
    this.useTableVLP = false;
  }

  /**
   * Get BHP from table VLP by interpolation.
   *
   * @param flowRate flow rate
   * @return interpolated bottom-hole pressure (bara)
   */
  public double interpolateBHPFromTable(double flowRate) {
    if (!useTableVLP || tableVLPFlowRates.length < 2) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("TubingPerformance",
          "interpolateBHPFromTable", "table", "- No table VLP data loaded"));
    }

    // Extrapolate below minimum
    if (flowRate <= tableVLPFlowRates[0]) {
      return tableVLPBHP[0];
    }

    // Extrapolate above maximum
    int lastIdx = tableVLPFlowRates.length - 1;
    if (flowRate >= tableVLPFlowRates[lastIdx]) {
      // Linear extrapolation from last two points
      double slope = (tableVLPBHP[lastIdx] - tableVLPBHP[lastIdx - 1])
          / (tableVLPFlowRates[lastIdx] - tableVLPFlowRates[lastIdx - 1]);
      return tableVLPBHP[lastIdx] + slope * (flowRate - tableVLPFlowRates[lastIdx]);
    }

    // Interpolate
    for (int i = 0; i < tableVLPFlowRates.length - 1; i++) {
      if (flowRate >= tableVLPFlowRates[i] && flowRate <= tableVLPFlowRates[i + 1]) {
        double fraction = (flowRate - tableVLPFlowRates[i]) / (tableVLPFlowRates[i + 1] - tableVLPFlowRates[i]);
        return tableVLPBHP[i] + fraction * (tableVLPBHP[i + 1] - tableVLPBHP[i]);
      }
    }

    return tableVLPBHP[lastIdx];
  }

  /**
   * Get the current VLP table flow rates.
   *
   * @return array of flow rates, or empty array if not using table VLP
   */
  public double[] getVLPTableFlowRates() {
    return java.util.Arrays.copyOf(tableVLPFlowRates, tableVLPFlowRates.length);
  }

  /**
   * Get the current VLP table BHP values.
   *
   * @return array of BHP values (bara), or empty array if not using table VLP
   */
  public double[] getVLPTableBHP() {
    return java.util.Arrays.copyOf(tableVLPBHP, tableVLPBHP.length);
  }

  /**
   * Get the wellhead pressure for the VLP table.
   *
   * @return wellhead pressure (bara), or NaN if not using table VLP
   */
  public double getVLPTableWellheadPressure() {
    return tableVLPWellheadPressure;
  }

  private void sortVLPTableByFlowRate() {
    for (int i = 0; i < tableVLPFlowRates.length - 1; i++) {
      for (int j = 0; j < tableVLPFlowRates.length - i - 1; j++) {
        if (tableVLPFlowRates[j] > tableVLPFlowRates[j + 1]) {
          double tempQ = tableVLPFlowRates[j];
          tableVLPFlowRates[j] = tableVLPFlowRates[j + 1];
          tableVLPFlowRates[j + 1] = tempQ;

          double tempP = tableVLPBHP[j];
          tableVLPBHP[j] = tableVLPBHP[j + 1];
          tableVLPBHP[j + 1] = tempP;
        }
      }
    }
  }
}
