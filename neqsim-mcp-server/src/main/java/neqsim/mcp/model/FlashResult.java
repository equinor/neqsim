package neqsim.mcp.model;

import java.util.ArrayList;
import java.util.List;
import neqsim.thermo.util.readwrite.FluidResponse;

/**
 * Typed result model for flash calculations.
 *
 * <p>
 * Contains the flash metadata (model, flash type, number of phases, phase names) and the full fluid response. This
 * object is the typed counterpart to the JSON returned by {@code FlashRunner.run(String)}.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlashResult {

  /** Thermodynamic model used for the flash. */
  private final String model;

  /** Flash operation performed. */
  private final String flashType;

  /** Number of phases present in the result. */
  private final int numberOfPhases;

  /** Names of the phases present in the result. */
  private final List<String> phases;

  /** Detailed calculated fluid properties. */
  private final FluidResponse fluidResponse;

  /** Whether the multiphase check was enabled. */
  private final boolean multiPhaseCheck;
  /** Whether each phase is dense like a liquid, in the order of {@link #phases}. */
  private final List<Boolean> denseFluid;

  /**
   * Creates a flash result.
   *
   * @param model the thermodynamic model name
   * @param flashType the flash type performed
   * @param numberOfPhases the number of phases found
   * @param phases the list of phase names
   * @param fluidResponse the full fluid response
   */
  public FlashResult(String model, String flashType, int numberOfPhases, List<String> phases,
      FluidResponse fluidResponse) {
    this(model, flashType, numberOfPhases, phases, fluidResponse, false);
  }

  /**
   * Creates a flash result that also tells whether the flash looked for a third phase.
   *
   * @param model the thermodynamic model name
   * @param flashType the flash type performed
   * @param numberOfPhases the number of phases found
   * @param phases the list of phase names
   * @param fluidResponse the full fluid response
   * @param multiPhaseCheck true when the flash looked for more than two phases
   */
  public FlashResult(String model, String flashType, int numberOfPhases, List<String> phases,
      FluidResponse fluidResponse, boolean multiPhaseCheck) {
    this(model, flashType, numberOfPhases, phases, fluidResponse, multiPhaseCheck, null);
  }

  /**
   * Creates a flash result that also tells which phases are dense like a liquid.
   *
   * @param model the thermodynamic model name
   * @param flashType the flash type performed
   * @param numberOfPhases the number of phases found
   * @param phases the list of phase names
   * @param fluidResponse the full fluid response
   * @param multiPhaseCheck true when the flash looked for more than two phases
   * @param denseFluid one flag per phase in the order of the phase names, or null when not known
   */
  public FlashResult(String model, String flashType, int numberOfPhases, List<String> phases,
      FluidResponse fluidResponse, boolean multiPhaseCheck, List<Boolean> denseFluid) {
    this.model = model;
    this.flashType = flashType;
    this.numberOfPhases = numberOfPhases;
    this.phases = phases != null ? phases : new ArrayList<String>();
    this.fluidResponse = fluidResponse;
    this.multiPhaseCheck = multiPhaseCheck;
    this.denseFluid = denseFluid != null ? denseFluid : new ArrayList<Boolean>();
  }

  /**
   * Gets the thermodynamic model name.
   *
   * @return the model
   */
  public String getModel() {
    return model;
  }

  /**
   * Gets the flash type that was performed.
   *
   * @return the flash type
   */
  public String getFlashType() {
    return flashType;
  }

  /**
   * Gets the number of phases found.
   *
   * @return the phase count
   */
  public int getNumberOfPhases() {
    return numberOfPhases;
  }

  /**
   * Gets the list of phase names.
   *
   * @return the phase name list
   */
  public List<String> getPhases() {
    return phases;
  }

  /**
   * Tells which phases are dense like a liquid, whatever their names are.
   *
   * @return one flag per phase in the order of {@link #getPhases()}, empty when not known
   */
  public List<Boolean> getDenseFluid() {
    return denseFluid;
  }

  /**
   * Gets the full fluid response.
   *
   * @return the thermodynamic FluidResponse object
   */
  public FluidResponse getFluidResponse() {
    return fluidResponse;
  }

  /**
   * Tells whether the flash looked for more than two phases.
   *
   * @return true when the multiphase check was on
   */
  public boolean isMultiPhaseCheck() {
    return multiPhaseCheck;
  }
}
