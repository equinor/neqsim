package neqsim.process.equipment.heatexchanger;

import java.util.List;
import java.util.TreeSet;

/**
 * Composite curve of all hot or all cold streams of an exchanger: temperature and entropy against transferred heat.
 *
 * <p>
 * The curve is built by adding the heat of the streams at each temperature level. Between two levels all streams are
 * linear in temperature, so the sum is linear as well and no further points are needed. The position on the curve is
 * the share of the total heat, from 0 at the cold end to 1 at the warm end. Hot and cold curves are compared at the
 * same share, because that is where the two sides have exchanged the same heat.
 * </p>
 *
 * <p>
 * A curve can jump in temperature without any heat, namely when no stream covers a temperature range. The curve then
 * has two temperatures at that share, and the caller selects the one on the cold or on the warm side.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
final class CompositeHeatCurve {
  /** Share of the total heat at each point, never decreasing, from 0 to 1. */
  private final double[] heatShare;

  /** Temperature at each point in degrees Celsius, never decreasing. */
  private final double[] temperatureC;

  /** Entropy flow from the cold end at each point in kW/K. */
  private final double[] entropyKWPerK;

  /** Heat of the complete curve in kW. */
  private final double totalHeatKW;

  /**
   * Create a curve from its points.
   *
   * @param heatShare share of the total heat at each point
   * @param temperatureC temperature at each point in degrees Celsius
   * @param entropyKWPerK entropy flow from the cold end at each point in kW/K
   * @param totalHeatKW heat of the complete curve in kW
   */
  private CompositeHeatCurve(double[] heatShare, double[] temperatureC, double[] entropyKWPerK, double totalHeatKW) {
    this.heatShare = heatShare;
    this.temperatureC = temperatureC;
    this.entropyKWPerK = entropyKWPerK;
    this.totalHeatKW = totalHeatKW;
  }

  /**
   * Add stream profiles to one composite curve.
   *
   * @param profiles streams on the same side of the exchanger
   * @return composite curve
   * @throws IllegalArgumentException if the streams together carry no heat
   */
  static CompositeHeatCurve combine(List<StreamHeatProfile> profiles) {
    TreeSet<Double> levels = new TreeSet<>();
    double totalHeat = 0.0;
    for (StreamHeatProfile profile : profiles) {
      totalHeat += profile.getTotalHeatKW();
      for (int point = 0; point < profile.size(); point++) {
        levels.add(profile.getTemperatureC(point));
      }
    }
    if (!(totalHeat > 0.0)) {
      throw new IllegalArgumentException("A composite curve needs streams that exchange heat");
    }

    // Two points per level: before and after a phase change at constant temperature. They coincide elsewhere.
    double[] shares = new double[2 * levels.size()];
    double[] temperatures = new double[shares.length];
    double[] entropies = new double[shares.length];
    int point = 0;
    for (double level : levels) {
      for (int side = 0; side < 2; side++) {
        double[] sum = new double[2];
        for (StreamHeatProfile profile : profiles) {
          profile.addAt(level, side == 1, sum);
        }
        double previousShare = point == 0 ? 0.0 : shares[point - 1];
        shares[point] = Math.min(1.0, Math.max(previousShare, sum[0] / totalHeat));
        temperatures[point] = level;
        entropies[point] = sum[1];
        point++;
      }
    }
    // Remove the rounding error of the sum, so that both curves end at exactly the same share.
    for (int last = shares.length - 1; last >= 0 && shares[last] > 1.0 - 1.0e-12; last--) {
      shares[last] = 1.0;
    }
    return new CompositeHeatCurve(shares, temperatures, entropies, totalHeat);
  }

  /**
   * Create a curve for a side that exchanges no heat.
   *
   * @param temperatureC temperature in degrees Celsius
   * @return curve with constant temperature and zero heat
   */
  static CompositeHeatCurve withoutHeat(double temperatureC) {
    return new CompositeHeatCurve(new double[] {0.0, 1.0}, new double[] {temperatureC, temperatureC}, new double[2],
        0.0);
  }

  /**
   * Get the heat of the complete curve.
   *
   * @return heat in kW
   */
  double getTotalHeatKW() {
    return totalHeatKW;
  }

  /**
   * Add the positions of all points of the curve to a set. The temperature is linear between them.
   *
   * @param positions set that receives the heat shares
   */
  void addPositionsTo(TreeSet<Double> positions) {
    for (double share : heatShare) {
      positions.add(share);
    }
  }

  /**
   * Get the temperature at a share of the total heat.
   *
   * @param share share of the total heat, 0 at the cold end and 1 at the warm end
   * @param warmSide where the curve jumps, true selects the warm side of the jump and false the cold side
   * @return temperature in degrees Celsius
   */
  double getTemperatureC(double share, boolean warmSide) {
    return interpolate(temperatureC, share, warmSide);
  }

  /**
   * Get the entropy flow between the cold end and a share of the total heat.
   *
   * @param share share of the total heat, 0 at the cold end and 1 at the warm end
   * @return entropy flow in kW/K
   */
  double getEntropyKWPerK(double share) {
    // All entropy of a stream with a jump in temperature belongs to the same heat, so either side is right inside the
    // curve. The complete entropy must be included at the warm end.
    return interpolate(entropyKWPerK, share, share >= 1.0);
  }

  /**
   * Read a value at a share of the total heat.
   *
   * @param values values at the points of the curve
   * @param share share of the total heat
   * @param warmSide true for the last matching point, false for the first
   * @return interpolated value
   */
  private double interpolate(double[] values, double share, boolean warmSide) {
    int last = heatShare.length - 1;
    int above = 0;
    while (above <= last && (warmSide ? heatShare[above] <= share : heatShare[above] < share)) {
      above++;
    }
    if (above == 0) {
      return values[0];
    }
    if (above > last) {
      return values[last];
    }
    double part = (share - heatShare[above - 1]) / (heatShare[above] - heatShare[above - 1]);
    return values[above - 1] + part * (values[above] - values[above - 1]);
  }
}
