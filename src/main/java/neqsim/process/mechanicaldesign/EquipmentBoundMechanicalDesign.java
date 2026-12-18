package neqsim.process.mechanicaldesign;

import neqsim.process.equipment.ProcessEquipmentInterface;

/**
 * A live mechanical design attached to a particular equipment instance. Each design carries its own editable sizing
 * basis, results and cost estimate. Its identity remains stable across design runs, and a detached copy is a separate
 * design.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public abstract class EquipmentBoundMechanicalDesign extends MechanicalDesign {
  private static final long serialVersionUID = 1000L;

  /**
   * Binds the design to its equipment.
   *
   * @param equipment owning process equipment
   */
  protected EquipmentBoundMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
  }

  /** {@inheritDoc} */
  @Override
  public final boolean equals(Object other) {
    return this == other;
  }

  /** {@inheritDoc} */
  @Override
  public final int hashCode() {
    return System.identityHashCode(this);
  }
}
