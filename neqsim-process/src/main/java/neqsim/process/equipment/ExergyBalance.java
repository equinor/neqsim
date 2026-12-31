package neqsim.process.equipment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Exergy balance over the streams of one unit operation.
 *
 * <p>
 * The exergy flow of a stream is {@code H - T0 * S}, where {@code T0} is the temperature of the surroundings. NeqSim
 * streams hold amounts per second, so an energy in J is the same number as a power in W.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public final class ExergyBalance {
  /** Streams below this mass flow in kg/hr are left out, because an empty fluid has no defined state. */
  private static final double NEGLIGIBLE_FLOW = 1.0e-10;

  /** Part of the feed mass that must change from one component to another before it counts as a reaction. */
  private static final double REACTION_LIMIT = 1.0e-3;

  /** Not used, the class has only static methods. */
  private ExergyBalance() {
  }

  /**
   * Converts an energy in J, or a power in W, to another unit.
   *
   * @param valueInJoule value in J or W
   * @param unit J, kJ, MJ, W, kW or MW; {@code null} means J
   * @return value in the requested unit
   * @throws IllegalArgumentException if the unit is not one of these
   */
  public static double convertEnergy(double valueInJoule, String unit) {
    if (unit == null) {
      return valueInJoule;
    }
    switch (unit) {
    case "J":
    case "W":
      return valueInJoule;
    case "kJ":
    case "kW":
      return valueInJoule / 1.0e3;
    case "MJ":
    case "MW":
      return valueInJoule / 1.0e6;
    default:
      throw new IllegalArgumentException("Exergy unit not supported: " + unit + ". Use J, kJ, MJ, W, kW or MW");
    }
  }

  /**
   * Calculates the exergy of all outlet streams minus the exergy of all inlet streams.
   *
   * <p>
   * NeqSim enthalpies have no common reference between different components. The difference has therefore no meaning
   * when a reaction has changed one component to another, and the method returns NaN in that case.
   * </p>
   *
   * @param inlets inlet streams of the unit
   * @param outlets outlet streams of the unit
   * @param unit J, kJ, MJ, W, kW or MW, or J/mol, J/kg or kJ/kg for the change per amount of feed
   * @param surroundingTemperature temperature of the surroundings in K
   * @return exergy change; 0 when the unit has no inlets or no outlets, NaN when components have reacted
   * @throws IllegalArgumentException if the unit is not supported
   */
  public static double getStreamExergyChange(List<StreamInterface> inlets, List<StreamInterface> outlets, String unit,
      double surroundingTemperature) {
    if (inlets.isEmpty() || outlets.isEmpty()) {
      return 0.0;
    }
    Map<String, Double> componentMassChange = new LinkedHashMap<String, Double>();
    double[] feed = new double[2];
    double change = 0.0;
    for (StreamInterface outlet : outlets) {
      if (hasFlow(outlet)) {
        change += getExergy(outlet, surroundingTemperature);
        addComponentMass(componentMassChange, outlet.getFluid(), 1.0);
      }
    }
    for (StreamInterface inlet : inlets) {
      if (hasFlow(inlet)) {
        change -= getExergy(inlet, surroundingTemperature);
        addComponentMass(componentMassChange, inlet.getFluid(), -1.0);
        feed[0] += inlet.getFluid().getTotalNumberOfMoles();
        feed[1] += inlet.getFluid().getFlowRate("kg/sec");
      }
    }
    if (hasReacted(componentMassChange, feed[1])) {
      return Double.NaN;
    }
    return convertChange(change, unit, feed[0], feed[1]);
  }

  /**
   * Calculates the exergy that is lost when a stream is heated or cooled by a medium outside the unit.
   *
   * <p>
   * The stream takes up the heat {@code enthalpyChange}, and the medium gives it off at its own temperature. Together
   * they produce the entropy {@code entropyChange - enthalpyChange / mediumTemperature}, and the loss is this number
   * times the temperature of the surroundings. Two limits are useful:
   * </p>
   * <ul>
   * <li>A medium at the temperature of the surroundings can do no work. All exergy the stream gives off is then
   * lost.</li>
   * <li>An infinite temperature is the same as heat from electricity, which is pure work.</li>
   * </ul>
   *
   * @param enthalpyChange enthalpy of the outlet minus the inlet in W, negative for cooling
   * @param entropyChange entropy of the outlet minus the inlet in W/K
   * @param mediumTemperature mean temperature of the medium in K, or positive infinity for electric heat
   * @param surroundingTemperature temperature of the surroundings in K
   * @return lost exergy in W; it is negative when heat would have to flow from cold to warm
   */
  public static double getHeatTransferDestruction(double enthalpyChange, double entropyChange, double mediumTemperature,
      double surroundingTemperature) {
    return surroundingTemperature * (entropyChange - enthalpyChange / mediumTemperature);
  }

  /**
   * Tells if a stream has a fluid with a flow that can be used in the balance.
   *
   * @param stream stream to check, may be {@code null}
   * @return true if the flow is above the negligible limit
   */
  public static boolean hasFlow(StreamInterface stream) {
    return stream != null && stream.getFluid() != null && stream.getFluid().getFlowRate("kg/hr") > NEGLIGIBLE_FLOW;
  }

  /**
   * Calculates the exergy flow of a stream without a new flash, so that a wet pure fluid keeps its vapour fraction.
   *
   * @param stream stream with flow
   * @param surroundingTemperature temperature of the surroundings in K
   * @return exergy flow in W
   */
  private static double getExergy(StreamInterface stream, double surroundingTemperature) {
    SystemInterface fluid = stream.getFluid();
    fluid.init(2);
    return fluid.getExergy(surroundingTemperature, "J");
  }

  /**
   * Adds the component mass flows of a fluid to a sum per component name.
   *
   * @param massByComponent sum in kg/s to update
   * @param fluid fluid to add
   * @param sign 1 to add and -1 to subtract
   */
  private static void addComponentMass(Map<String, Double> massByComponent, SystemInterface fluid, double sign) {
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double mass = fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass();
      massByComponent.merge(fluid.getComponent(i).getComponentName(), sign * mass, Double::sum);
    }
  }

  /**
   * Tells if some components have been changed to others. A reaction uses up some components and makes others. A unit
   * that only adds or removes a component, such as a water saturator, does one of the two, and is not a reaction.
   *
   * @param componentMassChange outlet minus inlet for each component in kg/s
   * @param feedMass total feed in kg/s
   * @return true if more than the limit has been both used and made
   */
  private static boolean hasReacted(Map<String, Double> componentMassChange, double feedMass) {
    double made = 0.0;
    double used = 0.0;
    for (double massChange : componentMassChange.values()) {
      made += Math.max(0.0, massChange);
      used += Math.max(0.0, -massChange);
    }
    return Math.min(made, used) > REACTION_LIMIT * feedMass;
  }

  /**
   * Converts an exergy change to an energy unit, or to a value per amount of feed.
   *
   * @param change exergy change in J
   * @param unit requested unit
   * @param feedMoles feed in mol
   * @param feedMass feed in kg
   * @return exergy change in the requested unit, 0 per amount of feed when there is no feed
   */
  private static double convertChange(double change, String unit, double feedMoles, double feedMass) {
    if ("J/mol".equals(unit)) {
      return feedMoles > 0.0 ? change / feedMoles : 0.0;
    }
    if ("J/kg".equals(unit)) {
      return feedMass > 0.0 ? change / feedMass : 0.0;
    }
    if ("kJ/kg".equals(unit)) {
      return feedMass > 0.0 ? change / feedMass / 1.0e3 : 0.0;
    }
    return convertEnergy(change, unit);
  }
}
