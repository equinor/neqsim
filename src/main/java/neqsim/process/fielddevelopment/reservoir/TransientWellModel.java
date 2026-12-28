package neqsim.process.fielddevelopment.reservoir;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Transient well model with time-dependent IPR.
 *
 * <p>
 * This class models transient pressure behavior in production and injection wells, including:
 * </p>
 * <ul>
 * <li><b>Pressure Buildup:</b> Shut-in pressure recovery analysis</li>
 * <li><b>Pressure Drawdown:</b> Flowing pressure decline during production</li>
 * <li><b>Superposition:</b> Effect of multiple rate changes</li>
 * <li><b>Radius of Investigation:</b> Time-dependent drainage area</li>
 * <li><b>Boundary Effects:</b> Transition from infinite-acting to boundary-dominated</li>
 * </ul>
 *
 * <h2>Mathematical Basis</h2>
 * <p>
 * The line-source solution for radial flow in an infinite-acting reservoir:
 * </p>
 * <p>
 * <code>ΔP = (q·μ)/(4πkh) × Ei(-r²/(4·η·t))</code>
 * </p>
 * <p>
 * where η = k/(φ·μ·ct) is the hydraulic diffusivity. For the wellbore (r=rw), using the logarithmic approximation:
 * </p>
 * <p>
 * <code>P_wf = P_i - (q·μ)/(4πkh) × [ln(4·η·t/r_w²) - γ + 2S]</code>
 * </p>
 *
 * <h2>Superposition Principle</h2>
 * <p>
 * For multiple rate changes at times t₁, t₂, ... tₙ with rates q₁, q₂, ... qₙ:
 * </p>
 * <p>
 * <code>ΔP(t) = Σ (qᵢ - qᵢ₋₁) × P_D(t - tᵢ)</code>
 * </p>
 * <p>
 * This allows modeling complex production histories including shut-ins and rate changes.
 * </p>
 *
 * <h2>Outer boundary</h2>
 * <p>
 * The well is in the centre of a circle with the drainage radius. {@link BoundaryType} selects what happens there. All
 * three types give the same pressure until the disturbance has reached the boundary and come back (η·t / r_e² = 0.05).
 * </p>
 *
 * <h2>Usage Example - Drawdown Analysis</h2>
 *
 * <pre>{@code
 * TransientWellModel well = new TransientWellModel();
 * well.setReservoirPressure(250.0, "bara");
 * well.setPermeability(100.0, "mD");
 * well.setFormationThickness(30.0, "m");
 * well.setPorosity(0.20);
 * well.setTotalCompressibility(1.5e-4, "1/bar");
 * well.setFluidViscosity(0.5, "cP");
 * well.setWellboreRadius(0.1, "m");
 * well.setSkinFactor(2.0);
 *
 * // Calculate flowing pressure after 10 hours at 1000 Sm3/day
 * DrawdownResult result = well.calculateDrawdown(1000.0, 10.0);
 * System.out.println("Pwf after 10 hours: " + result.flowingPressure + " bara");
 * }</pre>
 *
 * <h2>Usage Example - Buildup Analysis (Horner Method)</h2>
 *
 * <pre>{@code
 * // Well flowed at 1500 Sm3/day for 100 hours before shut-in
 * well.addRateChange(0.0, 1500.0); // Start production
 * well.addRateChange(100.0, 0.0); // Shut-in
 *
 * BuildupResult buildup = well.calculateBuildup(24.0); // After 24 hrs shut-in
 * System.out.println("Pws: " + buildup.shutInPressure + " bara");
 * System.out.println("Permeability from slope: " + buildup.permeabilityFromSlope + " mD");
 * System.out.println("Skin from intercept: " + buildup.skinFromIntercept);
 * }</pre>
 *
 * @author ESOL
 * @version 1.0
 * @see InjectionWellModel
 */
public class TransientWellModel implements Serializable {
  private static final long serialVersionUID = 1000L;

  /** Logger. */
  private static final Logger logger = LogManager.getLogger(TransientWellModel.class);

  private static final double PI = Math.PI;

  /** Below this ratio of drainage radius to wellbore radius the well can not be treated as a line. */
  private static final double MINIMUM_RADIUS_RATIO = 10.0;

  /** Natural logarithm of 10, converting ln-based slopes to per-log-cycle slopes. */
  private static final double LN10 = Math.log(10.0);

  /**
   * Well type.
   */
  public enum WellType {
    /** Oil producer. */
    OIL_PRODUCER,
    /** Gas producer. */
    GAS_PRODUCER,
    /** Water injector. */
    WATER_INJECTOR,
    /** Gas injector. */
    GAS_INJECTOR
  }

  /**
   * Boundary type for late-time effects.
   */
  public enum BoundaryType {
    /** Infinite-acting reservoir. The drainage radius does not change the pressure. */
    INFINITE,
    /** Closed reservoir. No fluid flows in at the drainage radius, so the average pressure falls with production. */
    NO_FLOW,
    /** The drainage radius stays at the initial pressure (strong aquifer), so the flow becomes steady. */
    CONSTANT_PRESSURE
  }

  // Well type
  private WellType wellType = WellType.OIL_PRODUCER;
  private BoundaryType boundaryType = BoundaryType.INFINITE;

  // Reservoir parameters
  private double initialPressure = 250.0; // bara
  private double currentPressure = 250.0; // bara (updated with depletion)
  private double permeability = 100.0; // mD
  private double formationThickness = 30.0; // m
  private double porosity = 0.20; // fraction
  private double totalCompressibility = 1.5e-4; // 1/bar
  private double drainageRadius = 500.0; // m
  private double reservoirTemperature = 363.15; // K

  // Well parameters
  private double wellboreRadius = 0.1; // m
  private double skinFactor = 0.0;

  // Fluid properties
  private double fluidViscosity = 0.5; // cP
  private double fluidDensity = 800.0; // kg/m³
  private double formationVolumeFactor = 1.2; // reservoir m³/std m³

  // Rate history for superposition
  private List<RateChange> rateHistory = new ArrayList<>();

  // Derived properties (calculated)
  private double hydraulicDiffusivity; // m²/s
  private double transmissibility; // m³/(bar·s)

  /**
   * Rate change event for superposition.
   */
  public static class RateChange implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Time of rate change (hours). */
    public double time;

    /** Rate after change (Sm³/day). */
    public double rate;

    /**
     * Creates a rate change event.
     *
     * @param time time of change (hours from start)
     * @param rate rate after change (Sm³/day)
     */
    public RateChange(double time, double rate) {
      this.time = time;
      this.rate = rate;
    }
  }

  /**
   * Result of drawdown calculation.
   */
  public static class DrawdownResult implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Time (hours). */
    public double time;

    /** Flow rate (Sm³/day). */
    public double flowRate;

    /** Initial reservoir pressure (bara). */
    public double initialPressure;

    /** Flowing bottomhole pressure (bara). */
    public double flowingPressure;

    /** Pressure drawdown (bar). */
    public double drawdown;

    /** Radius of investigation (m). */
    public double radiusOfInvestigation;

    /**
     * Whether the radius of investigation is less than half the drainage radius, so the boundary is not felt yet.
     */
    public boolean infiniteActing;

    /** Rate divided by the drawdown from the initial pressure (Sm³/day/bar). */
    public double productivityIndex;

    /**
     * Average reservoir pressure from the volume balance of a closed reservoir (bara). NaN for the other boundary
     * types, where the model has no closed volume.
     */
    public double averagePressure = Double.NaN;

    /** Messages about results that are not physically possible. Empty when there is nothing to report. */
    public List<String> warnings = new ArrayList<>();

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      sb.append("Drawdown Analysis Result\n");
      sb.append("========================\n");
      sb.append(String.format("Time: %.1f hours%n", time));
      sb.append(String.format("Rate: %.0f Sm³/day%n", flowRate));
      sb.append(String.format("Pi: %.1f bara%n", initialPressure));
      sb.append(String.format("Pwf: %.1f bara%n", flowingPressure));
      sb.append(String.format("Drawdown: %.1f bar%n", drawdown));
      sb.append(String.format("Rinv: %.0f m%n", radiusOfInvestigation));
      sb.append(String.format("Infinite-acting: %s%n", infiniteActing));
      sb.append(String.format("PI: %.2f Sm³/day/bar%n", productivityIndex));
      appendAveragePressureAndWarnings(sb, averagePressure, warnings);
      return sb.toString();
    }
  }

  /**
   * Result of buildup calculation.
   */
  public static class BuildupResult implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Shut-in time (hours). */
    public double shutInTime;

    /** Producing time before shut-in (hours). */
    public double producingTime;

    /** Rate before shut-in (Sm³/day). */
    public double rateBeforeShutIn;

    /** Shut-in pressure (bara). */
    public double shutInPressure;

    /** Initial reservoir pressure (bara). */
    public double initialPressure;

    /** Pressure recovery (bar). */
    public double pressureRecovery;

    /** Permeability from Horner slope (mD). */
    public double permeabilityFromSlope;

    /** Skin factor from intercept. */
    public double skinFromIntercept;

    /**
     * Extrapolated pressure P* (bara). It is the initial pressure of an infinite reservoir, but not the average
     * pressure of a bounded one.
     */
    public double extrapolatedPressure;

    /**
     * Average reservoir pressure from the volume balance of a closed reservoir (bara). NaN for the other boundary
     * types, where the model has no closed volume.
     */
    public double averagePressure = Double.NaN;

    /** Messages about limits of the analysis and results that are not physically possible. */
    public List<String> warnings = new ArrayList<>();

    /** Horner slope (bar/log cycle). */
    public double hornerSlope;

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      sb.append("Buildup Analysis Result\n");
      sb.append("=======================\n");
      sb.append(String.format("Producing time: %.1f hours%n", producingTime));
      sb.append(String.format("Shut-in time: %.1f hours%n", shutInTime));
      sb.append(String.format("Rate before shut-in: %.0f Sm³/day%n", rateBeforeShutIn));
      sb.append(String.format("Pws: %.1f bara%n", shutInPressure));
      sb.append(String.format("P*: %.1f bara%n", extrapolatedPressure));
      sb.append(String.format("Horner slope: %.2f bar/log cycle%n", hornerSlope));
      sb.append(String.format("k (from slope): %.1f mD%n", permeabilityFromSlope));
      sb.append(String.format("S (from intercept): %.1f%n", skinFromIntercept));
      appendAveragePressureAndWarnings(sb, averagePressure, warnings);
      return sb.toString();
    }
  }

  /**
   * Adds the average pressure, when there is one, and the warnings to the text of a result.
   *
   * @param text text to add to
   * @param averagePressure average reservoir pressure in bara, or NaN
   * @param warnings warnings of the result
   */
  private static void appendAveragePressureAndWarnings(StringBuilder text, double averagePressure,
      List<String> warnings) {
    if (!Double.isNaN(averagePressure)) {
      text.append(String.format("Average pressure: %.1f bara%n", averagePressure));
    }
    for (String warning : warnings) {
      text.append(String.format("Warning: %s%n", warning));
    }
  }

  /**
   * Transient pressure profile point.
   */
  public static class PressurePoint implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Time (hours). */
    public double time;

    /** Pressure (bara). */
    public double pressure;

    /** Rate at this time (Sm³/day). */
    public double rate;

    /**
     * Constructor.
     *
     * @param time time in hours
     * @param pressure pressure in bara
     * @param rate rate in Sm³/day
     */
    public PressurePoint(double time, double pressure, double rate) {
      this.time = time;
      this.pressure = pressure;
      this.rate = rate;
    }
  }

  /**
   * Creates a new transient well model with default parameters.
   */
  public TransientWellModel() {
    updateDerivedProperties();
  }

  /**
   * Updates derived properties from input parameters.
   */
  private void updateDerivedProperties() {
    // Convert permeability to m² (from mD)
    double kSI = permeability * 9.869233e-16; // m²

    // Convert viscosity to Pa·s (from cP)
    double muSI = fluidViscosity * 1e-3; // Pa·s

    // Hydraulic diffusivity η = k / (φ·μ·ct)
    // ct in 1/Pa (convert from 1/bar)
    double ctSI = totalCompressibility / 1e5; // 1/Pa
    hydraulicDiffusivity = kSI / (porosity * muSI * ctSI); // m²/s

    // Transmissibility kh/μ
    // Result in m³/(Pa·s), convert to m³/(bar·s)
    transmissibility = kSI * formationThickness / muSI * 1e5; // m³/(bar·s)
  }

  // ============================================================================
  // CALCULATION METHODS
  // ============================================================================

  /**
   * Calculates drawdown pressure at a given time.
   *
   * @param rate production rate (Sm³/day)
   * @param timeHours time since start of production (hours)
   * @return drawdown result, with warnings when the well can not deliver the rate for this time
   * @throws IllegalArgumentException if the time is negative or either input is non-finite
   * @throws IllegalStateException if the reservoir or well data can not be used
   */
  public DrawdownResult calculateDrawdown(double rate, double timeHours) {
    if (!Double.isFinite(timeHours) || timeHours < 0.0 || !Double.isFinite(rate)) {
      throw new IllegalArgumentException("Time must be finite and non-negative and rate must be finite, got "
          + timeHours + " hours and " + rate + " Sm3/day");
    }
    updateDerivedProperties();
    validateReservoirData();

    DrawdownResult result = new DrawdownResult();
    result.time = timeHours;
    result.flowRate = rate;
    result.initialPressure = initialPressure;

    // Convert time to seconds
    double timeSec = timeHours * 3600.0;

    // Calculate radius of investigation
    result.radiusOfInvestigation = calculateRadiusOfInvestigation(timeSec);

    // Check if infinite-acting
    result.infiniteActing = result.radiusOfInvestigation < drainageRadius * 0.5;

    // Calculate pressure drop for the selected boundary type
    double deltaP = calculatePressureDrop(rate, timeSec);

    result.flowingPressure = initialPressure - deltaP;
    result.drawdown = deltaP;
    result.productivityIndex = rate / deltaP;
    result.averagePressure = averagePressureAfter(rate * timeHours / 24.0);
    result.warnings = findImpossiblePressures(result.flowingPressure, result.averagePressure);

    return result;
  }

  /**
   * Calculates buildup pressure after shut-in, or fall-off pressure for an injection well.
   *
   * <p>
   * The rate history must end with a shut-in (rate 0) after a period with flow. The Horner analysis assumes an infinite
   * reservoir. For the other boundary types the result has a warning, and for a closed reservoir also the average
   * pressure from the volume balance.
   * </p>
   *
   * @param shutInTimeHours time since shut-in (hours), larger than zero
   * @return buildup result
   * @throws IllegalArgumentException if the shut-in time is non-finite or not larger than zero
   * @throws IllegalStateException if the rate history is empty or does not end with a shut-in after flow, or if the
   * reservoir or well data can not be used
   */
  public BuildupResult calculateBuildup(double shutInTimeHours) {
    if (!Double.isFinite(shutInTimeHours) || shutInTimeHours <= 0.0) {
      throw new IllegalArgumentException("Shut-in time must be larger than zero, but is " + shutInTimeHours + " hours");
    }
    int shutInIndex = findFinalShutIn();
    updateDerivedProperties();
    validateReservoirData();

    double shutInStartTime = rateHistory.get(shutInIndex).time;
    RateChange lastFlow = rateHistory.get(shutInIndex - 1);

    BuildupResult result = new BuildupResult();
    result.shutInTime = shutInTimeHours;
    result.rateBeforeShutIn = lastFlow.rate;
    result.producingTime = shutInStartTime - lastFlow.time;

    // Calculate shut-in pressure using superposition
    double pws = calculatePressureWithSuperposition(shutInStartTime + shutInTimeHours);
    result.shutInPressure = pws;
    result.initialPressure = initialPressure;
    result.pressureRecovery = pws - calculatePressureWithSuperposition(shutInStartTime);

    // Horner analysis in SI units, consistent with the line-source solution used by
    // calculatePressureDrop: m = 2.303·q_res·μ / (4π·k·h) [Pa/cycle], reported in bar/cycle.
    // q_res already includes the formation volume factor.
    double qReservoir = result.rateBeforeShutIn * formationVolumeFactor / 86400.0; // m³/s
    double m = qReservoir / (4 * PI * transmissibility) * LN10; // bar/log cycle
    result.hornerSlope = m;

    // Permeability from slope: k = 2.303·q_res·μ / (4π·m·h), with m converted from bar to Pa
    double muSI = fluidViscosity * 1e-3;
    double kCalc = LN10 * qReservoir * muSI / (4 * PI * m * 1e5 * formationThickness); // m²
    result.permeabilityFromSlope = kCalc / 9.869233e-16; // Convert to mD

    // Extrapolated pressure P*: extend the Horner line to (tp + dt)/dt = 1,
    // P* = Pws(dt) + m·log10((tp + dt)/dt). Equals Pi for an infinite-acting reservoir.
    double tp = result.producingTime;
    result.extrapolatedPressure = pws + m * Math.log10((tp + shutInTimeHours) / shutInTimeHours);

    // Skin from the 1-hour Horner intercept (SI form):
    // S = 1.1513·[(P1hr - Pwf)/m - log10(k·3600/(φ·μ·ct·rw²)) - 0.3513 + log10((tp + 1)/tp)]
    double p1hr = calculatePressureWithSuperposition(shutInStartTime + 1.0);
    double pwfAtShutIn = calculatePressureWithSuperposition(shutInStartTime);
    double tD1hr = kCalc * 3600.0 / (porosity * muSI * totalCompressibility / 1e5 * wellboreRadius * wellboreRadius);
    result.skinFromIntercept = 1.1513
        * ((p1hr - pwfAtShutIn) / m - Math.log10(tD1hr) - 0.3513 + Math.log10((tp + 1.0) / tp));

    result.averagePressure = averagePressureAfter(volumeFromRateHistory(shutInStartTime));
    result.warnings = findImpossiblePressures(Math.min(pwfAtShutIn, pws), result.averagePressure);
    if (boundaryType == BoundaryType.NO_FLOW) {
      result.warnings.add("The Horner analysis assumes an infinite reservoir. The extrapolated pressure is not the "
          + "average pressure of this closed reservoir, see averagePressure.");
    } else if (boundaryType == BoundaryType.CONSTANT_PRESSURE) {
      result.warnings.add("The Horner analysis assumes an infinite reservoir. The extrapolated pressure is not the "
          + "pressure at the constant pressure boundary, which is the initial pressure.");
    }
    return result;
  }

  /**
   * Finds the shut-in that ends the rate history.
   *
   * @return index of the first rate change to zero after the last period with flow, always 1 or larger
   * @throws IllegalStateException if the rate history is empty or does not end with a shut-in after flow
   */
  private int findFinalShutIn() {
    if (rateHistory.isEmpty()) {
      throw new IllegalStateException("No rate history for buildup analysis");
    }
    int index = rateHistory.size();
    while (index > 0 && rateHistory.get(index - 1).rate == 0) {
      index--;
    }
    // index is now the number of entries up to and including the last one with flow
    boolean hasFlow = index > 0;
    boolean hasShutIn = index < rateHistory.size();
    if (!hasFlow || !hasShutIn || rateHistory.get(index).time <= rateHistory.get(index - 1).time) {
      throw new IllegalStateException("The rate history must end with a shut-in after a period with flow. "
          + "Add it with addRateChange(shutInTime, 0.0).");
    }
    return index;
  }

  /**
   * Calculates pressure at a given time using superposition of all rate changes.
   *
   * <p>
   * A pressure below zero means that the well can not deliver the rates. It is returned as calculated, and a warning is
   * written to the log.
   * </p>
   *
   * @param timeHours time (hours)
   * @return pressure (bara)
   * @throws IllegalArgumentException if the time is non-finite
   * @throws IllegalStateException if the reservoir or well data can not be used
   */
  public double calculatePressureWithSuperposition(double timeHours) {
    if (!Double.isFinite(timeHours)) {
      throw new IllegalArgumentException("Time must be finite, got " + timeHours + " hours");
    }
    updateDerivedProperties();
    validateReservoirData();

    if (rateHistory.isEmpty()) {
      return initialPressure;
    }

    double pressure = initialPressure;
    double previousRate = 0;

    for (RateChange rc : rateHistory) {
      if (rc.time >= timeHours) {
        break;
      }

      double deltaRate = rc.rate - previousRate;
      double deltaTime = (timeHours - rc.time) * 3600.0; // Convert to seconds

      if (deltaTime > 0 && deltaRate != 0) {
        pressure -= calculatePressureDrop(deltaRate, deltaTime);
      }

      previousRate = rc.rate;
    }

    if (pressure < 0.0) {
      logger.warn("Calculated well pressure is {} bara after {} hours. The well can not deliver the rate history.",
          pressure, timeHours);
    }
    return pressure;
  }

  /**
   * Generates a transient pressure profile.
   *
   * @param timePointsHours array of time points (hours)
   * @return list of pressure points
   */
  public List<PressurePoint> generatePressureProfile(double[] timePointsHours) {
    List<PressurePoint> profile = new ArrayList<>();

    for (double t : timePointsHours) {
      double p = calculatePressureWithSuperposition(t);
      double rate = getRateAtTime(t);
      profile.add(new PressurePoint(t, p, rate));
    }

    return profile;
  }

  /**
   * Generates logarithmically spaced time points for analysis.
   *
   * @param startHours start time (hours)
   * @param endHours end time (hours)
   * @param numPoints number of points
   * @return array of time points
   */
  public double[] generateLogTimePoints(double startHours, double endHours, int numPoints) {
    double[] times = new double[numPoints];
    double logStart = Math.log10(Math.max(startHours, 0.001));
    double logEnd = Math.log10(endHours);
    double logStep = (logEnd - logStart) / (numPoints - 1);

    for (int i = 0; i < numPoints; i++) {
      times[i] = Math.pow(10, logStart + i * logStep);
    }
    return times;
  }

  // ============================================================================
  // HELPER CALCULATION METHODS
  // ============================================================================

  /**
   * Stops the calculation when the input can not give a meaningful pressure.
   *
   * @throws IllegalStateException if a property is not larger than zero, or if a bounded reservoir has a drainage
   * radius that is too small for the line-source solution
   */
  private void validateReservoirData() {
    for (double value : new double[] {permeability, formationThickness, porosity, totalCompressibility, fluidViscosity,
        wellboreRadius, formationVolumeFactor, hydraulicDiffusivity, transmissibility}) {
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalStateException(
            "Permeability, thickness, porosity, compressibility, viscosity, wellbore radius "
                + "and formation volume factor must be finite and larger than zero");
      }
    }
    if (porosity > 1.0) {
      throw new IllegalStateException("Porosity must be a fraction no larger than one, got " + porosity);
    }
    if (boundaryType != BoundaryType.INFINITE
        && (!Double.isFinite(drainageRadius) || drainageRadius < MINIMUM_RADIUS_RATIO * wellboreRadius)) {
      throw new IllegalStateException(
          "The drainage radius (" + drainageRadius + " m) must be at least " + MINIMUM_RADIUS_RATIO
              + " times the wellbore radius (" + wellboreRadius + " m) for boundary type " + boundaryType);
    }
  }

  /**
   * Calculates the average pressure that is left in a closed reservoir from the volume balance.
   *
   * @param producedVolume net produced volume (Sm³), negative for injection
   * @return average pressure (bara), or NaN when the reservoir is not closed
   */
  private double averagePressureAfter(double producedVolume) {
    if (boundaryType != BoundaryType.NO_FLOW) {
      return Double.NaN;
    }
    double poreVolume = PI * drainageRadius * drainageRadius * formationThickness * porosity; // m³
    return initialPressure - producedVolume * formationVolumeFactor / (poreVolume * totalCompressibility);
  }

  /**
   * Adds up the volume of the rate history.
   *
   * @param endTimeHours time to stop at (hours)
   * @return net produced volume (Sm³)
   */
  private double volumeFromRateHistory(double endTimeHours) {
    double volume = 0.0;
    for (int i = 0; i < rateHistory.size() && rateHistory.get(i).time < endTimeHours; i++) {
      double nextTime = i + 1 < rateHistory.size() ? rateHistory.get(i + 1).time : endTimeHours;
      volume += rateHistory.get(i).rate * (Math.min(nextTime, endTimeHours) - rateHistory.get(i).time) / 24.0;
    }
    return volume;
  }

  /**
   * Describes calculated pressures that are not physically possible.
   *
   * @param wellPressure lowest calculated well pressure (bara)
   * @param averagePressure average reservoir pressure (bara), or NaN when there is none
   * @return warnings, empty when the pressures are possible
   */
  private static List<String> findImpossiblePressures(double wellPressure, double averagePressure) {
    List<String> warnings = new ArrayList<>();
    if (averagePressure < 0.0) {
      warnings.add("More is produced than the closed reservoir can give: the average pressure would be below zero.");
    }
    if (wellPressure < 0.0) {
      warnings.add("The well can not deliver this rate: the flowing pressure would be below zero.");
    }
    return warnings;
  }

  /**
   * Calculates the pressure drop at the well for a constant rate.
   *
   * <p>
   * The dimensionless pressure p_D depends on the boundary type and is found in {@link RadialFlowPressure}. The skin is
   * added, and the pressure drop is <code>ΔP = q_res / (2πT) × (p_D + S)</code>, where T = kh/μ is the
   * transmissibility.
   * </p>
   *
   * @param rate rate (Sm³/day)
   * @param timeSec time (seconds)
   * @return pressure drop (bar)
   */
  private double calculatePressureDrop(double rate, double timeSec) {
    double qReservoir = rate * formationVolumeFactor / 86400.0; // m³/s
    double pD = dimensionlessPressure(dimensionlessTime(timeSec)) + skinFactor;
    return qReservoir / (2 * PI * transmissibility) * pD;
  }

  /**
   * Selects the pressure solution that fits the boundary type.
   *
   * @param timeD dimensionless time based on the wellbore radius
   * @return dimensionless pressure drop without skin
   */
  private double dimensionlessPressure(double timeD) {
    double radiusRatio = drainageRadius / wellboreRadius;
    switch (boundaryType) {
    case NO_FLOW:
      return RadialFlowPressure.closedCircle(timeD, radiusRatio);
    case CONSTANT_PRESSURE:
      return RadialFlowPressure.constantPressureCircle(timeD, radiusRatio);
    default:
      return RadialFlowPressure.infinite(timeD);
    }
  }

  /**
   * Calculates dimensionless time.
   *
   * <p>
   * Dimensionless time is defined as:
   * </p>
   * <p>
   * <code>t_D = η·t / r_w² = (k·t) / (φ·μ·c_t·r_w²)</code>
   * </p>
   * <p>
   * where η is the hydraulic diffusivity. This parameter controls the rate of pressure propagation through the
   * reservoir.
   * </p>
   *
   * @param timeSec time (seconds)
   * @return dimensionless time t_D (dimensionless)
   */
  private double dimensionlessTime(double timeSec) {
    // tD = η·t / rw²
    return hydraulicDiffusivity * timeSec / (wellboreRadius * wellboreRadius);
  }

  /**
   * Calculates radius of investigation.
   *
   * <p>
   * The radius of investigation represents how far the pressure transient has propagated:
   * </p>
   * <p>
   * <code>r_inv = √(4·η·t)</code>
   * </p>
   * <p>
   * This is based on the distance at which the pressure disturbance is approximately 1% of the wellbore value. When
   * r_inv approaches the drainage radius, the well transitions from infinite-acting to boundary-dominated flow.
   * </p>
   *
   * @param timeSec time (seconds)
   * @return radius of investigation (m)
   */
  private double calculateRadiusOfInvestigation(double timeSec) {
    // rinv = √(4·η·t)
    return Math.sqrt(4.0 * hydraulicDiffusivity * timeSec);
  }

  /**
   * Gets rate at a given time from rate history.
   *
   * @param timeHours time (hours)
   * @return rate (Sm³/day)
   */
  private double getRateAtTime(double timeHours) {
    double rate = 0;
    for (RateChange rc : rateHistory) {
      if (rc.time <= timeHours) {
        rate = rc.rate;
      } else {
        break;
      }
    }
    return rate;
  }

  // ============================================================================
  // CONFIGURATION METHODS
  // ============================================================================

  /**
   * Adds a rate change to the history.
   *
   * @param timeHours time of change (hours)
   * @param rate rate after change (Sm³/day)
   * @return this for chaining
   * @throws IllegalArgumentException if either input is non-finite
   */
  public TransientWellModel addRateChange(double timeHours, double rate) {
    if (!Double.isFinite(timeHours) || !Double.isFinite(rate)) {
      throw new IllegalArgumentException("Rate history needs a finite time and rate");
    }
    rateHistory.add(new RateChange(timeHours, rate));
    // Sort by time
    rateHistory.sort((a, b) -> Double.compare(a.time, b.time));
    return this;
  }

  /**
   * Clears the rate history.
   *
   * @return this for chaining
   */
  public TransientWellModel clearRateHistory() {
    rateHistory.clear();
    return this;
  }

  /**
   * Sets reservoir initial pressure.
   *
   * @param pressure pressure
   * @param unit unit (bara, psia)
   * @return this for chaining
   */
  public TransientWellModel setReservoirPressure(double pressure, String unit) {
    if (unit.equalsIgnoreCase("psia") || unit.equalsIgnoreCase("psi")) {
      this.initialPressure = pressure / 14.504;
    } else {
      this.initialPressure = pressure;
    }
    this.currentPressure = this.initialPressure;
    return this;
  }

  /**
   * Sets formation permeability.
   *
   * @param permeability permeability
   * @param unit unit (mD, D)
   * @return this for chaining
   */
  public TransientWellModel setPermeability(double permeability, String unit) {
    if (unit.equalsIgnoreCase("D")) {
      this.permeability = permeability * 1000.0;
    } else {
      this.permeability = permeability;
    }
    updateDerivedProperties();
    return this;
  }

  /**
   * Sets formation thickness.
   *
   * @param thickness thickness
   * @param unit unit (m, ft)
   * @return this for chaining
   */
  public TransientWellModel setFormationThickness(double thickness, String unit) {
    if (unit.equalsIgnoreCase("ft")) {
      this.formationThickness = thickness * 0.3048;
    } else {
      this.formationThickness = thickness;
    }
    updateDerivedProperties();
    return this;
  }

  /**
   * Sets porosity.
   *
   * @param porosity porosity (fraction 0-1)
   * @return this for chaining
   */
  public TransientWellModel setPorosity(double porosity) {
    this.porosity = porosity;
    updateDerivedProperties();
    return this;
  }

  /**
   * Sets total compressibility.
   *
   * @param compressibility compressibility
   * @param unit unit (1/bar, 1/psi)
   * @return this for chaining
   */
  public TransientWellModel setTotalCompressibility(double compressibility, String unit) {
    if (unit.equalsIgnoreCase("1/psi")) {
      this.totalCompressibility = compressibility * 14.504;
    } else {
      this.totalCompressibility = compressibility;
    }
    updateDerivedProperties();
    return this;
  }

  /**
   * Sets fluid viscosity.
   *
   * @param viscosity viscosity
   * @param unit unit (cP, mPa.s)
   * @return this for chaining
   */
  public TransientWellModel setFluidViscosity(double viscosity, String unit) {
    this.fluidViscosity = viscosity; // cP = mPa.s
    updateDerivedProperties();
    return this;
  }

  /**
   * Sets wellbore radius.
   *
   * @param radius radius
   * @param unit unit (m, ft, in)
   * @return this for chaining
   */
  public TransientWellModel setWellboreRadius(double radius, String unit) {
    if (unit.equalsIgnoreCase("ft")) {
      this.wellboreRadius = radius * 0.3048;
    } else if (unit.equalsIgnoreCase("in")) {
      this.wellboreRadius = radius * 0.0254;
    } else {
      this.wellboreRadius = radius;
    }
    updateDerivedProperties();
    return this;
  }

  /**
   * Sets skin factor.
   *
   * @param skin skin factor (dimensionless)
   * @return this for chaining
   */
  public TransientWellModel setSkinFactor(double skin) {
    this.skinFactor = skin;
    return this;
  }

  /**
   * Sets formation volume factor.
   *
   * @param bFactor B (reservoir volume / surface volume)
   * @return this for chaining
   */
  public TransientWellModel setFormationVolumeFactor(double bFactor) {
    this.formationVolumeFactor = bFactor;
    return this;
  }

  /**
   * Sets drainage radius, which is the distance to the outer boundary for the bounded types.
   *
   * @param radius radius
   * @param unit unit (m, ft)
   * @return this for chaining
   */
  public TransientWellModel setDrainageRadius(double radius, String unit) {
    if (unit.equalsIgnoreCase("ft")) {
      this.drainageRadius = radius * 0.3048;
    } else {
      this.drainageRadius = radius;
    }
    return this;
  }

  /**
   * Sets well type.
   *
   * @param type well type
   * @return this for chaining
   */
  public TransientWellModel setWellType(WellType type) {
    this.wellType = type;
    return this;
  }

  /**
   * Sets what happens at the drainage radius.
   *
   * <ul>
   * <li>{@code INFINITE} (default): no boundary, the drainage radius does not change the pressure.</li>
   * <li>{@code NO_FLOW}: closed reservoir. The pressure falls steadily after the boundary is felt, as the reservoir is
   * emptied.</li>
   * <li>{@code CONSTANT_PRESSURE}: the initial pressure is kept at the drainage radius, so the well pressure becomes
   * constant.</li>
   * </ul>
   *
   * <p>
   * The two bounded types assume a well in the centre of a circle, and need a drainage radius of at least 10 wellbore
   * radii.
   * </p>
   *
   * @param type boundary type, not null
   * @return this for chaining
   */
  public TransientWellModel setBoundaryType(BoundaryType type) {
    this.boundaryType = Objects.requireNonNull(type, "Boundary type can not be null");
    return this;
  }

  // ============================================================================
  // GETTERS
  // ============================================================================

  /**
   * Gets the hydraulic diffusivity.
   *
   * @return diffusivity (m²/s)
   */
  public double getHydraulicDiffusivity() {
    return hydraulicDiffusivity;
  }

  /**
   * Gets the transmissibility.
   *
   * @return transmissibility (m³/(bar·s))
   */
  public double getTransmissibility() {
    return transmissibility;
  }

  /**
   * Gets the rate history.
   *
   * @return list of rate changes
   */
  public List<RateChange> getRateHistory() {
    return new ArrayList<>(rateHistory);
  }

  /**
   * Gets the initial reservoir pressure.
   *
   * @return pressure (bara)
   */
  public double getInitialPressure() {
    return initialPressure;
  }
}
