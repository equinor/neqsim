package neqsim.physicalproperties.interfaceproperties.surfacetension;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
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
 * <p>
 * Ions have no parachor. For a gas-liquid interface of a liquid with ions, the parachor sum is taken for the same
 * liquid without its ions, and the measured increase per mol/kg of each ion is added, see
 * {@code IonSurfaceTensionIncrements}. In this way an error in the calculated density of the brine does not enter with
 * its fourth power.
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
  /** Ion mole fraction below which the ions do not change the result, so that the extra density is not calculated. */
  private static final double NEGLIGIBLE_ION_MOLE_FRACTION = 1.0e-7;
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
    PhaseInterface first = withoutIons(system.getPhase(interface1));
    PhaseInterface second = withoutIons(system.getPhase(interface2));
    double firstMolarDensity = physicalDensity(first, interface1) / first.getMolarMass();
    double secondMolarDensity = physicalDensity(second, interface2) / second.getMolarMass();

    double temp = 0.0;
    for (int i = 0; i < first.getNumberOfComponents(); i++) {
      if (IonSurfaceTensionIncrements.isIon(first.getComponent(i))) {
        continue;
      }
      warnIfParachorIsMissing(first.getComponent(i), second.getComponent(i).getx());
      temp += first.getComponent(i).getParachorParameter() * 1.0e-6
          * (secondMolarDensity * second.getComponent(i).getx() - firstMolarDensity * first.getComponent(i).getx());
    }
    double tension = Math.pow(temp, 4.0);
    if (first != system.getPhase(interface1)) {
      tension += ionIncrement(system.getPhase(interface1), second);
    }
    if (second != system.getPhase(interface2)) {
      tension += ionIncrement(system.getPhase(interface2), first);
    }
    return validateResult(tension / 1000.0);
  }

  /**
   * Gives the phase itself if it has no ions, or else a copy without the ions at the same temperature and pressure.
   *
   * <p>
   * The copy keeps the ratios between the other components, and its density is calculated again. The phase of the fluid
   * is not changed.
   * </p>
   *
   * @param phase active phase
   * @return the same object, or a copy without ions
   */
  private static PhaseInterface withoutIons(PhaseInterface phase) {
    double ionFraction = IonSurfaceTensionIncrements.ionMoleFraction(phase);
    if (ionFraction < NEGLIGIBLE_ION_MOLE_FRACTION || ionFraction >= 1.0) {
      return phase;
    }
    PhaseInterface solvent = phase.clone();
    for (int i = 0; i < solvent.getNumberOfComponents(); i++) {
      ComponentInterface component = solvent.getComponent(i);
      component.setx(IonSurfaceTensionIncrements.isIon(component) ? 0.0 : component.getx() / (1.0 - ionFraction));
    }
    solvent.setConstantPhaseVolume(false);
    // One mole of the phase on its own, so that the amounts in the copy follow the new mole fractions.
    solvent.init(1.0, solvent.getNumberOfComponents(), 1, phase.getType(), 1.0);
    return solvent;
  }

  /**
   * Calculates how much the ions change the surface tension of a liquid against a gas.
   *
   * @param liquid phase with ions
   * @param other the other phase
   * @return change in mN/m, or zero between two liquids, where the measured increments do not apply
   */
  private static double ionIncrement(PhaseInterface liquid, PhaseInterface other) {
    if (other.getType() != PhaseType.GAS) {
      return 0.0;
    }
    for (int i = 0; i < liquid.getNumberOfComponents(); i++) {
      ComponentInterface component = liquid.getComponent(i);
      if (IonSurfaceTensionIncrements.isIon(component) && !IonSurfaceTensionIncrements.isKnown(component)
          && component.getx() >= MISSING_PARACHOR_WARNING_MOLE_FRACTION
          && REPORTED_MISSING_PARACHORS.add(component.getComponentName())) {
        logger.warn("The effect of the ion {} on the surface tension is not known and is left out.",
            component.getComponentName());
      }
    }
    return IonSurfaceTensionIncrements.sum(liquid);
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
