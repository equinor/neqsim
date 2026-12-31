package neqsim.process.equipment.compressor;

import java.util.function.DoubleUnaryOperator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Finds the choke (stone wall) flow of a compressor map at one speed.
 *
 * <p>
 * At constant speed a compressor moves down its speed line as the flow increases, and it chokes where that line ends or
 * where it meets the choke line of the map. The head falls on the way. Reading the choke line at the present head
 * therefore gives the choke flow of a higher speed, or a flow outside the map when the present head is above the end of
 * the choke line.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class CompressorChokeFlow {
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(CompressorChokeFlow.class);
  /** Width of the final flow interval, relative to the flow at the end of the speed line. */
  private static final double RELATIVE_FLOW_TOLERANCE = 1.0e-6;
  /**
   * Largest gap between choke line and speed line that is still taken as interpolation error, relative to the flow.
   * Only used when the map gives no head at the end of the speed line, so that the interpolated end point must be used.
   */
  private static final double END_POINT_TOLERANCE = 0.01;

  /**
   * Hidden constructor for the utility class.
   */
  private CompressorChokeFlow() {
  }

  /**
   * Choke flow at the given speed.
   *
   * <p>
   * The search starts at the last flow of the speed line. If the choke line lies at or beyond that point, the speed
   * line ends first and its last flow is the answer. This is the normal case, because a generated choke line goes
   * through the last points of the speed lines, and it costs one map lookup. Otherwise the choke line crosses the speed
   * line at a lower flow, which is found by bisection.
   * </p>
   *
   * @param chart compressor map
   * @param speed running speed in rpm
   * @param headCorrection correction from map head to actual head, for example for inlet guide vanes
   * @return choke flow in m3/hr, or {@link Double#NaN} when the map has no usable speed line
   */
  static double atSpeed(CompressorChartInterface chart, double speed, DoubleUnaryOperator headCorrection) {
    double lastMapFlow = chart.getStoneWallFlowAtSpeed(speed);
    StoneWallCurve chokeLine = chart.getStoneWallCurve();
    if (!(lastMapFlow > 0.0) || chokeLine == null || !chokeLine.isActive()) {
      return lastMapFlow;
    }
    double speedLineEnd = lastMapFlow * speedRatioOutsideMap(chart, speed);
    double distanceAtEnd = flowToChokeLine(chart, chokeLine, speed, speedLineEnd, headCorrection);
    double accepted = 0.0;
    if (Double.isNaN(distanceAtEnd)) {
      // A map without extrapolation gives no head past the end of the nearest lower speed line. Use the interpolated
      // end point of the speed line instead.
      speedLineEnd = lastMapFlow;
      double endHead = headCorrection.applyAsDouble(chart.getStoneWallHeadAtSpeed(speed));
      distanceAtEnd = chokeLine.getStoneWallFlow(endHead) - speedLineEnd;
      accepted = END_POINT_TOLERANCE * speedLineEnd;
    }
    if (!(distanceAtEnd < -accepted)) {
      return speedLineEnd;
    }
    return crossingFlow(chart, chokeLine, speed, speedLineEnd, headCorrection);
  }

  /**
   * Flow where the choke line crosses the speed line, found by bisection between zero and the end of the speed line.
   *
   * @param chart compressor map
   * @param chokeLine choke line of the map
   * @param speed running speed in rpm
   * @param speedLineEnd last flow of the speed line in m3/hr, which is past the choke line
   * @param headCorrection correction from map head to actual head
   * @return choke flow in m3/hr
   */
  private static double crossingFlow(CompressorChartInterface chart, StoneWallCurve chokeLine, double speed,
      double speedLineEnd, DoubleUnaryOperator headCorrection) {
    double firstMapFlow = chart.getSurgeFlowAtSpeed(speed);
    double notChoked = 0.0;
    double choked = speedLineEnd;
    while (choked - notChoked > RELATIVE_FLOW_TOLERANCE * speedLineEnd) {
      double trialFlow = 0.5 * (notChoked + choked);
      double distance = flowToChokeLine(chart, chokeLine, speed, trialFlow, headCorrection);
      // Without a map head, a flow before the speed line is not choked and a flow near its end is.
      boolean trialIsChoked = Double.isNaN(distance) ? trialFlow > firstMapFlow : distance < 0.0;
      if (trialIsChoked) {
        choked = trialFlow;
      } else {
        notChoked = trialFlow;
      }
    }
    return choked;
  }

  /**
   * Ratio between the running speed and the nearest speed of the map, or 1 inside the map.
   *
   * <p>
   * Outside its speeds the map returns the last flow of the nearest speed line. Flow is proportional to speed (fan
   * law), so this ratio moves that flow to the running speed.
   * </p>
   *
   * @param chart compressor map
   * @param speed running speed in rpm
   * @return factor for the flow of the nearest speed line
   */
  private static double speedRatioOutsideMap(CompressorChartInterface chart, double speed) {
    double[] mapSpeeds = chart.getSpeeds();
    if (mapSpeeds == null || mapSpeeds.length < 2 || !(speed > 0.0)) {
      return 1.0;
    }
    double lowest = Double.POSITIVE_INFINITY;
    double highest = 0.0;
    for (double mapSpeed : mapSpeeds) {
      lowest = Math.min(lowest, mapSpeed);
      highest = Math.max(highest, mapSpeed);
    }
    if (!(lowest > 0.0)) {
      return 1.0;
    }
    return speed / Math.min(highest, Math.max(lowest, speed));
  }

  /**
   * Flow left to the choke line, read at the head that the map gives for this flow and speed.
   *
   * <p>
   * Map head and choke line are in the same unit, so this comparison is valid for maps in metres and in kJ/kg.
   * </p>
   *
   * @param chart compressor map
   * @param chokeLine choke line of the map
   * @param speed running speed in rpm
   * @param flow inlet flow in m3/hr
   * @param headCorrection correction from map head to actual head
   * @return choke line flow minus the given flow in m3/hr, or {@link Double#NaN} when the map gives no head
   */
  private static double flowToChokeLine(CompressorChartInterface chart, StoneWallCurve chokeLine, double speed,
      double flow, DoubleUnaryOperator headCorrection) {
    try {
      double head = headCorrection.applyAsDouble(chart.getPolytropicHead(flow, speed));
      return Double.isFinite(head) ? chokeLine.getStoneWallFlow(head) - flow : Double.NaN;
    } catch (RuntimeException ex) {
      logger.debug("The map gives no head at {} m3/hr and {} rpm: {}", flow, speed, ex.getMessage());
      return Double.NaN;
    }
  }
}
