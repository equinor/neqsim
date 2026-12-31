package neqsim.thermo.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Finds components that have no ideal gas heat capacity.
 *
 * <p>
 * An equation of state gives only the departure from the ideal gas. Without the ideal gas part, the heat capacity of a
 * component is far too low, and so are the duties of heaters and coolers. The coefficients are then all zero, which is
 * not possible for a real molecule.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class IdealGasHeatCapacityCheck {
  /** Component types that normally have no ideal gas heat capacity in the database. */
  private static final List<String> TYPES_WITHOUT_GAS = Collections
      .unmodifiableList(Arrays.asList("ion", "salt", "ice"));

  /**
   * Prevents creation of objects.
   */
  private IdealGasHeatCapacityCheck() {
  }

  /**
   * Finds the neutral components in a fluid that have no ideal gas heat capacity. Ions and salts are left out.
   *
   * @param fluid fluid with all components added
   * @return names of the components, or an empty list
   */
  public static List<String> findMissing(SystemInterface fluid) {
    List<String> missing = new ArrayList<>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      if (component.getNumberOfmoles() > 0.0 && !isIonOrSalt(component) && !hasCoefficients(component)) {
        missing.add(component.getComponentName());
      }
    }
    return missing;
  }

  /**
   * Explains what the missing data means for the results.
   *
   * @param components names from {@link #findMissing(SystemInterface)}
   * @return one sentence for the user
   */
  public static String describe(List<String> components) {
    return "No ideal gas heat capacity for " + String.join(", ", components)
        + ". Heat capacity, duty and thermal conductivity are too low, and temperatures from an energy balance are "
        + "wrong";
  }

  /**
   * Tests whether a component is an ion, a salt or ice.
   *
   * @param component component to test
   * @return true when no ideal gas data are expected
   */
  private static boolean isIonOrSalt(ComponentInterface component) {
    String type = component.getComponentType();
    return component.getIonicCharge() != 0.0
        || type != null && TYPES_WITHOUT_GAS.contains(type.trim().toLowerCase(Locale.ROOT));
  }

  /**
   * Tests whether at least one coefficient of the heat capacity polynomial is given.
   *
   * @param component component to test
   * @return false when all coefficients are zero
   */
  private static boolean hasCoefficients(ComponentInterface component) {
    return component.getCpA() != 0.0 || component.getCpB() != 0.0 || component.getCpC() != 0.0
        || component.getCpD() != 0.0 || component.getCpE() != 0.0;
  }
}
