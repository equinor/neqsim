package neqsim.thermo.system;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import neqsim.chemicalreactions.ChemicalReactionOperations;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.flashops.reactiveflash.FormulaMatrix;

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
    // Transfer the same phase objects used by the accepted chemical solve, including inactive slots for the next flash.
    feed.phaseArray = candidate.phaseArray;
    feed.phaseIndex = candidate.phaseIndex;
    feed.phaseType = candidate.phaseType;
    feed.beta = candidate.beta;
    feed.numberOfPhases = candidate.numberOfPhases;
    feed.maxNumberOfPhases = candidate.maxNumberOfPhases;
    feed.setTotalNumberOfMolesRaw(candidate.getTotalNumberOfMoles());
    feed.isInitialized = candidate.isInitialized;
    feed.chemicalReactionOperations = candidate.chemicalReactionOperations;
    feed.chemicalReactionOperations.setSystem(feed);
  }

  /**
   * Compares phase-summed amounts against the original feed and checks the equilibrium conditions.
   *
   * @param feed original component inventories
   * @param candidate flashed state
   */
  static void validate(SystemInterface feed, SystemInterface candidate) {
    if (!candidate.hasPhaseType(PhaseType.AQUEOUS)
        || !Arrays.equals(feed.getComponentNames(), candidate.getComponentNames())) {
      throw new IllegalStateException(
          "Reactive electrolyte-CPA MEG flash lost its aqueous phase or changed its species basis");
    }
    ChemicalReactionOperations chemistry = candidate.getChemicalReactionOperations();
    Set<String> reactants = new HashSet<String>(Arrays.asList(chemistry.getReactionList().getAllComponents()));
    int count = feed.getNumberOfComponents();
    checkPhaseAmounts(candidate);
    double[] input = new double[count];
    double[] output = new double[count];
    double chargeEquivalents = 0.0;
    double inputMass = 0.0;
    double outputMass = 0.0;
    for (int index = 0; index < count; index++) {
      ComponentInterface component = feed.getPhase(0).getComponent(index);
      input[index] = component.getNumberOfmoles();
      for (int phase = 0; phase < candidate.getNumberOfPhases(); phase++) {
        double amount = candidate.getPhase(phase).getComponent(index).getNumberOfMolesInPhase();
        if (!(amount >= 0.0 && Double.isFinite(amount)) || (component.getIonicCharge() != 0.0
            && candidate.getPhase(phase).getType() != PhaseType.AQUEOUS && amount > 1.0e-12 * input[index])) {
          throw new IllegalStateException(
              "Invalid reactive electrolyte-CPA MEG phase amount for " + component.getComponentName());
        }
        output[index] += amount;
      }
      requireBalance("overall " + component.getComponentName(), output[index],
          candidate.getPhase(0).getComponent(index).getNumberOfmoles(), candidate.getTotalNumberOfMoles());
      chargeEquivalents += Math.abs(input[index] * component.getIonicCharge());
      inputMass += input[index] * component.getMolarMass();
      outputMass += output[index] * component.getMolarMass();
      if (!reactants.contains(component.getComponentName())) {
        requireBalance(component.getComponentName(), input[index], output[index], feed.getTotalNumberOfMoles());
      }
    }
    requireBalance("mass (kg)", inputMass, outputMass, inputMass);
    FormulaMatrix formula = new FormulaMatrix(feed);
    double[] before = formula.computeElementVector(input);
    double[] after = formula.computeElementVector(output);
    for (int k = 0; k < before.length; k++) {
      String element = formula.getElementNames()[k];
      if ("Charge".equals(element)) {
        // Reaction initialization seeds trace ions independently. Scale cancellation error by ionic equivalents.
        if (!(Math.abs(after[k] - before[k]) <= 1.0e-8 * chargeEquivalents)) {
          throw new IllegalStateException("Reactive electrolyte-CPA MEG flash failed total charge closure");
        }
      } else {
        requireBalance(element, before[k], after[k], feed.getTotalNumberOfMoles());
      }
    }
    if (!(chemistry.getNormalizedReactivePhaseChargeResidual() <= 1.0e-8
        && chemistry.getMaximumAbsoluteReactionLogResidual() <= 2.0e-6)) {
      throw new IllegalStateException(
          "Reactive electrolyte-CPA MEG flash failed aqueous charge or reaction equilibrium");
    }
    for (int index = 0; index < count; index++) {
      ComponentInterface component = feed.getPhase(0).getComponent(index);
      if (component.getIonicCharge() == 0 && input[index] > 0.0) {
        double reference = Math.log(candidate.getPhase(0).getFugacity(index));
        for (int phase = 1; phase < candidate.getNumberOfPhases(); phase++) {
          double residual = Math.log(candidate.getPhase(phase).getFugacity(index)) - reference;
          if (!(Math.abs(residual) <= 1.0e-5)) {
            throw new IllegalStateException("Reactive electrolyte-CPA MEG flash failed fugacity equality for "
                + component.getComponentName() + ": log residual " + residual);
          }
        }
      }
    }
  }

  /**
   * Checks the phase amounts and fractions used by outlet extraction against the species inventories.
   *
   * @param candidate flashed state
   */
  private static void checkPhaseAmounts(SystemInterface candidate) {
    double total = candidate.getTotalNumberOfMoles();
    double sum = 0.0;
    for (int phase = 0; phase < candidate.getNumberOfPhases(); phase++) {
      PhaseInterface state = candidate.getPhase(phase);
      double amount = state.getNumberOfMolesInPhase();
      requireBalance("phase fraction", amount, total * candidate.getBeta(phase), total);
      double speciesSum = 0.0;
      for (int index = 0; index < state.getNumberOfComponents(); index++) {
        ComponentInterface species = state.getComponent(index);
        double moles = species.getNumberOfMolesInPhase();
        requireBalance("phase composition", moles, amount * species.getx(), amount);
        speciesSum += moles;
      }
      requireBalance("phase moles", amount, speciesSum, total);
      sum += amount;
    }
    requireBalance("total moles", total, sum, total);
  }

  /**
   * Checks relative closure with a scale-dependent roundoff allowance for absent and trace inventories.
   *
   * @param name measured inventory
   * @param expected feed amount
   * @param actual sum over the active phases
   * @param scale total feed amount in corresponding units
   */
  private static void requireBalance(String name, double expected, double actual, double scale) {
    if (!(Math.abs(actual - expected) <= 1.0e-8 * Math.abs(expected) + 1.0e-12 * scale)) {
      throw new IllegalStateException(
          "Reactive electrolyte-CPA MEG flash failed " + name + " closure: feed " + expected + ", phase sum " + actual);
    }
  }
}
