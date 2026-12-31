package neqsim.thermo.system;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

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

  /**
   * Initializes a copy using stoichiometrically consistent masses for newly generated reaction products.
   *
   * <p>
   * Call before reaction and mixing-rule setup. All five input molar masses are preserved.
   * </p>
   *
   * @param input molecular feed with dissociated sodium chloride
   * @return reactive copy ready for mixing-rule setup and {@link #solveCoupled(SystemElectrolyteCPAMM)}
   * @throws IllegalArgumentException if the input contains other species or initialized chemistry
   */
  public static SystemElectrolyteCPAMM prepareStoichiometricFeed(SystemElectrolyteCPAMM input) {
    if (input == null || input.isChemicalSystem() || input.getNumberOfComponents() != 5
        || !input.hasComponent("methane") || !input.hasComponent("water") || !input.hasComponent("Na+")
        || !input.hasComponent("Cl-") || input.hasComponent("CO2") == input.hasComponent("H2S")) {
      throw new IllegalArgumentException("Expected methane, water, Na+, Cl- and one acid gas before reaction setup");
    }
    SystemElectrolyteCPAMM copy = input.clone();
    copy.chemicalReactionInit();
    boolean carbon = copy.hasComponent("CO2");
    double water = copy.getComponent("water").getMolarMass();
    double acid = copy.getComponent(carbon ? "CO2" : "H2S").getMolarMass();
    // Half the database mass of molecular hydrogen, in kg/mol. The charge pair cancels in each reaction.
    double hydrogen = 0.001008;
    double firstProduct = acid + (carbon ? water : 0.0) - hydrogen;
    if (!(firstProduct > hydrogen && water > hydrogen && Double.isFinite(firstProduct))) {
      throw new IllegalArgumentException("Invalid water or acid gas molar mass");
    }
    for (PhaseInterface phase : copy.phaseArray) {
      if (phase != null) {
        phase.getComponent("H3O+").setMolarMass(water + hydrogen);
        phase.getComponent("OH-").setMolarMass(water - hydrogen);
        phase.getComponent(carbon ? "HCO3-" : "HS-").setMolarMass(firstProduct);
        phase.getComponent(carbon ? "CO3--" : "S--").setMolarMass(firstProduct - hydrogen);
      }
    }
    return copy;
  }

  /**
   * Runs an experimental alternating gas and aqueous reaction flash on a clone.
   *
   * <p>
   * This experimental calculation checks numerical closure for methane, water, NaCl and one of CO2 or H2S.
   * </p>
   *
   * @param feed initialized chemical system with multiphase checking enabled
   * @throws IllegalArgumentException for unsupported feeds
   * @throws IllegalStateException if the equilibrium or inventory checks fail
   */
  public static void solveCoupled(SystemElectrolyteCPAMM feed) {
    if (!appliesTo(feed) || !feed.doMultiPhaseCheck() || feed.doSolidPhaseCheck() || feed.getHydrateCheck()
        || feed.hasComponent("CO2") == feed.hasComponent("H2S")) {
      throw new IllegalArgumentException("Expected reactive CPA-MM with one acid gas and fluid phases only");
    }
    String[] required = {"methane", "water", "Na+", "Cl-"};
    for (String name : required) {
      if (!feed.hasComponent(name) || !(feed.getComponent(name).getNumberOfmoles() > 0.0)) {
        throw new IllegalArgumentException("Missing positive inventory for " + name);
      }
    }
    String acid = feed.hasComponent("CO2") ? "CO2" : "H2S";
    if (!(feed.getComponent(acid).getNumberOfmoles() > 0.0)) {
      throw new IllegalArgumentException("Expected a positive acid gas inventory");
    }
    List<String> products = "CO2".equals(acid) ? Arrays.asList("HCO3-", "CO3--") : Arrays.asList("HS-", "S--");
    List<String> common = Arrays.asList("methane", "water", "Na+", "Cl-", acid, "OH-", "H3O+");
    for (String name : feed.getComponentNames()) {
      if (!products.contains(name) && !common.contains(name)) {
        throw new IllegalArgumentException("Unsupported reactive species " + name);
      }
    }
    solve(feed, trial -> iterate((SystemElectrolyteCPAMM) trial));
  }

  /**
   * Alternates a fixed-species phase split with a fixed-element aqueous solve.
   *
   * @param trial isolated reactive fluid
   */
  private static void iterate(SystemElectrolyteCPAMM trial) {
    for (int iteration = 0; iteration < 20; iteration++) {
      trial.isChemicalSystem(false);
      try {
        new ThermodynamicOperations(trial).TPflash();
      } finally {
        trial.isChemicalSystem(true);
      }
      int aqueous = trial.getPhaseNumberOfPhase("aqueous");
      if (trial.getNumberOfPhases() != 2 || aqueous < 0 || !trial.hasPhaseType(PhaseType.GAS)) {
        throw new IllegalStateException("Coupled CPA-MM requires a gas and an aqueous phase");
      }
      if (iteration == 0) {
        trial.getChemicalReactionOperations().solveChemEq(aqueous, 0);
      }
      trial.getChemicalReactionOperations().solveChemEq(aqueous, 1);
      synchronizeInventory(trial);
      trial.init(1);
      double residual = 0.0;
      for (int i = 0; i < trial.getNumberOfComponents(); i++) {
        if (trial.getComponent(i).getIonicCharge() == 0.0) {
          double ratio = trial.getPhase(0).getFugacity(i) / trial.getPhase(1).getFugacity(i);
          residual = Math.max(residual, Math.abs(Math.log(ratio)));
        }
      }
      double reactionResidual = trial.getChemicalReactionOperations().getMaximumAbsoluteReactionLogResidual();
      if (residual <= 1.0e-8 && reactionResidual <= 2.0e-6) {
        return;
      }
    }
    throw new IllegalStateException("Coupled CPA-MM did not reach simultaneous phase and reaction equilibrium");
  }

  /**
   * Updates overall species amounts after a reaction without rescaling either phase.
   *
   * @param trial two-phase candidate
   */
  private static void synchronizeInventory(SystemElectrolyteCPAMM trial) {
    double[] amounts = new double[trial.getNumberOfComponents()];
    double total = 0.0;
    for (int i = 0; i < amounts.length; i++) {
      amounts[i] = trial.getPhase(0).getComponent(i).getNumberOfMolesInPhase()
          + trial.getPhase(1).getComponent(i).getNumberOfMolesInPhase();
      if (!(amounts[i] >= 0.0) || !Double.isFinite(amounts[i])) {
        throw new IllegalStateException("Invalid reaction-adjusted species amount");
      }
      total += amounts[i];
    }
    if (!(total > 0.0) || !Double.isFinite(total)) {
      throw new IllegalStateException("Invalid reaction-adjusted total");
    }
    trial.setTotalNumberOfMolesRaw(total);
    for (PhaseInterface phase : trial.phaseArray) {
      if (phase != null) {
        for (int i = 0; i < amounts.length; i++) {
          phase.getComponent(i).setNumberOfmoles(amounts[i]);
          phase.getComponent(i).setz(amounts[i] / total);
        }
      }
    }
    trial.initBeta();
    trial.init_x_y();
  }
}
