package neqsim.pvtsimulation.flowassurance;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * De Boer plot-based screening for asphaltene precipitation risk.
 *
 * <p>
 * The De Boer plot is an empirical screening tool developed from field experience that correlates asphaltene problems
 * with two key parameters:
 * </p>
 * <ul>
 * <li>Undersaturation pressure: ΔP = P_reservoir - P_saturation (bubble point)</li>
 * <li>In-situ oil density at reservoir conditions</li>
 * </ul>
 *
 * <p>
 * The plot divides the P-density space into regions of varying asphaltene precipitation risk. Light oils (low in-situ
 * density) with high undersaturation are most prone to asphaltene problems.
 * </p>
 *
 * <p>
 * Reference: de Boer, R.B., Leerlooyer, K., Eigner, M.R.P., and van Bergen, A.R.D. (1995). "Screening of Crude Oils for
 * Asphalt Precipitation: Theory, Practice, and the Selection of Inhibitors." SPE Production &amp; Facilities, February
 * 1995.
 * </p>
 *
 * <p>
 * Example usage:
 * </p>
 *
 * <pre>
 * DeBoerAsphalteneScreening screening = new DeBoerAsphalteneScreening();
 * screening.setReservoirPressure(450.0); // bara
 * screening.setSaturationPressure(150.0); // bara
 * screening.setInSituDensity(750.0); // kg/m3
 *
 * String risk = screening.evaluateRisk();
 * double riskIndex = screening.calculateRiskIndex();
 * </pre>
 *
 * @author ASMF
 * @version 1.0
 */
public class DeBoerAsphalteneScreening {

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(DeBoerAsphalteneScreening.class);

  /** Reservoir pressure in bara. */
  private double reservoirPressure;

  /** Saturation (bubble point) pressure in bara. */
  private double saturationPressure;

  /** Reservoir temperature in Kelvin. */
  private double reservoirTemperature;

  /** In-situ oil density in kg/m3. */
  private double inSituDensity;

  /** Asphaltene content (weight fraction). */
  private double asphalteneContent = 0.0;

  /** Relative distance from a calculated bubble point where the number of phases is checked. */
  private static final double BUBBLE_POINT_CHECK_STEP = 0.02;

  /** Reference to thermodynamic system for property calculations. */
  private SystemInterface system;

  // De Boer correlation constants (derived from original SPE 24987 plot).
  // The original boundaries are curved (roughly quadratic in density).
  // Quadratic fit: dP = a * rho^2 + b * rho + c, where rho is in kg/m3 and dP in bar.
  // These coefficients were digitized from the original 1995 publication.

  /** Quadratic coefficient for severe boundary (bar / (kg/m3)^2). */
  private static final double SEVERE_A = 3.5e-3;

  /** Linear coefficient for severe boundary (bar / (kg/m3)). */
  private static final double SEVERE_B = -4.0;

  /** Constant for severe boundary (bar). */
  private static final double SEVERE_C = 1250.0;

  /** Quadratic coefficient for slight boundary. */
  private static final double SLIGHT_A = 2.0e-3;

  /** Linear coefficient for slight boundary. */
  private static final double SLIGHT_B = -2.3;

  /** Constant for slight boundary. */
  private static final double SLIGHT_C = 720.0;

  /** Quadratic coefficient for no-problem boundary. */
  private static final double NO_PROBLEM_A = 1.2e-3;

  /** Linear coefficient for no-problem boundary. */
  private static final double NO_PROBLEM_B = -1.2;

  /** Constant for no-problem boundary. */
  private static final double NO_PROBLEM_C = 350.0;

  /**
   * Risk level enumeration based on De Boer plot regions.
   */
  public enum DeBoerRisk {
    /** No asphaltene problems expected. */
    NO_PROBLEM("No Problem - Asphaltene precipitation unlikely"),

    /** Slight/possible problems. */
    SLIGHT_PROBLEM("Slight Problem - Minor asphaltene issues possible"),

    /** Moderate problems expected. */
    MODERATE_PROBLEM("Moderate Problem - Asphaltene management recommended"),

    /** Severe problems expected. */
    SEVERE_PROBLEM("Severe Problem - Significant asphaltene precipitation expected");

    private final String description;

    DeBoerRisk(String description) {
      this.description = description;
    }

    public String getDescription() {
      return description;
    }
  }

  /**
   * Default constructor.
   */
  public DeBoerAsphalteneScreening() {
  }

  /**
   * Constructor with key parameters.
   *
   * @param reservoirPressure reservoir pressure (bara)
   * @param saturationPressure bubble point pressure (bara)
   * @param inSituDensity in-situ oil density (kg/m3)
   */
  public DeBoerAsphalteneScreening(double reservoirPressure, double saturationPressure, double inSituDensity) {
    this.reservoirPressure = reservoirPressure;
    this.saturationPressure = saturationPressure;
    this.inSituDensity = inSituDensity;
  }

  /**
   * Constructor with thermodynamic system.
   *
   * @param system thermodynamic system for property calculations
   * @param reservoirPressure reservoir pressure (bara)
   * @param reservoirTemperature reservoir temperature (K)
   */
  public DeBoerAsphalteneScreening(SystemInterface system, double reservoirPressure, double reservoirTemperature) {
    this.system = system.clone();
    this.reservoirPressure = reservoirPressure;
    this.reservoirTemperature = reservoirTemperature;
  }

  /**
   * Calculates the undersaturation pressure.
   *
   * @return undersaturation pressure ΔP = P_res - P_sat (bar)
   */
  public double getUndersaturationPressure() {
    return reservoirPressure - saturationPressure;
  }

  /**
   * Compatibility alias for {@link #getInSituAPIEquivalent()}. This is not stock-tank API gravity.
   *
   * @return API equivalent based on live-oil density
   */
  public double getAPIGravity() {
    return getInSituAPIEquivalent();
  }

  /**
   * Express the in-situ density on the API scale using a nominal water density of 1000 kg/m3. This does not flash or
   * stabilize the oil. Stock-tank API gravity requires the specific gravity of the stabilized oil at 60/60 degrees F.
   * The De Boer risk calculation uses in-situ density directly.
   *
   * @return in-situ API equivalent, or NaN for nonpositive density
   */
  public double getInSituAPIEquivalent() {
    // API = 141.5 / SG - 131.5
    // SG = density / 1000 (assuming water = 1000 kg/m3)
    double sg = inSituDensity / 1000.0;
    if (sg <= 0) {
      return Double.NaN;
    }
    return 141.5 / sg - 131.5;
  }

  /**
   * Calculates the De Boer risk index.
   *
   * <p>
   * The risk index is a normalized value indicating the position relative to the De Boer boundary lines. Higher values
   * indicate greater risk.
   * </p>
   *
   * @return risk index (0 = no risk, 1 = boundary of severe problems, &gt;1 = severe)
   */
  public double calculateRiskIndex() {
    double deltaP = getUndersaturationPressure();

    // Calculate the "critical" undersaturation for this density
    // This is the undersaturation at which problems begin
    double criticalDeltaP = boundaries(inSituDensity)[0];

    if (criticalDeltaP <= 0) {
      criticalDeltaP = 50.0; // Minimum threshold
    }

    // Risk index is ratio of actual to critical undersaturation
    double riskIndex = deltaP / criticalDeltaP;

    // Adjust for asphaltene content if known
    if (asphalteneContent > 0) {
      // Higher asphaltene content increases risk: 2 wt% leaves it unchanged and 5 wt% doubles it.
      double asphalteneMultiplier = 1.0 + (asphalteneContent - 0.02) / 0.03;
      if (asphalteneMultiplier < 0.5) {
        asphalteneMultiplier = 0.5;
      }
      riskIndex *= asphalteneMultiplier;
    }

    return Math.max(0, riskIndex);
  }

  /**
   * Evaluates the asphaltene risk using the De Boer plot correlation.
   *
   * @return risk level based on De Boer boundaries
   */
  public DeBoerRisk evaluateRisk() {
    double deltaP = getUndersaturationPressure();

    // Calculate quadratic boundary values for this density
    double[] bounds = boundaries(inSituDensity);
    double noProblemsThreshold = bounds[0];
    double slightThreshold = bounds[1];
    double severeThreshold = bounds[2];

    // Classify based on position relative to boundaries.
    // Use max(0, threshold) to avoid negative thresholds at extreme densities,
    // but still allow classification for light oils where threshold may be small.
    if (deltaP >= Math.max(0, severeThreshold)) {
      return DeBoerRisk.SEVERE_PROBLEM;
    } else if (deltaP >= Math.max(0, slightThreshold)) {
      return DeBoerRisk.MODERATE_PROBLEM;
    } else if (deltaP >= Math.max(0, noProblemsThreshold)) {
      return DeBoerRisk.SLIGHT_PROBLEM;
    } else {
      return DeBoerRisk.NO_PROBLEM;
    }
  }

  /**
   * Evaluates a quadratic boundary curve at the given density.
   *
   * @param density in-situ density (kg/m3)
   * @param a quadratic coefficient
   * @param b linear coefficient
   * @param c constant term
   * @return boundary undersaturation pressure (bar)
   */
  /**
   * Returns the three undersaturation boundaries at a density, ordered so that no-problem &lt;= slight &lt;= severe.
   *
   * <p>
   * The fitted quadratic for the no-problem boundary lies above the slight boundary for densities below about 800 kg/m3
   * (for example 98 bar against 90 bar at 700 kg/m3). Unordered, a point between the two curves skipped the
   * SLIGHT_PROBLEM class and was reported as MODERATE_PROBLEM although it lay below the no-problem curve. The
   * no-problem boundary is therefore capped at the slight boundary; where the fitted curves cross, the slight-problem
   * band has zero width.
   * </p>
   *
   * @param density in-situ density (kg/m3)
   * @return array {noProblem, slight, severe} in bar
   */
  public static double[] boundaries(double density) {
    double severe = calculateBoundary(density, SEVERE_A, SEVERE_B, SEVERE_C);
    double slight = calculateBoundary(density, SLIGHT_A, SLIGHT_B, SLIGHT_C);
    double noProblem = calculateBoundary(density, NO_PROBLEM_A, NO_PROBLEM_B, NO_PROBLEM_C);
    noProblem = Math.min(noProblem, slight);
    severe = Math.max(severe, slight);
    return new double[] {noProblem, slight, severe};
  }

  private static double calculateBoundary(double density, double a, double b, double c) {
    return a * density * density + b * density + c;
  }

  /**
   * Calculates the bubble point pressure from the thermodynamic system at the reservoir temperature.
   *
   * <p>
   * The result is checked with a flash just above and just below it, because the solver can stop at a pressure that is
   * no bubble point, for example for a gas.
   * </p>
   *
   * @return bubble point pressure (bara), or NaN if the fluid has no bubble point at this temperature
   */
  public double calculateSaturationPressure() {
    if (system == null) {
      logger.warn("No thermodynamic system set - cannot calculate saturation pressure");
      return Double.NaN;
    }

    try {
      SystemInterface workSystem = system.clone();
      workSystem.setTemperature(reservoirTemperature);
      ThermodynamicOperations ops = new ThermodynamicOperations(workSystem);
      ops.bubblePointPressureFlash(false);
      double pressure = workSystem.getPressure();
      saturationPressure = isBubblePoint(pressure) ? pressure : Double.NaN;
    } catch (Exception e) {
      logger.error("Failed to calculate bubble point: {}", e.getMessage());
      saturationPressure = Double.NaN;
    }
    return saturationPressure;
  }

  /**
   * Checks that a small amount of gas forms when the pressure falls through a candidate bubble point.
   *
   * <p>
   * The phases are counted and compared by density, not by their names, because a light oil near its critical point can
   * be named gas. At a dew point the new phase is the heavy one, so the light phase then holds most of the moles.
   * </p>
   *
   * @param pressure candidate pressure (bara)
   * @return true if the pressure is a bubble point
   */
  private boolean isBubblePoint(double pressure) {
    if (!Double.isFinite(pressure) || pressure <= 0.0) {
      return false;
    }
    SystemInterface above = flashAtReservoirTemperature(pressure * (1.0 + BUBBLE_POINT_CHECK_STEP));
    SystemInterface below = flashAtReservoirTemperature(pressure * (1.0 - BUBBLE_POINT_CHECK_STEP));
    if (below.getNumberOfPhases() <= above.getNumberOfPhases()) {
      return false;
    }
    int lightest = 0;
    for (int i = 1; i < below.getNumberOfPhases(); i++) {
      if (below.getPhase(i).getDensity("kg/m3") < below.getPhase(lightest).getDensity("kg/m3")) {
        lightest = i;
      }
    }
    return below.getBeta(lightest) < 0.5;
  }

  /**
   * Flashes a copy of the fluid at the reservoir temperature.
   *
   * @param pressure pressure (bara)
   * @return flashed copy with densities
   */
  private SystemInterface flashAtReservoirTemperature(double pressure) {
    SystemInterface workSystem = system.clone();
    workSystem.setTemperature(reservoirTemperature);
    workSystem.setPressure(pressure);
    new ThermodynamicOperations(workSystem).TPflash();
    workSystem.initPhysicalProperties("density");
    return workSystem;
  }

  /**
   * Calculates the in-situ density from the thermodynamic system.
   *
   * @return in-situ oil density (kg/m3), or NaN if the flash fails
   */
  public double calculateInSituDensity() {
    if (system == null) {
      logger.warn("No thermodynamic system set - cannot calculate density");
      return Double.NaN;
    }

    try {
      SystemInterface workSystem = flashAtReservoirTemperature(reservoirPressure);

      // Get oil phase density (usually phase 0 or 1 depending on conditions)
      if (workSystem.hasPhaseType("oil")) {
        inSituDensity = workSystem.getPhase("oil").getDensity("kg/m3");
      } else if (workSystem.getNumberOfPhases() > 0) {
        inSituDensity = workSystem.getPhase(0).getDensity("kg/m3");
      }
    } catch (Exception e) {
      logger.error("Failed to calculate density: {}", e.getMessage());
      inSituDensity = Double.NaN;
    }
    return inSituDensity;
  }

  /**
   * Performs complete screening using thermodynamic system for properties.
   *
   * @return comprehensive screening result
   */
  public String performScreening() {
    StringBuilder result = new StringBuilder();
    result.append("=== DE BOER ASPHALTENE SCREENING ===\n\n");

    // Calculate properties if system available
    if (system != null) {
      if (Double.isNaN(saturationPressure) || saturationPressure <= 0) {
        result.append("Calculating saturation pressure...\n");
        calculateSaturationPressure();
      }
      if (Double.isNaN(inSituDensity) || inSituDensity <= 0) {
        result.append("Calculating in-situ density...\n");
        calculateInSituDensity();
      }
    }

    // Input parameters
    result.append("INPUT PARAMETERS:\n");
    result.append(String.format("  Reservoir Pressure: %.1f bara%n", reservoirPressure));
    result.append(String.format("  Saturation Pressure: %.1f bara%n", saturationPressure));
    result.append(String.format("  Undersaturation: %.1f bar%n", getUndersaturationPressure()));
    result.append(String.format("  In-situ Density: %.1f kg/m3%n", inSituDensity));
    result.append(
        String.format("  In-situ API equivalent: %.1f (not stock-tank API gravity)%n", getInSituAPIEquivalent()));
    if (asphalteneContent > 0) {
      result.append(String.format("  Asphaltene Content: %.1f wt%%%n", asphalteneContent * 100));
    }
    result.append("\n");

    if (Double.isNaN(saturationPressure) || Double.isNaN(inSituDensity)) {
      result.append("RISK ASSESSMENT:\n");
      result.append("  Not available. The saturation pressure or the density could not be calculated.\n");
      return result.toString();
    }

    // Risk assessment
    DeBoerRisk risk = evaluateRisk();
    double riskIndex = calculateRiskIndex();

    result.append("RISK ASSESSMENT:\n");
    result.append(String.format("  Risk Level: %s%n", risk.name()));
    result.append(String.format("  Risk Index: %.2f%n", riskIndex));
    result.append(String.format("  Description: %s%n", risk.getDescription()));
    result.append("\n");

    // Boundary analysis
    result.append("DE BOER PLOT POSITION:\n");
    double[] plotBounds = boundaries(inSituDensity);
    double severeThreshold = plotBounds[2];
    double slightThreshold = plotBounds[1];
    result.append(String.format("  Severe problem boundary: %.1f bar%n", Math.max(0, severeThreshold)));
    result.append(String.format("  Slight problem boundary: %.1f bar%n", Math.max(0, slightThreshold)));
    result.append(String.format("  Current undersaturation: %.1f bar%n", getUndersaturationPressure()));

    return result.toString();
  }

  /**
   * Generates De Boer plot data for visualization.
   *
   * <p>
   * Returns arrays suitable for plotting the De Boer boundaries and the current operating point.
   * </p>
   *
   * @param minDensity minimum density for plot (kg/m3)
   * @param maxDensity maximum density for plot (kg/m3)
   * @param numPoints number of points per curve
   * @return 2D array: [0]=densities, [1]=no problem line, [2]=slight line, [3]=severe line
   */
  public double[][] generatePlotData(double minDensity, double maxDensity, int numPoints) {
    double[][] data = new double[4][numPoints];
    double step = (maxDensity - minDensity) / (numPoints - 1);

    for (int i = 0; i < numPoints; i++) {
      double density = minDensity + i * step;
      data[0][i] = density;
      double[] bounds = boundaries(density);
      data[1][i] = Math.max(0, bounds[0]);
      data[2][i] = Math.max(0, bounds[1]);
      data[3][i] = Math.max(0, bounds[2]);
    }

    return data;
  }

  // Getters and setters

  public double getReservoirPressure() {
    return reservoirPressure;
  }

  public void setReservoirPressure(double reservoirPressure) {
    this.reservoirPressure = reservoirPressure;
  }

  public double getSaturationPressure() {
    return saturationPressure;
  }

  public void setSaturationPressure(double saturationPressure) {
    this.saturationPressure = saturationPressure;
  }

  public double getReservoirTemperature() {
    return reservoirTemperature;
  }

  public void setReservoirTemperature(double reservoirTemperature) {
    this.reservoirTemperature = reservoirTemperature;
  }

  public double getInSituDensity() {
    return inSituDensity;
  }

  public void setInSituDensity(double inSituDensity) {
    this.inSituDensity = inSituDensity;
  }

  public double getAsphalteneContent() {
    return asphalteneContent;
  }

  public void setAsphalteneContent(double asphalteneContent) {
    this.asphalteneContent = asphalteneContent;
  }

  public void setSystem(SystemInterface system) {
    this.system = system.clone();
  }
}
