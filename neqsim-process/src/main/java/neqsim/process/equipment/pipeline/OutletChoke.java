package neqsim.process.equipment.pipeline;

import java.io.Serializable;

/**
 * Pressure drop of a choke valve at the outlet of a severe-slugging pipe, for gas and liquid that flow together.
 *
 * <p>
 * The single-phase equations are those of {@link neqsim.process.mechanicaldesign.valve.ControlValveSizing}. Liquid
 * follows {@code m * q = K * dp}, where m is the mass rate in kg/s, q the volume rate in m3/s, dp the pressure drop in
 * Pa and {@code K = 0.01 * (Kv / 3600)^2}. Gas follows the same law with the expansion factor Y of IEC 60534-2-1,
 * {@code m * q = K * Y^2 * dp}. For a mixture without slip, the volume rates of the two phases are added:
 * </p>
 *
 * <pre>
 * m * (qGas / Y ^ 2 + qLiquid) = K * dp
 * </pre>
 *
 * <p>
 * This gives the liquid equation without gas, the gas equation without liquid, and a smooth transition when a liquid
 * slug arrives. No liquid evaporates in the valve. With a choked-flow limit, the gas part cannot use more pressure drop
 * than the critical ratio allows. The same law with the opposite sign holds for gas that returns from the separator.
 * </p>
 *
 * @param downstreamPressure pressure after the choke in Pa
 * @param conductance K in the equations above in m4, zero for a closed choke
 * @param criticalRatio pressure drop over inlet pressure where gas flow becomes critical, xT times gamma / 1.4
 * @param limited true to stop the increase of gas flow above the critical ratio
 * @author NeqSim
 * @version 1.0
 */
record OutletChoke(double downstreamPressure, double conductance, double criticalRatio,
    boolean limited) implements Serializable {

  private static final long serialVersionUID = 1L;
  /** Lowest expansion factor of IEC 60534-2-1, reached at the critical ratio. */
  private static final double MINIMUM_EXPANSION_FACTOR = 2.0 / 3.0;

  /**
   * Calculates K from the flow coefficient, which is the flow in m3/h of water with 1000 kg/m3 at 1 bar.
   *
   * @param flowCoefficient Kv at the present opening in m3/h
   * @return conductance in m4
   */
  static double conductanceOf(double flowCoefficient) {
    double volumeRate = flowCoefficient / 3600.0;
    return volumeRate * volumeRate * 1000.0 / 1.0e5;
  }

  /** @return true when nothing can pass the choke */
  boolean isClosed() {
    return !(conductance > 0.0);
  }

  /**
   * Compares the available pressure drop with the drop that the flow needs.
   *
   * @param upstreamPressure trial pressure between pipe and choke in Pa
   * @param massRate sum of the phase mass rates in kg/s, without sign
   * @param gasVolumeRate gas rate in m3/s at the higher of the two pressures, positive out of the pipe
   * @param liquidVolumeRate liquid rate in m3/s, positive out of the pipe
   * @return K times the available drop minus the need of the flow, zero at the solution and positive when the trial
   * pressure is too high
   */
  double imbalance(double upstreamPressure, double massRate, double gasVolumeRate, double liquidVolumeRate) {
    double drop = upstreamPressure - downstreamPressure;
    double ratio = Math.abs(drop) / Math.max(upstreamPressure, downstreamPressure);
    double gasFactor = gasVolumeFactor(ratio, criticalRatio, limited);
    return conductance * drop - massRate * (gasVolumeRate * gasFactor + liquidVolumeRate);
  }

  /**
   * Calculates how much more pressure drop gas needs than a liquid with the same volume rate, because it expands.
   *
   * @param ratio pressure drop over the pressure before the choke
   * @param criticalRatio pressure drop over inlet pressure where gas flow becomes critical
   * @param limited true to stop the increase of gas flow above the critical ratio
   * @return 1 / Y^2, and larger above the critical ratio when the flow is limited
   */
  static double gasVolumeFactor(double ratio, double criticalRatio, boolean limited) {
    double expansion = Math.max(MINIMUM_EXPANSION_FACTOR, 1.0 - ratio / (3.0 * criticalRatio));
    double usedDrop = limited && ratio > criticalRatio ? criticalRatio / ratio : 1.0;
    return 1.0 / (expansion * expansion * usedDrop);
  }
}
