package neqsim.process.equipment.separator;

import java.io.Serializable;

/**
 * Equipment before a separator that can take gas back from it, such as a riser during severe slugging.
 *
 * <p>
 * A process stream carries flow in one direction only, so it cannot tell a vessel that gas left through its inlet
 * nozzle. This interface gives the vessel that amount separately. The separator reads it in every transient step and
 * takes the gas from its own gas phase.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 * @see Separator#setReturnGasSource(ReturnGasSource)
 */
public interface ReturnGasSource extends Serializable {
  /**
   * Gets the average rate of gas that the source took from the separator in its last transient step.
   *
   * @return rate in kg/s, zero when no gas went back
   */
  double getReturnGasRate();

  /**
   * Gets how much of a component the source assumed in the gas it took. A source with a fixed gas composition does not
   * follow the gas in the vessel, and the difference is then reported in {@link ReturnGasLedger}.
   *
   * @param componentName name of the component
   * @return mass fraction, zero when the source does not have the component
   */
  double getReturnGasMassFraction(String componentName);
}
