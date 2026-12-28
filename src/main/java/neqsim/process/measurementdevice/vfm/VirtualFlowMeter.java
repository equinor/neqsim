package neqsim.process.measurementdevice.vfm;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.measurementdevice.StreamMeasurementDeviceBaseClass;

/**
 * Virtual Flow Meter for calculating multiphase flow rates from pressure and temperature measurements.
 *
 * <p>
 * This class implements a physics-based virtual flow meter using NeqSim's thermodynamic models to estimate oil, gas,
 * and water flow rates. It is designed for integration with AI-powered production optimization platforms that require
 * accurate flow estimates with uncertainty quantification.
 * </p>
 *
 * <p>
 * Key features:
 * </p>
 * <ul>
 * <li>Thermodynamic flash calculations for phase split</li>
 * <li>Uncertainty propagation from input measurements</li>
 * <li>Online calibration with well test data</li>
 * <li>Quality indicators for result confidence</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public class VirtualFlowMeter extends StreamMeasurementDeviceBaseClass {
  private static final long serialVersionUID = 1000L;

  private double upstreamPressure;
  private double downstreamPressure;
  private double temperature;
  private double chokeOpening = 100.0; // percent

  private double pressureUncertainty = 0.01; // 1% relative uncertainty
  private double temperatureUncertainty = 0.5; // 0.5 K absolute uncertainty

  private double flowCoefficient = 1.0;
  private double calibrationFactor = 1.0;

  private transient List<WellTestData> calibrationHistory = new ArrayList<>();
  private Instant lastCalibration;

  private VFMResult lastResult;

  /**
   * Well test data for VFM calibration.
   */
  public static class WellTestData {
    private final Instant timestamp;
    private final double oilRate;
    private final double gasRate;
    private final double waterRate;
    private final double pressure;
    private final double temperature;
    private final double chokeOpening;
    private final double downstreamPressure;

    public WellTestData(Instant timestamp, double oilRate, double gasRate, double waterRate, double pressure,
        double temperature, double chokeOpening) {
      this(timestamp, oilRate, gasRate, waterRate, pressure, temperature, chokeOpening, pressure * 0.9);
    }

    /**
     * Creates a well test with measured downstream pressure. The shorter constructor assumes a 10% drop.
     *
     * @param timestamp test time
     * @param oilRate oil rate in Sm3/day
     * @param gasRate gas rate in Sm3/day
     * @param waterRate water rate in Sm3/day
     * @param pressure upstream pressure in bara
     * @param temperature temperature in K
     * @param chokeOpening opening in percent
     * @param downstreamPressure downstream pressure in bara
     */
    public WellTestData(Instant timestamp, double oilRate, double gasRate, double waterRate, double pressure,
        double temperature, double chokeOpening, double downstreamPressure) {
      this.downstreamPressure = downstreamPressure;
      this.timestamp = timestamp;
      this.oilRate = oilRate;
      this.gasRate = gasRate;
      this.waterRate = waterRate;
      this.pressure = pressure;
      this.temperature = temperature;
      this.chokeOpening = chokeOpening;
    }

    public Instant getTimestamp() {
      return timestamp;
    }

    public double getOilRate() {
      return oilRate;
    }

    public double getGasRate() {
      return gasRate;
    }

    public double getWaterRate() {
      return waterRate;
    }

    public double getPressure() {
      return pressure;
    }

    /** @return downstream pressure in bara */
    public double getDownstreamPressure() {
      return downstreamPressure;
    }

    public double getTemperature() {
      return temperature;
    }

    public double getChokeOpening() {
      return chokeOpening;
    }
  }

  /**
   * Creates a new Virtual Flow Meter.
   *
   * @param name the meter name/tag
   * @param stream the stream to measure
   */
  public VirtualFlowMeter(String name, StreamInterface stream) {
    super(name, "Sm3/d", stream);
  }

  /**
   * Sets the upstream pressure measurement.
   *
   * @param pressure pressure in bara
   */
  public void setUpstreamPressure(double pressure) {
    this.upstreamPressure = pressure;
  }

  /**
   * Sets the downstream pressure measurement.
   *
   * @param pressure pressure in bara
   */
  public void setDownstreamPressure(double pressure) {
    this.downstreamPressure = pressure;
  }

  /**
   * Sets the temperature measurement.
   *
   * @param temperature temperature in K
   */
  public void setTemperature(double temperature) {
    this.temperature = temperature;
  }

  /**
   * Sets the choke opening.
   *
   * @param opening choke opening in percent (0-100)
   */
  public void setChokeOpening(double opening) {
    this.chokeOpening = opening;
  }

  /**
   * Sets the measurement uncertainties.
   *
   * @param pressureRelative relative pressure uncertainty (e.g., 0.01 for 1%)
   * @param temperatureAbsolute absolute temperature uncertainty in K
   */
  public void setMeasurementUncertainties(double pressureRelative, double temperatureAbsolute) {
    this.pressureUncertainty = pressureRelative;
    this.temperatureUncertainty = temperatureAbsolute;
  }

  /**
   * Calculates flow rates from current measurements.
   *
   * @return VFM result with flow rates and uncertainties
   */
  public VFMResult calculateFlowRates() {
    return calculateFlowRates(upstreamPressure, upstreamPressure - downstreamPressure, temperature);
  }

  /**
   * Calculates flow rates from specified P, T, dP conditions.
   *
   * @param pressure upstream pressure in bara
   * @param temperature temperature in K
   * @param differentialPressure pressure drop in bar
   * @return VFM result with flow rates and uncertainties
   */
  public VFMResult calculateFlowRates(double pressure, double differentialPressure, double temperature) {
    lastResult = evaluate(pressure, differentialPressure, temperature, chokeOpening, calibrationFactor);
    return lastResult;
  }

  private VFMResult evaluate(double pressure, double differentialPressure, double temperature, double opening,
      double factor) {
    StreamInterface str = getStream();
    if (str == null || str.getFluid() == null || !Double.isFinite(pressure) || pressure <= 0.0
        || !Double.isFinite(temperature) || temperature <= 0.0 || differentialPressure >= pressure
        || !Double.isFinite(differentialPressure) || differentialPressure < 0.0 || !Double.isFinite(opening)
        || opening < 0.0 || opening > 100.0 || !Double.isFinite(flowCoefficient) || flowCoefficient < 0.0) {
      return VFMResult.builder().quality(VFMResult.Quality.INVALID).build();
    }

    StandardPhaseVolumes volumes;
    try {
      volumes = new StandardPhaseVolumes(str.getFluid().clone());
    } catch (RuntimeException e) {
      return VFMResult.builder().quality(VFMResult.Quality.INVALID).build();
    }
    double multiplier = flowCoefficient * factor * Math.sqrt(differentialPressure) * (opening / 100.0);
    double oilRate = volumes.oil * 86400.0 * multiplier;
    double gasRate = volumes.gas * 86400.0 * multiplier;
    double waterRate = volumes.water * 86400.0 * multiplier;

    if (!Double.isFinite(oilRate) || !Double.isFinite(gasRate) || !Double.isFinite(waterRate)) {
      return VFMResult.builder().quality(VFMResult.Quality.INVALID).build();
    }

    // Calculate uncertainties using error propagation
    double oilStdDev = calculateUncertainty(oilRate, pressureUncertainty, temperatureUncertainty);
    double gasStdDev = calculateUncertainty(gasRate, pressureUncertainty, temperatureUncertainty);
    double waterStdDev = calculateUncertainty(waterRate, pressureUncertainty, temperatureUncertainty);

    // Determine quality based on calibration recency and conditions
    VFMResult.Quality quality = determineQuality(pressure, temperature);

    return VFMResult.builder().timestamp(Instant.now()).oilFlowRate(oilRate, oilStdDev, "Sm3/d")
        .gasFlowRate(gasRate, gasStdDev, "Sm3/d").waterFlowRate(waterRate, waterStdDev, "Sm3/d").quality(quality)
        .addProperty("pressure", pressure).addProperty("temperature", temperature).addProperty("chokeOpening", opening)
        .addProperty("differentialPressure", differentialPressure).build();
  }

  /**
   * Calculates uncertainty using simplified error propagation.
   *
   * @param rate phase flow rate in Sm3/d
   * @param pressureUncert relative pressure uncertainty (fraction)
   * @param tempUncert absolute temperature uncertainty (K)
   * @return one standard deviation of the flow-rate estimate
   */
  private double calculateUncertainty(double rate, double pressureUncert, double tempUncert) {
    // Simplified uncertainty model: combine relative uncertainties
    double relativeUncert = Math.sqrt(pressureUncert * pressureUncert + 0.02 * 0.02); // 2% model
    // uncertainty
    return rate * relativeUncert;
  }

  /**
   * Determines result quality based on operating conditions and calibration.
   *
   * @param pressure current operating pressure in bara
   * @param temperature current operating temperature in Kelvin
   * @return quality indicator based on calibration range and age
   */
  private VFMResult.Quality determineQuality(double pressure, double temperature) {
    if (calibrationHistory == null || calibrationHistory.isEmpty()) {
      return VFMResult.Quality.LOW;
    }

    // Check if within calibration range
    double minP = Double.MAX_VALUE, maxP = Double.MIN_VALUE;
    double minT = Double.MAX_VALUE, maxT = Double.MIN_VALUE;

    for (WellTestData test : calibrationHistory) {
      minP = Math.min(minP, test.getPressure());
      maxP = Math.max(maxP, test.getPressure());
      minT = Math.min(minT, test.getTemperature());
      maxT = Math.max(maxT, test.getTemperature());
    }

    if (pressure < minP * 0.9 || pressure > maxP * 1.1 || temperature < minT - 10 || temperature > maxT + 10) {
      return VFMResult.Quality.EXTRAPOLATED;
    }

    // Check calibration age
    if (lastCalibration != null) {
      long daysSinceCalibration = java.time.Duration.between(lastCalibration, Instant.now()).toDays();
      if (daysSinceCalibration < 7) {
        return VFMResult.Quality.HIGH;
      } else if (daysSinceCalibration < 30) {
        return VFMResult.Quality.NORMAL;
      }
    }

    return VFMResult.Quality.LOW;
  }

  /**
   * Calibrates the VFM using well test data.
   *
   * @param wellTests list of well test measurements
   */
  public void calibrate(List<WellTestData> wellTests) {
    if (wellTests == null || wellTests.isEmpty()) {
      return;
    }

    List<WellTestData> accepted = new ArrayList<>();
    double mean = 0.0;
    for (WellTestData test : wellTests) {
      if (test == null || !Double.isFinite(test.getOilRate()) || test.getOilRate() <= 0.0) {
        continue;
      }
      VFMResult raw = evaluate(test.getPressure(), test.getPressure() - test.getDownstreamPressure(),
          test.getTemperature(), test.getChokeOpening(), 1.0);
      if (raw.getQuality() != VFMResult.Quality.INVALID && raw.getOilFlowRate() > 0.0) {
        double ratio = test.getOilRate() / raw.getOilFlowRate();
        if (Double.isFinite(ratio) && ratio > 0.0) {
          accepted.add(test);
          mean += (ratio - mean) / accepted.size();
        }
      }
    }

    if (!accepted.isEmpty()) {
      calibrationHistory = accepted;
      calibrationFactor = mean;
      lastCalibration = Instant.now();
    }
  }

  /**
   * Gets the last calculated result.
   *
   * @return the last VFM result
   */
  public VFMResult getLastResult() {
    return lastResult;
  }

  /**
   * Gets uncertainty bounds for the current measurement.
   *
   * @return uncertainty bounds for total flow rate
   */
  public UncertaintyBounds getUncertaintyBounds() {
    if (lastResult == null) {
      return null;
    }

    double total = lastResult.getOilFlowRate() + lastResult.getWaterFlowRate();
    double stdDev = 0;

    if (lastResult.getOilUncertainty() != null) {
      stdDev += Math.pow(lastResult.getOilUncertainty().getStandardDeviation(), 2);
    }
    if (lastResult.getWaterUncertainty() != null) {
      stdDev += Math.pow(lastResult.getWaterUncertainty().getStandardDeviation(), 2);
    }

    return new UncertaintyBounds(total, Math.sqrt(stdDev), "Sm3/d");
  }

  @Override
  public double getMeasuredValue(String unit) {
    VFMResult result = calculateFlowRates();
    double totalLiquid = result.getTotalLiquidFlowRate();

    // Unit conversion
    if ("m3/hr".equalsIgnoreCase(unit)) {
      return totalLiquid / 24.0;
    } else if ("bbl/d".equalsIgnoreCase(unit) || "bpd".equalsIgnoreCase(unit)) {
      return totalLiquid * 6.2898; // Sm3/d to bbl/d
    }

    return totalLiquid;
  }

  /**
   * Sets the flow coefficient (Cv-like parameter).
   *
   * @param coefficient the flow coefficient
   */
  public void setFlowCoefficient(double coefficient) {
    this.flowCoefficient = coefficient;
  }

  /**
   * Gets the calibration factor.
   *
   * @return the calibration factor
   */
  public double getCalibrationFactor() {
    return calibrationFactor;
  }

  /**
   * Gets the last calibration timestamp.
   *
   * @return the last calibration time or null
   */
  public Instant getLastCalibrationTime() {
    return lastCalibration;
  }
}
