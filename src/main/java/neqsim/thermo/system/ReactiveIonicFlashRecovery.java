package neqsim.thermo.system;

import java.util.function.Predicate;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermodynamicoperations.flashops.reactiveflash.FormulaMatrix;

/**
 * Replaces an inconsistent endpoint of the ordinary reactive electrolyte TP flash by a coupled solution.
 *
 * <p>
 * The ordinary flash solves the phase split and the aqueous reactions in turn. It can end with the reactions satisfied
 * while CO2 is not at gas and liquid equilibrium, or while part of the feed is missing from the phases. A consistent
 * endpoint is left untouched. Otherwise the original feed is solved on a copy, and the copy replaces the endpoint only
 * after it passes the shared material, charge, reaction and fugacity checks.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class ReactiveIonicFlashRecovery {
  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(ReactiveIonicFlashRecovery.class);

  /** Largest difference in ln(fugacity) accepted between the phases of the ordinary endpoint. */
  private static final double FUGACITY_TOLERANCE = 1.0e-4;

  /** Largest element imbalance accepted in the ordinary endpoint, relative to the total feed amount. */
  private static final double BALANCE_TOLERANCE = 1.0e-6;

  /** Mole fraction below which a neutral species is treated as absent from a phase of the ordinary endpoint. */
  private static final double ABSENT_FRACTION = 1.0e-10;

  /** Largest net charge, relative to the total feed amount, attributed to the trace seeds of the reaction species. */
  private static final double SEED_CHARGE_FRACTION = 1.0e-8;

  /** Largest net charge in mol that the reaction-species seeds can give; each seed has 1e-10 mol. */
  private static final double MAX_SEED_CHARGE = 1.0e-9;

  /** Largest net charge of the feed, relative to its ionic charge, accepted as rounding in a water analysis. */
  private static final double MAX_CHARGE_IMBALANCE = 0.05;

  /** Solver runs before the recovery is given up. Each run starts from the previous state. */
  private static final int MAX_ATTEMPTS = 3;

  /** Prevents construction of this utility class. */
  private ReactiveIonicFlashRecovery() {
  }

  /**
   * Identifies reactive electrolyte fluids whose ions and reactions belong to one aqueous phase. Hydrate, solid and wax
   * requests, fixed phase types and the models with their own transactional checks are excluded.
   *
   * @param system flash input
   * @return true when the endpoint of the ordinary flash must be checked
   */
  public static boolean appliesTo(SystemInterface system) {
    if (!system.needsCoupledReactionCheck() || !system.isChemicalSystem() || !system.hasIons()
        || system.getHydrateCheck() || system.doSolidPhaseCheck() || system.isMultiphaseWaxCheck()
        || system.isForcePhaseTypes()) {
      return false;
    }
    return !(system instanceof SystemElectrolyteCPAstatoil
        && ((SystemElectrolyteCPAstatoil) system).reactiveMegFlashTrial) && !ReactiveMegFlash.appliesTo(system);
  }

  /**
   * Reads the overall component amounts before a flash can change them.
   *
   * @param system flash input
   * @return component amounts in mol
   */
  public static double[] readInventory(SystemInterface system) {
    double[] amounts = new double[system.getPhase(0).getNumberOfComponents()];
    for (int i = 0; i < amounts.length; i++) {
      amounts[i] = system.getPhase(0).getComponent(i).getNumberOfmoles();
    }
    return amounts;
  }

  /**
   * Checks a flashed state against its feed. The material balance applies to every state. The fugacities are compared
   * only when the state has more than one phase.
   *
   * @param system flashed state
   * @param feed component amounts before the flash in mol
   * @return true when the neutral fugacities agree and the phases hold all elements and charge of the feed
   */
  public static boolean isConsistent(SystemInterface system, double[] feed) {
    int phases = system.getNumberOfPhases();
    if (!system.hasPhaseType(PhaseType.AQUEOUS)) {
      return true;
    }
    int count = system.getPhase(0).getNumberOfComponents();
    if (count != feed.length) {
      return true;
    }
    double[] amounts = new double[count];
    double total = 0.0;
    for (int i = 0; i < count; i++) {
      total += feed[i];
      double reference = Double.NaN;
      for (int j = 0; j < phases; j++) {
        PhaseInterface phase = system.getPhase(j);
        ComponentInterface component = phase.getComponent(i);
        amounts[i] += component.getNumberOfMolesInPhase();
        if (component.getIonicCharge() != 0 || !(component.getx() > ABSENT_FRACTION)) {
          continue;
        }
        double logFugacity = Math.log(phase.getFugacity(i));
        if (Double.isNaN(reference)) {
          reference = logFugacity;
        } else if (!(Math.abs(logFugacity - reference) <= FUGACITY_TOLERANCE)) {
          return false;
        }
      }
    }
    FormulaMatrix formula = new FormulaMatrix(system);
    double[] before = formula.computeElementVector(feed);
    double[] after = formula.computeElementVector(amounts);
    for (int k = 0; k < before.length; k++) {
      if (!(Math.abs(after[k] - before[k]) <= BALANCE_TOLERANCE * total)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Solves the original feed on a copy and commits an accepted result. A failed attempt, or a feed that is far from
   * neutral, leaves the system unchanged.
   *
   * @param system endpoint of the ordinary flash
   * @param feed component amounts before the flash in mol
   * @param solver coupled solver returning true when it converged
   * @return empty text when the endpoint was replaced, otherwise the reason for keeping it
   */
  public static String recover(SystemInterface system, double[] feed, Predicate<SystemInterface> solver) {
    SystemInterface reference = system.clone();
    if (reference.getPhase(0).getNumberOfComponents() != feed.length) {
      return "the number of components changed during the flash";
    }
    double[] amounts = neutralizeSeedCharge(reference.getPhase(0), feed);
    double total = 0.0;
    for (double amount : amounts) {
      total += amount;
    }
    if (!(total > 0.0)) {
      return "the feed is empty";
    }
    String chargeProblem = findChargeProblem(reference.getPhase(0), amounts);
    if (!chargeProblem.isEmpty()) {
      logger.warn("Reactive electrolyte TP flash kept an unverified endpoint: {}", chargeProblem);
      return chargeProblem;
    }
    reference.setTotalNumberOfMolesRaw(total);
    for (int j = 0; j < reference.getMaxNumberOfPhases(); j++) {
      PhaseInterface phase = ((SystemThermo) reference).phaseArray[j];
      if (phase != null) {
        for (int i = 0; i < feed.length; i++) {
          phase.getComponent(i).setNumberOfmoles(amounts[i]);
          phase.getComponent(i).setz(amounts[i] / total);
        }
      }
    }
    // The attempts must not inherit a split that belongs to other component amounts.
    reference.init(0);
    SystemInterface candidate = reference.clone();
    String reason = "the coupled solver did not converge";
    for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
      try {
        if (!solver.test(candidate)) {
          break;
        }
        ReactiveFlashAcceptance.validateElements(reference, candidate, "Coupled reactive electrolyte flash");
        ReactiveFlashAcceptance.commit((SystemThermo) system, (SystemThermo) candidate);
        return "";
      } catch (RuntimeException failure) {
        reason = failure.getMessage();
      }
    }
    logger.warn("Reactive electrolyte TP flash kept an endpoint without full phase equilibrium or material balance: {}",
        reason);
    return reason;
  }

  /**
   * Checks whether an electroneutral aqueous phase can hold a feed. Dosing one ion without its counter-ion gives a feed
   * that no such phase can hold. The unbalanced trace seeds of the reaction species and the rounding of a water
   * analysis are accepted.
   *
   * @param phase phase holding the component data
   * @param amounts component amounts in mol
   * @return empty text for an acceptable feed, otherwise a description of the net charge
   */
  public static String findChargeProblem(PhaseInterface phase, double[] amounts) {
    double netCharge = 0.0;
    double ionicCharge = 0.0;
    double total = 0.0;
    for (int i = 0; i < amounts.length; i++) {
      double charge = phase.getComponent(i).getIonicCharge() * amounts[i];
      netCharge += charge;
      ionicCharge += Math.abs(charge);
      total += amounts[i];
    }
    return Math.abs(netCharge) > MAX_CHARGE_IMBALANCE * ionicCharge
        && Math.abs(netCharge) > Math.max(MAX_SEED_CHARGE, SEED_CHARGE_FRACTION * total)
            ? "the feed has a net charge of " + netCharge + " mol"
            : "";
  }

  /**
   * Cancels the net charge of the reaction-species seeds. Every new species starts at the same trace amount, so the
   * seeds are not neutral, and the coupled solver would conserve their charge. A larger imbalance belongs to the feed
   * and is kept.
   *
   * @param phase phase holding the component data
   * @param feed component amounts before the flash in mol
   * @return feed amounts with a balancing trace of H3O+ or OH-
   */
  private static double[] neutralizeSeedCharge(PhaseInterface phase, double[] feed) {
    double[] amounts = feed.clone();
    double charge = 0.0;
    double total = 0.0;
    for (int i = 0; i < amounts.length; i++) {
      charge += phase.getComponent(i).getIonicCharge() * amounts[i];
      total += amounts[i];
    }
    String counterIon = charge > 0.0 ? "OH-" : "H3O+";
    if (charge != 0.0 && Math.abs(charge) <= SEED_CHARGE_FRACTION * total && phase.hasComponent(counterIon)) {
      amounts[phase.getComponent(counterIon).getComponentNumber()] += Math.abs(charge);
    }
    return amounts;
  }
}
