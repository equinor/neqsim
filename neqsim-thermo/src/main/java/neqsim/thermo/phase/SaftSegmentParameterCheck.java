package neqsim.thermo.phase;

import neqsim.thermo.component.ComponentInterface;

/**
 * Refuses a SAFT calculation when the fluid has a component without segment parameters.
 *
 * <p>
 * A SAFT equation describes each molecule with three numbers: the segment number m, the segment diameter sigma and the
 * segment energy epsilon/k. The component database holds zero when no value is available. A component with zeros takes
 * up no volume and attracts nothing, but its mass still counts. A mixture with such a component therefore gives a
 * plausible but wrong result, and only a pure component stops by itself. This check makes both stop with a message that
 * names the components.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class SaftSegmentParameterCheck {
  /**
   * Not used, because the class has only static methods.
   */
  private SaftSegmentParameterCheck() {
  }

  /**
   * Checks the segment parameters of every component that is present in the fluid.
   *
   * <p>
   * Components with zero moles in the whole fluid are left out, because they do not change the result.
   * </p>
   *
   * @param phase phase that is about to be calculated
   * @param numberOfComponents number of components in the phase
   * @param modelName name of the equation of state, used in the message
   * @throws IllegalStateException if a component that is present has a missing, negative or non-finite parameter
   */
  static void requireParameters(PhaseInterface phase, int numberOfComponents, String modelName) {
    StringBuilder missing = null;
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentInterface component = phase.getComponent(i);
      if (component.getNumberOfmoles() > 0.0 && !hasParameters(component)) {
        missing = missing == null ? new StringBuilder() : missing.append(", ");
        missing.append(component.getComponentName());
      }
    }
    if (missing != null) {
      throw new IllegalStateException(modelName + " has no segment parameters (m, sigma, epsilon/k) for: " + missing
          + ". Use another equation of state, or set the parameters in every phase with setmSAFTi, setSigmaSAFTi and "
          + "setEpsikSAFT before the calculation.");
    }
  }

  /**
   * Checks if a component has all three segment parameters.
   *
   * @param component component to check
   * @return true if m, sigma and epsilon/k are all positive and finite
   */
  private static boolean hasParameters(ComponentInterface component) {
    return isPositive(component.getmSAFTi()) && isPositive(component.getSigmaSAFTi())
        && isPositive(component.getEpsikSAFT());
  }

  /**
   * Checks if a value can be used as a segment parameter.
   *
   * @param value value to check
   * @return true if the value is above zero and finite; false for zero, negative values, NaN and infinity
   */
  private static boolean isPositive(double value) {
    return value > 0.0 && value < Double.POSITIVE_INFINITY;
  }
}
