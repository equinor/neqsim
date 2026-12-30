package neqsim.thermo.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Finds ice and dry ice that a calculated state leaves out.
 *
 * <p>
 * A flash looks for solids only when the user asks for it. Without that, water below its freezing point is reported as
 * liquid, and CO2 let down to a low pressure as liquid at a temperature where only gas and dry ice exist.
 * </p>
 *
 * <p>
 * The check compares fugacities. At equilibrium a component has the same fugacity in all fluid phases. When that
 * fugacity is higher than the one of the pure solid at the same temperature and pressure, the state is not stable and
 * the component freezes. No flash is needed for this. Dissolved salt, glycol, light gas or a low water content lower
 * the fugacity in the fluid, so their effect is included. Above the triple point temperature nothing is calculated.
 * </p>
 *
 * <p>
 * The result is as good as the model for the fluid. Water with glycol, alcohol or salt needs a model for these, such as
 * CPA or electrolyte CPA. Hydrate is not checked. It can form before ice.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SolidFormationCheck {
  private static final Logger logger = LogManager.getLogger(SolidFormationCheck.class);

  /** Components that are checked. */
  private static final List<String> CANDIDATES = Collections.unmodifiableList(Arrays.asList("water", "CO2"));
  /**
   * Smallest ratio of the fugacity in the fluid to that of the solid that is reported. For ice this is half a degree
   * below the freezing point, which is within the accuracy of the models.
   */
  private static final double SMALLEST_RATIO = 1.005;
  /** Smallest overall mole fraction that is checked. */
  private static final double SMALLEST_FRACTION = 1.0e-9;

  /** Prevents creation of objects. */
  private SolidFormationCheck() {
  }

  /** One component that would freeze. */
  public static final class Finding {
    private final double temperature;
    private final double pressure;
    private final String component;
    private final double saturationRatio;

    /**
     * Stores the state and the component.
     *
     * @param fluid checked fluid
     * @param component name of the component
     * @param saturationRatio fugacity in the fluid divided by the fugacity of the solid
     */
    private Finding(SystemInterface fluid, String component, double saturationRatio) {
      this.temperature = fluid.getTemperature();
      this.pressure = fluid.getPressure();
      this.component = component;
      this.saturationRatio = saturationRatio;
    }

    /**
     * Gets the component that would freeze.
     *
     * @return component name, water or CO2
     */
    public String getComponent() {
      return component;
    }

    /**
     * Tells how far the state is past the freezing point.
     *
     * @return fugacity in the fluid divided by the fugacity of the solid, above 1
     */
    public double getSaturationRatio() {
      return saturationRatio;
    }

    /**
     * Explains what is missing in the state.
     *
     * @return text for the user, without a full stop at the end
     */
    public String describe() {
      boolean water = "water".equals(component);
      return String.format(Locale.ROOT,
          "%s would form at %.1f °C and %.1f bara, but this result has no solid phase, so its phases, temperature and "
              + "enthalpy are not those of the stable state%s",
          water ? "Ice" : "Dry ice", temperature - 273.15, pressure,
          water ? ". Hydrate can form at a higher temperature than ice" : "");
    }
  }

  /**
   * Finds the components that would freeze in a flashed fluid.
   *
   * @param fluid flashed fluid with calculated fugacity coefficients; it is not changed
   * @return one finding for each of water and CO2 that would freeze, or an empty list
   */
  public static List<Finding> findExpected(SystemInterface fluid) {
    List<Finding> found = new ArrayList<>();
    for (String component : CANDIDATES) {
      if (!canFreeze(fluid, component)) {
        continue;
      }
      double ratio = saturationRatio(fluid, component);
      if (ratio >= SMALLEST_RATIO) {
        found.add(new Finding(fluid, component, ratio));
      }
    }
    return found;
  }

  /**
   * Tells whether a component is present, cold enough and not already solid.
   *
   * @param fluid flashed fluid
   * @param component component name
   * @return true when the fugacities have to be compared
   */
  private static boolean canFreeze(SystemInterface fluid, String component) {
    if (!fluid.hasComponent(component)) {
      return false;
    }
    ComponentInterface candidate = fluid.getPhase(0).getComponent(component);
    if (!(candidate.getz() > SMALLEST_FRACTION) || !(fluid.getTemperature() < candidate.getTriplePointTemperature())) {
      return false;
    }
    return !hasSolid(fluid, component);
  }

  /**
   * Tells whether the state already has the component as a solid.
   *
   * @param fluid flashed fluid
   * @param component component name
   * @return true when a solid phase is mostly this component
   */
  private static boolean hasSolid(SystemInterface fluid, String component) {
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      PhaseInterface phase = fluid.getPhase(i);
      if (phase.getType() == PhaseType.SOLID && phase.getComponent(component).getx() > 0.5) {
        return true;
      }
    }
    return false;
  }

  /**
   * Divides the fugacity of a component in the fluid by the fugacity of its pure solid.
   *
   * @param fluid flashed fluid
   * @param component component name
   * @return ratio, or NaN when the model has no solid for the component
   */
  private static double saturationRatio(SystemInterface fluid, String component) {
    return new SaturationRatio(fluid, component).of(fluid);
  }

  /**
   * Tells how close the states of one fluid are to freezing out a component.
   *
   * <p>
   * The value is the fugacity of the component in the fluid divided by the fugacity of its pure solid. Solid forms at
   * 1. At 0.5 the fluid can hold about twice as much of a component that is present in a small amount. Use the value
   * only below the triple point temperature of the component, because no solid exists above it at moderate pressure.
   * </p>
   *
   * <p>
   * The fugacity of the pure solid depends on temperature and pressure only. The solid is therefore prepared once,
   * which takes most of the time, and is used again for every state of the same fluid. An object must not be shared
   * between threads.
   * </p>
   */
  public static final class SaturationRatio {
    private final String component;
    /** Phase with the pure solid, or null when the model has none. */
    private final PhaseInterface solid;

    /**
     * Prepares the solid.
     *
     * @param fluid fluid with the components and the model of the states to check; it is not changed
     * @param component component name, for example CO2
     */
    public SaturationRatio(SystemInterface fluid, String component) {
      this.component = component;
      PhaseInterface prepared = null;
      if (fluid.hasComponent(component)) {
        try {
          prepared = copyWithSolidCheck(fluid, component).getPhases()[3];
          int number = fluid.getPhase(0).getComponent(component).getComponentNumber();
          for (int i = 0; i < prepared.getNumberOfComponents(); i++) {
            prepared.getComponent(i).setx(i == number ? 1.0 : 1.0e-50);
          }
        } catch (RuntimeException ex) {
          prepared = null;
          logger.debug("No solid {} in {}", component, fluid.getModelName(), ex);
        }
      }
      this.solid = prepared;
    }

    /**
     * Calculates the ratio for one state.
     *
     * @param fluid flashed fluid with calculated fugacity coefficients; it is not changed
     * @return ratio, at least 1 when the state already has the solid, or NaN when the model has no solid for the
     * component
     */
    public double of(SystemInterface fluid) {
      int largest = -1;
      for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
        if (isFluid(fluid.getPhase(i).getType()) && (largest < 0 || fluid.getBeta(i) > fluid.getBeta(largest))) {
          largest = i;
        }
      }
      if (largest < 0 || solid == null) {
        return Double.NaN;
      }
      try {
        ComponentInterface dissolved = fluid.getPhase(largest).getComponent(component);
        solid.setTemperature(fluid.getTemperature());
        solid.setPressure(fluid.getPressure());
        double ratio = dissolved.getx() * dissolved.getFugacityCoefficient()
            / solid.getComponent(dissolved.getComponentNumber()).fugcoef(solid);
        return hasSolid(fluid, component) ? Math.max(1.0, ratio) : ratio;
      } catch (RuntimeException ex) {
        logger.debug("No solid fugacity for {} in {}", component, fluid.getModelName(), ex);
        return Double.NaN;
      }
    }
  }

  /**
   * Tells whether a phase is a gas or a liquid.
   *
   * @param type phase label
   * @return true for a fluid phase
   */
  private static boolean isFluid(PhaseType type) {
    return type == PhaseType.GAS || type == PhaseType.LIQUID || type == PhaseType.OIL || type == PhaseType.AQUEOUS;
  }

  /**
   * Copies a fluid and selects one component as possible solid.
   *
   * @param fluid fluid to copy
   * @param component component name
   * @return copy with a solid phase in storage slot 3
   */
  private static SystemInterface copyWithSolidCheck(SystemInterface fluid, String component) {
    SystemInterface copy = fluid.clone();
    copy.setSolidPhaseCheck(false);
    copy.setSolidPhaseCheck(component);
    return copy;
  }
}
