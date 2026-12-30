package neqsim.process.equipment.compressor;

import neqsim.process.equipment.compressor.PolytropicPerformance.PropertyModel;
import neqsim.thermo.system.SystemInterface;

/**
 * Advisory comparison of measured gas-compressor endpoints with a supplied performance map. This does not diagnose a
 * fault or qualify a vendor performance test. Use a steady measurement window and a map on the same gas, head method,
 * inlet actual-volume and speed basis. In particular, flow must include any recycle through the machine.
 *
 * <p>
 * Independent standard uncertainties are propagated by symmetric one-standard-uncertainty perturbations of each input,
 * combined in quadrature with the supplied map uncertainties. This is a local sensitivity screen, not a confidence
 * interval, correlated uncertainty analysis, or a correction for heat loss, measurement bias, gas composition, Reynolds
 * number or gas-property differences between the test and map.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class CompressorFieldPerformance {
  /**
   * Standard uncertainties in independent measured inputs and reference map values. Zero means explicitly treated as
   * exact in this calculation; it is not evidence that an instrument or map is perfect.
   *
   * @param suctionPressureBar absolute suction pressure uncertainty in bar
   * @param suctionTemperatureK suction temperature uncertainty in K
   * @param dischargePressureBar absolute discharge pressure uncertainty in bar
   * @param dischargeTemperatureK discharge temperature uncertainty in K
   * @param actualFlowM3h inlet actual-volume flow uncertainty in m3/h, independent of pressure and temperature
   * @param speedRpm speed uncertainty in rpm
   * @param mapHeadJPerKg independent reference map head uncertainty in J/kg
   * @param mapEfficiency independent reference map efficiency uncertainty as a fraction
   * @author NeqSim contributors
   * @version 1.0
   */
  public record Uncertainty(double suctionPressureBar, double suctionTemperatureK, double dischargePressureBar,
      double dischargeTemperatureK, double actualFlowM3h, double speedRpm, double mapHeadJPerKg, double mapEfficiency) {
    /**
     * Validates all uncertainties before any calculation.
     *
     * @throws IllegalArgumentException if any uncertainty is negative or nonfinite
     */
    public Uncertainty {
      double[] values = {suctionPressureBar, suctionTemperatureK, dischargePressureBar, dischargeTemperatureK,
          actualFlowM3h, speedRpm, mapHeadJPerKg, mapEfficiency};
      for (double value : values) {
        if (!Double.isFinite(value) || value < 0.0) {
          throw new IllegalArgumentException("Standard uncertainties must be finite and nonnegative");
        }
      }
    }
  }

  /**
   * Measured and map performance, and the combined standard uncertainties of the signed differences.
   *
   * @param measuredHeadJPerKg measured polytropic head in J/kg
   * @param measuredEfficiency measured apparent polytropic efficiency as a fraction
   * @param mapHeadJPerKg polytropic head from the reference chart in J/kg
   * @param mapEfficiency map polytropic efficiency as a fraction
   * @param headDeviationStandardUncertaintyJPerKg combined head difference standard uncertainty in J/kg
   * @param efficiencyDeviationStandardUncertaintyPercentagePoints combined efficiency difference standard uncertainty
   * in percentage points
   * @author NeqSim contributors
   * @version 1.0
   */
  public record Result(double measuredHeadJPerKg, double measuredEfficiency, double mapHeadJPerKg, double mapEfficiency,
      double headDeviationStandardUncertaintyJPerKg, double efficiencyDeviationStandardUncertaintyPercentagePoints) {
    /**
     * Returns the signed measured-minus-map head difference.
     * 
     * @return head deviation in J/kg
     */
    public double headDeviationJPerKg() {
      return measuredHeadJPerKg - mapHeadJPerKg;
    }

    /**
     * Returns the signed measured-minus-map efficiency difference.
     * 
     * @return difference in percentage points, not relative percent
     */
    public double efficiencyDeviationPercentagePoints() {
      return 100.0 * (measuredEfficiency - mapEfficiency);
    }

    /**
     * Checks whether the measured apparent efficiency is compatible with an adiabatic compressor. Values above unity
     * can indicate heat removal or bad measurements and are retained rather than clipped.
     * 
     * @return true if apparent efficiency does not exceed one
     */
    public boolean isAdiabaticEfficiencyPlausible() {
      return measuredEfficiency <= 1.0;
    }
  }

  /**
   * Head and efficiency on a common SI and fraction basis.
   *
   * @param head specific head in J/kg
   * @param efficiency efficiency as a fraction
   * @author NeqSim contributors
   * @version 1.0
   */
  private record Performance(double head, double efficiency) {
  }

  /** Utility class. */
  private CompressorFieldPerformance() {
  }

  /**
   * Evaluates measured endpoints and the standard fan-law chart without mutating the caller's fluids or map. Each
   * nominal and perturbed map point must be inside the digitized flow and speed range, and inside both the head and
   * efficiency reduced-flow ranges of the bracketing speed lines. A point near an edge may therefore have a nominal
   * comparison but an unresolved uncertainty; this method rejects that case rather than extrapolating. Other chart
   * types and chart-specific gas corrections are not implicitly applied.
   *
   * @param inlet measured suction fluid with composition, absolute pressure and temperature
   * @param outlet measured discharge fluid with the same composition
   * @param chart assigned standard chart, already on the measured gas and head-method basis
   * @param actualFlowM3h measured total inlet actual volumetric flow in m3/h
   * @param speedRpm measured speed in rpm
   * @param method existing {@link PolytropicPerformance} method
   * @param model existing property source
   * @param uncertainty explicitly supplied, independent standard uncertainties
   * @return measured and reference performance and difference uncertainty
   */
  public static Result evaluate(SystemInterface inlet, SystemInterface outlet, CompressorChart chart,
      double actualFlowM3h, double speedRpm, String method, PropertyModel model, Uncertainty uncertainty) {
    if (inlet == null || outlet == null || uncertainty == null || chart == null
        || chart.getClass() != CompressorChart.class || !chart.isUseCompressorChart() || chart.getSpeeds() == null
        || chart.getSpeeds().length == 0) {
      throw new IllegalArgumentException(
          "Supply measured fluids, an assigned standard compressor chart and uncertainty");
    }
    positive(inlet.getTemperature(), "Suction temperature");
    positive(outlet.getTemperature(), "Discharge temperature");
    Performance expected = map(chart, actualFlowM3h, speedRpm);
    Performance measured = measured(inlet, outlet, method, model);
    double headUncertainty = uncertainty.mapHeadJPerKg();
    double efficiencyUncertainty = uncertainty.mapEfficiency();

    double[] states = {inlet.getPressure(), inlet.getTemperature(), outlet.getPressure(), outlet.getTemperature()};
    double[] endpointUncertainty = {uncertainty.suctionPressureBar(), uncertainty.suctionTemperatureK(),
        uncertainty.dischargePressureBar(), uncertainty.dischargeTemperatureK()};
    for (int i = 0; i < states.length; i++) {
      double u = endpointUncertainty[i];
      if (u > 0.0) {
        Performance minus = perturbEndpoint(inlet, outlet, states, i, -u, method, model);
        Performance plus = perturbEndpoint(inlet, outlet, states, i, u, method, model);
        headUncertainty = Math.hypot(headUncertainty, (plus.head() - minus.head()) / 2.0);
        efficiencyUncertainty = Math.hypot(efficiencyUncertainty, (plus.efficiency() - minus.efficiency()) / 2.0);
      }
    }

    double[] rangeUncertainty = {uncertainty.actualFlowM3h(), uncertainty.speedRpm()};
    for (int i = 0; i < rangeUncertainty.length; i++) {
      double u = rangeUncertainty[i];
      if (u > 0.0) {
        double flowChange = i == 0 ? u : 0.0;
        double speedChange = i == 1 ? u : 0.0;
        Performance minus = map(chart, actualFlowM3h - flowChange, speedRpm - speedChange);
        Performance plus = map(chart, actualFlowM3h + flowChange, speedRpm + speedChange);
        headUncertainty = Math.hypot(headUncertainty, (plus.head() - minus.head()) / 2.0);
        efficiencyUncertainty = Math.hypot(efficiencyUncertainty, (plus.efficiency() - minus.efficiency()) / 2.0);
      }
    }
    double efficiencyUncertaintyPoints = 100.0 * efficiencyUncertainty;
    if (!Double.isFinite(headUncertainty) || !Double.isFinite(efficiencyUncertaintyPoints)) {
      throw new IllegalArgumentException("Calculated deviation uncertainty is nonfinite");
    }
    return new Result(measured.head(), measured.efficiency(), expected.head(), expected.efficiency(), headUncertainty,
        efficiencyUncertaintyPoints);
  }

  /**
   * Evaluates the common measured-state polytropic implementation.
   * 
   * @param inlet suction fluid
   * @param outlet discharge fluid
   * @param method polytropic method
   * @param model property source
   * @return measured head and efficiency
   */
  private static Performance measured(SystemInterface inlet, SystemInterface outlet, String method,
      PropertyModel model) {
    PolytropicPerformance.Result result = PolytropicPerformance.evaluate(inlet, outlet, method, model,
        PolytropicPerformance.DEFAULT_INITIAL_STEPS, 1e-5);
    return new Performance(positive(result.getHeadJPerKg(), "Measured head"),
        positive(result.getEfficiency(), "Measured efficiency"));
  }

  /**
   * Perturbs one endpoint measurement on an owned fluid copy.
   * 
   * @param inlet unmodified suction fluid
   * @param outlet unmodified discharge fluid
   * @param states nominal pressure and temperature of each endpoint
   * @param index measurement index
   * @param change signed perturbation in bar or K
   * @param method polytropic method
   * @param model property source
   * @return perturbed performance
   */
  private static Performance perturbEndpoint(SystemInterface inlet, SystemInterface outlet, double[] states, int index,
      double change, String method, PropertyModel model) {
    SystemInterface perturbed = index < 2 ? inlet.clone() : outlet.clone();
    double value = positive(states[index] + change, "Perturbed endpoint measurement");
    if (index % 2 == 0) {
      perturbed.setPressure(value, "bara");
    } else {
      perturbed.setTemperature(value, "K");
    }
    return index < 2 ? measured(perturbed, outlet, method, model) : measured(inlet, perturbed, method, model);
  }

  /**
   * Obtains standard chart performance only for a point in its digitized range.
   * 
   * @param chart assigned standard map
   * @param flow actual inlet volumetric flow in m3/h
   * @param speed rotation speed in rpm
   * @return map head and efficiency on common units
   */
  private static Performance map(CompressorChart chart, double flow, double speed) {
    positive(flow, "Actual flow");
    positive(speed, "Speed");
    if (!chart.isSpeedWithinRange(speed) || !"IN_RANGE".equals(chart.getFlowRangeStatus(flow, speed))
        || !insideReducedFlowRange(chart, flow, speed)) {
      throw new IllegalArgumentException("Measured or perturbed point is outside the digitized map range");
    }
    String unit = chart.getHeadUnit();
    double factor;
    if ("meter".equals(unit)) {
      factor = 9.81; // Same convention as Compressor chart-based calculations.
    } else if ("kJ/kg".equals(unit)) {
      factor = 1000.0;
    } else {
      throw new IllegalArgumentException("Unsupported compressor chart head unit: " + unit);
    }
    double head = positive(chart.getPolytropicHead(flow, speed) * factor, "Map head");
    double efficiency = positive(chart.getPolytropicEfficiency(flow, speed) / 100.0, "Map efficiency");
    if (efficiency > 1.0) {
      throw new IllegalArgumentException("Map efficiency exceeds one");
    }
    return new Performance(head, efficiency);
  }

  /**
   * Checks the range of the physical Q/N coordinate used by the standard fan-law chart. Head and efficiency can have
   * different measurement grids. Require support on both of the bracketing speed curves instead of trusting a finite
   * polynomial extrapolation from either grid.
   * 
   * @param chart standard chart
   * @param flow query flow in m3/h
   * @param speed query speed in rpm
   * @return true when both bracketing lines support the query
   */
  private static boolean insideReducedFlowRange(CompressorChart chart, double flow, double speed) {
    CompressorCurve lower = null;
    CompressorCurve upper = null;
    for (CompressorCurve curve : chart.chartValues) {
      if (curve.speed == speed) {
        return supportsReducedFlow(curve, flow / speed);
      }
      if (curve.speed < speed && (lower == null || curve.speed > lower.speed)) {
        lower = curve;
      }
      if (curve.speed > speed && (upper == null || curve.speed < upper.speed)) {
        upper = curve;
      }
    }
    return lower != null && upper != null && supportsReducedFlow(lower, flow / speed)
        && supportsReducedFlow(upper, flow / speed);
  }

  /**
   * Checks the separate head and efficiency measurement grids of one speed line.
   * 
   * @param curve digitized curve
   * @param reducedFlow requested Q/N
   * @return true when both grids contain the point
   */
  private static boolean supportsReducedFlow(CompressorCurve curve, double reducedFlow) {
    double flowAtLine = reducedFlow * curve.speed;
    return withinGrid(curve.flow, flowAtLine) && withinGrid(curve.flowPolytropicEfficiency, flowAtLine);
  }

  /**
   * Checks whether a finite point lies in a digitized flow grid without assuming ordering.
   * 
   * @param grid flow values in m3/h
   * @param flow queried flow in m3/h
   * @return true if bracketed, allowing floating point roundoff
   */
  private static boolean withinGrid(double[] grid, double flow) {
    if (grid == null || grid.length < 2) {
      return false;
    }
    double min = Double.POSITIVE_INFINITY;
    double max = Double.NEGATIVE_INFINITY;
    for (double value : grid) {
      if (!Double.isFinite(value) || value < 0.0) {
        return false;
      }
      min = Math.min(min, value);
      max = Math.max(max, value);
    }
    double tolerance = 1e-10 * Math.max(1.0, max);
    return min < max && flow >= min - tolerance && flow <= max + tolerance;
  }

  /**
   * Validates a finite strictly positive value.
   * 
   * @param value quantity
   * @param description quantity name
   * @return supplied quantity
   */
  private static double positive(double value, String description) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(description + " must be finite and positive");
    }
    return value;
  }
}
