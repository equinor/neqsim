package neqsim.process.equipment.pipeline;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tubing Performance model for vertical lift performance (VLP) calculations.
 *
 * <p>
 * This class provides GAP-level VLP modeling capabilities with multiple multiphase flow correlations and temperature
 * models for wellbore flow. It calculates pressure drop in production tubing accounting for gravity, friction, and
 * acceleration.
 * </p>
 *
 * <h2>VLP Correlations</h2>
 * <ul>
 * <li><b>BEGGS_BRILL</b> - All inclinations, most widely used</li>
 * <li><b>HAGEDORN_BROWN</b> - Vertical oil wells, slug/bubble flow</li>
 * <li><b>GRAY</b> - Gas wells, mist/annular flow</li>
 * <li><b>HASAN_KABIR</b> - Mechanistic, all patterns</li>
 * <li><b>DUNS_ROS</b> - Gas-liquid, all patterns</li>
 * </ul>
 *
 * <h2>Temperature Models</h2>
 * <ul>
 * <li><b>ISOTHERMAL</b> - Constant temperature throughout</li>
 * <li><b>LINEAR_GRADIENT</b> - Linear from BH to surface</li>
 * <li><b>RAMEY</b> - Ramey (1962) relaxation towards the local formation temperature</li>
 * <li><b>HASAN_KABIR</b> - Ramey heat exchange plus Joule-Thomson and elevation terms</li>
 * </ul>
 *
 * <p>
 * All correlations update the fluid temperature segment by segment with the selected model. For upward flow, the RAMEY
 * profile with z the true vertical depth is T(z) = Tf(z) + g A + (Tbh - Tf(L) - g A) exp(-(L - z) / A) in a vertical
 * well, where Tf is the formation temperature, g the geothermal gradient, Tbh the inlet stream temperature and A = w cp
 * [1 / (r U) + f(t) / k] / (2 pi) the relaxation distance. Here w is the mass rate, cp the inlet heat capacity, r the
 * tubing inner radius, U the overall heat transfer coefficient, k the formation conductivity and f(t) the Hasan and
 * Kabir time function for a 0.15 m wellbore radius and a formation diffusivity of 1e-6 m2/s. The outlet approaches the
 * surface formation temperature at low rate and the bottomhole temperature at high rate.
 * </p>
 *
 * <h2>Deviated wells and VFP tables</h2>
 *
 * <p>
 * {@link #setSurvey(double[], double[], double[])} integrates a deviated well section by section; the inlet-pressure
 * solver {@link #calculateInletPressureForOutlet(SystemInterface, double, double)} gives the bottomhole pressure for a
 * wellhead pressure and underlies {@code neqsim.process.fielddevelopment.reservoir.TubingVlpProvider} and
 * {@code VfpTableBuilder}. For gas wells use {@link CorrelationType#GRAY}; Beggs-Brill over-predicts lean-gas tubing
 * pressure drop. {@link CorrelationType#BEGGS_BRILL} is a simplified form without a flow-regime map; use
 * {@link CorrelationType#BEGGS_BRILL_FLOW_MAP} for oil wells. For the Beggs-Brill options and GRAY, gas and liquid
 * properties are read by phase type (all liquids combined), so a trace of water or condensate does not change the
 * correlation regime; the other correlations still address phases by index.
 * </p>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * // Create tubing model
 * TubingPerformance tubing = new TubingPerformance("tubing");
 * tubing.setInletStream(feedStream);
 * tubing.setDiameter(0.1); // 100 mm ID
 * tubing.setLength(3000.0); // 3000 m TVD
 * tubing.setInclination(90.0); // Vertical
 * tubing.setRoughness(0.00005); // 50 microns
 * tubing.setCorrelationType(TubingPerformance.CorrelationType.BEGGS_BRILL);
 * tubing.run();
 *
 * double outletPressure = tubing.getOutletStream().getPressure("bara");
 * double pressureDrop = tubing.getPressureDrop();
 * }</pre>
 *
 * @author NeqSim development team
 * @version 1.0
 * @see neqsim.process.equipment.pipeline.PipeBeggsAndBrills
 */
public class TubingPerformance extends Pipeline {
  private static final long serialVersionUID = 1L;
  static Logger logger = LogManager.getLogger(TubingPerformance.class);

  /** VLP correlation types. */
  public enum CorrelationType {
    /**
     * Simplified Beggs and Brill: the segregated-flow holdup constants are used for every flow regime, the liquid
     * velocity number is fixed at one and the two-phase friction multiplier is left out. Kept unchanged for existing
     * studies; it over-predicts the pressure drop of oil wells in intermittent and distributed flow.
     */
    BEGGS_BRILL,
    /**
     * Beggs and Brill (1973) with the published flow-regime map, regime-specific holdup and inclination correction, and
     * two-phase friction multiplier, as in {@link PipeBeggsAndBrills}.
     */
    BEGGS_BRILL_FLOW_MAP,
    /** Hagedorn and Brown (1965) - vertical oil wells. */
    HAGEDORN_BROWN,
    /** Gray (1974) - gas wells. */
    GRAY,
    /** Hasan and Kabir - mechanistic. */
    HASAN_KABIR,
    /** Duns and Ros (1963) - gas-liquid. */
    DUNS_ROS
  }

  /** Temperature profile models. */
  public enum TemperatureModel {
    /** Constant temperature throughout tubing. */
    ISOTHERMAL,
    /** Linear gradient from BH to surface. */
    LINEAR_GRADIENT,
    /** Ramey (1962) relaxation towards the local formation temperature. */
    RAMEY,
    /** Ramey heat exchange with Joule-Thomson and elevation terms; kinetic energy is neglected. */
    HASAN_KABIR
  }

  /** Beggs and Brill (1973) horizontal holdup coefficients for segregated flow. */
  private static final double[] SEGREGATED_HOLDUP = {0.98, 0.4846, 0.0868};
  /** Beggs and Brill (1973) horizontal holdup coefficients for intermittent flow. */
  private static final double[] INTERMITTENT_HOLDUP = {0.845, 0.5351, 0.0173};
  /** Beggs and Brill (1973) horizontal holdup coefficients for distributed flow. */
  private static final double[] DISTRIBUTED_HOLDUP = {1.065, 0.5824, 0.0609};
  /** Uphill correction exponents (factor, liquid fraction, velocity number, Froude number), segregated flow. */
  private static final double[] SEGREGATED_UPHILL = {0.011, -3.768, 3.539, -1.614};
  /** Uphill correction exponents (factor, liquid fraction, velocity number, Froude number), intermittent flow. */
  private static final double[] INTERMITTENT_UPHILL = {2.96, 0.305, -0.4473, 0.0978};
  /** Downhill correction exponents (factor, liquid fraction, liquid velocity number, Froude number), all regimes. */
  private static final double[] DOWNHILL = {4.70, -0.3692, 0.1244, -0.5056};
  /** Lower bound of the gas-liquid surface tension in the flow-map option, N/m. */
  private static final double MINIMUM_SURFACE_TENSION = 1.0e-3;

  /** Upper limit of the inlet pressure search in {@link #calculateInletPressureForOutlet}. */
  private static final double MAX_INLET_PRESSURE_BARA = 1500.0;

  /** Wellbore radius in m at the cement/formation interface, used in the formation time function. */
  private static final double WELLBORE_RADIUS = 0.15;

  /** Formation thermal diffusivity in m2/s, used in the formation time function. */
  private static final double FORMATION_DIFFUSIVITY = 1.0e-6;

  // Tubing geometry
  private double diameter = 0.1; // m
  private double length = 3000.0; // m
  private double inclination = 90.0; // degrees from horizontal (90 = vertical)
  private double roughness = 0.00005; // m

  // Operating conditions
  private double wellheadPressure = 50.0; // bara
  private double pressureDrop = 0.0; // bar

  // Model selection
  private CorrelationType correlationType = CorrelationType.BEGGS_BRILL;
  private TemperatureModel temperatureModel = TemperatureModel.ISOTHERMAL;

  // Temperature parameters
  private double surfaceTemperature = 20.0; // °C
  private double bottomholeTemperature = 85.0; // °C
  private double geothermalGradient = 0.03; // °C/m
  private double formationThermalConductivity = 2.5; // W/m·K
  private double overallHeatTransferCoefficient = 25.0; // W/m²·K
  private double productionTime = 365.0; // days

  // Number of segments for numerical integration
  private int numberOfSegments = 50;

  // Optional deviated well survey, stations ordered from wellhead to bottom
  private double[] surveyMd;
  private double[] surveyTvd;
  private double[] surveyId;

  /** Fluid temperature in °C at the current position of the pressure integration. */
  private transient double fluidTemperature;

  /** Inlet mass flow times specific heat in W/K of the fluid being integrated (RAMEY model). */
  private transient double inletHeatCapacityRate;

  /** Vertical depth in m below the wellhead of the top of the section being integrated. */
  private transient double sectionTopDepth;

  /** Ensures the lean-gas Beggs-Brill warning is logged once per instance. */
  private transient boolean leanGasWarningLogged = false;

  /**
   * Constructor for TubingPerformance.
   *
   * @param name equipment name
   */
  public TubingPerformance(String name) {
    super(name);
  }

  /**
   * Constructor with inlet stream.
   *
   * @param name equipment name
   * @param inletStream inlet stream
   */
  public TubingPerformance(String name, StreamInterface inletStream) {
    super(name, inletStream);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    SystemInterface system = getInletStream().getThermoSystem().clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(system);

    double[] outlet = evaluateOutlet(system, ops);

    system.setPressure(outlet[0], "bara");
    system.setTemperature(outlet[1], "C");
    ops.TPflash();

    getOutletStream().setThermoSystem(system);
    getOutletStream().run();
  }

  /**
   * Calculates outlet pressure and temperature of the tubing for a working fluid, using either the single-section
   * geometry or the survey set with {@link #setSurvey(double[], double[], double[])}.
   *
   * @param system working fluid at inlet (bottomhole) conditions with flow rate set
   * @param ops thermodynamic operations of the working fluid
   * @return array {outlet pressure in bara, outlet temperature in C}
   */
  private double[] evaluateOutlet(SystemInterface system, ThermodynamicOperations ops) {
    double inletPressure = system.getPressure("bara");
    double inletTemp = system.getTemperature("C");
    fluidTemperature = inletTemp;
    sectionTopDepth = 0.0;
    if (temperatureModel == TemperatureModel.RAMEY) {
      // The relaxation distance belongs to the rate and state of this fluid, not to the inlet stream.
      ops.TPflash();
      system.initThermoProperties();
      inletHeatCapacityRate = system.getFlowRate("kg/sec") * system.getCp("J/kgK");
    }

    double dP = hasSurvey() ? calculateSurveyPressureDrop(system) : calculatePressureDrop(system, ops);
    pressureDrop = dP;

    double outletTemp = calculateOutletTemperature(inletTemp);

    double outletPressure = inletPressure - dP;
    if (outletPressure < 1.0) {
      outletPressure = 1.0;
      logger.warn("Outlet pressure limited to 1 bara (calculated: {})", inletPressure - dP);
    }
    return new double[] {outletPressure, outletTemp};
  }

  /**
   * Calculates the outlet (wellhead) pressure for a fluid entering at the bottom of the tubing without touching the
   * inlet or outlet streams.
   *
   * @param inletSystem fluid at bottomhole pressure and temperature with its flow rate set; it is cloned, not modified
   * @return outlet pressure in bara (limited to 1 bara from below)
   */
  public double calculateOutletPressure(SystemInterface inletSystem) {
    SystemInterface system = inletSystem.clone();
    return evaluateOutlet(system, new ThermodynamicOperations(system))[0];
  }

  /**
   * Solves the inlet (bottomhole) pressure that gives a requested outlet (wellhead) pressure for a fluid and flow rate.
   *
   * <p>
   * The outlet pressure is monotonic in the inlet pressure, so the iteration uses the nearly unit slope as first step
   * and a clamped secant update afterwards. The inlet and outlet streams are not modified.
   * </p>
   *
   * @param inletSystem fluid with composition, flow rate and bottomhole temperature set; it is cloned, not modified
   * @param targetOutletBara required outlet pressure in bara (above 1 bara)
   * @param toleranceBar absolute pressure tolerance in bar
   * @return inlet pressure in bara, or NaN when the solution is not bracketed or does not converge
   */
  public double calculateInletPressureForOutlet(SystemInterface inletSystem, double targetOutletBara,
      double toleranceBar) {
    double p0 = Math.max(targetOutletBara + 20.0, targetOutletBara * 1.2);
    SystemInterface work = inletSystem.clone();
    double f0 = Double.NaN;
    double pPrev = Double.NaN;
    double fPrev = Double.NaN;
    double p = p0;
    for (int iter = 0; iter < 40; iter++) {
      if (p > MAX_INLET_PRESSURE_BARA) {
        logger.warn(
            "No inlet pressure below {} bara delivers {} bara at the tubing outlet (choked or too small tubing)",
            MAX_INLET_PRESSURE_BARA, targetOutletBara);
        return Double.NaN;
      }
      work.setPressure(p, "bara");
      double outlet;
      try {
        outlet = calculateOutletPressure(work);
      } catch (RuntimeException ex) {
        logger.warn("Tubing flash failed at inlet pressure {} bara: {}", p, ex.toString());
        return Double.NaN;
      }
      if (Double.isNaN(outlet)) {
        return Double.NaN;
      }
      double f = outlet - targetOutletBara;
      if (Math.abs(f) < toleranceBar) {
        return p;
      }
      double pNext;
      if (outlet <= 1.0 + 1.0e-9) {
        pNext = p * 1.5;
      } else {
        double slope = 1.0;
        if (!Double.isNaN(pPrev) && Math.abs(p - pPrev) > 1.0e-9) {
          slope = Math.min(5.0, Math.max(0.2, (f - fPrev) / (p - pPrev)));
        }
        pNext = Math.max(1.0, p - f / slope);
      }
      pPrev = p;
      fPrev = f;
      f0 = f;
      p = pNext;
    }
    logger.warn("Inlet pressure solve did not converge for outlet {} bara (last residual {} bar)", targetOutletBara,
        f0);
    return Double.NaN;
  }

  /**
   * Sets a deviated well survey so that the tubing is integrated section by section with its own inclination and
   * diameter.
   *
   * <p>
   * Stations are ordered from the wellhead (first) to the bottom of the tubing (last). Interval {@code i} lies between
   * station {@code i} and {@code i + 1} and has inner diameter {@code innerDiameter[i]}. The inclination of an interval
   * follows from its true vertical depth change over its measured length. Pressure is integrated from the inlet stream
   * (bottomhole) up to the wellhead. In survey mode the {@code LINEAR_GRADIENT} temperature model interpolates linearly
   * over true vertical depth between {@link #setBottomholeTemperature(double)} and
   * {@link #setSurfaceTemperature(double)}; {@code RAMEY} and {@code HASAN_KABIR} use the formation temperature at the
   * true vertical depth below the first station and carry the fluid temperature from section to section.
   * {@link #setLength(double)}, {@link #setDiameter(double)} and {@link #setInclination(double)} are ignored while a
   * survey is set.
   * </p>
   *
   * @param md measured depths of the stations in m, strictly increasing from the wellhead
   * @param tvd true vertical depths of the stations in m (same length as {@code md})
   * @param innerDiameter inner diameter in m of each interval ({@code md.length - 1} values)
   * @throws IllegalArgumentException if the arrays are inconsistent, not increasing or contain non-positive diameters
   */
  public void setSurvey(double[] md, double[] tvd, double[] innerDiameter) {
    if (md == null || tvd == null || innerDiameter == null || md.length < 2 || tvd.length != md.length
        || innerDiameter.length != md.length - 1) {
      throw new IllegalArgumentException(
          "Survey needs md and tvd of equal length (>= 2) and one diameter per interval");
    }
    for (int i = 0; i < md.length; i++) {
      if (Double.isNaN(md[i]) || Double.isNaN(tvd[i]) || (i > 0 && md[i] <= md[i - 1])) {
        throw new IllegalArgumentException("Measured depths must be finite and strictly increasing");
      }
      if (i > 0 && (Double.isNaN(innerDiameter[i - 1]) || innerDiameter[i - 1] <= 0.0)) {
        throw new IllegalArgumentException("Inner diameters must be positive");
      }
    }
    this.surveyMd = md.clone();
    this.surveyTvd = tvd.clone();
    this.surveyId = innerDiameter.clone();
    this.length = md[md.length - 1] - md[0];
  }

  /**
   * Sets a deviated well survey with one inner diameter for the whole tubing.
   *
   * @param md measured depths of the stations in m, strictly increasing from the wellhead
   * @param tvd true vertical depths of the stations in m
   * @param innerDiameter constant inner diameter in m
   * @throws IllegalArgumentException if the survey is inconsistent
   * @see #setSurvey(double[], double[], double[])
   */
  public void setSurvey(double[] md, double[] tvd, double innerDiameter) {
    double[] ids = new double[Math.max(md == null ? 0 : md.length - 1, 0)];
    java.util.Arrays.fill(ids, innerDiameter);
    setSurvey(md, tvd, ids);
  }

  /** Removes a survey so that the single-section geometry is used again. */
  public void clearSurvey() {
    surveyMd = null;
    surveyTvd = null;
    surveyId = null;
  }

  /**
   * Checks whether a deviated well survey is set.
   *
   * @return true if the tubing is integrated through a survey
   */
  public boolean hasSurvey() {
    return surveyMd != null;
  }

  /**
   * Integrates the pressure drop from the bottom station to the wellhead through the survey sections.
   *
   * @param system working fluid at bottomhole conditions; its pressure and temperature are updated along the way
   * @return total pressure drop in bar
   */
  private double calculateSurveyPressureDrop(SystemInterface system) {
    double savedDiameter = diameter;
    double savedLength = length;
    double savedInclination = inclination;
    int savedSegments = numberOfSegments;
    double savedBottomhole = bottomholeTemperature;
    double savedSurface = surfaceTemperature;
    int n = surveyMd.length;
    double totalMd = surveyMd[n - 1] - surveyMd[0];
    double totalTvd = surveyTvd[n - 1] - surveyTvd[0];
    double startPressure = system.getPressure("bara");
    double pressure = startPressure;
    try {
      for (int i = n - 2; i >= 0; i--) {
        double dMd = surveyMd[i + 1] - surveyMd[i];
        double dTvd = surveyTvd[i + 1] - surveyTvd[i];
        diameter = surveyId[i];
        length = dMd;
        inclination = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0, dTvd / dMd))));
        numberOfSegments = Math.max(1, (int) Math.round(savedSegments * dMd / totalMd));
        double fracBottom = totalTvd == 0.0 ? 1.0 : (surveyTvd[i + 1] - surveyTvd[0]) / totalTvd;
        double fracTop = totalTvd == 0.0 ? 0.0 : (surveyTvd[i] - surveyTvd[0]) / totalTvd;
        double tBottom = savedSurface + (savedBottomhole - savedSurface) * fracBottom;
        double tTop = savedSurface + (savedBottomhole - savedSurface) * fracTop;
        sectionTopDepth = surveyTvd[i] - surveyTvd[0];
        system.setPressure(pressure, "bara");
        if (temperatureModel == TemperatureModel.LINEAR_GRADIENT) {
          bottomholeTemperature = tBottom;
          surfaceTemperature = tTop;
          fluidTemperature = tBottom;
        }
        system.setTemperature(fluidTemperature, "C");
        ThermodynamicOperations ops = new ThermodynamicOperations(system);
        double dP = calculatePressureDrop(system, ops);
        pressure = Math.max(1.0, pressure - dP);
      }
    } finally {
      diameter = savedDiameter;
      length = savedLength;
      inclination = savedInclination;
      numberOfSegments = savedSegments;
      bottomholeTemperature = savedBottomhole;
      surfaceTemperature = savedSurface;
    }
    system.setPressure(startPressure, "bara");
    return startPressure - pressure;
  }

  /**
   * Calculate pressure drop using selected correlation.
   *
   * @param system thermodynamic system
   * @param ops thermodynamic operations
   * @return pressure drop in bar
   */
  private double calculatePressureDrop(SystemInterface system, ThermodynamicOperations ops) {
    switch (correlationType) {
    case HAGEDORN_BROWN:
      return calculateHagedornBrown(system, ops);
    case GRAY:
      return calculateGray(system, ops);
    case HASAN_KABIR:
      return calculateHasanKabir(system, ops);
    case DUNS_ROS:
      return calculateDunsRos(system, ops);
    case BEGGS_BRILL_FLOW_MAP:
      return calculateBeggsBrill(system, ops, true);
    case BEGGS_BRILL:
    default:
      return calculateBeggsBrill(system, ops, false);
    }
  }

  /**
   * Calculate pressure drop using Beggs-Brill correlation.
   *
   * @param system thermodynamic system
   * @param ops thermodynamic operations
   * @param useFlowMap true for the published flow-regime map and friction multiplier, false for the simplified form
   * @return pressure drop in bar
   */
  private double calculateBeggsBrill(SystemInterface system, ThermodynamicOperations ops, boolean useFlowMap) {
    double segmentLength = length / numberOfSegments;
    double sinTheta = Math.sin(Math.toRadians(inclination));
    double totalDp = 0.0;

    SystemInterface workingSystem = system.clone();
    double currentPressure = workingSystem.getPressure("bara");

    for (int i = 0; i < numberOfSegments; i++) {
      // Flash at current conditions
      ops = new ThermodynamicOperations(workingSystem);
      ops.TPflash();
      workingSystem.initProperties();

      // Get properties
      PhaseState state = readPhaseState(workingSystem);
      double rhoL = state.rhoL;
      double rhoG = state.rhoG;
      double muL = state.muL * 1000; // cP
      double muG = state.muG * 1000; // cP

      // Superficial velocities
      double area = Math.PI * diameter * diameter / 4.0;
      double qL = state.qL;
      double qG = state.qG;
      double vsL = qL / area;
      double vsG = qG / area;
      double vm = vsL + vsG;

      if (!leanGasWarningLogged && inclination > 30.0 && vm > 0.0 && vsG / vm > 0.97) {
        leanGasWarningLogged = true;
        logger.warn("Beggs-Brill with gas volume fraction {} in tubing inclined {} deg tends to over-predict the "
            + "pressure drop of lean gas wells; consider CorrelationType.GRAY", vsG / vm, inclination);
      }

      // Input liquid fraction
      double lambdaL = vsL / (vsL + vsG + 1e-10);

      // Froude number
      double nFr = vm * vm / (ThermodynamicConstantsInterface.gravity * diameter);

      // Determine flow pattern and holdup
      double holdup;
      double frictionMultiplier = 1.0;
      if (useFlowMap) {
        double nLv = vsL * Math.pow(rhoL / (ThermodynamicConstantsInterface.gravity * state.sigma), 0.25);
        holdup = calculateFlowMapHoldup(lambdaL, nFr, nLv, inclination);
        frictionMultiplier = Math.exp(PipeBeggsAndBrills.frictionSlipExponent(lambdaL, holdup));
      } else {
        holdup = calculateBeggsBrillHoldup(lambdaL, nFr, inclination);
      }

      // Mixture density
      double rhoM = holdup * rhoL + (1 - holdup) * rhoG;

      // Friction factor
      double rhoNs = rhoL * lambdaL + rhoG * (1 - lambdaL);
      double muNs = muL * lambdaL + muG * (1 - lambdaL);
      double Re = rhoNs * vm * diameter / (muNs * 0.001 + 1e-10);
      double f = calculateFrictionFactor(Re, roughness, diameter);

      // Pressure gradients (Pa/m)
      double dpGravity = rhoM * ThermodynamicConstantsInterface.gravity * sinTheta;
      double dpFriction = frictionMultiplier * f * rhoNs * vm * vm / (2 * diameter);

      // Total segment pressure drop (bar)
      double dpSegment = (dpGravity + dpFriction) * segmentLength / 1e5;
      totalDp += dpSegment;

      // Update pressure for next segment
      currentPressure -= dpSegment;
      if (currentPressure < 1.0) {
        currentPressure = 1.0;
      }
      moveToSegmentOutlet(workingSystem, currentPressure, segmentLength, i);
    }

    return totalDp;
  }

  /**
   * Calculates the liquid holdup with the Beggs and Brill (1973) flow-regime map.
   *
   * <p>
   * In the transition region the inclination-corrected holdups of segregated and intermittent flow are interpolated in
   * the Froude number, so the holdup is continuous at both transition boundaries.
   * </p>
   *
   * @param lambdaL input liquid fraction
   * @param nFr mixture Froude number
   * @param nLv liquid velocity number
   * @param angle inclination angle (degrees from horizontal)
   * @return liquid holdup between the input liquid fraction and one
   */
  private static double calculateFlowMapHoldup(double lambdaL, double nFr, double nLv, double angle) {
    if (lambdaL <= 0.0 || nFr <= 0.0) {
      return 0.0;
    }
    if (lambdaL >= 1.0) {
      return 1.0;
    }
    double l1 = 316.0 * Math.pow(lambdaL, 0.302);
    double l2 = 0.0009252 * Math.pow(lambdaL, -2.4684);
    double l3 = 0.10 * Math.pow(lambdaL, -1.4516);
    double l4 = 0.5 * Math.pow(lambdaL, -6.738);
    double holdup;
    if (lambdaL < 0.01 && nFr < l1 || lambdaL >= 0.01 && nFr < l2) {
      holdup = regimeHoldup(SEGREGATED_HOLDUP, SEGREGATED_UPHILL, lambdaL, nFr, nLv, angle);
    } else if (lambdaL >= 0.01 && nFr <= l3) {
      double segregatedShare = (l3 - nFr) / (l3 - l2);
      holdup = segregatedShare * regimeHoldup(SEGREGATED_HOLDUP, SEGREGATED_UPHILL, lambdaL, nFr, nLv, angle)
          + (1.0 - segregatedShare) * regimeHoldup(INTERMITTENT_HOLDUP, INTERMITTENT_UPHILL, lambdaL, nFr, nLv, angle);
    } else if (lambdaL >= 0.01 && nFr <= (lambdaL < 0.4 ? l1 : l4)) {
      holdup = regimeHoldup(INTERMITTENT_HOLDUP, INTERMITTENT_UPHILL, lambdaL, nFr, nLv, angle);
    } else {
      holdup = regimeHoldup(DISTRIBUTED_HOLDUP, null, lambdaL, nFr, nLv, angle);
    }
    return Math.max(lambdaL, Math.min(1.0, holdup));
  }

  /**
   * Calculates the inclination-corrected holdup of one Beggs and Brill flow regime.
   *
   * @param horizontal coefficients a, b and c of the horizontal holdup a lambda^b / Fr^c
   * @param uphill coefficients d, e, f and g of the uphill correction, or null when the regime has none
   * @param lambdaL input liquid fraction
   * @param nFr mixture Froude number
   * @param nLv liquid velocity number
   * @param angle inclination angle (degrees from horizontal)
   * @return liquid holdup before the final bounds are applied
   */
  private static double regimeHoldup(double[] horizontal, double[] uphill, double lambdaL, double nFr, double nLv,
      double angle) {
    double horizontalHoldup = Math.max(lambdaL,
        horizontal[0] * Math.pow(lambdaL, horizontal[1]) / Math.pow(nFr, horizontal[2]));
    double[] inclined = angle >= 0.0 ? uphill : DOWNHILL;
    if (inclined == null) {
      return horizontalHoldup;
    }
    double argument = inclined[0] * Math.pow(lambdaL, inclined[1]) * Math.pow(nLv, inclined[2])
        * Math.pow(nFr, inclined[3]);
    double c = argument > 0.0 ? Math.max(0.0, (1.0 - lambdaL) * Math.log(argument)) : 0.0;
    double sine = Math.sin(1.8 * Math.toRadians(angle));
    return horizontalHoldup * (1.0 + c * (sine - sine * sine * sine / 3.0));
  }

  /**
   * Calculate Beggs-Brill liquid holdup.
   *
   * @param lambdaL input liquid fraction
   * @param nFr Froude number
   * @param angle inclination angle (degrees from horizontal)
   * @return liquid holdup
   */
  private double calculateBeggsBrillHoldup(double lambdaL, double nFr, double angle) {
    if (lambdaL < 1e-6) {
      return 0.0;
    }
    if (lambdaL > 0.9999) {
      return 1.0;
    }

    // Horizontal holdup (base case)
    double a = 0.98;
    double b = 0.4846;
    double c = 0.0868;
    double hl0 = a * Math.pow(lambdaL, b) / Math.pow(nFr + 0.001, c);

    if (hl0 > 1.0) {
      hl0 = 1.0;
    }
    if (hl0 < lambdaL) {
      hl0 = lambdaL;
    }

    // Inclination correction
    double beta = Math.toRadians(angle);
    double sinBeta = Math.sin(beta);

    // Payne correction for uphill flow
    double psi;
    if (sinBeta >= 0) {
      // Uphill flow
      double nLv = 1.0; // simplified
      double C = (1.0 - lambdaL)
          * Math.log(2.96 * Math.pow(lambdaL, 0.305) * Math.pow(nFr, 0.0978) * Math.pow(nLv, 0.0609));
      if (C < 0) {
        C = 0;
      }
      psi = 1.0 + C * (sinBeta - 0.333 * Math.pow(sinBeta, 3));
    } else {
      // Downhill flow
      psi = 1.0 + 0.3 * sinBeta;
    }

    double holdup = hl0 * psi;
    if (holdup > 1.0) {
      holdup = 1.0;
    }
    if (holdup < lambdaL) {
      holdup = lambdaL;
    }

    return holdup;
  }

  /**
   * Calculate pressure drop using Hagedorn-Brown correlation.
   *
   * @param system thermodynamic system
   * @param ops thermodynamic operations
   * @return pressure drop in bar
   */
  private double calculateHagedornBrown(SystemInterface system, ThermodynamicOperations ops) {
    // Hagedorn-Brown is primarily for vertical wells
    // Uses empirical correlations for holdup
    double segmentLength = length / numberOfSegments;
    double sinTheta = Math.sin(Math.toRadians(inclination));
    double totalDp = 0.0;

    SystemInterface workingSystem = system.clone();
    double currentPressure = workingSystem.getPressure("bara");

    for (int i = 0; i < numberOfSegments; i++) {
      ops = new ThermodynamicOperations(workingSystem);
      try {
        ops.TPflash();
        workingSystem.initProperties();
      } catch (Exception e) {
        // If flash fails, use properties from previous segment
        logger.warn("TPflash failed in segment " + i + ", using previous properties");
      }

      double rhoL = workingSystem.getPhase(1).getDensity("kg/m3");
      double rhoG = workingSystem.getPhase(0).getDensity("kg/m3");
      double muL = workingSystem.getPhase(1).getViscosity("kg/msec") * 1000;

      // Check for invalid values
      if (Double.isNaN(rhoL) || Double.isNaN(rhoG) || rhoL <= 0 || rhoG <= 0) {
        logger.warn("Invalid density in segment " + i + ", using simplified calculation");
        // Use a simplified single-phase approach
        rhoL = 800.0; // Default liquid density
        rhoG = workingSystem.getDensity("kg/m3");
        if (Double.isNaN(rhoG) || rhoG <= 0) {
          rhoG = 50.0; // Default gas density
        }
      }

      double area = Math.PI * diameter * diameter / 4.0;
      double qL = workingSystem.getPhase(1).getFlowRate("m3/sec");
      double qG = workingSystem.getPhase(0).getFlowRate("m3/sec");
      double vsL = qL / area;
      double vsG = qG / area;
      double vm = vsL + vsG;

      // Hagedorn-Brown holdup correlation
      double holdup = calculateHBHoldup(vsL, vsG, rhoL, rhoG, muL, diameter);

      double rhoM = holdup * rhoL + (1 - holdup) * rhoG;

      double lambdaL = vsL / (vm + 1e-10);
      double rhoNs = rhoL * lambdaL + rhoG * (1 - lambdaL);
      double Re = rhoNs * vm * diameter / (muL * 0.001 + 1e-10);
      double f = calculateFrictionFactor(Re, roughness, diameter);

      double dpGravity = rhoM * ThermodynamicConstantsInterface.gravity * sinTheta;
      double dpFriction = f * rhoNs * vm * vm / (2 * diameter);

      double dpSegment = (dpGravity + dpFriction) * segmentLength / 1e5;
      totalDp += dpSegment;

      currentPressure -= dpSegment;
      if (currentPressure < 1.0) {
        currentPressure = 1.0;
      }
      moveToSegmentOutlet(workingSystem, currentPressure, segmentLength, i);
    }

    return totalDp;
  }

  /**
   * Calculate Hagedorn-Brown holdup.
   *
   * @param vsL superficial liquid velocity (m/s)
   * @param vsG superficial gas velocity (m/s)
   * @param rhoL liquid density (kg/m³)
   * @param rhoG gas density (kg/m³)
   * @param muL liquid viscosity (Pa·s)
   * @param d pipe diameter (m)
   * @return liquid holdup fraction (dimensionless)
   */
  private double calculateHBHoldup(double vsL, double vsG, double rhoL, double rhoG, double muL, double d) {
    double vm = vsL + vsG;
    double lambdaL = vsL / (vm + 1e-10);

    // Simplified HB correlation
    double nD = 120.872 * d * Math.sqrt(rhoL / 72.0);
    double nL = 0.15726 * muL * Math.pow(1.0 / (rhoL * 72.0 * 72.0 * 72.0), 0.25);
    double nLv = 1.938 * vsL * Math.pow(rhoL / 72.0, 0.25);

    // Dimensionless holdup
    double a = -0.10306 + 0.61777 * Math.log10(nLv + 1) + 0.63295 * Math.log10(nD) - 0.29598 * Math.log10(nL * nLv + 1);
    double holdup = Math.pow(10, a);

    if (holdup > 1.0) {
      holdup = 1.0;
    }
    if (holdup < lambdaL) {
      holdup = lambdaL;
    }

    return holdup;
  }

  /**
   * Calculate pressure drop using Gray correlation (gas wells).
   *
   * @param system thermodynamic system
   * @param ops thermodynamic operations
   * @return pressure drop in bar
   */
  private double calculateGray(SystemInterface system, ThermodynamicOperations ops) {
    double segmentLength = length / numberOfSegments;
    double sinTheta = Math.sin(Math.toRadians(inclination));
    double totalDp = 0.0;

    SystemInterface workingSystem = system.clone();
    double currentPressure = workingSystem.getPressure("bara");

    for (int i = 0; i < numberOfSegments; i++) {
      ops = new ThermodynamicOperations(workingSystem);
      ops.TPflash();
      workingSystem.initProperties();

      PhaseState state = readPhaseState(workingSystem);
      double rhoL = state.rhoL;
      double rhoG = state.rhoG;

      double area = Math.PI * diameter * diameter / 4.0;
      double qL = state.qL;
      double qG = state.qG;
      double vsL = qL / area;
      double vsG = qG / area;
      double vm = vsL + vsG;

      // Gray correlation - developed for gas condensate wells
      double lambdaL = vsL / (vm + 1e-10);

      // Simplified Gray holdup - assumes mist flow dominance
      double holdup = lambdaL * 1.2; // Gray adjustment for entrainment
      if (holdup > 1.0) {
        holdup = 1.0;
      }

      double rhoM = holdup * rhoL + (1 - holdup) * rhoG;

      double rhoNs = rhoL * lambdaL + rhoG * (1 - lambdaL);
      double muG = state.muG * 1000;
      double Re = rhoNs * vm * diameter / (muG * 0.001 + 1e-10);
      double f = calculateFrictionFactor(Re, roughness, diameter);

      double dpGravity = rhoM * ThermodynamicConstantsInterface.gravity * sinTheta;
      double dpFriction = f * rhoNs * vm * vm / (2 * diameter);

      double dpSegment = (dpGravity + dpFriction) * segmentLength / 1e5;
      totalDp += dpSegment;

      currentPressure -= dpSegment;
      if (currentPressure < 1.0) {
        currentPressure = 1.0;
      }
      moveToSegmentOutlet(workingSystem, currentPressure, segmentLength, i);
    }

    return totalDp;
  }

  /** Gas and combined liquid properties of a flashed fluid, independent of phase ordering. */
  private static final class PhaseState {
    private double rhoG = 50.0;
    private double rhoL = 800.0;
    private double muG = 2.0e-5;
    private double muL = 1.0e-3;
    private double qG = 0.0;
    private double qL = 0.0;
    private double sigma = 0.02;
  }

  /**
   * Reads gas and liquid properties by phase type. A single-phase fluid is treated as gas without slip; all liquid
   * phases (oil and aqueous) are combined with volume-weighted density and viscosity. This avoids the discontinuity
   * that index-based access gives between dry gas and gas with a trace of liquid.
   *
   * @param flashed fluid after TPflash and initProperties
   * @return gas and combined liquid properties in SI units
   */
  private PhaseState readPhaseState(SystemInterface flashed) {
    PhaseState st = new PhaseState();
    int n = flashed.getNumberOfPhases();
    double liquidRhoVolume = 0.0;
    double liquidMuVolume = 0.0;
    for (int i = 0; i < n; i++) {
      double q = flashed.getPhase(i).getFlowRate("m3/sec");
      double rho = flashed.getPhase(i).getDensity("kg/m3");
      double mu = flashed.getPhase(i).getViscosity("kg/msec");
      boolean gas = n == 1 || flashed.getPhase(i).getType() == neqsim.thermo.phase.PhaseType.GAS;
      if (gas) {
        st.qG += q;
        st.rhoG = rho;
        st.muG = mu;
      } else {
        st.qL += q;
        liquidRhoVolume += rho * q;
        liquidMuVolume += mu * q;
      }
    }
    if (st.qL > 0.0) {
      st.rhoL = liquidRhoVolume / st.qL;
      st.muL = liquidMuVolume / st.qL;
    }
    if (n >= 2) {
      // Keep the interfacial model's validation of the flashed phase pair.
      double sigma = flashed.getInterphaseProperties().getSurfaceTension(0, 1);
      if (Double.isFinite(sigma)) {
        st.sigma = Math.max(MINIMUM_SURFACE_TENSION, sigma);
      }
    }
    return st;
  }

  /**
   * Calculate pressure drop using Hasan-Kabir mechanistic model.
   *
   * @param system thermodynamic system
   * @param ops thermodynamic operations
   * @return pressure drop in bar
   */
  private double calculateHasanKabir(SystemInterface system, ThermodynamicOperations ops) {
    double segmentLength = length / numberOfSegments;
    double sinTheta = Math.sin(Math.toRadians(inclination));
    double totalDp = 0.0;

    SystemInterface workingSystem = system.clone();
    double currentPressure = workingSystem.getPressure("bara");

    for (int i = 0; i < numberOfSegments; i++) {
      ops = new ThermodynamicOperations(workingSystem);
      ops.TPflash();
      workingSystem.initProperties();

      double rhoL = workingSystem.getPhase(1).getDensity("kg/m3");
      double rhoG = workingSystem.getPhase(0).getDensity("kg/m3");
      double sigma = workingSystem.getInterphaseProperties().getSurfaceTension(0, 1);

      double area = Math.PI * diameter * diameter / 4.0;
      double qL = workingSystem.getPhase(1).getFlowRate("m3/sec");
      double qG = workingSystem.getPhase(0).getFlowRate("m3/sec");
      double vsL = qL / area;
      double vsG = qG / area;
      double vm = vsL + vsG;

      // Hasan-Kabir uses drift-flux model
      double C0 = 1.2; // Distribution coefficient
      double vd = 1.53
          * Math.pow(ThermodynamicConstantsInterface.gravity * sigma * (rhoL - rhoG) / (rhoL * rhoL + 1e-10), 0.25); // Drift
      // velocity

      double lambdaL = vsL / (vm + 1e-10);
      double holdup;
      if (vsG < 0.001) {
        holdup = 1.0;
      } else {
        holdup = 1 - vsG / (C0 * vm + vd);
        if (holdup < 0) {
          holdup = lambdaL;
        }
        if (holdup > 1) {
          holdup = 1.0;
        }
      }

      double rhoM = holdup * rhoL + (1 - holdup) * rhoG;

      double muL = workingSystem.getPhase(1).getViscosity("kg/msec") * 1000;
      double rhoNs = rhoL * lambdaL + rhoG * (1 - lambdaL);
      double Re = rhoNs * vm * diameter / (muL * 0.001 + 1e-10);
      double f = calculateFrictionFactor(Re, roughness, diameter);

      double dpGravity = rhoM * ThermodynamicConstantsInterface.gravity * sinTheta;
      double dpFriction = f * rhoNs * vm * vm / (2 * diameter);

      double dpSegment = (dpGravity + dpFriction) * segmentLength / 1e5;
      totalDp += dpSegment;

      currentPressure -= dpSegment;
      if (currentPressure < 1.0) {
        currentPressure = 1.0;
      }
      moveToSegmentOutlet(workingSystem, currentPressure, segmentLength, i);
    }

    return totalDp;
  }

  /**
   * Calculate pressure drop using Duns-Ros correlation.
   *
   * @param system thermodynamic system
   * @param ops thermodynamic operations
   * @return pressure drop in bar
   */
  private double calculateDunsRos(SystemInterface system, ThermodynamicOperations ops) {
    double segmentLength = length / numberOfSegments;
    double sinTheta = Math.sin(Math.toRadians(inclination));
    double totalDp = 0.0;

    SystemInterface workingSystem = system.clone();
    double currentPressure = workingSystem.getPressure("bara");

    for (int i = 0; i < numberOfSegments; i++) {
      ops = new ThermodynamicOperations(workingSystem);
      ops.TPflash();
      workingSystem.initProperties();

      double rhoL = workingSystem.getPhase(1).getDensity("kg/m3");
      double rhoG = workingSystem.getPhase(0).getDensity("kg/m3");
      double sigma = workingSystem.getInterphaseProperties().getSurfaceTension(0, 1);
      double muL = workingSystem.getPhase(1).getViscosity("kg/msec") * 1000;

      double area = Math.PI * diameter * diameter / 4.0;
      double qL = workingSystem.getPhase(1).getFlowRate("m3/sec");
      double qG = workingSystem.getPhase(0).getFlowRate("m3/sec");
      double vsL = qL / area;
      double vsG = qG / area;
      double vm = vsL + vsG;

      double lambdaL = vsL / (vm + 1e-10);

      // Duns-Ros dimensionless groups
      double nLv = 1.938 * vsL * Math.pow(rhoL / (sigma * 1000 + 1e-10), 0.25);
      double nGv = 1.938 * vsG * Math.pow(rhoL / (sigma * 1000 + 1e-10), 0.25);

      // Simplified holdup
      double holdup = lambdaL * (1 + 0.3 * nGv / (nLv + 1));
      if (holdup > 1) {
        holdup = 1.0;
      }
      if (holdup < lambdaL) {
        holdup = lambdaL;
      }

      double rhoM = holdup * rhoL + (1 - holdup) * rhoG;

      double rhoNs = rhoL * lambdaL + rhoG * (1 - lambdaL);
      double Re = rhoNs * vm * diameter / (muL * 0.001 + 1e-10);
      double f = calculateFrictionFactor(Re, roughness, diameter);

      double dpGravity = rhoM * ThermodynamicConstantsInterface.gravity * sinTheta;
      double dpFriction = f * rhoNs * vm * vm / (2 * diameter);

      double dpSegment = (dpGravity + dpFriction) * segmentLength / 1e5;
      totalDp += dpSegment;

      currentPressure -= dpSegment;
      if (currentPressure < 1.0) {
        currentPressure = 1.0;
      }
      moveToSegmentOutlet(workingSystem, currentPressure, segmentLength, i);
    }

    return totalDp;
  }

  /**
   * Calculate Darcy friction factor using Colebrook-White equation.
   *
   * @param Re Reynolds number
   * @param eps absolute roughness (m)
   * @param d diameter (m)
   * @return Darcy friction factor
   */
  private double calculateFrictionFactor(double Re, double eps, double d) {
    if (Re < 2300) {
      // Laminar flow
      return 64.0 / Re;
    }

    // Turbulent - use Haaland approximation
    double relRoughness = eps / d;
    double f = Math.pow(-1.8 * Math.log10(Math.pow(relRoughness / 3.7, 1.11) + 6.9 / Re), -2);

    return f;
  }

  /**
   * Calculate outlet temperature based on selected model after the pressure integration.
   *
   * @param inletTemp inlet temperature (°C)
   * @return outlet temperature (°C)
   */
  private double calculateOutletTemperature(double inletTemp) {
    switch (temperatureModel) {
    case LINEAR_GRADIENT:
      return surfaceTemperature;
    case RAMEY:
    case HASAN_KABIR:
      return fluidTemperature;
    case ISOTHERMAL:
    default:
      return inletTemp;
    }
  }

  /**
   * Sets the working fluid to the pressure and temperature at the outlet (top) of a segment.
   *
   * @param fluid working fluid, flashed and with properties initialised at the segment inlet
   * @param outletPressure segment outlet pressure (bara)
   * @param segmentLength measured length of the segment (m)
   * @param segment zero-based segment number counted from the bottom of the section
   */
  private void moveToSegmentOutlet(SystemInterface fluid, double outletPressure, double segmentLength, int segment) {
    double distanceToTop = length - (segment + 1) * segmentLength;
    if (temperatureModel == TemperatureModel.LINEAR_GRADIENT) {
      fluidTemperature = surfaceTemperature + (bottomholeTemperature - surfaceTemperature) * distanceToTop / length;
    } else if (temperatureModel != TemperatureModel.ISOTHERMAL) {
      double pressureChange = outletPressure - fluid.getPressure("bara");
      fluidTemperature = calculateHeatExchangeTemperature(fluid, pressureChange, segmentLength, distanceToTop);
    }
    fluid.setPressure(outletPressure, "bara");
    if (temperatureModel != TemperatureModel.ISOTHERMAL) {
      fluid.setTemperature(fluidTemperature, "C");
    }
  }

  /**
   * Calculate the segment outlet temperature for the RAMEY and HASAN_KABIR models.
   *
   * <p>
   * The energy balance is integrated analytically over the segment for the difference between fluid and formation
   * temperature. With constant properties, the RAMEY result therefore equals the closed-form profile for any number of
   * segments. HASAN_KABIR uses the local heat capacity and adds the Joule-Thomson and elevation terms.
   * </p>
   *
   * @param fluid working fluid with properties initialised at the segment inlet
   * @param pressureChange outlet minus inlet pressure of the segment (bar)
   * @param segmentLength measured length of the segment (m)
   * @param distanceToTop measured distance from the segment outlet to the top of the section (m)
   * @return fluid temperature at the segment outlet (°C)
   */
  private double calculateHeatExchangeTemperature(SystemInterface fluid, double pressureChange, double segmentLength,
      double distanceToTop) {
    double sinTheta = Math.sin(Math.toRadians(inclination));
    double formationOutlet = surfaceTemperature + geothermalGradient * (sectionTopDepth + distanceToTop * sinTheta);
    double formationDrop = geothermalGradient * segmentLength * sinTheta;

    double heatCapacityRate = inletHeatCapacityRate;
    double adiabaticChange = 0.0;
    if (temperatureModel == TemperatureModel.HASAN_KABIR) {
      double cp = fluid.getCp("J/kgK");
      heatCapacityRate = fluid.getFlowRate("kg/sec") * cp;
      adiabaticChange = fluid.getJouleThomsonCoefficient("K/bar") * pressureChange
          - ThermodynamicConstantsInterface.gravity * segmentLength * sinTheta / cp;
    }
    if (heatCapacityRate <= 0.0) {
      return formationOutlet;
    }

    double transferUnits = calculateHeatTransferPerLength() * segmentLength / heatCapacityRate;
    double relaxation = transferUnits > 1.0e-12 ? -Math.expm1(-transferUnits) / transferUnits : 1.0;
    double inletExcess = fluidTemperature - (formationOutlet + formationDrop);
    return formationOutlet + inletExcess * Math.exp(-transferUnits) + (formationDrop + adiabaticChange) * relaxation;
  }

  /**
   * Calculate the heat transfer per length and temperature difference between fluid and undisturbed formation from the
   * wellbore resistance (overall coefficient at the tubing inner radius) in series with the transient formation
   * resistance.
   *
   * @return heat transfer coefficient per length in W/(m·K); zero for a perfectly insulated tubing
   */
  private double calculateHeatTransferPerLength() {
    double wellboreResistance = 1.0 / (diameter / 2.0 * overallHeatTransferCoefficient);
    double formationResistance = calculateFormationTimeFunction() / formationThermalConductivity;
    return 2.0 * Math.PI / (wellboreResistance + formationResistance);
  }

  /**
   * Calculate the dimensionless time function of Hasan and Kabir for transient radial heat conduction in the formation
   * at the production time.
   *
   * @return time function (dimensionless)
   */
  private double calculateFormationTimeFunction() {
    double time = FORMATION_DIFFUSIVITY * productionTime * 86400.0 / (WELLBORE_RADIUS * WELLBORE_RADIUS);
    if (time <= 1.5) {
      double root = Math.sqrt(Math.max(0.0, time));
      return 1.1281 * root * (1.0 - 0.3 * root);
    }
    return (0.4063 + 0.5 * Math.log(time)) * (1.0 + 0.6 / time);
  }

  /**
   * Generate VLP curve (required BHP vs flow rate) for the wellhead pressure set with
   * {@link #setWellheadPressure(double)}, using the single-section geometry or the survey.
   *
   * @param flowRates array of flow rates to calculate (MSm³/day for gas)
   * @return 2D array: [0] = flow rates, [1] = required BHP in bara; NaN where no bottomhole pressure below 1500 bara
   * delivers the wellhead pressure (choked or too small tubing)
   */
  public double[][] generateVLPCurve(double[] flowRates) {
    double[][] result = new double[2][flowRates.length];
    SystemInterface baseSystem = getInletStream().getThermoSystem().clone();

    for (int i = 0; i < flowRates.length; i++) {
      result[0][i] = flowRates[i];

      SystemInterface system = baseSystem.clone();
      system.setPressure(wellheadPressure + 50.0, "bara");
      neqsim.process.equipment.stream.Stream tempStream = new neqsim.process.equipment.stream.Stream("temp", system);
      tempStream.setFlowRate(flowRates[i], "MSm3/day");
      tempStream.run();

      result[1][i] = calculateInletPressureForOutlet(tempStream.getThermoSystem(), wellheadPressure, 0.1);
    }

    return result;
  }

  // Getters and setters

  /**
   * Get tubing inner diameter.
   *
   * @return diameter in meters
   */
  @Override
  public double getDiameter() {
    return diameter;
  }

  /**
   * Set tubing inner diameter.
   *
   * @param diameter diameter in meters
   */
  @Override
  public void setDiameter(double diameter) {
    this.diameter = diameter;
  }

  /**
   * Get tubing length.
   *
   * @return length in meters
   */
  @Override
  public double getLength() {
    return length;
  }

  /**
   * Set tubing length (measured depth or TVD depending on use).
   *
   * @param length length in meters
   */
  @Override
  public void setLength(double length) {
    this.length = length;
  }

  /**
   * Get inclination angle.
   *
   * @return inclination in degrees from horizontal (90 = vertical)
   */
  public double getInclination() {
    return inclination;
  }

  /**
   * Set inclination angle.
   *
   * @param inclination degrees from horizontal (90 = vertical)
   */
  public void setInclination(double inclination) {
    this.inclination = inclination;
  }

  /**
   * Get pipe roughness.
   *
   * @return roughness in meters
   */
  public double getRoughness() {
    return roughness;
  }

  /**
   * Set pipe roughness.
   *
   * @param roughness roughness in meters
   */
  public void setRoughness(double roughness) {
    this.roughness = roughness;
  }

  /**
   * Get wellhead pressure.
   *
   * @return wellhead pressure in bara
   */
  public double getWellheadPressure() {
    return wellheadPressure;
  }

  /**
   * Set wellhead pressure for VLP calculations.
   *
   * @param pressure wellhead pressure in bara
   */
  public void setWellheadPressure(double pressure) {
    this.wellheadPressure = pressure;
  }

  /**
   * Get calculated pressure drop.
   *
   * @return pressure drop in bar
   */
  @Override
  public double getPressureDrop() {
    return pressureDrop;
  }

  /**
   * Get VLP correlation type.
   *
   * @return correlation type
   */
  public CorrelationType getCorrelationType() {
    return correlationType;
  }

  /**
   * Set VLP correlation type.
   *
   * @param correlationType correlation to use
   */
  public void setCorrelationType(CorrelationType correlationType) {
    this.correlationType = correlationType;
  }

  /**
   * Get temperature model.
   *
   * @return temperature model
   */
  public TemperatureModel getTemperatureModel() {
    return temperatureModel;
  }

  /**
   * Set temperature model.
   *
   * @param temperatureModel model to use
   */
  public void setTemperatureModel(TemperatureModel temperatureModel) {
    this.temperatureModel = temperatureModel;
  }

  /**
   * Set surface temperature: the wellhead fluid temperature for LINEAR_GRADIENT, and the formation temperature at the
   * wellhead for RAMEY and HASAN_KABIR.
   *
   * @param temp temperature in °C
   */
  public void setSurfaceTemperature(double temp) {
    this.surfaceTemperature = temp;
  }

  /**
   * Set bottomhole temperature for LINEAR_GRADIENT. RAMEY and HASAN_KABIR start from the inlet fluid temperature.
   *
   * @param temp temperature in °C
   */
  public void setBottomholeTemperature(double temp) {
    this.bottomholeTemperature = temp;
  }

  /**
   * Set geothermal gradient for RAMEY and HASAN_KABIR.
   *
   * @param gradient gradient in °C per m true vertical depth
   */
  public void setGeothermalGradient(double gradient) {
    this.geothermalGradient = gradient;
  }

  /**
   * Set formation thermal conductivity for RAMEY and HASAN_KABIR.
   *
   * @param k conductivity in W/m·K
   */
  public void setFormationThermalConductivity(double k) {
    this.formationThermalConductivity = k;
  }

  /**
   * Set overall heat transfer coefficient between fluid and formation interface for RAMEY and HASAN_KABIR, referenced
   * to the tubing inner radius. Zero gives a perfectly insulated tubing.
   *
   * @param u coefficient in W/m²·K
   */
  public void setOverallHeatTransferCoefficient(double u) {
    this.overallHeatTransferCoefficient = u;
  }

  /**
   * Set production time of the formation time function for RAMEY and HASAN_KABIR.
   *
   * @param days production time in days
   */
  public void setProductionTime(double days) {
    this.productionTime = days;
  }

  /**
   * Set number of segments for numerical integration.
   *
   * @param n number of segments
   */
  public void setNumberOfSegments(int n) {
    this.numberOfSegments = n;
  }
}
