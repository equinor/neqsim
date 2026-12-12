package neqsim.thermo.system;

import java.util.function.Consumer;

/**
 * Transactional endpoint validation for the experimental reactive CPA-MM TP flash.
 *
 * <p>
 * The ordinary solver can close aqueous reactions while losing spectator inventories or molecular fugacity equality. An
 * isolated candidate must satisfy the shared phase, material, elemental, charge and reaction checks before it is
 * committed. This is a numerical acceptance boundary; reactive CPA-MM accuracy remains unqualified.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class ReactiveElectrolyteCPAMMFlash {
  /** Prevents construction of this utility class. */
  private ReactiveElectrolyteCPAMMFlash() {
  }

  /**
   * Identifies an initialized reactive CPA-MM fluid outside an isolated solver trial.
   *
   * @param system flash input
   * @return true when the candidate must be validated before updating the caller
   */
  public static boolean appliesTo(SystemInterface system) {
    return system instanceof SystemElectrolyteCPAMM && !((SystemElectrolyteCPAMM) system).reactiveFlashTrial
        && system.isChemicalSystem();
  }

  /**
   * Runs the existing equations on an isolated candidate and commits only an acceptable endpoint.
   *
   * @param system initialized reactive CPA-MM input
   * @param solver existing TP solver operating on the isolated candidate
   * @throws IllegalArgumentException when the input is outside the transaction scope
   * @throws IllegalStateException when the solver or endpoint acceptance fails; the caller remains unchanged
   */
  public static void solve(SystemInterface system, Consumer<SystemInterface> solver) {
    if (!appliesTo(system)) {
      throw new IllegalArgumentException("Reactive CPA-MM validation requires an initialized reactive CPA-MM fluid");
    }
    SystemElectrolyteCPAMM feed = (SystemElectrolyteCPAMM) system;
    SystemElectrolyteCPAMM candidate = feed.clone();
    candidate.reactiveFlashTrial = true;
    try {
      solver.accept(candidate);
      candidate.init(1);
      ReactiveFlashAcceptance.validate(feed, candidate, "Reactive CPA-MM flash",
          feed.getReactionInitializationChargeAllowance());
    } finally {
      candidate.reactiveFlashTrial = false;
    }
    ReactiveFlashAcceptance.commit(feed, candidate);
    feed.clearReactionInitializationChargeAllowance();
  }
}
