package neqsim.thermo.system;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import neqsim.chemicalreactions.ChemicalReactionOperations;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.flashops.reactiveflash.FormulaMatrix;

/**
 * Shared conservative endpoint checks for transactional electrolyte reaction flashes.
 *
 * <p>
 * These checks use the model's own reaction and fugacity conventions. They do not substitute an activity model or
 * establish experimental qualification.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class ReactiveFlashAcceptance {
  /** Prevents construction of this utility class. */
  private ReactiveFlashAcceptance() {
  }

  /**
   * Commits an accepted candidate while rebinding its chemical solver to the live fluid.
   *
   * @param feed original live system
   * @param candidate independently checked candidate with the same species basis
   */
  static void commit(SystemThermo feed, SystemThermo candidate) {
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
   * @param label model-specific diagnostic prefix
   */
  static void validate(SystemInterface feed, SystemInterface candidate, String label) {
    validate(feed, candidate, label, 0.0, false, true);
  }

  /**
   * Checks an endpoint on element, spectator and charge inventories without comparing the total mass.
   *
   * <p>
   * The component database rounds molar masses. Forming HCO3- and H3O+ from CO2 and water changes the calculated mass
   * by 0.02 g/mol although all atoms are conserved, so a converted feed cannot meet the mass tolerance. A rounded water
   * analysis is not exactly neutral either. Its net charge must be conserved, and all ions must be aqueous.
   * </p>
   *
   * @param feed original component inventories
   * @param candidate flashed state
   * @param label model-specific diagnostic prefix
   */
  static void validateElements(SystemInterface feed, SystemInterface candidate, String label) {
    validate(feed, candidate, label, 0.0, true, false);
  }

  /**
   * Checks an endpoint allowing identified initialization charge and cancellation of generated reactive ions.
   *
   * @param feed original component inventories
   * @param candidate flashed state
   * @param label model-specific diagnostic prefix
   * @param initializationChargeAllowance absolute net charge introduced by reaction-species seeds, in moles
   */
  static void validate(SystemInterface feed, SystemInterface candidate, String label,
      double initializationChargeAllowance) {
    validate(feed, candidate, label, initializationChargeAllowance, true, true);
  }

  /**
   * Applies conservative checks while preserving the established charge scaling of the MEG transaction.
   *
   * @param feed original component inventories
   * @param candidate flashed state
   * @param label model-specific diagnostic prefix
   * @param initializationChargeAllowance absolute net charge introduced by reaction-species seeds, in moles
   * @param scaleByGeneratedIons whether newly formed reactive ions contribute to the charge cancellation scale
   * @param requireStrictBalance whether to require equal total mass from database molar masses and a neutral aqueous
   * phase
   */
  private static void validate(SystemInterface feed, SystemInterface candidate, String label,
      double initializationChargeAllowance, boolean scaleByGeneratedIons, boolean requireStrictBalance) {
    if (!candidate.hasPhaseType(PhaseType.AQUEOUS)
        || !Arrays.equals(feed.getComponentNames(), candidate.getComponentNames())) {
      throw new IllegalStateException(label + " lost its aqueous phase or changed its species basis");
    }
    ChemicalReactionOperations chemistry = candidate.getChemicalReactionOperations();
    Set<String> reactants = new HashSet<String>(Arrays.asList(chemistry.getReactionList().getAllComponents()));
    int count = feed.getNumberOfComponents();
    checkPhaseAmounts(candidate, label);
    double[] input = new double[count];
    double[] output = new double[count];
    double chargeEquivalents = 0.0;
    double outputChargeEquivalents = 0.0;
    // Solvers keep a tiny positive amount of absent species, which can exceed a fraction of a trace ion's inventory.
    double absentAmount = 1.0e-20 * feed.getTotalNumberOfMoles();
    double inputMass = 0.0;
    double outputMass = 0.0;
    for (int index = 0; index < count; index++) {
      ComponentInterface component = feed.getPhase(0).getComponent(index);
      input[index] = component.getNumberOfmoles();
      for (int phase = 0; phase < candidate.getNumberOfPhases(); phase++) {
        double amount = candidate.getPhase(phase).getComponent(index).getNumberOfMolesInPhase();
        if (!(amount >= 0.0 && Double.isFinite(amount))
            || (component.getIonicCharge() != 0.0 && candidate.getPhase(phase).getType() != PhaseType.AQUEOUS
                && amount > 1.0e-12 * input[index] + absentAmount)) {
          throw new IllegalStateException(label + " has an invalid phase amount for " + component.getComponentName());
        }
        output[index] += amount;
      }
      requireBalance(label, "overall " + component.getComponentName(), output[index],
          candidate.getPhase(0).getComponent(index).getNumberOfmoles(), candidate.getTotalNumberOfMoles());
      chargeEquivalents += Math.abs(input[index] * component.getIonicCharge());
      outputChargeEquivalents += Math.abs(output[index] * component.getIonicCharge());
      inputMass += input[index] * component.getMolarMass();
      outputMass += output[index] * component.getMolarMass();
      if (!reactants.contains(component.getComponentName())) {
        requireBalance(label, component.getComponentName(), input[index], output[index], feed.getTotalNumberOfMoles());
      }
    }
    if (requireStrictBalance) {
      requireBalance(label, "mass (kg)", inputMass, outputMass, inputMass);
    }
    FormulaMatrix formula = new FormulaMatrix(feed);
    double[] before = formula.computeElementVector(input);
    double[] after = formula.computeElementVector(output);
    for (int k = 0; k < before.length; k++) {
      String element = formula.getElementNames()[k];
      if ("Charge".equals(element)) {
        // A neutral molecular feed can generate a larger positive/negative ion inventory at equilibrium.
        double chargeScale = scaleByGeneratedIons ? Math.max(chargeEquivalents, outputChargeEquivalents)
            : chargeEquivalents;
        double chargeTolerance = 1.0e-8 * chargeScale + initializationChargeAllowance;
        if (!(Math.abs(after[k] - before[k]) <= chargeTolerance)) {
          throw new IllegalStateException(
              label + " failed total charge closure: feed " + before[k] + ", phase sum " + after[k] + ", tolerance "
                  + chargeTolerance + ", initialization allowance " + initializationChargeAllowance
                  + ", ionic equivalents (feed/output) " + chargeEquivalents + "/" + outputChargeEquivalents);
        }
      } else {
        requireBalance(label, element, before[k], after[k], feed.getTotalNumberOfMoles());
      }
    }
    if (!((!requireStrictBalance || chemistry.getNormalizedReactivePhaseChargeResidual() <= 1.0e-8)
        && chemistry.getMaximumAbsoluteReactionLogResidual() <= 2.0e-6)) {
      throw new IllegalStateException(label + " failed aqueous charge or reaction equilibrium");
    }
    for (int index = 0; index < count; index++) {
      ComponentInterface component = feed.getPhase(0).getComponent(index);
      if (component.getIonicCharge() == 0 && input[index] > 0.0) {
        double reference = Math.log(candidate.getPhase(0).getFugacity(index));
        if (!Double.isFinite(reference)) {
          throw new IllegalStateException(label + " has invalid fugacity for " + component.getComponentName());
        }
        for (int phase = 1; phase < candidate.getNumberOfPhases(); phase++) {
          double residual = Math.log(candidate.getPhase(phase).getFugacity(index)) - reference;
          if (!(Math.abs(residual) <= 1.0e-5)) {
            throw new IllegalStateException(
                label + " failed fugacity equality for " + component.getComponentName() + ": log residual " + residual);
          }
        }
      }
    }
  }

  /**
   * Checks the phase amounts and fractions used by outlet extraction against the species inventories.
   *
   * @param candidate flashed state
   * @param label model-specific diagnostic prefix
   */
  private static void checkPhaseAmounts(SystemInterface candidate, String label) {
    double total = candidate.getTotalNumberOfMoles();
    double sum = 0.0;
    for (int phase = 0; phase < candidate.getNumberOfPhases(); phase++) {
      PhaseInterface state = candidate.getPhase(phase);
      double amount = state.getNumberOfMolesInPhase();
      requireBalance(label, "phase fraction", amount, total * candidate.getBeta(phase), total);
      double speciesSum = 0.0;
      for (int index = 0; index < state.getNumberOfComponents(); index++) {
        ComponentInterface species = state.getComponent(index);
        double moles = species.getNumberOfMolesInPhase();
        requireBalance(label, "phase composition", moles, amount * species.getx(), amount);
        speciesSum += moles;
      }
      requireBalance(label, "phase moles", amount, speciesSum, total);
      sum += amount;
    }
    requireBalance(label, "total moles", total, sum, total);
  }

  /**
   * Checks relative closure with a scale-dependent roundoff allowance for absent and trace inventories.
   *
   * @param label model-specific diagnostic prefix
   * @param name measured inventory
   * @param expected feed amount
   * @param actual sum over the active phases
   * @param scale total feed amount in corresponding units
   */
  private static void requireBalance(String label, String name, double expected, double actual, double scale) {
    if (!(Math.abs(actual - expected) <= 1.0e-8 * Math.abs(expected) + 1.0e-12 * scale)) {
      throw new IllegalStateException(
          label + " failed " + name + " closure: reference " + expected + ", compared value " + actual);
    }
  }
}
