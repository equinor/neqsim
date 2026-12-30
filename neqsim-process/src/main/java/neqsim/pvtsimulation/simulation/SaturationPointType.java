package neqsim.pvtsimulation.simulation;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Outcome of a saturation-point search, so that a failed search can never be read as a saturation point.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public enum SaturationPointType {
  /** The first gas bubble appears in a liquid. */
  BUBBLE_POINT,
  /** The first liquid drop appears in a gas. */
  DEW_POINT,
  /** A phase boundary was found, but it is not between one gas and one hydrocarbon liquid. */
  OTHER,
  /** The search has not run, or there is no phase boundary inside the searched range. */
  NOT_FOUND;

  /**
   * Classifies a boundary from the equilibrium state just inside the two-phase region.
   *
   * <p>
   * Next to the boundary nearly all material is in the original phase, and the new phase holds almost nothing. The new
   * phase is lighter at a bubble point and heavier at a dew point. Densities are compared instead of phase names,
   * because a dense fluid can be named gas or oil depending on small changes in state.
   * </p>
   *
   * @param system flashed fluid just inside the two-phase region
   * @return the type of boundary, never {@link #NOT_FOUND}
   */
  static SaturationPointType classify(SystemInterface system) {
    PhaseInterface original = null;
    PhaseInterface incipient = null;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      PhaseInterface phase = system.getPhase(i);
      if (phase.getType() == PhaseType.AQUEOUS) {
        continue;
      }
      if (original == null) {
        original = phase;
      } else if (incipient == null) {
        incipient = phase;
      } else {
        return OTHER;
      }
    }
    if (incipient == null) {
      return OTHER;
    }
    if (incipient.getNumberOfMolesInPhase() > original.getNumberOfMolesInPhase()) {
      PhaseInterface larger = incipient;
      incipient = original;
      original = larger;
    }
    return incipient.getDensity() < original.getDensity() ? BUBBLE_POINT : DEW_POINT;
  }
}
