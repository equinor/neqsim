package neqsim.process.equipment.separator;

import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Estimates the longest explicit time step for the inventory of a dynamic separator.
 *
 * <p>
 * The flows into and out of the vessel are held constant during a step. The step must therefore be short compared with
 * the time the flows need to change the vessel. The strict limit compares the total mass flow with the mass of the gas
 * cap, as if all of it were gas. That is safe, but a liquid takes far less room than the same mass of gas. One tonne of
 * water that enters 100 m3 of gas at 1 bara compresses the gas by 1 %, while the strict limit treats it as eight times
 * the gas inventory.
 * </p>
 *
 * <p>
 * The refined limit looks at what each flow does to the vessel, and takes the shortest of three times:
 * </p>
 * <ul>
 * <li>gas: the mass of the gas cap divided by the gas flow, including gas that the feed gives off at vessel
 * pressure</li>
 * <li>displacement: the volume of the gas cap divided by the volume flow of liquid</li>
 * <li>liquid inventory: the mass of liquid divided by the liquid flow, which keeps composition, temperature and level
 * accurate</li>
 * </ul>
 *
 * <p>
 * The result is never shorter than the strict limit. When the refined limit can not be calculated, the strict limit is
 * used.
 * </p>
 *
 * @author Even Solbraa
 */
final class SeparatorTransientStepLimit {
  /**
   * Largest part of the liquid inventory that may be exchanged in one step. An explicit step of length h gives a
   * relative error of about h / (2 tau) in the outlet composition early after a change in the feed, where tau is the
   * residence time. This value keeps it near 0.1 %.
   */
  static final double LIQUID_EXCHANGE_FRACTION = 0.0025;

  /**
   * Largest part of the gas cap that gas flow may replace in one step of the refined limit. A pressure controller on
   * the gas outlet reacts faster than the gas cap itself, so this is stricter than what stability needs. With 0.1 the
   * pressure of the controlled vessel in {@code TransientSubsteppingTest} ends 0.08 bar below its set point.
   */
  static final double GAS_EXCHANGE_FRACTION = 0.01;

  /** Mass flow in kg/s below which a stream counts as closed. */
  private static final double NO_FLOW = 1.0e-12;

  private final SystemInterface vessel;
  private final double gasVolume;
  private final double liquidVolume;
  private final double stabilityFactor;

  /**
   * Creates the estimate for the present state of a vessel.
   *
   * @param vessel fluid in the vessel, with a gas phase. Its amount is not used, only its intensive properties
   * @param gasVolume volume of the gas cap in m3
   * @param liquidVolume volume of all liquid in m3
   * @param stabilityFactor largest part of the gas cap that the flows may replace or compress in one step
   */
  SeparatorTransientStepLimit(SystemInterface vessel, double gasVolume, double liquidVolume, double stabilityFactor) {
    this.vessel = vessel;
    this.gasVolume = gasVolume;
    this.liquidVolume = liquidVolume;
    this.stabilityFactor = stabilityFactor;
  }

  /**
   * Finds the longest step.
   *
   * @param feed stream into the vessel
   * @param gasOutlet gas outlet
   * @param liquidOutlets all liquid outlets. The first one is the outlet that the strict limit includes
   * @return longest step in seconds, or positive infinity when no flow limits it
   */
  double longestStep(StreamInterface feed, StreamInterface gasOutlet, StreamInterface... liquidOutlets) {
    double gasMass = vessel.getPhase(PhaseType.GAS).getDensity("kg/m3") * gasVolume;
    double gasOut = massFlow(gasOutlet);
    double strictFlow = Math.max(massFlow(feed), gasOut + massFlow(liquidOutlets[0]));
    if (!(gasMass > 0.0) || !(strictFlow > NO_FLOW)) {
      return Double.POSITIVE_INFINITY;
    }
    double strict = finiteOrUnlimited(stabilityFactor * gasMass / strictFlow);
    double liquidOut = 0.0;
    for (StreamInterface outlet : liquidOutlets) {
      liquidOut += massFlow(outlet);
    }
    try {
      double refined = refinedStep(feed.getThermoSystem(), gasMass, gasOut, liquidOut, strict);
      return refined > strict ? refined : strict;
    } catch (RuntimeException ex) {
      return strict;
    }
  }

  private double refinedStep(SystemInterface feed, double gasMass, double gasOut, double liquidOut, double strict) {
    double liquidDensity = meanLiquidDensity(vessel);
    if (!(liquidDensity > 0.0) || !(liquidVolume > 0.0)) {
      return strict;
    }
    double feedFlow = feed.getFlowRate("kg/sec");
    double feedGas = feedFlow > NO_FLOW ? gasMassFraction(feed) * feedFlow : 0.0;
    // Upper bound without a flash: more gas from the feed can only make the step shorter.
    double liquidFlow = Math.max(feedFlow - feedGas, liquidOut);
    double liquidStep = Math.min(LIQUID_EXCHANGE_FRACTION * liquidVolume, stabilityFactor * gasVolume) * liquidDensity
        / liquidFlow;
    double bound = Math.min(liquidStep, GAS_EXCHANGE_FRACTION * gasMass / Math.max(feedGas, gasOut));
    if (!(bound > strict)) {
      return strict;
    }
    if (feedGas < feedFlow && feed.getPressure() > vessel.getPressure()) {
      feedGas = gasMassFractionAtVesselPressure(feed) * feedFlow;
    }
    return Math.min(liquidStep, GAS_EXCHANGE_FRACTION * gasMass / Math.max(feedGas, gasOut));
  }

  /**
   * Finds how much of the feed is gas after it has expanded to the vessel pressure at constant enthalpy.
   *
   * @param feed fluid at a pressure above the vessel pressure
   * @return mass fraction of gas
   */
  private double gasMassFractionAtVesselPressure(SystemInterface feed) {
    SystemInterface expanded = feed.clone();
    expanded.init(2);
    double enthalpy = expanded.getEnthalpy();
    expanded.setPressure(vessel.getPressure());
    new ThermodynamicOperations(expanded).PHflash(enthalpy);
    return gasMassFraction(expanded);
  }

  private static double gasMassFraction(SystemInterface fluid) {
    double gas = 0.0;
    double total = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      double mass = mass(fluid.getPhase(i));
      total += mass;
      gas += fluid.getPhase(i).getType() == PhaseType.GAS ? mass : 0.0;
    }
    double fraction = gas / total;
    if (!(fraction >= 0.0 && fraction <= 1.0)) {
      throw new IllegalStateException("The gas fraction of the feed is not known");
    }
    return fraction;
  }

  private static double meanLiquidDensity(SystemInterface fluid) {
    double mass = 0.0;
    double volume = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      if (fluid.getPhase(i).getType() != PhaseType.GAS) {
        mass += mass(fluid.getPhase(i));
        volume += fluid.getPhase(i).getVolume("m3");
      }
    }
    return mass / volume;
  }

  private static double mass(PhaseInterface phase) {
    return phase.getNumberOfMolesInPhase() * phase.getMolarMass();
  }

  private static double massFlow(StreamInterface stream) {
    return stream == null || stream.getThermoSystem() == null
        || !(stream.getThermoSystem().getTotalNumberOfMoles() > 0.0) ? 0.0 : stream.getFlowRate("kg/sec");
  }

  private static double finiteOrUnlimited(double step) {
    return Double.isFinite(step) && step > 0.0 ? step : Double.POSITIVE_INFINITY;
  }
}
