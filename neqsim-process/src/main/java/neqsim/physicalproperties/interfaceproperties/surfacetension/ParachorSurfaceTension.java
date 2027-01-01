package neqsim.physicalproperties.interfaceproperties.surfacetension;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Surface tension from the parachors of the components (Macleod and Sugden, Weinaug and Katz for mixtures).
 *
 * <p>
 * A parachor of zero in the component database means that the value is not known. Its signed contribution is omitted
 * before raising the sum to the fourth power, so the result can be too high or too low. A warning is logged once per
 * component name when the mole fraction meets the warning threshold in either phase.
 * </p>
 *
 * @author esol
 * @version $Id: $Id
 */
public class ParachorSurfaceTension extends SurfaceTension {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(ParachorSurfaceTension.class);
  /** Minimum phase mole fraction for reporting a missing parachor. */
  private static final double MISSING_PARACHOR_WARNING_MOLE_FRACTION = 1.0e-3;
  /** Components whose missing parachor has been logged, to write one warning and not one per calculation. */
  private static final Set<String> REPORTED_MISSING_PARACHORS = ConcurrentHashMap.newKeySet();

  /**
   * Constructor for ParachorSurfaceTension.
   */
  public ParachorSurfaceTension() {
  }

  /**
   * Constructor for ParachorSurfaceTension.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public ParachorSurfaceTension(SystemInterface system) {
    super(system);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Calculates the pure component surfacetension using the Macleod/Sugden method
   * </p>
   */
  @Override
  public double calcPureComponentSurfaceTension(int componentNumber) {
    if (!validateInterface(0, 1)) {
      return 0.0;
    }
    warnIfParachorIsMissing(system.getPhase(0).getComponent(componentNumber),
        system.getPhase(1).getComponent(componentNumber).getx());
    double firstMolarDensity = physicalDensity(0) / system.getPhase(0).getMolarMass();
    double secondMolarDensity = physicalDensity(1) / system.getPhase(1).getMolarMass();
    return validateResult(1.0e-3 * Math.pow(system.getPhase(0).getComponent(componentNumber).getParachorParameter()
        * 1.0e-6 * (secondMolarDensity * system.getPhase(1).getComponent(componentNumber).getx()
            - firstMolarDensity * system.getPhase(0).getComponent(componentNumber).getx()),
        4.0));
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Using the Macleod/Sugden method for mixtures Units: N/m
   * </p>
   */
  @Override
  public double calcSurfaceTension(int interface1, int interface2) {
    if (!validateInterface(interface1, interface2)) {
      return 0.0;
    }
    double firstMolarDensity = physicalDensity(interface1) / system.getPhase(interface1).getMolarMass();
    double secondMolarDensity = physicalDensity(interface2) / system.getPhase(interface2).getMolarMass();

    double temp = 0.0;
    for (int i = 0; i < system.getPhase(interface1).getNumberOfComponents(); i++) {
      warnIfParachorIsMissing(system.getPhase(interface1).getComponent(i),
          system.getPhase(interface2).getComponent(i).getx());
      temp += system.getPhase(interface1).getComponent(i).getParachorParameter() * 1.0e-6
          * (secondMolarDensity * system.getPhase(interface2).getComponent(i).getx()
              - firstMolarDensity * system.getPhase(interface1).getComponent(i).getx());
    }
    return validateResult(Math.pow(temp, 4.0) / 1000.0);
  }

  /**
   * Logs a warning the first time a component without a parachor takes part in a calculation.
   *
   * @param component component in the first phase
   * @param otherMoleFraction mole fraction of the same component in the second phase
   */
  private static void warnIfParachorIsMissing(ComponentInterface component, double otherMoleFraction) {
    if (component.getParachorParameter() > 0.0
        || Math.max(component.getx(), otherMoleFraction) < MISSING_PARACHOR_WARNING_MOLE_FRACTION) {
      return;
    }
    if (REPORTED_MISSING_PARACHORS.add(component.getComponentName())) {
      logger.warn("No parachor is known for {}. Its contribution is omitted and the surface tension is incomplete. "
          + "Set a value with setParachorParameter in all phases.", component.getComponentName());
    }
  }
}
