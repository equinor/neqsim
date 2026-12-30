package neqsim.thermo.system;

import java.util.function.Consumer;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;

/**
 * Acceptance checks for electrolyte-CPA multiphase TP flashes of reactive CO2 brines containing MEG.
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ReactiveMegFlash {
  /** Prevents construction of this utility class. */
  private ReactiveMegFlash() {
  }

  /**
   * Identifies reactive mixed-solvent feeds requiring independent validation of the phase split.
   *
   * @param system flash input
   * @return whether to check the electrolyte-CPA endpoint
   */
  public static boolean appliesTo(SystemInterface system) {
    if (!(system instanceof SystemElectrolyteCPAstatoil) || ((SystemElectrolyteCPAstatoil) system).reactiveMegFlashTrial
        || !system.isChemicalSystem() || !system.doMultiPhaseCheck()) {
      return false;
    }
    PhaseInterface feed = system.getPhase(0);
    if (!feed.hasComponent("MEG") || feed.getComponent("MEG").getNumberOfmoles() <= 0.0 || !feed.hasComponent("water")
        || !feed.hasComponent("CO2") || !feed.hasComponent("Cl-")
        || feed.getComponent("Cl-").getNumberOfmoles() <= 0.0) {
      return false;
    }
    for (int index = 0; index < feed.getNumberOfComponents(); index++) {
      ComponentInterface component = feed.getComponent(index);
      if (component.isHydrocarbon() && component.getNumberOfmoles() > 0.0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Solves on an isolated fluid. A failed solve leaves the caller's feed, phases and chemistry available for retry.
   *
   * @param system reactive electrolyte-CPA feed
   * @param solver TP solver operating on the isolated candidate
   */
  public static void solve(SystemInterface system, Consumer<SystemInterface> solver) {
    SystemElectrolyteCPAstatoil feed = (SystemElectrolyteCPAstatoil) system;
    SystemElectrolyteCPAstatoil candidate = feed.clone();
    candidate.reactiveMegFlashTrial = true;
    try {
      solver.accept(candidate);
    } finally {
      candidate.reactiveMegFlashTrial = false;
    }
    validate(feed, candidate);
    ReactiveFlashAcceptance.commit(feed, candidate);
  }

  /**
   * Applies the shared endpoint checks using the established MEG diagnostic prefix.
   *
   * @param feed original component inventories
   * @param candidate flashed state
   */
  static void validate(SystemInterface feed, SystemInterface candidate) {
    ReactiveFlashAcceptance.validate(feed, candidate, "Reactive electrolyte-CPA MEG flash");
  }
}
