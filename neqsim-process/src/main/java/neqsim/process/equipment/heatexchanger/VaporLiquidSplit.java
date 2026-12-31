package neqsim.process.equipment.heatexchanger;

import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Divides a flashed fluid in its gas phase and everything else.
 *
 * <p>
 * Both parts are independent fluids, and the source is not changed. Their component flows add up to the source.
 * </p>
 *
 * @author NeqSim team
 * @version 1.0
 */
final class VaporLiquidSplit {
  /** Gas phase, with zero flow if the source has no gas. */
  private final SystemInterface vapor;

  /** All other phases, with zero flow if the source has only gas. */
  private final SystemInterface liquid;

  /** True if the source has a gas phase. */
  private final boolean hasVapor;

  /** True if the source has something else than gas. */
  private final boolean hasLiquid;

  /**
   * Splits a fluid.
   *
   * @param fluid flashed fluid, initialized to level 2 or higher
   */
  VaporLiquidSplit(SystemInterface fluid) {
    int phases = fluid.getNumberOfPhases();
    int gasPhase = -1;
    for (int phase = 0; phase < phases; phase++) {
      if (fluid.getPhase(phase).getType() == PhaseType.GAS) {
        gasPhase = phase;
        break;
      }
    }
    hasVapor = gasPhase >= 0;
    hasLiquid = !hasVapor || phases > 1;
    if (!hasVapor) {
      vapor = fluid.getEmptySystemClone();
      liquid = fluid.clone();
    } else if (phases == 1) {
      vapor = fluid.clone();
      liquid = fluid.getEmptySystemClone();
    } else {
      vapor = fluid.phaseToSystem(gasPhase);
      liquid = phases == 2 ? fluid.phaseToSystem(1 - gasPhase) : withoutPhase(fluid, gasPhase);
    }
  }

  /**
   * Takes one phase out of a fluid with more than two phases and flashes what is left.
   *
   * @param fluid source fluid, not changed
   * @param phase number of the phase to leave out
   * @return new fluid with the content of the other phases
   */
  private static SystemInterface withoutPhase(SystemInterface fluid, int phase) {
    double[] moles = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < moles.length; i++) {
      double removed = fluid.getPhase(phase).getComponent(i).getNumberOfMolesInPhase();
      moles[i] = Math.max(0.0, fluid.getComponent(i).getNumberOfmoles() - removed);
    }
    SystemInterface rest = fluid.clone();
    rest.setMolarFlowRates(moles);
    new ThermodynamicOperations(rest).TPflash();
    rest.init(3);
    return rest;
  }

  /**
   * Gets the gas.
   *
   * @return independent fluid, with zero flow if there is no gas
   */
  SystemInterface getVapor() {
    return vapor;
  }

  /**
   * Gets everything that is not gas.
   *
   * @return independent fluid, with zero flow if there is only gas
   */
  SystemInterface getLiquid() {
    return liquid;
  }

  /**
   * Checks if there is gas.
   *
   * @return true if the source has a gas phase
   */
  boolean hasVapor() {
    return hasVapor;
  }

  /**
   * Checks if there is something else than gas.
   *
   * @return true if the source has a liquid or solid phase
   */
  boolean hasLiquid() {
    return hasLiquid;
  }
}
