package neqsim.process.controllerdevice.structure;

import neqsim.process.ProcessElementInterface;
import neqsim.process.dynamics.DynamicCapability;
import neqsim.util.NamedBaseClass;

/**
 * Named base for process-level control structures.
 *
 * <p>
 * The base supplies only process identity metadata. Physical-step idempotence and transaction snapshots remain explicit
 * responsibilities of each qualified structure.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public abstract class ControlStructureBaseClass extends NamedBaseClass
    implements ControlStructureInterface, ProcessElementInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Creates a generically named control structure. */
  protected ControlStructureBaseClass() {
    this("Control Structure");
  }

  /**
   * Creates a named control structure.
   *
   * @param name process identity shown in diagnostics and reports
   */
  protected ControlStructureBaseClass(String name) {
    super(name);
  }

  /** Supplies a name for streams written before control structures inherited process identity. */
  private void readObjectNoData() {
    setName("Control Structure");
    setTagNumber("");
  }

  /** {@inheritDoc} */
  @Override
  public DynamicCapability getDynamicCapability() {
    return DynamicCapability.CONTROL_DYNAMIC;
  }
}
