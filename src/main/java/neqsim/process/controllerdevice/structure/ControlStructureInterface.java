package neqsim.process.controllerdevice.structure;

import java.util.Collection;
import java.util.Collections;
import java.util.UUID;
import neqsim.process.ProcessElementInterface;

/**
 * Generic interface for multi-loop control structures coordinating one or more regulators. Examples include cascade,
 * ratio and feed-forward control. The structure produces a single output signal that can be connected to a manipulated
 * variable in the process.
 *
 * @author esol
 */
public interface ControlStructureInterface extends java.io.Serializable {
  /** Preserves class tokens serialized by NeqSim 3.31.0. */
  long serialVersionUID = 6981673121753418356L;

  /**
   * Execute one transient calculation step.
   *
   * @param dt time step in seconds
   */
  void runTransient(double dt);

  /**
   * Execute one physical transient step with a shared calculation identity.
   *
   * <p>
   * The default preserves legacy control structures that do not yet expose physical-step idempotence. Such structures
   * remain usable in non-transactional simulations but cannot claim duplicate-step suppression until they override this
   * method together with {@link #hasRunTransient(UUID)}.
   * </p>
   *
   * @param dt time step in seconds
   * @param physicalStepIdentifier non-null physical-step identity
   */
  default void runTransient(double dt, UUID physicalStepIdentifier) {
    runTransient(dt);
  }

  /**
   * Reports whether this structure has completed the identified physical step.
   *
   * @param physicalStepIdentifier physical-step identity
   * @return {@code true} only after this structure completed that step
   */
  default boolean hasRunTransient(UUID physicalStepIdentifier) {
    return false;
  }

  /**
   * Returns process elements whose mutable state is advanced or read by this structure.
   *
   * <p>
   * The process transaction preflight includes these dependencies once by Java object identity. A structure must not
   * omit a controller, measurement, actuator, or other mutable dependency that it advances during a physical step.
   * </p>
   *
   * @return deterministic, non-null dependency collection
   */
  default Collection<ProcessElementInterface> getManagedProcessElements() {
    return Collections.emptyList();
  }

  /**
   * Get resulting output signal from the control structure.
   *
   * @return control signal
   */
  double getOutput();

  /**
   * Enable or disable the entire control structure.
   *
   * @param isActive set {@code true} to enable
   */
  void setActive(boolean isActive);

  /**
   * Check whether the control structure is currently active.
   *
   * @return {@code true} if active
   */
  boolean isActive();
}
