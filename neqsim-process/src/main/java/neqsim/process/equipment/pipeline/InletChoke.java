package neqsim.process.equipment.pipeline;

import java.io.Serializable;

/**
 * Flow through a choke valve at the inlet of a severe-slugging pipe, as a function of the pressure after the choke.
 *
 * <p>
 * The flow law is that of {@link OutletChoke}, {@code m (qGas / Y^2 + qLiquid) = K dp}. Here the fluid before the choke
 * is known, so the volume rates are the mass rate times the volumes of gas and liquid in one kilogram of fluid. That
 * gives the mass rate directly:
 * </p>
 *
 * <pre>
 * m = sqrt(K * dp / (vGas / Y ^ 2 + vLiquid))
 * </pre>
 *
 * <p>
 * The choke passes flow into the pipe only. When the pressure after it is the higher one, the flow is zero, as through
 * a dynamic {@link neqsim.process.equipment.valve.ThrottlingValve}. The pipe has frozen phases, so the flow enters it
 * with the phase fractions of the feed that initialized the pipe. Those fractions and the frozen compositions together
 * give exactly the composition of the feed.
 * </p>
 *
 * @param upstreamPressure pressure before the choke in Pa
 * @param conductance K in the equation above in m4, zero for a closed choke
 * @param criticalRatio pressure drop over inlet pressure where gas flow becomes critical, xT times gamma / 1.4
 * @param limited true to stop the increase of gas flow above the critical ratio
 * @param gasVolume gas volume before the choke per mass of total fluid in m3/kg
 * @param liquidVolume liquid volume before the choke per mass of total fluid in m3/kg
 * @param gasFraction mass fraction of gas in the frozen feed of the pipe
 * @param oilFraction mass fraction of oil in the frozen feed of the pipe
 * @param waterFraction mass fraction of the aqueous phase in the frozen feed of the pipe
 * @author NeqSim
 * @version 1.0
 */
record InletChoke(double upstreamPressure, double conductance, double criticalRatio, boolean limited, double gasVolume,
    double liquidVolume, double gasFraction, double oilFraction, double waterFraction) implements Serializable {

  private static final long serialVersionUID = 1L;

  /** @return true when nothing can pass the choke */
  boolean isClosed() {
    return !(conductance > 0.0);
  }

  /**
   * Calculates the flow for a pressure drop.
   *
   * @param drop pressure before minus pressure after the choke in Pa
   * @return total mass rate into the pipe in kg/s, zero without a forward pressure drop
   */
  double massRate(double drop) {
    if (isClosed() || !(drop > 0.0)) {
      return 0.0;
    }
    double gasFactor = OutletChoke.gasVolumeFactor(drop / upstreamPressure, criticalRatio, limited);
    return Math.sqrt(conductance * drop / (gasVolume * gasFactor + liquidVolume));
  }

  /**
   * Calculates how much the flow changes with the pressure drop.
   *
   * @param drop pressure drop in Pa, positive
   * @return central difference of {@link #massRate(double)} in kg/s per Pa
   */
  double massRateSlope(double drop) {
    double change = 1.0e-5 * drop;
    return (massRate(drop + change) - massRate(drop - change)) / (2.0 * change);
  }
}
