package neqsim.process.mechanicaldesign.compressor;

import java.io.Serializable;
import neqsim.process.equipment.compressor.Compressor;

/**
 * Solved operating point that a positive-displacement compressor is sized for.
 *
 * @author ESOL
 * @version 1.0
 */
final class CompressorDuty implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  /** Actual inlet volume flow in m3/s. */
  final double inletFlow;
  /** Suction pressure in bara. */
  final double suctionPressure;
  /** Discharge pressure in bara. */
  final double dischargePressure;
  /** Suction temperature in K. */
  final double suctionTemperature;
  /** Discharge temperature of the process calculation in K. */
  final double dischargeTemperature;
  /** Shaft power in kW. */
  final double shaftPower;

  /**
   * Create a duty.
   *
   * @param inletFlow actual inlet volume flow in m3/s
   * @param suctionPressure suction pressure in bara
   * @param dischargePressure discharge pressure in bara
   * @param suctionTemperature suction temperature in K
   * @param dischargeTemperature discharge temperature in K
   * @param shaftPower shaft power in kW
   */
  CompressorDuty(double inletFlow, double suctionPressure, double dischargePressure, double suctionTemperature,
      double dischargeTemperature, double shaftPower) {
    this.inletFlow = inletFlow;
    this.suctionPressure = suctionPressure;
    this.dischargePressure = dischargePressure;
    this.suctionTemperature = suctionTemperature;
    this.dischargeTemperature = dischargeTemperature;
    this.shaftPower = shaftPower;
  }

  /**
   * Read the duty of a solved compressor.
   *
   * @param compressor compressor with solved inlet and outlet streams
   * @return the duty
   */
  static CompressorDuty of(Compressor compressor) {
    return new CompressorDuty(compressor.getInletStream().getFlowRate("m3/hr") / 3600.0,
        compressor.getInletStream().getPressure("bara"), compressor.getOutletStream().getPressure("bara"),
        compressor.getInletStream().getTemperature("K"), compressor.getOutletStream().getTemperature("K"),
        compressor.getPower("kW"));
  }

  /**
   * Check that the duty describes compression of a real flow.
   *
   * @return true when all values are finite and positive, and both pressure and temperature rise
   */
  boolean isValid() {
    return isPositive(inletFlow) && isPositive(suctionPressure) && isPositive(suctionTemperature)
        && isPositive(shaftPower) && Double.isFinite(dischargePressure) && dischargePressure > suctionPressure
        && Double.isFinite(dischargeTemperature) && dischargeTemperature > suctionTemperature;
  }

  /**
   * Get the total pressure ratio.
   *
   * @return discharge pressure divided by suction pressure
   */
  double getPressureRatio() {
    return dischargePressure / suctionPressure;
  }

  /**
   * Get the exponent m of the compression path T2/T1 = r^m, fitted to the solved end points.
   *
   * @return temperature exponent (n - 1) / n
   */
  double getTemperatureExponent() {
    return Math.log(dischargeTemperature / suctionTemperature) / Math.log(getPressureRatio());
  }

  /**
   * Compare with the duty of a later process solution. Rounding differences of a repeated run are accepted.
   *
   * @param other other duty
   * @return true when every value agrees within a relative difference of 1e-6
   */
  boolean isSameAs(CompressorDuty other) {
    return isClose(inletFlow, other.inletFlow) && isClose(suctionPressure, other.suctionPressure)
        && isClose(dischargePressure, other.dischargePressure) && isClose(suctionTemperature, other.suctionTemperature)
        && isClose(dischargeTemperature, other.dischargeTemperature) && isClose(shaftPower, other.shaftPower);
  }

  /**
   * Compare two values.
   *
   * @param first first value
   * @param second second value
   * @return true when the values are identical or differ by less than 1e-6 relative
   */
  private static boolean isClose(double first, double second) {
    return Double.compare(first, second) == 0 || Math.abs(first - second) <= 1.0e-6 * Math.abs(first);
  }

  /**
   * Check one input.
   *
   * @param value value to check
   * @return true for a finite value above zero
   */
  private static boolean isPositive(double value) {
    return Double.isFinite(value) && value > 0.0;
  }
}
