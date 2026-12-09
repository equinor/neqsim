package neqsim.process.mechanicaldesign;

/**
 * Engineering sizing that covers a defined component, capacity or duty within a larger physical package. Equipment
 * registers can preserve that useful quantity and keep the complete package weight and price open.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public interface PartialEquipmentDesign {
  /**
   * Describes the component or duty covered and the remaining mechanical scope.
   *
   * @return human-readable scope boundary for the estimate basis
   */
  String getScopeDescription();

  /**
   * Summarizes the latest calculated size with units.
   *
   * @return readable quantity and units, or an empty string before a successful calculation
   */
  String getSizeDescription();
}
